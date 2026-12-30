package io.legado.app.ui.book.info.compose

import android.widget.HorizontalScrollView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.R
import io.legado.app.help.config.DetailSectionKey
import io.legado.app.ui.widget.LabelsBar

/**
 * 信息块（原 BookInfoInfoSection）：书名与标签条 + 信息行组，按模板声明的 key 顺序渲染。
 *
 * 分组容器与原布局同源：连续的 [DetailSectionKey.NAME]/[DetailSectionKey.KINDS]
 * 落在书名容器（padding 10/8/10/3），其余信息行落在行组容器（padding 8/8/8），
 * 外层容器（padding 8/8/8）保持原状，默认模板下与重构前外观逐像素一致。
 * 模板里书名/标签条与信息行被打散时按连续段各自成组渲染。
 *
 * @param keys 模板中可见且属于信息块的 section key，按模板顺序
 */
@Composable
internal fun DetailInfoBlock(
    keys: List<DetailSectionKey>,
    spec: BookInfoLayoutSpec,
    state: BookInfoUiState,
    actions: BookInfoActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
    ) {
        val nameKeys = keys.takeWhile { it == DetailSectionKey.NAME || it == DetailSectionKey.KINDS }
        val lineKeys = keys.drop(nameKeys.size)
        if (nameKeys.isNotEmpty()) {
            // 书名与标签条（原内层 LinearLayout，padding 10/8/10/3）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 3.dp),
            ) {
                nameKeys.forEach { key ->
                    when (key) {
                        DetailSectionKey.NAME -> BookInfoNameRow(
                            spec = spec,
                            name = state.name,
                            onNameClick = actions.onNameClick,
                            onNameLongClick = actions.onNameLongClick,
                        )
                        else -> if (state.kinds.isNotEmpty()) {
                            BookInfoKindsRow(
                                spec = spec,
                                kinds = state.kinds,
                                onKindClick = actions.onKindClick,
                                onKindLongClick = actions.onKindLongClick,
                            )
                        }
                    }
                }
            }
        }
        if (lineKeys.isNotEmpty()) {
            // 信息行组（原内层 LinearLayout，padding 8/8/8）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
            ) {
                lineKeys.forEach { key -> DetailInfoLineRow(key, spec, state, actions) }
            }
        }
    }
}

/** 书名行：可横向滚动（原 HorizontalScrollView），内容居中 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BookInfoNameRow(
    spec: BookInfoLayoutSpec,
    name: String,
    onNameClick: () -> Unit,
    onNameLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.ifEmpty { stringResource(R.string.book_name) },
            modifier = Modifier
                .padding(bottom = spec.nameBottomPadding)
                // 原 TextView 无背景可点，无 ripple；indication = null 保持一致
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onNameClick,
                    onLongClick = onNameLongClick,
                ),
            fontSize = spec.nameTextSize,
            color = colorResource(R.color.primaryText),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 标签条：复用 View 版 LabelsBar，外观与点击/长按行为不变 */
@Composable
internal fun BookInfoKindsRow(
    spec: BookInfoLayoutSpec,
    kinds: List<String>,
    onKindClick: (String) -> Unit,
    onKindLongClick: (String) -> Boolean,
    modifier: Modifier = Modifier,
) {
    var labelsBar by remember { mutableStateOf<LabelsBar?>(null) }
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            modifier = Modifier.padding(bottom = spec.kindsBottomPadding),
            factory = { ctx ->
                HorizontalScrollView(ctx).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(LabelsBar(ctx).also { labelsBar = it })
                }
            },
        )
    }
    labelsBar?.let { bar ->
        LaunchedEffect(kinds, onKindClick, onKindLongClick) {
            bar.setLabels(kinds, onKindClick, onKindLongClick)
        }
    }
}

/**
 * 单条信息行，按模板 section key 分发内容与交互。
 *
 * 行自身的业务可见性（webFile 无目录行、未加书架无标签行、阅读时长双开关等）
 * 由 [BookInfoUiState] 对应字段驱动，与模板的显隐声明叠加生效；
 * 图标/文案/尾部操作与迁移前的 [BookInfoInfoRows] 保持一一对应。
 */
