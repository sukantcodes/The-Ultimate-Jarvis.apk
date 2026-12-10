package com.jarvis.assistant.study.coding

import java.util.Locale

/**
 * The single pure-Kotlin decision point that the Chatbox consults for every outgoing user message.
 *
 * It ties together the three Android-free classifiers already in this package:
 *  - [CodingIntentDetector] decides whether the message needs the interactive Live Coding board,
 *    is a general educational question, or ordinary chat, and which language (if any) was named;
 *  - [CodingModeDetector] decides the learning mode (guided / exam / free);
 *  - a small concept extractor names the concept being taught so the right lesson and challenge
 *    can be built deterministically by [CodeLessonPlanner] and [CodingChallengeGenerator].
 *
 * When (and only when) the intent is LIVE_CODING it also creates a restorable [LiveCodingSession]
 * and registers it in [LiveCodingSessionStore], so the Android layer merely has to open the Study
 * Board for the returned session id and render it. Keeping all of this logic here, with no Android
 * imports, means the full routing contract is unit-tested on a plain JVM and the Chatbox wiring is a
 * thin, low-risk call site.
 */
object LiveCodingRouter {

    /** Everything the Chatbox/Study Board needs to act on one routed message. */
    data class Decision(
        val activate: Boolean,
        val intent: CodingIntentDetector.Intent,
        val language: String,
        val concept: String,
        val mode: LiveCodingMode,
        val session: LiveCodingSession?
    )

    /** Default language when a coding request names a concept but no language (e.g. "explain recursion"). */
    const val DEFAULT_LANGUAGE = "Python"

    /**
     * Ordered most-specific-first so "binary search" wins over "arrays", etc.
     *
     * Every alternative is anchored on word boundaries. Without them short alternatives match inside
     * unrelated words: "oop" matched the middle of "loops", which sent "teach me for loops" to the
     * classes lesson. Anchoring keeps the ordering meaningful instead of accidental.
     */
    private val CONCEPTS: List<Pair<Regex, String>> = listOf(
        re("""\b(recursion|recursive)\b""") to "recursion",
        re("""\blinked lists?\b""") to "linked list",
        re("""\bbinary search\b""") to "binary search",
        re("""\b(bubble sort|merge sort|quick ?sort|sorting)\b""") to "sorting",
        re("""\bdata structures?\b""") to "data structures",
        re("""\blist comprehensions?\b""") to "list comprehension",
        re("""\b(dictionary|dictionaries|hash ?maps?|hash ?tables?)\b""") to "dictionaries",
        re("""\bpolymorphism\b""") to "polymorphism",
        re("""\binheritance\b""") to "inheritance",
        re("""\b(class|classes|object[- ]oriented|oop)\b""") to "classes",
        re("""\bcoroutines?\b""") to "coroutines",
        re("""\blambdas?\b""") to "lambdas",
        re("""\bpointers?\b""") to "pointers",
        re("""\b(string methods?|strings?)\b""") to "strings",
        re("""\barrays?\b""") to "arrays",
        re("""\bstacks?\b""") to "stacks",
        re("""\bqueues?\b""") to "queues",
        re("""\b(for loops?|while loops?|loops?|iterate|iteration)\b""") to "loops",
        re("""\b(functions?|methods?|def)\b""") to "functions",
        re("""\bvariables?\b""") to "variables",
        re("""\bsql quer(y|ies)\b|\bselect\b.+\bfrom\b""") to "sql queries",
        re("""\bandroid app\b|\bbuild an? app\b""") to "android basics"
    )

    /**
     * Route a raw Chatbox [request]. [idProvider] supplies the session id so tests stay deterministic.
     */
    fun route(request: String, lenient: Boolean = false, idProvider: () -> String = ::defaultId): Decision {
        val detection = CodingIntentDetector.detect(request, lenient)
        if (detection.intent != CodingIntentDetector.Intent.LIVE_CODING) {
            return Decision(
                activate = false,
                intent = detection.intent,
                language = detection.language.orEmpty(),
                concept = conceptOf(request),
                mode = CodingModeDetector.detect(request),
                session = null
            )
        }

        val language = detection.language ?: DEFAULT_LANGUAGE
        val concept = conceptOf(request)
        val mode = CodingModeDetector.detect(request)
        val session = LiveCodingSession(
            sessionId = idProvider(),
            originalRequest = request.trim(),
            language = language,
            concept = concept,
            mode = mode
        )
        LiveCodingSessionStore.save(session)
        return Decision(
            activate = true,
            intent = CodingIntentDetector.Intent.LIVE_CODING,
            language = language,
            concept = concept,
            mode = mode,
            session = session
        )
    }

    /** Rebuild the full teaching lesson for a decision/session (deterministic, no model needed offline). */
    fun lessonFor(language: String, concept: String): CodeLesson =
        CodeLessonPlanner.plan(language, concept)

    /** Rebuild the challenge that follows the lesson. */
    fun challengeFor(language: String, concept: String): CodingChallenge =
        CodingChallengeGenerator.generate(language, concept)

    /** Best-effort concept name from the request; "basics" when nothing specific is named. */
    fun conceptOf(request: String): String {
        val t = request.lowercase(Locale.ROOT)
        return CONCEPTS.firstOrNull { it.first.containsMatchIn(t) }?.second ?: "basics"
    }

    private fun defaultId(): String = "lc-" + System.currentTimeMillis()

    private fun re(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
}
