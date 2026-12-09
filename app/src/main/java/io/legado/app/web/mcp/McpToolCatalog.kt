package io.legado.app.web.mcp

import androidx.annotation.StringRes
import io.legado.app.R

/**
 * One MCP tool module: the unit the user can switch off in the management page.
 *
 * Modules are the only grouping concept we keep from the reference branch's internal
 * catalog. The AI-only "capability / internal write / needs confirmation" model is
 * deliberately dropped: this branch has no built-in AI consumer, and the HTTP MCP
 * surface has a single trust level.
 */
data class McpToolModule(
    val id: String,
    @StringRes val titleRes: Int,
    val toolNames: Set<String>
)

/**
 * Single source of truth for "which module owns which MCP tool".
 *
 * Both `tools/list` filtering and the management page read this catalog, so the
 * module switch shown in the UI can never disagree with what the server registers.
 * Every tool name must belong to exactly one module; a tool that is missing here
 * would silently become unswitchable, which is why the module lookup is exhaustive
 * and unit-tested (see `McpToolCatalogTest` in the plan).
 *
 * Empty sets are intentional placeholders: modules are declared up front so the
 * switches, tool counts and string resources stay stable while later waves append
 * their tools to the owning module.
 */
object McpToolCatalog {

    const val GENERAL = "general"
    const val BOOK_SOURCE = "book_source"
    const val EXPLORE = "explore"
    const val RSS = "rss"
    const val BOOKSHELF = "bookshelf"
    const val TAGS = "tags"
    const val SETTINGS = "settings"
    const val DEVELOPER = "developer"

    val modules: List<McpToolModule> = listOf(
        McpToolModule(
            id = GENERAL,
            titleRes = R.string.mcp_module_general,
            toolNames = setOf("legado_ping", "legado_get_api_summary")
        ),
        McpToolModule(
            id = BOOK_SOURCE,
            titleRes = R.string.mcp_module_book_source,
            toolNames = emptySet()
        ),
        McpToolModule(
            id = EXPLORE,
            titleRes = R.string.mcp_module_explore,
            toolNames = emptySet()
        ),
        McpToolModule(
            id = RSS,
            titleRes = R.string.mcp_module_rss,
            toolNames = emptySet()
        ),
        McpToolModule(
            id = BOOKSHELF,
            titleRes = R.string.mcp_module_bookshelf,
            toolNames = emptySet()
        ),
        McpToolModule(
            id = TAGS,
            titleRes = R.string.mcp_module_tags,
            toolNames = emptySet()
        ),
        McpToolModule(
            id = SETTINGS,
            titleRes = R.string.mcp_module_settings,
            toolNames = emptySet()
        ),
        McpToolModule(
            id = DEVELOPER,
            titleRes = R.string.mcp_module_developer,
            toolNames = emptySet()
        )
    )

    /** Declared after [modules] so it can be built from it; insertion order follows the catalog. */
    val allToolNames: Set<String> = modules.flatMapTo(linkedSetOf()) { it.toolNames }

    private val moduleByToolName: Map<String, McpToolModule> =
        linkedMapOf<String, McpToolModule>().apply {
            modules.forEach { module ->
                module.toolNames.forEach { toolName ->
                    // Keep the first owner stable: a tool registered under two modules would
                    // make the module switch ambiguous; the catalog test asserts no duplicates.
                    if (!containsKey(toolName)) put(toolName, module)
                }
            }
        }

    fun moduleOf(toolName: String): McpToolModule? = moduleByToolName[toolName]

    fun enabledModules(disabledIds: Set<String>): List<McpToolModule> =
        modules.filter { it.id !in disabledIds }
}
