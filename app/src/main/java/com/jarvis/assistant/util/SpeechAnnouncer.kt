package com.jarvis.assistant.util

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.tts.engine.JarvisVoiceDispatcher
import com.jarvis.assistant.tts.model.SpeakerProfile
import com.jarvis.assistant.tts.model.VoiceEngineType

/**
 * Speaks short system announcements (battery, charging, notifications, finished tasks) in Jarvis's real voice: the live
 * session when it is running, otherwise the Gemini cloud voice. The phone's own text-to-speech is never used.
 * With no Gemini key and no live session an announcement is simply not spoken.
 */
class SpeechAnnouncer(context: Context) {
    private val appContext = context.applicationContext

    fun say(text: String) {
        if (text.isBlank()) return
        if (JarvisConversationService.announceMessage(text)) return
        val key = (appContext as? JarvisApp)?.preferences?.apiKey?.trim().orEmpty()
        if (key.isBlank()) return
        val dispatcher = JarvisVoiceDispatcher.getInstance(appContext)
        dispatcher.cloudEngine.speak(dispatcher.sanitizeForSpeech(text), SpeakerProfile.defaultFor(VoiceEngineType.CLOUD_GEMINI))
    }

    fun shutdown() {
        // Nothing to release: there is no speech engine on this phone to shut down.
    }
}
