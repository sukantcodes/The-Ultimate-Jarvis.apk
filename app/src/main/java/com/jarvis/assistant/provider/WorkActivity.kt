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
    val mode: String = "develop"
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

    fun get(turnId: String): TurnActivity? = _all.value[turnId]

    fun begin(turnId: String, mode: String = "develop") {
        put(TurnActivity(turnId = turnId, startedAt = clock(), mode = mode))
    }

    /** A tool step started (isWriting = true) or finished (false). A finish settles the matching running step. */
    fun onStep(turnId: String, step: LiveToolStep) {
        val cur = get(turnId) ?: return
        if (!cur.running) return
        val steps = cur.steps.toMutableList()
        if (step.isWriting) {
            // A new step starting means any step still marked running was left behind; close it quietly.
            for (i in steps.indices) if (steps[i].state == StepState.RUNNING) steps[i] = steps[i].copy(state = StepState.DONE, opStatus = OpStatus.COMPLETED)
            val request = buildString {
                append(step.toolName).append(' ').append(step.target.take(300))
                if (step.toolName in WRITE_TOOLS && step.codeOrOutput.isNotBlank()) append("\n\n").append(step.codeOrOutput)
            }
            steps += ActivityStep("s${++seq}", step.toolName, step.target, step.language, StepState.RUNNING, request, opStatus = step.opStatus ?: OpStatus.RUNNING)
            val hasCode = step.codeOrOutput.isNotBlank() && (step.toolName in CODE_STREAM_TOOLS)
            put(cur.copy(
                steps = steps,
                liveCode = if (hasCode) step.codeOrOutput else cur.liveCode,
                liveCodeLanguage = if (hasCode) step.language else cur.liveCodeLanguage,
                liveCodeTarget = if (hasCode) step.target else cur.liveCodeTarget
            ))
            return
        } else {
            val idx = steps.indexOfLast { it.state == StepState.RUNNING && it.toolName == step.toolName && it.target == step.target }
            val resolvedOp = step.opStatus ?: if (step.failed) OpStatus.FAILED else OpStatus.COMPLETED
            if (idx >= 0) {
                val writes = step.toolName in WRITE_TOOLS || step.toolName in QUIET_TOOLS
                steps[idx] = steps[idx].copy(
                    state = if (step.failed) StepState.FAILED else StepState.DONE,
                    response = if (writes) (if (step.failed) "The tool reported an error." else null) else step.codeOrOutput,
                    opStatus = resolvedOp
                )
            } else if (step.opStatus == OpStatus.SKIPPED) {
                steps += ActivityStep(
                    id = "s${++seq}",
                    toolName = step.toolName,
                    target = step.target,
                    language = step.language,
                    state = StepState.DONE,
                    request = "${step.toolName} ${step.target.take(200)} (cached)",
                    response = step.codeOrOutput,
                    opStatus = OpStatus.SKIPPED
                )
            }
            val hasCode = !step.failed && step.codeOrOutput.isNotBlank() && (step.toolName in CODE_STREAM_TOOLS)
            put(cur.copy(
                steps = steps,
                liveCode = if (hasCode) step.codeOrOutput else cur.liveCode,
                liveCodeLanguage = if (hasCode) step.language else cur.liveCodeLanguage,
                liveCodeTarget = if (hasCode) step.target else cur.liveCodeTarget
            ))
            return
        }
    }

    fun setProgress(turnId: String, percent: Int) {
        val cur = get(turnId) ?: return
        if (!cur.running || cur.percent == percent) return
        put(cur.copy(percent = percent.coerceIn(0, 100)))
    }

    fun finish(turnId: String, failed: Boolean, interrupted: Boolean = false) {
        val cur = get(turnId) ?: return
        if (!cur.running) return
        val steps = cur.steps.map { if (it.state == StepState.RUNNING) it.copy(state = if (failed) StepState.FAILED else StepState.DONE) else it }
        put(cur.copy(endedAt = clock(), failed = failed, interrupted = interrupted, steps = steps, percent = -1))
    }

    private fun put(a: TurnActivity) {
        val map = LinkedHashMap(_all.value)
        map.remove(a.turnId)
        map[a.turnId] = a
        while (map.size > maxTurns) map.remove(map.keys.first())
        _all.value = map
    }

    private companion object {
        val WRITE_TOOLS = setOf("write_file", "edit_file")
        val QUIET_TOOLS = setOf("make_directory", "delete_path", "move_path")
        val CODE_STREAM_TOOLS = setOf("write_file", "edit_file", "append_file", "create_document", "terminal_run")
    }
}
