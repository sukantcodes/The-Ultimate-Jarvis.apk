package com.jarvis.assistant.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIVoiceManager
import com.jarvis.assistant.tts.engine.JarvisVoiceDispatcher
import java.util.Locale

/**
 * Unified Voice Controller for all nine AI identities.
 *
 * Strictly zero Android device TextToSpeech. Routes every turn strictly through the active
 * identity's isolated cloud voice profile via [AIVoiceManager].
 */
object JarvisVoiceController {

    private const val TAG = "JarvisVoiceController"

    @Volatile private var isSpeakingState: Boolean = false
    @Volatile private var lastSpokenTurnId: String = ""

    private val listeners = mutableListOf<(Boolean) -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun isSpeaking(): Boolean =
        isSpeakingState ||
            JarvisConversationService.conversationState.value == ConversationState.SPEAKING ||
            com.jarvis.assistant.study.StudyBoardController.isNarrating.value

    fun addSpeakingStateListener(listener: (Boolean) -> Unit) {
        synchronized(listeners) {
            listeners.add(listener)
        }
        listener(isSpeaking())
    }

    fun removeSpeakingStateListener(listener: (Boolean) -> Unit) {
        synchronized(listeners) {
            listeners.remove(listener)
        }
    }

    private fun notifySpeakingState(speaking: Boolean) {
        isSpeakingState = speaking
        mainHandler.post {
            synchronized(listeners) {
                listeners.forEach { it(speaking) }
            }
        }
    }

    fun interruptIfSpeaking(reason: String = "user barge-in"): Boolean {
        if (isSpeaking()) {
            Log.i(TAG, "Interrupting speaking immediately: $reason")
            stopSpeaking()
            return true
        }
        return false
    }

    fun shouldInterruptForPhrase(phrase: String): Boolean {
        val clean = phrase.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return false
        if (com.jarvis.assistant.identity.AIIdentityCommandRouter.detectWakeIdentity(clean) != null) {
            return true
        }
        val interruptKeywords = listOf(
            "stop", "shut up", "pause", "wait", "hold on", "cancel", "quiet", "silence"
        )
        return interruptKeywords.any { clean.contains(it) }
    }

    fun prewarm(context: Context) {
        Log.i(TAG, "Device TTS is permanently disabled; all voices use isolated cloud synthesis.")
    }

    fun isJarvisLiveVoiceAvailable(context: Context): Boolean {
        val app = (context.applicationContext as? JarvisApp) ?: return false
        return app.preferences.apiKey.trim().isNotBlank()
    }

    @Volatile private var isStoppingStateExecution: Boolean = false

    fun speakTurnResponse(
        context: Context,
        turnId: String,
        userPrompt: String?,
        fullResponse: String,
        forceTts: Boolean = false
    ) {
        if (turnId.isNotBlank() && turnId == lastSpokenTurnId) {
            Log.d(TAG, "Turn $turnId already spoken; suppressing duplicate invocation.")
            return
        }

        val shortSpokenText = SpokenSummaryGenerator.generateSummary(userPrompt, fullResponse)
        if (shortSpokenText.isBlank()) return

        if (isSpeakingState) stopSpeaking()
        if (turnId.isNotBlank()) lastSpokenTurnId = turnId

        try {
            val activeId = AIIdentityManager.currentId(context)
            notifySpeakingState(true)
            AIVoiceManager.speak(
                context = context,
                identityId = activeId,
                text = shortSpokenText,
                isPreview = false,
                onError = { notifySpeakingState(false) },
                onComplete = { notifySpeakingState(false) }
            )
        } catch (e: Exception) {
            Log.e(TAG, "AIVoiceManager speak failed", e)
            notifySpeakingState(false)
        }
    }

    /** Device system TTS is strictly prohibited and never invoked. */
    fun speakSystemTts(context: Context, text: String) {
        Log.w(TAG, "Device TTS is permanently prohibited; ignoring speakSystemTts")
    }

    /** Kept as a no-op hook for dispatcher compatibility; no legacy device TTS exists. */
    fun stopLegacyTts() = Unit

    fun stopSpeaking() {
        if (isStoppingStateExecution) return
        isStoppingStateExecution = true
        try {
            AIIdentityManager.audioSessions.revokeActive("voice_controller_stop")
            runCatching { JarvisConversationService.interruptPlayback() }
            runCatching { JarvisConversationService.stopCurrentResponseImmediately() }
            runCatching {
                JarvisVoiceDispatcher.getInstance(JarvisApp.instance).stopEngines()
            }
            notifySpeakingState(false)
        } finally {
            isStoppingStateExecution = false
        }
    }

    fun release() {
        stopSpeaking()
    }
}
