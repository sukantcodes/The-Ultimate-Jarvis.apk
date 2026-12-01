package com.jarvis.assistant.ui.weather

import android.content.Context
import android.graphics.*
import android.view.View
import com.jarvis.assistant.util.Sky
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.*
import kotlin.random.Random

internal fun Context.dp(v: Float) = v * resources.displayMetrics.density
internal fun Context.sp(v: Float) = v * resources.displayMetrics.scaledDensity

private fun paint(color: Int = Color.WHITE, style: Paint.Style = Paint.Style.FILL, width: Float = 0f) =
    Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; this.style = style; strokeWidth = width; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

/** Vector-drawn weather glyph, no drawable assets needed. */
class WeatherIconView(ctx: Context) : View(ctx) {
    var sky: Sky = Sky.CLEAR; var day: Boolean = true
        set(v) { field = v; invalidate() }
    fun set(s: Sky, isDay: Boolean) { sky = s; day = isDay }
    override fun onDraw(c: Canvas) {
        drawWeatherGlyph(c, width / 2f, height / 2f, min(width, height) / 2f, sky, day)
    }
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
                c.drawLine(x + cos(a).toFloat() * s * 0.58f, y + sin(a).toFloat() * s * 0.58f,
                    x + cos(a).toFloat() * s * 0.78f, y + sin(a).toFloat() * s * 0.78f, line)
            }
        } else {
            c.drawCircle(x, y, s * 0.42f, moon)
            c.drawCircle(x + s * 0.2f, y - s * 0.12f, s * 0.38f, paint(0xFF1B2440.toInt()).also { it.alpha = 255 })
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
            for (i in 0..2) { val x = cx - r * 0.34f + i * r * 0.34f; val y = cy + r * 0.5f; c.drawLine(x - 7, y, x + 7, y, flake); c.drawLine(x, y - 7, x, y + 7, flake) }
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

/** Full-screen animated sky: colour follows condition + day/night, with rain, snow, or stars. */
class WeatherBackdropView(ctx: Context) : View(ctx) {
    private var top = 0xFF0F172A.toInt(); private var bottom = 0xFF1E293B.toInt()
    private var sky = Sky.CLEAR; private var day = true
    private val p = paint(); private val rnd = Random(7)
    private class Particle(var x: Float, var y: Float, val s: Float, val v: Float)
    private val parts = List(70) { Particle(rnd.nextFloat(), rnd.nextFloat(), 0.5f + rnd.nextFloat(), 0.4f + rnd.nextFloat()) }
    private var last = 0L

    fun set(s: Sky, isDay: Boolean) {
        sky = s; day = isDay
        val (a, b) = when {
            !isDay -> when (s) { Sky.STORM -> 0xFF0B0F1A to 0xFF1F2937; Sky.CLEAR -> 0xFF050816 to 0xFF1B2A5C; else -> 0xFF0B1220 to 0xFF273449 }
            s == Sky.CLEAR -> 0xFF1D6FD8 to 0xFF6CC3F5
            s == Sky.PARTLY -> 0xFF3A78C2 to 0xFF8EB8DC
            s == Sky.CLOUDY || s == Sky.FOG -> 0xFF4B5C73 to 0xFF98A6B8
            s == Sky.SNOW -> 0xFF566C86 to 0xFFB9C7D8
            s == Sky.STORM -> 0xFF1F2937 to 0xFF4B5563
            else -> 0xFF2E4A6B to 0xFF6F89A6
        }
        top = a.toInt(); bottom = b.toInt()
        p.shader = LinearGradient(0f, 0f, 0f, height.toFloat().coerceAtLeast(1f), top, bottom, Shader.TileMode.CLAMP)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { set(sky, day) }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        val now = System.nanoTime(); val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
        val pp = paint(); val w = width.toFloat(); val h = height.toFloat()
        when {
            sky == Sky.RAIN || sky == Sky.DRIZZLE || sky == Sky.STORM -> {
                pp.color = 0x665AB4FF; pp.style = Paint.Style.STROKE; pp.strokeWidth = context.dp(1.2f)
                for (q in parts) {
                    q.y += q.v * dt * 1.6f; q.x -= dt * 0.05f
                    if (q.y > 1f) { q.y = -0.05f; q.x = rnd.nextFloat() }
                    if (q.x < 0f) q.x += 1f
                    val len = context.dp(14f) * q.s
                    c.drawLine(q.x * w, q.y * h, q.x * w - len * 0.25f, q.y * h + len, pp)
                }
            }
            sky == Sky.SNOW -> {
                pp.color = 0xAAFFFFFF.toInt()
                for (q in parts) {
                    q.y += q.v * dt * 0.18f; q.x += sin(q.y * 12f + q.s) * dt * 0.02f
                    if (q.y > 1f) { q.y = -0.02f; q.x = rnd.nextFloat() }
                    c.drawCircle(q.x * w, q.y * h, context.dp(1.5f) * q.s * 1.6f, pp)
                }
            }
            !day && (sky == Sky.CLEAR || sky == Sky.PARTLY) -> {
                for ((i, q) in parts.withIndex()) {
                    val tw = 0.4f + 0.6f * abs(sin(now / 1e9f * q.v + i))
                    pp.color = Color.argb((200 * tw).toInt(), 255, 255, 255)
                    c.drawCircle(q.x * w, q.y * h * 0.6f, context.dp(1f) * q.s, pp)
                }
            }
            sky == Sky.FOG || sky == Sky.CLOUDY -> {
                pp.color = 0x14FFFFFF
                for ((i, q) in parts.take(8).withIndex()) {
                    q.x += q.v * dt * 0.01f; if (q.x > 1.3f) q.x = -0.3f
                    c.drawOval(q.x * w, h * (0.1f + i * 0.1f), q.x * w + w * 0.6f, h * (0.1f + i * 0.1f) + h * 0.12f, pp)
                }
            }
        }
        // soft vignette so text stays readable
        val v = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h, 0x33000000, 0x88000000.toInt(), Shader.TileMode.CLAMP) }
        c.drawRect(0f, 0f, w, h, v)
        if (sky != Sky.CLEAR || !day) postInvalidateOnAnimation() else if (sky == Sky.CLEAR && day) { /* static */ }
    }
}

