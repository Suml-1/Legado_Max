package io.legado.app.ui.widget.components.explore

import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.data.entities.rule.FlexChildStyle
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [calculateExploreKindRows] 加权网格的行布局测试。
 *
 * 生产环境归一化列数为 [EXPLORE_GRID_MAX_SPAN]（24）：span = round(24 × flexBasisPercent)，
 * 每行分类数量随 flexBasisPercent 增大单调不增。
 */
class ExploreKindLayoutTest {

    private fun kind(
        title: String,
        flexGrow: Float = 0f,
        flexBasisPercent: Float = -1f,
        wrapBefore: Boolean = false,
    ) = ExploreKind(
        title = title,
        style = FlexChildStyle(
            layout_flexGrow = flexGrow,
            layout_flexBasisPercent = flexBasisPercent,
            layout_wrapBefore = wrapBefore,
        ),
    )

    private fun spansOf(vararg kinds: ExploreKind): List<List<Int>> =
        calculateExploreKindRows(kinds.toList())
            .map { row -> row.map { it.second } }

    @Test
    fun `六分之一基准宽的十二个分类排成两整行`() {
        val kinds = (1..12).map { kind("分类$it", flexBasisPercent = 1f / 6f) }
        val spans = spansOf(*kinds.toTypedArray())
        assertEquals(
            listOf(listOf(4, 4, 4, 4, 4, 4), listOf(4, 4, 4, 4, 4, 4)),
            spans,
        )
    }

    @Test
    fun `0_24 与 0_25 相邻声明一致映射到每行四个`() {
        // 6 列网格下两者分别被 round 成 6 个 / 3 个每行，24 列下统一为 span 6（4 个每行）
        listOf(0.24f, 0.25f).forEach { percent ->
            val kinds = (1..8).map { kind("分类$it", flexBasisPercent = percent) }
            val spans = spansOf(*kinds.toTypedArray())
            assertEquals(
                "flexBasisPercent=$percent 应稳定为两行各 4 个",
                listOf(listOf(6, 6, 6, 6), listOf(6, 6, 6, 6)),
                spans,
            )
        }
    }

    @Test
    fun `每行分类数量随基准宽增大单调不增`() {
        val percents = listOf(0.1f, 0.12f, 1f / 6f, 0.2f, 0.24f, 0.25f, 0.3f, 0.4f, 0.5f, 0.75f, 1f)
        val perRowCounts = percents.map { percent ->
            val kinds = (1..24).map { kind("分类$it", flexBasisPercent = percent) }
            // 取首行（未被 tailFill 干扰的行）项数作为该行容量
            calculateExploreKindRows(kinds).first().size
        }
        perRowCounts.zipWithNext().forEach { (a, b) ->
            assert(b <= a) { "基准宽增大时每行数量不应回升：$perRowCounts" }
        }
    }

    @Test
    fun `无样式的分类默认占三分之一行且末行 tailFill 扩满`() {
        val spans = spansOf(kind("a"), kind("b"), kind("c"), kind("d"))
        assertEquals(listOf(listOf(8, 8, 8), listOf(24)), spans)
    }

    @Test
    fun `整行声明的分类各自独占一行`() {
        val spans = spansOf(
            kind("男生", flexBasisPercent = 1f),
            kind("玄幻小说", flexBasisPercent = 1f / 6f),
            kind("女生", flexBasisPercent = 1.5f),
        )
        // 玄幻小说单独一行时被 tailFill 扩成整行
        assertEquals(listOf(listOf(24), listOf(24), listOf(24)), spans)
    }

    @Test
    fun `wrapBefore 强制换行且前行被 tailFill 扩满`() {
        val spans = spansOf(
            kind("a", flexBasisPercent = 1f / 6f),
            kind("b", wrapBefore = true),
        )
        assertEquals(listOf(listOf(24), listOf(24)), spans)
    }

    @Test
    fun `只有 flexGrow 的分类占半行`() {
        val spans = spansOf(kind("a", flexGrow = 1f), kind("b", flexGrow = 1f))
        assertEquals(listOf(listOf(12, 12)), spans)
    }

    @Test
    fun `html 分类按 fullRowAt 判定独占整行`() {
        val html = ExploreKind(title = "html", type = ExploreKind.Type.html)
        val spans = calculateExploreKindRows(listOf(kind("a"), html, kind("b"))) {
            it.type == ExploreKind.Type.html
        }.map { row -> row.map { it.second } }
        assertEquals(listOf(listOf(24), listOf(24), listOf(24)), spans)
    }

    @Test
    fun `行尾 tailFill 同行同 span 时均匀扩展`() {
        // 5 个 span 4 后接 span 8 溢出：首行 5 项摊 4 列 remain（前 4 项各 +1），末行单项扩满
        val kinds = (1..6).map { kind("分类$it", flexBasisPercent = if (it < 6) 1f / 6f else 1f / 3f) }
        val spans = spansOf(*kinds.toTypedArray())
        assertEquals(listOf(listOf(5, 5, 5, 5, 4), listOf(24)), spans)
    }

    @Test
    fun `弹窗场景不传 fullRowAt 时 html 按样式判定`() {
        val html = ExploreKind(title = "html", type = ExploreKind.Type.html)
        val spans = spansOf(kind("a"), html)
        assertEquals(listOf(listOf(12, 12)), spans)
    }

    @Test
    fun `六列归一化下保持 MD3 默认档兼容`() {
        // 未声明百分比的默认档随 maxSpan 缩放：maxSpan = 6 时即 MD3-main 的 2 列（tailFill 后 3+3）
        val spans = calculateExploreKindRows(listOf(kind("a"), kind("b")), maxSpan = 6)
            .map { row -> row.map { it.second } }
        assertEquals(listOf(listOf(3, 3)), spans)
    }
}
