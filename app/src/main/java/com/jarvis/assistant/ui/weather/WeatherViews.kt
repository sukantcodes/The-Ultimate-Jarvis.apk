package com.jarvis.assistant.ui.weather

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.util.Sky
import com.jarvis.assistant.util.WeatherText
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.*

internal fun Context.dp(v: Float) = v * resources.displayMetrics.density
internal fun Context.sp(v: Float) = v * resources.displayMetrics.scaledDensity

/** App fonts with safe fallbacks. */
internal object WFonts {
    private fun load(c: Context, id: Int, fb: Typeface): Typeface =
        try { ResourcesCompat.getFont(c, id) ?: fb } catch (_: Exception) { fb }
    fun regular(c: Context) = load(c, R.font.jarvis_display_regular, Typeface.DEFAULT)
    fun medium(c: Context) = load(c, R.font.jarvis_display_medium, Typeface.create("sans-serif-medium", Typeface.NORMAL))
    fun bold(c: Context) = load(c, R.font.jarvis_display_bold, Typeface.DEFAULT_BOLD)
    fun thin(): Typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
}

internal fun paint(color: Int = Color.WHITE, style: Paint.Style = Paint.Style.FILL, width: Float = 0f) =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; this.style = style; strokeWidth = width
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

/** Views that run their entrance animation when their card scrolls into view. */
interface Playable { fun play() }

internal fun playTree(v: View) {
    if (v is Playable) v.play()
    if (v is ViewGroup) for (i in 0 until v.childCount) playTree(v.getChildAt(i))
}

internal fun Paint.shade(ctx: Context): Paint = apply {
    setShadowLayer(ctx.dp(2.5f), 0f, ctx.dp(1f), Color.argb(154, 0, 0, 0))
}

internal fun loopAnim(ms: Long, onTick: (Float) -> Unit): ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
    duration = ms; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
    addUpdateListener { onTick(it.animatedValue as Float) }
}

private fun withAlpha(color: Int, a: Int) = ColorUtils.setAlphaComponent(color, a.coerceIn(0, 255))
private val clearMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }

// ---------------------------------------------------------------------------------------------
// Responsive Wrapping Layout (320dp..600dp+)
// ---------------------------------------------------------------------------------------------

/** Centered multi-row wrap container so hero stat pills and action tags never clip on compact screens. */
class FlowWrapLayout(ctx: Context, private val hGapDp: Float = 6f, private val vGapDp: Float = 6f) : ViewGroup(ctx) {
    private data class Row(val views: List<View>, val width: Int, val height: Int)
    private val rows = ArrayList<Row>()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
        else MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val hGap = context.dp(hGapDp).toInt()
        val vGap = context.dp(vGapDp).toInt()

        rows.clear()
        var cur = ArrayList<View>()
        var rw = 0; var rh = 0
        var totalH = paddingTop + paddingBottom
        var usedW = 0

