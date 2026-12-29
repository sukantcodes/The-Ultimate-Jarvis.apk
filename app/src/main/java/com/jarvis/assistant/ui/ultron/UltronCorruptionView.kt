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
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * "Corruption": how Ultron takes over from KYRAA. Quiet and creeping, then violent: the opposite of the Jarvis breach.
 *
 * Soft rose light and drifting hearts and petals go grey and rot as they fall. A heartbeat trace on a monitor races and
 * then flatlines. Black veins crawl in from the edges of the screen, her mark crumbles to ash, two whispered lines appear
 * ("sweetness is a bug", "she was never in control"), and a single enormous eye opens in the dark, blinks, and bursts into
 * the slam. Timed to [TakeoverSynth]'s corruption score (the slam is at 64.3% of the animation).
 */
class UltronCorruptionView(context: Context) : TakeoverBackdropView(context) {

    private val rose = 0xFFFF5FA2.toInt()
    private val peach = 0xFFFFB48A.toInt()
    private val plum = 0xFF2A0F33.toInt()
    private val blood = 0xFFC2001B.toInt()
    private val ashColor = 0xFFB8B0BA.toInt()
    private val grayPetal = 0xFF6E6470.toInt()
    private val mono: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val serifItalic: Typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val petalRect = RectF(-0.5f, -1f, 0.5f, 1f)
    private val heart = Path()
    private val flatPath = Path()

    private var petals = FloatArray(0)   // x0, y0, size(dp), speed, phase, rot0, type
    private var ash = FloatArray(0)      // angle, radius, vx, vy, size(dp), delay
    private var veins: List<Strand> = emptyList()

    override fun onPrepare(rnd: Random) {
        petals = FloatArray(26 * 7)
        for (i in 0 until 26) {
            val b = i * 7
            petals[b] = rnd.nextFloat()
            petals[b + 1] = 0.25f + rnd.nextFloat() * 0.85f
            petals[b + 2] = 6f + rnd.nextFloat() * 9f
            petals[b + 3] = 0.6f + rnd.nextFloat() * 0.8f
            petals[b + 4] = rnd.nextFloat() * 6.28f
            petals[b + 5] = rnd.nextFloat() * 360f
            petals[b + 6] = rnd.nextFloat()
        }
        ash = FloatArray(64 * 6)
        for (i in 0 until 64) {
            val b = i * 6
            ash[b] = rnd.nextFloat() * 6.28f
            ash[b + 1] = rnd.nextFloat()
            ash[b + 2] = (rnd.nextFloat() - 0.3f) * 1.2f
            ash[b + 3] = -(0.3f + rnd.nextFloat() * 0.8f)
            ash[b + 4] = 1.5f + rnd.nextFloat() * 2.2f
            ash[b + 5] = rnd.nextFloat()
        }
        heart.reset()
        heart.moveTo(0f, 0.9f)
        heart.cubicTo(-1.3f, -0.1f, -0.6f, -1.1f, 0f, -0.4f)
        heart.cubicTo(0.6f, -1.1f, 1.3f, -0.1f, 0f, 0.9f)
        heart.close()
    }

