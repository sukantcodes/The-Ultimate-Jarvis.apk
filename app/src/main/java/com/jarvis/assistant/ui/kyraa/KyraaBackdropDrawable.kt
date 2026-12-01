package com.jarvis.assistant.ui.kyraa

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.max
import kotlin.random.Random

/**
 * Kyraa's own backdrop: a still, romantic blush-to-rose gradient with soft rose, peach and lilac glows and a handful of tiny
 * hearts and sparkles scattered once. Nothing in it moves. It is set as the window background, so it also fills the area
 * behind the status and navigation bars.
 */
class KyraaBackdropDrawable : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private class Mark(val x: Float, val y: Float, val size: Float, val color: Int, val heart: Boolean, val rotation: Float)
    private var marks: List<Mark> = emptyList()

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val rnd = Random(7)
        val colors = intArrayOf(0xFFE8467C.toInt(), 0xFFFF9E80.toInt(), 0xFFA77BF2.toInt(), 0xFFFFFFFF.toInt())
        marks = List(22) {
            Mark(
                x = rnd.nextFloat(), y = rnd.nextFloat(), size = 0.6f + rnd.nextFloat() * 0.9f,
                color = colors[rnd.nextInt(colors.size)], heart = rnd.nextBoolean(), rotation = (rnd.nextFloat() - 0.5f) * 50f
            )
        }
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val unit = max(w, h) / 900f

        paint.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0xFFFFF3F7.toInt(), 0xFFFFDDEA.toInt(), 0xFFF9C3DB.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)

        glow(canvas, w * 0.92f, h * 0.06f, w * 0.75f, 0xFFFF8FB7.toInt(), 0.55f)
        glow(canvas, w * 0.05f, h * 0.38f, w * 0.7f, 0xFFD9B8FF.toInt(), 0.5f)
        glow(canvas, w * 0.85f, h * 0.7f, w * 0.65f, 0xFFFFC2A8.toInt(), 0.5f)
        glow(canvas, w * 0.1f, h * 0.97f, w * 0.8f, 0xFFFF7FAE.toInt(), 0.4f)

        paint.shader = null
        for (m in marks) {
            paint.color = Color.argb(if (m.color == 0xFFFFFFFF.toInt()) 170 else 60, Color.red(m.color), Color.green(m.color), Color.blue(m.color))
            canvas.save()
            canvas.translate(m.x * w, m.y * h)
            canvas.rotate(m.rotation)
            val s = 9f * unit * m.size * 2f
            if (m.heart) {
                path.reset()
                val q = s * 0.5f
                path.moveTo(0f, q * 0.9f)
                path.cubicTo(-q * 1.6f, -q * 0.2f, -q * 0.7f, -q * 1.2f, 0f, -q * 0.4f)
                path.cubicTo(q * 0.7f, -q * 1.2f, q * 1.6f, -q * 0.2f, 0f, q * 0.9f)
                path.close()
            } else {
                path.reset()
                path.moveTo(0f, -s); path.quadTo(s * 0.18f, -s * 0.18f, s, 0f)
                path.quadTo(s * 0.18f, s * 0.18f, 0f, s); path.quadTo(-s * 0.18f, s * 0.18f, -s, 0f)
                path.quadTo(-s * 0.18f, -s * 0.18f, 0f, -s); path.close()
            }
            canvas.drawPath(path, paint)
            canvas.restore()
        }
    }

    private fun glow(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, alpha: Float) {
        val a = (alpha * 255f).toInt()
        paint.shader = RadialGradient(cx, cy, r, intArrayOf(Color.argb(a, Color.red(color), Color.green(color), Color.blue(color)), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, paint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
