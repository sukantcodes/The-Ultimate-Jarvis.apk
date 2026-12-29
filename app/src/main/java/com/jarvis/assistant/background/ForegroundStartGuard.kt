package com.jarvis.assistant.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat

/** Which services were asked to start in the foreground and have not got there yet. */
class PendingForegroundStarts {
    private val pending = HashMap<String, Int>()
    private val stopWanted = HashSet<String>()

    @Synchronized fun starting(name: String) {
        stopWanted.remove(name)
        pending[name] = (pending[name] ?: 0) + 1
    }

    @Synchronized fun startFailed(name: String) { countDown(name) }

    /** True when the service can be stopped now; otherwise the stop is remembered. */
    @Synchronized fun requestStop(name: String): Boolean {
        if ((pending[name] ?: 0) == 0) return true
        stopWanted.add(name)
        return false
    }

    /** Call once per delivered start, after startForeground. True when a remembered stop is now due. */
    @Synchronized fun promoted(name: String): Boolean {
        countDown(name)
        return (pending[name] ?: 0) == 0 && stopWanted.remove(name)
    }

    private fun countDown(name: String) {
        val left = (pending[name] ?: 0) - 1
        if (left > 0) pending[name] = left else pending.remove(name)
    }
}

/**
 * Android kills the whole app if a service started with startForegroundService() is stopped, or stops
 * itself, before calling startForeground(). Every start and stop of JARVIS's own services goes
 * through here, and every such service calls startForeground() before it decides anything else.
 */
object ForegroundStartGuard {
    private const val TAG = "JarvisForeground"
    private const val PLACEHOLDER_CHANNEL = "jarvis_fgs_placeholder"
    private val starts = PendingForegroundStarts()

    /** Same contract as ContextCompat.startForegroundService, including its exceptions. */
    fun start(context: Context, intent: Intent) {
        val name = intent.component?.className.orEmpty()
        starts.starting(name)
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            starts.startFailed(name)
            throw e
        }
    }

    /** Same as Context.stopService, but waits for a service that is still on its way to the foreground. */
    fun stop(context: Context, intent: Intent): Boolean {
        val name = intent.component?.className.orEmpty()
        return if (starts.requestStop(name)) context.stopService(intent) else true
    }

    fun promoted(service: Service): Boolean = starts.promoted(service.javaClass.name)

    /** Tries each foreground type in turn (null = the manifest's types). False if Android refused all. */
    fun promote(service: Service, id: Int, notification: Notification, vararg types: Int): Boolean {
        val attempts: List<Int?> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) types.toList() + null else listOf(null)
        for (type in attempts) {
            try {
                if (type != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    service.startForeground(id, notification, type)
                } else {
                    service.startForeground(id, notification)
                }
                return true
            } catch (e: Exception) {
                Log.w(TAG, "${service.javaClass.simpleName}: foreground type $type refused: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return false
    }

    /** For a start that arrives when there is no longer anything to show. */
    fun placeholder(context: Context): Notification {
        if (Build.VERSION.SDK_INT < 26) return Notification()
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(PLACEHOLDER_CHANNEL, "Jarvis background work", NotificationManager.IMPORTANCE_LOW)
        )
        return Notification.Builder(context, PLACEHOLDER_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Jarvis")
            .build()
    }
}
