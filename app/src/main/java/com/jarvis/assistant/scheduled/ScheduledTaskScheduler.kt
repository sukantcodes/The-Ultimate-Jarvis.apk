package com.jarvis.assistant.scheduled

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.jarvis.assistant.R
import com.jarvis.assistant.gmail.GmailReportScheduler
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.ui.scheduled.ScheduledTasksActivity
import com.jarvis.assistant.util.ThemeManager
import java.util.concurrent.TimeUnit

/**
 * Reboot- and DST-safe hybrid scheduler for JARVIS scheduled tasks:
 * 1) WorkManager unique `OneTimeWorkRequest` (`scheduled_task_<id>`) with exponential backoff (2m) and
 *    optional `NetworkType.CONNECTED` constraint.
 * 2) `AlarmManager.setAlarmClock` wakeup hint (exact when the user allows exact alarms, otherwise an
 *    inexact `setAndAllowWhileIdle` fallback) pointing to [ScheduledTaskRescheduleReceiver]
 *    (`ACTION_WAKE_TASK`) to enqueue immediate WorkManager execution.
 */
object ScheduledTaskScheduler {

    private const val TAG = "ScheduledTaskScheduler"

    const val ACTION_WAKE_TASK = "com.jarvis.assistant.scheduled.ACTION_WAKE_TASK"
    const val EXTRA_TASK_ID = "task_id"
    const val EXTRA_SLOT_KEY = "slot_key"
    const val CHANNEL_ID = "jarvis_scheduled_tasks"

    private const val UNIQUE_WORK_PREFIX = "scheduled_task_"
    private const val UNIQUE_MANUAL_PREFIX = "scheduled_task_manual_"
    private const val MAX_MISSED_ONCE_GRACE_MS = 24L * 60L * 60L * 1_000L

    fun uniqueWorkName(taskId: String): String = "$UNIQUE_WORK_PREFIX$taskId"
    fun uniqueManualWorkName(taskId: String): String = "$UNIQUE_MANUAL_PREFIX$taskId"

    /**
     * Computes & persists `nextRunAtMs` for [task] and arms both WorkManager and AlarmManager wakeup hint.
     * If disabled, completed, or unschedulable, cancels any pending registrations.
     */
    suspend fun schedule(
        context: Context,
        task: ScheduledTaskEntity,
        chainAfterCurrent: Boolean = false
    ): Long {
        val app = context.applicationContext
        val dao = ScheduledTaskDatabase.get(app).dao()
        val nowMs = System.currentTimeMillis()
        val nextAtMs = ScheduledTaskScheduleMath.computeNextRunAtMs(task, nowMs)
        if (nextAtMs == null || !task.enabled || task.completed) {
            cancel(app, task.id)
            val cleared = task.copy(nextRunAtMs = 0L, updatedAtMs = nowMs)
            dao.upsert(cleared)
            return 0L
        }

        val withAlarm = syncLinkedAlarm(app, task, nextAtMs)
        val updated = withAlarm.copy(nextRunAtMs = nextAtMs, updatedAtMs = nowMs)
        dao.upsert(updated)
        val slotKey = ScheduledTaskScheduleMath.slotKeyFor(updated, nextAtMs)
        val delayMs = (nextAtMs - nowMs).coerceAtLeast(1_000L)

        enqueueWorker(app, updated, slotKey, delayMs, manualRun = false, chainAfterCurrent = chainAfterCurrent)
        setAlarmClockHint(app, updated.id, slotKey, nextAtMs)
        return nextAtMs
    }

