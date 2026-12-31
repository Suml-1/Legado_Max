package io.legado.app.ui.rss.source.debug

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.WebCacheManager
import io.legado.app.help.webView.PooledWebView
import io.legado.app.help.webView.Scope
import io.legado.app.help.webView.WebJsExtensions
import io.legado.app.help.webView.WebJsExtensions.Companion.basicJs
import io.legado.app.help.webView.WebJsExtensions.Companion.nameBasic
import io.legado.app.help.webView.WebJsExtensions.Companion.nameCache
import io.legado.app.help.webView.WebJsExtensions.Companion.nameJava
import io.legado.app.help.webView.WebJsExtensions.Companion.nameSource
import io.legado.app.help.webView.WebViewPool
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.utils.longSnackbar
import io.legado.app.utils.openUrl
import io.legado.app.utils.startActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * 订阅源调试预览状态。
 *
 * @param title 面板标题，已包含「预览: 」前缀
 * @param url 源 URL，同时作为 HTML 渲染的 baseURL
 * @param html 启动页 / 描述规则 / 内容页的源码；源 URL 预览为 null
 * @param sourceKey 用于查源对象并绑定 JS 桥
 */
data class RssPreviewState(
    val title: String,
    val url: String,
    val html: String?,
    val sourceKey: String,
)

/** 加载结果：成功只带预览所需数据，失败只标记状态（异常已写 AppLog，不向用户暴露堆栈）。 */
private sealed interface RssPreviewLoadResult {
    data class Success(
        val url: String,
        val html: String?,
        val headerMap: Map<String, String>,
        val source: BaseSource?,
    ) : RssPreviewLoadResult

    data object Failed : RssPreviewLoadResult
}

/**
 * 订阅源调试四个预览共用的底部面板：统一壳内嵌池化 WebView。
 *
 * 加载路径对齐 [io.legado.app.ui.widget.dialog.BottomWebViewDialog]：
 * html 非空直接渲染源码，html 为空时按 AnalyzeUrl 解析后的 URL 加载。
 * 只保留预览所需的最小 JS 桥（java/source/cache/basic），不做全屏、文件选择与配置切换。
 */
@Composable
fun RssPreviewSheet(
    state: RssPreviewState,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? AppCompatActivity
    // 加载态 / 失败态与 WebView 必须同高：若加载完成时内容高度突变，锚点会在 show() 动画期间变化，
    // Material3 SheetState.currentValue 会停在 Hidden，导致整个弹窗的拖拽手势被禁用（拖不动）。
    val previewHeight = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.height.toDp() * AppDimens.RSS_PREVIEW_WEB_HEIGHT_RATIO
    }
    val result by produceState<RssPreviewLoadResult?>(initialValue = null, key1 = state) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val source = appDb.bookSourceDao.getBookSource(state.sourceKey)
                    ?: appDb.rssSourceDao.getByKey(state.sourceKey)
                    ?: throw NoStackTraceException("no find source")
                val analyzeUrl = AnalyzeUrl(state.url, source = source, coroutineContext = coroutineContext)
                val html = if (state.html == null && analyzeUrl.isSimpleGetRequest()) {
                    null
                } else {
                    val loaded = state.html ?: analyzeUrl.getStrResponseAwait().body
                    if (loaded.isNullOrEmpty()) throw NoStackTraceException("html is NullOrEmpty")
                    loaded
                }
                RssPreviewLoadResult.Success(analyzeUrl.url, html, analyzeUrl.headerMap, source)
            }.getOrElse { e ->
                AppLog.put("订阅源预览加载失败: ${state.url}", e)
                RssPreviewLoadResult.Failed
            }
        }
    }

    AppModalBottomSheet(
        show = true,
        onDismissRequest = onDismiss,
        title = state.title,
        enableContentScroll = false,
    ) {
        when (val loadResult = result) {
            null -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(previewHeight),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
            }

            RssPreviewLoadResult.Failed -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(previewHeight),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = stringResource(R.string.unknown_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            is RssPreviewLoadResult.Success -> RssPreviewWebView(
                result = loadResult,
                activity = activity,
                onDismiss = onDismiss,
                height = previewHeight,
            )
        }
    }
}

