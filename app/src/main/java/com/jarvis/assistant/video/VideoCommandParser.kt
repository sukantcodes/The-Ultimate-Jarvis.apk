package com.jarvis.assistant.video

import com.jarvis.assistant.video.engine.VideoSpec
import com.jarvis.assistant.video.voice.HinglishScriptHelper
import java.util.Locale

/**
 * Shared parser converting natural ChatBox / voice video requests into structured
 * [VideoRenderPipeline.Params] while preserving exact user script spelling verbatim.
 *
 * BUG 3 FIX:
 * - Long scripts (1000-4000 chars) go straight to `make_video` as raw data via [shouldHandleDirectly],
 *   bypassing chat LLM summarization/off-topic replies both online AND offline.
 * - Handles colons inside the script body safely (`Rule 1: Focus... make video` never drops `Rule 1`).
 */
object VideoCommandParser {

    private val VIDEO_TRIGGERS = listOf(
        "make a typography video",
        "create a typography video",
        "make typography video",
        "create typography video",
        "make a video",
        "create a video",
        "make video",
        "create video",
        "typography video banao",
        "video banao",
        "video bana do",
        "reel banao",
        "reel bana do",
        "marco style me banao",
        "marco style mein banao",
        "marco style",
        "clean headline style",
        "editorial style me banao",
        "editorial paper style",
        "split emotional style",
        "story mood style"
    )

    private val NON_RENDER_QUESTION_CUES = listOf(
        "how to make",
        "how do i make",
        "how can i make",
        "write a script",
        "write script",
        "script likh",
        "script batao",
        "script do",
        "ideas for a video",
        "idea for a video",
        "explain ",
        "what is ",
        "why is ",
        "tips for "
    )

    fun isVideoCommand(rawText: String): Boolean {
        val lower = rawText.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return false
        if (VIDEO_TRIGGERS.any { lower.contains(it) }) return true
        return (lower.contains("video") || lower.contains("reel")) &&
            (lower.contains("make ") || lower.contains("create ") || lower.contains("banao") || lower.contains("bana do") || lower.contains("render "))
    }

    /**
     * Returns true when a ChatBox message should bypass the chat LLM and invoke `make_video`
     * directly (both online AND offline), preventing long scripts from turning into off-topic chat.
     */
    fun shouldHandleDirectly(rawText: String, hasAudioAttachment: Boolean): Boolean {
        val trimmed = rawText.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        if (hasAudioAttachment && (trimmed.isEmpty() || isVideoCommand(trimmed))) return true
        if (!isVideoCommand(trimmed)) return false
        if (trimmed.length < 300 && NON_RENDER_QUESTION_CUES.any { lower.contains(it) }) return false
        return true
    }

    fun parse(
        rawText: String,
        attachmentPath: String? = null,
        attachmentMime: String? = null
    ): VideoRenderPipeline.Params {
        val trimmed = rawText.trim()
        val lower = trimmed.lowercase(Locale.ROOT)

        val explicitDeviceTts = lower.contains("device tts") ||
            lower.contains("with device voice") ||
            lower.contains("using device voice") ||
            lower.contains("android tts") ||
            lower.contains("phone tts")

        val template = when {
            lower.contains("editorial paper") || lower.contains("editorial_paper") ||
                lower.contains("editorial style") || lower.contains("typoalok") ||
                lower.contains("paper style") || lower.contains("poster style") || lower.contains("wipe style") -> "editorial_paper"
            lower.contains("split emotional") || lower.contains("split_emotional") ||
                lower.contains("split style") || lower.contains("emotional style") ||
                lower.contains("typography 4k") || lower.contains("couple style") || lower.contains("dialogue style") -> "split_emotional"
            lower.contains("story mood") || lower.contains("story_mood") ||
                lower.contains("story style") || lower.contains("chat reel") ||
                lower.contains("night city") || lower.contains("ainovaas") -> "story_mood"
            lower.contains("pill stack") || lower.contains("pill_stack") || lower.contains("pill style") -> "pill_stack"
            lower.contains("clean headline") || lower.contains("clean_headline") || lower.contains("clean style") -> "clean_headline"
            lower.contains("marco") || lower.contains("neon glow") || lower.contains("marco_neon_glow") || lower.contains("neon style") -> "marco_neon_glow"
            else -> null
        }

        val palette = when {
            lower.contains("ocean deep") || lower.contains("ocean_deep") -> "ocean_deep"
            lower.contains("velvet room") || lower.contains("velvet_room") -> "velvet_room"
            lower.contains("fresh paper") || lower.contains("fresh_paper") -> "fresh_paper"
            lower.contains("midnight gold") || lower.contains("midnight_gold") -> "midnight_gold"
            else -> null
        }

        val fps = if (lower.contains("60fps") || lower.contains("60 fps")) {
            VideoSpec.HIGH_FPS
        } else {
            VideoSpec.DEFAULT_FPS
        }

        val isAudio = VideoMediaSession.isAudioAttachment(attachmentPath, attachmentMime)
        val isBg = !isAudio && !attachmentPath.isNullOrBlank()

        val extractedScript = extractScriptVerbatim(trimmed)

        return VideoRenderPipeline.Params(
            script = extractedScript,
            template = template,
            palette = palette,
            fps = fps,
            voicePath = if (isAudio) attachmentPath else null,
            backgroundPath = if (isBg) attachmentPath else null,
            explicitDeviceTts = explicitDeviceTts
        )
    }

