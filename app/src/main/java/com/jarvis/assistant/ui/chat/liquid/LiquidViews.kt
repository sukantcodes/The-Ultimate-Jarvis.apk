package com.jarvis.assistant.ui.chat.liquid

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.GlassMotion
import com.jarvis.assistant.ui.glass.GlassMode
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * A glass sphere with liquid colour turning inside it. It breathes softly, turns slowly when idle and faster while
 * [busy] (JARVIS is thinking or writing). Used as JARVIS' avatar on every answer and as the welcome-screen orb.
 */
class LiquidOrbView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    /** True while JARVIS is working on something: smoothly ramps up internal swirl speed, glow, and orbital energy. */
    var busy: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) busyMix = busyMix.coerceAtLeast(0.08f)
            invalidate()
        }

    /** An optional letter in the middle of the orb (the welcome orb shows "J"). */
    var glyph: String? = null
        set(value) { field = value; invalidate() }

    private var tones = LiquidPalette.resolve(context)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val swirl = Paint(Paint.ANTI_ALIAS_FLAG)
    private val under = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gloss = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val busyRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        textAlign = Paint.Align.CENTER
    }
    private val swirlMatrix = Matrix()
    private val glossRect = RectF()
    private var swirlShader: SweepGradient? = null

    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var haloRadius = 0f

    private var running = false
    private var angle = 0f
    private var phase = 0f
    private var busyMix = 0f
    private var idleDivider = 0
    private var last = 0L
    private var reduced = false

    private val frame = object : Runnable {
        override fun run() {
            if (!running) return
            if (!isAttachedToWindow || !isShown) {
                stop()
                return
            }
            val now = SystemClock.uptimeMillis()
            val dt = ((now - last) / 1000f).coerceIn(0f, 0.05f)
            last = now
            // Smooth exponential damping when toggling busy so spin & breath glide instead of jumping.
            val targetBusy = if (busy) 1f else 0f
            busyMix += (targetBusy - busyMix) * min(1f, dt * 6.5f)
            if (com.jarvis.assistant.ui.glass.AuroraClock.paused || com.jarvis.assistant.ui.glass.AuroraClock.quiet) {
                postOnAnimation(this)
                return
            }
            val compactIdle = radius in 1f..(28f * resources.displayMetrics.density) && busyMix < 0.04f
            if (compactIdle) {
                idleDivider = (idleDivider + 1) % 3
                if (idleDivider != 0) {
                    postOnAnimation(this)
                    return
                }
            }
            val speed = 26f + 138f * busyMix
            val rate = 1.5f + 2.9f * busyMix
            angle = (angle + dt * speed) % 360f
            phase += dt * rate
            invalidate()
            postOnAnimation(this)
        }
    }

    /** Re-resolves the active theme palette and rebuilds the orb shaders. */
    fun refreshTheme() {
        val next = LiquidPalette.resolve(context)
        if (next != tones) {
            tones = next
            if (width > 0 && height > 0) {
                rebuildShaders(width, height)
                invalidate()
            }
        }
    }

    private fun start() {
        reduced = !GlassMotion.animationsOn(this)
        if (running || reduced || !isAttachedToWindow || !isShown) return
        running = true
        last = SystemClock.uptimeMillis()
        postOnAnimation(frame)
    }

    private fun stop() {
        running = false
        removeCallbacks(frame)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshTheme()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) start() else stop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        rebuildShaders(w, h)
    }

    private fun rebuildShaders(w: Int, h: Int) {
        val t = tones
        cx = w / 2f
        cy = h / 2f
        haloRadius = min(w, h) / 2f
        radius = haloRadius * 0.74f
        val density = resources.displayMetrics.density

        fun a(color: Int, alpha: Float) = ColorUtils.setAlphaComponent(color, (255 * alpha.coerceIn(0f, 1f)).toInt())
        val deep = ColorUtils.blendARGB(t.secondary, t.specular, 0.18f)

        halo.shader = RadialGradient(cx, cy, haloRadius, a(t.accent, 0.50f), a(t.accent, 0f), Shader.TileMode.CLAMP)
        body.shader = RadialGradient(
            cx - radius * 0.28f, cy - radius * 0.34f, radius * 1.35f,
            intArrayOf(ColorUtils.blendARGB(t.accent, t.specular, 0.35f), t.accent, deep),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        swirlShader = SweepGradient(
            cx, cy,
            intArrayOf(a(t.secondary, 0f), a(t.secondary, 0.70f), a(t.specular, 0.46f), a(t.accent, 0.60f), a(t.secondary, 0f)),
            floatArrayOf(0f, 0.30f, 0.52f, 0.76f, 1f)
        )
        swirl.shader = swirlShader
        under.shader = RadialGradient(cx, cy + radius * 0.92f, radius * 0.95f, a(t.secondary, 0.55f), a(t.secondary, 0f), Shader.TileMode.CLAMP)
        glossRect.set(cx - radius * 0.60f, cy - radius * 0.90f, cx + radius * 0.38f, cy - radius * 0.28f)
        gloss.shader = LinearGradient(0f, glossRect.top, 0f, glossRect.bottom, a(t.specular, 0.78f), a(t.specular, 0f), Shader.TileMode.CLAMP)
        rim.strokeWidth = (1.1f * density).coerceAtLeast(1f)
        rim.shader = SweepGradient(
            cx, cy,
            intArrayOf(a(t.specular, 0.90f), a(t.specular, 0.12f), a(t.specular, 0.55f), a(t.specular, 0.12f), a(t.specular, 0.90f)),
            floatArrayOf(0f, 0.28f, 0.55f, 0.80f, 1f)
        )
        busyRing.strokeWidth = (1.4f * density).coerceAtLeast(1f)
        busyRing.color = t.accent
        val orbMid = ColorUtils.blendARGB(t.accent, deep, 0.35f)
        text.color = ColorUtils.setAlphaComponent(ChatThemeColors.onColor(orbMid), 236)
        text.textSize = radius * 0.95f
    }

    override fun onDraw(canvas: Canvas) {
        if (radius <= 0f) return
        val amp = 0.018f + 0.038f * busyMix
        val breathe = 1f + amp * sin(phase)

        halo.alpha = (255 * ((0.55f + 0.15f * busyMix) + 0.30f * sin(phase * 0.8f)).coerceIn(0f, 1f)).toInt()
        canvas.drawCircle(cx, cy, haloRadius, halo)

        if (busyMix > 0.04f) {
            val sonarP = ((phase * 0.32f) % 1f + 1f) % 1f
            val sonarR = radius * (1.02f + 0.34f * sonarP)
            if (sonarR <= haloRadius) {
                busyRing.alpha = (140f * busyMix * (1f - sonarP)).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, sonarR, busyRing)
            }
        }

        canvas.save()
        canvas.scale(breathe, breathe, cx, cy)
        canvas.drawCircle(cx, cy, radius, body)
        swirlShader?.let {
            swirlMatrix.setRotate(angle, cx, cy)
            it.setLocalMatrix(swirlMatrix)
            canvas.drawCircle(cx, cy, radius * 0.96f, swirl)
        }
        canvas.drawCircle(cx, cy, radius, under)
        canvas.save()
        canvas.rotate(-26f, cx, cy)
        canvas.drawOval(glossRect, gloss)
        canvas.restore()
        canvas.drawCircle(cx, cy, radius - rim.strokeWidth / 2f, rim)
        glyph?.let {
            val y = cy - (text.ascent() + text.descent()) / 2f
            canvas.drawText(it, cx, y, text)
        }
        canvas.restore()
    }
}

