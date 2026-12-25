package com.jarvis.assistant.ui.call

/**
 * Pure-Kotlin geometry & throttling helpers for live CameraX Video Call frames
 * streamed to Gemini Live (`realtimeInput.video`, max 768px, max 1 FPS).
 */
object LiveCameraFrameMath {

    const val MAX_DIMENSION_PX = 768
    const val FRAME_INTERVAL_MS = 1_000L
    const val JPEG_QUALITY = 75

    data class ScaledSize(val width: Int, val height: Int)

    /**
     * Scales `(width, height)` proportionally so neither edge exceeds [maxDim]
     * and both output dimensions are positive even integers (codec-safe).
     */
    fun computeScaledDimensions(
        width: Int,
        height: Int,
        maxDim: Int = MAX_DIMENSION_PX
    ): ScaledSize {
        if (width <= 0 || height <= 0 || maxDim <= 0) return ScaledSize(0, 0)
        val safeMax = maxDim.coerceAtLeast(2)
        val longest = maxOf(width, height)
        if (longest <= safeMax) {
            return ScaledSize(toEvenPositive(width), toEvenPositive(height))
        }
        val scale = safeMax.toFloat() / longest.toFloat()
        val outW = toEvenPositive((width * scale).toInt().coerceAtMost(safeMax))
        val outH = toEvenPositive((height * scale).toInt().coerceAtMost(safeMax))
        return ScaledSize(outW, outH)
    }

    /** Enforces Gemini Live's 1 FPS video budget while allowing an instant first frame after start/flip. */
    fun shouldSendFrame(
        nowMs: Long,
        lastSentMs: Long,
        intervalMs: Long = FRAME_INTERVAL_MS,
        forceImmediate: Boolean = false
    ): Boolean {
        if (forceImmediate) return true
        if (lastSentMs <= 0L) return true
        return (nowMs - lastSentMs) >= intervalMs.coerceAtLeast(200L)
    }

    /** Computes total degrees to rotate a sensor buffer so text & faces stay upright for the model. */
    fun normalizeRotationDegrees(rotationDegrees: Int): Int = ((rotationDegrees % 360) + 360) % 360

    private fun toEvenPositive(value: Int): Int {
        val clamped = value.coerceAtLeast(2)
        return if (clamped % 2 == 0) clamped else clamped - 1
    }
}
