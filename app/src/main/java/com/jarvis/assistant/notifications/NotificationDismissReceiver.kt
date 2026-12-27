package com.jarvis.assistant.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat

/** Handles explicit "Dismiss" action taps on Jarvis work and call-summary notifications. */
class NotificationDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        if (id >= 0) {
            runCatching { NotificationManagerCompat.from(context).cancel(id) }
        }
    }

    companion object {
        const val ACTION_DISMISS = "com.jarvis.assistant.action.DISMISS_NOTIFICATION"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    }
}
