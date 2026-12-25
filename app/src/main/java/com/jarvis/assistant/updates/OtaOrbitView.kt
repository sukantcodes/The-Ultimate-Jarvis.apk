package com.jarvis.assistant.updates

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * The update screen's progress core: a glowing ring with a comet at its head, two slowly turning tick rings,
 * a large percentage and the Download, Verify, Install steps. It only redraws while something is happening
 * and it is on screen. With system animations off it is drawn still.
 */
class OtaOrbitView(context: Context, private val accent: Int, private val second: Int, private val ink: Int, private val muted: Int) :
    View(context) {

    enum class Mode { WORKING, PROGRESS, DONE }

    private var mode = Mode.WORKING
    private var target = 0f
    private var shown = 0f
    private var step = 0
    private var label = ""
    private var lastFrame = 0L

    private val d = resources.displayMetrics.density
    private val track = stroke(10f).apply { color = ColorUtils.setAlphaComponent(muted, 40) }
    private val halo = stroke(24f)
    private val glow = stroke(16f)
    private val arc = stroke(10f)
    private val tick = stroke(1.5f)
    private val link = stroke(2f)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val big = textPaint(40f, ink, Typeface.create("sans-serif-light", Typeface.NORMAL))
    private val small = textPaint(11f, muted, Typeface.create("sans-serif-medium", Typeface.NORMAL)).apply { letterSpacing = 0.18f }
    private val stepText = textPaint(11f, muted, Typeface.create("sans-serif-medium", Typeface.NORMAL))
    private val ring = RectF()
    private val turn = Matrix()
    private var sweep: SweepGradient? = null
    private val steps = listOf(R.string.ota_step_download, R.string.ota_step_verify, R.string.ota_step_install)
        .map { context.getString(it) }

    private fun stroke(widthDp: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = widthDp * d
        strokeCap = Paint.Cap.ROUND
    }

    private fun textPaint(sp: Float, tint: Int, face: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp * resources.displayMetrics.scaledDensity
        color = tint
        textAlign = Paint.Align.CENTER
        typeface = face
    }

    /** [fraction] is only used in [Mode.PROGRESS]. [activeStep]: 0 download, 1 verify, 2 install. */
    fun show(mode: Mode, activeStep: Int, label: String, fraction: Float = 0f) {
        if (visibility != VISIBLE) {
            shown = 0f
            lastFrame = 0L
        }
        this.mode = mode
        this.step = activeStep
        this.label = label.uppercase()
        target = if (mode == Mode.DONE) 1f else fraction.coerceIn(0f, 1f)
        contentDescription = if (mode == Mode.PROGRESS) "$label ${(target * 100).toInt() / 10 * 10}%" else label
        visibility = VISIBLE
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize((260 * d).toInt(), heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val r = min(w / 2f, 100f * d) - 20f * d
        val cx = w / 2f
        val cy = 104f * d
        ring.set(cx - r, cy - r, cx + r, cy + r)
        sweep = SweepGradient(cx, cy, intArrayOf(second, accent, second), floatArrayOf(0f, 0.5f, 1f))
        arc.shader = sweep
        glow.shader = sweep
        halo.shader = sweep
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 16L else (now - lastFrame).coerceIn(0L, 64L)
        lastFrame = now
        val animate = ValueAnimator.areAnimatorsEnabled()
        // Download progress arrives in jumps; ease toward it so the ring glides.
        shown = if (animate) shown + (target - shown) * (1f - exp(-dt / 220f)) else target
        val time = if (animate) now % 3_600_000L else 0L

        val cx = ring.centerX()
        val cy = ring.centerY()
        val r = ring.width() / 2f

        drawTicks(canvas, cx, cy, r + 17f * d, 48, time * 0.012f, 4f * d, 70)
        drawTicks(canvas, cx, cy, r - 16f * d, 24, -time * 0.02f, 3f * d, 50)
        canvas.drawCircle(cx, cy, r, track)

        val start: Float
        val length: Float
        if (mode == Mode.WORKING) {
            start = -90f + time * 0.22f
            length = 80f + 50f * sin(time / 420f)
        } else {
            start = -90f
            length = 360f * shown
        }
        turn.setRotate(start - 20f + time * 0.04f, cx, cy)
        sweep?.setLocalMatrix(turn)
        val breath = 0.5f + 0.5f * sin(time / 520f)
        halo.alpha = (18 + 14 * breath).toInt()
        glow.alpha = (45 + 25 * breath).toInt()
        arc.alpha = 255
        if (length > 0.5f) {
            canvas.drawArc(ring, start, length, false, halo)
            canvas.drawArc(ring, start, length, false, glow)
            canvas.drawArc(ring, start, length, false, arc)
        }
        if (mode != Mode.DONE) {
            val head = Math.toRadians((start + length).toDouble())
            val hx = cx + r * cos(head).toFloat()
            val hy = cy + r * sin(head).toFloat()
            dot.color = ColorUtils.setAlphaComponent(accent, 70)
            canvas.drawCircle(hx, hy, (11f + 3f * breath) * d, dot)
            dot.color = ink
            canvas.drawCircle(hx, hy, 4f * d, dot)
        }

        // 100% is only shown once the file is really complete.
        val centre = when (mode) {
            Mode.DONE -> "✓"
            Mode.PROGRESS -> "${min(99, (shown * 100).toInt())}%"
            Mode.WORKING -> "•••".take(1 + ((time / 320) % 3).toInt())
        }
        canvas.drawText(centre, cx, cy + 8f * d, big)
        canvas.drawText(label, cx, cy + 30f * d, small)

        drawSteps(canvas, breath)
        if (animate && mode != Mode.DONE && isShown) postInvalidateOnAnimation()
        else if (animate && kotlin.math.abs(target - shown) > 0.002f && isShown) postInvalidateOnAnimation()
    }

    private fun drawTicks(canvas: Canvas, cx: Float, cy: Float, radius: Float, count: Int, offset: Float, length: Float, alpha: Int) {
        for (i in 0 until count) {
            val major = i % 6 == 0
            tick.color = ColorUtils.setAlphaComponent(if (major) accent else muted, if (major) alpha + 90 else alpha)
            val a = Math.toRadians((offset + i * 360f / count).toDouble())
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            canvas.drawLine(cx + c * radius, cy + s * radius, cx + c * (radius + length), cy + s * (radius + length), tick)
        }
    }

    private fun drawSteps(canvas: Canvas, breath: Float) {
        val y = 224f * d
        val gap = min(width / 3f, 110f * d)
        val first = width / 2f - gap
        for (i in steps.indices) {
            val x = first + i * gap
            val done = i < step || mode == Mode.DONE && i <= step
            val active = i == step && !done
            if (i < steps.lastIndex) {
                link.color = if (i < step) accent else ColorUtils.setAlphaComponent(muted, 60)
                canvas.drawLine(x + 12f * d, y, x + gap - 12f * d, y, link)
            }
            if (active) {
                dot.color = ColorUtils.setAlphaComponent(accent, (40 + 50 * breath).toInt())
                canvas.drawCircle(x, y, 10f * d, dot)
            }
            dot.color = if (done || active) accent else ColorUtils.setAlphaComponent(muted, 90)
            canvas.drawCircle(x, y, 5f * d, dot)
            stepText.color = if (done || active) ink else muted
            canvas.drawText(steps[i], x, y + 26f * d, stepText)
        }
    }
}
