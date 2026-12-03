package com.jarvis.assistant.dsh

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.provider.ApiKeySecret
import com.jarvis.assistant.provider.AuthMethod
import com.jarvis.assistant.provider.Capability
import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.provider.ProviderAuth
import com.jarvis.assistant.provider.ProviderError
import com.jarvis.assistant.provider.ProviderErrorKind
import com.jarvis.assistant.provider.ProviderException
import com.jarvis.assistant.provider.ProviderProtocol
import com.jarvis.assistant.provider.ResolvedProvider
import com.jarvis.assistant.provider.Support
import com.jarvis.assistant.provider.TokenUsage
import com.jarvis.assistant.tools.SecretRedactor
import java.net.URI
import java.util.Locale

/** Default execution timeout (600 seconds / 10 minutes) enforced for DSH runs. */
const val DSH_EXECUTION_TIMEOUT_MS = 600_000L

/** Provider key written under `llm-pi-ai.config.providers` in `$DSH_HOME/profiles/headless/cordis.patch.yml`. */
const val DSH_JARVIS_PROVIDER_KEY = "jarvis-active"

/** Environment variable name stored inside `$DSH_HOME/.env` for the active provider key. */
const val DSH_JARVIS_API_KEY_ENV = "JARVIS_PROVIDER_API_KEY"

/** Validates and normalizes Jarvis endpoint URLs into the exact `baseURL` expected by `dsh-llm-pi-ai`. */
object DshUrlMapper {
    private val VERSION_SEGMENT = Regex("^v\\d+(alpha|beta)?\\d*$", RegexOption.IGNORE_CASE)
    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1", "[::1]")
    private val OPENAI_V1_HOSTS = setOf("api.deepseek.com", "api.openai.com", "api.groq.com")
    private val TRAILING_ENDPOINTS = listOf(
        "/chat/completions",
        "/completions",
        "/models",
        "/audio/transcriptions",
        "/audio/speech"
    )

    sealed class UrlResolution {
        data class Ok(val baseUrl: String, val isOpenAiOfficialHost: Boolean) : UrlResolution()
        data class Bad(val reason: String) : UrlResolution()
    }

    /**
     * Validates [rawUrl] and converts it to DSH `llm-pi-ai` `baseURL` form for [protocol].
     * Remote endpoints require `https://`; `http://` is permitted only for local loopback hosts.
     */
    fun resolve(rawUrl: String, protocol: ProviderProtocol): UrlResolution {
        val text = rawUrl.trim()
        if (text.isEmpty()) return UrlResolution.Bad("No endpoint URL is configured for this provider.")
        if (text.any { it.isWhitespace() }) return UrlResolution.Bad("The provider endpoint URL cannot contain spaces.")

        val uri = try {
            URI(text)
        } catch (_: Exception) {
            return UrlResolution.Bad("The provider endpoint URL is not a valid URL.")
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT)
            ?: return UrlResolution.Bad("The provider endpoint URL must start with https://.")
        val host = uri.host?.lowercase(Locale.ROOT)
            ?: return UrlResolution.Bad("The provider endpoint URL has no host name.")
        val isLoopback = host in LOOPBACK_HOSTS
        val validScheme = scheme == "https" || (scheme == "http" && isLoopback)
        if (!validScheme) {
            return UrlResolution.Bad("Unsupported or insecure URL scheme \"$scheme\". Use https:// for remote endpoints.")
        }
        if (uri.userInfo != null) {
            return UrlResolution.Bad("Remove embedded credentials from the endpoint URL; use the API key field instead.")
        }
        if (uri.rawQuery != null || uri.rawFragment != null) {
            return UrlResolution.Bad("Remove query parameters or fragments from the provider base URL.")
        }

        var path = uri.rawPath.orEmpty().trimEnd('/')
        var changed = true
        while (changed) {
            changed = false
            for (suffix in TRAILING_ENDPOINTS) {
                if (path.endsWith(suffix, ignoreCase = true)) {
                    path = path.substring(0, path.length - suffix.length).trimEnd('/')
                    changed = true
                }
            }
        }

        val port = if (uri.port > 0) ":${uri.port}" else ""
        val hostPart = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host

        when (protocol) {
            ProviderProtocol.OPENAI_COMPATIBLE -> {
                if (path.isEmpty() && hostPart in OPENAI_V1_HOSTS) path = "/v1"
            }
            ProviderProtocol.GEMINI -> {
                val segments = path.split('/').filter { it.isNotEmpty() }
                val hasVersion = segments.lastOrNull()?.let { VERSION_SEGMENT.matches(it) } == true
                if (!hasVersion) path = "$path/v1beta"
            }
        }
        return UrlResolution.Ok("$scheme://$hostPart$port$path", isOpenAiOfficialHost = hostPart == "api.openai.com")
    }
}

