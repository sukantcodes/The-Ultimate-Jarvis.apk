package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingCodeEngineTest {

    @Test fun emptyTextRevealsNothing() {
        val e = StreamingCodeEngine("")
        assertEquals(0, e.totalDurationMs)
        assertEquals(0, e.visibleCharsAt(0))
        assertEquals(0, e.visibleCharsAt(10_000))
        assertEquals("", e.visibleTextAt(10_000))
    }

    @Test fun nothingVisibleAtTimeZero() {
        val e = StreamingCodeEngine("print(x)")
        assertEquals(0, e.visibleCharsAt(0))
    }

    @Test fun fullyVisibleAfterTotalDuration() {
        val code = "def greet(name):\n    return name\n"
        val e = StreamingCodeEngine(code)
        assertEquals(code.length, e.visibleCharsAt(e.totalDurationMs.toLong()))
        assertEquals(code, e.visibleTextAt(e.totalDurationMs.toLong()))
    }

    @Test fun revealIsMonotonic() {
        val e = StreamingCodeEngine("for i in range(3):\n    print(i)\n")
        var prev = 0
        var t = 0L
        while (t <= e.totalDurationMs + 50) {
            val v = e.visibleCharsAt(t)
            assertTrue("reveal count must not go backwards", v >= prev)
            prev = v
            t += 7
        }
        assertEquals(e.visibleCharsAt(e.totalDurationMs.toLong()), prev.coerceAtMost(prev))
    }

    @Test fun higherSpeedFinishesSooner() {
        val e = StreamingCodeEngine("x = 1 + 2 + 3\n")
        assertEquals(e.totalDurationMs, e.durationAt(1f))
        assertTrue(e.durationAt(2f) < e.durationAt(1f))
    }

    @Test fun timeForCharCountMatchesSchedule() {
        val code = "abc\n"
        val e = StreamingCodeEngine(code)
        assertEquals(e.totalDurationMs, e.timeForCharCount(code.length))
        assertEquals(0, e.timeForCharCount(0))
    }
}
