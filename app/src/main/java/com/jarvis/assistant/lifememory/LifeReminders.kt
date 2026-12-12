package com.jarvis.assistant.lifememory

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.jarvis.assistant.persona.KyraaMode
import com.jarvis.assistant.ui.home.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Reminds the user of the important things they told Jarvis or Kyraa. Each reminder is one inexact, Doze-friendly alarm for the
 * next due item; when it fires, a notification is posted in the voice of whoever saved it, and the next one is scheduled.
 */
object LifeReminders {
    private const val TAG = "LifeReminders"
    const val CHANNEL = "jarvis_life_reminders"
    private const val ACTION = "com.jarvis.assistant.lifememory.REMIND"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders from Jarvis and Kyraa", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Reminds you of the important things you talked about."
        })
    }

    /** Schedules the alarm for the earliest reminder that has not been shown yet. Safe to call at any time. */
    fun reschedule(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            try {
                val next = LifeMemoryDatabase.get(app).dao().pendingReminders().firstOrNull() ?: return@launch
                val at = (next.remindAt ?: return@launch).coerceAtLeast(System.currentTimeMillis() + 3_000L)
                val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val pi = PendingIntent.getBroadcast(
                    app, 7301, Intent(app, LifeReminderReceiver::class.java).setAction(ACTION),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } catch (t: Throwable) {
                Log.w(TAG, "Could not schedule the next reminder: ${t.message}")
            }
        }
    }

    /** Shows every reminder that is due now, then schedules the next. Runs inside the receiver. */
    suspend fun fireDue(ctx: Context) {
        val app = ctx.applicationContext
        val dao = LifeMemoryDatabase.get(app).dao()
        val now = System.currentTimeMillis()
        val due = dao.pendingReminders().filter { (it.remindAt ?: Long.MAX_VALUE) <= now + 30_000L }
        if (due.isEmpty()) { reschedule(app); return }
        ensureChannel(app)
        val nm = NotificationManagerCompat.from(app)
        due.forEach { m ->
            val kyraa = m.persona == "kyraa"
            val ultron = m.persona == "ultron"
            val title = if (ultron) "Ultron" else if (kyraa) "Kyraa 💖" else "Jarvis"
            val body = if (ultron) "Remember, human: ${m.text}" else if (kyraa) "Jaan, yaad hai? ${m.text}" else m.text
            val open = PendingIntent.getActivity(
                app, m.id.toInt(), Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            try { nm.notify(7400 + (m.id % 500).toInt(), n) } catch (_: SecurityException) { /* notifications not allowed */ }
            dao.markReminded(m.id)
        }
        reschedule(app)
    }
}

/** Receives the reminder alarm and the boot broadcast. */
class LifeReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    LifeReminders.reschedule(context)
                } else {
                    LifeReminders.fireDue(context)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
