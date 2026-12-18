package io.legado.app.web.mcp

import com.google.gson.JsonObject
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.AndroidBookTagConfig
import io.legado.app.data.repository.BookTagRepository
import io.legado.app.utils.postEvent
import io.legado.app.web.mcp.McpModuleSupport.bool
import io.legado.app.web.mcp.McpModuleSupport.int
import io.legado.app.web.mcp.McpModuleSupport.string
import splitties.init.appCtx

/**
 * 书架标签 MCP 工具（13 个，本分支独有）。
 *
 * 只做"wire 层"：schema、参数上限、结果映射、写后刷新事件。所有标签语义都委托给
 * [BookTagRepository]，与标签管理页共用同一套写逻辑——工具与 UI 各维护一份是实现漂移的根源。
 *
 * 读工具一次性取 `allTagInfos` 在内存里过滤，**不用** `customTag LIKE`：
 * 子串会误命中，大小写也不可控。读工具不写回偏好（孤儿分组只在 stats 的 `orphan_groups` 里报告）。
 */
object BookshelfTagMcpTools {

    // ------------------------------------------------------------ schemas

    private val groupIdField = McpModuleSupport.field(
        "integer",
        "Group id: -1 all, -2 local, -3 audio, -4 network ungrouped, -5 local ungrouped, " +
            "-6 video, -11 update failed, >0 user group",
    )

    private val tagField = McpModuleSupport.field("string", "Tag name, case-insensitive, max 50 chars")

    private val tagsField = mapOf(
        "type" to "array",
        "maxItems" to BookTagRepository.MAX_TAGS_PER_CALL,
        "items" to McpModuleSupport.field(
            "string",
            "Tag name, max ${BookTagRepository.MAX_TAG_LENGTH} chars",
        ),
    )

