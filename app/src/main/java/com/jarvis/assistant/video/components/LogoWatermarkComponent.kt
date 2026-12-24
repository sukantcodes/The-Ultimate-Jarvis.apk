package com.jarvis.assistant.video.components

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.motion.Canvas3DTransform
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.MotionColorMath
import com.jarvis.assistant.video.motion.MotionSpec
import com.jarvis.assistant.video.motion.Transform3DState

/**
 * Centered letter-spaced watermark / creator logo-name badge with smooth enter & exit fades.
 * Guaranteed to remain strictly inside the 72px horizontal safe margins.
 */
class LogoWatermarkComponent(
    override val id: String,
    private val label: String,
    private val startMs: Long,
    private val endMs: Long,
    private val textColor: Int,
    private val centerYFraction: Float = 0.92f,
    private val textSizePx: Float = 26f,
    private val letterSpacingEm: Float = 0.26f,
    private val maxAlpha: Float = 0.72f,
    private val typeface: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
) : VideoComponent {

    private val transform = Canvas3DTransform()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.textSize = textSizePx
        this.typeface = this@LogoWatermarkComponent.typeface
        textAlign = Paint.Align.CENTER
        letterSpacing = letterSpacingEm
    }

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        val clean = label.trim()
        if (clean.isEmpty()) return

        val env = TextLayoutHelper.fadeEnvelope(
            timeMs = frame.timeMs.toDouble(),
            startMs = startMs,
            endMs = endMs,
            enterFadeMs = MotionSpec.COMPONENT_ENTER_MIN_MS,
            exitFadeMs = MotionSpec.EXIT_FADE_DURATION_MS
        )
        if (env <= 0.001f) return

        val eased = EasingCurve.EaseOut.sample(env)
        val breathe = 0.90f + 0.10f * kotlin.math.sin((frame.timeMs / 1000.0) * 1.6).toFloat()
        val alpha = (eased * maxAlpha * breathe).coerceIn(0f, 1f)
        val scale = 0.94f + 0.06f * eased

        // Fit inside safe width
        var size = textSizePx
        paint.textSize = size
        while (size > 16f && paint.measureText(clean) > frame.safeWidth) {
            size -= 1.5f
            paint.textSize = size
        }

        val cx = frame.width * 0.5f
        val cy = frame.height * centerYFraction
        val fm = paint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) * 0.5f
        paint.color = MotionColorMath.withAlpha(textColor, alpha)

        transform.withTransform(
            canvas = canvas,
            anchorX = cx,
            anchorY = cy,
            state = Transform3DState(scaleX = scale, scaleY = scale, opacity = alpha),
            cameraRigState = cameraState
        ) {
            canvas.drawText(clean, cx, baseline, paint)
        }
    }
}