        for (i in 0 until childCount) {
            val ch = getChildAt(i)
            if (ch.visibility == View.GONE) continue
            measureChild(ch, widthMeasureSpec, heightMeasureSpec)
            val cw = ch.measuredWidth; val chh = ch.measuredHeight
            val needed = if (cur.isEmpty()) cw else rw + hGap + cw
            if (cur.isNotEmpty() && needed > maxW) {
                rows += Row(cur, rw, rh)
                usedW = max(usedW, rw)
                totalH += rh + vGap
                cur = ArrayList()
                rw = cw; rh = chh
            } else {
                rw = needed; rh = max(rh, chh)
            }
            cur += ch
        }
        if (cur.isNotEmpty()) {
            rows += Row(cur, rw, rh)
            usedW = max(usedW, rw)
            totalH += rh
        }
        val finalW = resolveSize(usedW + paddingLeft + paddingRight, widthMeasureSpec)
        val finalH = resolveSize(totalH, heightMeasureSpec)
        setMeasuredDimension(finalW, finalH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val hGap = context.dp(hGapDp).toInt()
        val vGap = context.dp(vGapDp).toInt()
        val innerW = (r - l) - paddingLeft - paddingRight
        var y = paddingTop
        for (row in rows) {
            var x = paddingLeft + ((innerW - row.width) / 2).coerceAtLeast(0)
            for (v in row.views) {
                val vy = y + (row.height - v.measuredHeight) / 2
                v.layout(x, vy, x + v.measuredWidth, vy + v.measuredHeight)
                x += v.measuredWidth + hGap
            }
            y += row.height + vGap
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Weather glyphs, celestial moon, and voice/pull indicators
// ---------------------------------------------------------------------------------------------

class WeatherIconView(ctx: Context) : View(ctx) {
    var sky: Sky = Sky.CLEAR
    var day: Boolean = true
    var animated: Boolean = false
    private var t = 0f
    private var burst = 0f
    private var loop: ValueAnimator? = null
    private var burstAnim: ValueAnimator? = null

    fun set(s: Sky, isDay: Boolean) { sky = s; day = isDay; invalidate() }

    fun bounceBurst() {
        burstAnim?.cancel()
        burstAnim = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 650L; interpolator = DecelerateInterpolator()
            addUpdateListener { burst = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animated && loop == null) {
            loop = loopAnim(3600) { t = it; invalidate() }.also { it.start() }
        }
    }

    override fun onDetachedFromWindow() {
        loop?.cancel(); loop = null
        burstAnim?.cancel(); burstAnim = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) / 2f
        if (burst > 0.02f) {
            val ringCol = Color.HSVToColor(floatArrayOf(44f, 0.45f, 1f))
            c.drawCircle(cx, cy, r * (0.72f + (1f - burst) * 0.28f), paint(withAlpha(ringCol, (95 * burst).toInt()), Paint.Style.STROKE, r * 0.07f))
        }
        drawWeatherGlyph(c, cx, cy, r * 0.90f, sky, day, if (animated) t else 0f)
    }
}

internal fun drawWeatherGlyph(c: Canvas, cx: Float, cy: Float, r: Float, sky: Sky, day: Boolean, t: Float = 0f) {
    val tau = (2 * Math.PI).toFloat()
    val sunGold = Color.HSVToColor(floatArrayOf(43f, 0.76f, 1f))
    val moonIvory = Color.HSVToColor(floatArrayOf(224f, 0.07f, 0.97f))
    val cloudBright = Color.HSVToColor(floatArrayOf(216f, 0.04f, 0.98f))
    val cloudSlate = Color.HSVToColor(floatArrayOf(218f, 0.20f, 0.75f))
    val rainBlue = Color.HSVToColor(floatArrayOf(207f, 0.65f, 1f))

    val sun = paint(sunGold)
    val moon = paint(moonIvory)
    val cloud = paint(cloudBright)
    val dark = paint(cloudSlate)
    val line = paint(sunGold, Paint.Style.STROKE, r * 0.09f)

    fun body(x: Float, y: Float, s: Float) {
        if (day) {
            c.drawCircle(x, y, s * 0.56f, paint(withAlpha(sunGold, 46)))
            c.drawCircle(x, y, s * 0.42f * (1f + 0.04f * sin(t * tau)), sun)
            c.save(); c.rotate(t * 45f, x, y)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                c.drawLine(x + cos(a).toFloat() * s * 0.57f, y + sin(a).toFloat() * s * 0.57f, x + cos(a).toFloat() * s * 0.79f, y + sin(a).toFloat() * s * 0.79f, line)
            }
            c.restore()
        } else {
            c.drawCircle(x, y, s * 0.58f, paint(withAlpha(moonIvory, 38)))
            val save = c.saveLayer(x - s, y - s, x + s, y + s, null)
            c.drawCircle(x, y, s * 0.46f, moon)
            c.drawCircle(x + s * 0.22f, y - s * 0.14f, s * 0.4f, clearMaskPaint)
            c.restoreToCount(save)
        }
    }

    val bob = sin(t * tau) * r * 0.045f
    fun cloudShape(x0: Float, y: Float, s: Float, p: Paint) {
        val x = x0 + bob
        c.drawCircle(x - s * 0.3f, y + s * 0.08f, s * 0.26f, p)
        c.drawCircle(x + s * 0.02f, y - s * 0.12f, s * 0.34f, p)
        c.drawCircle(x + s * 0.34f, y + s * 0.1f, s * 0.24f, p)
        c.drawRoundRect(x - s * 0.55f, y + s * 0.02f, x + s * 0.58f, y + s * 0.34f, s * 0.16f, s * 0.16f, p)
    }

    fun frac(i: Int) = ((t + i / 3f) % 1f)
    when (sky) {
        Sky.CLEAR -> body(cx, cy, r)
        Sky.PARTLY -> { body(cx - r * 0.22f, cy - r * 0.22f, r * 0.8f); cloudShape(cx + r * 0.1f, cy + r * 0.2f, r * 0.9f, cloud) }
        Sky.CLOUDY -> { cloudShape(cx - r * 0.2f - bob * 2, cy - r * 0.15f, r * 0.7f, dark); cloudShape(cx + r * 0.05f, cy + r * 0.1f, r * 0.95f, cloud) }
        Sky.FOG -> {
            cloudShape(cx, cy - r * 0.28f, r * 0.9f, dark)
            val fogLine = paint(Color.HSVToColor(floatArrayOf(213f, 0.10f, 0.88f)), Paint.Style.STROKE, r * 0.08f)
            for (i in 0..2) {
                val sh = sin((t + i * 0.3f) * tau) * r * 0.08f
                c.drawLine(cx - r * 0.6f + i * r * 0.1f + sh, cy + r * 0.28f + i * r * 0.22f, cx + r * 0.6f - i * r * 0.1f + sh, cy + r * 0.28f + i * r * 0.22f, fogLine)
            }
        }
        Sky.DRIZZLE, Sky.RAIN -> {
            cloudShape(cx, cy - r * 0.25f, r * 0.95f, if (sky == Sky.RAIN) dark else cloud)
            val n = if (sky == Sky.RAIN) 3 else 2
            val dropP = paint(rainBlue, Paint.Style.STROKE, r * 0.09f)
            for (i in 0 until n) {
                val f = frac(i); val x = cx - r * 0.32f + i * r * 0.32f; val y0 = cy + r * 0.3f + f * r * 0.34f
                dropP.alpha = (255 * (1f - f * 0.6f)).toInt()
                c.drawLine(x - f * r * 0.1f, y0, x - r * 0.1f - f * r * 0.1f, y0 + r * 0.26f, dropP)
            }
        }
        Sky.SNOW -> {
            cloudShape(cx, cy - r * 0.25f, r * 0.95f, cloud)
            val fl = paint(Color.WHITE, Paint.Style.STROKE, r * 0.07f)
            for (i in 0..2) {
                val f = frac(i); val x = cx - r * 0.34f + i * r * 0.34f + sin((t + i * 0.3f) * tau) * r * 0.06f; val y = cy + r * 0.38f + f * r * 0.3f
                fl.alpha = (255 * (1f - f * 0.5f)).toInt()
                c.drawLine(x - r * 0.08f, y, x + r * 0.08f, y, fl); c.drawLine(x, y - r * 0.08f, x, y + r * 0.08f, fl)
            }
        }
        Sky.STORM -> {
            cloudShape(cx, cy - r * 0.28f, r * 0.95f, dark)
            val bolt = Path().apply {
                moveTo(cx + r * 0.05f, cy + r * 0.05f); lineTo(cx - r * 0.18f, cy + r * 0.42f); lineTo(cx, cy + r * 0.42f)
                lineTo(cx - r * 0.1f, cy + r * 0.8f); lineTo(cx + r * 0.25f, cy + r * 0.32f); lineTo(cx + r * 0.06f, cy + r * 0.32f); close()
            }
            val flick = if (t > 0.6f && t < 0.68f || t > 0.74f && t < 0.78f) 1f else 0.82f
            if (flick > 0.9f) c.drawPath(bolt, paint(withAlpha(sunGold, 90), Paint.Style.STROKE, r * 0.2f))
            c.drawPath(bolt, paint(withAlpha(sunGold, (255 * flick).toInt())))
        }
    }
}

/** Draws a moon disc with its real phase (0 new .. 0.5 full .. 1 new) and soft lunar maria texture. */
internal fun drawMoonDisc(c: Canvas, cx: Float, cy: Float, r: Float, phase: Double) {
    val shadow = Color.HSVToColor(floatArrayOf(225f, 0.47f, 0.32f))
    val litCol = Color.HSVToColor(floatArrayOf(52f, 0.06f, 0.95f))
    val craterCol = Color.HSVToColor(floatArrayOf(220f, 0.10f, 0.82f))
    val dark = paint(shadow); val lit = paint(litCol)
    c.drawCircle(cx, cy, r, dark)
    val waxing = phase < 0.5
    val k = cos(2 * Math.PI * phase).toFloat()
    val save = c.save()
    c.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
    c.drawRect(if (waxing) cx else cx - r, cy - r, if (waxing) cx + r else cx, cy + r, lit)
    val ell = RectF(cx - abs(k) * r, cy - r, cx + abs(k) * r, cy + r)
    c.drawOval(ell, if (k > 0) dark else lit)
    // Subtle lunar mare craters inside lit face
    val crater = paint(withAlpha(craterCol, 65))
    c.drawCircle(cx - r * 0.22f, cy - r * 0.18f, r * 0.18f, crater)
    c.drawCircle(cx + r * 0.28f, cy + r * 0.16f, r * 0.14f, crater)
    c.drawCircle(cx - r * 0.05f, cy + r * 0.32f, r * 0.11f, crater)
    c.restoreToCount(save)
    c.drawCircle(cx, cy, r, paint(withAlpha(Color.WHITE, 72), Paint.Style.STROKE, r * 0.04f))
}

class MoonView(ctx: Context) : View(ctx) {
    private var phase = 0.0
    private var glow = 1f
    private var loop: ValueAnimator? = null
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastRad = 0f

    fun set(p: Double) { phase = p; invalidate() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        loop = loopAnim(4200) { glow = 1f + 0.08f * sin(it * 2 * Math.PI.toFloat()); invalidate() }.also { it.start() }
    }

