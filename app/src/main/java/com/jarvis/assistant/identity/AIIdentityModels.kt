package com.jarvis.assistant.identity

/**
 * Canonical identifier for every AI identity inside the application.
 * Existing identities: JARVIS, ULTRON, KYRAA.
 * Added identities: VISION, EDITH, ARES, FRIDAY, K2, HAL, VENOM.
 */
enum class AIIdentityId(
    val key: String,
    val displayName: String,
    val shortLabel: String,
    val tagline: String,
    val isBuiltInLegacy: Boolean
) {
    JARVIS("jarvis", "JARVIS", "JRV", "Refined primary intelligence & butler core", true),
    ULTRON("ultron", "ULTRON", "ULT", "Cold, formidable synthetic interrogator", true),
    KYRAA("kyraa", "KYRAA", "KYR", "Warm, expressive companion intelligence", true),
    VISION("vision", "VISION", "VIS", "Analytical, luminous orbital intellect", false),
    EDITH("edith", "EDITH", "EDT", "Strategic radar & intelligence command", false),
    ARES("ares", "ARES", "ARS", "Angular tactical combat-grade processor", false),
    FRIDAY("friday", "FRIDAY", "FRI", "Fluid, quick-witted liquid-glass ally", false),
    K2("k2", "K2", "K2", "Dry, mechanical servo-driven precision unit", false),
    HAL("hal", "HAL", "HAL", "Minimalist, calm symmetrical optical core", false),
    VENOM("venom", "VENOM", "VNM", "Intense, glossy biomechanical symbiote intellect", false);

    companion object {
        val ALL: List<AIIdentityId> = entries.toList()
        val NEW_IDENTITIES: List<AIIdentityId> = entries.filter { !it.isBuiltInLegacy }

        fun fromKey(key: String?): AIIdentityId =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: JARVIS

        fun findExact(key: String?): AIIdentityId? =
            if (key.isNullOrBlank()) null
            else entries.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) }
    }
}

/**
 * Lifecycle-safe operational state of the active AI identity HUD and voice pipeline.
 * Only one state applies to the single active identity at any instant.
 */
enum class AIIdentityState {
    DORMANT,
    ACTIVATING,
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    DEACTIVATING,
    INTERRUPTED,
    ERROR;

    val isAudioActive: Boolean get() = this == LISTENING || this == SPEAKING
    val isTransitional: Boolean get() = this == ACTIVATING || this == DEACTIVATING
}

/** Rendering quality tier targeted for mid-range Android 13 hardware (e.g. OPPO K10 4G). */
enum class HudQuality(
    val key: String,
    val label: String,
    val targetFps: Int,
    val minFrameIntervalMs: Long,
    val particleScale: Float,
    val enableShaders: Boolean,
    val enableGlowLayers: Boolean
) {
    HIGH("high", "High (60 FPS)", 60, 16L, 1.0f, true, true),
    BALANCED("balanced", "Balanced (60 FPS)", 60, 16L, 0.65f, false, true),
    PERFORMANCE("performance", "Performance (30 FPS)", 30, 33L, 0.35f, false, false);

    companion object {
        fun fromKey(key: String?): HudQuality =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: BALANCED
    }
}

/** Motion intensity multiplier for identity HUDs and transition overlays. */
enum class AnimationIntensity(val key: String, val label: String, val scale: Float) {
    SUBTLE("subtle", "Subtle", 0.55f),
    STANDARD("standard", "Standard", 1.0f),
    CINEMATIC("cinematic", "Cinematic", 1.35f);

    companion object {
        fun fromKey(key: String?): AnimationIntensity =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: STANDARD
    }
}

/** Motion language identifying each HUD's distinct choreography. */
enum class MotionStyle {
    CLASSIC_ARC,
    SHARD_PULSE,
    WARM_BLOOM,
    HARMONIC_ORBIT,
    RADAR_SWEEP,
    ANGULAR_GLITCH,
    LIQUID_MORPH,
    SERVO_DETENT,
    OPTICAL_RESTRAINT,
    ORGANIC_TENDRIL
}

/** Honest language capability declaration per synthesis engine. */
data class VoiceLanguageSupport(
    val code: String,
    val label: String,
    val geminiSupported: Boolean,
    val elevenLabsSupported: Boolean,
    val note: String
)

/** Centralized ARGB palette owned by the identity profile and consumed dynamically via ThemeManager. */
data class AIIdentityPalette(
    val background: Int,
    val surface: Int,
    val cardBg: Int,
    val border: Int,
    val primary: Int,
    val secondary: Int,
    val accent: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val muted: Int,
    val isLight: Boolean
)

