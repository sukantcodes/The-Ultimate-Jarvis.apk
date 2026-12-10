package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCodingEvaluationTest {
    private val challenge = CodingChallengeGenerator.generate("Python", "functions")

    @Test fun referenceSolutionPassesAllTests() {
        val report = CodeExecutionSandbox.grade(challenge, challenge.referenceSolution)
        assertTrue(report.outcomes.toString(), report.allPassed)
        assertTrue(CodeQualityEvaluator.evaluate(challenge, challenge.referenceSolution, report).passed)
    }
    @Test fun alternativeValidSolutionAlsoPasses() {
        val alt = "def add(x, y):\n    return sum([x, y])\n".replace("add(x, y)", "add(a, b)").replace("[x, y]", "[a, b]")
        assertTrue(CodeExecutionSandbox.grade(challenge, alt).allPassed)
    }
    @Test fun wrongOperatorFailsTests() {
        val report = CodeExecutionSandbox.grade(challenge, "def add(a, b):\n    return a - b\n")
        assertFalse(report.allPassed)
        assertTrue(report.passedCount < report.outcomes.size)
    }
    @Test fun starterStubFails() {
        assertFalse(CodeExecutionSandbox.grade(challenge, challenge.starterCode).allPassed)
    }
    @Test fun infiniteLoopHitsLimitInsteadOfHanging() {
        val report = CodeExecutionSandbox.grade(challenge, "def add(a, b):\n    while True:\n        pass\n")
        assertTrue(report.limitHit)
        assertFalse(report.allPassed)
    }
    @Test fun syntaxErrorIsReported() {
        val report = CodeExecutionSandbox.grade(challenge, "def add(a, b)\n    return a + b\n")
        assertTrue(report.error!!.startsWith("SyntaxError"))
    }
    @Test fun nonPythonIsHonestlyNotExecutable() {
        val java = CodingChallengeGenerator.generate("Java", "methods")
        val report = CodeExecutionSandbox.grade(java, "int add(int a, int b) { return a + b; }")
        assertFalse(report.executable)
        assertTrue(report.note.isNotBlank())
    }
    @Test fun analyzerFlagsMissingColon() {
        val issues = LiveSyntaxAnalyzer.analyze("Python", "def add(a, b)\n    return a + b\n", challenge)
        assertEquals("syntax", issues.first().kind)
        assertEquals(1, issues.first().line)
        assertTrue(issues.first().message.contains("colon"))
    }
    @Test fun analyzerDetectsSubtractionWhenTaskNeedsSum() {
        val issues = LiveSyntaxAnalyzer.analyze("Python", "def add(a, b):\n    return a - b\n", challenge)
        val logic = issues.first { it.kind == "logic-op" }
        assertEquals(2, logic.line)
        assertTrue(logic.message.contains("subtraction"))
        assertTrue(LiveSyntaxAnalyzer.analyze("Python", "def add(a, b):\n    return a + b\n", challenge).isEmpty())
    }
    @Test fun analyzerFindsUnclosedBracketInJava() {
        assertTrue(LiveSyntaxAnalyzer.analyze("Java", "int x = (1 + 2;\n").any { it.kind == "bracket" })
    }
    @Test fun deduperAnnouncesEachMistakeOnce() {
        val d = IssueDeduper()
        val issue = CodeIssue(2, "m", "h", IssueSeverity.WARNING, "logic-op")
        assertEquals(1, d.fresh(listOf(issue)).size)
        assertEquals(0, d.fresh(listOf(issue)).size)
        d.fresh(emptyList())
        assertEquals(1, d.fresh(listOf(issue)).size)
    }
    @Test fun progressRoundTripsAndAdaptsDifficulty() {
        var p = LearningProgress().withLesson("Python", "functions")
        assertEquals(1, AdaptiveDifficultyEngine.nextDifficulty(p, "functions"))
        repeat(3) { p = p.withAttempt("functions", true, emptyList()) }
        assertEquals(3, AdaptiveDifficultyEngine.nextDifficulty(p, "functions"))
        val back = LearningProgressCodec.fromJson(LearningProgressCodec.toJson(p))
        assertEquals(p.challengesSolved, back.challengesSolved)
        assertEquals(p.concepts["functions"]?.recent, back.concepts["functions"]?.recent)
    }
    @Test fun repeatedFailuresMarkConceptWeak() {
        var p = LearningProgress()
        repeat(2) { p = p.withAttempt("loops", false, listOf("logic-op")) }
        assertTrue(AdaptiveDifficultyEngine.weakConcepts(p).contains("loops"))
        assertTrue(AdaptiveDifficultyEngine.repeatedMistakes(p).contains("logic-op"))
    }
    @Test fun adaptivePickAvoidsRepeatingChallenges() {
        var p = LearningProgress()
        val first = AdaptiveDifficultyEngine.pick("Python", "functions", p).first
        p = p.withChallengeShown(AdaptiveDifficultyEngine.challengeId(first))
        val second = AdaptiveDifficultyEngine.pick("Python", "functions", p).first
        assertNotEquals(AdaptiveDifficultyEngine.challengeId(first), AdaptiveDifficultyEngine.challengeId(second))
    }
    @Test fun everyVariantReferenceSolutionPassesItsOwnTests() {
        for (lang in listOf("functions", "loops", "recursion")) {
            for ((c, _) in ChallengeVariants.forConcept("Python", lang)) {
                val r = CodeExecutionSandbox.grade(c, c.referenceSolution)
                assertTrue("${c.functionName}: ${r.outcomes} ${r.error}", r.allPassed)
            }
        }
    }
}
