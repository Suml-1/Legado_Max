package io.legado.app.ui.widget.components.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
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
 * 分类胶囊的水平内边距（每侧，默认 8dp）。
 *
 * 由调用方按格子实际可用宽度逐项提供：内容定宽或宽槽位（4 列及以下）给满 8dp，
 * 窄槽位（5/6 列且标题较长）自动收窄，避免多出的 padding 挤占文字导致截断；
 * 未提供时（如「发现页管理」表单）沿用 8dp。
 */
internal val LocalExploreKindChipPadding = compositionLocalOf { 8.dp }

/**
 * 计算某个占格在 [rowWidthPx] 行宽下的实际绘制区域（与 [ExploreKindGridLayout] 同一套取整与半间距内缩口径），
 * 供调用方在组合期预判胶囊可用宽度、自适应水平内边距。
 */
internal fun exploreCellLeftPx(cell: ExploreKindCell, rowWidthPx: Int, gapPx: Int): Int {
    val halfGap = gapPx / 2
    val leftEdge = (rowWidthPx * cell.col).roundToInt()
    return leftEdge + if (cell.col > ROW_WEIGHT_EPSILON) halfGap else 0
}

internal fun exploreCellWidthPx(cell: ExploreKindCell, rowWidthPx: Int, gapPx: Int): Int {
    val halfGap = gapPx / 2
    val leftEdge = (rowWidthPx * cell.col).roundToInt()
    val rightEdge = (rowWidthPx * (cell.col + cell.weight)).roundToInt()
    val insetStart = if (cell.col > ROW_WEIGHT_EPSILON) halfGap else 0
    val insetEnd = if (cell.col + cell.weight < 1f - ROW_WEIGHT_EPSILON) halfGap else 0
    return (rightEdge - leftEdge - insetStart - insetEnd).coerceAtLeast(0)
}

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
 * - [fullRowAt] 命中或 `flexBasisPercent >= 1` → 1（整行）
 * - `cols`（一行 N 项）→ `1/cols`，cols 取 1..[EXPLORE_KIND_MAX_COLS]
 * - `flexBasisPercent > 0` → 直接用百分比做权重：每行能放 `floor(1/percent)` 个同声明项，
 *   0.24/0.25 都放 4 个、0.2 放 5 个、1/6 放 6 个，每行数量随 percent 增大单调不增
 * - 以上都没声明 → 内容定宽：由 [autoWeightAt] 给出按实际内容（文字/字段内容）测算的自然宽度占比，
 *   每行能放几个由内容决定（不再写死 1/3、flexGrow 1/2）
 *
 * 纵跨（`rows`）占位规则：光标 (行, 列) 只前进不回退；先按 `[col, col+weight)` 检查
 * 所跨各行的已占区间，被占则跳到冲突区间末尾，行尾放不下就换行；
 * 占位的行数抬到下方，后续项绕开被占格子。`wrapBefore` 只负责强制换到下一行，不改变权重。
 *
 * 行内余量分配（仅整行都没有纵跨项的普通行）：
 * - 行内有 `layout_flexGrow > 0` 的项 → 余量按 flexGrow 比例分给这些项（flex 语义）
 * - 否则整行都是显式声明宽度的项 → tailFill：同行同权重均匀摊满，其余扩给末项
 * - 否则（内容定宽行且没有 flexGrow）→ 保持自然宽度，行尾留白
 * 任何改权重的情况都会重排该行各列的 [ExploreKindCell.col]，保证首尾相接不重叠。
 *
 * @param autoWeightAt 未声明样式的项按内容测算的自然宽度占行宽比例（0..1）。
 */
