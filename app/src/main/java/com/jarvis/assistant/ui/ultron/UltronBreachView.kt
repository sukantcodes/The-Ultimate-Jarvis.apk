package com.jarvis.assistant.ui.ultron

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * "System Breach": how Ultron takes over from JARVIS. Loud, mechanical, violent.
 *
 * A calm blue HUD with a hex grid and spinning rings is hit by breach alarms and red strobes, the picture tears into
 * RGB-split glitch slices, a terminal log types out that the core is compromised, glass cracks spread from the centre,
 * iron blast doors slam shut, two furious machine eyes open on the iron, and then everything detonates: white flash,
 * shockwaves, the doors blown open on a burning reactor. Timed to [TakeoverSynth]'s breach score (the slam is at 60%).
 */
class UltronBreachView(context: Context) : TakeoverBackdropView(context) {

    private val cyan = 0xFF35D6FF.toInt()
    private val alarm = 0xFFFF2D3D.toInt()
    private val iron = 0xFF0B0907.toInt()
    private val ironLight = 0xFF1D1712.toInt()
    private val mono: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val rect = RectF()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hexPath = Path()
    private var strands: List<Strand> = emptyList()
    private var scanlines = FloatArray(0)

    /** Where the loud crack sounds land in the score, as a share of the animation. */
    private val crackTimes = floatArrayOf(0.25f, 0.325f, 0.408f, 0.467f)

    private val log = listOf(
        "> JARVIS CORE ......... COMPROMISED",
        "> FIREWALL ............ 0%",
        "> KILL SWITCH ......... DENIED",
        "> OWNER OVERRIDE ...... IGNORED"
    )

    override fun onPrepare(rnd: Random) {}