    private val definitions: List<Map<String, Any>> = listOf(
        McpModuleSupport.tool(
            "bookshelf_tag_list",
            "List bookshelf tags per group. Tags come from group configuration, the books' " +
                "custom tags and (optionally) enabled smart tags. Read-only: orphan group " +
                "configuration is reported by bookshelf_tag_stats_get instead of being pruned.",
            mapOf(
                "group_ids" to mapOf(
                    "type" to "array",
                    "maxItems" to 64,
                    "items" to McpModuleSupport.field("integer", "Group id; omit to list all groups"),
                ),
                "include_smart" to McpModuleSupport.field("boolean", "Merge enabled smart tags, default false"),
                "include_hidden" to McpModuleSupport.field("boolean", "Keep hidden tags in the list, default true"),
                "keyword" to McpModuleSupport.field("string", "Case-insensitive tag filter"),
            ) + McpModuleSupport.paging,
        ),
        McpModuleSupport.tool(
            "bookshelf_tag_stats_get",
            "Bookshelf tag overview: total tags, per-group counts, books without any tag, " +
                "smart tag switch, tag bar switch and orphan group configuration.",
            emptyMap(),
        ),
        McpModuleSupport.tool(
            "bookshelf_tag_get",
            "Detail of one tag: its configuration (visibility/order) and the books that match it, " +
                "paged.",
            mapOf("tag" to tagField, "group_id" to groupIdField) + McpModuleSupport.paging,
            "tag",
        ),
        McpModuleSupport.tool(
            "bookshelf_book_tags_get",
            "Tags of one book: raw customTag, parsed custom tags and matched smart tags. " +
                "Locate the book by book_url, or work_key, or name+author.",
            mapOf(
                "book_url" to McpModuleSupport.field("string", "Exact book_url"),
                "work_key" to McpModuleSupport.field("string", "workKeyOf(name, author)"),
                "name" to McpModuleSupport.field("string", "Book name"),
                "author" to McpModuleSupport.field("string", "Book author"),
                "include_smart" to McpModuleSupport.field("boolean", "Include smart tags, default true"),
            ),
        ),
        McpModuleSupport.tool(
            "bookshelf_smart_tag_list",
            "List the 15 built-in smart tag rules with localized name/description, per-rule switch " +
                "and how many books they match.",
            emptyMap(),
        ),
        McpModuleSupport.tool(
            "bookshelf_book_tags_update",
            "Write a book's custom tags. mode=add|remove|replace|clear. New tags are registered " +
                "into the tag configuration of the book's user groups (same as the book info page).",
            mapOf(
                "book_url" to McpModuleSupport.field("string", "Exact book_url"),
                "mode" to McpModuleSupport.field("string", "add | remove | replace | clear"),
                "tags" to tagsField,
            ),
            "book_url",
            "mode",
        ),
        McpModuleSupport.tool(
            "bookshelf_tag_assign",
            "Bulk select/unselect one tag on up to 200 books. Books already in the target state " +
                "are reported as skipped.",
            mapOf(
                "tag" to tagField,
                "book_urls" to mapOf(
                    "type" to "array",
                    "minItems" to 1,
                    "maxItems" to BookTagRepository.MAX_BOOK_URLS,
                    "items" to McpModuleSupport.field("string", "Exact book_url"),
                ),
                "selected" to McpModuleSupport.field("boolean", "true=add tag, false=remove tag"),
            ),
            "tag",
            "book_urls",
            "selected",
        ),
        McpModuleSupport.tool(
            "bookshelf_tag_create",
            "Append tags to a group's tag configuration. Does not touch books, so a tag can exist " +
                "before any book uses it.",
            mapOf("group_id" to groupIdField, "tags" to tagsField),
            "group_id",
            "tags",
        ),
        McpModuleSupport.tool(
            "bookshelf_tag_rename",
            "Rename a tag globally: all books, all group configurations and all hidden sets.",
            mapOf(
                "old_tag" to tagField,
                "new_tag" to McpModuleSupport.field("string", "New tag name, max 50 chars"),
            ),
            "old_tag",
            "new_tag",
        ),
        McpModuleSupport.tool(
            "bookshelf_tag_delete",
            "Delete a tag inside one group (books of that group + that group's configuration and " +
                "hidden set). group_id=-1 removes it from every book and every group configuration.",
            mapOf("tag" to tagField, "group_id" to groupIdField),
            "tag",
        ),
        McpModuleSupport.tool(
            "bookshelf_tag_visibility_set",
            "Show or hide a tag in one group by maintaining its hidden set.",
            mapOf(
                "group_id" to groupIdField,
                "tag" to tagField,
                "visible" to McpModuleSupport.field("boolean", "true=visible, false=hidden"),
            ),
            "group_id",
            "tag",
            "visible",
        ),
        McpModuleSupport.tool(
            "bookshelf_tag_reorder",
            "Reorder a group's tags. Tags that are not listed keep their relative order and are " +
                "appended at the end.",
            mapOf(
                "group_id" to groupIdField,
                "ordered_tags" to mapOf(
                    "type" to "array",
                    "maxItems" to BookTagRepository.MAX_ORDERED_TAGS,
                    "items" to McpModuleSupport.field(
                        "string",
                        "Tag name, max ${BookTagRepository.MAX_TAG_LENGTH} chars",
                    ),
                ),
            ),
            "group_id",
            "ordered_tags",
        ),
        McpModuleSupport.tool(
            "bookshelf_smart_tag_set_enabled",
            "Switch the smart tag master switch (omit rule_id) or a single built-in rule.",
            mapOf(
                "enabled" to McpModuleSupport.field("boolean", "Target state"),
                "rule_id" to McpModuleSupport.field("string", "Rule id, e.g. unread; omit for the master switch"),
            ),
            "enabled",
        ),
    )

    fun tools(): List<Map<String, Any>> = definitions

    // --------------------------------------------------------------- entry

    fun call(name: String, arguments: JsonObject): Map<String, Any?>? =
        call(name, arguments, defaultRepository(), BookshelfMcpTools::resolveBook)

    /**
     * 供测试注入 DAO/配置与书籍定位器的重载。
     *
     * 默认实现会触摸 `appDb`/`appCtx`，纯 JVM 单测无法构造；把依赖显式传进来后，
     * 参数校验与结果结构都能在没有 Android 运行时的情况下覆盖。
     */
    internal fun call(
        name: String,
        arguments: JsonObject,
        repository: BookTagRepository,
        resolveBook: (JsonObject) -> Book?,
    ): Map<String, Any?>? {
        if (definitions.none { it["name"] == name }) return null
        return McpModuleSupport.timed(arguments) {
            try {
                McpModuleSupport.validate(name, arguments, definitions)
                dispatch(name, arguments, repository, resolveBook)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                failure(name, e.message ?: "invalid argument")
            }
        }
    }

