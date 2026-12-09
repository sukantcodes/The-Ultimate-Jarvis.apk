package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartHintEngineTest {

    @Test fun revealsHintsOneByOneThenHoldsAtLast() {
        val h = SmartHintEngine(listOf("a", "b", "c"))
        assertTrue(h.hasMore)
        assertEquals("a", h.next())
        assertEquals("b", h.next())
        assertEquals("c", h.next())
        assertFalse(h.hasMore)
        assertEquals("c", h.next())
        assertEquals(3, h.revealedCount)
        assertEquals(listOf("a", "b", "c"), h.revealed())
    }

    @Test fun emptyHintsReturnNull() {
        val h = SmartHintEngine(emptyList())
        assertNull(h.next())
        assertFalse(h.hasMore)
    }

    @Test fun resetReplaysFromStart() {
        val h = SmartHintEngine(listOf("x", "y"))
        h.next(); h.next()
        h.reset()
        assertEquals(0, h.revealedCount)
        assertEquals("x", h.next())
    }
}
