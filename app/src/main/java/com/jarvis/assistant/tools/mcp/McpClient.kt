package com.jarvis.assistant.tools.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.provider.HttpBody
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.HttpTransport
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * A real Model Context Protocol client speaking JSON-RPC 2.0 over streamable HTTP.
 *
 * It performs the standard handshake (initialize -> notifications/initialized), discovers the server's tools
 * (tools/list) and runs them (tools/call). Servers that answer with plain JSON work directly; servers that insist on
 * an SSE reply are read by pulling the first `data:` JSON frame out of the body. The session id and negotiated
 * protocol version handed back during initialize are replayed on every later request, which is what the spec requires.
 */
class McpHttpClient(
    private val transport: HttpTransport,
    private val endpoint: String,
    private val headers: Map<String, String> = emptyMap(),
    private val timeoutMs: Long = 45_000L,
    /** A signed-in account's access token, asked for on every request so an expired one is renewed. */
    private val bearer: (suspend () -> String?)? = null
) {
    private val nextId = AtomicLong(1)

    @Volatile private var sessionId: String? = null
    @Volatile private var protocolVersion: String = LATEST_PROTOCOL
    @Volatile private var serverName: String? = null
    @Volatile private var initialized = false
    @Volatile private var capabilities: Set<String> = emptySet()

    data class RemoteTool(val name: String, val description: String, val inputSchema: JsonObject)

    data class ToolMetadata(val name: String, val description: String, val enabled: Boolean)

    private class RpcError(val code: Int, override val message: String) : Exception(message)

    /** Handshake once per client. Safe to call repeatedly; later calls are cheap. */
    suspend fun initialize(): List<RemoteTool> = initialize(enabledToolFilter = null)

    /** Handshake once per client and optionally filter the returned tool list using [enabledToolFilter]. */
    suspend fun initialize(enabledToolFilter: ((String) -> Boolean)?): List<RemoteTool> {
        if (!initialized) {
            val params = JsonObject().apply {
                addProperty("protocolVersion", LATEST_PROTOCOL)
                add("capabilities", JsonObject())
                add("clientInfo", JsonObject().apply {
                    addProperty("name", "jarvis-assistant")
                    addProperty("version", "1.0")
                })
            }
            val result = call("initialize", params)
            result.get("protocolVersion")?.takeIf { it.isJsonPrimitive }?.asString?.let { protocolVersion = it }
            serverName = result.getAsJsonObject("serverInfo")?.get("name")?.takeIf { it.isJsonPrimitive }?.asString
            capabilities = (result.get("capabilities") as? JsonObject)?.keySet()?.toSet().orEmpty()
            notify("notifications/initialized")
            initialized = true
        }
        val tools = listTools()
        return if (enabledToolFilter == null) tools else tools.filter { enabledToolFilter(it.name) }
    }

    suspend fun listTools(): List<RemoteTool> {
        val all = ArrayList<RemoteTool>()
        var cursor: String? = null
        do {
            val params = JsonObject().apply { cursor?.let { addProperty("cursor", it) } }
            val result = call("tools/list", params)
            result.getAsJsonArray("tools")?.forEach { e ->
                val o = e as? JsonObject ?: return@forEach
                val name = o.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: return@forEach
                val desc = o.get("description")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                val schema = o.getAsJsonObject("inputSchema") ?: JsonObject()
                all.add(RemoteTool(name, desc, schema))
            }
            cursor = result.get("nextCursor")?.takeIf { it.isJsonPrimitive }?.asString
        } while (!cursor.isNullOrBlank() && all.size < MAX_TOOLS)
        return all.take(MAX_TOOLS)
    }

    /** Returns discovered tool metadata (`name`, `description`, `enabled`) using [enabledToolFilter]. */
    suspend fun listToolMetadata(enabledToolFilter: (String) -> Boolean = { true }): List<ToolMetadata> =
        initialize().map { remote ->
            ToolMetadata(
                name = remote.name,
                description = remote.description,
                enabled = enabledToolFilter(remote.name)
            )
        }

    /** Runs one remote tool. Returns its text content joined, or an error string prefixed with [ERROR_PREFIX]. */
    suspend fun callTool(name: String, arguments: JsonObject): String {
        val params = JsonObject().apply { addProperty("name", name); add("arguments", arguments) }
        val result = try {
            call("tools/call", params)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return "$ERROR_PREFIX ${e.message.orEmpty()}"
        }
        val text = result.getAsJsonArray("content")?.joinToString("\n") { part ->
            val o = part as? JsonObject
            when (o?.get("type")?.takeIf { it.isJsonPrimitive }?.asString) {
                "text" -> o.get("text")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                "resource" -> o.getAsJsonObject("resource")?.get("text")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                else -> o?.toString().orEmpty()
            }
        }?.trim().orEmpty()
        val isError = result.get("isError")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
        if (isError) return "$ERROR_PREFIX ${text.ifBlank { "The tool reported a failure." }}"
        return text.ifBlank { "Done." }
    }

    /** Read-only tools for the server's resources and prompts, only for the ones it says it has. */
    fun extraTools(serverKey: String, serverLabel: String): List<Tool> = buildList {
        if ("resources" in capabilities) {
            add(extra(serverKey, serverLabel, "list_resources", "resources/list", null))
            add(extra(serverKey, serverLabel, "read_resource", "resources/read", "uri"))
        }
        if ("prompts" in capabilities) {
            add(extra(serverKey, serverLabel, "list_prompts", "prompts/list", null))
            add(extra(serverKey, serverLabel, "get_prompt", "prompts/get", "name"))
        }
    }

    private fun extra(serverKey: String, serverLabel: String, action: String, method: String, argument: String?): Tool =
        object : Tool {
            override val spec = ToolSpec(
                name = toolName(serverKey, "jarvis_$action"),
                description = "${action.replace('_', ' ')} from $serverLabel (MCP)",
                params = listOfNotNull(argument?.let { ToolParam(it, "string", "The $it, as returned by the matching list tool", true) }),
                risk = Risk.NETWORK,
                group = "mcp"
            )

            override fun describe(args: JsonObject): String = "$serverLabel → ${action.replace('_', ' ')}"

            override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult = try {
                ToolResult.Ok(call(method, args).toString().take(MAX_EXTRA_CHARS))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ToolResult.Error(e.message.orEmpty())
            }
        }

    fun serverLabel(): String = serverName ?: endpoint

    private suspend fun notify(method: String) {
        post(JsonObject().apply {
            addProperty("jsonrpc", "2.0"); addProperty("method", method)
        })
    }

    private suspend fun call(method: String, params: JsonObject): JsonObject {
        val id = nextId.getAndIncrement()
        val reply = post(JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            addProperty("id", id)
            addProperty("method", method)
            add("params", params)
        })
        val error = reply.getAsJsonObject("error")
        if (error != null) {
            throw RpcError(error.get("code")?.takeIf { it.isJsonPrimitive }?.asInt ?: -1, error.get("message")?.takeIf { it.isJsonPrimitive }?.asString ?: "MCP error")
        }
        return reply.getAsJsonObject("result") ?: JsonObject()
    }

    private suspend fun post(body: JsonObject): JsonObject {
        val token = bearer?.invoke()
        val requestHeaders = LinkedHashMap<String, String>().apply {
            put("Content-Type", "application/json")
            put("Accept", "application/json, text/event-stream")
            headers.forEach { (k, v) -> put(k, v) }
            token?.let { put("Authorization", "Bearer $it") }
            sessionId?.let { put("Mcp-Session-Id", it) }
            put("MCP-Protocol-Version", protocolVersion)
        }
        val response = transport.execute(
            HttpRequestSpec("POST", endpoint, requestHeaders, HttpBody.Text("application/json", body.toString()), timeoutMs)
        )
        response.headers.entries.firstOrNull { it.key.equals("mcp-session-id", true) }?.value?.let { sessionId = it.trim() }
        if (response.code !in 200..299) {
            throw RpcError(response.code, "HTTP ${response.code} from $endpoint" + response.body.take(160).takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty())
        }
        val raw = response.body.trim()
        if (raw.isEmpty()) return JsonObject()
        val json = if (raw.startsWith("{")) raw else firstSseJson(raw) ?: throw RpcError(-1, "The MCP server sent no JSON reply.")
        val parsed = JsonParser.parseString(json)
        // A server may answer a notification with an empty batch; tolerate an array by taking the first object.
        return when {
            parsed.isJsonObject -> parsed.asJsonObject
            parsed.isJsonArray -> parsed.asJsonArray.firstOrNull { it.isJsonObject }?.asJsonObject ?: JsonObject()
            else -> JsonObject()
        }
    }

    private fun firstSseJson(raw: String): String? {
        val sb = StringBuilder()
        for (line in raw.lineSequence()) {
            if (line.startsWith("data:")) {
                val chunk = line.removePrefix("data:").trim()
                if (chunk == "[DONE]") break
                sb.append(chunk)
            } else if (sb.isNotEmpty() && line.isBlank()) {
                break
            }
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }

    companion object {
        const val LATEST_PROTOCOL = "2025-06-18"
        const val ERROR_PREFIX = "[mcp-error]"
        private const val MAX_TOOLS = 128
        private const val MAX_EXTRA_CHARS = 20_000

        fun toolName(serverKey: String, remote: String): String =
            ("mcp_" + serverKey + "_" + remote).lowercase().replace(Regex("[^a-z0-9_]"), "_").take(64).trimEnd('_')

        /** Maps a JSON-schema `inputSchema` onto JARVIS [ToolParam]s so the model sees the same contract the server expects. */
        fun paramsFromSchema(schema: JsonObject): List<ToolParam> {
            val props = schema.getAsJsonObject("properties") ?: return emptyList()
            val required = schema.getAsJsonArray("required")?.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString }?.toSet().orEmpty()
            return props.entrySet().mapNotNull { (name, e) ->
                val o = e as? JsonObject ?: return@mapNotNull ToolParam(name, "string", "", name in required)
                val type = o.get("type")?.takeIf { it.isJsonPrimitive }?.asString ?: "string"
                val safe = when (type) {
                    "string", "number", "integer", "boolean", "array", "object" -> type
                    else -> "string"
                }
                val enumValues = o.getAsJsonArray("enum")?.mapNotNull { v -> v.takeIf { it.isJsonPrimitive }?.asString }.orEmpty()
                ToolParam(
                    name = name,
                    type = safe,
                    description = o.get("description")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty(),
                    required = name in required,
                    enumValues = enumValues
                )
            }
        }

        /** Builds a JARVIS [Tool] that proxies one remote MCP tool through [client]. */
        fun asTool(serverKey: String, serverLabel: String, client: McpHttpClient, remote: RemoteTool): Tool =
            McpProxyTool(toolName(serverKey, remote.name), serverLabel, remote, client)
    }
}

