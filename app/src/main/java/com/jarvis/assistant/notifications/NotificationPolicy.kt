package com.jarvis.assistant.notifications

import java.util.Locale

/** User setting controlling which work events JARVIS may notify about. */
enum class WorkNotificationMode(val label: String, val subtitle: String) {
    BIG_WORK_ONLY(
        label = "Big work only",
        subtitle = "Only websites, games, apps, long background builds, and items needing your action"
    ),
    EVERYTHING(
        label = "Everything",
        subtitle = "Notify for background work and completions (still silent while viewing ChatBox)"
    ),
    OFF(
        label = "Off",
        subtitle = "No work or completion notifications (alarms and chosen reminders still fire)"
    );

    companion object {
        fun fromName(raw: String?): WorkNotificationMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: BIG_WORK_ONLY
    }
}

enum class WorkEventType {
    PROGRESS,
    COMPLETE,
    FAILURE,
    PAUSED,
    NEEDS_ACTION
}

enum class WorkNotificationAction {
    SILENT,
    QUIET_PROGRESS,
    COMPLETE_BIG,
    NEEDS_ACTION
}

data class WorkEventInput(
    val mode: WorkNotificationMode,
    val appInForeground: Boolean,
    val chatVisible: Boolean,
    val eventType: WorkEventType,
    val elapsedMs: Long = 0L,
    val producedDeliverable: Boolean = false,
    val explicitBackgroundTask: Boolean = false,
    val requiresUserAction: Boolean = false,
    val autoRetrying: Boolean = false,
    val lastAlertSentMs: Long = 0L,
    val nowMs: Long = 0L
)

data class WorkNotificationDecision(
    val action: WorkNotificationAction,
    /** Whether the notification is allowed to play sound/vibration/heads-up (respects 2-min cooldown). */
    val alerting: Boolean = false,
    val reason: String = ""
)

/**
 * Single pure-Kotlin decision engine for JARVIS work notifications (Section H).
 * Shared extension point for Section J proactive incoming-call decisions (Rule 22).
 */
object NotificationPolicy {
    enum class WorkSize { SMALL, BIG }

    /** Background work running at least 60s qualifies as big work. */
    const val BIG_WORK_MIN_MS = 60_000L

    /** At most one alerting (sound/vibration/heads-up) work notification per 2 minutes. */
    const val ALERT_COOLDOWN_MS = 120_000L

    private val DELIVERABLE_PATTERN = Regex(
        "\\b(website|web\\s*app|webapp|site|game|android\\s*app|apk|application|pdf|pptx|presentation|slides|report|document|spreadsheet|xlsx|docx|zip|archive|build|bundle|video|project)\\b",
        RegexOption.IGNORE_CASE
    )

    private val ACTION_REQUIRED_PATTERN = Regex(
        "\\b(approval|approve|permission|login|sign\\s*in|payment|pay|confirm|decision|blocked|retry\\s+needed|api\\s*key|quota|expired|unblock)\\b",
        RegexOption.IGNORE_CASE
    )

    fun isBigWork(
        elapsedMs: Long,
        producedDeliverable: Boolean,
        explicitBackgroundTask: Boolean
    ): Boolean = producedDeliverable || explicitBackgroundTask || elapsedMs >= BIG_WORK_MIN_MS

    fun looksLikeDeliverable(title: String, target: String, actionText: String): Boolean {
        val text = "$title $target $actionText"
        return DELIVERABLE_PATTERN.containsMatchIn(text)
    }

    fun looksLikeActionRequired(vararg parts: String): Boolean =
        parts.any { it.isNotBlank() && ACTION_REQUIRED_PATTERN.containsMatchIn(it) }

