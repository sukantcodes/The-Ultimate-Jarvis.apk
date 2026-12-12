package com.jarvis.assistant.mindfresh.play.ui

import android.content.Context
import com.jarvis.assistant.mindfresh.play.Emotion
import com.jarvis.assistant.mindfresh.play.MindFreshLanguage
import com.jarvis.assistant.study.voice.StudyVoice

/** Why JARVIS could not be heard, so the screen can say so instead of staying silently mute. */
enum class VoiceProblem { NO_VOICE_CONFIGURED, PLAYBACK_FAILED }

/**
 * JARVIS's voice during a game. It uses the same speech stack as JARVIS's lessons (live Gemini voice streaming with a
 * REST fallback that always picks a current model, or the chosen ElevenLabs voice), not the phone's built-in
 * text-to-speech. Speech models read every word they are given aloud, so text is sent verbatim; the mood lives in the
 * wording. A new line replaces the one still being spoken, and a failure is reported with its reason.
 */
class PlaySpeaker(context: Context, private val onProblem: (VoiceProblem?, String?) -> Unit = { _, _ -> }) {
    private val voice = StudyVoice(context.applicationContext)
    @Volatile private var busy = false

    init {
        voice.setCallback(object : StudyVoice.Callback {
            override fun onStarted(token: Long, cloud: Boolean) { busy = true; onProblem(null, null) }
            override fun onFinished(token: Long, ok: Boolean, reason: String) {
                busy = false
                if (!ok && reason.isNotBlank()) onProblem(VoiceProblem.PLAYBACK_FAILED, reason)
            }
            override fun onNote(text: String) { onProblem(VoiceProblem.PLAYBACK_FAILED, text) }
        })
    }

    @Suppress("UNUSED_PARAMETER")
    fun speak(text: String, language: MindFreshLanguage, emotion: Emotion = Emotion.PLAYFUL) {
        if (text.isBlank()) return
        if (!voice.cloudAvailable()) {
            onProblem(VoiceProblem.NO_VOICE_CONFIGURED, null)
            return
        }
        busy = true
        runCatching { voice.speak(text.trim(), java.util.Locale.getDefault(), "Auto") }
            .onFailure { busy = false; onProblem(VoiceProblem.PLAYBACK_FAILED, it.javaClass.simpleName) }
    }

    /** Waits (up to [maxMs]) for the line being spoken to finish, so a new comment never cuts a roast in half. */
    suspend fun awaitIdle(maxMs: Long) {
        val end = System.currentTimeMillis() + maxMs
        while (busy && System.currentTimeMillis() < end) kotlinx.coroutines.delay(150)
    }

    fun stop() { busy = false; runCatching { voice.stop() } }

    fun shutdown() { busy = false; runCatching { voice.shutdown() } }
}
