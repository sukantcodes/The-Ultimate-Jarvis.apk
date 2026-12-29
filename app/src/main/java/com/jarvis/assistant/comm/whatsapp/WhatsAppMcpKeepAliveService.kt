package com.jarvis.assistant.comm.whatsapp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.jarvis.assistant.background.ForegroundStartGuard
import com.jarvis.assistant.ui.connectors.ConnectorsActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps the local `edouard-claude/whatsapp-mcp` supervisor watchdog alive independently of
 * whether Chatbox or ConnectorsActivity is open. Restarts cleanly on OS reclaim via START_STICKY
 * whenever the user has enabled WhatsApp MCP.
 */
class WhatsAppMcpKeepAliveService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watchdogJob: Job? = null
    @Volatile private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        ensureChannel(this)
        val notification = buildNotification(this, TermuxWhatsAppRuntimeManager.state.value)
        val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            intArrayOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            intArrayOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }
        // Foreground first, always: deciding to stop before this is what crashed the app.
        val inForeground = ForegroundStartGuard.promote(this, NOTIFICATION_ID, notification, *types)
        val stopRequested = ForegroundStartGuard.promoted(this)
        val enabled = TermuxWhatsAppRuntimeManager.isEnabledByUser(this)
        // Not enabled yet is normal during a first install or pairing; only a system restart has nothing to do.
        if (!inForeground || stopRequested || (!enabled && intent == null)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (watchdogJob?.isActive != true) {
            watchdogJob = scope.launch {
                while (isActive) {
                    delay(WATCHDOG_INTERVAL_MS)
                    val on = TermuxWhatsAppRuntimeManager.isEnabledByUser(this@WhatsAppMcpKeepAliveService)
                    if (!on && !TermuxWhatsAppRuntimeManager.isBusy) break
                    runCatching { TermuxWhatsAppRuntimeManager.watchdogTick(this@WhatsAppMcpKeepAliveService) }
                }
                if (isActive) stopSelf(lastStartId)
            }
        }
        return if (enabled) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        watchdogJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_whatsapp_mcp"
        private const val NOTIFICATION_ID = 7428
        private const val WATCHDOG_INTERVAL_MS = 60_000L

        fun start(context: Context) {
            try {
                ForegroundStartGuard.start(context, Intent(context, WhatsAppMcpKeepAliveService::class.java))
            } catch (_: Exception) {
                // Android 12+ may restrict FGS start from background; JarvisApp restores on next foreground open.
            }
        }

        fun stop(context: Context) {
            try {
                ForegroundStartGuard.stop(context, Intent(context, WhatsAppMcpKeepAliveService::class.java))
            } catch (_: Exception) {
            }
        }

        fun updateNotificationIfRunning(context: Context, snap: WhatsAppRuntimeSnapshot) {
            if (!snap.enabledByUser) return
            try {
                ensureChannel(context)
                val nm = context.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification(context, snap))
            } catch (_: Exception) {
            }
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= 26) {
                val nm = context.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "WhatsApp MCP Runtime", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Shows live health of JARVIS's local Termux WhatsApp MCP server."
                    }
                )
            }
        }

        private fun buildNotification(context: Context, snap: WhatsAppRuntimeSnapshot): Notification {
            val openIntent = Intent(context, ConnectorsActivity::class.java).apply {
                putExtra("connect_app", "whatsapp_mcp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            val pi = PendingIntent.getActivity(context, NOTIFICATION_ID, openIntent, flags)
            val text = when (snap.state) {
                WhatsAppRuntimeState.CONNECTED -> "Connected · ${snap.discoveredToolCount} MCP tools live"
                else -> "${snap.state.label} · ${snap.statusDetail.take(80)}"
            }
            val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL_ID) else Notification.Builder(context)
            return builder
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("WhatsApp MCP (${snap.state.label})")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .build()
        }
    }
}
