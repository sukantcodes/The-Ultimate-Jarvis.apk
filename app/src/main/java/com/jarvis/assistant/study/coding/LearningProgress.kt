package com.jarvis.assistant.study.coding

import org.json.JSONArray
import org.json.JSONObject

data class ConceptStat(val attempts: Int = 0, val successes: Int = 0, val recent: List<Boolean> = emptyList()) {
    val rate: Double get() = if (attempts == 0) 0.0 else successes.toDouble() / attempts
    val recentRate: Double get() = if (recent.isEmpty()) 0.0 else recent.count { it }.toDouble() / recent.size
}

/** Everything the adaptive system remembers about the student. Immutable; every update returns a new value. */
data class LearningProgress(
    val lessonsCompleted: Int = 0,
    val languages: Map<String, Int> = emptyMap(),
    val challengesAttempted: Int = 0,
    val challengesSolved: Int = 0,
    val mistakes: Map<String, Int> = emptyMap(),
    val concepts: Map<String, ConceptStat> = emptyMap(),
    val askedChallenges: List<String> = emptyList()
) {
    fun withLesson(language: String, concept: String): LearningProgress = copy(
        lessonsCompleted = lessonsCompleted + 1,
        languages = languages + (language to ((languages[language] ?: 0) + 1)),
        concepts = if (concepts.containsKey(concept)) concepts else concepts + (concept to ConceptStat())
    )

    fun withChallengeShown(id: String): LearningProgress = copy(askedChallenges = (askedChallenges.filter { it != id } + id).takeLast(200))

    fun withAttempt(concept: String, solved: Boolean, mistakeKinds: Collection<String>): LearningProgress {
        val old = concepts[concept] ?: ConceptStat()
        val stat = ConceptStat(old.attempts + 1, old.successes + if (solved) 1 else 0, (old.recent + solved).takeLast(5))
        var m = mistakes
        for (k in mistakeKinds) m = m + (k to ((m[k] ?: 0) + 1))
        return copy(
            challengesAttempted = challengesAttempted + 1,
            challengesSolved = challengesSolved + if (solved) 1 else 0,
            mistakes = m,
            concepts = concepts + (concept to stat)
        )
    }
}

object LearningProgressCodec {
    fun toJson(p: LearningProgress): String = JSONObject().apply {
        put("lessons", p.lessonsCompleted); put("attempted", p.challengesAttempted); put("solved", p.challengesSolved)
        put("languages", JSONObject().also { o -> p.languages.forEach { (k, v) -> o.put(k, v) } })
        put("mistakes", JSONObject().also { o -> p.mistakes.forEach { (k, v) -> o.put(k, v) } })
        put("asked", JSONArray().also { a -> p.askedChallenges.forEach { a.put(it) } })
        put("concepts", JSONObject().also { o ->
            p.concepts.forEach { (k, s) ->
                o.put(k, JSONObject().put("a", s.attempts).put("s", s.successes).put("r", JSONArray().also { a -> s.recent.forEach { a.put(it) } }))
            }
        })
    }.toString()

    fun fromJson(text: String?): LearningProgress {
        if (text.isNullOrBlank()) return LearningProgress()
        return try {
            val o = JSONObject(text)
            fun ints(j: JSONObject?): Map<String, Int> = j?.keys()?.asSequence()?.associateWith { j.optInt(it) } ?: emptyMap()
            val concepts = HashMap<String, ConceptStat>()
            o.optJSONObject("concepts")?.let { c ->
                for (k in c.keys()) {
                    val s = c.optJSONObject(k) ?: continue
                    val r = ArrayList<Boolean>()
                    s.optJSONArray("r")?.let { a -> for (i in 0 until a.length()) r += a.optBoolean(i) }
                    concepts[k] = ConceptStat(s.optInt("a"), s.optInt("s"), r)
                }
            }
            val asked = ArrayList<String>()
            o.optJSONArray("asked")?.let { a -> for (i in 0 until a.length()) asked += a.optString(i) }
            LearningProgress(o.optInt("lessons"), ints(o.optJSONObject("languages")), o.optInt("attempted"), o.optInt("solved"), ints(o.optJSONObject("mistakes")), concepts, asked)
        } catch (_: Exception) {
            LearningProgress()
        }
    }
}

/** Persists [LearningProgress] in app-private SharedPreferences. */
class LearningProgressStore(context: android.content.Context) {
    private val prefs = context.applicationContext.getSharedPreferences("jarvis_live_coding_progress", android.content.Context.MODE_PRIVATE)
    fun load(): LearningProgress = LearningProgressCodec.fromJson(prefs.getString("progress", null))
    fun save(p: LearningProgress) { prefs.edit().putString("progress", LearningProgressCodec.toJson(p)).apply() }
    fun update(block: (LearningProgress) -> LearningProgress): LearningProgress = block(load()).also { save(it) }
}

