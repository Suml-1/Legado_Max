package io.legado.app.ui.book.info.html

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import io.legado.app.constant.AppLog
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.DetailTemplateType
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.utils.openUrl
import io.legado.app.utils.setDarkeningAllowed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import splitties.init.appCtx

/**
 * 书籍详情页 HTML 模板渲染引擎。
 *
 * 在 Compose 侧以 AndroidView 承载一个**独立** WebView（不经 WebViewPool，
 * 与简介区的池化 WebView 隔离），装配流程：
 *
 * 1. 读取模板文档（内置模板经 assetPath 读 assets，用户模板用内联 html）；
 * 2. 注入主题 CSS 变量（`:root { --app-primary/--app-background/... }`，
 *    与 ThemeStore/LegadoTheme 同源取色，模板可用可不用）；
 * 3. 注入 `window.bookData`（[BookInfoHtmlDataBuilder] 构建的完整书籍数据 JSON），
 *    并把 `{{key}}` 占位符按同名 key 纯文本替换（值为 HTML 转义后的字符串）；
 * 4. 注册 JS 桥 `AppBookInfo`（[BookInfoHtmlBridge]）；
 * 5. `loadDataWithBaseURL` 整页加载，base 用 `file://` + filesDir，
 *    配合 allowFileAccess 使本地封面可被 `file://` 引用。
 *
 * 数据更新：书籍数据变化时经 [updateBookData] 用 `evaluateJavascript` 调
 * `window.onBookDataChanged(newBookData)` 增量通知（模板可监听可忽略），
 * 全页 reload 只发生在首次装配或模板/书籍切换。
 *
 * 回退：装配抛异常或主文档加载错误时回调 [onRenderError]（每实例只回调一次），
 * 由 Activity 回退渲染默认 COMPOSE 模板并提示。
 *
 * 生命周期：WebView 在 [obtainWebView]（Compose AndroidView factory，主线程）惰性创建，
 * Activity onDestroy 调 [destroy] 释放；模板切回 COMPOSE 时 Activity 调 [release]
 * 销毁 WebView，保证 ComposeView 与 WebView 不并存渲染。
 *
 * @param activity 宿主 Activity（openUrl 等路由）
 * @param handler JS 桥宿主能力实现
 * @param onRenderError 渲染失败回调（主线程，最多一次）
 */
