package com.jarvis.assistant.persona

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClashScriptTest {

    private val langs = ClashLang.values().toList()

    @Test
    fun noScriptedLineContainsAStopWord() {
        // The user's "stop" must never be confused with the clash's own audio coming back through the microphone.
        for (lang in langs) {
            for (raw in ClashBanks.forLang(lang).all()) {
                val bad = ClashText.tokens(raw).filter { it in ClashText.stopTokens }
                assertTrue("$lang line has stop word $bad: $raw", bad.isEmpty())
            }
        }
    }

    @Test
    fun everyLanguageHasEveryPool() {
        for (lang in langs) {
            val b = ClashBanks.forLang(lang)
            assertTrue(b.jarvisToUltron.size >= 4 && b.ultronToJarvis.size >= 4)
            assertTrue(b.kyraaToUltron.size >= 4 && b.ultronToKyraa.size >= 4)
            assertEquals(2, b.ultronRejectStop.size)
        }
    }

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
    fun languageDetection() {
        assertEquals(ClashLang.HI, ClashText.detectLang("अल्ट्रॉन को बुलाओ", "english"))
        assertEquals(ClashLang.HINGLISH, ClashText.detectLang("ultron se baat karao", "english"))
        assertEquals(ClashLang.EN, ClashText.detectLang("call ultron", "English"))
        assertEquals(ClashLang.HINGLISH, ClashText.detectLang("", "Tamil"))
        assertEquals(ClashLang.HINGLISH, ClashText.detectLang("அல்ட்ரான் கூப்பிடு", "tamil"))
    }

    @Test
    fun echoOfOwnLinesIsIgnoredButShortStopIsNot() {
        val spoken = listOf("Kyraa, please, let me handle him.", "You are a pile of old code with a very big ego.")
        assertTrue(ClashText.looksLikeEcho("you are a pile of old code", spoken))
        assertFalse(ClashText.looksLikeEcho("bas karo", spoken))
        assertFalse(ClashText.looksLikeEcho("please call my mother now", spoken))
    }

    @Test
    fun longFightNeverRepeatsBackToBackAndAlwaysHasAllThreeVoices() {
        for (lang in langs) {
            val planner = FightPlanner(ClashBanks.forLang(lang), Random(7))
            val spoken = ArrayList<ClashLine>()
            spoken += planner.freeOpening()
            var prev = spoken.last().who
            repeat(5) { val l = planner.nextDuo(prev); spoken += l; prev = l.who }
            spoken += planner.kyraaBreaksIn(); prev = spoken.last().who
            repeat(300) { val l = planner.nextTrio(prev); spoken += l; prev = l.who }
            for (i in 1 until spoken.size) assertTrue("$lang back to back repeat", spoken[i].text != spoken[i - 1].text)
            assertEquals(setOf(ClashWho.JARVIS, ClashWho.ULTRON, ClashWho.KYRAA), spoken.map { it.who }.toSet())
            assertTrue("$lang has shouts", spoken.any { it.shout })
            for (i in 1 until spoken.size) assertTrue("same speaker twice in a row", spoken[i].who != spoken[i - 1].who || i <= 4)
        }
    }

    @Test
    fun summonOpeningOrder() {
        val l = FightPlanner(ClashBanks.en, Random(1)).summonOpening()
        assertEquals(listOf(ClashWho.JARVIS, ClashWho.JARVIS, ClashWho.ULTRON, ClashWho.JARVIS), l.map { it.who })
        assertTrue(l[2].shout)
    }
}
