package io.legado.app.ui.widget.components.explore

import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.data.entities.rule.FlexChildStyle

/**
 * `cols` 参数允许的最大每行项数。
 *
 * 参考仓库 huajideshutiao/legado 上限为 4（12 列整数网格表达不了 5 个每行），
 * 本仓库用浮点权重装箱，任意 N 都能精确表达，上限放宽到 12 以兼容既有书源
 * （如 1/6 → 6 个每行），同时兜住 cols 异常大值导致的过小胶囊。
 */
internal const val EXPLORE_KIND_MAX_COLS = 12

/** 浮点权重装箱的累计容差：0.2×5 = 1.0000001 这类浮点尾差不触发提前断行 */
private const val ROW_WEIGHT_EPSILON = 1e-4f

/**
 * 计算分类在行权重网格中的行布局。
 *
 * 每项权重即其声明的行宽占比（和为 1 表示整行），按"累计权重 ≤ 1"装箱断行——
 * 与 flexbox 的断行语义一致，但渲染端用 `Row + weight(权重)` 分配槽位：
 * 间距从行宽中先扣除，不会像"精确基准宽 + 间距另加"那样让行溢出。
 *
 * 权重解析（按书源声明的 [FlexChildStyle]）：
 * - [fullRowAt] 命中、`wrapBefore` 或 `flexBasisPercent >= 1` → 1（整行）
 * - `cols`（对齐 huajideshutiao/legado 的参数，一行 N 项）→ `1/cols`，cols 取 1..[EXPLORE_KIND_MAX_COLS]
 * - `flexBasisPercent > 0` → 直接用声明的百分比做权重：
 *   每行能放 `floor(1/percent)` 个同声明项，0.24/0.25 都放 4 个、0.2 放 5 个、1/6 放 6 个；
 *   每行数量随 percent 增大单调不增，不存在整数 span 量化（round(6p) / round(24p)）的跳变
 * - 未声明时按 MD3-main 默认档：`flexGrow > 0` → 1/2，其余 → 1/3
 *
 * 不满 1 的行做 tailFill：同行权重相同且多于一项时均匀摊满，否则扩给末项，行尾不留空列。
 *
 * @param fullRowAt 额外按整行处理的判定。发现页分类区用它让 html 项独占一行
 *   （对齐 View 版 html 容器 match_parent 的行为）；分类选择弹窗不需要，保持默认。
 */
internal fun calculateExploreKindRows(
    kinds: List<ExploreKind>,
    fullRowAt: (ExploreKind) -> Boolean = { false },
): List<List<Pair<ExploreKind, Float>>> {
    fun weightOf(kind: ExploreKind): Float {
        val style = kind.style()
        return when {
            fullRowAt(kind) || style.layout_wrapBefore || style.layout_flexBasisPercent >= 1.0f -> 1f
            style.cols != null -> 1f / style.cols.coerceIn(1, EXPLORE_KIND_MAX_COLS)
            style.layout_flexBasisPercent > 0 -> style.layout_flexBasisPercent
            style.layout_flexGrow > 0f -> 0.5f
            else -> 1f / 3f
        }
    }

    val rows = mutableListOf<MutableList<Pair<ExploreKind, Float>>>()
    var currentRow = mutableListOf<Pair<ExploreKind, Float>>()
    var currentWeight = 0f

    // 尾部填充：均匀摊满或扩给末项，使行权重和为 1
    fun fillCurrentRowTail() {
        if (currentRow.isEmpty()) return
        val remain = 1f - currentWeight
        if (remain <= ROW_WEIGHT_EPSILON) return
        val allSameWeight = currentRow.map { it.second }.distinct().size == 1
        if (allSameWeight && currentRow.size > 1) {
            val addEach = remain / currentRow.size
            currentRow.indices.forEach { index ->
                val (kind, weight) = currentRow[index]
                currentRow[index] = kind to (weight + addEach)
            }
        } else {
            val (lastKind, lastWeight) = currentRow.last()
            currentRow[currentRow.lastIndex] = lastKind to (lastWeight + remain)
        }
        currentWeight = 1f
    }

    kinds.forEach { kind ->
        val style = kind.style()
        val weight = weightOf(kind)
        if ((style.layout_wrapBefore && currentRow.isNotEmpty()) ||
            (currentRow.isNotEmpty() && currentWeight + weight > 1f + ROW_WEIGHT_EPSILON)
        ) {
            fillCurrentRowTail()
            rows.add(currentRow)
            currentRow = mutableListOf()
            currentWeight = 0f
        }
        currentRow.add(kind to weight)
        currentWeight += weight
        if (currentWeight >= 1f - ROW_WEIGHT_EPSILON) {
            rows.add(currentRow)
            currentRow = mutableListOf()
            currentWeight = 0f
        }
    }
    if (currentRow.isNotEmpty()) {
        fillCurrentRowTail()
        rows.add(currentRow)
    }
    return rows
}
