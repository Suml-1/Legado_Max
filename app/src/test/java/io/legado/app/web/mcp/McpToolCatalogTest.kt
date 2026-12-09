package io.legado.app.web.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [McpToolCatalog] 一致性测试：管理页的模块开关与 `tools/list` 共用这份目录，
 * 工具归属错位会直接表现为"页面显示的数字对不上/关不掉某个工具"。
 *
 * 这里钉死两条不变式：
 * 1. 所有已注册工具（协议层 + 各模块 `tools()`）都必须归属且只归属一个模块；
 * 2. 目录里不能有"幽灵工具"（注册表里查不到的名字），否则开关永远关不掉它。
 *
 * 纯 JVM：`tools()` 只拼 schema，不触碰 Android 运行时。
 */
class McpToolCatalogTest {

    /** 协议层工具（实现在 [McpServer]，schema 不经过任何模块 `tools()`）。 */
    private val protocolToolNames = setOf(
        "legado_ping",
        "legado_get_api_summary",
        "book_source_list",
        "book_source_stats_get",
        "book_source_get",
        "book_source_explore_kinds_get",
        "book_source_save",
        "book_source_delete",
        "book_source_set_enabled",
        "book_source_debug",
        "book_search",
        "network_log_list",
        "network_log_get",
        "network_log_clear",
        "debug_log_list",
        "debug_log_get",
        "debug_log_clear"
    )

    /** 所有已注册工具：协议层 + 各模块 `tools()`（与 [McpServer.moduleToolProviders] 同一份清单）。 */
    private val registeredToolNames: Set<String> = protocolToolNames +
        BookshelfMcpTools.tools().mapNotNull { it["name"] as? String }.toSet() +
        BookshelfTagMcpTools.tools().mapNotNull { it["name"] as? String }.toSet() +
        SettingsMcpTools.tools().mapNotNull { it["name"] as? String }.toSet() +
        (RssSourceMcpTools.tools() + RssContentMcpTools.tools())
            .mapNotNull { it["name"] as? String }.toSet() +
        ExploreMcpTools.tools().mapNotNull { it["name"] as? String }.toSet()

    @Test
    fun everyRegisteredToolBelongsToExactlyOneModule() {
        val duplicated = registeredToolNames
            .map { name -> name to McpToolCatalog.modules.count { name in it.toolNames } }
            .filter { (_, count) -> count != 1 }
        assertTrue("归属不唯一的工具: $duplicated", duplicated.isEmpty())
        registeredToolNames.forEach { name ->
            assertNotNull("工具未登记到任何模块: $name", McpToolCatalog.moduleOf(name))
        }
    }

    @Test
    fun catalogHasNoPhantomTools() {
        val phantom = McpToolCatalog.allToolNames - registeredToolNames
        assertTrue("目录里有未注册的工具: $phantom", phantom.isEmpty())
    }

    @Test
    fun moduleIdsCoverEveryDeclaredModule() {
        assertEquals(
            setOf(
                McpToolCatalog.GENERAL,
                McpToolCatalog.BOOK_SOURCE,
                McpToolCatalog.EXPLORE,
                McpToolCatalog.RSS,
                McpToolCatalog.BOOKSHELF,
                McpToolCatalog.TAGS,
                McpToolCatalog.SETTINGS,
                McpToolCatalog.DEVELOPER
            ),
            McpToolCatalog.modules.map { it.id }.toSet()
        )
    }

    @Test
    fun everyModuleHasAtLeastOneTool() {
        val empty = McpToolCatalog.modules.filter { it.toolNames.isEmpty() }.map { it.id }
        assertTrue("模块没有登记任何工具: $empty", empty.isEmpty())
    }

    @Test
    fun enabledModulesHonoursDisabledIds() {
        val disabled = McpToolCatalog.enabledModules(setOf(McpToolCatalog.GENERAL, McpToolCatalog.DEVELOPER))
        assertEquals(
            McpToolCatalog.modules.size - 2,
            disabled.size
        )
        assertTrue(disabled.none { it.id == McpToolCatalog.GENERAL })
    }
}
