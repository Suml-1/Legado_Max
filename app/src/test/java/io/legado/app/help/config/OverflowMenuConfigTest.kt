package io.legado.app.help.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [OverflowMenuConfig] 纯函数单元测试：排序、标题归一化、「管理菜单」显隐规则、JSON 往返与坏数据兜底。
 */
class OverflowMenuConfigTest {

    @Test
    fun `按存储顺序排列已知项，未知项按原顺序追加`() {
        val items = listOf("a", "b", "c", "d")
        val ordered = OverflowMenuConfig.applyOrder(items, listOf("c", "a")) { it }
        assertEquals(listOf("c", "a", "b", "d"), ordered)
    }

    @Test
    fun `存储里已不存在的名字被丢弃，每个项恰好出现一次`() {
        val items = listOf("a", "b")
        val ordered = OverflowMenuConfig.applyOrder(items, listOf("gone", "b", "a", "b")) { it }
        assertEquals(listOf("b", "a"), ordered)
    }

    @Test
    fun `顺序为空时保持原列表`() {
        val items = listOf("a", "b")
        assertEquals(items, OverflowMenuConfig.applyOrder(items, emptyList()) { it })
    }

    @Test
    fun `目标顺序以默认顺序为基准套用户配置`() {
        val target = OverflowMenuConfig.resolveTargetOrder(
            listOf("a", "b", "c", "d"),
            OverflowPageConfig(order = listOf("c", "a")),
        )
        assertEquals(listOf("c", "a", "b", "d"), target)
    }

    @Test
    fun `恢复默认时目标顺序回到默认序，与当前实际顺序无关`() {
        // 曾经的 bug：拿当前（已打乱）顺序当基准，用户清空配置后顺序原样保持，"恢复默认"失效。
        // 修复方式就是签名层面不接收当前顺序，只看默认顺序 + 配置
        assertEquals(
            listOf("a", "b", "c", "d"),
            OverflowMenuConfig.resolveTargetOrder(listOf("a", "b", "c", "d"), OverflowPageConfig()),
        )
    }

    @Test
    fun `目标顺序与已应用顺序一致时不重插，即使有项已被页面删除`() {
        assertNull(
            OverflowMenuConfig.resolveReorderPlan(
                targetOrder = listOf("a", "b", "c"),
                appliedOrder = listOf("a", "b", "c"),
                presentNames = setOf("a", "b"), // c 已被页面删掉
            )
        )
    }

    @Test
    fun `需要重插时按目标顺序排列并跳过已删除的项`() {
        // 目标序 b,c,a 里 c 已被页面删掉：剩余项按目标序中的相对位置重排（b 在 a 前）
        val plan = OverflowMenuConfig.resolveReorderPlan(
            targetOrder = listOf("b", "c", "a"),
            appliedOrder = listOf("a", "b", "c"),
            presentNames = setOf("a", "b"),
        )
        assertEquals(listOf("b", "a"), plan)
    }

    @Test
    fun `标题去首尾空白，纯空白视为未改名`() {
        assertEquals("书签", OverflowMenuConfig.normalizeTitle("  书签 "))
        assertNull(OverflowMenuConfig.normalizeTitle("   "))
        assertNull(OverflowMenuConfig.normalizeTitle(null))
    }

    @Test
    fun `可见溢出项达到阈值时显示管理菜单`() {
        val config = OverflowPageConfig()
        assertTrue(
            OverflowMenuConfig.shouldShowManageEntry(
                OverflowMenuConfig.MIN_OVERFLOW_ITEMS_FOR_MANAGE_ENTRY, config
            )
        )
    }

    @Test
    fun `可见数不足但用户改过配置时仍显示，避免藏到阈值以下后进不去`() {
        val config = OverflowPageConfig(hidden = setOf("a"))
        assertTrue(OverflowMenuConfig.shouldShowManageEntry(2, config))
    }

    @Test
    fun `可见数不足且配置为默认时不显示`() {
        assertFalse(OverflowMenuConfig.shouldShowManageEntry(5, OverflowPageConfig()))
        assertFalse(OverflowMenuConfig.shouldShowManageEntry(0, OverflowPageConfig()))
    }