    /**
     * Reuses the existing [com.jarvis.assistant.clock.ClockEngine] alarm system for tasks whose
     * [AnnounceStyle] is [AnnounceStyle.ALARM], so they appear in AlarmsActivity, ring full-screen
     * through silent/DND, and never duplicate a second alarm engine (Rule 9, Rule 22).
     */
    private fun syncLinkedAlarm(app: Context, task: ScheduledTaskEntity, nextAtMs: Long): ScheduledTaskEntity {
        val engine = runCatching { com.jarvis.assistant.clock.ClockServices.engine(app) }.getOrNull() ?: return task
        val wantsAlarm = task.enabled && !task.completed &&
            task.effectiveAnnounceStyle() == AnnounceStyle.ALARM &&
            task.typeEnum() != ScheduleType.INTERVAL
        if (!wantsAlarm) {
            if (task.linkedAlarmId > 0L) {
                runCatching { engine.delete(task.linkedAlarmId) }
                return task.copy(linkedAlarmId = -1L)
            }
            return task
        }
        val zone = task.zoneIdOrDefault()
        val repeatDays = if (task.typeEnum() == ScheduleType.WEEKLY) {
            DaysOfWeek.toDays(task.daysOfWeekMask).toSet()
        } else if (task.typeEnum() == ScheduleType.DAILY) {
            java.time.DayOfWeek.entries.toSet()
        } else {
            emptySet()
        }
        val oneTimeDate = if (task.typeEnum() == ScheduleType.ONCE && nextAtMs > 0L) {
            java.time.Instant.ofEpochMilli(nextAtMs).atZone(zone).toLocalDate()
        } else null
        val snooze = task.snoozeMinutes.coerceIn(1, 60)
        val existing = if (task.linkedAlarmId > 0L) engine.alarm(task.linkedAlarmId) else null
        if (existing != null) {
            val res = engine.update(
                existing.id,
                com.jarvis.assistant.clock.AlarmPatch(
                    hour = task.hour.coerceIn(0, 23),
                    minute = task.minute.coerceIn(0, 59),
                    label = task.title,
                    repeatDays = repeatDays,
                    oneTimeDate = oneTimeDate,
                    clearOneTimeDate = oneTimeDate == null,
                    snoozeMinutes = snooze,
                    enabled = true
                )
            )
            return if (res is com.jarvis.assistant.clock.ClockResult.Ok) task.copy(linkedAlarmId = res.value.id) else task
        }
        val created = engine.create(
            com.jarvis.assistant.clock.AlarmDraft(
                hour = task.hour.coerceIn(0, 23),
                minute = task.minute.coerceIn(0, 59),
                label = task.title,
                repeatDays = repeatDays,
                oneTimeDate = oneTimeDate,
                snoozeMinutes = snooze,
                enabled = true
            )
        )
        return if (created is com.jarvis.assistant.clock.ClockResult.Ok) {
            task.copy(linkedAlarmId = created.value.id)
        } else {
            task
        }
    }

    /** Deletes any linked [com.jarvis.assistant.clock.ClockEngine] alarm for [task]. */
    fun removeLinkedAlarm(context: Context, linkedAlarmId: Long) {
        if (linkedAlarmId <= 0L) return
        runCatching { com.jarvis.assistant.clock.ClockServices.engine(context.applicationContext).delete(linkedAlarmId) }
    }

    /** Enqueues an immediate manual execution without disturbing the task's regular recurring slot. */
    suspend fun runNow(context: Context, taskId: String): Boolean {
        val app = context.applicationContext
        val task = ScheduledTaskDatabase.get(app).dao().getById(taskId) ?: return false
        val slotKey = "manual:${System.currentTimeMillis()}"
        enqueueWorker(app, task, slotKey, delayMs = 0L, manualRun = true)
        return true
    }

    /** Called from [ScheduledTaskRescheduleReceiver] on `ACTION_WAKE_TASK` to trigger immediate WorkManager run. */
    suspend fun enqueueWakeRun(context: Context, taskId: String, expectedSlotKey: String?) {
        val app = context.applicationContext
        val task = ScheduledTaskDatabase.get(app).dao().getById(taskId) ?: return
        if (!task.enabled || task.completed) {
            cancel(app, taskId)
            return
        }
        val slotKey = expectedSlotKey?.takeIf { it.isNotBlank() }
            ?: ScheduledTaskScheduleMath.slotKeyFor(task, System.currentTimeMillis())
        if (task.lastSlotKey == slotKey && task.lastStatus == RunStatus.SUCCEEDED.name) {
            // Already executed for this slot; just advance the next slot cleanly.
            schedule(app, task)
            return
        }
        // The delayed work may have started already; replacing it would cancel the run half way.
        if (isRunning(app, taskId)) return
        enqueueWorker(app, task, slotKey, delayMs = 0L, manualRun = false)
    }

    private fun isRunning(app: Context, taskId: String): Boolean = runCatching {
        WorkManager.getInstance(app).getWorkInfosForUniqueWork(uniqueWorkName(taskId)).get()
            .any { it.state == WorkInfo.State.RUNNING }
    }.getOrDefault(false)

    /** Cancels both WorkManager work and AlarmManager wakeup hint for [taskId]. */
    fun cancel(context: Context, taskId: String) {
        val app = context.applicationContext
        runCatching {
            val wm = WorkManager.getInstance(app)
            wm.cancelUniqueWork(uniqueWorkName(taskId))
        }
        cancelAlarmClockHint(app, taskId)
    }

