package com.jarvis.assistant.agent

/**
 * The most common weak-model failure: "I'm creating it now..." and then nothing is sent. A strong agent acts, it does
 * not announce. When a first answer only promises work, the loop sends one firm reminder instead of ending the turn.
 */
object NarratedNotActed {
    const val NUDGE = "You described what you will do but called no tool, so nothing happened. " +
        "Call the right tool now and do the work. If this really needs no tool, answer it completely instead of promising."

    private val PROMISE = Regex(
        "(?i)(\\bi['’]?ll\\b|\\bi will\\b|\\bi am going to\\b|\\bi['’]?m going to\\b|\\blet me\\b|\\bi['’]?m (creating|building|starting|working|writing|making|generating|setting|fixing|adding)\\b" +
            "|\\bnow i\\b|\\bnext,? i\\b|\\bworking on it\\b|\\bon it\\b|\\bstarting\\b|\\bcreating\\b|\\bbuilding\\b" +
            "|bana raha|bana rha|kar raha|kar rha|karta hu|karta hoon|banata hu|shuru|शुरू|बना रहा|कर रहा|करता हूँ|बनाता हूँ)"
    )

    fun shouldNudge(text: String, toolCallsSoFar: Int, nudgesSoFar: Int): Boolean {
        if (nudgesSoFar >= 2) return false
        val t = text.trim()
        if (t.isEmpty() || t.length > 500 || t.contains('?')) return false
        if (!PROMISE.containsMatchIn(t)) return false
        val trailing = t.endsWith(":") || t.endsWith("…") || t.endsWith("...")
        return toolCallsSoFar == 0 || trailing
    }
}
