package io.legado.app.ui.widget.components.explore

import io.legado.app.data.entities.rule.ExploreKind
import kotlin.math.roundToInt

/**
 * 分类区加权网格的列数（行权重的归一化基准）。
 *
 * 取 24 而不是 MD3-main 的 6：span = round(maxSpan × flexBasisPercent) 的量化误差
 * 与列数成反比。6 列网格只能表达 1/2/3/6 个每行（span 6/3/2/1），表达不了 4 个每行——
 * 0.24 被 round 成 span 1（6 个每行，槽位只有声明的 2/3），0.25 被 round 成 span 2
 * （3 个每行），相邻取值映射到相差一倍的行容量。
 * 24 列下 0.24 / 0.25 都量化为 span 6 → 稳定的 4 个每行，单槽位宽度误差 ≤ 1/48 行宽，
 * 且每行分类数量随 flexBasisPercent 增大单调不增，不会出现跳变。
 */
internal const val EXPLORE_GRID_MAX_SPAN = 24

/**
 * 计算分类在 [maxSpan] 列加权网格中的行布局。
 *
 * 行容量映射规则（消费端用 `Row + weight(span)` 渲染，间距先从行宽扣除）：
 * - 每项 span = `round(maxSpan × flexBasisPercent)`，每行能放 `maxSpan / span` 个同声明项；
 *   例如 maxSpan = 24 时：1/6 → span 4（6 个/行），0.24/0.25 → span 6（4 个/行），
 *   0.5 → span 12（2 个/行），≥ 1 → 整行。
 * - `wrapBefore` 或 `flexBasisPercent >= 1` → 占满整行（span = maxSpan）
 * - `flexBasisPercent > 0` → 按上述量化（下限 1，上限 maxSpan）
 * - 未声明百分比时按 MD3-main 的默认档：`flexGrow > 0` → maxSpan/2，其余 → maxSpan/3
 *   （maxSpan = 6 时即 MD3-main 的 3 / 2，保持兼容）
 *
 * 不满 [maxSpan] 的行做 tailFill：同行 span 相同且多于一项时均匀扩展剩余列，
 * 否则扩给末项，保证行尾不留空列。
 *
 * @param fullRowAt 额外按整行处理的判定。发现页分类区用它让 html 项独占一行
 *   （对齐 View 版 html 容器 match_parent 的行为）；分类选择弹窗不需要，保持默认。
 */
internal fun calculateExploreKindRows(
    kinds: List<ExploreKind>,
    maxSpan: Int = EXPLORE_GRID_MAX_SPAN,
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
            style.layout_flexGrow > 0f -> maxSpan / 2
            else -> maxSpan / 3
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