    /**
     * Extracts the exact verbatim script portion from [rawText] without altering spelling, case,
     * punctuation, or losing colons inside long multi-line scripts.
     */
    fun extractScriptVerbatim(rawText: String): String? {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return null

        // 1. Explicit ':' delimiter ONLY when the prefix before ':' is a short command header.
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx in 1..140 && colonIdx < trimmed.length - 1) {
            val header = trimmed.substring(0, colonIdx)
            val headerLower = header.lowercase(Locale.ROOT)
            val looksLikeHeader = isVideoCommand(header) ||
                headerLower.contains("script") ||
                headerLower.contains("style") ||
                headerLower.contains("device tts") ||
                headerLower.contains("fps")
            if (looksLikeHeader) {
                val afterColon = trimmed.substring(colonIdx + 1).trim()
                if (afterColon.isNotEmpty()) return afterColon
            }
        }

        // 2. Quoted text "...": preserve exact interior (only if it spans a meaningful script)
        val firstQuote = trimmed.indexOf('"')
        val lastQuote = trimmed.lastIndexOf('"')
        if (firstQuote >= 0 && lastQuote > firstQuote + 1) {
            val inside = trimmed.substring(firstQuote + 1, lastQuote).trim()
            if (inside.isNotEmpty()) return inside
        }

        // 3. Multi-line paste where first OR last line is the short command ("make video", "marco style me banao")
        val lines = trimmed.lines()
        if (lines.size >= 2) {
            val firstLine = lines.first().trim()
            val lastLine = lines.last().trim()
            if (firstLine.length <= 120 && isVideoCommand(firstLine)) {
                val body = lines.drop(1).joinToString("\n").trim()
                if (body.isNotEmpty()) return body
            }
            if (lastLine.length <= 120 && isVideoCommand(lastLine)) {
                val body = lines.dropLast(1).joinToString("\n").trim()
                if (body.isNotEmpty()) return body
            }
        }

        // 4. Phrase markers: "saying X", "with text X", "script X"
        val lower = trimmed.lowercase(Locale.ROOT)
        for (marker in listOf("script is ", "script ", "saying ", "with text ", "likho ")) {
            val idx = lower.indexOf(marker)
            if (idx in 0..160) {
                val tail = trimmed.substring(idx + marker.length).trim().trim('"')
                if (tail.isNotEmpty()) return tail
            }
        }

        // 5. Strip command triggers & control phrases verbatim
        var stripped = trimmed
        for (trigger in VIDEO_TRIGGERS) {
            val idx = stripped.lowercase(Locale.ROOT).indexOf(trigger)
            if (idx >= 0 && (idx < 36 || idx > stripped.length - trigger.length - 48)) {
                stripped = (stripped.substring(0, idx) + " " + stripped.substring(idx + trigger.length)).trim()
                break
            }
        }
        val controlSuffixes = listOf(
            "make it with device tts",
            "with device tts",
            "using device tts",
            "use device tts",
            "marco neon glow",
            "editorial paper",
            "split emotional",
            "story mood",
            "clean headline",
            "pill stack",
            "midnight gold",
            "ocean deep",
            "velvet room",
            "fresh paper",
            "me banao",
            "mein banao",
            "60 fps",
            "60fps",
            "30 fps",
            "30fps"
        )
        var changed = true
        while (changed) {
            changed = false
            val low = stripped.lowercase(Locale.ROOT)
            for (ctrl in controlSuffixes) {
                val idx = low.indexOf(ctrl)
                if (idx >= 0) {
                    stripped = (stripped.substring(0, idx) + " " + stripped.substring(idx + ctrl.length)).trim()
                    changed = true
                    break
                }
            }
        }
        stripped = stripped.trim(' ', '-', ',', '.', ':', ';')
        if (stripped.length > HinglishScriptHelper.MAX_SCRIPT_CHARS) {
            return stripped // Handed verbatim to pipeline, which replies cleanly with one-line size notice.
        }
        return stripped.ifBlank { null }
    }
}
