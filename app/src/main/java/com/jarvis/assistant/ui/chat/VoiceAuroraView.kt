package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The typing box's listening animation: layered liquid-light ribbons over a soft bloom, with
 * sparks that lift off when you speak. It flows gently in silence, swells with [updateRms],
 * jumps on [kick] (new words recognised) and turns into a travelling shimmer while [setPolishing].
 * Colours come from the active theme only, and nothing is allocated per frame.
 */
class VoiceAuroraView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val meter = VoiceLevelMeter()

    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bloomPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private val ribbonShaders = arrayOfNulls<Shader>(LAYERS)
    private var lineShader: Shader? = null
    private var bloomShader: Shader? = null
    private var sparkColor = 0

    private val sparkX = FloatArray(SPARKS)
    private val sparkY = FloatArray(SPARKS)
    private val sparkSpeed = FloatArray(SPARKS)
    private val sparkLife = FloatArray(SPARKS)
    private var nextSpark = 0
    private var sparkDebt = 0f

    private var level = 0f
    private var velocity = 0f
    private var target = 0f
    private var flow = 0f
    private var sweep = 0f
    private var polishing = false
    private var running = false
    private var looping = false
    private var lastNs = 0L

    private val frame = object : Runnable {
        override fun run() {
            if (!running || !isAttachedToWindow || !isShown) {
                looping = false
                return
            }
            val now = System.nanoTime()
            val dt = if (lastNs == 0L) 0.016f else ((now - lastNs) / 1e9f).coerceIn(0.001f, 0.05f)
            lastNs = now
            step(dt)
            invalidate()
            postOnAnimation(this)
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun start() {
        running = true
        polishing = false
        meter.reset()
        level = 0f
        velocity = 0f
        target = 0f
        sparkLife.fill(0f)
        rebuildShaders()
        ensureLoop()
        invalidate()
    }

    fun stop() {
        running = false
        looping = false
        removeCallbacks(frame)
    }

    fun updateRms(rmsdB: Float) {
        if (polishing) return
        target = meter.level(rmsdB)
        if (!GlassMotion.animationsOn(this)) {
            level = target
            invalidate()
        }
    }

    /** A burst for newly recognised words, for phones whose recogniser reports little or no loudness. */
    fun kick() {
        if (!polishing) target = max(target, KICK_LEVEL)
    }

    fun setPolishing() {
        polishing = true
        target = 0.12f
        sweep = 0f
    }

    private fun ensureLoop() {
        if (looping || !running || !GlassMotion.animationsOn(this)) return
        looping = true
        lastNs = 0L
        removeCallbacks(frame)
        postOnAnimation(frame)
    }

    private fun step(dt: Float) {
        // Critically-lively spring: quick to rise with speech, a soft overshoot, then settle.
        velocity += ((target - level) * 220f - velocity * 22f) * dt
        level = (level + velocity * dt).coerceIn(0f, 1.15f)
        target *= 1f - min(1f, dt * 2.6f)
        flow += dt * (1.9f + 5.5f * level)
        if (polishing) sweep = (sweep + dt * 0.9f) % 1f

        sparkDebt += dt * level * level * 46f
        while (sparkDebt >= 1f) {
            sparkDebt -= 1f
            val i = nextSpark
            nextSpark = (nextSpark + 1) % SPARKS
            // Golden-ratio spread: even, never clumped, no random allocation.
            sparkX[i] = 0.12f + 0.76f * ((i * 0.618034f + flow * 0.13f) % 1f)
            sparkY[i] = 0f
            sparkSpeed[i] = (if (i % 2 == 0) -1f else 1f) * (0.45f + 0.5f * ((i * 0.381966f) % 1f))
            sparkLife[i] = 1f
        }
        for (i in 0 until SPARKS) {
            if (sparkLife[i] <= 0f) continue
            sparkLife[i] -= dt * 1.5f
            sparkY[i] += sparkSpeed[i] * dt
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders()
    }

    private fun rebuildShaders() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val accent = ChatThemeColors.accent(context)
        val secondary = ChatThemeColors.secondary(context)
        val ink = ChatThemeColors.textPrimary(context)
        val mid = ColorUtils.blendARGB(accent, secondary, 0.5f)
        val pairs = arrayOf(accent to secondary, secondary to accent, mid to accent, accent to mid)
        for (i in 0 until LAYERS) {
            val (a, b) = pairs[i]
            ribbonShaders[i] = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(a, 0),
                    ColorUtils.setAlphaComponent(a, 150 - i * 18),
                    ColorUtils.setAlphaComponent(b, 165 - i * 18),
                    ColorUtils.setAlphaComponent(b, 0)
                ),
                floatArrayOf(0f, 0.3f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val bright = ColorUtils.blendARGB(accent, ink, 0.55f)
        lineShader = LinearGradient(
            0f, 0f, w, 0f,
            intArrayOf(Color.TRANSPARENT, bright, Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        bloomShader = RadialGradient(
            w / 2f, h / 2f, h,
            intArrayOf(ColorUtils.setAlphaComponent(mid, 120), ColorUtils.setAlphaComponent(secondary, 36), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        sparkColor = bright
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cy = h / 2f
        val energy = level.coerceIn(0f, 1f)

        bloomPaint.shader = bloomShader
        bloomPaint.alpha = (90 + 165 * energy).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.scale(w / (h * 2f) * (0.7f + 0.3f * energy), 1f, w / 2f, cy)
        canvas.drawCircle(w / 2f, cy, h, bloomPaint)
        canvas.restore()

        val idle = 0.10f + 0.035f * sin(flow * 0.9f)
        val swell = (idle + 0.86f * level).coerceAtMost(1f)
        for (layer in LAYERS - 1 downTo 0) {
            val freq = 1.35f + layer * 0.55f
            val speed = flow * (1f + layer * 0.23f) * (if (layer % 2 == 0) 1f else -1f)
            val amp = cy * 0.94f * swell * (1f - layer * 0.14f)
            path.rewind()
            path.moveTo(0f, cy)
            for (s in 1..SEGMENTS) {
                val t = s / SEGMENTS.toFloat()
                val wave = 0.62f + 0.38f * sin(t * freq * TAU + speed + layer * 1.7f)
                path.lineTo(t * w, cy - amp * envelope(t) * wave)
            }
            for (s in SEGMENTS - 1 downTo 0) {
                val t = s / SEGMENTS.toFloat()
                val wave = 0.62f + 0.38f * sin(t * (freq + 0.4f) * TAU - speed * 0.8f + layer * 2.9f)
                path.lineTo(t * w, cy + amp * envelope(t) * wave)
            }
            path.close()
            ribbonPaint.shader = ribbonShaders[layer]
            canvas.drawPath(path, ribbonPaint)
        }

        // Bright filament through the middle.
        path.rewind()
        path.moveTo(0f, cy)
        for (s in 1..SEGMENTS) {
            val t = s / SEGMENTS.toFloat()
            path.lineTo(t * w, cy + cy * 0.42f * level * envelope(t) * sin(t * 3.2f * TAU - flow * 1.6f))
        }
        linePaint.shader = lineShader
        linePaint.strokeWidth = (1.4f + 1.8f * energy) * density
        canvas.drawPath(path, linePaint)

        if (polishing) {
            sparkPaint.color = sparkColor
            val x = w * (0.08f + 0.84f * sweep)
            for (k in 0..6) {
                sparkPaint.alpha = 230 - k * 32
                canvas.drawCircle(x - k * 7f * density, cy, (3.6f - k * 0.4f) * density, sparkPaint)
            }
        }

        sparkPaint.color = sparkColor
        for (i in 0 until SPARKS) {
            val life = sparkLife[i]
            if (life <= 0f) continue
            sparkPaint.alpha = (220 * life).toInt().coerceIn(0, 255)
            canvas.drawCircle(sparkX[i] * w, cy + sparkY[i] * h, (0.8f + 1.8f * life) * density, sparkPaint)
        }
    }

    /** 0 at both ends, 1 in the middle, so the ribbons melt into the box edges. */
    private fun envelope(t: Float): Float {
        val x = 4f * t * (1f - t)
        return x * x
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureLoop()
    }

    override fun onDetachedFromWindow() {
        looping = false
        removeCallbacks(frame)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) {
            ensureLoop()
        } else {
            looping = false
            removeCallbacks(frame)
        }
    }

    private companion object {
        const val LAYERS = 4
        const val SEGMENTS = 64
        const val SPARKS = 36
        const val KICK_LEVEL = 0.6f
        const val TAU = 6.2831855f
    }
}
