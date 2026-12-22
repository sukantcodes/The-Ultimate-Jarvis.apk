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
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Eased numeric roll-up counter component with Alight Motion 3D scale/tilt settle,
 * optional prefix/suffix, and optional descriptive subtitle inside safe margins.
 */
class NumberCounterComponent(
    override val id: String,
    private val fromValue: Double,
    private val toValue: Double,
    private val startMs: Long,
    private val countDurationMs: Long,
    private val endMs: Long,
    private val centerYFraction: Float = 0.45f,
    private val numberColor: Int,
    private val labelColor: Int,
    private val prefix: String = "",
    private val suffix: String = "",
    private val label: String = "",
    private val decimals: Int = 0,
    private val numberSizePx: Float = 128f,
    private val labelSizePx: Float = 36f,
    private val typeface: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
) : VideoComponent {

    private val transform = Canvas3DTransform()

    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.textSize = numberSizePx
        this.typeface = this@NumberCounterComponent.typeface
        textAlign = Paint.Align.CENTER
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.textSize = labelSizePx
        this.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }

    /** Formats [value] cleanly with prefix, suffix, and requested decimal precision (JVM testable). */
    fun formatValue(value: Double): String {
        val formatted = if (decimals <= 0) {
            NumberFormat.getIntegerInstance(Locale.US).format(value.roundToLong())
        } else {
            val nf = NumberFormat.getNumberInstance(Locale.US).apply {
                minimumFractionDigits = decimals
                maximumFractionDigits = decimals
            }
            nf.format(value)
        }
        return "$prefix$formatted$suffix"
    }

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        val t = frame.timeMs.toDouble()
        val env = TextLayoutHelper.fadeEnvelope(
            timeMs = t,
            startMs = startMs,
            endMs = endMs,
            enterFadeMs = MotionSpec.COMPONENT_ENTER_MIN_MS,
            exitFadeMs = MotionSpec.EXIT_FADE_DURATION_MS
        )
        if (env <= 0.001f) return

        val enterFrac = ((t - startMs) / MotionSpec.COMPONENT_ENTER_DEFAULT_MS.toDouble())
            .toFloat().coerceIn(0f, 1f)
        val springEnter = EasingCurve.Spring.Gentle.sample(enterFrac)

        val countFrac = ((t - startMs) / countDurationMs.coerceAtLeast(1L).toDouble())
            .toFloat().coerceIn(0f, 1f)
        val easedCount = EasingCurve.CubicBezier.AlightMotionSnappy.sample(countFrac)
        val currentVal = fromValue + (toValue - fromValue) * easedCount
        val text = formatValue(currentVal)

        var size = numberSizePx
        numberPaint.textSize = size
        while (size > 36f && numberPaint.measureText(text) > frame.safeWidth) {
            size -= 3f
            numberPaint.textSize = size
        }

        val cx = frame.width * 0.5f
        val cy = frame.height * centerYFraction
        val fm = numberPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) * 0.5f

        val state = Transform3DState(
            y = 20f * (1f - springEnter),
            z = 90f * (1f - springEnter),
            rotationXDeg = 12f * (1f - springEnter),
            scaleX = 0.88f + 0.12f * springEnter,
            scaleY = 0.88f + 0.12f * springEnter,
            opacity = env
        )

        numberPaint.color = MotionColorMath.withAlpha(numberColor, env)
        transform.withTransform(
            canvas = canvas,
            anchorX = cx,
            anchorY = cy,
            state = state,
            cameraRigState = cameraState
        ) {
            canvas.drawText(text, cx, baseline, numberPaint)
            if (label.isNotBlank()) {
                labelPaint.color = MotionColorMath.withAlpha(labelColor, env * 0.85f)
                val labelLines = TextLayoutHelper.wrapPlainText(label, labelPaint, frame.safeWidth)
                val lFm = labelPaint.fontMetrics
                val lStart = baseline + fm.descent + 32f - lFm.ascent
                for ((i, line) in labelLines.withIndex()) {
                    canvas.drawText(line, cx, lStart + i * (labelSizePx * 1.25f), labelPaint)
                }
            }
        }
    }
}
