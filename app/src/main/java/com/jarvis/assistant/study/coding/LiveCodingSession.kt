package com.jarvis.assistant.study.coding

/** Which interactive learning mode the student is in. */
enum class LiveCodingMode { GUIDED, EXAM, FREE }

/** Where the session currently is in its lifecycle. */
enum class LiveCodingPhase { TEACHING, CHALLENGE, REVIEW, DONE }

/**
 * The restorable state of one Live Coding session, kept free of Android types so it can be saved,
 * reopened and unit-tested. It is deliberately small: the lesson and challenge are rebuilt from the
 * concept and language, while the student's own code and progress are preserved verbatim so exiting
 * and returning never loses work.
 */
data class LiveCodingSession(
    val sessionId: String,
    val originalRequest: String,
    val language: String,
    val concept: String,
    var mode: LiveCodingMode = LiveCodingMode.GUIDED,
    var phase: LiveCodingPhase = LiveCodingPhase.TEACHING,
    var studentCode: String = "",
    var completedSegments: Int = 0,
    var challengeSolved: Boolean = false,
    /** Identifies which challenge the student is working on so reopening restores the same one. */
    var challengeKey: String = ""
) {
    /** A short human-readable summary shown after a session, used by the learning summary card. */
    fun summary(): String = buildString {
        append("Concept: ").append(concept).append(" (").append(language).append(")\n")
        append("Mode: ").append(mode.name.lowercase()).append("\n")
        append("Lesson segments completed: ").append(completedSegments).append("\n")
        append("Challenge: ").append(if (challengeSolved) "solved" else "not yet solved")
    }
}