/** Chooses difficulty and challenges from demonstrated understanding and avoids repeating questions. */
object AdaptiveDifficultyEngine {

    fun nextDifficulty(p: LearningProgress, concept: String): Int {
        val s = p.concepts[concept] ?: return 1
        val level = 1 + (s.successes / 2).coerceAtMost(2)
        return when {
            s.recent.size >= 3 && s.recentRate >= 0.8 -> (level + 1).coerceAtMost(3)
            s.recent.size >= 3 && s.recentRate <= 0.4 -> (level - 1).coerceAtLeast(1)
            else -> level.coerceIn(1, 3)
        }
    }

    fun weakConcepts(p: LearningProgress): List<String> =
        p.concepts.filter { (_, s) -> s.attempts >= 2 && s.rate < 0.5 }.keys.sorted()

    fun repeatedMistakes(p: LearningProgress): List<String> = p.mistakes.filter { it.value >= 2 }.entries.sortedByDescending { it.value }.map { it.key }

    /** Picks an unasked challenge near the target difficulty, else the least recently asked one. */
    fun pick(language: String, concept: String, p: LearningProgress): Pair<CodingChallenge, Int> {
        val diff = nextDifficulty(p, concept)
        val pool = ChallengeVariants.forConcept(language, concept)
        val all = if (pool.isEmpty()) listOf(CodingChallengeGenerator.generate(language, concept) to 1) else pool
        val fresh = all.filter { challengeId(it.first) !in p.askedChallenges }
        val chosen = (if (fresh.isNotEmpty()) fresh.minByOrNull { Math.abs(it.second - diff) } else all.minByOrNull { p.askedChallenges.indexOf(challengeId(it.first)) })!!
        return chosen.first to chosen.second
    }

    /** Finds the challenge a session was working on, so reopening restores it instead of picking a new one. */
    fun byId(language: String, concept: String, id: String): CodingChallenge? {
        val pool = ChallengeVariants.forConcept(language, concept).map { it.first } + CodingChallengeGenerator.generate(language, concept)
        return pool.firstOrNull { challengeId(it) == id }
    }

    fun challengeId(c: CodingChallenge): String = (c.concept.lowercase() + "|" + c.functionName + "|" + c.title + "|" + c.prompt.take(50)).hashCode().toString(16)

    fun summary(p: LearningProgress, sessionConcept: String, solved: Boolean, hintsUsed: Int): String = buildString {
        append(if (solved) "Nice work. You solved the $sessionConcept challenge" else "You attempted the $sessionConcept challenge")
        append(if (hintsUsed == 0) " without hints. " else " using $hintsUsed hint${if (hintsUsed == 1) "" else "s"}. ")
        append("So far: ${p.lessonsCompleted} lesson${if (p.lessonsCompleted == 1) "" else "s"}, ${p.challengesSolved} of ${p.challengesAttempted} challenges solved. ")
        val weak = weakConcepts(p)
        if (weak.isNotEmpty()) append("Worth revisiting: ${weak.joinToString()}. ")
        val rep = repeatedMistakes(p)
        if (rep.isNotEmpty()) append("A mistake you repeat: ${rep.first()}. ")
        append("Next difficulty: level ${nextDifficulty(p, sessionConcept)}.")
    }
}

/** Extra executable Python challenges per concept at increasing difficulty. */
object ChallengeVariants {
    private fun t(n: String, args: List<String>, exp: String, k: CodingTestCase.Kind = CodingTestCase.Kind.NORMAL) = CodingTestCase(n, args, exp, k)