    @Test
    fun `JSON 往返保留隐藏集合、顺序与自定义标题`() {
        val configs = mapOf(
            "ReadBookActivity" to OverflowPageConfig(
                hidden = setOf("menu_x"),
                order = listOf("menu_y", "menu_x", "menu_z"),
                titles = mapOf("menu_y" to "我的书签"),
            ),
            "TocActivity" to OverflowPageConfig(),
        )
        val parsed = OverflowMenuConfig.parse(OverflowMenuConfig.serialize(configs))
        assertEquals(setOf("menu_x"), parsed["ReadBookActivity"]?.hidden)
        assertEquals(listOf("menu_y", "menu_x", "menu_z"), parsed["ReadBookActivity"]?.order)
        assertEquals("我的书签", parsed["ReadBookActivity"]?.titles?.get("menu_y"))
        assertTrue(parsed["TocActivity"]?.isDefault ?: false)
    }

    @Test
    fun `坏数据回退为空配置而不是崩溃`() {
        assertTrue(OverflowMenuConfig.parse(null).isEmpty())
        assertTrue(OverflowMenuConfig.parse("").isEmpty())
        assertTrue(OverflowMenuConfig.parse("not json").isEmpty())
        assertTrue(OverflowMenuConfig.parse("""{"ReadBookActivity": "oops"}""").isEmpty())
    }

    @Test
    fun `缺字段的页面配置按默认值补齐`() {
        val parsed = OverflowMenuConfig.parse("""{"A": {}, "B": null}""")
        assertTrue(parsed["A"]?.isDefault ?: false)
        assertTrue(parsed["B"]?.isDefault ?: false)
    }

    @Test
    fun `显示标题优先取自定义名，未改名或改名为空白时取默认`() {
        val config = OverflowPageConfig(
            titles = mapOf("menu_a" to "我的书签", "menu_b" to "   ")
        )
        assertEquals("我的书签", OverflowMenuConfig.displayTitle("menu_a", config, "书签"))
        assertEquals("刷新", OverflowMenuConfig.displayTitle("menu_b", config, "刷新"))
        assertEquals("日志", OverflowMenuConfig.displayTitle("menu_c", config, "日志"))
    }

    @Test
    fun `改名与切换显隐返回新副本，空白改名等于删除`() {
        val base = OverflowPageConfig(hidden = setOf("menu_x"))
        val renamed = base.withTitle("menu_a", " 我的书签 ")
        assertEquals("我的书签", renamed.titles["menu_a"])
        assertEquals(setOf("menu_x"), renamed.hidden)

        val cleared = renamed.withTitle("menu_a", "  ")
        assertFalse(cleared.titles.containsKey("menu_a"))

        assertEquals(setOf("menu_x", "menu_a"), base.withHidden("menu_a", true).hidden)
        assertEquals(emptySet<String>(), base.withHidden("menu_x", false).hidden)
    }

    @Test
    fun `页面可见性记录：首次藏时取当前值，之后只在页面重新设为可见时更新`() {
        // 第一次藏：此刻的可见性就是页面自己的决定
        assertEquals(true, OverflowMenuConfig.resolvePriorVisibility(null, currentlyVisible = true))
        assertEquals(false, OverflowMenuConfig.resolvePriorVisibility(null, currentlyVisible = false))
        // 已经藏过：仍不可见可能只是我们藏的残留，不能把页面的"可见"覆盖成"不可见"
        assertEquals(true, OverflowMenuConfig.resolvePriorVisibility(true, currentlyVisible = false))
        assertEquals(false, OverflowMenuConfig.resolvePriorVisibility(false, currentlyVisible = false))
        // 已经藏过却又可见了：说明页面这次重新设成了可见
        assertEquals(true, OverflowMenuConfig.resolvePriorVisibility(false, currentlyVisible = true))
    }

    @Test
    fun `恢复默认只移除该页，其它页配置保留`() {
        val configs = mapOf(
            "A" to OverflowPageConfig(hidden = setOf("x")),
            "B" to OverflowPageConfig(order = listOf("y")),
        )
        val reset = OverflowMenuConfig.resetPage(configs, "A")
        assertEquals(setOf("B"), reset.keys)
        assertEquals(listOf("y"), reset["B"]?.order)
        // 对不存在的键调用无副作用
        assertEquals(configs, OverflowMenuConfig.resetPage(configs, "C"))
    }
}
