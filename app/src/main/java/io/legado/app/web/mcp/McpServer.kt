package io.legado.app.web.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import io.legado.app.BuildConfig
import io.legado.app.api.ReturnData
import io.legado.app.api.controller.BookSourceController
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.repository.debug.DebugEventCenter
import io.legado.app.help.config.AppConfig
import io.legado.app.help.source.clearExploreKindsCache
import io.legado.app.help.source.exploreKinds
import io.legado.app.help.source.renderRole
import io.legado.app.model.Debug
import io.legado.app.model.debug.DebugCategory
import io.legado.app.model.debug.DebugEvent
import io.legado.app.model.debug.DebugLevel
import io.legado.app.model.jsSource.isJsSource
import io.legado.app.model.webBook.SearchModel
import io.legado.app.ui.book.search.SearchScope
import io.legado.app.utils.GSON
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefStringSet
import splitties.init.appCtx
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

/**
 * Transport-agnostic MCP (Model Context Protocol) protocol kernel.
 *
 * This object owns the JSON-RPC 2.0 contract only: framing, batching, error codes and
 * the `initialize` / `tools` / `resources` / `prompts` method set. It holds no Android
 * data access of its own, so the HTTP shell ([McpHttpServer]) and future internal
 * callers can stay stateless and every tool can be unit-tested on plain JVM.
 *
 * Two deliberate differences from the reference implementation on `NG_main`:
 * - Tool modules are user-switchable (`PreferKey.mcpDisabledToolModules`), so [tools]
 *   filters by module instead of returning everything. A disabled module must not
 *   reappear through `tools/call`, otherwise the switch would be cosmetic.
 * - Enablement stays `BuildConfig.DEBUG || PreferKey.mcpService`: release builds must
 *   opt in, so a shipped APK never exposes the tool surface by accident.
 */
object McpServer {

    private const val PROTOCOL_VERSION = "2025-06-18"
    private const val SERVER_NAME = "Legado Native MCP"
    private const val SERVER_VERSION = "0.1.0"
    private const val ENDPOINT = "/mcp"
    private const val MIME_JSON = "application/json; charset=utf-8"
    private const val MIME_TEXT = "text/plain; charset=utf-8"

    // 分页/截断上限：防止一次 MCP 调用拖垮低端机，也防止把超长正文塞爆客户端上下文
    private const val DEFAULT_BOOK_SOURCE_LIMIT = 100
    private const val MAX_BOOK_SOURCE_LIMIT = 300
    private const val DEFAULT_SEARCH_RESULT_LIMIT = 50
    private const val MAX_SEARCH_RESULT_LIMIT = 200
    private const val DEFAULT_NETWORK_LOG_LIMIT = 20
    private const val MAX_NETWORK_LOG_LIMIT = 50
    private const val DEFAULT_NETWORK_LOG_BODY_CHARS = 16 * 1024
    private const val MAX_NETWORK_LOG_BODY_CHARS = 64 * 1024
    private const val DEFAULT_DEBUG_LOG_LIMIT = 20
    private const val MAX_DEBUG_LOG_LIMIT = 100
    private const val DEFAULT_DEBUG_LOG_STACK_CHARS = 16 * 1024
    private const val MAX_DEBUG_LOG_STACK_CHARS = 64 * 1024

    /**
     * 工具结果的 text 已经是同一份 JSON 的序列化；超过该长度时不再重复内嵌
     * structuredContent，否则数百 KB 的书源规则会在一次响应里出现两遍，
     * 直接触发 MCP 客户端的输出上限被整段截断。
     */
    private const val MAX_STRUCTURED_CONTENT_CHARS = 128 * 1024

    /**
     * 串行化所有调试类工具（书源/订阅源调试共用同一个 [Debug.callback] 单例），
     * 两个调试请求并发时后来者必须失败而不是互相覆盖回调。
     */
    private val debugRunLock = ReentrantLock()

    /** Release builds default to off; debug builds are on so tests do not depend on prefs. */
    fun isEnabled(): Boolean = BuildConfig.DEBUG || appCtx.getPrefBoolean(PreferKey.mcpService, false)

    /**
     * The disabled set is stored as ids only, so unknown ids are harmless: an absent
     * module simply cannot match. A missing preference (null set) means "all enabled".
     */
    fun isModuleEnabled(moduleId: String): Boolean =
        moduleId !in appCtx.getPrefStringSet(PreferKey.mcpDisabledToolModules).orEmpty()

