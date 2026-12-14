package com.jarvis.assistant.ui.chat

import com.jarvis.assistant.provider.ActivityStep
import com.jarvis.assistant.provider.OpStatus
import com.jarvis.assistant.provider.StepState
import com.jarvis.assistant.provider.TurnActivity

/** How one checklist row is drawn. There is no PENDING: only steps that really started are ever listed. */
enum class ChecklistMark { ACTIVE, DONE, FAILED }

/** The state of the whole job, used for the header of the live work panel. */
enum class ChecklistPhase { RUNNING, DONE, FAILED, INTERRUPTED }

data class ChecklistRow(
    val id: String,
    val label: String,
    val mark: ChecklistMark,
    /** The tool answered from its cache instead of running again. */
    val cached: Boolean,
    /** The raw tool name, kept so the view can label an opened step. Empty only for synthetic rows. */
    val tool: String = "",
    /** Language hint for the opened code block, e.g. "kotlin", "bash". */
    val language: String = "",
    /** The real code written or output returned by this step. Empty when the step produced nothing to show. */
    val detail: String = ""
)

data class ChecklistSummary(
    val phase: ChecklistPhase,
    val total: Int,
    val done: Int,
    val failed: Int,
    val active: Int,
    /** 0..100 only while the work itself reports progress; null otherwise. Never estimated from step counts. */
    val percent: Int?,
    val text: String
)

/**
 * Pure, Android-free presentation state for the live work checklist. Every row and number is read from
 * [TurnActivity] (the single source of truth written by the chat engine), so the list can never show a step
 * that did not start, a tick that did not happen, or a percentage nobody reported. Unit tested on the JVM.
 */
object ActivityChecklist {

    private const val MAX_TARGET_CHARS = 80
    private const val MAX_DETAIL_CHARS = 6000

    private val VERBS = mapOf(
        "write_file" to "Writing",
        "edit_file" to "Editing",
        "append_file" to "Appending to",
        "read_file" to "Reading",
        "terminal_run" to "Running",
        "make_directory" to "Creating folder",
        "delete_path" to "Deleting",
        "move_path" to "Moving",
        "create_document" to "Creating",
        "create_styled_pdf" to "Creating",
        "restyle_pdf" to "Restyling",
        "todo_write" to "Updating plan"
    )

    private val whitespace = Regex("\\s+")

    fun label(step: ActivityStep): String {
        val verb = VERBS[step.toolName] ?: humanize(step.toolName)
        val target = clean(step.target)
        return if (target.isEmpty()) verb else "$verb $target"
    }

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
            detail = detail(step)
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
        return ChecklistSummary(phase, rows.size, done, failed, active, percent, text(phase, rows.size, done, failed, active))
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
     * A step is ACTIVE only while its job is still running. A step left RUNNING inside a finished job settles the same
     * way the store settles it on finish: failed when the job failed or was interrupted, done otherwise.
     */
    private fun markOf(activity: TurnActivity, step: ActivityStep): ChecklistMark = when (step.state) {
        StepState.DONE -> ChecklistMark.DONE
        StepState.FAILED -> ChecklistMark.FAILED
        StepState.RUNNING -> when {
            activity.running -> ChecklistMark.ACTIVE
            activity.failed || activity.interrupted -> ChecklistMark.FAILED
            else -> ChecklistMark.DONE
        }
    }

    private fun clean(raw: String): String {
        val one = raw.replace(whitespace, " ").trim()
        return if (one.length <= MAX_TARGET_CHARS) one else one.take(MAX_TARGET_CHARS - 1).trimEnd() + "\u2026"
    }

    private fun cap(raw: String): String {
        if (raw.length <= MAX_DETAIL_CHARS) return raw
        return raw.take(MAX_DETAIL_CHARS).trimEnd() + "\n\u2026"
    }

    private fun humanize(toolName: String): String {
        val words = toolName.replace('_', ' ').trim()
        if (words.isEmpty()) return "Working"
        return words.replaceFirstChar { it.uppercase() }
    }
}
