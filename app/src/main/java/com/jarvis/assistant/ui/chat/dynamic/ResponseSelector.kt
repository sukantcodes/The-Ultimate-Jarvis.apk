package com.jarvis.assistant.ui.chat.dynamic

import java.util.Locale

/** Deterministic, dependency-free intent/subject/complexity detection used for guidance + local fallback selection. */
enum class ResponseIntent { DEFINITION, EXPLAIN, COMPARE, HOWTO, CALCULATE, CODE, QUIZ, FLASHCARDS, CHART, MAP, DOCUMENT, MEDIA, WEATHER, TRANSLATE, CHECKLIST, GENERAL }

data class SelectedComponent(val type: String, val confidence: Float)

object ResponseSelector {
    private fun has(t: String, vararg keys: String) = keys.any { t.contains(it) }

    fun detectIntent(query: String): ResponseIntent {
        val t = " " + query.lowercase(Locale.ROOT) + " "
        return when {
            has(t, " quiz", "mcq", "test me", "question paper") -> ResponseIntent.QUIZ
            has(t, "flashcard", "flash card", "revise", "memorise", "memorize") -> ResponseIntent.FLASHCARDS
            has(t, "chart", "graph", "statistics", "pie chart", "bar chart") -> ResponseIntent.CHART
            has(t, "where is", "directions", "route", "distance to", "nearby", "map of") -> ResponseIntent.MAP
            has(t, "weather", "forecast", "rain today", "temperature in") -> ResponseIntent.WEATHER
            has(t, "translate", "meaning in hindi", "hindi mein") -> ResponseIntent.TRANSLATE
            has(t, "compare", " vs ", "versus", "difference between", "pros and cons") -> ResponseIntent.COMPARE
            has(t, "% of", "calculate", "how much is", "solve", "equation", "formula") -> ResponseIntent.CALCULATE
            has(t, "checklist", "to-do", "todo", "steps for", "plan my") -> ResponseIntent.CHECKLIST
            has(t, "what is ", "what are ", "define", "meaning of") -> ResponseIntent.DEFINITION
            has(t, "write a program", "write code", "function in", "code for", "program to", " program ", " function", "implement ", "script in") -> ResponseIntent.CODE
            has(t, "how to", "how do", "steps", "explain") -> ResponseIntent.HOWTO
            has(t, "summarize", "summarise", "summary of", "document", "pdf") -> ResponseIntent.DOCUMENT
            has(t, "explain", "why ", "describe") -> ResponseIntent.EXPLAIN
            else -> ResponseIntent.GENERAL
        }
    }

    fun complexity(query: String, answerLength: Int = 0): Int = when {
        query.length < 40 && answerLength < 400 -> 1
        query.length < 160 && answerLength < 1600 -> 2
        else -> 3
    }

    /** Ordered component plan for a query. Ask mode strips code-family types. */
    fun plan(query: String, modeKey: String = "ask", answerLength: Int = 0): List<SelectedComponent> {
        val intent = detectIntent(query); val cx = complexity(query, answerLength)
        val out = mutableListOf<SelectedComponent>()
        fun add(type: String, c: Float) { if (out.none { it.type == type }) out += SelectedComponent(type, c) }
        when (intent) {
            ResponseIntent.DEFINITION -> { add("definition_card", .95f); if (cx >= 2) add("formula_card", .6f); add("key_takeaway", .5f) }
            ResponseIntent.EXPLAIN, ResponseIntent.HOWTO -> { add("rich_text", .8f); if (cx >= 2) { add("step_by_step", .75f); add("callout", .55f) } }
            ResponseIntent.COMPARE -> { add("comparison_table", .9f); add("pros_cons", .65f) }
            ResponseIntent.CALCULATE -> { add("worked_example", .9f); add("formula_card", .7f) }
            ResponseIntent.CODE -> { add("code_block", .95f); add("terminal_output", .5f) }
            ResponseIntent.QUIZ -> add("quiz", .95f)
            ResponseIntent.FLASHCARDS -> add("flashcards", .95f)
            ResponseIntent.CHART -> { add("statistics_card", .8f); add("bar_chart", .7f) }
            ResponseIntent.MAP -> { add("map_card", .85f); add("route_directions", .6f) }
            ResponseIntent.WEATHER -> add("weather_card", .9f)
            ResponseIntent.TRANSLATE -> add("translation_view", .9f)
            ResponseIntent.CHECKLIST -> add("checklist", .9f)
            ResponseIntent.DOCUMENT -> { add("document_summary", .85f); add("key_takeaway", .6f) }
            ResponseIntent.MEDIA -> add("image_gallery", .7f)
            ResponseIntent.GENERAL -> { add(if (cx == 1) "direct_answer" else "rich_text", .8f); if (cx == 3) add("faq", .5f) }
        }
        if (modeKey == "ask") return out.filterNot { it.type in setOf("code_block","terminal_output","code_diff","architecture_diagram") }
        return out
    }

