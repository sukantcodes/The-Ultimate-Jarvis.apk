package com.jarvis.assistant.ui.onboarding.views

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.jarvis.assistant.ui.onboarding.Motion
import com.jarvis.assistant.ui.onboarding.Palette
import com.jarvis.assistant.ui.onboarding.dp
import com.jarvis.assistant.ui.onboarding.dpf
import com.jarvis.assistant.ui.onboarding.withAlpha
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.cos
import kotlin.math.sin

/**
 * Grand Finale completion sequence:
 * triple expanding neon shockwaves, 24 radial light-burst particles,
 * hexagonal crystal seal framing an animated checkmark path, and online HUD banner.
 */
class FinishBurstView(context: Context) : View(context) {

    private var progress = 0f
    private var animator: ValueAnimator? = null

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val hexPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Palette.MINT
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = JarvisFonts.hudBold
        letterSpacing = 0.14f
    }

    private val oval = RectF()
    private val checkPath = Path()
    private val hexPath = Path()
    private val segment = Path()

    fun play(onDone: () -> Unit) {
        animator?.cancel()
        if (!Motion.enabled(context)) {
            progress = 1f
            invalidate()
            postDelayed({ onDone() }, 500L)
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2_300L
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) postDelayed({ onDone() }, 350L)
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f - dp(16)
        val r = minOf(width, height) * 0.21f
        if (r <= 0f) return

        glowPaint.color = withAlpha(Palette.MINT, (75 * progress).toInt().coerceIn(0, 255))
        canvas.drawCircle(cx, cy, r * (1.25f + 0.7f * progress), glowPaint)

        // 24 radial light-burst particles streaking outward
        val sparkPhase = (progress * 1.3f).coerceIn(0f, 1f)
        if (sparkPhase > 0.15f && sparkPhase < 1f) {
            val spFade = ((1f - sparkPhase) * 230f).toInt().coerceIn(0, 255)
            particlePaint.strokeWidth = dp(2).toFloat()
            for (i in 0 until 24) {
                val a = (i * (Math.PI * 2.0 / 24.0))
                val r1 = r * (0.9f + 1.35f * sparkPhase)
                val r2 = r1 + dp(10) * (1f - sparkPhase)
                particlePaint.color = withAlpha(if (i % 2 == 0) Palette.CYAN else Palette.MINT, spFade)
                canvas.drawLine(
                    (cx + r1 * cos(a)).toFloat(),
                    (cy + r1 * sin(a)).toFloat(),
                    (cx + r2 * cos(a)).toFloat(),
                    (cy + r2 * sin(a)).toFloat(),
                    particlePaint
                )
            }
        }

        // Triple staggered neon shockwaves
        for (k in 0..2) {
            val p = ((progress * 1.25f) - k * 0.16f).coerceIn(0f, 1f)
            if (p <= 0f || p >= 1f) continue
            ringPaint.strokeWidth = dp(2).toFloat()
            ringPaint.color = withAlpha(if (k == 1) Palette.VIOLET else Palette.CYAN, ((1f - p) * 185).toInt())
            canvas.drawCircle(cx, cy, r * (1f + 1.8f * p), ringPaint)
        }

        // Main sweep ring + hexagonal crystal frame
        ringPaint.strokeWidth = dp(3).toFloat()
        ringPaint.color = Palette.MINT
        oval.set(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(oval, -90f, 360f * minOf(1f, progress * 1.55f), false, ringPaint)

        val hexR = r * 1.18f
        hexPath.reset()
        for (i in 0 until 6) {
            val a = Math.toRadians((i * 60f - 30f).toDouble())
            val hx = (cx + hexR * cos(a)).toFloat()
            val hy = (cy + hexR * sin(a)).toFloat()
            if (i == 0) hexPath.moveTo(hx, hy) else hexPath.lineTo(hx, hy)
        }
        hexPath.close()
        hexPaint.strokeWidth = dp(1).toFloat()
        hexPaint.color = withAlpha(Palette.CYAN, (150 * minOf(1f, progress * 1.6f)).toInt())
        canvas.drawPath(hexPath, hexPaint)

        // Checkmark stroke reveal
        checkPath.reset()
        checkPath.moveTo(cx - r * 0.42f, cy + r * 0.02f)
        checkPath.lineTo(cx - r * 0.1f, cy + r * 0.34f)
        checkPath.lineTo(cx + r * 0.46f, cy - r * 0.30f)
        val measure = PathMeasure(checkPath, false)
        val drawn = ((progress - 0.30f) / 0.38f).coerceIn(0f, 1f)
        if (drawn > 0f) {
            segment.reset()
            measure.getSegment(0f, measure.length * drawn, segment, true)
            checkPaint.strokeWidth = dp(5).toFloat()
            canvas.drawPath(segment, checkPaint)
        }

        // Holographic status caption
        val textAlpha = ((progress - 0.45f) / 0.4f).coerceIn(0f, 1f)
        if (textAlpha > 0f) {
            labelPaint.color = withAlpha(Palette.CYAN, (240 * textAlpha).toInt())
            labelPaint.textSize = context.dpf(12.5f)
            canvas.drawText("J.A.R.V.I.S. ONLINE", cx, cy + r * 1.68f, labelPaint)
        }
    }
}
