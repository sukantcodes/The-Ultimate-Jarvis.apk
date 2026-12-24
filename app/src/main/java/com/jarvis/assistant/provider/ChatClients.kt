package com.jarvis.assistant.provider

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

enum class ChatRole { USER, ASSISTANT }

sealed class ChatAttachment {
    class Image(val mimeType: String, val base64: String) : ChatAttachment()
    class Pdf(val fileName: String, val base64: String) : ChatAttachment()
}

class ChatMessage(val role: ChatRole, val text: String, val attachments: List<ChatAttachment> = emptyList())

sealed class ChatEvent {
    class Delta(val text: String) : ChatEvent()
    /** Native tool calls the model requested while streaming; never silently dropped. */
    class ToolCalls(val calls: List<com.jarvis.assistant.tools.ToolCall>) : ChatEvent()
    /** Provider safety/content block; the turn is unfinished, not a success. */
    class Blocked(val reason: String) : ChatEvent()
    /** The provider's own token count for the request. Sent once, just before [Done], when the provider reports it. */
    class Usage(val usage: TokenUsage) : ChatEvent()
    object Done : ChatEvent()
}

/** How long a Gemini model may "think" before answering. Less thinking is much faster for coding and short spoken lines. */
enum class Thinking { DEFAULT, LOW, MINIMAL }

internal object GeminiThinking {
    /** The thinkingConfig for [modelId], or null when the model family has no setting that is safe to send. */
    fun config(modelId: String, effort: Thinking): com.google.gson.JsonObject? {
        if (effort == Thinking.DEFAULT) return null
        val id = modelId.lowercase()
        return when {
            "gemini-3" in id -> com.google.gson.JsonObject().apply {
                // Pro models do not offer "minimal".
                addProperty("thinkingLevel", if (effort == Thinking.MINIMAL && "pro" !in id) "minimal" else "low")
            }
            "gemini-2.5" in id && "pro" !in id -> com.google.gson.JsonObject().apply { addProperty("thinkingBudget", 0) }
            else -> null
        }
    }

    fun isRejection(code: Int, body: String): Boolean = code == 400 && body.contains("thinking", ignoreCase = true)
}

class ChatRequest(
    val provider: ResolvedProvider,
    val system: String,
    val messages: List<ChatMessage>,
    val maxTokens: Int? = null,
    /** Adds a harmless dummy tool so a probe can learn whether the model accepts tool definitions. */
    val includeProbeTool: Boolean = false,
    val thinking: Thinking = Thinking.DEFAULT
)

class ChatCompletion(
    val text: String,
    val hadToolCall: Boolean,
    val usage: TokenUsage? = null,
    val toolCalls: List<com.jarvis.assistant.tools.ToolCall> = emptyList()
)

/** One implementation per wire protocol. Neither knows about screens or services. */
interface ChatProviderClient {
    fun stream(request: ChatRequest): Flow<ChatEvent>
    suspend fun complete(request: ChatRequest): ChatCompletion
}

object ChatClientFactory {
    fun create(protocol: ProviderProtocol, transport: HttpTransport): ChatProviderClient = when (protocol) {
        ProviderProtocol.OPENAI_COMPATIBLE -> OpenAiChatClient(transport)
        ProviderProtocol.GEMINI -> GeminiChatClient(transport)
    }
}

private const val STREAM_TIMEOUT_MS = 120_000L
private const val COMPLETE_TIMEOUT_MS = 60_000L
internal const val JSON_TYPE = "application/json; charset=utf-8"

internal fun parseObject(text: String): JsonObject? = try {
    val e = JsonParser.parseString(text)
    if (e.isJsonObject) e.asJsonObject else null
} catch (e: JsonParseException) {
    null
}

internal fun secretOf(provider: ResolvedProvider): String? = provider.auth.secret?.takeIf { !it.isBlank }?.reveal()

internal fun prepare(request: HttpRequestSpec, provider: ResolvedProvider): HttpRequestSpec =
    ProviderAuth.withExtraHeaders(ProviderAuth.apply(request, provider.auth), provider.extraHeaders)

private fun interrupted(): ProviderException = ProviderException(
    ProviderError(ProviderErrorKind.STREAM_INTERRUPTED, "The connection dropped while the answer was still arriving. What arrived is kept; tap Retry to ask again.")
)

// ---------------------------------------------------------------------------------------------------------
// OpenAI-compatible: POST {base}/chat/completions
// ---------------------------------------------------------------------------------------------------------

