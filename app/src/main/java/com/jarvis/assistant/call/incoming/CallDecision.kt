package com.jarvis.assistant.call.incoming

import com.jarvis.assistant.notifications.NotificationPolicy

/**
 * Shared decision engine governing when Jarvis may place an incoming call (Section J).
 *
 * Builds directly on Section H's [NotificationPolicy] so there is ONE brain deciding
 * call vs notification vs silence — never both an incoming call and an alerting notification
 * for the same event, and never a ring for small things or while the user is inside the app.
 */
object CallDecision {

    enum class CallMode(val label: String) {
        BIG_WORK_ONLY("Bade kaam par"),
        EXPLICIT_ONLY("Sirf jab main bolun"),
        NEVER("Kabhi nahi")
    }

    enum class Outcome {
        CALL_USER,
        NOTIFY_INSTEAD,
        SILENT
    }

    data class Input(
        val eventId: String,
        val isAppForeground: Boolean,
        val isChatVisible: Boolean,
        val workKind: NotificationPolicy.WorkSize,
        val isSuccess: Boolean,
        val requiresUserAction: Boolean,
        val explicitlyRequestedCall: Boolean,
        val mode: CallMode,
        val allowUrgentCalls: Boolean,
        val hourOfDay24: Int,
        val quietStartHour: Int = 23,
        val quietEndHour: Int = 7,
        val isDndActive: Boolean = false,
        val isAlreadyOnCall: Boolean = false,
        val alreadyRangForEvent: Boolean = false
    )

    data class Decision(val outcome: Outcome, val reason: String)

    fun decide(input: Input): Decision {
        // Never ring twice for the same event ID.
        if (input.alreadyRangForEvent) {
            return Decision(Outcome.SILENT, "already rang for this event")
        }
        // User is already looking at the app/chatbox -> zero call, zero interruption.
        if (input.isAppForeground && input.isChatVisible) {
            return Decision(Outcome.SILENT, "user is inside chatbox")
        }
        // Small work never rings.
        if (!input.explicitlyRequestedCall && input.workKind == NotificationPolicy.WorkSize.SMALL && !input.requiresUserAction) {
            return Decision(Outcome.SILENT, "small work stays silent")
        }
        // Never call if disabled, on another call, or DND is active (Jarvis never bypasses DND on its own).
        if (input.mode == CallMode.NEVER) {
            return Decision(Outcome.NOTIFY_INSTEAD, "incoming calls disabled")
        }
        if (input.isAlreadyOnCall) {
            return Decision(Outcome.NOTIFY_INSTEAD, "user already on a call")
        }
        if (input.isDndActive) {
            return Decision(Outcome.NOTIFY_INSTEAD, "DND active; Jarvis respects DND")
        }

        val inQuietHours = isInQuietHours(input.hourOfDay24, input.quietStartHour, input.quietEndHour)
        val urgentUnblock = input.requiresUserAction && input.allowUrgentCalls
        val bigWorkCompleted = input.workKind == NotificationPolicy.WorkSize.BIG && input.isSuccess

        // Explicit user request ("kaam ho jaye to call karna") overrides quiet hours & mode (except NEVER).
        if (input.explicitlyRequestedCall) {
            return Decision(Outcome.CALL_USER, "explicitly requested call")
        }
        if (input.mode == CallMode.EXPLICIT_ONLY) {
            return Decision(
                if (bigWorkCompleted || input.requiresUserAction) Outcome.NOTIFY_INSTEAD else Outcome.SILENT,
                "mode is explicit-only"
            )
        }
        if (inQuietHours && !urgentUnblock) {
            return Decision(Outcome.NOTIFY_INSTEAD, "quiet hours active")
        }
        if (bigWorkCompleted) {
            return Decision(Outcome.CALL_USER, "big work completed while away")
        }
        if (urgentUnblock) {
            return Decision(Outcome.CALL_USER, "urgent decision needed while away")
        }
        return Decision(
            if (input.requiresUserAction) Outcome.NOTIFY_INSTEAD else Outcome.SILENT,
            "not urgent enough to ring"
        )
    }

    fun isInQuietHours(hour: Int, start: Int, end: Int): Boolean {
        val h = ((hour % 24) + 24) % 24
        val s = ((start % 24) + 24) % 24
        val e = ((end % 24) + 24) % 24
        if (s == e) return false
        return if (s < e) h in s until e else (h >= s || h < e)
    }

    /** Produces a clean one-line lock-screen-safe summary (never "100% complete" dressing). */
    fun buildOneLineSummary(rawSummary: String, isSensitive: Boolean, unlocked: Boolean): String {
        if (isSensitive && !unlocked) return "Jarvis ko kuch batana hai"
        // No \b after "%": there is no word boundary between "%" and a space.
        val clean = rawSummary
            .replace(Regex("(?<![\\d.])100%"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (clean.isEmpty()) "Aapka kaam pura ho gaya hai"
        else if (clean.length > 96) clean.take(93).trimEnd() + "…"
        else clean
    }
}
