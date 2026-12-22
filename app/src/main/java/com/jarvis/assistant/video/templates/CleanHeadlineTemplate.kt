package com.jarvis.assistant.video.templates

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.jarvis.assistant.R
import com.jarvis.assistant.video.components.BackgroundShapesGlowComponent
import com.jarvis.assistant.video.components.CaptionLineComponent
import com.jarvis.assistant.video.components.HeadlineWordRevealComponent
import com.jarvis.assistant.video.components.TimedWord
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSceneRenderer
import com.jarvis.assistant.video.motion.Camera3DRig
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.Keyframe
import com.jarvis.assistant.video.motion.KeyframeTrack
import com.jarvis.assistant.video.motion.MotionSpec

/**
 * Template 2: "CLEAN HEADLINE"
 *
 * - Solid deep palette background or user photo + dark overlay.
 * - Large left-aligned headline: words reveal one by one, ease-out, 90ms apart, rising 24px.
 * - Accent word in palette accent color.
 * - Thin underline under headline grows left-to-right over 400ms.
 * - Smaller centered bottom caption line.
 */
class CleanHeadlineTemplate(
    private val input: VideoScriptInput,
    context: Context? = null
) : VideoSceneRenderer {

    private val displayBold: Typeface = loadTypeface(context, R.font.jarvis_display_bold, Typeface.BOLD)
    private val bodyMedium: Typeface = loadTypeface(context, R.font.jarvis_sans_medium, Typeface.NORMAL)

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
        intensity = if (palette.isLightBackground) 0.12f else 0.16f,
        showSubtleGridRing = true
    )

    private val beats: List<BeatBundle>
    private val cameraRig: Camera3DRig

    private class BeatBundle(
        val headline: HeadlineWordRevealComponent,
        val captions: List<CaptionLineComponent>
    )

    init {
        val logicalLines = ScriptPhraseBuilder.buildLogicalLines(
            rawScript = input.rawScript,
            words = input.timedWords,
            totalDurationMs = input.durationMs,
            maxWordsPerLine = 7
        )

        // Group every 2 logical lines into one clean beat (Headline + Bottom Caption sync)
        val grouped = if (logicalLines.isEmpty()) emptyList() else logicalLines.chunked(2)
        val builtBeats = ArrayList<BeatBundle>(grouped.size)

        grouped.forEachIndexed { beatIdx, beatLines ->
            val beatStart = beatLines.first().startMs
            val beatEnd = if (beatIdx < grouped.lastIndex) {
                grouped[beatIdx + 1].first().startMs.coerceAtLeast(beatStart + 600L)
            } else {
                input.durationMs
            }

            // Pick headline words from beat 0 explicit headline (if supplied) or the first phrase of this beat
            val headlineSourceWords = if (beatIdx == 0 && !input.explicitHeadline.isNullOrBlank()) {
                val hTokens = input.explicitHeadline.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                hTokens.mapIndexed { i, tok -> TimedWord(tok, beatStart + i * 90L, beatStart + (i + 1) * 90L) }
            } else {
                beatLines.first().words.take(5)
            }
            val headlineWords = tagAccentWord(headlineSourceWords)

            val headlineComp = HeadlineWordRevealComponent(
                id = "clean_headline_$beatIdx",
                words = headlineWords,
                startMs = beatStart,
                endMs = beatEnd,
                textColor = primaryTextColor,
                accentColor = palette.accentColor,
                anchorY = 600f,
                textSizePx = 88f,
                staggerMs = MotionSpec.CLEAN_HEADLINE_WORD_STAGGER_MS,
                wordRevealDurationMs = 280L,
                risePx = MotionSpec.CLEAN_HEADLINE_RISE_PX,
                showUnderline = true,
                underlineStartOffsetMs = 120L,
                underlineDurationMs = MotionSpec.UNDERLINE_GROW_MS,
                underlineThicknessPx = 4f,
                centered = false,
                typeface = displayBold,
                enable3DTilt = true
            )

            // Bottom centered caption tracks all words spoken during this beat in 4-word chunks
            val beatWords = beatLines.flatMap { it.words }
            val capChunks = beatWords.chunked(5)
            val captions = capChunks.mapIndexed { cIdx, chunk ->
                val cStart = chunk.first().startMs
                val cEnd = if (cIdx < capChunks.lastIndex) {
                    capChunks[cIdx + 1].first().startMs
                } else {
                    beatEnd
                }
                CaptionLineComponent(
                    id = "clean_cap_${beatIdx}_$cIdx",
                    words = chunk,
                    phraseStartMs = cStart,
                    phraseEndMs = maxOf(cEnd, cStart + MotionSpec.LINE_FADE_DURATION_MS + 60L),
                    baseColor = bottomCaptionColor,
                    centerYFraction = 0.84f,
                    baseTextSizePx = 40f,
                    allCaps = false,
                    style = CaptionLineComponent.Style.CENTERED_SUBTITLE,
                    typeface = bodyMedium
                )
            }

            builtBeats += BeatBundle(headlineComp, captions)
        }

        beats = builtBeats
        cameraRig = Camera3DRig(
            zoom = KeyframeTrack.floatTrack(
                1f,
                Keyframe(0L, 1.0f, EasingCurve.EaseInOut),
                Keyframe(input.durationMs, 1.025f)
            )
        )
    }

    override fun drawFrame(canvas: Canvas, frame: VideoFrameContext) {
        val camState = cameraRig.evaluate(frame.timeMs.toDouble())
        bgShapes.draw(canvas, frame, camState)
        for (beat in beats) {
            beat.headline.draw(canvas, frame, camState)
            for (cap in beat.captions) {
                cap.draw(canvas, frame, camState)
            }
        }
    }

    companion object {
        private val STOPWORDS = setOf(
            "a", "an", "the", "is", "are", "was", "were", "be", "to", "of", "in", "on",
            "at", "for", "and", "or", "but", "it", "this", "that", "your", "you", "we", "i",
            "ka", "ki", "ke", "ko", "hai", "hain", "aur", "me", "mein", "se", "par"
        )

        /** Marks one key word per headline with `isAccent = true` without altering spelling. */
        internal fun tagAccentWord(words: List<TimedWord>): List<TimedWord> {
            if (words.isEmpty()) return emptyList()
            if (words.any { it.isAccent }) return words
            val bestIdx = words.indices
                .maxByOrNull { idx ->
                    val raw = words[idx].text.trim { !it.isLetterOrDigit() }.lowercase()
                    val stopPenalty = if (raw in STOPWORDS) -100 else 0
                    val positionBonus = if (idx == words.lastIndex) 2 else 0
                    raw.length + stopPenalty + positionBonus
                } ?: words.lastIndex
            return words.mapIndexed { i, w -> if (i == bestIdx) w.copy(isAccent = true) else w }
        }

        private fun loadTypeface(context: Context?, fontRes: Int, fallbackStyle: Int): Typeface {
            if (context != null) {
                val loaded = runCatching { ResourcesCompat.getFont(context, fontRes) }.getOrNull()
                if (loaded != null) return loaded
            }
            return Typeface.create(Typeface.SANS_SERIF, fallbackStyle)
        }
    }
}
