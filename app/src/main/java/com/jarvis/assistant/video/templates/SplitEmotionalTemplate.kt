package com.jarvis.assistant.video.templates

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import com.jarvis.assistant.video.components.BackgroundShapesGlowComponent
import com.jarvis.assistant.video.components.CaptionLineComponent
import com.jarvis.assistant.video.components.KeywordPillBadgeComponent
import com.jarvis.assistant.video.components.LogoWatermarkComponent
import com.jarvis.assistant.video.components.ProgressBarComponent
import com.jarvis.assistant.video.components.SplitEditorialSceneComponent
import com.jarvis.assistant.video.engine.VideoBackground
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSceneRenderer
import com.jarvis.assistant.video.motion.Camera3DRig
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.Keyframe
import com.jarvis.assistant.video.motion.KeyframeTrack
import com.jarvis.assistant.video.motion.MotionSpec
import java.util.Locale

/**
 * Template 5: "SPLIT EMOTIONAL" — inspired by Reference 2 (`typography_4k`).
 *
 * - Default palette: `Ocean Deep` (`#0B1D2A` deep petrol, `#FFFFFF` text, `#4CC3E8` accent).
 * - Alternating left/right 50/50 split composition per phrase!
 * - Visual side uses Sukant's Skill Library / attached portrait image when available; otherwise
 *   displays a sleek arched editorial frame with oversized translucent phrase numeral (never cheap
 *   procedural anime puppets).
 * - Typography side uses 3-tier emotional hierarchy synced strictly to each word's exact voice clock.
 * - Includes all mandatory Quality Bar layers: glow + grain + dust motes, keyword pill + counter,
 *   growing accent underline, caption line, hairline progress bar, `"SUKANT"` watermark.
 */
class SplitEmotionalTemplate(
    private val input: VideoScriptInput,
    context: Context? = null
) : VideoSceneRenderer {

    private val displayBold = VideoFontLoader.displayBold(context)
    private val editorialItalic = VideoFontLoader.serifMedium(context)
    private val bodyMedium = VideoFontLoader.sansMedium(context)
    private val monoBold = VideoFontLoader.monoBold(context)
    private val palette = input.palette

    private val portraitPath: String? = (input.background as? VideoBackground.ImageFile)?.filePath

    private val bgShapes = BackgroundShapesGlowComponent(
        id = "split_bg",
        accentColor = palette.accentColor,
        secondaryTintColor = palette.textColor,
        startMs = 0L,
        endMs = input.durationMs,
        intensity = if (palette.isLightBackground) 0.12f else 0.18f,
        showSubtleGridRing = true,
        isLightBackground = palette.isLightBackground,
        grainOpacity = 0.048f
    )

    private val progressBar = ProgressBarComponent(
        id = "split_progress",
        accentColor = palette.accentColor,
        trackColor = palette.textColor,
        topY = 0f,
        heightPx = 6f,
        startMs = 0L,
        endMs = input.durationMs,
        fullWidthBleed = true
    )

    private val watermark = LogoWatermarkComponent(
        id = "split_watermark",
        label = input.effectiveWatermark().uppercase(Locale.getDefault()),
        startMs = 0L,
        endMs = input.durationMs,
        textColor = palette.textColor,
        centerYFraction = 0.935f,
        textSizePx = 22f,
        letterSpacingEm = 0.30f,
        maxAlpha = 0.50f,
        typeface = displayBold
    )

    private val bundles: List<Triple<KeywordPillBadgeComponent, SplitEditorialSceneComponent, CaptionLineComponent>>
    private val cameraRig: Camera3DRig

    init {
        val phrases = ScriptPhraseBuilder.buildPhrases(
            rawScript = input.rawScript,
            words = input.timedWords,
            totalDurationMs = input.durationMs,
            maxWordsPerPhrase = 5
        )
        val total = phrases.size
        bundles = phrases.mapIndexed { idx, phrase ->
            val pStart = phrase.startMs
            val pEnd = if (idx < total - 1) {
                phrases[idx + 1].startMs.coerceAtLeast(pStart + MotionSpec.LINE_FADE_DURATION_MS + 120L)
            } else input.durationMs

            val pill = KeywordPillBadgeComponent(
                id = "sp_pill_$idx",
                label = KeywordPillBadgeComponent.pickKeyword(phrase.words),
                counterText = String.format(Locale.US, "%02d / %02d", idx + 1, total),
                startMs = pStart + 80L,
                endMs = pEnd,
                accentColor = palette.accentColor,
                surfaceColor = palette.inactivePillFillColor,
                textColor = Color.WHITE,
                centerYFraction = 0.09f,
                isLightTheme = palette.isLightBackground,
                typeface = displayBold,
                counterTypeface = monoBold
            )
            val panel = SplitEditorialSceneComponent(
                id = "sp_panel_$idx",
                phraseIndex = idx,
                words = phrase.words,
                startMs = pStart,
                endMs = pEnd,
                textColor = palette.textColor,
                accentColor = palette.accentColor,
                backgroundColor = palette.backgroundColor,
                displayTypeface = displayBold,
                editorialItalicTypeface = editorialItalic,
                portraitPath = portraitPath
            )
            val cap = CaptionLineComponent(
                id = "sp_cap_$idx",
                words = phrase.words,
                phraseStartMs = pStart,
                phraseEndMs = pEnd,
                baseColor = palette.textColor,
                centerYFraction = 0.84f,
                baseTextSizePx = 38f,
                allCaps = false,
                style = CaptionLineComponent.Style.CENTERED_SUBTITLE,
                typeface = bodyMedium,
                activeWordHighlightColor = palette.accentColor
            )
            Triple(pill, panel, cap)
        }

        cameraRig = Camera3DRig(
            zoom = KeyframeTrack.floatTrack(
                1f,
                Keyframe(0L, 1.0f, EasingCurve.EaseInOut),
                Keyframe(input.durationMs, 1.028f)
            )
        )
    }

    override fun drawFrame(canvas: Canvas, frame: VideoFrameContext) {
        val camState = cameraRig.evaluate(frame.timeMs.toDouble())
        bgShapes.draw(canvas, frame, camState)
        for ((pill, panel, cap) in bundles) {
            pill.draw(canvas, frame, camState)
            panel.draw(canvas, frame, camState)
            cap.draw(canvas, frame, camState)
        }
        watermark.draw(canvas, frame, cameraState = null)
        progressBar.draw(canvas, frame, cameraState = null)
    }

    override fun release() {
        for ((_, panel, _) in bundles) {
            panel.release()
        }
    }
}