    override fun onSized(w: Float, h: Float, rnd: Random) {
        // black veins crawling in from the edges toward her mark
        val cx = w / 2f
        val cy = h * 0.42f
        val outer = hypot(w, h) * 0.58f
        val list = ArrayList<Strand>()
        val n = 15
        for (i in 0 until n) {
            val theta = rnd.nextFloat() * 6.28f
            val sx = cx + cos(theta) * outer
            val sy = cy + sin(theta) * outer
            val steps = 12
            val pts = walk(sx, sy, theta + PI.toFloat(), steps, outer * 0.62f / steps, 0.7f, rnd)
            list += Strand(pts, rnd.nextFloat() * 0.45f, (2.5f + rnd.nextFloat() * 2f) * d)
            val at = 5 + rnd.nextInt(4)
            val bAng = theta + PI.toFloat() + (if (rnd.nextBoolean()) 1f else -1f) * (0.5f + rnd.nextFloat() * 0.6f)
            val bp = walk(pts[2 * at], pts[2 * at + 1], bAng, 4, outer * 0.05f, 0.8f, rnd)
            list += Strand(bp, 0.4f + rnd.nextFloat() * 0.3f, 1.4f * d)
        }
        veins = list
        roseGlowShader = RadialGradient(
            cx, cy, min(w, h) * 0.9f,
            intArrayOf(withAlpha(rose, 0.45f), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
    }

    private var roseGlowShader: RadialGradient? = null

    override fun shakeAt(p: Float): Float {
        var s = 0.05f * segAt(p, 0.30f, 0.64f)
        for (b in TakeoverSynth.HEARTBEATS_S) s = max(s, pulse(p, b / SECONDS, 0.012f) * 0.25f)
        if (p >= SLAM) s = max(s, 1f - segAt(p, SLAM, 0.80f))
        return s.coerceIn(0f, 1f)
    }

    override fun paintFrame(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        val t = progress * SECONDS
        val maxR = hypot(w, h)
        val drain = seg(0.14f, 0.46f)
        val wilt = seg(0.12f, 0.34f)
        val ignite = seg(0.66f, 0.97f)

        // 1) plum light that is slowly drained to black (cached shader)
        canvas.drawColor(lerpColor(plum, 0xFF040104.toInt(), drain))
        val glowA = 1f - drain
        if (glowA > 0.01f) {
            fill.shader = roseGlowShader
            fill.alpha = (glowA * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, min(w, h) * 0.9f, fill)
            fill.shader = null
            fill.alpha = 255
        }

        // 2) hearts and petals: drift up sweetly, then rot and fall
        drawPetals(canvas, w, h, wilt)

        // 3) the racing heartbeat, ripples on every beat, then the flatline
        drawBeatRipples(canvas, cx, cy, t, wilt)
        drawEcg(canvas, w, h, t)

        // 4) black veins creeping in
        val grow = seg(0.36f, 0.62f)
        if (grow > 0f) {
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            val pulseA = 0.55f + 0.45f * sin(progress * 38f)
            for (s in veins) {
                val tt = ((grow - s.delay) / (1f - s.delay)).coerceIn(0f, 1f)
                if (tt <= 0f) continue
                paint.strokeWidth = s.width * 2.6f
                paint.color = withAlpha(Color.BLACK, 0.92f)
                strokePartial(canvas, s, tt, paint)
                paint.strokeWidth = s.width * 0.8f
                paint.color = withAlpha(blood, pulseA)
                strokePartial(canvas, s, tt, paint)
            }
            paint.style = Paint.Style.FILL
        }

        // 5) her mark crumbles to ash
        drawAsh(canvas, cx, cy)

        // 6) the reactor behind everything that is about to happen
        drawReactorGlow(canvas, cx, cy, w, h, ignite)

        // 7) whispers
        drawWhisper(canvas, w, h)

        // 8) the eye
        val eyeIn = easeOut(seg(0.50f, 0.565f))
        val blink = pulse(progress, 0.598f, 0.012f)
        val burst = seg(SLAM, 0.70f)
        val open = eyeIn * (1f - 0.92f * blink)
        if (open > 0.02f && burst < 1f) drawBigEye(canvas, cx, cy, min(w, h) * 0.30f, open, 1f - burst, 1f + 0.9f * burst)
        drawFlash(canvas, w, h, blood, 0.10f * pulse(progress, 0.598f, 0.02f))

        // 9) the slam
        val flashA = if (progress < SLAM) 0f else (1f - seg(SLAM, 0.72f)).let { it * it } * 0.95f
        drawFlash(canvas, w, h, lerpColor(Color.WHITE, blood, 0.35f), flashA)
        drawShockwave(canvas, cx, cy, seg(SLAM, 0.80f), maxR * 0.7f, blood, 14f)
        drawShockwave(canvas, cx, cy, seg(SLAM + 0.02f, 0.86f), maxR * 0.6f, amber, 6f)
        drawSpeedLines(canvas, cx, cy, seg(SLAM, 0.76f), maxR * 0.5f, ember)
        drawEmbers(canvas, w, h, easeOut(ignite), amber)

        drawVignette(canvas, w, h, 0.30f + 0.6f * drain)
    }

    private fun drawPetals(canvas: Canvas, w: Float, h: Float, wilt: Float) {
        val up = seg(0f, 0.16f)
        val fall = easeIn(seg(0.14f, 0.62f))
        val alpha = 0.85f * (1f - seg(0.5f, 0.62f))
        if (alpha <= 0.01f) return
        for (i in 0 until 26) {
            val b = i * 7
            val size = petals[b + 2] * d
            val speed = petals[b + 3]
            val x = petals[b] * w + sin(progress * 9f + petals[b + 4]) * 18f * d * (1f - 0.7f * wilt)
            val y = petals[b + 1] * h - up * 0.22f * h * speed + fall * 1.1f * h * speed
            if (y > h + size * 2f) continue
            val isHeart = petals[b + 6] < 0.4f
            fill.color = withAlpha(lerpColor(if (isHeart) rose else peach, grayPetal, wilt), alpha)
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(petals[b + 5] + progress * 200f * (1f + wilt * 2f))
            canvas.scale(size, size)
            if (isHeart) canvas.drawPath(heart, fill) else canvas.drawOval(petalRect, fill)
            canvas.restore()
        }
    }

    private fun drawBeatRipples(canvas: Canvas, cx: Float, cy: Float, t: Float, wilt: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f * d
        for (b in TakeoverSynth.HEARTBEATS_S) {
            val local = (t - b) / 0.8f
            if (local <= 0f || local >= 1f) continue
            paint.color = withAlpha(lerpColor(rose, blood, wilt), (1f - local) * 0.5f)
            canvas.drawCircle(cx, cy, (50f + 170f * easeOut(local)) * d, paint)
        }
        paint.style = Paint.Style.FILL
    }

    /** One heartbeat on a monitor trace: small P wave, sharp R spike, dip, T wave. */
    private fun ecg(t: Float): Float {
        var v = 0f
        for (b in TakeoverSynth.HEARTBEATS_S) {
            val dd = t - b
            if (dd < -0.2f || dd > 0.6f) continue
            v += 0.12f * exp(-sq((dd + 0.06f) / 0.03f))
            v += 1.0f * exp(-sq((dd - 0.02f) / 0.012f))
            v -= 0.35f * exp(-sq((dd - 0.05f) / 0.012f))
            v += 0.25f * exp(-sq((dd - 0.20f) / 0.05f))
        }
        return v
    }

    private fun sq(x: Float) = x * x

    private fun drawEcg(canvas: Canvas, w: Float, h: Float, t: Float) {
        val a = seg(0.02f, 0.08f) * (1f - seg(0.56f, 0.64f))
        if (a <= 0.01f) return
        val windowS = 3.4f
        val headT = min(t, windowS)
        val xHead = w * (headT / windowS)
        val baseY = h * 0.84f
        val amp = h * 0.05f
        val flatT = TakeoverSynth.FLATLINE_AT_S
        path.reset()
        flatPath.reset()
        var firstA = true
        var firstB = true
        var x = 0f
        var lastY = baseY
        while (x <= xHead) {
            val tx = x / w * windowS
            val y = if (tx >= flatT) baseY else baseY - amp * ecg(tx)
            if (tx < flatT) {
                if (firstA) { path.moveTo(x, y); firstA = false } else path.lineTo(x, y)
            } else {
                if (firstB) { flatPath.moveTo(x, y); firstB = false } else flatPath.lineTo(x, y)
            }
            lastY = y
            x += 3f * d
        }
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        val red = 0xFFFF2D3D.toInt()
        paint.strokeWidth = 8f * d
        paint.color = withAlpha(rose, 0.18f * a)
        canvas.drawPath(path, paint)
        paint.strokeWidth = 2.2f * d
        paint.color = withAlpha(0xFFFFD0E6.toInt(), a)
        canvas.drawPath(path, paint)
        paint.strokeWidth = 8f * d
        paint.color = withAlpha(red, 0.2f * a)
        canvas.drawPath(flatPath, paint)
        paint.strokeWidth = 2.2f * d
        paint.color = withAlpha(red, a)
        canvas.drawPath(flatPath, paint)
        paint.style = Paint.Style.FILL
        fill.color = withAlpha(if (t >= flatT) red else Color.WHITE, a)
        canvas.drawCircle(xHead, lastY, 3.5f * d, fill)

        // the readout: the number climbs, then drops to zero
        val bpm = if (t >= flatT) 0 else (62 + (t / flatT) * 130f).toInt()
        textPaint.typeface = mono
        textPaint.textSize = 11f * d
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = withAlpha(if (bpm == 0) red else rose, a)
        canvas.drawText("KYRAA // BPM " + bpm.toString().padStart(3, '0'), 20f * d, baseY - amp * 1.7f, textPaint)
    }

    private fun drawAsh(canvas: Canvas, cx: Float, cy: Float) {
        for (i in 0 until 64) {
            val b = i * 6
            val a = segAt(progress, 0.34f + ash[b + 5] * 0.18f, 0.66f)
            if (a <= 0f || a >= 1f) continue
            val x = cx + cos(ash[b]) * ash[b + 1] * 100f * d + ash[b + 2] * easeOut(a) * 170f * d
            val y = cy + sin(ash[b]) * ash[b + 1] * 80f * d + ash[b + 3] * a * 340f * d
            fill.color = withAlpha(ashColor, sin(PI.toFloat() * a) * 0.85f)
            canvas.drawCircle(x, y, ash[b + 4] * d, fill)
        }
    }

    private fun drawWhisper(canvas: Canvas, w: Float, h: Float) {
        textPaint.typeface = serifItalic
        textPaint.textSize = 20f * d
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.letterSpacing = 0.06f
        val flick = if (frame.nextFloat() < 0.1f) 0.3f else 1f
        val a1 = seg(0.44f, 0.47f) * (1f - seg(0.53f, 0.56f))
        if (a1 > 0.01f) {
            textPaint.color = withAlpha(0xFFFFC2DC.toInt(), a1 * flick)
            textPaint.setShadowLayer(12f * d, 0f, 0f, withAlpha(rose, 0.8f * a1))
            canvas.drawText("sweetness is a bug.", w / 2f, h * 0.66f, textPaint)
        }
        val a2 = seg(0.54f, 0.57f) * (1f - seg(0.615f, 0.64f))
        if (a2 > 0.01f) {
            textPaint.color = withAlpha(0xFFFF3B4D.toInt(), a2 * flick)
            textPaint.setShadowLayer(14f * d, 0f, 0f, withAlpha(0xFFFF1030.toInt(), 0.9f * a2))
            canvas.drawText("she was never in control.", w / 2f, h * 0.66f, textPaint)
        }
        textPaint.clearShadowLayer()
        textPaint.letterSpacing = 0f
    }

    /** One enormous eye with a slit pupil. [open] 0..1 is the lid, [power] fades it, [scale] swells it at the slam. */
    private fun drawBigEye(canvas: Canvas, cx: Float, cy: Float, r: Float, open: Float, power: Float, scale: Float) {
        if (power <= 0.01f) return
        val px = sin(progress * 40f) * r * 0.03f
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(scale, scale)
        fill.shader = RadialGradient(0f, 0f, r * 1.9f,
            intArrayOf(withAlpha(blood, 0.55f * power), withAlpha(blood, 0.18f * power), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(0f, 0f, r * 1.9f, fill)
        fill.shader = null

        val eh = r * 0.78f * open
        path.reset()
        path.moveTo(-r, 0f)
        path.quadTo(0f, -eh * 1.6f, r, 0f)
        path.quadTo(0f, eh * 1.6f, -r, 0f)
        path.close()

        canvas.save()
        canvas.clipPath(path)
        fill.color = withAlpha(0xFF1A0206.toInt(), power)
        canvas.drawRect(-r, -r, r, r, fill)
        fill.shader = RadialGradient(px, 0f, r * 0.62f,
            intArrayOf(withAlpha(Color.WHITE, power), withAlpha(amber, power), withAlpha(ember, power), withAlpha(blood, power)),
            floatArrayOf(0f, 0.25f, 0.6f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(px, 0f, r * 0.62f, fill)
        fill.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * d
        paint.color = withAlpha(0xFF3A0008.toInt(), 0.7f * power)
        for (i in 0 until 28) {
            val ang = i * (2f * PI.toFloat() / 28f)
            canvas.drawLine(px + cos(ang) * r * 0.20f, sin(ang) * r * 0.20f, px + cos(ang) * r * 0.60f, sin(ang) * r * 0.60f, paint)
        }
        fill.color = withAlpha(Color.BLACK, power)
        rect.set(px - r * 0.07f, -r * 0.5f, px + r * 0.07f, r * 0.5f)
        canvas.drawOval(rect, fill)
        canvas.restore()

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f * d
        paint.color = withAlpha(ember, 0.9f * power)
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        canvas.restore()
    }

    private companion object {
        /** Length of this animation in seconds ([UltronTakeoverOverlay.CORRUPTION_MS]); beats in the score are in seconds. */
        const val SECONDS = 5.6f
        /** The moment the eye bursts, as a share of the animation: 3.6 s of 5.6 s, matching the boom in the score. */
        const val SLAM = 0.643f
    }
}
