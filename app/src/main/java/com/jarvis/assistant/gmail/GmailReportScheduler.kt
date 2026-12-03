package com.jarvis.assistant.gmail

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.jarvis.assistant.artifacts.ChatFileArtifact
import com.jarvis.assistant.ui.home.MainActivity
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * DST- and timezone-safe Sunday Weekly Gmail Report scheduler backed by Jetpack WorkManager.
 * Uses unique `OneTimeWorkRequest` chained Sunday-to-Sunday with `NetworkType.CONNECTED`
 * so execution honors exact local time without requiring system exact-alarm permissions.
 */
object GmailReportScheduler {

    const val UNIQUE_SUNDAY_WORK = "jarvis_weekly_gmail_sunday_report"
    const val UNIQUE_IMMEDIATE_WORK = "jarvis_weekly_gmail_immediate_report"
    const val CHANNEL_ID = "jarvis_gmail_reports"
    const val NOTIFICATION_ID = 47091
    const val EXTRA_SCROLL_TO_TURN_ID = "com.jarvis.assistant.SCROLL_TO_TURN_ID"

    /**
     * Calculates the next Sunday trigger timestamp in epoch ms at [hour]:[minute] in [zoneId].
     * If today is Sunday and current local time is strictly before [hour]:[minute], returns today's slot;
     * otherwise returns next week's Sunday at [hour]:[minute].
     */
    fun nextSundayTriggerAtMs(
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        hour: Int = 9,
        minute: Int = 0
    ): Long {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val nowZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneId)
        val daysUntilSunday = (DayOfWeek.SUNDAY.value - nowZdt.dayOfWeek.value + 7) % 7
        var target = nowZdt.toLocalDate()
            .plusDays(daysUntilSunday.toLong())
            .atTime(h, m)
            .atZone(zoneId)
        if (!target.isAfter(nowZdt)) {
            target = target.plusWeeks(1)
        }
        return target.toInstant().toEpochMilli()
    }

    /** Stable calendar slot key (`yyyy-MM-dd` in local zone) used to prevent duplicate Sunday runs. */
    fun slotKeyForTimestamp(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        val date = Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalDate()
        return date.format(DateTimeFormatter.ISO_LOCAL_DATE)
    }

    fun syncSchedule(context: Context): Long {
        val app = context.applicationContext
        val storage = SkillHubStorage(app)
        val current = storage.getSundayScheduleState()
        val wm = runCatching { WorkManager.getInstance(app) }.getOrNull()

        if (!current.enabled) {
            storage.updateSundayScheduleConfig(false, current.hour, current.minute, 0L)
            wm?.cancelUniqueWork(UNIQUE_SUNDAY_WORK)
            return 0L
        }

        val nowMs = System.currentTimeMillis()
        val nextAtMs = nextSundayTriggerAtMs(nowMs, ZoneId.systemDefault(), current.hour, current.minute)
        val delayMs = (nextAtMs - nowMs).coerceAtLeast(10_000L)
        storage.updateSundayScheduleConfig(true, current.hour, current.minute, nextAtMs)

        val request = OneTimeWorkRequestBuilder<GmailWeeklyReportWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .addTag(UNIQUE_SUNDAY_WORK)
            .build()

        wm?.enqueueUniqueWork(UNIQUE_SUNDAY_WORK, ExistingWorkPolicy.REPLACE, request)
        return nextAtMs
    }

    fun enqueueImmediateRun(context: Context) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        val request = OneTimeWorkRequestBuilder<GmailWeeklyReportWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setInputData(androidx.work.workDataOf(GmailWeeklyReportWorker.KEY_MANUAL_RUN to true))
            .addTag(UNIQUE_IMMEDIATE_WORK)
            .build()
        wm.enqueueUniqueWork(UNIQUE_IMMEDIATE_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    fun postReportReadyNotification(
        context: Context,
        turnId: String?,
        pdfArtifact: ChatFileArtifact?,
        summaryLine: String
    ) {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                app,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Gmail Weekly Intelligence Reports",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifications when Jarvis completes your scheduled Sunday Gmail report."
        }
        manager.createNotificationChannel(channel)

        val openIntent = Intent(app, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_CHAT)
            if (!turnId.isNullOrBlank()) {
                putExtra(EXTRA_SCROLL_TO_TURN_ID, turnId)
            }
        }
        val pi = PendingIntent.getActivity(
            app,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = buildString {
            append(summaryLine.ifBlank { "Tap to open report & downloadable PDF in Jarvis Chat." })
            if (pdfArtifact != null) {
                append(" • ${pdfArtifact.fileName}")
            }
        }.take(240)

        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("Your Sunday Gmail Report is ready")
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        manager.notify(NOTIFICATION_ID, notification)
    }
}
