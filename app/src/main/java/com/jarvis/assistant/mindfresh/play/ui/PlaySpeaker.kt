package com.jarvis.assistant.mindfresh.play.ui

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.mindfresh.play.Emotion
import com.jarvis.assistant.mindfresh.play.MindFreshLanguage
import com.jarvis.assistant.tts.engine.JarvisVoiceDispatcher
import com.jarvis.assistant.tts.model.VoiceEngineType

/** Why JARVIS could not be heard, so the screen can say so instead of staying silently mute. */
enum class VoiceProblem { NO_VOICE_CONFIGURED, PLAYBACK_FAILED }

/**
 * JARVIS's own cloud voice during a game: the same voice the rest of the app uses (Gemini when a Gemini key is set),
 * not the phone's built-in text-to-speech, which this app has switched off everywhere. With Gemini the emotion goes as a
 * natural-language style instruction ("Say playfully: ..."). A new line replaces the one still being spoken.
 */
class PlaySpeaker(context: Context, private val onProblem: (VoiceProblem?) -> Unit = {}) {
    private val app = context.applicationContext
    private val dispatcher: JarvisVoiceDispatcher? = runCatching { JarvisVoiceDispatcher.getInstance(app) }.getOrNull()
    @Volatile private var busyUntil = 0L

    private fun hasGeminiKey(): Boolean = runCatching { JarvisApp.instance.preferences.apiKey.trim().isNotEmpty() }.getOrDefault(false)

    fun speak(text: String, language: MindFreshLanguage, emotion: Emotion = Emotion.PLAYFUL) {
        if (text.isBlank()) return
        val d = dispatcher
        val engine = runCatching { d?.getActiveEngineType() }.getOrNull()
        if (d == null || engine == null || engine == VoiceEngineType.NONE) { onProblem(VoiceProblem.NO_VOICE_CONFIGURED); return }
        val line = if (hasGeminiKey()) styled(text, emotion) else text
        val started = System.currentTimeMillis()
        busyUntil = started + 20_000L
        runCatching {
            d.speak(line) {
                busyUntil = 0L
                // A long line that "finished" in well under a second never played: the voice service failed.
                if (System.currentTimeMillis() - started < 600L && text.length > 25) onProblem(VoiceProblem.PLAYBACK_FAILED) else onProblem(null)
            }
        }.onFailure { busyUntil = 0L; onProblem(VoiceProblem.PLAYBACK_FAILED) }
    }

    /** Waits (up to [maxMs]) for the line being spoken to finish, so a new comment never cuts a roast in half. */
    suspend fun awaitIdle(maxMs: Long) {
        val end = System.currentTimeMillis() + maxMs
        while (busyUntil > System.currentTimeMillis() && System.currentTimeMillis() < end) kotlinx.coroutines.delay(150)
    }

    fun stop() { busyUntil = 0L; runCatching { dispatcher?.stop() } }

    fun shutdown() = stop()

    companion object {
        /** The Gemini voice reads the instruction before the colon as direction, not as words to say. */
        fun styled(text: String, emotion: Emotion): String = "Say ${emotion.voiceStyle}: ${text.trim()}"
    }
}
