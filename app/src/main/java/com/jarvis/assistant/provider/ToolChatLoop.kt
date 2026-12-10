package com.jarvis.assistant.provider

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolBackend
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSchemas
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Large builds need many steps; this is a safety net against a confused model, not a limit on real work. */
const val DEFAULT_MAX_ROUNDS = 100_000

/** One tool round writes whole files while the model thinks, so it may legitimately take several minutes. */
const val TOOL_ROUND_TIMEOUT_MS = 600_000L

class ToolChatResult(
    val text: String,
    val toolCalls: Int,
    val rounds: Int,
    val stoppedEarly: String?,
    val artifacts: List<ToolArtifact> = emptyList(),
    val ledger: ExecutionLedger? = null
)

data class LiveToolStep(
    val toolName: String,
    val target: String,
    val language: String,
    val codeOrOutput: String,
    val isWriting: Boolean,
    val round: Int,
    val maxRounds: Int,
    /** Set on the finishing report of a step whose tool failed or was refused. */
    val failed: Boolean = false,
    val opStatus: OpStatus? = null
)

/**
 * Lets a model use the phone-workspace tools: ask -> run the tools it requested (through the permission-checked
 * [ToolBackend]) -> give it the results -> repeat until it answers in words. Bounded in rounds, tool call budget,
 * repeated identical calls, and result size, so a confused model can never loop forever.
 */
