package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCodingSessionTest {

    @Test fun codecRoundTripsAllFields() {
        val s = LiveCodingSession(
            sessionId = "s1",
            originalRequest = "Explain Python functions",
            language = "Python",
            concept = "functions",
            mode = LiveCodingMode.EXAM,
            phase = LiveCodingPhase.CHALLENGE,
            studentCode = "def add(a,b):\n    return a+b\n",
            completedSegments = 3,
            challengeSolved = true
        )
        val restored = LiveCodingSessionCodec.fromJson(LiveCodingSessionCodec.toJson(s))
        assertNotNull(restored)
        assertEquals(s, restored)
    }

    @Test fun badJsonReturnsNull() {
        assertNull(LiveCodingSessionCodec.fromJson("not json"))
    }

    @Test fun storeTracksLatestAndById() {
        LiveCodingSessionStore.clear()
        val a = LiveCodingSession("a", "req a", "Python", "functions")
        val b = LiveCodingSession("b", "req b", "Java", "loops")
        LiveCodingSessionStore.save(a)
        LiveCodingSessionStore.save(b)
        assertEquals(2, LiveCodingSessionStore.size())
        assertEquals(b, LiveCodingSessionStore.latest())
        assertEquals(a, LiveCodingSessionStore.get("a"))
        LiveCodingSessionStore.clear()
        assertNull(LiveCodingSessionStore.latest())
    }

    @Test fun summaryMentionsConceptAndChallengeState() {
        val s = LiveCodingSession("s", "r", "Python", "functions", challengeSolved = false)
        assertTrue(s.summary().contains("functions"))
        assertTrue(s.summary().contains("not yet solved"))
    }
}
