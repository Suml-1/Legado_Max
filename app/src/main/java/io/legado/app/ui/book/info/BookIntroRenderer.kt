package io.legado.app.ui.book.info

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.textclassifier.TextClassifier
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import io.legado.app.R
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.help.GlideImageGetter
import io.legado.app.help.InnerBrowserLinkResolver
import io.legado.app.help.TextViewTagHandler
import io.legado.app.help.WebCacheManager
import io.legado.app.help.webView.PooledWebView
import io.legado.app.help.webView.Scope
import io.legado.app.help.webView.WebJsExtensions
import io.legado.app.help.webView.WebJsExtensions.Companion.buildUseWebInjection
import io.legado.app.help.webView.WebJsExtensions.Companion.nameCache
import io.legado.app.help.webView.WebJsExtensions.Companion.nameJava
import io.legado.app.help.webView.WebJsExtensions.Companion.nameSource
import io.legado.app.help.webView.WebJsExtensions.Companion.wrapUseWebHtml
import io.legado.app.help.webView.WebViewPool
import io.legado.app.help.webView.WebViewPool.installInlineContentRefitOnTouch
import io.legado.app.help.webView.WebViewPool.prepareForInlineContent
import io.legado.app.help.webView.WebViewPool.scheduleInlineContentFit
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.ui.widget.text.ScrollTextView
import io.legado.app.utils.dpToPx
import io.legado.app.utils.longSnackbar
import io.legado.app.utils.openUrl
import io.legado.app.utils.setHtml
import io.legado.app.utils.setMarkdown
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.image.glide.GlideImagesPlugin
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 书籍简介的 View 渲染管线，从 BookInfoActivity.showBookIntro 原样抽出，
 * 供 Compose 版简介区（BookInfoIntroSection）经 AndroidView 复用：
 *
 * - `<usehtml>`：Spannable + GlideImageGetter + TextViewTagHandler
 * - `<md>`：Markwon（链接走内置浏览器）
 * - `<useweb>`：池化 WebView + JS 注入
 * - 纯文本简介由 Compose Text 渲染，不经过这里（切回纯文本时调用 [destroyWeb] 清理）
 *
 * 复用同一份逻辑而不是复制两份，是为了保证三种复杂模式的行为与原版完全一致
 * （图片点击/长按、jsLib 缓存、内联 WebView 的装配与释放）。
 *
 * @param activity 宿主 Activity（lifecycle/lifecycleScope/showDialogFragment 均来自它）
 * @param getBookSource 取当前书源（图片加载、JS 注入用），随 ViewModel 状态实时取
 * @param onImageClick 简介内图片点击回调（原版路由到 viewModel.onButtonClick）
 * @param snackbarAnchor Snackbar 锚点（原版为页面根布局）
 */
