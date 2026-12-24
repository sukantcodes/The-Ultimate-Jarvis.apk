package com.jarvis.assistant.video.templates

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import com.jarvis.assistant.video.components.BackgroundShapesGlowComponent
import com.jarvis.assistant.video.components.CaptionLineComponent
import com.jarvis.assistant.video.components.HeadlineWordRevealComponent
import com.jarvis.assistant.video.components.KeywordPillBadgeComponent
import com.jarvis.assistant.video.components.LogoWatermarkComponent
import com.jarvis.assistant.video.components.PillBadgeComponent
import com.jarvis.assistant.video.components.ProgressBarComponent
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSceneRenderer
import com.jarvis.assistant.video.engine.VideoSpec
import com.jarvis.assistant.video.motion.Camera3DRig
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.Keyframe
import com.jarvis.assistant.video.motion.KeyframeTrack
import com.jarvis.assistant.video.motion.MotionSpec
import java.util.Locale

/**
 * Template 3: "PILL STACK" (Upgraded to full Quality Bar).
 *
 * - Keeps the exact `6px` flush top progress bar in palette accent color (`#FF7E50` on Fresh Paper).
 * - Adds layered atmospheric backdrop (glow + subtle grain + drifting dust motes).
 * - Adds synced top keyword badge + counter, crisp phrase headline (`100px`) + growing underline,
 *   centered active-word caption (`36px` -> `2.78x >= 2.5x`), and `"SUKANT"` watermark.
 */
