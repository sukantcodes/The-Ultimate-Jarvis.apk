package com.jarvis.assistant.ui.kyraa

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.max
import kotlin.random.Random

/**
 * Kyraa's own backdrop: a vivid candy-sunset gradient (soft pink to hot rose to violet) with glowing light spots and a field of
 * emoji (hearts, kisses, flowers, butterflies, sparkles) scattered once. Nothing in it moves. It is the window background, so it
 * fills the whole screen, behind the status and navigation bars too.
 */
class KyraaBackdropDrawable : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    private class Mark(val x: Float, val y: Float, val size: Float, val emoji: String, val alpha: Int, val rotation: Float)
    private var marks: List<Mark> = emptyList()

    private val emojis = listOf("💖", "💋", "🌸", "✨", "🦋", "🥰", "💗", "🎀", "💕", "🌷", "😘", "💘", "🌹", "💞", "🍓", "⭐")

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val rnd = Random(11)
        marks = List(30) {
            Mark(
                x = rnd.nextFloat(), y = rnd.nextFloat(), size = 0.7f + rnd.nextFloat() * 1.1f,
                emoji = emojis[rnd.nextInt(emojis.size)], alpha = 70 + rnd.nextInt(90), rotation = (rnd.nextFloat() - 0.5f) * 44f
            )
        }
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val unit = max(w, h) / 900f

        paint.shader = LinearGradient(
            0f, 0f, w * 0.35f, h,
            intArrayOf(0xFFFF8CC0.toInt(), 0xFFFF4F9C.toInt(), 0xFFC23BD8.toInt(), 0xFF6A2FD6.toInt()),
            floatArrayOf(0f, 0.38f, 0.74f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)

        glow(canvas, w * 0.95f, h * 0.04f, w * 0.85f, 0xFFFFE9A8.toInt(), 0.55f)
        glow(canvas, w * 0.02f, h * 0.30f, w * 0.75f, 0xFFFFFFFF.toInt(), 0.28f)
        glow(canvas, w * 0.9f, h * 0.62f, w * 0.7f, 0xFFFF9ACB.toInt(), 0.5f)
        glow(canvas, w * 0.12f, h * 0.98f, w * 0.85f, 0xFF8C5BFF.toInt(), 0.55f)

        paint.shader = null
        for (m in marks) {
            emojiPaint.textSize = 22f * unit * m.size * 2.2f
            emojiPaint.alpha = m.alpha
            canvas.save()
            canvas.translate(m.x * w, m.y * h)
            canvas.rotate(m.rotation)
            canvas.drawText(m.emoji, 0f, emojiPaint.textSize * 0.35f, emojiPaint)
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
