package com.jarvis.assistant.audio.wake

import android.content.Context
import android.content.SharedPreferences

/**
 * Single settings and telemetry store for the unified wake pipeline (Section E Phase 1)
 * and owner speaker verification logs (Section E Phase 2).
 *
 * Firm user decisions encoded as defaults:
 * - Always listening: ON (toggleable, plus charging-only option)
 * - Bare "Jarvis" wake: ON with strict confidence + media strictness + speaker check
 * - Ambient memory (saving household talk without wake word): strictly OFF by default
 *   Only the pre-wake RAM ring buffer window around a wake moment enters context.
 */
class WakeSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Master always-listening toggle (default ON). */
    var alwaysListeningEnabled: Boolean
        get() = prefs.getBoolean(KEY_ALWAYS_LISTENING, true)
        set(value) = prefs.edit().putBoolean(KEY_ALWAYS_LISTENING, value).apply()

    /** Keep standby listening running only while connected to power. */
    var chargingOnlyStandby: Boolean
        get() = prefs.getBoolean(KEY_CHARGING_ONLY, false)
        set(value) = prefs.edit().putBoolean(KEY_CHARGING_ONLY, value).apply()

    /** Allow bare "Jarvis" (without "Hey / Hello / Suno") gated by strict confidence + media + speaker check. */
    var bareJarvisEnabled: Boolean
        get() = prefs.getBoolean(KEY_BARE_JARVIS, true)
        set(value) = prefs.edit().putBoolean(KEY_BARE_JARVIS, value).apply()

    /** Neural KWS confidence threshold (tunable). */
    var kwsThreshold: Float
        get() = prefs.getFloat(KEY_KWS_THRESHOLD, DEFAULT_KWS_THRESHOLD).coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
        set(value) = prefs.edit().putFloat(KEY_KWS_THRESHOLD, value.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)).apply()

    /** Consecutive positive frames required before firing wake (default 2). */
    var kwsPatienceFrames: Int
        get() = prefs.getInt(KEY_KWS_PATIENCE, DEFAULT_PATIENCE_FRAMES).coerceIn(1, 5)
        set(value) = prefs.edit().putInt(KEY_KWS_PATIENCE, value.coerceIn(1, 5)).apply()

    /** Pre-wake audio snapshot window in ms (clamped inside the 3s RAM ring buffer). */
    var preWakeContextMs: Long
        get() = prefs.getLong(KEY_PRE_WAKE_MS, DEFAULT_PRE_WAKE_MS).coerceIn(500L, PcmRingBuffer.MAX_DURATION_MS)
        set(value) = prefs.edit().putLong(KEY_PRE_WAKE_MS, value.coerceIn(500L, PcmRingBuffer.MAX_DURATION_MS)).apply()

    /**
     * Explicit opt-in for saving household speech without a wake word.
     * Firm user decision: OFF by default. Never enable automatically.
     */
    var ambientMemoryOptIn: Boolean
        get() = prefs.getBoolean(KEY_AMBIENT_OPT_IN, false)
        set(value) = prefs.edit().putBoolean(KEY_AMBIENT_OPT_IN, value).apply()

    /** Two-way proactive talk during a chatbox call ("Jarvis khud baat shuru kare", Section I). */
    var callProactiveTalkEnabled: Boolean
        get() = prefs.getBoolean(KEY_CALL_PROACTIVE_TALK, true)
        set(value) = prefs.edit().putBoolean(KEY_CALL_PROACTIVE_TALK, value).apply()

    // --- Speaker Verification Accept/Reject Telemetry (Phase 7) ---

    fun recordSpeakerAccept(distance: Float, timestampMs: Long = System.currentTimeMillis()) {
        val count = prefs.getInt(KEY_SPK_ACCEPT_COUNT, 0) + 1
        prefs.edit()
            .putInt(KEY_SPK_ACCEPT_COUNT, count)
            .putLong(KEY_SPK_LAST_ACCEPT_AT, timestampMs)
            .putFloat(KEY_SPK_LAST_ACCEPT_DIST, distance)
            .apply()
    }

    fun recordSpeakerReject(distance: Float, timestampMs: Long = System.currentTimeMillis()) {
        val count = prefs.getInt(KEY_SPK_REJECT_COUNT, 0) + 1
        prefs.edit()
            .putInt(KEY_SPK_REJECT_COUNT, count)
            .putLong(KEY_SPK_LAST_REJECT_AT, timestampMs)
            .putFloat(KEY_SPK_LAST_REJECT_DIST, distance)
            .apply()
    }

    fun readVerificationStats(): SpeakerVerificationStats = SpeakerVerificationStats(
        acceptCount = prefs.getInt(KEY_SPK_ACCEPT_COUNT, 0),
        rejectCount = prefs.getInt(KEY_SPK_REJECT_COUNT, 0),
        lastAcceptAtMs = prefs.getLong(KEY_SPK_LAST_ACCEPT_AT, 0L),
        lastRejectAtMs = prefs.getLong(KEY_SPK_LAST_REJECT_AT, 0L),
        lastAcceptDistance = prefs.getFloat(KEY_SPK_LAST_ACCEPT_DIST, -1f),
        lastRejectDistance = prefs.getFloat(KEY_SPK_LAST_REJECT_DIST, -1f)
    )

    fun resetVerificationStats() {
        prefs.edit()
            .remove(KEY_SPK_ACCEPT_COUNT)
            .remove(KEY_SPK_REJECT_COUNT)
            .remove(KEY_SPK_LAST_ACCEPT_AT)
            .remove(KEY_SPK_LAST_REJECT_AT)
            .remove(KEY_SPK_LAST_ACCEPT_DIST)
            .remove(KEY_SPK_LAST_REJECT_DIST)
            .apply()
    }

    fun toKwsConfig(): KwsConfig = KwsConfig(
        scoreThreshold = kwsThreshold,
        patienceFrames = kwsPatienceFrames,
        allowBareJarvis = bareJarvisEnabled
    )

    data class SpeakerVerificationStats(
        val acceptCount: Int,
        val rejectCount: Int,
        val lastAcceptAtMs: Long,
        val lastRejectAtMs: Long,
        val lastAcceptDistance: Float,
        val lastRejectDistance: Float
    )

    companion object {
        private const val PREFS_NAME = "jarvis_wake_settings"
        private const val KEY_ALWAYS_LISTENING = "always_listening_enabled"
        private const val KEY_CHARGING_ONLY = "charging_only_standby"
        private const val KEY_BARE_JARVIS = "bare_jarvis_enabled"
        private const val KEY_KWS_THRESHOLD = "kws_threshold"
        private const val KEY_KWS_PATIENCE = "kws_patience_frames"
        private const val KEY_PRE_WAKE_MS = "pre_wake_context_ms"
        private const val KEY_AMBIENT_OPT_IN = "ambient_memory_opt_in"
        private const val KEY_CALL_PROACTIVE_TALK = "call_proactive_talk_enabled"

        private const val KEY_SPK_ACCEPT_COUNT = "spk_accept_count"
        private const val KEY_SPK_REJECT_COUNT = "spk_reject_count"
        private const val KEY_SPK_LAST_ACCEPT_AT = "spk_last_accept_at"
        private const val KEY_SPK_LAST_REJECT_AT = "spk_last_reject_at"
        private const val KEY_SPK_LAST_ACCEPT_DIST = "spk_last_accept_dist"
        private const val KEY_SPK_LAST_REJECT_DIST = "spk_last_reject_dist"

        const val DEFAULT_KWS_THRESHOLD = 0.42f
        const val MIN_THRESHOLD = 0.20f
        const val MAX_THRESHOLD = 0.85f
        const val DEFAULT_PATIENCE_FRAMES = 2
        const val DEFAULT_PRE_WAKE_MS = 1_500L
    }
}
