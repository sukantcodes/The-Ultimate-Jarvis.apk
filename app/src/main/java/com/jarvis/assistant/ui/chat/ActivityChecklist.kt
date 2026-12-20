package com.jarvis.assistant.ui.chat

import com.jarvis.assistant.provider.ActivityStep
import com.jarvis.assistant.provider.OpStatus
import com.jarvis.assistant.provider.StepState
import com.jarvis.assistant.provider.TurnActivity
import com.jarvis.assistant.provider.currentActionLabel
import com.jarvis.assistant.provider.fileName
import com.jarvis.assistant.provider.filesTouched
import com.jarvis.assistant.provider.humanLabel
import com.jarvis.assistant.provider.isFileStep

/** How one checklist row is drawn. There is no PENDING: only steps that really started are ever listed. */
enum class ChecklistMark { ACTIVE, DONE, FAILED }

/** The state of the whole job, used for the header of the live work panel. */
enum class ChecklistPhase { RUNNING, DONE, FAILED, INTERRUPTED }

data class ChecklistRow(
    val id: String,
    /** Human wording from the engine contract, e.g. "Writing index.html" / "Wrote index.html". */
    val label: String,
    val mark: ChecklistMark,
    /** The tool answered from its cache instead of running again. */
    val cached: Boolean,
    /** The raw tool name, kept so the view can label an opened step. Empty only for synthetic rows. */
    val tool: String = "",
    /** Language hint for the opened code block, e.g. "kotlin", "bash". */
    val language: String = "",
    /** The real code written or output returned by this step. Empty when the step produced nothing to show. */
    val detail: String = "",
    /** Bare file name when this step touches a file (drives the file chips), else null. */
    val fileName: String? = null,
    /** True when this step creates/edits/reads a file. */
    val isFile: Boolean = false
)

data class ChecklistSummary(
    val phase: ChecklistPhase,
    val total: Int,
    val done: Int,
    val failed: Int,
    val active: Int,
    /** 0..100 only while the work itself reports progress; null otherwise. Never estimated from step counts. */
    val percent: Int?,
    val text: String,
    /** What Jarvis is doing right now, e.g. "Writing index.html". Empty when nothing is running. */
    val currentAction: String = "",
    /** Files touched so far, in first-touch order, for the live file chips. */
    val files: List<String> = emptyList(),
    /** Engine phase wording (e.g. planning/creating/checking), empty when unreported. */
    val phaseLabel: String = "",
    /** The turn's goal in the user's words, empty when unreported. */
    val goal: String = ""
)

/**
 * Pure, Android-free presentation state for the live work checklist. Every row and number is read from
 * [TurnActivity] (the single source of truth written by the chat engine), so the list can never show a step
 * that did not start, a tick that did not happen, or a percentage nobody reported. Unit tested on the JVM.
 */
object ActivityChecklist {

    private const val MAX_LABEL_CHARS = 92
    private const val MAX_DETAIL_CHARS = 6000

    /** Tools whose real job is checking work that already exists, so a live one is honestly "verifying". */
    private val VERIFYING_TOOLS = setOf(
        "project_check", "terminal_run", "read_file", "read_document", "search_files",
        "search_document", "inspect_archive", "compare_documents", "agent_review"
    )

    private val whitespace = Regex("\\s+")

    /** Human label for one step, straight from the provider contract, tidied to one short line. */
    fun label(step: ActivityStep): String = clean(step.humanLabel())

    /**
     * The real code or output to reveal when a step is opened. Prefers the tool's response; for write tools the
     * engine embeds the written code in the request after a blank line, so that body is used instead. Never
     * fabricated: an empty string means the step genuinely had nothing to show.
     */
    fun detail(step: ActivityStep): String {
        val response = step.response?.trim().orEmpty()
        if (response.isNotEmpty()) return cap(response)
        val request = step.request
        val split = request.indexOf("\n\n")
        val body = if (split >= 0) request.substring(split + 2).trim() else ""
        return cap(body)
    }

