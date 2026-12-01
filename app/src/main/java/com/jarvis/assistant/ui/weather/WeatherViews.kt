package com.jarvis.assistant.ui.weather

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.res.ResourcesCompat
import com.jarvis.assistant.R
import com.jarvis.assistant.util.Sky
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.*

internal fun Context.dp(v: Float) = v * resources.displayMetrics.density
internal fun Context.sp(v: Float) = v * resources.displayMetrics.scaledDensity

/** App fonts with safe fallbacks. */
internal object WFonts {
    private fun load(c: Context, id: Int, fb: Typeface): Typeface = try { ResourcesCompat.getFont(c, id) ?: fb } catch (e: Exception) { fb }
    fun regular(c: Context) = load(c, R.font.jarvis_display_regular, Typeface.DEFAULT)
    fun medium(c: Context) = load(c, R.font.jarvis_display_medium, Typeface.create("sans-serif-medium", Typeface.NORMAL))
    fun bold(c: Context) = load(c, R.font.jarvis_display_bold, Typeface.DEFAULT_BOLD)
    fun thin(): Typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
}

internal fun paint(color: Int = Color.WHITE, style: Paint.Style = Paint.Style.FILL, width: Float = 0f) =
    Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; this.style = style; strokeWidth = width; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

private fun withAlpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

// ---------------------------------------------------------------------------------------------
// Weather glyphs and moon
// ---------------------------------------------------------------------------------------------

/** Vector-drawn weather glyph, no drawable assets needed. */
class WeatherIconView(ctx: Context) : View(ctx) {
    var sky: Sky = Sky.CLEAR
    var day: Boolean = true
    fun set(s: Sky, isDay: Boolean) { sky = s; day = isDay; invalidate() }
    override fun onDraw(c: Canvas) { drawWeatherGlyph(c, width / 2f, height / 2f, min(width, height) / 2f, sky, day) }
}

internal fun drawWeatherGlyph(c: Canvas, cx: Float, cy: Float, r: Float, sky: Sky, day: Boolean) {
    val sun = paint(0xFFFFC83D.toInt()); val moon = paint(0xFFE8ECF8.toInt())
    val cloud = paint(0xFFF1F5FB.toInt()); val dark = paint(0xFF9AA8C0.toInt())
    val line = paint(0xFFFFC83D.toInt(), Paint.Style.STROKE, r * 0.09f)
    fun body(x: Float, y: Float, s: Float) {
        if (day) {
            c.drawCircle(x, y, s * 0.42f, sun)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                c.drawLine(x + cos(a).toFloat() * s * 0.58f, y + sin(a).toFloat() * s * 0.58f, x + cos(a).toFloat() * s * 0.78f, y + sin(a).toFloat() * s * 0.78f, line)
            }
        } else {
            val save = c.saveLayer(x - s, y - s, x + s, y + s, null)
            c.drawCircle(x, y, s * 0.46f, moon)
            c.drawCircle(x + s * 0.22f, y - s * 0.14f, s * 0.4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
            c.restoreToCount(save)
        }
    }
    fun cloudShape(x: Float, y: Float, s: Float, p: Paint) {
        c.drawCircle(x - s * 0.3f, y + s * 0.08f, s * 0.26f, p)
        c.drawCircle(x + s * 0.02f, y - s * 0.12f, s * 0.34f, p)
        c.drawCircle(x + s * 0.34f, y + s * 0.1f, s * 0.24f, p)
        c.drawRoundRect(x - s * 0.55f, y + s * 0.02f, x + s * 0.58f, y + s * 0.34f, s * 0.16f, s * 0.16f, p)
    }
    val drop = paint(0xFF5AB4FF.toInt(), Paint.Style.STROKE, r * 0.09f)
    val flake = paint(Color.WHITE, Paint.Style.STROKE, r * 0.07f)
    when (sky) {
        Sky.CLEAR -> body(cx, cy, r)
        Sky.PARTLY -> { body(cx - r * 0.22f, cy - r * 0.22f, r * 0.8f); cloudShape(cx + r * 0.1f, cy + r * 0.2f, r * 0.9f, cloud) }
        Sky.CLOUDY -> { cloudShape(cx - r * 0.2f, cy - r * 0.15f, r * 0.7f, dark); cloudShape(cx + r * 0.05f, cy + r * 0.1f, r * 0.95f, cloud) }
        Sky.FOG -> {
            cloudShape(cx, cy - r * 0.28f, r * 0.9f, dark)
            for (i in 0..2) c.drawLine(cx - r * 0.6f + i * r * 0.1f, cy + r * 0.28f + i * r * 0.22f, cx + r * 0.6f - i * r * 0.1f, cy + r * 0.28f + i * r * 0.22f, paint(0xFFCBD5E1.toInt(), Paint.Style.STROKE, r * 0.08f))
        }
        Sky.DRIZZLE, Sky.RAIN -> {
            cloudShape(cx, cy - r * 0.25f, r * 0.95f, if (sky == Sky.RAIN) dark else cloud)
            val n = if (sky == Sky.RAIN) 3 else 2
            for (i in 0 until n) { val x = cx - r * 0.32f + i * r * 0.32f; c.drawLine(x, cy + r * 0.3f, x - r * 0.1f, cy + r * 0.62f, drop) }
        }
        Sky.SNOW -> {
            cloudShape(cx, cy - r * 0.25f, r * 0.95f, cloud)
            for (i in 0..2) { val x = cx - r * 0.34f + i * r * 0.34f; val y = cy + r * 0.5f; c.drawLine(x - r * 0.08f, y, x + r * 0.08f, y, flake); c.drawLine(x, y - r * 0.08f, x, y + r * 0.08f, flake) }
        }
        Sky.STORM -> {
            cloudShape(cx, cy - r * 0.28f, r * 0.95f, dark)
            val bolt = Path().apply {
                moveTo(cx + r * 0.05f, cy + r * 0.05f); lineTo(cx - r * 0.18f, cy + r * 0.42f); lineTo(cx, cy + r * 0.42f)
                lineTo(cx - r * 0.1f, cy + r * 0.8f); lineTo(cx + r * 0.25f, cy + r * 0.32f); lineTo(cx + r * 0.06f, cy + r * 0.32f); close()
            }
            c.drawPath(bolt, sun)
        }
    }
}

