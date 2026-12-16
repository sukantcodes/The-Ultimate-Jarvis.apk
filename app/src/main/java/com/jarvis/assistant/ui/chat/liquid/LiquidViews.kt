package com.jarvis.assistant.ui.chat.liquid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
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
import com.jarvis.assistant.ui.chat.CarbonMotionMath
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.GlassMotion
import com.jarvis.assistant.ui.glass.GlassMode
import com.jarvis.assistant.util.VenomMode
import kotlin.math.PI
import kotlin.math.cos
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
    private val starPath = Path()
    private val cometRect = RectF()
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

    private fun buildGeminiStar(outerR: Float, innerR: Float, rotDeg: Float) {
        starPath.reset()
        val steps = 32
        val rotRad = Math.toRadians(rotDeg.toDouble()).toFloat()
        for (i in 0 until steps) {
            val a0 = (i.toFloat() / steps) * (2f * PI.toFloat())
            val r = CarbonMotionMath.starContourRadius(a0, outerR, innerR)
            val a = a0 + rotRad
            val px = cx + cos(a) * r
            val py = cy + sin(a) * r
            if (i == 0) starPath.moveTo(px, py) else starPath.lineTo(px, py)
        }
        starPath.close()
    }

    override fun onDraw(canvas: Canvas) {
        if (radius <= 0f) return
        val amp = 0.022f + 0.045f * busyMix
        val breathe = 1f + amp * sin(phase)

        if (glyph == null) {
            halo.alpha = (255 * ((0.44f + 0.36f * busyMix) + 0.18f * sin(phase * 0.8f)).coerceIn(0f, 1f)).toInt()
            canvas.drawCircle(cx, cy, haloRadius, halo)

            if (busyMix > 0.04f) {
                val ringR = radius * 1.12f
                cometRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
                busyRing.alpha = (215f * busyMix).toInt().coerceIn(0, 255)
                canvas.drawArc(cometRect, angle * 1.35f, 215f, false, busyRing)
            }

            val outerR = radius * 1.08f * breathe
            val waistRatio = 0.23f + 0.06f * (0.5f + 0.5f * sin(phase))
            val starRot = if (busyMix > 0.04f) (angle * 0.35f) % 90f else 0f
            buildGeminiStar(outerR, outerR * waistRatio, starRot)
            canvas.drawPath(starPath, body)
            swirlShader?.let {
                swirlMatrix.setRotate(angle * 0.6f, cx, cy)
                it.setLocalMatrix(swirlMatrix)
                canvas.drawPath(starPath, swirl)
            }
            return
        }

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
 * Volumetric theme fog behind the conversation — the ChatBox ambience.
 *
 * Rebuilt to behave like the Gemini backdrop:
 * - A soft vertical wash made only of the live theme colours. It adds light colour over the canvas and can
 *   never darken it, so there is no black scrim and no grey slab over the conversation.
 * - Three very large, very slow colour blooms drawn as float-interpolated analytic radial gradients
 *   (radius 1, scaled by the canvas), so nothing is ever magnified from a small bitmap: no rings, no
 *   banding, and no visible disc edge at any screen size or density.
 * - Calm at rest (about 8 redraws a second) and gently richer/faster while JARVIS answers (about 30 a
 *   second), then it settles and finally sleeps after a spell with no interaction, waking on the next one.
 * - Every colour comes from [LiquidPalette]; nothing here is hard-coded.
 */
class LiquidAuroraView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private class Bloom(
        val cx: Float,
        val cy: Float,
        val ampX: Float,
        val ampY: Float,
        val speedX: Float,
        val speedY: Float,
        val phase: Float,
        val radius: Float,
        val weight: Float
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    }

    /** Motion cadence (1.0x calm drift; scales up while answering). */
    var speedMultiplier: Float = 1.0f
        set(value) {
            field = value.coerceIn(0.25f, 2.5f)
        }

    private var tones = LiquidPalette.resolve(context)
    private var venomActive = try { VenomMode.active() } catch (_: Throwable) { false }

    /** Deliberately few and deliberately huge: three blooms read as one continuous field, never as circles. */
    private val blooms = arrayOf(
        Bloom(0.16f, 0.13f, 0.055f, 0.040f, 0.021f, 0.014f, 0.0f, 0.70f, 1.00f),
        Bloom(0.84f, 0.32f, 0.048f, 0.034f, 0.016f, 0.019f, 2.1f, 0.62f, 0.82f),
        Bloom(0.30f, 0.88f, 0.050f, 0.030f, 0.013f, 0.017f, 4.2f, 0.56f, 0.66f)
    )

    private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val washRect = RectF()

    private var time = 0f
    private var last = 0L
    private var lastDraw = 0L
    private var lastWake = 0L
    private var running = false
    private var still = false
    private var answering = false
    private var answeringMix = 0f

    private val frame = object : Runnable {
        override fun run() {
            if (!running) return
            if (!isAttachedToWindow || !isShown) {
                stop()
                return
            }
            val now = SystemClock.uptimeMillis()
            val dt = ((now - last) / 1000f).coerceIn(0f, 0.10f)
            last = now
            val target = if (answering) 1f else 0f
            val ramp = (dt * (if (answering) 3.0f else 1.5f)).coerceIn(0f, 1f)
            answeringMix += (target - answeringMix) * ramp
            val settling = kotlin.math.abs(target - answeringMix) > 0.004f
            val active = answering || settling
            val cadence = if (active) ACTIVE_FRAME_MS else IDLE_FRAME_MS
            if (now - lastDraw >= cadence) {
                lastDraw = now
                val calm = !com.jarvis.assistant.ui.glass.AuroraClock.paused &&
                    !com.jarvis.assistant.ui.glass.AuroraClock.quiet
                if (calm) {
                    time += dt * speedMultiplier * (1f + 0.45f * answeringMix)
                    invalidate()
                } else if (settling) {
                    invalidate()
                }
            }
            if (!active && now - lastWake > IDLE_FREEZE_MS) {
                // Settled: the field is already painted, so it simply stays as it is until something wakes it.
                stop()
                return
            }
            postDelayed(this, cadence)
        }
    }

    init {
        // The aurora is ChatBox ambience and shows on every theme (Clean themes included); it only
        // stands down when the user switched the Liquid Glass look off in Settings.
        if (!auroraAllowed()) visibility = GONE
    }

    private fun auroraAllowed(): Boolean = true

    /** Smoothly ignites or calms the foggy lighting while JARVIS is answering. */
    fun setAnswering(active: Boolean) {
        if (answering == active) return
        answering = active
        if (active) {
            if (visibility != VISIBLE && auroraAllowed()) visibility = VISIBLE
            wake()
        }
        invalidate()
    }

    fun refreshTheme() {
        if (!auroraAllowed()) {
            stop()
            visibility = GONE
            return
        }
        if (visibility != VISIBLE) visibility = VISIBLE
        val next = LiquidPalette.resolve(context)
        val nextVenom = try { VenomMode.active() } catch (_: Throwable) { false }
        if (next != tones || nextVenom != venomActive) {
            tones = next
            venomActive = nextVenom
            rebuildColours()
        }
        wake()
    }

    /** Restarts the drift after it settled. Safe to call often and cheap when already running. */
    fun wake() {
        lastWake = SystemClock.uptimeMillis()
        last = lastWake
        start()
        invalidate()
    }

    private fun start() {
        still = !GlassMotion.animationsOn(this)
        if (running || still || !isAttachedToWindow || !isShown) return
        running = true
        last = SystemClock.uptimeMillis()
        lastDraw = 0L
        postDelayed(frame, 16L)
    }

    private fun stop() {
        running = false
        removeCallbacks(frame)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        still = !GlassMotion.animationsOn(this)
        rebuildColours()
        wake()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) wake() else stop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        washRect.set(0f, 0f, w.toFloat(), h.toFloat())
        rebuildWash()
    }

    /** Re-derives every colour from the active theme. Colours only: the motion geometry never changes here. */
    private fun rebuildColours() {
        val t = tones
        val c1 = if (venomActive) Color.WHITE else t.accent
        val c2 = if (venomActive) 0xFFBDBDBD.toInt() else t.secondary
        val c3 = ColorUtils.blendARGB(c2, c1, 0.40f)
        val core = if (venomActive) 24 else if (t.light) 26 else 34
        setBloomShader(blooms[0], c1, core)
        setBloomShader(blooms[1], c2, (core * 0.82f).toInt())
        setBloomShader(blooms[2], c3, (core * 0.62f).toInt())
        rebuildWash()
    }

    /**
     * One analytic radial falloff with a wide, soft tail (four stops, no hard shoulder) so the bloom fades
     * to nothing with no visible edge. Drawn at radius 1 and scaled by the canvas, the gradient is evaluated
     * per device pixel and is never magnified from a small texture.
     */
    private fun setBloomShader(bloom: Bloom, color: Int, coreAlpha: Int) {
        val a = coreAlpha.coerceIn(0, 255)
        bloom.paint.shader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                ColorUtils.setAlphaComponent(color, a),
                ColorUtils.setAlphaComponent(color, (a * 0.36f).toInt()),
                ColorUtils.setAlphaComponent(color, (a * 0.10f).toInt()),
                ColorUtils.setAlphaComponent(color, 0)
            ),
            floatArrayOf(0f, 0.34f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    /** A gentle top-to-bottom theme wash. It only ever adds light colour; it can never darken the canvas. */
    private fun rebuildWash() {
        if (washRect.height() <= 0f) return
        val t = tones
        val top = if (venomActive) Color.WHITE else t.accent
        val mid = if (venomActive) 0xFFBDBDBD.toInt() else t.secondary
        val topA = if (venomActive) 16 else if (t.light) 24 else 32
        val midA = if (venomActive) 7 else if (t.light) 12 else 18
        washPaint.shader = LinearGradient(
            0f, 0f, 0f, washRect.height(),
            intArrayOf(
                ColorUtils.setAlphaComponent(top, topA),
                ColorUtils.setAlphaComponent(mid, midA),
                ColorUtils.setAlphaComponent(mid, 0)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || washRect.isEmpty) return
        val t = tones
        val answeringGain = if (t.light) 0.40f else 0.55f
        val intensity = (IDLE_INTENSITY + answeringGain * answeringMix).coerceIn(0f, 1f)

        washPaint.alpha = (255f * intensity * (if (t.light) 0.60f else 0.72f)).toInt().coerceIn(0, 255)
        canvas.drawRect(washRect, washPaint)

        val extent = max(w, h)
        val radiusScale = 1f + 0.22f * answeringMix
        val drift = time * speedMultiplier
        for (bloom in blooms) {
            val x = w * (bloom.cx + bloom.ampX * sin(drift * bloom.speedX * 6.2832f + bloom.phase))
            val y = h * (bloom.cy + bloom.ampY * sin(drift * bloom.speedY * 6.2832f + bloom.phase * 1.3f))
            val r = extent * bloom.radius * radiusScale
            bloom.paint.alpha = (255f * intensity * bloom.weight).toInt().coerceIn(0, 255)
            val save = canvas.save()
            canvas.translate(x, y)
            canvas.scale(r, r)
            canvas.drawCircle(0f, 0f, 1f, bloom.paint)
            canvas.restoreToCount(save)
        }
    }

    private companion object {
        /** Calm, low-power cadence at rest. */
        const val IDLE_FRAME_MS = 120L
        /** Richer cadence while JARVIS answers. */
        const val ACTIVE_FRAME_MS = 33L
        /** Patience on a minutes scale: after this long with nothing happening the field settles completely. */
        const val IDLE_FREEZE_MS = 30_000L
        const val IDLE_INTENSITY = 0.55f
    }
}