@Composable
internal fun DetailInfoLineRow(
    key: DetailSectionKey,
    spec: BookInfoLayoutSpec,
    state: BookInfoUiState,
    actions: BookInfoActions,
) {
    when (key) {
        DetailSectionKey.NAME -> BookInfoNameRow(
            spec = spec,
            name = state.name,
            onNameClick = actions.onNameClick,
            onNameLongClick = actions.onNameLongClick,
        )
        DetailSectionKey.KINDS -> if (state.kinds.isNotEmpty()) {
            BookInfoKindsRow(
                spec = spec,
                kinds = state.kinds,
                onKindClick = actions.onKindClick,
                onKindLongClick = actions.onKindLongClick,
            )
        }
        DetailSectionKey.AUTHOR -> InfoRow(
            spec = spec,
            iconRes = R.drawable.ic_author,
            iconDescRes = R.string.author,
            text = state.authorText,
            onTextClick = actions.onAuthorClick,
            onTextLongClick = actions.onAuthorLongClick,
        )
        DetailSectionKey.SOURCE -> InfoRow(
            spec = spec,
            iconRes = R.drawable.ic_web_outline,
            iconDescRes = R.string.origin_format,
            text = state.originText,
            onTextClick = actions.onOriginClick,
            trailing = {
                BookInfoAccentChip(
                    text = stringResource(R.string.change_origin),
                    modifier = Modifier.padding(start = 8.dp),
                    horizontalPadding = spec.chipHorizontalPadding,
                    onClick = actions.onChangeSourceClick,
                )
            },
        )
        DetailSectionKey.LASTED -> InfoRow(
            spec = spec,
            iconRes = R.drawable.ic_book_last,
            iconDescRes = R.string.read_dur_progress,
            text = state.lastedText,
        )
        DetailSectionKey.GROUP -> InfoRow(
            spec = spec,
            iconRes = R.drawable.ic_groups,
            iconDescRes = R.string.read_dur_progress,
            text = state.groupText,
            trailing = {
                BookInfoAccentChip(
                    text = stringResource(R.string.change_group),
                    modifier = Modifier.padding(start = 8.dp),
                    horizontalPadding = spec.chipHorizontalPadding,
                    onClick = actions.onChangeGroupClick,
                )
            },
        )
        DetailSectionKey.TAGS -> if (state.tagRowVisible) {
            InfoRow(
                spec = spec,
                iconRes = R.drawable.ic_label,
                iconDescRes = R.string.set_book_tag,
                text = state.tagText,
                trailing = {
                    BookInfoAccentChip(
                        text = stringResource(R.string.set_book_tag),
                        modifier = Modifier.padding(start = 8.dp),
                        horizontalPadding = spec.chipHorizontalPadding,
                        onClick = actions.onSetTagClick,
                    )
                },
            )
        }
        DetailSectionKey.TOC -> if (state.tocRowVisible) {
            InfoRow(
                spec = spec,
                iconRes = R.drawable.ic_folder_open,
                iconDescRes = R.string.read_dur_progress,
                text = state.tocText,
                trailing = {
                    BookInfoAccentChip(
                        text = stringResource(R.string.view_toc),
                        modifier = Modifier.padding(start = 8.dp),
                        horizontalPadding = spec.chipHorizontalPadding,
                        onClick = actions.onOpenTocClick,
                    )
                },
            )
        }
        DetailSectionKey.READ_RECORD -> if (state.readRecordRowVisible) {
            InfoRow(
                spec = spec,
                iconRes = R.drawable.ic_history,
                iconDescRes = R.string.book_read_record,
                text = state.readRecordText,
                onTextClick = actions.onReadRecordClick,
                trailing = {
                    BookInfoAccentChip(
                        text = stringResource(R.string.view_read_record),
                        modifier = Modifier.padding(start = 8.dp),
                        horizontalPadding = spec.chipHorizontalPadding,
                        onClick = actions.onReadRecordClick,
                    )
                },
            )
        }
        else -> Unit
    }
}

/**
 * 信息行：图标（tint tv_text_summary）+ 单行省略文本 + 尾部插槽。
 * 图标用 sp 转尺寸是为了复刻原布局 sp 尺寸随字体缩放的行为；
 * 竖屏行内垂直居中，横屏按原布局顶对齐。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun InfoRow(
    spec: BookInfoLayoutSpec,
    @DrawableRes iconRes: Int,
    @StringRes iconDescRes: Int,
    text: String,
    modifier: Modifier = Modifier,
    onTextClick: (() -> Unit)? = null,
    onTextLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val density = LocalDensity.current
    val iconSize = with(density) { spec.iconSize.toDp() }
    val iconEndPadding = with(density) { spec.iconEndPadding.toDp() }
    val textInteractionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = spec.rowVerticalPadding, bottom = spec.rowVerticalPadding),
        verticalAlignment = if (spec.rowCenterAligned) {
            Alignment.CenterVertically
        } else {
            Alignment.Top
        },
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = stringResource(iconDescRes),
            colorFilter = ColorFilter.tint(colorResource(R.color.tv_text_summary)),
            modifier = Modifier
                .size(iconSize)
                .padding(end = iconEndPadding),
        )
        Text(
            text = text,
            modifier = Modifier
                .weight(1f)
                .padding(start = spec.rowTextStartPadding)
                .then(
                    if (onTextClick != null || onTextLongClick != null) {
                        // 原 TextView 无背景可点，无 ripple；indication = null 保持一致
                        Modifier.combinedClickable(
                            interactionSource = textInteractionSource,
                            indication = null,
                            onClick = { onTextClick?.invoke() },
                            onLongClick = { onTextLongClick?.invoke() },
                        )
                    } else {
                        Modifier
                    },
                ),
            fontSize = spec.rowTextSize,
            color = colorResource(R.color.tv_text_summary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = BookInfoViewTextStyle,
        )
        trailing?.invoke()
    }
}
