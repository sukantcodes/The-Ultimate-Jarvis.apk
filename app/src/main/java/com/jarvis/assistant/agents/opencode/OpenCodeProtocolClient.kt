package com.jarvis.assistant.agents.opencode

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.agents.model.AgentCliJobSnapshot
import com.jarvis.assistant.agents.model.AgentCustomModel
import com.jarvis.assistant.agents.model.AgentCustomProvider
import com.jarvis.assistant.agents.model.AgentMcpServer
import com.jarvis.assistant.agents.model.AgentModelInfo
import com.jarvis.assistant.agents.model.AgentProviderInfo
import com.jarvis.assistant.agents.model.AgentRoleInfo
import com.jarvis.assistant.agents.model.AgentRuntimeMode
import com.jarvis.assistant.agents.model.AgentRuntimeStatus
import com.jarvis.assistant.agents.model.AgentUninstallInfo
import com.jarvis.assistant.tools.SecretRedactor
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Raised when the remote bridge explicitly reports OpenCode is disabled or outdated. */
class OpenCodeUnavailableException(
    message: String,
    val disabled: Boolean = false,
    val outdated: Boolean = false
) : Exception(message)

/** Raised on HTTP 401/403 so the backend can refresh rotated WorkSpace bridge credentials once. */
class OpenCodeAuthException(
    val httpCode: Int,
    message: String
) : IllegalStateException(message)

/** Parsed live SSE envelope from OpenCode v2 `/event`. */
data class OpenCodeSseEvent(
    val type: String,
    val sessionId: String?,
    val data: JsonObject
)

/** Active endpoint descriptor resolved from preferences + encrypted vault (never logged verbatim). */
data class OpenCodeEndpointConfig(
    val mode: AgentRuntimeMode,
    val baseUrl: String,
    val bearerOrAgToken: String? = null,
    val basicPassword: String? = null,
    val framedHeaderName: String? = null,
    val edgeHeaderName: String? = null,
    val edgeHeaderValue: String? = null
)

/**
 * Production HTTP + SSE client speaking the EXACT verified Workspace OpenCode v2 protocol.
 *
 * - In [AgentRuntimeMode.BRIDGE_HTTP]: routes `/api/opencode/...` and `/api/opencode/x/...`
 *   matching `workspace/agy_ide_bridge/pkg/opencode/manager.go`.
 * - In [AgentRuntimeMode.DIRECT_OPENCODE] & [AgentRuntimeMode.TERMUX_LOCAL]: routes straight
 *   to OpenCode's `/api/...` with Basic Auth (`opencode:<password>`).
 * - Uses OkHttp 4.12 + Gson (already in JARVIS). Redacts credentials in all error messages.
 */
