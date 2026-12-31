package io.legado.app.ui.book.info.html

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.ui.book.info.compose.BookInfoUiState
import org.json.JSONObject

/**
 * HTML 模板渲染页（Compose 接线）。
 *
 * 整个滚动内容区（含底部操作栏区域）替换为模板整页——模板负责自己的
 * "阅读/加书架"按钮等全部观感；TitleBar 仍由 Activity 的 View 壳提供。
 *
 * 装配时序：
 * - [BookInfoHtmlRenderer.loadPage] 按（模板 id + 文档指纹 + bookUrl）装配，
 *   等待书籍数据到达（book != null 且 bookUrl 变化）后才首次整页加载；
 * - 书籍数据变化（bookData/chapterList/阅读时长等 UiState 更新经
 *   [BookInfoUiState.htmlDataVersion] 汇总）时经
 *   [BookInfoHtmlRenderer.updateBookData] 调模板的 window.onBookDataChanged 增量通知；
 * - WebView 生命周期归组合所有：离开组合（切回 COMPOSE/模板回退）时
 *   AndroidView 的 onRelease 调 [BookInfoHtmlRenderer.release] 销毁 WebView。
 *
 * @param template HTML 类型模板
 * @param renderer 引擎实例（Activity 持有）
 * @param state 详情页 UiState（只用 book 与 htmlDataVersion）
 * @param buildBookData 书籍数据构建（Activity 侧提供，内部切 IO）
 */
@Composable
fun BookInfoHtmlPage(
    template: DetailPageTemplate,
    renderer: BookInfoHtmlRenderer,
    state: BookInfoUiState,
    buildBookData: suspend () -> JSONObject,
    modifier: Modifier = Modifier,
) {
    val bookUrl = state.book?.bookUrl
    AndroidView(
        factory = { renderer.obtainWebView(it) },
        modifier = modifier.fillMaxSize(),
        onRelease = { renderer.release() },
    )
    // 整页装配：模板切换或换书时重新 load；书籍数据未到达前不装配（避免空数据闪一遍）
    LaunchedEffect(template.id, template.assetPath, template.html, bookUrl) {
        val url = bookUrl ?: return@LaunchedEffect
        renderer.loadPage(template, url, buildBookData)
    }
    // 数据增量通知：Activity 侧更新书籍相关 UiState 时 bump htmlDataVersion
    LaunchedEffect(state.htmlDataVersion) {
        renderer.updateBookData(buildBookData)
    }
}
