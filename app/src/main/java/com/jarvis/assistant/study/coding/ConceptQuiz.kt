package com.jarvis.assistant.study.coding

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** A short check-in question. Every group in [keywordGroups] is one idea; an answer covers an idea if it contains any word of that group. */
data class ConceptQuestion(
    val prompt: String,
    val keywordGroups: List<List<String>>,
    val modelAnswer: String,
    val hint: String
)

data class AnswerAssessment(val matched: Int, val total: Int, val missingGroup: Int?, val wordCount: Int) {
    val complete: Boolean get() = total == 0 && wordCount >= 5 || total > 0 && matched >= needed(total)
    companion object { fun needed(total: Int): Int = Math.max(1, Math.ceil(total * 0.6).toInt()) }
}

/** Built-in English questions per concept, used offline and as the base the localizer translates. */
object ConceptQuestionBank {

    fun forLesson(lesson: CodeLesson): List<ConceptQuestion> {
        val k = lesson.concept.lowercase(Locale.ROOT)
        return when {
            "recurs" in k -> listOf(
                ConceptQuestion("In your own words, what is recursion?",
                    listOf(listOf("function"), listOf("calls itself", "call itself", "itself", "calling itself")),
                    "Recursion is when a function calls itself to solve a smaller version of the same problem.",
                    "Think about what the function does inside its own body."),
                ConceptQuestion("Why does a recursive function need a base case?",
                    listOf(listOf("stop", "end", "terminate", "finish", "exit"), listOf("infinite", "forever", "never", "endless", "crash", "overflow")),
                    "The base case stops the recursion. Without it the function would call itself forever and crash.",
                    "What would happen if the function never had a place to stop?")
            )
            "loop" in k || "for" in k || "while" in k -> listOf(
                ConceptQuestion("What does a loop do?",
                    listOf(listOf("repeat", "again", "iterate", "multiple times", "over and over", "many times"), listOf("code", "block", "statement", "instruction", "lines", "task")),
                    "A loop repeats a block of code many times without writing it again.",
                    "Think about avoiding writing the same lines again and again."),
                ConceptQuestion("What makes a while loop stop?",
                    listOf(listOf("condition"), listOf("false", "no longer true", "not true", "becomes false")),
                    "A while loop stops when its condition becomes false.",
                    "Look at the line that starts with while. What is it checking?")
            )
            "function" in k || "method" in k -> listOf(
                ConceptQuestion("In your own words, what is a function and why do we use one?",
                    listOf(listOf("reuse", "reusable", "again", "repeat", "same code", "many times"), listOf("block", "code", "task", "piece", "instructions", "statements")),
                    "A function is a named block of code that does one task, so we can reuse it instead of repeating the code.",
                    "Think about writing the same steps once and using them many times."),
                ConceptQuestion("What does the return statement do?",
                    listOf(listOf("send", "give", "gives back", "hand", "output", "result", "value", "sends back"), listOf("caller", "back", "call", "function")),
                    "return sends a result back to the place where the function was called.",
                    "What does the function hand back after it finishes its work?"),
                ConceptQuestion("What is a parameter?",
                    listOf(listOf("input", "value", "variable", "argument", "placeholder", "information"), listOf("function", "pass", "passed", "accept", "receive", "takes")),
                    "A parameter is a variable in the function definition that receives the value you pass in.",
                    "It is what goes inside the brackets after the function name.")
            )
            else -> listOf(
                ConceptQuestion("Explain " + lesson.concept + " in one or two sentences.", emptyList(),
                    "Summarise the main idea of " + lesson.concept + " in your own words.",
                    "Say what it is and when you would use it."),
                ConceptQuestion("Name one common mistake people make with " + lesson.concept + ".", emptyList(),
                    lesson.commonMistakes.firstOrNull() ?: "Check the lesson's common mistakes.",
                    "Think about what went wrong in the examples.")
            )
        }
    }
}

object AnswerEvaluator {

