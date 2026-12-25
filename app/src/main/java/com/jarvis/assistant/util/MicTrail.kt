package com.jarvis.assistant.util

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File

/**
 * Breadcrumbs for the typing box's microphone. A native crash (offline voice engine, audio driver)
 * kills the process without any Java exception, so [CrashReporter] sees nothing. Each step of
 * starting the mic is written to disk first; if the app then dies, the next launch knows where.
 */
object MicTrail {
    private const val FILE = "mic_trail.txt"
    private const val PREFS = "mic_safety"
    private const val KEY_NO_OFFLINE = "offline_words_off"

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)

    fun mark(context: Context, step: String) {
        runCatching { file(context).appendText("${System.currentTimeMillis()} $step\n") }
    }

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }

    /** True after the app once died natively while the offline engine was writing words. */
    fun offlineWordsDisabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_NO_OFFLINE, false)

    /**
     * At launch: a report when the last run died while the mic was on, else null. When the death was
     * inside the offline engine, live offline words are switched off so the mic works next time.
     */
    fun consumeCrashReport(context: Context): String? {
        val f = file(context)
        if (!f.isFile) return null
        val trail = runCatching { f.readText() }.getOrDefault("").takeLast(2000)
        val started = trail.lineSequence().firstOrNull()?.substringBefore(' ')?.toLongOrNull() ?: 0L
        f.delete()
        var reason = "unknown"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val exit = runCatching { manager?.getHistoricalProcessExitReasons(context.packageName, 0, 5) }.getOrNull()
                ?.firstOrNull { it.timestamp >= started && it.processName == context.packageName }
            // Swiping the app away or a normal restart is not a crash.
            val crashed = exit != null && exit.reason in setOf(
                ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
                ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_ANR
            )
            if (!crashed) return null
            reason = "reason=${exit!!.reason} status=${exit.status} ${exit.description.orEmpty()}"
        }
        if (trail.contains("offline-words")) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_NO_OFFLINE, true).apply()
        }
        return "Native crash while the microphone was on\n$reason\nPhone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n\n$trail"
    }
}
