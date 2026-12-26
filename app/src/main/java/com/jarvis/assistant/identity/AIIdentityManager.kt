package com.jarvis.assistant.identity

import android.content.Context
import android.content.SharedPreferences
import com.jarvis.assistant.persona.PersonaMode
import com.jarvis.assistant.util.ThemeManager
import com.jarvis.assistant.voice.VoiceCatalog
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

/**
 * Central Android coordinator for the nine-identity AI system.
 *
 * Bridges:
 * - [AIIdentityRegistry] (static profiles, palettes, voice profiles, animation configs)
 * - [AIIdentityStateMachine] (lifecycle-safe state transitions)
 * - [AIAudioSessionManager] (generation-token audio isolation)
 * - [AIPersonalityManager] (dynamic prompts & conversation handoff context)
 * - Persisted per-identity voice settings, default identity, and HUD quality settings
 * - Existing [PersonaMode] and [ThemeManager] for 100% backward compatibility
 */
object AIIdentityManager {

    private const val PREFS_NAME = "jarvis_ai_identity_prefs"
    private const val KEY_ACTIVE_IDENTITY = "active_identity"
    private const val KEY_DEFAULT_IDENTITY = "default_identity"
    private const val KEY_HUD_QUALITY = "hud_quality"
    private const val KEY_ANIM_INTENSITY = "anim_intensity"
    private const val KEY_AUDIO_REACTIVE = "audio_reactive_enabled"
    private const val KEY_ACTIVATION_FX = "activation_fx_enabled"
    private const val KEY_DEACTIVATION_FX = "deactivation_fx_enabled"
    private const val MAX_CONTEXT_TURNS = 16

    data class IdentitySwitchEvent(
        val from: AIIdentityId,
        val to: AIIdentityId,
        val generation: Long,
        val isDelegated: Boolean = false,
        val playOverlay: Boolean = true
    )

    val stateMachine = AIIdentityStateMachine(AIIdentityId.JARVIS)
    val audioSessions = AIAudioSessionManager()

    private val _activeIdentity = MutableStateFlow(AIIdentityId.JARVIS)
    val activeIdentity: StateFlow<AIIdentityId> = _activeIdentity.asStateFlow()

    private val _switchEvents = MutableSharedFlow<IdentitySwitchEvent>(extraBufferCapacity = 12)
    val switchEvents: SharedFlow<IdentitySwitchEvent> = _switchEvents.asSharedFlow()

    private val _audioSignal = MutableStateFlow(AudioSignalFrame.SILENT)
    val audioSignal: StateFlow<AudioSignalFrame> = _audioSignal.asStateFlow()

    private val _hudSettings = MutableStateFlow(IdentityHudSettings())
    val hudSettings: StateFlow<IdentityHudSettings> = _hudSettings.asStateFlow()

    private val _lastVoiceError = MutableStateFlow<AIVoiceError?>(null)
    val lastVoiceError: StateFlow<AIVoiceError?> = _lastVoiceError.asStateFlow()

    private val contextLock = Any()
    private val recentTurns = ArrayDeque<AIPersonalityManager.ContextTurnSummary>(MAX_CONTEXT_TURNS)

    @Volatile private var hydrated = false

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Ensures persisted state is loaded once without overwriting legacy PersonaMode choices. */
    fun ensureLoaded(context: Context) {
        if (hydrated) return
        synchronized(this) {
            if (hydrated) return
            val p = prefs(context)
            val savedId = p.getString(KEY_ACTIVE_IDENTITY, null)
            val resolved = if (savedId != null) {
                AIIdentityId.fromKey(savedId)
            } else {
                // Honour legacy PersonaMode value on first upgrade
                val legacy = PersonaMode.current(context)
                AIIdentityId.fromKey(legacy.key)
            }
            _activeIdentity.value = resolved
            stateMachine.switchTo(resolved, playActivation = false)
            _hudSettings.value = loadHudSettings(p)
            hydrated = true
        }
    }

    fun currentId(context: Context): AIIdentityId {
        ensureLoaded(context)
        return _activeIdentity.value
    }

    fun currentProfile(context: Context): AIIdentityProfile =
        AIIdentityRegistry.get(currentId(context))

