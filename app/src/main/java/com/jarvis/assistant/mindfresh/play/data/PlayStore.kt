package com.jarvis.assistant.mindfresh.play.data

import android.content.Context
import android.content.SharedPreferences
import com.jarvis.assistant.mindfresh.play.Difficulty
import com.jarvis.assistant.mindfresh.play.SessionCodec
import com.jarvis.assistant.mindfresh.play.SessionSnapshot

/**
 * Small on-device store for MindFresh: one saved (interrupted) game per title, coach progress and a few settings.
 * Everything stays local; nothing here touches the network or the chat history.
 */
class PlayStore(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun saveSession(snapshot: SessionSnapshot) {
        prefs.edit()
            .putString(sessionKey(snapshot.setup.gameId), SessionCodec.encode(snapshot))
            .putString(KEY_LAST_GAME, snapshot.setup.gameId)
            .apply()
    }

    /** The saved game for [gameId], or null when none exists or the data is unreadable. */
    fun loadSession(gameId: String): SessionSnapshot? =
        prefs.getString(sessionKey(gameId), null)?.let { SessionCodec.decode(it) }

    fun clearSession(gameId: String) {
        val editor = prefs.edit().remove(sessionKey(gameId))
        if (prefs.getString(KEY_LAST_GAME, null) == gameId) editor.remove(KEY_LAST_GAME)
        editor.apply()
    }

    fun hasSavedSession(gameId: String): Boolean = loadSession(gameId) != null

    /** The most recently played title that still has a saved game. */
    fun lastSavedGameId(): String? =
        prefs.getString(KEY_LAST_GAME, null)?.takeIf { hasSavedSession(it) }

    fun completedDrills(): Set<String> = prefs.getStringSet(KEY_DRILLS, emptySet()).orEmpty().toSet()

    fun markDrillCompleted(drillId: String) {
        prefs.edit().putStringSet(KEY_DRILLS, completedDrills() + drillId).apply()
    }

    var difficulty: Difficulty
        get() = runCatching { Difficulty.valueOf(prefs.getString(KEY_DIFFICULTY, Difficulty.MEDIUM.name).orEmpty()) }.getOrDefault(Difficulty.MEDIUM)
        set(value) { prefs.edit().putString(KEY_DIFFICULTY, value.name).apply() }

    /** Spoken JARVIS commentary is off by default: it uses the cloud voice, while the games themselves are fully offline. */
    var voiceCommentary: Boolean
        get() = prefs.getBoolean(KEY_VOICE, false)
        set(value) { prefs.edit().putBoolean(KEY_VOICE, value).apply() }

    var coachAssist: Boolean
        get() = prefs.getBoolean(KEY_COACH_ASSIST, false)
        set(value) { prefs.edit().putBoolean(KEY_COACH_ASSIST, value).apply() }

    private fun sessionKey(gameId: String) = "session_$gameId"

    private companion object {
        const val FILE = "mindfresh_play"
        const val KEY_LAST_GAME = "last_game"
        const val KEY_DRILLS = "coach_completed"
        const val KEY_DIFFICULTY = "difficulty"
        const val KEY_VOICE = "voice_commentary"
        const val KEY_COACH_ASSIST = "coach_assist"
    }
}
