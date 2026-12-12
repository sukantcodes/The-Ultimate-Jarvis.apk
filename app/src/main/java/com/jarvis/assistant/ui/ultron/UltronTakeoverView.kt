package com.jarvis.assistant.ui.ultron

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Ultron's takeover backdrop — the opposite of the Jarvis/Kyraa switch. Where theirs floods colour outward and
 * bounces in, this one breaks inward: a cold blue system is scanned, cut by a molten fracture, corrupted from
 * black, and only then does the reactor core ignite. Draws one frame from a 0..1 progress the overlay drives.
 */
class UltronTakeoverView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val cold = 0xFF0A1626.toInt()
    private val coldLight = 0xFF35D6FF.toInt()
    private val iron = 0xFF080604.toInt()
    private val amber = 0xFFFFB000.toInt()
    private val ember = 0xFFFF3D00.toInt()
    private val orange = 0xFFFF6D00.toInt()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shardPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var shards: List<Pair<Float, Float>> = emptyList()
    private var streamers: List<Float> = emptyList()
    private var progress = 0f

    fun prepare() {
        val rnd = Random(System.nanoTime())
        shards = List(34) { rnd.nextFloat() to rnd.nextFloat() }
        streamers = List(9) { 0.06f + rnd.nextFloat() * 0.12f }
        progress = 0f
        invalidate()
    }

    fun render(p: Float) {
        progress = p.coerceIn(0f, 1f)
        invalidate()
    }

    private fun seg(from: Float, to: Float): Float = ((progress - from) / (to - from)).coerceIn(0f, 1f)
    private fun easeIn(t: Float): Float = t * t * t
    private fun easeOut(t: Float): Float { val x = 1f - t.coerceIn(0f, 1f); return 1f - x * x * x }
    private fun withAlpha(c: Int, a: Float): Int =
        Color.argb((a.coerceIn(0f, 1f) * 255f).toInt(), Color.red(c), Color.green(c), Color.blue(c))

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h * 0.42f
        val maxR = hypot(w, h)
        val density = resources.displayMetrics.density
        val scan = seg(0f, 0.18f)
        val fracture = seg(0.12f, 0.45f)
        val corrupt = seg(0.30f, 0.72f)
        val ignite = seg(0.62f, 0.92f)

        // 1) the cold system, then black iron eating it from the edges inward
        canvas.drawColor(cold)
        if (corrupt > 0f) {
            val ironR = maxR * (1f - easeIn(corrupt)) + min(w, h) * 0.4f
            paint.shader = RadialGradient(cx, cy, ironR + maxR * 0.45f,
                intArrayOf(iron, iron, withAlpha(iron, 0f)), floatArrayOf(0f, 0.72f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
        }

        // 2) cold scan sweep while the system is still intact
        if (scan in 0f..1f && progress < 0.3f) {
            val sy = -h * 0.15f + h * 1.3f * easeOut(scan)
            paint.shader = LinearGradient(0f, sy - h * 0.22f, 0f, sy,
                intArrayOf(Color.TRANSPARENT, withAlpha(coldLight, 0.35f * (1f - seg(0.2f, 0.3f))), withAlpha(coldLight, 0.85f)),
                floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, sy - h * 0.22f, w, sy, paint)
            paint.shader = null
        }

        // 3) molten fracture tearing across the screen (jagged, with a hot core)
        if (fracture > 0f) {
            val path = fracturePath(fracture, w, h)
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = 16f * density
            paint.color = withAlpha(ember, 0.35f * fracture)
            canvas.drawPath(path, paint)
            paint.strokeWidth = 5f * density
            paint.color = withAlpha(amber, 0.95f * fracture)
            canvas.drawPath(path, paint)
            paint.strokeWidth = 2f * density
            paint.color = withAlpha(Color.WHITE, 0.85f * fracture)
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
        }

        // 4) reactor glow growing behind the core
        if (ignite > 0f) {
            val flicker = 0.9f + 0.1f * sin(progress * PI.toFloat() * 26f)
            val gr = min(w, h) * 0.85f * easeOut(ignite) * flicker
            if (gr > 1f) {
                fill.shader = RadialGradient(cx, cy, gr,
                    intArrayOf(withAlpha(amber, 0.5f * ignite), withAlpha(ember, 0.22f * ignite), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
                canvas.drawCircle(cx, cy, gr, fill)
                fill.shader = null
            }
        }

        // 5) data shards streaming inward (the opposite of the outward burst)
        if (corrupt > 0f) {
            for ((i, s) in streamers.withIndex()) {
                val t = ((progress * 1.25f - s * 2.2f).coerceIn(0f, 1f))
                if (t <= 0f || t >= 1f) continue
                val ang = i * (2f * PI.toFloat() / streamers.size) + 0.4f
                val startR = maxR * 0.75f
                val r = startR * (1f - easeIn(t)) + min(w, h) * 0.18f
                val x = cx + cos(ang) * r
                val y = cy + sin(ang) * r * 0.82f
                val size = (10f + 16f * t) * density
                shardPaint.color = withAlpha(if (i % 2 == 0) amber else ember, sin(PI.toFloat() * t) * 0.9f)
                canvas.save()
                canvas.translate(x, y)
                canvas.rotate(ang * 180f / PI.toFloat() + 90f + t * 260f)
                val tri = Path().apply {
                    moveTo(0f, -size)
                    lineTo(size * 0.5f, size * 0.7f)
                    lineTo(-size * 0.5f, size * 0.7f)
                    close()
                }
                canvas.drawPath(tri, shardPaint)
                canvas.restore()
            }
        }

        // 6) ember field + crown shards settle as he arrives
        val settle = easeOut(seg(0.68f, 0.95f))
        if (settle > 0f) {
            for ((i, sp) in shards.withIndex()) {
                val size = (5f + (i % 5) * 1.6f) * density
                shardPaint.color = withAlpha(if (i % 3 == 0) ember else amber, 0.5f * settle)
                canvas.save()
                canvas.translate(sp.first * w, sp.second * h)
                canvas.rotate(i * 47f)
                val tri = Path().apply {
                    moveTo(0f, -size)
                    lineTo(size * 0.55f, size * 0.7f)
                    lineTo(-size * 0.55f, size * 0.7f)
                    close()
                }
                canvas.drawPath(tri, shardPaint)
                canvas.restore()
            }
        }
    }

    /** Builds the fracture path up to fraction [t] of its length. */
    private fun fracturePath(t: Float, w: Float, h: Float): Path {
        val pts = arrayOf(
            -0.05f to 0.16f, 0.22f to 0.30f, 0.38f to 0.24f,
            0.55f to 0.44f, 0.72f to 0.36f, 1.05f to 0.52f
        )
        val cut = Path()
        var remaining = t * (pts.size - 1)
        pts.forEachIndexed { i, p ->
            val x = p.first * w
            val y = p.second * h
            if (i == 0) cut.moveTo(x, y)
            else if (remaining >= 1f) cut.lineTo(x, y)
            else if (remaining > 0f) {
                val prev = pts[i - 1]
                cut.lineTo(prev.first * w + (x - prev.first * w) * remaining, prev.second * h + (y - prev.second * h) * remaining)
            }
            remaining -= 1f
        }
        return cut
    }
}