/** Draws a moon disc with its real phase (0 new .. 0.5 full .. 1 new). */
internal fun drawMoonDisc(c: Canvas, cx: Float, cy: Float, r: Float, phase: Double) {
    val dark = paint(0xFF2B3552.toInt()); val lit = paint(0xFFF3F1E4.toInt())
    c.drawCircle(cx, cy, r, dark)
    val waxing = phase < 0.5
    val k = cos(2 * Math.PI * phase).toFloat()
    val save = c.save()
    c.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
    c.drawRect(if (waxing) cx else cx - r, cy - r, if (waxing) cx + r else cx, cy + r, lit)
    val ell = RectF(cx - abs(k) * r, cy - r, cx + abs(k) * r, cy + r)
    c.drawOval(ell, if (k > 0) dark else lit)
    c.restoreToCount(save)
    c.drawCircle(cx, cy, r, paint(0x44FFFFFF, Paint.Style.STROKE, r * 0.04f))
}

class MoonView(ctx: Context) : View(ctx) {
    private var phase = 0.0
    fun set(p: Double) { phase = p; invalidate() }
    override fun onDraw(c: Canvas) {
        val r = min(width, height) / 2f - context.dp(6f)
        c.drawCircle(width / 2f, height / 2f, r * 1.25f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(width / 2f, height / 2f, r * 1.25f, intArrayOf(0x44DCE6FF, 0x00DCE6FF), floatArrayOf(0.6f, 1f), Shader.TileMode.CLAMP)
        })
        drawMoonDisc(c, width / 2f, height / 2f, r, phase)
    }
}

// ---------------------------------------------------------------------------------------------
// Icons
// ---------------------------------------------------------------------------------------------

enum class Glyph { BACK, STAR, STAR_FILLED, REFRESH, SLIDERS, SEARCH, SPEAKER, STOP, EXPAND, CLOSE, UP, DOWN, PIN }

