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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Large builds need many steps, but the cap must be reachable: 120 model rounds is far beyond a real build. */
const val DEFAULT_MAX_ROUNDS = 120

/** Default total tool calls per turn when the task profile does not set a tighter budget. */
const val DEFAULT_MAX_TOOL_CALLS = 500

/** Most calls accepted from a single model round; the rest are refused with an error to the model. */
const val MAX_CALLS_PER_ROUND = 32

/** Wall-clock cap for one tool-loop turn with no user-chosen time budget. */
const val MAX_LOOP_WALL_MS = 2 * 60 * 60_000L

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
    private val maxResultChars: Int = 8_000,
    private val maxToolCalls: Int = DEFAULT_MAX_TOOL_CALLS
) {
    protected abstract suspend fun round(request: ChatRequest, state: Any?, results: List<Pair<ToolCall, String>>): Round
    protected abstract fun newState(request: ChatRequest): Any?
    /** [truncated] is true when the provider cut the answer off at its own output limit, so the work is not complete. */
    protected class Round(
        val text: String,
        val calls: List<ToolCall>,
        val state: Any?,
        val truncated: Boolean = false,
        /** Provider safety/content block reason; the turn paused unfinished, never a success. */
        val blockedReason: String? = null
    )

    /** Adds a reminder as a user message for the next round. Returns false when this protocol can not. */
    protected open fun injectNudge(state: Any?, text: String): Boolean = false

    /** Set by the engine so the user can steer a running task. */
    var steering: SteeringBox? = null

    protected fun applySteering(state: Any?) {
        steering?.drain()?.forEach { injectNudge(state, "Message from the user while you work: $it") }
    }

    /** Receives the provider's own token count for every answer it sends back, including answers that are then retried. */
    var onUsage: ((TokenUsage) -> Unit)? = null

    /** Optional heartbeat / live progress callback invoked on every round, thinking trace, or tool progress update. */
    var onHeartbeat: ((String?) -> Unit)? = null

    /** Optional streaming text delta callback so Develop/Debug mode shows words as they arrive. */
    var onStreamDelta: ((String) -> Unit)? = null

    /** Enables SSE streaming during tool rounds with automatic non-streaming fallback before emission. */
    @Volatile var streamEnabled: Boolean = false

    /** Compact goal/constraint reminder re-injected every 5 rounds and after compaction. */
    @Volatile var focusReminder: String? = null

    /** Model-window-scaled compaction threshold in chars (replaces fixed 140k limit). */
    @Volatile var compactThresholdChars: Int = 100_000

    /** Optional directory where oversized tool outputs are saved in full instead of lost on clip. */
    @Volatile var spilloverDir: java.io.File? = null

    /** Optional queue drain for mid-work user steering messages injected before the next round. */
    var pendingSteeringProvider: (() -> List<String>)? = null

    /** Set to true when compaction shrinks old tool results so the next round re-injects [focusReminder]. */
    @Volatile protected var justCompacted: Boolean = false

    /** Optional strict wall-clock completion deadline set by the user's selected time card. */
    @Volatile var deadlineMs: Long? = null
    @Volatile var startedAtMs: Long = 0L
    @Volatile var budgetMinutes: Int? = null
    private var spillCounter = 0

    protected fun report(usage: TokenUsage?) {
        if (usage != null) onUsage?.invoke(usage)
    }

    protected fun pulse(message: String? = null) {
        onHeartbeat?.invoke(message)
    }

    protected fun emitStreamDelta(delta: String) {
        if (delta.isNotEmpty()) onStreamDelta?.invoke(delta)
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
        val pictures = LinkedHashMap<String, String>()
        val producedArtifacts = LinkedHashMap<String, ToolArtifact>()
        var wrapUpWarned = false
        var finalGraceTriggered = false
        var nudges = 0
        val loopStartedAt = System.currentTimeMillis()
        for (n in 1..maxRounds) {
            currentCoroutineContext().ensureActive()
            val hardDeadline = deadlineMs
            val nowPre = System.currentTimeMillis()
            if (hardDeadline != null && finalGraceTriggered && nowPre >= hardDeadline + 35_000L) {
                return ToolChatResult(withPictures(collected.toString(), pictures), total, n - 1, null, producedArtifacts.values.toList(), ledger)
            }
            if (hardDeadline == null && nowPre - loopStartedAt > MAX_LOOP_WALL_MS) {
                return ToolChatResult(
                    withPictures(collected.toString(), pictures), total, n - 1,
                    "I reached the overall time limit for one task (${MAX_LOOP_WALL_MS / 60_000L} minutes) and paused safely so your progress is kept.",
                    producedArtifacts.values.toList(), ledger
                )
            }
            // Drain mid-work user steering messages and inject before the next model round.
            val pendingSteering = runCatching { pendingSteeringProvider?.invoke().orEmpty() }.getOrDefault(emptyList())
            if (pendingSteering.isNotEmpty()) {
                val steerBlock = "[USER STEERING UPDATE — ADJUST YOUR PLAN IMMEDIATELY]\n" +
                    pendingSteering.joinToString("\n") { "- $it" }
                if (injectNudge(state, steerBlock)) {
                    onActivity("Applying your mid-work update…")
                }
            }
            // Re-inject compact focus anchor every 5 rounds or right after context compaction so direction never drifts.
            val reminder = focusReminder
            if (!reminder.isNullOrBlank() && ((n > 1 && (n - 1) % 5 == 0) || justCompacted)) {
                justCompacted = false
                injectNudge(state, reminder)
            }
            pulse(null)
            val r: Round = withHeartbeat { round(request, state, results) }
            pulse(null)
            state = r.state
            if (r.calls.isEmpty() && !r.truncated && r.blockedReason == null &&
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
            // A safety/content block mid-task is NOT success: keep the work, say why, offer resume
            // (the engine turns stoppedEarly into a Continue offer). Calls in a blocked round do not run.
            if (r.blockedReason != null) {
                return ToolChatResult(
                    withPictures(collected.toString(), pictures), total, n,
                    "The provider stopped this task (${r.blockedReason}), so the work is not finished. Everything done so far is kept.",
                    producedArtifacts.values.toList(), ledger
                )
            }
            if (r.truncated) {
                return ToolChatResult(
                    withPictures(collected.toString(), pictures), total, n,
                    "The model's answer was cut off by the provider's output limit, so the work is not finished.",
                    producedArtifacts.values.toList(), ledger
                )
            }
            // A message that arrived during the last round still gets an answer.
            if (r.calls.isEmpty() && n < maxRounds && steering?.closeIfEmpty() == false) {
                results = emptyList()
                continue
            }
            if (r.calls.isEmpty()) {
                return ToolChatResult(withPictures(collected.toString(), pictures), total, n, null, producedArtifacts.values.toList(), ledger)
            }

            // Normalise ONCE at entry: aliases (rm -> delete_path, search_web -> web_search) are
            // resolved before dedup, ledger, budget, parallel-safety and every other guard below,
            // so no guard can be bypassed (or wrongly triggered) by a raw alias name.
            val specsByName = backend.specs().associateBy { it.name }
            val roundCalls = r.calls.map {
                com.jarvis.assistant.agent.ToolCallRepair.repair(it.copy(source = source), specsByName.values.toList())
            }

            // ---- Plan the whole round before executing anything. ----
            // Budget, repeat guard, within-round dedup, validation and the ledger all decide here;
            // only a planned Execute call may be prefetched. A call after a state-changing call in
            // the same round defers its ledger decision until its turn, so it sees the new state.
            class Plan(
                val call: ToolCall,
                val target: String,
                val content: String,
                val lang: String,
                var pre: PreExecutionDecision?,
                val deferredLedger: Boolean,
                val immediateText: String?,
                val immediateFailed: Boolean,
                val immediateStatus: OpStatus?,
                val duplicateOf: Int
            )
            val plans = ArrayList<Plan>()
            val firstPlanByKey = HashMap<String, Int>()
            var earlierChanging = false
            var budgetExhausted = false
            for ((index, c) in roundCalls.withIndex()) {
                val target = targetOf(c)
                val content = contentOf(c)
                val lang = langOf(c, target)
                var immediate: String? = null
                var immediateFailed = true
                var immediateStatus: OpStatus? = OpStatus.FAILED
                var duplicateOf = -1
                if (index >= MAX_CALLS_PER_ROUND || total >= maxToolCalls) {
                    budgetExhausted = true
                    immediate = "Error: the tool-call budget for this task was reached ($maxToolCalls tool calls, max $MAX_CALLS_PER_ROUND per round); this call was not executed."
                } else {
                    total++
                    val key = c.name + "\u0000" + c.args.toString()
                    val times = (seen[key] ?: 0) + 1
                    seen[key] = times
                    val firstIdx = firstPlanByKey[key]
                    when {
                        times > 2 -> immediate =
                            "Error: this exact call was already made $times times with the same arguments. Do not repeat it; answer with what you have or try something different."
                        firstIdx != null -> duplicateOf = firstIdx
                        else -> {
                            val spec = specsByName[c.name]
                            val problems = when {
                                spec == null -> listOf(
                                    "there is no tool named \"${c.name}\". Closest tools: " +
                                        com.jarvis.assistant.agent.ToolCallRepair.suggestions(c.name, specsByName.keys).joinToString(", ")
                                )
                                else -> com.jarvis.assistant.agent.ToolCallRepair.validate(spec, c.args)
                            }
                            if (problems.isNotEmpty()) {
                                immediate = "Error: invalid call to ${c.name}: ${problems.joinToString("; ")}. Fix the arguments and call again; nothing was executed."
                            } else if (deadlineMs != null && System.currentTimeMillis() >= deadlineMs!! && c.name in READ_OR_SEARCH_TOOLS) {
                                immediate = "STRICT TIME BUDGET REACHED: Skipped exploratory call '${c.name}'. Immediately finalize any remaining deliverable with write_file/create_document/deliver_file/preview_start and present the finished result now."
                                immediateFailed = false
                                immediateStatus = OpStatus.SKIPPED
                            }
                        }
                    }
                    if (immediate == null && duplicateOf < 0) firstPlanByKey[key] = index
                }
                val deferred = immediate == null && duplicateOf < 0 && earlierChanging
                val pre = if (immediate == null && duplicateOf < 0 && !deferred) {
                    ledger.beforeExecute(c.name, c.args, target)
                } else null
                plans += Plan(c, target, content, lang, pre, deferred, immediate, immediateFailed, immediateStatus, duplicateOf)
                if (immediate == null && duplicateOf < 0 && c.name in changingTools) earlierChanging = true
            }

            // ---- Prefetch only planned, validated, deduped, ledger-cleared parallel-safe calls. ----
            // Keyed by plan index, never by provider call id (ids repeat within/across rounds).
            val prefetched = HashMap<Int, kotlinx.coroutines.Deferred<ToolResult>>()
            var prefetchJob: kotlinx.coroutines.CompletableJob? = null
            if (plans.size > 1) {
                val ctx = currentCoroutineContext()
                val job = kotlinx.coroutines.SupervisorJob(ctx[kotlinx.coroutines.Job])
                prefetchJob = job
                val scope = kotlinx.coroutines.CoroutineScope(ctx.minusKey(kotlinx.coroutines.Job) + kotlinx.coroutines.Dispatchers.IO + job)
                // Plan index, not provider call id, identifies a worker (ids can repeat).
                val parallelWorkers = plans.withIndex().filter { it.value.call.name == "agent_worker" }.let { ws ->
                    if (ws.size < 2) emptySet<String>() else com.jarvis.assistant.agent.PathClaims.parallelIds(
                        ws.map { w ->
                            w.index.toString() to (w.value.call.args.getAsJsonArray("files")?.mapNotNull { runCatching { it.asString }.getOrNull() }.orEmpty())
                        }
                    )
                }
                for ((index, plan) in plans.withIndex()) {
                    val c = plan.call
                    if (plan.pre is PreExecutionDecision.Execute &&
                        (c.name in PARALLEL_SAFE_TOOLS || index.toString() in parallelWorkers)
                    ) {
                        prefetched[index] = scope.async { backend.execute(c) }
                    }
                }
            }

            val out = ArrayList<Pair<ToolCall, String>>()
            try {
                for ((index, plan) in plans.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val c = plan.call
                    if (plan.immediateText != null) {
                        onStep(LiveToolStep(c.name, plan.target, plan.lang, plan.immediateText, isWriting = false, n, maxRounds, failed = plan.immediateFailed, opStatus = plan.immediateStatus))
                        if (plan.immediateFailed) onActivity("${c.name} not run")
                        out += c to clip(plan.immediateText)
                        continue
                    }
                    if (plan.duplicateOf >= 0) {
                        val firstText = out.getOrNull(plan.duplicateOf)?.second
                            ?: "Error: duplicate call was not executed."
                        onStep(LiveToolStep(c.name, plan.target, plan.lang, firstText, isWriting = false, n, maxRounds, failed = false, opStatus = OpStatus.SKIPPED))
                        onActivity("Reused duplicate ${c.name} (${plan.target})")
                        out += c to firstText
                        continue
                    }
                    val pre = plan.pre ?: ledger.beforeExecute(c.name, c.args, plan.target).also { plan.pre = it }
                    when (pre) {
                        is PreExecutionDecision.ReuseCached -> {
                            val caption = (c.args.get("prompt") ?: c.args.get("instruction"))?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
                            pre.record.cachedArtifacts.forEach { art ->
                                producedArtifacts[art.path] = art
                                if (art.mime.startsWith("image/")) pictures[art.path] = caption
                            }
                            onStep(LiveToolStep(c.name, plan.target, plan.lang, pre.message, isWriting = false, n, maxRounds, failed = false, opStatus = OpStatus.SKIPPED))
                            onActivity("Reused verified ${c.name} (${plan.target})")
                            out += c to clip(pre.message)
                            continue
                        }
                        is PreExecutionDecision.BlockRepeat -> {
                            onStep(LiveToolStep(c.name, plan.target, plan.lang, pre.reason, isWriting = false, n, maxRounds, failed = true, opStatus = OpStatus.FAILED))
                            onActivity("Stopped repeat: ${c.name}")
                            out += c to clip("Error: ${pre.reason}")
                            continue
                        }
                        is PreExecutionDecision.Execute -> Unit
                    }

                    onStep(LiveToolStep(c.name, plan.target, plan.lang, plan.content, isWriting = true, n, maxRounds, opStatus = pre.status))
                    val activityStart = activityStartOf(c, plan.target)
                    val activityLabel = if (c.name == "write_file") "Using write_file: Creating ${plan.target}…" else activityStart
                    onActivity(activityLabel)
                    pulse(activityLabel)

                    val res = try {
                        withHeartbeat { prefetched[index]?.await() ?: backend.execute(c) }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ToolResult.Error("${e.javaClass.simpleName}: ${e.message?.take(300)}")
                    }
                    ledger.recordOutcome(pre.opKey, c.name, plan.target, res)
                    pulse(null)
                    if (res is ToolResult.Ok) {
                        val caption = (c.args.get("prompt") ?: c.args.get("instruction"))?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
                        res.artifacts.forEach { art ->
                            producedArtifacts[art.path] = art
                            if (art.mime.startsWith("image/")) pictures[art.path] = caption
                        }
                    }
                    val finalOutput = when (c.name) {
                        "todo_write" -> plan.content
                        "agent_explore", "agent_plan", "agent_debug", "agent_security", "agent_custom", "agent_custom_writer", "agent_team" -> res.text
                        "terminal_run" -> "$ ${plan.target}\n${res.text}"
                        "web_search" -> "Query: ${plan.target}\n\n${res.text}"
                        "read_file" -> res.text
                        "edit_file" -> if (plan.content.isNotBlank()) plan.content else res.text
                        "create_document" -> if (plan.content.isNotBlank() && plan.content.length <= 24_000) plan.content else res.text
                        else -> plan.content
                    }
                    onStep(LiveToolStep(c.name, plan.target, plan.lang, finalOutput, isWriting = false, n, maxRounds, failed = !res.isOk, opStatus = if (res.isOk) OpStatus.COMPLETED else OpStatus.FAILED))
                    // A failed/refused tool must never report a "done" activity line.
                    onActivity(if (res.isOk) activityDoneOf(c, plan.target) else "${c.name} failed: ${plan.target}")
                    out += c to clip(res.text)
                    // After a state change, re-reading is legitimate again; but the changing call
                    // itself keeps its repeat count, so write/read/write/read cannot loop forever.
                    if (res.isOk && c.name in changingTools) {
                        seen.keys.removeAll { key -> key.substringBefore('\u0000') in READ_OR_SEARCH_TOOLS || key.substringBefore('\u0000') in PARALLEL_SAFE_TOOLS }
                    }
                }
            } finally {
                prefetchJob?.cancel()
            }
            if (budgetExhausted) {
                return ToolChatResult(
                    withPictures(collected.toString(), pictures), total, n,
                    "I reached the tool-call budget for this kind of task ($maxToolCalls tool calls) and stopped safely so your progress is kept.",
                    producedArtifacts.values.toList(), ledger
                )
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
            val only = out.singleOrNull()
            if (only != null && only.first.name == "port_forward_start" &&
                (only.second.startsWith("Public link ready") || only.second.contains("already has a public link"))
            ) {
                if (collected.isNotEmpty()) collected.append("\n\n")
                collected.append(only.second.trim())
                return ToolChatResult(withPictures(collected.toString(), pictures), total, n, null, producedArtifacts.values.toList(), ledger)
            }
        }
        return ToolChatResult(withPictures(collected.toString(), pictures), total, maxRounds, "Completed up to round limit ($maxRounds steps). All generated code and files are saved in the workspace.", producedArtifacts.values.toList(), ledger)
    }

    /** Pulses the heartbeat every 15s while [block] runs, capped so a hung phase still goes quiet. */
    private suspend fun <T> withHeartbeat(block: suspend () -> T): T = kotlinx.coroutines.coroutineScope {
        val ticker = launch {
            val capAt = System.currentTimeMillis() + TOOL_ROUND_TIMEOUT_MS + 60_000L
            while (isActive && System.currentTimeMillis() < capAt) {
                delay(15_000L)
                pulse(null)
            }
        }
        try {
            block()
        } finally {
            ticker.cancel()
        }
    }

    private fun stringArg(c: ToolCall, key: String): String? =
        c.args.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun targetOf(c: ToolCall): String = when (c.name) {
        "write_file", "append_file", "read_file", "edit_file", "delete_path", "create_document", "edit_document", "review_document", "read_document", "create_presentation" ->
            stringArg(c, "path") ?: "file"
        "project_create", "project_check", "preview_start" -> stringArg(c, "name") ?: c.name
        "todo_write" -> "Plan"
        "terminal_run" -> stringArg(c, "command") ?: "terminal"
        "make_directory" -> stringArg(c, "path") ?: "folder"
        "web_search" -> stringArg(c, "query") ?: "web search"
        else -> c.name
    }

    private fun contentOf(c: ToolCall): String = when (c.name) {
        "write_file", "append_file", "create_document" -> stringArg(c, "content").orEmpty()
        "edit_file" -> stringArg(c, "replacement") ?: stringArg(c, "new_text") ?: stringArg(c, "content").orEmpty()
        "todo_write" -> com.jarvis.assistant.agent.TodoBoard.render(
            com.jarvis.assistant.agent.TodoBoard.parse(
                c.args.getAsJsonArray("todos")?.mapNotNull { runCatching { it.asString }.getOrNull() }.orEmpty()
            )
        )
        "agent_explore" -> "Helper agent: " + stringArg(c, "task").orEmpty().take(200)
        "terminal_run" -> "$ ${targetOf(c)}"
        "web_search" -> "Searching: ${targetOf(c)}…"
        "read_file" -> "Reading ${targetOf(c)}…"
        else -> ""
    }

    private fun langOf(c: ToolCall, target: String): String = when (c.name) {
        "todo_write" -> "todo"
        "terminal_run" -> "terminal"
        "web_search" -> "search"
        "read_file" -> "read"
        "edit_file" -> target.substringAfterLast('.', "edit").takeIf { it.isNotBlank() } ?: "edit"
        else -> target.substringAfterLast('.', "code")
    }

    private fun activityStartOf(c: ToolCall, target: String): String = when (c.name) {
        "write_file" -> "Creating $target…"
        "create_document" -> "Generating $target…"
        "edit_document" -> "Editing $target…"
        "review_document" -> "Checking $target for mistakes…"
        "append_file" -> "Adding to $target…"
        "edit_file" -> "Editing $target…"
        "project_check" -> "Checking $target…"
        "preview_start" -> "Starting preview for $target…"
        "terminal_run" -> "Terminal: $target…"
        "web_search" -> "Searching web: $target…"
        "todo_write" -> "Updating the plan…"
        "agent_explore" -> "Helper agent is researching…"
        "read_file" -> "Reading $target…"
        else -> "Using ${c.name}…"
    }

    private fun activityDoneOf(c: ToolCall, target: String): String = when (c.name) {
        "write_file", "create_document" -> "Created $target"
        "edit_file", "edit_document" -> "Updated $target"
        "review_document" -> "Checked $target"
        "project_check" -> "Checked $target"
        "terminal_run" -> "Finished: $target"
        "web_search" -> "Retrieved: $target"
        "todo_write" -> "Plan updated"
        "agent_explore" -> "Helper agent finished"
        "read_file" -> "Read: $target"
        else -> "${c.name} finished"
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
        "agent_explore", "agent_review", "agent_plan", "agent_debug", "agent_security", "agent_custom"
    )

    private val READ_OR_SEARCH_TOOLS = setOf("read_file", "web_search", "search_document", "list_files", "search_files", "browser_read_page", "web_fetch")

    private fun clip(s: String): String {
        if (s.length <= maxResultChars) return s
        val dir = spilloverDir
        val savedPath = if (dir != null) {
            runCatching {
                dir.mkdirs()
                val f = java.io.File(dir, "tool_out_${++spillCounter}.txt")
                f.writeText(s)
                f.absolutePath
            }.getOrNull()
        } else null
        val headChars = (maxResultChars * 0.72).toInt().coerceAtLeast(200)
        val tailChars = (maxResultChars - headChars).coerceAtLeast(0)
        val omitted = (s.length - headChars - tailChars).coerceAtLeast(0)
        val body = if (tailChars > 0) {
            s.take(headChars) + "\n… ($omitted more characters were not sent to the model)\n" + s.takeLast(tailChars)
        } else {
            s.take(headChars) + "\n… ($omitted more characters were not sent to the model)"
        }
        return if (savedPath != null) "$body\n[Full output saved to $savedPath — read specific ranges if needed.]" else body
    }

    private fun ToolCall.copy(source: String) = ToolCall(id, name, args, source, thoughtSignature)
}

/**
 * OpenAI-compatible tool calling: `tools` + `tool_calls` + `role: tool` messages.
 * Supports SSE streaming (`stream: true` + tool_calls delta aggregation) with automatic fallback
 * to a single non-streaming completion when a gateway rejects streaming before emitting text.
 */
class OpenAiToolLoop @JvmOverloads constructor(
    private val transport: HttpTransport,
    backend: ToolBackend,
    maxRounds: Int = DEFAULT_MAX_ROUNDS,
    maxResultChars: Int = 8_000,
    maxToolCalls: Int = DEFAULT_MAX_TOOL_CALLS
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
        applySteering(st)
        if (compactOldToolResultsIfNeeded(st.messages)) justCompacted = true
        val p = request.provider
        val base = (ProviderUrl.validateBase(p.baseUrl) as? ProviderUrl.Check.Ok)?.url ?: throw ProviderException(ProviderError(ProviderErrorKind.INVALID_ENDPOINT, "The provider's endpoint URL is not valid."))
        val limitTokens = request.maxTokens ?: p.maxTokens

        fun buildSpec(tokenParam: String, stream: Boolean, includeUsage: Boolean): HttpRequestSpec {
            val body = JsonObject().apply {
                addProperty("model", p.modelId); add("messages", st.messages)
                add("tools", ToolSchemas.toOpenAi(backend.specs())); addProperty("tool_choice", "auto")
                p.temperature?.let { addProperty("temperature", it) }
                limitTokens?.let { addProperty(tokenParam, it) }
                if (stream) {
                    addProperty("stream", true)
                    if (includeUsage) add("stream_options", JsonObject().apply { addProperty("include_usage", true) })
                }
            }
            val accept = if (stream) "text/event-stream" else "application/json"
            return prepare(HttpRequestSpec("POST", ProviderUrl.join(base, "chat/completions"), mapOf("Accept" to accept), HttpBody.Text(JSON_TYPE, body.toString()), TOOL_ROUND_TIMEOUT_MS), p)
        }

        if (streamEnabled) {
            val streamed = tryStreamRound(request, st, results, ::buildSpec)
            if (streamed != null) return streamed
        }

        var resp = try { transport.execute(buildSpec("max_tokens", false, false)) } catch (e: TransportException) { throw ProviderException(ProviderErrors.fromTransport(e)) }
        if (!resp.isSuccessful && resp.code == 400 && limitTokens != null && resp.body.contains("max_completion_tokens")) {
            resp = try { transport.execute(buildSpec("max_completion_tokens", false, false)) } catch (e: TransportException) { throw ProviderException(ProviderErrors.fromTransport(e)) }
        }
        if (!resp.isSuccessful) throw ProviderException(ProviderErrors.fromHttp(resp.code, resp.body, secretOf(p), ErrorContext.CHAT, resp.headers.entries.firstOrNull { it.key.equals("retry-after", true) }?.value))
        val root = parseObject(resp.body) ?: throw ProviderException(ProviderErrors.invalidResponse("Expected a JSON chat completion."))
        return finishFromJsonObject(root, st, results)
    }

    private suspend fun tryStreamRound(
        request: ChatRequest,
        st: State,
        results: List<Pair<ToolCall, String>>,
        buildSpec: (String, Boolean, Boolean) -> HttpRequestSpec
    ): Round? {
        val p = request.provider
        val textBuf = StringBuilder()
        val reasoningBuf = StringBuilder()
        val rawOther = StringBuilder()
        val streamedCalls = sortedMapOf<Int, Pair<Array<String>, StringBuilder>>()
        val sseBuf = StringBuilder()
        var finishReason: String? = null
        var usage: TokenUsage? = null
        var emittedAny = false
        var tokenParam = "max_tokens"
        var includeUsage = true

        suspend fun flush() {
            if (sseBuf.isEmpty()) return
            val payload = sseBuf.toString().trim()
            sseBuf.setLength(0)
            if (payload.isEmpty() || payload == "[DONE]") return
            val obj = parseObject(payload) ?: return
            if (obj.has("error") && !obj.get("error").isJsonNull) {
                throw ProviderException(ProviderErrors.fromHttp(400, payload, secretOf(p), ErrorContext.CHAT))
            }
            TokenUsageParser.openAi(obj)?.let { usage = it }
            val choice = obj.getAsJsonArrayOrNull("choices")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return
            choice.stringOrNull("finish_reason")?.let { if (it.isNotBlank()) finishReason = it }
            val delta = choice.getAsJsonObjectOrNull("delta") ?: return
            val rPiece = delta.stringOrNull("reasoning_content") ?: delta.stringOrNull("reasoning")
            if (!rPiece.isNullOrEmpty() && reasoningBuf.length < 120_000) {
                reasoningBuf.append(rPiece.take(120_000 - reasoningBuf.length))
                val snippet = reasoningBuf.toString().trim().lineSequence().lastOrNull().orEmpty().take(90)
                if (snippet.isNotEmpty()) pulse("Thinking: $snippet")
            }
            delta.getAsJsonArrayOrNull("tool_calls")?.forEach { e ->
                val o = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val idx = o.get("index")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: streamedCalls.size
                val slot = streamedCalls.getOrPut(idx) { arrayOf("", "") to StringBuilder() }
                o.stringOrNull("id")?.let { if (it.isNotBlank()) slot.first[0] = it }
                val fn = o.getAsJsonObjectOrNull("function")
                fn?.stringOrNull("name")?.let { if (it.isNotBlank()) slot.first[1] += it }
                fn?.stringOrNull("arguments")?.let { slot.second.append(it) }
            }
            val piece = delta.stringOrNull("content")
            if (!piece.isNullOrEmpty()) {
                emittedAny = true
                textBuf.append(piece)
                emitStreamDelta(piece)
            }
        }

        while (true) {
            try {
                transport.streamLines(buildSpec(tokenParam, true, includeUsage)).collect { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) { flush(); return@collect }
                    if (trimmed.startsWith(":") || trimmed.startsWith("event:") || trimmed.startsWith("id:") || trimmed.startsWith("retry:")) return@collect
                    if (!trimmed.startsWith("data:")) {
                        if (rawOther.length < 200_000) rawOther.append(trimmed.take(200_000 - rawOther.length))
                        return@collect
                    }
                    val part = trimmed.removePrefix("data:").trimStart()
                    if (sseBuf.isNotEmpty()) sseBuf.append('\n')
                    sseBuf.append(part)
                    if (part == "[DONE]" || (sseBuf.startsWith("{") && part.endsWith("}") && parseObject(sseBuf.toString()) != null)) {
                        flush()
                    }
                }
                flush()
                break
            } catch (e: HttpStatusException) {
                if (tokenParam == "max_tokens" && !emittedAny && e.code == 400 && e.body.contains("max_completion_tokens")) {
                    tokenParam = "max_completion_tokens"; continue
                }
                if (includeUsage && !emittedAny && (e.code == 400 || e.code == 422) &&
                    (e.body.contains("stream_options", true) || e.body.contains("include_usage", true))
                ) {
                    includeUsage = false; continue
                }
                if (!emittedAny && streamedCalls.isEmpty()) return null // graceful fallback to non-streaming
                throw ProviderException(ProviderErrors.fromHttp(e.code, e.body, secretOf(p), ErrorContext.CHAT, e.retryAfter))
            } catch (e: TransportException) {
                if (!emittedAny && streamedCalls.isEmpty()) return null
                throw ProviderException(ProviderErrors.fromTransport(e))
            }
        }

        // Gateway ignored stream=true and replied with plain JSON.
        if (!emittedAny && streamedCalls.isEmpty() && rawOther.isNotBlank()) {
            val whole = parseObject(rawOther.toString()) ?: return null
            return finishFromJsonObject(whole, st, results)
        }
        report(usage)
        val synthMsg = JsonObject().apply {
            addProperty("role", "assistant")
            val contentStr = textBuf.toString()
            if (contentStr.isNotEmpty()) addProperty("content", contentStr) else add("content", com.google.gson.JsonNull.INSTANCE)
            if (reasoningBuf.isNotEmpty()) addProperty("reasoning_content", reasoningBuf.toString())
            if (streamedCalls.isNotEmpty()) {
                val arr = JsonArray()
                streamedCalls.values.forEach { (meta, argsBuf) ->
                    arr.add(JsonObject().apply {
                        addProperty("id", meta[0].ifBlank { "call_${System.nanoTime()}" })
                        addProperty("type", "function")
                        add("function", JsonObject().apply {
                            addProperty("name", meta[1])
                            addProperty("arguments", argsBuf.toString())
                        })
                    })
                }
                add("tool_calls", arr)
            }
        }
        val calls = ToolSchemas.parseOpenAiCalls(synthMsg, "custom-api-stream")
            .map { com.jarvis.assistant.agent.ToolCallRepair.repair(it, backend.specs()) }
        synthMsg.getAsJsonArrayOrNull("tool_calls")?.forEachIndexed { i, e ->
            val fn = e.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonObjectOrNull("function")
            if (fn != null && i < calls.size) fn.addProperty("name", calls[i].name)
        }
        st.messages.add(synthMsg)
        val contentStr = textBuf.toString()
        val effectiveContent = if (contentStr.isBlank() && calls.isEmpty() && reasoningBuf.isNotEmpty()) reasoningBuf.toString() else contentStr
        val blocked = if (finishReason == "content_filter") "the provider's content filter blocked the answer (content_filter)" else null
        if (effectiveContent.isBlank() && calls.isEmpty() && results.isEmpty() && blocked == null) return null
        return Round(effectiveContent, calls, st, truncated = finishReason == "length", blockedReason = blocked)
    }

    private fun finishFromJsonObject(root: JsonObject, st: State, results: List<Pair<ToolCall, String>>): Round {
        report(TokenUsageParser.openAi(root))
        val msg = root.getAsJsonArrayOrNull("choices")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonObjectOrNull("message")
            ?: throw ProviderException(ProviderErrors.invalidResponse("The answer had no choices."))
        fun strField(o: JsonObject, key: String): String? =
            o.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        val content = strField(msg, "content").orEmpty()
        val reasoning = strField(msg, "reasoning_content") ?: strField(msg, "reasoning")
        val refusal = strField(msg, "refusal")
        if (!reasoning.isNullOrBlank()) {
            val snippet = reasoning.trim().lineSequence().lastOrNull().orEmpty().take(90)
            if (snippet.isNotEmpty()) pulse("Thinking: $snippet")
        }
        val calls = ToolSchemas.parseOpenAiCalls(msg, "custom-api")
            .map { com.jarvis.assistant.agent.ToolCallRepair.repair(it, backend.specs()) }
        msg.getAsJsonArrayOrNull("tool_calls")?.let { arr ->
            arr.forEachIndexed { i, e ->
                val fn = e.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonObjectOrNull("function")
                if (fn != null && i < calls.size) fn.addProperty("name", calls[i].name)
            }
        }
        msg.getAsJsonObjectOrNull("function_call")?.let { fn ->
            calls.firstOrNull()?.let { fn.addProperty("name", it.name) }
        }
        val effectiveContent = if (content.isBlank() && calls.isEmpty() && !reasoning.isNullOrBlank()) reasoning else content
        st.messages.add(JsonObject().apply {
            addProperty("role", "assistant")
            if (content.isNotEmpty()) addProperty("content", content) else add("content", com.google.gson.JsonNull.INSTANCE)
            msg.get("reasoning_content")?.let { add("reasoning_content", it) }
            msg.get("reasoning")?.let { add("reasoning", it) }
            msg.get("tool_calls")?.let { add("tool_calls", it) }
            msg.get("function_call")?.let { add("function_call", it) }
        })
        val finishReason = root.getAsJsonArrayOrNull("choices")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject?.stringOrNull("finish_reason")
        val blocked = when {
            finishReason == "content_filter" -> "the provider's content filter blocked the answer (content_filter)"
            !refusal.isNullOrBlank() -> "the model refused to continue: ${refusal.take(200)}"
            else -> null
        }
        if (effectiveContent.isBlank() && calls.isEmpty() && results.isEmpty() && blocked == null) throw ProviderException(ProviderErrors.invalidResponse("The model returned an empty answer."))
        return Round(effectiveContent, calls, st, truncated = finishReason == "length", blockedReason = blocked)
    }

    /** Trims bulky tool outputs older than the most recent 10 messages when total context passes [compactThresholdChars]. */
    private fun compactOldToolResultsIfNeeded(messages: JsonArray): Boolean {
        if (messages.size() <= 14) return false
        val approxChars = messages.sumOf { it.toString().length }
        if (approxChars <= compactThresholdChars) return false
        val cutoffIndex = messages.size() - 10
        var compacted = false
        for (i in 2 until cutoffIndex) {
            val obj = messages[i].takeIf { it.isJsonObject }?.asJsonObject ?: continue
            if (obj.stringOrNull("role") != "tool") continue
            val content = obj.stringOrNull("content") ?: continue
            if (content.length > 1000) {
                obj.addProperty("content", content.take(650) + "\n… [older tool output compacted to keep context within model limits]")
                compacted = true
            }
        }
        return compacted
    }
}

