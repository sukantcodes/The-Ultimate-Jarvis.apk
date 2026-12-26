package com.jarvis.assistant.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesLayoutRulesTest {

    @Test
    fun contentPaddingMatches560dpTabletCapAndCompactPhoneRule() {
        assertEquals(14, UpdatesLayoutRules.contentHorizontalPaddingDp(320))
        assertEquals(20, UpdatesLayoutRules.contentHorizontalPaddingDp(390))
        assertEquals(120, UpdatesLayoutRules.contentHorizontalPaddingDp(800))
    }

    @Test
    fun buttonStackingActivatesOnSmallWidthOrLargeFontScale() {
        assertTrue(UpdatesLayoutRules.shouldStackHeroActions(320, 1.0f))
        assertTrue(UpdatesLayoutRules.shouldStackHeroActions(400, 1.3f))
        assertFalse(UpdatesLayoutRules.shouldStackHeroActions(390, 1.0f))

        assertTrue(UpdatesLayoutRules.shouldStackPopupButtons(320, 1.0f))
        assertTrue(UpdatesLayoutRules.shouldStackPopupButtons(390, 1.3f))
        assertFalse(UpdatesLayoutRules.shouldStackPopupButtons(390, 1.0f))
    }

    @Test
    fun popupAndOrbitShrinkResponsivelyOnLandscapeHeight() {
        assertEquals(56, UpdatesLayoutRules.popupOrbSizeDp(360))
        assertEquals(76, UpdatesLayoutRules.popupOrbSizeDp(844))
        assertEquals(21f, UpdatesLayoutRules.popupTitleSp(360), 0.01f)
        assertEquals(25f, UpdatesLayoutRules.popupTitleSp(844), 0.01f)

        assertTrue(UpdatesLayoutRules.orbitHeightDp(360, showSteps = false) <= 120)
        assertEquals(188, UpdatesLayoutRules.orbitHeightDp(844, showSteps = false))
        assertTrue(UpdatesLayoutRules.orbitHeightDp(360, showSteps = true) <= 132)
        assertEquals(244, UpdatesLayoutRules.orbitHeightDp(844, showSteps = true))
    }

    @Test
    fun popupCardWidthStaysWithinViewportAnd420dpCap() {
        assertEquals(288, UpdatesLayoutRules.popupCardWidthDp(320))
        assertEquals(358, UpdatesLayoutRules.popupCardWidthDp(390))
        assertEquals(420, UpdatesLayoutRules.popupCardWidthDp(800))
    }
}
