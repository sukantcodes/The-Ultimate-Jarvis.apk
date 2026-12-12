package com.jarvis.assistant.ui.studyboard

import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.study.Ink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The dark board must be dark with light ink, the light board unchanged, and every text ink legible on its paper. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StudyPaletteThemeTest {

    private val textInks = listOf(Ink.INK, Ink.NOTE, Ink.RESULT, Ink.WARN, Ink.GOLD, Ink.VIOLET, Ink.TEAL, Ink.ROSE, Ink.ORANGE, Ink.BROWN)

    @After fun reset() = StudyPalette.setDark(false)

    @Test fun darkBoardIsDarkWithWhiteInk() {
        StudyPalette.setDark(true)
        assertTrue(StudyPalette.dark)
        assertTrue("paper is near black", ColorUtils.calculateLuminance(StudyPalette.PAPER) < 0.05)
        assertTrue("ink is near white", ColorUtils.calculateLuminance(StudyPalette.color(Ink.INK)) > 0.80)
        assertEquals(StudyPalette.PAPER, StudyPalette.color(Ink.PAPER))
    }

    @Test fun lightBoardKeepsDarkInkOnWhitePaper() {
        StudyPalette.setDark(false)
        assertEquals(0xFFFFFFFF.toInt(), StudyPalette.PAPER)
        assertTrue(ColorUtils.calculateLuminance(StudyPalette.color(Ink.INK)) < 0.05)
    }

    @Test fun everyTextInkIsLegibleOnItsPaper() {
        for (dark in listOf(true, false)) {
            StudyPalette.setDark(dark)
            for (ink in textInks) {
                val ratio = ColorUtils.calculateContrast(StudyPalette.color(ink), StudyPalette.PAPER)
                assertTrue("$ink on ${if (dark) "dark" else "light"} paper has contrast $ratio", ratio >= 4.5)
            }
        }
    }

    @Test fun accentStaysLegibleOnBothBoards() {
        for (dark in listOf(true, false)) {
            StudyPalette.setDark(dark)
            assertTrue(ColorUtils.calculateContrast(StudyPalette.color(Ink.ACCENT), StudyPalette.PAPER) >= 4.2)
        }
    }

    @Test fun codeEditorKeepsItsOwnDarkColoursOnEitherBoard() {
        for (dark in listOf(true, false)) {
            StudyPalette.setDark(dark)
            assertEquals(0xFF1E1E1E.toInt(), StudyPalette.color(Ink.CODE_BG))
            assertEquals(0xFF569CD6.toInt(), StudyPalette.color(Ink.CODE_KEYWORD))
        }
    }
}