    /** Intents that really are visual cards (a quiz, flashcards, a chart, weather, a map). Everything else is plain chat. */
    private val CARD_INTENTS = setOf(
        ResponseIntent.QUIZ, ResponseIntent.FLASHCARDS, ResponseIntent.CHART,
        ResponseIntent.WEATHER, ResponseIntent.MAP
    )

    /**
     * System-prompt directive appended to every mode prompt. Replies are PLAIN chat text, written like a
     * sharp friend texting (short, organised, no padding). The jarvis-ui envelope is only for the few
     * answers that are truly visual cards. A greeting, an explanation, a list or code must never be a card:
     * wrapping them made replies noisy (a card inside the bubble, icons, copy chips, stretched lists).
     */
    fun promptDirective(modeKey: String): String = """
REPLY STYLE (this overrides any earlier formatting habit):
Reply the way a sharp, warm friend replies in a chat: plain text in the user's own language, straight to the point. Lead with the answer in the first line. Short paragraphs of 1-3 sentences, with one blank line between paragraphs and none inside a paragraph or between list items. Use a list only when the content really is a list of 3 or more items, one short line each; steps are a numbered list. Bold only the few words that matter. A table only when the user asks to compare. No filler ("Great question"), no repeating the question, no recap, no stack of headings, no closing offers like "let me know". Never describe your tool calls or internal work in the reply: the app already shows the steps. Never wrap a reply in JSON, HTML or a code fence unless it is real code.

VISUAL CARDS (only when the user explicitly asks for one):
Only if the user asks for a quiz, flashcards, a chart or graph, the weather, or a map/route, reply with exactly ONE fenced block and nothing else:
```jarvis-ui
{"schema_version":"1.0","response_id":"<unique>","language":"<en|hi|hinglish>","mode":"${modeKey.replaceFirstChar { it.uppercase() }}","status":"complete","blocks":[{"id":"b1","type":"<quiz|flashcards|bar_chart|line_chart|pie_donut_chart|statistics_card|weather_card|map_card|route_directions>","data":{...}}]}
```
Use only data fields that component needs, never invent values, valid complete JSON, https URLs only. For anything else (greetings, explanations, advice, lists, comparisons, steps, code, documents) answer in plain text as described above and never use the block.
""".trim()

    /**
     * Per-turn reinforcement. Only a request that really is a visual card gets it; every other turn
     * is left to the plain REPLY STYLE (empty string), so ordinary chat is never forced into cards.
     */
    fun turnDirective(query: String, modeKey: String): String {
        if (query.isBlank()) return ""
        if (detectIntent(query) !in CARD_INTENTS) return ""
        val planned = plan(query, modeKey).map { it.type }
        if (planned.isEmpty()) return ""
        return "\n\n[VISUAL CARD REQUESTED] The user asked for this visual, so reply with ONE ```jarvis-ui envelope (schema_version 1.0), no text outside the fence. Component(s): " +
            planned.joinToString(", ") + "."
    }
}