    /**
     * Re-plans every enabled task after app startup, reboot, app upgrade, timezone change, or manual clock shift.
     * Missed `ONCE` tasks within 24 hours are fired right away; older ones are marked `SKIPPED` + `completed`.
     */
    suspend fun rescheduleAll(context: Context) {
        val app = context.applicationContext
        val dao = ScheduledTaskDatabase.get(app).dao()
        val nowMs = System.currentTimeMillis()
        val tasks = dao.listEnabled()
        for (task in tasks) {
            // A run or a retry is under way; it arms the next slot itself.
            if (isRunning(app, task.id) || task.lastStatus == RunStatus.RETRYING.name) continue
            // A repeating slot that passed while the phone was off runs now (within a day), not silently next time.
            val missedAt = task.nextRunAtMs
            if (task.typeEnum() != ScheduleType.ONCE && missedAt in 1L..nowMs && nowMs - missedAt <= MAX_MISSED_ONCE_GRACE_MS) {
                val slot = ScheduledTaskScheduleMath.slotKeyFor(task, missedAt)
                if (slot != task.lastSlotKey) {
                    enqueueWorker(app, task, slot, delayMs = 0L, manualRun = false)
                    continue
                }
            }
            if (task.typeEnum() == ScheduleType.ONCE && task.onceAtMs != null && task.onceAtMs <= nowMs) {
                val onceSlot = ScheduledTaskScheduleMath.slotKeyFor(task, task.onceAtMs)
                if (task.lastSlotKey == onceSlot) {
                    dao.upsert(task.copy(enabled = false, completed = true, nextRunAtMs = 0L, updatedAtMs = nowMs))
                    cancel(app, task.id)
                    continue
                }
                val overdueMs = nowMs - task.onceAtMs
                if (overdueMs <= MAX_MISSED_ONCE_GRACE_MS) {
                    enqueueWorker(app, task, onceSlot, delayMs = 0L, manualRun = false)
                } else {
                    dao.upsert(
                        task.copy(
                            enabled = false,
                            completed = true,
                            nextRunAtMs = 0L,
                            lastRunAtMs = nowMs,
                            lastStatus = RunStatus.SKIPPED.name,
                            lastSummary = "Missed scheduled time while device was offline",
                            updatedAtMs = nowMs
                        )
                    )
                    cancel(app, task.id)
                }
                continue
            }
            // Refresh with system default timezone only when task used the previous system zone? No:
            // preserve each task's stored zoneId, recompute epoch ms cleanly for DST/clock shifts.
            schedule(app, task)
        }
    }

