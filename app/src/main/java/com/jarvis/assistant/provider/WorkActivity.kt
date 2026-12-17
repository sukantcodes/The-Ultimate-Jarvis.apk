package com.jarvis.assistant.provider

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class StepState { RUNNING, DONE, FAILED }

/** One thing Jarvis did while answering: a tool call with what was asked of it and what came back. */
data class ActivityStep(
    val id: String,
    val toolName: String,
    val target: String,
    val language: String,
    val state: StepState,
    val request: String,
    val response: String? = null,
    val opStatus: OpStatus? = null
)

/** Everything Jarvis did for one chat turn. The ChatBox draws this inside that turn's message. */
data class TurnActivity(
    val turnId: String,
    val startedAt: Long,
    val endedAt: Long = 0L,
    val steps: List<ActivityStep> = emptyList(),
    /** 0..100 while the work reports progress, -1 when it does not. */
    val percent: Int = -1,
    val failed: Boolean = false,
    /** The job stopped part-way (time, limit, stall or Stop) and can be continued; it is not finished or delivered. */
    val interrupted: Boolean = false,
    val liveCode: String = "",
    val liveCodeLanguage: String = "",
    val liveCodeTarget: String = "",
    /** The ChatBox mode this turn was asked in (ask, code, debug or develop); picks the work animation. */
    val mode: String = "develop",
    /**
     * What Jarvis is doing between tool steps, in plain words ("Planning…", a thinking snippet, "Wrote
     * index.html"). Empty while a tool step is running, because that step's label says it better, and
     * cleared when the turn ends. Read it through [currentActionLabel] rather than directly.
     */
    val phase: String = "",
    /** The user's request for this turn, trimmed to a short summary; empty when it is not known. */
    val goal: String = ""
) {
    val running: Boolean get() = endedAt == 0L
    fun elapsedMs(now: Long): Long = ((if (endedAt > 0L) endedAt else now) - startedAt).coerceAtLeast(0L)
}

/**
 * Keeps the live activity of the latest chat turns. It has no Android code so it can be unit tested; the chat engine
 * writes to it and the ChatBox only reads it.
 */
class WorkActivityStore(private val clock: () -> Long = System::currentTimeMillis, private val maxTurns: Int = 40) {
    private val _all = MutableStateFlow<Map<String, TurnActivity>>(emptyMap())
    val all: StateFlow<Map<String, TurnActivity>> = _all.asStateFlow()

    private var seq = 0

    /**
     * Steps, phases and progress arrive from different threads (tool loop, heartbeat, watchdog), so every
     * write is serialised: a phase update can never overwrite a step that landed at the same moment.
     */
    private val lock = Any()

    fun get(turnId: String): TurnActivity? = _all.value[turnId]

    /** Starts a turn. [goal] is the user's request, kept as a short summary for the live work surface. */
    fun begin(turnId: String, mode: String = "develop", goal: String = "") {
        synchronized(lock) {
            put(
                TurnActivity(
                    turnId = turnId,
                    startedAt = clock(),
                    mode = mode,
                    phase = defaultPhaseForMode(mode),
                    goal = cleanActivityText(goal, MAX_GOAL_CHARS)
                )
            )
        }
    }

    /**
     * Says what Jarvis is doing between tool steps ("Planning the website…", a thinking snippet).
     * Identical repeats, unknown turns and finished turns are ignored, so callers may report freely
     * without spamming the UI; an empty [phase] clears it back to the mode default.
     */
    fun setPhase(turnId: String, phase: String) {
        synchronized(lock) {
            val cur = get(turnId) ?: return
            if (!cur.running) return
            val clean = cleanActivityText(phase, MAX_PHASE_CHARS)
            if (cur.phase == clean) return
            put(cur.copy(phase = clean))
        }
    }

