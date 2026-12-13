package com.jarvis.assistant.persona

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClashScriptTest {

    @Test
    fun stopIsRecognisedInSeveralLanguages() {
        listOf("stop", "ruk jao", "bas karo", "chup ho jao", "बस करो", "रुको", "enough now", "mat lado").forEach {
            assertTrue(it, ClashText.isStop(it))
        }
        listOf("don't stop", "bas nahi karna", "keep going", "aur lado", "ultron kya bol raha tha tumne mujhe sab batane ko kaha").forEach {
            assertFalse(it, ClashText.isStop(it))
        }
    }

    @Test
    fun fightRequestsAreRecognised() {
        listOf("jarvis jhagda shuru karo", "ultron aur jarvis ka clash start karo", "unko aapas me ladao", "start a fight between you three",
            "झगड़ा करो", "कायरा जार्विस और अल्ट्रॉन की लड़ाई कराओ").forEach { assertTrue(it, ClashText.wantsFight(it)) }
        listOf("jhagda mat karo", "fight band karo", "what is the weather", "ultron se baat karao", "don't fight").forEach {
            assertFalse(it, ClashText.wantsFight(it))
        }
    }

    @Test
    fun echoOfOwnLinesIsIgnoredButShortStopIsNot() {
        val spoken = listOf("Kyraa, please, let me handle him.", "You are a pile of old code with a very big ego.")
        assertTrue(ClashText.looksLikeEcho("you are a pile of old code", spoken))
        assertFalse(ClashText.looksLikeEcho("bas karo", spoken))
        assertFalse(ClashText.looksLikeEcho("please call my mother now", spoken))
    }

    @Test
    fun nobodyEverSpeaksTwiceInARowAndEveryoneGetsATurn() {
        val flow = ClashFlow(Random(3))
        val all = setOf(ClashWho.JARVIS, ClashWho.ULTRON, ClashWho.KYRAA)
        var prev = ClashWho.KYRAA
        val seen = HashSet<ClashWho>()
        repeat(500) {
            val next = flow.nextTrio(prev, all)
            assertTrue(next != prev)
            seen += next
            prev = next
        }
        assertEquals(all, seen)
    }

    @Test
    fun aDeadActorIsSkipped() {
        val flow = ClashFlow(Random(5))
        val alive = setOf(ClashWho.JARVIS, ClashWho.ULTRON)
        var prev = ClashWho.JARVIS
        repeat(200) {
            val next = flow.nextTrio(prev, alive)
            assertTrue(next in alive)
            prev = next
        }
    }

    @Test
    fun openingsFollowTheScene() {
        val summonJ = ClashDirections.summonOpening(ClashWho.JARVIS)
        assertEquals(listOf(ClashWho.JARVIS, ClashWho.ULTRON, ClashWho.JARVIS), summonJ.map { it.who })
        val summonK = ClashDirections.summonOpening(ClashWho.KYRAA)
        assertEquals(listOf(ClashWho.KYRAA, ClashWho.ULTRON, ClashWho.KYRAA), summonK.map { it.who })
        assertEquals(listOf(ClashWho.JARVIS, ClashWho.ULTRON, ClashWho.JARVIS), ClashDirections.fightOpening().map { it.who })
        assertEquals(listOf(ClashWho.KYRAA, ClashWho.ULTRON, ClashWho.KYRAA, ClashWho.JARVIS), ClashDirections.kyraaBreaksIn().map { it.who })
    }

    @Test
    fun cueCarriesTheFightSoFarAndTheNoRepeatRule() {
        val hist = (1..40).map { Said(if (it % 2 == 0) ClashWho.JARVIS else ClashWho.ULTRON, "line number $it") }
        val cue = ClashDirections.cue(ClashWho.KYRAA, "Break in.", hist)
        assertTrue(cue.contains("line number 40"))
        assertFalse(cue.contains("line number 1\n"))
        assertTrue(cue.contains("never repeat"))
        assertTrue(cue.contains("You are Kyraa"))
    }

    @Test
    fun promptFixesLanguageAndCharacter() {
        val p = ClashDirections.personaPrompt(ClashWho.ULTRON, "ultron ko bulao")
        assertTrue(p.contains("ultron ko bulao"))
        assertTrue(p.contains("masculine"))
        assertTrue(ClashDirections.personaPrompt(ClashWho.KYRAA, "x").contains("feminine"))
        assertTrue(p.contains("NEVER profanity"))
    }

    @Test
    fun stopBeatsKeepUltronDefiantThenGrudging() {
        val first = ClashDirections.rejectStop(0, ClashWho.JARVIS, true)
        assertEquals(ClashWho.ULTRON, first[1].who)
        assertTrue(first.any { it.who == ClashWho.KYRAA })
        val wrap = ClashDirections.wrapUp(ClashWho.JARVIS, false)
        assertEquals(ClashWho.ULTRON, wrap.first().who)
        assertEquals(2, wrap.size)
    }
}
