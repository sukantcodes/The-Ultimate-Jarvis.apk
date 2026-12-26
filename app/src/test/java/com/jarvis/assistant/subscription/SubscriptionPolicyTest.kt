package com.jarvis.assistant.subscription

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SubscriptionPolicyTest {

    @Test
    fun `normalizeActivationKey cleans whitespace and casing`() {
        assertEquals(
            "JRV-PRO-2345-6789-ABCD",
            SubscriptionPolicy.normalizeActivationKey("  jrv pro 2345-6789 abcd  ")
        )
        assertEquals(
            "JRV-PRO-2345-6789-ABCD",
            SubscriptionPolicy.normalizeActivationKey("23456789abcd")
        )
        assertNull(SubscriptionPolicy.normalizeActivationKey("JRV-PRO-0000-1111-IIII"))
        assertNull(SubscriptionPolicy.normalizeActivationKey("too-short"))
    }

    @Test
    fun `basic features are always unlocked on Free plan`() {
        val free = EntitlementSnapshot(planCode = PlanCode.FREE, isProActive = false)
        assertTrue(SubscriptionPolicy.hasFeature(free, "voice.core"))
        assertTrue(SubscriptionPolicy.hasFeature(free, "chat.basic"))
        assertTrue(SubscriptionPolicy.hasFeature(free, "phone.control"))
        assertTrue(SubscriptionPolicy.hasFeature(free, "ai.byok"))
        assertTrue(SubscriptionPolicy.hasFeature(free, "ui.core_themes"))
        assertFalse(SubscriptionPolicy.hasFeature(free, "ui.pro_cosmetics"))
    }

    @Test
    fun `permanent owner Pro account never expires`() {
        val owner = EntitlementSnapshot(
            planCode = PlanCode.PRO,
            isPermanent = true,
            isProActive = true,
            currentPeriodEndEpochMs = null
        )
        val evaluated = SubscriptionPolicy.evaluateSnapshot(owner, wallClockMs = Long.MAX_VALUE / 2, currentElapsedRealtimeMs = 1_000_000L)
        assertTrue(evaluated.isProActive)
        assertTrue(evaluated.isPermanent)
        assertEquals("PRO · LIFE", evaluated.badgeText())
    }

    @Test
    fun `clock tampering backward cannot extend expired Pro`() {
        val serverNow = 1_800_000_000_000L
        val snap = EntitlementSnapshot(
            planCode = PlanCode.PRO,
            status = EntitlementStatus.ACTIVE,
            isProActive = true,
            currentPeriodEndEpochMs = serverNow + 60_000L, // expires in 1 min
            serverTimeEpochMs = serverNow,
            syncedElapsedRealtimeMs = 10_000L,
            graceHours = 0
        )
        // Phone wall clock rolled back 30 days, but elapsedRealtime moved forward 2 minutes
        val rolledBackWall = serverNow - 30L * 86_400_000L
        val eval = SubscriptionPolicy.evaluateSnapshot(snap, rolledBackWall, currentElapsedRealtimeMs = 130_000L)
        assertFalse(eval.isProActive)
        assertEquals(EntitlementStatus.EXPIRED, eval.status)
    }

    @Test
    fun `grace period protects paying users briefly after expiry`() {
        val now = 1_800_000_000_000L
        val snap = EntitlementSnapshot(
            planCode = PlanCode.PRO,
            status = EntitlementStatus.ACTIVE,
            isProActive = true,
            currentPeriodEndEpochMs = now - 3_600_000L, // expired 1h ago
            graceHours = 72
        )
        val eval = SubscriptionPolicy.evaluateSnapshot(snap, now, 0L)
        assertTrue(eval.isProActive)
        assertEquals(EntitlementStatus.GRACE_PERIOD, eval.status)
        assertNotNull(eval.graceUntilEpochMs)
    }

    @Test
    fun `currency auto detection and savings math`() {
        assertEquals(CurrencyCode.INR, SubscriptionPolicy.detectCurrency(CurrencyCode.AUTO, Locale("en", "IN")))
        assertEquals(CurrencyCode.USD, SubscriptionPolicy.detectCurrency(CurrencyCode.AUTO, Locale.US))
        assertEquals(CurrencyCode.USD, SubscriptionPolicy.detectCurrency(CurrencyCode.USD, Locale("en", "IN")))
        assertEquals(37, SubscriptionPolicy.savingsPercent(19900, 149900))
    }
}