class PillStackTemplate(
    private val input: VideoScriptInput,
    context: Context? = null
) : VideoSceneRenderer {

    private val boldFace = VideoFontLoader.roundBold(context)
    private val displayBold = VideoFontLoader.displayBold(context)
    private val bodyMedium = VideoFontLoader.sansMedium(context)
    private val monoBold = VideoFontLoader.monoBold(context)
    private val palette = input.palette

    private val bgShapes = BackgroundShapesGlowComponent(
        id = "pill_bg_shapes",
        accentColor = palette.accentColor,
        secondaryTintColor = palette.textColor,
        startMs = 0L,
        endMs = input.durationMs,
        intensity = if (palette.isLightBackground) 0.12f else 0.16f,
        showSubtleGridRing = true,
        isLightBackground = palette.isLightBackground,
        grainOpacity = if (palette.isLightBackground) 0.032f else 0.048f
    )

    private val progressBar = ProgressBarComponent(
        id = "pill_top_progress",
        accentColor = palette.accentColor,
        trackColor = palette.textColor,
        topY = 0f,
        heightPx = 6f,
        startMs = 0L,
        endMs = input.durationMs,
        fullWidthBleed = true
    )

    private val watermark = LogoWatermarkComponent(
        id = "pill_watermark",
        label = input.effectiveWatermark().uppercase(Locale.getDefault()),
        startMs = 0L,
        endMs = input.durationMs,
        textColor = palette.textColor,
        centerYFraction = 0.94f,
        textSizePx = 22f,
        letterSpacingEm = 0.30f,
        maxAlpha = 0.50f,
        typeface = displayBold
    )

    private val pillComponents: List<PillBadgeComponent>
    private val phraseHeaders: List<Triple<KeywordPillBadgeComponent, HeadlineWordRevealComponent, CaptionLineComponent>>
    private val cameraRig: Camera3DRig

    init {
        val logicalLines = ScriptPhraseBuilder.buildLogicalLines(
            rawScript = input.rawScript,
            words = input.timedWords,
            totalDurationMs = input.durationMs,
            maxWordsPerLine = 6
        )

        val pages = logicalLines.chunked(MAX_PILLS_PER_PAGE)
        val builtPills = ArrayList<PillBadgeComponent>(logicalLines.size)
        val builtHeaders = ArrayList<Triple<KeywordPillBadgeComponent, HeadlineWordRevealComponent, CaptionLineComponent>>(logicalLines.size)
        val totalLines = logicalLines.size
        var globalIdx = 0

        pages.forEachIndexed { pageIdx, pageLines ->
            val pageEnd = if (pageIdx < pages.lastIndex) {
                pages[pageIdx + 1].first().startMs.coerceAtLeast(pageLines.last().startMs + 420L)
            } else {
                input.durationMs
            }

            val tempPills = pageLines.mapIndexed { idx, line ->
                PillBadgeComponent(
                    id = "measure_${pageIdx}_$idx",
                    text = line.text,
                    startMs = 0L,
                    activeUntilMs = 1L,
                    endMs = 2L,
                    topY = 0f,
                    activeFillColor = palette.accentColor,
                    activeTextColor = palette.onAccentTextColor,
                    inactiveFillColor = palette.inactivePillFillColor,
                    inactiveTextColor = Color.WHITE,
                    textSizePx = 40f,
                    typeface = boldFace
                )
            }
            val totalStackHeight = tempPills.sumOf { it.measureHeightPx().toDouble() }.toFloat() +
                ((tempPills.size - 1).coerceAtLeast(0) * PILL_GAP_PX)
            var cursorY = ((VideoSpec.HEIGHT - totalStackHeight) * 0.54f).coerceAtLeast(520f)

            var prevStart = -MotionSpec.STAGGER_MIN_MS
            pageLines.forEachIndexed { lineIdx, line ->
                val safeStart = maxOf(line.startMs, prevStart + MotionSpec.STAGGER_MIN_MS)
                prevStart = safeStart

                val nextLineStart = if (lineIdx < pageLines.lastIndex) {
                    maxOf(pageLines[lineIdx + 1].startMs, safeStart + MotionSpec.STAGGER_MIN_MS)
                } else {
                    pageEnd
                }
                val h = tempPills[lineIdx].measureHeightPx()

                builtPills += PillBadgeComponent(
                    id = "pill_${pageIdx}_$lineIdx",
                    text = line.text,
                    startMs = safeStart,
                    activeUntilMs = nextLineStart,
                    endMs = maxOf(pageEnd, safeStart + MotionSpec.COMPONENT_ENTER_DEFAULT_MS),
                    topY = cursorY,
                    activeFillColor = palette.accentColor,
                    activeTextColor = palette.onAccentTextColor,
                    inactiveFillColor = palette.inactivePillFillColor,
                    inactiveTextColor = Color.WHITE,
                    textSizePx = 40f,
                    horizontalPaddingPx = 34f,
                    verticalPaddingPx = 20f,
                    cornerRadiusPx = 32f,
                    enterDurationMs = MotionSpec.COMPONENT_ENTER_DEFAULT_MS,
                    centered = true,
                    typeface = boldFace,
                    enable3DMotion = true
                )

                val kw = KeywordPillBadgeComponent.pickKeyword(line.words)
                val badge = KeywordPillBadgeComponent(
                    id = "pill_kw_$globalIdx",
                    label = kw,
                    counterText = String.format(Locale.US, "%02d / %02d", globalIdx + 1, totalLines),
                    startMs = safeStart,
                    endMs = nextLineStart,
                    accentColor = palette.accentColor,
                    surfaceColor = palette.inactivePillFillColor,
                    textColor = Color.WHITE,
                    centerYFraction = 0.088f,
                    isLightTheme = palette.isLightBackground,
                    typeface = displayBold,
                    counterTypeface = monoBold
                )
                val headWords = CleanHeadlineTemplate.tagAccentWord(line.words.take(3))
                val head = HeadlineWordRevealComponent(
                    id = "pill_head_$globalIdx",
                    words = headWords,
                    startMs = safeStart,
                    endMs = nextLineStart,
                    textColor = palette.textColor,
                    accentColor = palette.accentColor,
                    anchorY = 260f,
                    textSizePx = 96f, // >= 2.5x of 36px caption
                    showUnderline = true,
                    underlineStartOffsetMs = 100L,
                    underlineDurationMs = MotionSpec.UNDERLINE_GROW_MS,
                    underlineThicknessPx = 5f,
                    centered = true,
                    useWordTimestamps = true,
                    revealMode = HeadlineWordRevealComponent.RevealMode.WORD_POP_FLASH,
                    typeface = displayBold,
                    enable3DTilt = false
                )
                val cap = CaptionLineComponent(
                    id = "pill_cap_$globalIdx",
                    words = line.words,
                    phraseStartMs = safeStart,
                    phraseEndMs = nextLineStart,
                    baseColor = palette.textColor,
                    centerYFraction = 0.855f,
                    baseTextSizePx = 36f,
                    allCaps = false,
                    style = CaptionLineComponent.Style.CENTERED_SUBTITLE,
                    typeface = bodyMedium,
                    activeWordHighlightColor = palette.accentColor
                )
                builtHeaders += Triple(badge, head, cap)
                globalIdx++
                cursorY += h + PILL_GAP_PX
            }
        }

        pillComponents = builtPills
        phraseHeaders = builtHeaders
        cameraRig = Camera3DRig(
            zoom = KeyframeTrack.floatTrack(
                1f,
                Keyframe(0L, 0.99f, EasingCurve.EaseInOut),
                Keyframe(input.durationMs, 1.025f)
            )
        )
    }

    override fun drawFrame(canvas: Canvas, frame: VideoFrameContext) {
        val camState = cameraRig.evaluate(frame.timeMs.toDouble())
        bgShapes.draw(canvas, frame, camState)
        for (pill in pillComponents) {
            pill.draw(canvas, frame, camState)
        }
        for ((badge, head, cap) in phraseHeaders) {
            badge.draw(canvas, frame, camState)
            head.draw(canvas, frame, camState)
            cap.draw(canvas, frame, camState)
        }
        watermark.draw(canvas, frame, cameraState = null)
        // Progress bar sits flush at top edge (drawn LAST so pixel (200, 3) stays exact palette accent)
        progressBar.draw(canvas, frame, cameraState = null)
    }

    companion object {
        private const val MAX_PILLS_PER_PAGE = 4
        private const val PILL_GAP_PX = 22f
    }
}