    fun assess(q: ConceptQuestion, answer: String): AnswerAssessment {
        val a = answer.lowercase(Locale.ROOT)
        val words = a.split(Regex("\\s+")).count { it.isNotBlank() }
        if (q.keywordGroups.isEmpty()) return AnswerAssessment(0, 0, null, words)
        var matched = 0
        var missing: Int? = null
        q.keywordGroups.forEachIndexed { i, group ->
            if (group.any { it.isNotBlank() && a.contains(it.lowercase(Locale.ROOT)) }) matched++ else if (missing == null) missing = i
        }
        return AnswerAssessment(matched, q.keywordGroups.size, missing, words)
    }
}

/** Short interface phrases in the student's language (others fall back to English). */
object QuizPhrases {
    private fun pick(lang: String, en: String, hi: String, hing: String): String = when (lang.lowercase(Locale.ROOT)) {
        "hindi" -> hi
        "hinglish" -> hing
        else -> en
    }

    fun typing(lang: String) = pick(lang, "Go on, I'm listening as you write...", "लिखते रहिए, मैं देख रहा हूँ...", "Likhte raho, main dekh raha hoon...")
    fun progress(lang: String, matched: Int, total: Int) = pick(lang,
        "Good start. You've covered $matched of $total key ideas.",
        "अच्छी शुरुआत। आपने $total में से $matched मुख्य बातें कवर की हैं।",
        "Achhi shuruaat. Aapne $total me se $matched key ideas cover kiye hain.")
    fun looksComplete(lang: String) = pick(lang, "That covers the key ideas. Press Check when you're ready.", "सभी मुख्य बातें आ गईं। तैयार हों तो Check दबाइए।", "Saari key ideas aa gayi. Ready ho to Check dabao.")
    fun correct(lang: String) = pick(lang, "Correct, well explained.", "बिल्कुल सही, बहुत अच्छे से समझाया।", "Bilkul sahi, bahut achhe se samjhaya.")
    fun tryAgain(lang: String, hint: String) = pick(lang, "Not quite yet. Hint: $hint", "अभी पूरा नहीं है। संकेत: $hint", "Abhi poora nahi hai. Hint: $hint")
    fun reveal(lang: String, answer: String) = pick(lang, "Here is the idea: $answer", "सही उत्तर यह है: $answer", "Sahi jawab yeh hai: $answer")
    fun nextStep(lang: String) = pick(lang, "Great. Now let's put it into code.", "बहुत बढ़िया। अब इसे कोड में लिखते हैं।", "Bahut badhiya. Ab ise code me likhte hain.")
    fun askIntro(lang: String) = pick(lang, "Now a few quick questions to check your understanding.", "अब कुछ छोटे सवाल, यह देखने के लिए कि आपने कितना समझा।", "Ab kuch chhote sawaal, dekhne ke liye ki aapne kitna samjha.")
    fun questionLabel(lang: String, n: Int, total: Int) = pick(lang, "Question $n of $total", "सवाल $n / $total", "Sawaal $n / $total")
    fun preparing(lang: String) = pick(lang, "Preparing your lesson...", "आपका पाठ तैयार हो रहा है...", "Aapka lesson taiyaar ho raha hai...")
    fun fallback(lang: String) = "I couldn't prepare the lesson in $lang right now, so I'll continue in English."
}

/** AI-assisted judging of a free-form answer (used when online; the keyword assessment is the offline fallback). */
object AnswerJudge {
    fun system(language: String): String =
        "You are a kind programming tutor checking a student's short answer. Reply with ONE JSON object only: " +
            "{\"correct\":true|false,\"feedback\":\"1-2 short sentences in $language\"}. " +
            "Accept any answer that shows the key idea, in any wording, language or mix of languages. If wrong or incomplete, say what is missing " +
            "as a gentle hint without giving the full answer away."

    fun user(q: ConceptQuestion, answer: String): String =
        "Question: ${q.prompt}\nKey idea expected: ${q.modelAnswer}\nStudent answer: $answer"

    data class Verdict(val correct: Boolean, val feedback: String)

    fun parse(reply: String): Verdict? {
        val s = reply.indexOf('{'); val e = reply.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return try {
            val o = JSONObject(reply.substring(s, e + 1))
            if (!o.has("correct")) null else Verdict(o.optBoolean("correct"), o.optString("feedback").trim())
        } catch (_: Exception) { null }
    }
}