/** Synchronizable non-secret DSH provider settings derived from a [ResolvedProvider]. */
data class DshProviderSpec(
    val providerKey: String = DSH_JARVIS_PROVIDER_KEY,
    val displayName: String,
    val piAiApi: String,
    val baseUrl: String,
    val modelName: String,
    val apiKeyEnv: String?,
    val authMethod: AuthMethod,
    val authHeaderName: String,
    val supportsImages: Boolean,
    val supportsDeveloperRole: Boolean?,
    val maxTokensField: String?,
    val extraHeaders: Map<String, String>
) {
    companion object {
        /** Builds a validated [DshProviderSpec] or throws [ProviderException] when configuration is invalid. */
        fun fromResolved(provider: ResolvedProvider): Pair<DshProviderSpec, ApiKeySecret?> {
            val modelId = provider.modelId.trim()
            if (modelId.isEmpty()) {
                throw ProviderException(
                    ProviderError(ProviderErrorKind.INVALID_CONFIG, "No model is selected for ${provider.name}.")
                )
            }
            val urlRes = when (val r = DshUrlMapper.resolve(provider.baseUrl, provider.protocol)) {
                is DshUrlMapper.UrlResolution.Ok -> r
                is DshUrlMapper.UrlResolution.Bad -> throw ProviderException(
                    ProviderError(ProviderErrorKind.INVALID_ENDPOINT, r.reason)
                )
            }
            if (provider.auth.method == AuthMethod.QUERY_PARAM) {
                throw ProviderException(
                    ProviderError(
                        ProviderErrorKind.INVALID_CONFIG,
                        "Query-parameter authentication cannot be synced safely into DSH; select Header authentication for ${provider.name}."
                    )
                )
            }
            ProviderAuth.validateSettings(provider.auth.method, provider.auth.name)?.let { reason ->
                throw ProviderException(ProviderError(ProviderErrorKind.INVALID_CONFIG, reason))
            }

            val secret = provider.auth.secret?.takeIf { !it.isBlank }
            if (provider.auth.method != AuthMethod.NONE && secret == null) {
                throw ProviderException(
                    ProviderError(ProviderErrorKind.INVALID_CONFIG, "No API key is saved for ${provider.name}.")
                )
            }

            val piAiApi = when (provider.protocol) {
                ProviderProtocol.OPENAI_COMPATIBLE -> "openai-completions"
                ProviderProtocol.GEMINI -> "google-generative-ai"
            }

            val headerName = when (provider.auth.method) {
                AuthMethod.X_API_KEY -> "x-api-key"
                AuthMethod.CUSTOM_HEADER -> provider.auth.name.trim()
                else -> ""
            }

            val isOpenAi = provider.protocol == ProviderProtocol.OPENAI_COMPATIBLE
            val compatDevRole = if (isOpenAi && !urlRes.isOpenAiOfficialHost) false else null
            val compatMaxTokens = if (isOpenAi && !urlRes.isOpenAiOfficialHost) "max_tokens" else null

            val spec = DshProviderSpec(
                providerKey = DSH_JARVIS_PROVIDER_KEY,
                displayName = provider.name.ifBlank { "Jarvis Active Provider" },
                piAiApi = piAiApi,
                baseUrl = urlRes.baseUrl,
                modelName = modelId,
                apiKeyEnv = if (provider.auth.method == AuthMethod.NONE) null else DSH_JARVIS_API_KEY_ENV,
                authMethod = provider.auth.method,
                authHeaderName = headerName,
                supportsImages = provider.model.support(Capability.IMAGE_INPUT) == Support.YES,
                supportsDeveloperRole = compatDevRole,
                maxTokensField = compatMaxTokens,
                extraHeaders = provider.extraHeaders
            )
            return spec to secret
        }
    }
}

