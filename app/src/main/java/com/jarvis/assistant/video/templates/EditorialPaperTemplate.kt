package com.jarvis.assistant.video.templates

import android.content.Context
import android.graphics.Canvas
import com.jarvis.assistant.video.components.BackgroundShapesGlowComponent
import com.jarvis.assistant.video.components.CaptionLineComponent
import com.jarvis.assistant.video.components.DualTypographyPosterComponent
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
 * Template 4: "EDITORIAL PAPER" — inspired by Reference 1 (`typoalok`).
 *
 * - Default palette: `Fresh Paper` (`#F3EADB` warm cream, `#1B274A` ink, `#FF7E50` accent).
 * - Signature asymmetric dual-font poster lockup: italic Newsreader lead-in + massive bold
 *   ALL-CAPS Space Grotesk anchor word + feathered left-to-right linear wipe on supporting lines.
 * - Tasteful ultra-minimal implementations of all mandatory Quality Bar layers:
 *   soft warm radial wash, whisper film grain, subtle drifting light arcs, growing accent underline,
 *   hairline progress bar, keyword pill + counter, and `"SUKANT"` watermark.
 */
class EditorialPaperTemplate(
    private val input: VideoScriptInput,
    context: Context? = null
) : VideoSceneRenderer {

    private val displayBold = VideoFontLoader.displayBold(context)
    private val editorialItalic = VideoFontLoader.serifMedium(context)
    private val bodyMedium = VideoFontLoader.sansMedium(context)
    private val monoBold = VideoFontLoader.monoBold(context)
    private val palette = input.palette

    private val bgShapes = BackgroundShapesGlowComponent(
        id = "editorial_bg",
        accentColor = palette.accentColor,
        secondaryTintColor = palette.textColor,
        startMs = 0L,
        endMs = input.durationMs,
        intensity = if (palette.isLightBackground) 0.10f else 0.15f,
        showSubtleGridRing = false,
        isLightBackground = palette.isLightBackground,
        grainOpacity = if (palette.isLightBackground) 0.042f else 0.050f,
        dustMoteCount = 12
    )

    private val progressBar = ProgressBarComponent(
        id = "editorial_progress",
        accentColor = palette.accentColor,
        trackColor = palette.textColor,
        topY = 0f,
        heightPx = 5f,
        startMs = 0L,
        endMs = input.durationMs,
        fullWidthBleed = true
    )

    private val watermark = LogoWatermarkComponent(
        id = "editorial_watermark",
        label = input.effectiveWatermark().uppercase(Locale.getDefault()),
        startMs = 0L,
        endMs = input.durationMs,
        textColor = palette.textColor,
        centerYFraction = 0.935f,
        textSizePx = 22f,
        letterSpacingEm = 0.30f,
        maxAlpha = 0.44f,
        typeface = displayBold
    )

    private val bundles: List<Triple<KeywordPillBadgeComponent, DualTypographyPosterComponent, CaptionLineComponent>>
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
                id = "ed_pill_$idx",
                label = KeywordPillBadgeComponent.pickKeyword(phrase.words),
                counterText = String.format(Locale.US, "%02d / %02d", idx + 1, total),
                startMs = pStart + 60L,
                endMs = pEnd,
                accentColor = palette.accentColor,
                surfaceColor = if (palette.isLightBackground) 0xFF1B274A.toInt() else palette.inactivePillFillColor,
                textColor = 0xFFFFFFFF.toInt(),
                centerYFraction = 0.09f,
                isLightTheme = palette.isLightBackground,
                typeface = displayBold,
                counterTypeface = monoBold
            )
            val poster = DualTypographyPosterComponent(
                id = "ed_poster_$idx",
                words = phrase.words,
                startMs = pStart,
                endMs = pEnd,
                inkColor = palette.textColor,
                accentColor = palette.accentColor,
                anchorY = 600f,
                displayTypeface = displayBold,
                editorialItalicTypeface = editorialItalic,
                alignRight = (idx % 3 == 2)
            )
            val cap = CaptionLineComponent(
                id = "ed_cap_$idx",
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
            Triple(pill, poster, cap)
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
        for ((pill, poster, cap) in bundles) {
            pill.draw(canvas, frame, camState)
            poster.draw(canvas, frame, camState)
            cap.draw(canvas, frame, camState)
        }
        watermark.draw(canvas, frame, cameraState = null)
        progressBar.draw(canvas, frame, cameraState = null)
    }
}
