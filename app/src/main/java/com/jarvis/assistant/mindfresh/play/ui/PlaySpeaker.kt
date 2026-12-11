package com.jarvis.assistant.mindfresh.play.ui

import android.content.Context
import com.jarvis.assistant.mindfresh.play.Emotion
import com.jarvis.assistant.mindfresh.play.MindFreshLanguage
import com.jarvis.assistant.tts.engine.JarvisVoiceDispatcher
import com.jarvis.assistant.tts.model.VoiceEngineType

/** Why JARVIS could not be heard, so the screen can say so instead of staying silently mute. */
enum class VoiceProblem { NO_VOICE_CONFIGURED, PLAYBACK_FAILED }

/**
 * JARVIS's own cloud voice during a game: the same voice the rest of the app uses (Gemini when a Gemini key is set),
 * not the phone's built-in text-to-speech, which this app has switched off everywhere. Speech models read every word they
 * are given aloud, so the text is sent verbatim; the mood lives in the wording itself. A new line replaces the one still
 * being spoken, and a failure is reported with the reason so the screen can show it.
 */
class PlaySpeaker(context: Context, private val onProblem: (VoiceProblem?, String?) -> Unit = { _, _ -> }) {
    private val app = context.applicationContext
    private val dispatcher: JarvisVoiceDispatcher? = runCatching { JarvisVoiceDispatcher.getInstance(app) }.getOrNull()
    @Volatile private var busyUntil = 0L

    fun speak(text: String, language: MindFreshLanguage, emotion: Emotion = Emotion.PLAYFUL) {
        if (text.isBlank()) return
        val d = dispatcher
        val engine = runCatching { d?.getActiveEngineType() }.getOrNull()
        if (d == null || engine == null || engine == VoiceEngineType.NONE) { onProblem(VoiceProblem.NO_VOICE_CONFIGURED, null); return }
        busyUntil = System.currentTimeMillis() + 20_000L
        runCatching {
            d.speak(text) {
                busyUntil = 0L
                val why = d.cloudEngine.lastError
                if (why != null) onProblem(VoiceProblem.PLAYBACK_FAILED, why) else onProblem(null, null)
            }
        }.onFailure { busyUntil = 0L; onProblem(VoiceProblem.PLAYBACK_FAILED, it.javaClass.simpleName) }
    }

    /** Waits (up to [maxMs]) for the line being spoken to finish, so a new comment never cuts a roast in half. */
    suspend fun awaitIdle(maxMs: Long) {
        val end = System.currentTimeMillis() + maxMs
        while (busyUntil > System.currentTimeMillis() && System.currentTimeMillis() < end) kotlinx.coroutines.delay(150)
    }

    fun stop() { busyUntil = 0L; runCatching { dispatcher?.stop() } }

    fun shutdown() = stop()
}
