package com.jarvis.assistant.dsh

import com.jarvis.assistant.provider.ChatWorkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DshTaskProfileTest {
    @Test
    fun simpleLandingPageGetsFastBudget() {
        val p = DshTaskProfile.classify("create a simple landing page for my cafe", ChatWorkMode.DEVELOP)
        assertEquals(DshTier.SIMPLE, p.tier)
        assertTrue(p.timeoutMs <= 5 * 60_000L)
        assertTrue(p.directive.contains("ONE self-contained index.html"))
    }

    @Test
    fun complexProjectGetsMoreTimeButNeverAnHour() {
        val p = DshTaskProfile.classify("build a full stack e-commerce site with database and authentication", ChatWorkMode.DEVELOP)
        assertEquals(DshTier.COMPLEX, p.tier)
        assertTrue(p.timeoutMs < 60 * 60_000L)
    }

    @Test
    fun askModeIsAnswerOnly() {
        val p = DshTaskProfile.classify("what is a closure?", ChatWorkMode.ASK)
        assertEquals(DshTier.SIMPLE, p.tier)
        assertTrue(p.directive.contains("No tools"))
    }
}
