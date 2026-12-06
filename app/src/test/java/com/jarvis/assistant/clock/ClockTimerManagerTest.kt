package com.jarvis.assistant.clock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockTimerManagerTest {

    @Test
    fun formatDurationHandlesSecondsMinutesAndHours() {
        assertEquals("00:00", ClockTimerManager.formatDuration(0L))
        assertEquals("00:01", ClockTimerManager.formatDuration(500L))
        assertEquals("05:00", ClockTimerManager.formatDuration(300_000L))
        assertEquals("1:05:09", ClockTimerManager.formatDuration(3_909_000L))
    }

    @Test
    fun formatStopwatchFormatsCentisecondsAccurately() {
        assertEquals("00:00.00", ClockTimerManager.formatStopwatch(0L))
        assertEquals("00:01.25", ClockTimerManager.formatStopwatch(1_250L))
        assertEquals("12:34.56", ClockTimerManager.formatStopwatch((12 * 60 + 34) * 1000L + 560L))
        assertEquals("1:00:00.09", ClockTimerManager.formatStopwatch(3_600_090L))
    }

    @Test
    fun availableWorldZonesHaveUniqueIdsAndReadableCities() {
        val ids = ClockTimerManager.AVAILABLE_ZONES.map { it.zoneId }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ClockTimerManager.cityNameFor("America/New_York") == "New York")
        assertTrue(ClockTimerManager.cityNameFor("Pacific/Honolulu") == "Honolulu")
    }
}