/** Crisp vector icons drawn on canvas, tinted with [tint]. */
class IconView(ctx: Context, var glyph: Glyph, var tint: Int = Color.WHITE) : View(ctx) {
    fun set(g: Glyph) { glyph = g; invalidate() }
    override fun onDraw(c: Canvas) {
        val s = min(width, height) * 0.5f; val cx = width / 2f; val cy = height / 2f
        val st = paint(tint, Paint.Style.STROKE, s * 0.14f)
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
                if (glyph == Glyph.STAR_FILLED) c.drawPath(path, paint(0xFFFBBF24.toInt())) else c.drawPath(path, st)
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
                    c.drawCircle(cx + (if (i == 1) -0.3f else if (i == 0) 0.3f else 0.1f) * s, y, s * 0.2f, paint(tint).also { it.style = Paint.Style.FILL })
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
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Hourly chart
// ---------------------------------------------------------------------------------------------

/** Scrolling hourly chart. Modes: temperature, feels-like, rain chance and wind. Tap a column to inspect it. */
class HourlyChartView(ctx: Context) : View(ctx) {
    enum class Mode { TEMP, FEELS, RAIN, WIND }
    data class Item(val time: LocalDateTime, val temp: Double, val feels: Double, val precip: Int, val mm: Double, val wind: Double, val sky: Sky, val day: Boolean)

    var items: List<Item> = emptyList(); set(v) { field = v; requestLayout(); invalidate() }
    var mode: Mode = Mode.TEMP; set(v) { field = v; invalidate() }
    var selected: Int = 0; set(v) { field = v; invalidate() }
    var accent: Int = 0xFF5EEAD4.toInt()
    var fmtTemp: (Double) -> String = { "${it.roundToInt()}\u00B0" }
    var fmtWind: (Double) -> String = { "${it.roundToInt()}" }
    var fmtHour: (LocalDateTime) -> String = { "${it.hour}" }
    var onSelect: ((Int) -> Unit)? = null

    private val colW = ctx.dp(62f)
    private val tp = paint().apply { textAlign = Paint.Align.CENTER }
    private var downX = 0f
    private val font = WFonts.medium(ctx)

    init { isClickable = true; setOnClickListener { val i = (downX / colW).toInt(); if (i in items.indices) { selected = i; onSelect?.invoke(i) } } }
    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_DOWN) downX = e.x; return super.onTouchEvent(e) }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((colW * items.size).toInt().coerceAtLeast(1), context.dp(232f).toInt())

    private fun value(i: Item): Double = when (mode) { Mode.TEMP -> i.temp; Mode.FEELS -> i.feels; Mode.RAIN -> i.precip.toDouble(); Mode.WIND -> i.wind }

    override fun onDraw(c: Canvas) {
        if (items.isEmpty()) return
        val d = context.dp(1f)
        val top = 52 * d; val chartH = 78 * d; val chartBottom = top + chartH
        val iconY = chartBottom + 34 * d
        val vals = items.map { value(it) }
        val mn = if (mode == Mode.RAIN || mode == Mode.WIND) 0.0 else vals.min()
        val mx = when (mode) { Mode.RAIN -> 100.0; Mode.WIND -> max(20.0, vals.max()); else -> vals.max() }
        val span = (mx - mn).coerceAtLeast(1.0)
        fun y(v: Double) = chartBottom - ((v - mn) / span * chartH).toFloat()

        // night shading, day dividers, selection
        var prevDate = items[0].time.toLocalDate()
        items.forEachIndexed { i, it ->
            val x0 = colW * i
            if (!it.day) c.drawRect(x0, 0f, x0 + colW, height.toFloat(), paint(0x18000000))
            if (it.time.toLocalDate() != prevDate) {
                c.drawLine(x0, 6 * d, x0, height - 6 * d, paint(0x33FFFFFF, Paint.Style.STROKE, d))
                prevDate = it.time.toLocalDate()
            }
            if (i == 0 || it.time.hour == 0) {
                tp.textAlign = Paint.Align.LEFT; tp.color = 0xCCFFFFFF.toInt(); tp.textSize = context.sp(11f); tp.typeface = WFonts.bold(context)
                c.drawText(it.time.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).uppercase(), x0 + 8 * d, 18 * d, tp)
                tp.textAlign = Paint.Align.CENTER
            }
        }
        if (selected in items.indices) {
            val x0 = colW * selected + 3 * d
            c.drawRoundRect(x0, 26 * d, x0 + colW - 6 * d, height - 4 * d, 16 * d, 16 * d, paint(0x22FFFFFF))
            c.drawRoundRect(x0, 26 * d, x0 + colW - 6 * d, height - 4 * d, 16 * d, 16 * d, paint(withAlpha(accent, 150), Paint.Style.STROKE, 1.2f * d))
        }