@Composable
private fun RssPreviewWebView(
    result: RssPreviewLoadResult.Success,
    activity: AppCompatActivity?,
    onDismiss: () -> Unit,
    height: Dp,
) {
    key(result) {
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .height(height),
            factory = { containerContext: Context ->
                val pooled = WebViewPool.acquire(containerContext, Scope.GLOBAL)
                val webView = pooled.realWebView
                // 网页区域起手时独占手势，阻止祖先 sheet 的 anchoredDraggable 跟着滑动；
                // 触摸事件仍交回 WebView（返回 false），网页自身滚动不受影响。
                webView.setOnTouchListener { v, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> v.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                // 统一壳是 surface 底色，WebView 白底会突兀；HTML 自带背景时仍以 HTML 为准
                webView.setBackgroundColor(Color.TRANSPARENT)
                val originalUserAgent = webView.settings.userAgentString
                webView.tag = PreviewWebViewTag(pooled, originalUserAgent)
                webView.webViewClient = PreviewWebViewClient(activity)
                webView.addJavascriptInterface(PreviewJsInterface(onDismiss), nameBasic)
                result.source?.let { source ->
                    webView.addJavascriptInterface(WebCacheManager, nameCache)
                    webView.addJavascriptInterface(source, nameSource)
                    webView.addJavascriptInterface(WebJsExtensions(source, activity, webView), nameJava)
                }
                result.headerMap.entries
                    .firstOrNull { it.key.equals(AppConst.UA_NAME, ignoreCase = true) }
                    ?.value
                    ?.let { webView.settings.userAgentString = it }
                if (result.html == null) {
                    webView.loadUrl(result.url, result.headerMap)
                } else {
                    webView.loadDataWithBaseURL(result.url, result.html, "text/html", "utf-8", result.url)
                }
                webView
            },
            onRelease = { webView: WebView ->
                val tag = webView.tag as? PreviewWebViewTag
                // 池化 WebView 归还前撤掉本面板注入的接口与 UA，避免污染其他场景的复用实例
                listOf(nameBasic, nameCache, nameSource, nameJava).forEach {
                    webView.removeJavascriptInterface(it)
                }
                webView.settings.userAgentString = tag?.originalUserAgent
                tag?.pooled?.let { WebViewPool.release(it) }
                webView.tag = null
            },
        )
    }
}

/** 绑定在池化 WebView 上、归还时需要还原的现场信息。 */
private data class PreviewWebViewTag(
    val pooled: PooledWebView,
    val originalUserAgent: String?,
)

/** 预览面板的 URL 分发与基础脚本注入，对齐 BottomWebViewDialog 的 scheme 处理。 */
private class PreviewWebViewClient(
    private val activity: AppCompatActivity?,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val uri = request?.url ?: return true
        return when (uri.scheme) {
            "http", "https" -> false
            "legado", "yuedu" -> {
                activity?.startActivity<OnLineImportActivity> { data = uri }
                true
            }

            else -> {
                activity?.findViewById<View>(android.R.id.content)
                    ?.longSnackbar(R.string.jump_to_another_app, R.string.confirm) {
                        activity.openUrl(uri)
                    }
                true
            }
        }
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        view?.evaluateJavascript(basicJs, null)
    }

    @SuppressLint("WebViewClientOnReceivedSslError")
    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
        handler?.proceed()
    }
}

/** 供 basicJs 里的 window.close / 屏幕方向锁定调用；预览不支持全屏，方向锁定空实现。 */
@Suppress("unused")
private class PreviewJsInterface(
    onDismiss: () -> Unit,
) {
    private val onDismissRef = WeakReference(onDismiss)
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onCloseRequested() {
        onDismissRef.get()?.let { mainHandler.post(it) }
    }

    @JavascriptInterface
    fun lockOrientation(orientation: String) = Unit
}
