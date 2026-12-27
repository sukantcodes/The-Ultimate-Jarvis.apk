package com.jarvis.assistant.ui.call.lipsync

/**
 * Exact machine-readable constants ported directly from `animations/animation-spec.json`
 * (Jarvis Live Call Muse Pack v1).
 */
object CallAnimationSpec {
    // Lip-sync timing & morph rules (spec constants preserved + snappy live acoustic timing)
    const val BLEND_MS = 55L
    const val BARGE_IN_CLOSE_MS = 80L
    const val MAX_VISEME_RATE_HZ = 14
    const val MIN_VISEME_INTERVAL_MS = 72L // ~1000 / 14Hz
    const val LIVE_BLEND_ATTACK_MS = 28L
    const val LIVE_BLEND_RELEASE_MS = 44L
    const val LIVE_BARGE_IN_CLOSE_MS = 65L
    const val LIVE_MIN_VISEME_INTERVAL_MS = 40L // ~25Hz real-time formant tracking
    const val LIVE_PAUSE_HOLD_MS = 60L // longer than a stop consonant, closed by ~100ms
    const val PHONEME_STEP_MS = 110L
    const val SPACE_PAUSE_MS = 95L
    const val PUNCTUATION_PAUSE_MS = 220L
    const val AMPLITUDE_BASE = 0.55f
    const val AMPLITUDE_GAIN = 0.45f
    const val AMPLITUDE_SMOOTHING = 0.35f

    // Independent eye blink layer
    const val BLINK_MIN_MS = 2600L
    const val BLINK_MAX_MS = 4200L
    const val BLINK_DURATION_MS = 150L

    // State durations
    const val CONNECTING_DURATION_MS = 1200L
    const val THINKING_DURATION_MS = 900L
    const val ERROR_DURATION_MS = 1400L
    const val ENDED_DURATION_MS = 1600L

    // Gesture durations (all 11 gestures from animation-spec.json)
    const val GESTURE_WAVE_HI_MS = 1600L
    const val GESTURE_NOD_YES_MS = 700L
    const val GESTURE_SHAKE_NO_MS = 800L
    const val GESTURE_LISTENING_TILT_MS = 450L
    const val GESTURE_THINKING_LOOK_UP_MS = 600L
    const val GESTURE_HAPPY_BOUNCE_MS = 900L
    const val GESTURE_SAD_DROOP_MS = 1200L
    const val GESTURE_SLEEPING_MS = 3000L
    const val GESTURE_TAP_REACTION_MS = 600L
    const val GESTURE_LONG_PRESS_MS = 500L
    const val GESTURE_SWIPE_DISMISS_MS = 350L

    // Target motion values
    const val LISTENING_TILT_DEG = 4f
    const val THINKING_TILT_DEG = -3.2f
    const val ERROR_DROOP_DEG = 6f
    const val TAP_SQUASH_SCALE = 0.92f
    const val TAP_STRETCH_SCALE = 1.06f
    const val HAPPY_BOUNCE_DP = 14f
    const val SLEEP_BREATH_SCALE = 1.02f

    // Performance budget
    const val TARGET_FPS = 60
    const val IDLE_FPS = 24
    const val AMPLITUDE_SAMPLE_HZ = 30
}
