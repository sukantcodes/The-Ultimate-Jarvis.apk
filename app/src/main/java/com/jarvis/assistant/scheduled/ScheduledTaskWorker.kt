package com.jarvis.assistant.scheduled

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import com.jarvis.assistant.R
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * WorkManager worker for a single scheduled task execution.
 * Enforces slot-key deduplication (plus in-process guard), retries only transient failures within
 * `maxRetries`, marks `ONCE` tasks completed, and always chains the next slot for recurring tasks.
 */
class ScheduledTaskWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    /** Android 11 and older run expedited work as a short foreground service and ask for this. */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        ScheduledTaskScheduler.ensureNotificationChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, ScheduledTaskScheduler.CHANNEL_SILENT)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle("Running a scheduled task")
            .build()
        return ForegroundInfo(57999, notification)
    }

    override suspend fun doWork(): Result {
        val app = applicationContext
        val taskId = inputData.getString(KEY_TASK_ID)?.takeIf { it.isNotBlank() } ?: return Result.success()
        val manualRun = inputData.getBoolean(KEY_MANUAL_RUN, false)
        val dao = ScheduledTaskDatabase.get(app).dao()
        val task = dao.getById(taskId) ?: run {
            ScheduledTaskScheduler.cancel(app, taskId)
            return Result.success()
        }

        if (!manualRun && (!task.enabled || task.completed)) {
            ScheduledTaskScheduler.cancel(app, taskId)
            return Result.success()
        }

        val nowMs = System.currentTimeMillis()
        val slotKey = inputData.getString(KEY_SLOT_KEY)?.takeIf { it.isNotBlank() }
            ?: if (manualRun) "manual:$nowMs" else ScheduledTaskScheduleMath.slotKeyFor(task, nowMs)

        if (!manualRun && task.lastSlotKey == slotKey && task.lastStatus == RunStatus.SUCCEEDED.name) {
            advanceRecurringOrComplete(app, dao, task, slotKey, task.lastStatus, task.lastSummary, task.lastTurnId, nowMs, incrementRun = false)
            return Result.success()
        }

        val lockKey = "$taskId|$slotKey"
        if (!inFlightSlots.add(lockKey)) {
            return Result.success()
        }

        return try {
            val attempt = runAttemptCount + 1
            val executor = ScheduledTaskExecutor(app)
            val outcome = executor.execute(task, slotKey, attempt, manualRun)
            val finishedAt = System.currentTimeMillis()

            when (outcome) {
                is ScheduledTaskExecutor.Outcome.Succeeded -> {
                    val preview = outcome.output.replace(Regex("\\s+"), " ").take(200)
                    if (manualRun) {
                        dao.upsert(
                            task.copy(
                                lastRunAtMs = finishedAt,
                                lastStatus = RunStatus.SUCCEEDED.name,
                                lastSummary = preview,
                                lastTurnId = outcome.turnId.ifBlank { task.lastTurnId },
                                runCount = task.runCount + 1,
                                updatedAtMs = finishedAt
                            )
                        )
                    } else {
                        advanceRecurringOrComplete(
                            app = app,
                            dao = dao,
                            task = task,
                            slotKey = slotKey,
                            status = RunStatus.SUCCEEDED.name,
                            summary = preview,
                            turnId = outcome.turnId,
                            finishedAtMs = finishedAt,
                            incrementRun = true
                        )
                    }
                    Result.success()
                }

                is ScheduledTaskExecutor.Outcome.Failed -> {
                    if (outcome.transient && runAttemptCount < task.maxRetries) {
                        dao.upsert(
                            task.copy(
                                lastRunAtMs = finishedAt,
                                lastStatus = RunStatus.RETRYING.name,
                                lastSummary = "Retrying: ${outcome.error}".take(200),
                                updatedAtMs = finishedAt
                            )
                        )
                        Result.retry()
                    } else {
                        val failSummary = outcome.error.take(200)
                        if (task.notifyOnComplete && task.effectiveAnnounceStyle() != AnnounceStyle.SILENT) {
                            ScheduledTaskScheduler.postTaskNotification(
                                context = app,
                                taskId = task.id,
                                title = task.title,
                                body = failSummary,
                                turnId = null,
                                isFailure = true,
                                announceStyle = AnnounceStyle.NOTIFICATION_ONLY
                            )
                        }
                        if (manualRun) {
                            dao.upsert(
                                task.copy(
                                    lastRunAtMs = finishedAt,
                                    lastStatus = RunStatus.FAILED.name,
                                    lastSummary = failSummary,
                                    runCount = task.runCount + 1,
                                    updatedAtMs = finishedAt
                                )
                            )
                        } else {
                            advanceRecurringOrComplete(
                                app = app,
                                dao = dao,
                                task = task,
                                slotKey = slotKey,
                                status = RunStatus.FAILED.name,
                                summary = failSummary,
                                turnId = "",
                                finishedAtMs = finishedAt,
                                incrementRun = true
                            )
                        }
                        // Return success after logging + alerting so recurring schedules still chain forward cleanly.
                        Result.success()
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            inFlightSlots.remove(lockKey)
        }
    }

    private suspend fun advanceRecurringOrComplete(
        app: Context,
        dao: ScheduledTaskDao,
        task: ScheduledTaskEntity,
        slotKey: String,
        status: String,
        summary: String,
        turnId: String,
        finishedAtMs: Long,
        incrementRun: Boolean
    ) {
        val fresh = dao.getById(task.id) ?: return
        val newRunCount = if (incrementRun) fresh.runCount + 1 else fresh.runCount
        val resolvedTurnId = turnId.ifBlank { fresh.lastTurnId }
        if (fresh.typeEnum() == ScheduleType.ONCE) {
            dao.upsert(
                fresh.copy(
                    enabled = false,
                    completed = true,
                    nextRunAtMs = 0L,
                    lastRunAtMs = finishedAtMs,
                    lastSlotKey = slotKey,
                    lastStatus = status,
                    lastSummary = summary,
                    lastTurnId = resolvedTurnId,
                    runCount = newRunCount,
                    updatedAtMs = finishedAtMs
                )
            )
            ScheduledTaskScheduler.cancelAlarmClockHint(app, fresh.id)
            return
        }

        val referenceNow = maxOf(finishedAtMs, fresh.nextRunAtMs) + 1_000L
        val nextAtMs = ScheduledTaskScheduleMath.computeNextRunAtMs(fresh, referenceNow) ?: 0L
        val updated = fresh.copy(
            nextRunAtMs = nextAtMs,
            lastRunAtMs = finishedAtMs,
            lastSlotKey = slotKey,
            lastStatus = status,
            lastSummary = summary,
            lastTurnId = resolvedTurnId,
            runCount = newRunCount,
            updatedAtMs = finishedAtMs
        )
        dao.upsert(updated)
        if (updated.enabled && !updated.completed && nextAtMs > 0L) {
            ScheduledTaskScheduler.schedule(app, updated, chainAfterCurrent = true)
        } else {
            ScheduledTaskScheduler.cancel(app, updated.id)
        }
    }

    companion object {
        const val KEY_TASK_ID = "task_id"
        const val KEY_SLOT_KEY = "slot_key"
        const val KEY_MANUAL_RUN = "manual_run"

        private val inFlightSlots = ConcurrentHashMap.newKeySet<String>()
    }
}
