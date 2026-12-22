package com.jarvis.assistant.video.templates

import com.jarvis.assistant.video.components.TimedWord
import com.jarvis.assistant.video.engine.VideoBackground
import com.jarvis.assistant.video.engine.VideoSpec
import com.jarvis.assistant.video.motion.MotionSpec

enum class VideoTemplateId(val key: String, val displayName: String) {
    MARCO_NEON_GLOW("marco_neon_glow", "Marco Neon Glow"),
    CLEAN_HEADLINE("clean_headline", "Clean Headline"),
    PILL_STACK("pill_stack", "Pill Stack");

    companion object {
        fun resolve(raw: String?): VideoTemplateId {
            val k = raw?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_').orEmpty()
            return when {
                k.contains("marco") || k.contains("neon") -> MARCO_NEON_GLOW
                k.contains("pill") || k.contains("stack") -> PILL_STACK
                k.contains("clean") || k.contains("headline") -> CLEAN_HEADLINE
                else -> entries.firstOrNull { it.key == k } ?: MARCO_NEON_GLOW
            }
        }
    }
}

/** Input payload passed to templates. Spelling of [timedWords] is preserved verbatim. */
data class VideoScriptInput(
    val rawScript: String,
    val timedWords: List<TimedWord>,
    val durationMs: Long,
    val fps: Int = VideoSpec.DEFAULT_FPS,
    val templateId: VideoTemplateId = VideoTemplateId.MARCO_NEON_GLOW,
    val palette: VideoPalette = VideoPalettes.MIDNIGHT_GOLD,
    val explicitHeadline: String? = null,
    val watermark: String? = null,
    val background: VideoBackground? = null
)

/** One rhythmic phrase or line grouped cleanly from exact [TimedWord]s. */
data class ScriptPhrase(
    val words: List<TimedWord>,
    val startMs: Long,
    val endMs: Long,
    val isFinalImpact: Boolean = false
) {
    val text: String get() = words.joinToString(" ") { it.text }
}

/**
 * Splits exact timed words into visual phrases / lines without EVER changing, adding,
 * removing, or correcting a single character of any word.
 */
object ScriptPhraseBuilder {

    private val SENTENCE_END_CHARS = setOf('.', '!', '?', '।', '۔', '。')

    /**
     * Groups [words] into punchy phrases of up to [maxWordsPerPhrase] (default 3–4 words)
     * while breaking early at sentence endings or explicit line boundaries in [rawScript].
     */
    fun buildPhrases(
        rawScript: String,
        words: List<TimedWord>,
        totalDurationMs: Long,
        maxWordsPerPhrase: Int = 4
    ): List<ScriptPhrase> {
        if (words.isEmpty()) return emptyList()
        val lineBreakAfterIndex = computeLineBreakIndices(rawScript, words)
        val rawGroups = mutableListOf<List<TimedWord>>()
        var current = mutableListOf<TimedWord>()

        words.forEachIndexed { idx, w ->
            current.add(w)
            val endsSentence = w.text.lastOrNull()?.let { it in SENTENCE_END_CHARS } == true
            val endsLine = idx in lineBreakAfterIndex
            val hitsLimit = current.size >= maxWordsPerPhrase
            if (endsSentence || endsLine || hitsLimit || idx == words.lastIndex) {
                rawGroups.add(current.toList())
                current = mutableListOf()
            }
        }

        return rawGroups.mapIndexed { idx, group ->
            val start = group.first().startMs.coerceAtLeast(0L)
            val nextStart = if (idx < rawGroups.lastIndex) rawGroups[idx + 1].first().startMs else totalDurationMs
            val rawEnd = maxOf(group.last().endMs, start + 350L)
            // Extend phrase gently up to next phrase (with small overlap allowance for smooth cross-fade, never hard cut)
            val end = maxOf(rawEnd, nextStart).coerceAtMost(totalDurationMs)
            ScriptPhrase(
                words = group,
                startMs = start,
                endMs = maxOf(end, start + MotionSpec.LINE_FADE_DURATION_MS + 80L),
                isFinalImpact = (idx == rawGroups.lastIndex)
            )
        }
    }

    /**
     * Builds logical lines for Pill Stack & Clean Headline beats, breaking primarily on `\n`
     * or sentence terminators and falling back to 5–7 word chunks on long unpunctuated lines.
     */
    fun buildLogicalLines(
        rawScript: String,
        words: List<TimedWord>,
        totalDurationMs: Long,
        maxWordsPerLine: Int = 6
    ): List<ScriptPhrase> {
        if (words.isEmpty()) return emptyList()
        val lineBreakAfterIndex = computeLineBreakIndices(rawScript, words)
        val rawGroups = mutableListOf<List<TimedWord>>()
        var current = mutableListOf<TimedWord>()

        words.forEachIndexed { idx, w ->
            current.add(w)
            val endsSentence = w.text.lastOrNull()?.let { it in SENTENCE_END_CHARS } == true
            val endsLine = idx in lineBreakAfterIndex
            val hitsLimit = current.size >= maxWordsPerLine
            if (endsSentence || endsLine || hitsLimit || idx == words.lastIndex) {
                rawGroups.add(current.toList())
                current = mutableListOf()
            }
        }

        return rawGroups.mapIndexed { idx, group ->
            val start = group.first().startMs.coerceAtLeast(0L)
            val nextStart = if (idx < rawGroups.lastIndex) rawGroups[idx + 1].first().startMs else totalDurationMs
            val end = maxOf(group.last().endMs, nextStart).coerceAtMost(totalDurationMs)
            ScriptPhrase(
                words = group,
                startMs = start,
                endMs = maxOf(end, start + MotionSpec.COMPONENT_ENTER_MIN_MS),
                isFinalImpact = (idx == rawGroups.lastIndex)
            )
        }
    }

    private fun computeLineBreakIndices(rawScript: String, words: List<TimedWord>): Set<Int> {
        val out = HashSet<Int>()
        val lines = rawScript.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size <= 1) return out
        var cursor = 0
        for (line in lines) {
            val tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue
            cursor += tokens.size
            val idx = cursor - 1
            if (idx in words.indices) out.add(idx)
        }
        return out
    }
}

/** Validates template inputs and compiled scenes against quality and spelling preservation rules. */
object TemplateQualityGate {
    data class ValidationResult(val ok: Boolean, val issues: List<String>)

    fun validate(input: VideoScriptInput): ValidationResult {
        val issues = mutableListOf<String>()
        if (input.rawScript.isBlank() || input.timedWords.isEmpty()) {
            issues += "Script and timed words must not be empty."
        }
        if (input.durationMs <= 0L) {
            issues += "Duration must be positive."
        }
        if (input.palette !in VideoPalettes.ALL) {
            issues += "Palette must be one of the 4 official palettes."
        }
        val expectedTokens = input.rawScript.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val actualTokens = input.timedWords.map { it.text }
        if (expectedTokens.isNotEmpty() && actualTokens != expectedTokens) {
            issues += "Caption words must match the script spelling and order verbatim."
        }
        return ValidationResult(issues.isEmpty(), issues)
    }
}
