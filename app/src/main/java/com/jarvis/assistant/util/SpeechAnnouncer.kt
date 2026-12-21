package com.jarvis.assistant.util

import android.content.Context
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIVoiceManager

/**
 * Speaks short system announcements (battery, charging, notifications, finished tasks) in the
 * active AI identity's real voice: the live session when running, otherwise that identity's
 * isolated cloud voice. Android device TextToSpeech is never used.
 */
class SpeechAnnouncer(context: Context) {
    private val appContext = context.applicationContext

    fun say(text: String) {
        if (text.isBlank()) return
        if (JarvisConversationService.announceMessage(text)) return
        val activeId = AIIdentityManager.currentId(appContext)
        AIVoiceManager.speak(appContext, activeId, text, isPreview = false)
    }

    fun shutdown() {
        // Nothing to release: no device TTS engine is ever instantiated.
    }
}