    /**
     * A tool step started (isWriting = true) or finished (false). A finish settles the matching running
     * step; a finish with no matching start (the structured fallback executor and a blocked repeat only
     * ever report the finish) is recorded as a completed step instead of being dropped, so every file
     * that was really written shows up. Starting a step clears the phase: the step's own label
     * ("Writing index.html") is the current action until it finishes.
     */
    fun onStep(turnId: String, step: LiveToolStep) {
        synchronized(lock) {
            val cur = get(turnId) ?: return
            if (!cur.running) return
            val steps = cur.steps.toMutableList()
            if (step.isWriting) {
                // A new step starting means any step still marked running was left behind; close it quietly.
                for (i in steps.indices) if (steps[i].state == StepState.RUNNING) steps[i] = steps[i].copy(state = StepState.DONE, opStatus = OpStatus.COMPLETED)
                steps += ActivityStep(
                    id = "s${++seq}",
                    toolName = step.toolName,
                    target = step.target,
                    language = step.language,
                    state = StepState.RUNNING,
                    request = requestText(step),
                    opStatus = step.opStatus ?: OpStatus.RUNNING
                )
                val hasCode = step.codeOrOutput.isNotBlank() && (step.toolName in CODE_STREAM_TOOLS)
                put(cur.copy(
                    steps = steps,
                    phase = "",
                    liveCode = if (hasCode) step.codeOrOutput else cur.liveCode,
                    liveCodeLanguage = if (hasCode) step.language else cur.liveCodeLanguage,
                    liveCodeTarget = if (hasCode) step.target else cur.liveCodeTarget
                ))
                return
            }
            val idx = steps.indexOfLast { it.state == StepState.RUNNING && it.toolName == step.toolName && it.target == step.target }
            val resolvedOp = step.opStatus ?: if (step.failed) OpStatus.FAILED else OpStatus.COMPLETED
            // A write's content already lives in the step request (and the live code view); echoing it
            // again as the response would only duplicate it, and on failure it would hide the error.
            val writes = step.toolName in WRITE_TOOLS || step.toolName in QUIET_TOOLS
            val response = if (writes) (if (step.failed) "The tool reported an error." else null) else step.codeOrOutput
            if (idx >= 0) {
                steps[idx] = steps[idx].copy(
                    state = if (step.failed) StepState.FAILED else StepState.DONE,
                    response = response,
                    opStatus = resolvedOp
                )
            } else {
                val cached = step.opStatus == OpStatus.SKIPPED
                steps += ActivityStep(
                    id = "s${++seq}",
                    toolName = step.toolName,
                    target = step.target,
                    language = step.language,
                    state = if (step.failed) StepState.FAILED else StepState.DONE,
                    request = requestText(step) + if (cached) " (cached)" else "",
                    response = if (cached) step.codeOrOutput else response,
                    opStatus = resolvedOp
                )
            }
            val hasCode = !step.failed && step.codeOrOutput.isNotBlank() && (step.toolName in CODE_STREAM_TOOLS)
            put(cur.copy(
                steps = steps,
                liveCode = if (hasCode) step.codeOrOutput else cur.liveCode,
                liveCodeLanguage = if (hasCode) step.language else cur.liveCodeLanguage,
                liveCodeTarget = if (hasCode) step.target else cur.liveCodeTarget
            ))
        }
    }

    /** "tool target", with the written content after a blank line for file writes so it can be shown. */
    private fun requestText(step: LiveToolStep): String = buildString {
        append(step.toolName).append(' ').append(step.target.take(300))
        if (step.toolName in WRITE_TOOLS && step.codeOrOutput.isNotBlank()) append("\n\n").append(step.codeOrOutput)
    }

    fun setProgress(turnId: String, percent: Int) {
        synchronized(lock) {
            val cur = get(turnId) ?: return
            if (!cur.running || cur.percent == percent) return
            put(cur.copy(percent = percent.coerceIn(0, 100)))
        }
    }

    fun finish(turnId: String, failed: Boolean, interrupted: Boolean = false) {
        synchronized(lock) {
            val cur = get(turnId) ?: return
            if (!cur.running) return
            val steps = cur.steps.map { if (it.state == StepState.RUNNING) it.copy(state = if (failed) StepState.FAILED else StepState.DONE) else it }
            put(cur.copy(endedAt = clock(), failed = failed, interrupted = interrupted, steps = steps, percent = -1, phase = ""))
        }
    }

    private fun put(a: TurnActivity) {
        val map = LinkedHashMap(_all.value)
        map.remove(a.turnId)
        map[a.turnId] = a
        while (map.size > maxTurns) map.remove(map.keys.first())
        _all.value = map
    }

    private companion object {
        const val MAX_PHASE_CHARS = 120
        const val MAX_GOAL_CHARS = 120

        /**
         * Tools whose content is the file being written: it is kept in the step request and never echoed
         * back as the response. Appending to a file and creating a document write a file exactly like
         * write_file does, so they are treated the same way.
         */
        val WRITE_TOOLS = setOf("write_file", "edit_file", "append_file", "create_document")
        val QUIET_TOOLS = setOf("make_directory", "delete_path", "move_path")
        val CODE_STREAM_TOOLS = setOf("write_file", "edit_file", "append_file", "create_document", "terminal_run")
    }
}

/** One clean line of at most [maxChars]: whitespace collapsed, then capped with an ellipsis. */
private fun cleanActivityText(raw: String, maxChars: Int): String {
    val one = raw.replace(Regex("\\s+"), " ").trim()
    return if (one.length <= maxChars) one else one.take(maxChars - 1).trimEnd() + "…"
}
