package com.jarvis.assistant.mindfresh.play.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import com.jarvis.assistant.mindfresh.play.MindFreshLanguage
import java.util.Locale

/**
 * Lets JARVIS talk during a game with the phone's own text-to-speech engine, so it works offline and instantly, with
 * no dependency on the cloud voice session. A new line replaces the one still being spoken instead of queueing up.
 */
class PlaySpeaker(context: Context) {
    private var engine: TextToSpeech? = null
    private var ready = false
    private var waiting: Pair<String, MindFreshLanguage>? = null

    init {
        engine = runCatching {
            TextToSpeech(context.applicationContext) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (ready) waiting?.let { speak(it.first, it.second) }
                waiting = null
            }
        }.getOrNull()
    }

    fun speak(text: String, language: MindFreshLanguage) {
        val tts = engine ?: return
        if (!ready) { waiting = text to language; return }
        val locale = if (language == MindFreshLanguage.HINDI) Locale("hi", "IN") else Locale("en", "IN")
        var result = tts.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            // Devanagari cannot be read by an English voice, so a missing Hindi voice means staying silent.
            if (language == MindFreshLanguage.HINDI) return
            result = tts.setLanguage(Locale.ENGLISH)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) return
        }
        tts.speak(clean(text), TextToSpeech.QUEUE_FLUSH, null, "mindfresh")
    }

    fun stop() { runCatching { engine?.stop() }; waiting = null }

    fun shutdown() {
        stop()
        runCatching { engine?.shutdown() }
        engine = null
        ready = false
    }

    private fun clean(text: String): String = text.replace("·", ",").replace("…", ".").replace("\n", ". ")
}
