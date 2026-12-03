package com.jarvis.assistant.gmail

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.time.ZoneId

/**
 * Jetpack WorkManager worker that executes Jarvis's autonomous Gmail audit, generates Output A
 * (structured ChatBox report) and Output B (PDF with clickable links), schedules next Sunday,
 * and alerts the user via a deep-linked notification.
 */
class GmailWeeklyReportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext
        val storage = SkillHubStorage(app)
        val manualRun = inputData.getBoolean(KEY_MANUAL_RUN, false)

        if (!manualRun) {
            val state = storage.getSundayScheduleState()
            if (!state.enabled) {
                GmailReportScheduler.syncSchedule(app)
                return Result.success()
            }
            val currentSlotKey = GmailReportScheduler.slotKeyForTimestamp(System.currentTimeMillis(), ZoneId.systemDefault())
            if (storage.lastSundayReportSlotKey() == currentSlotKey) {
                // Already executed this Sunday slot (e.g., clock drift / reschedule); chain next week cleanly.
                GmailReportScheduler.syncSchedule(app)
                return Result.success()
            }
        }

        storage.recordSundayRunStatus(
            status = ReportExecutionStatus.RUNNING,
            message = "Running Gmail intelligence audit…"
        )

        val auditService = GmailAuditService(app)
        val outcome = try {
            auditService.runAuditAndDeliver(
                userPromptLabel = if (manualRun) {
                    "On-Demand Gmail Intelligence Report"
                } else {
                    "Scheduled Sunday Gmail Intelligence Report"
                }
            )
        } catch (t: Throwable) {
            storage.recordSundayRunStatus(
                status = ReportExecutionStatus.FAILED,
                message = t.message ?: "Unexpected error during scheduled audit."
            )
            if (!manualRun) GmailReportScheduler.syncSchedule(app)
            return Result.retry()
        }

        val nextRunAt = if (!manualRun) {
            // Advance strictly beyond current time so next Sunday is scheduled for next week.
            GmailReportScheduler.nextSundayTriggerAtMs(
                nowMs = System.currentTimeMillis() + 60_000L,
                zoneId = ZoneId.systemDefault(),
                hour = storage.getSundayScheduleState().hour,
                minute = storage.getSundayScheduleState().minute
            ).also {
                storage.markSundayReportSlotExecuted(
                    GmailReportScheduler.slotKeyForTimestamp(System.currentTimeMillis(), ZoneId.systemDefault())
                )
            }
        } else null

        val result = when (outcome) {
            is GmailAuditService.AuditOutcome.Success -> {
                storage.recordSundayRunStatus(
                    status = ReportExecutionStatus.SUCCEEDED,
                    message = "Scanned ${outcome.report.totalThreadsScanned} threads • PDF ready (${outcome.pdfFile.name})",
                    pdfPath = outcome.pdfFile.absolutePath,
                    turnId = outcome.turnId,
                    nextRunAtMs = nextRunAt
                )
                GmailReportScheduler.postReportReadyNotification(
                    context = app,
                    turnId = outcome.turnId,
                    pdfArtifact = outcome.pdfArtifact,
                    summaryLine = outcome.narrativeSummary.lineSequence().firstOrNull().orEmpty()
                )
                Result.success()
            }
            is GmailAuditService.AuditOutcome.SkippedNoAuth -> {
                storage.recordSundayRunStatus(
                    status = ReportExecutionStatus.SKIPPED_NO_AUTH,
                    message = outcome.reason,
                    nextRunAtMs = nextRunAt
                )
                Result.success()
            }
            is GmailAuditService.AuditOutcome.Failed -> {
                storage.recordSundayRunStatus(
                    status = ReportExecutionStatus.FAILED,
                    message = outcome.reason,
                    nextRunAtMs = nextRunAt
                )
                if (runAttemptCount < 2) Result.retry() else Result.failure()
            }
        }

        // Reschedule the next Sunday occurrence cleanly after completion
        GmailReportScheduler.syncSchedule(app)
        return result
    }

    companion object {
        const val KEY_MANUAL_RUN = "manual_run"
    }
}
