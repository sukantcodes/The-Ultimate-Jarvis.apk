package com.jarvis.assistant.mindfresh.play.ui

import android.content.Context
import com.jarvis.assistant.mindfresh.play.Emotion
import com.jarvis.assistant.mindfresh.play.MindFreshLanguage
import com.jarvis.assistant.study.voice.StudyVoice
import com.jarvis.assistant.tts.engine.JarvisVoiceDispatcher
import com.jarvis.assistant.tts.model.VoiceEngineType
import java.util.Locale

/** Why JARVIS could not use its configured voice, so the screen can explain a failure instead of staying silent. */
enum class VoiceProblem { NO_VOICE_CONFIGURED, PLAYBACK_FAILED }

/**
 * MindFresh commentary uses the same configured Gemini Live voice as Study Board when Gemini is selected.
 * If Live is unavailable, StudyVoice first tries its existing cloud fallback, then the original dispatcher is tried
 * to preserve the game's previous REST/system-TTS fallback behavior. ElevenLabs continues through the dispatcher.
 */
class PlaySpeaker(context: Context, private val onProblem: (VoiceProblem?, String?) -> Unit = { _, _ -> }) {
    private val app = context.applicationContext
    private val dispatcher: JarvisVoiceDispatcher? = runCatching { JarvisVoiceDispatcher.getInstance(app) }.getOrNull()
    @Volatile private var busyUntil = 0L
    @Volatile private var liveVoice: StudyVoice? = null

    fun speak(text: String, language: MindFreshLanguage, emotion: Emotion = Emotion.PLAYFUL) {
        if (text.isBlank()) return
        val d = dispatcher
        val engine = runCatching { d?.getActiveEngineType() }.getOrNull()
        if (d == null || engine == null || engine == VoiceEngineType.NONE) {
            onProblem(VoiceProblem.NO_VOICE_CONFIGURED, null)
            return
        }

        busyUntil = System.currentTimeMillis() + 20_000L
        // Stop the previous MindFresh utterance regardless of which backend produced it.
        runCatching { liveVoice?.stop() }
        runCatching { d.stop() }

        if (engine == VoiceEngineType.CLOUD_GEMINI) {
            speakWithGeminiLive(d, text, language)
        } else {
            speakWithExistingDispatcher(d, text)
        }
    }

    private fun speakWithGeminiLive(d: JarvisVoiceDispatcher, text: String, language: MindFreshLanguage) {
        val voice = runCatching {
            liveVoice ?: StudyVoice(app, manageWakeWordDuringSpeech = false).also { liveVoice = it }
        }.getOrNull()
        if (voice == null) {
            speakWithExistingDispatcher(d, text, "Could not initialize Gemini Live")
            return
        }

        val languageHint = when (language) {
            MindFreshLanguage.ENGLISH -> "English"
            MindFreshLanguage.HINDI -> "Hindi"
            MindFreshLanguage.HINGLISH -> "Hinglish"
        }
        voice.setCallback(object : StudyVoice.Callback {
            override fun onFinished(token: Long, ok: Boolean, reason: String) {
                if (ok) {
                    busyUntil = 0L
                    onProblem(null, null)
                } else {
                    // Preserve the existing Gemini REST/system-TTS fallback if Live and StudyVoice's own fallback fail.
                    speakWithExistingDispatcher(d, text, reason.ifBlank { "Gemini Live speech failed" })
                }
            }
        })

        runCatching {
            voice.warmUp(languageHint)
            voice.speak(text, Locale.getDefault(), languageHint)
        }.onFailure {
            speakWithExistingDispatcher(d, text, it.message ?: it.javaClass.simpleName)
        }
    }

    private fun speakWithExistingDispatcher(d: JarvisVoiceDispatcher, text: String, liveFailure: String? = null) {
        runCatching {
            d.speak(text) {
                busyUntil = 0L
                val detail = d.cloudEngine.lastError ?: liveFailure
                if (detail != null) onProblem(VoiceProblem.PLAYBACK_FAILED, detail)
                else onProblem(null, null)
            }
        }.onFailure {
            busyUntil = 0L
            onProblem(VoiceProblem.PLAYBACK_FAILED, it.message ?: it.javaClass.simpleName)
        }
    }

    /** Waits (up to [maxMs]) for the line being spoken to finish, so a new comment never cuts a line in half. */
    suspend fun awaitIdle(maxMs: Long) {
        val end = System.currentTimeMillis() + maxMs
        while (busyUntil > System.currentTimeMillis() && System.currentTimeMillis() < end) kotlinx.coroutines.delay(150)
    }

    fun stop() {
        busyUntil = 0L
        runCatching { liveVoice?.stop() }
        runCatching { dispatcher?.stop() }
    }

    fun shutdown() {
        stop()
        runCatching { liveVoice?.shutdown() }
        liveVoice = null
    }
}
