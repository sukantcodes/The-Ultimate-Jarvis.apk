package com.jarvis.assistant.video.components

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.motion.MotionColorMath
import com.jarvis.assistant.video.motion.Transform3DState
import kotlin.math.cos
import kotlin.math.sin

/**
 * Reference 3 (`ainovaas`) inspired atmospheric 9:16 vector mood reel backdrop.
 *
 * Strictly colour-disciplined to the selected template palette (zero generic purple-blue AI gradients,
 * zero cheap rigged cartoon faces). Smoothly cross-dissolves across three layered cinematic chapters:
 * 1. **Night City Horizon (`0..36%`)**: layered building silhouettes, glowing lit windows, streetlamps,
 *    cratered glowing moon halo, slow parallax drift.
 * 2. **Minimal Animated Chat UI (`32..70%`)**: rounded phone mockup framed by radial glow, incoming/outgoing
 *    bubbles popping in sequentially, pulsing typing dots (`...`), `1d` / `3d` / `1w` time-skip pills,
 *    blinking composer cursor, subtle online dot dimming.
 * 3. **Warm Sunrise Horizon (`66..100%`)**: rising glowing sun orb, layered horizon hills, gentle bird silhouettes,
 *    soft light haze, calm emotional closure.
 */
class StoryMoodBackdropComponent(
    override val id: String,
    private val backgroundColor: Int,
    private val accentColor: Int,
    private val textColor: Int,
    private val durationMs: Long,
    private val monoTypeface: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
) : VideoComponent {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = monoTypeface
        textSize = 22f
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val hillPath = Path()
    private val birdPath = Path()

    private val buildings: List<Building> = listOf(
        Building(0.00f, 0.14f, 0.34f, 3, 5),
        Building(0.13f, 0.17f, 0.44f, 3, 6),
        Building(0.28f, 0.15f, 0.30f, 2, 4),
        Building(0.42f, 0.18f, 0.49f, 4, 7),
        Building(0.58f, 0.14f, 0.36f, 2, 5),
        Building(0.71f, 0.16f, 0.42f, 3, 6),
        Building(0.85f, 0.17f, 0.33f, 3, 4)
    )

    private data class Building(val xFrac: Float, val wFrac: Float, val hFrac: Float, val cols: Int, val rows: Int)

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        val p = if (durationMs <= 0L) 0f else (frame.timeMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        val sec = frame.timeMs / 1000.0

        val w1 = chapterWeight(p, 0.0f, 0.30f, 0.40f)
        val w2 = chapterWeight(p, 0.30f, 0.62f, 0.72f)
        val w3 = chapterWeight(p, 0.62f, 1.0f, 1.1f)

        val deepTone = MotionColorMath.lerpArgb(backgroundColor, 0xFF000000.toInt(), 0.24f)
        val midTone = MotionColorMath.lerpArgb(backgroundColor, accentColor, 0.14f)

        if (w1 > 0.01f) drawNightCityChapter(canvas, frame, sec, deepTone, midTone, w1)
        if (w2 > 0.01f) drawChatUiChapter(canvas, frame, sec, p, deepTone, w2)
        if (w3 > 0.01f) drawSunriseChapter(canvas, frame, sec, p, deepTone, w3)
    }

    private fun drawNightCityChapter(
        canvas: Canvas,
        frame: VideoFrameContext,
        sec: Double,
        deepTone: Int,
        midTone: Int,
        alpha: Float
    ) {
        val w = frame.width.toFloat()
        val h = frame.height.toFloat()

        // Glowing moon with layered radial halo
        val moonX = w * 0.76f + sin(sec * 0.25).toFloat() * 14f
        val moonY = h * 0.36f
        val moonR = 54f
        drawGlow(canvas, moonX, moonY, moonR * 4.2f, accentColor, alpha * 0.22f)
        fillPaint.color = MotionColorMath.withAlpha(textColor, alpha * 0.90f)
        canvas.drawCircle(moonX, moonY, moonR, fillPaint)
        fillPaint.color = MotionColorMath.withAlpha(backgroundColor, alpha * 0.16f)
        canvas.drawCircle(moonX - 14f, moonY - 8f, 10f, fillPaint)
        canvas.drawCircle(moonX + 16f, moonY + 12f, 7f, fillPaint)

        // Subtle sky stars twinkling
        for (i in 0 until 14) {
            val sx = ((i * 197 + 41) % 920) + 80f
            val sy = h * 0.26f + ((i * 89) % 260)
            val tw = 0.4f + 0.6f * kotlin.math.abs(sin(sec * (1.2 + i * 0.13) + i)).toFloat()
            fillPaint.color = MotionColorMath.withAlpha(textColor, alpha * 0.45f * tw)
            canvas.drawCircle(sx, sy, if (i % 3 == 0) 3f else 2f, fillPaint)
        }

        // Layered parallax silhouettes
        val horizonY = h * 0.78f
        val parallax = (sin(sec * 0.22) * 18.0).toFloat()
        for (b in buildings) {
            val left = b.xFrac * w + parallax * (if (b.hFrac > 0.4f) 0.8f else 0.35f)
            val bw = b.wFrac * w
            val bh = b.hFrac * h * 0.45f
            val top = horizonY - bh
            fillPaint.color = MotionColorMath.withAlpha(MotionColorMath.lerpArgb(deepTone, midTone, if (b.hFrac > 0.4f) 0.15f else 0.35f), alpha * 0.88f)
            canvas.drawRect(left, top, left + bw, horizonY + 140f, fillPaint)

            // Warm lit windows
            val winW = bw / (b.cols * 2.1f)
            val winH = winW * 1.25f
            for (r in 0 until b.rows) {
                for (c in 0 until b.cols) {
                    val hash = (r * 31 + c * 17 + (b.xFrac * 100).toInt()) % 7
                    if (hash <= 2) {
                        val wx = left + (c + 0.45f) * (bw / b.cols)
                        val wy = top + 28f + r * (winH + 18f)
                        if (wy + winH < horizonY - 12f) {
                            fillPaint.color = MotionColorMath.withAlpha(accentColor, alpha * (if (hash == 0) 0.55f else 0.28f))
                            canvas.drawRoundRect(wx, wy, wx + winW, wy + winH, 3f, 3f, fillPaint)
                        }
                    }
                }
            }
        }

        // Streetlamp poles with soft radial glow pools
        for (lxFrac in listOf(0.20f, 0.82f)) {
            val lx = lxFrac * w + parallax * 1.15f
            val lampY = horizonY - 115f
            strokePaint.strokeWidth = 6f
            strokePaint.color = MotionColorMath.withAlpha(deepTone, alpha * 0.95f)
            canvas.drawLine(lx, lampY, lx, horizonY + 40f, strokePaint)
            drawGlow(canvas, lx, lampY, 120f, accentColor, alpha * 0.30f)
            fillPaint.color = MotionColorMath.withAlpha(accentColor, alpha * 0.92f)
            canvas.drawCircle(lx, lampY, 12f, fillPaint)
        }

        // Ground road fade
        fillPaint.color = MotionColorMath.withAlpha(deepTone, alpha * 0.95f)
        canvas.drawRect(0f, horizonY, w, h, fillPaint)
    }

    private fun drawChatUiChapter(
        canvas: Canvas,
        frame: VideoFrameContext,
        sec: Double,
        globalProgress: Float,
        deepTone: Int,
        alpha: Float
    ) {
        val localP = ((globalProgress - 0.30f) / 0.40f).coerceIn(0f, 1f)
        val w = frame.width.toFloat()
        val h = frame.height.toFloat()
        val phoneW = w * 0.58f
        val phoneH = h * 0.42f
        val left = (w - phoneW) * 0.5f
        val top = h * 0.33f
        val right = left + phoneW
        val bottom = top + phoneH

        // Ambient glow behind phone
        drawGlow(canvas, w * 0.5f, top + phoneH * 0.5f, phoneW * 0.95f, accentColor, alpha * 0.24f)

        // Phone outer body
        rect.set(left - 14f, top - 14f, right + 14f, bottom + 14f)
        fillPaint.color = MotionColorMath.withAlpha(deepTone, alpha * 0.92f)
        canvas.drawRoundRect(rect, 48f, 48f, fillPaint)
        strokePaint.strokeWidth = 3.5f
        strokePaint.color = MotionColorMath.withAlpha(accentColor, alpha * 0.48f)
        canvas.drawRoundRect(rect, 48f, 48f, strokePaint)

        // Inner screen
        rect.set(left, top, right, bottom)
        fillPaint.color = MotionColorMath.withAlpha(MotionColorMath.lerpArgb(backgroundColor, 0xFF000000.toInt(), 0.32f), alpha * 0.96f)
        canvas.drawRoundRect(rect, 38f, 38f, fillPaint)

        // Header avatar + dimming presence dot
        val headerY = top + 52f
        fillPaint.color = MotionColorMath.withAlpha(accentColor, alpha * 0.38f)
        canvas.drawCircle(left + 48f, headerY, 20f, fillPaint)
        fillPaint.color = MotionColorMath.withAlpha(textColor, alpha * 0.42f)
        canvas.drawRoundRect(left + 84f, headerY - 12f, left + 220f, headerY - 2f, 5f, 5f, fillPaint)
        fillPaint.color = MotionColorMath.withAlpha(textColor, alpha * 0.22f)
        canvas.drawRoundRect(left + 84f, headerY + 6f, left + 160f, headerY + 14f, 4f, 4f, fillPaint)
        val dotColor = if (localP < 0.45f) accentColor else MotionColorMath.lerpArgb(accentColor, textColor, 0.55f)
        fillPaint.color = MotionColorMath.withAlpha(dotColor, alpha * (if (localP < 0.45f) 0.92f else 0.35f))
        canvas.drawCircle(right - 40f, headerY, 7f, fillPaint)

        // Bubbles animating sequentially
        val bubbles = listOf(
            Triple(0.08f, false, 0.44f),
            Triple(0.22f, true, 0.52f),
            Triple(0.38f, false, 0.40f),
            Triple(0.56f, true, 0.48f)
        )
        var by = top + 120f
        for ((appearAt, outgoing, widthFrac) in bubbles) {
            if (localP >= appearAt) {
                val f = ((localP - appearAt) / 0.12f).coerceIn(0f, 1f)
                val bw = phoneW * widthFrac
                val bl = if (outgoing) right - 32f - bw else left + 32f
                val bubbleColor = if (outgoing) {
                    MotionColorMath.withAlpha(accentColor, alpha * f * 0.72f)
                } else {
                    MotionColorMath.withAlpha(textColor, alpha * f * 0.22f)
                }
                fillPaint.color = bubbleColor
                rect.set(bl, by + (1f - f) * 14f, bl + bw, by + 54f + (1f - f) * 14f)
                canvas.drawRoundRect(rect, 22f, 22f, fillPaint)

                // Abstract text lines inside bubble
                fillPaint.color = MotionColorMath.withAlpha(textColor, alpha * f * 0.52f)
                canvas.drawRoundRect(rect.left + 20f, rect.top + 16f, rect.right - 26f, rect.top + 24f, 4f, 4f, fillPaint)
                canvas.drawRoundRect(rect.left + 20f, rect.top + 31f, rect.left + bw * 0.62f, rect.top + 38f, 3.5f, 3.5f, fillPaint)
            }
            by += 78f
        }

        // Time-skip pill (`1d`, `3d`, `1w`)
        val tag = when {
            localP > 0.78f -> "3w"
            localP > 0.64f -> "1w"
            localP > 0.48f -> "3d"
            localP > 0.30f -> "1d"
            else -> null
        }
        if (tag != null) {
            val tagY = by + 16f
            rect.set(w * 0.5f - 44f, tagY, w * 0.5f + 44f, tagY + 38f)
            fillPaint.color = MotionColorMath.withAlpha(accentColor, alpha * 0.22f)
            canvas.drawRoundRect(rect, 19f, 19f, fillPaint)
            val fm = pillTextPaint.fontMetrics
            pillTextPaint.color = MotionColorMath.withAlpha(textColor, alpha * 0.85f)
            canvas.drawText(tag, w * 0.5f, rect.centerY() - (fm.ascent + fm.descent) * 0.5f, pillTextPaint)
        }

        // Bottom composer with pulsing typing indicator / blinking cursor
        val compTop = bottom - 76f
        rect.set(left + 24f, compTop, right - 24f, bottom - 22f)
        fillPaint.color = MotionColorMath.withAlpha(textColor, alpha * 0.12f)
        canvas.drawRoundRect(rect, 27f, 27f, fillPaint)
        val cursorOn = ((sec * 2.0).toInt() % 2 == 0)
        if (cursorOn) {
            strokePaint.strokeWidth = 3f
            strokePaint.color = MotionColorMath.withAlpha(accentColor, alpha * 0.9f)
            canvas.drawLine(rect.left + 28f, rect.centerY() - 12f, rect.left + 28f, rect.centerY() + 12f, strokePaint)
        }
        for (i in 0 until 3) {
            val pulse = 0.35f + 0.65f * kotlin.math.abs(sin(sec * 4.5 + i * 0.9)).toFloat()
            fillPaint.color = MotionColorMath.withAlpha(textColor, alpha * 0.5f * pulse)
            canvas.drawCircle(rect.left + 64f + i * 16f, rect.centerY(), 4.5f, fillPaint)
        }
        // Send circle
        fillPaint.color = MotionColorMath.withAlpha(accentColor, alpha * 0.88f)
        canvas.drawCircle(rect.right - 28f, rect.centerY(), 17f, fillPaint)
    }

    private fun drawSunriseChapter(
        canvas: Canvas,
        frame: VideoFrameContext,
        sec: Double,
        globalProgress: Float,
        deepTone: Int,
        alpha: Float
    ) {
        val localP = ((globalProgress - 0.62f) / 0.38f).coerceIn(0f, 1f)
        val w = frame.width.toFloat()
        val h = frame.height.toFloat()

        // Rising warm sun orb strictly in palette accent/text harmony
        val sunY = h * (0.64f - 0.16f * localP)
        val sunX = w * 0.5f
        val sunR = 115f
        drawGlow(canvas, sunX, sunY, sunR * 3.8f, accentColor, alpha * 0.32f)
        val sunFill = MotionColorMath.lerpArgb(accentColor, textColor, 0.38f)
        fillPaint.color = MotionColorMath.withAlpha(sunFill, alpha * 0.92f)
        canvas.drawCircle(sunX, sunY, sunR, fillPaint)

        // Subtle birds drifting softly
        strokePaint.strokeWidth = 3.5f
        strokePaint.color = MotionColorMath.withAlpha(deepTone, alpha * 0.65f)
        for (i in 0 until 3) {
            val bx = w * (0.28f + i * 0.19f) + (sin(sec * 0.6 + i) * 28.0).toFloat()
            val by = h * (0.37f + (i % 2) * 0.04f) + (cos(sec * 2.4 + i) * 6.0).toFloat()
            val wing = 14f + sin(sec * 5.0 + i * 1.4).toFloat() * 5f
            birdPath.reset()
            birdPath.moveTo(bx - wing, by - 4f)
            birdPath.quadTo(bx - wing * 0.45f, by - 12f, bx, by)
            birdPath.quadTo(bx + wing * 0.45f, by - 12f, bx + wing, by - 4f)
            canvas.drawPath(birdPath, strokePaint)
        }

        // Two layered rolling horizon hills
        val hillBaseY = h * 0.66f
        hillPath.reset()
        hillPath.moveTo(0f, h)
        hillPath.lineTo(0f, hillBaseY)
        hillPath.quadTo(w * 0.30f, hillBaseY - 78f, w * 0.62f, hillBaseY + 12f)
        hillPath.quadTo(w * 0.85f, hillBaseY + 56f, w, hillBaseY - 24f)
        hillPath.lineTo(w, h)
        hillPath.close()
        fillPaint.shader = LinearGradient(
            0f, hillBaseY - 80f, 0f, h,
            MotionColorMath.withAlpha(MotionColorMath.lerpArgb(backgroundColor, accentColor, 0.32f), alpha * 0.90f),
            MotionColorMath.withAlpha(deepTone, alpha * 0.96f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(hillPath, fillPaint)
        fillPaint.shader = null

        hillPath.reset()
        hillPath.moveTo(0f, h)
        hillPath.lineTo(0f, hillBaseY + 90f)
        hillPath.quadTo(w * 0.48f, hillBaseY + 18f, w, hillBaseY + 110f)
        hillPath.lineTo(w, h)
        hillPath.close()
        fillPaint.color = MotionColorMath.withAlpha(deepTone, alpha * 0.94f)
        canvas.drawPath(hillPath, fillPaint)
    }

    private fun drawGlow(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int, alpha: Float) {
        fillPaint.shader = RadialGradient(
            cx, cy, radius.coerceAtLeast(1f),
            intArrayOf(
                MotionColorMath.withAlpha(color, alpha),
                MotionColorMath.withAlpha(color, alpha * 0.30f),
                MotionColorMath.withAlpha(color, 0f)
            ),
            floatArrayOf(0f, 0.44f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, fillPaint)
        fillPaint.shader = null
    }

    private fun chapterWeight(p: Float, start: Float, fadeOutStart: Float, end: Float): Float {
        if (p < start - 0.08f || p > end) return 0f
        val fadeIn = if (start <= 0f) 1f else ((p - (start - 0.08f)) / 0.10f).coerceIn(0f, 1f)
        val fadeOut = if (end >= 1f) 1f else ((end - p) / (end - fadeOutStart).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
        return minOf(fadeIn, fadeOut)
    }
}
