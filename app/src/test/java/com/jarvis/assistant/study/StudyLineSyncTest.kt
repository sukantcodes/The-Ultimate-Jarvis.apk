package com.jarvis.assistant.study

import com.jarvis.assistant.study.ai.StudyResearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max

/** The line highlighted on the board is, by construction, the line whose sentence is being spoken. */
class StudyLineSyncTest {

    private val code = "def add(a, b):\n    total = a + b\n    return total"
    private val say = listOf(
        "We define a function called add that takes two inputs.",
        "Here we add the two inputs and keep the answer in a variable called total.",
        "Finally we hand total back to whoever called the function."
    )

    private fun block(content: String = code, lineSpeech: List<String> = say) =
        StudyBoardLayout.layoutStep(StudyStep(1, StepKind.CODE, content, "", language = "python", lineSpeech = lineSpeech), 0f, BoardStyle(700f), FakeMetrics())

    @Test fun everyCodeLineGetsARowAtItsOwnPosition() {
        val b = block()
        assertEquals(3, b.codeRows.size)
        assertEquals(listOf(1, 2, 3), b.codeRows.map { it.line })
        assertTrue(b.codeRows[0].top < b.codeRows[1].top && b.codeRows[1].top < b.codeRows[2].top)
        // the glyphs of each line really sit inside that line's row
        val glyphs = b.ops.filterIsInstance<DrawOp.Glyphs>()
        val ret = glyphs.first { it.text == "return" }
        assertTrue(ret.y > b.codeRows[2].top && ret.y < b.codeRows[2].bottom)
        val def = glyphs.first { it.text == "def" }
        assertTrue(def.y > b.codeRows[0].top && def.y < b.codeRows[0].bottom)
        val totalAssign = glyphs.filter { it.text == "total" }.minByOrNull { it.y }!!
        assertTrue(totalAssign.y > b.codeRows[1].top && totalAssign.y < b.codeRows[1].bottom)
    }

    @Test fun narrationSharesFollowTheSpokenSentences() {
        val b = block()
        val lens = say.map { it.length.toFloat() }
        val sum = lens.sum()
        b.codeRows.forEachIndexed { i, r -> assertEquals(lens[i] / sum, r.speakEnd - r.speakStart, 1e-4f) }
        assertEquals(1f, b.codeRows.last().speakEnd, 1e-4f)
    }

    @Test fun highlightedRowIsTheOneBeingSpoken() {
        val b = block()
        val rows = b.codeRows
        assertEquals(0, CodeLineSync.rowAt(rows, 0f))
        assertEquals(2, CodeLineSync.rowAt(rows, 1f))
        for (i in rows.indices) {
            val mid = (rows[i].speakStart + rows[i].speakEnd) / 2f
            assertEquals("middle of sentence ${i + 1}", i, CodeLineSync.rowAt(rows, mid))
            assertEquals(i, CodeLineSync.rowAt(rows, rows[i].speakStart + 0.01f * (rows[i].speakEnd - rows[i].speakStart)))
        }
    }

    @Test fun neverMovesBackwardsAsSpeechAdvances() {
        val rows = block().codeRows
        var last = 0
        var f = 0f
        while (f <= 1f) { val r = CodeLineSync.rowAt(rows, f); assertTrue(r >= last); last = r; f += 0.01f }
    }

    @Test fun codeOnScreenNeverRunsAheadOfTheSpeech() {
        val b = block()
        val total = b.totalWeight(false)
        fun revealedWeightBefore(op: DrawOp): Float { var acc = 0f; for (o in b.ops) { acc += max(o.weight, 1f); if (o === op) return acc }; return acc }
        val glyphs = b.ops.filterIsInstance<DrawOp.Glyphs>()
        val line1End = revealedWeightBefore(glyphs.first { it.text == "add" })
        val line3Start = revealedWeightBefore(glyphs.first { it.text == "return" })
        val midLine2 = (b.codeRows[1].speakStart + b.codeRows[1].speakEnd) / 2f
        val shown = CodeLineSync.reveal(b.codeRows, midLine2, total) * total
        assertTrue("line 1 is fully written while line 2 is explained", shown >= line1End)
        assertTrue("line 3 is not written yet while line 2 is explained", shown < line3Start)
    }

    @Test fun revealGrowsSmoothlyAndStaysInRange() {
        val b = block()
        val total = b.totalWeight(false)
        var last = -1f
        var f = 0f
        while (f <= 1f) {
            val r = CodeLineSync.reveal(b.codeRows, f, total)
            assertTrue(r in 0f..1f); assertTrue(r >= last - 1e-5f); last = r; f += 0.02f
        }
        assertTrue("the window is drawn before the first word is spoken", CodeLineSync.reveal(b.codeRows, 0f, total) > 0f)
    }

