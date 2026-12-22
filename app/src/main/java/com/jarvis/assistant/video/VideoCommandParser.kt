package com.jarvis.assistant.video

import com.jarvis.assistant.video.engine.VideoSpec
import java.util.Locale

/**
 * Shared parser converting natural ChatBox / voice video requests into structured
 * [VideoRenderPipeline.Params] while preserving exact user script spelling verbatim.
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
        "video bana do"
    )

    fun isVideoCommand(rawText: String): Boolean {
        val lower = rawText.trim().lowercase(Locale.ROOT)
        if (VIDEO_TRIGGERS.any { lower.contains(it) }) return true
        return (lower.contains("video") || lower.contains("reel")) &&
            (lower.contains("make ") || lower.contains("create ") || lower.contains("banao") || lower.contains("bana do"))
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
            lower.contains("android tts")

        val template = when {
            lower.contains("pill stack") || lower.contains("pill_stack") -> "pill_stack"
            lower.contains("clean headline") || lower.contains("clean_headline") -> "clean_headline"
            lower.contains("marco") || lower.contains("neon glow") || lower.contains("marco_neon_glow") -> "marco_neon_glow"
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
     * Extracts the exact verbatim script portion from [rawText] without altering spelling or case.
     */
    fun extractScriptVerbatim(rawText: String): String? {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return null

        // 1. Explicit script marker after ':' (preserving multi-line body verbatim)
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx in 1 until trimmed.length - 1) {
            val afterColon = trimmed.substring(colonIdx + 1).trim()
            if (afterColon.isNotEmpty()) return afterColon
        }

        // 2. Quoted text "...": preserve exact interior
        val firstQuote = trimmed.indexOf('"')
        val lastQuote = trimmed.lastIndexOf('"')
        if (firstQuote >= 0 && lastQuote > firstQuote + 1) {
            val inside = trimmed.substring(firstQuote + 1, lastQuote).trim()
            if (inside.isNotEmpty()) return inside
        }

        // 3. Phrase markers: "saying X", "with text X", "script X"
        val lower = trimmed.lowercase(Locale.ROOT)
        for (marker in listOf("script is ", "script ", "saying ", "with text ", "likho ")) {
            val idx = lower.indexOf(marker)
            if (idx >= 0) {
                val tail = trimmed.substring(idx + marker.length).trim().trim('"')
                if (tail.isNotEmpty()) return tail
            }
        }

        // 4. Strip leading command trigger words verbatim
        var stripped = trimmed
        for (trigger in VIDEO_TRIGGERS) {
            val idx = stripped.lowercase(Locale.ROOT).indexOf(trigger)
            if (idx >= 0 && idx < 28) {
                stripped = (stripped.substring(0, idx) + stripped.substring(idx + trigger.length)).trim()
                break
            }
        }
        val controlSuffixes = listOf(
            "make it with device tts",
            "with device tts",
            "using device tts",
            "use device tts",
            "marco neon glow",
            "clean headline",
            "pill stack",
            "midnight gold",
            "ocean deep",
            "velvet room",
            "fresh paper",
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
                    stripped = (stripped.substring(0, idx) + stripped.substring(idx + ctrl.length)).trim()
                    changed = true
                    break
                }
            }
        }
        stripped = stripped.trim(' ', '-', ',', '.', ':', ';')
        return stripped.ifBlank { null }
    }
}
