package com.jarvis.assistant.mindfresh.play.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** A small themed icon for each game, drawn from shapes so it needs no image assets and follows the app theme. */
class GameIconView(context: Context, private val key: String, private val palette: PlayPalette) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val d = resources.displayMetrics.density

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = (44 * d).toInt()
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec))
    }

    private fun stroke(width: Float, color: Int) { paint.style = Paint.Style.STROKE; paint.strokeWidth = width * d; paint.color = color; paint.strokeCap = Paint.Cap.ROUND }
    private fun fillWith(color: Int) { paint.style = Paint.Style.FILL; paint.color = color }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val s = minOf(w, h)
        val ox = (w - s) / 2f; val oy = (h - s) / 2f
        fun x(f: Float) = ox + f * s
        fun y(f: Float) = oy + f * s
        when (key) {
            "ludo" -> {
                for (i in 0..3) {
                    fillWith(palette.seat(i))
                    val cx = if (i == 0 || i == 3) 0.08f else 0.54f
                    val cy = if (i <= 1) 0.08f else 0.54f
                    rect.set(x(cx), y(cy), x(cx + 0.38f), y(cy + 0.38f)); c.drawRoundRect(rect, 4 * d, 4 * d, paint)
                }
                fillWith(Color.WHITE); c.drawCircle(x(0.5f), y(0.5f), s * 0.09f, paint)
            }
            "tic_tac_toe" -> {
                stroke(1.5f, palette.textSecondary)
                c.drawLine(x(0.36f), y(0.08f), x(0.36f), y(0.92f), paint); c.drawLine(x(0.64f), y(0.08f), x(0.64f), y(0.92f), paint)
                c.drawLine(x(0.08f), y(0.36f), x(0.92f), y(0.36f), paint); c.drawLine(x(0.08f), y(0.64f), x(0.92f), y(0.64f), paint)
                stroke(2.5f, palette.player(0, 2)); c.drawLine(x(0.12f), y(0.12f), x(0.3f), y(0.3f), paint); c.drawLine(x(0.3f), y(0.12f), x(0.12f), y(0.3f), paint)
                stroke(2.5f, palette.player(1, 2)); c.drawCircle(x(0.5f), y(0.5f), s * 0.09f, paint)
            }
            "chess" -> {
                paint.style = Paint.Style.FILL; paint.color = palette.text; paint.textAlign = Paint.Align.CENTER; paint.textSize = s * 0.95f
                c.drawText("♞︎", w / 2f, h / 2f - (paint.descent() + paint.ascent()) / 2f, paint)
            }
            "checkers" -> {
                for (i in 0..1) for (j in 0..1) {
                    fillWith(if ((i + j) % 2 == 0) palette.boardLight else palette.boardDark)
                    rect.set(x(0.1f + i * 0.4f), y(0.1f + j * 0.4f), x(0.5f + i * 0.4f), y(0.5f + j * 0.4f)); c.drawRect(rect, paint)
                }
                fillWith(palette.player(0, 2)); c.drawCircle(x(0.3f), y(0.3f), s * 0.14f, paint)
                fillWith(palette.player(1, 2)); c.drawCircle(x(0.7f), y(0.7f), s * 0.14f, paint)
            }
            "connect_four" -> {
                fillWith(palette.blend(palette.accent, palette.bg, 0.4f)); rect.set(x(0.05f), y(0.1f), x(0.95f), y(0.9f)); c.drawRoundRect(rect, 6 * d, 6 * d, paint)
                for (i in 0..2) for (j in 0..2) {
                    fillWith(if ((i + j) % 3 == 0) palette.player(0, 2) else if ((i * 2 + j) % 3 == 1) palette.player(1, 2) else palette.bg)
                    c.drawCircle(x(0.25f + i * 0.25f), y(0.28f + j * 0.22f), s * 0.085f, paint)
                }
            }
            "snake" -> {
                stroke(5f, palette.accent)
                c.drawLine(x(0.15f), y(0.75f), x(0.15f), y(0.25f), paint); c.drawLine(x(0.15f), y(0.25f), x(0.5f), y(0.25f), paint)
                c.drawLine(x(0.5f), y(0.25f), x(0.5f), y(0.75f), paint); c.drawLine(x(0.5f), y(0.75f), x(0.8f), y(0.75f), paint)
                fillWith(palette.warning); c.drawCircle(x(0.85f), y(0.3f), s * 0.07f, paint)
            }
            "memory_match" -> {
                fillWith(palette.blend(palette.accent, palette.bg, 0.3f)); rect.set(x(0.06f), y(0.18f), x(0.46f), y(0.82f)); c.drawRoundRect(rect, 5 * d, 5 * d, paint)
                fillWith(palette.lighten(palette.card, 0.25f)); rect.set(x(0.54f), y(0.18f), x(0.94f), y(0.82f)); c.drawRoundRect(rect, 5 * d, 5 * d, paint)
                paint.color = palette.success; paint.textAlign = Paint.Align.CENTER; paint.textSize = s * 0.4f
                c.drawText("★︎", x(0.74f), y(0.58f), paint)
                paint.color = Color.WHITE; c.drawText("?", x(0.26f), y(0.58f), paint)
            }
            "reversi" -> {
                fillWith(palette.blend(palette.card, palette.success, 0.4f)); rect.set(x(0.05f), y(0.05f), x(0.95f), y(0.95f)); c.drawRoundRect(rect, 6 * d, 6 * d, paint)
                fillWith(Color.rgb(24, 24, 28)); c.drawCircle(x(0.35f), y(0.35f), s * 0.17f, paint); c.drawCircle(x(0.65f), y(0.65f), s * 0.17f, paint)
                fillWith(Color.rgb(244, 244, 240)); c.drawCircle(x(0.65f), y(0.35f), s * 0.17f, paint); c.drawCircle(x(0.35f), y(0.65f), s * 0.17f, paint)
            }
            else -> { // dots_and_boxes
                stroke(3f, palette.accent)
                c.drawLine(x(0.2f), y(0.2f), x(0.8f), y(0.2f), paint); c.drawLine(x(0.2f), y(0.2f), x(0.2f), y(0.8f), paint)
                c.drawLine(x(0.8f), y(0.2f), x(0.8f), y(0.5f), paint)
                fillWith(palette.text)
                for (i in 0..2) for (j in 0..2) c.drawCircle(x(0.2f + i * 0.3f), y(0.2f + j * 0.3f), 2.5f * d, paint)
            }
        }
    }
}