        if (mode == Mode.TEMP || mode == Mode.FEELS) {
            val path = Path(); val area = Path()
            items.forEachIndexed { i, it ->
                val x = colW * i + colW / 2; val yy = y(vals[i])
                if (i == 0) { path.moveTo(x, yy); area.moveTo(x, chartBottom + 12 * d); area.lineTo(x, yy) }
                else {
                    val px = colW * (i - 1) + colW / 2; val py = y(vals[i - 1]); val cx = (px + x) / 2
                    path.cubicTo(cx, py, cx, yy, x, yy); area.cubicTo(cx, py, cx, yy, x, yy)
                }
            }
            area.lineTo(colW * (items.size - 1) + colW / 2, chartBottom + 12 * d); area.close()
            c.drawPath(area, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, top, 0f, chartBottom + 12 * d, withAlpha(accent, 90), withAlpha(accent, 0), Shader.TileMode.CLAMP) })
            c.drawPath(path, paint(accent, Paint.Style.STROKE, 2.6f * d))
        }

        items.forEachIndexed { i, it ->
            val x = colW * i + colW / 2; val v = vals[i]
            val sel = i == selected
            tp.typeface = font
            when (mode) {
                Mode.TEMP, Mode.FEELS -> {
                    c.drawCircle(x, y(v), (if (sel) 5.5f else 3.5f) * d, paint(Color.WHITE))
                    if (sel) c.drawCircle(x, y(v), 9f * d, paint(withAlpha(accent, 80)))
                    tp.color = Color.WHITE; tp.textSize = context.sp(if (sel) 16f else 14f); tp.typeface = WFonts.bold(context)
                    c.drawText(fmtTemp(v), x, y(v) - 12 * d, tp)
                }
                Mode.RAIN -> {
                    val h = (v / 100.0 * chartH).toFloat().coerceAtLeast(3 * d)
                    c.drawRoundRect(x - 9 * d, chartBottom - h, x + 9 * d, chartBottom, 9 * d, 9 * d,
                        Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, chartBottom - h, 0f, chartBottom, 0xFF7DD3FC.toInt(), 0xFF3B82F6.toInt(), Shader.TileMode.CLAMP) })
                    tp.color = Color.WHITE; tp.textSize = context.sp(13f); tp.typeface = WFonts.bold(context)
                    c.drawText("${it.precip}%", x, chartBottom - h - 8 * d, tp)
                }
                Mode.WIND -> {
                    val h = (v / mx * chartH).toFloat().coerceAtLeast(3 * d)
                    c.drawRoundRect(x - 9 * d, chartBottom - h, x + 9 * d, chartBottom, 9 * d, 9 * d,
                        Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, chartBottom - h, 0f, chartBottom, 0xFF5EEAD4.toInt(), 0xFF0EA5A5.toInt(), Shader.TileMode.CLAMP) })
                    tp.color = Color.WHITE; tp.textSize = context.sp(13f); tp.typeface = WFonts.bold(context)
                    c.drawText(fmtWind(v), x, chartBottom - h - 8 * d, tp)
                }
            }
            drawWeatherGlyph(c, x, iconY, 13 * d, it.sky, it.day)
            if (it.precip > 0 && mode != Mode.RAIN) {
                tp.color = 0xFF8CCBFF.toInt(); tp.textSize = context.sp(10f); tp.typeface = font
                c.drawText("${it.precip}%", x, iconY + 28 * d, tp)
            }
            tp.color = if (sel) Color.WHITE else 0xCCFFFFFF.toInt(); tp.textSize = context.sp(11f); tp.typeface = if (sel) WFonts.bold(context) else font
            c.drawText(if (i == 0) "Now" else fmtHour(it.time), x, height - 12 * d, tp)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Small charts
// ---------------------------------------------------------------------------------------------

