package com.jarvis.assistant.study.coding

import android.content.Context

/** Keeps the most recent Live Coding session on disk so it can be reopened after the app is closed. */
object LiveCodingSessionDisk {
    private const val FILE = "jarvis_live_coding_sessions"
    private const val KEY = "latest"

    fun save(context: Context, session: LiveCodingSession) {
        LiveCodingSessionStore.save(session)
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putString(KEY, LiveCodingSessionCodec.toJson(session)).apply()
    }

    /** Latest session from memory, else from disk. Finished sessions are not offered for reopening. */
    fun latestOpen(context: Context): LiveCodingSession? {
        val live = LiveCodingSessionStore.latest()
        if (live != null) return live.takeIf { it.phase != LiveCodingPhase.DONE }
        val json = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        return LiveCodingSessionCodec.fromJson(json)?.takeIf { it.phase != LiveCodingPhase.DONE }?.also { LiveCodingSessionStore.save(it) }
    }
}
