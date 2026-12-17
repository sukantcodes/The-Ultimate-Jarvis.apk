package com.jarvis.assistant.ui.chat

import com.jarvis.assistant.provider.LiveWorkProgress

data class WorkStepCard(
    val id: String,
    val type: WorkActionType,
    val title: String,
    val status: WorkStepStatus,
    val codeSnippet: String? = null,
    /** What was asked of the tool (shown under "Request" when the row is opened). */
    val request: String? = null,
    /** What came back (shown under "Response"). */
    val response: String? = null,
    /** Human wording for the row, e.g. "Writing index.html" / "Wrote index.html". Falls back to [title]. */
    val humanLabel: String = "",
    /** Bare file name when this step touches a file (drives the file chips), else null. */
    val fileName: String? = null
) {
    /** The label a calm step row should show. */
    val displayLabel: String get() = humanLabel.ifBlank { title }
    val isFileStep: Boolean get() = !fileName.isNullOrBlank()
}

enum class WorkStepStatus { IN_PROGRESS, DONE, ERROR }

val LiveWorkProgress.stepName: String
    get() = if (target.isNotBlank()) {
        "${actionText.ifBlank { "Task" }}: $target"
    } else if (actionText.isNotBlank()) {
        actionText
    } else {
        "Working\u2026"
    }

val LiveWorkProgress.codeSnippet: String?
    get() = null

/** The status mark a work card is drawn with; mirrors [StepSubStatus] without inventing state. */
val WorkStepCard.subStatus: StepSubStatus
    get() = when (status) {
        WorkStepStatus.IN_PROGRESS ->
            if (type == WorkActionType.FILE_READ || type == WorkActionType.WEB_SEARCH) {
                StepSubStatus.VERIFYING
            } else {
                StepSubStatus.RUNNING
            }
        WorkStepStatus.DONE -> StepSubStatus.DONE
        WorkStepStatus.ERROR -> StepSubStatus.FAILED
    }

/** The real action behind a checklist row, so its mark can wear the action's theme colour. */
fun ChecklistRow.actionType(): WorkActionType = WorkActionType.resolve(language, label, tool)
