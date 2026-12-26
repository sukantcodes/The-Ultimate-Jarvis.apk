package com.jarvis.assistant.scheduled

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles system schedule-invalidating events (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`,
 * `TIME_SET`, `TIMEZONE_CHANGED`) and exact AlarmManager wakeup hints (`ACTION_WAKE_TASK`).
 * Never runs LLM calls directly; always delegates to WorkManager off the main thread via `goAsync()`.
 */
class ScheduledTaskRescheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val isWake = action == ScheduledTaskScheduler.ACTION_WAKE_TASK
        val isReschedule = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        if (!isWake && !isReschedule) return

        val appContext = context.applicationContext
        val taskId = intent.getStringExtra(ScheduledTaskScheduler.EXTRA_TASK_ID)
        val slotKey = intent.getStringExtra(ScheduledTaskScheduler.EXTRA_SLOT_KEY)
        val pendingResult = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (isWake) {
                    if (!taskId.isNullOrBlank()) {
                        ScheduledTaskScheduler.enqueueWakeRun(appContext, taskId, slotKey)
                    }
                } else {
                    Log.i(TAG, "Rescheduling all tasks after $action")
                    ScheduledTaskScheduler.rescheduleAll(appContext)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Receiver failed for action=$action taskId=$taskId: ${t.message}", t)
            } finally {
                runCatching { pendingResult.finish() }
            }
        }
    }

    private companion object {
        const val TAG = "ScheduledTaskReceiver"
    }
}