internal fun packExploreKindCells(
    kinds: List<ExploreKind>,
    autoWeightAt: (index: Int, kind: ExploreKind) -> Float,
    fullRowAt: (ExploreKind) -> Boolean = { false },
): List<ExploreKindCell> {
    if (kinds.isEmpty()) return emptyList()
    val weights = FloatArray(kinds.size)
    val spans = IntArray(kinds.size)
    val autoFlags = BooleanArray(kinds.size)
    val flexGrows = FloatArray(kinds.size)
    for (i in kinds.indices) {
        val kind = kinds[i]
        val style = kind.style()
        spans[i] = style.rows.coerceIn(1, EXPLORE_KIND_MAX_ROWS)
        flexGrows[i] = if (style.layout_flexGrow > 0f) style.layout_flexGrow else 0f
        val explicit = when {
            fullRowAt(kind) || style.layout_flexBasisPercent >= 1.0f -> 1f
            style.cols != null -> 1f / style.cols.coerceIn(1, EXPLORE_KIND_MAX_COLS)
            style.layout_flexBasisPercent > 0f -> style.layout_flexBasisPercent
            else -> null
        }
        if (explicit != null) {
            weights[i] = explicit
        } else {
            autoFlags[i] = true
            weights[i] = autoWeightAt(i, kind).coerceIn(1e-4f, 1f)
        }
    }

    // 每个网格行已占区间（[start, end) 行宽占比），rowSpan > 1 时用来绕开被占列
    val occupied = mutableListOf<MutableList<Pair<Float, Float>>>()
    fun rowIntervals(r: Int): MutableList<Pair<Float, Float>> {
        while (occupied.size <= r) occupied.add(mutableListOf())
        return occupied[r]
    }

    class Draft(val kindIndex: Int, val row: Int, var col: Float, var weight: Float, val rowSpan: Int)
    val cells = mutableListOf<Draft>()
    var cursorRow = 0
    var cursorCol = 0f
    var groupStart = 0

    // 结束当前逻辑行：分配行内余量并同步列位置
    fun finishRow() {
        if (groupStart >= cells.size) return
        val row = cells[groupStart].row
        val group = cells.subList(groupStart, cells.size)
        val touchesSpan = cells.any { it.rowSpan > 1 && row >= it.row && row < it.row + it.rowSpan }
        if (!touchesSpan) {
            val total = group.sumOf { it.weight.toDouble() }.toFloat()
            val remain = 1f - total
            if (remain > ROW_WEIGHT_EPSILON) {
                val growTotal = group.sumOf { c ->
                    flexGrows[c.kindIndex].toDouble().takeIf { it > 0.0 } ?: 0.0
                }.toFloat()
                val hasAuto = group.any { autoFlags[it.kindIndex] }
                var modified = false
                if (growTotal > 0f) {
                    group.forEach { c ->
                        val fg = flexGrows[c.kindIndex]
                        if (fg > 0f) {
                            c.weight += remain * (fg / growTotal)
                            modified = true
                        }
                    }
                } else if (!hasAuto) {
                    val allSame = group.map { it.weight }.distinct().size == 1
                    if (allSame && group.size > 1) {
                        val addEach = remain / group.size
                        group.forEach { c -> c.weight += addEach }
                    } else {
                        group.maxByOrNull { it.col }?.let { it.weight += remain }
                    }
                    modified = true
                }
                if (modified) {
                    // 改权重后必须重排 col：否则扩宽后的前一项会压到后一项的起点（重叠）
                    var col = group.first().col
                    group.forEach { c ->
                        c.col = col
                        col += c.weight
                    }
                }
            }
        }
    }

    fun closeGroupAndAdvance() {
        finishRow()
        groupStart = cells.size
        cursorRow++
        cursorCol = 0f
    }

    kinds.forEachIndexed { i, kind ->
        val style = kind.style()
        val weight = weights[i]
        val rowSpan = spans[i]
        if (style.layout_wrapBefore && (cursorCol > ROW_WEIGHT_EPSILON || rowIntervals(cursorRow).isNotEmpty())) {
            closeGroupAndAdvance()
        }
        // 找能容纳 [cursorCol, cursorCol + weight) 的起始位置
        while (true) {
            if (cursorCol + weight > 1f + ROW_WEIGHT_EPSILON) {
                closeGroupAndAdvance()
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
        cells.add(Draft(i, cursorRow, cursorCol, weight, rowSpan))
        cursorCol += weight
        if (cursorCol >= 1f - ROW_WEIGHT_EPSILON) {
            closeGroupAndAdvance()
        }
    }
    finishRow()
    return cells.map { ExploreKindCell(row = it.row, col = it.col, weight = it.weight, rowSpan = it.rowSpan) }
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
            lefts[i] = exploreCellLeftPx(cells[i], width, hGap)
            widths[i] = exploreCellWidthPx(cells[i], width, hGap)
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