private class McpProxyTool(
    override val spec: ToolSpec,
    private val serverLabel: String,
    private val remote: McpHttpClient.RemoteTool,
    private val client: McpHttpClient
) : Tool {

    constructor(name: String, serverLabel: String, remote: McpHttpClient.RemoteTool, client: McpHttpClient) : this(
        ToolSpec(
            name = name,
            description = remote.description.ifBlank { "MCP tool ${remote.name} from $serverLabel" } + " (via MCP server $serverLabel)",
            params = McpHttpClient.paramsFromSchema(remote.inputSchema),
            risk = Risk.NETWORK,
            group = "mcp"
        ),
        serverLabel, remote, client
    )

    private data class Cached(val signature: String, val output: String, val atMs: Long)
    private val calls = ConcurrentHashMap<String, Cached>()

    override fun describe(args: JsonObject): String = "$serverLabel → ${remote.name}"

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val signature = args.toString()
        synchronized(calls) {
            calls[remote.name]?.takeIf { it.signature == signature && System.currentTimeMillis() - it.atMs < DEDUPE_WINDOW_MS }?.let {
                // Same tool, same arguments, moments apart: answer from the first result instead of hitting the server twice.
                return ToolResult.Ok(it.output)
            }
        }
        val out = client.callTool(remote.name, args)
        if (out.startsWith(McpHttpClient.ERROR_PREFIX)) {
            return ToolResult.Error(out.removePrefix(McpHttpClient.ERROR_PREFIX).trim())
        }
        synchronized(calls) { calls[remote.name] = Cached(signature, out, System.currentTimeMillis()) }
        return ToolResult.Ok(out)
    }

    private companion object { const val DEDUPE_WINDOW_MS = 5_000L }
}