abstract class ToolChatLoop @JvmOverloads constructor(
    protected val backend: ToolBackend,
    private val maxRounds: Int = DEFAULT_MAX_ROUNDS,
    private val maxResultChars: Int = 32_000,
    private val maxToolCalls: Int = Int.MAX_VALUE
) {
    protected abstract suspend fun round(request: ChatRequest, state: Any?, results: List<Pair<ToolCall, String>>): Round
    protected abstract fun newState(request: ChatRequest): Any?
    /** [truncated] is true when the provider cut the answer off at its own output limit, so the work is not complete. */
    protected class Round(val text: String, val calls: List<ToolCall>, val state: Any?, val truncated: Boolean = false)

    /** Adds a reminder as a user message for the next round. Returns false when this protocol can not. */
    protected open fun injectNudge(state: Any?, text: String): Boolean = false

    /** Receives the provider's own token count for every answer it sends back, including answers that are then retried. */
    var onUsage: ((TokenUsage) -> Unit)? = null

    /** Optional heartbeat / live progress callback invoked on every round, thinking trace, or tool progress update. */
    var onHeartbeat: ((String?) -> Unit)? = null

    /** Optional strict wall-clock completion deadline set by the user's selected time card. */
    @Volatile var deadlineMs: Long? = null
    @Volatile var startedAtMs: Long = 0L
    @Volatile var budgetMinutes: Int? = null

    protected fun report(usage: TokenUsage?) {
        if (usage != null) onUsage?.invoke(usage)
    }

    protected fun pulse(message: String? = null) {
        onHeartbeat?.invoke(message)
    }

    suspend fun run(
        request: ChatRequest,
        source: String,
        onActivity: (String) -> Unit = {}
    ): ToolChatResult = run(request, source, onActivity, onStep = {})

    suspend fun run(
        request: ChatRequest,
        source: String,
        onActivity: (String) -> Unit,
        onStep: (LiveToolStep) -> Unit,
        ledger: ExecutionLedger = ExecutionLedger()
    ): ToolChatResult {
        var state = newState(request)
        var results: List<Pair<ToolCall, String>> = emptyList()
        var total = 0
        val seen = HashMap<String, Int>()
        val collected = StringBuilder()
        // Pictures the tools made. They are added to the end of the answer so they appear in the chat by themselves.
        val pictures = LinkedHashMap<String, String>()
        val producedArtifacts = LinkedHashMap<String, ToolArtifact>()
        var wrapUpWarned = false
        var finalGraceTriggered = false
        var nudges = 0
        for (n in 1..maxRounds) {
            currentCoroutineContext().ensureActive()
            val hardDeadline = deadlineMs
            val nowPre = System.currentTimeMillis()
            if (hardDeadline != null && finalGraceTriggered && nowPre >= hardDeadline + 35_000L) {
                return ToolChatResult(
                    withPictures(collected.toString(), pictures),
                    total,
                    n - 1,
                    null,
                    producedArtifacts.values.toList(),
                    ledger
                )
            }
            pulse(null)
            // No automatic retry: if a round fails the work stops and the owner decides whether to retry.
            val r: Round = round(request, state, results)
            pulse(null)
            state = r.state
            // A model that only promises work ("I'm creating it...") gets one firm reminder instead of ending the turn.
            if (r.calls.isEmpty() && !r.truncated &&
                com.jarvis.assistant.agent.NarratedNotActed.shouldNudge(r.text, total, nudges) &&
                injectNudge(state, com.jarvis.assistant.agent.NarratedNotActed.NUDGE)
            ) {
                nudges++
                results = emptyList()
                continue
            }
            if (r.text.isNotBlank()) {
                if (collected.isNotEmpty()) collected.append("\n\n")
                collected.append(r.text.trim())
            }
            if (r.truncated) {
                return ToolChatResult(
                    withPictures(collected.toString(), pictures),
                    total,
                    n,
                    "The model's answer was cut off by the provider's output limit, so the work is not finished.",
                    producedArtifacts.values.toList(),
                    ledger
                )
            }
            if (r.calls.isEmpty()) {
                return ToolChatResult(withPictures(collected.toString(), pictures), total, n, null, producedArtifacts.values.toList(), ledger)
            }
            val out = ArrayList<Pair<ToolCall, String>>()
            val roundCalls = r.calls.map { it.copy(source = source) }
            // Like Claude Code: independent read-only calls requested together run at the same time. Results are still
            // handed back in the original order, and anything that changes state keeps running one after another.
            val prefetched = HashMap<String, kotlinx.coroutines.Deferred<ToolResult>>()
            // This job is a child of the caller, so it MUST be finished when the round ends (finally below), or the caller waits forever.
            var prefetchJob: kotlinx.coroutines.CompletableJob? = null
            if (roundCalls.size > 1) {
                val ctx = currentCoroutineContext()
                val job = kotlinx.coroutines.SupervisorJob(ctx[kotlinx.coroutines.Job])
                prefetchJob = job
                val scope = kotlinx.coroutines.CoroutineScope(ctx.minusKey(kotlinx.coroutines.Job) + kotlinx.coroutines.Dispatchers.IO + job)
                // Workers that were each given their own files can write side by side; overlapping ones wait their turn.
                val parallelWorkers = roundCalls.filter { it.name == "agent_worker" }.let { ws ->
                    if (ws.size < 2) emptySet<String>() else com.jarvis.assistant.agent.PathClaims.parallelIds(
                        ws.map { w ->
                            w.id to (w.args.getAsJsonArray("files")?.mapNotNull { runCatching { it.asString }.getOrNull() }.orEmpty())
                        }
                    )
                }
                for (pc in roundCalls) {
                    // Once a strict time budget has run out, exploratory reads are skipped, so they must not be started early either.
                    val pastDeadline = deadlineMs?.let { System.currentTimeMillis() >= it } == true
                    if (!pastDeadline && (pc.name in PARALLEL_SAFE_TOOLS || pc.id in parallelWorkers) && pc.id.isNotBlank() && !prefetched.containsKey(pc.id)) {
                        prefetched[pc.id] = scope.async { backend.execute(pc) }
                    }
                }
            }
            try {
            for (c in roundCalls) {
                currentCoroutineContext().ensureActive()
                if (total >= maxToolCalls) {
                    return ToolChatResult(
                        withPictures(collected.toString(), pictures),
                        total,
                        n,
                        "I reached the tool-call budget for this kind of task ($maxToolCalls tool calls) and stopped safely so your progress is kept.",
                        producedArtifacts.values.toList(),
                        ledger
                    )
                }
                val key = c.name + c.args.toString()
                val times = (seen[key] ?: 0) + 1
                seen[key] = times
                total++
                if (times > 2) {
                    out += c to "Error: this exact call was already made $times times with the same arguments. Do not repeat it; answer with what you have or try something different."
                    continue
                }

                val target = when (c.name) {
                    "write_file", "append_file", "read_file", "edit_file", "delete_path", "create_document", "edit_document", "review_document", "read_document", "create_presentation" ->
                        c.args.get("path")?.takeIf { it.isJsonPrimitive }?.asString ?: "file"
                    "project_create", "project_check", "preview_start" ->
                        c.args.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: c.name
                    "todo_write" -> "Plan"
                    "terminal_run" -> c.args.get("command")?.takeIf { it.isJsonPrimitive }?.asString ?: "terminal"
                    "make_directory" -> c.args.get("path")?.takeIf { it.isJsonPrimitive }?.asString ?: "folder"
                    "search_web", "web_search" -> c.args.get("query")?.takeIf { it.isJsonPrimitive }?.asString ?: "web search"
                    else -> c.name
                }
                val content = when (c.name) {
                    "write_file", "append_file", "create_document" ->
                        c.args.get("content")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    "edit_file" ->
                        c.args.get("replacement")?.takeIf { it.isJsonPrimitive }?.asString
                            ?: c.args.get("new_text")?.takeIf { it.isJsonPrimitive }?.asString
                            ?: c.args.get("content")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    "todo_write" -> com.jarvis.assistant.agent.TodoBoard.render(
                        com.jarvis.assistant.agent.TodoBoard.parse(
                            c.args.getAsJsonArray("todos")?.mapNotNull { runCatching { it.asString }.getOrNull() }.orEmpty()
                        )
                    )
                    "agent_explore" -> "Helper agent: " + (c.args.get("task")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty().take(200))
                    "terminal_run" -> "$ $target"
                    "search_web", "web_search" -> "Searching: $target…"
                    "read_file" -> "Reading $target…"
                    else -> ""
                }
                val lang = when (c.name) {
                    "todo_write" -> "todo"
                    "terminal_run" -> "terminal"
                    "search_web", "web_search" -> "search"
                    "read_file" -> "read"
                    "edit_file" -> target.substringAfterLast('.', "edit").takeIf { it.isNotBlank() } ?: "edit"
                    else -> target.substringAfterLast('.', "code")
                }

                val pre = ledger.beforeExecute(c.name, c.args, target)
                when (pre) {
                    is PreExecutionDecision.ReuseCached -> {
                        val caption = (c.args.get("prompt") ?: c.args.get("instruction"))?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                        pre.record.cachedArtifacts.forEach { art ->
                            producedArtifacts[art.path] = art
                            if (art.mime.startsWith("image/")) pictures[art.path] = caption
                        }
                        onStep(LiveToolStep(c.name, target, lang, pre.message, isWriting = false, n, maxRounds, failed = false, opStatus = OpStatus.SKIPPED))
                        onActivity("Reused verified ${c.name} ($target)")
                        out += c to clip(pre.message)
                        continue
                    }
                    is PreExecutionDecision.BlockRepeat -> {
                        onStep(LiveToolStep(c.name, target, lang, pre.reason, isWriting = false, n, maxRounds, failed = true, opStatus = OpStatus.FAILED))
                        onActivity("Stopped repeat: ${c.name}")
                        out += c to clip("Error: ${pre.reason}")
                        continue
                    }
                    is PreExecutionDecision.Execute -> Unit
                }

                onStep(LiveToolStep(c.name, target, lang, content, isWriting = true, n, maxRounds, opStatus = pre.status))
                val activityStart = when (c.name) {
                    "write_file" -> "Creating $target…"
                    "create_document" -> "Generating $target…"
                    "edit_document" -> "Editing $target…"
                    "review_document" -> "Checking $target for mistakes…"
                    "append_file" -> "Adding to $target…"
                    "edit_file" -> "Editing $target…"
                    "project_check" -> "Checking $target…"
                    "preview_start" -> "Starting preview for $target…"
                    "terminal_run" -> "Terminal: $target…"
                    "search_web", "web_search" -> "Searching web: $target…"
                    "todo_write" -> "Updating the plan…"
                    "agent_explore" -> "Helper agent is researching…"
                    "read_file" -> "Reading $target…"
                    else -> "Using ${c.name}…"
                }
                val activityLabel = if (c.name == "write_file") "Using write_file: Creating $target…" else activityStart
                onActivity(activityLabel)
                pulse(activityLabel)

                val res = if (deadlineMs != null && System.currentTimeMillis() >= deadlineMs!! && c.name in READ_OR_SEARCH_TOOLS) {
                    ToolResult.Ok("STRICT TIME BUDGET REACHED: Skipped exploratory call '${c.name}'. Immediately finalize any remaining deliverable with write_file/create_document/deliver_file/preview_start and present the finished result now.")
                } else {
                    try {
                        prefetched[c.id]?.await() ?: backend.execute(c)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ToolResult.Error("${e.javaClass.simpleName}: ${e.message?.take(120)}")
                    }
                }
                ledger.recordOutcome(pre.opKey, c.name, target, res)
                pulse(null)
                if (res is ToolResult.Ok) {
                    val caption = (c.args.get("prompt") ?: c.args.get("instruction"))?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    res.artifacts.forEach { art ->
                        producedArtifacts[art.path] = art
                        if (art.mime.startsWith("image/")) pictures[art.path] = caption
                    }
                }

                val finalOutput = when (c.name) {
                    "todo_write" -> content
                    "agent_explore" -> res.text
                    "terminal_run" -> "$ $target\n${res.text}"
                    "search_web", "web_search" -> "Query: $target\n\n${res.text}"
                    "read_file" -> res.text
                    "edit_file" -> if (content.isNotBlank()) content else res.text
                    "create_document" -> if (content.isNotBlank() && content.length <= 24_000) content else res.text
                    else -> content
                }
                onStep(LiveToolStep(c.name, target, lang, finalOutput, isWriting = false, n, maxRounds, failed = !res.isOk, opStatus = if (res.isOk) OpStatus.COMPLETED else OpStatus.FAILED))
                val activityDone = when (c.name) {
                    "write_file", "create_document" -> "Created $target"
                    "edit_file", "edit_document" -> "Updated $target"
                    "review_document" -> "Checked $target"
                    "project_check" -> "Checked $target"
                    "terminal_run" -> "Finished: $target"
                    "search_web", "web_search" -> "Retrieved: $target"
                    "todo_write" -> "Plan updated"
                    "agent_explore" -> "Helper agent finished"
                    "read_file" -> "Read: $target"
                    else -> "${c.name} finished"
                }
                onActivity(activityDone)

                out += c to clip(res.text)
                // Reading or running the same thing again is fine once something was changed in between.
                if (res.isOk && c.name in changingTools) seen.clear()
            }
            val timerTarget = deadlineMs
            val budgetMin = budgetMinutes
            if (timerTarget != null && budgetMin != null && out.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val baseStart = startedAtMs.takeIf { it > 0L } ?: (timerTarget - budgetMin * 60_000L)
                val totalSpan = (timerTarget - baseStart).coerceAtLeast(10_000L)
                val remainMs = (timerTarget - now).coerceAtLeast(0L)
                val ratio = (now - baseStart).toDouble() / totalSpan.toDouble()
                val note = when {
                    now >= timerTarget -> {
                        finalGraceTriggered = true
                        wrapUpWarned = true
                        "\n\n[STRICT DEADLINE WRAP-UP (${budgetMin}m budget)]: Selected time window is nearly complete! Finalize any pending deliverable NOW with create_document / create_presentation / deliver_file / preview_start and reply immediately with your completed output — do NOT stop unfinished."
                    }
                    ratio >= 0.80 -> {
                        wrapUpWarned = true
                        val remSec = (remainMs / 1000L).coerceAtLeast(5L)
                        "\n\n[STRICT TIMER: Only ${remSec}s left before ${budgetMin}m target]: Stop adding extra scope. Finish core files now, run quick verification, and deliver the completed result immediately."
                    }
                    ratio >= 0.55 || (wrapUpWarned && ratio >= 0.50) -> {
                        val remMin = remainMs / 60_000L
                        val remSec = (remainMs % 60_000L) / 1000L
                        "\n\n[BUDGET PACING: ${remMin}m ${remSec}s remaining of ${budgetMin}m budget]: Stay focused on writing complete deliverables and finishing verification on schedule."
                    }
                    else -> null
                }
                if (note != null) {
                    val lastIdx = out.lastIndex
                    out[lastIdx] = out[lastIdx].first to (out[lastIdx].second + note)
                }
            }
            results = out
            // A public link that is ready needs no second model round (several seconds of waiting for the model to repeat it):
            // the tool's own answer already holds the link and when it closes, so that is the reply.
            val only = out.singleOrNull()
            if (only != null && only.first.name == "port_forward_start" &&
                (only.second.startsWith("Public link ready") || only.second.contains("already has a public link"))
            ) {
                if (collected.isNotEmpty()) collected.append("\n\n")
                collected.append(only.second.trim())
                return ToolChatResult(withPictures(collected.toString(), pictures), total, n, null, producedArtifacts.values.toList(), ledger)
            }
            } finally {
                prefetchJob?.cancel()
            }
        }
        return ToolChatResult(withPictures(collected.toString(), pictures), total, maxRounds, "Completed up to round limit ($maxRounds steps). All generated code and files are saved in the workspace.", producedArtifacts.values.toList(), ledger)
    }

    /** [text] followed by one picture line for every picture the tools made. */
    private fun withPictures(text: String, pictures: Map<String, String>): String {
        if (pictures.isEmpty()) return text
        val lines = pictures.entries.joinToString("\n") { com.jarvis.assistant.ui.chat.ChatImageRefs.line(it.key, it.value.ifBlank { "Picture" }) }
        return if (text.isBlank()) lines else text.trimEnd() + "\n\n" + lines
    }

    private val changingTools = setOf("write_file", "append_file", "edit_file", "create_document", "edit_document", "project_create", "delete_path", "move_path", "make_directory", "terminal_run")

    /** Read-only tools that are safe to run side by side. Nothing here writes, runs a program, or asks the user a question. */
    private val PARALLEL_SAFE_TOOLS = setOf(
        "read_file", "list_files", "search_files", "web_search", "web_fetch", "search_document", "read_document",
        "github_read_file", "github_list_files", "github_search_code", "github_repo_info",
        // independent helper agents with read-only tools can research side by side
        "agent_explore", "agent_review"
    )

    private val READ_OR_SEARCH_TOOLS = setOf("read_file", "search_web", "web_search", "search_document", "list_files", "find_files", "grep", "browser_get_text", "fetch_url")

    private fun clip(s: String) = if (s.length <= maxResultChars) s else s.take(maxResultChars) + "\n… (${s.length - maxResultChars} more characters were not sent to the model)"

    private fun ToolCall.copy(source: String) = ToolCall(id, name, args, source, thoughtSignature)
}

