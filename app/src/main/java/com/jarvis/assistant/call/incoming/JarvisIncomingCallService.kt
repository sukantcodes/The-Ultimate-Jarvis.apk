package com.jarvis.assistant.call.incoming

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Lightweight `phoneCall` foreground service hosting active incoming-call ringing (Android 14+ compliant).
 */
class JarvisIncomingCallService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val state = JarvisCallManager.activeRing.value
        // The call may already be answered or declined by the time this runs; go foreground anyway.
        val notification = if (state != null) JarvisCallManager.buildIncomingNotification(this, state)
        else com.jarvis.assistant.background.ForegroundStartGuard.placeholder(this)
        val id = if (state != null) JarvisCallManager.NOTIFICATION_ID else JarvisCallManager.NOTIFICATION_ID + 1
        val inForeground = com.jarvis.assistant.background.ForegroundStartGuard.promote(this, id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
        if (com.jarvis.assistant.background.ForegroundStartGuard.promoted(this) || state == null || !inForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_RING = "com.jarvis.assistant.call.incoming.ACTION_RING"
    }
}
