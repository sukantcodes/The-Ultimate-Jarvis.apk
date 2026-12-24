package com.jarvis.assistant.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for PetAnimationManager (Pet-Animations-Guide.txt):
 * - Default colour is Red.
 * - Direct English/Hinglish/Devanagari colour commands work instantly.
 * - Unsupported colours report the 3 valid colours honestly.
 * - Ordinary sentences mentioning colours are ignored (no false positives).
 * - Grief/death messages block Dance/Milestone celebrations.
 * - Resource fallback mappings cover Blue/Red Notes->Working and Music->Idle.
 */
class PetAnimationManagerTest {

    @Test
    fun `default pet colour is RED`() {
        assertEquals(PetAnimationManager.PetColour.RED, PetAnimationManager.PetColour.DEFAULT)
        assertEquals(PetAnimationManager.PetColour.RED, PetAnimationManager.PetColour.fromId(null))
        assertEquals(PetAnimationManager.PetColour.RED, PetAnimationManager.PetColour.fromId("unknown"))
        assertEquals(PetAnimationManager.PetColour.POWDER_BLUE, PetAnimationManager.PetColour.fromId("blue"))
        assertEquals(PetAnimationManager.PetColour.BEIGE, PetAnimationManager.PetColour.fromId("beige"))
    }

    @Test
    fun `chat and voice pet colour commands match Red Powder Blue and Beige`() {
        val blue = PetAnimationManager.parseColourCommand("pet blue kar do") as? PetAnimationManager.ColourCommand.Matched
        assertNotNull(blue)
        assertEquals(PetAnimationManager.PetColour.POWDER_BLUE, blue!!.colour)
        assertTrue(blue.replyText.contains("Powder Blue"))

        val red = PetAnimationManager.parseColourCommand("pet ka colour red karo") as? PetAnimationManager.ColourCommand.Matched
        assertNotNull(red)
        assertEquals(PetAnimationManager.PetColour.RED, red!!.colour)

        val beige = PetAnimationManager.parseColourCommand("beige pet lagao") as? PetAnimationManager.ColourCommand.Matched
        assertNotNull(beige)
        assertEquals(PetAnimationManager.PetColour.BEIGE, beige!!.colour)

        val hiBlue = PetAnimationManager.parseColourCommand("पेट नीला कर दो") as? PetAnimationManager.ColourCommand.Matched
        assertNotNull(hiBlue)
        assertEquals(PetAnimationManager.PetColour.POWDER_BLUE, hiBlue!!.colour)
    }

    @Test
    fun `unsupported pet colour returns honest list of 3 valid colours`() {
        val res = PetAnimationManager.parseColourCommand("pet green kar do") as? PetAnimationManager.ColourCommand.Unsupported
        assertNotNull(res)
        assertTrue(res!!.replyText.contains("Red"))
        assertTrue(res.replyText.contains("Powder Blue"))
        assertTrue(res.replyText.contains("Beige"))
    }

    @Test
    fun `ordinary sentences with colours are not treated as pet commands`() {
        assertNull(PetAnimationManager.parseColourCommand("create a red button in CSS"))
        assertNull(PetAnimationManager.parseColourCommand("blue sky wallpaper image banao"))
        assertNull(PetAnimationManager.parseColourCommand("make a beige card design"))
    }

    @Test
    fun `grief messages block celebration dance and milestone`() {
        assertTrue(PetAnimationManager.shouldBlockCelebration("mera death ho gaya"))
        assertTrue(PetAnimationManager.shouldBlockCelebration("मेरा देहांत हो गया"))
        assertFalse(PetAnimationManager.shouldBlockCelebration("aaj maine match jeet liya"))
    }

    @Test
    fun `fallback resource map uses Working for Notes and Idle for Music on Red and Blue`() {
        assertEquals(
            PetAnimationManager.resFor(JollyPetView.State.WORKING, false, PetAnimationManager.PetColour.RED),
            PetAnimationManager.resFor(JollyPetView.State.TAKING_NOTES, false, PetAnimationManager.PetColour.RED)
        )
        assertEquals(
            PetAnimationManager.resFor(JollyPetView.State.IDLE, true, PetAnimationManager.PetColour.POWDER_BLUE),
            PetAnimationManager.resFor(JollyPetView.State.PLAYING_MUSIC, true, PetAnimationManager.PetColour.POWDER_BLUE)
        )
    }
}
