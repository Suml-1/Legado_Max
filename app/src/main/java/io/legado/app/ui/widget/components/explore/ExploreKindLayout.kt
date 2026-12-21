package io.legado.app.ui.widget.components.explore

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.data.entities.rule.FlexChildStyle
import kotlin.math.roundToInt

/**
 * `cols` 参数允许的最大每行项数。
 *
 * 参考仓库 huajideshutiao/legado 上限为 4（12 列整数网格表达不了 5 个每行），
 * 本仓库用浮点权重装箱，任意 N 都能精确表达，上限放宽到 12 以兼容既有书源
 * （如 1/6 → 6 个每行），同时兜住 cols 异常大值导致的过小胶囊。
 */
internal const val EXPLORE_KIND_MAX_COLS = 12

/** `rows` 参数允许的最大纵跨行数，兜住书源异常大值导致的高度爆炸 */
internal const val EXPLORE_KIND_MAX_ROWS = 12

/** 浮点权重装箱的累计容差：0.2×5 = 1.0000001 这类浮点尾差不触发提前换行 */
private const val ROW_WEIGHT_EPSILON = 1e-4f

/**
 * 分类项在网格中的占位。
 *
 * @param row 起始网格行
 * @param col 行内起始位置（0..1 的行宽占比）
 * @param weight 行宽占比（1 = 整行）
 * @param rowSpan 纵向跨几行（`style.rows`，默认 1）
 */
internal data class ExploreKindCell(
    val row: Int,
    val col: Float,
    val weight: Float,
    val rowSpan: Int,
)

/**
 * 给分类清单计算二维占格（对齐 huajideshutiao/legado `GridPackLayout.packGridCells` 的思路，
 * 但用浮点列宽替代 12 列整数网格，任意每行个数都能精确表达）。
 *
 * 权重（行宽占比）解析，按书源声明的 [FlexChildStyle]：
 * - [fullRowAt] 命中、`wrapBefore` 或 `flexBasisPercent >= 1` → 1（整行）
 * - `cols`（一行 N 项）→ `1/cols`，cols 取 1..[EXPLORE_KIND_MAX_COLS]
 * - `flexBasisPercent > 0` → 直接用百分比做权重：每行能放 `floor(1/percent)` 个同声明项，
 *   0.24/0.25 都放 4 个、0.2 放 5 个、1/6 放 6 个，每行数量随 percent 增大单调不增
 * - 未声明时按 MD3-main 默认档：`flexGrow > 0` → 1/2，其余 → 1/3
 *
 * 纵跨（`rows`）占位规则：光标 (行, 列) 只前进不回退；先按 `[col, col+weight)` 检查
 * 所跨各行的已占区间，被占则跳到冲突区间末尾，行尾放不下就换行；
 * 占位的行数抬到下方，后续项绕开被占格子。`wrapBefore` 强制换到下一行。
 *
 * 只有整行都没有纵跨项的网格行才做 tailFill（同行同权重均匀摊满，否则扩给末项）；
 * 被纵跨项穿过/起始的行保持声明宽度、右侧留白——扩宽可能压到跨行项占用的列。
 */
