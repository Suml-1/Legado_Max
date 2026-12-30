package io.legado.app.ui.book.info.compose

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.book.info.BookIntroRenderer
import io.legado.app.ui.book.search.SearchAdapter

/**
 * 书籍详情页 Compose 主体（View 体系迁移）。
 *
 * 竖屏：下拉刷新 + 弧形头部封面 + 信息 + 简介 + 作者其他作品 + 底部操作栏，
 * 对应原 activity_book_info.xml；
 * 横屏：左栏（封面 + 信息）+ 竖分隔线 + 右栏（简介独立滚动 + 底部操作栏），
 * 对应原 layout-land/activity_book_info.xml，无下拉刷新、无弧形、无作者其他作品。
 * 宿主布局中的 bg_book 模糊底图、遮罩与 View 版 TitleBar 保持不变。
 */
@Composable
fun BookInfoScreen(
    state: BookInfoUiState,
    worksAdapter: SearchAdapter,
    introRenderer: BookIntroRenderer,
    actions: BookInfoActions,
    modifier: Modifier = Modifier,
) {
    val isLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    if (isLandscape) {
        BookInfoScreenLandscape(
            spec = BookInfoLandscapeSpec,
            state = state,
            introRenderer = introRenderer,
            actions = actions,
            modifier = modifier,
        )
    } else {
        BookInfoScreenPortrait(
            spec = BookInfoPortraitSpec,
            state = state,
            worksAdapter = worksAdapter,
            introRenderer = introRenderer,
            actions = actions,
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookInfoScreenPortrait(
    spec: BookInfoLayoutSpec,
    state: BookInfoUiState,
    worksAdapter: SearchAdapter,
    introRenderer: BookIntroRenderer,
    actions: BookInfoActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val scrollState = rememberScrollState()
            val scrollAreaHeight = maxHeight
            // 原版 SwipeRefreshLayout 的 onRefresh 回调里会立刻 isRefreshing = false，
            // 转圈的视觉反馈由目录行的"加载中"文案承担，这里保持同样的行为
            PullToRefreshBox(
                isRefreshing = false,
                onRefresh = actions.onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState),
                ) {
                    BookInfoHeaderSection(
                        book = state.book,
                        coverVersion = state.coverVersion,
                        onCoverClick = actions.onCoverClick,
                        onCoverLongClick = actions.onCoverLongClick,
                        onCoverLoadFinish = actions.onCoverLoadFinish,
                    )
                    // 原布局 NoChildScrollNestedScrollView 的 fillViewport：内容不足一屏时
                    // 用背景色填满剩余区域（对应原 v_spacer_bottom）
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.background)
                            .heightIn(
                                min = (scrollAreaHeight - BookInfoHeaderTotalHeight)
                                    .coerceAtLeast(0.dp),
                            ),
                    ) {
                        BookInfoInfoSection(spec = spec, state = state, actions = actions)
                        BookInfoIntroSection(book = state.book, renderer = introRenderer)
                        BookInfoAuthorOtherWorksSection(
                            state = state,
                            worksAdapter = worksAdapter,
                            actions = actions,
                        )
                    }
                }
            }
        }
        // 原布局的 1px 分隔线（物理像素）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(with(LocalDensity.current) { 1.toDp() })
                .background(colorResource(R.color.bg_divider_line)),
        )
        BookInfoBottomBar(state = state, actions = actions)
    }
}

@Composable
private fun BookInfoScreenLandscape(
    spec: BookInfoLayoutSpec,
    state: BookInfoUiState,
    introRenderer: BookIntroRenderer,
    actions: BookInfoActions,
    modifier: Modifier = Modifier,
) {
    // 对应原 layout-land 布局：左栏封面+信息（可滚），1dp 竖分隔线，右栏简介+底部操作栏。
    // 旧版 upBgColorScheme 会 llInfo.setBackgroundColor(backgroundColor) 把标题栏以下整块
    // 铺成主题背景色（横屏下模糊底图不可见），这里在根容器铺同样的背景保持观感一致
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(start = 8.dp, top = 8.dp, end = 8.dp),
        ) {
            // 封面卡片（居中，底边距 8dp）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = spec.coverBottomPadding),
                contentAlignment = Alignment.Center,
            ) {
                BookInfoCoverCard(
                    spec = spec,
                    book = state.book,
                    coverVersion = state.coverVersion,
                    onCoverClick = actions.onCoverClick,
                    onCoverLongClick = actions.onCoverLongClick,
                    onCoverLoadFinish = actions.onCoverLoadFinish,
                )
            }
            Column(Modifier.fillMaxWidth().padding(8.dp)) {
                BookInfoNameRow(
                    spec = spec,
                    name = state.name,
                    onNameClick = actions.onNameClick,
                    onNameLongClick = actions.onNameLongClick,
                )
                if (state.kinds.isNotEmpty()) {
                    BookInfoKindsRow(
                        spec = spec,
                        kinds = state.kinds,
                        onKindClick = actions.onKindClick,
                        onKindLongClick = actions.onKindLongClick,
                    )
                }
                BookInfoInfoRows(spec = spec, state = state, actions = actions)
            }
        }
        // 原 1dp 竖分隔线（marginVertical 16dp）
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .padding(vertical = 16.dp)
                .width(1.dp)
                .background(colorResource(R.color.bg_divider_line)),
        )
        Column(
            modifier = Modifier
                .weight(1.5f)
                .fillMaxHeight(),
        ) {
            // 右栏简介独立滚动（原 scroll_view_r）
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                BookInfoIntroSection(book = state.book, renderer = introRenderer)
            }
            BookInfoBottomBar(state = state, actions = actions)
        }
    }
}
