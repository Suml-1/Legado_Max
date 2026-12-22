package io.legado.app.ui.main.explore.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.explore.ExploreKindGridLayout
import io.legado.app.ui.widget.components.explore.LocalExploreKindChipPadding
import io.legado.app.ui.widget.components.explore.exploreCellWidthPx
import io.legado.app.ui.widget.components.explore.packExploreKindCells
import kotlin.math.roundToInt

/**
 * 展开书源的分类区。
 *
 * 布局采用二维占格网格（[packExploreKindCells] + [ExploreKindGridLayout]）：
 * - 声明了 `cols` / `flexBasisPercent` 的项：权重 = 声明的行宽占比（0.24/0.25→每行 4 个、
 *   0.2→每行 5 个、1/6→每行 6 个，每行数量随百分比增大单调不增）；
 * - 未声明样式的项：不再固定 1/3 或 `flexGrow` 1/2，而是按实际显示文案测量自然宽度装箱，
 *   每行几个由内容决定；`flexGrow` 只负责吸收行内剩余空间（没有 flexGrow 时行尾留白）；
 * - `rows`（纵跨行数）声明后后续项绕开被占格子。
 * 不再用 [io.legado.app.ui.widget.components.FlexWrapLayout] 的"精确基准宽 + 间距另加"口径——
 * 它会让 6×1/6 的声明行溢出成 5+5+2，四字分类名在 1/6 槽位里被截成省略号。
 *
 * 与 FlexWrapLayout 的其余消费方（「发现页管理」表单、分组展开弹窗）口径有意不同：
 * 那两处保留精确 flex 语义，分类区走占格网格。
 */
@Composable
internal fun ExploreKindsContent(
    modifier: Modifier = Modifier,
    sourceUrl: String,
    kindsState: ExploreKindsState,
    controller: ExploreKindsController,
    actions: ExploreSourceActions,
) {
    val kinds = kindsState.kinds
    if (kinds.isEmpty()) return
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val typography = MaterialTheme.typography
    // 未声明样式项的自然内容宽度（px）：按各类型实际显示文案用 bodyMedium 测量
    val contentWidths = remember(kinds, density, typography) {
        kinds.map { kind -> estimateKindContentWidth(kind, textMeasurer, typography.bodyMedium, density) }
    }
    val naturalWidths = remember(contentWidths) { contentWidths.map { it.naturalPx } }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            // 不再加水平内边距：分类区的左右边缘与书源名行（外层 16dp）对齐，
            // 原来的额外 11dp 缩进会让分类区比标题行多缩一截（用户要求对齐侧边距）
            .padding(top = AppDimens.exploreKindsTopSpacing),
    ) {
        val rowWidthPx = constraints.maxWidth
        val gapPxFloat = with(density) { AppDimens.exploreKindGridSpacing.toPx() }
        val gapPx = gapPxFloat.roundToInt()
        val maxPadPx = with(density) { AppDimens.exploreKindHorizontalPadding.toPx() }
        // 内容定宽的权重 = (自然宽 + 项间距) / 行宽：行内各格的格宽恰好等于自然宽 + 间距
        val cells = remember(kinds, naturalWidths, rowWidthPx, gapPxFloat) {
            packExploreKindCells(
                kinds = kinds,
                autoWeightAt = { index, _ ->
                    if (rowWidthPx <= 0) 1f else (naturalWidths[index] + gapPxFloat) / rowWidthPx
                },
                fullRowAt = { it.type == ExploreKind.Type.html },
            )
        }
        // 胶囊左右内边距自适应：格子有富余给满 8dp，5/6 列窄槽按 (格宽 - 文字宽)/2 收窄，不挤占文字
        val chipPaddings = remember(kinds, contentWidths, cells, rowWidthPx, gapPx, maxPadPx) {
            kinds.mapIndexed { index, _ ->
                val textPx = contentWidths[index].chipTextPx
                val cell = cells.getOrNull(index)
                if (textPx <= 0f || cell == null) {
                    AppDimens.exploreKindHorizontalPadding
                } else {
                    val drawn = exploreCellWidthPx(cell, rowWidthPx, gapPx).toFloat()
                    val padPx = ((drawn - textPx) / 2f).coerceIn(0f, maxPadPx)
                    with(density) { padPx.toDp() }
                }
            }
        }
        ExploreKindGridLayout(
            cells = cells,
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = AppDimens.exploreKindGridSpacing,
            verticalSpacing = AppDimens.exploreKindGridSpacing,
        ) {
            kinds.forEachIndexed { index, kind ->
                // 每项包一层 Box，保证"一个分类项 = 恰好一个布局节点"（html 项在内容解析完成前
                // 可能一个节点都不发，直接用子项下标对齐 cells 会错位）；
                // propagateMinConstraints 让胶囊撑满分到的格子（Layout 固定宽约束透传下去）
                CompositionLocalProvider(LocalExploreKindChipPadding provides chipPaddings[index]) {
                    Box(propagateMinConstraints = true) {
                        ExploreKindItem(
                            kind = kind,
                            sourceUrl = sourceUrl,
                            controller = controller,
                            actions = actions,
                        )
                    }
                }
            }
        }
    }
}