/** Temperature curve with precipitation bars, icons and times; scrolls horizontally inside a HorizontalScrollView. */
class HourlyChartView(ctx: Context) : View(ctx) {
    data class Item(val time: LocalDateTime, val temp: Double, val precip: Int, val sky: Sky, val day: Boolean, val label: String)
    var items: List<Item> = emptyList(); set(v) { field = v; requestLayout(); invalidate() }
    private val colW = ctx.dp(62f)
    private val tf = DateTimeFormatter.ofPattern("ha")
    private val line = paint(0xFFFFD166.toInt(), Paint.Style.STROKE, ctx.dp(2.5f))
    private val fill = paint(); private val txt = paint().apply { textAlign = Paint.Align.CENTER }
    private val bar = paint(0x555AB4FF)
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((colW * items.size).toInt().coerceAtLeast(1), ctx().dp(190f).toInt())
    private fun ctx() = context
    override fun onDraw(c: Canvas) {
        if (items.isEmpty()) return
        val top = context.dp(28f); val chartH = context.dp(60f); val iconY = top + chartH + context.dp(34f)
        val mn = items.minOf { it.temp }; val mx = items.maxOf { it.temp }; val span = (mx - mn).coerceAtLeast(1.0)
        fun y(t: Double) = top + chartH - ((t - mn) / span * chartH).toFloat()
        val path = Path(); val area = Path()
        items.forEachIndexed { i, it ->
            val x = colW * i + colW / 2
            if (i == 0) { path.moveTo(x, y(it.temp)); area.moveTo(x, height.toFloat()) ; area.lineTo(x, y(it.temp)) }
            else { val px = colW * (i - 1) + colW / 2; val py = y(items[i - 1].temp); val cx = (px + x) / 2
                path.cubicTo(cx, py, cx, y(it.temp), x, y(it.temp)); area.cubicTo(cx, py, cx, y(it.temp), x, y(it.temp)) }
        }
        val lx = colW * (items.size - 1) + colW / 2
        area.lineTo(lx, top + chartH + context.dp(10f)); area.lineTo(colW / 2, top + chartH + context.dp(10f)); area.close()
        fill.shader = LinearGradient(0f, top, 0f, top + chartH + context.dp(10f), 0x55FFD166, 0x00FFD166, Shader.TileMode.CLAMP)
        c.drawPath(area, fill); c.drawPath(path, line)
        items.forEachIndexed { i, it ->
            val x = colW * i + colW / 2
            txt.color = Color.WHITE; txt.textSize = context.sp(14f); txt.typeface = Typeface.DEFAULT_BOLD
            c.drawText("${it.label}", x, y(it.temp) - context.dp(10f), txt)
            c.drawCircle(x, y(it.temp), context.dp(3.5f), paint(Color.WHITE))
            drawWeatherGlyph(c, x, iconY, context.dp(13f), it.sky, it.day)
            if (it.precip > 0) {
                val bh = context.dp(26f) * it.precip / 100f
                c.drawRoundRect(x - context.dp(5f), iconY + context.dp(34f) - bh, x + context.dp(5f), iconY + context.dp(34f), 6f, 6f, bar)
                txt.color = 0xFF8CCBFF.toInt(); txt.textSize = context.sp(10f); txt.typeface = Typeface.DEFAULT
                c.drawText("${it.precip}%", x, iconY + context.dp(46f), txt)
            }
            txt.color = 0xCCFFFFFF.toInt(); txt.textSize = context.sp(11f); txt.typeface = Typeface.DEFAULT
            c.drawText(if (i == 0) "Now" else it.time.format(tf).lowercase(), x, height - context.dp(6f), txt)
        }
    }
}

