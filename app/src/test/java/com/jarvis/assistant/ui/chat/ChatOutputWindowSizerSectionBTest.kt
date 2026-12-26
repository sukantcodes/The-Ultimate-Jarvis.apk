package com.jarvis.assistant.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatOutputWindowSizerSectionBTest {

    @Test
    fun outerPaddingFollowsFourEightDpGridAcrossBreakpoints() {
        assertEquals(8, ChatOutputWindowSizer.compute(320, 640).outerPadHDp)
        assertEquals(16, ChatOutputWindowSizer.compute(390, 844).outerPadHDp)
        assertEquals(24, ChatOutputWindowSizer.compute(600, 960).outerPadHDp)
        assertEquals(24, ChatOutputWindowSizer.compute(840, 1200).outerPadHDp)
    }

    @Test
    fun landscapeCapsStepsMaxHeightToLeaveMessageRoom() {
        val land = ChatOutputWindowSizer.compute(800, 360, imeVisible = false)
        assertTrue("steps max height should be <= 32% of 360dp (+floor), got ${land.stepsMaxHeightDp}", land.stepsMaxHeightDp <= 120)
        assertTrue("compactWelcome must be true on short landscape", land.compactWelcome)
    }

    @Test
    fun dockClearanceDropsWhenImeVisible() {
        assertEquals(86, ChatOutputWindowSizer.compute(390, 844, imeVisible = false).dockClearanceDp)
        assertEquals(8, ChatOutputWindowSizer.compute(390, 844, imeVisible = true).dockClearanceDp)
    }
}