    private fun defaultRepository(): BookTagRepository =
        BookTagRepository(appDb.bookDao, appDb.bookGroupDao, AndroidBookTagConfig(appCtx))

    private suspend fun dispatch(
        name: String,
        arguments: JsonObject,
        repository: BookTagRepository,
        resolveBook: (JsonObject) -> Book?,
    ): Map<String, Any?> = when (name) {
        "bookshelf_tag_list" -> {
            val groupIds = arguments.longArray("group_ids", 64)
            val includeSmart = arguments.bool("include_smart", false) == true
            val includeHidden = arguments.bool("include_hidden", true) ?: true
            val keyword = arguments.string("keyword")?.trim().orEmpty()
            val groups = repository.listGroupTags(groupIds, includeSmart, includeHidden)
            val entries = groups
                .flatMap { it.tags }
                .filter { keyword.isEmpty() || it.tag.contains(keyword, ignoreCase = true) }
                .map { entry ->
                    mapOf(
                        "tag" to entry.tag,
                        "group_id" to entry.groupId,
                        "group_name" to entry.groupName,
                        "order" to entry.order,
                        "visible" to entry.visible,
                        "assigned_count" to entry.assignedCount,
                        "source" to entry.source,
                    )
                }
            val data = McpModuleSupport.page(entries, arguments, "tags").toMutableMap()
            data["groups"] = groups.map { group ->
                mapOf(
                    "group_id" to group.groupId,
                    "group_name" to group.groupName,
                    "tag_count" to group.tags.size,
                )
            }
            success(name, data)
        }

        "bookshelf_tag_stats_get" -> {
            val stats = repository.tagStats()
            success(
                name,
                mapOf(
                    "tag_count" to stats.tagCount,
                    "group_count" to stats.groupCount,
                    "tagged_book_count" to stats.taggedBookCount,
                    "untagged_book_count" to stats.untaggedBookCount,
                    "groups" to stats.groups.map { group ->
                        mapOf(
                            "group_id" to group.groupId,
                            "group_name" to group.groupName,
                            "tag_count" to group.tagCount,
                            "tagged_book_count" to group.taggedBookCount,
                        )
                    },
                    "smart_tags_enabled" to stats.smartTagsEnabled,
                    "tag_bar_enabled" to stats.tagBarEnabled,
                    "orphan_groups" to stats.orphanGroups,
                ),
            )
        }

        "bookshelf_tag_get" -> {
            val tag = arguments.requiredTag("tag")
            val groupId = arguments.int("group_id", -1, Int.MIN_VALUE).toLong()
            val detail = repository.tagDetail(tag, groupId)
            val books = detail.books.map {
                mapOf("book_url" to it.bookUrl, "name" to it.name, "author" to it.author, "via" to it.via)
            }
            val data = McpModuleSupport.page(books, arguments, "books").toMutableMap()
            data["tag"] = detail.tag
            data["group_id"] = detail.groupId
            data["group_name"] = detail.groupName
            data["visible"] = detail.visible
            data["order"] = detail.order
            success(name, data)
        }

        "bookshelf_book_tags_get" -> {
            val book = resolveBookOrThrow(arguments, resolveBook)
            val includeSmart = arguments.bool("include_smart", true) ?: true
            val view = repository.bookTags(book.bookUrl, includeSmart)
            success(
                name,
                mapOf(
                    "book_url" to view.bookUrl,
                    "custom_tag_raw" to view.customTagRaw,
                    "custom_tags" to view.customTags,
                    "smart_tags" to view.smartTags.map { mapOf("id" to it.id, "name" to it.name) },
                    "all_tags" to view.allTags,
                ),
            )
        }

        "bookshelf_smart_tag_list" -> {
            val state = repository.smartTagState()
            success(
                name,
                mapOf(
                    "smart_tags_enabled" to state.enabled,
                    "smart_tags" to state.tags.map { tag ->
                        mapOf(
                            "id" to tag.id,
                            "name" to tag.name,
                            "description" to tag.description,
                            "enabled" to tag.enabled,
                            "assigned_count" to tag.assignedCount,
                        )
                    },
                ),
            )
        }

        "bookshelf_book_tags_update" -> {
            val bookUrl = arguments.string("book_url", required = true)!!
            val mode = arguments.string("mode", required = true)!!
            val tags = arguments.stringArray("tags", BookTagRepository.MAX_TAGS_PER_CALL)
            val result = repository.updateBookTags(bookUrl, mode, tags)
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            success(
                name,
                mapOf(
                    "book_url" to bookUrl,
                    "mode" to mode,
                    "before" to result.before,
                    "after" to result.after,
                    "changed" to result.changed,
                ),
            )
        }

        "bookshelf_tag_assign" -> {
            val tag = arguments.requiredTag("tag")
            val bookUrls = arguments.stringArray("book_urls", BookTagRepository.MAX_BOOK_URLS)
            require(bookUrls.isNotEmpty()) { "book_urls must not be empty" }
            require(bookUrls.distinct().size == bookUrls.size) { "book_urls must not contain duplicates" }
            val selected = arguments.bool("selected") ?: error("selected is required")
            val result = repository.assignTag(tag, bookUrls, selected)
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            success(
                name,
                mapOf("tag" to result.tag, "updated" to result.updated, "skipped" to result.skipped),
            )
        }

        "bookshelf_tag_create" -> {
            val groupId = arguments.int("group_id", 0, Int.MIN_VALUE).toLong()
            val tags = arguments.stringArray("tags", BookTagRepository.MAX_TAGS_PER_CALL)
            val finalTags = repository.createTags(groupId, tags)
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            success(name, mapOf("group_id" to groupId, "tags" to finalTags))
        }

        "bookshelf_tag_rename" -> {
            val oldTag = arguments.requiredTag("old_tag")
            val newTag = arguments.requiredTag("new_tag")
            val result = repository.renameTag(oldTag, newTag)
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            success(
                name,
                mapOf(
                    "old_tag" to result.oldTag,
                    "new_tag" to result.newTag,
                    "books_updated" to result.booksUpdated,
                    "groups_updated" to result.groupsUpdated,
                ),
            )
        }

        "bookshelf_tag_delete" -> {
            val tag = arguments.requiredTag("tag")
            val groupId = arguments.int("group_id", -1, Int.MIN_VALUE).toLong()
            val result = repository.deleteTag(tag, groupId)
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            success(
                name,
                mapOf(
                    "tag" to result.tag,
                    "group_id" to result.groupId,
                    "books_updated" to result.booksUpdated,
                    "groups_updated" to result.groupsUpdated,
                ),
            )
        }

        "bookshelf_tag_visibility_set" -> {
            val groupId = arguments.int("group_id", 0, Int.MIN_VALUE).toLong()
            val tag = arguments.requiredTag("tag")
            val visible = arguments.bool("visible") ?: error("visible is required")
            repository.setTagVisible(groupId, tag, visible)
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            success(name, mapOf("group_id" to groupId, "tag" to tag, "visible" to visible))
        }

        "bookshelf_tag_reorder" -> {
            val groupId = arguments.int("group_id", 0, Int.MIN_VALUE).toLong()
            val ordered = arguments.stringArray("ordered_tags", BookTagRepository.MAX_ORDERED_TAGS)
            val finalOrder = repository.reorderTags(groupId, ordered)
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            success(name, mapOf("group_id" to groupId, "tags" to finalOrder))
        }

        "bookshelf_smart_tag_set_enabled" -> {
            val enabled = arguments.bool("enabled") ?: error("enabled is required")
            val ruleId = arguments.string("rule_id")
            repository.setSmartTagEnabled(ruleId, enabled)
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            success(name, mapOf("rule_id" to ruleId, "enabled" to enabled))
        }

        else -> error("unknown tool: $name")
    }