    /** One row per real step, in the order the steps started. */
    fun rows(activity: TurnActivity): List<ChecklistRow> = activity.steps.map { step ->
        ChecklistRow(
            id = step.id,
            label = label(step),
            mark = markOf(activity, step),
            cached = step.opStatus == OpStatus.SKIPPED,
            tool = step.toolName,
            language = step.language,
            detail = detail(step),
            fileName = step.fileName()?.takeIf { it.isNotBlank() },
            isFile = step.isFileStep()
        )
    }

    fun phase(activity: TurnActivity): ChecklistPhase = when {
        activity.running -> ChecklistPhase.RUNNING
        activity.interrupted -> ChecklistPhase.INTERRUPTED
        activity.failed -> ChecklistPhase.FAILED
        else -> ChecklistPhase.DONE
    }

    fun summary(activity: TurnActivity): ChecklistSummary {
        val rows = rows(activity)
        val done = rows.count { it.mark == ChecklistMark.DONE }
        val failed = rows.count { it.mark == ChecklistMark.FAILED }
        val active = rows.count { it.mark == ChecklistMark.ACTIVE }
        val phase = phase(activity)
        val percent = if (activity.running && activity.percent in 0..100) activity.percent else null
        return ChecklistSummary(
            phase = phase,
            total = rows.size,
            done = done,
            failed = failed,
            active = active,
            percent = percent,
            text = text(phase, rows.size, done, failed, active),
            currentAction = if (activity.running) clean(activity.currentActionLabel()) else "",
            files = activity.filesTouched().filter { it.isNotBlank() }.distinct(),
            phaseLabel = activity.phase.trim(),
            goal = activity.goal.trim()
        )
    }

    /**
     * The status mark for one row, derived only from real state: a checking tool that is live is
     * VERIFYING, a failed step inside a job that kept going is RECOVERING (the engine moved on and is
     * still working), and nothing here invents a pending step that never started.
     */
    fun subStatus(row: ChecklistRow, phase: ChecklistPhase): StepSubStatus = when (row.mark) {
        ChecklistMark.DONE -> StepSubStatus.DONE
        ChecklistMark.FAILED ->
            if (phase == ChecklistPhase.RUNNING) StepSubStatus.RECOVERING else StepSubStatus.FAILED
        ChecklistMark.ACTIVE ->
            if (row.tool in VERIFYING_TOOLS) StepSubStatus.VERIFYING else StepSubStatus.RUNNING
    }

    private fun text(phase: ChecklistPhase, total: Int, done: Int, failed: Int, active: Int): String {
        if (total == 0) return if (phase == ChecklistPhase.RUNNING) "Starting" else "No steps"
        val parts = ArrayList<String>(3)
        if (phase == ChecklistPhase.RUNNING) {
            if (done > 0) parts += "$done done"
            if (active > 0) parts += "$active running"
        } else {
            parts += "$done of $total done"
        }
        if (failed > 0) parts += "$failed failed"
        return parts.joinToString(" \u00B7 ")
    }

    /**
     * A step is ACTIVE only while its job is still running. A step left RUNNING (or INTERRUPTED)
     * inside a finished job never reported success, so it is FAILED, never DONE.
     */
    private fun markOf(activity: TurnActivity, step: ActivityStep): ChecklistMark = when (step.state) {
        StepState.DONE -> if (step.opStatus == OpStatus.FAILED) ChecklistMark.FAILED else ChecklistMark.DONE
        StepState.FAILED, StepState.INTERRUPTED -> ChecklistMark.FAILED
        // Still RUNNING inside a finished job means it never reported success: failed, not done.
        StepState.RUNNING -> if (activity.running) ChecklistMark.ACTIVE else ChecklistMark.FAILED
    }

    private fun clean(raw: String): String {
        val one = raw.replace(whitespace, " ").trim()
        return if (one.length <= MAX_LABEL_CHARS) one else one.take(MAX_LABEL_CHARS - 1).trimEnd() + "\u2026"
    }

    private fun cap(raw: String): String {
        if (raw.length <= MAX_DETAIL_CHARS) return raw
        return raw.take(MAX_DETAIL_CHARS).trimEnd() + "\n\u2026"
    }
}
