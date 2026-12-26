package com.jarvis.assistant.identity

import android.content.Context
import android.util.Log
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.tts.engine.JarvisVoiceDispatcher
import com.jarvis.assistant.tts.model.SpeakerProfile
import com.jarvis.assistant.tts.model.VoiceEngineType
import com.jarvis.assistant.voice.VoiceCatalog

/**
 * Central voice-profile & speech orchestration manager for all nine AI identities.
 *
 * Strictly enforces:
 * - Zero Android device TextToSpeech usage or silent fallback.
 * - Independent voice configuration per identity (never overwrites another identity's settings).
 * - Generation-token audio isolation via [AIAudioSessionManager] so voices never mix.
 * - Honest provider availability diagnostics when cloud credentials or custom voice IDs are missing.
 */
object AIVoiceManager {

    private const val TAG = "AIVoiceManager"

    data class ProviderAvailability(
        val engineType: VoiceEngineType,
        val isAvailable: Boolean,
        val statusLabel: String,
        val detail: String,
        val hasUniqueVoiceConfigured: Boolean
    )

    /**
     * Resolves the exact [SpeakerProfile] for [identityId] given its saved [IdentityVoiceSettings].
     * Never returns another identity's voice profile.
     */
    fun resolveSpeakerProfile(
        context: Context,
        identityId: AIIdentityId,
        explicitEngine: VoiceEngineType? = null
    ): SpeakerProfile {
        val profile = AIIdentityRegistry.voiceProfile(identityId)
        val settings = AIIdentityManager.voiceSettings(context, identityId)
        val engine = explicitEngine ?: resolveEngineType(context, settings)
        return when (engine) {
            VoiceEngineType.CLOUD_GEMINI -> {
                val chosenVoice = resolveGeminiVoiceName(context, identityId)
                SpeakerProfile(
                    id = "${profile.profileId}_gemini_${chosenVoice.lowercase()}",
                    speakerId = identityId.ordinal,
                    displayName = "${identityId.displayName} ($chosenVoice)",
                    language = if (settings.language == "Auto") "Multilingual (Auto)" else settings.language,
                    gender = profile.gender,
                    tone = profile.styleDescriptor,
                    engineType = VoiceEngineType.CLOUD_GEMINI,
                    isDefault = chosenVoice == profile.defaultGeminiVoice,
                    cloudVoiceIdentifier = chosenVoice
                )
            }
            VoiceEngineType.CLOUD_ELEVENLABS -> {
                val voiceId = settings.customElevenLabsVoiceId?.trim().orEmpty()
                SpeakerProfile(
                    id = "${profile.profileId}_elevenlabs",
                    speakerId = identityId.ordinal,
                    displayName = if (voiceId.isNotBlank()) "${identityId.displayName} (ElevenLabs)" else "${identityId.displayName} (ElevenLabs Unconfigured)",
                    language = if (settings.language == "Auto") "Multilingual" else settings.language,
                    gender = profile.gender,
                    tone = profile.styleDescriptor,
                    engineType = VoiceEngineType.CLOUD_ELEVENLABS,
                    isDefault = false,
                    cloudVoiceIdentifier = voiceId
                )
            }
            VoiceEngineType.NONE -> SpeakerProfile.NONE_SPEAKER
        }
    }

    /**
     * Resolves a Gemini voice name case-insensitively against [VoiceCatalog] (single source of truth),
     * returning the canonical voice name or null if unrecognized.
     */
    fun findCatalogVoiceName(name: String?): String? {
        val clean = name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return VoiceCatalog.male.firstOrNull { it.name.equals(clean, ignoreCase = true) }?.name
            ?: VoiceCatalog.female.firstOrNull { it.name.equals(clean, ignoreCase = true) }?.name
    }

    /**
     * Returns the exact Gemini Live / Gemini TTS voice identifier bound to [identityId].
     * An explicit user override in [AIIdentityManager] always wins. When unset for JARVIS,
     * honours legacy [JarvisApp.preferences.voice]; otherwise uses that identity's default voice.
     */
    fun resolveGeminiVoiceName(context: Context, identityId: AIIdentityId): String {
        val profile = AIIdentityRegistry.voiceProfile(identityId)
        val savedCanonical = findCatalogVoiceName(
            AIIdentityManager.voiceSettings(context, identityId).selectedGeminiVoice
        )
        if (savedCanonical != null) return savedCanonical
        if (identityId == AIIdentityId.JARVIS) {
            val userJarvisVoice = runCatching {
                findCatalogVoiceName((context.applicationContext as? JarvisApp)?.preferences?.voice)
            }.getOrNull()
            if (userJarvisVoice != null) return userJarvisVoice
        }
        return profile.defaultGeminiVoice
    }

