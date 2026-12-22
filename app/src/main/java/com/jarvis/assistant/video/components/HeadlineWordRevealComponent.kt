package com.jarvis.assistant.video.components

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.motion.Canvas3DTransform
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.MotionColorMath
import com.jarvis.assistant.video.motion.MotionSpec
import com.jarvis.assistant.video.motion.Transform3DState

/**
 * Large left-aligned (or centered) headline where words reveal sequentially (`>= 80ms` stagger,
 * default `90ms`), rising `24px` with `ease-out` and optional Alight Motion 3D pitch settle,
 * highlighting accent words and growing a thin left-to-right underline over `400ms`.
 */
class HeadlineWordRevealComponent(
    override val id: String,
    private val words: List<TimedWord>,
    private val startMs: Long,
    private val endMs: Long,
    private val textColor: Int,
    private val accentColor: Int,
    private val anchorY: Float,
    private val textSizePx: Float = 88f,
    private val staggerMs: Long = MotionSpec.CLEAN_HEADLINE_WORD_STAGGER_MS,
    private val wordRevealDurationMs: Long = 260L,
    private val risePx: Float = MotionSpec.CLEAN_HEADLINE_RISE_PX,
    private val showUnderline: Boolean = true,
    private val underlineStartOffsetMs: Long = 160L,
    private val underlineDurationMs: Long = MotionSpec.UNDERLINE_GROW_MS,
    private val underlineThicknessPx: Float = 4f,
    private val centered: Boolean = false,
    private val typeface: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD),
    private val enable3DTilt: Boolean = true
) : VideoComponent {

    private val transform = Canvas3DTransform()
    private val safeStagger = staggerMs.coerceAtLeast(MotionSpec.STAGGER_MIN_MS)

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.textSize = textSizePx
        this.typeface = this@HeadlineWordRevealComponent.typeface
        textAlign = Paint.Align.LEFT
    }

    private val underlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL
    }

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        if (words.isEmpty()) return
        val t = frame.timeMs.toDouble()
        val exitEnv = TextLayoutHelper.fadeEnvelope(
            timeMs = t,
            startMs = startMs,
            endMs = endMs,
            enterFadeMs = 1L, // Words individually fade in on stagger
            exitFadeMs = MotionSpec.EXIT_FADE_DURATION_MS
        )
        if (exitEnv <= 0.001f) return

        val spaceWidth = textPaint.measureText(" ")
        val lines = TextLayoutHelper.wrapWords(
            words = words,
            measureWidth = { w -> textPaint.measureText(w) },
            spaceWidth = spaceWidth,
            maxWidthPx = frame.safeWidth
        )
        if (lines.isEmpty()) return

        val lineHeight = textSizePx * 1.18f
        val fm = textPaint.fontMetrics
        var maxLineWidth = 0f

        for ((lineIdx, line) in lines.withIndex()) {
            maxLineWidth = maxOf(maxLineWidth, line.totalWidthPx)
            val lineStartX = if (centered) {
                frame.safeLeft + (frame.safeWidth - line.totalWidthPx) * 0.5f
            } else {
                frame.safeLeft
            }
            val baselineY = anchorY + (lineIdx * lineHeight) - fm.ascent

            for (pw in line.words) {
                val wordIndex = pw.wordIndex
                val wordStart = startMs + wordIndex * safeStagger
                if (t < wordStart.toDouble()) continue

                val localFrac = ((t - wordStart) / wordRevealDurationMs.coerceAtLeast(1L).toDouble())
                    .toFloat().coerceIn(0f, 1f)
                val eased = EasingCurve.EaseOut.sample(localFrac)
                val wordAlpha = (eased * exitEnv).coerceIn(0f, 1f)
                if (wordAlpha <= 0.001f) continue

                val dy = risePx * (1f - eased)
                val rotX = if (enable3DTilt) 14f * (1f - eased) else 0f
                val zDepth = if (enable3DTilt) 75f * (1f - eased) else 0f
                val baseColor = if (pw.word.isAccent) accentColor else textColor
                textPaint.color = MotionColorMath.withAlpha(baseColor, wordAlpha)

                val wordX = lineStartX + pw.xOffsetFromLineStart
                val pivotX = wordX + pw.widthPx * 0.5f
                val pivotY = baselineY + fm.ascent * 0.4f

                val state = Transform3DState(
                    y = dy,
                    z = zDepth,
                    rotationXDeg = rotX,
                    opacity = wordAlpha
                )
                transform.withTransform(
                    canvas = canvas,
                    anchorX = pivotX,
                    anchorY = pivotY,
                    state = state,
                    cameraRigState = cameraState
                ) {
                    canvas.drawText(pw.word.text, wordX, baselineY, textPaint)
                }
            }
        }

        if (showUnderline && maxLineWidth > 0f) {
            val ulStart = startMs + underlineStartOffsetMs
            if (t >= ulStart.toDouble()) {
                val growFrac = ((t - ulStart) / underlineDurationMs.coerceAtLeast(1L).toDouble())
                    .toFloat().coerceIn(0f, 1f)
                val easedGrow = EasingCurve.EaseOut.sample(growFrac)
                val ulTop = anchorY + (lines.size * lineHeight) + 14f
                val targetWidth = minOf(maxLineWidth * 0.45f, frame.safeWidth)
                val ulLeft = if (centered) {
                    frame.safeLeft + (frame.safeWidth - targetWidth) * 0.5f
                } else {
                    frame.safeLeft
                }
                underlinePaint.color = MotionColorMath.withAlpha(accentColor, exitEnv)
                transform.withTransform(
                    canvas = canvas,
                    anchorX = ulLeft,
                    anchorY = ulTop,
                    state = Transform3DState(opacity = exitEnv),
                    cameraRigState = cameraState
                ) {
                    canvas.drawRect(
                        ulLeft,
                        ulTop,
                        ulLeft + (targetWidth * easedGrow),
                        ulTop + underlineThicknessPx,
                        underlinePaint
                    )
                }
            }
        }
    }
}
