package com.jarvis.assistant.clock

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.jarvis.assistant.ui.clock.ClockSettingsActivity

/** Receives background countdown completion events and notifies the user reliably. */
class TimerAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        when (intent.action) {
            ClockTimerManager.ACTION_TIMER_DISMISS -> {
                nm.cancel(ClockTimerManager.NOTIF_ID_TIMER)
                return
            }
            ClockTimerManager.ACTION_TIMER_FIRED -> {
                ClockTimerManager.clearCompletedStateIfExpired(context)
                ClockTimerManager.ensureTimerChannel(context)
                val label = intent.getStringExtra(ClockTimerManager.EXTRA_LABEL)?.takeIf { it.isNotBlank() }
                    ?: "Focus Timer"

                val openIntent = PendingIntent.getActivity(
                    context,
                    7310,
                    Intent(context, ClockSettingsActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val dismissIntent = PendingIntent.getBroadcast(
                    context,
                    7311,
                    Intent(context, TimerAlarmReceiver::class.java).setAction(ClockTimerManager.ACTION_TIMER_DISMISS),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val notification = NotificationCompat.Builder(context, ClockTimerManager.CHANNEL_TIMER)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("Timer Complete")
                    .setContentText("$label has finished.")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setAutoCancel(true)
                    .setContentIntent(openIntent)
                    .addAction(0, "Dismiss", dismissIntent)
                    .build()

                nm.notify(ClockTimerManager.NOTIF_ID_TIMER, notification)
                playAlertCue(context)
            }
        }
    }

    private fun playAlertCue(context: Context) {
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val ringtone = RingtoneManager.getRingtone(context, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ringtone?.audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            }
            ringtone?.play()
        }
        runCatching {
            val pattern = longArrayOf(0, 260, 140, 260, 140, 340)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v?.vibrate(VibrationEffect.createWaveform(pattern, -1))
                } else {
                    @Suppress("DEPRECATION")
                    v?.vibrate(pattern, -1)
                }
            }
        }
    }
}
