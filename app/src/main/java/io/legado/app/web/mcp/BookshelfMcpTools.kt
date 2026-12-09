package io.legado.app.web.mcp

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.legado.app.constant.AppConst
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.ReadRecordShow
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.book.isUpError
import io.legado.app.help.book.isVideo
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.model.CacheBook
import io.legado.app.model.ReadBook
import io.legado.app.utils.GSON
import kotlinx.coroutines.runBlocking
import splitties.init.appCtx
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * 书架模块的 MCP 工具实现（38 个工具）。
 *
 * 移植自参考分支 `NG_main` 的 `BookshelfMcpTools`，按本分支的数据模型做了三处裁剪：
 * - **删除 6 个角色卡工具**：本分支没有 `BookCharacter` / `BookCharacterProfile` / `bookCharacterDao`，
 *   保留工具只会把"点了就报错"的能力暴露给客户端。
 * - **work_key 自建**：参考分支借角色卡实体的 `workKey()` 生成身份键；本分支用 [workKeyOf] 在本文件内生成，
 *   因为 work_key 是跨工具、跨书源的身份键（换源后 bookUrl 会变，name+author 不会），格式必须稳定。
 * - **缓存三工具改写**：本分支没有 `AudioDownloadCache` / `BookCacheManager`，离线缓存由
 *   "章节文本文件 + media3 媒体缓存 + cache_manifest.json" 三部分组成，判定与清理都要走对应的现有 API。
 */
object BookshelfMcpTools {

    private const val DEFAULT_LIST_LIMIT = 50
    private const val MAX_LIST_LIMIT = 200
    private const val DEFAULT_CONTENT_LIMIT = 20_000
    private const val MAX_CONTENT_LIMIT = 120_000
    private const val DEFAULT_WINDOW_CHAPTERS = 1
    private const val MAX_WINDOW_CHAPTERS = 20
    private const val DEFAULT_SNIPPET_CHARS = 200
    private const val MAX_SNIPPET_CHARS = 2_000
    private const val MAX_SNIPPET_CHAPTERS = 80
    private const val DEFAULT_CHAPTER_LIST_LIMIT = 100
    private const val MAX_CHAPTER_LIST_LIMIT = 300
    private const val DEFAULT_TEXT_SEARCH_MATCHED_CHAPTERS = 200
    private const val MAX_TEXT_SEARCH_MATCHED_CHAPTERS = 500
    private const val DEFAULT_TEXT_SEARCH_SNIPPETS_PER_CHAPTER = 2
    private const val MAX_TEXT_SEARCH_SNIPPETS_PER_CHAPTER = 5
    private const val DEFAULT_TEXT_SEARCH_CONTEXT_CHARS = 30
    private const val MAX_TEXT_SEARCH_CONTEXT_CHARS = 200
    private const val DEFAULT_TEXT_SEARCH_TIME_BUDGET_MS = 15_000
    private const val MAX_TEXT_SEARCH_TIME_BUDGET_MS = 60_000
    private const val DEFAULT_TEXT_SEARCH_SNIPPET_BUDGET_CHARS = 20_000
    private const val MAX_TEXT_SEARCH_SNIPPET_BUDGET_CHARS = 60_000
    private const val MAX_CACHE_STATUS_CHAPTERS = 500
    private const val DRAFT_REPLACE_RULE_GROUP = "AI草稿"
    private val snippetHtmlTagRegex = Regex("<[^>]{0,300}>")
    private val snippetWhitespaceRegex = Regex("\\s+")

    fun tools(): List<Map<String, Any>> {
        return listOf(
            tool(
                name = "bookshelf_group_list",
                description = "List bookshelf groups, including built-in group ids and current book counts.",
                properties = emptyMap()
            ),
            tool(
                name = "bookshelf_group_get",
                description = "Get one bookshelf group by group_id or group_name.",
                properties = mapOf(
                    "group_id" to numberSchema("Optional BookGroup.groupId"),
                    "group_name" to stringSchema("Optional BookGroup.groupName")
                )
            ),
            tool(
                name = "bookshelf_group_upsert",
                description = "Create or update one custom bookshelf group. Built-in groups cannot be changed through MCP.",
                properties = mapOf(
                    "group" to mapOf("type" to "object", "description" to "BookGroup fields")
                ),
                required = listOf("group")
            ),
            tool(
                name = "bookshelf_group_delete",
                description = "Delete custom bookshelf groups by id or name. Default only deletes empty groups.",
                properties = mapOf(
                    "group_ids" to arraySchema("BookGroup.groupId list"),
                    "group_names" to arraySchema("BookGroup.groupName list"),
                    "only_empty" to booleanSchema("Default true. When false, remove group bits from books before deleting.")
                )
            ),
            tool(
                name = "bookshelf_stats_get",
                description = "Return lightweight bookshelf book counts and group counts without listing books.",
                properties = mapOf(
                    "include_not_shelf" to booleanSchema("Include temporary books not formally added to shelf")
                )
            ),
            tool(
                name = "bookshelf_book_list",
                description = "List bookshelf books with optional group and keyword filters.",
                properties = mapOf(
                    "group_id" to numberSchema("Optional BookGroup.groupId filter"),
                    "keyword" to stringSchema("Optional keyword matched against name, author, originName, origin, kind, or intro"),
                    "offset" to numberSchema("Default 0"),
                    "limit" to numberSchema("Default 50, max 200"),
                    "include_not_shelf" to booleanSchema("Include temporary books not formally added to shelf")
                )
            ),
            tool(
                name = "bookshelf_book_get",
                description = "Get one bookshelf book by stable work_key, by name and author, or by current source-specific book_url.",
                properties = mapOf(
                    "work_key" to stringSchema("Stable work identity, usually 'book name + newline + author'. Prefer this over book_url for AI workflows."),
                    "book_url" to stringSchema("Current Book.bookUrl. Source-specific and may change after changing source."),
                    "name" to stringSchema("Book.name"),
                    "author" to stringSchema("Book.author")
                )
            ),
            tool(
                name = "bookshelf_book_upsert",
                description = "Create or replace one bookshelf book from a complete Book JSON object. Book.bookUrl is still required as the current source instance address; existing books are detected by bookUrl or by name+author.",
                properties = mapOf(
                    "book" to mapOf("type" to "object", "description" to "Complete Book fields. Must include current source-specific bookUrl, name, and author.")
                ),
                required = listOf("book")
            ),
            tool(
                name = "bookshelf_book_delete",
                description = "Delete bookshelf books by book_url.",
                properties = mapOf("book_urls" to arraySchema("Book.bookUrl list")),
                required = listOf("book_urls")
            ),
            tool(
                name = "bookshelf_book_group_update",
                description = "Batch add, remove, or replace custom bookshelf group membership for books.",
                properties = mapOf(
                    "book_urls" to arraySchema("Book.bookUrl list"),
                    "group_ids" to arraySchema("BookGroup.groupId list"),
                    "group_names" to arraySchema("BookGroup.groupName list"),
                    "mode" to mapOf(
                        "type" to "string",
                        "enum" to listOf("add", "remove", "replace"),
                        "default" to "add"
                    ),
                    "create_missing_groups" to booleanSchema("Default true when group_names are supplied")
                ),
                required = listOf("book_urls")
            ),
            tool(
                name = "bookshelf_current_book_get",
                description = "Return the active reading book when available, otherwise the most recently read text book.",
                properties = emptyMap()
            ),
            tool(
                name = "bookshelf_chapter_list",
                description = "List chapters for one book. Default returns a paged compact list only; pass start/limit/end and include_detail=true only when full chapter fields are needed. This only reads local toc/cache state and never fetches remote content.",
                properties = mapOf(
                    "work_key" to stringSchema("Stable work identity. Prefer this when available."),
                    "book_url" to stringSchema("Current Book.bookUrl. Source-specific and may change after changing source."),
                    "name" to stringSchema("Book.name"),
                    "author" to stringSchema("Book.author"),
                    "start" to numberSchema("Optional inclusive chapter index"),
                    "end" to numberSchema("Optional exclusive chapter index. Output is still capped by limit/max 300 unless include_all=true"),
                    "limit" to numberSchema("Default 100, max 300. Prefer paging for long books"),
                    "keyword" to stringSchema("Optional chapter title keyword"),
                    "include_cache_status" to booleanSchema("Include per-chapter cached/local availability"),
                    "include_detail" to booleanSchema("Default false. When true includes url/base_url/resource_url/start/end/variable/tag fields for the returned page"),
                    "include_all" to booleanSchema("Default false. Avoid in AI chat; allows returning the whole requested range")
                )
            ),
            tool(
                name = "bookshelf_chapter_content_get",
                description = "Read cached or local chapter content for one chapter. This never triggers network fetching.",
                properties = mapOf(
                    "work_key" to stringSchema("Stable work identity. Prefer this when available."),
                    "book_url" to stringSchema("Current Book.bookUrl. Source-specific and may change after changing source."),
                    "name" to stringSchema("Book.name"),
                    "author" to stringSchema("Book.author"),
                    "chapter_index" to numberSchema("BookChapter.index"),
                    "include_title" to booleanSchema("Prefix title before content, default true"),
                    "char_limit" to numberSchema("Default 20000, max 120000; use 0 to return full content")
                ),
                required = listOf("chapter_index")
            ),
            tool(
                name = "bookshelf_text_window_get",
                description = "Read a cached/local text window across adjacent chapters for AI context.",
                properties = mapOf(
                    "work_key" to stringSchema("Stable work identity. Prefer this when available."),
                    "book_url" to stringSchema("Current Book.bookUrl. Source-specific and may change after changing source."),
                    "name" to stringSchema("Book.name"),
                    "author" to stringSchema("Book.author"),
                    "start_chapter_index" to numberSchema("Inclusive chapter index"),
                    "chapter_count" to numberSchema("Default 1, max 20"),
                    "char_limit" to numberSchema("Default 20000, max 120000; use 0 to return full content")
                ),
                required = listOf("start_chapter_index")
            ),
            tool(
                name = "bookshelf_chapter_snippets_get",
                description = "Read head/tail snippets for selected cached or local chapters. This never triggers network fetching.",
                properties = mapOf(
                    "work_key" to stringSchema("Stable work identity. Prefer this when available."),
                    "book_url" to stringSchema("Current Book.bookUrl. Source-specific and may change after changing source."),
                    "name" to stringSchema("Book.name"),
                    "author" to stringSchema("Book.author"),
                    "chapter_indexes" to arraySchema("BookChapter.index list returned by bookshelf_chapter_list. Zero-based indexes."),
                    "ranges" to arraySchema("Array of {start,end}; start inclusive, end exclusive, using BookChapter.index"),
                    "start" to numberSchema("Optional inclusive chapter index for one range"),
                    "end" to numberSchema("Optional exclusive chapter index for one range"),
                    "head_chars" to numberSchema("Default 200, max 2000. Characters from chapter start after AI sanitization."),
                    "tail_chars" to numberSchema("Default 200, max 2000. Characters from chapter end after AI sanitization."),
                    "include_title" to booleanSchema("Include chapter titles in the aggregate text, default true"),
                    "max_total_chars" to numberSchema("Default 20000, max 120000. Caps aggregate snippet text and per-item included snippet fields.")
                )
            ),
            tool(
                name = "bookshelf_text_search",
                description = "Locate literal keywords inside one book's cached/local chapter text and return a compact chapter hit list. " +
                    "Use this before reading a whole book: pass a character name plus all aliases in one call, then read only the chapters that matched. " +
                    "This never triggers network fetching and returns no chapter body unless include_snippets=true.",
                properties = mapOf(
                    "work_key" to stringSchema("Stable work identity. Prefer this when available."),
                    "book_url" to stringSchema("Current Book.bookUrl. Source-specific and may change after changing source."),
                    "name" to stringSchema("Book.name"),
                    "author" to stringSchema("Book.author"),
                    "query" to stringSchema("Single literal keyword. Prefer queries when a character has aliases."),
                    "queries" to mapOf(
                        "type" to "array",
                        "description" to "Up to 10 literal keywords. A character name plus aliases is the intended use.",
                        "items" to mapOf("type" to "string"),
                        "maxItems" to 10
                    ),
                    "ignore_case" to booleanSchema("Default true."),
                    "start_chapter_index" to numberSchema("Inclusive scan start, default 0"),
                    "end_chapter_index" to numberSchema("Inclusive scan end. Omit to scan to the last chapter."),
                    "max_matched_chapters" to numberSchema("Default 200, max 500. Stop scanning once this many chapters matched."),
                    "include_snippets" to booleanSchema("Default false. Keep false to save tokens; enable only to verify a hit is a person rather than a word collision."),
                    "snippet_chars" to numberSchema("Context characters on each side, default 30, max 200. One snippet is capped at 600 chars."),
                    "snippets_per_chapter" to numberSchema("Default 2, max 5, per query."),
                    "max_total_snippet_chars" to numberSchema("Default 20000, max 60000. Caps all snippet text in one response."),
                    "time_budget_ms" to numberSchema("Default 15000, max 60000. Returns partial results when exceeded."),
                    "apply_replace" to booleanSchema("Default false. Apply this book's replace/purify rules before matching.")
                )
            ),
            tool(
                name = "bookshelf_cache_status_get",
                description = "Return cached/local availability for a chapter range. Audio books report complete offline audio rather than saved resource URLs.",
                properties = mapOf(
                    "work_key" to stringSchema("Stable work identity. Prefer this when available."),
                    "book_url" to stringSchema("Current Book.bookUrl. Source-specific and may change after changing source."),
                    "name" to stringSchema("Book.name"),
                    "author" to stringSchema("Book.author"),
                    "start" to numberSchema("Optional inclusive chapter index"),
                    "end" to numberSchema("Optional exclusive chapter index")
                )
            ),
            tool(
                name = "bookshelf_cache_download",
                description = "Start offline caching for selected chapters. Audio books download complete media; other books cache chapter content. This may perform network requests. Use chapter_indexes or ranges; ranges use start inclusive and end exclusive.",
                properties = mapOf(
                    "work_key" to stringSchema("Stable work identity. Prefer this when available."),
                    "book_url" to stringSchema("Current Book.bookUrl. Source-specific and may change after changing source."),
                    "name" to stringSchema("Book.name"),
                    "author" to stringSchema("Book.author"),
                    "chapter_indexes" to arraySchema("BookChapter.index list returned by bookshelf_chapter_list. Zero-based indexes."),
                    "ranges" to arraySchema("Array of {start,end}; start inclusive, end exclusive, using BookChapter.index"),
                    "start" to numberSchema("Optional inclusive chapter index for one range"),
                    "end" to numberSchema("Optional exclusive chapter index for one range"),
                    "refresh_existing" to booleanSchema("Default false. When true, delete the selected content or audio cache before enqueuing the download.")
                )
            ),
            tool(
                name = "bookshelf_cache_clear",
                description = "Clear cached chapter content and downloaded audio. Pass chapter_indexes/ranges/start/end to clear selected chapters, or clear_book=true to clear the whole book cache.",
                properties = mapOf(
                    "work_key" to stringSchema("Stable work identity. Prefer this when available."),
                    "book_url" to stringSchema("Current Book.bookUrl. Source-specific and may change after changing source."),
                    "name" to stringSchema("Book.name"),
                    "author" to stringSchema("Book.author"),
                    "chapter_indexes" to arraySchema("BookChapter.index list returned by bookshelf_chapter_list. Zero-based indexes."),
                    "ranges" to arraySchema("Array of {start,end}; start inclusive, end exclusive, using BookChapter.index"),
                    "start" to numberSchema("Optional inclusive chapter index for one range"),
                    "end" to numberSchema("Optional exclusive chapter index for one range"),
                    "clear_book" to booleanSchema("Required true when no chapter selection is supplied. Clears the whole book cache folder.")
                )
            ),
            tool(
                name = "bookshelf_bookmark_list",
                description = "List bookmarks globally or for one book.",
                properties = mapOf(
                    "work_key" to stringSchema("Optional stable work identity used to resolve name/author"),
                    "book_url" to stringSchema("Optional current Book.bookUrl used to resolve name/author"),
                    "name" to stringSchema("Optional Book.name filter"),
                    "author" to stringSchema("Optional Book.author filter"),
                    "keyword" to stringSchema("Optional keyword matched against chapterName, bookText, or content"),
                    "offset" to numberSchema("Default 0"),
                    "limit" to numberSchema("Default 50, max 200")
                )
            ),
            tool(
                name = "bookshelf_bookmark_get",
                description = "Get one bookmark by primary time.",
                properties = mapOf("time" to numberSchema("Bookmark.time")),
                required = listOf("time")
            ),
            tool(
                name = "bookshelf_bookmark_upsert",
                description = "Create or update one bookmark. Supplying work_key, name/author, or book_url fills bookName/bookAuthor when omitted.",
                properties = mapOf(
                    "work_key" to stringSchema("Optional stable work identity"),
                    "book_url" to stringSchema("Optional current Book.bookUrl"),
                    "name" to stringSchema("Optional Book.name"),
                    "author" to stringSchema("Optional Book.author"),
                    "bookmark" to mapOf("type" to "object")
                ),
                required = listOf("bookmark")
            ),
            tool(
                name = "bookshelf_bookmark_delete",
                description = "Delete bookmarks by primary time.",
                properties = mapOf("times" to arraySchema("Bookmark.time list")),
                required = listOf("times")
            ),
            tool(
                name = "bookshelf_read_record_list",
                description = "List aggregated read records grouped by book name.",
                properties = mapOf(
                    "keyword" to stringSchema("Optional keyword matched against book name"),
                    "sort" to mapOf(
                        "type" to "string",
                        "enum" to listOf("name", "read_time", "last_read"),
                        "default" to "name"
                    ),
                    "offset" to numberSchema("Default 0"),
                    "limit" to numberSchema("Default 50, max 200")
                )
            ),
            tool(
                name = "bookshelf_read_record_get",
                description = "Get read record aggregate and per-device rows by book name.",
                properties = mapOf("book_name" to stringSchema("ReadRecord.bookName")),
                required = listOf("book_name")
            ),
            tool(
                name = "bookshelf_read_record_upsert",
                description = "Create or update one read record row. Defaults device_id to current device id.",
                properties = mapOf("record" to mapOf("type" to "object")),
                required = listOf("record")
            ),
            tool(
                name = "bookshelf_read_record_delete",
                description = "Delete all read record rows for one book name.",
                properties = mapOf("book_name" to stringSchema("ReadRecord.bookName")),
                required = listOf("book_name")
            ),
            tool(
                name = "bookshelf_search",
                description = "Alias of book_search, kept under the bookshelf module namespace.",
                properties = mapOf(
                    "key" to stringSchema("Book name, author, or keyword"),
                    "scope" to stringSchema("Optional Legado SearchScope string. Empty means all enabled sources."),
                    "wait_for_finish" to booleanSchema("Default false"),
                    "min_results" to numberSchema("Default 1"),
                    "timeout_seconds" to numberSchema("Default 30")
                ),
                required = listOf("key")
            ),
            tool(
                name = "bookshelf_book_sources_get",
                description = "List cached enabled source candidates for a book, usually produced by search/change-source flows.",
                properties = mapOf(
                    "work_key" to stringSchema("Stable work identity. Prefer this when available."),
                    "book_url" to stringSchema("Current Book.bookUrl. Source-specific and may change after changing source."),
                    "name" to stringSchema("Book.name"),
                    "author" to stringSchema("Book.author")
                )
            ),
            tool(
                name = "bookshelf_change_source_preview",
                description = "Preview cached source candidates for a book. This does not apply source changes.",
                properties = mapOf(
                    "work_key" to stringSchema("Stable work identity. Prefer this when available."),
                    "book_url" to stringSchema("Current Book.bookUrl. Source-specific and may change after changing source."),
                    "name" to stringSchema("Book.name"),
                    "author" to stringSchema("Book.author")
                )
            ),
            tool(
                name = "bookshelf_replace_rule_list",
                description = "List replace rules, optionally filtered by book scope, group, enabled state, or text scope.",
                properties = mapOf(
                    "work_key" to stringSchema("Optional stable work identity used to resolve a book scope"),
                    "book_url" to stringSchema("Optional current Book.bookUrl used to resolve a book scope"),
                    "name" to stringSchema("Optional Book.name used with author to resolve a book scope"),
                    "author" to stringSchema("Optional Book.author used with name to resolve a book scope"),
                    "group" to stringSchema("Optional group keyword"),
                    "scope" to stringSchema("Optional scope keyword"),
                    "enabled" to booleanSchema("Optional enabled filter"),
                    "offset" to numberSchema("Default 0"),
                    "limit" to numberSchema("Default 50, max 200")
                )
            ),
            tool(
                name = "bookshelf_replace_rule_get",
                description = "Get one replacement rule by id.",
                properties = mapOf("id" to numberSchema("ReplaceRule.id")),
                required = listOf("id")
            ),
            tool(
                name = "bookshelf_replace_rule_upsert",
                description = "Create or update replacement rules, optionally scoped to one book.",
                properties = mapOf(
                    "work_key" to stringSchema("Optional stable work identity used to resolve the book name scope"),
                    "book_url" to stringSchema("Optional current Book.bookUrl used to resolve the book name scope"),
                    "name" to stringSchema("Optional Book.name used with author to resolve the book name scope"),
                    "author" to stringSchema("Optional Book.author used with name to resolve the book name scope"),
                    "rule" to mapOf("type" to "object"),
                    "rules" to arraySchema("ReplaceRule objects")
                )
            ),
            tool(
                name = "bookshelf_replace_rule_delete",
                description = "Delete replacement rules by id.",
                properties = mapOf("ids" to arraySchema("ReplaceRule.id list")),
                required = listOf("ids")
            ),
            tool(
                name = "bookshelf_replace_rule_set_enabled",
                description = "Enable or disable replacement rules by id.",
                properties = mapOf(
                    "ids" to arraySchema("ReplaceRule.id list"),
                    "enabled" to booleanSchema("Default true")
                ),
                required = listOf("ids")
            ),
            tool(
                name = "bookshelf_replace_rule_draft_upsert",
                description = "Write replacement rule records in draft group. This persists data and is not a chat preview cache. When book_url is supplied and scope is omitted, the book name is used as scope.",
                properties = mapOf(
                    "work_key" to stringSchema("Optional stable work identity used to resolve the book name scope"),
                    "book_url" to stringSchema("Optional current Book.bookUrl used to resolve the book name scope"),
                    "name" to stringSchema("Optional Book.name used with author to resolve the book name scope"),
                    "author" to stringSchema("Optional Book.author used with name to resolve the book name scope"),
                    "rule" to mapOf("type" to "object"),
                    "rules" to arraySchema("ReplaceRule objects")
                )
            ),
            tool(
                name = "bookshelf_replace_rule_draft_apply",
                description = "Enable or disable existing replacement rule draft records by id. This is a write operation.",
                properties = mapOf(
                    "ids" to arraySchema("ReplaceRule.id list"),
                    "enabled" to booleanSchema("Default true")
                ),
                required = listOf("ids")
            ),
            tool(
                name = "bookshelf_replace_rule_rollback",
                description = "Delete replacement rule draft records by id. This is a write operation intended for rollback after explicit user request.",
                properties = mapOf("ids" to arraySchema("ReplaceRule.id list")),
                required = listOf("ids")
            )
        )
    }