    private fun enqueueWorker(
        app: Context,
        task: ScheduledTaskEntity,
        slotKey: String,
        delayMs: Long,
        manualRun: Boolean,
        chainAfterCurrent: Boolean = false
    ) {
        val wm = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return
        val needNetwork = task.requiresNetwork && task.kindEnum() == TaskActionKind.AI_PROMPT
        val constraints = Constraints.Builder().apply {
            if (needNetwork) setRequiredNetworkType(NetworkType.CONNECTED)
        }.build()

        val data = workDataOf(
            ScheduledTaskWorker.KEY_TASK_ID to task.id,
            ScheduledTaskWorker.KEY_SLOT_KEY to slotKey,
            ScheduledTaskWorker.KEY_MANUAL_RUN to manualRun
        )
        val uniqueName = if (manualRun) uniqueManualWorkName(task.id) else uniqueWorkName(task.id)
        val builder = OneTimeWorkRequestBuilder<ScheduledTaskWorker>()
            .setConstraints(constraints)
            .setInputData(data)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)
            .addTag(uniqueName)
            .addTag(UNIQUE_WORK_PREFIX)
        if (delayMs > 0L) {
            builder.setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
        } else {
            // Due now: run ahead of Doze and the ordinary job queue.
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }
        // A worker chaining its next slot must not replace itself: REPLACE cancels the running work.
        val policy = if (chainAfterCurrent) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
        wm.enqueueUniqueWork(uniqueName, policy, builder.build())
    }

    private fun setAlarmClockHint(app: Context, taskId: String, slotKey: String, triggerAtMs: Long) {
        val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        try {
            val operation = wakePendingIntent(app, taskId, slotKey, create = true) ?: return
            val showIntent = Intent(app, ScheduledTasksActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val showPi = PendingIntent.getActivity(
                app,
                requestCodeFor(taskId),
                showIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtMs, showPi), operation)
        } catch (e: SecurityException) {
            Log.w(TAG, "AlarmClock hint denied for $taskId: ${e.message}")
            wakePendingIntent(app, taskId, slotKey, create = true)?.let {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, it)
            }
        } catch (e: Exception) {
            Log.w(TAG, "AlarmClock hint failed for $taskId: ${e.message}")
        }
    }

    fun cancelAlarmClockHint(app: Context, taskId: String) {
        val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        try {
            val existing = wakePendingIntent(app, taskId, "", create = false) ?: return
            am.cancel(existing)
            existing.cancel()
        } catch (e: Exception) {
            Log.w(TAG, "Cancel alarm hint failed for $taskId: ${e.message}")
        }
    }

    private fun wakePendingIntent(app: Context, taskId: String, slotKey: String, create: Boolean): PendingIntent? {
        val intent = Intent(app, ScheduledTaskRescheduleReceiver::class.java).apply {
            action = ACTION_WAKE_TASK
            data = Uri.parse("jarvis-scheduled-task://$taskId")
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_SLOT_KEY, slotKey)
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or
            if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(app, requestCodeFor(taskId), intent, flags)
    }

    private fun requestCodeFor(taskId: String): Int = taskId.hashCode() and 0x7fffffff

    const val CHANNEL_SILENT = "jarvis_scheduled_silent"

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Scheduled tasks & reminders",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Reminders and scheduled task results from Jarvis."
                    setShowBadge(true)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_SILENT) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_SILENT,
                    "Scheduled tasks (silent)",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Quiet scheduled task results with no sound or vibration."
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                }
            )
        }
    }

    /** Posts a clean native theme-accented notification opening ChatBox (or Tasks) with optional Snooze actions. */
    fun postTaskNotification(
        context: Context,
        taskId: String,
        title: String,
        body: String,
        turnId: String?,
        isFailure: Boolean = false,
        announceStyle: AnnounceStyle = AnnounceStyle.NOTIFICATION_ONLY,
        snoozeMinutes: Int = 10,
        isReminder: Boolean = false
    ) {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                app,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        ensureNotificationChannel(app)
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        val openIntent = if (!turnId.isNullOrBlank()) {
            Intent(app, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_CHAT)
                putExtra(GmailReportScheduler.EXTRA_SCROLL_TO_TURN_ID, turnId)
            }
        } else {
            Intent(app, ScheduledTasksActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        }
        val notifId = 58000 + (taskId.hashCode() and 0x3fff)
        val pi = PendingIntent.getActivity(
            app,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val quiet = announceStyle == AnnounceStyle.SILENT ||
            (announceStyle == AnnounceStyle.TONE_AND_VOICE && !ScheduledAnnouncementPlayer.shouldPlayToneOrVoice(app))
        val channelId = if (quiet) CHANNEL_SILENT else CHANNEL_ID
        val accent = runCatching {
            if (isFailure) ThemeManager.getThemeWarningColor() else ThemeManager.getThemeAccentColor()
        }.getOrNull()
        val displayTitle = if (isFailure) "Scheduled task failed: $title" else title
        val preview = body.trim().replace(Regex("\\s+"), " ").take(240)
            .ifBlank { "Tap to view details in Jarvis." }

        val publicVersion = NotificationCompat.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle("Jarvis")
            .setContentText(if (isReminder) "Scheduled reminder" else "Scheduled task update")
            .build()

        val builder = NotificationCompat.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle(displayTitle)
            .setContentText(preview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(preview))
            .setAutoCancel(true)
            .setSilent(quiet || announceStyle == AnnounceStyle.TONE_AND_VOICE)
            .setPriority(if (quiet) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setCategory(if (isReminder) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_EVENT)
            .setContentIntent(pi)
            .addAction(0, "Open", pi)
        if (isReminder && !isFailure) {
            val mins = if (snoozeMinutes == 5) 5 else 10
            val snoozeIntent = Intent(app, ScheduledReminderActionReceiver::class.java).apply {
                action = ScheduledReminderActionReceiver.ACTION_SNOOZE
                putExtra(EXTRA_TASK_ID, taskId)
                putExtra(ScheduledReminderActionReceiver.EXTRA_SNOOZE_MINUTES, mins)
                putExtra(ScheduledReminderActionReceiver.EXTRA_NOTIF_ID, notifId)
            }
            val snoozePi = PendingIntent.getBroadcast(
                app,
                notifId + 1,
                snoozeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Snooze ${mins}m", snoozePi)
        }
        if (accent != null) {
            builder.setColor(accent)
        }
        runCatching { nm.notify(notifId, builder.build()) }
    }
}
