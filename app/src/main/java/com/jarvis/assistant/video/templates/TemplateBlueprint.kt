package com.jarvis.assistant.video.templates

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.jarvis.assistant.R
import com.jarvis.assistant.video.components.TimedWord
import com.jarvis.assistant.video.engine.VideoBackground
import com.jarvis.assistant.video.engine.VideoSpec
import com.jarvis.assistant.video.motion.MotionSpec

enum class VideoTemplateId(val key: String, val displayName: String) {
    MARCO_NEON_GLOW("marco_neon_glow", "Marco Neon Glow"),
    CLEAN_HEADLINE("clean_headline", "Clean Headline"),
    PILL_STACK("pill_stack", "Pill Stack"),
    EDITORIAL_PAPER("editorial_paper", "Editorial Paper"),
    SPLIT_EMOTIONAL("split_emotional", "Split Emotional"),
    STORY_MOOD("story_mood", "Story Mood");

    companion object {
        fun resolve(raw: String?): VideoTemplateId {
            val k = raw?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_').orEmpty()
            return when {
                k.contains("editorial") || k.contains("typoalok") || k.contains("paper") || k.contains("poster") || k.contains("wipe") -> EDITORIAL_PAPER
                k.contains("split") || k.contains("emotion") || k.contains("couple") || k.contains("dialogue") || k.contains("4k") -> SPLIT_EMOTIONAL
                k.contains("story") || k.contains("chat_reel") || k.contains("ainovaas") || k.contains("night_city") || k.contains("mood") -> STORY_MOOD
                k.contains("pill") || k.contains("stack") -> PILL_STACK
                k.contains("clean") || k.contains("headline") -> CLEAN_HEADLINE
                k.contains("marco") || k.contains("neon") -> MARCO_NEON_GLOW
                else -> entries.firstOrNull { it.key == k } ?: MARCO_NEON_GLOW
            }
        }
    }
}

/** Shared safe font loader pulling bundled SIL-OFL fonts with graceful Robolectric/system fallbacks. */
object VideoFontLoader {
    fun displayBold(context: Context?): Typeface = load(context, R.font.jarvis_display_bold, Typeface.SANS_SERIF, Typeface.BOLD)
    fun displaySemiBold(context: Context?): Typeface = load(context, R.font.jarvis_display_semibold, Typeface.SANS_SERIF, Typeface.BOLD)
    fun sansMedium(context: Context?): Typeface = load(context, R.font.jarvis_sans_medium, Typeface.SANS_SERIF, Typeface.NORMAL)
    fun roundBold(context: Context?): Typeface = load(context, R.font.jarvis_round_bold, Typeface.SANS_SERIF, Typeface.BOLD)
    fun serifMedium(context: Context?): Typeface = load(context, R.font.jarvis_serif_medium, Typeface.SERIF, Typeface.ITALIC)
    fun monoBold(context: Context?): Typeface = load(context, R.font.jarvis_mono_bold, Typeface.MONOSPACE, Typeface.BOLD)
    fun condensedBold(): Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)

    private fun load(context: Context?, fontRes: Int, fallbackFamily: Typeface, fallbackStyle: Int): Typeface {
        if (context != null) {
            val loaded = runCatching { ResourcesCompat.getFont(context, fontRes) }.getOrNull()
            if (loaded != null) return loaded
        }
        return Typeface.create(fallbackFamily, fallbackStyle)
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
) {
    /** Guarantees EVERY rendered video shows `"SUKANT"` watermark unless caller provides a custom label. */
    fun effectiveWatermark(): String = watermark?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_WATERMARK

    companion object {
        const val DEFAULT_WATERMARK: String = "SUKANT"
    }
}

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
            val end = maxOf(rawEnd, nextStart).coerceAtMost(totalDurationMs)
            ScriptPhrase(
                words = group,
                startMs = start,
                endMs = maxOf(end, start + MotionSpec.LINE_FADE_DURATION_MS + 80L),
                isFinalImpact = (idx == rawGroups.lastIndex)
            )
        }
    }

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
