package com.jarvis.assistant.ui.onboarding.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import com.jarvis.assistant.ui.onboarding.Palette
import com.jarvis.assistant.ui.onboarding.dp
import com.jarvis.assistant.ui.onboarding.withAlpha
import kotlin.math.cos
import kotlin.math.sin

/**
 * Interactive 3D Gyroscopic JARVIS Reactor Core:
 * outer precision degree protractor reticle, counter-rotating tilted orbital energy rings,
 * orbiting plasma comets, pulsing geometric crystal core, drag-to-tilt gyroscope, and tap shockwave burst.
 */
class OrbView(context: Context) : LoopingView(context, 9_000L) {

    enum class Mode { IDLE, LISTENING, SPEAKING }

    var mode: Mode = Mode.IDLE
        set(value) {
            field = value
            invalidate()
        }

    var onPulseTap: (() -> Unit)? = null

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val prismPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val oval = RectF()
    private val hexPath = Path()

    private var radius = 0f
    private var gyroTiltX = 0f
    private var gyroTiltY = 0f
    private var shockStartMs = 0L

    private class Ring(val rx: Float, val ry: Float, val tilt: Float, val turns: Int, val color: Int)

    private val rings = listOf(
        Ring(1.12f, 0.44f, -24f, 1, Palette.CYAN),
        Ring(1.06f, 0.42f, 34f, -1, Palette.VIOLET),
        Ring(0.95f, 0.36f, 84f, 2, Palette.BLUE)
    )

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        radius = minOf(w, h) * 0.27f
        rebuildShaders()
    }

    private fun rebuildShaders() {
        val r = radius
        if (r <= 0f) return
        val accent = when (mode) {
            Mode.SPEAKING -> Palette.VIOLET
            Mode.LISTENING -> Palette.MINT
            Mode.IDLE -> Palette.CYAN
        }
        glowPaint.shader = RadialGradient(
            0f, 0f, r * 2.25f,
            intArrayOf(withAlpha(accent, 118), withAlpha(Palette.BLUE, 44), Color.TRANSPARENT),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        corePaint.shader = RadialGradient(
            -r * 0.18f, -r * 0.18f, r,
            intArrayOf(Color.WHITE, accent, Palette.BLUE),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val cx = width / 2f
        val cy = height / 2f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                gyroTiltX = ((event.x - cx) / (width * 0.5f).coerceAtLeast(1f)).coerceIn(-1f, 1f) * 18f
                gyroTiltY = ((event.y - cy) / (height * 0.5f).coerceAtLeast(1f)).coerceIn(-1f, 1f) * 14f
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                gyroTiltX = ((event.x - cx) / (width * 0.5f).coerceAtLeast(1f)).coerceIn(-1f, 1f) * 24f
                gyroTiltY = ((event.y - cy) / (height * 0.5f).coerceAtLeast(1f)).coerceIn(-1f, 1f) * 18f
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                shockStartMs = SystemClock.uptimeMillis()
                gyroTiltX = 0f
                gyroTiltY = 0f
                performClick()
                onPulseTap?.invoke()
                rebuildShaders()
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                gyroTiltX = 0f
                gyroTiltY = 0f
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDraw(canvas: Canvas) {
        if (radius <= 0f) return
        val t = phase * TWO_PI
        val energy = when (mode) {
            Mode.IDLE -> 0.35f
            Mode.LISTENING -> 0.72f
            Mode.SPEAKING -> 1f
        }
        val breath = 1f + 0.03f * sin(t * 3f) + 0.055f * energy * sin(t * 7f)

        canvas.save()
        canvas.translate(width / 2f + gyroTiltX * 0.45f, height / 2f + gyroTiltY * 0.45f)

        // Outer ambient radial field
        canvas.drawCircle(0f, 0f, radius * 2.15f * breath, glowPaint)

        // Outer precision Stark degree protractor ticks
        val reticleR = radius * 1.48f
        canvas.save()
        canvas.rotate(phase * 36f + gyroTiltX * 0.5f)
        for (i in 0 until 36) {
            val major = i % 3 == 0
            val a = Math.toRadians((i * 10f).toDouble())
            val inner = reticleR - dp(if (major) 7 else 3).toFloat()
            tickPaint.strokeWidth = dp(if (major) 2 else 1).toFloat()
            tickPaint.color = withAlpha(if (major) Palette.CYAN else Palette.TEXT, if (major) 150 else 56)
            canvas.drawLine(
                (inner * cos(a)).toFloat(),
                (inner * sin(a)).toFloat(),
                (reticleR * cos(a)).toFloat(),
                (reticleR * sin(a)).toFloat(),
                tickPaint
            )
        }
        canvas.restore()

        // Core nucleus + rotating hexagonal lattice
        canvas.drawCircle(0f, 0f, radius * 0.52f * breath, corePaint)
        drawHexLattice(canvas, radius * 0.36f * breath, t)

        // Tilted 3D gyroscopic orbital rings + plasma comets
        for (ring in rings) {
            canvas.save()
            canvas.rotate(ring.tilt + gyroTiltY * 1.1f)
            oval.set(-radius * ring.rx, -radius * ring.ry, radius * ring.rx, radius * ring.ry)
            ringPaint.strokeWidth = dp(2).toFloat()
            ringPaint.color = withAlpha(ring.color, 138)
            canvas.drawOval(oval, ringPaint)

            val angle = t * ring.turns
            val sx = radius * ring.rx * cos(angle)
            val sy = radius * ring.ry * sin(angle)
            sparkPaint.color = withAlpha(ring.color, 90)
            canvas.drawCircle(sx, sy, dp(7).toFloat(), sparkPaint)
            sparkPaint.color = Palette.TEXT
            canvas.drawCircle(sx, sy, dp(3).toFloat(), sparkPaint)
            canvas.restore()
        }

        // Interactive tap shockwave ring
        if (shockStartMs > 0L) {
            val age = (SystemClock.uptimeMillis() - shockStartMs) / 620f
            if (age < 1f) {
                val sr = radius * (0.65f + 1.45f * age)
                shockPaint.strokeWidth = dp(2).toFloat() * (1.2f - age * 0.8f)
                shockPaint.color = withAlpha(Palette.MINT, ((1f - age) * 230f).toInt().coerceIn(0, 255))
                canvas.drawCircle(0f, 0f, sr, shockPaint)
                postInvalidateOnAnimation()
            } else {
                shockStartMs = 0L
            }
        }

        canvas.restore()
    }

    private fun drawHexLattice(canvas: Canvas, r: Float, angleRad: Float) {
        hexPath.reset()
        for (i in 0 until 6) {
            val a = angleRad + i * (TWO_PI / 6f)
            val hx = r * cos(a)
            val hy = r * sin(a)
            if (i == 0) hexPath.moveTo(hx, hy) else hexPath.lineTo(hx, hy)
        }
        hexPath.close()
        prismPaint.strokeWidth = dp(1).toFloat()
        prismPaint.color = withAlpha(Color.WHITE, 145)
        canvas.drawPath(hexPath, prismPaint)
    }
}
