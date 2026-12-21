package io.legado.app.ui.widget.components.explore

import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.data.entities.rule.FlexChildStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [calculateExploreKindRows] 行权重网格的行布局测试。
 *
 * 权重 = 声明行宽占比：`cols`（一行 N 项）→ 1/N；`flexBasisPercent` → 直接作权重，
 * 每行能放 floor(1/percent) 个同声明项（0.24/0.25→4 个，0.2→5 个，1/6→6 个）。
 */
class ExploreKindLayoutTest {

    private fun kind(
        title: String,
        flexGrow: Float = 0f,
        flexBasisPercent: Float = -1f,
        wrapBefore: Boolean = false,
        cols: Int? = null,
    ) = ExploreKind(
        title = title,
        style = FlexChildStyle(
            layout_flexGrow = flexGrow,
            layout_flexBasisPercent = flexBasisPercent,
            layout_wrapBefore = wrapBefore,
            cols = cols,
        ),
    )

    private fun rowsOf(vararg kinds: ExploreKind): List<List<Pair<ExploreKind, Float>>> =
        calculateExploreKindRows(kinds.toList())

    private fun assertWeightsEqual(expected: Float, actual: List<Pair<ExploreKind, Float>>) {
        actual.forEach { (kind, weight) ->
            assertTrue(
                "${kind.title} 权重应为 $expected，实际 $weight",
                kotlin.math.abs(weight - expected) < 1e-3f,
            )
        }
    }

    @Test
    fun `六分之一基准宽的十二个分类排成两整行`() {
        val kinds = (1..12).map { kind("分类$it", flexBasisPercent = 1f / 6f) }
        val rows = rowsOf(*kinds.toTypedArray())
        assertEquals(listOf(6, 6), rows.map { it.size })
        rows.forEach { assertWeightsEqual(1f / 6f, it) }
    }

    @Test
    fun `0_24 与 0_25 相邻声明一致映射到每行四个`() {
        listOf(0.24f, 0.25f).forEach { percent ->
            val kinds = (1..8).map { kind("分类$it", flexBasisPercent = percent) }
            val rows = rowsOf(*kinds.toTypedArray())
            assertEquals("flexBasisPercent=$percent 应稳定为两行各 4 个", listOf(4, 4), rows.map { it.size })
            // tailFill 把 0.96/1.0 的行摊成等宽的 1/4
            rows.forEach { assertWeightsEqual(0.25f, it) }
        }
    }

    @Test
    fun `0_2 基准宽映射到每行五个`() {
        val kinds = (1..10).map { kind("分类$it", flexBasisPercent = 0.2f) }
        val rows = rowsOf(*kinds.toTypedArray())
        assertEquals(listOf(5, 5), rows.map { it.size })
        rows.forEach { assertWeightsEqual(0.2f, it) }
    }

    @Test
    fun `每行分类数量随基准宽增大单调不增`() {
        val percents = listOf(0.1f, 0.12f, 1f / 6f, 0.2f, 0.24f, 0.25f, 0.3f, 0.4f, 0.5f, 0.75f, 1f)
        val perRowCounts = percents.map { percent ->
            val kinds = (1..24).map { kind("分类$it", flexBasisPercent = percent) }
            rowsOf(*kinds.toTypedArray()).first().size
        }
        assertEquals(listOf(10, 8, 6, 5, 4, 4, 3, 2, 2, 1, 1), perRowCounts)
        perRowCounts.zipWithNext().forEach { (a, b) ->
            assertTrue("基准宽增大时每行数量不应回升：$perRowCounts", b <= a)
        }
    }

    @Test
    fun `cols 参数直接控制每行个数且优先于百分比`() {
        listOf(1 to 1, 2 to 2, 3 to 3, 4 to 4, 5 to 5, 6 to 6, 7 to 7).forEach { (cols, expectedPerRow) ->
            val kinds = (1..14).map {
                kind("分类$it", flexBasisPercent = 0.9f, cols = cols)
            }
            val rows = rowsOf(*kinds.toTypedArray())
            assertEquals("cols=$cols 每行应为 $expectedPerRow 个", expectedPerRow, rows.first().size)
            assertWeightsEqual(1f / cols, rows.first())
        }
    }

    @Test
    fun `cols 越界时收口到合法范围`() {
        val tooBig = rowsOf(*(1..15).map { kind("分类$it", cols = 99) }.toTypedArray())
        assertEquals(EXPLORE_KIND_MAX_COLS, tooBig.first().size)
        val tooSmall = rowsOf(kind("a", cols = 0), kind("b", cols = -3))
        assertEquals(listOf(1, 1), tooSmall.map { it.size })
    }

    @Test
    fun `无样式的分类默认占三分之一行且末行 tailFill 扩满`() {
        val rows = rowsOf(kind("a"), kind("b"), kind("c"), kind("d"))
        assertEquals(listOf(3, 1), rows.map { it.size })
        assertWeightsEqual(1f / 3f, rows.first())
        assertWeightsEqual(1f, rows.last())
    }

    @Test
    fun `整行声明的分类各自独占一行`() {
        val rows = rowsOf(
            kind("男生", flexBasisPercent = 1f),
            kind("玄幻小说", flexBasisPercent = 1f / 6f),
            kind("女生", flexBasisPercent = 1.5f),
        )
        // 玄幻小说单独一行时被 tailFill 扩成整行
        assertEquals(listOf(1, 1, 1), rows.map { it.size })
        rows.forEach { assertWeightsEqual(1f, it) }
    }

    @Test
    fun `wrapBefore 强制换行且前行被 tailFill 扩满`() {
        val rows = rowsOf(
            kind("a", flexBasisPercent = 1f / 6f),
            kind("b", wrapBefore = true),
        )
        assertEquals(listOf(1, 1), rows.map { it.size })
        rows.forEach { assertWeightsEqual(1f, it) }
    }

    @Test
    fun `只有 flexGrow 的分类占半行`() {
        val rows = rowsOf(kind("a", flexGrow = 1f), kind("b", flexGrow = 1f))
        assertEquals(listOf(2), rows.map { it.size })
        assertWeightsEqual(0.5f, rows.first())
    }

    @Test
    fun `html 分类按 fullRowAt 判定独占整行`() {
        val html = ExploreKind(title = "html", type = ExploreKind.Type.html)
        val rows = calculateExploreKindRows(listOf(kind("a"), html, kind("b"))) {
            it.type == ExploreKind.Type.html
        }
        assertEquals(listOf(1, 1, 1), rows.map { it.size })
        rows.forEach { assertWeightsEqual(1f, it) }
    }

    @Test
    fun `行尾 tailFill 同行同权重时均匀扩展`() {
        // 5 个 1/6 后接 1/3 溢出：首行 5 项均匀摊满留白，末行单项扩满
        val kinds = (1..6).map { kind("分类$it", flexBasisPercent = if (it < 6) 1f / 6f else 1f / 3f) }
        val rows = rowsOf(*kinds.toTypedArray())
        assertEquals(listOf(5, 1), rows.map { it.size })
        assertWeightsEqual(0.2f, rows.first())
        assertWeightsEqual(1f, rows.last())
    }

    @Test
    fun `弹窗场景不传 fullRowAt 时 html 按样式判定`() {
        val html = ExploreKind(title = "html", type = ExploreKind.Type.html)
        val rows = rowsOf(kind("a"), html)
        assertEquals(listOf(2), rows.map { it.size })
        assertWeightsEqual(0.5f, rows.first())
    }
}
