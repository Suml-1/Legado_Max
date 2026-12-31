package io.legado.app.ui.book.info.compose

import android.view.View
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.lib.theme.accentColor
import io.legado.app.ui.book.info.BookInfoViewModel
import io.legado.app.ui.book.search.SearchAdapter
import io.legado.app.utils.setEdgeEffectColor

/**
 * 作者其他作品区（原 ll_author_other_works，默认 gone）。
 *
 * 列表复用 View 版 SearchAdapter + item_search 布局（外观一致优先），
 * 嵌在可滚动内容里与原版一样关闭自身嵌套滚动。
 */
@Composable
fun BookInfoAuthorOtherWorksSection(
    state: BookInfoUiState,
    worksAdapter: SearchAdapter,
    actions: BookInfoActions,
    modifier: Modifier = Modifier,
) {
    if (!state.authorOtherWorksVisible) {
        return
    }
    val worksState = state.authorOtherWorksState
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp)
                .height(48.dp)
                .padding(start = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.book_author_other_works),
                modifier = Modifier.weight(1f),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = colorResource(R.color.primaryText),
            )
            // 原 ImageButton 32dp、内边距 5dp、tint tv_text_summary
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clickable(
                        enabled = worksState !is BookInfoViewModel.AuthorOtherWorksState.Loading,
                        onClick = actions.onAuthorOtherWorksRefresh,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_refresh_black_24dp),
                    contentDescription = stringResource(R.string.refresh),
                    colorFilter = ColorFilter.tint(colorResource(R.color.tv_text_summary)),
                    modifier = Modifier
                        .size(32.dp)
                        .padding(5.dp),
                )
            }
        }
        when (val current = worksState) {
            is BookInfoViewModel.AuthorOtherWorksState.Success -> {
                LaunchedEffect(current) {
                    worksAdapter.setItems(current.books)
                }
                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    factory = { ctx ->
                        RecyclerView(ctx).apply {
                            layoutManager = LinearLayoutManager(ctx)
                            adapter = worksAdapter
                            itemAnimator = null
                            isNestedScrollingEnabled = false
                            overScrollMode = View.OVER_SCROLL_NEVER
                            setEdgeEffectColor(ctx.accentColor)
                        }
                    },
                )
            }

            else -> {
                LaunchedEffect(worksState) {
                    worksAdapter.setItems(emptyList())
                }
                Text(
                    text = when (worksState) {
                        is BookInfoViewModel.AuthorOtherWorksState.Error ->
                            stringResource(R.string.book_author_other_works_error, worksState.message)
                        BookInfoViewModel.AuthorOtherWorksState.Loading ->
                            stringResource(R.string.book_author_other_works_loading)
                        BookInfoViewModel.AuthorOtherWorksState.Empty ->
                            stringResource(R.string.book_author_other_works_empty)
                        else -> stringResource(R.string.book_author_other_works_idle)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .padding(top = 6.dp, bottom = 6.dp),
                    fontSize = 13.sp,
                    color = colorResource(R.color.tv_text_summary),
                )
            }
        }
    }
}
