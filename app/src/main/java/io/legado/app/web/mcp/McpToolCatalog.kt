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
            toolNames = setOf(
                "book_source_list",
                "book_source_stats_get",
                "book_source_get",
                "book_source_explore_kinds_get",
                "book_source_save",
                "book_source_delete",
                "book_source_set_enabled",
                "book_source_debug",
                "book_search"
            )
        ),
        McpToolModule(
            id = EXPLORE,
            titleRes = R.string.mcp_module_explore,
            toolNames = setOf(
                "explore_source_list",
                "explore_source_set_enabled",
                "explore_books",
                "explore_book_info"
            )
        ),
        McpToolModule(
            id = RSS,
            titleRes = R.string.mcp_module_rss,
            toolNames = setOf(
                "rss_source_list",
                "rss_source_stats_get",
                "rss_source_get",
                "rss_source_save",
                "rss_source_import",
                "rss_source_export",
                "rss_source_delete",
                "rss_source_set_enabled",
                "rss_source_categories",
                "rss_source_debug",
                "rss_articles_fetch",
                "rss_article_list",
                "rss_article_get",
                "rss_article_content_get",
                "rss_star_list",
                "rss_star_get",
                "rss_star_save",
                "rss_star_delete",
                "rss_read_record_list",
                "rss_read_record_get",
                "rss_read_record_save",
                "rss_read_record_delete",
                "rss_rule_subscription_list",
                "rss_rule_subscription_get",
                "rss_rule_subscription_save",
                "rss_rule_subscription_delete",
                "rss_rule_subscription_refresh"
            )
        ),
        McpToolModule(
            id = BOOKSHELF,
            titleRes = R.string.mcp_module_bookshelf,
            toolNames = setOf(
                "bookshelf_stats_get",
                "bookshelf_book_list",
                "bookshelf_book_get",
                "bookshelf_current_book_get",
                "bookshelf_book_upsert",
                "bookshelf_book_delete",
                "bookshelf_group_list",
                "bookshelf_group_get",
                "bookshelf_group_upsert",
                "bookshelf_group_delete",
                "bookshelf_book_group_update",
                "bookshelf_chapter_list",
                "bookshelf_chapter_content_get",
                "bookshelf_text_window_get",
                "bookshelf_chapter_snippets_get",
                "bookshelf_text_search",
                "bookshelf_cache_status_get",
                "bookshelf_cache_download",
                "bookshelf_cache_clear",
                "bookshelf_bookmark_list",
                "bookshelf_bookmark_get",
                "bookshelf_bookmark_upsert",
                "bookshelf_bookmark_delete",
                "bookshelf_read_record_list",
                "bookshelf_read_record_get",
                "bookshelf_read_record_upsert",
                "bookshelf_read_record_delete",
                "bookshelf_search",
                "bookshelf_book_sources_get",
                "bookshelf_change_source_preview",
                "bookshelf_replace_rule_list",
                "bookshelf_replace_rule_get",
                "bookshelf_replace_rule_upsert",
                "bookshelf_replace_rule_delete",
                "bookshelf_replace_rule_set_enabled",
                "bookshelf_replace_rule_draft_upsert",
                "bookshelf_replace_rule_draft_apply",
                "bookshelf_replace_rule_rollback"
            )
        ),
        McpToolModule(
            id = TAGS,
            titleRes = R.string.mcp_module_tags,
            toolNames = setOf(
                "bookshelf_tag_list",
                "bookshelf_tag_stats_get",
                "bookshelf_tag_get",
                "bookshelf_book_tags_get",
                "bookshelf_smart_tag_list",
                "bookshelf_book_tags_update",
                "bookshelf_tag_assign",
                "bookshelf_tag_create",
                "bookshelf_tag_rename",
                "bookshelf_tag_delete",
                "bookshelf_tag_visibility_set",
                "bookshelf_tag_reorder",
                "bookshelf_smart_tag_set_enabled"
            )
        ),
        McpToolModule(
            id = SETTINGS,
            titleRes = R.string.mcp_module_settings,
            toolNames = setOf(
                "settings_rule_stats_get",
                "settings_txt_toc_rule_list",
                "settings_txt_toc_rule_get",
                "settings_txt_toc_rule_upsert",
                "settings_txt_toc_rule_delete",
                "settings_txt_toc_rule_set_enabled",
                "settings_replace_rule_list",
                "settings_replace_rule_get",
                "settings_replace_rule_upsert",
                "settings_replace_rule_delete",
                "settings_replace_rule_set_enabled",
                "settings_dict_rule_list",
                "settings_dict_rule_get",
                "settings_dict_rule_upsert",
                "settings_dict_rule_delete",
                "settings_dict_rule_set_enabled"
            )
        ),
        McpToolModule(
            id = DEVELOPER,
            titleRes = R.string.mcp_module_developer,
            toolNames = setOf(
                "network_log_list",
                "network_log_get",
                "network_log_clear",
                "debug_log_list",
                "debug_log_get",
                "debug_log_clear"
            )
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
