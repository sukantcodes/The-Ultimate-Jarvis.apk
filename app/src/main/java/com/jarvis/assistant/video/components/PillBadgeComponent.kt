package com.jarvis.assistant.video.components

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSpec
import com.jarvis.assistant.video.motion.Canvas3DTransform
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.Motion3DMath
import com.jarvis.assistant.video.motion.MotionColorMath
import com.jarvis.assistant.video.motion.MotionSpec
import com.jarvis.assistant.video.motion.Transform3DState

/**
 * Rounded pill / badge component with Alight Motion 3D spring overshoot entrance (`400ms`),
 * smooth HSL state transition from active accent fill to dark previous pill with white text,
 * and safe-margin text wrapping (`72px` left/right).
 */
class PillBadgeComponent(
    override val id: String,
    private val text: String,
    private val startMs: Long,
    private val activeUntilMs: Long,
    private val endMs: Long,
    private val topY: Float,
    private val activeFillColor: Int,
    private val activeTextColor: Int,
    private val inactiveFillColor: Int,
    private val inactiveTextColor: Int,
    private val textSizePx: Float = 42f,
    private val horizontalPaddingPx: Float = 36f,
    private val verticalPaddingPx: Float = 22f,
    private val cornerRadiusPx: Float = 34f,
    private val enterDurationMs: Long = MotionSpec.COMPONENT_ENTER_DEFAULT_MS,
    private val colorTransitionMs: Long = 240L,
    private val centered: Boolean = true,
    private val typeface: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD),
    private val enable3DMotion: Boolean = true
) : VideoComponent {

    private val transform = Canvas3DTransform()

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = textSizePx
        this.typeface = this@PillBadgeComponent.typeface
        textAlign = Paint.Align.CENTER
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(24f, BlurMaskFilter.Blur.NORMAL)
    }

    private val rect = RectF()
    private val maxTextWidth = (VideoSpec.SAFE_CONTENT_WIDTH.toFloat() - horizontalPaddingPx * 2f).coerceAtLeast(120f)
    private val wrappedLines: List<String> = TextLayoutHelper.wrapPlainText(text, textPaint, maxTextWidth)
    private val lineHeight = textSizePx * 1.24f

    /** Exact rendered pill height in pixels, allowing downward stacking without overlap. */
    fun measureHeightPx(): Float {
        val lineCount = wrappedLines.size.coerceAtLeast(1)
        return (lineCount * lineHeight) + (verticalPaddingPx * 2f)
    }

    /** Exact rendered pill width in pixels (capped within 72px safe margins). */
    fun measureWidthPx(): Float {
        val maxLineW = wrappedLines.maxOfOrNull { textPaint.measureText(it) } ?: 0f
        return (maxLineW + horizontalPaddingPx * 2f)
            .coerceIn(140f, VideoSpec.SAFE_CONTENT_WIDTH.toFloat())
    }

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        if (wrappedLines.isEmpty()) return
        val t = frame.timeMs.toDouble()
        if (t < startMs.toDouble() || t > endMs.toDouble()) return

        val safeEnterMs = enterDurationMs.coerceIn(MotionSpec.COMPONENT_ENTER_MIN_MS, MotionSpec.COMPONENT_ENTER_MAX_MS)
        val enterFrac = ((t - startMs) / safeEnterMs.toDouble()).toFloat().coerceIn(0f, 1f)
        val springVal = EasingCurve.Spring.PillOvershoot.sample(enterFrac)
        val exitAlpha = if (t > (endMs - MotionSpec.EXIT_FADE_DURATION_MS)) {
            ((endMs - t) / MotionSpec.EXIT_FADE_DURATION_MS.toDouble()).toFloat().coerceIn(0f, 1f)
        } else 1f
        val enterAlpha = EasingCurve.EaseOut.sample((enterFrac * 1.7f).coerceIn(0f, 1f))
        val alpha = (enterAlpha * exitAlpha).coerceIn(0f, 1f)
        if (alpha <= 0.001f) return

        // Transition smoothly from active accent color -> dark inactive pill after activeUntilMs
        val deactivateFrac = if (t <= activeUntilMs.toDouble()) 0f
        else ((t - activeUntilMs) / colorTransitionMs.coerceAtLeast(1L).toDouble()).toFloat().coerceIn(0f, 1f)
        val easedDeactivate = EasingCurve.EaseInOut.sample(deactivateFrac)

        val currentFillBase = MotionColorMath.lerpHsl(activeFillColor, inactiveFillColor, easedDeactivate)
        val currentTextBase = MotionColorMath.lerpArgb(activeTextColor, inactiveTextColor, easedDeactivate)

        val pillW = measureWidthPx()
        val pillH = measureHeightPx()
        val left = if (centered) {
            frame.safeLeft + (frame.safeWidth - pillW) * 0.5f
        } else {
            frame.safeLeft
        }
        rect.set(left, topY, left + pillW, topY + pillH)

        val scale = 0.84f + 0.16f * springVal
        val riseY = 28f * (1f - springVal)
        val pitchDeg = if (enable3DMotion) 16f * (1f - springVal) else 0f
        val zOffset = if (enable3DMotion) 110f * (1f - springVal) else 0f
        val lightingGain = if (enable3DMotion) Motion3DMath.surfaceLightingGain(pitchDeg, 0f) else 1f
        val brightDelta = (lightingGain - 1f).coerceIn(-0.15f, 0.18f)

        val pillFill = MotionColorMath.withAlpha(
            MotionColorMath.transformColor(currentFillBase, brightnessBoost = brightDelta),
            alpha
        )
        val pillText = MotionColorMath.withAlpha(currentTextBase, alpha)
        val activeWeight = 1f - easedDeactivate

        val state = Transform3DState(
            y = riseY,
            z = zOffset,
            rotationXDeg = pitchDeg,
            scaleX = scale,
            scaleY = scale,
            opacity = alpha
        )

        transform.withTransform(
            canvas = canvas,
            anchorX = rect.centerX(),
            anchorY = rect.centerY(),
            state = state,
            cameraRigState = cameraState
        ) {
            if (activeWeight > 0.05f) {
                glowPaint.color = MotionColorMath.withAlpha(activeFillColor, alpha * activeWeight * 0.32f)
                canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, glowPaint)
            }

            fillPaint.color = pillFill
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, fillPaint)

            rimPaint.color = MotionColorMath.withAlpha(
                if (activeWeight > 0.4f) activeFillColor else inactiveTextColor,
                alpha * (0.14f + 0.22f * activeWeight)
            )
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, rimPaint)

            textPaint.color = pillText
            val fm = textPaint.fontMetrics
            val textBlockH = wrappedLines.size * lineHeight
            val firstBaseline = rect.centerY() - (textBlockH * 0.5f) - fm.ascent + (lineHeight - (fm.descent - fm.ascent)) * 0.5f
            for ((idx, line) in wrappedLines.withIndex()) {
                canvas.drawText(line, rect.centerX(), firstBaseline + idx * lineHeight, textPaint)
            }
        }
    }
}
