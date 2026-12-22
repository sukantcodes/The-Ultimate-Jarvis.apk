package com.jarvis.assistant.video.templates

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.jarvis.assistant.R
import com.jarvis.assistant.video.components.BackgroundShapesGlowComponent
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

/**
 * Template 3: "PILL STACK"
 *
 * - Each script line appears as a rounded pill stacking downward, using spring easing with slight overshoot.
 * - Active pill is filled with palette accent color; previous pills transition smoothly to dark fill with white text.
 * - Progress bar at top, 6px, palette accent color.
 * - Automatically pages into groups of up to 5 pills so long scripts (1min+) stay clean inside the 1080x1920 frame.
 */
class PillStackTemplate(
    private val input: VideoScriptInput,
    context: Context? = null
) : VideoSceneRenderer {

    private val boldFace: Typeface = loadTypeface(context, R.font.jarvis_round_bold)
    private val palette = input.palette

    private val bgShapes = BackgroundShapesGlowComponent(
        id = "pill_bg_shapes",
        accentColor = palette.accentColor,
        secondaryTintColor = palette.textColor,
        startMs = 0L,
        endMs = input.durationMs,
        intensity = if (palette.isLightBackground) 0.10f else 0.15f,
        showSubtleGridRing = false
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

    private val pillComponents: List<PillBadgeComponent>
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

        pages.forEachIndexed { pageIdx, pageLines ->
            val pageEnd = if (pageIdx < pages.lastIndex) {
                pages[pageIdx + 1].first().startMs.coerceAtLeast(pageLines.last().startMs + 420L)
            } else {
                input.durationMs
            }

            // Pre-measure heights to center the downward-growing stack gracefully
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
                    textSizePx = 42f,
                    typeface = boldFace
                )
            }
            val totalStackHeight = tempPills.sumOf { it.measureHeightPx().toDouble() }.toFloat() +
                ((tempPills.size - 1).coerceAtLeast(0) * PILL_GAP_PX)
            var cursorY = ((VideoSpec.HEIGHT - totalStackHeight) * 0.46f).coerceAtLeast(180f)

            var prevStart = -MotionSpec.STAGGER_MIN_MS
            pageLines.forEachIndexed { lineIdx, line ->
                // Enforce >= 80ms stagger between component entrances (even if spoken gaps are short)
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
                    textSizePx = 42f,
                    horizontalPaddingPx = 36f,
                    verticalPaddingPx = 22f,
                    cornerRadiusPx = 34f,
                    enterDurationMs = MotionSpec.COMPONENT_ENTER_DEFAULT_MS,
                    centered = true,
                    typeface = boldFace,
                    enable3DMotion = true
                )
                cursorY += h + PILL_GAP_PX
            }
        }

        pillComponents = builtPills
        cameraRig = Camera3DRig(
            zoom = KeyframeTrack.floatTrack(
                1f,
                Keyframe(0L, 0.99f, EasingCurve.EaseInOut),
                Keyframe(input.durationMs, 1.02f)
            )
        )
    }

    override fun drawFrame(canvas: Canvas, frame: VideoFrameContext) {
        val camState = cameraRig.evaluate(frame.timeMs.toDouble())
        bgShapes.draw(canvas, frame, camState)
        for (pill in pillComponents) {
            pill.draw(canvas, frame, camState)
        }
        // Progress bar sits flush at top edge (no 3D camera shift so it anchors cleanly at 6px)
        progressBar.draw(canvas, frame, cameraState = null)
    }

    companion object {
        private const val MAX_PILLS_PER_PAGE = 5
        private const val PILL_GAP_PX = 24f

        private fun loadTypeface(context: Context?, fontRes: Int): Typeface {
            if (context != null) {
                val loaded = runCatching { ResourcesCompat.getFont(context, fontRes) }.getOrNull()
                if (loaded != null) return loaded
            }
            return Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
    }
}