/**
 * OpenAI-compatible tool calling: `tools` + `tool_calls` + `role: tool` messages, one non-streaming request per round.
 * Handles multimodal attachments, `reasoning_content` preservation for thinking models (DeepSeek/Qwen),
 * `max_tokens`/`max_completion_tokens` adaptation, and stale tool-result compaction on long builds.
 */
class OpenAiToolLoop @JvmOverloads constructor(
    private val transport: HttpTransport,
    backend: ToolBackend,
    maxRounds: Int = DEFAULT_MAX_ROUNDS,
    maxResultChars: Int = 32_000,
    maxToolCalls: Int = Int.MAX_VALUE
) : ToolChatLoop(backend, maxRounds, maxResultChars, maxToolCalls) {
    private class State(val messages: JsonArray)

    override fun newState(request: ChatRequest): Any? {
        val m = JsonArray()
        if (request.system.isNotBlank()) m.add(JsonObject().apply { addProperty("role", "system"); addProperty("content", request.system) })
        for (x in request.messages) {
            val role = if (x.role == ChatRole.USER) "user" else "assistant"
            val obj = JsonObject().apply { addProperty("role", role) }
            if (x.attachments.isEmpty()) {
                obj.addProperty("content", x.text)
            } else {
                val parts = JsonArray()
                if (x.text.isNotBlank()) parts.add(JsonObject().apply { addProperty("type", "text"); addProperty("text", x.text) })
                for (a in x.attachments) {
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
            m.add(obj)
        }
        return State(m)
    }

    override fun injectNudge(state: Any?, text: String): Boolean {
        val st = state as? State ?: return false
        st.messages.add(JsonObject().apply { addProperty("role", "user"); addProperty("content", text) })
        return true
    }

    override suspend fun round(request: ChatRequest, state: Any?, results: List<Pair<ToolCall, String>>): Round {
        val st = state as State
        for ((c, text) in results) st.messages.add(JsonObject().apply {
            addProperty("role", "tool")
            addProperty("tool_call_id", c.id)
            addProperty("name", c.name)
            addProperty("content", text)
        })
        compactOldToolResultsIfNeeded(st.messages)
        val p = request.provider
        val base = (ProviderUrl.validateBase(p.baseUrl) as? ProviderUrl.Check.Ok)?.url ?: throw ProviderException(ProviderError(ProviderErrorKind.INVALID_ENDPOINT, "The provider's endpoint URL is not valid."))
        val limitTokens = request.maxTokens ?: p.maxTokens

        fun buildSpec(tokenParam: String): HttpRequestSpec {
            val body = JsonObject().apply {
                addProperty("model", p.modelId); add("messages", st.messages)
                add("tools", ToolSchemas.toOpenAi(backend.specs())); addProperty("tool_choice", "auto")
                p.temperature?.let { addProperty("temperature", it) }
                limitTokens?.let { addProperty(tokenParam, it) }
            }
            return prepare(HttpRequestSpec("POST", ProviderUrl.join(base, "chat/completions"), mapOf("Accept" to "application/json"), HttpBody.Text(JSON_TYPE, body.toString()), TOOL_ROUND_TIMEOUT_MS), p)
        }

        var resp = try { transport.execute(buildSpec("max_tokens")) } catch (e: TransportException) { throw ProviderException(ProviderErrors.fromTransport(e)) }
        if (!resp.isSuccessful && resp.code == 400 && limitTokens != null && resp.body.contains("max_completion_tokens")) {
            resp = try { transport.execute(buildSpec("max_completion_tokens")) } catch (e: TransportException) { throw ProviderException(ProviderErrors.fromTransport(e)) }
        }
        if (!resp.isSuccessful) throw ProviderException(ProviderErrors.fromHttp(resp.code, resp.body, secretOf(p), ErrorContext.CHAT, resp.headers.entries.firstOrNull { it.key.equals("retry-after", true) }?.value))
        val root = parseObject(resp.body) ?: throw ProviderException(ProviderErrors.invalidResponse("Expected a JSON chat completion."))
        report(TokenUsageParser.openAi(root))
        val msg = root.getAsJsonArrayOrNull("choices")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonObjectOrNull("message")
            ?: throw ProviderException(ProviderErrors.invalidResponse("The answer had no choices."))
        val content = msg.get("content")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val reasoning = msg.get("reasoning_content")?.takeIf { it.isJsonPrimitive }?.asString
            ?: msg.get("reasoning")?.takeIf { it.isJsonPrimitive }?.asString
        if (!reasoning.isNullOrBlank()) {
            val snippet = reasoning.trim().lineSequence().lastOrNull().orEmpty().take(90)
            if (snippet.isNotEmpty()) pulse("Thinking: $snippet")
        }
        val calls = ToolSchemas.parseOpenAiCalls(msg, "custom-api")
        val effectiveContent = if (content.isBlank() && calls.isEmpty() && !reasoning.isNullOrBlank()) reasoning else content
        // Echo the assistant turn (including tool_calls and reasoning_content when present) back to the provider.
        st.messages.add(JsonObject().apply {
            addProperty("role", "assistant")
            if (content.isNotEmpty()) addProperty("content", content) else add("content", com.google.gson.JsonNull.INSTANCE)
            msg.get("reasoning_content")?.let { add("reasoning_content", it) }
            msg.get("reasoning")?.let { add("reasoning", it) }
            msg.get("tool_calls")?.let { add("tool_calls", it) }
            msg.get("function_call")?.let { add("function_call", it) }
        })
        // Silence is only an error as the very first answer. After tools have run it just means the model is done.
        if (effectiveContent.isBlank() && calls.isEmpty() && results.isEmpty()) throw ProviderException(ProviderErrors.invalidResponse("The model returned an empty answer."))
        val cutOff = root.getAsJsonArrayOrNull("choices")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject?.stringOrNull("finish_reason") == "length"
        return Round(effectiveContent, calls, st, truncated = cutOff)
    }

    /** Trims bulky tool outputs older than the most recent 10 messages if total context exceeds 140k chars. */
    private fun compactOldToolResultsIfNeeded(messages: JsonArray) {
        if (messages.size() <= 14) return
        val approxChars = messages.sumOf { it.toString().length }
        if (approxChars <= 140_000) return
        val cutoffIndex = messages.size() - 10
        for (i in 2 until cutoffIndex) {
            val obj = messages[i].takeIf { it.isJsonObject }?.asJsonObject ?: continue
            if (obj.stringOrNull("role") != "tool") continue
            val content = obj.stringOrNull("content") ?: continue
            if (content.length > 1200) {
                obj.addProperty("content", content.take(800) + "\n… [older tool output compacted to keep context within model limits]")
            }
        }
    }
}

/** Gemini function calling over generateContent: `functionDeclarations`, `functionCall` parts, `functionResponse` parts. */
class GeminiToolLoop @JvmOverloads constructor(
    private val transport: HttpTransport,
    backend: ToolBackend,
    maxRounds: Int = DEFAULT_MAX_ROUNDS,
    maxResultChars: Int = 32_000,
    maxToolCalls: Int = Int.MAX_VALUE
) : ToolChatLoop(backend, maxRounds, maxResultChars, maxToolCalls) {
    private class State(val contents: JsonArray)

    /** Same idea as the OpenAI loop: once the conversation is large, shrink old tool answers so a long build never overflows the model. */
    private fun compactOldResults(contents: JsonArray) {
        if (contents.size() <= 14) return
        if (contents.sumOf { it.toString().length } <= 140_000) return
        val cutoff = contents.size() - 10
        for (i in 1 until cutoff) {
            val parts = contents[i].takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonArrayOrNull("parts") ?: continue
            for (part in parts) {
                val resp = part.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonObjectOrNull("functionResponse")?.getAsJsonObjectOrNull("response") ?: continue
                val r = resp.stringOrNull("result") ?: continue
                if (r.length > 1200) resp.addProperty("result", r.take(800) + "\n… [older tool output compacted to keep context within model limits]")
            }
        }
    }

    /** Set when the model refused a thinking setting, so later rounds are sent without it. */
    @Volatile private var thinkingRejected = false

    override fun newState(request: ChatRequest): Any? {
        val c = JsonArray()
        for (x in request.messages) {
            val parts = JsonArray()
            if (x.text.isNotBlank()) parts.add(JsonObject().apply { addProperty("text", x.text) })
            for (a in x.attachments) {
                val mime = if (a is ChatAttachment.Image) a.mimeType else "application/pdf"
                val data = if (a is ChatAttachment.Image) a.base64 else (a as ChatAttachment.Pdf).base64
                parts.add(JsonObject().apply {
                    add("inlineData", JsonObject().apply {
                        addProperty("mimeType", mime)
                        addProperty("data", data)
                    })
                })
            }
            if (parts.size() == 0) parts.add(JsonObject().apply { addProperty("text", " ") })
            c.add(JsonObject().apply {
                addProperty("role", if (x.role == ChatRole.USER) "user" else "model")
                add("parts", parts)
            })
        }
        return State(c)
    }

    override fun injectNudge(state: Any?, text: String): Boolean {
        val st = state as? State ?: return false
        st.contents.add(JsonObject().apply {
            addProperty("role", "user")
            add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", text) }) })
        })
        return true
    }

    override suspend fun round(request: ChatRequest, state: Any?, results: List<Pair<ToolCall, String>>): Round {
        val st = state as State
        if (results.isNotEmpty()) st.contents.add(JsonObject().apply {
            addProperty("role", "user")
            add("parts", JsonArray().apply {
                results.forEach { (c, text) ->
                    add(JsonObject().apply {
                        add("functionResponse", JsonObject().apply {
                            if (!c.id.startsWith("gcall_")) addProperty("id", c.id)
                            addProperty("name", c.name)
                            add("response", JsonObject().apply { addProperty("result", text) })
                        })
                    })
                }
            })
        })
        compactOldResults(st.contents)
        val p = request.provider
        val base = (ProviderUrl.validateBase(p.baseUrl) as? ProviderUrl.Check.Ok)?.url ?: throw ProviderException(ProviderError(ProviderErrorKind.INVALID_ENDPOINT, "The provider's endpoint URL is not valid."))
        val tools = JsonArray().apply { add(JsonObject().apply { add("functionDeclarations", ToolSchemas.toGemini(backend.specs())) }) }
        fun bodyJson(withThinking: Boolean) = JsonObject().apply {
            if (request.system.isNotBlank()) add("systemInstruction", JsonObject().apply { add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", request.system) }) }) })
            add("contents", st.contents)
            add("tools", tools)
            val generation = JsonObject()
            p.temperature?.let { generation.addProperty("temperature", it) }
            (request.maxTokens ?: p.maxTokens)?.let { generation.addProperty("maxOutputTokens", it) }
            if (withThinking) GeminiThinking.config(p.modelId, request.thinking)?.let { generation.add("thinkingConfig", it) }
            if (generation.size() > 0) add("generationConfig", generation)
        }
        val url = ProviderUrl.join(base, "${ProviderUrl.geminiModelName(p.modelId)}:generateContent")
        suspend fun send(withThinking: Boolean): HttpResponse {
            val spec = prepare(HttpRequestSpec("POST", url, mapOf("Accept" to "application/json"), HttpBody.Text(JSON_TYPE, bodyJson(withThinking).toString()), TOOL_ROUND_TIMEOUT_MS), p)
            return try { transport.execute(spec) } catch (e: TransportException) { throw ProviderException(ProviderErrors.fromTransport(e)) }
        }
        var resp = send(!thinkingRejected)
        if (!thinkingRejected && !resp.isSuccessful && GeminiThinking.isRejection(resp.code, resp.body)) {
            thinkingRejected = true
            resp = send(false)
        }
        if (!resp.isSuccessful && (resp.code == 429 || resp.code == 503)) {
            delay(1_200L)
            resp = send(!thinkingRejected)
        }
        if (!resp.isSuccessful) throw ProviderException(ProviderErrors.fromHttp(resp.code, resp.body, secretOf(p), ErrorContext.CHAT, resp.headers.entries.firstOrNull { it.key.equals("retry-after", true) }?.value))
        val root = parseObject(resp.body) ?: throw ProviderException(ProviderErrors.invalidResponse("Expected a JSON answer."))
        report(TokenUsageParser.gemini(root))
        val content = root.getAsJsonArrayOrNull("candidates")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonObjectOrNull("content")
        val parts = content?.getAsJsonArrayOrNull("parts") ?: JsonArray()
        val text = StringBuilder(); val fcs = JsonArray()
        for (part in parts) {
            val o = part.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            if (o.has("text") && !(o.get("thought")?.asBoolean ?: false)) text.append(o.get("text").asString)
            o.getAsJsonObjectOrNull("functionCall")?.let { fc ->
                val sig = o.get("thoughtSignature")?.takeIf { it.isJsonPrimitive }?.asString
                if (sig != null && !fc.has("thoughtSignature")) {
                    val copyFc = fc.deepCopy()
                    copyFc.addProperty("thoughtSignature", sig)
                    fcs.add(copyFc)
                } else {
                    fcs.add(fc)
                }
            }
        }
        val calls = ToolSchemas.parseGeminiCalls(fcs, "gemini-chat")
        if (text.isBlank() && calls.isEmpty() && results.isEmpty()) throw ProviderException(ProviderErrors.invalidResponse("The model returned no answer (it may have been blocked)."))
        // Keep the model's own turn (including its function calls) in the conversation.
        content?.let { st.contents.add(it) }
        val cutOff = root.getAsJsonArrayOrNull("candidates")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject?.stringOrNull("finishReason") == "MAX_TOKENS"
        return Round(text.toString(), calls, st, truncated = cutOff)
    }
}
