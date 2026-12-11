package com.jarvis.assistant.study

import com.jarvis.assistant.study.coding.ExplanationLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyCodingBoardTest {

    // ---- whiteboard code block ----
    private fun glyphs(code: String, lang: String = "python"): List<DrawOp.Glyphs> {
        val block = StudyBoardLayout.layoutStep(StudyStep(1, StepKind.CODE, code, "", language = lang), 0f, BoardStyle(700f), FakeMetrics())
        return block.ops.filterIsInstance<DrawOp.Glyphs>()
    }

    @Test fun codeBlockKeepsIndentation() {
        val g = glyphs("def add(a, b):\n    return a + b")
        val def = g.first { it.text == "def" }
        val ret = g.first { it.text == "return" }
        assertTrue("return must be indented right of def", ret.x > def.x)
        assertTrue("return is on the next line", ret.y > def.y)
    }

    @Test fun codeBlockShowsLineNumbersAndFileName() {
        val g = glyphs("a = 1\nb = 2\nc = 3")
        assertTrue(g.any { it.text == "1" } && g.any { it.text == "2" } && g.any { it.text == "3" })
        assertTrue(g.any { it.text == "main.py" })
        assertTrue(glyphs("int x = 1;", "java").any { it.text == "Main.java" })
    }

    // The code block uses VS Code Dark+ style semantic colours (keyword, function, string, number, comment, ...).
    @Test fun codeBlockColoursTokens() {
        val g = glyphs("def greet(name):\n    print('hi', 3)  # say hi")
        assertEquals(Ink.CODE_KEYWORD, g.first { it.text == "def" }.ink)
        assertEquals("function name after def", Ink.CODE_FUNC, g.first { it.text == "greet" }.ink)
        assertEquals("called builtin", Ink.CODE_FUNC, g.first { it.text == "print" }.ink)
        assertEquals(Ink.CODE_STRING, g.first { it.text == "'hi'" }.ink)
        assertEquals(Ink.CODE_NUMBER, g.first { it.text == "3" && it.face == Face.CODE }.ink)
        assertTrue(g.any { it.ink == Ink.CODE_COMMENT && it.text.startsWith("# say") })
    }

    @Test fun hashInsideAStringIsNotAComment() {
        val g = glyphs("print(\"# not a comment\")")
        assertTrue(g.any { it.ink == Ink.CODE_STRING && it.text.contains("# not a comment") })
        assertFalse(g.any { it.ink == Ink.CODE_COMMENT && it.text.startsWith("#") })
    }

    @Test fun controlFlowKeywordsGetTheirOwnColour() {
        val g = glyphs("if x > 1:\n    return x")
        val control = g.filter { it.text == "if" || it.text == "return" }
        assertTrue("if/return are control keywords, not plain keywords", control.isNotEmpty() && control.all { it.ink == Ink.CODE_CONTROL })
    }

    @Test fun slashSlashCommentsWorkInJavaButHashDoesNot() {
        val g = glyphs("int x = 1; // note", "java")
        assertTrue(g.any { it.ink == Ink.CODE_COMMENT && it.text.startsWith("// note") })
        // '#' is only a comment marker in hash-comment languages
        val c = glyphs("#include <stdio.h>", "c")
        assertFalse(c.any { it.ink == Ink.CODE_COMMENT })
    }

    @Test fun bracketPairsAreColouredByNestingDepth() {
        val g = glyphs("f(g(h(1)))")
        val open = g.filter { it.text == "(" }.map { it.ink }
        assertEquals("three nesting levels", 3, open.size)
        assertEquals("depth colours cycle and are distinct for neighbours", 3, open.toSet().size)
        val close = g.filter { it.text == ")" }.map { it.ink }
        assertEquals("closing brackets match their opening colour in reverse", open.reversed(), close)
    }

    @Test fun veryLongLinesWrapInsideTheBoard() {
        val long = "result = " + (1..60).joinToString(" + ") { "value$it" }
        val block = StudyBoardLayout.layoutStep(StudyStep(1, StepKind.CODE, long, "", language = "python"), 0f, BoardStyle(700f), FakeMetrics())
        val maxRight = block.ops.filterIsInstance<DrawOp.Glyphs>().maxOf { it.x + FakeMetrics().width(it.text, it.size, it.face) }
        assertTrue("code must stay inside the board width", maxRight <= 700f + 1f)
    }

    // ---- coding lesson prompt ----
    @Test fun codingLessonPromptTeachesInPiecesAndOnlyWhenAsked() {
        val coding = StudyPrompt.lessonSystem(StudyProfile(), coding = true)
        assertTrue(coding.contains("CODING LESSON MODE"))
        assertTrue(coding.contains("Never mention code that is not written yet"))
        assertFalse(StudyPrompt.lessonSystem(StudyProfile()).contains("CODING LESSON MODE"))
    }

    // ---- quiz: lesson-specific, non-repeating, code answers graded by running them ----
    private val json = """{"questions":[{"question":"Write a function double(n) that returns twice n.","options":[],
        "answer":"def double(n):\n    return n * 2","hint":"Multiply by 2.","explanation":"x","step":2,
        "code":{"lang":"python","fn":"double","tests":[{"args":["3"],"expected":"6"},{"args":["0"],"expected":"0","kind":"boundary"},{"args":["-2"],"expected":"-4","kind":"edge"}]}},
        {"question":"What does print(len('abc')) show?","options":["A) 2","B) 3","C) 4","D) abc"],"answer":"B) 3","hint":"","explanation":"3 letters","step":1}]}"""

    @Test fun codeQuestionsParseWithTests() {
        val qs = StudyQuiz.parseQuestions(json)
        assertEquals(2, qs.size)
        val code = qs[0]
        assertTrue(code.isCode)
        assertEquals("double", code.codeFn)
        assertEquals(3, code.codeTests.size)
        assertFalse(qs[1].isCode)
    }

    @Test fun correctCodeAnswerPassesAndAlternativesToo() {
        val q = StudyQuiz.parseQuestions(json)[0]
        assertTrue(StudyQuiz.evaluateCode(q, "def double(n):\n    return n * 2")!!.isCorrect)
        assertTrue(StudyQuiz.evaluateCode(q, "def double(n):\n    return n + n")!!.isCorrect)
        assertTrue(StudyQuiz.evaluateCode(q, "def double(x):\n    total = 0\n    for _ in range(2):\n        total += x\n    return total")!!.isCorrect)
    }

    @Test fun wrongCodeAnswerExplainsWhyAndAsksTheBoardToTeach() {
        val q = StudyQuiz.parseQuestions(json)[0]
        val wrong = "def double(n):\n    return n * 3"
        val r = StudyQuiz.evaluateCode(q, wrong)!!
        assertFalse(r.isCorrect)
        assertTrue(r.feedback, r.feedback.startsWith("Not quite"))
        assertTrue(r.clarifyQuestion.contains("return n * 3"))
        val broken = StudyQuiz.evaluateCode(q, "def double(n)\n    return n * 2")!!
        assertFalse(broken.isCorrect)
        assertTrue(broken.feedback.contains("SyntaxError"))
    }

    @Test fun infiniteLoopInAnswerIsStoppedSafely() {
        val q = StudyQuiz.parseQuestions(json)[0]
        val r = StudyQuiz.evaluateCode(q, "def double(n):\n    while True:\n        pass")!!
        assertFalse(r.isCorrect)
    }

    @Test fun nonExecutableOrNonCodeQuestionsFallBackToAiJudging() {
        val qs = StudyQuiz.parseQuestions(json)
        assertNull(StudyQuiz.evaluateCode(qs[1], "B) 3"))
        assertNull(StudyQuiz.evaluateCode(qs[0].copy(codeLang = "java"), "int double(int n) { return n * 2; }"))
        assertNull(StudyQuiz.evaluateLocal(qs[0], "def double(n): return n * 2"))
    }

    @Test fun quizPromptIsLessonSpecificAndAvoidsEarlierQuestions() {
        val p = StudyQuiz.generateSystemPrompt(StudyProfile(), coding = true, avoid = listOf("What is a function?"))
        assertTrue(p.contains("What is a function?"))
        assertTrue(p.contains("THIS lesson"))
        assertTrue(p.contains("Predict the output"))
        assertTrue(p.contains("tests"))
        assertFalse(StudyQuiz.generateSystemPrompt(StudyProfile()).contains("CODING LESSON"))
    }

    // ---- language follows the student ----
    @Test fun lessonLanguageIsForcedOnlyWhenSettingIsAuto() {
        assertEquals("Hinglish", ExplanationLanguage.forLesson("Auto", "python function samjhao"))
        assertEquals("Hindi", ExplanationLanguage.forLesson("auto", "पायथन फंक्शन समझाओ"))
        assertNull(ExplanationLanguage.forLesson("Auto", "Explain python functions"))
        assertNull(ExplanationLanguage.forLesson("Tamil", "python function samjhao"))
        assertNotNull(ExplanationLanguage.forLesson("", "java loop sikhao"))
    }
}
