package com.jarvis.assistant.comm.compat

import android.content.Context
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.comm.client.JcieApiClient
import com.jarvis.assistant.owner.DeviceTelemetry
import com.jarvis.assistant.udn.UdnSettings

/**
 * Syncs this Android device's compatibility profile and capability report to `jcie-api`
 * independently from every other registered device on the user's account.
 */
object CapabilityReporter {
    private const val PREFS = "jarvis_jcie_sync"
    private const val KEY_CURSOR = "sync_cursor"
    private const val KEY_LAST_REPORT_MS = "last_report_ms"
    private const val REPORT_INTERVAL_MS = 6L * 60 * 60 * 1000L

    suspend fun syncIfDue(context: Context, force: Boolean = false): JcieApiClient.Result<Long>? {
        if (!AuthManager.isSignedIn.value) return null
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(KEY_LAST_REPORT_MS, 0L) < REPORT_INTERVAL_MS) {
            return JcieApiClient.Result.Ok(prefs.getLong(KEY_CURSOR, 0L))
        }
        val installId = DeviceTelemetry.getOrCreateInstallId(app)
        val udnDeviceId = UdnSettings.get(app).deviceId
        val report = DeviceCompatibilityProfile.inspect(app)
        val result = JcieApiClient.registerDevice(installId, udnDeviceId, report)
        if (result is JcieApiClient.Result.Ok) {
            prefs.edit()
                .putLong(KEY_LAST_REPORT_MS, now)
                .putLong(KEY_CURSOR, result.data)
                .apply()
        }
        return result
    }

    fun savedCursor(context: Context): Long =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_CURSOR, 0L)

    fun saveCursor(context: Context, cursor: Long) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_CURSOR, cursor.coerceAtLeast(0L))
            .apply()
    }
}
