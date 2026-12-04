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

/** The instruction that tells the model how long it was given, so it plans depth and finishing around that time. */
object TimeBudgetDirective {
    fun text(minutes: Int): String = "\n\nTIME BUDGET SET BY THE USER: $minutes minutes.\n" +
        "- Plan the whole job to be finished, checked and delivered within $minutes minutes. Do not stop much earlier by cutting scope, and do not run past it.\n" +
        "- With a short budget keep the design focused but complete; with a long budget add depth, polish, extra features and a real verification pass.\n" +
        "- Create every file completely (no placeholders), check the result, then deliver only the files you created in this job.\n"
}