    fun defaultIdentity(context: Context): AIIdentityId {
        ensureLoaded(context)
        return AIIdentityId.fromKey(prefs(context).getString(KEY_DEFAULT_IDENTITY, AIIdentityId.JARVIS.key))
    }

    fun setDefaultIdentity(context: Context, id: AIIdentityId) {
        prefs(context).edit().putString(KEY_DEFAULT_IDENTITY, id.key).apply()
    }

    /** Returns the persisted mode-specific behavioral profile key for [id] (e.g. VISION synthesis/precision). */
    fun modeTraitKey(context: Context, id: AIIdentityId): String? {
        val saved = prefs(context).getString("mode_trait_${id.key}", null)
        return ModeTraitCatalog.resolve(id, saved)?.key
    }

    fun modeTraitDirective(context: Context, id: AIIdentityId): String? {
        val key = modeTraitKey(context, id) ?: return null
        return ModeTraitCatalog.resolve(id, key)?.promptDirective
    }

    fun setModeTraitKey(context: Context, id: AIIdentityId, traitKey: String) {
        val resolved = ModeTraitCatalog.resolve(id, traitKey) ?: return
        prefs(context).edit().putString("mode_trait_${id.key}", resolved.key).apply()
    }

    /**
     * Switches the active identity atomically:
     * 1. Revokes previous audio session token so stale audio cannot play.
     * 2. Updates persisted identity + state machine generation.
     * 3. Syncs legacy [PersonaMode] silently (no double animation) and notifies [ThemeManager].
     * 4. Emits [IdentitySwitchEvent] for the distinct HUD transition animation.
     */
    fun switchIdentity(
        context: Context,
        target: AIIdentityId,
        announce: Boolean = true,
        delegatedFrom: AIIdentityId? = null
    ): AIIdentityStateMachine.Snapshot {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        val previous = _activeIdentity.value
        val hudCfg = _hudSettings.value

        if (previous == target && delegatedFrom == null && stateMachine.current.state != AIIdentityState.DORMANT) {
            return stateMachine.current
        }

        // 1. Cut off outgoing audio immediately via session revocation
        audioSessions.revokeActive("switch_to_${target.key}")
        _audioSignal.value = AudioSignalFrame.SILENT

        // 2. Persist only for permanent switches (delegation restores previous identity)
        if (delegatedFrom == null) {
            prefs(appCtx).edit().putString(KEY_ACTIVE_IDENTITY, target.key).apply()
        }

        // 3. Advance state machine with fresh monotonic generation
        val snap = stateMachine.switchTo(
            target = target,
            playActivation = hudCfg.activationEffectsEnabled && announce,
            delegatedFrom = delegatedFrom
        )
        _activeIdentity.value = target
        _lastVoiceError.value = null

        // 4. Keep legacy PersonaMode synchronized without triggering a duplicate switch event
        runCatching {
            PersonaMode.syncFromIdentityManager(appCtx, target, announce = false)
        }

        // 5. Emit distinct multi-identity switch transition
        if (announce) {
            _switchEvents.tryEmit(
                IdentitySwitchEvent(
                    from = previous,
                    to = target,
                    generation = snap.switchGeneration,
                    isDelegated = delegatedFrom != null,
                    playOverlay = true
                )
            )
        }
        ThemeManager.notifyThemeChanged()
        return snap
    }

    /** Called by legacy PersonaMode.setPersona so older screens stay 100% in sync with AIIdentityManager. */
    internal fun syncFromPersonaMode(context: Context, target: AIIdentityId, announce: Boolean) {
        ensureLoaded(context)
        val previous = _activeIdentity.value
        if (previous == target) return
        audioSessions.revokeActive("legacy_persona_switch_${target.key}")
        _audioSignal.value = AudioSignalFrame.SILENT
        prefs(context).edit().putString(KEY_ACTIVE_IDENTITY, target.key).apply()
        val snap = stateMachine.switchTo(target, playActivation = _hudSettings.value.activationEffectsEnabled && announce)
        _activeIdentity.value = target
        _lastVoiceError.value = null
        if (announce) {
            _switchEvents.tryEmit(
                IdentitySwitchEvent(
                    from = previous,
                    to = target,
                    generation = snap.switchGeneration,
                    playOverlay = true
                )
            )
        }
    }

