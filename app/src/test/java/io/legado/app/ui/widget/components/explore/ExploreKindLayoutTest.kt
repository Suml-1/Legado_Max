package io.legado.app.ui.widget.components.explore

import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.data.entities.rule.FlexChildStyle
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [calculateExploreKindRows] 六列加权网格的行布局测试（对标 MD3-main 同名算法）。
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
        calculateExploreKindRows(kinds.toList(), maxSpan = 6)
            .map { row -> row.map { it.second } }

    @Test
    fun `六分之一基准宽的十二个分类排成两整行`() {
        val kinds = (1..12).map { kind("分类$it", flexBasisPercent = 1f / 6f) }
        val spans = spansOf(*kinds.toTypedArray())
        assertEquals(listOf(listOf(1, 1, 1, 1, 1, 1), listOf(1, 1, 1, 1, 1, 1)), spans)
    }

    @Test
    fun `无样式的分类默认占两列且末行 tailFill 扩满`() {
        val spans = spansOf(kind("a"), kind("b"), kind("c"), kind("d"))
        assertEquals(listOf(listOf(2, 2, 2), listOf(6)), spans)
    }

    @Test
    fun `整行声明的分类各自独占一行`() {
        val spans = spansOf(
            kind("男生", flexBasisPercent = 1f),
            kind("玄幻小说", flexBasisPercent = 1f / 6f),
            kind("女生", flexBasisPercent = 1.5f),
        )
        // 玄幻小说单独一行时被 tailFill 扩成整行
        assertEquals(listOf(listOf(6), listOf(6), listOf(6)), spans)
    }

    @Test
    fun `wrapBefore 强制换行且前行被 tailFill 扩满`() {
        val spans = spansOf(
            kind("a", flexBasisPercent = 1f / 6f),
            kind("b", wrapBefore = true),
        )
        assertEquals(listOf(listOf(6), listOf(6)), spans)
    }

    @Test
    fun `只有 flexGrow 的分类占三列`() {
        val spans = spansOf(kind("a", flexGrow = 1f), kind("b", flexGrow = 1f))
        assertEquals(listOf(listOf(3, 3)), spans)
    }

    @Test
    fun `html 分类按 fullRowAt 判定独占整行`() {
        val html = ExploreKind(title = "html", type = ExploreKind.Type.html)
        val spans = calculateExploreKindRows(listOf(kind("a"), html, kind("b")), maxSpan = 6) {
            it.type == ExploreKind.Type.html
        }.map { row -> row.map { it.second } }
        assertEquals(listOf(listOf(6), listOf(6), listOf(6)), spans)
    }

    @Test
    fun `行尾 tailFill 同行同 span 时均匀扩展`() {
        // 5 个 span 1 后接 span 2 溢出：首行 5 项摊 1 列 remain（首项 +1），末行单项扩满
        val kinds = (1..6).map { kind("分类$it", flexBasisPercent = if (it < 6) 1f / 6f else 1f / 3f) }
        val spans = spansOf(*kinds.toTypedArray())
        assertEquals(listOf(listOf(2, 1, 1, 1, 1), listOf(6)), spans)
    }

    @Test
    fun `弹窗场景不传 fullRowAt 时 html 按样式判定`() {
        val html = ExploreKind(title = "html", type = ExploreKind.Type.html)
        val spans = spansOf(kind("a"), html)
        assertEquals(listOf(listOf(3, 3)), spans)
    }
}
