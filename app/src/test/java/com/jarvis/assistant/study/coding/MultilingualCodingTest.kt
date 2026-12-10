package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultilingualCodingTest {

    // ---- intent detection in Hinglish / Hindi ----
    @Test fun hinglishCodingRequestOpensLiveCoding() {
        val r = CodingIntentDetector.detect("python function samjhao")
        assertEquals(CodingIntentDetector.Intent.LIVE_CODING, r.intent)
        assertEquals("Python", r.language)
        assertTrue(CodingIntentDetector.isLiveCoding("mujhe java loop sikhao"))
    }
    @Test fun devanagariCodingRequestOpensLiveCoding() {
        val r = CodingIntentDetector.detect("पायथन में फंक्शन समझाओ")
        assertEquals(CodingIntentDetector.Intent.LIVE_CODING, r.intent)
        assertEquals("Python", r.language)
    }
    @Test fun hindiJavascriptIsNotMistakenForJava() {
        assertEquals("JavaScript", CodingIntentDetector.detect("जावास्क्रिप्ट लूप सिखाओ").language)
    }
    @Test fun hinglishTextOnlyOptOutIsHonoured() {
        assertFalse(CodingIntentDetector.isLiveCoding("python functions sirf text me samjhao"))
    }
    @Test fun everydayHinglishStaysChat() {
        assertFalse(CodingIntentDetector.isLiveCoding("mujhe kal ghar jaana hai"))
    }

    // ---- explanation language ----
    @Test fun detectsTeachingLanguage() {
        assertEquals("English", ExplanationLanguage.detect("Explain Python functions"))
        assertEquals("English", ExplanationLanguage.detect("Teach me java loops"))
        assertEquals("Hinglish", ExplanationLanguage.detect("python function samjhao"))
        assertEquals("Hindi", ExplanationLanguage.detect("पायथन फंक्शन समझाओ"))
        assertEquals("Hindi", ExplanationLanguage.detect("explain python loops in Hindi"))
        assertEquals("Hindi", ExplanationLanguage.detect("hindi me python loop samjhao"))
        assertEquals("Tamil", ExplanationLanguage.detect("teach java in tamil"))
    }
    @Test fun studyBoardLanguageSettingWinsWhenSet() {
        assertEquals("Tamil", ExplanationLanguage.detect("Explain Python functions", "Tamil"))
        assertEquals("English", ExplanationLanguage.detect("Explain Python functions", "Auto"))
    }
    @Test fun voiceLocalesAreMapped() {
        assertEquals("hi", ExplanationLanguage.localeFor("Hindi").language)
        assertEquals("en-IN", ExplanationLanguage.recognitionTag("Hinglish"))
    }

    // ---- check-in questions and live answer monitoring ----
    private val lesson = CodeLesson(
        language = "Python", concept = "functions", intro = "intro",
        segments = listOf(CodeSegment("def add(a, b):\n", "first"), CodeSegment("    return a + b\n", "second")),
        commonMistakes = listOf("forgetting return")
    )

    @Test fun builtInQuestionsExistForCommonConcepts() {
        assertTrue(ConceptQuestionBank.forLesson(lesson).size >= 3)
        assertTrue(ConceptQuestionBank.forLesson(lesson.copy(concept = "recursion")).isNotEmpty())
        assertTrue(ConceptQuestionBank.forLesson(lesson.copy(concept = "pointers")).isNotEmpty())
    }
    @Test fun liveAssessmentTracksIdeasAsTheStudentTypes() {
        val q = ConceptQuestionBank.forLesson(lesson).first { it.prompt.contains("return") }
        val partial = AnswerEvaluator.assess(q, "it sends something")
        assertEquals(1, partial.matched)
        assertEquals(2, partial.total)
        assertFalse(partial.complete)
        assertEquals(1, partial.missingGroup)
        assertTrue(AnswerEvaluator.assess(q, "it gives back the result to the caller").complete)
        assertEquals(0, AnswerEvaluator.assess(q, "").matched)
    }
    @Test fun openQuestionsNeedAReasonableAnswer() {
        val q = ConceptQuestionBank.forLesson(lesson.copy(concept = "pointers")).first()
        assertFalse(AnswerEvaluator.assess(q, "no idea").complete)
        assertTrue(AnswerEvaluator.assess(q, "it stores the address of another variable").complete)
    }
    @Test fun hindiKeywordsMatchHindiAnswers() {
        val q = ConceptQuestion("सवाल", listOf(listOf("दोबारा", "reuse"), listOf("कोड", "code")), "ans", "hint")
        assertTrue(AnswerEvaluator.assess(q, "इसमें हम कोड को दोबारा इस्तेमाल करते हैं").complete)
    }
    @Test fun phrasesAreLocalized() {
        assertTrue(QuizPhrases.correct("Hinglish").contains("sahi"))
        assertTrue(QuizPhrases.correct("Hindi").contains("सही"))
        assertTrue(QuizPhrases.correct("English").startsWith("Correct"))
    }
    @Test fun judgeReplyParses() {
        val v = AnswerJudge.parse("Sure: {\"correct\": true, \"feedback\": \"Great\"}")
        assertNotNull(v); assertTrue(v!!.correct)
        assertNull(AnswerJudge.parse("no json here"))
    }

    // ---- lesson localization ----
    private val reply = """{"intro":"नमस्ते","explanations":["एक","दो"],"wrapUp":"खत्म","challengePrompt":"जोड़ने वाला फंक्शन लिखिए",
        "hints":["संकेत 1"],"questions":[{"q":"फंक्शन क्या है?","keywords":[["दोबारा","reuse"],["कोड","code"]],"answer":"उत्तर","hint":"संकेत"}]}"""

    @Test fun localizedReplyParsesAndKeepsCodeUntouched() {
        val l = LessonLocalizer.parse(reply, 2)
        assertNotNull(l)
        val translated = LessonLocalizer.applyLesson(lesson, l!!)
        assertEquals("नमस्ते", translated.intro)
        assertEquals("एक", translated.segments[0].explanation)
        assertEquals(lesson.fullCode, translated.fullCode)
        assertEquals(1, l.questions.size)
        assertEquals(2, l.questions[0].keywordGroups.size)
    }
    @Test fun mismatchedSegmentCountIsRejected() {
        assertNull(LessonLocalizer.parse(reply, 3))
        assertNull(LessonLocalizer.parse("not json", 2))
    }
    @Test fun challengeTextIsLocalizedButTestsAreKept() {
        val ch = CodingChallengeGenerator.generate("Python", "functions")
        val l = LessonLocalizer.parse(reply, 2)!!
        val out = LessonLocalizer.applyChallenge(ch, l)
        assertEquals("जोड़ने वाला फंक्शन लिखिए", out.prompt)
        assertEquals(ch.tests, out.tests)
        assertEquals(ch.hints, out.hints) // hint count differs, so the original hints are kept
    }
}