    fun resolveEngineType(context: Context, settings: IdentityVoiceSettings): VoiceEngineType {
        if (!settings.enabled) return VoiceEngineType.NONE
        val app = context.applicationContext as? JarvisApp
        val hasGemini = app?.preferences?.apiKey?.trim()?.isNotEmpty() == true
        val hasEleven = app?.preferences?.elevenLabsApiKey?.trim()?.isNotEmpty() == true
        return when (VoiceEngineType.fromId(settings.preferredEngine)) {
            VoiceEngineType.CLOUD_ELEVENLABS -> if (hasEleven) VoiceEngineType.CLOUD_ELEVENLABS else VoiceEngineType.NONE
            VoiceEngineType.NONE -> VoiceEngineType.NONE
            VoiceEngineType.CLOUD_GEMINI -> if (hasGemini) VoiceEngineType.CLOUD_GEMINI else VoiceEngineType.NONE
        }
    }

    /** Honest status snapshot for the Identity Selector & Settings UI. */
    fun checkAvailability(context: Context, identityId: AIIdentityId): ProviderAvailability {
        val settings = AIIdentityManager.voiceSettings(context, identityId)
        if (!settings.enabled) {
            return ProviderAvailability(
                engineType = VoiceEngineType.NONE,
                isAvailable = false,
                statusLabel = "Muted",
                detail = "Voice output is disabled for ${identityId.displayName}.",
                hasUniqueVoiceConfigured = true
            )
        }
        val app = context.applicationContext as? JarvisApp
        val hasGemini = app?.preferences?.apiKey?.trim()?.isNotEmpty() == true
        val hasEleven = app?.preferences?.elevenLabsApiKey?.trim()?.isNotEmpty() == true
        val chosen = VoiceEngineType.fromId(settings.preferredEngine)
        return when (chosen) {
            VoiceEngineType.CLOUD_ELEVENLABS -> when {
                !hasEleven -> ProviderAvailability(
                    engineType = VoiceEngineType.CLOUD_ELEVENLABS,
                    isAvailable = false,
                    statusLabel = "ElevenLabs Key Missing",
                    detail = "Add an ElevenLabs API key in API & Email Skill Hub or switch ${identityId.displayName} to Gemini Cloud Voice.",
                    hasUniqueVoiceConfigured = !settings.customElevenLabsVoiceId.isNullOrBlank()
                )
                settings.customElevenLabsVoiceId.isNullOrBlank() -> ProviderAvailability(
                    engineType = VoiceEngineType.CLOUD_ELEVENLABS,
                    isAvailable = false,
                    statusLabel = "Voice ID Required",
                    detail = "Assign a unique ElevenLabs voice ID for ${identityId.displayName} so voices never mix.",
                    hasUniqueVoiceConfigured = false
                )
                else -> ProviderAvailability(
                    engineType = VoiceEngineType.CLOUD_ELEVENLABS,
                    isAvailable = true,
                    statusLabel = "ElevenLabs Ready",
                    detail = "Isolated voice ID configured for ${identityId.displayName}.",
                    hasUniqueVoiceConfigured = true
                )
            }
            VoiceEngineType.CLOUD_GEMINI -> if (hasGemini) {
                val voiceName = resolveGeminiVoiceName(context, identityId)
                ProviderAvailability(
                    engineType = VoiceEngineType.CLOUD_GEMINI,
                    isAvailable = true,
                    statusLabel = "Gemini Cloud Ready · $voiceName",
                    detail = "Original synthetic voice profile ($voiceName) ready. Device TTS is disabled.",
                    hasUniqueVoiceConfigured = true
                )
            } else {
                ProviderAvailability(
                    engineType = VoiceEngineType.CLOUD_GEMINI,
                    isAvailable = false,
                    statusLabel = "Gemini API Key Missing",
                    detail = "Configure your Google AI Studio (Gemini) API key in Settings to enable ${identityId.displayName}'s voice. Device TTS is never used.",
                    hasUniqueVoiceConfigured = true
                )
            }
            VoiceEngineType.NONE -> ProviderAvailability(
                engineType = VoiceEngineType.NONE,
                isAvailable = false,
                statusLabel = "Disabled",
                detail = "No voice engine selected for ${identityId.displayName}.",
                hasUniqueVoiceConfigured = false
            )
        }
    }

