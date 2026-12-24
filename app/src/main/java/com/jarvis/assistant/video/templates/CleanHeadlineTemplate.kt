package com.jarvis.assistant.video.templates

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import com.jarvis.assistant.video.components.BackgroundShapesGlowComponent
import com.jarvis.assistant.video.components.CaptionLineComponent
import com.jarvis.assistant.video.components.HeadlineWordRevealComponent
import com.jarvis.assistant.video.components.KeywordPillBadgeComponent
import com.jarvis.assistant.video.components.LogoWatermarkComponent
import com.jarvis.assistant.video.components.ProgressBarComponent
import com.jarvis.assistant.video.components.TimedWord
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSceneRenderer
import com.jarvis.assistant.video.motion.Camera3DRig
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.Keyframe
import com.jarvis.assistant.video.motion.KeyframeTrack
import com.jarvis.assistant.video.motion.MotionSpec
import java.util.Locale

/**
 * Template 2: "CLEAN HEADLINE" (BUG 2 Fixed + Full Quality Bar).
 *
 * - ONE timing source: every phrase updates headline, underline, caption, and keyword pill
 *   simultaneously on the exact voice `startMs` clock — headline NEVER freezes while captions move.
 * - Strict typography ratio: headline `108px` vs caption `38px` (`2.84x >= 2.5x`).
 * - Layered palette backdrop with soft radial glow, grain, drifting light arcs, dust motes.
 * - Mandatory components present: headline, caption, growing accent underline, progress bar,
 *   key-word pill + phrase counter, `"SUKANT"` watermark.
 */