    fun resources(): List<Map<String, String>> {
        return listOf(
            mapOf(
                "uri" to "legado://schema/bookshelf",
                "name" to "bookshelf-mcp-schema",
                "description" to "Bookshelf MCP module interface summary",
                "mimeType" to "application/json"
            )
        )
    }

    fun readResource(uri: String): String? {
        if (uri != "legado://schema/bookshelf") return null
        return GSON.toJson(
            mapOf(
                "module" to "bookshelf",
                "submodules" to listOf(
                    "books_and_groups",
                    "chapters_content_cache",
                    "bookmarks",
                    "read_records",
                    "search_and_source_preview",
                    "replace_rules"
                ),
                "notes" to listOf(
                    "Chapter content tools only read cached or local book content.",
                    "Source change preview does not apply a source migration.",
                    "Draft tools are still write tools: they persist rows in the existing Legado tables and are not chat preview storage.",
                    "work_key is 'book name + newline + author'; it survives a source change, book_url does not."
                ),
                "tools" to tools().mapNotNull { it["name"] }
            )
        )
    }

    /**
     * 工具分发。
     *
     * `bookshelf_search` 与参考分支一样不在这里实现：它只是 `book_search` 的书架命名空间别名，
     * 由 `McpServer` 在进入本对象之前路由到搜索实现（本对象没有搜索会话状态）。
     */
    fun call(name: String, arguments: JsonObject): Map<String, Any?>? {
        return when (name) {
            "bookshelf_group_list" -> listGroups()
            "bookshelf_group_get" -> getGroup(arguments)
            "bookshelf_group_upsert" -> upsertGroup(arguments)
            "bookshelf_group_delete" -> deleteGroups(arguments)
            "bookshelf_stats_get" -> getStats(arguments)
            "bookshelf_book_list" -> listBooks(arguments)
            "bookshelf_book_get" -> getBook(arguments)
            "bookshelf_book_upsert" -> upsertBook(arguments)
            "bookshelf_book_delete" -> deleteBooks(arguments)
            "bookshelf_book_group_update" -> updateBookGroups(arguments)
            "bookshelf_current_book_get" -> getCurrentBook()
            "bookshelf_chapter_list" -> listChapters(arguments)
            "bookshelf_chapter_content_get" -> getChapterContent(arguments)
            "bookshelf_text_window_get" -> getTextWindow(arguments)
            "bookshelf_chapter_snippets_get" -> getChapterSnippets(arguments)
            "bookshelf_text_search" -> searchText(arguments)
            "bookshelf_cache_status_get" -> getCacheStatus(arguments)
            "bookshelf_cache_download" -> downloadCache(arguments)
            "bookshelf_cache_clear" -> clearCache(arguments)
            "bookshelf_bookmark_list" -> listBookmarks(arguments)
            "bookshelf_bookmark_get" -> getBookmark(arguments)
            "bookshelf_bookmark_upsert" -> upsertBookmark(arguments)
            "bookshelf_bookmark_delete" -> deleteBookmarks(arguments)
            "bookshelf_read_record_list" -> listReadRecords(arguments)
            "bookshelf_read_record_get" -> getReadRecord(arguments)
            "bookshelf_read_record_upsert" -> upsertReadRecord(arguments)
            "bookshelf_read_record_delete" -> deleteReadRecord(arguments)
            "bookshelf_book_sources_get" -> getBookSources(arguments)
            "bookshelf_change_source_preview" -> getSourcePreview(arguments)
            "bookshelf_replace_rule_list" -> listReplaceRules(arguments)
            "bookshelf_replace_rule_get" -> getReplaceRule(arguments)
            "bookshelf_replace_rule_upsert" -> upsertReplaceRule(arguments)
            "bookshelf_replace_rule_delete" -> deleteReplaceRules(arguments)
            "bookshelf_replace_rule_set_enabled" -> setReplaceRulesEnabled(arguments)
            "bookshelf_replace_rule_draft_upsert" -> upsertReplaceRuleDraft(arguments)
            "bookshelf_replace_rule_draft_apply" -> applyReplaceRuleDraft(arguments)
            "bookshelf_replace_rule_rollback" -> rollbackReplaceRuleDraft(arguments)
            else -> null
        }
    }

