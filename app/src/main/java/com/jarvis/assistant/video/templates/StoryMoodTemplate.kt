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
import com.jarvis.assistant.video.components.StoryMoodBackdropComponent
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSceneRenderer
import com.jarvis.assistant.video.motion.Camera3DRig
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.Keyframe
import com.jarvis.assistant.video.motion.KeyframeTrack
import com.jarvis.assistant.video.motion.MotionSpec
import java.util.Locale

/**
 * Template 6: "STORY MOOD" — inspired by Reference 3 (`ainovaas`).
 *
 * - Default palette: `Velvet Room` (`#2C2830`, `#F5EFE6`, `#F3BF4C`).
 * - Atmospheric 9:16 storytelling scenes cross-dissolving smoothly across 3 chapters:
 *   Night City Lights -> Animated Minimal Chat UI -> Warm Sunrise Horizon.
 * - Strictly palette-disciplined (zero generic purple-blue AI gradients, zero fake cartoon rigs).
 * - Syncs headline (`100px`), growing accent underline, caption (`38px` with readability pill),
 *   keyword pill + counter, hairline progress bar, film grain, and `"SUKANT"` watermark to ONE voice clock.
 */
class StoryMoodTemplate(
    private val input: VideoScriptInput,
    context: Context? = null
) : VideoSceneRenderer {

    private val displayBold = VideoFontLoader.displayBold(context)
    private val bodyMedium = VideoFontLoader.sansMedium(context)
    private val monoBold = VideoFontLoader.monoBold(context)
    private val palette = input.palette

    private val bgGlow = BackgroundShapesGlowComponent(
        id = "story_glow",
        accentColor = palette.accentColor,
        secondaryTintColor = palette.textColor,
        startMs = 0L,
        endMs = input.durationMs,
        intensity = 0.14f,
        showSubtleGridRing = false,
        isLightBackground = palette.isLightBackground,
        grainOpacity = 0.048f,
        dustMoteCount = 16
    )

    private val storyBackdrop = StoryMoodBackdropComponent(
        id = "story_scenes",
        backgroundColor = palette.backgroundColor,
        accentColor = palette.accentColor,
        textColor = palette.textColor,
        durationMs = input.durationMs,
        monoTypeface = monoBold
    )

    private val progressBar = ProgressBarComponent(
        id = "story_progress",
        accentColor = palette.accentColor,
        trackColor = palette.textColor,
        topY = 0f,
        heightPx = 6f,
        startMs = 0L,
        endMs = input.durationMs,
        fullWidthBleed = true
    )

    private val watermark = LogoWatermarkComponent(
        id = "story_watermark",
        label = input.effectiveWatermark().uppercase(Locale.getDefault()),
        startMs = 0L,
        endMs = input.durationMs,
        textColor = palette.textColor,
        centerYFraction = 0.94f,
        textSizePx = 22f,
        letterSpacingEm = 0.30f,
        maxAlpha = 0.56f,
        typeface = displayBold
    )

    private val bundles: List<Triple<KeywordPillBadgeComponent, HeadlineWordRevealComponent, CaptionLineComponent>>
    private val cameraRig: Camera3DRig

    init {
        val phrases = ScriptPhraseBuilder.buildPhrases(
            rawScript = input.rawScript,
            words = input.timedWords,
            totalDurationMs = input.durationMs,
            maxWordsPerPhrase = 4
        )
        val total = phrases.size
        bundles = phrases.mapIndexed { idx, phrase ->
            val pStart = phrase.startMs
            val pEnd = if (idx < total - 1) {
                phrases[idx + 1].startMs.coerceAtLeast(pStart + MotionSpec.LINE_FADE_DURATION_MS + 100L)
            } else input.durationMs
            val hWords = CleanHeadlineTemplate.tagAccentWord(phrase.words)

            val pill = KeywordPillBadgeComponent(
                id = "st_pill_$idx",
                label = KeywordPillBadgeComponent.pickKeyword(hWords),
                counterText = String.format(Locale.US, "%02d / %02d", idx + 1, total),
                startMs = pStart + 80L,
                endMs = pEnd,
                accentColor = palette.accentColor,
                surfaceColor = palette.inactivePillFillColor,
                textColor = Color.WHITE,
                centerYFraction = 0.088f,
                isLightTheme = palette.isLightBackground,
                typeface = displayBold,
                counterTypeface = monoBold
            )

            val head = HeadlineWordRevealComponent(
                id = "st_head_$idx",
                words = hWords,
                startMs = pStart,
                endMs = pEnd,
                textColor = palette.textColor,
                accentColor = palette.accentColor,
                anchorY = 230f,
                textSizePx = 98f, // >= 2.5x of 38px caption
                wordRevealDurationMs = 240L,
                showUnderline = true,
                underlineStartOffsetMs = 100L,
                underlineDurationMs = MotionSpec.UNDERLINE_GROW_MS,
                underlineThicknessPx = 5f,
                centered = true,
                useWordTimestamps = true,
                revealMode = HeadlineWordRevealComponent.RevealMode.SOFT_GHOST_SETTLE,
                typeface = displayBold,
                enable3DTilt = false,
                subtleShadow = true
            )

            val cap = CaptionLineComponent(
                id = "st_cap_$idx",
                words = phrase.words,
                phraseStartMs = pStart,
                phraseEndMs = pEnd,
                baseColor = Color.WHITE,
                centerYFraction = 0.845f,
                baseTextSizePx = 38f,
                allCaps = false,
                style = CaptionLineComponent.Style.CENTERED_SUBTITLE,
                typeface = bodyMedium,
                activeWordHighlightColor = palette.accentColor,
                subtleBackdropPill = true
            )
            Triple(pill, head, cap)
        }

        cameraRig = Camera3DRig(
            zoom = KeyframeTrack.floatTrack(
                1f,
                Keyframe(0L, 1.0f, EasingCurve.EaseInOut),
                Keyframe(input.durationMs, 1.04f)
            )
        )
    }

    override fun drawFrame(canvas: Canvas, frame: VideoFrameContext) {
        val camState = cameraRig.evaluate(frame.timeMs.toDouble())
        bgGlow.draw(canvas, frame, camState)
        storyBackdrop.draw(canvas, frame, camState)
        for ((pill, head, cap) in bundles) {
            pill.draw(canvas, frame, camState)
            head.draw(canvas, frame, camState)
            cap.draw(canvas, frame, camState)
        }
        watermark.draw(canvas, frame, cameraState = null)
        progressBar.draw(canvas, frame, cameraState = null)
    }
}
