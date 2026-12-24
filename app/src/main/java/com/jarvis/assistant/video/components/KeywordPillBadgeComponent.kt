package com.jarvis.assistant.video.components

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.motion.Canvas3DTransform
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.MotionColorMath
import com.jarvis.assistant.video.motion.MotionSpec
import com.jarvis.assistant.video.motion.Transform3DState
import java.util.Locale

/**
 * Sleek top-bar key-word pill badge paired with an optional phrase counter (`01 / 06`),
 * strictly synchronized to the active phrase on the master voice clock.
 *
 * Guarantees every rendered video includes a refined pill/badge without cluttering typography.
 */
class KeywordPillBadgeComponent(
    override val id: String,
    private val label: String,
    private val counterText: String? = null,
    private val startMs: Long,
    private val endMs: Long,
    private val accentColor: Int,
    private val surfaceColor: Int,
    private val textColor: Int,
    private val centerYFraction: Float = 0.088f,
    private val centered: Boolean = false,
    private val isLightTheme: Boolean = false,
    private val typeface: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD),
    private val counterTypeface: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
) : VideoComponent {

    private val transform = Canvas3DTransform()
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 24f
        this.typeface = this@KeywordPillBadgeComponent.typeface
        letterSpacing = 0.14f
        textAlign = Paint.Align.LEFT
    }
    private val counterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 22f
        this.typeface = this@KeywordPillBadgeComponent.counterTypeface
        letterSpacing = 0.08f
        textAlign = Paint.Align.RIGHT
    }
    private val pillRect = RectF()

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        val clean = label.trim().uppercase(Locale.ROOT).take(18)
        if (clean.isEmpty()) return
        val t = frame.timeMs.toDouble()
        if (t < startMs.toDouble() || t > endMs.toDouble()) return

        val enterFrac = ((t - startMs) / MotionSpec.COMPONENT_ENTER_MIN_MS.toDouble()).toFloat().coerceIn(0f, 1f)
        val spring = EasingCurve.Spring.Gentle.sample(enterFrac)
        val enterAlpha = EasingCurve.EaseOut.sample((enterFrac * 1.6f).coerceIn(0f, 1f))
        val exitAlpha = if (t > endMs - MotionSpec.EXIT_FADE_DURATION_MS) {
            ((endMs - t) / MotionSpec.EXIT_FADE_DURATION_MS.toDouble()).toFloat().coerceIn(0f, 1f)
        } else 1f
        val alpha = (enterAlpha * exitAlpha).coerceIn(0f, 1f)
        if (alpha <= 0.001f) return

        val dotRadius = 6f
        val padH = 24f
        val pillH = 52f
        val textW = labelPaint.measureText(clean)
        val pillW = (padH + dotRadius * 2f + 14f + textW + padH).coerceAtMost(frame.safeWidth * 0.72f)
        val cy = frame.height * centerYFraction
        val left = if (centered) frame.safeLeft + (frame.safeWidth - pillW) * 0.5f else frame.safeLeft
        pillRect.set(left, cy - pillH * 0.5f, left + pillW, cy + pillH * 0.5f)

        val riseY = 14f * (1f - spring)
        val scale = 0.92f + 0.08f * spring

        transform.withTransform(
            canvas = canvas,
            anchorX = pillRect.centerX(),
            anchorY = pillRect.centerY(),
            state = Transform3DState(y = riseY, scaleX = scale, scaleY = scale, opacity = alpha),
            cameraRigState = cameraState
        ) {
            pillPaint.color = MotionColorMath.withAlpha(surfaceColor, alpha * (if (isLightTheme) 0.78f else 0.72f))
            canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, pillPaint)

            borderPaint.color = MotionColorMath.withAlpha(accentColor, alpha * 0.42f)
            canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, borderPaint)

            val pulse = 0.70f + 0.30f * kotlin.math.sin((frame.timeMs / 1000.0) * 4.0).toFloat()
            dotPaint.color = MotionColorMath.withAlpha(accentColor, alpha * pulse)
            canvas.drawCircle(pillRect.left + padH + dotRadius, pillRect.centerY(), dotRadius, dotPaint)

            val fm = labelPaint.fontMetrics
            val baseline = pillRect.centerY() - (fm.ascent + fm.descent) * 0.5f
            labelPaint.color = MotionColorMath.withAlpha(textColor, alpha * 0.95f)
            canvas.drawText(clean, pillRect.left + padH + dotRadius * 2f + 14f, baseline, labelPaint)
        }

        if (!counterText.isNullOrBlank() && !centered) {
            val cFm = counterPaint.fontMetrics
            val cBaseline = cy - (cFm.ascent + cFm.descent) * 0.5f
            counterPaint.color = MotionColorMath.withAlpha(textColor, alpha * 0.58f)
            canvas.drawText(counterText, frame.safeRight, cBaseline, counterPaint)
        }
    }

    companion object {
        private val STOPWORDS = setOf(
            "a", "an", "the", "is", "are", "was", "were", "be", "to", "of", "in", "on", "at",
            "for", "and", "or", "but", "it", "this", "that", "your", "you", "we", "i", "my",
            "ka", "ki", "ke", "ko", "hai", "hain", "aur", "me", "mein", "se", "par", "ye", "yeh",
            "wo", "woh", "toh", "bhi", "hi", "na", "ne", "ek", "ho", "tha", "thi", "the"
        )

        /** Selects a punchy, verbatim keyword from [words] for the active phrase badge. */
        fun pickKeyword(words: List<TimedWord>): String {
            if (words.isEmpty()) return ""
            val accented = words.firstOrNull { it.isAccent }?.text
            val raw = accented ?: words.maxByOrNull { w ->
                val clean = w.text.trim { !it.isLetterOrDigit() }.lowercase(Locale.ROOT)
                val penalty = if (clean in STOPWORDS) -100 else 0
                clean.length + penalty
            }?.text ?: words.first().text
            return raw.trim { !it.isLetterOrDigit() }.ifBlank { raw.trim() }
        }
    }
}
