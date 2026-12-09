package io.legado.app.web.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import io.legado.app.BuildConfig
import io.legado.app.constant.PreferKey
import io.legado.app.utils.GSON
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefStringSet
import splitties.init.appCtx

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
     * Registered tool definitions, before module filtering.
     *
     * Only the two protocol-level tools exist in this wave; later waves append their own
     * definitions here and must also register the name in [McpToolCatalog], otherwise the
     * management page cannot switch the tool off.
     */
    private val toolDefinitions: List<Map<String, Any>> = listOf(
        tool(
            name = "legado_ping",
            description = "Check whether the native Legado MCP service is enabled.",
            properties = emptyMap()
        ),
        tool(
            name = "legado_get_api_summary",
            description = "Return the native MCP tool and resource summary.",
            properties = emptyMap()
        )
    )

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
            )
        )
    }

    private fun readResource(params: JsonObject?): Map<String, Any> {
        val uri = params?.get("uri")?.asStringOrNull()
            ?: throw IllegalArgumentException("uri is required")
        val text = when (uri) {
            "legado://api/mcp" -> GSON.toJson(apiSummary())
            "legado://schema/book-source" -> GSON.toJson(bookSourceSchema())
            else -> throw IllegalArgumentException("Unknown resource: $uri")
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

    /**
     * Dispatches one tool call. Both tools take no arguments, so nothing is parsed here;
     * argument schemas belong to the waves that add the tools.
     */
    private fun callTool(params: JsonObject?): Map<String, Any?> {
        val name = params?.get("name")?.asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("tool name is required")
        val result = when (name) {
            "legado_ping" -> {
                requireModuleEnabled(name)
                toolResult(
                    ok = true,
                    upstreamEndpoint = "native://mcp",
                    normalizedData = mapOf(
                        "mcp_service_enabled" to isEnabled(),
                        "endpoint" to ENDPOINT,
                        "tool_count" to toolCount()
                    )
                )
            }
            "legado_get_api_summary" -> {
                requireModuleEnabled(name)
                toolResult(
                    ok = true,
                    upstreamEndpoint = "native://mcp",
                    normalizedData = apiSummary()
                )
            }
            else -> throw IllegalArgumentException("Unknown tool: $name")
        }
        val text = GSON.toJson(result)
        return mapOf(
            "content" to listOf(
                mapOf(
                    "type" to "text",
                    "text" to text
                )
            ),
            "structuredContent" to result,
            "isError" to (result["ok"] != true)
        )
    }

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
}
