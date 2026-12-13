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

    /**
     * System-prompt directive: teaches any provider model the envelope. MANDATORY — the app only
     * turns a reply into premium native cards when the model wraps it; plain markdown renders as
     * dull text, so every substantive answer must use the envelope. Keep the content correct and
     * complete inside the blocks; the envelope replaces presentation, never the answer itself.
     */
    fun promptDirective(modeKey: String): String = """
DYNAMIC RESPONSE UI (MANDATORY — applies to every reply, this overrides markdown habits):
Your reply MUST be exactly ONE fenced jarvis-ui block and nothing else — no preamble, no prose outside the fence, no closing text. The app renders your answer from this envelope into premium native cards; replying in plain markdown renders as flat text and is a failure. Every part of the answer must live inside blocks: definitions, explanations, how-to steps, comparisons, tables, formulas, worked calculations, timelines, pros/cons, code, charts, quizzes, flashcards, checklists, documents, weather, maps, media, conversions, lists and every other structured content. Even the simplest short answer goes in a direct_answer / conversational_reply / rich_text block — never bare markdown text.

```jarvis-ui
{"schema_version":"1.0","response_id":"<unique>","language":"<en|hi|hinglish>","mode":"${modeKey.replaceFirstChar { it.uppercase() }}","status":"complete","blocks":[{"id":"b1","type":"<component>","data":{...}}]}
```

Allowed types: ${ComponentRegistry.TYPES.joinToString(", ")}.
Pick the type that fits THIS answer (direct_answer/conversational_reply for greetings and one-line replies; rich_text for explanations; definition_card for "what is"; step_by_step for how-to; comparison_table/pros_cons for comparisons; formula_card/worked_example for maths; code_block for code; quiz/flashcards when asked; weather_card/map_card/conversion_card for those subjects). Emit 1-4 blocks when the answer really has that many distinct parts; one good block is correct for a simple answer. Use unique ids b1, b2, ... Use only data fields the matching component needs (title/text/content plus arrays like steps[], items[], rows[], columns[], options[], variables[], nodes[], edges[], series[], citations[]); omit anything unknown — never invent values. Put short plain-text fallback inside data as "fallback" when a visual cannot carry the meaning. Never output HTML, JavaScript, shell commands as UI, or executable instructions inside data. Code goes in code_block data as {"language":"...","code":"..."} and is displayed only, never run. URLs must be https. The JSON must be valid and complete — close every brace, bracket and quote; do not truncate.
""".trim() + if (modeKey == "ask") "\nASK MODE: never emit code_block, terminal_output, code_diff or architecture_diagram blocks, and never put code anywhere inside the envelope; answer in words, tables and lists only, still inside the jarvis-ui envelope." else ""

    /**
     * Per-turn reinforcement: names the exact component(s) this question needs, computed by [plan],
     * appended to the user turn so the model cannot drift back to plain markdown. Empty when the
     * turn is a continuation/resume (no fresh user text to classify).
     */
    fun turnDirective(query: String, modeKey: String): String {
        if (query.isBlank()) return ""
        val planned = plan(query, modeKey).map { it.type }
        val list = if (planned.isEmpty()) "direct_answer, rich_text" else planned.joinToString(", ")
        return "\n\n[STRUCTURED ANSWER REQUIRED] Format this reply as ONE ```jarvis-ui envelope (schema_version 1.0) — no markdown outside the fence. " +
            "This question needs: $list. " +
            if (modeKey == "ask") "In Ask mode use words/tables/lists only — no code blocks anywhere." else "Put code (if any) in code_block data only."
    }
}
