package io.legado.app.ui.widget.components.explore

import io.legado.app.data.entities.rule.ExploreKind
import kotlin.math.roundToInt

/**
 * 计算分类在 [maxSpan] 列加权网格中的行布局，对标 MD3-main `ExploreKindLayout.calculateExploreKindRows`。
 *
 * span 判定按书源声明的 [io.legado.app.data.entities.rule.FlexChildStyle]：
 * - `wrapBefore` 或 `flexBasisPercent >= 1` → 占满整行（span = maxSpan）
 * - `flexBasisPercent > 0` → `round(maxSpan × percent)`，把书源的百分比声明量化成整数列
 * - `flexGrow > 0` → 3 列
 * - 其余 → 2 列
 *
 * 不满 [maxSpan] 的行做 tailFill：同行 span 相同且多于一项时均匀扩展剩余列，
 * 否则扩给末项，保证行尾不留空列。
 *
 * 渲染端必须用 `Row + weight(span)` 消费：间距从行宽中先扣除再按 span 分配，
 * "精确基准宽 + 间距另加"的口径（FlexWrapLayout）会让 6×1/6 的行溢出成 5+5+2，
 * 四字分类名在 1/6 槽位里被截断。
 *
 * @param fullRowAt 额外按整行处理的判定。发现页分类区用它让 html 项独占一行
 *   （对齐 View 版 html 容器 match_parent 的行为）；分类选择弹窗不需要，保持默认。
 */
internal fun calculateExploreKindRows(
    kinds: List<ExploreKind>,
    maxSpan: Int = 6,
    fullRowAt: (ExploreKind) -> Boolean = { false },
): List<List<Pair<ExploreKind, Int>>> {
    val rows = mutableListOf<MutableList<Pair<ExploreKind, Int>>>()
    var currentRow = mutableListOf<Pair<ExploreKind, Int>>()
    var currentSpan = 0

    // 尾部填充：均匀扩展或尾部扩展以填满 maxSpan
    fun fillCurrentRowTail() {
        if (currentRow.isEmpty()) return
        val remain = maxSpan - currentSpan
        if (remain <= 0) return
        val allSameSpan = currentRow.map { it.second }.distinct().size == 1
        if (allSameSpan && currentRow.size > 1) {
            val addEach = remain / currentRow.size
            var extra = remain % currentRow.size
            currentRow.indices.forEach { index ->
                val (kind, span) = currentRow[index]
                val add = addEach + if (extra > 0) {
                    extra -= 1
                    1
                } else {
                    0
                }
                currentRow[index] = kind to (span + add)
            }
        } else {
            val (lastKind, lastSpan) = currentRow.last()
            currentRow[currentRow.lastIndex] = lastKind to (lastSpan + remain)
        }
        currentSpan += remain
    }

    kinds.forEach { kind ->
        val style = kind.style()
        val span = when {
            fullRowAt(kind) || style.layout_wrapBefore || style.layout_flexBasisPercent >= 1.0f -> maxSpan
            style.layout_flexBasisPercent > 0 -> (maxSpan * style.layout_flexBasisPercent).roundToInt()
                .coerceIn(1, maxSpan)
            style.layout_flexGrow > 0f -> 3
            else -> 2
        }
        if ((style.layout_wrapBefore && currentRow.isNotEmpty()) || (currentSpan + span > maxSpan)) {
            fillCurrentRowTail()
            rows.add(currentRow)
            currentRow = mutableListOf()
            currentSpan = 0
        }
        currentRow.add(kind to span)
        currentSpan += span
        if (currentSpan >= maxSpan) {
            rows.add(currentRow)
            currentRow = mutableListOf()
            currentSpan = 0
        }
    }
    if (currentRow.isNotEmpty()) {
        fillCurrentRowTail()
        rows.add(currentRow)
    }
    return rows
}