class CleanHeadlineTemplate(
    private val input: VideoScriptInput,
    context: Context? = null
) : VideoSceneRenderer {

    private val displayBold = VideoFontLoader.displayBold(context)
    private val bodyMedium = VideoFontLoader.sansMedium(context)
    private val monoBold = VideoFontLoader.monoBold(context)

    private val palette = input.palette
    private val hasPhotoOverlay = input.background != null
    private val primaryTextColor = if (hasPhotoOverlay) Color.WHITE else palette.textColor
    private val bottomCaptionColor = if (hasPhotoOverlay || !palette.isLightBackground) Color.WHITE else palette.textColor

    private val bgShapes = BackgroundShapesGlowComponent(
        id = "clean_shapes",
        accentColor = palette.accentColor,
        secondaryTintColor = primaryTextColor,
        startMs = 0L,
        endMs = input.durationMs,
        intensity = if (palette.isLightBackground) 0.14f else 0.18f,
        showSubtleGridRing = true,
        isLightBackground = palette.isLightBackground,
        grainOpacity = if (palette.isLightBackground) 0.036f else 0.052f
    )

    private val progressBar = ProgressBarComponent(
        id = "clean_progress_bar",
        accentColor = palette.accentColor,
        trackColor = primaryTextColor,
        topY = 0f,
        heightPx = 6f,
        startMs = 0L,
        endMs = input.durationMs,
        fullWidthBleed = true
    )

    private val watermark = LogoWatermarkComponent(
        id = "clean_watermark",
        label = input.effectiveWatermark().uppercase(Locale.getDefault()),
        startMs = 0L,
        endMs = input.durationMs,
        textColor = primaryTextColor,
        centerYFraction = 0.935f,
        textSizePx = 22f,
        letterSpacingEm = 0.30f,
        maxAlpha = 0.50f,
        typeface = displayBold
    )

    private val beats: List<BeatBundle>
    private val cameraRig: Camera3DRig

    private class BeatBundle(
        val pill: KeywordPillBadgeComponent,
        val headline: HeadlineWordRevealComponent,
        val caption: CaptionLineComponent
    )

    init {
        val phrases = ScriptPhraseBuilder.buildPhrases(
            rawScript = input.rawScript,
            words = input.timedWords,
            totalDurationMs = input.durationMs,
            maxWordsPerPhrase = 4
        )
        val total = phrases.size
        val builtBeats = ArrayList<BeatBundle>(total)

        phrases.forEachIndexed { idx, phrase ->
            val pStart = phrase.startMs
            val pEnd = if (idx < total - 1) {
                phrases[idx + 1].startMs.coerceAtLeast(pStart + MotionSpec.LINE_FADE_DURATION_MS + 100L)
            } else {
                input.durationMs
            }
            val headlineWords = tagAccentWord(phrase.words)
            val keyword = KeywordPillBadgeComponent.pickKeyword(headlineWords)
            val counter = String.format(Locale.US, "%02d / %02d", idx + 1, total)

            // Every phrase's pill, headline, underline, and caption share exact [pStart, pEnd] and word clock
            val pillComp = KeywordPillBadgeComponent(
                id = "clean_pill_$idx",
                label = if (idx == 0 && !input.explicitHeadline.isNullOrBlank()) input.explicitHeadline.take(18) else keyword,
                counterText = counter,
                startMs = pStart + 40L,
                endMs = pEnd,
                accentColor = palette.accentColor,
                surfaceColor = palette.inactivePillFillColor,
                textColor = Color.WHITE,
                isLightTheme = palette.isLightBackground,
                typeface = displayBold,
                counterTypeface = monoBold
            )

            val headlineComp = HeadlineWordRevealComponent(
                id = "clean_headline_$idx",
                words = headlineWords,
                startMs = pStart,
                endMs = pEnd,
                textColor = primaryTextColor,
                accentColor = palette.accentColor,
                anchorY = 660f,
                textSizePx = 108f, // 2.84x caption (38px) — strictly >= 2.5x
                wordRevealDurationMs = MotionSpec.WORD_POP_DURATION_MS,
                risePx = MotionSpec.CLEAN_HEADLINE_RISE_PX,
                showUnderline = true,
                underlineStartOffsetMs = 100L,
                underlineDurationMs = MotionSpec.UNDERLINE_GROW_MS,
                underlineThicknessPx = 6f,
                centered = false,
                useWordTimestamps = true,
                revealMode = HeadlineWordRevealComponent.RevealMode.WORD_POP_FLASH,
                typeface = displayBold,
                enable3DTilt = true,
                subtleShadow = hasPhotoOverlay
            )

            val captionComp = CaptionLineComponent(
                id = "clean_cap_$idx",
                words = phrase.words,
                phraseStartMs = pStart,
                phraseEndMs = pEnd,
                baseColor = bottomCaptionColor,
                centerYFraction = 0.835f,
                baseTextSizePx = 38f,
                allCaps = false,
                style = CaptionLineComponent.Style.CENTERED_SUBTITLE,
                typeface = bodyMedium,
                activeWordHighlightColor = palette.accentColor,
                subtleBackdropPill = hasPhotoOverlay
            )

            builtBeats += BeatBundle(pillComp, headlineComp, captionComp)
        }

        beats = builtBeats
        cameraRig = Camera3DRig(
            zoom = KeyframeTrack.floatTrack(
                1f,
                Keyframe(0L, 1.0f, EasingCurve.EaseInOut),
                Keyframe(input.durationMs, 1.03f)
            )
        )
    }

    override fun drawFrame(canvas: Canvas, frame: VideoFrameContext) {
        val camState = cameraRig.evaluate(frame.timeMs.toDouble())
        bgShapes.draw(canvas, frame, camState)
        for (beat in beats) {
            beat.pill.draw(canvas, frame, camState)
            beat.headline.draw(canvas, frame, camState)
            beat.caption.draw(canvas, frame, camState)
        }
        watermark.draw(canvas, frame, cameraState = null)
        progressBar.draw(canvas, frame, cameraState = null)
    }

    companion object {
        private val STOPWORDS = setOf(
            "a", "an", "the", "is", "are", "was", "were", "be", "to", "of", "in", "on",
            "at", "for", "and", "or", "but", "it", "this", "that", "your", "you", "we", "i",
            "ka", "ki", "ke", "ko", "hai", "hain", "aur", "me", "mein", "se", "par"
        )

        internal fun tagAccentWord(words: List<TimedWord>): List<TimedWord> {
            if (words.isEmpty()) return emptyList()
            if (words.any { it.isAccent }) return words
            val bestIdx = words.indices
                .maxByOrNull { idx ->
                    val raw = words[idx].text.trim { !it.isLetterOrDigit() }.lowercase(Locale.ROOT)
                    val stopPenalty = if (raw in STOPWORDS) -100 else 0
                    val positionBonus = if (idx == words.lastIndex) 2 else 0
                    raw.length + stopPenalty + positionBonus
                } ?: words.lastIndex
            return words.mapIndexed { i, w -> if (i == bestIdx) w.copy(isAccent = true) else w }
        }
    }
}
