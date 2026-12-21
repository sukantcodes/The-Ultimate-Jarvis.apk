package com.jarvis.assistant.tts.engine

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIVoiceManager
import com.jarvis.assistant.tts.model.SpeakerProfile
import com.jarvis.assistant.tts.model.VoiceEngineType
import com.jarvis.assistant.voice.JarvisVoiceController

/**
 * Master dispatcher for speech synthesis: strict text sanitization, then the active identity's
 * isolated cloud voice (Google AI Studio / Gemini or ElevenLabs).
 *
 * Root-cause fix: previously forced `SpeakerProfile.defaultFor(CLOUD_GEMINI)` ("Charon") whenever a
 * Gemini key existed, silently overriding ULTRON ("Algenib"), KYRAA ("Sulafat"), and every other
 * identity's voice profile. Now strictly honours [overrideSpeaker] and the active identity profile.
 */
class JarvisVoiceDispatcher private constructor(private val context: Context) {

    companion object {
        private const val TAG = "JarvisVoiceDispatcher"
        private const val PREFS_NAME = "tts_engine_settings"
        private const val KEY_ACTIVE_ENGINE = "active_engine_type"

        @Volatile
        private var instance: JarvisVoiceDispatcher? = null

        fun getInstance(context: Context): JarvisVoiceDispatcher {
            return instance ?: synchronized(this) {
                instance ?: JarvisVoiceDispatcher(context.applicationContext).also { instance = it }
            }
        }
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val cloudEngine: CloudVoiceEngine = CloudVoiceEngine(context)

    @Volatile private var isStoppingDispatcher: Boolean = false

    private fun hasGeminiKey(): Boolean =
        (context.applicationContext as? JarvisApp)?.preferences?.apiKey?.trim()?.isNotEmpty() == true

    fun getActiveEngineType(): VoiceEngineType {
        val activeId = AIIdentityManager.currentId(context)
        val settings = AIIdentityManager.voiceSettings(context, activeId)
        val resolved = AIVoiceManager.resolveEngineType(context, settings)
        if (resolved != VoiceEngineType.NONE) return resolved

        val saved = prefs.getString(KEY_ACTIVE_ENGINE, null)
        val engine = VoiceEngineType.entries.firstOrNull { it.id == saved }
        if (engine != null && engine != VoiceEngineType.NONE) return engine
        return if (hasGeminiKey()) VoiceEngineType.CLOUD_GEMINI else VoiceEngineType.NONE
    }

    /** Returns the active identity's isolated SpeakerProfile — never forces Charon for other identities. */
    fun getActiveSpeaker(): SpeakerProfile {
        val activeId = AIIdentityManager.currentId(context)
        return AIVoiceManager.resolveSpeakerProfile(context, activeId)
    }

    /**
     * Strict text sanitization filter: strips fenced code blocks, inline code, JSON payloads, URLs,
     * and markdown formatting so speech sounds purely natural.
     */
    fun sanitizeForSpeech(input: String): String {
        var text = input
        text = text.replace(Regex("```[\\s\\S]*?```"), "")
        text = text.replace(Regex("`[^`]*`"), "")
        text = text.replace(Regex("\\{[\\s\\S]*?\\}"), "")
        text = text.replace(Regex("!\\[[^\\]]*\\]\\([^\\)]+\\)"), "")
        text = text.replace(Regex("\\[([^\\]]+)\\]\\([^\\)]+\\)"), "$1")
        text = text.replace(Regex("https?://\\S+"), "")
        text = text.replace(Regex("[#*~_>•]"), "")
        text = text.replace(Regex("<[^>]+>"), "")
        text = text.replace(Regex("\\s+"), " ").trim()
        return text
    }

    /**
     * Dispatches speech using [overrideSpeaker] if provided, otherwise the active identity's
     * isolated voice profile via [AIVoiceManager]. Never overrides another identity's voice.
     */
    fun speak(
        rawText: String,
        overrideSpeaker: SpeakerProfile? = null,
        onComplete: (() -> Unit)? = null
    ) {
        val cleanSpeech = sanitizeForSpeech(rawText)
        if (cleanSpeech.isBlank()) {
            onComplete?.invoke()
            return
        }

        stop()

        if (overrideSpeaker == null) {
            val activeId = AIIdentityManager.currentId(context)
            AIVoiceManager.speak(
                context = context,
                identityId = activeId,
                text = cleanSpeech,
                isPreview = false,
                onError = null,
                onComplete = onComplete
            )
            return
        }

        when (overrideSpeaker.engineType) {
            VoiceEngineType.CLOUD_GEMINI, VoiceEngineType.CLOUD_ELEVENLABS -> {
                Log.i(TAG, "Dispatching isolated speaker ${overrideSpeaker.displayName} (${overrideSpeaker.cloudVoiceIdentifier})")
                val targetId = com.jarvis.assistant.identity.AIIdentityId.entries
                    .getOrNull(overrideSpeaker.speakerId) ?: AIIdentityManager.currentId(context)
                val settings = AIIdentityManager.voiceSettings(context, targetId)
                val token = AIIdentityManager.audioSessions.beginSession(
                    identityId = targetId,
                    voiceName = overrideSpeaker.cloudVoiceIdentifier,
                    engineId = overrideSpeaker.engineType.id
                )
                cloudEngine.speakIsolated(
                    text = cleanSpeech,
                    speakerProfile = overrideSpeaker,
                    sessionToken = token,
                    sessionManager = AIIdentityManager.audioSessions,
                    speed = settings.speed,
                    volume = settings.volume,
                    onFrequency = null,
                    onError = null,
                    onComplete = {
                        AIIdentityManager.audioSessions.endSession(token)
                        onComplete?.invoke()
                    }
                )
            }
            VoiceEngineType.NONE -> {
                Log.i(TAG, "Voice engine disabled; no audio synthesized (device TTS prohibited).")
                onComplete?.invoke()
            }
        }
    }

    /** Halts playback on the cloud synthesis engine only (never recurses into JarvisVoiceController). */
    fun stopEngines() {
        cloudEngine.stop()
    }

    /** Master stop entrypoint guarded against re-entrancy. */
    fun stop() {
        if (isStoppingDispatcher) return
        isStoppingDispatcher = true
        try {
            AIIdentityManager.audioSessions.revokeActive("dispatcher_stop")
            stopEngines()
            runCatching { JarvisVoiceController.stopLegacyTts() }
        } finally {
            isStoppingDispatcher = false
        }
    }

    fun release() {
        stop()
        cloudEngine.release()
    }
}
