package com.jarvis.assistant.video.components

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.motion.MotionColorMath
import com.jarvis.assistant.video.motion.MotionSpec
import com.jarvis.assistant.video.motion.Transform3DState

/**
 * Clean 6px progress bar component (used at top of Pill Stack and customizable elsewhere),
 * with subtle leading glow and smooth enter/exit fade.
 */
class ProgressBarComponent(
    override val id: String,
    @Volatile var accentColor: Int,
    private val trackColor: Int,
    private val topY: Float = 0f,
    private val heightPx: Float = 6f,
    private val startMs: Long = 0L,
    private val endMs: Long,
    private val fullWidthBleed: Boolean = true
) : VideoComponent {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(12f, BlurMaskFilter.Blur.NORMAL)
    }

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        if (endMs <= startMs) return
        val t = frame.timeMs.toDouble()
        val env = TextLayoutHelper.fadeEnvelope(
            timeMs = t,
            startMs = startMs,
            endMs = endMs,
            enterFadeMs = MotionSpec.COMPONENT_ENTER_MIN_MS,
            exitFadeMs = MotionSpec.EXIT_FADE_DURATION_MS
        )
        if (env <= 0.001f) return

        val progress = ((t - startMs) / (endMs - startMs).toDouble()).toFloat().coerceIn(0f, 1f)
        val left = if (fullWidthBleed) 0f else frame.safeLeft
        val right = if (fullWidthBleed) frame.width.toFloat() else frame.safeRight
        val totalW = (right - left).coerceAtLeast(1f)
        val fillRight = left + (totalW * progress)

        trackPaint.color = MotionColorMath.withAlpha(trackColor, env * 0.25f)
        canvas.drawRect(left, topY, right, topY + heightPx, trackPaint)

        if (fillRight > left + 0.5f) {
            glowPaint.color = MotionColorMath.withAlpha(accentColor, env * 0.55f)
            canvas.drawRect(left, topY, fillRight, topY + heightPx, glowPaint)

            fillPaint.color = MotionColorMath.withAlpha(accentColor, env)
            canvas.drawRect(left, topY, fillRight, topY + heightPx, fillPaint)

            // Crisp luminous leading pip dot
            val pipR = (heightPx * 0.95f).coerceAtLeast(4f)
            val pipX = fillRight.coerceIn(left + pipR, right - pipR)
            val pipY = topY + heightPx * 0.5f
            glowPaint.color = MotionColorMath.withAlpha(accentColor, env * 0.80f)
            canvas.drawCircle(pipX, pipY, pipR * 1.4f, glowPaint)
            fillPaint.color = MotionColorMath.withAlpha(MotionColorMath.transformColor(accentColor, brightnessBoost = 0.35f), env)
            canvas.drawCircle(pipX, pipY, pipR * 0.72f, fillPaint)
        }
    }
}