/** Ring gauge with a centre value, used for AQI, UV and humidity. */
class RingGaugeView(ctx: Context) : View(ctx) {
    var fraction = 0f; var color = Color.WHITE; var center = ""; var sub = ""
    fun set(f: Float, col: Int, c: String, s: String = "") { fraction = f.coerceIn(0f, 1f); color = col; center = c; sub = s; invalidate() }
    override fun onDraw(c: Canvas) {
        val s = min(width, height) - context.dp(12f); val l = (width - s) / 2; val t = (height - s) / 2
        val rect = RectF(l, t, l + s, t + s)
        c.drawArc(rect, 135f, 270f, false, paint(0x33FFFFFF, Paint.Style.STROKE, context.dp(8f)))
        c.drawArc(rect, 135f, 270f * fraction, false, paint(color, Paint.Style.STROKE, context.dp(8f)))
        val tp = paint(Color.WHITE).apply { textAlign = Paint.Align.CENTER; textSize = context.sp(24f); typeface = Typeface.DEFAULT_BOLD }
        c.drawText(center, width / 2f, height / 2f + context.dp(2f), tp)
        if (sub.isNotEmpty()) { tp.textSize = context.sp(10f); tp.typeface = Typeface.DEFAULT; tp.color = 0xB3FFFFFF.toInt(); c.drawText(sub, width / 2f, height / 2f + context.dp(18f), tp) }
    }
}

class CompassView(ctx: Context) : View(ctx) {
    var deg = 0; var speed = ""
    fun set(d: Int, s: String) { deg = d; speed = s; invalidate() }
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = min(width, height) / 2f - context.dp(6f)
        c.drawCircle(cx, cy, r, paint(0x44FFFFFF, Paint.Style.STROKE, context.dp(1.5f)))
        for (i in 0 until 36) {
            val a = Math.toRadians(i * 10.0 - 90); val len = if (i % 9 == 0) context.dp(8f) else context.dp(4f)
            c.drawLine(cx + cos(a).toFloat() * (r - len), cy + sin(a).toFloat() * (r - len), cx + cos(a).toFloat() * r, cy + sin(a).toFloat() * r, paint(0x66FFFFFF, Paint.Style.STROKE, context.dp(1f)))
        }
        val tp = paint(0xCCFFFFFF.toInt()).apply { textAlign = Paint.Align.CENTER; textSize = context.sp(10f) }
        c.drawText("N", cx, cy - r + context.dp(20f), tp); c.drawText("S", cx, cy + r - context.dp(11f), tp)
        c.drawText("E", cx + r - context.dp(12f), cy + context.dp(4f), tp); c.drawText("W", cx - r + context.dp(12f), cy + context.dp(4f), tp)
        c.save(); c.rotate(deg + 180f, cx, cy)  // arrow points where the wind is going
        val arrow = Path().apply { moveTo(cx, cy - r * 0.62f); lineTo(cx - context.dp(7f), cy + context.dp(4f)); lineTo(cx, cy - context.dp(2f)); lineTo(cx + context.dp(7f), cy + context.dp(4f)); close() }
        c.drawPath(arrow, paint(0xFF5EEAD4.toInt())); c.restore()
        tp.textSize = context.sp(13f); tp.typeface = Typeface.DEFAULT_BOLD; tp.color = Color.WHITE
        c.drawText(speed, cx, cy + r * 0.62f, tp)
    }
}

