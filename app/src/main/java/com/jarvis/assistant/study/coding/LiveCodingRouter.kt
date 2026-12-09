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

    // Ordered most-specific-first so "binary search tree" wins over "tree", etc.
    private val CONCEPTS: List<Pair<Regex, String>> = listOf(
        re("recursion|recursive") to "recursion",
        re("linked list") to "linked list",
        re("binary search") to "binary search",
        re("bubble sort|merge sort|quick ?sort|sorting") to "sorting",
        re("data structures?") to "data structures",
        re("list comprehension") to "list comprehension",
        re("dictionary|hash ?map|hash ?table") to "dictionaries",
        re("polymorphism") to "polymorphism",
        re("inheritance") to "inheritance",
        re("class(es)?|object[- ]oriented|oop") to "classes",
        re("coroutines?") to "coroutines",
        re("lambda") to "lambdas",
        re("pointers?") to "pointers",
        re("string methods?|strings?") to "strings",
        re("arrays?") to "arrays",
        re("stack") to "stacks",
        re("queue") to "queues",
        re("loops?|for loop|while loop|iterate|iteration") to "loops",
        re("functions?|methods?|def ") to "functions",
        re("variables?") to "variables",
        re("select .+ from|sql query|queries") to "sql queries",
        re("android app|build an? app") to "android basics"
    )

    /**
     * Route a raw Chatbox [request]. [idProvider] supplies the session id so tests stay deterministic.
     */
    fun route(request: String, idProvider: () -> String = ::defaultId): Decision {
        val detection = CodingIntentDetector.detect(request)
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
