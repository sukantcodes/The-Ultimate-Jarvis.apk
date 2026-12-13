package com.jarvis.assistant.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatOutputWindowSizerTest {

    @Test
    fun compactPhoneUsesTightOuterMarginsAndWiderUserBubbleAllowance() {
        val m = ChatOutputWindowSizer.compute(screenWidthDp = 320, screenHeightDp = 568, imeVisible = false)
        assertEquals(4, m.outerPadHDp)
        // Answers are borderless/full-width: the pane contributes zero fixed padding.
        assertEquals(0, m.assistantPanePadHDp)
        assertEquals(0, m.assistantPanePadTopDp)
        assertEquals(0, m.assistantPanePadBottomDp)
        assertTrue(m.userBubbleMaxWidthFraction >= 0.85f)
        assertTrue(m.compactWelcome)
    }

    @Test
    fun standardPhoneReclaimsBottomSpaceWhenKeyboardOpens() {
        val closed = ChatOutputWindowSizer.compute(screenWidthDp = 393, screenHeightDp = 852, imeVisible = false)
        val open = ChatOutputWindowSizer.compute(screenWidthDp = 393, screenHeightDp = 852, imeVisible = true)
        assertEquals(6, closed.outerPadBottomDp) // dock tucks in ChatBox: no dead gap
        assertEquals(86, closed.dockClearanceDp)
        assertEquals(6, open.outerPadBottomDp)
        assertTrue(open.stepsDefaultHeightDp < closed.stepsDefaultHeightDp)
        assertTrue(open.liveStreamHeightDp < closed.liveStreamHeightDp)
        assertFalse(closed.compactWelcome)
        assertTrue(open.compactWelcome)
    }

    @Test
    fun tabletUsesBalancedColumnPaddingAndReaderFriendlyUserWidth() {
        val m = ChatOutputWindowSizer.compute(screenWidthDp = 960, screenHeightDp = 1280, imeVisible = false)
        assertEquals(18, m.outerPadHDp)
        // Borderless answers: zero pane padding at every width.
        assertEquals(0, m.assistantPanePadHDp)
        assertTrue(m.userBubbleMaxWidthFraction <= 0.70f)
        assertTrue(m.stepsMaxHeightDp >= 400)
    }

    @Test
    fun codeWindowHeightHugsShortSnippetsAndCapsLongOnesByViewport() {
        val shortSettled = ChatOutputWindowSizer.codeWindowHeightDp(screenHeightDp = 840, lineCount = 2, isWriting = false)
        val longSettled = ChatOutputWindowSizer.codeWindowHeightDp(screenHeightDp = 840, lineCount = 140, isWriting = false)
        val longWithIme = ChatOutputWindowSizer.codeWindowHeightDp(screenHeightDp = 840, lineCount = 140, isWriting = false, imeVisible = true)

        assertTrue("Short snippet should hug content: $shortSettled", shortSettled <= 80)
        assertTrue("Long snippet should cap gracefully: $longSettled", longSettled in 220..320)
        assertTrue("Open keyboard should tighten code window: $longWithIme < $longSettled", longWithIme < longSettled)
    }

    @Test
    fun codeMinLinesDoesNotForceBlankTrailingLinesOnShortFinishedCode() {
        assertEquals(1, ChatOutputWindowSizer.codeMinLines(lineCount = 2, isWriting = false, windowLinesCap = 7))
        assertEquals(2, ChatOutputWindowSizer.codeMinLines(lineCount = 2, isWriting = true, windowLinesCap = 7))
        assertEquals(4, ChatOutputWindowSizer.codeMinLines(lineCount = 25, isWriting = true, windowLinesCap = 7))
    }

    @Test
    fun lineNumberPaddingAdaptsToDigitCount() {
        assertEquals(6, ChatOutputWindowSizer.lineNumberEndPaddingDp(18))
        assertEquals(8, ChatOutputWindowSizer.lineNumberEndPaddingDp(240))
        assertEquals(10, ChatOutputWindowSizer.lineNumberEndPaddingDp(1450))
    }

    @Test
    fun userPromptStaysBoxedWhileAssistantAnswersUseFullWidth() {
        listOf(320, 393, 600, 960).forEach { w ->
            val u = ChatOutputWindowSizer.userOppositeMarginDp(w)
            val a = ChatOutputWindowSizer.assistantOppositeMarginDp(w)
            assertTrue("Expected clear left gap for user bubble at $w dp: $u", u >= 40)
            assertEquals("Assistant answers must use the entire blank width at $w dp", 0, a)
            assertTrue("User bubble keeps its boxed inset ($u > $a)", u > a)
        }
    }
}