/** Work-mode execution flags translated from Jarvis [ChatWorkMode] into DSH headless flags. */
data class DshRuntimePolicy(
    val permissionMode: String,
    val approvalPolicy: String,
    val disableTools: Boolean
) {
    companion object {
        fun forWorkMode(mode: ChatWorkMode): DshRuntimePolicy = when (mode) {
            ChatWorkMode.ASK, ChatWorkMode.CODE -> DshRuntimePolicy(
                permissionMode = "read-only",
                approvalPolicy = "never",
                disableTools = true
            )
            ChatWorkMode.DEBUG, ChatWorkMode.DEVELOP -> DshRuntimePolicy(
                permissionMode = "danger-full-access",
                approvalPolicy = "never",
                disableTools = false
            )
        }
    }
}

/** Complete execution request passed into a [DshRunner]. Secrets live ONLY in [apiKey] and are never logged. */
data class DshExecutionRequest(
    val provider: DshProviderSpec,
    val apiKey: ApiKeySecret?,
    val policy: DshRuntimePolicy,
    val systemPrompt: String,
    val taskPrompt: String,
    val workdir: String? = null,
    val timeoutMs: Long = DSH_EXECUTION_TIMEOUT_MS,
    val redactor: SecretRedactor? = null
) {
    override fun toString(): String =
        "DshExecutionRequest(provider=${provider.providerKey}, model=${provider.modelName}, disableTools=${policy.disableTools}, timeoutMs=$timeoutMs)"
}

/** Events decoded in real time from `dsh --profile headless --json`. */
sealed class DshEvent {
    data class SessionStarted(val sessionId: String, val cwd: String) : DshEvent()
    data class StepStatus(val phase: String, val turn: Int, val step: Int, val usage: TokenUsage? = null, val reasonKind: String? = null, val reasonErrorMessage: String? = null, val reasonErrorCode: String? = null) : DshEvent()
    data class ThinkingDelta(val text: String) : DshEvent()
    data class TextDelta(val text: String) : DshEvent()
    data class ToolCallStarted(val callId: String, val toolName: String, val target: String, val rawInputSummary: String) : DshEvent()
    data class ToolCallResult(val callId: String, val status: String, val result: String, val errorMessage: String?) : DshEvent()
    data class FinalResult(val sessionId: String, val reasonKind: String?, val errorCode: String?, val errorMessage: String?, val text: String) : DshEvent()
    data class StreamError(val message: String, val code: String? = null) : DshEvent()
}