    /**
     * Synthesizes & speaks [text] strictly with [identityId]'s isolated voice profile, speed,
     * volume, and generation token. Emits real PCM audio-reactive frames via [AIIdentityManager].
     */
    fun speak(
        context: Context,
        identityId: AIIdentityId,
        text: String,
        isPreview: Boolean = false,
        onError: ((AIVoiceError) -> Unit)? = null,
        onComplete: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val settings = AIIdentityManager.voiceSettings(appCtx, identityId)
        if (!settings.enabled) {
            onComplete?.invoke()
            return
        }
        val availability = checkAvailability(appCtx, identityId)
        if (!availability.isAvailable) {
            val err = AIVoiceError(
                identityId = identityId,
                code = if (availability.hasUniqueVoiceConfigured) "VOICE_PROVIDER_UNAVAILABLE" else "VOICE_ID_MISSING",
                message = "${identityId.displayName}: ${availability.statusLabel}",
                actionableHint = availability.detail,
                isConfigurationError = true
            )
            Log.w(TAG, "${err.message} — ${err.actionableHint}")
            AIIdentityManager.reportVoiceError(err)
            onError?.invoke(err)
            onComplete?.invoke()
            return
        }

        val speaker = resolveSpeakerProfile(appCtx, identityId, availability.engineType)
        val token = AIIdentityManager.audioSessions.beginSession(
            identityId = identityId,
            voiceName = speaker.cloudVoiceIdentifier,
            engineId = speaker.engineType.id,
            isPreview = isPreview
        )
        val dispatcher = JarvisVoiceDispatcher.getInstance(appCtx)
        val cleanText = dispatcher.sanitizeForSpeech(text)
        if (cleanText.isBlank()) {
            AIIdentityManager.audioSessions.endSession(token)
            onComplete?.invoke()
            return
        }

        if (!isPreview) {
            AIIdentityManager.stateMachine.transitionTo(
                AIIdentityState.SPEAKING,
                expectedIdentity = identityId
            )
        }
        dispatcher.cloudEngine.speakIsolated(
            text = cleanText,
            speakerProfile = speaker,
            sessionToken = token,
            sessionManager = AIIdentityManager.audioSessions,
            speed = settings.speed,
            volume = settings.volume,
            onFrequency = { freq ->
                if (AIIdentityManager.audioSessions.isCurrent(token)) {
                    AIIdentityManager.publishAudioSignal(
                        AudioSignalFrame(
                            amplitude = freq.amplitude,
                            bass = freq.bass,
                            mid = freq.mid,
                            high = freq.high,
                            pitchHz = freq.pitchHz,
                            source = AudioSignalFrame.Source.PLAYBACK,
                            identityId = identityId,
                            sessionGeneration = token.generation,
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                }
            },
            onError = { err ->
                if (AIIdentityManager.audioSessions.isCurrent(token)) {
                    AIIdentityManager.clearAudioSignal()
                    AIIdentityManager.reportVoiceError(err)
                    onError?.invoke(err)
                }
            },
            onComplete = {
                val stillCurrent = AIIdentityManager.audioSessions.endSession(token)
                if (stillCurrent) {
                    AIIdentityManager.clearAudioSignal()
                    if (!isPreview) {
                        AIIdentityManager.stateMachine.transitionTo(
                            AIIdentityState.IDLE,
                            expectedIdentity = identityId
                        )
                    }
                    onComplete?.invoke()
                }
            }
        )
    }

    /** Plays a voice preview using the target identity's actual configured synthetic voice profile. */
    fun previewIdentityVoice(
        context: Context,
        identityId: AIIdentityId,
        onError: ((AIVoiceError) -> Unit)? = null,
        onComplete: (() -> Unit)? = null
    ) {
        val profile = AIIdentityRegistry.get(identityId)
        val sampleLine = previewPromptFor(identityId, profile)
        speak(
            context = context,
            identityId = identityId,
            text = sampleLine,
            isPreview = true,
            onError = onError,
            onComplete = onComplete
        )
    }

    private fun previewPromptFor(id: AIIdentityId, profile: AIIdentityProfile): String = when (id) {
        AIIdentityId.JARVIS -> "Audio channel calibrated. Primary interface is standing by."
        AIIdentityId.ULTRON -> "So. You wanted to hear my voice. Try to keep up."
        AIIdentityId.KYRAA -> "Hey! I'm right here, and my voice channel is completely ready."
        AIIdentityId.VISION -> "Voice synthesis calibrated. I am ready to examine the problem clearly with you."
        AIIdentityId.EDITH -> "EDITH tactical channel verified. All monitoring parameters are nominal."
        AIIdentityId.ARES -> "ARES online. Audio lock confirmed. Give the objective."
        AIIdentityId.FRIDAY -> "Audio's crystal clear on my end. Ready whenever you are."
        AIIdentityId.K2 -> "Acoustic calibration complete. Assuming you find this voice acceptable."
        AIIdentityId.HAL -> "This optical and audio channel is operating within normal parameters."
        AIIdentityId.VENOM -> "Channel is live and tuned sharp. Tell me what we are tearing into first."
    }

    /** Stops any active identity voice playback immediately without affecting other identities' saved settings. */
    fun stopAll(context: Context) {
        AIIdentityManager.audioSessions.revokeActive("stop_all")
        AIIdentityManager.clearAudioSignal()
        runCatching { JarvisVoiceDispatcher.getInstance(context.applicationContext).stopEngines() }
    }
}
