package com.jarvis.assistant.video.components

import android.graphics.Canvas
import android.graphics.Paint
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.engine.VideoSpec
import com.jarvis.assistant.video.motion.MotionSpec
import com.jarvis.assistant.video.motion.Transform3DState

/** One exact timed word from the script; [text] is preserved verbatim without rewriting. */
data class TimedWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val isAccent: Boolean = false,
    val isHero: Boolean = false
)

/** Common contract for modular, 3D-animated video components rendered onto 1080x1920 frames. */
interface VideoComponent {
    val id: String
    fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState? = null)
}

/** Pure-word-preserving text layout helpers guaranteeing nothing renders outside the 72px safe margins. */
object TextLayoutHelper {

    data class PositionedWord(
        val word: TimedWord,
        val wordIndex: Int,
        val lineIndex: Int,
        val xOffsetFromLineStart: Float,
        val widthPx: Float
    )

    data class WrappedLine(
        val words: List<PositionedWord>,
        val totalWidthPx: Float
    )

    /**
     * Wraps [words] into lines whose width never exceeds [maxWidthPx] (default `936px`),
     * preserving exact spelling and word order.
     */
    fun wrapWords(
        words: List<TimedWord>,
        measureWidth: (String) -> Float,
        spaceWidth: Float,
        maxWidthPx: Float = VideoSpec.SAFE_CONTENT_WIDTH.toFloat()
    ): List<WrappedLine> {
        if (words.isEmpty()) return emptyList()
        val lines = mutableListOf<WrappedLine>()
        var currentLineWords = mutableListOf<PositionedWord>()
        var cursorX = 0f

        words.forEachIndexed { wordIdx, w ->
            val wWidth = measureWidth(w.text).coerceAtLeast(0f)
            val needed = if (currentLineWords.isEmpty()) wWidth else cursorX + spaceWidth + wWidth
            if (currentLineWords.isNotEmpty() && needed > maxWidthPx) {
                lines.add(WrappedLine(currentLineWords, cursorX))
                currentLineWords = mutableListOf()
                cursorX = 0f
            }
            val startX = if (currentLineWords.isEmpty()) 0f else cursorX + spaceWidth
            currentLineWords.add(PositionedWord(w, wordIdx, lines.size, startX, wWidth))
            cursorX = startX + wWidth
        }
        if (currentLineWords.isNotEmpty()) {
            lines.add(WrappedLine(currentLineWords, cursorX))
        }
        return lines
    }

    /** Wraps raw text by splitting on whitespace while keeping exact characters intact. */
    fun wrapPlainText(
        text: String,
        paint: Paint,
        maxWidthPx: Float = VideoSpec.SAFE_CONTENT_WIDTH.toFloat()
    ): List<String> {
        val tokens = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        var current = StringBuilder()
        for (tok in tokens) {
            val candidate = if (current.isEmpty()) tok else "$current $tok"
            if (current.isNotEmpty() && paint.measureText(candidate) > maxWidthPx) {
                out.add(current.toString())
                current = StringBuilder(tok)
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(tok)
            }
        }
        if (current.isNotEmpty()) out.add(current.toString())
        return out
    }

    /** Computes smooth `[0f..1f]` envelope including `enterFadeMs` and `exitFadeMs` (zero hard cuts). */
    fun fadeEnvelope(
        timeMs: Double,
        startMs: Long,
        endMs: Long,
        enterFadeMs: Long = MotionSpec.LINE_FADE_DURATION_MS,
        exitFadeMs: Long = MotionSpec.EXIT_FADE_DURATION_MS
    ): Float {
        if (endMs <= startMs) return 0f
        if (timeMs < startMs.toDouble() || timeMs > endMs.toDouble()) return 0f
        val inFrac = if (enterFadeMs <= 0L) 1f else ((timeMs - startMs) / enterFadeMs.toDouble()).toFloat().coerceIn(0f, 1f)
        val outFrac = if (exitFadeMs <= 0L) 1f else ((endMs - timeMs) / exitFadeMs.toDouble()).toFloat().coerceIn(0f, 1f)
        return minOf(inFrac, outFrac)
    }
}