class OpenCodeProtocolClient(
    private val configProvider: () -> OpenCodeEndpointConfig,
    private val redactor: SecretRedactor = SecretRedactor(),
    baseClient: OkHttpClient = defaultHttpClient()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(75, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    // OpenCode sends a heartbeat every 15s; 60s silence indicates a dead stream.
    private val streamClient: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun isBridgeMode(): Boolean = configProvider().mode == AgentRuntimeMode.BRIDGE_HTTP

    internal fun buildApiUrl(path: String): String {
        val cfg = configProvider()
        val base = cfg.baseUrl.trim().trimEnd('/')
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        return when (cfg.mode) {
            AgentRuntimeMode.BRIDGE_HTTP -> "$base/api/opencode/x$cleanPath"
            AgentRuntimeMode.DIRECT_OPENCODE, AgentRuntimeMode.TERMUX_LOCAL -> "$base/api$cleanPath"
        }
    }

    internal fun buildBridgeUrl(path: String): String {
        val cfg = configProvider()
        val base = cfg.baseUrl.trim().trimEnd('/')
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        return "$base/api/opencode$cleanPath"
    }

    private fun applyAuth(builder: Request.Builder, cfg: OpenCodeEndpointConfig): Request.Builder {
        when (cfg.mode) {
            AgentRuntimeMode.BRIDGE_HTTP -> {
                val framedHeader = cfg.framedHeaderName?.trim().orEmpty()
                if (framedHeader.isNotEmpty()) {
                    builder.header(framedHeader, "true")
                }
                val edgeName = cfg.edgeHeaderName?.trim().orEmpty()
                val edgeValue = cfg.edgeHeaderValue.orEmpty()
                if (edgeName.isNotEmpty() && edgeValue.isNotEmpty()) {
                    redactor.register(edgeValue)
                    builder.header(edgeName, edgeValue)
                }
                if (framedHeader.isEmpty()) {
                    val tok = cfg.bearerOrAgToken?.trim().orEmpty()
                    if (tok.isNotEmpty()) {
                        redactor.register(tok)
                        builder.header("X-AG-Token", tok)
                        builder.header("Authorization", "Bearer $tok")
                    }
                }
            }
            AgentRuntimeMode.DIRECT_OPENCODE, AgentRuntimeMode.TERMUX_LOCAL -> {
                val pw = cfg.basicPassword.orEmpty()
                if (pw.isNotEmpty()) {
                    redactor.register(pw)
                    builder.header("Authorization", Credentials.basic("opencode", pw))
                }
            }
        }
        return builder
    }

    private suspend fun execute(request: Request, cfg: OpenCodeEndpointConfig, timeoutMs: Long? = null): String =
        withContext(Dispatchers.IO) {
            val call = client.newCall(request)
            if (timeoutMs != null) call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
            call.execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val looksJson = text.trimStart().let { it.startsWith("{") || it.startsWith("[") }
                if (cfg.mode == AgentRuntimeMode.BRIDGE_HTTP && resp.code == 404 && !looksJson) {
                    throw OpenCodeUnavailableException(
                        "This bridge server does not expose OpenCode support (/api/opencode/*). Update and restart the bridge.",
                        outdated = true
                    )
                }
                if (resp.code == 503 && text.contains("\"disabled\":true")) {
                    throw OpenCodeUnavailableException(
                        "OpenCode is turned off on the server. Enable and restart it to continue.",
                        disabled = true
                    )
                }
                if (resp.code == 401 || resp.code == 403) {
                    throw OpenCodeAuthException(
                        resp.code,
                        "Authentication failed (HTTP ${resp.code}). Verify your token or server password."
                    )
                }
                if (!resp.isSuccessful) {
                    val parsedMsg = runCatching { JsonParser.parseString(text).asObjOrNull() }.getOrNull()
                        ?.let { it.str("error") ?: it.str("message") }
                        ?: text.trim().take(240)
                    val safeMsg = redactor.redact(parsedMsg.ifBlank { "HTTP ${resp.code}" })
                    throw IllegalStateException(safeMsg)
                }
                text
            }
        }

    // ---- Low-level OpenCode v2 /api/* calls ----

    suspend fun api(method: String, path: String, body: JsonElement? = null): Result<JsonElement> = runCatching {
        val cfg = configProvider()
        require(cfg.baseUrl.isNotBlank()) { "No server URL configured for ${cfg.mode.label}." }
        val rb = when {
            body != null -> body.toString().toRequestBody(jsonMedia)
            method == "POST" || method == "PUT" || method == "PATCH" -> "{}".toRequestBody(jsonMedia)
            else -> null
        }
        val req = applyAuth(Request.Builder().url(buildApiUrl(path)).method(method, rb), cfg).build()
        val text = execute(req, cfg)
        if (text.isBlank()) JsonNull.INSTANCE else JsonParser.parseString(text)
    }

    suspend fun get(path: String): Result<JsonElement> = api("GET", path)
    suspend fun post(path: String, body: JsonElement? = null): Result<JsonElement> = api("POST", path, body)
    suspend fun patch(path: String, body: JsonElement): Result<JsonElement> = api("PATCH", path, body)
    suspend fun delete(path: String): Result<JsonElement> = api("DELETE", path)

    // ---- Real Server-Sent Events stream ----

    fun events(
        onConnected: suspend () -> Unit,
        onDisconnected: (Throwable?) -> Unit
    ): Flow<OpenCodeSseEvent> = flow {
        var backoff = 1_000L
        while (currentCoroutineContext().isActive) {
            val cfg = configProvider()
            if (cfg.baseUrl.isBlank()) {
                onDisconnected(IllegalStateException("Server URL is not configured."))
                delay(5_000L)
                continue
            }
            var failure: Throwable? = null
            try {
                val req = applyAuth(
                    Request.Builder()
                        .url(buildApiUrl("/event"))
                        .header("Accept", "text/event-stream")
                        .get(),
                    cfg
                ).build()
                streamClient.newCall(req).execute().use { resp ->
                    if (resp.code == 503 && resp.peekBody(4096).string().contains("\"disabled\":true")) {
                        throw OpenCodeUnavailableException("OpenCode is turned off on the server.", disabled = true)
                    }
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Event stream HTTP ${resp.code}")
                    }
                    val source = resp.body?.source() ?: error("Empty event stream body")
                    backoff = 1_000L
                    onConnected()
                    val dataBuf = StringBuilder()
                    var currentEventName: String? = null
                    while (currentCoroutineContext().isActive) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.isEmpty() -> {
                                if (dataBuf.isNotEmpty()) {
                                    parseSsePayload(dataBuf.toString(), currentEventName)?.let { emit(it) }
                                    dataBuf.setLength(0)
                                }
                                currentEventName = null
                            }
                            line.startsWith("event:") -> {
                                currentEventName = line.removePrefix("event:").trim()
                            }
                            line.startsWith("data:") -> {
                                if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                dataBuf.append(line.removePrefix("data:").removePrefix(" "))
                            }
                            // Ignore ": heartbeat" comments and retry directives
                        }
                    }
                }
            } catch (e: OpenCodeUnavailableException) {
                onDisconnected(e)
                if (e.disabled || e.outdated) delay(30_000L) else delay(backoff)
                continue
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) break
                failure = IllegalStateException(redactor.redact(e.message ?: e.javaClass.simpleName), e)
            }
            onDisconnected(failure)
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(15_000L)
        }
    }.flowOn(Dispatchers.IO)

    // ---- Status / lifecycle ----

    suspend fun status(): Result<AgentRuntimeStatus> = runCatching {
        val cfg = configProvider()
        require(cfg.baseUrl.isNotBlank()) { "No server URL configured for ${cfg.mode.label}." }
        if (cfg.mode == AgentRuntimeMode.BRIDGE_HTTP) {
            val req = applyAuth(Request.Builder().url(buildBridgeUrl("/status")).get(), cfg).build()
            val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull()
                ?: error("Invalid status response")
            AgentRuntimeStatus(
                installed = o.bool("installed") == true,
                running = o.bool("running") == true,
                starting = o.bool("starting") == true,
                binaryPath = o.str("binary"),
                version = o.str("version"),
                serverUrl = cfg.baseUrl,
                uptimeSeconds = o.long("uptime_seconds"),
                error = o.str("error")?.let { redactor.redact(it) },
                logs = o.strList("logs").map { redactor.redact(it) }
            )
        } else {
            // Direct OpenCode v2 server probe via GET /api/info
            val req = applyAuth(Request.Builder().url(buildApiUrl("/info")).get(), cfg).build()
            val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull()
            AgentRuntimeStatus(
                installed = true,
                running = true,
                starting = false,
                version = o?.str("version") ?: o?.obj("data")?.str("version"),
                serverUrl = cfg.baseUrl
            )
        }
    }

    suspend fun restartServer(): Result<Unit> = runCatching {
        val cfg = configProvider()
        require(cfg.mode == AgentRuntimeMode.BRIDGE_HTTP) { "Server restart is managed directly in ${cfg.mode.label} mode." }
        val req = applyAuth(
            Request.Builder().url(buildBridgeUrl("/restart")).post("{}".toRequestBody(jsonMedia)),
            cfg
        ).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull()
        if (o?.bool("success") != true) error(o.str("error") ?: "OpenCode did not restart")
    }

    suspend fun startServer(): Result<Unit> = runCatching {
        val cfg = configProvider()
        require(cfg.mode == AgentRuntimeMode.BRIDGE_HTTP) { "Use Termux runtime controls to start a local server." }
        val req = applyAuth(
            Request.Builder().url(buildBridgeUrl("/start")).post("{}".toRequestBody(jsonMedia)),
            cfg
        ).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull()
        if (o?.bool("success") != true) error(o.str("error") ?: "OpenCode did not start")
    }

    // ---- Bridge CLI Install / Update / Uninstall ----

    suspend fun uninstallInfo(): Result<AgentUninstallInfo> = runCatching {
        val cfg = configProvider()
        require(cfg.mode == AgentRuntimeMode.BRIDGE_HTTP) { "Bridge uninstall info is only available in Workspace Bridge mode." }
        val req = applyAuth(Request.Builder().url(buildBridgeUrl("/cli/uninstall-info")).get(), cfg).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull() ?: error("Invalid uninstall-info JSON")
        AgentUninstallInfo(
            success = o.bool("success") == true,
            installed = o.bool("installed") == true,
            canUninstall = o.bool("can_uninstall") == true,
            method = o.str("method").orEmpty(),
            binaryBytes = o.long("binary_bytes") ?: 0L,
            dataBytes = o.long("data_bytes") ?: 0L,
            binaryPaths = o.strList("binary_paths"),
            dataPaths = o.strList("data_paths"),
            reason = o.str("reason").orEmpty()
        )
    }

    suspend fun startCliJob(action: String, deleteData: Boolean = false): Result<AgentCliJobSnapshot> = runCatching {
        val cfg = configProvider()
        require(cfg.mode == AgentRuntimeMode.BRIDGE_HTTP) { "CLI jobs require Workspace Bridge mode." }
        val body = if (action == "uninstall") {
            JsonObject().apply { addProperty("delete_data", deleteData) }.toString()
        } else "{}"
        val req = applyAuth(
            Request.Builder().url(buildBridgeUrl("/cli/$action")).post(body.toRequestBody(jsonMedia)),
            cfg
        ).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull() ?: error("Invalid job response")
        if (o.bool("success") != true) error(o.str("error") ?: "Could not start $action")
        parseCliJob(o.obj("job")) ?: AgentCliJobSnapshot(kind = action, running = true)
    }

    suspend fun cliJob(): Result<AgentCliJobSnapshot?> = runCatching {
        val cfg = configProvider()
        val req = applyAuth(Request.Builder().url(buildBridgeUrl("/cli/job")).get(), cfg).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull()
        parseCliJob(o?.obj("job"))
    }

    // ---- Dynamic Providers, Models & Capabilities ----

    suspend fun listProviders(): Result<List<AgentProviderInfo>> = runCatching {
        val connectedIds = get("/integration").getOrNull().asObjOrNull()?.arr("data")
            ?.mapNotNull { it.asObjOrNull() }
            ?.filter { (it.arr("connections")?.size() ?: 0) > 0 }
            ?.mapNotNull { it.str("id") }
            ?.toSet()
            .orEmpty()
        val data = get("/provider").getOrThrow().asObjOrNull()?.arr("data") ?: return@runCatching emptyList()
        data.mapNotNull { el ->
            val o = el.asObjOrNull() ?: return@mapNotNull null
            val pid = o.str("id") ?: return@mapNotNull null
            AgentProviderInfo(
                id = pid,
                name = o.str("name")?.ifBlank { pid } ?: pid,
                connected = pid in connectedIds
            )
        }
    }

    suspend fun defaultModelId(): Result<String?> = runCatching {
        val o = get("/model/default").getOrThrow().asObjOrNull()?.obj("data") ?: return@runCatching null
        val p = o.str("providerID") ?: return@runCatching null
        val m = o.str("id") ?: return@runCatching null
        "$p/$m"
    }

    suspend fun listModels(providerNames: Map<String, String>, defaultId: String?): Result<List<AgentModelInfo>> =
        runCatching {
            val arr = get("/model").getOrThrow().asObjOrNull()?.arr("data") ?: return@runCatching emptyList()
            parseModelCatalog(arr, providerNames, defaultId)
        }

    suspend fun listAgents(): Result<List<AgentRoleInfo>> = runCatching {
        val arr = get("/agent").getOrThrow().asObjOrNull()?.arr("data") ?: return@runCatching emptyList()
        arr.mapNotNull { el ->
            val o = el.asObjOrNull() ?: return@mapNotNull null
            val aid = o.str("id") ?: o.str("name") ?: return@mapNotNull null
            if (o.bool("hidden") == true) return@mapNotNull null
            AgentRoleInfo(
                id = aid,
                name = o.str("name")?.ifBlank { aid } ?: aid,
                description = o.str("description").orEmpty()
            )
        }
    }

    // ---- Custom Providers (bridge-managed endpoints + direct /models probe) ----

    suspend fun customProviders(): Result<List<AgentCustomProvider>> = runCatching {
        val cfg = configProvider()
        require(cfg.mode == AgentRuntimeMode.BRIDGE_HTTP) { "Custom provider sync requires Workspace Bridge mode." }
        val req = applyAuth(Request.Builder().url(buildBridgeUrl("/custom-providers")).get(), cfg).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull() ?: error("Invalid custom providers answer")
        if (o.bool("success") != true) error(o.str("error") ?: "Could not load custom providers")
        o.arr("providers")?.mapNotNull { parseCustomProvider(it.asObjOrNull()) }.orEmpty()
    }

    suspend fun saveCustomProvider(provider: AgentCustomProvider): Result<AgentCustomProvider> = runCatching {
        val cfg = configProvider()
        require(cfg.mode == AgentRuntimeMode.BRIDGE_HTTP) { "Saving custom providers on the bridge requires Workspace Bridge mode." }
        val json = serializeCustomProvider(provider).toString().toRequestBody(jsonMedia)
        val req = applyAuth(
            if (provider.id.isBlank()) Request.Builder().url(buildBridgeUrl("/custom-providers")).post(json)
            else Request.Builder().url(buildBridgeUrl("/custom-providers/${encode(provider.id)}")).put(json),
            cfg
        ).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull() ?: error("Invalid save response")
        if (o.bool("success") != true) error(o.str("error") ?: "Could not save custom provider")
        parseCustomProvider(o.obj("provider")) ?: provider.copy(apiKey = null)
    }

    suspend fun deleteCustomProvider(id: String): Result<Unit> = runCatching {
        val cfg = configProvider()
        val req = applyAuth(
            Request.Builder().url(buildBridgeUrl("/custom-providers/${encode(id)}")).delete(),
            cfg
        ).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull()
        if (o?.bool("success") != true) error(o.str("error") ?: "Could not delete custom provider")
    }

    suspend fun fetchCustomProviderModels(
        kind: String,
        baseUrl: String,
        apiKey: String,
        savedId: String = ""
    ): Result<List<AgentCustomModel>> = runCatching {
        val cfg = configProvider()
        if (cfg.mode == AgentRuntimeMode.BRIDGE_HTTP && cfg.baseUrl.isNotBlank()) {
            val body = JsonObject().apply {
                addProperty("kind", kind)
                addProperty("base_url", baseUrl)
                addProperty("api_key", apiKey)
                addProperty("id", savedId)
            }
            val req = applyAuth(
                Request.Builder().url(buildBridgeUrl("/custom-providers/fetch-models"))
                    .post(body.toString().toRequestBody(jsonMedia)),
                cfg
            ).build()
            val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull() ?: error("Invalid fetch-models answer")
            if (o.bool("success") != true) error(o.str("error") ?: "Could not fetch models from endpoint")
            o.arr("models")?.mapNotNull { parseCustomModel(it.asObjOrNull()) }.orEmpty()
        } else {
            // Direct endpoint GET {baseUrl}/models probe with honest capability parsing (mirrors capabilities.go)
            fetchModelsDirectly(kind, baseUrl, apiKey)
        }
    }

    private suspend fun fetchModelsDirectly(kind: String, rawBaseUrl: String, apiKey: String): List<AgentCustomModel> =
        withContext(Dispatchers.IO) {
            val base = rawBaseUrl.trim().trimEnd('/')
            require(base.startsWith("https://") || base.startsWith("http://127.0.0.1") || base.startsWith("http://localhost")) {
                "Remote provider URLs must use https:// (loopback 127.0.0.1/localhost allowed for local servers)."
            }
            val cleanKey = apiKey.trim()
            if (cleanKey.isNotEmpty()) redactor.register(cleanKey)
            val url = if (base.endsWith("/models")) base else "$base/models"
            val rb = Request.Builder().url(url).get()
            if (cleanKey.isNotEmpty()) {
                if (kind == "anthropic") {
                    rb.header("x-api-key", cleanKey)
                    rb.header("anthropic-version", "2023-06-01")
                } else {
                    rb.header("Authorization", "Bearer $cleanKey")
                }
            }
            client.newCall(rb.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error(redactor.redact("Endpoint HTTP ${resp.code}: ${text.take(200)}"))
                }
                val root = JsonParser.parseString(text).asObjOrNull() ?: error("Endpoint returned invalid JSON")
                val arr = root.arr("data") ?: root.arr("models") ?: JsonArray()
                arr.mapNotNull { el ->
                    val o = el.asObjOrNull() ?: return@mapNotNull null
                    val id = o.str("id") ?: return@mapNotNull null
                    val inputMods = o.obj("architecture")?.strList("input_modalities").orEmpty()
                    val caps = o.obj("capabilities")
                    val supportedParams = o.strList("supported_parameters")
                    val images = inputMods.any { it.startsWith("image") } ||
                        caps?.bool("vision") == true ||
                        o.bool("supports_image_input") == true
                    val reasoning = caps?.bool("reasoning") == true ||
                        supportedParams.contains("reasoning") ||
                        supportedParams.contains("include_reasoning")
                    val tools = if (supportedParams.isNotEmpty()) {
                        supportedParams.contains("tools")
                    } else caps?.bool("tools") ?: true
                    val ctx = o.long("context_length") ?: o.long("max_model_len") ?: o.obj("limit")?.long("context") ?: 0L
                    val maxOut = o.long("max_output_tokens") ?: o.obj("top_provider")?.long("max_completion_tokens") ?: 0L
                    AgentCustomModel(
                        id = id,
                        name = o.str("name") ?: o.str("display_name") ?: id,
                        contextLength = ctx,
                        maxOutputTokens = maxOut,
                        reasoning = reasoning,
                        noTools = !tools,
                        images = images,
                        detected = if (images || reasoning || ctx > 0L) "endpoint" else null
                    )
                }
            }
        }

    // ---- MCP servers ----

    suspend fun mcpList(): Result<List<AgentMcpServer>> = runCatching {
        val cfg = configProvider()
        require(cfg.mode == AgentRuntimeMode.BRIDGE_HTTP) { "MCP management via API requires Workspace Bridge mode." }
        val req = applyAuth(Request.Builder().url(buildBridgeUrl("/mcp")).get(), cfg).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull() ?: error("Invalid MCP response")
        if (o.bool("success") == false) error(o.str("error") ?: "Could not load MCP servers")
        val saved = o.obj("servers") ?: JsonObject()
        val off = o.strList("off").toSet()
        val liveByName = o.obj("status")?.arr("data")
            ?.mapNotNull { it.asObjOrNull() }
            ?.associateBy { it.str("name").orEmpty() }
            .orEmpty()
        (saved.keySet() + liveByName.keys + off).filter { it.isNotBlank() }.distinct().sorted().map { name ->
            val conf = saved.obj(name)
            val st = liveByName[name]?.obj("status")
            AgentMcpServer(
                name = name,
                saved = saved.has(name),
                type = conf?.str("type") ?: "remote",
                status = if (name in off) "disabled" else st?.str("status"),
                error = st?.str("error"),
                urlOrCommand = conf?.str("url") ?: conf?.strList("command")?.joinToString(" ")
            )
        }
    }

    suspend fun setMcpEnabled(name: String, enabled: Boolean): Result<Unit> = runCatching {
        val cfg = configProvider()
        val body = JsonObject().apply { addProperty("enabled", enabled) }
        val req = applyAuth(
            Request.Builder().url(buildBridgeUrl("/mcp/${encode(name)}"))
                .patch(body.toString().toRequestBody(jsonMedia)),
            cfg
        ).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull()
        if (o?.bool("success") != true) error(o.str("error") ?: "Could not update MCP server")
    }

    suspend fun addRemoteMcp(name: String, url: String, headers: Map<String, String>): Result<Unit> = runCatching {
        val cfg = configProvider()
        val body = JsonObject().apply {
            addProperty("type", "remote")
            addProperty("url", url)
            if (headers.isNotEmpty()) {
                add("headers", JsonObject().apply { headers.forEach { (k, v) -> addProperty(k, v) } })
            }
        }
        val req = applyAuth(
            Request.Builder().url(buildBridgeUrl("/mcp/${encode(name)}"))
                .put(body.toString().toRequestBody(jsonMedia)),
            cfg
        ).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull()
        if (o?.bool("success") != true) error(o.str("error") ?: "Could not add MCP server")
    }

    suspend fun removeMcp(name: String): Result<Unit> = runCatching {
        val cfg = configProvider()
        val req = applyAuth(Request.Builder().url(buildBridgeUrl("/mcp/${encode(name)}")).delete(), cfg).build()
        val o = JsonParser.parseString(execute(req, cfg)).asObjOrNull()
        if (o?.bool("success") != true) error(o.str("error") ?: "Could not remove MCP server")
    }

    // ---- Session & Prompt APIs ----

    suspend fun listSessions(limit: Int = 200): Result<List<JsonObject>> = runCatching {
        get("/session?limit=$limit&parentID=null").getOrThrow().asObjOrNull()?.arr("data")
            ?.mapNotNull { it.asObjOrNull() }.orEmpty()
    }

    suspend fun activeSessionIds(): Result<Set<String>> = runCatching {
        get("/session/active").getOrThrow().asObjOrNull()?.obj("data")?.keySet().orEmpty()
    }

    suspend fun createSession(
        sessionId: String,
        directory: String?,
        modelId: String?,
        variant: String?,
        agentRole: String?,
        permissionMode: String
    ): Result<JsonObject?> = runCatching {
        val body = JsonObject().apply {
            addProperty("id", sessionId)
            directory?.trim()?.takeIf { it.isNotEmpty() }?.let { dir ->
                add("location", JsonObject().apply { addProperty("directory", dir) })
            }
            modelRefJson(modelId, variant)?.let { add("model", it) }
            if (!agentRole.isNullOrBlank() && agentRole != "build") addProperty("agent", agentRole)
            permissionRulesJson(permissionMode, agentRole ?: "build")?.let { add("permissions", it) }
        }
        post("/session", body).getOrThrow().asObjOrNull()
    }

    suspend fun listMessages(sessionId: String, limit: Int = 100, cursor: String? = null): Result<List<JsonObject>> =
        runCatching {
            val q = buildString {
                append("/session/").append(encode(sessionId)).append("/message?limit=").append(limit).append("&order=desc")
                if (!cursor.isNullOrBlank()) append("&cursor=").append(encode(cursor))
            }
            get(q).getOrThrow().asObjOrNull()?.arr("data")?.mapNotNull { it.asObjOrNull() }.orEmpty()
        }

    suspend fun listPermissions(sessionId: String): Result<List<JsonObject>> = runCatching {
        get("/session/${encode(sessionId)}/permission").getOrThrow().asObjOrNull()?.arr("data")
            ?.mapNotNull { it.asObjOrNull() }.orEmpty()
    }

    suspend fun sendPrompt(sessionId: String, messageId: String, text: String): Result<Unit> = runCatching {
        val body = JsonObject().apply {
            addProperty("id", messageId)
            addProperty("text", text)
        }
        post("/session/${encode(sessionId)}/prompt", body).getOrThrow()
    }

    suspend fun interrupt(sessionId: String): Result<Unit> =
        post("/session/${encode(sessionId)}/interrupt").map { }

    suspend fun setSessionModel(sessionId: String, modelId: String, variant: String?): Result<Unit> = runCatching {
        val ref = modelRefJson(modelId, variant)
            ?: throw IllegalArgumentException("Invalid OpenCode model id: $modelId")
        val body = JsonObject().apply { add("model", ref) }
        post("/session/${encode(sessionId)}/model", body).getOrThrow()
    }

    suspend fun setSessionAgent(sessionId: String, roleId: String): Result<Unit> = runCatching {
        post("/session/${encode(sessionId)}/agent", JsonObject().apply { addProperty("agent", roleId) }).getOrThrow()
    }

    suspend fun setSessionPermissionMode(
        sessionId: String,
        mode: String,
        agentRole: String = "build"
    ): Result<Unit> = runCatching {
        val rules = permissionRulesJson(mode, agentRole) ?: JsonArray()
        patch("/session/${encode(sessionId)}", JsonObject().apply { add("permissions", rules) }).getOrThrow()
    }

    suspend fun renameSession(sessionId: String, title: String): Result<Unit> =
        patch("/session/${encode(sessionId)}", JsonObject().apply { addProperty("title", title.trim()) }).map { }

    suspend fun deleteSession(sessionId: String): Result<Unit> =
        delete("/session/${encode(sessionId)}").map { }

    suspend fun forkSession(sessionId: String): Result<JsonObject?> =
        post("/session/${encode(sessionId)}/fork", JsonObject()).map { it.asObjOrNull() }

    /** Replies to a pending permission request using OpenCode v2's `decision` contract ("once", "always", or "reject"). */
    suspend fun replyPermission(
        sessionId: String,
        requestId: String,
        decision: String,
        message: String? = null
    ): Result<Unit> =
        post(
            "/session/${encode(sessionId)}/permission/${encode(requestId)}/reply",
            JsonObject().apply {
                addProperty("decision", decision)
                if (!message.isNullOrBlank()) addProperty("message", message)
            }
        ).map { }

    companion object {
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()

        fun encode(raw: String): String = URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

        fun modelRefJson(modelId: String?, variant: String?): JsonObject? {
            if (modelId.isNullOrBlank() || !modelId.contains('/')) return null
            val provider = modelId.substringBefore('/')
            val model = modelId.substringAfter('/')
            if (provider.isBlank() || model.isBlank()) return null
            return JsonObject().apply {
                addProperty("providerID", provider)
                addProperty("id", model)
                if (!variant.isNullOrBlank()) addProperty("variant", variant)
            }
        }

        /** OpenCode v2 session permission rules (`action`, `resource`, `effect`), matching Workspace OpenCodeChatBackend.rules(). */
        fun permissionRulesJson(mode: String, agentRole: String = "build"): JsonArray? {
            fun rule(action: String, effect: String, resource: String = "*") = JsonObject().apply {
                addProperty("action", action)
                addProperty("resource", resource)
                addProperty("effect", effect)
            }
            val plan = agentRole == "plan"
            return when (mode) {
                OpenCodePreferences.MODE_AUTO -> JsonArray().apply {
                    add(rule("*", "allow"))
                    if (plan) add(rule("edit", "deny"))
                }
                OpenCodePreferences.MODE_ASK -> JsonArray().apply {
                    add(rule("shell", "ask"))
                    if (!plan) add(rule("edit", "ask"))
                    add(rule("webfetch", "ask"))
                    add(rule("websearch", "ask"))
                    add(rule("external_directory", "ask"))
                }
                else -> null
            }
        }

        /** Parses OpenCode v2 `/model` response array with honest capability flags. */
        fun parseModelCatalog(
            arr: JsonArray,
            providerNames: Map<String, String>,
            defaultId: String?
        ): List<AgentModelInfo> = arr.mapNotNull { el ->
            val m = el.asObjOrNull() ?: return@mapNotNull null
            val type = m.str("type") ?: "chat"
            if (type != "chat" || m.bool("enabled") == false || m.str("status") == "deprecated") {
                return@mapNotNull null
            }
            val providerId = m.str("providerID") ?: return@mapNotNull null
            val rawId = m.str("id") ?: return@mapNotNull null
            val fullId = "$providerId/$rawId"
            val caps = m.obj("capabilities")
            val compat = m.obj("compatibility")
            val variants = m.arr("variants")?.mapNotNull { it.asObjOrNull()?.str("id") }.orEmpty()
            val costFirst = m.arr("cost")?.firstOrNull().asObjOrNull()
            val isFree = costFirst != null &&
                (costFirst.dbl("input") ?: 1.0) == 0.0 &&
                (costFirst.dbl("output") ?: 1.0) == 0.0
            val supportsImages = caps?.strList("input")?.any { it.startsWith("image") } == true
            val supportsReasoning = caps?.bool("reasoning") == true ||
                compat?.str("reasoningField") != null ||
                variants.isNotEmpty()
            val supportsTools = caps?.bool("toolcall") ?: caps?.bool("tools") ?: true
            val limit = m.obj("limit")
            AgentModelInfo(
                id = fullId,
                providerId = providerId,
                providerName = providerNames[providerId] ?: providerId,
                rawModelId = rawId,
                displayName = m.str("name")?.ifBlank { rawId } ?: rawId,
                contextWindow = limit?.long("context") ?: 0L,
                maxOutputTokens = limit?.long("output") ?: 0L,
                supportsTools = supportsTools,
                supportsImages = supportsImages,
                supportsReasoning = supportsReasoning,
                variants = variants,
                isDefault = fullId == defaultId,
                isFree = isFree
            )
        }.sortedWith(compareBy({ !it.isDefault }, { it.providerName.lowercase() }, { it.displayName.lowercase() }))

        internal fun parseSsePayload(rawJson: String, eventHeader: String?): OpenCodeSseEvent? {
            val root = runCatching { JsonParser.parseString(rawJson).asObjOrNull() }.getOrNull() ?: return null
            val type = root.str("type") ?: eventHeader ?: return null
            val payload = root.obj("properties") ?: root.obj("data") ?: root
            val sid = payload.str("sessionID") ?: payload.str("sessionId") ?: root.str("sessionID")
            return OpenCodeSseEvent(type = type, sessionId = sid, data = payload)
        }

        private fun parseCliJob(o: JsonObject?): AgentCliJobSnapshot? {
            o ?: return null
            return AgentCliJobSnapshot(
                kind = o.str("kind").orEmpty(),
                running = o.bool("running") == true,
                exitCode = o.long("exit_code")?.toInt(),
                log = o.str("log").orEmpty()
            )
        }

        private fun parseCustomModel(o: JsonObject?): AgentCustomModel? {
            o ?: return null
            val id = o.str("id") ?: return null
            return AgentCustomModel(
                id = id,
                name = o.str("name"),
                contextLength = o.long("context_length") ?: 0L,
                maxOutputTokens = o.long("max_output_tokens") ?: 0L,
                reasoning = o.bool("reasoning") == true,
                efforts = o.strList("efforts"),
                noTools = o.bool("no_tools") == true,
                images = o.bool("images") == true,
                detected = o.str("detected")
            )
        }

        private fun parseCustomProvider(o: JsonObject?): AgentCustomProvider? {
            o ?: return null
            return AgentCustomProvider(
                id = o.str("id").orEmpty(),
                name = o.str("name").orEmpty(),
                kind = o.str("kind") ?: "openai",
                baseUrl = o.str("base_url").orEmpty(),
                apiKey = null,
                hasApiKey = o.bool("has_api_key") == true,
                apiKeyHint = o.str("api_key_hint"),
                timeoutSec = o.long("timeout_sec")?.toInt() ?: 0,
                models = o.arr("models")?.mapNotNull { parseCustomModel(it.asObjOrNull()) }.orEmpty()
            )
        }

        private fun serializeCustomProvider(p: AgentCustomProvider): JsonObject = JsonObject().apply {
            addProperty("id", p.id)
            addProperty("name", p.name)
            addProperty("kind", p.kind)
            addProperty("base_url", p.baseUrl)
            if (p.apiKey != null) addProperty("api_key", p.apiKey)
            if (p.timeoutSec > 0) addProperty("timeout_sec", p.timeoutSec)
            add("models", JsonArray().apply {
                for (m in p.models) {
                    add(JsonObject().apply {
                        addProperty("id", m.id)
                        if (!m.name.isNullOrBlank()) addProperty("name", m.name)
                        if (m.contextLength > 0L) addProperty("context_length", m.contextLength)
                        if (m.maxOutputTokens > 0L) addProperty("max_output_tokens", m.maxOutputTokens)
                        addProperty("reasoning", m.reasoning)
                        addProperty("no_tools", m.noTools)
                        addProperty("images", m.images)
                        if (m.efforts.isNotEmpty()) {
                            add("efforts", JsonArray().apply { m.efforts.forEach { add(it) } })
                        }
                    })
                }
            })
        }
    }
}
