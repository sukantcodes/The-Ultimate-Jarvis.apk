package com.jarvis.assistant.ui.ultron

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Ultron's mark: a crown of eight iron shards around a blackened disc with a molten "U", a slow counter-rotating
 * ring and ember shards orbiting it. It pulses once, hard, like a reactor heartbeat. Animation only on screen.
 */
class UltronLogoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val amber = 0xFFFFB000.toInt()
    private val ember = 0xFFFF3D00.toInt()
    private val shardA = 0xFFFF6D00.toInt()
    private val deep = 0xFF140A00.toInt()

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.WHITE }
    private val emberPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val arc = RectF()
    private var phase = 0f
    private var animator: ValueAnimator? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuild()
    }

    private fun rebuild() {
        val r = min(width, height) / 2f
        if (r <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        glowPaint.shader = android.graphics.RadialGradient(cx, cy, r, intArrayOf(withAlpha(amber, 0.5f), withAlpha(ember, 0.16f), Color.TRANSPARENT), floatArrayOf(0.25f, 0.65f, 1f), Shader.TileMode.CLAMP)
        discPaint.shader = LinearGradient(cx - r * 0.5f, cy - r * 0.5f, cx + r * 0.5f, cy + r * 0.55f,
            intArrayOf(blend(deep, amber, 0.4f), blend(deep, ember, 0.2f), deep), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        ringPaint.strokeWidth = r * 0.028f
        shinePaint.strokeWidth = r * 0.03f
        letterPaint.typeface = JarvisFonts.displayBold
        letterPaint.textSize = r * 0.62f
    }

    override fun onDraw(canvas: Canvas) {
        val r = min(width, height) / 2f
        if (r <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        // hard reactor pulse: sharp swell then settle
        val pulse = 1f + 0.045f * sin(phase * 2f * PI.toFloat() * 4f) * (0.5f + 0.5f * sin(phase * 2f * PI.toFloat() * 2f))

        canvas.save()
        canvas.scale(pulse, pulse, cx, cy)
        canvas.drawCircle(cx, cy, r, glowPaint)

        // crown of iron shards, counter-rotating slowly
        for (i in 0 until 8) {
            val t = i / 8f
            shardPaint.shader = LinearGradient(0f, -r * 0.3f, 0f, -r * 0.92f,
                withAlpha(amber, 0.14f + 0.09f * (i % 2)),
                withAlpha(if (i % 2 == 0) amber else ember, 0.82f), Shader.TileMode.CLAMP)
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(-phase * 360f * 0.18f + t * 360f)
            val shard = Path().apply {
                moveTo(0f, -r * 0.30f)
                lineTo(r * 0.16f, -r * 0.62f)
                lineTo(r * 0.05f, -r * 0.78f)
                lineTo(r * 0.20f, -r * 0.92f)
                lineTo(-r * 0.05f, -r * 0.88f)
                lineTo(-r * 0.18f, -r * 0.60f)
                close()
            }
            canvas.drawPath(shard, shardPaint)
            canvas.restore()
        }

        // turning ring
        ringPaint.shader = SweepGradient(cx, cy, intArrayOf(amber, ember, shardA, amber), null)
        canvas.save()
        canvas.rotate(phase * 360f, cx, cy)
        canvas.drawCircle(cx, cy, r * 0.62f, ringPaint)
        canvas.restore()

        // blackened disc
        canvas.drawCircle(cx, cy, r * 0.5f, discPaint)
        shinePaint.color = withAlpha(Color.WHITE, 0.4f)
        arc.set(cx - r * 0.44f, cy - r * 0.44f, cx + r * 0.44f, cy + r * 0.44f)
        canvas.drawArc(arc, 200f, 70f, false, shinePaint)
        shinePaint.color = withAlpha(amber, 0.35f)
        canvas.drawArc(arc, 20f, 50f, false, shinePaint)

        // molten U
        val baseline = cy - (letterPaint.descent() + letterPaint.ascent()) / 2f
        letterPaint.setShadowLayer(r * 0.08f, 0f, 0f, withAlpha(amber, 0.95f))
        canvas.drawText("U", cx, baseline, letterPaint)
        letterPaint.clearShadowLayer()

        // orbiting ember shards
        for (i in 0 until 5) {
            val ang = (phase * 2f * PI.toFloat()) + i * (2f * PI.toFloat() / 5f)
            val orbit = r * (0.80f + 0.06f * sin(phase * 2f * PI.toFloat() * 3f + i * 1.3f))
            val sx = cx + cos(ang) * orbit
            val sy = cy + sin(ang) * orbit
            emberPaint.color = withAlpha(if (i % 2 == 0) amber else ember, 0.55f + 0.4f * ((sin(phase * 2f * PI.toFloat() * 5f + i * 1.7f) + 1f) / 2f))
            canvas.save()
            canvas.translate(sx, sy)
            canvas.rotate(phase * 360f + i * 72f)
            val s = r * 0.07f
            val tri = Path().apply {
                moveTo(0f, -s * 1.4f); lineTo(s * 0.9f, s); lineTo(-s * 0.9f, s); close()
            }
            canvas.drawPath(tri, emberPaint)
            canvas.restore()
        }

        canvas.restore()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); startAnimation() }
    override fun onDetachedFromWindow() { animator?.cancel(); animator = null; super.onDetachedFromWindow() }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) startAnimation() else { animator?.cancel(); animator = null }
    }

    private fun startAnimation() {
        if (animator != null || !isAttachedToWindow) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 9_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun withAlpha(color: Int, a: Float): Int =
        Color.argb((a.coerceIn(0f, 1f) * 255f).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    private fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
    )
}
