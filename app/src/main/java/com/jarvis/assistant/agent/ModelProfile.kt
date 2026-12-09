package com.jarvis.assistant.agent

enum class ModelStrength { STRONG, MEDIUM, WEAK }

/**
 * Jarvis must work with almost any model, so it adjusts how it asks. A strong model gets the plain manual; a small or
 * unknown one also gets rules that remove the usual ways small models fail: big jumps, half-written files, no checking.
 * The guess comes from the model name only, so it costs nothing and never blocks a request.
 */
object ModelProfile {
    private val SMALL_SIZE = Regex("(?<![0-9.])(?:[0-9]|1[0-4])(?:\\.[0-9])?b(?![a-z0-9])")
    private val WEAK_WORDS = listOf("nano", "tiny", "lite", "gemma", "phi-", "phi3", "phi4", "smol", "-1b", "-3b", "distill-qwen-1", "instant")
    private val STRONG_WORDS = listOf(
        "claude", "gpt-5", "gpt-4.1", "gpt-4o", "o1", "o3", "o4", "gemini-2.5-pro", "gemini-3", "gemini-pro", "gemini-1.5-pro",
        "deepseek-r1", "deepseek-v3", "deepseek-chat", "deepseek-reasoner", "kimi-k2", "qwen3-coder", "qwen3-max", "qwen-max", "qwen3-235b",
        "glm-4.5", "glm-4.6", "glm-5", "grok-4", "grok-3", "405b", "235b", "mistral-large", "command-r-plus", "minimax-m"
    )

    fun classify(modelId: String): ModelStrength {
        val id = modelId.trim().lowercase()
        if (id.isEmpty()) return ModelStrength.MEDIUM
        val strongByName = STRONG_WORDS.any { id.contains(it) } && !id.contains("mini")
        if (!strongByName && (SMALL_SIZE.containsMatchIn(id) || WEAK_WORDS.any { id.contains(it) })) return ModelStrength.WEAK
        if (strongByName) return ModelStrength.STRONG
        return ModelStrength.MEDIUM
    }

    fun directive(s: ModelStrength): String = when (s) {
        ModelStrength.STRONG -> ""
        ModelStrength.MEDIUM -> "\n\n[CARE] After every change, check it (read it back, run the build or the preview) before saying it is done."
        ModelStrength.WEAK -> "\n\n[WORKING STEP BY STEP — EXTRA CARE]\n" +
            "- Work in small steps. Make one change, look at the tool result, then make the next. Do not jump ahead.\n" +
            "- Plan with todo_write first and update it after each step.\n" +
            "- Read a file before you edit it. Never edit from memory.\n" +
            "- Write COMPLETE files. Never write \"...\", \"rest unchanged\" or placeholders inside code.\n" +
            "- After each file or command, read the result. If it failed, fix that before anything else.\n" +
            "- Use only the tool names and argument names in the tool list. If unsure what a tool needs, re-read its description instead of guessing.\n" +
            "- If you say you will do something, do it now with a tool call."
    }
}
