package com.jarvis.assistant.provider

import java.util.Locale

/** Recognises "create / build / make something" requests (typed or spoken) so ChatBox can ask how much time Jarvis may take. */
object CreateIntent {
    private val verbs = listOf(
        "create", "make", "build", "generate", "design", "develop", "write me", "prepare", "produce",
        "banao", "bana do", "bana de", "banaiye", "tayyar karo", "बनाओ", "बना दो", "बनाइए", "तैयार करो",
        "crear", "créer", "erstelle", "crea", "genera"
    )
    private val things = listOf(
        "website", "web site", "webpage", "web page", "landing page", "portfolio", "game", "app", "application", "dashboard",
        "pdf", "ppt", "pptx", "powerpoint", "presentation", "slides", "slide deck", "excel", "xlsx", "spreadsheet", "sheet",
        "word file", "docx", "document", "report", "resume", "cv", "file", "script", "program", "tool", "calculator", "project",
        "वेबसाइट", "गेम", "ऐप", "प्रेजेंटेशन", "फाइल", "डॉक्यूमेंट", "sitio web", "juego", "site web", "jeu", "spiel"
    )
    private val questionStarts = listOf("how ", "what ", "why ", "which ", "explain ", "can you explain", "tell me how", "kya ", "kaise ")

    fun isCreateRequest(text: String): Boolean {
        val t = text.trim().lowercase(Locale.ROOT)
        if (t.length < 6 || t.length > 4000) return false
        if (questionStarts.any { t.startsWith(it) }) return false
        return verbs.any { t.contains(it) } && things.any { t.contains(it) }
    }
}

/** The instruction that tells the model how long it was given, so it plans depth and finishes 100% on time. */
object TimeBudgetDirective {
    fun text(minutes: Int): String {
        val cleanMin = minutes.coerceIn(1, 120)
        val planCutoff = (cleanMin * 0.15).coerceAtLeast(0.5)
        val buildCutoff = (cleanMin * 0.72).coerceAtLeast(cleanMin - 1.5)
        val verifyCutoff = (cleanMin * 0.90).coerceAtLeast(cleanMin - 0.5)
        return "\n\nSTRICT TIME BUDGET CONTRACT: $cleanMin MINUTES HARD COMPLETION TARGET.\n" +
            "- The user explicitly selected $cleanMin minutes. You MUST complete 100% of the build, verify every deliverable, and deliver the final output strictly INSIDE $cleanMin minutes.\n" +
            "- NEVER let the budget run out mid-work, NEVER leave half-written files or TODOs, and NEVER rely on restarting/pausing.\n" +
            "- Pace yourself precisely across 3 phases:\n" +
            "  1. [0 .. ${fmtMin(planCutoff)}] Decide architecture silently; start creating files/documents immediately.\n" +
            "  2. [${fmtMin(planCutoff)} .. ${fmtMin(buildCutoff)}] Write ALL complete core deliverables cleanly (calibrating scope so everything fits comfortably before ${fmtMin(buildCutoff)}).\n" +
            "  3. [${fmtMin(buildCutoff)} .. ${fmtMin(verifyCutoff)}] Run verification (review_document / project_check), start preview or deliver_file, and hand the finished result back cleanly before $cleanMin:00.\n" +
            "- Watch every `[STRICT TIMER]` status note appended to tool results and wrap up immediately when instructed.\n"
    }

    private fun fmtMin(v: Double): String {
        val totalSec = (v * 60).toInt().coerceAtLeast(15)
        val m = totalSec / 60
        val s = totalSec % 60
        return String.format(java.util.Locale.US, "%d:%02d", m, s)
    }
}