/**
 * Independent original synthetic voice profile for one identity.
 * Every default Gemini voice identifier is unique across all 9 identities and verified against VoiceCatalog.
 */
data class AIVoiceProfile(
    val identityId: AIIdentityId,
    val profileId: String,
    val displayLabel: String,
    val voiceDirection: String,
    val gender: String,
    val defaultGeminiVoice: String,
    val allowedGeminiVoices: List<String>,
    val defaultSpeed: Float = 1.0f,
    val defaultVolume: Float = 1.0f,
    val liveTemperature: Double = 0.6,
    val supportedLanguages: List<VoiceLanguageSupport> = DEFAULT_LANGUAGES,
    val styleDescriptor: String = ""
) {
    companion object {
        val DEFAULT_LANGUAGES: List<VoiceLanguageSupport> = listOf(
            VoiceLanguageSupport("Auto", "Auto-detect", true, true, "Follows the user's spoken language"),
            VoiceLanguageSupport("English", "English", true, true, "Fully supported by Gemini & ElevenLabs"),
            VoiceLanguageSupport("Hindi", "Hindi", true, true, "Supported by Gemini & ElevenLabs Multilingual v2"),
            VoiceLanguageSupport("Hinglish", "Hinglish", true, false, "Fully supported by Gemini; ElevenLabs is best-effort via Latin-script Multilingual v2")
        )
    }
}

/** Timing and choreography parameters for an identity's HUD lifecycle animations. */
data class AIAnimationConfig(
    val motionStyle: MotionStyle,
    val activationDurationMs: Long,
    val deactivationDurationMs: Long,
    val transitionDurationMs: Long,
    val idleCycleMs: Long,
    val supportsGlitchImpulse: Boolean = false,
    val supportsServoDetent: Boolean = false,
    val supportsRefractionShader: Boolean = false
)

/** Master blueprint defining one complete AI identity. */
data class AIIdentityProfile(
    val id: AIIdentityId,
    val displayName: String,
    val roleTitle: String,
    val personalitySummary: String,
    val voiceProfile: AIVoiceProfile,
    val palette: AIIdentityPalette,
    val hudKey: String,
    val themeKey: String,
    val animationConfig: AIAnimationConfig,
    val supportedLanguages: List<VoiceLanguageSupport>,
    val activationBehaviour: String,
    val deactivationBehaviour: String,
    val visualizerSensitivity: Float,
    val contextTag: String,
    val preservesExistingOrbOnHome: Boolean = false,
    val usesLegacyModeScreen: Boolean = false
)

/** Persisted per-identity voice customization settings (strictly isolated by identity ID). */
data class IdentityVoiceSettings(
    val enabled: Boolean = true,
    val selectedGeminiVoice: String? = null,
    val customElevenLabsVoiceId: String? = null,
    val speed: Float = 1.0f,
    val volume: Float = 1.0f,
    val language: String = "Auto",
    val preferredEngine: String = "cloud_gemini"
) {
    fun clamped(): IdentityVoiceSettings = copy(
        speed = speed.takeIf { it.isFinite() }?.coerceIn(0.65f, 1.5f) ?: 1.0f,
        volume = volume.takeIf { it.isFinite() }?.coerceIn(0.0f, 1.0f) ?: 1.0f,
        language = language.trim().ifBlank { "Auto" },
        preferredEngine = preferredEngine.trim().ifBlank { "cloud_gemini" }
    )
}

/** Global HUD rendering preferences controllable from the Identity Selector / Settings. */
data class IdentityHudSettings(
    val quality: HudQuality = HudQuality.BALANCED,
    val intensity: AnimationIntensity = AnimationIntensity.STANDARD,
    val audioReactiveEnabled: Boolean = true,
    val activationEffectsEnabled: Boolean = true,
    val deactivationEffectsEnabled: Boolean = true
)

/** Real-time audio metrics delivered strictly from actual microphone capture or PCM audio playback. */
data class AudioSignalFrame(
    val amplitude: Float = 0f,
    val bass: Float = 0f,
    val mid: Float = 0f,
    val high: Float = 0f,
    val pitchHz: Float = 0f,
    val source: Source = Source.NONE,
    val identityId: AIIdentityId? = null,
    val sessionGeneration: Long = 0L,
    val timestampMs: Long = 0L
) {
    enum class Source { NONE, MICROPHONE, PLAYBACK }

    companion object {
        val SILENT = AudioSignalFrame()
    }
}

/** Typed error for cloud voice synthesis so callers always surface clear actionable messages. */
data class AIVoiceError(
    val identityId: AIIdentityId,
    val code: String,
    val message: String,
    val actionableHint: String,
    val isConfigurationError: Boolean
)