/** 15-minute rain bars for the next hours. */
class NowcastView(ctx: Context) : View(ctx) {
    var data: List<Double> = emptyList(); set(v) { field = v; invalidate() }
    override fun onDraw(c: Canvas) {
        if (data.isEmpty()) return
        val d = context.dp(1f); val n = data.size
        val labelH = 20 * d; val chartH = height - labelH
        val gap = 3 * d; val bw = (width - gap * (n - 1)) / n
        val mx = max(2.0, data.max())
        val tp = paint(0xB3FFFFFF.toInt()).apply { textSize = context.sp(10f); textAlign = Paint.Align.LEFT }
        data.forEachIndexed { i, v ->
            val h = if (v < 0.05) 2 * d else (v / mx * chartH).toFloat().coerceAtLeast(5 * d)
            val col = when { v < 0.05 -> 0x33FFFFFF; v < 0.5 -> 0xFF7DD3FC.toInt(); v < 2 -> 0xFF38BDF8.toInt(); v < 5 -> 0xFF3B82F6.toInt(); else -> 0xFF8B5CF6.toInt() }
            val x = i * (bw + gap)
            c.drawRoundRect(x, chartH - h, x + bw, chartH, bw / 2, bw / 2, paint(col))
            if (i % 4 == 0) c.drawText(if (i == 0) "Now" else "${i / 4}h", x, height - 4 * d, tp)
        }
    }
}

/** Smooth area sparkline. */
class SparkAreaView(ctx: Context) : View(ctx) {
    var values: List<Int> = emptyList(); var color: Int = Color.WHITE
    fun set(v: List<Int>, col: Int) { values = v; color = col; invalidate() }
    override fun onDraw(c: Canvas) {
        if (values.size < 2) return
        val d = context.dp(1f); val pad = 6 * d; val labelH = 18 * d
        val mn = values.min().toFloat(); val mx = max(values.max().toFloat(), mn + 10f)
        val w = width - pad * 2; val h = height - labelH - pad * 2
        fun x(i: Int) = pad + w * i / (values.size - 1)
        fun y(v: Int) = pad + h - (v - mn) / (mx - mn) * h
        val path = Path(); val area = Path()
        values.forEachIndexed { i, v ->
            if (i == 0) { path.moveTo(x(i), y(v)); area.moveTo(x(i), pad + h); area.lineTo(x(i), y(v)) }
            else { val cx = (x(i - 1) + x(i)) / 2; path.cubicTo(cx, y(values[i - 1]), cx, y(v), x(i), y(v)); area.cubicTo(cx, y(values[i - 1]), cx, y(v), x(i), y(v)) }
        }
        area.lineTo(x(values.lastIndex), pad + h); area.close()
        c.drawPath(area, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, pad, 0f, pad + h, withAlpha(color, 110), withAlpha(color, 0), Shader.TileMode.CLAMP) })
        c.drawPath(path, paint(color, Paint.Style.STROKE, 2.4f * d))
        val pk = values.indices.maxByOrNull { values[it] } ?: 0
        c.drawCircle(x(pk), y(values[pk]), 4 * d, paint(Color.WHITE))
        val tp = paint(0xB3FFFFFF.toInt()).apply { textSize = context.sp(10f) }
        tp.textAlign = Paint.Align.LEFT; c.drawText("Now", pad, height - 3 * d, tp)
        tp.textAlign = Paint.Align.CENTER; c.drawText("Peak ${values[pk]}", x(pk).coerceIn(pad + 30 * d, width - pad - 30 * d), height - 3 * d, tp)
        tp.textAlign = Paint.Align.RIGHT; c.drawText("+${values.size - 1}h", width - pad, height - 3 * d, tp)
    }
}

/** AQI scale bar with a marker. */
class SpectrumBarView(ctx: Context) : View(ctx) {
    private var value = 0
    fun set(v: Int) { value = v; invalidate() }
    override fun onDraw(c: Canvas) {
        val d = context.dp(1f); val h = 10 * d; val y = height / 2f
        val stops = intArrayOf(0xFF4ADE80.toInt(), 0xFFFACC15.toInt(), 0xFFFB923C.toInt(), 0xFFF87171.toInt(), 0xFFC084FC.toInt(), 0xFF9F1239.toInt())
        val weights = floatArrayOf(50f, 50f, 50f, 50f, 100f, 100f)
        var x = 0f; val total = 400f; val gap = 2 * d
        for (i in stops.indices) {
            val w = width * weights[i] / total
            c.drawRoundRect(x + gap / 2, y - h / 2, x + w - gap / 2, y + h / 2, h / 2, h / 2, paint(stops[i]))
            x += w
        }
        val mx = (width * (value.coerceIn(0, 400) / total))
        c.drawCircle(mx, y, 9 * d, paint(0x55000000))
        c.drawCircle(mx, y, 7 * d, paint(Color.WHITE))
    }
}