/** Asks the model to adapt a lesson's spoken text and questions into another language, keeping all code untouched. */
data class LocalizedLesson(
    val intro: String,
    val explanations: List<String>,
    val wrapUp: String,
    val challengePrompt: String,
    val hints: List<String>,
    val questions: List<ConceptQuestion>
)

object LessonLocalizer {

    fun system(language: String): String {
        val style = when (language.lowercase(Locale.ROOT)) {
            "hinglish" -> "natural Hinglish: conversational Hindi written in Roman script, keeping English technical words like function, loop, return."
            "hindi" -> "natural spoken Hindi in Devanagari script, keeping common English programming terms in Devanagari or English as a teacher would."
            else -> "natural, warm, spoken $language."
        }
        return "You adapt a programming lesson for a student. Write every text in $style " +
            "Never change code, identifiers, keywords or numbers. Keep the same number of items as the input. " +
            "Also write 3 short check-in questions about the lesson in the same language; each question has keyword groups " +
            "(each group is one key idea, listing 4-8 words or phrases a correct answer may contain, in that language AND the common English technical term), " +
            "a model answer and a one-sentence hint. Reply with ONE JSON object only, no markdown: " +
            "{\"intro\":\"\",\"explanations\":[\"\"],\"wrapUp\":\"\",\"challengePrompt\":\"\",\"hints\":[\"\"]," +
            "\"questions\":[{\"q\":\"\",\"keywords\":[[\"\"]],\"answer\":\"\",\"hint\":\"\"}]}"
    }

    fun user(lesson: CodeLesson, challenge: CodingChallenge?, wrapUp: String): String {
        val o = JSONObject()
        o.put("concept", lesson.concept)
        o.put("language", lesson.language)
        o.put("intro", lesson.intro)
        o.put("explanations", JSONArray().also { a -> lesson.segments.forEach { a.put(it.explanation) } })
        o.put("code", lesson.fullCode)
        o.put("wrapUp", wrapUp)
        if (challenge != null) {
            o.put("challengePrompt", challenge.prompt)
            o.put("hints", JSONArray().also { a -> challenge.hints.forEach { a.put(it) } })
        }
        return o.toString()
    }

    fun parse(reply: String, segmentCount: Int): LocalizedLesson? {
        val s = reply.indexOf('{'); val e = reply.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return try {
            val o = JSONObject(reply.substring(s, e + 1))
            val ex = strings(o.optJSONArray("explanations"))
            if (ex.size != segmentCount || ex.any { it.isBlank() }) return null
            val qs = ArrayList<ConceptQuestion>()
            o.optJSONArray("questions")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val q = arr.optJSONObject(i) ?: continue
                    val prompt = q.optString("q").trim()
                    if (prompt.isEmpty()) continue
                    val groups = ArrayList<List<String>>()
                    q.optJSONArray("keywords")?.let { g -> for (j in 0 until g.length()) groups.add(strings(g.optJSONArray(j))) }
                    qs += ConceptQuestion(prompt, groups.filter { it.isNotEmpty() }, q.optString("answer").trim(), q.optString("hint").trim())
                }
            }
            LocalizedLesson(
                o.optString("intro").trim(), ex, o.optString("wrapUp").trim(),
                o.optString("challengePrompt").trim(), strings(o.optJSONArray("hints")), qs
            )
        } catch (_: Exception) { null }
    }

    fun applyLesson(lesson: CodeLesson, l: LocalizedLesson): CodeLesson = lesson.copy(
        intro = l.intro.ifBlank { lesson.intro },
        segments = lesson.segments.mapIndexed { i, seg -> seg.copy(explanation = l.explanations.getOrNull(i)?.ifBlank { null } ?: seg.explanation) }
    )

    fun applyChallenge(c: CodingChallenge, l: LocalizedLesson): CodingChallenge = c.copy(
        prompt = l.challengePrompt.ifBlank { c.prompt },
        hints = if (l.hints.size == c.hints.size && l.hints.none { it.isBlank() }) l.hints else c.hints
    )

    private fun strings(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until a.length()) out += a.optString(i)
        return out
    }
}