class BookIntroRenderer(
    private val activity: AppCompatActivity,
    private val getBookSource: () -> BookSource?,
    private val getBookUrl: () -> String?,
    private val onImageClick: (name: String, click: String) -> Unit,
    private val snackbarAnchor: View,
) {

    private var initIntroView = false
    private var pooledWebView: PooledWebView? = null

    /** 当前渲染容器，内联 WebView 的 refit 回调用它触发 requestLayout */
    private var introContainer: FrameLayout? = null

    private val introTextView: ScrollTextView by lazy {
        initIntroView = true
        // inflate 传一个空 FrameLayout 仅为生成 match_parent 的 LayoutParams，与原版
        // inflate(R.layout.view_book_intro, tvIntroContainer, false) 的效果一致
        val view = LayoutInflater.from(activity)
            .inflate(R.layout.view_book_intro, FrameLayout(activity), false) as ScrollTextView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            view.revealOnFocusHint = false
        }
        view
    }

    private val imgAvailableWidth by lazy {
        introTextView.width - introTextView.paddingLeft - introTextView.paddingRight - 8.dpToPx() // 8是为了文字对齐额外的右边距
    }
    private var initGetter = false
    private val glideImageGetter by lazy {
        initGetter = true
        GlideImageGetter(
            activity,
            introTextView,
            activity.lifecycle,
            imgAvailableWidth,
            getBookSource()?.bookSourceUrl,
        )
    }

    private val textViewTagHandler by lazy {
        TextViewTagHandler(object : TextViewTagHandler.OnButtonClickListener {
            override fun onButtonClick(name: String, click: String) {
                onImageClick("info button $name", click)
            }
        })
    }

    /** 简介文本控件；未初始化时为 null（dispatchTouchEvent 判断选区清理用） */
    val currentIntroTextView: ScrollTextView?
        get() = if (initIntroView) introTextView else null

    /** Compose 侧挂载渲染结果（三种复杂模式共用一个容器，按模式切换内容） */
    fun render(container: FrameLayout, book: Book) {
        introContainer = container
        val intro = book.getDisplayIntro()
        if (intro?.startsWith("<useweb>") == true) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 8) {
                introTextView.text = intro
                container.removeAllViews()
                container.addView(introTextView)
                return
            }
            val rawHtml = intro.substring(8, lastIndex)
            val source = getBookSource()
            // wrapUseWebHtml 会同步拼装 jsLib，URL 未命中缓存时内部 runBlocking 会阻塞主线程
            // 因此先切 IO 拼装，完成后回主线程做 WebView 装配 + loadDataWithBaseURL
            activity.lifecycleScope.launch {
                val html = withContext(IO) { wrapUseWebHtml(rawHtml, source) }
                bindUseWebIntro(container, html, source)
            }
            return
        }
        // Compose 侧的容器是 AndroidView factory 每次进入组合新建的 FrameLayout，
        // 不能假设 introTextView 已在其中（原 View 版同一容器可复用，此处的条件挂载
        // 会导致 usehtml/md → 纯文本 → 复杂模式来回切换时简介整块消失），
        // 因此非 useweb 路径每次都无条件重挂，顺带清理可能残留的内联 WebView
        destroyWeb()
        container.removeAllViews()
        container.addView(introTextView)
        if (intro.isNullOrBlank()) {
            return
        }
        val tvIntro = introTextView
        if (intro.startsWith("<usehtml>")) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 9) {
                tvIntro.text = intro
                return
            }
            val html = intro.substring(9, lastIndex)
            tvIntro.setHtml(
                html,
                glideImageGetter,
                textViewTagHandler,
                imgOnLongClickListener = { source ->
                    activity.showDialogFragment(PhotoDialog(source, getBookSource()?.bookSourceUrl))
                },
                imgOnClickListener = { click ->
                    onImageClick("info image", click)
                },
            )
        } else if (intro.startsWith("<md>")) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 4) {
                tvIntro.text = intro
                return
            }
            val mark = intro.substring(4, lastIndex)
            activity.lifecycleScope.launch {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    tvIntro.setTextClassifier(TextClassifier.NO_OP)
                }
                val context = activity as Context
                val markwon: Markwon
                val markdown = withContext(IO) {
                    markwon = Markwon.builder(context)
                        .usePlugin(object : io.noties.markwon.AbstractMarkwonPlugin() {
                            override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                                builder.linkResolver(InnerBrowserLinkResolver)
                            }
                        })
                        .usePlugin(
                            GlideImagesPlugin.create(
                                Glide.with(context)
                                    .applyDefaultRequestOptions(
                                        RequestOptions()
                                            .override(imgAvailableWidth)
                                            .encodeQuality(88),
                                    ),
                            ),
                        )
                        .usePlugin(HtmlPlugin.create())
                        .usePlugin(TablePlugin.create(context))
                        .build()
                    markwon.toMarkdown(mark)
                }
                tvIntro.setMarkdown(
                    markwon,
                    markdown,
                    imgOnLongClickListener = { source ->
                        activity.showDialogFragment(PhotoDialog(source, getBookSource()?.bookSourceUrl))
                    },
                )
            }
        } else {
            tvIntro.text = intro
        }
    }

    /**
     * 主线程执行 useweb 简介的 WebView 装配与内容加载。
     *
     * 前置假设：html 已经在 IO 线程拼装完成（参考 [render] 的 <useweb> 分支），
     * 本方法内不再触碰 SharedJsScope 相关的同步接口，避免主线程重新陷入 runBlocking。
     */
    private fun bindUseWebIntro(container: FrameLayout, html: String, source: BookSource?) {
        val pooledWebView = this.pooledWebView ?: let {
            val pooledWebView = WebViewPool.acquire(activity, Scope.INLINE)
            val webView = pooledWebView.realWebView
            webView.onResume()
            prepareForInlineContent(webView)
            installInlineContentRefitOnTouch(webView) {
                container.requestLayout()
            }
            webView.webViewClient = CustomWebViewClient(source)
            webView.addJavascriptInterface(WebCacheManager, nameCache)
            source?.let {
                webView.addJavascriptInterface(it as BaseSource, nameSource)
                val webJsExtensions = WebJsExtensions(it, activity, webView)
                webView.addJavascriptInterface(webJsExtensions, nameJava)
            }
            pooledWebView
        }
        val webView = pooledWebView.realWebView
        prepareForInlineContent(webView)
        installInlineContentRefitOnTouch(webView) {
            introContainer?.requestLayout()
        }
        if (initIntroView || this.pooledWebView == null) {
            initIntroView = false
            this.pooledWebView = pooledWebView
            container.removeAllViews()
        }
        (webView.parent as? ViewGroup)?.removeView(webView)
        container.addView(webView)
        val bookUrl = getBookUrl()
            ?.takeIf { it.startsWith("http", true) }
            ?.substringBefore(",")
        webView.loadDataWithBaseURL(bookUrl, html, "text/html", "utf-8", bookUrl)
    }

    private inner class CustomWebViewClient(
        private val source: BaseSource?,
    ) : WebViewClient() {
        private val jsStr = buildUseWebInjection(source)
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
        ): Boolean {
            request?.let {
                val uri = it.url
                return when (uri.scheme) {
                    "http", "https" -> false
                    "legado", "yuedu" -> {
                        activity.startActivity<OnLineImportActivity> {
                            data = uri
                        }
                        true
                    }

                    else -> {
                        snackbarAnchor.longSnackbar(R.string.jump_to_another_app, R.string.confirm) {
                            activity.openUrl(uri)
                        }
                        true
                    }
                }
            }
            return true
        }
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            view?.evaluateJavascript(jsStr, null)
        }
        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            view?.let {
                scheduleInlineContentFit(it, afterLayout = {
                    introContainer?.requestLayout()
                })
            }
        }
    }

    /** GlideImageGetter 生命周期（原版 onStart/onStop/onDestroy 桥接） */
    fun start() {
        if (initGetter) {
            glideImageGetter.start()
        }
    }

    fun stop() {
        if (initGetter) {
            glideImageGetter.stop()
        }
    }

    fun clear() {
        if (initGetter) {
            glideImageGetter.clear()
        }
    }

    fun destroyWeb() {
        pooledWebView?.let { WebViewPool.release(it) }
        pooledWebView = null
    }
}