class OpenAiChatClient(private val transport: HttpTransport) : ChatProviderClient {

    private fun body(request: ChatRequest, stream: Boolean, tokenParam: String, includeUsage: Boolean): String {
        val p = request.provider
        val messages = JsonArray()
        if (request.system.isNotBlank()) {
            messages.add(JsonObject().apply { addProperty("role", "system"); addProperty("content", request.system) })
        }
        for (m in request.messages) {
            val role = if (m.role == ChatRole.USER) "user" else "assistant"
            val obj = JsonObject().apply { addProperty("role", role) }
            if (m.attachments.isEmpty()) {
                obj.addProperty("content", m.text)
            } else {
                val parts = JsonArray()
                if (m.text.isNotBlank()) parts.add(JsonObject().apply { addProperty("type", "text"); addProperty("text", m.text) })
                for (a in m.attachments) {
                    when (a) {
                        is ChatAttachment.Image -> parts.add(JsonObject().apply {
                            addProperty("type", "image_url")
                            add("image_url", JsonObject().apply { addProperty("url", "data:${a.mimeType};base64,${a.base64}") })
                        })
                        is ChatAttachment.Pdf -> parts.add(JsonObject().apply {
                            addProperty("type", "file")
                            add("file", JsonObject().apply {
                                addProperty("filename", a.fileName)
                                addProperty("file_data", "data:application/pdf;base64,${a.base64}")
                            })
                        })
                    }
                }
                obj.add("content", parts)
            }
            messages.add(obj)
        }
        val root = JsonObject()
        root.addProperty("model", p.modelId)
        root.add("messages", messages)
        if (stream) {
            root.addProperty("stream", true)
            // Without this, a streamed answer carries no token count at all.
            if (includeUsage) root.add("stream_options", JsonObject().apply { addProperty("include_usage", true) })
        }
        p.temperature?.let { root.addProperty("temperature", it) }
        (request.maxTokens ?: p.maxTokens)?.let { root.addProperty(tokenParam, it) }
        if (request.includeProbeTool) {
            root.add("tools", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("type", "function")
                    add("function", JsonObject().apply {
                        addProperty("name", "get_time")
                        addProperty("description", "Returns the current time.")
                        add("parameters", JsonObject().apply {
                            addProperty("type", "object")
                            add("properties", JsonObject())
                        })
                    })
                })
            })
            root.addProperty("tool_choice", "auto")
        }
        return root.toString()
    }

    private fun spec(request: ChatRequest, stream: Boolean, tokenParam: String, includeUsage: Boolean = false): HttpRequestSpec {
        val base = (ProviderUrl.validateBase(request.provider.baseUrl) as? ProviderUrl.Check.Ok)?.url
            ?: throw ProviderException(ProviderError(ProviderErrorKind.INVALID_ENDPOINT, "The provider's endpoint URL is not valid."))
        val headers = HashMap<String, String>()
        headers["Accept"] = if (stream) "text/event-stream" else "application/json"
        val raw = HttpRequestSpec(
            "POST", ProviderUrl.join(base, "chat/completions"), headers,
            HttpBody.Text(JSON_TYPE, body(request, stream, tokenParam, includeUsage)),
            if (stream) STREAM_TIMEOUT_MS else COMPLETE_TIMEOUT_MS
        )
        return prepare(raw, request.provider)
    }

    override suspend fun complete(request: ChatRequest): ChatCompletion {
        val secret = secretOf(request.provider)
        var tokenParam = "max_tokens"
        var response = send(request, tokenParam)
        // Newer OpenAI models want max_completion_tokens. Retry once if the provider says so.
        if (response.code == 400 && response.body.contains("max_completion_tokens") && (request.maxTokens ?: request.provider.maxTokens) != null) {
            tokenParam = "max_completion_tokens"
            response = send(request, tokenParam)
        }
        if (!response.isSuccessful) throw ProviderException(ProviderErrors.fromHttp(response.code, response.body, secret, ErrorContext.CHAT, response.headers.entries.firstOrNull { it.key.equals("retry-after", true) }?.value))
        return parseCompletion(response.body)
    }

    private suspend fun send(request: ChatRequest, tokenParam: String): HttpResponse = try {
        transport.execute(spec(request, false, tokenParam))
    } catch (e: TransportException) {
        throw ProviderException(ProviderErrors.fromTransport(e))
    }

    internal fun parseCompletion(bodyText: String): ChatCompletion {
        val root = parseObject(bodyText)
            ?: throw ProviderException(ProviderErrors.invalidResponse("Expected a JSON chat completion."))
        if (root.has("error") && !root.get("error").isJsonNull) {
            throw ProviderException(ProviderErrors.fromHttp(400, bodyText, null, ErrorContext.CHAT))
        }
        val choice = root.getAsJsonArrayOrNull("choices")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
        val message = choice?.getAsJsonObjectOrNull("message")
        val directText = root.stringOrNull("text") ?: root.stringOrNull("response") ?: root.stringOrNull("output")
        val text = message?.let {
            contentText(it.get("content")).ifBlank {
                contentText(it.get("reasoning_content")).ifBlank {
                    contentText(it.get("reasoning"))
                }
            }
        } ?: choice?.let { contentText(it.get("text")) } ?: directText.orEmpty()

        val hadTool = message?.getAsJsonArrayOrNull("tool_calls")?.size()?.let { it > 0 } == true
        val finishReason = choice?.stringOrNull("finish_reason")
        if (finishReason == "content_filter") {
            throw ProviderException(ProviderError(ProviderErrorKind.BAD_REQUEST, "The provider's content filter blocked the answer (content_filter)."))
        }
        if (text.isBlank() && !hadTool) {
            throw ProviderException(ProviderErrors.invalidResponse("The model returned an empty answer."))
        }
        val calls = message?.let { com.jarvis.assistant.tools.ToolSchemas.parseOpenAiCalls(it, "custom-api-stream") }.orEmpty()
        return ChatCompletion(text, hadTool, TokenUsageParser.openAi(root), calls)
    }

    override fun stream(request: ChatRequest): Flow<ChatEvent> = flow {
        val secret = secretOf(request.provider)
        var emitted = false
        val rawOther = StringBuilder()
        val reasoningBuf = StringBuilder()
        var tokenParam = "max_tokens"
        var includeUsage = true
        var usage: TokenUsage? = null
        // Streamed tool_calls arrive as fragments keyed by index; StringBuilders avoid O(n²) concat (D79).
        val streamedCalls = sortedMapOf<Int, Pair<Array<String>, StringBuilder>>() // index -> ([id, name], args)
        val sseDataBuf = StringBuilder()
        var blockedReason: String? = null

        suspend fun flushOpenAiEvent() {
            if (sseDataBuf.isEmpty()) return
            val payload = sseDataBuf.toString().trim()
            sseDataBuf.setLength(0)
            if (payload.isEmpty() || payload == "[DONE]") return
            val obj = parseObject(payload) ?: return
            if (obj.has("error") && !obj.get("error").isJsonNull) {
                throw ProviderException(ProviderErrors.fromHttp(400, payload, secret, ErrorContext.CHAT))
            }
            TokenUsageParser.openAi(obj)?.let { usage = it }
            val choice = obj.getAsJsonArrayOrNull("choices")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            val delta = choice?.getAsJsonObjectOrNull("delta")
            val reasoningPiece = delta?.let {
                contentText(it.get("reasoning_content")).ifEmpty { contentText(it.get("reasoning")) }
            }.orEmpty()
            // D77: Cap strictly with take(remaining) so buffer can never overshoot 200k.
            if (reasoningPiece.isNotEmpty() && reasoningBuf.length < 200_000) {
                reasoningBuf.append(reasoningPiece.take(200_000 - reasoningBuf.length))
            }
            if (choice?.stringOrNull("finish_reason") == "content_filter") {
                blockedReason = "the provider's content filter blocked the answer (content_filter)"
            }
            delta?.getAsJsonArrayOrNull("tool_calls")?.forEach { e ->
                val o = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val idx = o.get("index")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: streamedCalls.size
                val slot = streamedCalls.getOrPut(idx) { arrayOf("", "") to StringBuilder() }
                o.stringOrNull("id")?.let { if (it.isNotBlank()) slot.first[0] = it }
                val fn = o.getAsJsonObjectOrNull("function")
                fn?.stringOrNull("name")?.let { if (it.isNotBlank()) slot.first[1] += it }
                fn?.stringOrNull("arguments")?.let { slot.second.append(it) }
            }
            val piece = delta?.let { contentText(it.get("content")) }
                ?: choice?.let { contentText(it.get("text")) }.orEmpty()
            if (piece.isNotEmpty()) {
                emitted = true
                emit(ChatEvent.Delta(piece))
            }
        }

        while (true) {
            try {
                transport.streamLines(spec(request, true, tokenParam, includeUsage)).collect { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) {
                        flushOpenAiEvent() // D78: Multi-line SSE data joined until blank line delimiter.
                        return@collect
                    }
                    if (trimmed.startsWith(":") || trimmed.startsWith("event:") || trimmed.startsWith("id:") || trimmed.startsWith("retry:")) {
                        return@collect
                    }
                    if (!trimmed.startsWith("data:")) {
                        if (rawOther.length < 200_000) rawOther.append(trimmed.take(200_000 - rawOther.length))
                        return@collect
                    }
                    val part = trimmed.removePrefix("data:").trimStart()
                    // Discard malformed stale buffer if a fresh complete JSON event or [DONE] starts without a blank line.
                    if (sseDataBuf.isNotEmpty() && (part == "[DONE]" || (part.startsWith("{") && parseObject(sseDataBuf.toString()) == null && parseObject(part) != null))) {
                        flushOpenAiEvent()
                    }
                    if (sseDataBuf.isNotEmpty()) sseDataBuf.append('\n')
                    sseDataBuf.append(part)
                    // Fast-path single-line JSON SSE events so latency stays instant without waiting for blank line.
                    if (part == "[DONE]" || (sseDataBuf.startsWith("{") && part.endsWith("}") && parseObject(sseDataBuf.toString()) != null)) {
                        flushOpenAiEvent()
                    }
                }
                flushOpenAiEvent()
                // Only a reply that had no answer text at all falls back to what the model wrote as reasoning.
                if (!emitted && reasoningBuf.isNotEmpty()) { emitted = true; emit(ChatEvent.Delta(reasoningBuf.toString())) }
                break
            } catch (e: HttpStatusException) {
                if (tokenParam == "max_tokens" && !emitted && e.code == 400 && e.body.contains("max_completion_tokens") &&
                    (request.maxTokens ?: request.provider.maxTokens) != null
                ) {
                    tokenParam = "max_completion_tokens"
                    continue
                }
                // A gateway that does not know stream_options: ask again without it (that answer then has no token count).
                if (includeUsage && !emitted && (e.code == 400 || e.code == 422) &&
                    (e.body.contains("stream_options", ignoreCase = true) || e.body.contains("include_usage", ignoreCase = true))
                ) {
                    includeUsage = false
                    continue
                }
                throw ProviderException(ProviderErrors.fromHttp(e.code, e.body, secret, ErrorContext.CHAT, e.retryAfter))
            } catch (e: TransportException) {
                throw if (emitted) interrupted() else ProviderException(ProviderErrors.fromTransport(e))
            }
        }
        usage?.let { emit(ChatEvent.Usage(it)) }
        if (streamedCalls.isNotEmpty()) {
            val calls = streamedCalls.values.map { (meta, argsBuf) ->
                val id = meta[0]
                val name = meta[1]
                val arguments = argsBuf.toString()
                val msg = JsonObject().apply {
                    add("tool_calls", JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("id", id.ifBlank { "call_${System.nanoTime()}" })
                            add("function", JsonObject().apply {
                                addProperty("name", name)
                                addProperty("arguments", arguments)
                            })
                        })
                    })
                }
                com.jarvis.assistant.tools.ToolSchemas.parseOpenAiCalls(msg, "custom-api-stream").first()
            }
            emit(ChatEvent.ToolCalls(calls))
            emitted = true
        }
        blockedReason?.let { emit(ChatEvent.Blocked(it)); emitted = true }
        if (!emitted) {
            // Some gateways ignore stream=true and return one JSON document.
            val whole = rawOther.toString().takeIf { it.isNotBlank() }
            if (whole != null) {
                val completion = parseCompletion(whole)
                completion.usage?.let { emit(ChatEvent.Usage(it)) }
                if (completion.text.isNotEmpty()) emit(ChatEvent.Delta(completion.text))
                if (completion.toolCalls.isNotEmpty()) emit(ChatEvent.ToolCalls(completion.toolCalls))
                emit(ChatEvent.Done)
                return@flow
            }
            throw ProviderException(ProviderErrors.invalidResponse("The model returned an empty answer."))
        }
        emit(ChatEvent.Done)
    }.flowOn(Dispatchers.Default) // D67: Parse SSE JSON off Main thread.

    private fun contentText(content: JsonElement?): String {
        if (content == null || content.isJsonNull) return ""
        if (content.isJsonPrimitive) return content.asString
        if (content.isJsonArray) {
            return content.asJsonArray.joinToString("") { part ->
                if (part.isJsonObject) part.asJsonObject.stringOrNull("text").orEmpty() else ""
            }
        }
        return ""
    }
}

