package io.legado.app.ui.book.info.html

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BaseSource
import io.legado.app.help.WebCacheManager
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.DetailTemplateType
import io.legado.app.help.webView.WebJsExtensions
import io.legado.app.help.webView.WebJsExtensions.Companion.nameCache
import io.legado.app.help.webView.WebJsExtensions.Companion.nameJava
import io.legado.app.help.webView.WebJsExtensions.Companion.nameSource
import io.legado.app.help.webView.WebViewPool
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.utils.openUrl
import io.legado.app.utils.setDarkeningAllowed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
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
    private val sourceProvider: () -> BaseSource? = { null },
) {

    private val bridge = BookInfoHtmlBridge(handler)

    private var webView: WebView? = null

    /** 已装配页面的标识（模板 id + 文档指纹 + bookUrl），命中则跳过重复 reload */
    private var lastLoadKey: String? = null

    /** 整页装配完成前到达的增量更新标记：页面未就绪时 updateBookData 会丢弃通知，
     *  装配完成后据此补发一次（否则封面解析等耗时装配期间的详情数据更新全部丢失） */
    private var pendingDataUpdate = false

    /** 页面就绪门闩：loadDataWithBaseURL 后导航尚未提交时，evaluateJavascript 会被
     *  丢弃（执行在旧页面上下文），增量通知必须等 onPageFinished 后再执行才可靠 */
    private var pageReady: CompletableDeferred<Unit>? = null

    /** 渲染失败只上报一次，避免错误风暴；每次新的整页装配尝试会复位 */
    private var errorReported = false

    /** 宿主处于后台时 WebView 暂停标记 */
    private var showPaused = false

    /**
     * 获取（惰性创建）页面 WebView，供 Compose AndroidView factory 使用。
     * 必须在主线程调用。
     */
    // 模板能力依赖 JS 执行与 JS 桥（AppBookInfo），属用户自定义脚本功能，必须开启
    @SuppressLint("SetJavaScriptEnabled")
    fun obtainWebView(context: Context): WebView {
        webView?.let { return it }
        val view = WebView(context)
        // 本 WebView 不经 WebViewPool 管理（见类注释），登记为外部活跃实例：
        // 池内最后一个 WebView 归还时不再全局 pauseTimers，否则本页的
        // 定时器（模板动画/书源脚本）会被永久暂停（书源 java.webView 归还即触发）
        WebViewPool.registerExternalWebView()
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
            ): Boolean = handleExternalUrl(request.url?.toString())

            // API 23 不会回调 WebResourceRequest 重载，需要旧签名兜底（minSdk 23 红线）
            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = handleExternalUrl(url)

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

            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail,
            ): Boolean {
                // 返回 true 表示宿主已处理，避免系统直接杀掉进程；随后走回退默认模板
                reportRenderError("render process gone")
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // 放行等待本次页面就绪的增量通知（见 awaitPageReady）
                pageReady?.complete(Unit)
            }
        }
        webView = view
        return view
    }

    /**
     * 安装 useweb 简介脚本依赖的 JS 桥（与 [io.legado.app.ui.book.info.BookIntroRenderer]
     * 的池化 WebView 一致）：`cache`（WebCacheManager）、`source`（书源对象）、
     * `java`（WebJsExtensions）。无书源时跳过（模板仍可用纯静态 HTML）。
     */
    private fun installSourceBridges(view: WebView) {
        val source = sourceProvider() ?: return
        runCatching {
            view.addJavascriptInterface(WebCacheManager, nameCache)
            view.addJavascriptInterface(source, nameSource)
            view.addJavascriptInterface(WebJsExtensions(source, activity, view), nameJava)
        }.onFailure {
            AppLog.put("AppTag.BookInfoHtmlRenderer install source bridges failed: ${it.message}")
        }
    }

    /**
     * 外链路由：http/https/mailto 等交给系统/内置路由，页内锚点、about:、
     * file:、data:、javascript: 等自身跳转不拦截（返回 false 交给 WebView）。
     */
    private fun handleExternalUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        if (lower.startsWith("#") ||
            lower.startsWith("about:") ||
            lower.startsWith("file:") ||
            lower.startsWith("data:") ||
            lower.startsWith("javascript:")
        ) {
            return false
        }
        runCatching { activity.openUrl(url) }
        return true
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
        // 每次新的装配尝试允许重新上报一次错误（否则首次失败回退后再换模板会静默失败）
        errorReported = false
        val html = DetailPageTemplateConfig.loadTemplateHtml(template)
        if (html.isNullOrBlank()) {
            reportRenderError("template html is blank: ${template.id}")
            return
        }
        try {
            val bookData = buildData()
            val pageHtml = assemblePage(html, bookData)
            lastLoadKey = loadKey
            // 用宿主 Activity 作为 WebView 上下文（factory 可能尚未执行）
            val view = obtainWebView(activity)
            // useweb 简介 iframe 内的脚本需要与原生简介一致的 JS 桥（cache/source/java）
            installSourceBridges(view)
            // 新一次导航开始：重置就绪门闩，装配后的补发与后续增量通知都等它放行
            val ready = CompletableDeferred<Unit>()
            pageReady = ready
            view.loadDataWithBaseURL(
                baseUrl(),
                pageHtml,
                "text/html",
                "utf-8",
                null,
            )
            // 等导航提交（onPageFinished）再补发，否则 evaluateJavascript 会执行在
            // 未提交的旧页面上被丢弃
            awaitPageReady(ready)
            // 装配期间到达的增量通知被丢弃过，这里补发一次（buildData 每次调用都
            // 重新读取 Activity 侧最新书籍状态，补发即最新数据）
            if (pendingDataUpdate) {
                pendingDataUpdate = false
                updateBookData(buildData)
            }
        } catch (e: CancellationException) {
            // 组合取消（切模板/换书/离开页面）不是渲染失败，必须继续向上传播，
            // 否则会误报"模板渲染失败"并覆盖用户刚切换的模板
            throw e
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
        // 页面尚未完成首次装配时忽略增量更新（刚组合的首帧 htmlDataVersion 会触发一次），
        // 但要记下"有更新到达"，装配完成后补发一次，否则装配耗时期间到达的详情数据
        // （如封面解析阻塞时加载完成的 useweb 简介）会永远丢失
        if (lastLoadKey == null) {
            pendingDataUpdate = true
            return
        }
        pendingDataUpdate = false
        try {
            // 页面导航未提交时 evaluateJavascript 会被丢弃，先等 onPageFinished
            awaitPageReady(pageReady)
            val json = encodeForScript(buildData())
            // 先更新 window.bookData 再回调模板（回调可抛错，不能阻断数据落地）
            view.evaluateJavascript(
                "(function(){var d=$json;window.bookData=d;" +
                    "try{if(typeof window.onBookDataChanged==='function'){window.onBookDataChanged(d);}}catch(e){}})();",
                null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.put("AppTag.BookInfoHtmlRenderer updateBookData failed: ${e.message}")
        }
    }

    /**
     * 等待页面导航提交（onPageFinished）。超时不再阻塞（页面装配异常时尽力而为，
     * 此后到达的增量通知仍会走正常路径）。
     */
    private suspend fun awaitPageReady(ready: CompletableDeferred<Unit>?) {
        if (ready == null) return
        try {
            withTimeout(10_000) { ready.await() }
        } catch (e: TimeoutCancellationException) {
            // 页面迟迟未就绪（装配异常等），放弃等待，尽力而为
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
            runCatching { view.removeJavascriptInterface(BRIDGE_NAME) }
            view.stopLoading()
            view.destroy()
        }
        if (webView != null) {
            WebViewPool.unregisterExternalWebView()
        }
        webView = null
        lastLoadKey = null
        errorReported = false
        pendingDataUpdate = false
        pageReady = null
        bridge.clearPending()
        showPaused = false
    }

    /** 宿主 onPause：暂停 WebView 渲染/定时器（后台堆叠的详情页不空转动画） */
    fun onHostPause() {
        if (webView != null && !showPaused) {
            showPaused = true
            webView?.onPause()
        }
    }

    /** 宿主 onResume：恢复 WebView */
    fun onHostResume() {
        if (webView != null && showPaused) {
            showPaused = false
            webView?.onResume()
        }
    }

    /** Activity onDestroy 时的最终释放 */
    fun destroy() = release()

    // ── 装配实现 ─────────────────────────────────────────────

    /**
     * 整页装配：占位符替换 → CSS 变量注入 → 简介按钮支持注入 → bookData 注入
     * （顺序无关，均为文本操作）。
     */
    private fun assemblePage(rawHtml: String, bookData: JSONObject): String {
        var html = replacePlaceholders(rawHtml, bookData)
        html = injectToHead(html, buildThemeCss())
        html = injectToHead(html, buildDataScript(bookData))
        html = injectToHead(html, buildIntroButtonSupport())
        return html
    }

    /**
     * 简介 `<button>名称@onclick:回调</button>` 按钮的统一支持。
     *
     * 组件模板经 TextViewTagHandler 把该写法渲染成带底色的可点击按钮，HTML 模板
     * 里同样的简介由 WebView 按原生 `<button>` 展示，按钮文本会带着原始伪协议
     * （如「查看评论@onclick:showCom()」）且点击无响应——这里注入一段与所有模板
     * 解耦的 CSS + JS：把含 `@onclick:` 的 button 元素替换为样式化元素（配色取
     * 注入的主题变量，与组件模板观感对齐），点击经 `AppBookInfo.onButtonClick`
     * 走与组件模板相同的书源回调；MutationObserver 兜住模板动态重渲染的简介。
     */
    private fun buildIntroButtonSupport(): String {
        val css = "<style id=\"app-intro-btn-style\">" +
            ".app-intro-btn{display:inline-block;margin:6px 8px 6px 0;padding:5px 14px;" +
            "border-radius:8px;background:var(--app-accent,#7c4dff);" +
            "color:var(--app-intro-btn-text,#fff);" +
            "font-size:.92em;font-weight:700;line-height:1.5;cursor:pointer;" +
            "-webkit-tap-highlight-color:transparent;-webkit-user-select:none;user-select:none;" +
            "vertical-align:middle;}</style>"
        val js = "<script id=\"app-intro-btn-script\">" +
            "(function(){" +
            "var SPLIT='@onclick:';" +
            "function accentText(){" +
            "try{var c=(getComputedStyle(document.documentElement).getPropertyValue('--app-accent')||'').trim();" +
            "var m=/^#([0-9a-fA-F]{6})$/.exec(c);if(!m)return '#fff';" +
            "var v=parseInt(m[1],16);var r=(v>>16)&255,g=(v>>8)&255,b=v&255;" +
            "return (r*299+g*587+b*114)/1000>=160?'#000':'#fff';}catch(e){return '#fff';}}" +
            "function toBtn(el){" +
            "var label=el.textContent||'';var i=label.indexOf(SPLIT);if(i<0)return;" +
            "var s=document.createElement('span');s.className='app-intro-btn';" +
            "s.textContent=label.substring(0,i).trim();" +
            "var click=label.substring(i+SPLIT.length).trim();" +
            "if(click)s.setAttribute('data-app-click',click);" +
            "el.parentNode.replaceChild(s,el);}" +
            "function scan(root){if(!root||!root.querySelectorAll)return;" +
            "var list=root.querySelectorAll('button');for(var i=0;i<list.length;i++)toBtn(list[i]);}" +
            "document.addEventListener('click',function(e){" +
            "var t=e.target;while(t&&t!==document.body){if(t.classList&&t.classList.contains('app-intro-btn'))break;t=t.parentNode;}" +
            "if(t&&t!==document.body){var click=t.getAttribute('data-app-click')||'';" +
            "var name=(t.textContent||'').trim();" +
            "try{if(window.AppBookInfo)window.AppBookInfo.onButtonClick(name,click);}catch(err){}}},true);" +
            "function start(){scan(document);" +
            "try{document.documentElement.style.setProperty('--app-intro-btn-text',accentText());}catch(e){}" +
            "try{new MutationObserver(function(muts){" +
            "for(var i=0;i<muts.length;i++){var added=muts[i].addedNodes;" +
            "for(var j=0;j<added.length;j++){var n=added[j];if(n.nodeType===1){toBtn(n);scan(n);}}}" +
            "}).observe(document.body,{childList:true,subtree:true});}catch(e){}}" +
            "if(document.readyState==='loading'){document.addEventListener('DOMContentLoaded',start);}" +
            "else{start();}})();</script>"
        return css + js
    }

    /**
     * `{{key}}` 纯文本替换：单次正则扫描（避免替换结果被二次替换），
     * 字符串 HTML 转义、数组以 ", " 连接、对象原样 JSON；未提供的 key 保留字面量。
     */
    private fun replacePlaceholders(html: String, bookData: JSONObject): String = PLACEHOLDER_REGEX.replace(html) { match ->
        val key = match.groupValues[1]
        when (val value = bookData.opt(key)) {
            null, JSONObject.NULL -> match.value
            is JSONArray -> (0 until value.length())
                .joinToString(", ") { escapeHtml(value.optString(it)) }
            is JSONObject -> value.toString()
            else -> escapeHtml(value.toString())
        }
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
    private fun buildDataScript(bookData: JSONObject): String = "<script id=\"app-book-data\">window.bookData=${encodeForScript(bookData)};</script>"

    /**
     * 把 JSON 编码为可安全嵌入 JS/HTML 的文本：`<` 转 `\u003c` 防止远程书目
     * 字段中的 `</script>` 提前闭合脚本注入任意 JS（并注意行分隔符转义）。
     */
    private fun encodeForScript(data: JSONObject): String = data.toString()
        .replace("<", "\\u003c")
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")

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
    private fun baseUrl(): String = "file://" + appCtx.filesDir.absolutePath + "/"

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private companion object {
        /** JS 桥对象名：模板内经 window.AppBookInfo 调用宿主能力 */
        const val BRIDGE_NAME = "AppBookInfo"

        /** 占位符正则：{{key}}，key 仅字母数字下划线 */
        val PLACEHOLDER_REGEX = Regex("\\{\\{([A-Za-z0-9_]+)\\}\\}")
    }
}
