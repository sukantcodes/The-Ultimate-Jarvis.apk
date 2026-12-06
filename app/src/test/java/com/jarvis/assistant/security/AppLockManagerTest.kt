package com.jarvis.assistant.security

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppLockManagerTest {

    @Test
    fun passcodeHashingCooldownAndBackgroundRelockPreventBypass() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        var now = 1_000_000L
        val mgr = AppLockManager(ctx) { now }
        mgr.clearPasscode()

        assertTrue(mgr.setPasscode("7894"))
        assertTrue(mgr.hasPasscode())
        mgr.isAppLockEnabled = true
        mgr.lockOnBackground = true
        mgr.lockTimeoutSeconds = 30

        // Must require lock on fresh session
        assertTrue(mgr.shouldRequireUnlock("MainActivity", now))
        assertTrue(mgr.shouldRequireUnlock("GalleryActivity", now))
        // AppLockActivity itself is exempt so lock gate can display
        assertFalse(mgr.shouldRequireUnlock("AppLockActivity", now))

        // Wrong PIN accumulates cooldown at 5 failures
        repeat(4) { assertFalse(mgr.verifyPasscode("0000", now)) }
        assertEquals(0L, mgr.cooldownRemainingMs(now))
        assertFalse(mgr.verifyPasscode("0000", now)) // 5th failure
        assertTrue(mgr.cooldownRemainingMs(now) > 0L)

        // During cooldown even correct PIN is blocked cleanly
        assertFalse(mgr.verifyPasscode("7894", now + 5_000L))

        // After cooldown elapses, correct PIN unlocks
        now += AppLockManager.COOLDOWN_MS + 100L
        assertTrue(mgr.verifyPasscode("7894", now))
        assertFalse(mgr.shouldRequireUnlock("ChatFragmentHostActivity", now))

        // Background < 30s keeps unlocked; >= 30s forces relock across all entrypoints (notifications/deep links)
        mgr.onAppBackgrounded(now)
        assertFalse(mgr.shouldRequireUnlock("MainActivity", now + 10_000L))
        mgr.onAppBackgrounded(now)
        assertTrue(mgr.shouldRequireUnlock("GalleryActivity", now + 35_000L))
    }
}