// ---------------------------------------------------------------------------------------------------------
// Gemini-compatible: POST {base}/models/{id}:streamGenerateContent?alt=sse
// ---------------------------------------------------------------------------------------------------------

class GeminiChatClient(private val transport: HttpTransport) : ChatProviderClient {

    private fun body(request: ChatRequest): String {
        val p = request.provider
        val contents = JsonArray()
        for (m in request.messages) {
            val parts = JsonArray()
            if (m.text.isNotBlank()) parts.add(JsonObject().apply { addProperty("text", m.text) })
            for (a in m.attachments) {
                when (a) {
                    is ChatAttachment.Image -> parts.add(inline(a.mimeType, a.base64))
                    is ChatAttachment.Pdf -> parts.add(inline("application/pdf", a.base64))
                }
            }
            if (parts.size() == 0) parts.add(JsonObject().apply { addProperty("text", " ") })
            contents.add(JsonObject().apply {
                addProperty("role", if (m.role == ChatRole.USER) "user" else "model")
                add("parts", parts)
            })
        }
        val root = JsonObject()
        if (request.system.isNotBlank()) {
            root.add("systemInstruction", JsonObject().apply {
                add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", request.system) }) })
            })
        }
        root.add("contents", contents)
        val generation = JsonObject()
        p.temperature?.let { generation.addProperty("temperature", it) }
        (request.maxTokens ?: p.maxTokens)?.let { generation.addProperty("maxOutputTokens", it) }
        GeminiThinking.config(p.modelId, request.thinking)?.let { generation.add("thinkingConfig", it) }
        if (generation.size() > 0) root.add("generationConfig", generation)
        if (request.includeProbeTool) {
            root.add("tools", JsonArray().apply {
                add(JsonObject().apply {
                    add("functionDeclarations", JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("name", "get_time")
                            addProperty("description", "Returns the current time.")
                        })
                    })
                })
            })
        }
        return root.toString()
    }

    private fun inline(mime: String, base64: String) = JsonObject().apply {
        add("inlineData", JsonObject().apply { addProperty("mimeType", mime); addProperty("data", base64) })
    }

    private fun spec(request: ChatRequest, stream: Boolean): HttpRequestSpec {
        val base = (ProviderUrl.validateBase(request.provider.baseUrl) as? ProviderUrl.Check.Ok)?.url
            ?: throw ProviderException(ProviderError(ProviderErrorKind.INVALID_ENDPOINT, "The provider's endpoint URL is not valid."))
        val method = if (stream) "streamGenerateContent" else "generateContent"
        val url = ProviderUrl.join(base, "${ProviderUrl.geminiModelName(request.provider.modelId)}:$method") + if (stream) "?alt=sse" else ""
        val headers = mapOf("Accept" to if (stream) "text/event-stream" else "application/json")
        return prepare(
            HttpRequestSpec("POST", url, headers, HttpBody.Text(JSON_TYPE, body(request)), if (stream) STREAM_TIMEOUT_MS else COMPLETE_TIMEOUT_MS),
            request.provider
        )
    }

    override suspend fun complete(request: ChatRequest): ChatCompletion {
        val secret = secretOf(request.provider)
        val response = try {
            transport.execute(spec(request, false))
        } catch (e: TransportException) {
            throw ProviderException(ProviderErrors.fromTransport(e))
        }
        if (!response.isSuccessful) throw ProviderException(ProviderErrors.fromHttp(response.code, response.body, secret, ErrorContext.CHAT, response.headers.entries.firstOrNull { it.key.equals("retry-after", true) }?.value))
        val root = parseObject(response.body) ?: throw ProviderException(ProviderErrors.invalidResponse("Expected a JSON answer."))
        val (text, tool) = extract(root)
        val blocked = blockedOrEmpty(root)
        if (blocked.kind == ProviderErrorKind.BAD_REQUEST) throw ProviderException(blocked)
        if (text.isBlank() && !tool) throw ProviderException(blocked)
        return ChatCompletion(text, tool, TokenUsageParser.gemini(root), extractCalls(root))
    }

    override fun stream(request: ChatRequest): Flow<ChatEvent> = flow {
        val secret = secretOf(request.provider)
        var emitted = false
        var lastBlock: ProviderError? = null
        var usage: TokenUsage? = null
        val streamedCalls = ArrayList<com.jarvis.assistant.tools.ToolCall>()
        try {
            transport.streamLines(spec(request, true)).collect { line ->
                val trimmed = line.trim()
                if (!trimmed.startsWith("data:")) return@collect
                val payload = trimmed.removePrefix("data:").trim()
                if (payload.isEmpty() || payload == "[DONE]") return@collect
                val obj = parseObject(payload) ?: return@collect
                if (obj.has("error") && !obj.get("error").isJsonNull) {
                    throw ProviderException(ProviderErrors.fromHttp(400, payload, secret, ErrorContext.CHAT))
                }
                TokenUsageParser.gemini(obj)?.let { usage = it }
                val (text, _) = extract(obj)
                streamedCalls += extractCalls(obj)
                if (text.isNotEmpty()) {
                    emitted = true
                    emit(ChatEvent.Delta(text))
                }
                // A safety block after partial text is still a block, not a finished answer.
                lastBlock = blockedOrEmpty(obj).takeIf { it.kind == ProviderErrorKind.BAD_REQUEST } ?: lastBlock
            }
        } catch (e: HttpStatusException) {
            throw ProviderException(ProviderErrors.fromHttp(e.code, e.body, secret, ErrorContext.CHAT, e.retryAfter))
        } catch (e: TransportException) {
            throw if (emitted) interrupted() else ProviderException(ProviderErrors.fromTransport(e))
        }
        usage?.let { emit(ChatEvent.Usage(it)) }
        if (streamedCalls.isNotEmpty()) {
            emit(ChatEvent.ToolCalls(streamedCalls))
            emitted = true
        }
        lastBlock?.let {
            emit(ChatEvent.Blocked(it.message))
            emitted = true
        }
        if (!emitted) throw ProviderException(ProviderErrors.invalidResponse("The model returned an empty answer."))
        emit(ChatEvent.Done)
    }.flowOn(Dispatchers.Default) // D67: Parse SSE JSON off Main thread.

    /** Returns the visible text (skipping "thought" parts) and whether the model asked to call a function. */
    private fun extract(root: JsonObject): Pair<String, Boolean> {
        val candidate = root.getAsJsonArrayOrNull("candidates")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return "" to false
        val parts = candidate.getAsJsonObjectOrNull("content")?.getAsJsonArrayOrNull("parts") ?: return "" to false
        val sb = StringBuilder()
        var tool = false
        for (part in parts) {
            if (!part.isJsonObject) continue
            val o = part.asJsonObject
            if (o.boolOrNull("thought") == true) continue
            o.stringOrNull("text")?.let { sb.append(it) }
            if (o.has("functionCall")) tool = true
        }
        return sb.toString() to tool
    }

    /** Native functionCall parts as executable calls (streaming must not drop them). */
    private fun extractCalls(root: JsonObject): List<com.jarvis.assistant.tools.ToolCall> {
        val candidate = root.getAsJsonArrayOrNull("candidates")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return emptyList()
        val parts = candidate.getAsJsonObjectOrNull("content")?.getAsJsonArrayOrNull("parts") ?: return emptyList()
        val fcs = JsonArray()
        for (part in parts) {
            val o = part.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            if (o.boolOrNull("thought") == true) continue
            o.getAsJsonObjectOrNull("functionCall")?.let { fc ->
                val sig = o.stringOrNull("thoughtSignature")
                if (sig != null && !fc.has("thoughtSignature")) {
                    val copy = fc.deepCopy()
                    copy.addProperty("thoughtSignature", sig)
                    fcs.add(copy)
                } else fcs.add(fc)
            }
        }
        return com.jarvis.assistant.tools.ToolSchemas.parseGeminiCalls(fcs, "gemini-stream")
    }

    private fun blockedOrEmpty(root: JsonObject): ProviderError {
        val block = root.getAsJsonObjectOrNull("promptFeedback")?.stringOrNull("blockReason")
        if (block != null) {
            return ProviderError(ProviderErrorKind.BAD_REQUEST, "The provider blocked this request ($block).")
        }
        val finish = root.getAsJsonArrayOrNull("candidates")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject?.stringOrNull("finishReason")
        if (finish != null && finish != "STOP" && finish != "MAX_TOKENS") {
            return ProviderError(ProviderErrorKind.BAD_REQUEST, "The provider stopped without an answer ($finish).")
        }
        return ProviderErrors.invalidResponse("The model returned an empty answer.")
    }
}