internal fun packExploreKindCells(
    kinds: List<ExploreKind>,
    fullRowAt: (ExploreKind) -> Boolean = { false },
): List<ExploreKindCell> {
    if (kinds.isEmpty()) return emptyList()
    // 每个网格行已占区间（[start, end) 行宽占比），rowSpan > 1 时用来绕开被占列
    val occupied = mutableListOf<MutableList<Pair<Float, Float>>>()
    fun rowIntervals(r: Int): MutableList<Pair<Float, Float>> {
        while (occupied.size <= r) occupied.add(mutableListOf())
        return occupied[r]
    }
    val cells = mutableListOf<ExploreKindCell>()
    var cursorRow = 0
    var cursorCol = 0f

    kinds.forEach { kind ->
        val style = kind.style()
        val weight = weightOf(kind, fullRowAt)
        val rowSpan = style.rows.coerceIn(1, EXPLORE_KIND_MAX_ROWS)
        if (style.layout_wrapBefore && (cursorCol > ROW_WEIGHT_EPSILON || rowIntervals(cursorRow).isNotEmpty())) {
            cursorRow++
            cursorCol = 0f
        }
        // 找能容纳 [cursorCol, cursorCol + weight) 的起始位置
        while (true) {
            if (cursorCol + weight > 1f + ROW_WEIGHT_EPSILON) {
                cursorRow++
                cursorCol = 0f
                continue
            }
            var blockedEnd = -1f
            for (r in cursorRow until cursorRow + rowSpan) {
                for ((start, end) in rowIntervals(r)) {
                    if (cursorCol < end - ROW_WEIGHT_EPSILON &&
                        start < cursorCol + weight - ROW_WEIGHT_EPSILON &&
                        end > blockedEnd
                    ) {
                        blockedEnd = end
                    }
                }
            }
            if (blockedEnd < 0f) break
            cursorCol = blockedEnd
        }
        for (r in cursorRow until cursorRow + rowSpan) {
            rowIntervals(r).add(cursorCol to (cursorCol + weight))
        }
        cells.add(ExploreKindCell(cursorRow, cursorCol, weight, rowSpan))
        cursorCol += weight
        if (cursorCol >= 1f - ROW_WEIGHT_EPSILON) {
            cursorRow++
            cursorCol = 0f
        }
    }
    return tailFillPlainRows(cells)
}

/** 权重（行宽占比）；整行判定的优先级与 KDoc 一致 */
private fun weightOf(kind: ExploreKind, fullRowAt: (ExploreKind) -> Boolean): Float {
    val style = kind.style()
    return when {
        fullRowAt(kind) || style.layout_wrapBefore || style.layout_flexBasisPercent >= 1.0f -> 1f
        style.cols != null -> 1f / style.cols.coerceIn(1, EXPLORE_KIND_MAX_COLS)
        style.layout_flexBasisPercent > 0 -> style.layout_flexBasisPercent
        style.layout_flexGrow > 0f -> 0.5f
        else -> 1f / 3f
    }
}

/** 只对没有纵跨项的普通行做 tailFill，使其权重和为 1（行尾不留空列） */
private fun tailFillPlainRows(cells: MutableList<ExploreKindCell>): List<ExploreKindCell> {
    if (cells.isEmpty()) return cells
    val rowCount = cells.maxOf { it.row + it.rowSpan }
    val result = cells.toMutableList()
    for (r in 0 until rowCount) {
        val touchesSpan = result.any { it.rowSpan > 1 && r >= it.row && r < it.row + it.rowSpan }
        if (touchesSpan) continue
        val indices = result.indices.filter { result[it].row == r }
        if (indices.isEmpty()) continue
        val total = indices.sumOf { result[it].weight.toDouble() }.toFloat()
        val remain = 1f - total
        if (remain <= ROW_WEIGHT_EPSILON) continue
        val allSameWeight = indices.map { result[it].weight }.distinct().size == 1
        if (allSameWeight && indices.size > 1) {
            // 均匀摊满必须同步重排这一行的 col：否则前一项扩宽后会压到后一项的起始位置
            // （如哔哩哔哩 0.4×2 的行，两项各扩到 0.5 但第二项 col 仍停在 0.4 → 重叠 0.1 行宽）
            val ordered = indices.sortedBy { result[it].col }
            val addEach = remain / ordered.size
            var cursor = 0f
            ordered.forEach { i ->
                val cell = result[i]
                val newWeight = cell.weight + addEach
                result[i] = cell.copy(col = cursor, weight = newWeight)
                cursor += newWeight
            }
        } else {
            val i = indices.maxByOrNull { result[it].col } ?: indices.last()
            val cell = result[i]
            result[i] = cell.copy(weight = cell.weight + remain)
        }
    }
    return result
}

