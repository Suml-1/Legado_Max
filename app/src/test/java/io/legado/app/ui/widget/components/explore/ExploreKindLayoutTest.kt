package io.legado.app.ui.widget.components.explore

import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.data.entities.rule.FlexChildStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * [packExploreKindCells] 二维占格布局测试。
 *
 * 权重 = 声明行宽占比：`cols`（一行 N 项）→ 1/N；`flexBasisPercent` → 直接作权重，
 * 每行能放 floor(1/percent) 个同声明项（0.24/0.25→4 个，0.2→5 个，1/6→6 个）；
 * `rows` > 1 时纵跨多行，后续项绕开被占格子。
 */
class ExploreKindLayoutTest {

    private fun kind(
        title: String,
        flexGrow: Float = 0f,
        flexBasisPercent: Float = -1f,
        wrapBefore: Boolean = false,
        cols: Int? = null,
        rows: Int = 1,
    ) = ExploreKind(
        title = title,
        style = FlexChildStyle(
            layout_flexGrow = flexGrow,
            layout_flexBasisPercent = flexBasisPercent,
            layout_wrapBefore = wrapBefore,
            cols = cols,
            rows = rows,
        ),
    )

    private fun cellsOf(vararg kinds: ExploreKind): List<ExploreKindCell> =
        packExploreKindCells(kinds.toList())

    private fun assertWeightsEqual(expected: Float, cells: List<ExploreKindCell>) {
        cells.forEach { cell ->
            assertTrue("权重应为 $expected，实际 ${cell.weight}", abs(cell.weight - expected) < 1e-3f)
        }
    }

    private fun rowSizes(cells: List<ExploreKindCell>): List<Int> =
        cells.groupBy { it.row }.toSortedMap().values.map { it.size }

    @Test
    fun `六分之一基准宽的十二个分类排成两整行`() {
        val cells = cellsOf(*(1..12).map { kind("分类$it", flexBasisPercent = 1f / 6f) }.toTypedArray())
        assertEquals(listOf(6, 6), rowSizes(cells))
        assertWeightsEqual(1f / 6f, cells)
    }

    @Test
    fun `0_24 与 0_25 相邻声明一致映射到每行四个`() {
        listOf(0.24f, 0.25f).forEach { percent ->
            val cells = cellsOf(*(1..8).map { kind("分类$it", flexBasisPercent = percent) }.toTypedArray())
            assertEquals("flexBasisPercent=$percent 应稳定为两行各 4 个", listOf(4, 4), rowSizes(cells))
            // tailFill 把 0.96/1.0 的行摊成等宽的 1/4
            assertWeightsEqual(0.25f, cells)
        }
    }

    @Test
    fun `0_2 基准宽映射到每行五个`() {
        val cells = cellsOf(*(1..10).map { kind("分类$it", flexBasisPercent = 0.2f) }.toTypedArray())
        assertEquals(listOf(5, 5), rowSizes(cells))
        assertWeightsEqual(0.2f, cells)
    }

    @Test
    fun `每行分类数量随基准宽增大单调不增`() {
        val percents = listOf(0.1f, 0.12f, 1f / 6f, 0.2f, 0.24f, 0.25f, 0.3f, 0.4f, 0.5f, 0.75f, 1f)
        val perRowCounts = percents.map { percent ->
            val kinds = (1..24).map { kind("分类$it", flexBasisPercent = percent) }
            cellsOf(*kinds.toTypedArray()).count { it.row == 0 }
        }
        assertEquals(listOf(10, 8, 6, 5, 4, 4, 3, 2, 2, 1, 1), perRowCounts)
        perRowCounts.zipWithNext().forEach { (a, b) ->
            assertTrue("基准宽增大时每行数量不应回升：$perRowCounts", b <= a)
        }
    }

    @Test
    fun `cols 参数直接控制每行个数且优先于百分比`() {
        listOf(1, 2, 3, 4, 5, 6, 7).forEach { cols ->
            val cells = cellsOf(
                *(1..14).map { kind("分类$it", flexBasisPercent = 0.9f, cols = cols) }.toTypedArray(),
            )
            assertEquals("cols=$cols 每行应为 $cols 个", cols, cells.count { it.row == 0 })
            assertWeightsEqual(1f / cols, cells.filter { it.row == 0 })
        }
    }

    @Test
    fun `cols 越界时收口到合法范围`() {
        val tooBig = cellsOf(*(1..15).map { kind("分类$it", cols = 99) }.toTypedArray())
        assertEquals(EXPLORE_KIND_MAX_COLS, tooBig.count { it.row == 0 })
        val tooSmall = cellsOf(kind("a", cols = 0), kind("b", cols = -3))
        assertEquals(listOf(0, 1), tooSmall.map { it.row })
    }