/** Decodes newline-delimited JSON output lines emitted by `dsh --profile headless --json`. */
object DshNdjsonParser {
    fun parseLine(line: String): DshEvent? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("{")) return null
        val obj = try {
            val el = JsonParser.parseString(trimmed)
            if (!el.isJsonObject) return null
            el.asJsonObject
        } catch (_: Exception) {
            return null
        }
        return when (obj.str("type")) {
            "session" -> DshEvent.SessionStarted(obj.str("sessionId"), obj.str("cwd"))
            "status" -> parseStatus(obj)
            "thinking" -> DshEvent.ThinkingDelta(obj.str("text"))
            "text" -> DshEvent.TextDelta(obj.str("text"))
            "tool_call" -> parseToolCall(obj)
            "tool_result" -> parseToolResult(obj)
            "final" -> parseFinal(obj)
            "error" -> DshEvent.StreamError(obj.str("message"), obj.strOrNull("code"))
            else -> null
        }
    }

    private fun parseStatus(obj: JsonObject): DshEvent.StepStatus {
        val reason = obj.objOrNull("reason")
        val errObj = reason?.objOrNull("error")
        val usageObj = obj.objOrNull("usage")
        val usage = usageObj?.let { u ->
            val inp = u.longOrNull("inputTokens") ?: 0L
            val out = u.longOrNull("outputTokens") ?: 0L
            val tot = u.longOrNull("totalTokens") ?: (inp + out)
            if (tot > 0L || inp > 0L || out > 0L) TokenUsage(inp, out, tot) else null
        }
        return DshEvent.StepStatus(
            phase = obj.str("phase"),
            turn = obj.intOrDefault("turn", 0),
            step = obj.intOrDefault("step", 0),
            usage = usage,
            reasonKind = reason?.strOrNull("kind"),
            reasonErrorMessage = errObj?.strOrNull("message"),
            reasonErrorCode = errObj?.strOrNull("code")
        )
    }

    private fun parseToolCall(obj: JsonObject): DshEvent.ToolCallStarted {
        val tool = obj.str("tool").ifBlank { "tool" }
        val inputEl = obj.get("input")
        val target = extractTarget(inputEl)
        val summary = formatInputSummary(inputEl)
        return DshEvent.ToolCallStarted(obj.str("callId"), tool, target, summary)
    }

    private fun parseToolResult(obj: JsonObject): DshEvent.ToolCallResult {
        val errObj = obj.objOrNull("error")
        val errMsg = errObj?.strOrNull("message") ?: obj.strOrNull("error")
        return DshEvent.ToolCallResult(
            callId = obj.str("callId"),
            status = obj.str("status"),
            result = obj.str("result"),
            errorMessage = errMsg
        )
    }

    private fun parseFinal(obj: JsonObject): DshEvent.FinalResult {
        val reason = obj.objOrNull("reason")
        val errObj = reason?.objOrNull("error")
        return DshEvent.FinalResult(
            sessionId = obj.str("sessionId"),
            reasonKind = reason?.strOrNull("kind"),
            errorCode = errObj?.strOrNull("code"),
            errorMessage = errObj?.strOrNull("message"),
            text = obj.str("text")
        )
    }

    private fun extractTarget(el: JsonElement?): String {
        if (el == null || !el.isJsonObject) return ""
        val o = el.asJsonObject
        for (k in listOf("file_path", "path", "filePath", "command", "pattern", "url", "query", "description")) {
            val v = o.strOrNull(k)
            if (!v.isNullOrBlank()) return v.take(120)
        }
        return ""
    }

    private fun formatInputSummary(el: JsonElement?): String = when {
        el == null || el.isJsonNull -> ""
        el.isJsonPrimitive -> el.asString.take(300)
        else -> el.toString().take(500)
    }

    private fun JsonObject.str(key: String): String = strOrNull(key).orEmpty()
    private fun JsonObject.strOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    private fun JsonObject.objOrNull(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.intOrDefault(key: String, def: Int): Int =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: def
    private fun JsonObject.longOrNull(key: String): Long? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong
}

/** Final outcome from a [DshRunner] invocation. */
data class DshRunOutcome(
    val finalText: String,
    val usage: TokenUsage?,
    val toolCalls: Int,
    val sessionId: String
)

