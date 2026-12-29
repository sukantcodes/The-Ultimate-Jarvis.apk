package com.jarvis.assistant.background

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundStartGuardTest {
    @Test
    fun stopBeforeForegroundIsDeferred() {
        val s = PendingForegroundStarts()
        s.starting("a")
        assertFalse(s.requestStop("a"))
        assertTrue(s.promoted("a"))
        assertTrue(s.requestStop("a"))
    }

    @Test
    fun waitsForEveryQueuedStart() {
        val s = PendingForegroundStarts()
        s.starting("a"); s.starting("a")
        s.requestStop("a")
        assertFalse(s.promoted("a"))
        assertTrue(s.promoted("a"))
    }

    @Test
    fun aNewStartCancelsAnOlderStopAndFailedStartsDoNotBlock() {
        val s = PendingForegroundStarts()
        s.starting("a"); s.requestStop("a"); s.starting("a")
        assertFalse(s.promoted("a"))
        assertFalse(s.promoted("a"))
        s.starting("b"); s.startFailed("b")
        assertTrue(s.requestStop("b"))
    }
}
