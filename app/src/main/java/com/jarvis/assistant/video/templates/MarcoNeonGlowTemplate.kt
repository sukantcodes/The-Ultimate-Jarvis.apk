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
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSceneRenderer
import com.jarvis.assistant.video.motion.Camera3DRig
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.Keyframe
import com.jarvis.assistant.video.motion.KeyframeTrack
import com.jarvis.assistant.video.motion.MotionSpec
import java.util.Locale

/**
 * Template 1: "MARCO NEON GLOW" (Sukant's signature style, upgraded to full Quality Bar).
 *
 * - ALL CAPS condensed bold accumulating words with 3-layer neon glow:
 *   Gold `#FFD21F` -> Cyan `#4CC3E8` -> Green `#6DEE50` -> Red `#FF1E2D` final impact line.
 * - Word pop `180ms` ease-out scale `0.85 -> 1.0` + brightness flash, earlier words dimmer.
 * - Complete layered background (deep glow + film grain + drifting dust motes — never flat black!).
 * - Mandatory components synchronized on ONE word-timing clock:
 *   compact top phrase headline + growing neon underline, key-word pill + counter,
 *   hairline top progress bar, and `"SUKANT"` bottom watermark.
 */
class MarcoNeonGlowTemplate(
    private val input: VideoScriptInput,
    context: Context? = null
) : VideoSceneRenderer {

    private val condensedBold = VideoFontLoader.condensedBold()
    private val displayBold = VideoFontLoader.displayBold(context)
    private val monoBold = VideoFontLoader.monoBold(context)

    private val phrases: List<ScriptPhrase> = ScriptPhraseBuilder.buildPhrases(
        rawScript = input.rawScript,
        words = input.timedWords,
        totalDurationMs = input.durationMs,
        maxWordsPerPhrase = 4
    )

    private val bundles: List<PhraseBundle>
    private val watermarkComponent: LogoWatermarkComponent
    private val progressBar: ProgressBarComponent
    private val cameraRig: Camera3DRig
    private val hasCustomBg = input.background != null

    private class PhraseBundle(
        val glow: BackgroundShapesGlowComponent?,
        val pill: KeywordPillBadgeComponent,
        val headline: HeadlineWordRevealComponent,
        val caption: CaptionLineComponent,
        val phraseColor: Int
    )

    init {
        val total = phrases.size
        val built = ArrayList<PhraseBundle>(total)

        phrases.forEachIndexed { idx, phrase ->
            val phraseColor = VideoPalettes.MarcoNeonColors.colorForPhrase(idx, total)
            val isHeroPhrase = phrase.words.any { it.isHero } ||
                (phrase.isFinalImpact && phrase.words.size <= 4)
            val preparedWords = if (isHeroPhrase) {
                phrase.words.map { it.copy(isHero = true) }
            } else {
                phrase.words
            }

            val safeEnd = if (idx < total - 1) {
                val nextStart = phrases[idx + 1].startMs
                minOf(phrase.endMs, nextStart).coerceAtLeast(phrase.startMs + MotionSpec.LINE_FADE_DURATION_MS + 40L)
            } else {
                input.durationMs
            }

            val glow = if (!hasCustomBg) {
                BackgroundShapesGlowComponent(
                    id = "marco_ambient_$idx",
                    accentColor = phraseColor,
                    secondaryTintColor = Color.WHITE,
                    startMs = phrase.startMs,
                    endMs = safeEnd,
                    intensity = 0.17f,
                    showSubtleGridRing = true,
                    isLightBackground = false,
                    grainOpacity = 0.055f
                )
            } else null

            val keyword = KeywordPillBadgeComponent.pickKeyword(phrase.words)
            val counter = String.format(Locale.US, "%02d / %02d", idx + 1, total)

            val pill = KeywordPillBadgeComponent(
                id = "marco_pill_$idx",
                label = keyword,
                counterText = counter,
                startMs = phrase.startMs + 80L,
                endMs = safeEnd,
                accentColor = phraseColor,
                surfaceColor = 0xFF1A1B24.toInt(),
                textColor = Color.WHITE,
                centerYFraction = 0.09f,
                isLightTheme = false,
                typeface = displayBold,
                counterTypeface = monoBold
            )

            // Crisp anchor headline + growing neon underline synced to the exact same phrase window
            val anchorWord = phrase.words.maxByOrNull { it.text.length } ?: phrase.words.first()
            val headline = HeadlineWordRevealComponent(
                id = "marco_head_$idx",
                words = listOf(anchorWord.copy(isAccent = true)),
                startMs = phrase.startMs,
                endMs = safeEnd,
                textColor = Color.WHITE,
                accentColor = phraseColor,
                anchorY = 390f,
                textSizePx = 112f,
                wordRevealDurationMs = MotionSpec.WORD_POP_DURATION_MS,
                showUnderline = true,
                underlineStartOffsetMs = 100L,
                underlineDurationMs = MotionSpec.UNDERLINE_GROW_MS,
                underlineThicknessPx = 6f,
                centered = true,
                allCaps = true,
                useWordTimestamps = true,
                revealMode = HeadlineWordRevealComponent.RevealMode.WORD_POP_FLASH,
                typeface = displayBold,
                enable3DTilt = true,
                subtleShadow = true
            )

            val caption = CaptionLineComponent(
                id = "marco_phrase_$idx",
                words = preparedWords,
                phraseStartMs = phrase.startMs,
                phraseEndMs = safeEnd,
                baseColor = phraseColor,
                centerYFraction = 0.65f,
                baseTextSizePx = 82f,
                heroMultiplier = 1.48f,
                allCaps = true,
                style = CaptionLineComponent.Style.ACCUMULATE_NEON_GLOW,
                typeface = condensedBold
            )

            built += PhraseBundle(glow, pill, headline, caption, phraseColor)
        }

        bundles = built
        watermarkComponent = LogoWatermarkComponent(
            id = "marco_watermark",
            label = input.effectiveWatermark().uppercase(Locale.getDefault()),
            startMs = 0L,
            endMs = input.durationMs,
            textColor = Color.WHITE,
            centerYFraction = 0.93f,
            textSizePx = 24f,
            letterSpacingEm = 0.30f,
            maxAlpha = 0.62f,
            typeface = condensedBold
        )
        progressBar = ProgressBarComponent(
            id = "marco_top_progress",
            accentColor = VideoPalettes.MarcoNeonColors.GOLD,
            trackColor = Color.WHITE,
            topY = 0f,
            heightPx = 6f,
            startMs = 0L,
            endMs = input.durationMs,
            fullWidthBleed = true
        )

        cameraRig = Camera3DRig(
            zoom = KeyframeTrack.floatTrack(
                1f,
                Keyframe(0L, 1.0f, EasingCurve.EaseInOut),
                Keyframe(input.durationMs, 1.038f)
            ),
            pitchDeg = KeyframeTrack.floatTrack(
                0f,
                Keyframe(0L, 0.8f, EasingCurve.EaseInOut),
                Keyframe(input.durationMs / 2L, -0.8f, EasingCurve.EaseInOut),
                Keyframe(input.durationMs, 0.4f)
            )
        )
    }

    override fun drawFrame(canvas: Canvas, frame: VideoFrameContext) {
        val camState = cameraRig.evaluate(frame.timeMs.toDouble())
        var activeAccent = VideoPalettes.MarcoNeonColors.GOLD
        for (b in bundles) {
            if (frame.timeMs in getRangeFor(b)) {
                activeAccent = b.phraseColor
            }
            b.glow?.draw(canvas, frame, camState)
            b.pill.draw(canvas, frame, camState)
            b.headline.draw(canvas, frame, camState)
            b.caption.draw(canvas, frame, camState)
        }
        watermarkComponent.draw(canvas, frame, cameraState = null)
        progressBar.accentColor = activeAccent
        progressBar.draw(canvas, frame, cameraState = null)
    }

    private val phraseRanges: List<LongRange> = phrases.mapIndexed { idx, p ->
        val end = if (idx < phrases.lastIndex) phrases[idx + 1].startMs else input.durationMs
        p.startMs..end
    }

    private fun getRangeFor(bundle: PhraseBundle): LongRange {
        val idx = bundles.indexOf(bundle)
        return phraseRanges.getOrElse(idx) { 0L..input.durationMs }
    }
}
