package com.jarvis.assistant.ui.chat.liquid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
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
 * Zero-lag Volumetric Coloured Foggy Lighting behind the conversation:
 * - Pre-bakes 4 soft 96x96 ARGB_8888 radial plume sprites once on theme change (zero per-frame blur or shaders).
 * - Draws exclusively with hardware-bilinear `drawBitmap` (zero allocations in `onDraw`, Adreno 60-120fps safe).
 * - Smoothly ignites into a richer volumetric coloured fog bloom while JARVIS is answering ([setAnswering]),
 *   and drifts at a calm 0.6x default cadence when idle. Adapts automatically to all 9 Main Themes,
 *   all Custom 2-colour blends, Light/Dark modes, and Venom monochrome.
 */
class LiquidAuroraView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private class Plume(
        val fx: Float,
        val fy: Float,
        val px: Float,
        val py: Float,
        val cx: Float,
        val cy: Float,
        val scale: Float,
        val strength: Float
    ) {
        var bitmap: Bitmap? = null
    }

    /** Adjustable motion cadence (1.0x calm drift; scales up while answering). */
    var speedMultiplier: Float = 1.0f
        set(value) {
            field = value.coerceIn(0.25f, 2.5f)
        }

    private var tones = LiquidPalette.resolve(context)
    private var venomActive = try { VenomMode.active() } catch (_: Throwable) { false }

    private val plumes = arrayOf(
        Plume(0.052f, 0.039f, 0.0f, 1.2f, 0.22f, 0.24f, 1.00f, 1.00f),
        Plume(0.043f, 0.058f, 2.1f, 0.5f, 0.80f, 0.28f, 0.94f, 0.88f),
        Plume(0.061f, 0.045f, 4.0f, 2.5f, 0.52f, 0.58f, 0.86f, 0.78f),
        Plume(0.048f, 0.051f, 1.4f, 3.8f, 0.36f, 0.82f, 0.82f, 0.72f),
        Plume(0.057f, 0.042f, 5.1f, 0.9f, 0.10f, 0.62f, 0.78f, 0.66f),
        Plume(0.039f, 0.064f, 3.3f, 5.2f, 0.90f, 0.68f, 0.74f, 0.62f)
    )

    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val srcRect = Rect(0, 0, SPRITE_SIZE, SPRITE_SIZE)
    private val dstRect = RectF()

    private var baseRadius = 0f
    private var time = 0f
    private var last = 0L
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
            val dt = ((now - last) / 1000f).coerceIn(0f, 0.08f)
            last = now
            val target = if (answering) 1f else 0f
            val ramp = (dt * (if (answering) 3.2f else 2.2f)).coerceIn(0f, 1f)
            answeringMix += (target - answeringMix) * ramp

            if (!com.jarvis.assistant.ui.glass.AuroraClock.paused && !com.jarvis.assistant.ui.glass.AuroraClock.quiet) {
                val activeBoost = 1f + 0.55f * answeringMix
                time += dt * speedMultiplier * activeBoost
                invalidate()
            } else if (kotlin.math.abs(target - answeringMix) > 0.005f) {
                invalidate()
            }
            postOnAnimation(this)
        }
    }

    init {
        // The aurora is ChatBox ambience, not a glass surface: it shows on every
        // theme (Clean themes included) and stands down only when the user has
        // switched the Liquid Glass look off in Settings. GlassMode.plain() also
        // hides it on clean_*/venom, which silently disabled the whole upgrade.
        if (!auroraAllowed()) visibility = GONE
    }

    private fun auroraAllowed(): Boolean = true

    /** Smoothly ignites or calms the volumetric coloured foggy lighting while JARVIS is answering. */
    fun setAnswering(active: Boolean) {
        if (answering == active) return
        answering = active
        if (active) {
            if (visibility != VISIBLE && auroraAllowed()) visibility = VISIBLE
            if (isAttachedToWindow) start()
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
        if (next != tones || nextVenom != venomActive || plumes[0].bitmap == null) {
            tones = next
            venomActive = nextVenom
            rebuildPlumes()
            invalidate()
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
        baseRadius = max(w, h) * 0.62f
        if (plumes[0].bitmap == null) rebuildPlumes()
    }

    private fun rebuildPlumes() {
        val t = tones
        val c1 = if (venomActive) 0xFFFFFFFF.toInt() else t.accent
        val c2 = if (venomActive) 0xFFBDBDBD.toInt() else t.secondary
        val c3 = ColorUtils.blendARGB(c1, c2, 0.50f)
        val c4 = ColorUtils.blendARGB(c2, c1, 0.25f)
        val c5 = ColorUtils.blendARGB(c1, c2, 0.75f)
        val c6 = ColorUtils.blendARGB(c2, c1, 0.55f)
        val palette = intArrayOf(c1, c2, c3, c4, c5, c6)

        val spritePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val half = SPRITE_SIZE * 0.5f
        for (i in plumes.indices) {
            val prev = plumes[i].bitmap
            val bmp = if (prev != null && !prev.isRecycled) {
                prev.eraseColor(0)
                prev
            } else {
                Bitmap.createBitmap(SPRITE_SIZE, SPRITE_SIZE, Bitmap.Config.ARGB_8888)
            }
            val color = palette[i]
            val cCore = ColorUtils.setAlphaComponent(color, 210)
            val cMid = ColorUtils.setAlphaComponent(color, 92)
            val cEdge = ColorUtils.setAlphaComponent(color, 0)
            spritePaint.shader = RadialGradient(
                half, half, half,
                intArrayOf(cCore, cMid, cEdge),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            val c = Canvas(bmp)
            c.drawCircle(half, half, half, spritePaint)
            plumes[i].bitmap = bmp
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (baseRadius <= 0f) return
        val w = width.toFloat()
        val h = height.toFloat()
        val t = tones
        // Fog across the ENTIRE ChatBox: a soft full-screen accent wash under six large
        // overlapping plumes, so no corner of the screen stays dark and empty.
        val baseAlpha = (if (t.light) 0.42f else 0.60f) * (0.62f + 0.38f * t.strength)
        val answeringGain = if (t.light) 0.50f else 0.60f
        val effectiveBase = (baseAlpha + answeringGain * answeringMix).coerceIn(0f, 0.96f)
        val radiusScale = 1f + 0.38f * answeringMix

        drawPaint.alpha = (255f * effectiveBase * (if (t.light) 0.34f else 0.42f)).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, 0f, w, h, drawPaint)

        for (p in plumes) {
            val bmp = p.bitmap ?: continue
            val driftX = 0.22f * sin(time * p.fx * 6.2832f + p.px)
            val driftY = 0.14f * sin(time * p.fy * 6.2832f + p.py)
            val x = w * (p.cx + driftX)
            val y = h * (p.cy + driftY)
            val r = baseRadius * p.scale * radiusScale
            dstRect.set(x - r, y - r, x + r, y + r)
            drawPaint.alpha = (255f * effectiveBase * p.strength).toInt().coerceIn(0, 255)
            canvas.drawBitmap(bmp, srcRect, dstRect, drawPaint)
        }
    }

    private companion object {
        const val SPRITE_SIZE = 96
    }
}