    /** Restores the previous identity after a single-turn delegation completes. */
    fun restoreAfterDelegation(context: Context, announce: Boolean = false): AIIdentityId? {
        val restored = stateMachine.completeDelegation(playActivation = announce) ?: return null
        val target = restored.activeIdentity
        val prev = restored.previousIdentity ?: _activeIdentity.value
        _activeIdentity.value = target
        runCatching { PersonaMode.syncFromIdentityManager(context.applicationContext, target, announce = false) }
        if (announce) {
            _switchEvents.tryEmit(
                IdentitySwitchEvent(
                    from = prev,
                    to = target,
                    generation = restored.switchGeneration,
                    isDelegated = false,
                    playOverlay = false
                )
            )
        }
        ThemeManager.notifyThemeChanged()
        return target
    }

    // -------------------------------------------------------------------------
    // Per-identity voice settings (strictly namespaced by identity ID)
    // -------------------------------------------------------------------------

    private fun voiceKey(id: AIIdentityId, field: String): String = "voice_${id.key}_$field"

    fun voiceSettings(context: Context, id: AIIdentityId): IdentityVoiceSettings {
        val p = prefs(context)
        val profile = AIIdentityRegistry.voiceProfile(id)
        val enabled = p.getBoolean(voiceKey(id, "enabled"), true)
        val rawGemini = p.getString(voiceKey(id, "gemini_voice"), null)?.takeIf { it.isNotBlank() }
        // Legacy Ultron/Kyraa voice stores are honoured seamlessly when unset in new store.
        // Return null when JARVIS (or other identities) have no explicit override so legacy preferences.voice is not shadowed.
        val resolvedGemini = when {
            rawGemini != null -> rawGemini
            id == AIIdentityId.ULTRON -> PersonaMode.ultronVoice(context)
            id == AIIdentityId.KYRAA -> com.jarvis.assistant.persona.KyraaMode.voice(context)
            else -> null
        }
        val elevenId = p.getString(voiceKey(id, "elevenlabs_id"), null)?.takeIf { it.isNotBlank() }
        val speed = p.getFloat(voiceKey(id, "speed"), profile.defaultSpeed)
        val volume = p.getFloat(voiceKey(id, "volume"), profile.defaultVolume)
        val lang = p.getString(voiceKey(id, "language"), "Auto") ?: "Auto"
        val engine = p.getString(voiceKey(id, "engine"), "cloud_gemini") ?: "cloud_gemini"
        return IdentityVoiceSettings(
            enabled = enabled,
            selectedGeminiVoice = resolvedGemini,
            customElevenLabsVoiceId = elevenId,
            speed = speed,
            volume = volume,
            language = lang,
            preferredEngine = engine
        ).clamped()
    }

    fun updateVoiceSettings(context: Context, id: AIIdentityId, settings: IdentityVoiceSettings) {
        val clean = settings.clamped()
        val profile = AIIdentityRegistry.voiceProfile(id)
        val candidate = clean.selectedGeminiVoice?.trim()?.takeIf { it.isNotEmpty() }
        val safeGemini = if (candidate != null) {
            VoiceCatalog.male.firstOrNull { it.name.equals(candidate, ignoreCase = true) }?.name
                ?: VoiceCatalog.female.firstOrNull { it.name.equals(candidate, ignoreCase = true) }?.name
                ?: profile.defaultGeminiVoice
        } else {
            null
        }

        val editor = prefs(context).edit()
            .putBoolean(voiceKey(id, "enabled"), clean.enabled)
            .putString(voiceKey(id, "elevenlabs_id"), clean.customElevenLabsVoiceId.orEmpty())
            .putFloat(voiceKey(id, "speed"), clean.speed)
            .putFloat(voiceKey(id, "volume"), clean.volume)
            .putString(voiceKey(id, "language"), clean.language)
            .putString(voiceKey(id, "engine"), clean.preferredEngine)

        if (safeGemini != null) {
            editor.putString(voiceKey(id, "gemini_voice"), safeGemini)
        }
        editor.apply()

        // Keep legacy voice preference mirrors synchronized cleanly when an explicit voice was written.
        if (safeGemini != null) {
            when (id) {
                AIIdentityId.ULTRON -> PersonaMode.setUltronVoice(context, safeGemini)
                AIIdentityId.KYRAA -> com.jarvis.assistant.persona.KyraaMode.setVoice(context, safeGemini)
                AIIdentityId.JARVIS -> runCatching {
                    (context.applicationContext as? com.jarvis.assistant.JarvisApp)?.preferences?.voice = safeGemini
                }
                else -> Unit
            }
        }
    }