/** Slim progress pill. */
class PillBar(ctx: Context, private val f: Float, private val col: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shown = 0f
    init { ValueAnimator.ofFloat(0f, f).apply { duration = 800; interpolator = DecelerateInterpolator(); addUpdateListener { shown = it.animatedValue as Float; invalidate() }; start() } }
    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        p.color = 0x2EFFFFFF; c.drawRoundRect(0f, 0f, width.toFloat(), h, h, h, p)
        p.color = col; c.drawRoundRect(0f, 0f, (width * shown).coerceAtLeast(h), h, h, h, p)
    }
}

// ---------------------------------------------------------------------------------------------
// Gauges
// ---------------------------------------------------------------------------------------------

/** Animated ring gauge with a gradient sweep and centre text. */
class RingGaugeView(ctx: Context) : View(ctx) {
    private var target = 0f; private var shown = 0f; private var color = Color.WHITE; private var center = ""; private var sub = ""
    private var anim: ValueAnimator? = null
    fun set(f: Float, col: Int, c: String, s: String = "") {
        target = f.coerceIn(0f, 1f); color = col; center = c; sub = s
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, target).apply { duration = 900; interpolator = DecelerateInterpolator(); addUpdateListener { shown = it.animatedValue as Float; invalidate() }; start() }
    }
    override fun onDraw(c: Canvas) {
        val d = context.dp(1f); val sw = 9 * d
        val s = min(width, height) - sw - 4 * d; val l = (width - s) / 2; val t = (height - s) / 2
        val rect = RectF(l, t, l + s, t + s)
        c.drawArc(rect, 135f, 270f, false, paint(0x28FFFFFF, Paint.Style.STROKE, sw))
        if (shown > 0.004f) {
            val sweep = SweepGradient(width / 2f, height / 2f, intArrayOf(withAlpha(color, 110), color, color), floatArrayOf(0f, 0.75f, 1f))
            sweep.setLocalMatrix(Matrix().apply { postRotate(135f, width / 2f, height / 2f) })
            c.drawArc(rect, 135f, 270f * shown, false, paint(color, Paint.Style.STROKE, sw).apply { shader = sweep })
        }
        val tp = paint(Color.WHITE).apply { textAlign = Paint.Align.CENTER; textSize = context.sp(24f); typeface = WFonts.bold(context) }
        c.drawText(center, width / 2f, height / 2f + 4 * d, tp)
        if (sub.isNotEmpty()) { tp.textSize = context.sp(10f); tp.typeface = WFonts.regular(context); tp.color = 0xB3FFFFFF.toInt(); c.drawText(sub, width / 2f, height / 2f + 20 * d, tp) }
    }
}

class CompassView(ctx: Context) : View(ctx) {
    private var deg = 0; private var speed = ""; private var shown = 0f
    fun set(d: Int, s: String) {
        deg = d; speed = s
        ValueAnimator.ofFloat(0f, d.toFloat()).apply { duration = 1000; interpolator = DecelerateInterpolator(); addUpdateListener { shown = it.animatedValue as Float; invalidate() }; start() }
    }
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = min(width, height) / 2f - context.dp(6f)
        c.drawCircle(cx, cy, r, paint(0x44FFFFFF, Paint.Style.STROKE, context.dp(1.5f)))
        for (i in 0 until 36) {
            val a = Math.toRadians(i * 10.0 - 90); val len = if (i % 9 == 0) context.dp(8f) else context.dp(4f)
            c.drawLine(cx + cos(a).toFloat() * (r - len), cy + sin(a).toFloat() * (r - len), cx + cos(a).toFloat() * r, cy + sin(a).toFloat() * r, paint(0x66FFFFFF, Paint.Style.STROKE, context.dp(1f)))
        }
        val tp = paint(0xCCFFFFFF.toInt()).apply { textAlign = Paint.Align.CENTER; textSize = context.sp(10f); typeface = WFonts.bold(context) }
        c.drawText("N", cx, cy - r + context.dp(20f), tp); c.drawText("S", cx, cy + r - context.dp(11f), tp)
        c.drawText("E", cx + r - context.dp(12f), cy + context.dp(4f), tp); c.drawText("W", cx - r + context.dp(12f), cy + context.dp(4f), tp)
        c.save(); c.rotate(shown + 180f, cx, cy)  // arrow points where the wind is blowing to
        val arrow = Path().apply { moveTo(cx, cy - r * 0.62f); lineTo(cx - context.dp(7f), cy + context.dp(4f)); lineTo(cx, cy - context.dp(2f)); lineTo(cx + context.dp(7f), cy + context.dp(4f)); close() }
        c.drawPath(arrow, paint(0xFF5EEAD4.toInt())); c.restore()
        tp.textSize = context.sp(12f); tp.color = Color.WHITE
        c.drawText(speed, cx, cy + r * 0.64f, tp)
    }
}