/**
 * 按 [packExploreKindCells] 的占格结果摆放内容。
 *
 * 列边界用 `width × 占比` 取整，间距以半间距内缩进各自格子（首尾贴边）；
 * 行高由"跨到该行的项的自然高 + 行距"求解。
 *
 * 纵跨项（`rows > 1`）拉伸填满跨行总高（对齐 huajideshutiao/legado GridPackLayout 的 FILL 语义）：
 * 它的行高贡献用 maxIntrinsicHeight 预估（只对纵跨项取 intrinsic——普通项直接测量，
 * 避开 html/WebView 这类 AndroidView intrinsic 不可靠的风险），求解完行高后再以
 * 固定跨行高度测量；intrinsic 不可用（≤0）时退回自然高度顶对齐，保证不会量成 0 高。
 *
 * 内容节点个数必须与 [cells] 一一对应（调用方用 Box 包一层，避免内容暂缺导致节点错位）。
 */
@Composable
internal fun ExploreKindGridLayout(
    cells: List<ExploreKindCell>,
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = 0.dp,
    verticalSpacing: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier) { measurables, constraints ->
        val width = constraints.maxWidth
        val count = minOf(measurables.size, cells.size)
        val hGap = horizontalSpacing.roundToPx()
        val vGap = verticalSpacing.roundToPx()
        val halfGap = hGap / 2
        fun colX(x: Float): Int = (width * x).roundToInt()

        val lefts = IntArray(count)
        val widths = IntArray(count)
        for (i in 0 until count) {
            val cell = cells[i]
            val leftEdge = colX(cell.col)
            val rightEdge = colX(cell.col + cell.weight)
            val insetStart = if (cell.col > ROW_WEIGHT_EPSILON) halfGap else 0
            val insetEnd = if (cell.col + cell.weight < 1f - ROW_WEIGHT_EPSILON) halfGap else 0
            lefts[i] = leftEdge + insetStart
            widths[i] = (rightEdge - leftEdge - insetStart - insetEnd).coerceAtLeast(0)
        }
        // 单次测量：普通项直接测量取自然高；纵跨项先用 intrinsic 高度预估参与行高求解，
        // 行高求解后再按"跨行总高"固定高度测量（每个 measurable 只允许测一次）
        val placeables = arrayOfNulls<androidx.compose.ui.layout.Placeable>(count)
        val naturalHeights = IntArray(count)
        val stretchable = BooleanArray(count)
        for (i in 0 until count) {
            val cell = cells[i]
            val intrinsic = if (cell.rowSpan > 1) {
                measurables[i].maxIntrinsicHeight(widths[i]).coerceAtLeast(0)
            } else {
                0
            }
            if (cell.rowSpan > 1 && intrinsic > 0) {
                stretchable[i] = true
                naturalHeights[i] = intrinsic + vGap
            } else {
                val placeable = measurables[i].measure(
                    Constraints(
                        minWidth = widths[i],
                        maxWidth = widths[i],
                        minHeight = 0,
                        maxHeight = constraints.maxHeight,
                    )
                )
                placeables[i] = placeable
                naturalHeights[i] = placeable.height + vGap
            }
        }
        val rowCount = cells.subList(0, count).maxOfOrNull { it.row + it.rowSpan } ?: 0
        val rowY = IntArray(rowCount + 1)
        for (r in 1..rowCount) {
            var boundary = rowY[r - 1]
            for (i in 0 until count) {
                val cell = cells[i]
                if (cell.row + cell.rowSpan == r) {
                    boundary = maxOf(boundary, rowY[cell.row] + naturalHeights[i])
                }
            }
            rowY[r] = boundary
        }
        for (i in 0 until count) {
            if (!stretchable[i]) continue
            val cell = cells[i]
            val spannedHeight = (rowY[cell.row + cell.rowSpan] - rowY[cell.row] - vGap).coerceAtLeast(0)
            placeables[i] = measurables[i].measure(
                Constraints(
                    minWidth = widths[i],
                    maxWidth = widths[i],
                    minHeight = spannedHeight,
                    maxHeight = spannedHeight,
                )
            )
        }
        val finalPlaceables = placeables.requireNoNulls()
        val totalHeight = if (rowCount == 0) 0 else (rowY[rowCount] - vGap).coerceAtLeast(0)
        layout(width, totalHeight.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            finalPlaceables.forEachIndexed { i, placeable ->
                placeable.placeRelative(lefts[i], rowY[cells[i].row])
            }
        }
    }
}