    fun serve(method: NanoHTTPD.Method, uri: String, postData: String?): NanoHTTPD.Response {
        if (!isEnabled()) {
            return NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.NOT_FOUND,
                MIME_TEXT,
                "MCP service is disabled"
            )
        }
        if (uri != "/" && uri != "/mcp") {
            return NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.NOT_FOUND,
                MIME_TEXT,
                "Not found"
            )
        }
        return when (method) {
            NanoHTTPD.Method.POST -> {
                val response = handleJsonRpc(postData)
                if (response == null) {
                    // A notification has no reply; 202 keeps clients that read the status
                    // code happy without inventing an empty JSON document.
                    NanoHTTPD.newFixedLengthResponse(
                        NanoHTTPD.Response.Status.ACCEPTED,
                        MIME_TEXT,
                        ""
                    )
                } else {
                    jsonResponse(response)
                }
            }
            NanoHTTPD.Method.GET -> NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.METHOD_NOT_ALLOWED,
                MIME_TEXT,
                "MCP stream is not supported in this version"
            )
            else -> NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.METHOD_NOT_ALLOWED,
                MIME_TEXT,
                "Method not allowed"
            )
        }
    }

    fun handleJsonRpc(postData: String?): JsonElement? {
        if (postData.isNullOrBlank()) {
            return errorResponse(null, -32700, "Parse error")
        }
        val json = runCatching { JsonParser.parseString(postData) }.getOrElse {
            return errorResponse(null, -32700, "Parse error")
        }
        return handleJsonRpc(json)
    }

    internal fun handleJsonRpc(json: JsonElement): JsonElement? {
        return when {
            json.isJsonArray -> handleBatch(json.asJsonArray)
            json.isJsonObject -> handleRequest(json.asJsonObject)
            else -> errorResponse(null, -32600, "Invalid Request")
        }
    }

    private fun handleBatch(batch: JsonArray): JsonElement {
        if (batch.size() == 0) {
            // JSON-RPC 2.0: an empty batch is answered with a single error object, not an array.
            return errorResponse(null, -32600, "Invalid Request")
        }
        val responses = JsonArray()
        batch.forEach { item ->
            if (item.isJsonObject) {
                handleRequest(item.asJsonObject)?.let { responses.add(it) }
            } else {
                responses.add(errorResponse(null, -32600, "Invalid Request"))
            }
        }
        return responses
    }

    private fun handleRequest(request: JsonObject): JsonElement? {
        val id = request.get("id")
        val method = request.get("method")?.takeIf { it.isJsonPrimitive }?.asString
        val params = request.get("params")?.takeIf { it.isJsonObject }?.asJsonObject
        if (method.isNullOrBlank()) {
            return errorResponse(id, -32600, "Invalid Request")
        }
        // Notifications carry no id and must not produce a response body.
        if (id == null && method.startsWith("notifications/")) {
            return null
        }
        return runCatching {
            when (method) {
                "initialize" -> successResponse(id, initializeResult())
                "ping" -> successResponse(id, emptyMap<String, Any>())
                "tools/list" -> successResponse(id, mapOf("tools" to tools()))
                "tools/call" -> successResponse(id, callTool(params))
                "resources/list" -> successResponse(id, mapOf("resources" to resources()))
                "resources/templates/list" -> successResponse(
                    id,
                    mapOf("resourceTemplates" to emptyList<Any>())
                )
                "resources/read" -> successResponse(id, readResource(params))
                "prompts/list" -> successResponse(id, mapOf("prompts" to emptyList<Any>()))
                else -> errorResponse(id, -32601, "Method not found")
            }
        }.getOrElse {
            errorResponse(id, -32603, it.localizedMessage ?: "Internal error")
        }
    }

    private fun initializeResult(): Map<String, Any> {
        return mapOf(
            "protocolVersion" to PROTOCOL_VERSION,
            "capabilities" to mapOf(
                "tools" to mapOf("listChanged" to false),
                "resources" to mapOf<String, Any>()
            ),
            "serverInfo" to mapOf(
                "name" to SERVER_NAME,
                "version" to SERVER_VERSION
            )
        )
    }

    /**
     * Protocol-level tool definitions. Module tools are not listed here: each module owns
     * its own `tools()` and this object only aggregates them, so a tool can never appear in
     * `tools/list` without also being callable (and vice versa).
     */
    private val baseToolDefinitions: List<Map<String, Any>> = listOf(
        tool(
            name = "legado_ping",
            description = "Check whether the native Legado MCP service is enabled.",
            properties = emptyMap()
        ),
        tool(
            name = "legado_get_api_summary",
            description = "Return the native MCP tool and resource summary.",
            properties = emptyMap()
        ),
        // ---- 书源模块（实现就在本文件里，schema 与实现放一起便于对照） ----
        tool(
            name = "book_source_list",
            description = "List Legado book sources with basic identity fields only. Default is paged to avoid large tool results.",
            properties = mapOf(
                "offset" to mapOf("type" to "number", "default" to 0),
                "limit" to mapOf(
                    "type" to "number",
                    "default" to DEFAULT_BOOK_SOURCE_LIMIT,
                    "maximum" to MAX_BOOK_SOURCE_LIMIT
                ),
                "keyword" to stringSchema("Optional keyword matched against source name, URL, group, or comment."),
                "enabled" to mapOf(
                    "type" to "boolean",
                    "description" to "Optional enabled-state filter"
                )
            )
        ),
        tool(
            name = "book_source_stats_get",
            description = "Return lightweight book source counts grouped by enabled state, source type, group, and capabilities.",
            properties = emptyMap()
        ),
        tool(
            name = "book_source_get",
            description = "Get one Legado book source by bookSourceUrl. String fields larger than 32k chars (typically jsLib) are NOT inlined; they are listed in large_fields with char counts. Call again with field=<name> and page via offset/max_chars until next_offset is null; verify completeness with sha256 and total_chars.",
            properties = mapOf(
                "url" to stringSchema("BookSource.bookSourceUrl"),
                "field" to stringSchema("Read one top-level field only (e.g. jsLib), paged with offset/max_chars"),
                "offset" to mapOf("type" to "number", "default" to 0),
                "max_chars" to mapOf(
                    "type" to "number",
                    "default" to McpSourceFieldWindow.DEFAULT_FIELD_WINDOW_CHARS,
                    "maximum" to McpSourceFieldWindow.MAX_FIELD_WINDOW_CHARS
                )
            ),
            required = listOf("url")
        ),
        tool(
            name = "book_source_explore_kinds_get",
            description = "Run BookSource.exploreKinds() in the app and return the parsed ExploreKind objects with the same render roles used by the Explore UI.",
            properties = mapOf(
                "url" to stringSchema("BookSource.bookSourceUrl"),
                "refresh" to mapOf("type" to "boolean", "description" to "Refresh cached categories, default false"),
                "timeout_seconds" to mapOf("type" to "number", "default" to 30)
            ),
            required = listOf("url")
        ),
        tool(
            name = "book_source_save",
            description = "Save or overwrite one Legado book source.",
            properties = mapOf(
                "source" to mapOf("type" to "object", "description" to "BookSource JSON object")
            ),
            required = listOf("source")
        ),
        tool(
            name = "book_source_delete",
            description = "Delete Legado book sources by bookSourceUrl.",
            properties = mapOf(
                "urls" to mapOf("type" to "array", "description" to "BookSource.bookSourceUrl list")
            ),
            required = listOf("urls")
        ),
        tool(
            name = "book_source_set_enabled",
            description = "Enable or disable Legado book sources by bookSourceUrl.",
            properties = mapOf(
                "urls" to mapOf("type" to "array", "description" to "BookSource.bookSourceUrl list"),
                "enabled" to mapOf("type" to "boolean", "default" to true)
            ),
            required = listOf("urls")
        ),
        tool(
            name = "book_source_debug",
            description = "Debug a Legado book source and return collected debug logs.",
            properties = mapOf(
                "tag" to stringSchema("BookSource.bookSourceUrl"),
                "key" to stringSchema("Keyword or URL used by Legado debug"),
                "main_js_override" to stringSchema("Optional mainJs for this debug request only; never saved to the source."),
                "js_lib_override" to stringSchema("Optional jsLib for this debug request only; never saved to the source."),
                "mode" to mapOf(
                    "type" to "string",
                    "enum" to listOf("auto", "search", "detail", "explore", "toc", "content"),
                    "default" to "auto"
                ),
                "timeout_seconds" to mapOf("type" to "number", "default" to 30)
            ),
            required = listOf("tag", "key")
        ),
        tool(
            name = "book_search",
            description = "Search books across enabled Legado book sources. Returns compact result fields by default; pass include_detail=true only when intro/toc/source detail is needed for returned rows.",
            properties = mapOf(
                "key" to stringSchema("Book name, author, or keyword"),
                "scope" to stringSchema("Optional Legado SearchScope string. Empty means all enabled sources."),
                "wait_for_finish" to mapOf("type" to "boolean", "default" to false),
                "min_results" to mapOf("type" to "number", "default" to 1),
                "timeout_seconds" to mapOf("type" to "number", "default" to 30),
                "offset" to mapOf("type" to "number", "default" to 0),
                "limit" to mapOf(
                    "type" to "number",
                    "default" to DEFAULT_SEARCH_RESULT_LIMIT,
                    "maximum" to MAX_SEARCH_RESULT_LIMIT
                ),
                "include_detail" to mapOf(
                    "type" to "boolean",
                    "default" to false,
                    "description" to "Include intro/toc/source detail for returned rows"
                )
            ),
            required = listOf("key")
        ),
        // ---- 开发调试模块 ----
        tool(
            name = "network_log_list",
            description = "List recent runtime network requests as compact summaries. Response bodies are not recorded in this build.",
            properties = mapOf(
                "offset" to mapOf("type" to "number", "default" to 0),
                "limit" to mapOf(
                    "type" to "number",
                    "default" to DEFAULT_NETWORK_LOG_LIMIT,
                    "maximum" to MAX_NETWORK_LOG_LIMIT
                ),
                "keyword" to stringSchema("Optional keyword matched against URL, source, method, status, or error preview."),
                "only_errors" to mapOf("type" to "boolean", "default" to false)
            )
        ),
        tool(
            name = "network_log_get",
            description = "Get one runtime network request detail by id.",
            properties = mapOf(
                "id" to mapOf("type" to "string", "description" to "Network log id from network_log_list"),
                "include_headers" to mapOf("type" to "boolean", "default" to true)
            ),
            required = listOf("id")
        ),
        tool(
            name = "network_log_clear",
            description = "Clear the in-memory network request window before reproducing an issue.",
            properties = emptyMap()
        ),
        tool(
            name = "debug_log_list",
            description = "List recent in-memory app debug logs as compact summaries.",
            properties = mapOf(
                "offset" to mapOf("type" to "number", "default" to 0),
                "limit" to mapOf(
                    "type" to "number",
                    "default" to DEFAULT_DEBUG_LOG_LIMIT,
                    "maximum" to MAX_DEBUG_LOG_LIMIT
                ),
                "keyword" to stringSchema("Optional keyword matched against message or throwable stack."),
                "only_errors" to mapOf("type" to "boolean", "default" to false)
            )
        ),
        tool(
            name = "debug_log_get",
            description = "Get one in-memory app debug log detail by id.",
            properties = mapOf(
                "id" to mapOf("type" to "number", "description" to "Debug log id from debug_log_list"),
                "include_stack" to mapOf("type" to "boolean", "default" to true),
                "stack_char_limit" to mapOf(
                    "type" to "number",
                    "default" to DEFAULT_DEBUG_LOG_STACK_CHARS,
                    "maximum" to MAX_DEBUG_LOG_STACK_CHARS
                )
            ),
            required = listOf("id")
        ),
        tool(
            name = "debug_log_clear",
            description = "Clear the in-memory app debug log window.",
            properties = emptyMap()
        )
    )

    /**
     * Module id -> schema provider. Adding a module means adding its provider here and its
     * module entry in [McpToolCatalog]; the catalog test fails when the two drift apart.
     */
    private val moduleToolProviders: List<Pair<String, () -> List<Map<String, Any>>>> = listOf(
        "bookshelf" to BookshelfMcpTools::tools,
        "tags" to BookshelfTagMcpTools::tools,
        "settings" to SettingsMcpTools::tools,
        "rss" to { RssSourceMcpTools.tools() + RssContentMcpTools.tools() },
        "explore" to ExploreMcpTools::tools,
    )

    private val toolDefinitions: List<Map<String, Any>> by lazy {
        baseToolDefinitions + moduleToolProviders.flatMap { (_, provider) -> provider() }
    }

    /**
     * Visible tools after module filtering. Tools missing from [McpToolCatalog] are kept
     * (fail-open): hiding a callable tool because of a catalog omission would be harder to
     * diagnose than a page count that is one off, and the catalog test guards the normal case.
     */
    internal fun tools(): List<Map<String, Any>> = toolDefinitions.filter { definition ->
        val name = definition["name"] as? String ?: return@filter false
        val module = McpToolCatalog.moduleOf(name) ?: return@filter true
        isModuleEnabled(module.id)
    }

    fun toolCount(): Int = tools().size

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
        return mapOf(
            "type" to "string",
            "description" to description
        )
    }

    private fun resources(): List<Map<String, String>> {
        return listOf(
            mapOf(
                "uri" to "legado://api/mcp",
                "name" to "mcp-api",
                "description" to "Native Legado MCP tool summary",
                "mimeType" to "application/json"
            ),
            mapOf(
                "uri" to "legado://schema/book-source",
                "name" to "book-source-schema",
                "description" to "Minimal BookSource JSON schema for MCP clients",
                "mimeType" to "application/schema+json"
            ),
            mapOf(
                "uri" to "legado://schema/discovery-subscription",
                "name" to "discovery-subscription",
                "description" to "Discovery and RSS tool schemas and source fields",
                "mimeType" to "application/json"
            )
        ) + BookshelfMcpTools.resources() + SettingsMcpTools.resources()
    }

    private fun readResource(params: JsonObject?): Map<String, Any> {
        val uri = params?.get("uri")?.asStringOrNull()
            ?: throw IllegalArgumentException("uri is required")
        val text = when (uri) {
            "legado://api/mcp" -> GSON.toJson(apiSummary())
            "legado://schema/book-source" -> GSON.toJson(bookSourceSchema())
            "legado://schema/discovery-subscription" -> GSON.toJson(discoverySubscriptionSchema())
            else -> BookshelfMcpTools.readResource(uri)
                ?: SettingsMcpTools.readResource(uri)
                ?: throw IllegalArgumentException("Unknown resource: $uri")
        }
        return mapOf(
            "contents" to listOf(
                mapOf(
                    "uri" to uri,
                    "mimeType" to "application/json",
                    "text" to text
                )
            )
        )
    }

    /** Discovery/RSS 语义约定随 schema 一起下发，客户端不必靠猜。 */
    private fun discoverySubscriptionSchema(): Map<String, Any> {
        return mapOf(
            "tools" to (ExploreMcpTools.tools() + RssSourceMcpTools.tools() + RssContentMcpTools.tools()),
            "rss_source_fields" to RssSourceMcpTools.sourceFields,
            "notes" to listOf(
                "Reads do not mark articles read or add books to the shelf.",
                "Source scripts may perform network requests and update their own caches/cookies.",
                "Native login, CAPTCHA, discovery action buttons and WebView execution remain in the App UI.",
                "Remote page and local offset are separate. A nonempty discovery page does not prove that another page exists."
            )
        )
    }

    /**
     * Dispatches one tool call. Protocol-level tools are handled inline; everything else is
     * delegated to its module. Every tool passes through [requireModuleEnabled] first, so a
     * disabled module can neither be listed nor called.
     */
    private fun callTool(params: JsonObject?): Map<String, Any?> {
        val name = params?.get("name")?.asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("tool name is required")
        requireModuleEnabled(name)
        val arguments = params.get("arguments")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
        val result = when (name) {
            "legado_ping" -> toolResult(
                ok = true,
                upstreamEndpoint = "native://mcp",
                normalizedData = mapOf(
                    "mcp_service_enabled" to isEnabled(),
                    "endpoint" to ENDPOINT,
                    "tool_count" to toolCount()
                )
            )
            "legado_get_api_summary" -> toolResult(
                ok = true,
                upstreamEndpoint = "native://mcp",
                normalizedData = apiSummary()
            )
            "book_source_list" -> listBookSources(arguments)
            "book_source_stats_get" -> getBookSourceStats()
            "book_source_get" -> getBookSource(arguments)
            "book_source_explore_kinds_get" -> getBookSourceExploreKinds(arguments)
            "book_source_save" -> normalizeReturnData(
                "/saveBookSource",
                BookSourceController.saveSource(GSON.toJson(arguments.get("source")))
            )
            "book_source_delete" -> deleteBookSources(arguments)
            "book_source_set_enabled" -> setBookSourcesEnabled(arguments)
            "book_source_debug" -> runBookSourceDebug(arguments)
            "rss_source_debug" -> runRssSourceDebug(arguments)
            "book_search" -> runBookSearch(arguments)
            "bookshelf_search" -> runBookSearch(arguments)
            "network_log_list" -> listNetworkLogs(arguments)
            "network_log_get" -> getNetworkLog(arguments)
            "network_log_clear" -> clearNetworkLogs()
            "debug_log_list" -> listDebugLogs(arguments)
            "debug_log_get" -> getDebugLog(arguments)
            "debug_log_clear" -> clearDebugLogs()
            else -> callModuleTool(name, arguments)
                ?: throw IllegalArgumentException("Unknown tool: $name")
        }
        val text = GSON.toJson(result)
        val envelope = linkedMapOf<String, Any?>(
            "content" to listOf(
                mapOf(
                    "type" to "text",
                    "text" to text
                )
            ),
            "isError" to (result["ok"] != true)
        )
        if (text.length <= MAX_STRUCTURED_CONTENT_CHARS) {
            envelope["structuredContent"] = result
        }
        return envelope
    }

    /**
     * Module tools return the same result envelope as the protocol-level tools, so the
     * wrapper below treats them uniformly. A module returning null means "not my tool";
     * its own failures come back as `ok=false` envelopes instead of exceptions.
     */
    private fun callModuleTool(name: String, arguments: JsonObject): Map<String, Any?>? =
        BookshelfMcpTools.call(name, arguments)
            ?: BookshelfTagMcpTools.call(name, arguments)
            ?: SettingsMcpTools.call(name, arguments)
            ?: RssSourceMcpTools.call(name, arguments)
            ?: RssContentMcpTools.call(name, arguments)
            ?: ExploreMcpTools.call(name, arguments)

    /** `tools/call` has to honour the same switch as `tools/list`, or the toggle is fake. */
    private fun requireModuleEnabled(toolName: String) {
        val moduleId = McpToolCatalog.moduleOf(toolName)?.id ?: return
        require(isModuleEnabled(moduleId)) { "MCP tool module is disabled: $moduleId" }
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

    private fun apiSummary(): Map<String, Any> {
        return mapOf(
            "endpoint" to ENDPOINT,
            "protocol_version" to PROTOCOL_VERSION,
            "tools" to tools().mapNotNull { it["name"] },
            "resources" to resources().mapNotNull { it["uri"] },
            "notes" to listOf(
                "External HTTP MCP runs behind the service management switch.",
                "Authentication and read/write permission tiers are intentionally deferred.",
                "This version returns JSON responses and does not implement SSE streaming."
            )
        )
    }

    /**
     * Minimal shape only. The full BookSource entity has dozens of fields and nested rules;
     * clients need the identity keys plus the rule containers to build a valid payload, and
     * `additionalProperties` stays open so unknown fields are not rejected by schema validation.
     */
    private fun bookSourceSchema(): Map<String, Any> {
        return mapOf(
            "type" to "object",
            "required" to listOf("bookSourceUrl", "bookSourceName"),
            "properties" to mapOf(
                "bookSourceUrl" to stringSchema("BookSource primary URL"),
                "bookSourceName" to stringSchema("BookSource display name"),
                "bookSourceGroup" to stringSchema("Optional source group"),
                "bookSourceType" to mapOf("type" to "integer"),
                "enabled" to mapOf("type" to "boolean"),
                "enabledExplore" to mapOf("type" to "boolean"),
                "searchUrl" to stringSchema("Search URL rule"),
                "exploreUrl" to stringSchema("Explore URL rule"),
                "ruleSearch" to mapOf("type" to "object"),
                "ruleBookInfo" to mapOf("type" to "object"),
                "ruleToc" to mapOf("type" to "object"),
                "ruleContent" to mapOf("type" to "object")
            ),
            "additionalProperties" to true
        )
    }

    // ------------------------------------------------------------------
    // 书源模块工具（book_source_* / book_search）
    // ------------------------------------------------------------------

    private fun normalizeReturnData(upstreamEndpoint: String, returnData: ReturnData): Map<String, Any?> {
        return toolResult(
            ok = returnData.isSuccess,
            upstreamEndpoint = upstreamEndpoint,
            normalizedData = returnData.data,
            rawUpstream = returnData,
            warnings = if (returnData.isSuccess || returnData.errorMsg.isBlank()) {
                emptyList()
            } else {
                listOf(returnData.errorMsg)
            }
        )
    }

    private fun listBookSources(arguments: JsonObject): Map<String, Any?> {
        val offset = (arguments.asIntOrNull("offset") ?: 0).coerceAtLeast(0)
        val limit = (arguments.asIntOrNull("limit") ?: DEFAULT_BOOK_SOURCE_LIMIT)
            .coerceIn(1, MAX_BOOK_SOURCE_LIMIT)
        val keyword = arguments.asStringOrNull("keyword")?.trim()?.takeIf { it.isNotEmpty() }
        val enabled = arguments.asBooleanOrNull("enabled")
        // 走 Lite 投影过滤：mainJs/jsLib 等大文本列只在 SQL 里算成布尔位，
        // 否则列一次全量书源就要把所有源的脚本内容读进内存
        val filtered = appDb.bookSourceDao.allListLite
            .asSequence()
            .filter { enabled == null || it.enabled == enabled }
            .filter {
                keyword == null ||
                    it.bookSourceName.contains(keyword, ignoreCase = true) ||
                    it.bookSourceUrl.contains(keyword, ignoreCase = true) ||
                    it.bookSourceGroup.orEmpty().contains(keyword, ignoreCase = true) ||
                    it.bookSourceComment.orEmpty().contains(keyword, ignoreCase = true)
            }
            .toList()
        val sources = filtered.drop(offset).take(limit).map {
            mapOf(
                "bookSourceComment" to it.bookSourceComment,
                "bookSourceGroup" to it.bookSourceGroup,
                "bookSourceName" to it.bookSourceName,
                "bookSourceType" to it.bookSourceType,
                "bookSourceUrl" to it.bookSourceUrl,
                "enabled" to it.enabled,
                "isJsSource" to it.hasMainJs
            )
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookSourceList",
            normalizedData = mapOf(
                "sources" to sources,
                "offset" to offset,
                "limit" to limit,
                "total" to filtered.size,
                "has_more" to (offset + sources.size < filtered.size)
            ),
            warnings = if (filtered.isEmpty()) listOf("书源列表为空或没有匹配结果") else emptyList()
        )
    }

    /**
     * 全量规则读取走分片契约：默认响应里超过 [McpSourceFieldWindow.INLINE_FIELD_CHAR_LIMIT]
     * 的字符串字段（典型是 jsLib）不内联，只在 `large_fields` 给出长度与指引；
     * AI 用 `field` + `offset`/`max_chars` 分页取回全文，`sha256` 校验完整性。
     *
     * raw_upstream 恒为 null：ReturnData 里会再带一份完整实体，叠加 text/
     * structuredContent 双序列化后同一份 jsLib 被放大四倍，是客户端截断的直接根因。
     */
    private fun getBookSource(arguments: JsonObject): Map<String, Any?> {
        val url = arguments.asRequiredString("url")
        val source = appDb.bookSourceDao.getBookSource(url)
            ?: return toolResult(
                ok = false,
                upstreamEndpoint = "native://bookSourceGet",
                normalizedData = null,
                warnings = listOf("未找到源，请检查书源地址")
            )
        val sourceJson = GSON.toJsonTree(source).asJsonObject
        val field = arguments.asStringOrNull("field")?.trim()?.takeIf { it.isNotEmpty() }
        if (field != null) {
            val maxChars = (arguments.asIntOrNull("max_chars")
                ?: McpSourceFieldWindow.DEFAULT_FIELD_WINDOW_CHARS)
                .coerceIn(1, McpSourceFieldWindow.MAX_FIELD_WINDOW_CHARS)
            val window = McpSourceFieldWindow.readField(
                sourceJson,
                field,
                offset = (arguments.asIntOrNull("offset") ?: 0).coerceAtLeast(0),
                maxChars = maxChars
            ) ?: return toolResult(
                ok = false,
                upstreamEndpoint = "native://bookSourceField",
                normalizedData = null,
                warnings = listOf("书源没有字段 $field")
            )
            return toolResult(
                ok = true,
                upstreamEndpoint = "native://bookSourceField",
                normalizedData = window
            )
        }
        val largeFields = McpSourceFieldWindow.largeStringFields(sourceJson)
        val inline = if (largeFields.isEmpty()) {
            sourceJson
        } else {
            JsonObject().apply {
                sourceJson.entrySet().forEach { (name, element) ->
                    if (name !in largeFields) add(name, element)
                }
            }
        }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookSourceGet",
            normalizedData = mapOf(
                "source" to inline,
                "large_fields" to largeFields,
                "field_read_hint" to if (largeFields.isEmpty()) {
                    null
                } else {
                    "book_source_get(url=..., field=<large_fields 键名>, offset=<next_offset>, max_chars=<窗口长度>)"
                }
            ),
            warnings = largeFields.map { (name, chars) ->
                "字段 $name 共 $chars 字符，为避免客户端截断未随默认响应内联；用 field=\"$name\" 分页拉取全文"
            }
        )
    }

    private fun getBookSourceStats(): Map<String, Any?> {
        val sources = appDb.bookSourceDao.all
        val parts = appDb.bookSourceDao.allPart
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookSourceStats",
            normalizedData = mapOf(
                "total" to sources.size,
                "enabled" to sources.count { it.enabled },
                "disabled" to sources.count { !it.enabled },
                "enabled_explore" to sources.count { it.enabledExplore },
                "disabled_explore" to sources.count { !it.enabledExplore },
                "login_required" to parts.count { it.hasLoginUrl },
                "javascript" to sources.count { it.isJsSource() || !it.jsLib.isNullOrBlank() },
                "type_counts" to sourceTypeCounts(sources.map { it.bookSourceType }),
                "group_counts" to sourceGroupCounts(sources.map { it.bookSourceGroup }),
                "capability_counts" to mapOf(
                    // 本分支 BookSourcePart 投影没有 hasSearchUrl/hasJs，能力统计从实体字段推导
                    "search" to sources.count { !it.searchUrl.isNullOrBlank() },
                    "explore" to parts.count { it.hasExploreUrl },
                    "login" to parts.count { it.hasLoginUrl },
                    "event_listener" to parts.count { it.eventListener },
                    "enabled_text" to appDb.bookSourceDao.allTextEnabledPart.size
                )
            )
        )
    }

    private fun getBookSourceExploreKinds(arguments: JsonObject): Map<String, Any?> {
        val url = arguments.asRequiredString("url")
        val timeoutSeconds = (arguments.asDoubleOrNull("timeout_seconds") ?: 30.0)
            .coerceIn(1.0, 120.0)
        val source = appDb.bookSourceDao.getBookSource(url)
            ?: return toolResult(
                ok = false,
                upstreamEndpoint = "native://bookSourceExploreKinds",
                normalizedData = null,
                warnings = listOf("未找到源，请检查书源地址")
            )
        val result = runCatching {
            runBlocking(Dispatchers.IO) {
                withTimeout((timeoutSeconds * 1000).toLong()) {
                    if (arguments.asBooleanOrNull("refresh") == true) source.clearExploreKindsCache()
                    source.exploreKinds()
                }
            }
        }
        val kinds = result.getOrNull()
            ?: return toolResult(
                ok = false,
                upstreamEndpoint = "native://bookSourceExploreKinds",
                normalizedData = mapOf(
                    "bookSourceUrl" to source.bookSourceUrl,
                    "bookSourceName" to source.bookSourceName,
                    "error_message" to (result.exceptionOrNull()?.localizedMessage ?: "解析发现分类失败")
                ),
                warnings = listOf(result.exceptionOrNull()?.localizedMessage ?: "解析发现分类失败")
            )
        val categoryError = kinds.firstOrNull { it.title.startsWith("ERROR:") }
        return toolResult(
            ok = categoryError == null,
            upstreamEndpoint = "native://bookSourceExploreKinds",
            warnings = listOfNotNull(categoryError?.title),
            normalizedData = mapOf(
                "bookSourceUrl" to source.bookSourceUrl,
                "bookSourceName" to source.bookSourceName,
                "kind_count" to kinds.size,
                "kinds" to kinds.mapIndexed { index, kind ->
                    mapOf(
                        "index" to index,
                        "title" to kind.title,
                        "url" to kind.url,
                        "type" to kind.type,
                        "action" to kind.action,
                        "chars" to kind.chars,
                        "default" to kind.default,
                        "viewName" to kind.viewName,
                        "style" to kind.style,
                        "render_role" to kind.renderRole().wireName
                    )
                }
            )
        )
    }

    private fun deleteBookSources(arguments: JsonObject): Map<String, Any?> {
        val urls = arguments.asStringList("urls")
        val sources = urls.mapNotNull { appDb.bookSourceDao.getBookSource(it) }
        sources.forEach { appDb.bookSourceDao.delete(it) }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookSourceDelete",
            normalizedData = mapOf(
                "requested" to urls.size,
                "deleted_count" to sources.size,
                "deleted" to sources.map {
                    mapOf(
                        "url" to it.bookSourceUrl,
                        "name" to it.bookSourceName,
                        "group" to it.bookSourceGroup
                    )
                }
            ),
            warnings = if (sources.size == urls.size) emptyList() else listOf("部分书源 url 未找到")
        )
    }

    private fun setBookSourcesEnabled(arguments: JsonObject): Map<String, Any?> {
        val urls = arguments.asStringList("urls")
        val enabled = arguments.asBooleanOrNull("enabled") ?: true
        val sources = urls.mapNotNull { appDb.bookSourceDao.getBookSource(it) }
        sources.forEach { appDb.bookSourceDao.enable(it.bookSourceUrl, enabled) }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://bookSourceSetEnabled",
            normalizedData = mapOf(
                "requested" to urls.size,
                "enabled" to enabled,
                "updated_count" to sources.size,
                "updated" to sources.map {
                    mapOf(
                        "url" to it.bookSourceUrl,
                        "name" to it.bookSourceName,
                        "old_enabled" to it.enabled,
                        "enabled" to enabled
                    )
                }
            ),
            warnings = if (sources.size == urls.size) emptyList() else listOf("部分书源 url 未找到")
        )
    }

    private fun runRssSourceDebug(arguments: JsonObject): Map<String, Any?> {
        return try {
            McpModuleSupport.validate("rss_source_debug", arguments, RssSourceMcpTools.tools())
            val stored = RssSourceMcpTools.source(arguments)
            val source = arguments.get("source_override")?.let {
                require(it.isJsonObject) { "source_override must be an object" }
                RssSourceMcpTools.mergeSource(it.asJsonObject, stored)
            } ?: stored
            val key = arguments.asStringOrNull("key")
            val seconds = McpModuleSupport.run { arguments.int("timeout_seconds", 30, 1, 120) }
            val logs = Collections.synchronizedList(mutableListOf<String>())
            val latch = CountDownLatch(1)
            val failed = AtomicBoolean(false)
            val truncated = AtomicBoolean(false)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds.toLong())
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val callback = object : Debug.Callback {
                override fun printLog(state: Int, msg: String) {
                    if (state !in arrayOf(10, 20, 30, 40)) synchronized(logs) {
                        if (logs.size < 100) logs.add(msg.take(4096)) else truncated.set(true)
                        if (msg.length > 4096) truncated.set(true)
                    }
                    if (state == -1) failed.set(true)
                    if (state == -1 || state == 1000) latch.countDown()
                }
            }
            try {
                check(debugRunLock.tryLock()) { "Another MCP debugger is active; finish it first" }
                try {
                    require(Debug.callback == null) { "Another native debugger is active; finish it first" }
                    Debug.callback = callback
                    try {
                        if (key.isNullOrBlank()) {
                            runBlocking(Dispatchers.IO) {
                                withTimeout(seconds * 1000L) { Debug.startDebug(scope, source) }
                            }
                        } else Debug.startDebug(scope, source, key)
                        latch.await((deadline - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS)
                    } finally {
                        // UI 调试页在此期间接管回调时不能替它取消
                        if (Debug.callback === callback) Debug.cancelDebug(true)
                    }
                } finally {
                    debugRunLock.unlock()
                }
            } finally {
                scope.cancel()
            }
            val done = latch.count == 0L
            val error = when {
                !done -> "Subscription debug timed out"
                failed.get() -> "Subscription debug failed; see logs"
                else -> null
            }
            McpModuleSupport.result(
                "rss_source_debug",
                mapOf(
                    "done" to done,
                    "failed" to failed.get(),
                    "logs" to synchronized(logs) { logs.toList() },
                    "logs_truncated" to truncated.get()
                ),
                error
            )
        } catch (e: Exception) {
            McpModuleSupport.result("rss_source_debug", null, e.localizedMessage ?: e.javaClass.simpleName)
        }
    }

    private fun runBookSourceDebug(arguments: JsonObject): Map<String, Any?> {
        val tag = arguments.asRequiredString("tag")
        val key = arguments.asRequiredString("key")
        val mode = arguments.asStringOrNull("mode") ?: "auto"
        val timeoutSeconds = arguments.asDoubleOrNull("timeout_seconds") ?: 30.0
        val transformedKey = when (mode) {
            "auto", "search", "detail" -> key
            "explore" -> "explore::$key"
            "toc" -> "++$key"
            "content" -> "--$key"
            else -> key
        }
        val storedSource = appDb.bookSourceDao.getBookSource(tag)
            ?: return toolResult(
                ok = false,
                upstreamEndpoint = "native://bookSourceDebug",
                normalizedData = null,
                warnings = listOf("未找到源，请检查书源地址")
            )
        val mainOverride = arguments.asStringOrNull("main_js_override")
        val libraryOverride = arguments.asStringOrNull("js_lib_override")
        // 临时规则只进 Debug，不落库；体积上限防止把超大 JS 塞进调试器
        val source = if (mainOverride != null || libraryOverride != null) {
            val main = mainOverride ?: storedSource.mainJs
            val library = libraryOverride ?: storedSource.jsLib
            require((main?.length ?: 0).toLong() + (library?.length ?: 0) <= 2_000_000L) {
                "Debug rule overrides exceed size limit"
            }
            storedSource.copy(mainJs = main, jsLib = library)
        } else storedSource
        val logs = Collections.synchronizedList(mutableListOf<String>())
        val latch = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val callback = object : Debug.Callback {
            override fun printLog(state: Int, msg: String) {
                if (state !in arrayOf(10, 20, 30, 40)) {
                    logs.add(msg)
                }
                if (state == -1 || state == 1000) {
                    latch.countDown()
                }
            }
        }
        try {
            check(debugRunLock.tryLock()) { "Another MCP debugger is active; finish it first" }
            try {
                require(Debug.callback == null) { "Another native debugger is active; finish it first" }
                Debug.callback = callback
                try {
                    Debug.startDebug(scope, source, transformedKey)
                    latch.await((timeoutSeconds * 1000).toLong(), TimeUnit.MILLISECONDS)
                } finally {
                    if (Debug.callback === callback) Debug.cancelDebug(true)
                }
            } finally {
                debugRunLock.unlock()
            }
        } finally {
            scope.cancel()
        }
        val done = latch.count == 0L
        return toolResult(
            ok = done,
            upstreamEndpoint = "native://bookSourceDebug",
            normalizedData = mapOf(
                "logs" to logs,
                "done" to done,
                "error_message" to if (done) null else "Debug timed out before completion"
            ),
            warnings = if (done) emptyList() else listOf("Debug timed out before completion")
        )
    }

    private fun runBookSearch(arguments: JsonObject): Map<String, Any?> {
        val key = arguments.asRequiredString("key")
        val scopeText = arguments.asStringOrNull("scope") ?: ""
        val waitForFinish = arguments.asBooleanOrNull("wait_for_finish") ?: false
        val minResults = (arguments.asIntOrNull("min_results") ?: 1).coerceAtLeast(1)
        val timeoutSeconds = arguments.asDoubleOrNull("timeout_seconds") ?: 30.0
        val offset = (arguments.asIntOrNull("offset") ?: 0).coerceAtLeast(0)
        val limit = (arguments.asIntOrNull("limit") ?: DEFAULT_SEARCH_RESULT_LIMIT)
            .coerceIn(1, MAX_SEARCH_RESULT_LIMIT)
        val includeDetail = arguments.asBooleanOrNull("include_detail") ?: false
        val books = Collections.synchronizedList(mutableListOf<SearchBook>())
        val searchScope = SearchScope(scopeText)
        val sourceCount = searchScope.getBookSourceParts().size
        val errorMessage = AtomicReference<String?>(null)
        val done = AtomicBoolean(false)
        val batchCount = AtomicInteger(0)
        val returnLatch = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val callback = object : SearchModel.CallBack {
            override fun getSearchScope(): SearchScope = searchScope
            override fun onSearchStart() = Unit
            override fun onSearchSuccess(searchBooks: List<SearchBook>) {
                books.clear()
                books.addAll(searchBooks)
                batchCount.incrementAndGet()
                if (!waitForFinish && searchBooks.size >= minResults) {
                    returnLatch.countDown()
                }
            }

            // 本分支 CallBack 比参考分支多了两个回调，MCP 不需要它们
            override fun onSearchProgress(completed: Int, total: Int, resultCount: Int) = Unit
            override fun onSourceStatesChanged(records: List<io.legado.app.model.webBook.SourceSearchRecord>) = Unit
            override fun onSearchFinish(isEmpty: Boolean, hasMore: Boolean) {
                done.set(true)
                returnLatch.countDown()
            }

            override fun onSearchCancel(exception: Throwable?) {
                errorMessage.set(exception?.localizedMessage)
                returnLatch.countDown()
            }
        }
        if (sourceCount == 0) {
            scope.cancel()
            return toolResult(
                ok = false,
                upstreamEndpoint = "native://searchBook",
                normalizedData = mapOf(
                    "books" to emptyList<Map<String, Any?>>(),
                    "offset" to offset,
                    "limit" to limit,
                    "total" to 0,
                    "has_more" to false,
                    "compact" to !includeDetail,
                    "done" to true,
                    "source_count" to 0,
                    "batch_count" to 0,
                    "search_scope" to searchScope.toString(),
                    "error_message" to "启用书源为空"
                ),
                warnings = listOf("启用书源为空")
            )
        }
        val searchModel = SearchModel(scope, callback)
        searchModel.search(System.currentTimeMillis(), key)
        val returned = returnLatch.await((timeoutSeconds * 1000).toLong(), TimeUnit.MILLISECONDS)
        searchModel.close()
        scope.cancel()
        val bookSnapshot = synchronized(books) {
            ArrayList(books)
        }
        val error = errorMessage.get()
        val isDone = done.get()
        val page = bookSnapshot.drop(offset).take(limit).map { book ->
            if (includeDetail) book.toMcpSearchDetail() else book.toMcpSearchSummary()
        }
        return toolResult(
            ok = error == null,
            upstreamEndpoint = "native://searchBook",
            normalizedData = mapOf(
                "books" to page,
                "offset" to offset,
                "limit" to limit,
                "total" to bookSnapshot.size,
                "has_more" to (offset + page.size < bookSnapshot.size),
                "compact" to !includeDetail,
                "done" to isDone,
                "source_count" to sourceCount,
                "batch_count" to batchCount.get(),
                "search_scope" to searchScope.toString(),
                "wait_for_finish" to waitForFinish,
                "min_results" to minResults,
                "error_message" to (error ?: if (returned) null else "Search timed out before completion")
            ),
            warnings = when {
                error != null -> listOf(error)
                !returned -> listOf("Search timed out before completion")
                !isDone -> listOf("Search returned partial results before all sources finished")
                else -> emptyList()
            }
        )
    }

    private fun SearchBook.toMcpSearchSummary(): Map<String, Any?> {
        return mapOf(
            "book_url" to bookUrl,
            "name" to name,
            "author" to author,
            "origin" to origin,
            "origin_name" to originName,
            "type" to type,
            "kind" to kind,
            "word_count" to wordCount,
            "latest_chapter_title" to latestChapterTitle,
            "respond_time" to respondTime
        )
    }

    private fun SearchBook.toMcpSearchDetail(): Map<String, Any?> {
        return toMcpSearchSummary() + mapOf(
            "cover_url" to coverUrl,
            "intro" to intro,
            "toc_url" to tocUrl,
            "origin_order" to originOrder
        )
    }

    private fun sourceTypeCounts(types: List<Int>): List<Map<String, Any>> {
        return types
            .groupingBy { it }
            .eachCount()
            .toSortedMap()
            .map { (type, count) ->
                mapOf(
                    "type" to type,
                    "label" to sourceTypeLabel(type),
                    "count" to count
                )
            }
    }

    private fun sourceTypeLabel(type: Int): String {
        return when (type) {
            0 -> "text"
            1 -> "audio"
            2 -> "image"
            3 -> "file"
            4 -> "video"
            else -> "unknown"
        }
    }

    private fun sourceGroupCounts(groups: List<String?>): List<Map<String, Any>> {
        val counts = linkedMapOf<String, Int>()
        groups.forEach { value ->
            val names = splitGroupNames(value).ifEmpty { listOf("未分组") }
            names.forEach { name ->
                counts[name] = (counts[name] ?: 0) + 1
            }
        }
        return counts
            .map { (group, count) -> mapOf("group" to group, "count" to count) }
            .sortedWith(compareByDescending<Map<String, Any>> { it["count"] as Int }.thenBy { it["group"] as String })
    }

    private fun splitGroupNames(value: String?): List<String> {
        return value.orEmpty()
            .split(',', '，')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    // ------------------------------------------------------------------
    // 开发调试模块：网络日志（数据源 = DebugEventCenter 的 NETWORK 分类）
    // ------------------------------------------------------------------

    private fun listNetworkLogs(arguments: JsonObject): Map<String, Any?> {
        val offset = (arguments.asIntOrNull("offset") ?: 0).coerceAtLeast(0)
        val limit = (arguments.asIntOrNull("limit") ?: DEFAULT_NETWORK_LOG_LIMIT)
            .coerceIn(1, MAX_NETWORK_LOG_LIMIT)
        val keyword = arguments.asStringOrNull("keyword")?.trim()?.takeIf { it.isNotEmpty() }
        val onlyErrors = arguments.asBooleanOrNull("only_errors") ?: false
        val allLogs = DebugEventCenter.getLogsByCategory(DebugCategory.NETWORK)
        val filtered = allLogs.filter { event ->
            (!onlyErrors || event.level == DebugLevel.ERROR || event.throwable != null) &&
                (keyword == null || event.matchesNetworkLogKeyword(keyword))
        }
        val page = filtered.drop(offset).take(limit).map { it.toNetworkLogSummary() }
        val recordingEnabled = AppConfig.recordUrl
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://networkLog/list",
            normalizedData = mapOf(
                "logs" to page,
                "offset" to offset,
                "limit" to limit,
                "total" to allLogs.size,
                "filtered_total" to filtered.size,
                "has_more" to (offset + page.size < filtered.size),
                "recording_enabled" to recordingEnabled,
                "max_log_size" to DebugEventCenter.MAX_EVENTS
            ),
            warnings = if (recordingEnabled) {
                emptyList()
            } else {
                listOf("「记录URL」开关未开启；开启后新的网络请求才会进入日志窗口")
            }
        )
    }

    private fun DebugEvent.matchesNetworkLogKeyword(keyword: String): Boolean {
        return sequenceOf(
            url,
            method,
            statusCode?.toString(),
            message,
            detail,
            sourceName,
            sourceUrl
        ).filterNotNull().any { it.contains(keyword, ignoreCase = true) }
    }

    private fun DebugEvent.toNetworkLogSummary(): Map<String, Any?> {
        return mapOf(
            "id" to id,
            "time" to time,
            "time_text" to formatNetworkLogTime(time),
            "url" to url,
            "method" to method,
            "status_code" to statusCode,
            "duration_ms" to duration,
            "source_name" to sourceName,
            "is_error" to (level == DebugLevel.ERROR || throwable != null),
            "message_preview" to message.lineSequence().firstOrNull().orEmpty().limitMcpText(500)
        )
    }

    private fun getNetworkLog(arguments: JsonObject): Map<String, Any?> {
        val id = arguments.asStringOrNull("id")
            ?: throw IllegalArgumentException("id is required")
        val includeHeaders = arguments.asBooleanOrNull("include_headers") ?: true
        val event = DebugEventCenter.getLogsByCategory(DebugCategory.NETWORK)
            .firstOrNull { it.id == id }
            ?: return toolResult(
                ok = false,
                upstreamEndpoint = "native://networkLog/get",
                normalizedData = null,
                warnings = listOf("未找到网络日志，可能已被新日志挤出内存窗口")
            )
        val detail = linkedMapOf<String, Any?>(
            "id" to event.id,
            "time" to event.time,
            "time_text" to formatNetworkLogTime(event.time),
            "url" to event.url,
            "method" to event.method,
            "status_code" to event.statusCode,
            "duration_ms" to event.duration,
            "source_name" to event.sourceName,
            "source_url" to event.sourceUrl,
            "user_agent" to event.userAgent,
            "cookies" to event.cookies,
            "is_error" to (event.level == DebugLevel.ERROR || event.throwable != null),
            "error" to event.throwable?.localizedMessage,
            "message" to event.message
        )
        if (includeHeaders) {
            detail["request_headers"] = event.requestHeaders
        }
        // 本分支不记录请求/响应体（拦截器只留 ≤1000 字符请求体预览，混在 detail 文本里）
        detail["request_body_preview"] = event.detail
            ?.lineSequence()
            ?.firstOrNull { it.startsWith("RequestBody:") }
            ?.removePrefix("RequestBody:")
            ?.trim()
            ?.take(DEFAULT_NETWORK_LOG_BODY_CHARS)
        detail["response_body"] = null
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://networkLog/get",
            normalizedData = detail
        )
    }

    private fun clearNetworkLogs(): Map<String, Any?> {
        val before = DebugEventCenter.getLogsByCategory(DebugCategory.NETWORK).size
        DebugEventCenter.clearCategory(DebugCategory.NETWORK)
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://networkLog/clear",
            normalizedData = mapOf(
                "cleared" to before,
                "remaining" to DebugEventCenter.getLogsByCategory(DebugCategory.NETWORK).size
            )
        )
    }

    private fun formatNetworkLogTime(time: Long): String {
        return SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date(time))
    }

    // ------------------------------------------------------------------
    // 开发调试模块：App 调试日志（数据源 = AppLog 内存窗口）
    // ------------------------------------------------------------------

    private fun listDebugLogs(arguments: JsonObject): Map<String, Any?> {
        val offset = (arguments.asIntOrNull("offset") ?: 0).coerceAtLeast(0)
        val limit = (arguments.asIntOrNull("limit") ?: DEFAULT_DEBUG_LOG_LIMIT)
            .coerceIn(1, MAX_DEBUG_LOG_LIMIT)
        val keyword = arguments.asStringOrNull("keyword")?.trim()?.takeIf { it.isNotEmpty() }
        val onlyErrors = arguments.asBooleanOrNull("only_errors") ?: false
        val allLogs = AppLog.logs
        val filtered = allLogs.filter { entry ->
            (!onlyErrors || entry.third != null) &&
                (keyword == null || entry.matchesDebugLogKeyword(keyword))
        }
        val page = filtered.drop(offset).take(limit).map { it.toDebugLogSummary() }
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://debugLog/list",
            normalizedData = mapOf(
                "logs" to page,
                "offset" to offset,
                "limit" to limit,
                "total" to allLogs.size,
                "filtered_total" to filtered.size,
                "has_more" to (offset + page.size < filtered.size),
                "max_log_size" to 100
            )
        )
    }

    private fun getDebugLog(arguments: JsonObject): Map<String, Any?> {
        val id = arguments.asLongOrNull("id")
            ?: throw IllegalArgumentException("id is required")
        val includeStack = arguments.asBooleanOrNull("include_stack") ?: true
        val stackCharLimit = (arguments.asIntOrNull("stack_char_limit")
            ?: DEFAULT_DEBUG_LOG_STACK_CHARS).coerceIn(0, MAX_DEBUG_LOG_STACK_CHARS)
        val entry = AppLog.logs.firstOrNull { it.first == id }
            ?: return toolResult(
                ok = false,
                upstreamEndpoint = "native://debugLog/get",
                normalizedData = null,
                warnings = listOf("未找到调试日志，可能已被清空或挤出内存窗口")
            )
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://debugLog/get",
            normalizedData = entry.toDebugLogDetail(includeStack, stackCharLimit)
        )
    }

    private fun clearDebugLogs(): Map<String, Any?> {
        val before = AppLog.logs.size
        AppLog.clear()
        return toolResult(
            ok = true,
            upstreamEndpoint = "native://debugLog/clear",
            normalizedData = mapOf(
                "cleared" to before,
                "remaining" to AppLog.logs.size
            )
        )
    }

    private fun Triple<Long, String, Throwable?>.toDebugLogSummary(): Map<String, Any?> {
        val throwable = third
        return mapOf(
            "id" to first,
            "time" to first,
            "time_text" to formatNetworkLogTime(first),
            "message_preview" to second.lineSequence().firstOrNull().orEmpty().limitMcpText(500),
            "has_throwable" to (throwable != null),
            "throwable_class" to throwable?.javaClass?.name,
            "throwable_message" to throwable?.localizedMessage
        )
    }

    private fun Triple<Long, String, Throwable?>.toDebugLogDetail(
        includeStack: Boolean,
        stackCharLimit: Int
    ): Map<String, Any?> {
        val throwable = third
        val detail = linkedMapOf<String, Any?>(
            "id" to first,
            "time" to first,
            "time_text" to formatNetworkLogTime(first),
            "message" to second,
            "has_throwable" to (throwable != null),
            "throwable_class" to throwable?.javaClass?.name,
            "throwable_message" to throwable?.localizedMessage
        )
        if (includeStack) {
            val stack = throwable?.stackTraceToString()
            detail["stack"] = stack?.take(stackCharLimit)
            detail["stack_chars"] = stack?.length ?: 0
            detail["stack_truncated_by_mcp"] = (stack?.length ?: 0) > stackCharLimit
        }
        return detail
    }

    private fun Triple<Long, String, Throwable?>.matchesDebugLogKeyword(keyword: String): Boolean {
        return sequenceOf(
            second,
            third?.javaClass?.name,
            third?.localizedMessage,
            third?.stackTraceToString()
        ).filterNotNull().any { it.contains(keyword, ignoreCase = true) }
    }

    private fun String.limitMcpText(maxChars: Int): String {
        return if (length > maxChars) {
            take(maxChars) + "\n[truncated by MCP at $maxChars chars]"
        } else {
            this
        }
    }

    private fun successResponse(id: JsonElement?, result: Any): JsonObject {
        val obj = JsonObject()
        obj.addProperty("jsonrpc", "2.0")
        obj.add("id", id ?: com.google.gson.JsonNull.INSTANCE)
        obj.add("result", GSON.toJsonTree(result))
        return obj
    }

    private fun errorResponse(id: JsonElement?, code: Int, message: String): JsonObject {
        val error = JsonObject()
        error.addProperty("code", code)
        error.addProperty("message", message)
        val obj = JsonObject()
        obj.addProperty("jsonrpc", "2.0")
        obj.add("id", id ?: com.google.gson.JsonNull.INSTANCE)
        obj.add("error", error)
        return obj
    }

    private fun jsonResponse(element: JsonElement): NanoHTTPD.Response {
        return NanoHTTPD.newFixedLengthResponse(
            NanoHTTPD.Response.Status.OK,
            MIME_JSON,
            GSON.toJson(element)
        )
    }

    private fun JsonElement?.asStringOrNull(): String? {
        return this?.takeIf { it.isJsonPrimitive }?.asString
    }

    // ---- 参数读取辅助：以 key 为入口，缺失返回默认值，类型不对直接抛错 ----

    private fun JsonObject.asRequiredString(key: String): String {
        val value = get(key)?.asStringOrNull()
        require(!value.isNullOrBlank()) { "$key is required" }
        return value
    }

    private fun JsonObject.asStringOrNull(key: String): String? = get(key).asStringOrNull()

    private fun JsonObject.asIntOrNull(key: String): Int? {
        val value = get(key)?.takeIf { it.isJsonPrimitive } ?: return null
        return runCatching { value.asBigDecimal.intValueExact() }.getOrNull()
    }

    private fun JsonObject.asLongOrNull(key: String): Long? {
        val value = get(key)?.takeIf { it.isJsonPrimitive } ?: return null
        return runCatching { value.asBigDecimal.longValueExact() }.getOrNull()
    }

    private fun JsonObject.asDoubleOrNull(key: String): Double? {
        val value = get(key)?.takeIf { it.isJsonPrimitive } ?: return null
        return runCatching { value.asDouble }.getOrNull()
    }

    private fun JsonObject.asBooleanOrNull(key: String): Boolean? {
        val value = get(key)?.takeIf { it.isJsonPrimitive } ?: return null
        return runCatching { value.asBoolean }.getOrNull()
    }

    private fun JsonObject.asStringList(key: String): List<String> {
        val array = get(key)?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw IllegalArgumentException("$key must be an array of strings")
        return array.map { element ->
            require(element.isJsonPrimitive) { "$key must contain strings only" }
            element.asString
        }
    }
}