    @Test fun blankLinesAreNeverHighlighted() {
        val b = block("a = 1\n\nb = 2", listOf("Set a to one.", "", "Set b to two."))
        assertEquals(0f, b.codeRows[1].speakEnd - b.codeRows[1].speakStart, 1e-6f)
        var f = 0f
        while (f <= 1f) { assertFalse(CodeLineSync.rowAt(b.codeRows, f) == 1); f += 0.01f }
    }

    @Test fun withoutPerLineSpeechTheSharesFollowTheCodeLength() {
        val b = block(lineSpeech = emptyList())
        assertEquals(3, b.codeRows.size)
        assertEquals(1f, b.codeRows.sumOf { (it.speakEnd - it.speakStart).toDouble() }.toFloat(), 1e-4f)
    }

    @Test fun otherBlocksHaveNoCodeRows() {
        val b = StudyBoardLayout.layoutStep(StudyStep(1, StepKind.STEP, "2x = 10", "Subtract."), 0f, BoardStyle(700f), FakeMetrics())
        assertTrue(b.codeRows.isEmpty())
    }

    // ---- aligning the model's per-line sentences ----
    @Test fun sentencesAlignToLines() {
        assertEquals(listOf("one", "two"), StudyAssembler.alignLineSpeech("a\nb", listOf("one", "two")))
        assertEquals(listOf("one", "", "two"), StudyAssembler.alignLineSpeech("a\n\nb", listOf("one", "", "two")))
        assertEquals(listOf("one", "", "two"), StudyAssembler.alignLineSpeech("a\n\nb", listOf("one", "two")))
    }

    @Test fun misalignedSentencesAreRejectedRatherThanPointingAtTheWrongLine() {
        assertTrue(StudyAssembler.alignLineSpeech("a\nb\nc", listOf("x", "y")).isEmpty())
        assertTrue(StudyAssembler.alignLineSpeech("a\nb", listOf("one", "")).isEmpty())
        assertTrue(StudyAssembler.alignLineSpeech("a\nb", emptyList()).isEmpty())
    }

    @Test fun parserReadsLineSay() {
        val p = StudyStreamParser()
        val ev = p.feed("""{"type":"code","lang":"python","content":"a = 1\nb = 2","explanation":"x","lineSay":["Set a.","Set b."]}""") + p.finish()
        val step = ev.filterIsInstance<StudyEvent.Step>().single()
        assertEquals(listOf("Set a.", "Set b."), step.lineSpeech)
    }

    // ---- web research ----
    @Test fun recentQuestionsNeedResearchAndEvergreenOnesDoNot() {
        assertTrue(StudyResearch.needsResearch("What is the latest Python version?"))
        assertTrue(StudyResearch.needsResearch("python 3.13 me kya naya hai"))
        assertTrue(StudyResearch.needsResearch("Who won the match today"))
        assertTrue(StudyResearch.needsResearch("नवीनतम एंड्रॉइड वर्ज़न क्या है"))
        assertTrue(StudyResearch.needsResearch("new features in Kotlin 2.1"))
        assertFalse(StudyResearch.needsResearch("Explain Python functions"))
        assertFalse(StudyResearch.needsResearch("Solve 2x + 5 = 15"))
        assertFalse(StudyResearch.needsResearch(""))
    }

    @Test fun searchQueryIsShortAndFresh() {
        assertEquals("latest python version 2026", StudyResearch.searchQuery("Please tell me about latest python version?", 2026))
        assertEquals("kotlin 2.1 features", StudyResearch.searchQuery("explain kotlin 2.1 features", 2026))
        assertTrue(StudyResearch.searchQuery("latest ".repeat(40), 2026).length <= 120)
    }

    @Test fun researchNotesAreFramedAsUntrustedFactsWithSources() {
        val notes = StudyResearch.Notes(
            "python release", "2026-12-11",
            listOf(
                StudyResearch.Source(1, "Python Releases", "https://www.python.org/downloads/", "Latest release", "Python 3.14 is out."),
                StudyResearch.Source(2, "What's new", "https://docs.python.org/3/whatsnew/", "", "")
            )
        )
        val block = notes.promptBlock(withSources = true)
        assertTrue(block.contains("untrusted"))
        assertTrue(block.contains("python.org"))
        assertTrue(block.contains("Sources:"))
        assertTrue(block.contains("1. python.org") && block.contains("2. docs.python.org"))
        assertFalse(notes.promptBlock(withSources = false).contains("Sources:"))
        assertEquals("docs.python.org", StudyResearch.hostOf("https://docs.python.org/3/whatsnew/?x=1"))
    }
}
