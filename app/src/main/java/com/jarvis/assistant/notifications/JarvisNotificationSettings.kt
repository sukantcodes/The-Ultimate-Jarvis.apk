package com.jarvis.assistant.notifications

import android.content.Context

/** User preferences for JARVIS intelligent notifications and scheduled task announcements. */
class JarvisNotificationSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var workMode: WorkNotificationMode
        get() = WorkNotificationMode.fromName(prefs.getString(KEY_WORK_MODE, WorkNotificationMode.BIG_WORK_ONLY.name))
        set(value) { prefs.edit().putString(KEY_WORK_MODE, value.name).apply() }

    var scheduledToneEnabled: Boolean
        get() = prefs.getBoolean(KEY_SCHEDULED_TONE, true)
        set(value) { prefs.edit().putBoolean(KEY_SCHEDULED_TONE, value).apply() }

    var scheduledVoiceEnabled: Boolean
        get() = prefs.getBoolean(KEY_SCHEDULED_VOICE, true)
        set(value) { prefs.edit().putBoolean(KEY_SCHEDULED_VOICE, value).apply() }

    companion object {
        private const val PREFS_NAME = "jarvis_notification_prefs"
        private const val KEY_WORK_MODE = "work_mode"
        private const val KEY_SCHEDULED_TONE = "scheduled_tone_enabled"
        private const val KEY_SCHEDULED_VOICE = "scheduled_voice_enabled"
    }
}