    @Test
    fun `无样式的分类默认占三分之一行且末行 tailFill 扩满`() {
        val cells = cellsOf(kind("a"), kind("b"), kind("c"), kind("d"))
        assertEquals(listOf(3, 1), rowSizes(cells))
        assertWeightsEqual(1f / 3f, cells.take(3))
        assertWeightsEqual(1f, cells.drop(3))
    }

    @Test
    fun `整行声明的分类各自独占一行`() {
        val cells = cellsOf(
            kind("男生", flexBasisPercent = 1f),
            kind("玄幻小说", flexBasisPercent = 1f / 6f),
            kind("女生", flexBasisPercent = 1.5f),
        )
        // 玄幻小说单独一行时被 tailFill 扩成整行
        assertEquals(listOf(0, 1, 2), cells.map { it.row })
        assertWeightsEqual(1f, cells)
    }

    @Test
    fun `wrapBefore 强制换行且前行被 tailFill 扩满`() {
        val cells = cellsOf(
            kind("a", flexBasisPercent = 1f / 6f),
            kind("b", wrapBefore = true),
        )
        assertEquals(listOf(0, 1), cells.map { it.row })
        assertWeightsEqual(1f, cells)
    }

    @Test
    fun `只有 flexGrow 的分类占半行`() {
        val cells = cellsOf(kind("a", flexGrow = 1f), kind("b", flexGrow = 1f))
        assertEquals(listOf(0, 0), cells.map { it.row })
        assertWeightsEqual(0.5f, cells)
    }

    @Test
    fun `html 分类按 fullRowAt 判定独占整行`() {
        val html = ExploreKind(title = "html", type = ExploreKind.Type.html)
        val cells = packExploreKindCells(listOf(kind("a"), html, kind("b"))) {
            it.type == ExploreKind.Type.html
        }
        assertEquals(listOf(0, 1, 2), cells.map { it.row })
        assertWeightsEqual(1f, cells)
    }

    @Test
    fun `行尾 tailFill 同行同权重时均匀扩展`() {
        // 5 个 1/6 后接 1/3 溢出：首行 5 项均匀摊满留白，末行单项扩满
        val cells = cellsOf(
            *(1..6).map { kind("分类$it", flexBasisPercent = if (it < 6) 1f / 6f else 1f / 3f) }.toTypedArray(),
        )
        assertEquals(listOf(5, 1), rowSizes(cells))
        assertWeightsEqual(0.2f, cells.take(5))
        assertWeightsEqual(1f, cells.drop(5))
    }

    @Test
    fun `弹窗场景不传 fullRowAt 时 html 按样式判定`() {
        val html = ExploreKind(title = "html", type = ExploreKind.Type.html)
        val cells = cellsOf(kind("a"), html)
        assertEquals(listOf(0, 0), cells.map { it.row })
        assertWeightsEqual(0.5f, cells)
    }

    @Test
    fun `rows 纵跨时后续项绕开被占格子`() {
        // A 占左半列、跨两行；B 填第一行右半；C 只能落到第二行右半；D 换到第三行并 tailFill 扩满
        val cells = cellsOf(
            kind("A", cols = 2, rows = 2),
            kind("B", cols = 2),
            kind("C", cols = 2),
            kind("D", cols = 2),
        )
        assertEquals(
            listOf(
                ExploreKindCell(row = 0, col = 0f, weight = 0.5f, rowSpan = 2),
                ExploreKindCell(row = 0, col = 0.5f, weight = 0.5f, rowSpan = 1),
                ExploreKindCell(row = 1, col = 0.5f, weight = 0.5f, rowSpan = 1),
                ExploreKindCell(row = 2, col = 0f, weight = 1f, rowSpan = 1),
            ),
            cells,
        )
    }

    @Test
    fun `rows 纵跨后下一项从新一行起排`() {
        // A 占满第 0 行并跨到第 1 行；B 不能挤进第 1 行（整行被 A 占住），落到第 2 行
        val cells = cellsOf(
            kind("A", cols = 1, rows = 2),
            kind("B", cols = 1),
        )
        assertEquals(listOf(0, 2), cells.map { it.row })
        assertWeightsEqual(1f, cells)
    }

    @Test
    fun `rows 越界时收口到最大纵跨行数`() {
        val cells = cellsOf(
            kind("A", cols = 1, rows = 99),
            kind("B", cols = 1),
        )
        assertEquals(EXPLORE_KIND_MAX_ROWS, cells[0].rowSpan)
        assertEquals(EXPLORE_KIND_MAX_ROWS, cells[1].row)
    }
}
