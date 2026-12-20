package com.jarvis.assistant.persona

import org.junit.Assert.assertEquals
import org.junit.Test

/** The picked colour theme must win: a stale "previous theme" must never replace it. */
class ThemeKeyChoiceTest {
    @Test fun thePickedThemeIsUsed() {
        for (key in listOf("clean_dark", "clean_light", "venom", "dark", "red", "sunset", "crystal", "custom")) {
            assertEquals(key, PersonaMode.chooseThemeKey(false, key, "clean_dark"))
        }
        assertEquals("red", PersonaMode.chooseThemeKey(false, "red", "sunset"))
    }

    @Test fun ultronKeepsHisAmberThemeWhileHeTalks() {
        assertEquals(PersonaMode.ULTRON_THEME_KEY, PersonaMode.chooseThemeKey(true, "red", "sunset"))
    }

    @Test fun aLeftoverUltronValueFallsBackToThePreviousTheme() {
        assertEquals("sunset", PersonaMode.chooseThemeKey(false, PersonaMode.ULTRON_THEME_KEY, "sunset"))
        assertEquals("sunset", PersonaMode.chooseThemeKey(false, "", "sunset"))
        assertEquals("sunset", PersonaMode.chooseThemeKey(false, null, "sunset"))
    }
}