    override fun onDetachedFromWindow() { loop?.cancel(); loop = null; super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val r = (min(width, height) / 2f - context.dp(6f)).coerceAtLeast(4f)
        val cx = width / 2f; val cy = height / 2f
        val haloCol = Color.HSVToColor(floatArrayOf(222f, 0.15f, 1f))
        if (abs(r - lastRad) > 1f) {
            lastRad = r
            glowPaint.shader = RadialGradient(cx, cy, r * 1.3f, intArrayOf(withAlpha(haloCol, 108), 0), floatArrayOf(0.58f, 1f), Shader.TileMode.CLAMP)
        }
        c.save(); c.scale(glow, glow, cx, cy)
        c.drawCircle(cx, cy, r * 1.3f, glowPaint)
        c.restore()
        drawMoonDisc(c, cx, cy, r, phase)
    }
}

/** 5-bar animated voice spectrum displayed when Jarvis is narrating the briefing. */
class VoiceWaveView(ctx: Context) : View(ctx) {
    var active: Boolean = false
        set(v) {
            field = v
            if (v) startLoop() else { loop?.cancel(); loop = null; invalidate() }
        }
    var tint: Int = Color.WHITE
    private var phase = 0f
    private var loop: ValueAnimator? = null
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun startLoop() {
        if (loop != null || !isAttachedToWindow) return
        loop = loopAnim(950L) { phase = it; invalidate() }.also { it.start() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (active) startLoop() }
    override fun onDetachedFromWindow() { loop?.cancel(); loop = null; super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        barPaint.color = tint
        val bars = 5
        val gap = context.dp(2f)
        val bw = ((width - gap * (bars - 1)) / bars).coerceAtLeast(context.dp(2f))
        val mid = height / 2f
        val maxH = height * 0.82f
        for (i in 0 until bars) {
            val h = if (active) {
                val wave = 0.25f + 0.75f * abs(sin((phase * 2 * Math.PI + i * 0.95).toFloat()))
                (maxH * wave).coerceAtLeast(bw)
            } else {
                val rest = floatArrayOf(0.35f, 0.65f, 0.9f, 0.65f, 0.35f)[i]
                (maxH * rest).coerceAtLeast(bw)
            }
            val x = i * (bw + gap)
            c.drawRoundRect(x, mid - h / 2f, x + bw, mid + h / 2f, bw / 2f, bw / 2f, barPaint)
        }
    }
}

/** Pull-to-refresh atmospheric orb that grows with pull distance and spins while syncing. */
class PullRefreshOrbView(ctx: Context) : View(ctx) {
    var pullFrac: Float = 0f
        set(v) { field = v.coerceIn(0f, 1.3f); invalidate() }
    var refreshing: Boolean = false
        set(v) {
            field = v
            if (v) { if (loop == null) loop = loopAnim(900L) { spin = it * 360f; invalidate() }.also { it.start() } }
            else { loop?.cancel(); loop = null; invalidate() }
        }
    var accent: Int = Color.WHITE
    private var spin = 0f
    private var loop: ValueAnimator? = null
    private val arcP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dotP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onDetachedFromWindow() { loop?.cancel(); loop = null; super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val f = if (refreshing) 1f else pullFrac
        if (f <= 0.02f) return
        val cx = width / 2f; val cy = height / 2f
        val r = (min(width, height) / 2f - context.dp(4f)) * f.coerceAtMost(1.05f)
        rect.set(cx - r, cy - r, cx + r, cy + r)
        arcP.strokeWidth = context.dp(2.4f)
        arcP.color = withAlpha(Color.WHITE, 60)
        c.drawCircle(cx, cy, r, arcP)

        arcP.color = accent
        c.save()
        if (refreshing) c.rotate(spin, cx, cy) else c.rotate(f * 240f, cx, cy)
        c.drawArc(rect, -90f, (280f * f.coerceAtMost(1f)), false, arcP)
        c.restore()

        dotP.color = if (pullFrac >= 1f || refreshing) accent else Color.WHITE
        c.drawCircle(cx, cy, context.dp(2.5f) * f.coerceAtMost(1f), dotP)
    }
}

// ---------------------------------------------------------------------------------------------
// Icons
// ---------------------------------------------------------------------------------------------

enum class Glyph { BACK, STAR, STAR_FILLED, REFRESH, SLIDERS, SEARCH, SPEAKER, STOP, EXPAND, CLOSE, UP, DOWN, PIN, SPARKLE, SHARE }

/** Crisp vector icons drawn on canvas, tinted with [tint]. */
class IconView(ctx: Context, var glyph: Glyph, var tint: Int = Color.WHITE) : View(ctx) {
    fun set(g: Glyph) { glyph = g; invalidate() }
    override fun onDraw(c: Canvas) {
        val s = min(width, height) * 0.42f; val cx = width / 2f; val cy = height / 2f
        val st = paint(tint, Paint.Style.STROKE, (s * 0.15f).coerceAtLeast(context.dp(1.6f)))
        val fl = paint(tint)
        when (glyph) {
            Glyph.BACK -> c.drawPath(Path().apply { moveTo(cx + s * 0.25f, cy - s * 0.55f); lineTo(cx - s * 0.3f, cy); lineTo(cx + s * 0.25f, cy + s * 0.55f) }, st)
            Glyph.CLOSE -> { c.drawLine(cx - s * 0.45f, cy - s * 0.45f, cx + s * 0.45f, cy + s * 0.45f, st); c.drawLine(cx + s * 0.45f, cy - s * 0.45f, cx - s * 0.45f, cy + s * 0.45f, st) }
            Glyph.UP -> c.drawPath(Path().apply { moveTo(cx - s * 0.45f, cy + s * 0.2f); lineTo(cx, cy - s * 0.25f); lineTo(cx + s * 0.45f, cy + s * 0.2f) }, st)
            Glyph.DOWN, Glyph.EXPAND -> c.drawPath(Path().apply { moveTo(cx - s * 0.45f, cy - s * 0.2f); lineTo(cx, cy + s * 0.25f); lineTo(cx + s * 0.45f, cy - s * 0.2f) }, st)
            Glyph.STAR, Glyph.STAR_FILLED -> {
                val path = Path()
                for (i in 0 until 10) {
                    val a = Math.toRadians(-90.0 + i * 36.0); val rr = if (i % 2 == 0) s * 0.85f else s * 0.38f
                    val x = cx + (cos(a) * rr).toFloat(); val y = cy + (sin(a) * rr).toFloat() + s * 0.05f
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                val gold = Color.HSVToColor(floatArrayOf(43f, 0.85f, 0.99f))
                if (glyph == Glyph.STAR_FILLED) c.drawPath(path, paint(gold)) else c.drawPath(path, st)
            }
            Glyph.REFRESH -> {
                val rect = RectF(cx - s * 0.62f, cy - s * 0.62f, cx + s * 0.62f, cy + s * 0.62f)
                c.drawArc(rect, -40f, 270f, false, st)
                val a = Math.toRadians(-40.0)
                val px = cx + (cos(a) * s * 0.62).toFloat(); val py = cy + (sin(a) * s * 0.62).toFloat()
                c.drawPath(Path().apply { moveTo(px - s * 0.05f, py - s * 0.42f); lineTo(px, py); lineTo(px + s * 0.42f, py - s * 0.12f) }, st)
            }
            Glyph.SLIDERS -> {
                for (i in 0..2) {
                    val y = cy + (i - 1) * s * 0.62f
                    c.drawLine(cx - s * 0.75f, y, cx + s * 0.75f, y, st)
                    c.drawCircle(cx + (if (i == 1) -0.3f else if (i == 0) 0.3f else 0.1f) * s, y, s * 0.2f, fl)
                }
            }
            Glyph.SEARCH -> { c.drawCircle(cx - s * 0.1f, cy - s * 0.1f, s * 0.5f, st); c.drawLine(cx + s * 0.28f, cy + s * 0.28f, cx + s * 0.72f, cy + s * 0.72f, st) }
            Glyph.SPEAKER -> {
                c.drawPath(Path().apply { moveTo(cx - s * 0.7f, cy - s * 0.25f); lineTo(cx - s * 0.35f, cy - s * 0.25f); lineTo(cx + s * 0.05f, cy - s * 0.65f); lineTo(cx + s * 0.05f, cy + s * 0.65f); lineTo(cx - s * 0.35f, cy + s * 0.25f); lineTo(cx - s * 0.7f, cy + s * 0.25f); close() }, fl)
                c.drawArc(RectF(cx - s * 0.2f, cy - s * 0.35f, cx + s * 0.5f, cy + s * 0.35f), -50f, 100f, false, st)
                c.drawArc(RectF(cx - s * 0.35f, cy - s * 0.65f, cx + s * 0.85f, cy + s * 0.65f), -50f, 100f, false, st)
            }
            Glyph.STOP -> c.drawRoundRect(cx - s * 0.5f, cy - s * 0.5f, cx + s * 0.5f, cy + s * 0.5f, s * 0.15f, s * 0.15f, fl)
            Glyph.PIN -> {
                c.drawPath(Path().apply { addCircle(cx, cy - s * 0.2f, s * 0.45f, Path.Direction.CW) }, st)
                c.drawLine(cx, cy + s * 0.25f, cx, cy + s * 0.8f, st)
                c.drawCircle(cx, cy - s * 0.2f, s * 0.14f, fl)
            }
            Glyph.SPARKLE -> {
                val p4 = Path().apply {
                    moveTo(cx, cy - s * 0.82f)
                    quadTo(cx, cy, cx + s * 0.82f, cy)
                    quadTo(cx, cy, cx, cy + s * 0.82f)
                    quadTo(cx, cy, cx - s * 0.82f, cy)
                    quadTo(cx, cy, cx, cy - s * 0.82f)
                    close()
                }
                c.drawPath(p4, fl)
            }
            Glyph.SHARE -> {
                val r = s * 0.18f
                c.drawLine(cx + s * 0.42f, cy - s * 0.45f, cx - s * 0.42f, cy, st)
                c.drawLine(cx - s * 0.42f, cy, cx + s * 0.42f, cy + s * 0.45f, st)
                c.drawCircle(cx + s * 0.42f, cy - s * 0.45f, r, fl)
                c.drawCircle(cx - s * 0.42f, cy, r, fl)
                c.drawCircle(cx + s * 0.42f, cy + s * 0.45f, r, fl)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Hourly 5-mode scrubbable chart
// ---------------------------------------------------------------------------------------------

/** Scrolling 48h interactive chart: Temp, Feels, Rain, Wind (with direction), UV. Tap or hold-drag to scrub. */
@SuppressLint("ClickableViewAccessibility")
class HourlyChartView(ctx: Context) : View(ctx), Playable {
    enum class Mode { TEMP, FEELS, RAIN, WIND, UV }
    data class Item(
        val time: LocalDateTime,
        val temp: Double,
        val feels: Double,
        val precip: Int,
        val mm: Double,
        val wind: Double,
        val sky: Sky,
        val day: Boolean,
        val windDeg: Int = 0,
        val uv: Double = 0.0
    )

    var items: List<Item> = emptyList()
        set(v) { field = v; requestLayout(); if (played) replay() else invalidate() }
    var mode: Mode = Mode.TEMP
        set(v) { field = v; if (played) replay() else invalidate() }
    var selected: Int = 0
        set(v) { field = v; invalidate() }
    var accent: Int = Color.HSVToColor(floatArrayOf(172f, 0.72f, 0.92f))
    var secondary: Int = Color.HSVToColor(floatArrayOf(256f, 0.56f, 0.96f))
    var fmtTemp: (Double) -> String = { "${it.roundToInt()}\u00B0" }
    var fmtWind: (Double) -> String = { "${it.roundToInt()}" }
    var fmtHour: (LocalDateTime) -> String = { "${it.hour}" }
    var onSelect: ((Int) -> Unit)? = null

    private val colW = ctx.dp(62f)
    private val tp = paint().apply { textAlign = Paint.Align.CENTER }.shade(ctx)
    private val font = WFonts.medium(ctx)
    private val boldFont = WFonts.bold(ctx)
    private val curvePath = Path()
    private val areaPath = Path()
    private val segPath = Path()
    private val pathMeasure = PathMeasure()
    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val curvePaint = paint(accent, Paint.Style.STROKE, ctx.dp(2.8f))
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var downX = 0f
    private var downY = 0f
    private var scrubbing = false
    private var prog = 0f
    private var played = false
    private var anim: ValueAnimator? = null
    private var pop = 1f
    private var popAnim: ValueAnimator? = null

    private val longPressScrub = Runnable {
        scrubbing = true
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        selectByX(downX)
    }

    override fun play() { played = true; replay() }

    private fun replay() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 920L; interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { prog = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun selectByX(x: Float) {
        val i = (x / colW).toInt().coerceIn(0, (items.size - 1).coerceAtLeast(0))
        if (i in items.indices && i != selected) {
            selected = i
            onSelect?.invoke(i)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            triggerPop()
        }
    }

    private fun triggerPop() {
        popAnim?.cancel()
        popAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380L; interpolator = OvershootInterpolator(2.2f)
            addUpdateListener { pop = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    init {
        isClickable = true
        setOnClickListener {
            val i = (downX / colW).toInt()
            if (i in items.indices) {
                selected = i
                onSelect?.invoke(i)
                triggerPop()
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; scrubbing = false
                postDelayed(longPressScrub, 170L)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scrubbing && (abs(e.x - downX) > context.dp(10f) || abs(e.y - downY) > context.dp(10f))) {
                    removeCallbacks(longPressScrub)
                }
                if (scrubbing) {
                    selectByX(e.x)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressScrub)
                if (scrubbing) {
                    scrubbing = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
        }
        return super.onTouchEvent(e)
    }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension((colW * items.size).toInt().coerceAtLeast(1), context.dp(236f).toInt())

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressScrub)
        anim?.cancel(); popAnim?.cancel()
        super.onDetachedFromWindow()
    }

    private fun value(i: Item): Double = when (mode) {
        Mode.TEMP -> i.temp; Mode.FEELS -> i.feels; Mode.RAIN -> i.precip.toDouble()
        Mode.WIND -> i.wind; Mode.UV -> i.uv
    }

    override fun onDraw(c: Canvas) {
        if (items.isEmpty()) return
        val d = context.dp(1f)
        val top = 52 * d; val chartH = 78 * d; val chartBottom = top + chartH
        val iconY = chartBottom + 34 * d
        val vals = items.map { value(it) }
        val mn = when (mode) {
            Mode.RAIN, Mode.WIND, Mode.UV -> 0.0
            else -> vals.min()
        }
        val mx = when (mode) {
            Mode.RAIN -> 100.0
            Mode.WIND -> max(20.0, vals.max())
            Mode.UV -> max(11.0, vals.max())
            else -> vals.max()
        }
        val span = (mx - mn).coerceAtLeast(1.0)
        fun y(v: Double) = chartBottom - ((v - mn) / span * chartH).toFloat()
        fun cp(i: Int) = ((prog * 20f - min(i, 12)) / 6f).coerceIn(0f, 1f)

        val nightBand = paint(Color.argb(22, 0, 0, 0))
        val sepPaint = paint(withAlpha(Color.WHITE, 52), Paint.Style.STROKE, d)
        var prevDate = items[0].time.toLocalDate()
        items.forEachIndexed { i, it ->
            val x0 = colW * i
            if (!it.day) c.drawRect(x0, 0f, x0 + colW, height.toFloat(), nightBand)
            if (it.time.toLocalDate() != prevDate) {
                c.drawLine(x0, 6 * d, x0, height - 6 * d, sepPaint)
                prevDate = it.time.toLocalDate()
            }
            if (i == 0 || it.time.hour == 0) {
                tp.textAlign = Paint.Align.LEFT; tp.color = withAlpha(Color.WHITE, 230); tp.textSize = context.sp(11f); tp.typeface = boldFont
                val dayTitle = if (i == 0) "TODAY" else it.time.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).uppercase()
                c.drawText(dayTitle, x0 + 8 * d, 18 * d, tp)
                tp.textAlign = Paint.Align.CENTER
            }
        }

        if (selected in items.indices) {
            val x0 = colW * selected + 3 * d; val grow = (0.9f + 0.1f * pop)
            val cxm = x0 + (colW - 6 * d) / 2; val hw = (colW - 6 * d) / 2 * grow
            c.drawRoundRect(cxm - hw, 26 * d, cxm + hw, height - 4 * d, 16 * d, 16 * d, paint(withAlpha(Color.WHITE, 32)))
            c.drawRoundRect(cxm - hw, 26 * d, cxm + hw, height - 4 * d, 16 * d, 16 * d, paint(withAlpha(accent, 185), Paint.Style.STROKE, 1.4f * d))
        }

        if (mode == Mode.TEMP || mode == Mode.FEELS) {
            curvePath.reset(); areaPath.reset()
            items.forEachIndexed { i, _ ->
                val x = colW * i + colW / 2; val yy = y(vals[i])
                if (i == 0) { curvePath.moveTo(x, yy); areaPath.moveTo(x, chartBottom + 12 * d); areaPath.lineTo(x, yy) }
                else {
                    val px = colW * (i - 1) + colW / 2; val py = y(vals[i - 1]); val cx = (px + x) / 2
                    curvePath.cubicTo(cx, py, cx, yy, x, yy)
                    areaPath.cubicTo(cx, py, cx, yy, x, yy)
                }
            }
            areaPath.lineTo(colW * (items.size - 1) + colW / 2, chartBottom + 12 * d); areaPath.close()
            areaPaint.shader = LinearGradient(0f, top, 0f, chartBottom + 12 * d, withAlpha(accent, 96), withAlpha(accent, 0), Shader.TileMode.CLAMP)
            areaPaint.alpha = (255 * prog).toInt()
            c.drawPath(areaPath, areaPaint)
            pathMeasure.setPath(curvePath, false); segPath.reset()
            pathMeasure.getSegment(0f, pathMeasure.length * prog, segPath, true)
            curvePaint.color = accent
            c.drawPath(segPath, curvePaint)
        }

        val rainTop = Color.HSVToColor(floatArrayOf(198f, 0.52f, 0.99f))
        val rainBot = Color.HSVToColor(floatArrayOf(217f, 0.76f, 0.96f))
        val dotWhite = paint(Color.WHITE)
        val dotHalo = paint(withAlpha(accent, 95))
        val rainTagCol = Color.HSVToColor(floatArrayOf(205f, 0.39f, 1f))

        items.forEachIndexed { i, it ->
            val x = colW * i + colW / 2; val v = vals[i]; val sel = i == selected; val k = cp(i)
            if (k <= 0f) return@forEachIndexed
            tp.typeface = font
            when (mode) {
                Mode.TEMP, Mode.FEELS -> {
                    c.drawCircle(x, y(v), (if (sel) 5.5f else 3.5f) * d * k, dotWhite)
                    if (sel) c.drawCircle(x, y(v), 9.5f * d * (0.8f + 0.2f * pop), dotHalo)
                    tp.color = Color.WHITE; tp.alpha = (255 * k).toInt(); tp.textSize = context.sp(if (sel) 16f else 14f); tp.typeface = boldFont
                    c.drawText(fmtTemp(v), x, y(v) - 12 * d - (1 - k) * 8 * d, tp)
                }
                Mode.RAIN -> {
                    val h = ((v / 100.0 * chartH).toFloat().coerceAtLeast(3 * d)) * k
                    barPaint.shader = LinearGradient(0f, chartBottom - h, 0f, chartBottom, rainTop, rainBot, Shader.TileMode.CLAMP)
                    c.drawRoundRect(x - 9 * d, chartBottom - h, x + 9 * d, chartBottom, 9 * d, 9 * d, barPaint)
                    tp.color = Color.WHITE; tp.alpha = (255 * k).toInt(); tp.textSize = context.sp(13f); tp.typeface = boldFont
                    c.drawText("${it.precip}%", x, chartBottom - h - 8 * d, tp)
                }
                Mode.WIND -> {
                    val h = ((v / mx * chartH).toFloat().coerceAtLeast(3 * d)) * k
                    barPaint.shader = LinearGradient(0f, chartBottom - h, 0f, chartBottom, accent, secondary, Shader.TileMode.CLAMP)
                    c.drawRoundRect(x - 9 * d, chartBottom - h, x + 9 * d, chartBottom, 9 * d, 9 * d, barPaint)
                    tp.color = Color.WHITE; tp.alpha = (255 * k).toInt(); tp.textSize = context.sp(12.5f); tp.typeface = boldFont
                    c.drawText(fmtWind(v), x, chartBottom - h - 8 * d, tp)
                }
                Mode.UV -> {
                    val h = ((v / mx * chartH).toFloat().coerceAtLeast(3 * d)) * k
                    val uCol = WeatherText.uvColor(v)
                    barPaint.shader = LinearGradient(0f, chartBottom - h, 0f, chartBottom, uCol, withAlpha(uCol, 150), Shader.TileMode.CLAMP)
                    c.drawRoundRect(x - 9 * d, chartBottom - h, x + 9 * d, chartBottom, 9 * d, 9 * d, barPaint)
                    tp.color = Color.WHITE; tp.alpha = (255 * k).toInt(); tp.textSize = context.sp(13f); tp.typeface = boldFont
                    c.drawText("${v.roundToInt()}", x, chartBottom - h - 8 * d, tp)
                }
            }
            val layer = c.saveLayerAlpha(x - 20 * d, iconY - 20 * d, x + 20 * d, iconY + 20 * d, (255 * k).toInt())
            drawWeatherGlyph(c, x, iconY, 13 * d, it.sky, it.day)
            c.restoreToCount(layer)
            if (mode == Mode.WIND) {
                // Wind direction pointer
                c.save(); c.translate(x, iconY + 25 * d); c.rotate(it.windDeg + 180f)
                c.drawLine(0f, -5 * d, 0f, 5 * d, paint(withAlpha(accent, (255 * k).toInt()), Paint.Style.STROKE, 1.8f * d))
                c.drawLine(0f, -5 * d, -3 * d, -1 * d, paint(withAlpha(accent, (255 * k).toInt()), Paint.Style.STROKE, 1.6f * d))
                c.drawLine(0f, -5 * d, 3 * d, -1 * d, paint(withAlpha(accent, (255 * k).toInt()), Paint.Style.STROKE, 1.6f * d))
                c.restore()
            } else if (it.precip > 0 && mode != Mode.RAIN) {
                tp.color = rainTagCol; tp.alpha = (255 * k).toInt(); tp.textSize = context.sp(10f); tp.typeface = font
                c.drawText("${it.precip}%", x, iconY + 28 * d, tp)
            }
            tp.color = if (sel) Color.WHITE else withAlpha(Color.WHITE, 230); tp.alpha = (255 * k).toInt()
            tp.textSize = context.sp(11f); tp.typeface = if (sel) boldFont else font
            c.drawText(if (i == 0) "Now" else fmtHour(it.time), x, height - 11 * d, tp)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Scrubbable small charts (Nowcast & AQI Sparkline)
// ---------------------------------------------------------------------------------------------

/** Scrubbable 15-minute rain intensity bars for the next 6 hours. */
@SuppressLint("ClickableViewAccessibility")
class NowcastView(ctx: Context) : View(ctx), Playable {
    var data: List<Double> = emptyList(); set(v) { field = v; invalidate() }
    var accent: Int = Color.HSVToColor(floatArrayOf(195f, 0.85f, 0.96f))
    var selectedIdx: Int = -1
    var onInspect: ((Int, Double) -> Unit)? = null

    private var prog = 0f
    private var anim: ValueAnimator? = null
    private val barP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = paint(withAlpha(Color.WHITE, 230)).apply { textSize = ctx.sp(10f); textAlign = Paint.Align.LEFT }.shade(ctx)

    override fun play() = replay()
    private fun replay() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1050L; interpolator = DecelerateInterpolator()
            addUpdateListener { prog = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    private fun inspectAt(x: Float) {
        if (data.isEmpty() || width <= 0) return
        val idx = ((x / width) * data.size).toInt().coerceIn(0, data.lastIndex)
        if (idx != selectedIdx) {
            selectedIdx = idx
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onInspect?.invoke(idx, data[idx])
            invalidate()
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); inspectAt(e.x); return true }
            MotionEvent.ACTION_MOVE -> { inspectAt(e.x); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                selectedIdx = -1; onInspect?.invoke(-1, 0.0); invalidate()
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        if (data.isEmpty()) return
        val d = context.dp(1f); val n = data.size
        val labelH = 20 * d; val chartH = height - labelH
        val gap = 3 * d; val bw = (width - gap * (n - 1)) / n
        val mx = max(2.0, data.max())
        val lightBlue = Color.HSVToColor(floatArrayOf(199f, 0.51f, 0.99f))
        val medBlue = Color.HSVToColor(floatArrayOf(202f, 0.78f, 0.97f))
        val heavyBlue = Color.HSVToColor(floatArrayOf(217f, 0.76f, 0.96f))
        val violentPurp = Color.HSVToColor(floatArrayOf(258f, 0.62f, 0.96f))

        data.forEachIndexed { i, v ->
            val k = ((prog * (n + 8) - i) / 8f).coerceIn(0f, 1f)
            val full = if (v < 0.05) 3 * d else (v / mx * chartH).toFloat().coerceAtLeast(5 * d)
            val h = full * k
            val col = when {
                v < 0.05 -> withAlpha(Color.WHITE, 64)
                v < 0.5 -> lightBlue
                v < 2 -> medBlue
                v < 5 -> heavyBlue
                else -> violentPurp
            }
            val x = i * (bw + gap)
            barP.color = if (i == selectedIdx) Color.WHITE else col
            c.drawRoundRect(x, chartH - h, x + bw, chartH, bw / 2, bw / 2, barP)
            if (i == selectedIdx) {
                c.drawLine(x + bw / 2, 0f, x + bw / 2, chartH, paint(withAlpha(accent, 180), Paint.Style.STROKE, 1.5f * d))
            }
            if (i % 4 == 0) c.drawText(if (i == 0) "Now" else "${i / 4}h", x, height - 4 * d, tp)
        }
    }
}

/** Scrubbable area sparkline (24h AQI forecast). */
@SuppressLint("ClickableViewAccessibility")
class SparkAreaView(ctx: Context) : View(ctx), Playable {
    private var values: List<Int> = emptyList()
    private var color: Int = Color.WHITE
    private var prog = 0f
    private var selectedIdx = -1
    private var anim: ValueAnimator? = null
    var onInspect: ((Int, Int) -> Unit)? = null

    private val path = Path(); private val area = Path(); private val seg = Path(); private val pm = PathMeasure()
    private val areaP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokeP = paint(Color.WHITE, Paint.Style.STROKE, ctx.dp(2.6f))
    private val tp = paint(withAlpha(Color.WHITE, 230)).apply { textSize = ctx.sp(10f) }.shade(ctx)

    fun set(v: List<Int>, col: Int) { values = v; color = col; invalidate() }

    override fun play() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1100L; interpolator = DecelerateInterpolator(1.3f)
            addUpdateListener { prog = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    private fun inspectAt(x: Float) {
        if (values.size < 2 || width <= 0) return
        val pad = context.dp(6f)
        val frac = ((x - pad) / (width - pad * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val idx = (frac * (values.size - 1)).roundToInt().coerceIn(0, values.lastIndex)
        if (idx != selectedIdx) {
            selectedIdx = idx
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onInspect?.invoke(idx, values[idx])
            invalidate()
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); inspectAt(e.x); return true }
            MotionEvent.ACTION_MOVE -> { inspectAt(e.x); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                selectedIdx = -1; onInspect?.invoke(-1, 0); invalidate()
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        val d = context.dp(1f); val pad = 6 * d; val labelH = 18 * d
        if (values.size < 2 || width <= 0 || height <= labelH + pad * 2 + 2) return
        val mn = values.min().toFloat(); val mx = max(values.max().toFloat(), mn + 10f)
        val w = width - pad * 2; val h = height - labelH - pad * 2
        fun x(i: Int) = pad + w * i / (values.size - 1)
        fun y(v: Int) = pad + h - (v - mn) / (mx - mn) * h

        path.reset(); area.reset()
        values.forEachIndexed { i, v ->
            if (i == 0) { path.moveTo(x(i), y(v)); area.moveTo(x(i), pad + h); area.lineTo(x(i), y(v)) }
            else {
                val cx = (x(i - 1) + x(i)) / 2
                path.cubicTo(cx, y(values[i - 1]), cx, y(v), x(i), y(v))
                area.cubicTo(cx, y(values[i - 1]), cx, y(v), x(i), y(v))
            }
        }
        area.lineTo(x(values.lastIndex), pad + h); area.close()
        areaP.shader = LinearGradient(0f, pad, 0f, pad + h, withAlpha(color, 120), withAlpha(color, 0), Shader.TileMode.CLAMP)
        areaP.alpha = (255 * prog).toInt()
        c.drawPath(area, areaP)
        pm.setPath(path, false); seg.reset()
        pm.getSegment(0f, pm.length * prog, seg, true)
        strokeP.color = color
        c.drawPath(seg, strokeP)

        val pk = values.indices.maxByOrNull { values[it] } ?: 0
        if (prog > 0.85f) {
            val k = (prog - 0.85f) / 0.15f
            c.drawCircle(x(pk), y(values[pk]), 7 * d * k, paint(withAlpha(color, 90)))
            c.drawCircle(x(pk), y(values[pk]), 4 * d * k, paint(Color.WHITE))
        }
        if (selectedIdx in values.indices) {
            val sx = x(selectedIdx); val sy = y(values[selectedIdx])
            c.drawLine(sx, pad, sx, pad + h, paint(withAlpha(Color.WHITE, 140), Paint.Style.STROKE, 1.2f * d))
            c.drawCircle(sx, sy, 8 * d, paint(withAlpha(color, 110)))
            c.drawCircle(sx, sy, 4.5f * d, paint(Color.WHITE))
        }
        tp.textAlign = Paint.Align.LEFT; c.drawText("Now", pad, height - 3 * d, tp)
        tp.textAlign = Paint.Align.CENTER; c.drawText("Peak ${values[pk]}", x(pk).coerceIn(pad + 32 * d, width - pad - 32 * d), height - 3 * d, tp)
        tp.textAlign = Paint.Align.RIGHT; c.drawText("+${values.size - 1}h", width - pad, height - 3 * d, tp)
    }
}

/** AQI scale bar using theme-synced spectrum stops with a bouncing marker. */
class SpectrumBarView(ctx: Context) : View(ctx), Playable {
    private var value = 0; private var shown = 0f
    private var stops: IntArray = WeatherText.let {
        intArrayOf(it.aqiColor(25), it.aqiColor(75), it.aqiColor(125), it.aqiColor(175), it.aqiColor(250), it.aqiColor(350))
    }
    private var anim: ValueAnimator? = null
    private val barP = Paint(Paint.ANTI_ALIAS_FLAG)

    fun set(v: Int, customStops: IntArray? = null) {
        value = v
        if (customStops != null && customStops.size == 6) stops = customStops
        invalidate()
    }

    override fun play() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, value.toFloat()).apply {
            duration = 1050L; startDelay = 120L; interpolator = OvershootInterpolator(1.1f)
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        val d = context.dp(1f); val h = 10 * d; val y = height / 2f
        val weights = floatArrayOf(50f, 50f, 50f, 50f, 100f, 100f)
        var x = 0f; val total = 400f; val gap = 2 * d
        for (i in stops.indices) {
            val w = width * weights[i] / total
            barP.color = stops[i]
            c.drawRoundRect(x + gap / 2, y - h / 2, x + w - gap / 2, y + h / 2, h / 2, h / 2, barP)
            x += w
        }
        val mx = (width * (shown.coerceIn(0f, 400f) / total))
        c.drawCircle(mx, y, 11 * d, paint(withAlpha(Color.WHITE, 55)))
        c.drawCircle(mx, y, 7.5f * d, paint(Color.WHITE))
    }
}

/** Slim progress pill with lifecycle-safe animation. */
class PillBar(ctx: Context, private val f: Float, private val col: Int) : View(ctx), Playable {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shown = 0f
    private var anim: ValueAnimator? = null

    override fun play() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, f.coerceIn(0f, 1f)).apply {
            duration = 880L; interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        p.color = withAlpha(Color.WHITE, 46); c.drawRoundRect(0f, 0f, width.toFloat(), h, h, h, p)
        p.color = col; c.drawRoundRect(0f, 0f, (width * shown).coerceAtLeast(h), h, h, h, p)
    }
}

// ---------------------------------------------------------------------------------------------
// Gauges, Compass, Scrubbable Solar Arc & Thermal Range Bar
// ---------------------------------------------------------------------------------------------

class RingGaugeView(ctx: Context) : View(ctx), Playable {
    private var target = 0f; private var shown = 0f; private var color = Color.WHITE
    private var center = ""; private var sub = ""
    private var anim: ValueAnimator? = null
    private val rect = RectF()
    private val trackP = paint(withAlpha(Color.WHITE, 48), Paint.Style.STROKE, ctx.dp(9f))
    private val sweepP = paint(Color.WHITE, Paint.Style.STROKE, ctx.dp(9f))
    private val tickP = paint(withAlpha(Color.WHITE, 56), Paint.Style.STROKE, ctx.dp(1.2f))
    private val tp = paint(Color.WHITE).apply { textAlign = Paint.Align.CENTER }.shade(ctx)
    private val sweepMat = Matrix()
    private var lastCx = -1f; private var lastColor = 0

    fun set(f: Float, col: Int, c: String, s: String = "") {
        target = f.coerceIn(0f, 1f); color = col; center = c; sub = s
        lastColor = 0; invalidate()
    }

    override fun play() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, target).apply {
            duration = 1050L; interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val d = context.dp(1f); val sw = 8.5f * d
        val s = (min(width, height) - sw - 8 * d).coerceAtLeast(10f)
        val l = (width - s) / 2f; val t = (height - s) / 2f
        val cx = width / 2f; val cy = height / 2f
        rect.set(l, t, l + s, t + s)
        trackP.strokeWidth = sw; sweepP.strokeWidth = sw

        // Subtle arc tick marks outside track
        val tr = s / 2f + sw * 0.72f
        for (i in 0..12) {
            val a = Math.toRadians(135.0 + i * (270.0 / 12))
            c.drawLine(cx + cos(a).toFloat() * (tr - 2 * d), cy + sin(a).toFloat() * (tr - 2 * d), cx + cos(a).toFloat() * tr, cy + sin(a).toFloat() * tr, tickP)
        }
        c.drawArc(rect, 135f, 270f, false, trackP)

        if (shown > 0.004f) {
            if (lastCx != cx || lastColor != color) {
                lastCx = cx; lastColor = color
                val sweep = SweepGradient(cx, cy, intArrayOf(withAlpha(color, 110), color, color), floatArrayOf(0f, 0.75f, 1f))
                sweepMat.setRotate(135f, cx, cy)
                sweep.setLocalMatrix(sweepMat)
                sweepP.shader = sweep
            }
            c.drawArc(rect, 135f, 270f * shown, false, sweepP)
            val a = Math.toRadians(135.0 + 270.0 * shown); val rr = s / 2f
            val ex = cx + (cos(a) * rr).toFloat(); val ey = cy + (sin(a) * rr).toFloat()
            c.drawCircle(ex, ey, sw * 1.1f, paint(withAlpha(color, 72)))
            c.drawCircle(ex, ey, sw * 0.48f, paint(Color.WHITE))
        }
        val fade = if (target <= 0f) 1f else (shown / target).coerceIn(0f, 1f)
        tp.color = Color.WHITE; tp.textSize = context.sp(if (center.length >= 5) 18f else 22f); tp.typeface = WFonts.bold(context); tp.alpha = (255 * fade).toInt()
        c.drawText(center, cx, cy + 4 * d, tp)
        if (sub.isNotEmpty()) {
            tp.textSize = context.sp(10f); tp.typeface = WFonts.regular(context); tp.color = withAlpha(Color.WHITE, 230); tp.alpha = (230 * fade).toInt()
            c.drawText(sub, cx, cy + 19 * d, tp)
        }
    }
}

class CompassView(ctx: Context) : View(ctx), Playable {
    private var deg = 0; private var speed = ""; private var shown = 0f; private var wob = 0f
    private var accent = Color.HSVToColor(floatArrayOf(172f, 0.72f, 0.92f))
    private var windSpeed = 12f
    private var loop: ValueAnimator? = null
    private var anim: ValueAnimator? = null
    private val ringP = paint(withAlpha(Color.WHITE, 85), Paint.Style.STROKE, ctx.dp(1.5f))
    private val tickP = paint(withAlpha(Color.WHITE, 120), Paint.Style.STROKE, ctx.dp(1f))
    private val arrowP = paint(accent)
    private val arrowPath = Path()
    private val tp = paint(withAlpha(Color.WHITE, 230)).apply { textAlign = Paint.Align.CENTER; typeface = WFonts.bold(ctx) }.shade(ctx)

    fun set(d: Int, s: String, acc: Int = accent, kmh: Double = 12.0) {
        deg = d; speed = s; accent = acc; windSpeed = kmh.toFloat(); invalidate()
    }

    override fun play() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, deg.toFloat()).apply {
            duration = 1150L; interpolator = OvershootInterpolator(0.9f)
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val amp = (2.5f + windSpeed / 16f).coerceIn(2.5f, 8f)
        loop = loopAnim(2800L) { wob = sin(it * 2 * Math.PI.toFloat()) * amp; invalidate() }.also { it.start() }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel(); loop?.cancel(); loop = null; super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = (min(width, height) / 2f - context.dp(6f)).coerceAtLeast(10f)
        c.drawCircle(cx, cy, r, ringP)
        for (i in 0 until 36) {
            val a = Math.toRadians(i * 10.0 - 90)
            val len = if (i % 9 == 0) context.dp(8f) else if (i % 3 == 0) context.dp(5.5f) else context.dp(3.5f)
            c.drawLine(cx + cos(a).toFloat() * (r - len), cy + sin(a).toFloat() * (r - len), cx + cos(a).toFloat() * r, cy + sin(a).toFloat() * r, tickP)
        }
        tp.textSize = context.sp(10f); tp.color = withAlpha(Color.WHITE, 230)
        c.drawText("N", cx, cy - r + context.dp(19f), tp); c.drawText("S", cx, cy + r - context.dp(10f), tp)
        c.drawText("E", cx + r - context.dp(11f), cy + context.dp(3.5f), tp); c.drawText("W", cx - r + context.dp(11f), cy + context.dp(3.5f), tp)

        c.save(); c.rotate(shown + 180f + wob, cx, cy)
        arrowPath.reset()
        arrowPath.moveTo(cx, cy - r * 0.62f)
        arrowPath.lineTo(cx - context.dp(7f), cy + context.dp(4f))
        arrowPath.lineTo(cx, cy - context.dp(2f))
        arrowPath.lineTo(cx + context.dp(7f), cy + context.dp(4f))
        arrowPath.close()
        arrowP.color = accent
        c.drawPath(arrowPath, arrowP)
        c.drawCircle(cx, cy + r * 0.56f, context.dp(3f), paint(withAlpha(Color.WHITE, 180)))
        c.restore()

        tp.textSize = context.sp(12f); tp.color = Color.WHITE
        c.drawText(speed, cx, cy + r * 0.42f, tp)
    }
}

/** Interactive solar trajectory arc highlighting Golden Hour; supports finger drag scrubbing. */
@SuppressLint("ClickableViewAccessibility")
class SunArcView(ctx: Context) : View(ctx), Playable {
    private var progress = -1f; private var rise = ""; private var setT = ""
    private var shown = 0f; private var pulse = 0f
    private var scrubFrac: Float? = null
    private var loop: ValueAnimator? = null
    private var anim: ValueAnimator? = null
    var onScrub: ((Float?) -> Unit)? = null

    private val rect = RectF()
    private val horizonP = paint(withAlpha(Color.WHITE, 85), Paint.Style.STROKE, ctx.dp(1f))
    private val dashP = paint(withAlpha(Color.WHITE, 98), Paint.Style.STROKE, ctx.dp(2f)).apply { pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f) }
    private val goldenP = paint(Color.HSVToColor(floatArrayOf(32f, 0.78f, 1f)), Paint.Style.STROKE, ctx.dp(3.5f))
    private val arcP = paint(Color.HSVToColor(floatArrayOf(43f, 0.78f, 1f)), Paint.Style.STROKE, ctx.dp(3.8f))
    private val tp = paint(withAlpha(Color.WHITE, 242)).apply { textSize = ctx.sp(12f); typeface = WFonts.medium(ctx) }.shade(ctx)

    fun set(p: Float, r: String, s: String) { progress = p; rise = r; setT = s; invalidate() }

    override fun play() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, progress.coerceAtLeast(0f)).apply {
            duration = 1300L; interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        loop = loopAnim(2200L) { pulse = it; invalidate() }.also { it.start() }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); loop?.cancel(); loop = null; super.onDetachedFromWindow() }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val pad = context.dp(18f)
        val span = (width - pad * 2).coerceAtLeast(1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val f = ((e.x - pad) / span).coerceIn(0f, 1f)
                scrubFrac = f; onScrub?.invoke(f); invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                scrubFrac = null; onScrub?.invoke(null); invalidate()
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        val pad = context.dp(18f); val base = height - context.dp(28f)
        val rad = min((width - pad * 2) / 2f, base - context.dp(10f)).coerceAtLeast(10f)
        val cx = width / 2f
        rect.set(cx - rad, base - rad, cx + rad, base + rad)
        c.drawLine(pad - 6, base, width - pad + 6, base, horizonP)
        c.drawArc(rect, 180f, 180f, false, dashP)
        // Golden hour twilight zones at both ends of the arc
        goldenP.alpha = 135
        c.drawArc(rect, 180f, 22f, false, goldenP)
        c.drawArc(rect, 338f, 22f, false, goldenP)

        val activeFrac = scrubFrac ?: (if (progress in 0f..1f) shown else -1f)
        val sunCol = Color.HSVToColor(floatArrayOf(43f, 0.78f, 1f))
        if (activeFrac in 0f..1f) {
            c.drawArc(rect, 180f, 180f * activeFrac, false, arcP)
            val a = Math.toRadians(180.0 + 180.0 * activeFrac)
            val x = cx + cos(a).toFloat() * rad; val y = base + sin(a).toFloat() * rad
            c.drawCircle(x, y, context.dp(11f + 8f * pulse), paint(withAlpha(sunCol, (72 * (1f - pulse)).toInt())))
            c.drawCircle(x, y, context.dp(7f), paint(sunCol))
            c.drawCircle(x, y, context.dp(3.2f), paint(Color.WHITE))
        }
        tp.textAlign = Paint.Align.LEFT; c.drawText("\u2191 $rise", pad, height - context.dp(6f), tp)
        tp.textAlign = Paint.Align.RIGHT; c.drawText("\u2193 $setT", width - pad, height - context.dp(6f), tp)
    }
}

/** Thermal gradient day range bar with optional glowing live-temperature marker dot on Today. */
class RangeBarView(ctx: Context) : View(ctx), Playable {
    private var lo = 0f; private var hi = 1f; private var gl = 0f; private var gh = 1f
    private var nowVal: Float? = null
    private var k = 0f; private var delay = 0L
    private var anim: ValueAnimator? = null
    private val barP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackP = paint(withAlpha(Color.WHITE, 56))
    private val dotP = paint(Color.WHITE)

    fun set(l: Float, h: Float, gMin: Float, gMax: Float, delay: Long = 0L, currentVal: Float? = null) {
        lo = l; hi = h; gl = gMin; gh = gMax; this.delay = delay; nowVal = currentVal; k = 0f; invalidate()
    }

    override fun play() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 680L; startDelay = delay; interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { k = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        val h = context.dp(6f); val y = height / 2f; val span = (gh - gl).coerceAtLeast(1f)
        c.drawRoundRect(0f, y - h / 2, width.toFloat(), y + h / 2, h, h, trackP)
        val a = ((lo - gl) / span * width).coerceIn(0f, width.toFloat())
        val b0 = ((hi - gl) / span * width).coerceIn(a + h, width.toFloat())
        val b = a + (b0 - a) * k
        barP.shader = LinearGradient(a, 0f, b0.coerceAtLeast(a + 2), 0f, WeatherTheme.thermalGradient(lo.toDouble()), WeatherTheme.thermalGradient(hi.toDouble()), Shader.TileMode.CLAMP)
        c.drawRoundRect(a, y - h / 2, b.coerceAtLeast(a + h), y + h / 2, h, h, barP)

        nowVal?.let { nv ->
            if (k > 0.7f) {
                val nx = ((nv - gl) / span * width).coerceIn(a + h * 0.5f, b0 - h * 0.5f)
                c.drawCircle(nx, y, h * 0.95f, paint(withAlpha(Color.BLACK, 110)))
                c.drawCircle(nx, y, h * 0.65f, dotP)
            }
        }
    }
}
