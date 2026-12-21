package io.legado.app.ui.main.explore.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.explore.EXPLORE_GRID_MAX_SPAN
import io.legado.app.ui.widget.components.explore.calculateExploreKindRows

/**
 * 展开书源的分类区。
 *
 * 布局采用 MD3-main 的加权网格（[calculateExploreKindRows]），但归一化列数取
 * [EXPLORE_GRID_MAX_SPAN]（24）而非 MD3 的 6：书源声明的 `flexBasisPercent` 量化成
 * 整数 span，列距从行宽中先扣除再按 `weight(span)` 分配；24 列分辨率下 0.24 / 0.25
 * 这类相邻声明都稳定映射到 4 个每行，不会像 6 列网格那样在 6 个 / 3 个之间跳变。
 * 不再用 [io.legado.app.ui.widget.components.FlexWrapLayout] 的"精确基准宽 + 间距另加"口径——
 * 它会让 6×1/6 的声明行溢出成 5+5+2，四字分类名在 1/6 槽位里被截成省略号。
 *
 * 与 FlexWrapLayout 的其余消费方（「发现页管理」表单、分组展开弹窗）口径有意不同：
 * 那两处保留精确 flex 语义，分类区按 MD3 观感走 span 网格。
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
    val kindRows = remember(kinds) {
        calculateExploreKindRows(kinds) { it.type == ExploreKind.Type.html }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            // 不再加水平内边距：分类区的左右边缘与书源名行（外层 16dp）对齐，
            // 原来的额外 11dp 缩进会让分类区比标题行多缩一截（用户要求对齐侧边距）
            .padding(top = AppDimens.exploreKindsTopSpacing),
        verticalArrangement = Arrangement.spacedBy(AppDimens.exploreKindGridSpacing),
    ) {
        kindRows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppDimens.exploreKindGridSpacing),
            ) {
                rowItems.forEach { (kind, span) ->
                    // propagateMinConstraints 让分类项撑满分到的格子（weight 的分配语义）
                    Box(
                        modifier = Modifier.weight(span.toFloat()),
                        propagateMinConstraints = true,
                    ) {
                        ExploreKindItem(
                            kind = kind,
                            sourceUrl = sourceUrl,
                            controller = controller,
                            actions = actions,
                        )
                    }
                }
                // 填充剩余列（对齐效果；行计算已含 tailFill，这里通常不会触发）
                val totalSpan = rowItems.sumOf { it.second }
                if (totalSpan < EXPLORE_GRID_MAX_SPAN) {
                    Spacer(modifier = Modifier.weight((EXPLORE_GRID_MAX_SPAN - totalSpan).toFloat()))
                }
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
