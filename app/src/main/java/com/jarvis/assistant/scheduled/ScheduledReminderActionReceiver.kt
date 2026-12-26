package com.jarvis.assistant.scheduled

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.jarvis.assistant.notifications.JarvisNotificationSettings
import com.jarvis.assistant.util.SpeechAnnouncer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Handles Snooze (5m / 10m) actions directly from scheduled reminder notifications
 * without disturbing any recurring schedule slots.
 */
class ScheduledReminderActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SNOOZE) return
        val taskId = intent.getStringExtra(ScheduledTaskScheduler.EXTRA_TASK_ID)?.takeIf { it.isNotBlank() } ?: return
        val mins = intent.getIntExtra(EXTRA_SNOOZE_MINUTES, 10).coerceIn(1, 60)
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1)
        val app = context.applicationContext
        val pending = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (notifId >= 0) {
                    app.getSystemService(NotificationManager::class.java)?.cancel(notifId)
                }
                val data = Data.Builder()
                    .putString(ScheduledTaskWorker.KEY_TASK_ID, taskId)
                    .putString(ScheduledTaskWorker.KEY_SLOT_KEY, "snooze:${System.currentTimeMillis()}")
                    .putBoolean(ScheduledTaskWorker.KEY_MANUAL_RUN, true)
                    .build()
                val req = OneTimeWorkRequestBuilder<ScheduledTaskWorker>()
                    .setInitialDelay(mins.toLong(), TimeUnit.MINUTES)
                    .setInputData(data)
                    .build()
                WorkManager.getInstance(app)
                    .enqueueUniqueWork("scheduled_task_snooze_$taskId", ExistingWorkPolicy.REPLACE, req)
                if (JarvisNotificationSettings(app).scheduledVoiceEnabled &&
                    ScheduledAnnouncementPlayer.shouldPlayToneOrVoice(app)
                ) {
                    runCatching { SpeechAnnouncer(app).say("Thik hai, $mins minute baad phir yaad dilaunga.") }
                }
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    companion object {
        const val ACTION_SNOOZE = "com.jarvis.assistant.scheduled.ACTION_SNOOZE_REMINDER"
        const val EXTRA_SNOOZE_MINUTES = "snooze_minutes"
        const val EXTRA_NOTIF_ID = "notif_id"
    }
}
