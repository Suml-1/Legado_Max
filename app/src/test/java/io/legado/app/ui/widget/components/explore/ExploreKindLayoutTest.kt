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
 * 未声明样式的项按 [autoWeight] 给出的内容自然宽度装箱，`flexGrow` 只吸收行内余量；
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

    private fun cellsOf(
        vararg kinds: ExploreKind,
        autoWeight: (ExploreKind) -> Float = { 1f / 3f },
    ): List<ExploreKindCell> =
        packExploreKindCells(kinds.toList(), autoWeightAt = { _, kind -> autoWeight(kind) })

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
    fun `0_24 与 0_25 相邻声明一致映射到每行四个且不拉伸`() {
        listOf(0.24f, 0.25f).forEach { percent ->
            val cells = cellsOf(*(1..8).map { kind("分类$it", flexBasisPercent = percent) }.toTypedArray())
            assertEquals("flexBasisPercent=$percent 应稳定为两行各 4 个", listOf(4, 4), rowSizes(cells))
            // 未声明 flexGrow 时保持声明宽度：0.24 的行保留 4% 留白，不摊成 0.25
            assertWeightsEqual(percent, cells)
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
    fun `未声明样式的分类按内容宽度装箱且行尾不强行拉宽`() {
        // 每项自然宽 0.12 行宽：8 个刚好 0.96，第 9 个溢出换行；无 flexGrow 时保持自然宽度
        val kinds = (1..9).map { kind("分类$it") }
        val cells = cellsOf(*kinds.toTypedArray(), autoWeight = { 0.12f })
        assertEquals(listOf(8, 1), rowSizes(cells))
        assertWeightsEqual(0.12f, cells)
        cells.take(8).forEachIndexed { index, cell ->
            assertTrue("第 $index 项 col 应为 ${index * 0.12f}，实际 ${cell.col}", abs(cell.col - index * 0.12f) < 1e-3f)
        }
    }

    @Test
    fun `未声明样式的分类行数随内容宽度变化`() {
        // 短分类 0.1 自然宽 → 一行 10 个；长分类 0.35 → 一行 2 个
        val shortKinds = (1..10).map { kind("短$it") }
        assertEquals(listOf(10), rowSizes(cellsOf(*shortKinds.toTypedArray(), autoWeight = { 0.1f })))
        val longKinds = (1..2).map { kind("很长的分类$it") }
        assertEquals(listOf(2), rowSizes(cellsOf(*longKinds.toTypedArray(), autoWeight = { 0.35f })))
    }

    @Test
    fun `整行声明的分类各自独占一行且未声明的百分比保持原宽`() {
        val cells = cellsOf(
            kind("男生", flexBasisPercent = 1f),
            kind("玄幻小说", flexBasisPercent = 1f / 6f),
            kind("女生", flexBasisPercent = 1.5f),
        )
        // 玄幻小说单独一行但没声明 flexGrow：保持 1/6 宽，行尾留白，不拉伸
        assertEquals(listOf(0, 1, 2), cells.map { it.row })
        assertTrue(abs(cells[0].weight - 1f) < 1e-3f)
        assertTrue(abs(cells[1].weight - 1f / 6f) < 1e-3f)
        assertTrue(abs(cells[2].weight - 1f) < 1e-3f)
    }

    @Test
    fun `wrapBefore 强制换行且只负责换行不改权重`() {
        val cells = cellsOf(
            kind("a", flexBasisPercent = 1f / 6f),
            kind("b", wrapBefore = true, flexBasisPercent = 1f / 4f),
        )
        assertEquals(listOf(0, 1), cells.map { it.row })
        assertTrue(abs(cells[0].weight - 1f / 6f) < 1e-3f)
        assertTrue(abs(cells[1].weight - 1f / 4f) < 1e-3f)
    }

    @Test
    fun `wrapBefore 不把未声明样式的项撑成整行`() {
        val cells = cellsOf(
            kind("a"),
            kind("b", wrapBefore = true),
            autoWeight = { 0.2f },
        )
        assertEquals(listOf(0, 1), cells.map { it.row })
        assertWeightsEqual(0.2f, cells)
    }

    @Test
    fun `flexGrow 只吸收行内余量不写死基础宽度`() {
        // 两项自然宽各 0.2，flexGrow 均为 1 → 余量 0.6 平分，各 0.5
        val both = cellsOf(
            kind("a", flexGrow = 1f),
            kind("b", flexGrow = 1f),
            autoWeight = { 0.2f },
        )
        assertEquals(listOf(0, 0), both.map { it.row })
        assertWeightsEqual(0.5f, both)

        // 只有 b 有 flexGrow：a 保持 0.2，b 吸收全部余量到 0.8
        val mixed = cellsOf(
            kind("a"),
            kind("b", flexGrow = 1f),
            autoWeight = { 0.2f },
        )
        assertTrue(abs(mixed[0].weight - 0.2f) < 1e-3f)
        assertTrue(abs(mixed[1].weight - 0.8f) < 1e-3f)
        assertTrue(abs(mixed[1].col - 0.2f) < 1e-3f)
    }

    @Test
    fun `html 分类按 fullRowAt 判定独占整行`() {
        val html = ExploreKind(title = "html", type = ExploreKind.Type.html)
        val cells = packExploreKindCells(
            kinds = listOf(kind("a"), html, kind("b")),
            autoWeightAt = { _, _ -> 1f / 3f },
            fullRowAt = { it.type == ExploreKind.Type.html },
        )
        assertEquals(listOf(0, 1, 2), cells.map { it.row })
        assertTrue(abs(cells[1].weight - 1f) < 1e-3f)
        assertTrue(abs(cells[0].weight - 1f / 3f) < 1e-3f)
    }

    @Test
    fun `未声明 flexGrow 的显式百分比不拉伸`() {
        // 用户反馈场景：0.29×3 = 0.87 一行，未声明 flexGrow 时保持 29% 宽、行尾留白
        val cells = cellsOf(*(1..3).map { kind("分类$it", flexBasisPercent = 0.29f, flexGrow = 0f) }.toTypedArray())
        assertEquals(listOf(3), rowSizes(cells))
        assertWeightsEqual(0.29f, cells)
        cells.forEachIndexed { index, cell ->
            assertTrue("第 $index 项 col 应为 ${index * 0.29f}，实际 ${cell.col}", abs(cell.col - index * 0.29f) < 1e-3f)
        }
    }

    @Test
    fun `同样声明加 flexGrow 才吸收行内余量`() {
        val cells = cellsOf(*(1..3).map { kind("分类$it", flexBasisPercent = 0.29f, flexGrow = 1f) }.toTypedArray())
        assertEquals(listOf(3), rowSizes(cells))
        // 余量 0.13 按 flexGrow 均分：每项 0.29 + 0.13/3 ≈ 0.3333
        assertWeightsEqual(0.29f + 0.13f / 3f, cells)
    }

    @Test
    fun `弹窗场景不传 fullRowAt 时 html 按样式判定`() {
        val html = ExploreKind(title = "html", type = ExploreKind.Type.html)
        val cells = cellsOf(kind("a"), html)
        assertEquals(listOf(0, 0), cells.map { it.row })
        assertWeightsEqual(1f / 3f, cells)
    }

    @Test
    fun `rows 纵跨时后续项绕开被占格子`() {
        // A 占左半列、跨两行；B 填第一行右半；C 只能落到第二行右半；D 换到第三行保持半行宽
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
                ExploreKindCell(row = 2, col = 0f, weight = 0.5f, rowSpan = 1),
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

    @Test
    fun `flexGrow 摊平后重排列位置不重叠`() {
        // 哔哩哔哩搜索区：两个 0.4 项一行且都 flexGrow=1，余量 0.2 平分各到 0.5，第二项 col 必须同步右移到 0.5
        val cells = cellsOf(
            kind("搜索类型", flexBasisPercent = 0.4f, flexGrow = 1f),
            kind("搜索排序", flexBasisPercent = 0.4f, flexGrow = 1f),
        )
        assertEquals(
            listOf(
                ExploreKindCell(row = 0, col = 0f, weight = 0.5f, rowSpan = 1),
                ExploreKindCell(row = 0, col = 0.5f, weight = 0.5f, rowSpan = 1),
            ),
            cells,
        )
    }

    @Test
    fun `未声明 flexGrow 的显式行保持原宽且各列首尾相接`() {
        // 0.15×6 = 0.9 一行：保持 0.15 宽、各列依次为 0、0.15、0.30…
        val cells = cellsOf(*(1..12).map { kind("项$it", flexBasisPercent = 0.15f) }.toTypedArray())
        assertEquals(listOf(6, 6), rowSizes(cells))
        cells.take(6).forEachIndexed { index, cell ->
            assertTrue(
                "第 $index 项列起点应为 ${index * 0.15f}，实际 ${cell.col}",
                abs(cell.col - index * 0.15f) < 1e-3f,
            )
            assertTrue(
                "第 $index 项宽度应为 0.15，实际 ${cell.weight}",
                abs(cell.weight - 0.15f) < 1e-3f,
            )
        }
    }

    @Test
    fun `显式行各列不重叠且未被拉伸`() {
        val rows = listOf(
            List(2) { kind("混合$it", flexBasisPercent = 0.4f) },
            List(3) { kind("三三$it", flexBasisPercent = 0.3f) },
            listOf(kind("宽一", flexBasisPercent = 0.15f), kind("宽二", flexBasisPercent = 0.6f)),
        )
        rows.forEach { kinds ->
            val cells = cellsOf(*kinds.toTypedArray()).take(kinds.size)
            var expectedCol = 0f
            cells.forEachIndexed { index, cell ->
                assertTrue(
                    "col=${cell.col} 应紧接上一项末尾 $expectedCol",
                    abs(cell.col - expectedCol) < 1e-3f,
                )
                assertTrue(
                    "第 $index 项应保持声明宽度 ${kinds[index].style().layout_flexBasisPercent}，实际 ${cell.weight}",
                    abs(cell.weight - kinds[index].style().layout_flexBasisPercent) < 1e-3f,
                )
                expectedCol += cell.weight
            }
            assertTrue("行尾总宽不应超过 1.0，实际 $expectedCol", expectedCol <= 1f + 1e-3f)
        }
    }
}
