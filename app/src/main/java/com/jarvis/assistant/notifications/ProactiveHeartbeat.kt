package com.jarvis.assistant.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.call.incoming.CallDecision
import com.jarvis.assistant.call.incoming.CallSettings
import com.jarvis.assistant.scheduled.ScheduledTaskDatabase
import com.jarvis.assistant.updates.OtaManager
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Unified Proactive Heartbeat & Control (Section F #4).
 *
 * Ties together scheduled reminders, update checks, and important alerts under ONE user-controlled
 * switch + cadence (2h / 4h / 8h / Daily). Honors Section H foreground/rate limits and Section J
 * quiet hours — OFF means zero heartbeat pings; ON surfaces only genuinely important items.
 */
object ProactiveHeartbeat {
    private const val PREFS = "jarvis_proactive_heartbeat"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_INTERVAL_HOURS = "interval_hours"
    private const val KEY_CHECK_UPDATES = "check_updates"
    private const val KEY_CHECK_REMINDERS = "check_reminders"
    private const val KEY_LAST_RUN_MS = "last_run_ms"
    private const val WORK_NAME = "jarvis_proactive_heartbeat"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        syncSchedule(app)
    }

    fun intervalHours(context: Context): Long =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_INTERVAL_HOURS, 4L)
            .coerceIn(2L, 24L)

    fun setIntervalHours(context: Context, hours: Long) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_INTERVAL_HOURS, hours.coerceIn(2L, 24L)).apply()
        syncSchedule(app)
    }

    fun checkUpdatesEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_CHECK_UPDATES, true)

    fun setCheckUpdatesEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_CHECK_UPDATES, enabled).apply()
    }

    fun checkRemindersEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_CHECK_REMINDERS, true)

    fun setCheckRemindersEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_CHECK_REMINDERS, enabled).apply()
    }

    fun lastRunMs(context: Context): Long =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_RUN_MS, 0L)

    fun markRan(context: Context, nowMs: Long = System.currentTimeMillis()) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_RUN_MS, nowMs).apply()
    }

    fun syncSchedule(context: Context) {
        val wm = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
        if (!isEnabled(context)) {
            wm.cancelUniqueWork(WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<ProactiveHeartbeatWorker>(
            intervalHours(context), TimeUnit.HOURS
        ).build()
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}

class ProactiveHeartbeatWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!ProactiveHeartbeat.isEnabled(ctx)) return Result.success()
        ProactiveHeartbeat.markRan(ctx)

        // Respect quiet hours and active foreground chatbox viewing.
        val callSettings = CallSettings(ctx)
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (CallDecision.isInQuietHours(hour, callSettings.quietStartHour, callSettings.quietEndHour)) {
            return Result.success()
        }
        if (JarvisNotificationHub.isAppInForeground() && JarvisNotificationHub.isChatVisible()) {
            return Result.success()
        }

        val highlights = mutableListOf<String>()

        if (ProactiveHeartbeat.checkRemindersEnabled(ctx)) {
            runCatching {
                val now = System.currentTimeMillis()
                val soon = now + 2 * 60 * 60_000L
                val upcoming = ScheduledTaskDatabase.get(ctx).dao().listEnabled()
                    .filter { it.nextRunAtMs in now..soon }
                if (upcoming.isNotEmpty()) {
                    highlights += "${upcoming.size} reminder(s) due soon: ${upcoming.first().title}"
                }
            }
        }

        if (ProactiveHeartbeat.checkUpdatesEnabled(ctx)) {
            runCatching {
                OtaManager.check(ctx, manual = false)
            }
        }

        if (highlights.isEmpty()) return Result.success()

        val summary = highlights.joinToString(" · ")
        JarvisNotificationHub.postIncomingCallSummary(
            ctx,
            eventId = "heartbeat_${System.currentTimeMillis() / 3_600_000L}",
            title = "Jarvis check-in",
            body = summary
        )
        runCatching {
            JarvisApp.instance.chatRepository.addCompletedTurn(
                userText = "",
                jarvisText = "[Heartbeat] $summary"
            )
        }
        return Result.success()
    }
}
