package com.jarvis.assistant.ui.ultron

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Shared bones of Ultron's two arrival backdrops. The subclasses are [UltronBreachView] (taking Jarvis over: loud,
 * mechanical) and [UltronCorruptionView] (taking Kyraa over: quiet, then violent). Each draws one frame from a 0..1
 * progress that the overlay drives, and reports how hard the screen is shaking at that moment.
 */
abstract class TakeoverBackdropView(context: Context) : View(context) {

    protected val amber = 0xFFFFB000.toInt()
    protected val ember = 0xFFFF3D00.toInt()
    protected val hot = 0xFFFF6D00.toInt()

    protected var progress = 0f
        private set
    protected val d: Float = resources.displayMetrics.density
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val path = Path()
    protected var frame: Random = Random(0)
        private set
    private var embers = FloatArray(0)
    private var built = false
    private var cachedEyeHw = -1f
    private var eyeGlowShader: RadialGradient? = null
    private var eyeCoreShader: RadialGradient? = null

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    /** Called once before the animation starts. */
    fun prepare() {
        val rnd = Random(System.nanoTime())
        embers = FloatArray(60 * 3) { rnd.nextFloat() }
        progress = 0f
        built = false
        cachedEyeHw = -1f
        onPrepare(rnd)
        invalidate()
    }

    fun render(p: Float) {
        progress = p.coerceIn(0f, 1f)
        invalidate()
    }

    /** 0..1: how violently the screen shakes at progress [p] (the overlay shakes the logo with the same number). */
    abstract fun shakeAt(p: Float): Float

    protected abstract fun onPrepare(rnd: Random)
    protected abstract fun onSized(w: Float, h: Float, rnd: Random)
    protected abstract fun paintFrame(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float)