/** A suggestion chip: a liquid-glass capsule that presses in under a finger and springs back. */
class LiquidChipTextView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : TextView(context, attrs) {
    init {
        LiquidPane.ensure(this, LiquidPane.Kind.PILL, 18f)
        LiquidMotion.pressFeel(this)
    }

    fun refreshTheme() {
        LiquidPane.ensure(this, LiquidPane.Kind.PILL, 18f)
        setTextColor(ChatThemeColors.textPrimary(context))
    }
}

/** The welcome column. Every time it becomes visible its children rise in one after another. */
class LiquidWelcomeLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    private fun playEntrance() {
        post {
            if (!isAttachedToWindow || visibility != VISIBLE) return@post
            val kids = ArrayList<View>(childCount)
            for (i in 0 until childCount) kids += getChildAt(i)
            LiquidMotion.staggerIn(kids)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        playEntrance()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this && visibility == VISIBLE && isAttachedToWindow) playEntrance()
    }
}

/**
 * Slow drifting light behind the conversation: three large soft blobs of the theme colours that wander on their own
 * paths, so the glass above has something living to catch. Yields automatically during scroll and transition windows.
 */
class LiquidAuroraView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private class Blob(val fx: Float, val fy: Float, val px: Float, val py: Float, val cx: Float, val cy: Float, val strength: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    }

    private var tones = LiquidPalette.resolve(context)
    private val blobs = arrayOf(
        Blob(0.050f, 0.037f, 0.0f, 1.3f, 0.22f, 0.20f, 1.00f),
        Blob(0.041f, 0.056f, 2.1f, 0.4f, 0.80f, 0.28f, 0.85f),
        Blob(0.063f, 0.044f, 4.0f, 2.6f, 0.50f, 0.52f, 0.70f)
    )
    private var radius = 0f
    private var time = 0f
    private var last = 0L
    private var running = false
    private var skip = false
    private var still = false

    private val frame = object : Runnable {
        override fun run() {
            if (!running) return
            if (!isAttachedToWindow || !isShown) {
                stop()
                return
            }
            val now = SystemClock.uptimeMillis()
            val dt = ((now - last) / 1000f).coerceIn(0f, 0.1f)
            last = now
            if (!com.jarvis.assistant.ui.glass.AuroraClock.paused && !com.jarvis.assistant.ui.glass.AuroraClock.quiet) {
                time += dt
                skip = !skip
                if (!skip) invalidate()
            }
            postOnAnimation(this)
        }
    }

    init {
        if (GlassMode.plain()) visibility = GONE
    }

    fun refreshTheme() {
        if (GlassMode.plain()) {
            stop()
            visibility = GONE
            return
        }
        if (visibility != VISIBLE) visibility = VISIBLE
        val next = LiquidPalette.resolve(context)
        if (next != tones) {
            tones = next
            if (width > 0 && height > 0) {
                rebuildBlobs(width, height)
                invalidate()
            }
        }
    }

    private fun start() {
        still = !GlassMotion.animationsOn(this)
        if (running || still || !isAttachedToWindow || !isShown) return
        running = true
        last = SystemClock.uptimeMillis()
        postOnAnimation(frame)
    }

    private fun stop() {
        running = false
        removeCallbacks(frame)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        still = !GlassMotion.animationsOn(this)
        refreshTheme()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) start() else stop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        rebuildBlobs(w, h)
    }

    private fun rebuildBlobs(w: Int, h: Int) {
        radius = max(w, h) * 0.46f
        val t = tones
        val base = (if (t.light) 0.20f else 0.26f) * (0.35f + 0.65f * t.strength)
        val colors = intArrayOf(t.accent, t.secondary, ColorUtils.blendARGB(t.accent, t.secondary, 0.5f))
        blobs.forEachIndexed { i, b ->
            val c = ColorUtils.setAlphaComponent(colors[i], (255 * base * b.strength).toInt().coerceIn(0, 255))
            b.paint.shader = RadialGradient(0f, 0f, radius, c, ColorUtils.setAlphaComponent(c, 0), Shader.TileMode.CLAMP)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (radius <= 0f) return
        val w = width.toFloat()
        val h = height.toFloat()
        for (b in blobs) {
            // Wander around a home position; the vertical range keeps every blob in the upper 70% of the screen.
            val x = w * (b.cx + 0.26f * sin(time * b.fx * 6.2832f + b.px))
            val y = h * (b.cy + 0.15f * sin(time * b.fy * 6.2832f + b.py))
            canvas.save()
            canvas.translate(x, y)
            canvas.drawCircle(0f, 0f, radius, b.paint)
            canvas.restore()
        }
    }
}