    private val PY: Map<String, List<Pair<CodingChallenge, Int>>> = mapOf(
        "function" to listOf(
            CodingChallengeGenerator.generate("Python", "functions") to 1,
            CodingChallenge("Your Challenge", "Python", "functions", "Write a function multiply that takes two numbers and returns their product.", "multiply",
                "def multiply(a, b):\n    pass\n", "def multiply(a, b):\n    return a * b\n",
                listOf(t("positives", listOf("3", "4"), "12"), t("zero", listOf("0", "9"), "0", CodingTestCase.Kind.BOUNDARY), t("negative", listOf("-2", "5"), "-10", CodingTestCase.Kind.EDGE)),
                listOf("Define multiply with two parameters.", "Multiplication uses the * operator.", "Send the answer back with return a * b.")) to 1,
            CodingChallenge("Your Challenge", "Python", "functions", "Write a function largest that takes two numbers and returns the bigger one without using max().", "largest",
                "def largest(a, b):\n    pass\n", "def largest(a, b):\n    if a > b:\n        return a\n    return b\n",
                listOf(t("first bigger", listOf("9", "2"), "9"), t("second bigger", listOf("1", "7"), "7"), t("equal", listOf("4", "4"), "4", CodingTestCase.Kind.BOUNDARY), t("negatives", listOf("-5", "-3"), "-3", CodingTestCase.Kind.EDGE)),
                listOf("You need to compare the two numbers.", "Use an if statement with > to decide which one to return.", "If a is greater return a, otherwise return b.")) to 2,
            CodingChallenge("Your Challenge", "Python", "functions", "Write a function is_even_sum(a, b) that returns True when the sum of a and b is even, otherwise False.", "is_even_sum",
                "def is_even_sum(a, b):\n    pass\n", "def is_even_sum(a, b):\n    return (a + b) % 2 == 0\n",
                listOf(t("even", listOf("2", "4"), "True"), t("odd", listOf("2", "3"), "False"), t("zeros", listOf("0", "0"), "True", CodingTestCase.Kind.BOUNDARY), t("negative", listOf("-3", "1"), "True", CodingTestCase.Kind.EDGE)),
                listOf("First add the two numbers.", "The % operator gives the remainder after division.", "A number is even when number % 2 == 0.")) to 3
        ),
        "loop" to listOf(
            CodingChallengeGenerator.generate("Python", "loops") to 1,
            CodingChallenge("Your Challenge", "Python", "loops", "Write a function count_evens(numbers) that returns how many even numbers are in the list.", "count_evens",
                "def count_evens(numbers):\n    count = 0\n    return count\n", "def count_evens(numbers):\n    count = 0\n    for n in numbers:\n        if n % 2 == 0:\n            count += 1\n    return count\n",
                listOf(t("mixed", listOf("[1, 2, 3, 4]"), "2"), t("empty", listOf("[]"), "0", CodingTestCase.Kind.BOUNDARY), t("none even", listOf("[1, 3, 5]"), "0", CodingTestCase.Kind.EDGE), t("zero counts", listOf("[0, 7]"), "1", CodingTestCase.Kind.EDGE)),
                listOf("Keep a counter that starts at 0.", "Loop over every number with for n in numbers.", "Inside the loop, if n % 2 == 0 add 1 to the counter.")) to 2,
            CodingChallenge("Your Challenge", "Python", "loops", "Write a function factorial_loop(n) that returns n! using a loop.", "factorial_loop",
                "def factorial_loop(n):\n    result = 1\n    return result\n", "def factorial_loop(n):\n    result = 1\n    for i in range(2, n + 1):\n        result *= i\n    return result\n",
                listOf(t("five", listOf("5"), "120"), t("zero", listOf("0"), "1", CodingTestCase.Kind.BOUNDARY), t("one", listOf("1"), "1", CodingTestCase.Kind.BOUNDARY), t("seven", listOf("7"), "5040", CodingTestCase.Kind.EDGE)),
                listOf("Start result at 1 and multiply as you go.", "Loop i from 2 up to and including n.", "Use result *= i inside the loop.")) to 3
        ),
        "recursion" to listOf(
            CodingChallengeGenerator.generate("Python", "recursion") to 1,
            CodingChallenge("Your Challenge", "Python", "recursion", "Write a recursive function sum_list(numbers) that returns the sum of a list.", "sum_list",
                "def sum_list(numbers):\n    pass\n", "def sum_list(numbers):\n    if not numbers:\n        return 0\n    return numbers[0] + sum_list(numbers[1:])\n",
                listOf(t("three", listOf("[1, 2, 3]"), "6"), t("empty", listOf("[]"), "0", CodingTestCase.Kind.BOUNDARY), t("single", listOf("[9]"), "9", CodingTestCase.Kind.BOUNDARY), t("negatives", listOf("[-1, -2]"), "-3", CodingTestCase.Kind.EDGE)),
                listOf("What is the sum of an empty list? That is your base case.", "Otherwise: first item plus the sum of the rest.", "Use numbers[0] + sum_list(numbers[1:]).")) to 2
        )
    )

    fun forConcept(language: String, concept: String): List<Pair<CodingChallenge, Int>> {
        if (!language.equals("Python", ignoreCase = true)) return emptyList()
        val k = concept.lowercase()
        val key = when { "recurs" in k -> "recursion"; "loop" in k || "for" in k || "while" in k -> "loop"; "function" in k -> "function"; else -> return emptyList() }
        return PY[key].orEmpty()
    }
}
