package com.jarvis.assistant.mindfresh.play.ui

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.mindfresh.play.Emotion
import com.jarvis.assistant.mindfresh.play.MindFreshLanguage
import com.jarvis.assistant.voice.JarvisVoiceController
import com.jarvis.assistant.tts.engine.JarvisVoiceDispatcher

/**
 * JARVIS's own cloud voice during a game: the same Gemini voice the rest of the app uses, not the phone's built-in
 * text-to-speech. The emotion is passed as a natural-language style instruction ("Say playfully: ...") that the Gemini
 * voice follows, so a roast sounds like a roast and a win sounds excited. Hindi and Hinglish arrive in Devanagari so the
 * accent is right. A new line replaces the one still being spoken. Without a Gemini key nothing is spoken.
 */
class PlaySpeaker(context: Context) {
    private val app = context.applicationContext
    private val dispatcher: JarvisVoiceDispatcher? = runCatching { JarvisVoiceDispatcher.getInstance(app) }.getOrNull()

    private fun hasKey(): Boolean = runCatching { JarvisApp.instance.preferences.apiKey.trim().isNotEmpty() }.getOrDefault(false)

    fun speak(text: String, language: MindFreshLanguage, emotion: Emotion = Emotion.PLAYFUL) {
        if (text.isBlank()) return
        if (!hasKey()) {
            // No Gemini key: still talk, with the phone's own voice, rather than leaving the game silent.
            runCatching { JarvisVoiceController.speakSystemTts(app, text) }
            return
        }
        val d = dispatcher ?: return
        busyUntil = System.currentTimeMillis() + 20_000L
        runCatching { d.speak(styled(text, emotion)) { busyUntil = 0L } }.onFailure { busyUntil = 0L }
    }

    @Volatile private var busyUntil = 0L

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