    private fun listGroups(): Map<String, Any?> {
        val groups = appDb.bookGroupDao.all.map { group ->
            group.toMcpMap(bookCount = booksForGroup(group.groupId, includeNotShelf = false).size)
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/groups",
            normalizedData = mapOf(
                "groups" to groups,
                "total" to groups.size
            )
        )
    }

    private fun getGroup(arguments: JsonObject): Map<String, Any?> {
        val group = arguments.get("group_id").asLongOrNull()?.let { appDb.bookGroupDao.getByID(it) }
            ?: arguments.get("group_name").asStringOrNull()?.takeIf { it.isNotBlank() }
                ?.let { appDb.bookGroupDao.getByName(it) }
            ?: return notFound("native://bookshelf/group", "未找到分组，请检查 group_id 或 group_name")
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/group",
            normalizedData = group.toMcpMap(bookCount = booksForGroup(group.groupId, includeNotShelf = false).size)
        )
    }

    private fun upsertGroup(arguments: JsonObject): Map<String, Any?> {
        val input = arguments.get("group")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalArgumentException("group is required")
        val requestedId = input.get("group_id").asLongOrNull()
            ?: input.get("groupId").asLongOrNull()
        if (requestedId != null && requestedId < 0L) {
            throw IllegalArgumentException("built-in groups cannot be changed through MCP")
        }
        val groupName = input.get("group_name").asStringOrNull()
            ?: input.get("groupName").asStringOrNull()
        val existing = requestedId?.takeIf { it > 0L }?.let { appDb.bookGroupDao.getByID(it) }
            ?: groupName?.takeIf { it.isNotBlank() }?.let { appDb.bookGroupDao.getByName(it) }
        if (existing?.groupId != null && existing.groupId < 0L) {
            throw IllegalArgumentException("built-in groups cannot be changed through MCP")
        }
        if (existing == null && !appDb.bookGroupDao.canAddGroup) {
            throw IllegalStateException("book group limit reached")
        }
        val group = (existing ?: BookGroup(groupId = requestedId?.takeIf { it > 0L } ?: appDb.bookGroupDao.getUnusedId())).apply {
            this.groupName = groupName?.takeIf { it.isNotBlank() } ?: this.groupName
            if (this.groupName.isBlank()) throw IllegalArgumentException("group.group_name is required")
            cover = input.get("cover").asStringOrNull() ?: cover
            order = input.get("order").asIntOrNull() ?: order.takeIf { existing != null } ?: (appDb.bookGroupDao.maxOrder + 1)
            enableRefresh = input.get("enable_refresh").asBooleanOrNull()
                ?: input.get("enableRefresh").asBooleanOrNull()
                        ?: enableRefresh
            show = input.get("show").asBooleanOrNull() ?: show
            bookSort = input.get("book_sort").asIntOrNull()
                ?: input.get("bookSort").asIntOrNull()
                        ?: bookSort
            onlyUpdateRead = input.get("only_update_read").asBooleanOrNull()
                ?: input.get("onlyUpdateRead").asBooleanOrNull()
                        ?: onlyUpdateRead
        }
        appDb.bookGroupDao.insert(group)
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/groupUpsert",
            normalizedData = mapOf(
                "group" to group.toMcpMap(bookCount = booksForGroup(group.groupId, includeNotShelf = false).size),
                "created" to (existing == null)
            )
        )
    }

    private fun deleteGroups(arguments: JsonObject): Map<String, Any?> {
        val ids = arguments.get("group_ids").asLongListOrEmpty()
        val names = arguments.get("group_names").asStringListOrNull().orEmpty()
        if (ids.isEmpty() && names.isEmpty()) {
            throw IllegalArgumentException("group_ids or group_names is required")
        }
        val onlyEmpty = arguments.get("only_empty").asBooleanOrNull() ?: true
        val groups = (ids.mapNotNull { appDb.bookGroupDao.getByID(it) } +
                names.mapNotNull { appDb.bookGroupDao.getByName(it) })
            .distinctBy { it.groupId }
        val deleted = mutableListOf<BookGroup>()
        val skipped = mutableListOf<Map<String, Any?>>()
        groups.forEach { group ->
            val count = booksForGroup(group.groupId, includeNotShelf = true).size
            when {
                group.groupId < 0L -> skipped.add(mapOf("group_id" to group.groupId, "reason" to "built_in_group"))
                onlyEmpty && count > 0 -> skipped.add(mapOf("group_id" to group.groupId, "reason" to "not_empty", "book_count" to count))
                else -> {
                    appDb.bookDao.removeGroup(group.groupId)
                    appDb.bookGroupDao.delete(group)
                    deleted.add(group)
                }
            }
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/groupDelete",
            normalizedData = mapOf(
                "requested" to (ids.size + names.size),
                "deleted_count" to deleted.size,
                "deleted" to deleted.map { it.toMcpMap(bookCount = 0) },
                "skipped" to skipped
            )
        )
    }

    /**
     * 统计里不再返回"总阅读时长"：本分支没有 `ReadingTimeTotalDao`，
     * `readRecord` 按设备各存一份，直接求和会把多设备进度重复计算。
     */
    private fun getStats(arguments: JsonObject): Map<String, Any?> {
        val includeNotShelf = arguments.get("include_not_shelf").asBooleanOrNull() ?: false
        val books = booksForGroup(null, includeNotShelf)
        val allBooks = appDb.bookDao.all
        val groups = appDb.bookGroupDao.all.map { group ->
            group.toMcpMap(bookCount = booksForGroup(group.groupId, includeNotShelf).size)
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/stats",
            normalizedData = mapOf(
                "total" to books.size,
                "include_not_shelf" to includeNotShelf,
                "not_shelf" to allBooks.count { it.isNotShelf },
                "type_counts" to mapOf(
                    "text" to books.count { it.type and BookType.text > 0 },
                    "image" to books.count { it.isImage },
                    "audio" to books.count { it.isAudio },
                    "video" to books.count { it.isVideo },
                    "local" to books.count { it.isLocal },
                    "network_text" to books.count { !it.isLocal && !it.isAudio && !it.isVideo },
                    "update_error" to books.count { it.isUpError }
                ),
                "group_total" to groups.size,
                "groups" to groups
            )
        )
    }

    private fun listBooks(arguments: JsonObject): Map<String, Any?> {
        val groupId = arguments.get("group_id").asLongOrNull()
        val keyword = arguments.get("keyword").asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val offset = (arguments.get("offset").asIntOrNull() ?: 0).coerceAtLeast(0)
        val limit = (arguments.get("limit").asIntOrNull() ?: DEFAULT_LIST_LIMIT)
            .coerceIn(1, MAX_LIST_LIMIT)
        val includeNotShelf = arguments.get("include_not_shelf").asBooleanOrNull() ?: false
        val filtered = booksForGroup(groupId, includeNotShelf)
            .filter { keyword == null || it.matchesBookKeyword(keyword) }
            .sortedWith(compareByDescending<Book> { it.durChapterTime }.thenBy { it.name })
        val page = filtered.drop(offset).take(limit).map { it.toMcpSummary() }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/books",
            normalizedData = mapOf(
                "books" to page,
                "offset" to offset,
                "limit" to limit,
                "total" to filtered.size,
                "has_more" to (offset + page.size < filtered.size)
            )
        )
    }

    private fun getBook(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
            ?: return notFound("native://bookshelf/book", "未找到书籍，请检查 work_key、book_url 或 name/author")
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/book",
            normalizedData = book.toMcpDetail()
        )
    }

    private fun upsertBook(arguments: JsonObject): Map<String, Any?> {
        val input = arguments.get("book")?.takeIf { it.isJsonObject }
            ?: throw IllegalArgumentException("book is required")
        val book = runCatching { GSON.fromJson(input, Book::class.java) }.getOrNull()
            ?: throw IllegalArgumentException("book cannot be parsed")
        if (book.bookUrl.isBlank()) throw IllegalArgumentException("book.book_url/bookUrl is required")
        if (book.name.isBlank()) throw IllegalArgumentException("book.name is required")
        if (book.author.isBlank()) throw IllegalArgumentException("book.author is required")
        val existing = appDb.bookDao.getBook(book.bookUrl)
            ?: appDb.bookDao.getBook(book.name, book.author)
        appDb.bookDao.insert(book)
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/bookUpsert",
            normalizedData = mapOf(
                "book" to appDb.bookDao.getBook(book.bookUrl)?.toMcpDetail(),
                "created" to (existing == null),
                "replaced_book_url" to existing?.bookUrl?.takeIf { it != book.bookUrl }
            )
        )
    }

    private fun deleteBooks(arguments: JsonObject): Map<String, Any?> {
        val urls = arguments.get("book_urls").asStringListOrNull().orEmpty()
        if (urls.isEmpty()) throw IllegalArgumentException("book_urls is required")
        val books = urls.mapNotNull { appDb.bookDao.getBook(it) }
        if (books.isNotEmpty()) {
            appDb.bookDao.delete(*books.toTypedArray())
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/bookDelete",
            normalizedData = mapOf(
                "requested" to urls.size,
                "deleted_count" to books.size,
                "deleted" to books.map { it.toMcpSummary() }
            ),
            warnings = if (books.size == urls.size) emptyList() else listOf("部分 book_url 未找到")
        )
    }

    private fun updateBookGroups(arguments: JsonObject): Map<String, Any?> {
        val urls = arguments.get("book_urls").asStringListOrNull().orEmpty()
        if (urls.isEmpty()) throw IllegalArgumentException("book_urls is required")
        val mode = arguments.get("mode").asStringOrNull()?.trim()?.lowercase()
            ?.takeIf { it in setOf("add", "remove", "replace") }
            ?: "add"
        val createMissingGroups = arguments.get("create_missing_groups").asBooleanOrNull() ?: true
        val groupIds = linkedSetOf<Long>()
        arguments.get("group_ids").asLongListOrEmpty()
            .filter { it > 0L }
            .forEach { groupIds.add(it) }
        arguments.get("group_names").asStringListOrNull().orEmpty().forEach { name ->
            val existing = appDb.bookGroupDao.getByName(name)
            val group = existing ?: if (createMissingGroups) {
                val created = BookGroup(
                    groupId = appDb.bookGroupDao.getUnusedId(),
                    groupName = name,
                    order = appDb.bookGroupDao.maxOrder + 1
                )
                appDb.bookGroupDao.insert(created)
                created
            } else {
                null
            }
            group?.takeIf { it.groupId > 0L }?.let { groupIds.add(it.groupId) }
        }
        if (mode != "replace" && groupIds.isEmpty()) {
            throw IllegalArgumentException("group_ids or group_names is required")
        }
        val mask = groupIds.fold(0L) { acc, id -> acc or id }
        val books = urls.mapNotNull { appDb.bookDao.getBook(it) }
        val updated = books.map { book ->
            val oldGroup = book.group
            book.group = when (mode) {
                "remove" -> book.group and mask.inv()
                "replace" -> mask
                else -> book.group or mask
            }
            appDb.bookDao.update(book)
            mapOf(
                "book_url" to book.bookUrl,
                "name" to book.name,
                "old_group" to oldGroup,
                "new_group" to book.group,
                "group_names" to appDb.bookGroupDao.getGroupNames(book.group)
            )
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/bookGroupUpdate",
            normalizedData = mapOf(
                "mode" to mode,
                "group_ids" to groupIds.toList(),
                "requested_books" to urls.size,
                "updated_count" to updated.size,
                "updated" to updated
            ),
            warnings = if (books.size == urls.size) emptyList() else listOf("部分 book_url 未找到")
        )
    }

    private fun getCurrentBook(): Map<String, Any?> {
        val activeBook = ReadBook.book
        val book = activeBook ?: appDb.bookDao.lastReadBook
        if (book == null) {
            return notFound("native://bookshelf/currentBook", "当前没有正在阅读或最近阅读的文本书籍")
        }
        val isActive = activeBook?.bookUrl == book.bookUrl
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/currentBook",
            normalizedData = mapOf(
                "is_reading_active" to isActive,
                "book" to book.toMcpDetail(),
                "runtime_progress" to if (isActive) {
                    mapOf(
                        "dur_chapter_index" to ReadBook.durChapterIndex,
                        "dur_chapter_pos" to ReadBook.durChapterPos,
                        "chapter_size" to ReadBook.chapterSize,
                        "simulated_chapter_size" to ReadBook.simulatedChapterSize
                    )
                } else {
                    null
                }
            )
        )
    }

    private fun listChapters(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
            ?: return notFound("native://bookshelf/chapters", "未找到书籍，请检查 work_key、book_url 或 name/author")
        val all = appDb.bookChapterDao.getChapterList(book.bookUrl)
        val start = (arguments.get("start").asIntOrNull() ?: 0).coerceAtLeast(0)
        val includeAll = arguments.get("include_all").asBooleanOrNull() ?: false
        val limit = if (includeAll) {
            Int.MAX_VALUE
        } else {
            (arguments.get("limit").asIntOrNull() ?: DEFAULT_CHAPTER_LIST_LIMIT)
                .coerceIn(1, MAX_CHAPTER_LIST_LIMIT)
        }
        val requestedEnd = arguments.get("end").asIntOrNull()
            ?: min(all.size, start + limit)
        val end = min(requestedEnd.coerceIn(start, all.size), start + limit)
        val keyword = arguments.get("keyword").asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val includeCacheStatus = arguments.get("include_cache_status").asBooleanOrNull() ?: false
        val includeDetail = arguments.get("include_detail").asBooleanOrNull() ?: false
        val filtered = all.asSequence()
            .filter { it.index in start until end }
            .filter { keyword == null || it.title.contains(keyword, ignoreCase = true) }
            .map { it.toMcpMap(book, includeCacheStatus, includeDetail) }
            .toList()
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/chapters",
            normalizedData = mapOf(
                "book" to book.toMcpSummary(),
                "chapters" to filtered,
                "start" to start,
                "end" to end,
                "limit" to limit.takeIf { it != Int.MAX_VALUE },
                "total" to all.size,
                "filtered_total" to filtered.size,
                "has_more" to (end < all.size),
                "compact" to !includeDetail,
                "truncated_by_mcp" to (!includeAll && requestedEnd > end)
            ),
            warnings = if (!includeAll && (requestedEnd > end || end < all.size)) {
                listOf("章节列表默认分页并使用精简字段；需要更多章节请用 start/limit 继续分页，确需完整字段再传 include_detail=true")
            } else {
                emptyList()
            }
        )
    }

    private fun getChapterContent(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
            ?: return notFound("native://bookshelf/chapterContent", "未找到书籍，请检查 work_key、book_url 或 name/author")
        val chapterIndex = arguments.get("chapter_index").asIntOrNull()
            ?: throw IllegalArgumentException("chapter_index is required")
        val includeTitle = arguments.get("include_title").asBooleanOrNull() ?: true
        val charLimit = (arguments.get("char_limit").asIntOrNull() ?: DEFAULT_CONTENT_LIMIT)
            .coerceIn(0, MAX_CONTENT_LIMIT)
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)
            ?: return notFound("native://bookshelf/chapterContent", "未找到章节，请检查 chapter_index")
        val rawContent = BookHelp.getContent(book, chapter)
        val hasContent = rawContent != null
        val modelContent = rawContent?.let(McpTextSanitizer::forModel)
        val fullText = if (modelContent != null && includeTitle) {
            chapter.title + "\n" + modelContent
        } else {
            modelContent
        }
        val limited = fullText.limitText(charLimit)
        return toolResult(
            ok = hasContent,
            upstreamEndpoint = "native://bookshelf/chapterContent",
            normalizedData = mapOf(
                "book" to book.toMcpSummary(),
                "chapter" to chapter.toMcpMap(book, includeCacheStatus = true, includeDetail = true),
                "has_content" to hasContent,
                "content" to limited.text,
                "content_chars" to (fullText?.length ?: 0),
                "content_sha256" to fullText?.sha256Hex(),
                "raw_content_chars" to (rawContent?.length ?: 0),
                "removed_non_text_chars" to maxOf(0, (rawContent?.length ?: 0) - (modelContent?.length ?: 0)),
                "sanitized_for_ai" to true,
                "truncated_by_mcp" to limited.truncated
            ),
            warnings = if (hasContent) {
                emptyList()
            } else {
                listOf("章节正文未缓存且不是可直接读取的本地书籍；MCP 不会主动联网抓取正文")
            }
        )
    }

    private fun getTextWindow(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
            ?: return notFound("native://bookshelf/textWindow", "未找到书籍，请检查 work_key、book_url 或 name/author")
        val start = arguments.get("start_chapter_index").asIntOrNull()
            ?: throw IllegalArgumentException("start_chapter_index is required")
        val chapterCount = (arguments.get("chapter_count").asIntOrNull() ?: DEFAULT_WINDOW_CHAPTERS)
            .coerceIn(1, MAX_WINDOW_CHAPTERS)
        val charLimit = (arguments.get("char_limit").asIntOrNull() ?: DEFAULT_CONTENT_LIMIT)
            .coerceIn(0, MAX_CONTENT_LIMIT)
        val chapters = appDb.bookChapterDao.getChapterList(
            book.bookUrl,
            start.coerceAtLeast(0),
            mcpInclusiveChapterEnd(start, chapterCount)
        )
        var remaining = charLimit
        val items = mutableListOf<Map<String, Any?>>()
        val textParts = mutableListOf<String>()
        chapters.forEach { chapter ->
            val rawContent = BookHelp.getContent(book, chapter)
            val modelContent = rawContent?.let(McpTextSanitizer::forModel)
            val block = if (modelContent == null) {
                null
            } else {
                chapter.title + "\n" + modelContent
            }
            val limited = block.limitText(remaining)
            if (limited.text != null) {
                textParts.add(limited.text)
                remaining = max(0, remaining - limited.text.length)
            }
            items.add(
                mapOf(
                    "index" to chapter.index,
                    "chapter_number" to (chapter.index + 1),
                    "title" to chapter.title,
                    "has_content" to (rawContent != null),
                    "content_chars" to (block?.length ?: 0),
                    "content_sha256" to block?.sha256Hex(),
                    "raw_content_chars" to (rawContent?.length ?: 0),
                    "removed_non_text_chars" to maxOf(
                        0,
                        (rawContent?.length ?: 0) - (modelContent?.length ?: 0)
                    ),
                    "included_chars" to (limited.text?.length ?: 0),
                    "truncated_by_mcp" to limited.truncated
                )
            )
        }
        val missing = items.filter { it["has_content"] != true }.map { it["index"] }
        val windowText = textParts.joinToString("\n\n")
        return toolResult(
            ok = chapters.isNotEmpty(),
            upstreamEndpoint = "native://bookshelf/textWindow",
            normalizedData = mapOf(
                "book" to book.toMcpSummary(),
                "start_chapter_index" to start,
                "chapter_count" to chapterCount,
                "chapters" to items,
                "missing_chapter_indexes" to missing,
                "text" to windowText,
                "text_sha256" to windowText.sha256Hex(),
                "char_limit" to charLimit,
                "sanitized_for_ai" to true,
                "truncated_by_mcp" to items.any { it["truncated_by_mcp"] == true }
            ),
            warnings = if (missing.isEmpty()) {
                emptyList()
            } else {
                listOf("部分章节未缓存且不是可直接读取的本地书籍；MCP 不会主动联网抓取正文")
            }
        )
    }

    private fun getChapterSnippets(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
            ?: return notFound("native://bookshelf/chapterSnippets", "未找到书籍，请检查 work_key、book_url 或 name/author")
        val selection = selectChapters(arguments, book, allowWholeBook = false)
        if (selection.chapters.isEmpty()) {
            throw IllegalArgumentException("chapter_indexes, ranges, or start/end is required")
        }
        val headChars = (arguments.get("head_chars").asIntOrNull() ?: DEFAULT_SNIPPET_CHARS)
            .coerceIn(0, MAX_SNIPPET_CHARS)
        val tailChars = (arguments.get("tail_chars").asIntOrNull() ?: DEFAULT_SNIPPET_CHARS)
            .coerceIn(0, MAX_SNIPPET_CHARS)
        val includeTitle = arguments.get("include_title").asBooleanOrNull() ?: true
        val maxTotalChars = (arguments.get("max_total_chars").asIntOrNull() ?: DEFAULT_CONTENT_LIMIT)
            .coerceIn(0, MAX_CONTENT_LIMIT)
        val selectedChapters = selection.chapters.take(MAX_SNIPPET_CHAPTERS)
        var remaining = maxTotalChars
        val items = mutableListOf<Map<String, Any?>>()
        val textParts = mutableListOf<String>()

        selectedChapters.forEach { chapter ->
            val rawContent = BookHelp.getContent(book, chapter)
            val modelContent = rawContent?.let(McpTextSanitizer::forModel)
            val hasContent = modelContent != null
            val aggregateParts = mutableListOf<String>()
            if (includeTitle && remaining > 0) {
                val title = chapter.title.take(remaining)
                aggregateParts.add(title)
                remaining -= title.length
            }
            var head: String? = null
            var tail: String? = null
            if (modelContent != null && remaining > 0) {
                val headLimit = min(headChars, remaining)
                head = modelContent.take(headLimit).takeIf { it.isNotEmpty() }
                remaining -= head?.length ?: 0

                if (tailChars > 0 && modelContent.length > (head?.length ?: 0) && remaining > 0) {
                    val tailLimit = min(tailChars, remaining)
                    tail = modelContent.takeLast(tailLimit).takeIf { it.isNotEmpty() }
                    remaining -= tail?.length ?: 0
                }
            }
            head?.let { aggregateParts.add(it) }
            tail?.let { aggregateParts.add(it) }
            if (aggregateParts.isNotEmpty()) {
                textParts.add(aggregateParts.joinToString("\n"))
            }
            val includedChars = (head?.length ?: 0) + (tail?.length ?: 0)
            val contentChars = modelContent?.length ?: 0
            items.add(
                mapOf(
                    "index" to chapter.index,
                    "chapter_number" to (chapter.index + 1),
                    "title" to chapter.title,
                    "has_content" to hasContent,
                    "head" to head,
                    "tail" to tail,
                    "content_chars" to contentChars,
                    "content_sha256" to modelContent?.sha256Hex(),
                    "raw_content_chars" to (rawContent?.length ?: 0),
                    "removed_non_text_chars" to maxOf(
                        0,
                        (rawContent?.length ?: 0) - contentChars
                    ),
                    "included_chars" to includedChars,
                    "middle_omitted" to (contentChars > includedChars),
                    "omitted_by_total_limit" to (hasContent && includedChars == 0 && remaining <= 0),
                    "sanitized_for_ai" to true
                )
            )
        }
        val missing = items.filter { it["has_content"] != true }.map { it["index"] }
        val aggregateText = textParts.joinToString("\n\n")
        val warnings = selection.warnings.toMutableList()
        if (selection.chapters.size > MAX_SNIPPET_CHAPTERS) {
            warnings.add("章节片段最多返回 $MAX_SNIPPET_CHAPTERS 章；其余章节已截断")
        }
        if (missing.isNotEmpty()) {
            warnings.add("部分章节未缓存且不是可直接读取的本地书籍；MCP 不会主动联网抓取正文")
        }
        return toolResult(
            ok = items.isNotEmpty(),
            upstreamEndpoint = "native://bookshelf/chapterSnippets",
            normalizedData = mapOf(
                "book" to book.toMcpSummary(),
                "requested_chapter_count" to selection.requestedCount,
                "returned_chapter_count" to items.size,
                "head_chars" to headChars,
                "tail_chars" to tailChars,
                "max_total_chars" to maxTotalChars,
                "chapters" to items,
                "missing_chapter_indexes" to missing,
                "text" to aggregateText,
                "text_sha256" to aggregateText.sha256Hex(),
                "total_included_chars" to aggregateText.length,
                "sanitized_for_ai" to true,
                "truncated_by_mcp" to (selection.chapters.size > MAX_SNIPPET_CHAPTERS || remaining <= 0)
            ),
            warnings = warnings
        )
    }

    private fun searchText(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
            ?: return notFound(
                "native://bookshelf/textSearch",
                "未找到书籍，请检查 work_key、book_url 或 name/author"
            )
        val queries = linkedSetOf<String>().apply {
            arguments.get("query").asStringOrNull()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let(::add)
            arguments.get("queries").asStringListOrNull()?.forEach { query ->
                query.trim().takeIf { it.isNotEmpty() }?.let(::add)
            }
        }.toList()
        require(queries.isNotEmpty()) { "query or queries is required" }
        require(queries.size <= 10) { "queries supports at most 10 items" }

        val ignoreCase = arguments.get("ignore_case").asBooleanOrNull() ?: true
        val compiledQueries = queries.map { McpTextQuery.compile(it, ignoreCase) }
        val startIndex = (arguments.get("start_chapter_index").asIntOrNull() ?: 0)
            .coerceAtLeast(0)
        val endIndex = arguments.get("end_chapter_index").asIntOrNull()
        val maxMatchedChapters = (arguments.get("max_matched_chapters").asIntOrNull()
            ?: DEFAULT_TEXT_SEARCH_MATCHED_CHAPTERS)
            .coerceIn(1, MAX_TEXT_SEARCH_MATCHED_CHAPTERS)
        val includeSnippets = arguments.get("include_snippets").asBooleanOrNull() ?: false
        val snippetChars = (arguments.get("snippet_chars").asIntOrNull()
            ?: DEFAULT_TEXT_SEARCH_CONTEXT_CHARS)
            .coerceIn(0, MAX_TEXT_SEARCH_CONTEXT_CHARS)
        val snippetsPerChapter = (arguments.get("snippets_per_chapter").asIntOrNull()
            ?: DEFAULT_TEXT_SEARCH_SNIPPETS_PER_CHAPTER)
            .coerceIn(1, MAX_TEXT_SEARCH_SNIPPETS_PER_CHAPTER)
        val maxTotalSnippetChars = (arguments.get("max_total_snippet_chars").asIntOrNull()
            ?: DEFAULT_TEXT_SEARCH_SNIPPET_BUDGET_CHARS)
            .coerceIn(0, MAX_TEXT_SEARCH_SNIPPET_BUDGET_CHARS)
        val timeBudgetMs = (arguments.get("time_budget_ms").asIntOrNull()
            ?: DEFAULT_TEXT_SEARCH_TIME_BUDGET_MS)
            .coerceIn(1_000, MAX_TEXT_SEARCH_TIME_BUDGET_MS)
        val applyReplace = arguments.get("apply_replace").asBooleanOrNull() ?: false

        val allChapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
        val targetChapters = allChapters.filter { chapter ->
            chapter.index >= startIndex &&
                (endIndex == null || chapter.index <= endIndex) &&
                !chapter.isVolume
        }
        val startedAt = System.currentTimeMillis()
        val processor = if (applyReplace) {
            ContentProcessor.get(book).apply { upReplaceRules() }
        } else {
            null
        }
        val chapterHits = mutableListOf<Map<String, Any?>>()
        val queryStats = compiledQueries.associateWith { intArrayOf(0, 0) }
        var scannedChapters = 0
        var missingChapters = 0
        var lastScannedIndex: Int? = null
        var stoppedByLimit = false
        var stoppedByTime = false
        var snippetCharsUsed = 0
        var stoppedBySnippetBudget = false

        for (chapter in targetChapters) {
            if (chapterHits.size >= maxMatchedChapters) {
                stoppedByLimit = true
                break
            }
            if (System.currentTimeMillis() - startedAt >= timeBudgetMs.toLong()) {
                stoppedByTime = true
                break
            }
            lastScannedIndex = chapter.index
            scannedChapters++
            val rawContent = BookHelp.getContent(book, chapter)
            if (rawContent.isNullOrBlank()) {
                missingChapters++
                continue
            }
            val content = try {
                if (processor != null) {
                    processor.getContent(
                        book = book,
                        chapter = chapter,
                        content = rawContent,
                        includeTitle = false,
                        useReplace = true,
                        chineseConvert = false,
                        reSegment = false
                    ).toString()
                } else {
                    McpTextSanitizer.forModel(rawContent)
                }
            } catch (e: Exception) {
                missingChapters++
                continue
            }
            val counts = linkedMapOf<String, Int>()
            compiledQueries.forEach { query ->
                val count = query.count(content)
                if (count > 0) {
                    counts[query.text] = count
                    queryStats.getValue(query).let { stat ->
                        stat[0]++
                        stat[1] += count
                    }
                }
            }
            if (counts.isEmpty()) continue
            chapterHits.add(
                buildMap<String, Any?> {
                    put("index", chapter.index)
                    put("chapter_number", chapter.index + 1)
                    put("title", chapter.title)
                    put("count", counts.values.sum())
                    put("hits", counts)
                    if (includeSnippets) {
                        val snippets = mutableListOf<Map<String, Any?>>()
                        queryLoop@ for (query in compiledQueries) {
                            if (counts[query.text] == null) continue@queryLoop
                            if (stoppedBySnippetBudget) break@queryLoop
                            for (snippet in query.snippets(content, snippetsPerChapter, snippetChars)) {
                                val text = snippet.stripSnippetMarkup()
                                if (text.isEmpty()) continue
                                if (snippetCharsUsed + text.length > maxTotalSnippetChars) {
                                    stoppedBySnippetBudget = true
                                    break@queryLoop
                                }
                                snippetCharsUsed += text.length
                                snippets.add(
                                    mapOf(
                                        "query" to query.text,
                                        "text" to text
                                    )
                                )
                            }
                        }
                        if (snippets.isNotEmpty()) {
                            put("snippets", snippets)
                        }
                    }
                }
            )
        }

        val lastTargetIndex = targetChapters.lastOrNull()?.index
        val truncated = stoppedByLimit || stoppedByTime
        val hasMore = truncated &&
            lastTargetIndex != null &&
            (lastScannedIndex == null || lastScannedIndex < lastTargetIndex)
        val totalMatches = queryStats.values.sumOf { it[1] }
        val warnings = buildList {
            if (missingChapters > 0) {
                add("有 $missingChapters 章正文未缓存或无法读取，已跳过；MCP 不会主动联网抓取正文")
            }
            if (stoppedByTime) {
                add("已达到时间预算 ${timeBudgetMs}ms，结果可能不完整")
            }
            if (stoppedByLimit) {
                add("已达到命中章节上限 $maxMatchedChapters，结果可能不完整")
            }
            if (hasMore && lastScannedIndex != null) {
                add("使用 next_start_chapter_index=${lastScannedIndex + 1} 继续扫描")
            }
            if (stoppedBySnippetBudget) {
                add("片段总字符已达到上限 ${maxTotalSnippetChars}，后续片段已截断；可减少查询词或调大 max_total_snippet_chars")
            }
            if (totalMatches == 0) {
                add("未找到匹配；请确认相关章节已缓存，或尝试别名或更短的词")
            }
            if (applyReplace) {
                add("匹配基于套用本书净化规则后的文本，片段位置与原始缓存文件可能存在偏移")
            }
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/textSearch",
            normalizedData = mapOf(
                "book" to book.toMcpSummary(),
                "queries" to compiledQueries.map { query ->
                    val stat = queryStats.getValue(query)
                    mapOf(
                        "query" to query.text,
                        "matched_chapters" to stat[0],
                        "total_matches" to stat[1],
                        "chapter_indexes" to chapterHits.mapNotNull { hit ->
                            val hits = hit["hits"] as? Map<*, *>
                            if (hits?.containsKey(query.text) == true) hit["index"] else null
                        }
                    )
                },
                "ignore_case" to ignoreCase,
                "apply_replace" to applyReplace,
                "start_chapter_index" to startIndex,
                "end_chapter_index" to endIndex,
                "scanned_chapters" to scannedChapters,
                "scanned_through_chapter_index" to lastScannedIndex,
                "total_chapters" to allChapters.size,
                "cached_chapters_scanned" to (scannedChapters - missingChapters),
                "missing_chapters" to missingChapters,
                "matched_chapters" to chapterHits.size,
                "total_matches" to totalMatches,
                "chapters" to chapterHits,
                "has_more" to hasMore,
                "next_start_chapter_index" to if (hasMore) lastScannedIndex?.plus(1) else null,
                "truncated_by_matched_chapter_limit" to stoppedByLimit,
                "truncated_by_time_budget" to stoppedByTime,
                "include_snippets" to includeSnippets,
                "snippet_total_chars" to snippetCharsUsed,
                "snippet_budget_chars" to if (includeSnippets) maxTotalSnippetChars else null,
                "truncated_by_snippet_budget" to stoppedBySnippetBudget,
                "sanitized_for_ai" to true
            ),
            warnings = warnings
        )
    }

    private fun getCacheStatus(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
            ?: return notFound("native://bookshelf/cacheStatus", "未找到书籍，请检查 work_key、book_url 或 name/author")
        val all = appDb.bookChapterDao.getChapterList(book.bookUrl)
        val start = (arguments.get("start").asIntOrNull() ?: 0).coerceAtLeast(0)
        val pageInfo = McpChapterPaging.page(
            allIndexes = all.map { it.index },
            start = start,
            end = arguments.get("end").asIntOrNull(),
            limit = MAX_CACHE_STATUS_CHAPTERS
        )
        val pageIndexes = pageInfo.indexes.toSet()
        val page = all.filter { it.index in pageIndexes }
        val statuses = page.map { chapter ->
            mapOf(
                "index" to chapter.index,
                "chapter_number" to (chapter.index + 1),
                "title" to chapter.title,
                "has_content" to chapterHasCache(book, chapter),
                "is_volume" to chapter.isVolume
            )
        }
        val cachedCount = statuses.count { it["has_content"] == true }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/cacheStatus",
            normalizedData = mapOf(
                "book" to book.toMcpSummary(),
                "start" to start,
                "end" to pageInfo.rangeEnd,
                "total_chapters" to all.size,
                "returned" to statuses.size,
                "cached_count" to cachedCount,
                "missing_count" to (statuses.size - cachedCount),
                "truncated_by_mcp" to pageInfo.hasMore,
                "next_start" to pageInfo.nextStart,
                "remaining" to pageInfo.remaining,
                "chapters" to statuses
            )
        )
    }

    private fun downloadCache(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
            ?: return notFound("native://bookshelf/cacheDownload", "未找到书籍，请检查 work_key、book_url 或 name/author")
        if (book.isLocal) {
            return toolResult(
                ok = false,
                upstreamEndpoint = "native://bookshelf/cacheDownload",
                normalizedData = mapOf("book" to book.toMcpSummary()),
                warnings = listOf("本地书籍正文由本地文件读取，不支持触发离线章节缓存")
            )
        }
        val selection = selectChapters(arguments, book, allowWholeBook = false)
        if (selection.chapters.isEmpty()) {
            throw IllegalArgumentException("chapter_indexes, ranges, or start/end is required")
        }
        val refreshExisting = arguments.get("refresh_existing").asBooleanOrNull() ?: false
        val warnings = selection.warnings.toMutableList()
        var clearFailures = 0
        if (refreshExisting) {
            selection.chapters.forEach { chapter ->
                clearChapterCache(book, chapter)?.let { reason ->
                    clearFailures++
                    warnings.add(reason)
                }
            }
        }
        val queuedRanges = selection.chapters
            .map { it.index }
            .sorted()
            .toExclusiveRanges()
        queuedRanges.forEach { range ->
            CacheBook.start(appCtx, book, range.first, range.last - 1)
        }
        return toolResult(
            // 刷新失败时不能报 ok=true：调用方会以为"旧缓存已删、要重下的都在队列里"，
            // 而实际磁盘上还留着旧文件，下载也可能被判成已完成。
            ok = clearFailures == 0,
            upstreamEndpoint = "native://bookshelf/cacheDownload",
            normalizedData = mapOf(
                "book" to book.toMcpSummary(),
                "requested_chapter_count" to selection.requestedCount,
                "queued_chapter_count" to selection.chapters.size,
                "queued_ranges" to queuedRanges.map { mapOf("start" to it.first, "end" to it.last) },
                "refresh_existing" to refreshExisting,
                "clear_failure_count" to clearFailures,
                "chapter_indexes" to selection.chapters.map { it.index }.take(MAX_CACHE_STATUS_CHAPTERS),
                "truncated_by_mcp" to (selection.chapters.size > MAX_CACHE_STATUS_CHAPTERS)
            ),
            warnings = warnings
        )
    }

    private fun clearCache(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
            ?: return notFound("native://bookshelf/cacheClear", "未找到书籍，请检查 work_key、book_url 或 name/author")
        if (book.isLocal) {
            return toolResult(
                ok = false,
                upstreamEndpoint = "native://bookshelf/cacheClear",
                normalizedData = mapOf("book" to book.toMcpSummary()),
                warnings = listOf("本地书籍正文来自本地文件，不能通过章节缓存清理删除")
            )
        }
        val clearBook = arguments.get("clear_book").asBooleanOrNull() ?: false
        val selection = selectChapters(arguments, book, allowWholeBook = clearBook)
        if (selection.chapters.isEmpty()) {
            throw IllegalArgumentException("chapter_indexes/ranges/start/end is required, or pass clear_book=true to clear the whole book cache")
        }
        val clearWholeBook = clearBook && !selection.hasExplicitSelection
        val warnings = selection.warnings.toMutableList()
        var clearFailures = 0
        if (clearWholeBook) {
            // 整本清理只需要 BookHelp.clearCache：它先停该书的缓存任务、释放 media3 缓存实例
            //（media3 持有目录锁，不释放就删不掉目录），再删 book_cache/<书> 整个目录（含 cache_manifest.json）。
            // 所以这里刻意不调 refreshAsync —— 目录已不存在，重建清单只会造出一个空的缓存目录。
            BookHelp.clearCache(book)
        } else {
            selection.chapters.forEach { chapter ->
                clearChapterCache(book, chapter)?.let { reason ->
                    clearFailures++
                    warnings.add(reason)
                }
            }
        }
        return toolResult(
            ok = clearFailures == 0,
            upstreamEndpoint = "native://bookshelf/cacheClear",
            normalizedData = mapOf(
                "book" to book.toMcpSummary(),
                "cleared_scope" to if (clearWholeBook) "book" else "chapters",
                "requested_chapter_count" to selection.requestedCount,
                "cleared_chapter_count" to selection.chapters.size,
                "clear_failure_count" to clearFailures,
                "chapter_indexes" to selection.chapters.map { it.index }.take(MAX_CACHE_STATUS_CHAPTERS),
                "truncated_by_mcp" to (selection.chapters.size > MAX_CACHE_STATUS_CHAPTERS)
            ),
            warnings = warnings
        )
    }

    /**
     * 单章"是否已缓存"的唯一判定。
     *
     * 文本/漫画：缓存就是一个"章节序号 + 标题 md5"命名的文件，[BookHelp.hasContent] 内部会用
     * [CacheManifestHelper.cachedTextFileName] 按清单里"缓存当时的名字"兜底，所以目录刷新改了标题也不会误判。
     *
     * 音视频：离线内容是 media3 `SimpleCache` 里的媒体分段，落在 `book_cache/<书>/audio_media|video_media`，
     * 没有"每章一个文件"的概念，只能按媒体地址判定；[CacheManifestHelper.cachedMediaUrl] 会依次尝试
     * 章节表地址、清单记录的缓存时地址、缓存正文里记的地址，避免地址被新解析结果覆盖后把已有缓存判成未缓存。
     * 卷名（isVolume）本来就没有媒体，直接算已缓存，和阅读器的"可进入"语义一致。
     */
    private fun chapterHasCache(book: Book, chapter: BookChapter): Boolean {
        if (!book.isAudio && !book.isVideo) return BookHelp.hasContent(book, chapter)
        if (chapter.isVolume) return true
        return CacheManifestHelper.cachedMediaUrl(book, chapter) != null
    }

    /**
     * 删除单章缓存，返回 null 表示成功（或本来就没有缓存），返回字符串表示失败原因。
     *
     * 两条路径的原因：
     * - 文本/漫画章节是缓存目录里的一个文件，[BookHelp.delContent] 负责删它并顺带异步刷新清单，
     *   不自己拼路径是为了保留"清单里记录的文件名"这层兜底逻辑的所有权。
     * - 音视频章节的离线文件不是按章节命名的，media3 用"媒体地址"做缓存 key，并按地址写 `.uid` 索引；
     *   直接删 `book_cache/<书>/audio_media` 下的文件会留下索引残片（删了文件但索引仍说已缓存）。
     *   所以必须走 [ExoPlayerHelper.removeMediaCache]，它按地址删 resource 和完成标记；
     *   地址取自 [CacheManifestHelper.cachedMediaUrl]，即"缓存时实际使用的那个地址"。
     */
    private fun clearChapterCache(book: Book, chapter: BookChapter): String? {
        if (!book.isAudio && !book.isVideo) {
            BookHelp.delContent(book, chapter)
            return null
        }
        val cachedUrl = CacheManifestHelper.cachedMediaUrl(book, chapter) ?: return null
        return runCatching {
            ExoPlayerHelper.removeMediaCache(cachedUrl, book, useVideoCache = book.isVideo)
            CacheManifestHelper.refreshAsync(book)
        }.exceptionOrNull()?.let {
            "章节 ${chapter.index} 的媒体缓存删除失败: ${it.localizedMessage}"
        }
    }

    private fun listBookmarks(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
        val name = book?.name ?: arguments.get("name").asStringOrNull()?.takeIf { it.isNotBlank() }
        val author = book?.author ?: arguments.get("author").asStringOrNull()?.takeIf { it.isNotBlank() }
        val keyword = arguments.get("keyword").asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val offset = (arguments.get("offset").asIntOrNull() ?: 0).coerceAtLeast(0)
        val limit = (arguments.get("limit").asIntOrNull() ?: DEFAULT_LIST_LIMIT)
            .coerceIn(1, MAX_LIST_LIMIT)
        val filtered = appDb.bookmarkDao.all
            .asSequence()
            .filter { name == null || it.bookName == name }
            .filter { author == null || it.bookAuthor == author }
            .filter { keyword == null || it.matchesBookmarkKeyword(keyword) }
            .toList()
        val page = filtered.drop(offset).take(limit).map { it.toMcpMap() }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/bookmarks",
            normalizedData = mapOf(
                "book" to book?.toMcpSummary(),
                "book_name" to name,
                "book_author" to author,
                "bookmarks" to page,
                "offset" to offset,
                "limit" to limit,
                "total" to filtered.size,
                "has_more" to (offset + page.size < filtered.size)
            )
        )
    }

    private fun getBookmark(arguments: JsonObject): Map<String, Any?> {
        val time = arguments.get("time").asLongOrNull() ?: throw IllegalArgumentException("time is required")
        val bookmark = appDb.bookmarkDao.all.firstOrNull { it.time == time }
            ?: return notFound("native://bookshelf/bookmark", "未找到书签: $time")
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/bookmark",
            normalizedData = bookmark.toMcpMap()
        )
    }

    /**
     * 本分支 `Bookmark` 只有 8 个字段（time/bookName/bookAuthor/chapterIndex/chapterPos/chapterName/
     * bookText/content），没有参考分支的 bookmarkType、endChapter、highlight 等扩展字段；
     * 多出来的入参直接忽略，因为写入这些字段在本分支无处可存。
     */
    private fun upsertBookmark(arguments: JsonObject): Map<String, Any?> {
        val input = arguments.get("bookmark")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalArgumentException("bookmark is required")
        val book = resolveBook(arguments)
        val time = input.get("time").asLongOrNull() ?: System.currentTimeMillis()
        val existing = appDb.bookmarkDao.all.firstOrNull { it.time == time }
        val bookmark = Bookmark(
            time = time,
            bookName = input.get("book_name").asStringOrNull()
                ?: input.get("bookName").asStringOrNull()
                ?: book?.name
                ?: existing?.bookName
                ?: "",
            bookAuthor = input.get("book_author").asStringOrNull()
                ?: input.get("bookAuthor").asStringOrNull()
                ?: book?.author
                ?: existing?.bookAuthor
                ?: "",
            chapterIndex = input.get("chapter_index").asIntOrNull()
                ?: input.get("chapterIndex").asIntOrNull()
                ?: existing?.chapterIndex
                ?: 0,
            chapterPos = input.get("chapter_pos").asIntOrNull()
                ?: input.get("chapterPos").asIntOrNull()
                ?: existing?.chapterPos
                ?: 0,
            chapterName = input.get("chapter_name").asStringOrNull()
                ?: input.get("chapterName").asStringOrNull()
                ?: existing?.chapterName
                ?: "",
            bookText = input.get("book_text").asStringOrNull()
                ?: input.get("bookText").asStringOrNull()
                ?: existing?.bookText
                ?: "",
            content = input.get("content").asStringOrNull() ?: existing?.content ?: ""
        )
        if (bookmark.bookName.isBlank()) throw IllegalArgumentException("bookmark.book_name is required")
        appDb.bookmarkDao.insert(bookmark)
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/bookmarkUpsert",
            normalizedData = mapOf(
                "bookmark" to appDb.bookmarkDao.all.firstOrNull { it.time == bookmark.time }?.toMcpMap(),
                "created" to (existing == null)
            )
        )
    }

    private fun deleteBookmarks(arguments: JsonObject): Map<String, Any?> {
        val times = arguments.get("times").asLongList()
        val bookmarks = appDb.bookmarkDao.all.filter { it.time in times }
        if (bookmarks.isNotEmpty()) {
            appDb.bookmarkDao.delete(*bookmarks.toTypedArray())
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/bookmarkDelete",
            normalizedData = mapOf(
                "requested" to times.size,
                "deleted" to bookmarks.size,
                "times" to bookmarks.map { it.time }
            )
        )
    }

    /**
     * 本分支没有"按书名聚合的阅读记录查询"，`readRecord` 是每设备一行（主键 deviceId+bookName+bookAuthor）。
     * 这里在内存里按书名聚合，保持与参考分支相同的返回形状（一本一行），多设备的总时长因此是各设备之和。
     */
    private fun listReadRecords(arguments: JsonObject): Map<String, Any?> {
        val keyword = arguments.get("keyword").asStringOrNull()?.trim().orEmpty()
        val sort = arguments.get("sort").asStringOrNull()?.takeIf { it.isNotBlank() } ?: "name"
        val offset = (arguments.get("offset").asIntOrNull() ?: 0).coerceAtLeast(0)
        val limit = (arguments.get("limit").asIntOrNull() ?: DEFAULT_LIST_LIMIT)
            .coerceIn(1, MAX_LIST_LIMIT)
        val aggregated = appDb.readRecordDao.all
            .filter { keyword.isEmpty() || it.bookName.contains(keyword, ignoreCase = true) }
            .groupBy { it.bookName }
            .map { (bookName, rows) ->
                ReadRecordShow(
                    bookName = bookName,
                    readTime = rows.sumOf { it.readTime },
                    lastRead = rows.maxOfOrNull { it.lastRead } ?: 0L,
                    firstRead = rows.minOfOrNull { it.lastRead } ?: 0L
                )
            }
        val filtered = when (sort) {
            "read_time" -> aggregated.sortedByDescending { it.readTime }
            "last_read" -> aggregated.sortedByDescending { it.lastRead }
            else -> aggregated.sortedBy { it.bookName }
        }
        val page = filtered.drop(offset).take(limit).map { it.toMcpMap() }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/readRecords",
            normalizedData = mapOf(
                "records" to page,
                "offset" to offset,
                "limit" to limit,
                "total" to filtered.size,
                "has_more" to (offset + page.size < filtered.size)
            )
        )
    }

    private fun getReadRecord(arguments: JsonObject): Map<String, Any?> {
        val bookName = arguments.get("book_name").asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: arguments.get("bookName").asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("book_name is required")
        val rows = appDb.readRecordDao.all.filter { it.bookName == bookName }
        if (rows.isEmpty()) {
            return notFound("native://bookshelf/readRecord", "未找到阅读记录: $bookName")
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/readRecord",
            normalizedData = mapOf(
                "book_name" to bookName,
                "read_time" to rows.sumOf { it.readTime },
                "last_read" to (rows.maxOfOrNull { it.lastRead } ?: 0L),
                "rows" to rows.map { it.toMcpMap() }
            )
        )
    }

    private fun upsertReadRecord(arguments: JsonObject): Map<String, Any?> {
        val input = arguments.get("record")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalArgumentException("record is required")
        val bookName = input.get("book_name").asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: input.get("bookName").asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("record.book_name is required")
        val bookAuthor = input.get("book_author").asStringOrNull()
            ?: input.get("bookAuthor").asStringOrNull()
            ?: ""
        val deviceId = input.get("device_id").asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: input.get("deviceId").asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: AppConst.androidId
        val existing = appDb.readRecordDao.all.firstOrNull {
            it.deviceId == deviceId && it.bookName == bookName && it.bookAuthor == bookAuthor
        }
        val record = ReadRecord(
            deviceId = deviceId,
            bookName = bookName,
            bookAuthor = bookAuthor,
            readTime = input.get("read_time").asLongOrNull()
                ?: input.get("readTime").asLongOrNull()
                ?: existing?.readTime
                ?: 0L,
            lastRead = input.get("last_read").asLongOrNull()
                ?: input.get("lastRead").asLongOrNull()
                ?: existing?.lastRead
                ?: System.currentTimeMillis(),
            durChapterTitle = input.get("dur_chapter_title").asStringOrNull()
                ?: input.get("durChapterTitle").asStringOrNull()
                ?: existing?.durChapterTitle
                ?: "",
            durChapterIndex = input.get("dur_chapter_index").asIntOrNull()
                ?: input.get("durChapterIndex").asIntOrNull()
                ?: existing?.durChapterIndex
                ?: 0
        )
        // 本分支 ReadRecordDao.insert 是 suspend（主键含 bookAuthor，写入逻辑与参考分支不同）；
        // MCP 调用链在 HTTP 工作线程上同步执行，没有可用的协程作用域，这里只包一次短写。
        runBlocking { appDb.readRecordDao.insert(record) }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/readRecordUpsert",
            normalizedData = mapOf(
                "record" to record.toMcpMap(),
                "created" to (existing == null)
            )
        )
    }

    private fun deleteReadRecord(arguments: JsonObject): Map<String, Any?> {
        val bookName = arguments.get("book_name").asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: arguments.get("bookName").asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("book_name is required")
        // 参考分支按书名删除全部行；本分支 DAO 只有 deleteByNameAndAuthor（主键含作者），
        // 所以先按书名取行再逐行删，语义保持"删这本书的所有设备/作者记录"。
        val rows = appDb.readRecordDao.all.filter { it.bookName == bookName }
        if (rows.isNotEmpty()) {
            runBlocking { appDb.readRecordDao.delete(*rows.toTypedArray()) }
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/readRecordDelete",
            normalizedData = mapOf(
                "book_name" to bookName,
                "deleted" to rows.size
            )
        )
    }

    /**
     * 本分支没有 `SearchBookDao.getEnabledByNameAuthor`（参考分支新增的查询，未随 MCP 一起移植）。
     * 用现有 `changeSourceByGroup(name, author, "")` 等价替代：它 join book_sources 且只留 `enabled = 1`，
     * 按 `customOrder` 排序，`sourceGroup = ""` 表示不限分组。它的作者条件是 LIKE 超集，
     * 所以在 Kotlin 侧再按作者精确过滤一次，得到与参考分支相同的候选集合。
     * 此工具只读，不写库、不触发换源。
     */
    private fun getBookSources(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
            ?: return notFound("native://bookshelf/bookSources", "未找到书籍，请检查 work_key、book_url 或 name/author")
        val sources = appDb.searchBookDao.changeSourceByGroup(book.name, book.author, "")
            .filter { it.author == book.author }
            .distinctBy { it.bookUrl }
            .map { it.toMcpSourceCandidate(currentBook = book) }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/bookSources",
            normalizedData = mapOf(
                "book" to book.toMcpSummary(),
                "sources" to sources,
                "total" to sources.size
            ),
            warnings = if (sources.isEmpty()) {
                listOf("未找到缓存的可换源候选；请先通过 bookshelf_search/book_search 搜索或在换源页刷新候选")
            } else {
                emptyList()
            }
        )
    }

    private fun getSourcePreview(arguments: JsonObject): Map<String, Any?> {
        val result = getBookSources(arguments).toMutableMap()
        result["upstream_endpoint"] = "native://bookshelf/changeSourcePreview"
        result["warnings"] = ((result["warnings"] as? List<*>)?.filterIsInstance<String>() ?: emptyList()) +
                "当前接口只返回换源候选预览，不执行书籍迁移或应用换源"
        return result
    }

    private fun listReplaceRules(arguments: JsonObject): Map<String, Any?> {
        val book = resolveBook(arguments)
        val group = arguments.get("group").asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val scope = arguments.get("scope").asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val enabled = arguments.get("enabled").asBooleanOrNull()
        val includeDetail = arguments.get("include_detail").asBooleanOrNull() ?: false
        val offset = (arguments.get("offset").asIntOrNull() ?: 0).coerceAtLeast(0)
        val limit = (arguments.get("limit").asIntOrNull() ?: DEFAULT_LIST_LIMIT)
            .coerceIn(1, MAX_LIST_LIMIT)
        val filtered = appDb.replaceRuleDao.all.asSequence()
            .filter { enabled == null || it.isEnabled == enabled }
            .filter { group == null || it.group?.contains(group, ignoreCase = true) == true }
            .filter { scope == null || it.scope?.contains(scope, ignoreCase = true) == true }
            .filter { book == null || it.matchesBookScope(book) }
            .toList()
        val page = filtered.drop(offset).take(limit).map { rule ->
            if (includeDetail) rule.toMcpMap() else rule.toMcpSummary()
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/replaceRules",
            normalizedData = mapOf(
                "rules" to page,
                "offset" to offset,
                "limit" to limit,
                "total" to filtered.size,
                "has_more" to (offset + page.size < filtered.size),
                "compact" to !includeDetail
            )
        )
    }

    private fun getReplaceRule(arguments: JsonObject): Map<String, Any?> {
        val id = arguments.get("id").asLongOrNull()
            ?: throw IllegalArgumentException("id is required")
        val rule = appDb.replaceRuleDao.findById(id)
            ?: return notFound("native://bookshelf/replaceRule", "未找到替换规则: $id")
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/replaceRule",
            normalizedData = rule.toMcpMap()
        )
    }

    private fun upsertReplaceRule(arguments: JsonObject): Map<String, Any?> {
        return upsertReplaceRules(arguments, draft = false)
    }

    private fun upsertReplaceRuleDraft(arguments: JsonObject): Map<String, Any?> {
        return upsertReplaceRules(arguments, draft = true)
    }

    private fun upsertReplaceRules(arguments: JsonObject, draft: Boolean): Map<String, Any?> {
        val book = resolveBook(arguments)
        val ruleJsons = buildList {
            arguments.get("rule")?.takeIf { it.isJsonObject }?.asJsonObject?.let { add(it) }
            arguments.get("rules")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach {
                if (it.isJsonObject) add(it.asJsonObject)
            }
        }
        if (ruleJsons.isEmpty()) {
            throw IllegalArgumentException("rule or rules is required")
        }
        val warnings = mutableListOf<String>()
        val rules = ruleJsons.map { json ->
            val old = json.get("id").asLongOrNull()?.takeIf { it > 0L }
                ?.let { appDb.replaceRuleDao.findById(it) }
            val rule = (old ?: ReplaceRule()).apply {
                id = json.get("id").asLongOrNull()?.takeIf { it > 0L } ?: id
                name = json.get("name").asStringOrNull() ?: name
                pattern = json.get("pattern").asStringOrNull() ?: pattern
                replacement = json.get("replacement").asStringOrNull() ?: replacement
                group = json.get("group").asStringOrNull() ?: group ?: DRAFT_REPLACE_RULE_GROUP.takeIf { draft }
                scope = json.get("scope").asStringOrNull() ?: scope ?: book?.name
                scopeTitle = json.get("scope_title").asBooleanOrNull()
                    ?: json.get("scopeTitle").asBooleanOrNull()
                            ?: scopeTitle
                scopeContent = json.get("scope_content").asBooleanOrNull()
                    ?: json.get("scopeContent").asBooleanOrNull()
                            ?: scopeContent
                excludeScope = json.get("exclude_scope").asStringOrNull()
                    ?: json.get("excludeScope").asStringOrNull()
                            ?: excludeScope
                isEnabled = json.get("enabled").asBooleanOrNull()
                    ?: json.get("isEnabled").asBooleanOrNull()
                            ?: isEnabled
                isRegex = json.get("is_regex").asBooleanOrNull()
                    ?: json.get("isRegex").asBooleanOrNull()
                            ?: isRegex
                timeoutMillisecond = json.get("timeout_millisecond").asLongOrNull()
                    ?: json.get("timeoutMillisecond").asLongOrNull()
                            ?: timeoutMillisecond
                order = json.get("order").asIntOrNull()
                    ?: json.get("sort_order").asIntOrNull()
                            ?: json.get("sortOrder").asIntOrNull()
                            ?: order
            }
            if (rule.name.isBlank()) {
                rule.name = rule.pattern.take(40).ifBlank { "MCP替换规则" }
            }
            if (!rule.isValid()) {
                warnings.add("规则无效: ${rule.name}")
            }
            rule
        }
        val validRules = rules.filter { it.isValid() }
        val insertedIds = if (validRules.isNotEmpty()) {
            appDb.replaceRuleDao.insert(*validRules.toTypedArray())
        } else {
            emptyList()
        }
        return toolResult(
            ok = validRules.isNotEmpty(),
            upstreamEndpoint = if (draft) {
                "native://bookshelf/replaceRuleDraftUpsert"
            } else {
                "native://bookshelf/replaceRuleUpsert"
            },
            normalizedData = mapOf(
                "ids" to insertedIds,
                "rules" to insertedIds.mapNotNull { appDb.replaceRuleDao.findById(it) }.map { it.toMcpMap() },
                "invalid_count" to (rules.size - validRules.size)
            ),
            warnings = warnings
        )
    }

    private fun setReplaceRulesEnabled(arguments: JsonObject): Map<String, Any?> {
        return withEndpoint(applyReplaceRuleDraft(arguments), "native://bookshelf/replaceRuleSetEnabled")
    }

    private fun applyReplaceRuleDraft(arguments: JsonObject): Map<String, Any?> {
        val ids = arguments.get("ids").asLongList()
        val enabled = arguments.get("enabled").asBooleanOrNull() ?: true
        val rules = appDb.replaceRuleDao.findByIds(*ids.toLongArray())
        rules.forEach {
            it.isEnabled = enabled
            appDb.replaceRuleDao.update(it)
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/replaceRuleDraftApply",
            normalizedData = mapOf(
                "requested_ids" to ids,
                "updated" to rules.map { it.toMcpMap() },
                "updated_count" to rules.size
            ),
            warnings = if (rules.size == ids.size) emptyList() else listOf("部分替换规则 id 未找到")
        )
    }

    private fun deleteReplaceRules(arguments: JsonObject): Map<String, Any?> {
        return withEndpoint(rollbackReplaceRuleDraft(arguments), "native://bookshelf/replaceRuleDelete")
    }

    private fun rollbackReplaceRuleDraft(arguments: JsonObject): Map<String, Any?> {
        val ids = arguments.get("ids").asLongList()
        val rules = appDb.replaceRuleDao.findByIds(*ids.toLongArray())
        if (rules.isNotEmpty()) {
            appDb.replaceRuleDao.delete(*rules.toTypedArray())
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookshelf/replaceRuleRollback",
            normalizedData = mapOf(
                "requested_ids" to ids,
                "deleted_count" to rules.size,
                "deleted" to rules.map { it.toMcpMap() }
            ),
            warnings = if (rules.size == ids.size) emptyList() else listOf("部分替换规则 id 未找到")
        )
    }

    /**
     * 分组过滤必须按本分支 `BookGroup` 的内置 id 语义实现：
     * -100 根分组（网络文本且不属于任何用户分组）、-1 全部、-2 本地、-3 音频、-4 网络未分组、
     * -5 本地未分组、-6 视频、-11 更新失败、>0 用户分组位。
     *
     * 参考分支的 -3 也是音频，但它还有"-3 小说 / -6 漫画"之类的内置组（IdNovel/IdManga），
     * 本分支没有这两个常量；照抄会把视频书当成漫画组、把非音频书当成音频组。
     */
    private fun booksForGroup(groupId: Long?, includeNotShelf: Boolean): List<Book> {
        val customGroupSum = appDb.bookGroupDao.idsSum
        return appDb.bookDao.all.filter { book ->
            (includeNotShelf || !book.isNotShelf) && when (groupId) {
                null, BookGroup.IdAll -> true
                BookGroup.IdRoot -> book.type and BookType.text > 0 && !book.isLocal &&
                    !book.isAudio && !book.isVideo &&
                    (customGroupSum == 0L || (customGroupSum and book.group) == 0L)
                BookGroup.IdLocal -> book.isLocal
                BookGroup.IdAudio -> book.isAudio
                BookGroup.IdNetNone -> !book.isLocal && !book.isAudio && !book.isVideo &&
                    (customGroupSum == 0L || (customGroupSum and book.group) == 0L)
                BookGroup.IdLocalNone -> book.isLocal &&
                    (customGroupSum == 0L || (customGroupSum and book.group) == 0L)
                BookGroup.IdVideo -> book.isVideo
                BookGroup.IdError -> book.isUpError
                else -> groupId > 0 && (book.group and groupId) > 0
            }
        }
    }

    /**
     * 按 work_key / book_url / name+author 三级回退定位一本书。
     *
     * work_key 优先：它由书名+作者算出，换源后不变，是跨工具最稳定的身份。
     * book_url 次之：直接命中主键，但换源后会失效，所以再按规范化字符串兜一层（大小写/全角差异）。
     * name+author 最后：先精确查库，再用 work_key 与规范化比较兜底，
     * 因为书源返回的作者可能带"作者:"前缀或多余空格，而 work_key 已经把这些抹平。
     *
     * 该函数被 BookshelfTagMcpTools 以 `BookshelfMcpTools::resolveBook` 复用，签名不要改。
     */
    internal fun resolveBook(arguments: JsonObject): Book? {
        arguments.identityString("work_key", "workKey")?.let { workKey ->
            return appDb.bookDao.all.firstOrNull { book -> book.matchesWorkKey(workKey) }
        }
        arguments.identityString("book_url", "bookUrl")?.let { bookUrl ->
            return appDb.bookDao.getBook(bookUrl)
                ?: appDb.bookDao.all.firstOrNull { book -> book.bookUrl.sameIdentity(bookUrl) }
        }
        val name = arguments.identityString("name")
        val author = arguments.identityString("author")
        if (name != null && author != null) {
            return appDb.bookDao.getBook(name, author)
                ?: appDb.bookDao.all.firstOrNull { book ->
                    book.matchesWorkKey(workKeyOf(name, author)) ||
                            (book.name.sameIdentity(name) && book.author.sameIdentity(author))
                }
        }
        return null
    }

    /**
     * work_key 生成规则：`书名\n作者`。
     *
     * 用换行分隔而不是逗号/竖线：书名与作者本身都可能含这些符号（书源里连"作者:xxx"这种前缀都出现过），
     * 换行在两者里几乎不会自然出现，所以按第一个换行就能无损拆回 name/author。
     * 内部连续空白折叠成单个空格，否则同一本书在不同书源下（多一个空格）会算出两个 key。
     * 作者侧的"作者:"/"作者："前缀一并去掉，因为部分书源把它塞进了 author 字段。
     */
    internal fun workKeyOf(name: String, author: String): String {
        val normalizedName = name.trim().replace(Regex("\\s+"), " ")
        val normalizedAuthor = author.trim().replace(Regex("\\s+"), " ")
            .removePrefix("作者:")
            .removePrefix("作者：")
            .trim()
        return "$normalizedName\n$normalizedAuthor"
    }

    /**
     * 这本书是否就是 [workKey] 描述的那本。
     *
     * 忽略大小写：中文书名无大小写，但英文书名/作者在不同书源里大小写经常不一致，
     * 而大小写差异几乎不会让两本不同的书算出同一个 key。
     */
    internal fun Book.matchesWorkKey(workKey: String): Boolean {
        return workKeyOf(name, author).normalizeIdentityInput().lowercase(Locale.ROOT) ==
            workKey.normalizeIdentityInput().lowercase(Locale.ROOT)
    }

    internal fun JsonObject.identityString(vararg names: String): String? {
        return names.asSequence()
            .mapNotNull { get(it).asStringOrNull()?.normalizeIdentityInput() }
            .firstOrNull { it.isNotBlank() }
    }

    private fun String.sameIdentity(other: String): Boolean {
        return normalizeIdentityInput() == other.normalizeIdentityInput()
    }

    /**
     * 调用方经常把 `\n` 按字面量传进 JSON（"书名\\n作者"），这里把两种写法都归一成真实换行，
     * 否则同一个 work_key 的两种转义形式会定位不到同一本书。
     */
    private fun String.normalizeIdentityInput(): String {
        return trim()
            .replace("\\r\\n", "\n")
            .replace("\\n", "\n")
            .replace("\\r", "\n")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
    }

    private fun selectChapters(
        arguments: JsonObject,
        book: Book,
        allowWholeBook: Boolean
    ): ChapterSelection {
        val all = appDb.bookChapterDao.getChapterList(book.bookUrl)
        val allByIndex = all.associateBy { it.index }
        val selectedIndexes = linkedSetOf<Int>()
        val explicitIndexes = linkedSetOf<Int>()
        val warnings = mutableListOf<String>()
        var hasExplicitSelection = false

        fun addIndex(index: Int) {
            hasExplicitSelection = true
            explicitIndexes.add(index)
            if (allByIndex.containsKey(index)) {
                selectedIndexes.add(index)
            }
        }

        fun addRange(rawStart: Int, rawEnd: Int) {
            hasExplicitSelection = true
            if (all.isEmpty()) return
            if (rawEnd <= rawStart) {
                warnings.add("忽略空章节范围 start=$rawStart end=$rawEnd")
                return
            }
            val minIndex = all.minOf { it.index }
            val maxExclusive = all.maxOf { it.index } + 1
            val start = rawStart.coerceAtLeast(minIndex)
            val end = rawEnd.coerceIn(start, maxExclusive)
            if (start >= end) {
                warnings.add("章节范围超出目录 start=$rawStart end=$rawEnd")
                return
            }
            all.asSequence()
                .filter { it.index in start until end }
                .map { it.index }
                .forEach {
                    explicitIndexes.add(it)
                    selectedIndexes.add(it)
                }
        }

        arguments.get("chapter_indexes").asIntListOrEmpty().forEach(::addIndex)
        arguments.get("chapterIndexes").asIntListOrEmpty().forEach(::addIndex)

        arguments.get("ranges")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { item ->
            val range = item.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val start = range.get("start").asIntOrNull()
            val end = range.get("end").asIntOrNull()
            if (start == null) {
                warnings.add("忽略缺少 start 的章节范围")
            } else {
                addRange(start, end ?: (start + 1))
            }
        }

        val start = arguments.get("start").asIntOrNull()
        val end = arguments.get("end").asIntOrNull()
        if (start != null || end != null) {
            addRange(start ?: 0, end ?: ((start ?: 0) + 1))
        }

        if (!hasExplicitSelection && allowWholeBook) {
            all.forEach { chapter ->
                selectedIndexes.add(chapter.index)
            }
        }

        val missingIndexes = explicitIndexes.filterNot { allByIndex.containsKey(it) }
        if (missingIndexes.isNotEmpty()) {
            warnings.add(
                "忽略不存在的章节 index: " +
                        missingIndexes.take(10).joinToString(",") +
                        if (missingIndexes.size > 10) " 等 ${missingIndexes.size} 项" else ""
            )
        }

        val chapters = selectedIndexes.mapNotNull { allByIndex[it] }
            .sortedBy { it.index }
        return ChapterSelection(
            chapters = chapters,
            requestedCount = if (hasExplicitSelection) explicitIndexes.size else chapters.size,
            hasExplicitSelection = hasExplicitSelection,
            warnings = warnings
        )
    }

    private fun List<Int>.toExclusiveRanges(): List<IntRange> {
        if (isEmpty()) return emptyList()
        val ranges = mutableListOf<IntRange>()
        var start = first()
        var previous = first()
        drop(1).forEach { index ->
            if (index == previous + 1) {
                previous = index
            } else {
                ranges.add(start..(previous + 1))
                start = index
                previous = index
            }
        }
        ranges.add(start..(previous + 1))
        return ranges
    }

    private data class ChapterSelection(
        val chapters: List<BookChapter>,
        val requestedCount: Int,
        val hasExplicitSelection: Boolean,
        val warnings: List<String>
    )

    private data class LimitedText(
        val text: String?,
        val truncated: Boolean
    )

    private fun Book.matchesBookKeyword(keyword: String): Boolean {
        return sequenceOf(name, author, originName, origin, kind, intro, customTag, latestChapterTitle)
            .filterNotNull()
            .any { it.contains(keyword, ignoreCase = true) }
    }

    private fun ReplaceRule.matchesBookScope(book: Book): Boolean {
        val scopeValue = scope
        val excludeValue = excludeScope
        val included = scopeValue.isNullOrBlank() ||
                scopeValue.contains(book.name, ignoreCase = true) ||
                scopeValue.contains(book.origin, ignoreCase = true) ||
                scopeValue.contains(book.originName, ignoreCase = true)
        val excluded = !excludeValue.isNullOrBlank() && (
                excludeValue.contains(book.name, ignoreCase = true) ||
                        excludeValue.contains(book.origin, ignoreCase = true) ||
                        excludeValue.contains(book.originName, ignoreCase = true)
                )
        return included && !excluded
    }

    private fun Book.toMcpSummary(): Map<String, Any?> {
        return mapOf(
            "book_url" to bookUrl,
            "name" to name,
            "author" to author,
            "origin" to origin,
            "origin_name" to originName,
            "type" to type,
            "type_flags" to typeFlags(),
            "group" to group,
            "group_names" to appDb.bookGroupDao.getGroupNames(group),
            "kind" to kind,
            "latest_chapter_title" to latestChapterTitle,
            "total_chapter_num" to totalChapterNum,
            "dur_chapter_index" to durChapterIndex,
            "dur_chapter_title" to durChapterTitle,
            "dur_chapter_pos" to durChapterPos,
            "dur_chapter_time" to durChapterTime,
            "word_count" to wordCount,
            "can_update" to canUpdate,
            "is_not_shelf" to isNotShelf,
            "work_key" to workKeyOf(name, author)
        )
    }

    private fun Book.toMcpDetail(
        includeIntro: Boolean = true,
        includeReadConfig: Boolean = false
    ): Map<String, Any?> {
        return toMcpSummary() + mapOf(
            "toc_url" to tocUrl,
            "cover_url" to coverUrl,
            "custom_cover_url" to customCoverUrl,
            "intro" to intro.takeIf { includeIntro },
            "custom_intro" to customIntro.takeIf { includeIntro },
            "custom_tag" to customTag,
            "latest_chapter_time" to latestChapterTime,
            "last_check_time" to lastCheckTime,
            "last_check_count" to lastCheckCount,
            "order" to order,
            "origin_order" to originOrder,
            "sync_time" to syncTime,
            "read_config" to readConfig.takeIf { includeReadConfig }
        )
    }

    private fun Book.typeFlags(): List<String> {
        return buildList {
            if (type and BookType.text > 0) add("text")
            if (isImage) add("image")
            if (isAudio) add("audio")
            if (isVideo) add("video")
            if (type and BookType.webFile > 0) add("web_file")
            if (isLocal) add("local")
            if (isUpError) add("update_error")
            if (isNotShelf) add("not_shelf")
        }
    }

    private fun BookChapter.toMcpMap(
        book: Book,
        includeCacheStatus: Boolean,
        includeDetail: Boolean
    ): Map<String, Any?> {
        val map = linkedMapOf<String, Any?>(
            "index" to index,
            "chapter_number" to (index + 1),
            "title" to title,
            "is_volume" to isVolume,
            "is_vip" to isVip,
            "word_count" to wordCount
        )
        if (includeDetail) {
            map["url"] = url
            map["book_url"] = bookUrl
            map["base_url"] = baseUrl
            map["tag"] = tag
            map["resource_url"] = resourceUrl
            map["start"] = start
            map["end"] = end
            map["variable"] = variable
        }
        if (includeCacheStatus) {
            map["has_content"] = chapterHasCache(book, this)
        }
        return map
    }

    private fun BookGroup.toMcpMap(bookCount: Int): Map<String, Any?> {
        return mapOf(
            "group_id" to groupId,
            "group_name" to groupName,
            "cover" to cover,
            "order" to order,
            "enable_refresh" to enableRefresh,
            "show" to show,
            "book_sort" to bookSort,
            "only_update_read" to onlyUpdateRead,
            "book_count" to bookCount,
            "is_builtin" to (groupId < 0)
        )
    }

    private fun Bookmark.matchesBookmarkKeyword(keyword: String): Boolean {
        return sequenceOf(bookName, bookAuthor, chapterName, bookText, content)
            .any { it.contains(keyword, ignoreCase = true) }
    }

    private fun Bookmark.toMcpMap(): Map<String, Any?> {
        return mapOf(
            "time" to time,
            "book_name" to bookName,
            "book_author" to bookAuthor,
            "chapter_index" to chapterIndex,
            "chapter_pos" to chapterPos,
            "chapter_name" to chapterName,
            "book_text" to bookText,
            "content" to content
        )
    }

    private fun ReadRecordShow.toMcpMap(): Map<String, Any?> {
        return mapOf(
            "book_name" to bookName,
            "read_time" to readTime,
            "last_read" to lastRead,
            "first_read" to firstRead
        )
    }

    private fun ReadRecord.toMcpMap(): Map<String, Any?> {
        return mapOf(
            "device_id" to deviceId,
            "book_name" to bookName,
            "book_author" to bookAuthor,
            "read_time" to readTime,
            "last_read" to lastRead,
            "dur_chapter_title" to durChapterTitle,
            "dur_chapter_index" to durChapterIndex
        )
    }

    private fun SearchBook.toMcpSourceCandidate(currentBook: Book): Map<String, Any?> {
        return mapOf(
            "book_url" to bookUrl,
            "name" to name,
            "author" to author,
            "origin" to origin,
            "origin_name" to originName,
            "type" to type,
            "cover_url" to coverUrl,
            "kind" to kind,
            "intro" to intro,
            "word_count" to wordCount,
            "latest_chapter_title" to latestChapterTitle,
            "toc_url" to tocUrl,
            "origin_order" to originOrder,
            "respond_time" to respondTime,
            "chapter_word_count" to chapterWordCount,
            "chapter_word_count_text" to chapterWordCountText,
            "is_current_source" to (bookUrl == currentBook.bookUrl || origin == currentBook.origin)
        )
    }

    private fun ReplaceRule.toMcpMap(): Map<String, Any?> {
        return mapOf(
            "id" to id,
            "name" to name,
            "group" to group,
            "pattern" to pattern,
            "replacement" to replacement,
            "scope" to scope,
            "scope_title" to scopeTitle,
            "scope_content" to scopeContent,
            "exclude_scope" to excludeScope,
            "enabled" to isEnabled,
            "is_regex" to isRegex,
            "timeout_millisecond" to timeoutMillisecond,
            "order" to order,
            "is_valid" to isValid()
        )
    }

    private fun ReplaceRule.toMcpSummary(): Map<String, Any?> {
        return mapOf(
            "id" to id,
            "name" to name,
            "group" to group,
            "scope" to scope,
            "scope_title" to scopeTitle,
            "scope_content" to scopeContent,
            "exclude_scope" to excludeScope,
            "enabled" to isEnabled,
            "is_regex" to isRegex,
            "order" to order,
            "is_valid" to isValid(),
            "pattern_preview" to pattern.limitText(120).text,
            "replacement_preview" to replacement.limitText(120).text
        )
    }

    private fun String.stripSnippetMarkup(): String {
        return snippetHtmlTagRegex.replace(this, "")
            .replace(snippetWhitespaceRegex, " ")
            .trim()
    }

    private fun String?.limitText(maxChars: Int): LimitedText {
        val value = this ?: return LimitedText(null, truncated = false)
        if (maxChars <= 0) {
            return LimitedText(value, truncated = false)
        }
        if (value.length <= maxChars) {
            return LimitedText(value, truncated = false)
        }
        return LimitedText(value.take(maxChars) + "\n[truncated by MCP at $maxChars chars]", true)
    }

    private fun notFound(upstreamEndpoint: String, warning: String): Map<String, Any?> {
        return toolResult(
            ok = false,
            upstreamEndpoint = upstreamEndpoint,
            normalizedData = null,
            warnings = listOf(warning)
        )
    }

    private fun toolResult(
        ok: Boolean,
        upstreamEndpoint: String,
        normalizedData: Any?,
        rawUpstream: Any? = null,
        warnings: List<String> = emptyList(),
        sessionId: String? = null
    ): Map<String, Any?> {
        return mapOf(
            "ok" to ok,
            "upstream_endpoint" to upstreamEndpoint,
            "normalized_data" to normalizedData,
            "raw_upstream" to rawUpstream,
            "warnings" to warnings,
            "session_id" to sessionId
        )
    }

    private fun withEndpoint(result: Map<String, Any?>, upstreamEndpoint: String): Map<String, Any?> {
        return result.toMutableMap().apply {
            put("upstream_endpoint", upstreamEndpoint)
        }
    }

    private fun tool(
        name: String,
        description: String,
        properties: Map<String, Any>,
        required: List<String> = emptyList()
    ): Map<String, Any> {
        return mapOf(
            "name" to name,
            "description" to description,
            "inputSchema" to mapOf(
                "type" to "object",
                "properties" to properties,
                "required" to required
            )
        )
    }

    private fun stringSchema(description: String): Map<String, String> {
        return mapOf("type" to "string", "description" to description)
    }

    private fun numberSchema(description: String): Map<String, String> {
        return mapOf("type" to "number", "description" to description)
    }

    private fun booleanSchema(description: String): Map<String, Any> {
        return mapOf("type" to "boolean", "description" to description)
    }

    private fun arraySchema(description: String): Map<String, Any> {
        return mapOf("type" to "array", "description" to description)
    }

    private fun JsonElement?.asStringOrNull(): String? {
        return this?.takeIf { it.isJsonPrimitive }?.asString
    }

    private fun JsonElement?.asIntOrNull(): Int? {
        return runCatching { this?.takeIf { it.isJsonPrimitive }?.asInt }.getOrNull()
    }

    private fun JsonElement?.asLongOrNull(): Long? {
        return runCatching { this?.takeIf { it.isJsonPrimitive }?.asLong }.getOrNull()
    }

    private fun JsonElement?.asBooleanOrNull(): Boolean? {
        return runCatching { this?.takeIf { it.isJsonPrimitive }?.asBoolean }.getOrNull()
    }

    private fun JsonElement?.asStringListOrNull(): List<String>? {
        val element = this ?: return null
        return when {
            element.isJsonArray -> element.asJsonArray.mapNotNull { it.asStringOrNull()?.trim() }
                .filter { it.isNotEmpty() }

            element.isJsonPrimitive -> element.asString.split(',', '，')
                .map { it.trim() }
                .filter { it.isNotEmpty() }

            else -> null
        }
    }

    private fun JsonElement?.asIntListOrEmpty(): List<Int> {
        val element = this ?: return emptyList()
        return when {
            element.isJsonArray -> element.asJsonArray.mapNotNull { it.asIntOrNull() }
            element.isJsonPrimitive -> listOfNotNull(element.asIntOrNull())
            else -> emptyList()
        }
    }

    private fun JsonElement?.asLongList(): List<Long> {
        val element = this ?: throw IllegalArgumentException("ids is required")
        return when {
            element.isJsonArray -> element.asJsonArray.mapNotNull { it.asLongOrNull() }
            element.isJsonPrimitive -> listOfNotNull(element.asLongOrNull())
            else -> emptyList()
        }.also {
            if (it.isEmpty()) throw IllegalArgumentException("ids is required")
        }
    }

    private fun JsonElement?.asLongListOrEmpty(): List<Long> {
        val element = this ?: return emptyList()
        return when {
            element.isJsonArray -> element.asJsonArray.mapNotNull { it.asLongOrNull() }
            element.isJsonPrimitive -> listOfNotNull(element.asLongOrNull())
            else -> emptyList()
        }
    }

    private fun String.sha256Hex(): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }
}
