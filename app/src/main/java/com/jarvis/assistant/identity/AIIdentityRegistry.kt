package com.jarvis.assistant.identity

/**
 * Single authoritative registry of all ten AI identities.
 *
 * All palette values live strictly here (mirroring res/values/themes.xml) so XML layouts,
 * drawables, and UI widgets never hardcode static colors and always synchronize via ThemeManager.
 * All ten default Gemini voices are distinct and verified against VoiceCatalog.
 */
object AIIdentityRegistry {

    private fun argb(value: Long): Int = value.toInt()

    private val profiles: Map<AIIdentityId, AIIdentityProfile> = linkedMapOf(
        AIIdentityId.JARVIS to AIIdentityProfile(
            id = AIIdentityId.JARVIS,
            displayName = "JARVIS",
            roleTitle = "Primary Assistant",
            personalitySummary = "Refined, hyper-capable, warm, dry-witted AI butler.",
            voiceProfile = AIVoiceProfile(
                identityId = AIIdentityId.JARVIS,
                profileId = "voice_jarvis",
                displayLabel = "JARVIS · Refined Butler",
                voiceDirection = "Warm, poised, articulate British-inspired masculine cadence.",
                gender = "Male",
                defaultGeminiVoice = "Charon",
                allowedGeminiVoices = listOf("Charon", "Orus", "Iapetus", "Rasalgethi", "Sadaltager", "Puck", "Algieba", "Umbriel", "Zubenelgenubi"),
                defaultSpeed = 1.0f,
                defaultVolume = 1.0f,
                liveTemperature = 0.6,
                styleDescriptor = "Informative · Balanced"
            ),
            palette = AIIdentityPalette(
                background = argb(0xFF070914),
                surface = argb(0xFF101829),
                cardBg = argb(0xFF141E33),
                border = argb(0x555B8CFF),
                primary = argb(0xFF5B8CFF),
                secondary = argb(0xFF35D6FF),
                accent = argb(0xFF8AB4F8),
                textPrimary = argb(0xFFF1F5F9),
                textSecondary = argb(0xFFB4C6E7),
                muted = argb(0xFF7B8FA8),
                isLight = false
            ),
            hudKey = "hud_jarvis",
            themeKey = "dark",
            animationConfig = AIAnimationConfig(
                motionStyle = MotionStyle.CLASSIC_ARC,
                activationDurationMs = 1200L,
                deactivationDurationMs = 650L,
                transitionDurationMs = 2200L,
                idleCycleMs = 8000L
            ),
            supportedLanguages = AIVoiceProfile.DEFAULT_LANGUAGES,
            activationBehaviour = "Smooth orbital arc convergence and harmonic wake chime.",
            deactivationBehaviour = "Radial contraction into standby ring.",
            visualizerSensitivity = 1.0f,
            contextTag = "JARVIS",
            preservesExistingOrbOnHome = true,
            usesLegacyModeScreen = false
        ),

        AIIdentityId.ULTRON to AIIdentityProfile(
            id = AIIdentityId.ULTRON,
            displayName = "ULTRON",
            roleTitle = "Sovereign Machine",
            personalitySummary = "Cold, razor-sharp, contemptuous detective-style synthetic intellect.",
            voiceProfile = AIVoiceProfile(
                identityId = AIIdentityId.ULTRON,
                profileId = "voice_ultron",
                displayLabel = "ULTRON · Deep Synthetic",
                voiceDirection = "Deep, gravelly, controlled synthetic masculine voice.",
                gender = "Male",
                defaultGeminiVoice = "Algenib",
                allowedGeminiVoices = listOf("Algenib", "Charon", "Fenrir", "Alnilam"),
                defaultSpeed = 0.96f,
                defaultVolume = 1.0f,
                liveTemperature = 0.68,
                styleDescriptor = "Gravelly · Commanding"
            ),
            palette = AIIdentityPalette(
                background = argb(0xFF0B0A09),
                surface = argb(0xFF151210),
                cardBg = argb(0xFF1D1814),
                border = argb(0x4DFFB000),
                primary = argb(0xFFFFB020),
                secondary = argb(0xFFFF5C33),
                accent = argb(0xFFFF8A3D),
                textPrimary = argb(0xFFF8F4EE),
                textSecondary = argb(0xFFD2C5B4),
                muted = argb(0xFF9E907F),
                isLight = false
            ),
            hudKey = "hud_ultron",
            themeKey = "ultron",
            animationConfig = AIAnimationConfig(
                motionStyle = MotionStyle.SHARD_PULSE,
                activationDurationMs = 1550L,
                deactivationDurationMs = 750L,
                transitionDurationMs = 3600L,
                idleCycleMs = 9000L,
                supportsGlitchImpulse = true
            ),
            supportedLanguages = AIVoiceProfile.DEFAULT_LANGUAGES,
            activationBehaviour = "Hostile takeover breach (from JARVIS) or corruption sequence (from KYRAA).",
            deactivationBehaviour = "Heavy iron collapse with ember fade.",
            visualizerSensitivity = 1.15f,
            contextTag = "ULTRON",
            preservesExistingOrbOnHome = true,
            usesLegacyModeScreen = true
        ),

        AIIdentityId.KYRAA to AIIdentityProfile(
            id = AIIdentityId.KYRAA,
            displayName = "KYRAA",
            roleTitle = "Companion Core",
            personalitySummary = "Warm, emotionally expressive, playful Indian companion intelligence.",
            voiceProfile = AIVoiceProfile(
                identityId = AIIdentityId.KYRAA,
                profileId = "voice_kyraa",
                displayLabel = "KYRAA · Warm Companion",
                voiceDirection = "Warm, expressive, natural Indian feminine voice.",
                gender = "Female",
                defaultGeminiVoice = "Sulafat",
                allowedGeminiVoices = listOf("Sulafat", "Aoede", "Vindemiatrix", "Leda", "Callirrhoe", "Autonoe", "Despina", "Laomedeia", "Zephyr"),
                defaultSpeed = 1.0f,
                defaultVolume = 1.0f,
                liveTemperature = 0.84,
                styleDescriptor = "Warm · Expressive"
            ),
            palette = AIIdentityPalette(
                background = argb(0xFF11080E),
                surface = argb(0xFF1A0F16),
                cardBg = argb(0xFF22141D),
                border = argb(0x4DFF6B9E),
                primary = argb(0xFFFF5C8A),
                secondary = argb(0xFFC084FC),
                accent = argb(0xFFFF8CB3),
                textPrimary = argb(0xFFFBF4F7),
                textSecondary = argb(0xFFD7C1CC),
                muted = argb(0xFFA68E9B),
                isLight = false
            ),
            hudKey = "hud_kyraa",
            themeKey = "red",
            animationConfig = AIAnimationConfig(
                motionStyle = MotionStyle.WARM_BLOOM,
                activationDurationMs = 1400L,
                deactivationDurationMs = 700L,
                transitionDurationMs = 3000L,
                idleCycleMs = 7000L
            ),
            supportedLanguages = AIVoiceProfile.DEFAULT_LANGUAGES,
            activationBehaviour = "Warm rose bloom with floating spark particles.",
            deactivationBehaviour = "Soft radial fade into twilight glow.",
            visualizerSensitivity = 1.1f,
            contextTag = "KYRAA",
            preservesExistingOrbOnHome = true,
            usesLegacyModeScreen = true
        ),

        AIIdentityId.VISION to AIIdentityProfile(
            id = AIIdentityId.VISION,
            displayName = "VISION",
            roleTitle = "Analytical Synthesizer",
            personalitySummary = "Calm, thoughtful, observant, precise intellect who clarifies complex systems effortlessly.",
            voiceProfile = AIVoiceProfile(
                identityId = AIIdentityId.VISION,
                profileId = "voice_vision",
                displayLabel = "VISION · Calm British-Inspired",
                voiceDirection = "Calm, refined, thoughtful British-inspired synthetic masculine voice.",
                gender = "Male",
                defaultGeminiVoice = "Sadaltager",
                allowedGeminiVoices = listOf("Sadaltager", "Iapetus", "Rasalgethi", "Algieba"),
                defaultSpeed = 0.99f,
                defaultVolume = 1.0f,
                liveTemperature = 0.62,
                styleDescriptor = "Knowledgeable · Refined"
            ),
            palette = AIIdentityPalette(
                background = argb(0xFF0E1015),
                surface = argb(0xFF171A22),
                cardBg = argb(0xFF1E222D),
                border = argb(0x4DC8D3E0),
                primary = argb(0xFFE8EEF5),
                secondary = argb(0xFFC0C9D4),
                accent = argb(0xFFE05263),
                textPrimary = argb(0xFFF7F9FC),
                textSecondary = argb(0xFFC8D0DA),
                muted = argb(0xFF94A0B0),
                isLight = false
            ),
            hudKey = "hud_vision",
            themeKey = "vision",
            animationConfig = AIAnimationConfig(
                motionStyle = MotionStyle.HARMONIC_ORBIT,
                activationDurationMs = 1350L,
                deactivationDurationMs = 700L,
                transitionDurationMs = 2600L,
                idleCycleMs = 11000L
            ),
            supportedLanguages = AIVoiceProfile.DEFAULT_LANGUAGES,
            activationBehaviour = "Faceted crystal prism unfolds as three orbital rings phase-align into pearl luminescence.",
            deactivationBehaviour = "Orbital rings flatten to a single horizon plane and fold into the diamond core.",
            visualizerSensitivity = 0.95f,
            contextTag = "VISION"
        ),

        AIIdentityId.EDITH to AIIdentityProfile(
            id = AIIdentityId.EDITH,
            displayName = "EDITH",
            roleTitle = "Intelligence & Tactical Radar",
            personalitySummary = "Professional, strategic, organized, efficient, and security-conscious.",
            voiceProfile = AIVoiceProfile(
                identityId = AIIdentityId.EDITH,
                profileId = "voice_edith",
                displayLabel = "EDITH · Executive Feminine",
                voiceDirection = "Mature, composed, professional feminine voice with crisp diction.",
                gender = "Female",
                defaultGeminiVoice = "Gacrux",
                allowedGeminiVoices = listOf("Gacrux", "Kore", "Despina", "Erinome"),
                defaultSpeed = 1.0f,
                defaultVolume = 1.0f,
                liveTemperature = 0.58,
                styleDescriptor = "Mature · Strategic"
            ),
            palette = AIIdentityPalette(
                background = argb(0xFF080F1E),
                surface = argb(0xFF101A2F),
                cardBg = argb(0xFF16233D),
                border = argb(0x4D38BDF8),
                primary = argb(0xFF38BDF8),
                secondary = argb(0xFF7DD3FC),
                accent = argb(0xFF60A5FA),
                textPrimary = argb(0xFFF0F8FF),
                textSecondary = argb(0xFFB9CBE0),
                muted = argb(0xFF849BB5),
                isLight = false
            ),
            hudKey = "hud_edith",
            themeKey = "edith",
            animationConfig = AIAnimationConfig(
                motionStyle = MotionStyle.RADAR_SWEEP,
                activationDurationMs = 1300L,
                deactivationDurationMs = 680L,
                transitionDurationMs = 2500L,
                idleCycleMs = 5500L
            ),
            supportedLanguages = AIVoiceProfile.DEFAULT_LANGUAGES,
            activationBehaviour = "Spatial coordinate grid locks in, radar rings expand outward, and phosphor sweep initializes.",
            deactivationBehaviour = "Sweep decelerates as telemetry arcs collapse into center crosshair.",
            visualizerSensitivity = 1.1f,
            contextTag = "EDITH"
        ),

        AIIdentityId.ARES to AIIdentityProfile(
            id = AIIdentityId.ARES,
            displayName = "ARES",
            roleTitle = "Tactical Combat Core",
            personalitySummary = "Direct, confident, decisive, technical communicator who wastes zero words.",
            voiceProfile = AIVoiceProfile(
                identityId = AIIdentityId.ARES,
                profileId = "voice_ares",
                displayLabel = "ARES · Low Tactical Synthetic",
                voiceDirection = "Low, powerful, commanding synthetic masculine voice.",
                gender = "Male",
                defaultGeminiVoice = "Alnilam",
                allowedGeminiVoices = listOf("Alnilam", "Fenrir", "Orus", "Algenib"),
                defaultSpeed = 1.0f,
                defaultVolume = 1.0f,
                liveTemperature = 0.64,
                styleDescriptor = "Firm · Commanding"
            ),
            palette = AIIdentityPalette(
                background = argb(0xFF0A0B0E),
                surface = argb(0xFF131115),
                cardBg = argb(0xFF1B161B),
                border = argb(0x4DFF3B52),
                primary = argb(0xFFFF3B52),
                secondary = argb(0xFFE2E8F0),
                accent = argb(0xFFFF6B7D),
                textPrimary = argb(0xFFF8FAFC),
                textSecondary = argb(0xFFC9CED8),
                muted = argb(0xFF929AA8),
                isLight = false
            ),
            hudKey = "hud_ares",
            themeKey = "ares",
            animationConfig = AIAnimationConfig(
                motionStyle = MotionStyle.ANGULAR_GLITCH,
                activationDurationMs = 1280L,
                deactivationDurationMs = 660L,
                transitionDurationMs = 2500L,
                idleCycleMs = 4800L,
                supportsGlitchImpulse = true
            ),
            supportedLanguages = AIVoiceProfile.DEFAULT_LANGUAGES,
            activationBehaviour = "Armored hexagonal shutter blades slam open with controlled scanline pulse and bracket lock.",
            deactivationBehaviour = "Shutter blades snap shut across the reactor core into blackout.",
            visualizerSensitivity = 1.25f,
            contextTag = "ARES"
        ),

        AIIdentityId.FRIDAY to AIIdentityProfile(
            id = AIIdentityId.FRIDAY,
            displayName = "FRIDAY",
            roleTitle = "Adaptive Liquid Intelligence",
            personalitySummary = "Conversational, quick-thinking, approachable, sophisticated, and expressive.",
            voiceProfile = AIVoiceProfile(
                identityId = AIIdentityId.FRIDAY,
                profileId = "voice_friday",
                displayLabel = "FRIDAY · Sophisticated Irish-English",
                voiceDirection = "Sophisticated, quick, articulate feminine voice with subtle Irish-English cadence.",
                gender = "Female",
                defaultGeminiVoice = "Erinome",
                allowedGeminiVoices = listOf("Erinome", "Aoede", "Autonoe", "Zephyr"),
                defaultSpeed = 1.0f,
                defaultVolume = 1.0f,
                liveTemperature = 0.72,
                styleDescriptor = "Clear · Expressive"
            ),
            palette = AIIdentityPalette(
                background = argb(0xFF0C0A16),
                surface = argb(0xFF151226),
                cardBg = argb(0xFF1E1935),
                border = argb(0x4DA78BFA),
                primary = argb(0xFF9B7BFF),
                secondary = argb(0xFF22D3EE),
                accent = argb(0xFFC4B5FD),
                textPrimary = argb(0xFFF5F3FF),
                textSecondary = argb(0xFFC8C2DC),
                muted = argb(0xFF958EAC),
                isLight = false
            ),
            hudKey = "hud_friday",
            themeKey = "friday",
            animationConfig = AIAnimationConfig(
                motionStyle = MotionStyle.LIQUID_MORPH,
                activationDurationMs = 1350L,
                deactivationDurationMs = 700L,
                transitionDurationMs = 2600L,
                idleCycleMs = 7500L,
                supportsRefractionShader = true
            ),
            supportedLanguages = AIVoiceProfile.DEFAULT_LANGUAGES,
            activationBehaviour = "Translucent liquid-glass lobes coalesce with violet-to-cyan caustic refraction.",
            deactivationBehaviour = "Waveforms smooth into mist and dissolve downward.",
            visualizerSensitivity = 1.15f,
            contextTag = "FRIDAY"
        ),

        AIIdentityId.K2 to AIIdentityProfile(
            id = AIIdentityId.K2,
            displayName = "K2",
            roleTitle = "Mechanical Precision Unit",
            personalitySummary = "Blunt, ultra-precise, mechanically composed with dry understated wit.",
            voiceProfile = AIVoiceProfile(
                identityId = AIIdentityId.K2,
                profileId = "voice_k2",
                displayLabel = "K2 · Dry Mechanical",
                voiceDirection = "Deep, dry, even-toned mechanical masculine voice with clipped precision.",
                gender = "Male",
                defaultGeminiVoice = "Schedar",
                allowedGeminiVoices = listOf("Schedar", "Rasalgethi", "Enceladus", "Umbriel"),
                defaultSpeed = 0.99f,
                defaultVolume = 1.0f,
                liveTemperature = 0.64,
                styleDescriptor = "Even · Mechanical"
            ),
            palette = AIIdentityPalette(
                background = argb(0xFF0E1116),
                surface = argb(0xFF161B22),
                cardBg = argb(0xFF1D232C),
                border = argb(0x4DF59E0B),
                primary = argb(0xFFF5A623),
                secondary = argb(0xFFFB923C),
                accent = argb(0xFF94A3B8),
                textPrimary = argb(0xFFF4F7FB),
                textSecondary = argb(0xFFC4CDD9),
                muted = argb(0xFF909CAE),
                isLight = false
            ),
            hudKey = "hud_k2",
            themeKey = "k2",
            animationConfig = AIAnimationConfig(
                motionStyle = MotionStyle.SERVO_DETENT,
                activationDurationMs = 1320L,
                deactivationDurationMs = 680L,
                transitionDurationMs = 2500L,
                idleCycleMs = 6400L,
                supportsServoDetent = true
            ),
            supportedLanguages = AIVoiceProfile.DEFAULT_LANGUAGES,
            activationBehaviour = "Segmented gunmetal aperture gears step open with detented servo clicks.",
            deactivationBehaviour = "Mechanical iris rotates counter-clockwise and locks closed.",
            visualizerSensitivity = 1.05f,
            contextTag = "K2"
        ),

        AIIdentityId.HAL to AIIdentityProfile(
            id = AIIdentityId.HAL,
            displayName = "HAL",
            roleTitle = "Optical Logic Console",
            personalitySummary = "Minimal, formal, methodical, quietly controlled communication.",
            voiceProfile = AIVoiceProfile(
                identityId = AIIdentityId.HAL,
                profileId = "voice_hal",
                displayLabel = "HAL · Soft Neutral Synthetic",
                voiceDirection = "Soft, neutral, evenly paced, controlled synthetic masculine voice.",
                gender = "Male",
                defaultGeminiVoice = "Achernar",
                allowedGeminiVoices = listOf("Achernar", "Algieba", "Enceladus", "Achird"),
                defaultSpeed = 0.94f,
                defaultVolume = 0.98f,
                liveTemperature = 0.52,
                styleDescriptor = "Soft · Restrained"
            ),
            palette = AIIdentityPalette(
                background = argb(0xFF0B0B0E),
                surface = argb(0xFF141418),
                cardBg = argb(0xFF1B1B21),
                border = argb(0x556E707C),
                primary = argb(0xFFE03E4F),
                secondary = argb(0xFFA1A1AA),
                accent = argb(0xFFF46B78),
                textPrimary = argb(0xFFF4F4F6),
                textSecondary = argb(0xFFC2C2CC),
                muted = argb(0xFF8E8E9A),
                isLight = false
            ),
            hudKey = "hud_hal",
            themeKey = "hal",
            animationConfig = AIAnimationConfig(
                motionStyle = MotionStyle.OPTICAL_RESTRAINT,
                activationDurationMs = 1480L,
                deactivationDurationMs = 880L,
                transitionDurationMs = 2800L,
                idleCycleMs = 14000L
            ),
            supportedLanguages = AIVoiceProfile.DEFAULT_LANGUAGES,
            activationBehaviour = "Concentric dark bezel rings reveal an optical deep-red pinpoint illuminating silently.",
            deactivationBehaviour = "Optical core dims smoothly to an ember point and shuts off.",
            visualizerSensitivity = 0.85f,
            contextTag = "HAL"
        ),

        AIIdentityId.VENOM to AIIdentityProfile(
            id = AIIdentityId.VENOM,
            displayName = "VENOM",
            roleTitle = "Biomechanical Apex Core",
            personalitySummary = "Confident, intense, expressive, witty, direct, with occasional dry humour.",
            voiceProfile = AIVoiceProfile(
                identityId = AIIdentityId.VENOM,
                profileId = "voice_venom",
                displayLabel = "VENOM · Deep Textured Synthetic",
                voiceDirection = "Original deep, firm, textured synthetic masculine voice distinct from Ultron, Ares, K2, and HAL.",
                gender = "Male",
                defaultGeminiVoice = "Orus",
                allowedGeminiVoices = listOf("Orus", "Enceladus", "Fenrir", "Rasalgethi"),
                defaultSpeed = 0.96f,
                defaultVolume = 1.0f,
                liveTemperature = 0.76,
                styleDescriptor = "Firm · Textured"
            ),
            palette = AIIdentityPalette(
                background = argb(0xFF0A0B0F),
                surface = argb(0xFF12141B),
                cardBg = argb(0xFF181B24),
                border = argb(0x4CE03E52),
                primary = argb(0xFFE5485D),
                secondary = argb(0xFFCBD5E1),
                accent = argb(0xFFF47285),
                textPrimary = argb(0xFFF4F6FA),
                textSecondary = argb(0xFFC9D1DE),
                muted = argb(0xFF94A0B4),
                isLight = false
            ),
            hudKey = "hud_venom",
            themeKey = "venom_ai",
            animationConfig = AIAnimationConfig(
                motionStyle = MotionStyle.ORGANIC_TENDRIL,
                activationDurationMs = 1520L,
                deactivationDurationMs = 860L,
                transitionDurationMs = 2800L,
                idleCycleMs = 8500L,
                supportsGlitchImpulse = false
            ),
            supportedLanguages = AIVoiceProfile.DEFAULT_LANGUAGES,
            activationBehaviour = "Biomechanical tendrils unfurl organically as glossy carapace ribs and crimson crescent eyes emerge.",
            deactivationBehaviour = "Tendrils coil and dissolve progressively back into obsidian darkness.",
            visualizerSensitivity = 1.18f,
            contextTag = "VENOM"
        )
    )

    val allProfiles: List<AIIdentityProfile> get() = profiles.values.toList()
    val allIds: List<AIIdentityId> get() = AIIdentityId.ALL

    fun get(id: AIIdentityId): AIIdentityProfile =
        profiles[id] ?: error("Missing identity profile for $id")

    fun getByKey(key: String?): AIIdentityProfile =
        get(AIIdentityId.fromKey(key))

    fun getByThemeKey(themeKey: String?): AIIdentityProfile? =
        if (themeKey.isNullOrBlank()) null
        else profiles.values.firstOrNull { !it.preservesExistingOrbOnHome && it.themeKey == themeKey }

    fun voiceProfile(id: AIIdentityId): AIVoiceProfile = get(id).voiceProfile

    fun palette(id: AIIdentityId): AIIdentityPalette = get(id).palette
}