class BookInfoHtmlRenderer(
    private val activity: AppCompatActivity,
    handler: BookInfoHtmlPageHandler,
    private val onRenderError: () -> Unit,
) {

    private val bridge = BookInfoHtmlBridge(handler)

    private var webView: WebView? = null

    /** 已装配页面的标识（模板 id + 文档指纹 + bookUrl），命中则跳过重复 reload */
    private var lastLoadKey: String? = null

    /** 渲染失败只上报一次，避免错误风暴 */
    private var errorReported = false

    /**
     * 获取（惰性创建）页面 WebView，供 Compose AndroidView factory 使用。
     * 必须在主线程调用。
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun obtainWebView(context: Context): WebView {
        webView?.let { return it }
        val view = WebView(context)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // file:// 封面加载：targetSdk 30+ 默认 false，必须显式打开
            allowFileAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = 100
            setDarkeningAllowed(AppConfig.isNightTheme)
        }
        view.setBackgroundColor(Color.TRANSPARENT)
        view.overScrollMode = android.view.View.OVER_SCROLL_NEVER
        view.addJavascriptInterface(bridge, BRIDGE_NAME)
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                // 详情页模板内不允许整页跳走，全部外链交给系统浏览器/内置路由
                runCatching { activity.openUrl(request.url) }
                return true
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                super.onReceivedError(view, request, error)
                if (request.isForMainFrame) {
                    reportRenderError("main frame error: ${error.description}")
                }
            }
        }
        webView = view
        return view
    }

    /**
     * 装配并整页加载模板。主线程调用（内部耗时段已切 IO）。
     *
     * @param template HTML 类型模板
     * @param bookUrl 当前书籍 bookUrl（参与装配标识，换书后强制重新装配）
     * @param buildData 书籍数据构建（suspend，内部在 IO 完成）
     */
    suspend fun loadPage(
        template: DetailPageTemplate,
        bookUrl: String,
        buildData: suspend () -> JSONObject,
    ) {
        if (template.type != DetailTemplateType.HTML) return
        val loadKey = "${template.id}|${template.assetPath}|${template.html.hashCode()}|$bookUrl"
        if (loadKey == lastLoadKey) return
        val html = DetailPageTemplateConfig.loadTemplateHtml(template)
        if (html.isNullOrBlank()) {
            reportRenderError("template html is blank: ${template.id}")
            return
        }
        try {
            val bookData = buildData()
            val pageHtml = assemblePage(html, bookData)
            lastLoadKey = loadKey
            obtainWebView(appCtx).loadDataWithBaseURL(
                baseUrl(),
                pageHtml,
                "text/html",
                "utf-8",
                null,
            )
        } catch (e: Exception) {
            lastLoadKey = null
            AppLog.put("AppTag.BookInfoHtmlRenderer assemble failed: ${e.message}")
            reportRenderError("assemble failed: ${e.message}")
        }
    }

    /**
     * 书籍数据增量更新：调用模板的 `window.onBookDataChanged(newBookData)`；
     * 模板未定义该回调时静默落到 window.bookData。
     * 主线程调用。
     */
    suspend fun updateBookData(buildData: suspend () -> JSONObject) {
        val view = webView ?: return
        runCatching {
            val json = buildData().toString()
            view.evaluateJavascript(
                "(function(){var d=$json;" +
                    "if(typeof window.onBookDataChanged==='function'){window.onBookDataChanged(d);}" +
                    "window.bookData=d;})();",
                null,
            )
        }.onFailure { e ->
            AppLog.put("AppTag.BookInfoHtmlRenderer updateBookData failed: ${e.message}")
        }
    }

    /**
     * 释放 WebView（模板切回 COMPOSE 时由 Activity 调用）：
     * 销毁实例而非归还池——本引擎不经 WebViewPool，池化复用会残留模板注入的
     * JS 桥与 window.bookData。
     */
    fun release() {
        webView?.let { view ->
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.stopLoading()
            view.destroy()
        }
        webView = null
        lastLoadKey = null
    }

    /** Activity onDestroy 时的最终释放 */
    fun destroy() = release()

    // ── 装配实现 ─────────────────────────────────────────────

    /** 整页装配：占位符替换 → CSS 变量注入 → bookData 注入（顺序无关，均为文本操作） */
    private fun assemblePage(rawHtml: String, bookData: JSONObject): String {
        var html = replacePlaceholders(rawHtml, bookData)
        html = injectToHead(html, buildThemeCss())
        html = injectToHead(html, buildDataScript(bookData))
        return html
    }

    /** `{{key}}` 纯文本替换：字符串 HTML 转义、数组以 ", " 连接、对象原样 JSON */
    private fun replacePlaceholders(html: String, bookData: JSONObject): String {
        var result = html
        val keys = bookData.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val text = when (val value = bookData.opt(key)) {
                null, JSONObject.NULL -> ""
                is JSONArray -> (0 until value.length())
                    .joinToString(", ") { escapeHtml(value.optString(it)) }
                is JSONObject -> value.toString()
                else -> escapeHtml(value.toString())
            }
            result = result.replace("{{$key}}", text)
        }
        return result
    }

    /** 主题 CSS 变量：与 ThemeStore/LegadoTheme 同源取色，模板可用可不用 */
    private fun buildThemeCss(): String {
        val context = appCtx
        fun hex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)
        return "<style id=\"app-theme-vars\">:root{" +
            "--app-primary:${hex(ThemeStore.primaryColor(context))};" +
            "--app-accent:${hex(ThemeStore.accentColor(context))};" +
            "--app-background:${hex(ThemeStore.backgroundColor(context))};" +
            "--app-surface:${hex(ThemeStore.bottomBackground(context))};" +
            "--app-text:${hex(ThemeStore.textColorPrimary(context))};" +
            "--app-text-secondary:${hex(ThemeStore.textColorSecondary(context))};" +
            "}</style>"
    }

    /** window.bookData 初始注入（模板在 load 后即可同步读取） */
    private fun buildDataScript(bookData: JSONObject): String =
        "<script id=\"app-book-data\">window.bookData=${bookData};</script>"

    /** 把注入片段插到 </head> 之前；无 head 时插到 <body> 之后；都没有则前置 */
    private fun injectToHead(html: String, snippet: String): String {
        val headEnd = html.lowercase().indexOf("</head>")
        if (headEnd >= 0) {
            return StringBuilder(html).insert(headEnd, snippet).toString()
        }
        val bodyStart = html.lowercase().indexOf("<body")
        if (bodyStart >= 0) {
            val bodyTagEnd = html.indexOf('>', bodyStart)
            if (bodyTagEnd >= 0) {
                return StringBuilder(html).insert(bodyTagEnd + 1, snippet).toString()
            }
        }
        return snippet + html
    }

    /** 主线程回调渲染失败；幂等（每实例最多一次） */
    private fun reportRenderError(message: String) {
        if (errorReported) return
        errorReported = true
        AppLog.put("AppTag.BookInfoHtmlRenderer render error: $message")
        onRenderError()
    }

    /** file:// base：与注入的本地封面同源，配合 allowFileAccess 保证 img 可加载 */
    private fun baseUrl(): String =
        "file://" + appCtx.filesDir.absolutePath + "/"

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private companion object {
        /** JS 桥对象名：模板内经 window.AppBookInfo 调用宿主能力 */
        const val BRIDGE_NAME = "AppBookInfo"
    }
}
