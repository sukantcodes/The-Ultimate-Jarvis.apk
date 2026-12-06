package com.jarvis.assistant.ui.onboarding.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import com.jarvis.assistant.ui.onboarding.Palette
import com.jarvis.assistant.ui.onboarding.dp
import com.jarvis.assistant.ui.onboarding.withAlpha
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Synaptic neural constellation canvas behind the onboarding sequence:
 * ambient radial nebula plumes, faint orbital HUD brackets, interconnected drifting nodes,
 * and interactive sonar ripple pulses from every touch.
 */
class AmbientBackgroundView(context: Context) : LoopingView(context, 24_000L) {

    private class Node(
        val xFraction: Float,
        val yFraction: Float,
        val radiusDp: Float,
        val driftDp: Float,
        val seed: Float,
        val color: Int,
        val alpha: Int
    )

    private class SonarPulse(
        val x: Float,
        val y: Float,
        val startMs: Long,
        val tone: Int
    )

    private val nodes = List(28) { i ->
        val r = Random(i * 199 + 17)
        val color = when {
            i % 5 == 0 -> Palette.MINT
            i % 3 == 0 -> Palette.VIOLET
            i % 2 == 0 -> Palette.BLUE
            else -> Palette.CYAN
        }
        Node(
            xFraction = r.nextFloat(),
            yFraction = r.nextFloat(),
            radiusDp = 1.6f + r.nextFloat() * 3.0f,
            driftDp = 14f + r.nextFloat() * 26f,
            seed = r.nextFloat() * TWO_PI,
            color = color,
            alpha = 65 + r.nextInt(95)
        )
    }

    private val posX = FloatArray(nodes.size)
    private val posY = FloatArray(nodes.size)
    private val pulses = ArrayList<SonarPulse>(6)
    private val screenLoc = IntArray(2)

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1).toFloat()
    }
    private val hudArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1).toFloat()
    }
    private val sonarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2).toFloat()
    }

    fun emitSonarPulse(rawX: Float, rawY: Float) {
        getLocationOnScreen(screenLoc)
        val lx = rawX - screenLoc[0]
        val ly = rawY - screenLoc[1]
        if (pulses.size >= 6) pulses.removeAt(0)
        pulses.add(SonarPulse(lx, ly, SystemClock.uptimeMillis(), if (pulses.size % 2 == 0) Palette.CYAN else Palette.VIOLET))
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateGlows(w.toFloat(), h.toFloat())
    }

    private fun updateGlows(w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        val r = maxOf(w, h) * 0.72f
        glowPaint.shader = RadialGradient(
            w * 0.84f,
            h * 0.14f,
            r,
            intArrayOf(withAlpha(Palette.CYAN, 38), withAlpha(Palette.VIOLET, 22), 0),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawColor(Palette.BG)
        canvas.drawRect(0f, 0f, w, h, glowPaint)

        val t = phase * TWO_PI
        // Subtle rotating deep coordinate ring
        val rotCx = w * 0.5f
        val rotCy = h * 0.44f
        val rotR = minOf(w, h) * 0.48f
        canvas.save()
        canvas.rotate(phase * 180f, rotCx, rotCy)
        hudArcPaint.color = withAlpha(Palette.CYAN, 20)
        canvas.drawCircle(rotCx, rotCy, rotR, hudArcPaint)
        hudArcPaint.color = withAlpha(Palette.VIOLET, 18)
        canvas.drawCircle(rotCx, rotCy, rotR * 1.24f, hudArcPaint)
        canvas.restore()

        val thresh = dp(116).toFloat()
        for (i in nodes.indices) {
            val n = nodes[i]
            val drift = dp(1) * n.driftDp
            posX[i] = n.xFraction * w + drift * sin(t + n.seed)
            posY[i] = n.yFraction * h + drift * cos(t * 0.85f + n.seed)
        }

        // Synaptic links between nearby stars
        for (i in nodes.indices) {
            for (j in i + 1 until nodes.size) {
                val dist = hypot(posX[i] - posX[j], posY[i] - posY[j])
                if (dist < thresh) {
                    val a = ((1f - dist / thresh) * 44f).toInt().coerceIn(0, 64)
                    linkPaint.color = withAlpha(Palette.CYAN, a)
                    canvas.drawLine(posX[i], posY[i], posX[j], posY[j], linkPaint)
                }
            }
        }

        for (i in nodes.indices) {
            val n = nodes[i]
            dotPaint.color = withAlpha(n.color, n.alpha)
            canvas.drawCircle(posX[i], posY[i], dp(1) * n.radiusDp, dotPaint)
        }

        // Interactive sonar waves on touch
        val now = SystemClock.uptimeMillis()
        val maxR = dp(150).toFloat()
        val it = pulses.iterator()
        while (it.hasNext()) {
            val p = it.next()
            val age = (now - p.startMs) / 760f
            if (age >= 1f) {
                it.remove()
            } else {
                val radius = dp(14) + maxR * age
                sonarPaint.color = withAlpha(p.tone, ((1f - age) * 115f).toInt().coerceIn(0, 255))
                canvas.drawCircle(p.x, p.y, radius, sonarPaint)
            }
        }
        if (pulses.isNotEmpty()) postInvalidateOnAnimation()
    }
}
