package com.jarvis.assistant.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPolicyTest {

    @Test
    fun chatVisibleAlwaysSuppressesNotificationsEvenInEverythingMode() {
        for (type in WorkEventType.entries) {
            val d = NotificationPolicy.decide(
                WorkEventInput(
                    mode = WorkNotificationMode.EVERYTHING,
                    appInForeground = true,
                    chatVisible = true,
                    eventType = type,
                    elapsedMs = 300_000L,
                    producedDeliverable = true,
                    requiresUserAction = true,
                    nowMs = 500_000L
                )
            )
            assertEquals("Expected SILENT for $type while chat visible", WorkNotificationAction.SILENT, d.action)
        }
    }

    @Test
    fun offModeAlwaysSuppressesWorkNotifications() {
        val d = NotificationPolicy.decide(
            WorkEventInput(
                mode = WorkNotificationMode.OFF,
                appInForeground = false,
                chatVisible = false,
                eventType = WorkEventType.COMPLETE,
                elapsedMs = 300_000L,
                producedDeliverable = true,
                nowMs = 500_000L
            )
        )
        assertEquals(WorkNotificationAction.SILENT, d.action)
    }

    @Test
    fun smallWorkInBackgroundStaysSilentInDefaultMode() {
        val progress = NotificationPolicy.decide(
            WorkEventInput(
                mode = WorkNotificationMode.BIG_WORK_ONLY,
                appInForeground = false,
                chatVisible = false,
                eventType = WorkEventType.PROGRESS,
                elapsedMs = 15_000L,
                producedDeliverable = false,
                nowMs = 100_000L
            )
        )
        assertEquals(WorkNotificationAction.SILENT, progress.action)

        val done = NotificationPolicy.decide(
            WorkEventInput(
                mode = WorkNotificationMode.BIG_WORK_ONLY,
                appInForeground = false,
                chatVisible = false,
                eventType = WorkEventType.COMPLETE,
                elapsedMs = 15_000L,
                producedDeliverable = false,
                nowMs = 100_000L
            )
        )
        assertEquals(WorkNotificationAction.SILENT, done.action)
    }

    @Test
    fun bigWorkInBackgroundPostsQuietProgressAndOneCompletion() {
        val progress = NotificationPolicy.decide(
            WorkEventInput(
                mode = WorkNotificationMode.BIG_WORK_ONLY,
                appInForeground = false,
                chatVisible = false,
                eventType = WorkEventType.PROGRESS,
                elapsedMs = 65_000L,
                producedDeliverable = false,
                nowMs = 200_000L
            )
        )
        assertEquals(WorkNotificationAction.QUIET_PROGRESS, progress.action)
        assertFalse(progress.alerting)

        val done = NotificationPolicy.decide(
            WorkEventInput(
                mode = WorkNotificationMode.BIG_WORK_ONLY,
                appInForeground = false,
                chatVisible = false,
                eventType = WorkEventType.COMPLETE,
                elapsedMs = 25_000L,
                producedDeliverable = true,
                lastAlertSentMs = 0L,
                nowMs = 200_000L
            )
        )
        assertEquals(WorkNotificationAction.COMPLETE_BIG, done.action)
        assertTrue(done.alerting)
    }

    @Test
    fun autoRetryingFailureStaysSilentWhileActionRequiredNotifies() {
        val retrying = NotificationPolicy.decide(
            WorkEventInput(
                mode = WorkNotificationMode.BIG_WORK_ONLY,
                appInForeground = false,
                chatVisible = false,
                eventType = WorkEventType.FAILURE,
                requiresUserAction = true,
                autoRetrying = true,
                nowMs = 200_000L
            )
        )
        assertEquals(WorkNotificationAction.SILENT, retrying.action)

        val actionNeeded = NotificationPolicy.decide(
            WorkEventInput(
                mode = WorkNotificationMode.BIG_WORK_ONLY,
                appInForeground = false,
                chatVisible = false,
                eventType = WorkEventType.FAILURE,
                requiresUserAction = true,
                autoRetrying = false,
                lastAlertSentMs = 0L,
                nowMs = 200_000L
            )
        )
        assertEquals(WorkNotificationAction.NEEDS_ACTION, actionNeeded.action)
        assertTrue(actionNeeded.alerting)
    }

    @Test
    fun alertCooldownSuppressesSoundWithinTwoMinutes() {
        val d = NotificationPolicy.decide(
            WorkEventInput(
                mode = WorkNotificationMode.BIG_WORK_ONLY,
                appInForeground = false,
                chatVisible = false,
                eventType = WorkEventType.COMPLETE,
                producedDeliverable = true,
                lastAlertSentMs = 100_000L,
                nowMs = 150_000L
            )
        )
        assertEquals(WorkNotificationAction.COMPLETE_BIG, d.action)
        assertFalse(d.alerting)
    }

    @Test
    fun cleanTitleStripsLegacyTagsAndCheckmarks() {
        assertEquals(
            "Website ready",
            NotificationPolicy.cleanTitle("J.A.R.V.I.S // Build my website ✓", WorkEventType.COMPLETE, true)
        )
    }
}
