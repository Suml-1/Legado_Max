package io.legado.app.ui.main.explore.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.explore.ExploreKindGridLayout
import io.legado.app.ui.widget.components.explore.packExploreKindCells

/**
 * 展开书源的分类区。
 *
 * 布局采用二维占格网格（[packExploreKindCells] + [ExploreKindGridLayout]）：
 * 每项权重 = 书源声明的行宽占比（`cols` 参数或 `flexBasisPercent`），按累计权重 ≤1 装箱断行，
 * `rows`（纵跨行数）声明后后续项绕开被占格子。0.24 / 0.25 稳定映射到 4 个每行、
 * 0.2 映射到 5 个每行、1/6 映射到 6 个每行，不存在整数 span 量化（round(6p) / round(24p)）的跳变。
 * 不再用 [io.legado.app.ui.widget.components.FlexWrapLayout] 的"精确基准宽 + 间距另加"口径——
 * 它会让 6×1/6 的声明行溢出成 5+5+2，四字分类名在 1/6 槽位里被截成省略号。
 *
 * 与 FlexWrapLayout 的其余消费方（「发现页管理」表单、分组展开弹窗）口径有意不同：
 * 那两处保留精确 flex 语义，分类区按 MD3 观感走占格网格。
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
    // 行计算消费 kind.style()，而 ExploreKind 的判等已覆盖 style，按 kinds 记忆是安全的
    val cells = remember(kinds) {
        packExploreKindCells(kinds) { it.type == ExploreKind.Type.html }
    }
    ExploreKindGridLayout(
        cells = cells,
        modifier = modifier
            .fillMaxWidth()
            // 不再加水平内边距：分类区的左右边缘与书源名行（外层 16dp）对齐，
            // 原来的额外 11dp 缩进会让分类区比标题行多缩一截（用户要求对齐侧边距）
            .padding(top = AppDimens.exploreKindsTopSpacing),
        horizontalSpacing = AppDimens.exploreKindGridSpacing,
        verticalSpacing = AppDimens.exploreKindGridSpacing,
    ) {
        kinds.forEach { kind ->
            // 每项包一层 Box，保证"一个分类项 = 恰好一个布局节点"（html 项在内容解析完成前
            // 可能一个节点都不发，直接用子项下标对齐 cells 会错位）；
            // propagateMinConstraints 让胶囊撑满分到的格子（Layout 固定宽约束透传下去）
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
