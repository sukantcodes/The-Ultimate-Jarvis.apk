package com.jarvis.assistant.video.components

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.Typeface
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.motion.Canvas3DTransform
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.MotionColorMath
import com.jarvis.assistant.video.motion.MotionSpec
import com.jarvis.assistant.video.motion.Transform3DState

/**
 * Large editorial/kinetic headline synchronized directly to the single voice word-timing clock.
 *
 * BUG 2 FIX:
 * - When [useWordTimestamps] is true (default), each word reveals at its actual voice `startMs`
 *   (enforcing >= 80ms minimum visual separation when two tokens collide), so the headline NEVER
 *   falls out of sync or freezes on stale text while captions advance.
 *
 * Supports three reference-grade reveal styles:
 * - [RevealMode.WORD_POP_FLASH]: `180ms` ease-out scale `0.85 -> 1.0` + brightness flash + micro 3D tilt.
 * - [RevealMode.FEATHERED_WIPE]: Reference 1 (`typoalok`) signature soft-edge left-to-right gradient mask wipe.
 * - [RevealMode.SOFT_GHOST_SETTLE]: Reference 2 (`typography_4k`) smooth alpha ghost-in + subtle settle.
 */
class HeadlineWordRevealComponent(
    override val id: String,
    private val words: List<TimedWord>,
    private val startMs: Long,
    private val endMs: Long,
    private val textColor: Int,
    private val accentColor: Int,
    private val anchorY: Float,
    private val textSizePx: Float = 108f,
    private val staggerMs: Long = MotionSpec.CLEAN_HEADLINE_WORD_STAGGER_MS,
    private val wordRevealDurationMs: Long = MotionSpec.WORD_POP_DURATION_MS,
    private val risePx: Float = MotionSpec.CLEAN_HEADLINE_RISE_PX,
    private val showUnderline: Boolean = true,
    private val underlineStartOffsetMs: Long = 100L,
    private val underlineDurationMs: Long = MotionSpec.UNDERLINE_GROW_MS,
    private val underlineThicknessPx: Float = 6f,
    private val centered: Boolean = false,
    private val allCaps: Boolean = false,
    private val letterSpacingEm: Float = -0.025f,
    private val lineHeightMultiplier: Float = 1.08f,
    private val maxWidthFraction: Float = 1.0f,
    private val leftOffsetPx: Float = 0f,
    private val useWordTimestamps: Boolean = true,
    private val revealMode: RevealMode = RevealMode.WORD_POP_FLASH,
    private val typeface: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD),
    private val enable3DTilt: Boolean = true,
    private val subtleShadow: Boolean = false
) : VideoComponent {

    enum class RevealMode {
        WORD_POP_FLASH,
        FEATHERED_WIPE,
        SOFT_GHOST_SETTLE
    }

    private val transform = Canvas3DTransform()
    private val safeStagger = staggerMs.coerceAtLeast(MotionSpec.STAGGER_MIN_MS)

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.textSize = textSizePx
        this.typeface = this@HeadlineWordRevealComponent.typeface
        textAlign = Paint.Align.LEFT
        letterSpacing = letterSpacingEm
    }

    private val underlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL
    }

    private val underlineGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(14f, BlurMaskFilter.Blur.NORMAL)
    }

    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    private val displayWords: List<TimedWord> = words.map { w ->
        if (allCaps) w.copy(text = w.text.uppercase(java.util.Locale.getDefault())) else w
    }

    private val wordEnterTimesMs: LongArray = computeWordEnterTimes()

    private fun computeWordEnterTimes(): LongArray {
        val out = LongArray(displayWords.size)
        var prev = startMs - safeStagger
        for (i in displayWords.indices) {
            val raw = if (useWordTimestamps) {
                displayWords[i].startMs.coerceIn(startMs, maxOf(startMs, endMs - 160L))
            } else {
                startMs + i * safeStagger
            }
            val safe = if (i == 0) raw else maxOf(raw, prev + MotionSpec.STAGGER_MIN_MS)
            out[i] = safe.coerceAtMost(maxOf(startMs, endMs - 100L))
            prev = out[i]
        }
        return out
    }

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        if (displayWords.isEmpty()) return
        val t = frame.timeMs.toDouble()
        val exitEnv = TextLayoutHelper.fadeEnvelope(
            timeMs = t,
            startMs = startMs,
            endMs = endMs,
            enterFadeMs = 1L,
            exitFadeMs = MotionSpec.EXIT_FADE_DURATION_MS
        )
        if (exitEnv <= 0.001f) return

        val availableW = (frame.safeWidth * maxWidthFraction.coerceIn(0.35f, 1.0f)).coerceAtLeast(180f)
        val fittedSize = fitFontSize(displayWords, textSizePx, availableW)
        textPaint.textSize = fittedSize

        val spaceWidth = textPaint.measureText(" ")
        val lines = TextLayoutHelper.wrapWords(
            words = displayWords,
            measureWidth = { w -> textPaint.measureText(w) },
            spaceWidth = spaceWidth,
            maxWidthPx = availableW
        )
        if (lines.isEmpty()) return

        val lineHeight = fittedSize * lineHeightMultiplier
        val fm = textPaint.fontMetrics
        var maxLineWidth = 0f

        val regionLeft = frame.safeLeft + leftOffsetPx

        for ((lineIdx, line) in lines.withIndex()) {
            maxLineWidth = maxOf(maxLineWidth, line.totalWidthPx)
            val lineStartX = if (centered) {
                regionLeft + (availableW - line.totalWidthPx) * 0.5f
            } else {
                regionLeft
            }
            val baselineY = anchorY + (lineIdx * lineHeight) - fm.ascent

            for (pw in line.words) {
                val wordStart = wordEnterTimesMs[pw.wordIndex]
                if (t < wordStart.toDouble()) continue

                val revealDur = when (revealMode) {
                    RevealMode.FEATHERED_WIPE -> maxOf(wordRevealDurationMs, 280L)
                    RevealMode.SOFT_GHOST_SETTLE -> maxOf(wordRevealDurationMs, 240L)
                    RevealMode.WORD_POP_FLASH -> wordRevealDurationMs.coerceAtLeast(160L)
                }
                val localFrac = ((t - wordStart) / revealDur.toDouble()).toFloat().coerceIn(0f, 1f)
                val eased = when (revealMode) {
                    RevealMode.FEATHERED_WIPE -> EasingCurve.CubicBezier.AlightMotionSnappy.sample(localFrac)
                    RevealMode.SOFT_GHOST_SETTLE -> EasingCurve.EaseOut.sample(localFrac)
                    RevealMode.WORD_POP_FLASH -> EasingCurve.EaseOut.sample(localFrac)
                }

                val wordX = lineStartX + pw.xOffsetFromLineStart
                val pivotX = wordX + pw.widthPx * 0.5f
                val pivotY = baselineY + fm.ascent * 0.4f
                val baseColor = if (pw.word.isAccent) accentColor else textColor

                when (revealMode) {
                    RevealMode.FEATHERED_WIPE -> {
                        val wordAlpha = exitEnv.coerceIn(0f, 1f)
                        if (wordAlpha <= 0.001f) continue
                        textPaint.color = MotionColorMath.withAlpha(baseColor, wordAlpha)
                        if (subtleShadow) {
                            textPaint.setShadowLayer(16f, 0f, 6f, Color.argb((wordAlpha * 60f).toInt(), 0, 0, 0))
                        } else {
                            textPaint.clearShadowLayer()
                        }
                        if (eased >= 0.995f) {
                            transform.withTransform(
                                canvas = canvas,
                                anchorX = pivotX,
                                anchorY = pivotY,
                                state = Transform3DState(opacity = wordAlpha),
                                cameraRigState = cameraState
                            ) {
                                canvas.drawText(pw.word.text, wordX, baselineY, textPaint)
                            }
                        } else {
                            val pad = 16f
                            val left = wordX - pad
                            val right = wordX + pw.widthPx + pad
                            val top = baselineY + fm.ascent - pad
                            val bottom = baselineY + fm.descent + pad
                            val feather = maxOf(42f, pw.widthPx * 0.38f)
                            val sweepEdge = left + (right - left + feather) * eased
                            val saveLayer = canvas.saveLayer(left, top, right, bottom, null)
                            transform.withTransform(
                                canvas = canvas,
                                anchorX = pivotX,
                                anchorY = pivotY,
                                state = Transform3DState(y = 8f * (1f - eased), opacity = wordAlpha),
                                cameraRigState = cameraState
                            ) {
                                canvas.drawText(pw.word.text, wordX, baselineY, textPaint)
                            }
                            maskPaint.shader = LinearGradient(
                                (sweepEdge - feather), 0f, sweepEdge, 0f,
                                Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP
                            )
                            canvas.drawRect(left, top, right, bottom, maskPaint)
                            maskPaint.shader = null
                            canvas.restoreToCount(saveLayer)
                        }
                    }

                    RevealMode.SOFT_GHOST_SETTLE -> {
                        val wordAlpha = (eased * exitEnv).coerceIn(0f, 1f)
                        if (wordAlpha <= 0.001f) continue
                        val scale = 0.94f + 0.06f * eased
                        val dy = 14f * (1f - eased)
                        textPaint.color = MotionColorMath.withAlpha(baseColor, wordAlpha)
                        if (subtleShadow) {
                            textPaint.setShadowLayer(18f, 0f, 6f, Color.argb((wordAlpha * 95f).toInt(), 0, 0, 0))
                        } else {
                            textPaint.clearShadowLayer()
                        }
                        transform.withTransform(
                            canvas = canvas,
                            anchorX = pivotX,
                            anchorY = pivotY,
                            state = Transform3DState(y = dy, scaleX = scale, scaleY = scale, opacity = wordAlpha),
                            cameraRigState = cameraState
                        ) {
                            canvas.drawText(pw.word.text, wordX, baselineY, textPaint)
                        }
                    }

                    RevealMode.WORD_POP_FLASH -> {
                        val wordAlpha = (EasingCurve.EaseOut.sample((localFrac * 1.45f).coerceIn(0f, 1f)) * exitEnv).coerceIn(0f, 1f)
                        if (wordAlpha <= 0.001f) continue
                        val scale = MotionSpec.WORD_POP_SCALE_START +
                            (MotionSpec.WORD_POP_SCALE_END - MotionSpec.WORD_POP_SCALE_START) * eased
                        val flash = if (localFrac < 1f) (1f - eased) * 0.45f else 0f
                        val dy = risePx * (1f - eased)
                        val rotX = if (enable3DTilt) 12f * (1f - eased) else 0f
                        val zDepth = if (enable3DTilt) 64f * (1f - eased) else 0f
                        textPaint.color = MotionColorMath.withAlpha(
                            MotionColorMath.transformColor(baseColor, brightnessBoost = flash),
                            wordAlpha
                        )
                        if (subtleShadow) {
                            textPaint.setShadowLayer(18f, 0f, 6f, Color.argb((wordAlpha * 88f).toInt(), 0, 0, 0))
                        } else {
                            textPaint.clearShadowLayer()
                        }
                        transform.withTransform(
                            canvas = canvas,
                            anchorX = pivotX,
                            anchorY = pivotY,
                            state = Transform3DState(
                                y = dy,
                                z = zDepth,
                                rotationXDeg = rotX,
                                scaleX = scale,
                                scaleY = scale,
                                opacity = wordAlpha
                            ),
                            cameraRigState = cameraState
                        ) {
                            canvas.drawText(pw.word.text, wordX, baselineY, textPaint)
                        }
                    }
                }
            }
        }
        textPaint.clearShadowLayer()

        if (showUnderline && maxLineWidth > 0f) {
            val ulStart = startMs + underlineStartOffsetMs
            if (t >= ulStart.toDouble()) {
                val growFrac = ((t - ulStart) / underlineDurationMs.coerceAtLeast(1L).toDouble())
                    .toFloat().coerceIn(0f, 1f)
                val easedGrow = EasingCurve.CubicBezier.AlightMotionSnappy.sample(growFrac)
                val ulTop = anchorY + (lines.size * lineHeight) + 18f
                val targetWidth = minOf(maxOf(maxLineWidth * 0.52f, 160f), availableW)
                val ulLeft = if (centered) {
                    regionLeft + (availableW - targetWidth) * 0.5f
                } else {
                    regionLeft
                }
                val ulRight = ulLeft + (targetWidth * easedGrow)
                val r = underlineThicknessPx * 0.5f
                underlinePaint.color = MotionColorMath.withAlpha(accentColor, exitEnv)
                underlineGlowPaint.color = MotionColorMath.withAlpha(accentColor, exitEnv * 0.45f)
                transform.withTransform(
                    canvas = canvas,
                    anchorX = ulLeft,
                    anchorY = ulTop,
                    state = Transform3DState(opacity = exitEnv),
                    cameraRigState = cameraState
                ) {
                    canvas.drawRoundRect(ulLeft, ulTop, ulRight, ulTop + underlineThicknessPx, r, r, underlineGlowPaint)
                    canvas.drawRoundRect(ulLeft, ulTop, ulRight, ulTop + underlineThicknessPx, r, r, underlinePaint)
                }
            }
        }
    }

    private fun fitFontSize(tokens: List<TimedWord>, desiredSize: Float, maxWidth: Float): Float {
        var size = desiredSize
        textPaint.textSize = size
        while (size > 48f) {
            val widest = tokens.maxOfOrNull { textPaint.measureText(it.text) } ?: 0f
            if (widest <= maxWidth) break
            size -= 4f
            textPaint.textSize = size
        }
        return size
    }
}
