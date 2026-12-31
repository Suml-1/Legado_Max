package io.legado.app.ui.book.info.compose

import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.ui.book.info.BookIntroRenderer

/**
 * 简介区。
 *
 * 纯文本（含空简介占位）用 Compose Text（SelectionContainer 对应原 textIsSelectable）；
 * `<usehtml>` / `<md>` / `<useweb>` 三种复杂模式经 AndroidView 挂载 BookIntroRenderer
 * 的 View 渲染管线（Spannable + GlideImageGetter / Markwon / 池化 WebView），行为不变。
 *
 * @param fontSize 简介字号，来自详情页模板的 introFontSize
 * @param bookVersion 书籍数据版本（BookInfoUiState.bookVersion）。bookData 发射的
 *   Book 可能是同一实例原地更新（如发现进详情页时 intro 从列表快照变为 `<useweb>`），
 *   引用判等会让本函数被强跳过策略跳过、简介停留在列表数据；该参数按值比较打破跳过。
 */
@Composable
fun BookInfoIntroSection(
    book: Book?,
    bookVersion: Int,
    renderer: BookIntroRenderer,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    val intro = book?.getDisplayIntro()
    val isComplexMode = intro != null &&
        (
            intro.startsWith("<useweb>") ||
                intro.startsWith("<usehtml>") ||
                intro.startsWith("<md>")
            )
    if (isComplexMode) {
        var container by remember { mutableStateOf<FrameLayout?>(null) }
        AndroidView(
            modifier = modifier.fillMaxWidth(),
            factory = { ctx ->
                FrameLayout(ctx).also { container = it }
            },
        )
        container?.let { target ->
            val currentBook = book ?: return@let
            LaunchedEffect(intro) {
                renderer.render(target, currentBook)
            }
        }
    } else {
        // 切回纯文本时清理可能残留的内联 WebView（对应原版 showBookIntro 的 destroyWeb 分支）
        LaunchedEffect(Unit) {
            renderer.destroyWeb()
        }
        BookInfoIntroText(
            text = intro ?: stringResource(R.string.book_intro),
            fontSize = fontSize,
            modifier = modifier,
        )
    }
}

/** 纯文本简介，对应原 view_book_intro.xml 的 ScrollTextView（14sp secondaryText、minHeight 48dp、上边距 8dp） */
@Composable
internal fun BookInfoIntroText(
    text: String,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    SelectionContainer {
        Text(
            text = text,
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            fontSize = fontSize,
            // 还原原 TextView 的排版：行距取字号 1.17 倍（Paint.fontMetrics 自然行高）、
            // 字距为 0——不设的话会继承 M3 默认档位的 24sp 行距与 0.5sp 字距，
            // 与重构前 View 版简介观感差距明显
            lineHeight = fontSize * 1.17f,
            letterSpacing = 0.sp,
            color = colorResource(R.color.secondaryText),
        )
    }
}
