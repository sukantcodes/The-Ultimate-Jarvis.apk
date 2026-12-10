package com.jarvis.assistant.study.coding

import java.util.Locale

/**
 * Pure, Android-free classifier deciding whether a Chatbox request needs the interactive Live Coding
 * Study Board, is a general educational question, or is ordinary conversation.
 */
object CodingIntentDetector {

    enum class Intent { LIVE_CODING, GENERAL_EDUCATION, CHAT }

    data class Result(val intent: Intent, val language: String?, val score: Int)

    private val LANGUAGES: Map<String, Regex> = linkedMapOf(
        "Python" to Regex("""\bpython\b|\bpy\b|\bdjango\b|\bflask\b|\bpandas\b"""),
        "Java" to Regex("""\bjava\b(?!\s*script)"""),
        "C++" to Regex("""\bc\+\+|\bcpp\b"""),
        "C" to Regex("""(?<![\w+#])c\s+(programming|language|program|code|pointer|pointers|function)"""),
        "Kotlin" to Regex("""\bkotlin\b|\bjetpack compose\b"""),
        "TypeScript" to Regex("""\btypescript\b"""),
        "JavaScript" to Regex("""\bjavascript\b|\bjs\b|\bnode\.?js\b|\breact\b"""),
        "HTML" to Regex("""\bhtml5?\b"""),
        "CSS" to Regex("""\bcss3?\b|\bflexbox\b"""),
        "SQL" to Regex("""\bsql\b|\bmysql\b|\bpostgres(ql)?\b|\bsqlite\b""")
    )

    /**
     * Explicit "answer me in plain text" opt-out. The user must always be able to refuse the
     * interactive editor, so this is checked before any scoring and wins outright.
     *
     * Kept deliberately narrow: "no code editor" opts out, but "I have no code yet" must not, which is
     * why the editor/coding noun is required rather than the bare word "code".
     */
    private val TEXT_ONLY = Regex(
        """\b(without|don'?t (need|want|use)|skip)\b.{0,20}\b(code|editor|coding)\b|\btext[- ]only\b|\bjust (explain|tell) (me )?(in )?(words|text)\b|\bno (code |coding )?editor\b|\b(in )?words only\b|\bonly (in )?words\b"""
    )
    private val CODING_VERBS = Regex(
        """\b(write|teach|explain|debug|fix|solve|implement|build|create|show|code|program|refactor|optimi[sz]e|learn)\b"""
    )
    private val CODING_NOUNS = Regex(
        """\b(function|functions|method|methods|loop|loops|recursion|array|arrays|list comprehension|class|classes|object oriented|oop|algorithm|algorithms|data structures?|linked list|binary search|sorting|stack|queue|pointer|pointers|variable|variables|syntax|compiler|bug|exception|query|queries|api|android app|string methods?|dictionary|lambda|inheritance|polymorphism|coroutine|coroutines|code|program|snippet|script)\b"""
    )
    private val STRONG_NOUNS = Regex(
        """\b(recursion|recursive|algorithm|algorithms|data structures?|linked list|binary search|pointers?|polymorphism|inheritance|coroutines?|lambda|compiler|syntax error|oop|object oriented)\b"""
    )
    private val STRONG_PHRASES = Regex(
        """\b(debug my|fix my code|fix this code|write (a|an|the) (program|function|script|class|query)|teach me (to )?(code|programming)|coding problem|programming problem|leetcode|dsa)\b"""
    )
    private val CODE_SHAPE = Regex("""(def \w+\(|fun \w+\(|public static void|#include\s*<|console\.log\(|select\s+.+\s+from\s+\w+|=>\s*\{|</?\w+>)""", RegexOption.IGNORE_CASE)

    /** Typical programming-exercise vocabulary. Only counted in lenient (Study Board) mode, where the student is already studying. */
    private val EXERCISE_WORDS = Regex(
        """\b(factorial|fibonacci|palindrome|prime|reverse|swap|anagram|matrix|bubble sort|merge sort|quick sort|two sum|tuple|dictionary|stack|queue|time complexity|output of|find the output|pseudocode|program|programs|programming|coding|code|script)\b"""
    )

    /**
     * [lenient] is used inside the Study Board, where a typed or spoken problem is almost always a study question:
     * a named language or an ordinary exercise phrase is enough to open the interactive editor. Chatbox keeps the strict rule
     * so everyday conversation is never turned into a lesson.
     */
    fun detect(text: String?, lenient: Boolean = false): Result {
        val t = MultilingualHints.normalize(text.orEmpty().trim().lowercase(Locale.ROOT))
        if (t.length < 3) return Result(Intent.CHAT, null, 0)
        if (TEXT_ONLY.containsMatchIn(t)) {
            return Result(Intent.GENERAL_EDUCATION, languageOf(t), 0)
        }
        val language = languageOf(t)
        var score = 0
        if (STRONG_PHRASES.containsMatchIn(t)) score += 3
        if (CODE_SHAPE.containsMatchIn(text.orEmpty())) score += 3
        if (language != null) score += 2
        if (STRONG_NOUNS.containsMatchIn(t)) score += 2
        if (CODING_NOUNS.containsMatchIn(t)) score += 1
        if (CODING_VERBS.containsMatchIn(t)) score += 1
        if (lenient && EXERCISE_WORDS.containsMatchIn(t)) score += 1
        val needed = if (lenient) 2 else 3
        return when {
            score >= needed -> Result(Intent.LIVE_CODING, language, score)
            score >= 1 && t.endsWith("?") -> Result(Intent.GENERAL_EDUCATION, language, score)
            score >= 1 -> Result(Intent.GENERAL_EDUCATION, language, score)
            else -> Result(Intent.CHAT, null, score)
        }
    }

    fun isLiveCoding(text: String?): Boolean = detect(text).intent == Intent.LIVE_CODING

    private fun languageOf(t: String): String? =
        LANGUAGES.entries.firstOrNull { it.value.containsMatchIn(t) }?.key
}