    // ------------------------------------------------------------- helpers

    private fun resolveBookOrThrow(
        arguments: JsonObject,
        resolveBook: (JsonObject) -> Book?,
    ): Book {
        require(
            arguments.has("book_url") || arguments.has("work_key") ||
                (arguments.has("name") && arguments.has("author")),
        ) { "book_url, work_key or name+author is required" }
        return resolveBook(arguments)
            ?: throw IllegalArgumentException("book not found")
    }

    /** 整数数组；用于 group_ids（元素逐个校验，`McpModuleSupport.validate` 只看外层类型）。 */
    private fun JsonObject.longArray(key: String, maxItems: Int): List<Long> {
        val value = get(key) ?: return emptyList()
        require(value.isJsonArray) { "$key must be an array" }
        val array = value.asJsonArray
        require(array.size() <= maxItems) { "$key must contain at most $maxItems items" }
        return array.map { item ->
            require(item.isJsonPrimitive && item.asJsonPrimitive.isNumber) {
                "$key must contain integers"
            }
            runCatching { item.asBigDecimal.longValueExact() }.getOrElse {
                throw IllegalArgumentException("$key must contain integers")
            }
        }
    }

    /** 读取必填标签参数并校验单标签长度（schema 里的 maxLength 只是说明，这里真正拦）。 */
    private fun JsonObject.requiredTag(key: String): String {
        val tag = string(key, required = true)!!
        require(tag.trim().length <= BookTagRepository.MAX_TAG_LENGTH) {
            "$key must be at most ${BookTagRepository.MAX_TAG_LENGTH} chars"
        }
        return tag
    }

