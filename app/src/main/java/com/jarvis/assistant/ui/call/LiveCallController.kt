package com.jarvis.assistant.ui.call

import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.audio.HeadsetAudioRouter
import java.util.Locale

/**
 * Pure-Kotlin helpers for the in-app Live Voice Call screen (Chatbox-only).
 * Zero Android dependencies so every edge case is JVM unit-testable.
 */
object LiveCallController {

    /** Exact aspect ratio of `pet_call_idle_light.mp4` and `pet_call_idle_dark.mp4` (448x768). */
    const val CALL_PORTRAIT_VIDEO_W = 448f
    const val CALL_PORTRAIT_VIDEO_H = 768f

    data class PortraitSize(val widthPx: Int, val heightPx: Int)
    data class VideoScale(val scaleX: Float, val scaleY: Float)

    /**
     * Computes the exact portrait card size inside the Live Call hero area so the
     * full-body 448x768 video is never squished, cropped, or overlapped by the name pill.
     */
    fun computePortraitPetSize(
        availWidthPx: Int,
        availHeightPx: Int,
        ringPadPx: Int,
        nameBlockPx: Int,
        maxPetWidthPx: Int,
        safetyMarginPx: Int
    ): PortraitSize {
        val safeW = (availWidthPx - 2 * ringPadPx - safetyMarginPx).coerceAtLeast(1)
        val safeH = (availHeightPx - 2 * ringPadPx - nameBlockPx - safetyMarginPx).coerceAtLeast(1)
        val wFromH = (safeH * (CALL_PORTRAIT_VIDEO_W / CALL_PORTRAIT_VIDEO_H)).toInt().coerceAtLeast(1)
        val petW = minOf(safeW, wFromH, maxPetWidthPx.coerceAtLeast(1)).coerceAtLeast(1)
        val petH = (petW * (CALL_PORTRAIT_VIDEO_H / CALL_PORTRAIT_VIDEO_W)).toInt().coerceAtLeast(1)
        return PortraitSize(petW, petH)
    }

    /**
     * Computes a centered [android.graphics.Matrix] scale that corrects TextureView's
     * default buffer stretch back to the true video aspect ratio.
     * - `fitCenter = true`: keeps 100% of the pet visible (zero crop, seamless matching backdrop).
     * - `fitCenter = false`: center-crops symmetrically to fill the view without distortion.
     */
    fun computeVideoScale(
        viewW: Int,
        viewH: Int,
        videoW: Int,
        videoH: Int,
        fitCenter: Boolean
    ): VideoScale {
        if (viewW <= 0 || viewH <= 0 || videoW <= 0 || videoH <= 0) return VideoScale(1f, 1f)
        val viewAspect = viewW.toFloat() / viewH.toFloat()
        val videoAspect = videoW.toFloat() / videoH.toFloat()
        if (kotlin.math.abs(viewAspect - videoAspect) < 0.002f) return VideoScale(1f, 1f)
        return if (fitCenter) {
            if (videoAspect > viewAspect) {
                VideoScale(1f, viewAspect / videoAspect)
            } else {
                VideoScale(videoAspect / viewAspect, 1f)
            }
        } else {
            if (videoAspect > viewAspect) {
                VideoScale(videoAspect / viewAspect, 1f)
            } else {
                VideoScale(1f, viewAspect / videoAspect)
            }
        }
    }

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