/** Gemini function calling over generateContent / streamGenerateContent: `functionDeclarations`, `functionCall` parts, `functionResponse` parts. */
class GeminiToolLoop @JvmOverloads constructor(
    private val transport: HttpTransport,
    backend: ToolBackend,
    maxRounds: Int = DEFAULT_MAX_ROUNDS,
    maxResultChars: Int = 8_000,
    maxToolCalls: Int = DEFAULT_MAX_TOOL_CALLS
) : ToolChatLoop(backend, maxRounds, maxResultChars, maxToolCalls) {
    private class State(val contents: JsonArray)

    private fun compactOldResults(contents: JsonArray): Boolean {
        if (contents.size() <= 14) return false
        if (contents.sumOf { it.toString().length } <= compactThresholdChars) return false
        val cutoff = contents.size() - 10
        var compacted = false
        for (i in 1 until cutoff) {
            val parts = contents[i].takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonArrayOrNull("parts") ?: continue
            for (part in parts) {
                val resp = part.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonObjectOrNull("functionResponse")?.getAsJsonObjectOrNull("response") ?: continue
                val r = resp.stringOrNull("result") ?: continue
                if (r.length > 1000) {
                    resp.addProperty("result", r.take(650) + "\n… [older tool output compacted to keep context within model limits]")
                    compacted = true
                }
            }
        }
        return compacted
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
        applySteering(st)
        if (compactOldResults(st.contents)) justCompacted = true
        val p = request.provider
        val base = (ProviderUrl.validateBase(p.baseUrl) as? ProviderUrl.Check.Ok)?.url ?: throw ProviderException(ProviderError(ProviderErrorKind.INVALID_ENDPOINT, "The provider's endpoint URL is not valid."))
        val tools = JsonArray().apply { add(JsonObject().apply { add("functionDeclarations", ToolSchemas.toGemini(backend.specs())) }) }
        fun bodyJson(withThinking: Boolean) = JsonObject().apply {
            if (request.system.isNotBlank()) add("systemInstruction", JsonObject().apply { add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", request.system) }) }) })
            add("contents", st.contents)
            add("tools", tools)
            val generation = JsonObject()
            if (!com.jarvis.assistant.study.ai.GeminiModels.usesDeprecatedSamplingParams(p.modelId)) {
                p.temperature?.let { generation.addProperty("temperature", it) }
            }
            (request.maxTokens ?: p.maxTokens)?.let { generation.addProperty("maxOutputTokens", it) }
            if (withThinking) GeminiThinking.config(p.modelId, request.thinking)?.let { generation.add("thinkingConfig", it) }
            if (generation.size() > 0) add("generationConfig", generation)
        }
        if (streamEnabled) {
            val streamed = tryStreamGeminiRound(base, p, st, results, ::bodyJson)
            if (streamed != null) return streamed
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
        val candidate = root.getAsJsonArrayOrNull("candidates")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
        val content = candidate?.getAsJsonObjectOrNull("content")
        val parts = content?.getAsJsonArrayOrNull("parts") ?: JsonArray()
        val text = StringBuilder(); val fcs = JsonArray()
        for (part in parts) {
            val o = part.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val partText = o.get("text")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            if (partText != null && o.get("thought")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean != true) text.append(partText)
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
            .map { com.jarvis.assistant.agent.ToolCallRepair.repair(it, backend.specs()) }
        var callIndex = 0
        content?.getAsJsonArrayOrNull("parts")?.forEach { part ->
            val fc = part.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonObjectOrNull("functionCall")
            if (fc != null && callIndex < calls.size) {
                fc.addProperty("name", calls[callIndex].name)
                callIndex++
            }
        }
        val finishReason = candidate?.stringOrNull("finishReason")
        val blockReason = root.getAsJsonObjectOrNull("promptFeedback")?.stringOrNull("blockReason")
        val blocked = when {
            !blockReason.isNullOrBlank() -> "the provider blocked the request ($blockReason)"
            finishReason != null && finishReason !in setOf("STOP", "MAX_TOKENS", "FINISH_REASON_UNSPECIFIED") ->
                "the provider stopped the answer ($finishReason)"
            else -> null
        }
        if (text.isBlank() && calls.isEmpty() && results.isEmpty() && blocked == null) throw ProviderException(ProviderErrors.invalidResponse("The model returned no answer (it may have been blocked)."))
        content?.let { st.contents.add(it) }
        return Round(text.toString(), calls, st, truncated = finishReason == "MAX_TOKENS", blockedReason = blocked)
    }

    private suspend fun tryStreamGeminiRound(
        base: String,
        p: ResolvedProvider,
        st: State,
        results: List<Pair<ToolCall, String>>,
        bodyJson: (Boolean) -> JsonObject
    ): Round? {
        val url = ProviderUrl.join(base, "${ProviderUrl.geminiModelName(p.modelId)}:streamGenerateContent") + "?alt=sse"
        val text = StringBuilder()
        val fcs = JsonArray()
        val rawParts = JsonArray()
        var finishReason: String? = null
        var blockReason: String? = null
        var usage: TokenUsage? = null
        var emittedAny = false

        try {
            val spec = prepare(HttpRequestSpec("POST", url, mapOf("Accept" to "text/event-stream"), HttpBody.Text(JSON_TYPE, bodyJson(!thinkingRejected).toString()), TOOL_ROUND_TIMEOUT_MS), p)
            transport.streamLines(spec).collect { line ->
                val trimmed = line.trim()
                if (!trimmed.startsWith("data:")) return@collect
                val payload = trimmed.removePrefix("data:").trim()
                if (payload.isEmpty() || payload == "[DONE]") return@collect
                val obj = parseObject(payload) ?: return@collect
                if (obj.has("error") && !obj.get("error").isJsonNull) {
                    throw ProviderException(ProviderErrors.fromHttp(400, payload, secretOf(p), ErrorContext.CHAT))
                }
                TokenUsageParser.gemini(obj)?.let { usage = it }
                obj.getAsJsonObjectOrNull("promptFeedback")?.stringOrNull("blockReason")?.let { blockReason = it }
                val cand = obj.getAsJsonArrayOrNull("candidates")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return@collect
                cand.stringOrNull("finishReason")?.let { if (it.isNotBlank()) finishReason = it }
                cand.getAsJsonObjectOrNull("content")?.getAsJsonArrayOrNull("parts")?.forEach { part ->
                    val o = part.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                    rawParts.add(o.deepCopy())
                    val partText = o.stringOrNull("text")
                    if (partText != null && o.boolOrNull("thought") != true) {
                        text.append(partText)
                        emittedAny = true
                        emitStreamDelta(partText)
                    }
                    o.getAsJsonObjectOrNull("functionCall")?.let { fc ->
                        val sig = o.stringOrNull("thoughtSignature")
                        if (sig != null && !fc.has("thoughtSignature")) {
                            val copyFc = fc.deepCopy()
                            copyFc.addProperty("thoughtSignature", sig)
                            fcs.add(copyFc)
                        } else fcs.add(fc)
                    }
                }
            }
        } catch (e: HttpStatusException) {
            if (!thinkingRejected && GeminiThinking.isRejection(e.code, e.body)) thinkingRejected = true
            if (!emittedAny && fcs.size() == 0) return null
            throw ProviderException(ProviderErrors.fromHttp(e.code, e.body, secretOf(p), ErrorContext.CHAT, e.retryAfter))
        } catch (e: TransportException) {
            if (!emittedAny && fcs.size() == 0) return null
            throw ProviderException(ProviderErrors.fromTransport(e))
        }

        report(usage)
        val calls = ToolSchemas.parseGeminiCalls(fcs, "gemini-chat-stream")
            .map { com.jarvis.assistant.agent.ToolCallRepair.repair(it, backend.specs()) }
        var callIndex = 0
        rawParts.forEach { part ->
            val fc = part.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonObjectOrNull("functionCall")
            if (fc != null && callIndex < calls.size) {
                fc.addProperty("name", calls[callIndex].name)
                callIndex++
            }
        }
        val blocked = when {
            !blockReason.isNullOrBlank() -> "the provider blocked the request ($blockReason)"
            finishReason != null && finishReason !in setOf("STOP", "MAX_TOKENS", "FINISH_REASON_UNSPECIFIED") ->
                "the provider stopped the answer ($finishReason)"
            else -> null
        }
        if (text.isBlank() && calls.isEmpty() && results.isEmpty() && blocked == null) return null
        if (rawParts.size() > 0) {
            st.contents.add(JsonObject().apply {
                addProperty("role", "model")
                add("parts", rawParts)
            })
        }
        return Round(text.toString(), calls, st, truncated = finishReason == "MAX_TOKENS", blockedReason = blocked)
    }
}
