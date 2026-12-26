package com.jarvis.assistant.provider

import com.jarvis.assistant.tools.ToolSpec
import java.util.Locale

/**
 * Resolves realistic context window sizes when a provider's `/models` metadata omits them
 * (common across free presets such as Groq, NVIDIA NIM, OpenRouter, and Token Harbor).
 *
 * Also provides conservative token estimators for tool schemas and binary attachments so
 * [PromptContextManager.buildContextSafely] accounts for every byte sent to the provider.
 */
object ModelContextWindows {

    const val DEFAULT_UNKNOWN_WINDOW = 16_384L

    fun resolve(modelId: String, reportedTokens: Long): Long {
        if (reportedTokens > 0L) return reportedTokens
        val id = modelId.lowercase(Locale.ROOT).substringAfterLast('/')
        return when {
            id.startsWith("gemini-3") ||
                id.startsWith("gemini-2.5") ||
                id.startsWith("gemini-2.0") ||
                id.startsWith("gemini-1.5") ||
                id.startsWith("gemini-helium") -> 1_048_576L
            id.contains("claude") -> 200_000L
            id.startsWith("gpt-4.1") || id.startsWith("gpt-5") -> 1_000_000L
            id.startsWith("gpt-4o") ||
                id.startsWith("o1") ||
                id.startsWith("o3") ||
                id.startsWith("o4") -> 128_000L
            id.contains("gpt-4-turbo") -> 128_000L
            id.contains("gpt-3.5") -> 16_384L
            id.contains("kimi") -> 128_000L
            id.contains("deepseek") || id.contains("glm-4") || id.contains("glm-5") -> 65_536L
            id.contains("qwen3") || id.contains("qwen2.5") || id.contains("qwen-2.5") -> 32_768L
            id.contains("llama-4") || id.contains("llama-3.3") || id.contains("llama-3.1") -> 32_768L
            id.contains("mixtral") || id.contains("mistral") -> 32_768L
            id.contains("gemma") -> 32_768L
            id.contains("mimo") || id.contains("rudder") -> 65_536L
            else -> DEFAULT_UNKNOWN_WINDOW
        }
    }

    /**
     * Conservative estimate of serialized tool schema tokens (chars / 3.8 plus structural JSON overhead).
     * Counts parameter names, descriptions, types, and enum values.
     */
    fun estimateToolSchemaTokens(specs: List<ToolSpec>): Int {
        if (specs.isEmpty()) return 0
        var chars = 0L
        for (spec in specs) {
            chars += spec.name.length + spec.description.length + 110L
            for (param in spec.params) {
                chars += param.name.length + param.description.length + param.type.length + 48L
                for (ev in param.enumValues) {
                    chars += ev.length + 4L
                }
            }
        }
        return ((chars / 3.8) + 16).toInt()
    }

    /** Conservative token estimate for multimodal attachments sent inline with a request. */
    fun estimateAttachmentTokens(attachments: List<ChatAttachment>): Int {
        if (attachments.isEmpty()) return 0
        var total = 0
        for (a in attachments) {
            total += when (a) {
                is ChatAttachment.Image -> 512
                is ChatAttachment.Pdf -> {
                    val approxBytes = (a.base64.length * 3L) / 4L
                    // Typical text-dense PDF pages consume ~250-600 tokens per 4KB of raw compressed binary.
                    ((approxBytes / 16L).coerceIn(512L, 32_000L)).toInt()
                }
            }
        }
        return total
    }

    /** Compaction threshold scaled to the active model window instead of a fixed 140k-char cap. */
    fun compactionThresholdChars(effectiveContextTokens: Long): Int {
        val scaled = (effectiveContextTokens * 4L * 65L) / 100L
        return scaled.coerceIn(24_000L, 140_000L).toInt()
    }
}