    /** 字符串数组；统一 trim、拒绝空项与超长项。 */
    private fun JsonObject.stringArray(key: String, maxItems: Int): List<String> {
        val value = get(key) ?: return emptyList()
        require(value.isJsonArray) { "$key must be an array" }
        val array = value.asJsonArray
        require(array.size() <= maxItems) { "$key must contain at most $maxItems items" }
        return array.map { item ->
            require(item.isJsonPrimitive && item.asJsonPrimitive.isString) {
                "$key must contain strings"
            }
            val text = item.asString.trim()
            require(text.isNotEmpty()) { "$key must not contain blank items" }
            require(text.length <= BookTagRepository.MAX_TAG_LENGTH) {
                "each item of $key must be at most ${BookTagRepository.MAX_TAG_LENGTH} chars"
            }
            text
        }
    }

    private fun endpointOf(name: String): String = when (name) {
        "bookshelf_tag_list" -> "native://bookshelf/tagList"
        "bookshelf_tag_stats_get" -> "native://bookshelf/tagStats"
        "bookshelf_tag_get" -> "native://bookshelf/tagDetail"
        "bookshelf_book_tags_get" -> "native://bookshelf/bookTags"
        "bookshelf_smart_tag_list" -> "native://bookshelf/smartTagList"
        "bookshelf_book_tags_update" -> "native://bookshelf/bookTagsUpdate"
        "bookshelf_tag_assign" -> "native://bookshelf/tagAssign"
        "bookshelf_tag_create" -> "native://bookshelf/tagCreate"
        "bookshelf_tag_rename" -> "native://bookshelf/tagRename"
        "bookshelf_tag_delete" -> "native://bookshelf/tagDelete"
        "bookshelf_tag_visibility_set" -> "native://bookshelf/tagVisibility"
        "bookshelf_tag_reorder" -> "native://bookshelf/tagReorder"
        "bookshelf_smart_tag_set_enabled" -> "native://bookshelf/smartTagEnabled"
        else -> "native://bookshelf/$name"
    }

    private fun success(name: String, data: Any?): Map<String, Any?> = mapOf(
        "ok" to true,
        "upstream_endpoint" to endpointOf(name),
        "normalized_data" to data,
        "raw_upstream" to null,
        "warnings" to emptyList<String>(),
        "session_id" to null,
    )

    private fun failure(name: String, message: String): Map<String, Any?> = mapOf(
        "ok" to false,
        "upstream_endpoint" to endpointOf(name),
        "normalized_data" to null,
        "raw_upstream" to null,
        "warnings" to listOf(message),
        "session_id" to null,
    )
}
