package com.jarvis.assistant.video.templates

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import com.jarvis.assistant.video.components.BackgroundShapesGlowComponent
import com.jarvis.assistant.video.components.CaptionLineComponent
import com.jarvis.assistant.video.components.LogoWatermarkComponent
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSceneRenderer
import com.jarvis.assistant.video.motion.Camera3DRig
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.Keyframe
import com.jarvis.assistant.video.motion.KeyframeTrack
import com.jarvis.assistant.video.motion.MotionSpec

/**
 * Template 1: "MARCO NEON GLOW" (Sukant's signature style).
 *
 * - User photo/video darkened 35% (or deep Midnight Gold base if no media supplied).
 * - ALL CAPS condensed bold captions centered at 65% height (within 62-68% spec).
 * - Accumulating word pop (180ms ease-out 0.85 -> 1.0 + brightness flash, earlier words dimmer).
 * - Layered same-color neon glow cycling Gold #FFD21F -> Cyan #4CC3E8 -> Green #6DEE50, Red #FF1E2D on final impact line.
 * - Hero line 1.6x larger; optional centered letter-spaced white bottom watermark; zero boxes or heavy outlines.
 */
class MarcoNeonGlowTemplate(
    private val input: VideoScriptInput
) : VideoSceneRenderer {

    private val condensedBold: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val phrases: List<ScriptPhrase> = ScriptPhraseBuilder.buildPhrases(
        rawScript = input.rawScript,
        words = input.timedWords,
        totalDurationMs = input.durationMs,
        maxWordsPerPhrase = 4
    )

    private val captionComponents: List<CaptionLineComponent>
    private val glowTrackComponents: List<BackgroundShapesGlowComponent>
    private val watermarkComponent: LogoWatermarkComponent?
    private val cameraRig: Camera3DRig

    init {
        val total = phrases.size
        val caps = ArrayList<CaptionLineComponent>(total)
        val glows = ArrayList<BackgroundShapesGlowComponent>(total)
        val hasCustomBg = input.background != null

        phrases.forEachIndexed { idx, phrase ->
            val phraseColor = VideoPalettes.MarcoNeonColors.colorForPhrase(idx, total)
            val isHeroPhrase = phrase.words.any { it.isHero } ||
                (phrase.isFinalImpact && phrase.words.size <= 4)
            val preparedWords = if (isHeroPhrase) {
                phrase.words.map { it.copy(isHero = true) }
            } else {
                phrase.words
            }

            // Leave clean 250ms fade-out before the next phrase starts so phrases never collide
            val safeEnd = if (idx < total - 1) {
                val nextStart = phrases[idx + 1].startMs
                minOf(phrase.endMs, nextStart).coerceAtLeast(phrase.startMs + MotionSpec.LINE_FADE_DURATION_MS + 40L)
            } else {
                input.durationMs
            }

            caps += CaptionLineComponent(
                id = "marco_phrase_$idx",
                words = preparedWords,
                phraseStartMs = phrase.startMs,
                phraseEndMs = safeEnd,
                baseColor = phraseColor,
                centerYFraction = 0.65f,
                baseTextSizePx = 82f,
                heroMultiplier = 1.6f,
                allCaps = true,
                style = CaptionLineComponent.Style.ACCUMULATE_NEON_GLOW,
                typeface = condensedBold
            )

            if (!hasCustomBg) {
                glows += BackgroundShapesGlowComponent(
                    id = "marco_ambient_$idx",
                    accentColor = phraseColor,
                    secondaryTintColor = phraseColor,
                    startMs = phrase.startMs,
                    endMs = safeEnd,
                    intensity = 0.14f,
                    showSubtleGridRing = false
                )
            }
        }

        captionComponents = caps
        glowTrackComponents = glows
        watermarkComponent = input.watermark?.trim()?.takeIf { it.isNotEmpty() }?.let { mark ->
            LogoWatermarkComponent(
                id = "marco_watermark",
                label = mark.uppercase(java.util.Locale.getDefault()),
                startMs = 0L,
                endMs = input.durationMs,
                textColor = Color.WHITE,
                centerYFraction = 0.92f,
                textSizePx = 24f,
                letterSpacingEm = 0.28f,
                maxAlpha = 0.68f,
                typeface = condensedBold
            )
        }

        cameraRig = Camera3DRig(
            zoom = KeyframeTrack.floatTrack(
                1f,
                Keyframe(0L, 1.0f, EasingCurve.EaseInOut),
                Keyframe(input.durationMs, 1.035f)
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
        for (glow in glowTrackComponents) {
            glow.draw(canvas, frame, camState)
        }
        for (cap in captionComponents) {
            cap.draw(canvas, frame, camState)
        }
        watermarkComponent?.draw(canvas, frame, camState)
    }
}