/** Streaming callbacks invoked asynchronously on background dispatcher during a DSH run. */
interface DshStreamCallbacks {
    fun onSessionStarted(sessionId: String, cwd: String) {}
    fun onActivity(message: String) {}
    fun onThinkingDelta(text: String) {}
    fun onTextDelta(text: String) {}
    fun onToolCallStarted(event: DshEvent.ToolCallStarted) {}
    fun onToolCallResult(event: DshEvent.ToolCallResult) {}
    fun onStderr(line: String) {}
    fun onUsage(usage: TokenUsage) {}
}

/** Exception carrying the active cancellation handle / mapped [ProviderError]. */
interface DshRunner {
    suspend fun run(request: DshExecutionRequest, callbacks: DshStreamCallbacks): DshRunOutcome
}

/** Maps DSH codes, exit statuses, and stderr text into redacted [ProviderError] instances. */
object DshErrorMapper {
    fun redact(text: String, request: DshExecutionRequest?): String {
        var cleaned = text
        val rawSecret = request?.apiKey?.takeIf { !it.isBlank }?.reveal()
        cleaned = ProviderAuth.redact(cleaned, rawSecret)
        cleaned = request?.redactor?.redact(cleaned) ?: cleaned
        cleaned = SecretRedactor().redact(cleaned)
        return cleaned.trim()
    }

    fun fromFailure(
        code: String?,
        rawMessage: String,
        exitCode: Int?,
        timedOut: Boolean,
        request: DshExecutionRequest?
    ): ProviderError {
        val msg = redact(rawMessage, request).ifBlank {
            if (timedOut) "DeepSeek Harness timed out after ${((request?.timeoutMs ?: DSH_EXECUTION_TIMEOUT_MS) / 1000L)} seconds."
            else "DeepSeek Harness exited unexpectedly (exit code ${exitCode ?: -1})."
        }
        val lower = msg.lowercase(Locale.ROOT)
        val upperCode = code?.uppercase(Locale.ROOT).orEmpty()

        return when {
            timedOut -> ProviderError(ProviderErrorKind.TIMEOUT, msg)
            upperCode == "DSH_NOT_FOUND" || upperCode == "NODE_NOT_FOUND" ->
                ProviderError(ProviderErrorKind.INVALID_CONFIG, msg)
            upperCode == "TERMUX_NOT_INSTALLED" || upperCode == "TERMUX_PERMISSION_DENIED" ->
                ProviderError(ProviderErrorKind.INVALID_CONFIG, msg)
            upperCode == "MISSING_CREDENTIAL" || upperCode == "INVALID_CREDENTIAL" ->
                ProviderError(ProviderErrorKind.AUTH_FAILED, msg)
            upperCode == "QUOTA_EXCEEDED" || "429" in lower || "rate limit" in lower || "too many requests" in lower ->
                ProviderError(ProviderErrorKind.RATE_LIMITED, msg, 429)
            "401" in lower || "unauthorized" in lower || "invalid api key" in lower || "authentication" in lower ->
                ProviderError(ProviderErrorKind.AUTH_FAILED, msg, 401)
            "403" in lower || "forbidden" in lower || "permission denied" in lower ->
                ProviderError(ProviderErrorKind.KEY_REJECTED, msg, 403)
            "404" in lower || ("model" in lower && ("not found" in lower || "does not exist" in lower || "unknown" in lower)) ->
                ProviderError(ProviderErrorKind.MODEL_NOT_FOUND, msg, 404)
            "econnrefused" in lower || "enotfound" in lower || "eai_again" in lower || "network" in lower || "fetch failed" in lower || "etimedout" in lower || "socket hang up" in lower ->
                ProviderError(ProviderErrorKind.UNAVAILABLE, msg)
            "certificate" in lower || "tls" in lower || "ssl" in lower ->
                ProviderError(ProviderErrorKind.TLS, msg)
            upperCode == "CONTEXT_WINDOW_EXCEEDED" || "400" in lower || "422" in lower ->
                ProviderError(ProviderErrorKind.BAD_REQUEST, msg)
            else -> ProviderError(ProviderErrorKind.UNAVAILABLE, msg)
        }
    }
}