    fun cleanTitle(rawTitle: String, eventType: WorkEventType, producedDeliverable: Boolean): String {
        val clean = rawTitle
            .replace(Regex("^J\\.A\\.R\\.V\\.I\\.S\\s*//\\s*", RegexOption.IGNORE_CASE), "")
            .replace("✓", "")
            .trim()
            .take(80)
        return when (eventType) {
            WorkEventType.COMPLETE -> when {
                clean.isNotBlank() && clean.lowercase(Locale.ROOT).contains("website") -> "Website ready"
                clean.isNotBlank() && clean.lowercase(Locale.ROOT).contains("game") -> "Game build finished"
                clean.isNotBlank() && clean.lowercase(Locale.ROOT).contains("pdf") -> "Document ready"
                clean.isNotBlank() -> clean
                producedDeliverable -> "Deliverable ready"
                else -> "Task finished"
            }
            WorkEventType.NEEDS_ACTION -> clean.ifBlank { "Needs your attention" }
            WorkEventType.FAILURE -> clean.ifBlank { "Task needs attention" }
            WorkEventType.PAUSED -> clean.ifBlank { "Task paused" }
            WorkEventType.PROGRESS -> clean.ifBlank { "Working in background" }
        }
    }

    fun decide(input: WorkEventInput): WorkNotificationDecision {
        if (input.mode == WorkNotificationMode.OFF) {
            return WorkNotificationDecision(WorkNotificationAction.SILENT, false, "notifications_off")
        }
        // Absolute foreground suppression when the user is looking right at ChatBox.
        if (input.appInForeground && input.chatVisible) {
            return WorkNotificationDecision(WorkNotificationAction.SILENT, false, "chat_visible")
        }

        val big = isBigWork(input.elapsedMs, input.producedDeliverable, input.explicitBackgroundTask)
        val cooldownReady = input.lastAlertSentMs <= 0L || (input.nowMs - input.lastAlertSentMs) >= ALERT_COOLDOWN_MS

        return when (input.eventType) {
            WorkEventType.PROGRESS -> {
                if (input.appInForeground) {
                    WorkNotificationDecision(WorkNotificationAction.SILENT, false, "app_foreground")
                } else if (input.mode == WorkNotificationMode.BIG_WORK_ONLY && !big) {
                    WorkNotificationDecision(WorkNotificationAction.SILENT, false, "small_work_progress")
                } else {
                    WorkNotificationDecision(WorkNotificationAction.QUIET_PROGRESS, false, "background_progress")
                }
            }

            WorkEventType.COMPLETE -> {
                if (input.mode == WorkNotificationMode.BIG_WORK_ONLY && !big) {
                    WorkNotificationDecision(WorkNotificationAction.SILENT, false, "small_work_complete")
                } else {
                    WorkNotificationDecision(
                        action = WorkNotificationAction.COMPLETE_BIG,
                        alerting = !input.appInForeground && cooldownReady,
                        reason = if (big) "big_work_complete" else "everything_mode_complete"
                    )
                }
            }

            WorkEventType.FAILURE, WorkEventType.PAUSED -> {
                if (input.autoRetrying) {
                    WorkNotificationDecision(WorkNotificationAction.SILENT, false, "auto_retrying")
                } else if (!input.requiresUserAction) {
                    if (input.mode == WorkNotificationMode.EVERYTHING && !input.appInForeground) {
                        WorkNotificationDecision(WorkNotificationAction.NEEDS_ACTION, cooldownReady, "everything_mode_failure")
                    } else {
                        WorkNotificationDecision(WorkNotificationAction.SILENT, false, "no_user_action_needed")
                    }
                } else {
                    WorkNotificationDecision(
                        action = WorkNotificationAction.NEEDS_ACTION,
                        alerting = !input.appInForeground && cooldownReady,
                        reason = "action_required"
                    )
                }
            }

            WorkEventType.NEEDS_ACTION -> {
                WorkNotificationDecision(
                    action = WorkNotificationAction.NEEDS_ACTION,
                    alerting = !input.appInForeground && cooldownReady,
                    reason = "action_required"
                )
            }
        }
    }
}