    /** Clears one identity's custom overrides back to its authentic defaults. */
    fun resetVoiceSettings(context: Context, id: AIIdentityId) {
        val profile = AIIdentityRegistry.voiceProfile(id)
        updateVoiceSettings(
            context,
            id,
            IdentityVoiceSettings(
                enabled = true,
                selectedGeminiVoice = profile.defaultGeminiVoice,
                customElevenLabsVoiceId = null,
                speed = profile.defaultSpeed,
                volume = profile.defaultVolume,
                language = "Auto",
                preferredEngine = "cloud_gemini"
            )
        )
    }

    // -------------------------------------------------------------------------
    // Global HUD quality & animation settings
    // -------------------------------------------------------------------------

    private fun loadHudSettings(p: SharedPreferences): IdentityHudSettings = IdentityHudSettings(
        quality = HudQuality.fromKey(p.getString(KEY_HUD_QUALITY, HudQuality.BALANCED.key)),
        intensity = AnimationIntensity.fromKey(p.getString(KEY_ANIM_INTENSITY, AnimationIntensity.STANDARD.key)),
        audioReactiveEnabled = p.getBoolean(KEY_AUDIO_REACTIVE, true),
        activationEffectsEnabled = p.getBoolean(KEY_ACTIVATION_FX, true),
        deactivationEffectsEnabled = p.getBoolean(KEY_DEACTIVATION_FX, true)
    )

    fun hudSettings(context: Context): IdentityHudSettings {
        ensureLoaded(context)
        return _hudSettings.value
    }

    fun updateHudSettings(context: Context, settings: IdentityHudSettings) {
        ensureLoaded(context)
        prefs(context).edit()
            .putString(KEY_HUD_QUALITY, settings.quality.key)
            .putString(KEY_ANIM_INTENSITY, settings.intensity.key)
            .putBoolean(KEY_AUDIO_REACTIVE, settings.audioReactiveEnabled)
            .putBoolean(KEY_ACTIVATION_FX, settings.activationEffectsEnabled)
            .putBoolean(KEY_DEACTIVATION_FX, settings.deactivationEffectsEnabled)
            .apply()
        _hudSettings.value = settings
    }

    // -------------------------------------------------------------------------
    // Real audio-signal & error publication (strictly generation-checked)
    // -------------------------------------------------------------------------

    fun publishAudioSignal(frame: AudioSignalFrame) {
        if (!_hudSettings.value.audioReactiveEnabled && frame.amplitude > 0f) return
        if (frame.sessionGeneration > 0L && frame.identityId != null) {
            if (!audioSessions.isCurrent(frame.sessionGeneration, frame.identityId)) return
        }
        _audioSignal.value = frame
    }

    fun clearAudioSignal() {
        _audioSignal.value = AudioSignalFrame.SILENT
    }

    fun reportVoiceError(error: AIVoiceError?) {
        _lastVoiceError.value = error
        if (error != null) {
            stateMachine.transitionTo(AIIdentityState.ERROR, expectedIdentity = error.identityId, errorMessage = error.message)
        }
    }

    // -------------------------------------------------------------------------
    // Shared conversation context history (preserves continuity across switches)
    // -------------------------------------------------------------------------

    fun recordTurn(identityId: AIIdentityId, userText: String, assistantText: String) {
        if (userText.isBlank() && assistantText.isBlank()) return
        synchronized(contextLock) {
            recentTurns.addLast(AIPersonalityManager.ContextTurnSummary(identityId, userText, assistantText))
            while (recentTurns.size > MAX_CONTEXT_TURNS) recentTurns.removeFirst()
        }
    }

    fun recentContext(limit: Int = 6): List<AIPersonalityManager.ContextTurnSummary> = synchronized(contextLock) {
        recentTurns.toList().takeLast(limit)
    }

    fun clearContext() = synchronized(contextLock) { recentTurns.clear() }
}
