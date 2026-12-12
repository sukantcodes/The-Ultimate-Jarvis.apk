package com.jarvis.assistant.ui.ultron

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
 * Ultron's own backdrop: near-black iron with a molten amber seam of light, faint ember glows and a field of cold
 * shards scattered once. Nothing in it moves. It is the window background, so it fills the whole screen.
 */
class UltronBackdropDrawable : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shardPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private class Shard(val x: Float, val y: Float, val size: Float, val rot: Float, val alpha: Int)
    private var shards: List<Shard> = emptyList()

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val rnd = Random(7)
        shards = List(26) {
            Shard(
                x = rnd.nextFloat(), y = rnd.nextFloat(), size = 0.6f + rnd.nextFloat() * 1.3f,
                rot = rnd.nextFloat() * 360f, alpha = 40 + rnd.nextInt(80)
            )
        }
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val unit = max(w, h) / 900f

        paint.shader = LinearGradient(
            0f, 0f, w * 0.3f, h,
            intArrayOf(0xFF140C02.toInt(), 0xFF080604.toInt(), 0xFF1A0D00.toInt(), 0xFF050403.toInt()),
            floatArrayOf(0f, 0.38f, 0.74f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)

        glow(canvas, w * 0.9f, h * 0.06f, w * 0.8f, 0xFFFFB000.toInt(), 0.34f)
        glow(canvas, w * 0.05f, h * 0.35f, w * 0.7f, 0xFFFF3D00.toInt(), 0.22f)
        glow(canvas, w * 0.85f, h * 0.7f, w * 0.65f, 0xFFFF6D00.toInt(), 0.26f)
        glow(canvas, w * 0.1f, h * 0.95f, w * 0.8f, 0xFF8D5A00.toInt(), 0.3f)

        // molten seam: a thin fracture of light running down the screen
        paint.shader = null
        paint.strokeWidth = 2.2f * unit
        paint.color = Color.argb(120, 255, 176, 0)
        val seam = Path().apply {
            moveTo(w * 0.82f, 0f)
            lineTo(w * 0.76f, h * 0.22f)
            lineTo(w * 0.85f, h * 0.41f)
            lineTo(w * 0.74f, h * 0.63f)
            lineTo(w * 0.84f, h * 0.82f)
            lineTo(w * 0.80f, h)
        }
        canvas.drawPath(seam, paint)

        paint.color = Color.argb(60, 255, 61, 0)
        paint.strokeWidth = 1.2f * unit
        val seam2 = Path().apply {
            moveTo(w * 0.18f, 0f)
            lineTo(w * 0.24f, h * 0.3f)
            lineTo(w * 0.15f, h * 0.55f)
            lineTo(w * 0.22f, h * 0.8f)
        }
        canvas.drawPath(seam2, paint)

        paint.shader = null
        for (s in shards) {
            shardPaint.color = Color.argb(s.alpha, 255, 176, 0)
            val size = 14f * unit * s.size
            canvas.save()
            canvas.translate(s.x * w, s.y * h)
            canvas.rotate(s.rot)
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
