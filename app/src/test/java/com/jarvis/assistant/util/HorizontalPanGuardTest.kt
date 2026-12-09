package com.jarvis.assistant.util

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class HorizontalPanGuardTest {

    @After
    fun tearDown() {
        // Guard is a process-wide object; never leak a held claim into another test.
        HorizontalPanGuard.release()
    }

    @Test
    fun not_held_before_any_claim() {
        assertFalse(HorizontalPanGuard.isHeld())
    }

    @Test
    fun held_immediately_after_claim() {
        HorizontalPanGuard.claim()
        assertTrue(HorizontalPanGuard.isHeld())
    }

    @Test
    fun release_clears_the_claim() {
        HorizontalPanGuard.claim()
        HorizontalPanGuard.release()
        assertFalse(HorizontalPanGuard.isHeld())
    }

    @Test
    fun claim_self_expires_so_a_dropped_cancel_cannot_block_the_drawer_forever() {
        HorizontalPanGuard.claim()
        assertTrue(HorizontalPanGuard.isHeld())
        Shadows.shadowOf(android.os.SystemClock::class.java)
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_500))
        assertFalse(HorizontalPanGuard.isHeld())
    }

    @Test
    fun a_fresh_claim_after_expiry_is_held_again() {
        HorizontalPanGuard.claim()
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_500))
        assertFalse(HorizontalPanGuard.isHeld())
        HorizontalPanGuard.claim()
        assertTrue(HorizontalPanGuard.isHeld())
    }
}