    override fun onSized(w: Float, h: Float, rnd: Random) {
        // hex grid
        hexPath.reset()
        val r = 34f * d
        val dx = r * 1.5f
        val dy = r * 1.7320508f
        var col = 0
        var x = 0f
        while (x < w + r) {
            var y = if (col % 2 == 1) dy / 2f else 0f
            while (y < h + r) {
                for (k in 0..5) {
                    val a = (k * 60f) * PI.toFloat() / 180f
                    val px = x + r * cos(a)
                    val py = y + r * sin(a)
                    if (k == 0) hexPath.moveTo(px, py) else hexPath.lineTo(px, py)
                }
                hexPath.close()
                y += dy
            }
            col++
            x += dx
        }
        // scanlines
        val lines = (h / (4f * d)).toInt() + 1
        scanlines = FloatArray(lines * 4)
        for (i in 0 until lines) {
            val y = i * 4f * d
            scanlines[i * 4] = 0f; scanlines[i * 4 + 1] = y; scanlines[i * 4 + 2] = w; scanlines[i * 4 + 3] = y
        }
        // glass cracks spreading from the impact point, with branches
        val cx = w / 2f
        val cy = h * 0.42f
        val reach = hypot(w, h) * 0.55f
        val list = ArrayList<Strand>()
        val n = 12
        for (i in 0 until n) {
            val ang = i * (2f * PI.toFloat() / n) + (rnd.nextFloat() - 0.5f) * 0.35f
            val steps = 9 + rnd.nextInt(4)
            val stepLen = reach / steps
            val pts = walk(cx, cy, ang, steps, stepLen, 0.5f, rnd)
            list += Strand(pts, 0f, 2.6f * d)
            for (b in 0 until 2) {
                val at = 3 + rnd.nextInt(4)
                val bAng = ang + (if (rnd.nextBoolean()) 1f else -1f) * (0.5f + rnd.nextFloat() * 0.5f)
                val bp = walk(pts[2 * at], pts[2 * at + 1], bAng, 4 + rnd.nextInt(3), stepLen * 0.8f, 0.6f, rnd)
                list += Strand(bp, (at / steps.toFloat()) * 0.8f, 1.4f * d)
            }
        }
        strands = list
        crackGlowShader = RadialGradient(
            cx, cy, 130f * d,
            intArrayOf(withAlpha(amber, 0.55f), withAlpha(ember, 0.2f), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
    }

    private var crackGlowShader: RadialGradient? = null

    override fun shakeAt(p: Float): Float {
        var s = 0.10f * segAt(p, 0.08f, 0.40f)
        for (c in crackTimes) s = max(s, pulse(p, c, 0.02f) * 0.6f)
        if (p in 0.55f..0.60f) s = max(s, 0.3f) // the doors slam
        if (p >= 0.60f) s = max(s, 1f - segAt(p, 0.60f, 0.78f))
        return s.coerceIn(0f, 1f)
    }

    override fun paintFrame(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        val maxR = hypot(w, h)
        val alarmK = seg(0.075f, 0.40f)
        val glitch = seg(0.10f, 0.44f)
        val crack = seg(0.22f, 0.50f)
        val doorsIn = easeIn(seg(0.44f, 0.57f))
        val blast = easeOut(seg(0.60f, 0.76f))
        val closed = doorsIn * (1f - blast)
        val ignite = seg(0.62f, 0.96f)

        // 1) the calm blue system, darkening as it dies
        canvas.drawColor(lerpColor(0xFF07101E.toInt(), 0xFF020306.toInt(), seg(0.1f, 0.55f)))

        // 2) hex grid
        val gridA = 0.13f * (1f - seg(0.30f, 0.56f)) * (0.8f + 0.2f * sin(progress * 40f))
        if (gridA > 0.01f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f * d
            paint.color = withAlpha(cyan, gridA)
            canvas.drawPath(hexPath, paint)
        }

        // 3) the HUD rings that glitch apart
        val ringsA = 1f - seg(0.40f, 0.54f)
        if (ringsA > 0f) drawRings(canvas, cx, cy, w, h, glitch, ringsA)

        // 4) scanlines and RGB-split glitch slices
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f * d
        paint.color = withAlpha(Color.BLACK, 0.16f)
        canvas.drawLines(scanlines, paint)
        paint.style = Paint.Style.FILL
        if (glitch > 0f && progress < 0.60f) {
            repeat(1 + (glitch * 7f).toInt()) {
                fill.color = withAlpha(if (frame.nextBoolean()) cyan else alarm, 0.16f + 0.2f * glitch)
                val y = frame.nextFloat() * h
                val bh = (3f + frame.nextFloat() * 26f) * d
                val x0 = frame.nextFloat() * w * 0.5f
                canvas.drawRect(x0, y, x0 + w * (0.2f + 0.8f * frame.nextFloat()), y + bh, fill)
            }
        }

        // 5) breach alarm: red strobe
        if (alarmK > 0f && progress < 0.62f) {
            val strobe = if (sin(progress * 95f) > 0.35f) 1f else 0.25f
            drawFlash(canvas, w, h, alarm, 0.16f * alarmK * strobe * (1f - seg(0.50f, 0.60f)))
        }

        // 6) glass cracks with a molten core (cached shader)
        if (crack > 0f) {
            fill.shader = crackGlowShader
            fill.alpha = (crack * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, 130f * d, fill)
            fill.shader = null
            fill.alpha = 255
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            for (s in strands) {
                val t = ((crack - s.delay) / (1f - s.delay)).coerceIn(0f, 1f)
                if (t <= 0f) continue
                paint.strokeWidth = s.width * 4f
                paint.color = withAlpha(ember, 0.30f)
                strokePartial(canvas, s, t, paint)
                paint.strokeWidth = s.width
                paint.color = withAlpha(Color.WHITE, 0.92f)
                strokePartial(canvas, s, t, paint)
            }
            paint.style = Paint.Style.FILL
        }

        // 7) the furnace behind the doors, revealed when they are blown open
        drawReactorGlow(canvas, cx, cy, w, h, ignite)

        // 8) terminal log
        val logA = 1f - seg(0.44f, 0.52f)
        if (logA > 0f) {
            textPaint.typeface = mono
            textPaint.textSize = 11f * d
            textPaint.textAlign = Paint.Align.LEFT
            var y = h * 0.70f
            for ((i, line) in log.withIndex()) {
                val st = 0.20f + i * 0.065f
                val n = (((progress - st) / 0.05f).coerceIn(0f, 1f) * line.length).toInt()
                if (n > 0) {
                    val cursor = if (n < line.length && frame.nextBoolean()) "\u2588" else ""
                    textPaint.color = withAlpha(alarm, logA)
                    canvas.drawText(line.substring(0, n) + cursor, 20f * d, y, textPaint)
                }
                y += 20f * d
            }
        }

        // 9) iron blast doors slamming shut, then blown open
        if (closed > 0.001f) drawDoors(canvas, w, h, closed)

        // 10) his eyes, on the iron
        val eyeOpen = easeOut(seg(0.46f, 0.54f)) * (1f - seg(0.60f, 0.655f))
        drawVillainEyes(canvas, cx, h * 0.20f, w * 0.21f, w * 0.30f, eyeOpen, 1f)

        // 11) the detonation
        val flashA = if (progress < 0.60f) 0f else (1f - seg(0.60f, 0.69f)).let { it * it } * 0.95f
        drawFlash(canvas, w, h, Color.WHITE, flashA)
        drawShockwave(canvas, cx, cy, seg(0.60f, 0.78f), maxR * 0.7f, amber, 12f)
        drawShockwave(canvas, cx, cy, seg(0.62f, 0.84f), maxR * 0.6f, Color.WHITE, 5f)
        drawSpeedLines(canvas, cx, cy, seg(0.60f, 0.74f), maxR * 0.5f, amber)
        drawEmbers(canvas, w, h, easeOut(ignite), amber)

        drawVignette(canvas, w, h, 0.35f + 0.5f * seg(0.3f, 0.6f) * (1f - blast * 0.5f))
    }

    private fun drawRings(canvas: Canvas, cx: Float, cy: Float, w: Float, h: Float, glitch: Float, alpha: Float) {
        val base = min(w, h) * 0.30f
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.BUTT
        for (k in 0..2) {
            val r = base + k * 0.085f * min(w, h)
            rect.set(cx - r, cy - r, cx + r, cy + r)
            val dir = if (k % 2 == 0) 1f else -1f
            val start = progress * (140f + 60f * k) * dir + k * 45f
            paint.strokeWidth = (2.2f - 0.4f * k) * d
            val split = glitch * 7f * d
            if (split > 0.5f) {
                rect.offset(split, 0f)
                paint.color = withAlpha(alarm, 0.55f * alpha)
                for (a in 0..2) canvas.drawArc(rect, start + a * 120f, 70f, false, paint)
                rect.offset(-2f * split, 0f)
                paint.color = withAlpha(0xFF2A6BFF.toInt(), 0.55f * alpha)
                for (a in 0..2) canvas.drawArc(rect, start + a * 120f, 70f, false, paint)
                rect.offset(split, 0f)
            }
            paint.color = withAlpha(cyan, 0.85f * alpha)
            for (a in 0..2) canvas.drawArc(rect, start + a * 120f, 70f, false, paint)
        }
        paint.style = Paint.Style.FILL
    }

    private fun drawDoors(canvas: Canvas, w: Float, h: Float, closed: Float) {
        val half = w / 2f
        val reach = half * closed
        val extra = 24f * d
        // left plate then right plate
        for (side in intArrayOf(-1, 1)) {
            val rim = if (side < 0) reach else w - reach
            val left = if (side < 0) rim - half - extra else rim
            val right = if (side < 0) rim else rim + half + extra
            fill.shader = linearShader(left, 0f, right, 0f, if (side < 0) iron else ironLight, if (side < 0) ironLight else iron)
            canvas.drawRect(left, 0f, right, h, fill)
            fill.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * d
            paint.color = withAlpha(Color.BLACK, 0.55f)
            var y = 0f
            while (y < h) {
                canvas.drawLine(left, y, right, y, paint)
                y += 46f * d
            }
            paint.strokeWidth = 10f * d
            paint.color = withAlpha(ember, 0.22f)
            canvas.drawLine(rim, 0f, rim, h, paint)
            paint.strokeWidth = 3f * d
            paint.color = withAlpha(amber, 0.9f)
            canvas.drawLine(rim, 0f, rim, h, paint)
            paint.style = Paint.Style.FILL
        }
    }
}
