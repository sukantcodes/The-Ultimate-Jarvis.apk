package com.jarvis.assistant.selfimprove

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObservationLogTest {
    private var stored: String? = null
    private var now = 1_000L
    private var next = 0
    private fun newLog() = ObservationLog({ stored }, { stored = it }, { now }, { "id${next++}" })

    @Test fun startsEmpty() {
        assertTrue(newLog().list().isEmpty())
    }

    @Test fun addsAndListsNewestFirst() {
        val log = newLog()
        log.add("tool:a", "first problem happened")
        now = 2_000L
        log.add("tool:b", "second problem happened")
        assertEquals(listOf("second problem happened", "first problem happened"), log.list().map { it.text })
    }

    @Test fun sameProblemFromSameSourceRaisesTheCounterInsteadOfDuplicating() {
        val log = newLog()
        log.add("tool:a", "the search tool timed out")
        now = 5_000L
        val again = log.add("tool:a", "the search tool timed out")
        assertEquals(1, log.list().size)
        assertEquals(2, again?.count)
        assertEquals(1_000L, again?.firstSeen)
        assertEquals(5_000L, again?.lastSeen)
    }

    @Test fun sameTextFromAnotherSourceIsSeparate() {
        val log = newLog()
        log.add("tool:a", "something went wrong here")
        log.add("tool:b", "something went wrong here")
        assertEquals(2, log.list().size)
    }

    @Test fun tooShortNotesAreIgnored() {
        assertNull(newLog().add("jarvis", "oops"))
    }

    @Test fun textIsCleanedAndCapped() {
        val log = newLog()
        val saved = log.add("jarvis", "line one\u0000\n   line   two " + "x".repeat(500))
        assertNotNull(saved)
        assertTrue(saved!!.text.startsWith("line one line two"))
        assertFalse(saved.text.contains('\u0000'))
        assertEquals(ObservationLog.MAX_TEXT, saved.text.length)
    }

    @Test fun keepsOnlyTheNewestEntries() {
        val log = newLog()
        repeat(ObservationLog.MAX_ITEMS + 5) { i ->
            now = 1_000L + i
            log.add("jarvis", "distinct problem number $i")
        }
        val all = log.list()
        assertEquals(ObservationLog.MAX_ITEMS, all.size)
        assertEquals("distinct problem number ${ObservationLog.MAX_ITEMS + 4}", all.first().text)
        assertFalse(all.any { it.text == "distinct problem number 0" })
    }

    @Test fun dismissRemovesOnlyThatNote() {
        val log = newLog()
        val a = log.add("jarvis", "problem alpha is here")!!
        log.add("jarvis", "problem beta is here")
        assertTrue(log.dismiss(a.id))
        assertEquals(listOf("problem beta is here"), log.list().map { it.text })
        assertFalse(log.dismiss("missing"))
    }

    @Test fun survivesAReloadFromStorage() {
        newLog().add("jarvis", "persisted problem text")
        assertEquals(1, newLog().list().size)
    }

    @Test fun corruptStorageIsTreatedAsEmptyNotACrash() {
        stored = "{this is not json"
        assertTrue(newLog().list().isEmpty())
        assertNotNull(newLog().add("jarvis", "a fresh note after corruption"))
    }
}
