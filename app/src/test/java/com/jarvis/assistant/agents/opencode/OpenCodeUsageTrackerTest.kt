package com.jarvis.assistant.agents.opencode

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeUsageTrackerTest {

    @Test
    fun parseSnapshotInitializesNewUserAtZeroAndTracksLimits() {
        val json = JsonParser.parseString(
            """{"user_id":"user-a","requests_used":0,"daily_requests_used":0,"daily_limit":100,"monthly_limit":500,"tokens_input":0,"tokens_output":0}"""
        ).asJsonObject
        val snap = OpenCodeUsageTracker.parseSnapshot(json, "user-a")
        assertEquals("user-a", snap.userId)
        assertEquals(0L, snap.requestsUsed)
        assertEquals(0L, snap.dailyRequestsUsed)
        assertEquals(100L, snap.remainingDaily)
        assertEquals(500L, snap.remainingMonthly)
        assertFalse(snap.isExhausted)
        assertEquals("0/100 today", snap.compactLabel())
    }

    @Test
    fun parseSnapshotDetectsExhaustedQuotaAndIsolatesNegativeValues() {
        val json = JsonParser.parseString(
            """{"user_id":"user-b","requests_used":42,"daily_requests_used":100,"daily_limit":100,"monthly_limit":500,"tokens_input":-5,"tokens_output":120}"""
        ).asJsonObject
        val snap = OpenCodeUsageTracker.parseSnapshot(json, "user-b")
        assertEquals(0L, snap.tokensInput)
        assertEquals(0L, snap.remainingDaily)
        assertEquals(458L, snap.remainingMonthly)
        assertTrue(snap.isExhausted)
    }

    @Test
    fun syncActiveUserClearsCachedSnapshotOnSignOutOrSwitch() {
        val tracker = OpenCodeUsageTracker(context = null)
        tracker.syncActiveUser("user-a")
        assertNull(tracker.snapshot.value)
        tracker.syncActiveUser("user-b")
        assertNull(tracker.snapshot.value)
        tracker.syncActiveUser(null)
        assertNull(tracker.snapshot.value)
    }
}