class SunArcView(ctx: Context) : View(ctx) {
    var progress = -1f; var rise = ""; var set = ""
    fun set(p: Float, r: String, s: String) { progress = p; rise = r; set = s; invalidate() }
    override fun onDraw(c: Canvas) {
        val pad = context.dp(18f); val base = height - context.dp(26f); val rad = (width - pad * 2) / 2f
        val rect = RectF(pad, base - rad, width - pad, base + rad)
        c.drawLine(pad - 6, base, width - pad + 6, base, paint(0x44FFFFFF, Paint.Style.STROKE, context.dp(1f)))
        c.drawArc(rect, 180f, 180f, false, paint(0x55FFFFFF, Paint.Style.STROKE, context.dp(2f)).apply { pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f) })
        if (progress in 0f..1f) {
            c.drawArc(rect, 180f, 180f * progress, false, paint(0xFFFFC83D.toInt(), Paint.Style.STROKE, context.dp(3f)))
            val a = Math.toRadians(180.0 + 180.0 * progress)
            val x = rect.centerX() + cos(a).toFloat() * rad; val y = base + sin(a).toFloat() * rad
            c.drawCircle(x, y, context.dp(9f), paint(0x44FFC83D)); c.drawCircle(x, y, context.dp(5f), paint(0xFFFFC83D.toInt()))
        }
        val tp = paint(0xCCFFFFFF.toInt()).apply { textSize = context.sp(11f) }
        tp.textAlign = Paint.Align.LEFT; c.drawText(rise, pad, height - context.dp(6f), tp)
        tp.textAlign = Paint.Align.RIGHT; c.drawText(set, width - pad, height - context.dp(6f), tp)
    }
}

class MoonView(ctx: Context) : View(ctx) {
    var phase = 0.0
    fun set(p: Double) { phase = p; invalidate() }
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = min(width, height) / 2f - context.dp(6f)
        c.drawCircle(cx, cy, r, paint(0xFF2B3552.toInt()))
        // lit region: illuminated side flips at full moon; terminator is an ellipse
        val lit = paint(0xFFF3F1E4.toInt()); val waxing = phase < 0.5
        val k = cos(2 * Math.PI * phase).toFloat()  // 1 new .. -1 full
        val save = c.save(); c.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
        c.drawRect(if (waxing) cx else cx - r, cy - r, if (waxing) cx + r else cx, cy + r, lit)
        val ell = RectF(cx - abs(k) * r, cy - r, cx + abs(k) * r, cy + r)
        if (k > 0) c.drawOval(ell, paint(0xFF2B3552.toInt())) else c.drawOval(ell, lit)
        c.restoreToCount(save)
        c.drawCircle(cx, cy, r, paint(0x66FFFFFF, Paint.Style.STROKE, context.dp(1f)))
    }
}

/** Day range bar: where the day's min..max sits inside the 10-day min..max. */
class RangeBarView(ctx: Context) : View(ctx) {
    var lo = 0f; var hi = 1f; var gl = 0f; var gh = 1f
    fun set(l: Float, h: Float, gMin: Float, gMax: Float) { lo = l; hi = h; gl = gMin; gh = gMax; invalidate() }
    override fun onDraw(c: Canvas) {
        val h = context.dp(5f); val y = height / 2f; val span = (gh - gl).coerceAtLeast(1f)
        c.drawRoundRect(0f, y - h / 2, width.toFloat(), y + h / 2, h, h, paint(0x33FFFFFF))
        val a = (lo - gl) / span * width; val b = (hi - gl) / span * width
        val g = paint().apply { shader = LinearGradient(a, 0f, b.coerceAtLeast(a + 2), 0f, 0xFF7DD3FC.toInt(), 0xFFFBBF24.toInt(), Shader.TileMode.CLAMP) }
        c.drawRoundRect(a, y - h / 2, b.coerceAtLeast(a + h), y + h / 2, h, h, g)
    }
}
