package com.jarvis.assistant.video.components

import android.graphics.BlurMaskFilter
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
 * Timed caption phrase renderer supporting two distinct visual behaviors:
 * - [Style.ACCUMULATE_NEON_GLOW]: Marco Neon Glow word-by-word accumulation (`180ms` ease-out
 *   `0.85 -> 1.0` pop + brightness flash, earlier words dimmer, layered same-color glow,
 *   `1.6x` hero line scale, whole phrase fades out together over `250ms`, zero box/outline).
 * - [Style.CENTERED_SUBTITLE]: Clean smaller centered caption line with `250ms` line fade.
 */
class CaptionLineComponent(
    override val id: String,
    private val words: List<TimedWord>,
    private val phraseStartMs: Long,
    private val phraseEndMs: Long,
    private val baseColor: Int,
    private val centerYFraction: Float = 0.65f,
    private val baseTextSizePx: Float = 84f,
    private val heroMultiplier: Float = 1.6f,
    private val allCaps: Boolean = false,
    private val style: Style = Style.ACCUMULATE_NEON_GLOW,
    private val typeface: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD),
    private val activeWordHighlightColor: Int? = null,
    private val subtleBackdropPill: Boolean = false
) : VideoComponent {

    enum class Style {
        ACCUMULATE_NEON_GLOW,
        CENTERED_SUBTITLE
    }

    private val transform = Canvas3DTransform()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.typeface = this@CaptionLineComponent.typeface
        textAlign = Paint.Align.LEFT
    }

    private val outerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.typeface = this@CaptionLineComponent.typeface
        textAlign = Paint.Align.LEFT
        maskFilter = BlurMaskFilter(28f, BlurMaskFilter.Blur.NORMAL)
    }

    private val innerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.typeface = this@CaptionLineComponent.typeface
        textAlign = Paint.Align.LEFT
        maskFilter = BlurMaskFilter(11f, BlurMaskFilter.Blur.NORMAL)
    }

    private val subtitlePillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        if (words.isEmpty()) return
        val t = frame.timeMs.toDouble()
        val fadeDuration = if (style == Style.ACCUMULATE_NEON_GLOW) {
            MotionSpec.LINE_FADE_DURATION_MS
        } else {
            MotionSpec.EXIT_FADE_DURATION_MS
        }
        val phraseAlpha = TextLayoutHelper.fadeEnvelope(
            timeMs = t,
            startMs = phraseStartMs,
            endMs = phraseEndMs,
            enterFadeMs = if (style == Style.ACCUMULATE_NEON_GLOW) 0L else MotionSpec.LINE_FADE_DURATION_MS,
            exitFadeMs = fadeDuration
        )
        if (phraseAlpha <= 0.001f) return

        val displayWords = words.map { w ->
            val txt = if (allCaps) w.text.uppercase(java.util.Locale.getDefault()) else w.text
            w.copy(text = txt)
        }
        val isHero = displayWords.any { it.isHero }
        val targetSize = if (isHero && style == Style.ACCUMULATE_NEON_GLOW) {
            baseTextSizePx * heroMultiplier
        } else {
            baseTextSizePx
        }

        // Auto-shrink font only if a single unbroken token would exceed safe margins
        val fittedSize = fitMaxTokenSize(displayWords, targetSize, frame.safeWidth)
        fillPaint.textSize = fittedSize
        outerGlowPaint.textSize = fittedSize
        innerGlowPaint.textSize = fittedSize

        val spaceWidth = fillPaint.measureText(" ")
        val lines = TextLayoutHelper.wrapWords(
            words = displayWords,
            measureWidth = { txt -> fillPaint.measureText(txt) },
            spaceWidth = spaceWidth,
            maxWidthPx = frame.safeWidth
        )
        if (lines.isEmpty()) return

        val lineHeight = fittedSize * 1.18f
        val blockHeight = lines.size * lineHeight
        val blockTopY = (frame.height * centerYFraction) - (blockHeight * 0.5f)
        val fm = fillPaint.fontMetrics

        if (style == Style.CENTERED_SUBTITLE) {
            val activeIdx = displayWords.indexOfLast { t >= it.startMs.toDouble() }
            if (subtleBackdropPill) {
                subtitlePillPaint.color = MotionColorMath.withAlpha(0xFF000000.toInt(), phraseAlpha * 0.42f)
            }

            for ((lineIdx, line) in lines.withIndex()) {
                val startX = frame.safeLeft + (frame.safeWidth - line.totalWidthPx) * 0.5f
                val baselineY = blockTopY + (lineIdx * lineHeight) - fm.ascent

                if (subtleBackdropPill) {
                    val padX = 24f
                    val top = baselineY + fm.ascent - 10f
                    val bot = baselineY + fm.descent + 10f
                    canvas.drawRoundRect(
                        startX - padX,
                        top,
                        startX + line.totalWidthPx + padX,
                        bot,
                        18f,
                        18f,
                        subtitlePillPaint
                    )
                }

                if (activeWordHighlightColor == null) {
                    val lineText = line.words.joinToString(" ") { it.word.text }
                    fillPaint.color = MotionColorMath.withAlpha(baseColor, phraseAlpha)
                    transform.withTransform(
                        canvas = canvas,
                        anchorX = frame.width * 0.5f,
                        anchorY = baselineY + fm.ascent * 0.4f,
                        state = Transform3DState(opacity = phraseAlpha),
                        cameraRigState = cameraState
                    ) {
                        canvas.drawText(lineText, startX, baselineY, fillPaint)
                    }
                } else {
                    for (pw in line.words) {
                        val isCurrent = pw.wordIndex == activeIdx
                        val isSpoken = activeIdx >= 0 && pw.wordIndex < activeIdx
                        val wordColor = when {
                            isCurrent -> MotionColorMath.withAlpha(activeWordHighlightColor, phraseAlpha)
                            isSpoken -> MotionColorMath.withAlpha(baseColor, phraseAlpha * 0.92f)
                            else -> MotionColorMath.withAlpha(baseColor, phraseAlpha * 0.55f)
                        }
                        val wordX = startX + pw.xOffsetFromLineStart
                        val popScale = if (isCurrent) {
                            val frac = ((t - pw.word.startMs).coerceAtLeast(0.0) / 140.0).toFloat().coerceIn(0f, 1f)
                            0.94f + 0.06f * EasingCurve.EaseOut.sample(frac)
                        } else 1f
                        fillPaint.color = wordColor
                        transform.withTransform(
                            canvas = canvas,
                            anchorX = wordX + pw.widthPx * 0.5f,
                            anchorY = baselineY + fm.ascent * 0.35f,
                            state = Transform3DState(scaleX = popScale, scaleY = popScale, opacity = phraseAlpha),
                            cameraRigState = cameraState
                        ) {
                            canvas.drawText(pw.word.text, wordX, baselineY, fillPaint)
                        }
                    }
                }
            }
            return
        }

        // ACCUMULATE_NEON_GLOW: words accumulate as their startMs arrives; newest word pops + flashes
        val activeWordIndex = displayWords.indexOfLast { t >= it.startMs.toDouble() }
        if (activeWordIndex < 0) return

        for ((lineIdx, line) in lines.withIndex()) {
            val startX = frame.safeLeft + (frame.safeWidth - line.totalWidthPx) * 0.5f
            val baselineY = blockTopY + (lineIdx * lineHeight) - fm.ascent

            for (pw in line.words) {
                val idx = pw.wordIndex
                if (t < pw.word.startMs.toDouble()) continue

                val popElapsedMs = (t - pw.word.startMs).coerceAtLeast(0.0)
                val popFrac = (popElapsedMs / MotionSpec.WORD_POP_DURATION_MS.toDouble())
                    .toFloat().coerceIn(0f, 1f)
                val easedPop = EasingCurve.EaseOut.sample(popFrac)
                val scale = MotionSpec.WORD_POP_SCALE_START +
                    (MotionSpec.WORD_POP_SCALE_END - MotionSpec.WORD_POP_SCALE_START) * easedPop

                val isCurrentWord = idx == activeWordIndex
                val flash = if (popFrac < 1f) (1f - easedPop) * 0.58f else 0f
                val dimFactor = if (isCurrentWord) 1.0f else 0.72f
                val wordAlpha = (phraseAlpha * dimFactor).coerceIn(0f, 1f)
                if (wordAlpha <= 0.001f) continue

                val coreColor = MotionColorMath.withAlpha(
                    MotionColorMath.transformColor(baseColor, brightnessBoost = flash),
                    wordAlpha
                )
                val innerGlowColor = MotionColorMath.withAlpha(
                    MotionColorMath.transformColor(baseColor, brightnessBoost = flash * 0.4f),
                    wordAlpha * if (isCurrentWord) 0.90f else 0.45f
                )
                val outerGlowColor = MotionColorMath.withAlpha(
                    baseColor,
                    wordAlpha * if (isCurrentWord) 0.65f else 0.30f
                )

                val wordX = startX + pw.xOffsetFromLineStart
                val pivotX = wordX + pw.widthPx * 0.5f
                val pivotY = baselineY + fm.ascent * 0.35f
                val zPop = -90f * (1f - easedPop)

                val state = Transform3DState(
                    z = zPop,
                    scaleX = scale,
                    scaleY = scale,
                    opacity = wordAlpha
                )
                transform.withTransform(
                    canvas = canvas,
                    anchorX = pivotX,
                    anchorY = pivotY,
                    state = state,
                    cameraRigState = cameraState
                ) {
                    outerGlowPaint.color = outerGlowColor
                    canvas.drawText(pw.word.text, wordX, baselineY, outerGlowPaint)

                    innerGlowPaint.color = innerGlowColor
                    canvas.drawText(pw.word.text, wordX, baselineY, innerGlowPaint)

                    fillPaint.color = coreColor
                    canvas.drawText(pw.word.text, wordX, baselineY, fillPaint)
                }
            }
        }
    }

    private fun fitMaxTokenSize(words: List<TimedWord>, desiredSize: Float, maxWidth: Float): Float {
        var size = desiredSize
        fillPaint.textSize = size
        while (size > 28f) {
            val widest = words.maxOfOrNull { fillPaint.measureText(it.text) } ?: 0f
            if (widest <= maxWidth) break
            size -= 3f
            fillPaint.textSize = size
        }
        return size
    }
}
