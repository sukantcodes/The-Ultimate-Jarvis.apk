package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplanationSynchronizerTest {

    private fun twoSegmentLesson() = CodeLesson(
        language = "Python",
        concept = "functions",
        intro = "intro",
        segments = listOf(
            CodeSegment("def f():\n", "one two"),
            CodeSegment("    return 1\n", "three four")
        )
    )

    @Test fun explanationNeverStartsBeforeItsCode() {
        val events = ArrayList<ExplanationSynchronizer.Event>()
        val sync = ExplanationSynchronizer(twoSegmentLesson(), speed = 1f, voiceEnabled = false, msPerWord = 10)
        sync.onEvent = { events.add(it) }
        sync.start(0)
        var t = 0L
        while (!sync.isFinished && t < 100_000) {
            sync.update(t)
            t += 5
        }
        assertTrue("lesson should finish", sync.isFinished)
        // For every ExplanationStarted(i), a CodeCompleted(i) must appear earlier in the stream.
        events.forEachIndexed { idx, e ->
            if (e is ExplanationSynchronizer.Event.ExplanationStarted) {
                val codeDoneBefore = events.take(idx).any {
                    it is ExplanationSynchronizer.Event.CodeCompleted && it.index == e.index
                }
                assertTrue("code of segment ${e.index} must be written before its explanation", codeDoneBefore)
            }
        }
    }

    @Test fun emitsCompletionAndOrdersSegments() {
        val events = ArrayList<ExplanationSynchronizer.Event>()
        val sync = ExplanationSynchronizer(twoSegmentLesson(), speed = 2f, voiceEnabled = false, msPerWord = 5)
        sync.onEvent = { events.add(it) }
        sync.start(0)
        var t = 0L
        while (!sync.isFinished && t < 100_000) {
            sync.update(t); t += 5
        }
        val completed = events.filterIsInstance<ExplanationSynchronizer.Event.SegmentCompleted>().map { it.index }
        assertEquals(listOf(0, 1), completed)
        assertTrue(events.last() is ExplanationSynchronizer.Event.LessonCompleted)
    }

    @Test fun voiceGatesTheNextSegment() {
        val sync = ExplanationSynchronizer(twoSegmentLesson(), speed = 4f, voiceEnabled = true)
        val events = ArrayList<ExplanationSynchronizer.Event>()
        sync.onEvent = { events.add(it) }
        sync.start(0)
        // Advance well past the writing time of segment 0.
        for (t in 0..5000 step 5) sync.update(t.toLong())
        assertTrue(events.any { it is ExplanationSynchronizer.Event.ExplanationStarted && it.index == 0 })
        assertFalse("must wait for the voice to finish",
            events.any { it is ExplanationSynchronizer.Event.SegmentCompleted && it.index == 0 })
        // Voice reports it finished; the machine should move on.
        sync.notifyExplanationFinished()
        for (t in 5000..10000 step 5) sync.update(t.toLong())
        assertTrue(events.any { it is ExplanationSynchronizer.Event.SegmentCompleted && it.index == 0 })
    }

    @Test fun emptyLessonCompletesImmediately() {
        val sync = ExplanationSynchronizer(
            CodeLesson("Python", "x", "", emptyList()), voiceEnabled = false
        )
        var completed = false
        sync.onEvent = { if (it is ExplanationSynchronizer.Event.LessonCompleted) completed = true }
        sync.start(0)
        assertTrue(completed)
        assertTrue(sync.isFinished)
    }
}
