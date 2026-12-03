package com.jarvis.assistant.gmail

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Re-aligns the Sunday Weekly Gmail Report WorkManager schedule across device reboots,
 * manual time edits, and timezone changes.
 */
class GmailReportRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        ) {
            runCatching { GmailReportScheduler.syncSchedule(context.applicationContext) }
        }
    }
}