    final override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        built = false
    }

    final override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (!built) {
            built = true
            onSized(w, h, Random(777))
        }
        frame = Random((progress * 300f).toInt())
        val k = shakeAt(progress)
        canvas.save()
        if (k > 0.01f) canvas.translate((frame.nextFloat() - 0.5f) * 2f * k * 12f * d, (frame.nextFloat() - 0.5f) * 2f * k * 9f * d)
        paintFrame(canvas, w, h, w / 2f, h * 0.42f)
        canvas.restore()
    }

    // ---------------------------------------------------------------------------------------------------------
    // Small maths helpers
    // ---------------------------------------------------------------------------------------------------------

    protected fun seg(from: Float, to: Float): Float = segAt(progress, from, to)
    protected fun segAt(p: Float, from: Float, to: Float): Float = ((p - from) / (to - from)).coerceIn(0f, 1f)
    protected fun easeIn(t: Float): Float = t * t * t
    protected fun easeOut(t: Float): Float { val x = 1f - t.coerceIn(0f, 1f); return 1f - x * x * x }
    protected fun pulse(p: Float, at: Float, width: Float): Float = max(0f, 1f - abs(p - at) / width)
    protected fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
    protected fun withAlpha(c: Int, a: Float): Int =
        Color.argb((a.coerceIn(0f, 1f) * 255f).toInt(), Color.red(c), Color.green(c), Color.blue(c))

    protected fun lerpColor(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        )
    }

    // ---------------------------------------------------------------------------------------------------------
    // Shared effects
    // ---------------------------------------------------------------------------------------------------------

    /** A pair of angry, slanted, glowing machine eyes that open from a slit. */
    protected fun drawVillainEyes(canvas: Canvas, cx: Float, y: Float, spread: Float, eyeW: Float, open: Float, power: Float) {
        if (open <= 0.01f || power <= 0.01f) return
        val hw = eyeW / 2f
        val eh = eyeW * 0.20f * open
        if (kotlin.math.abs(cachedEyeHw - hw) > 0.5f || eyeGlowShader == null || eyeCoreShader == null) {
            cachedEyeHw = hw
            eyeGlowShader = RadialGradient(
                0f, 0f, hw * 1.6f,
                intArrayOf(withAlpha(ember, 0.6f), withAlpha(ember, 0.18f), Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
            )
            eyeCoreShader = RadialGradient(
                0f, 0f, hw,
                intArrayOf(Color.WHITE, amber, ember),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
        }
        val powerAlpha = (power * 255f).toInt().coerceIn(0, 255)
        for (side in intArrayOf(-1, 1)) {
            canvas.save()
            canvas.translate(cx + side * spread, y)
            canvas.rotate(-side * 16f)
            fill.shader = eyeGlowShader
            fill.alpha = powerAlpha
            canvas.drawCircle(0f, 0f, hw * 1.6f, fill)
            path.reset()
            path.moveTo(-hw, 0f)
            path.quadTo(0f, -eh * 1.15f, hw, 0f)
            path.quadTo(0f, eh * 0.6f, -hw, 0f)
            path.close()
            fill.shader = eyeCoreShader
            fill.alpha = powerAlpha
            canvas.drawPath(path, fill)
            fill.shader = null
            fill.alpha = 255
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * d
            paint.color = withAlpha(Color.WHITE, 0.9f * power * open)
            canvas.drawLine(-hw * 0.55f, 0f, hw * 0.55f, 0f, paint)
            paint.style = Paint.Style.FILL
            canvas.restore()
        }
    }

    /** One expanding ring. [t] runs 0..1. */
    protected fun drawShockwave(canvas: Canvas, cx: Float, cy: Float, t: Float, maxR: Float, color: Int, widthDp: Float) {
        if (t <= 0f || t >= 1f) return
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (widthDp * (1f - t) + 1f) * d
        paint.color = withAlpha(color, (1f - t) * 0.9f)
        canvas.drawCircle(cx, cy, maxR * easeOut(t), paint)
        paint.style = Paint.Style.FILL
    }

    /** Lines streaking outward from the impact. [t] runs 0..1. */
    protected fun drawSpeedLines(canvas: Canvas, cx: Float, cy: Float, t: Float, maxR: Float, color: Int, count: Int = 40) {
        if (t <= 0f || t >= 1f) return
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * d
        paint.color = withAlpha(color, (1f - t) * 0.6f)
        for (i in 0 until count) {
            val ang = i * (2f * PI.toFloat() / count) + (i % 3) * 0.05f
            val r0 = maxR * 0.10f + easeOut(t) * maxR * (0.35f + (i % 4) * 0.08f)
            val r1 = r0 + maxR * (0.22f + (i % 5) * 0.05f) * (1f - t * 0.5f)
            canvas.drawLine(cx + cos(ang) * r0, cy + sin(ang) * r0, cx + cos(ang) * r1, cy + sin(ang) * r1, paint)
        }
        paint.style = Paint.Style.FILL
    }

    /** Sparks drifting upward. [fade] 0..1 is how visible they are. */
    protected fun drawEmbers(canvas: Canvas, w: Float, h: Float, fade: Float, color: Int) {
        if (fade <= 0f) return
        for (i in 0 until 60) {
            val x0 = embers[i * 3]
            val speed = 0.35f + embers[i * 3 + 1] * 0.9f
            val phase = embers[i * 3 + 2]
            val k = (progress * speed * 2.2f + phase) % 1f
            val x = x0 * w + sin(progress * 11f + phase * 20f) * 12f * d
            val y = h * (1.05f - k * 1.15f)
            val a = sin(PI.toFloat() * k) * fade * 0.85f
            fill.color = withAlpha(if (i % 3 == 0) Color.WHITE else color, a)
            canvas.drawCircle(x, y, (1.2f + (i % 4) * 0.7f) * d, fill)
        }
    }

    /** A soft dark frame around the screen; [strength] 0..1. */
    protected fun drawVignette(canvas: Canvas, w: Float, h: Float, strength: Float) {
        if (strength <= 0f) return
        fill.shader = RadialGradient(w / 2f, h / 2f, hypot(w, h) * 0.62f,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, withAlpha(Color.BLACK, 0.85f * strength)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, fill)
        fill.shader = null
    }

    protected fun drawReactorGlow(canvas: Canvas, cx: Float, cy: Float, w: Float, h: Float, ignite: Float) {
        if (ignite <= 0f) return
        val flicker = 0.92f + 0.08f * sin(progress * PI.toFloat() * 30f)
        val gr = min(w, h) * 0.95f * easeOut(ignite) * flicker
        fill.shader = RadialGradient(cx, cy, gr,
            intArrayOf(withAlpha(amber, 0.55f * ignite), withAlpha(ember, 0.24f * ignite), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, gr, fill)
        fill.shader = null
    }

    protected fun drawFlash(canvas: Canvas, w: Float, h: Float, color: Int, alpha: Float) {
        if (alpha <= 0f) return
        fill.color = withAlpha(color, alpha)
        canvas.drawRect(0f, 0f, w, h, fill)
    }

    // ---------------------------------------------------------------------------------------------------------
    // Growing strands (glass cracks, black veins)
    // ---------------------------------------------------------------------------------------------------------

    protected class Strand(val pts: FloatArray, val delay: Float, val width: Float) {
        val cum = FloatArray(pts.size / 2)
        val total: Float

        init {
            var acc = 0f
            for (i in 1 until cum.size) {
                acc += hypot(pts[2 * i] - pts[2 * i - 2], pts[2 * i + 1] - pts[2 * i - 1])
                cum[i] = acc
            }
            total = acc
        }
    }

    /** A wandering line: starts at ([x], [y]), heads along [angle] and bends a little each step. */
    protected fun walk(x: Float, y: Float, angle: Float, steps: Int, stepLen: Float, bend: Float, rnd: Random): FloatArray {
        val out = FloatArray((steps + 1) * 2)
        var cx = x
        var cy = y
        var a = angle
        out[0] = cx
        out[1] = cy
        for (i in 1..steps) {
            a += (rnd.nextFloat() - 0.5f) * bend
            val len = stepLen * (0.6f + rnd.nextFloat() * 0.8f)
            cx += cos(a) * len
            cy += sin(a) * len
            out[2 * i] = cx
            out[2 * i + 1] = cy
        }
        return out
    }

    /** Draws the first [frac] (0..1) of [s]'s length with [p]. */
    protected fun strokePartial(canvas: Canvas, s: Strand, frac: Float, p: Paint) {
        if (frac <= 0f || s.total <= 0f) return
        val target = s.total * min(frac, 1f)
        path.reset()
        path.moveTo(s.pts[0], s.pts[1])
        var i = 1
        while (i < s.cum.size && s.cum[i] <= target) {
            path.lineTo(s.pts[2 * i], s.pts[2 * i + 1])
            i++
        }
        if (i < s.cum.size) {
            val len = s.cum[i] - s.cum[i - 1]
            val k = if (len > 0f) (target - s.cum[i - 1]) / len else 0f
            val px = s.pts[2 * i - 2]
            val py = s.pts[2 * i - 1]
            path.lineTo(px + (s.pts[2 * i] - px) * k, py + (s.pts[2 * i + 1] - py) * k)
        }
        canvas.drawPath(path, p)
    }

    protected fun linearShader(x0: Float, y0: Float, x1: Float, y1: Float, a: Int, b: Int): Shader =
        LinearGradient(x0, y0, x1, y1, a, b, Shader.TileMode.CLAMP)
}