class SunArcView(ctx: Context) : View(ctx) {
    private var progress = -1f; private var rise = ""; private var setT = ""; private var shown = 0f
    fun set(p: Float, r: String, s: String) {
        progress = p; rise = r; setT = s
        ValueAnimator.ofFloat(0f, p.coerceAtLeast(0f)).apply { duration = 1100; interpolator = DecelerateInterpolator(); addUpdateListener { shown = it.animatedValue as Float; invalidate() }; start() }
    }
    override fun onDraw(c: Canvas) {
        val pad = context.dp(18f); val base = height - context.dp(28f); val rad = min((width - pad * 2) / 2f, base - context.dp(10f))
        val cx = width / 2f
        val rect = RectF(cx - rad, base - rad, cx + rad, base + rad)
        c.drawLine(pad - 6, base, width - pad + 6, base, paint(0x44FFFFFF, Paint.Style.STROKE, context.dp(1f)))
        c.drawArc(rect, 180f, 180f, false, paint(0x55FFFFFF, Paint.Style.STROKE, context.dp(2f)).apply { pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f) })
        if (progress in 0f..1f) {
            c.drawArc(rect, 180f, 180f * shown, false, paint(0xFFFFC83D.toInt(), Paint.Style.STROKE, context.dp(3.5f)))
            val a = Math.toRadians(180.0 + 180.0 * shown)
            val x = cx + cos(a).toFloat() * rad; val y = base + sin(a).toFloat() * rad
            c.drawCircle(x, y, context.dp(13f), paint(0x33FFC83D)); c.drawCircle(x, y, context.dp(7f), paint(0xFFFFC83D.toInt()))
        }
        val tp = paint(0xE6FFFFFF.toInt()).apply { textSize = context.sp(12f); typeface = WFonts.medium(context) }
        tp.textAlign = Paint.Align.LEFT; c.drawText("\u2191 $rise", pad, height - context.dp(6f), tp)
        tp.textAlign = Paint.Align.RIGHT; c.drawText("\u2193 $setT", width - pad, height - context.dp(6f), tp)
    }
}

/** Day range bar: where the day's min..max sits inside the 10-day min..max. */
class RangeBarView(ctx: Context) : View(ctx) {
    private var lo = 0f; private var hi = 1f; private var gl = 0f; private var gh = 1f
    fun set(l: Float, h: Float, gMin: Float, gMax: Float) { lo = l; hi = h; gl = gMin; gh = gMax; invalidate() }
    override fun onDraw(c: Canvas) {
        val h = context.dp(6f); val y = height / 2f; val span = (gh - gl).coerceAtLeast(1f)
        c.drawRoundRect(0f, y - h / 2, width.toFloat(), y + h / 2, h, h, paint(0x2EFFFFFF))
        val a = (lo - gl) / span * width; val b = (hi - gl) / span * width
        val g = paint().apply { shader = LinearGradient(a, 0f, b.coerceAtLeast(a + 2), 0f, 0xFF7DD3FC.toInt(), 0xFFFBBF24.toInt(), Shader.TileMode.CLAMP) }
        c.drawRoundRect(a, y - h / 2, b.coerceAtLeast(a + h), y + h / 2, h, h, g)
    }
}
