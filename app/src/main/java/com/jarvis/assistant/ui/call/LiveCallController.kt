package com.jarvis.assistant.ui.call

import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.audio.HeadsetAudioRouter
import java.util.Locale

/**
 * Pure-Kotlin helpers for the in-app Live Voice Call screen (Chatbox-only).
 * Zero Android dependencies so every edge case is JVM unit-testable.
 */
object LiveCallController {

    /** Process-scoped transcript so minimizing, rotating, or reopening from Chatbox never loses captions. */
    val activeTranscript: CallTranscriptStore = CallTranscriptStore()

    /**
     * Perceptual gain for the voice-reactive ring: normal conversational RMS speech
     * sits around 0.04..0.28 (VAD threshold is 0.035), so linear scaling looks flat.
     */
    fun ringAmplitude(rawLevel: Float): Float = (rawLevel.coerceAtLeast(0f) * 3.2f).coerceIn(0f, 1f)

    /** Formats call duration cleanly: `02:14` under an hour, `1:02:14` at/over an hour. */
    fun formatDuration(elapsedMs: Long): String {
        val totalSec = (elapsedMs / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    /** Honest Hinglish phase label matching real live voice connection + audio state. */
    fun phaseLabel(
        isSessionOn: Boolean,
        connectionStatus: String,
        state: ConversationState,
        isMicMuted: Boolean,
        isConnecting: Boolean
    ): String = when {
        !isSessionOn && isConnecting -> "Connect ho raha hai…"
        !isSessionOn -> "Call band hai"
        !connectionStatus.equals("LIVE", ignoreCase = true) -> when {
            connectionStatus.contains("RECONNECT", ignoreCase = true) -> "Reconnect ho raha hai…"
            connectionStatus.contains("ERROR", ignoreCase = true) -> "Connection problem"
            else -> "Connect ho raha hai…"
        }
        isMicMuted && state == ConversationState.LISTENING -> "Mic mute hai"
        state == ConversationState.SPEAKING -> "Bol raha hoon… (tap to interrupt)"
        state == ConversationState.THINKING -> "Soch raha hoon…"
        state == ConversationState.LISTENING -> "Sun raha hoon…"
        else -> "Taiyaar hoon"
    }

    /** Clean label for the audio output chip in the call top bar. */
    fun routeLabel(route: HeadsetAudioRouter.AudioRoute, headsetConnected: Boolean): String = when (route) {
        HeadsetAudioRouter.AudioRoute.AUTO -> if (headsetConnected) "Headset" else "Speaker"
        HeadsetAudioRouter.AudioRoute.SPEAKER -> "Speaker"
        HeadsetAudioRouter.AudioRoute.EARPIECE -> "Earpiece"
        HeadsetAudioRouter.AudioRoute.HEADSET -> if (headsetConnected) "Bluetooth / Wired" else "Speaker"
    }
}
