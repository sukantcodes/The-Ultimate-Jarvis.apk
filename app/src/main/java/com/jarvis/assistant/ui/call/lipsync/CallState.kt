package com.jarvis.assistant.ui.call.lipsync

import com.jarvis.assistant.data.model.ConversationState

/**
 * Exact 8-state machine for JARVIS Live Call (Muse Pack `animation-spec.json`).
 * Exactly one state is active at a time; transitions blend smoothly without stacking overlays.
 */
enum class CallState(
    val statusLine: String,
    val gesture: String,
    val waveformMode: WaveformMode,
    val defaultGesture: PetGesture
) {
    CONNECTING("Jud raha hoon…", "halka bounce, aankhen saamne", WaveformMode.PULSE, PetGesture.WAVE_HI),
    LISTENING("Sun raha hoon…", "sar 4 degree tilt, kaan khade", WaveformMode.USER_AUDIO, PetGesture.LISTENING_TILT),
    THINKING("Soch raha hoon…", "aankhen upar-side, sar halka jhuka", WaveformMode.THINKING_DOTS, PetGesture.THINKING_LOOK_UP),
    SPEAKING("Bol raha hoon", "lip-sync + head bob + eye-contact", WaveformMode.TTS_AUDIO, PetGesture.NOD_YES),
    INTERRUPTED("Ruk gaya", "muh turant band, surprised blink", WaveformMode.FLAT, PetGesture.LISTENING_TILT),
    MUTED("Mic band hai", "shaant, halki smile, mic badge", WaveformMode.FLAT, PetGesture.SLEEPING),
    ERROR("Kuch gadbad hui", "kaan droop, sar neeche, sad eyes", WaveformMode.FLAT, PetGesture.SAD_DROOP),
    ENDED("Call khatm", "wave hi, smile, fade out", WaveformMode.NONE, PetGesture.WAVE_HI);

    enum class WaveformMode { PULSE, USER_AUDIO, THINKING_DOTS, TTS_AUDIO, FLAT, NONE }
}

/**
 * All 11 gestures from `animations/animation-spec.json`.
 * Only one gesture drives the pet container at a time (blended cleanly, never overlaid).
 */
enum class PetGesture(val durationMs: Long) {
    WAVE_HI(CallAnimationSpec.GESTURE_WAVE_HI_MS),
    NOD_YES(CallAnimationSpec.GESTURE_NOD_YES_MS),
    SHAKE_NO(CallAnimationSpec.GESTURE_SHAKE_NO_MS),
    LISTENING_TILT(CallAnimationSpec.GESTURE_LISTENING_TILT_MS),
    THINKING_LOOK_UP(CallAnimationSpec.GESTURE_THINKING_LOOK_UP_MS),
    HAPPY_BOUNCE(CallAnimationSpec.GESTURE_HAPPY_BOUNCE_MS),
    SAD_DROOP(CallAnimationSpec.GESTURE_SAD_DROOP_MS),
    SLEEPING(CallAnimationSpec.GESTURE_SLEEPING_MS),
    TAP_REACTION(CallAnimationSpec.GESTURE_TAP_REACTION_MS),
    LONG_PRESS_HEART(CallAnimationSpec.GESTURE_LONG_PRESS_MS),
    SWIPE_DISMISS(CallAnimationSpec.GESTURE_SWIPE_DISMISS_MS)
}

/** Resolves a single deterministic [CallState] from real `JarvisConversationService` signals. */
object CallStateMapper {
    fun resolve(
        isSessionOn: Boolean,
        connectionStatus: String,
        conversationState: ConversationState,
        isMicMuted: Boolean,
        isConnecting: Boolean,
        hasError: Boolean,
        isEnded: Boolean,
        isInterrupted: Boolean
    ): CallState = when {
        isEnded -> CallState.ENDED
        hasError || connectionStatus.contains("ERROR", ignoreCase = true) -> CallState.ERROR
        !isSessionOn && isConnecting -> CallState.CONNECTING
        !isSessionOn -> CallState.ENDED
        !connectionStatus.equals("LIVE", ignoreCase = true) -> CallState.CONNECTING
        isInterrupted -> CallState.INTERRUPTED
        conversationState == ConversationState.SPEAKING -> CallState.SPEAKING
        isMicMuted -> CallState.MUTED
        conversationState == ConversationState.THINKING -> CallState.THINKING
        else -> CallState.LISTENING
    }
}
