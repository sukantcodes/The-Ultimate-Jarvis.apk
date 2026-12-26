package com.jarvis.assistant.call.incoming

import android.content.Context
import android.content.SharedPreferences

/** Persistent settings for Jarvis-initiated incoming calls (Section J). */
class CallSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var mode: CallDecision.CallMode
        get() {
            val raw = prefs.getString(KEY_MODE, CallDecision.CallMode.BIG_WORK_ONLY.name)
            return runCatching { CallDecision.CallMode.valueOf(raw ?: "") }
                .getOrDefault(CallDecision.CallMode.BIG_WORK_ONLY)
        }
        set(value) = prefs.edit().putString(KEY_MODE, value.name).apply()

    var allowUrgentCalls: Boolean
        get() = prefs.getBoolean(KEY_ALLOW_URGENT, true)
        set(value) = prefs.edit().putBoolean(KEY_ALLOW_URGENT, value).apply()

    var quietStartHour: Int
        get() = prefs.getInt(KEY_QUIET_START, 23).coerceIn(0, 23)
        set(value) = prefs.edit().putInt(KEY_QUIET_START, value.coerceIn(0, 23)).apply()

    var quietEndHour: Int
        get() = prefs.getInt(KEY_QUIET_END, 7).coerceIn(0, 23)
        set(value) = prefs.edit().putInt(KEY_QUIET_END, value.coerceIn(0, 23)).apply()

    var ringtoneUriString: String?
        get() = prefs.getString(KEY_RINGTONE_URI, null)
        set(value) = prefs.edit().putString(KEY_RINGTONE_URI, value).apply()

    companion object {
        private const val PREFS_NAME = "jarvis_incoming_call_settings"
        private const val KEY_MODE = "call_mode"
        private const val KEY_ALLOW_URGENT = "allow_urgent_calls"
        private const val KEY_QUIET_START = "quiet_start_hour"
        private const val KEY_QUIET_END = "quiet_end_hour"
        private const val KEY_RINGTONE_URI = "ringtone_uri"
        const val MAX_RING_DURATION_MS = 30_000L
    }
}