/** 分类项内容宽度：参与装箱的自然宽度 + 胶囊文字宽度（用于自适应水平内边距，非胶囊类为 0） */
private data class KindContentWidth(
    val naturalPx: Float,
    val chipTextPx: Float,
)

/**
 * 估算未声明样式分类项的自然内容宽度（px），口径对应各自组件的实际显示内容：
 * - url/button：标题文字 + 两侧最大水平内边距
 * - toggle：标记符 + 标题 + 两侧最大水平内边距
 * - select：标题 + 值间距 + 当前值 + 下拉图标 + 左右内边距
 * - text：标题（提示文案）+ 左右内边距
 * - html：整行处理，不参与内容定宽
 */
private fun estimateKindContentWidth(
    kind: ExploreKind,
    textMeasurer: TextMeasurer,
    textStyle: TextStyle,
    density: Density,
): KindContentWidth {
    fun textWidth(text: String): Float =
        if (text.isEmpty()) 0f else textMeasurer.measure(text, textStyle).size.width.toFloat()
    val hPad = with(density) { AppDimens.exploreKindHorizontalPadding.toPx() }
    val densityValue = density.density
    return when (kind.type) {
        ExploreKind.Type.html -> KindContentWidth(0f, 0f)
        ExploreKind.Type.toggle -> {
            val chars = kind.charsOrDefault()
            val mark = kind.default ?: chars.firstOrNull().orEmpty()
            val text = textWidth(mark + kind.title)
            KindContentWidth(text + hPad * 2, text)
        }
        ExploreKind.Type.select -> {
            val chars = kind.charsOrDefault()
            val value = (kind.default ?: chars.firstOrNull()).orEmpty()
            KindContentWidth(
                naturalPx = textWidth(kind.title) +
                    AppDimens.exploreSelectValueSpacing.value * densityValue +
                    textWidth(value) +
                    AppDimens.exploreTitleIconSize.value * densityValue +
                    hPad * 2,
                chipTextPx = 0f,
            )
        }
        ExploreKind.Type.text -> KindContentWidth(textWidth(kind.title) + hPad * 2, 0f)
        else -> {
            val text = textWidth(kind.title)
            KindContentWidth(text + hPad * 2, text)
        }
    }
}

/** 按分类类型分发到对应的交互组件（分类区与新版发现的"发现页管理"表单共用） */
@Composable
internal fun ExploreKindItem(
    kind: ExploreKind,
    sourceUrl: String,
    controller: ExploreKindsController,
    actions: ExploreSourceActions,
    onSelected: ((String) -> Unit)? = null,
    onFormChanged: (() -> Unit)? = null,
) {
    when (kind.type) {
        ExploreKind.Type.url -> ExploreKindActionChip(
            kind = kind,
            sourceUrl = sourceUrl,
            controller = controller,
            onClick = {
                val url = kind.url.orEmpty()
                if (kind.title.startsWith(ERROR_KIND_PREFIX)) {
                    actions.onShowError(url)
                } else {
                    actions.onOpenExplore(sourceUrl, kind.title, url)
                }
            },
        )

        ExploreKind.Type.button -> ExploreKindActionChip(
            kind = kind,
            sourceUrl = sourceUrl,
            controller = controller,
            onClick = {
                kind.action?.takeIf { it.isNotBlank() }?.let {
                    controller.evalAction(sourceUrl, it, kind.title)
                }
            },
        )

        ExploreKind.Type.toggle -> ExploreKindToggleChip(
            kind = kind,
            sourceUrl = sourceUrl,
            controller = controller,
            onFormChanged = onFormChanged,
        )

        ExploreKind.Type.text -> ExploreKindTextField(
            kind = kind,
            sourceUrl = sourceUrl,
            controller = controller,
            onFormChanged = onFormChanged,
        )

        ExploreKind.Type.select -> ExploreKindSelectField(
            kind = kind,
            sourceUrl = sourceUrl,
            controller = controller,
            onSelected = onSelected,
        )

        ExploreKind.Type.html -> ExploreHtmlContent(
            kind = kind,
            sourceUrl = sourceUrl,
            controller = controller,
            onShowPhoto = actions.onShowPhoto,
        )

        else -> Unit
    }
}

/** 书源规则求值失败时，分类标题会带这个前缀，内容放在 `url` 上 */
private const val ERROR_KIND_PREFIX = "ERROR:"
