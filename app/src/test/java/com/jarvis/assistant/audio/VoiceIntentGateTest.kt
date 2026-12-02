package com.jarvis.assistant.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceIntentGateTest {
    @Test
    fun requiresJarvisAtBeginningOfUtterance() {
        assertTrue(VoiceIntentGate.hasWakePrefix("Jarvis, open WhatsApp"))
        assertTrue(VoiceIntentGate.hasWakePrefix("Hey Jarvis do this"))
        assertTrue(VoiceIntentGate.hasWakePrefix("okay JARVIS: call Mom"))
        assertFalse(VoiceIntentGate.hasWakePrefix("I was talking to Jarvis yesterday"))
        assertFalse(VoiceIntentGate.hasWakePrefix("Please open WhatsApp"))
    }

    @Test
    fun identifiesWakeOnlyPhraseAndExtractsRequest() {
        assertTrue(VoiceIntentGate.isWakeOnly("Hey Jarvis"))
        assertTrue(VoiceIntentGate.isWakeOnly("Jarvis!"))
        assertFalse(VoiceIntentGate.isWakeOnly("Jarvis, play music"))
        assertTrue(VoiceIntentGate.stripWakePrefix("Hey Jarvis, please open Spotify").contains("please open spotify"))
    }

    @Test
    fun oneShotTokenAuthorizesOnlyWhenCallerSuppliesIt() {
        assertFalse(VoiceIntentGate.isAuthorized("call Mom"))
        assertTrue(VoiceIntentGate.isAuthorized("call Mom", oneShotWakeToken = true))
        assertTrue(VoiceIntentGate.isAuthorized("Jarvis, call Mom"))
    }

    @Test
    fun acceptsSunoJarvisAndHindiForms() {
        assertTrue(VoiceIntentGate.hasWakePrefix("Suno Jarvis"))
        assertTrue(VoiceIntentGate.hasWakePrefix("suno jarvis, open YouTube"))
        assertTrue(VoiceIntentGate.hasWakePrefix("Sun Jarvis"))
        assertTrue(VoiceIntentGate.hasWakePrefix("सुनो जार्विस"))
        assertTrue(VoiceIntentGate.hasWakePrefix("जार्विस"))
        assertTrue(VoiceIntentGate.isWakeOnly("Suno Jarvis"))
        assertTrue(VoiceIntentGate.stripWakePrefix("Suno Jarvis, open YouTube").contains("open youtube"))
    }

    @Test
    fun stillIgnoresJarvisInTheMiddleOfASentence() {
        assertFalse(VoiceIntentGate.hasWakePrefix("I told suno to Jarvis"))
        assertFalse(VoiceIntentGate.hasWakePrefix("jarvisx open it"))
    }

    @Test
    fun heyAndHelloKyraaCallKyraaAndHeyJarvisCallsJarvis() {
        assertEquals(VoiceIntentGate.WakeTarget.KYRAA, VoiceIntentGate.wakeTarget("Hey Kyraa"))
        assertEquals(VoiceIntentGate.WakeTarget.KYRAA, VoiceIntentGate.wakeTarget("hello kyra, how are you"))
        assertEquals(VoiceIntentGate.WakeTarget.KYRAA, VoiceIntentGate.wakeTarget("हेलो कियारा"))
        assertEquals(VoiceIntentGate.WakeTarget.JARVIS, VoiceIntentGate.wakeTarget("Hey Jarvis"))
        assertTrue(VoiceIntentGate.isWakeOnly("Hello Kyraa"))
        assertTrue(VoiceIntentGate.stripWakePrefix("Hey Kyraa, play some music").contains("play some music"))
    }

    @Test
    fun kaiRaaInEveryWrittenFormWakesKyraaAfterAGreeting() {
        listOf("Hey Kai-raa", "hello kai raa", "Suno Kairaa", "suno kai-ra, play music", "Hey Kaira", "hi kay rah", "सुनो काइरा").forEach {
            assertEquals(it, VoiceIntentGate.WakeTarget.KYRAA, VoiceIntentGate.wakeTarget(it))
        }
        assertTrue(VoiceIntentGate.stripWakePrefix("Suno Kai-raa, play some music").contains("play some music"))
        assertEquals(VoiceIntentGate.WakeTarget.JARVIS, VoiceIntentGate.wakeTarget("Hey Jarvis"))
        assertEquals(VoiceIntentGate.WakeTarget.JARVIS, VoiceIntentGate.wakeTarget("Jarvis"))
    }

    @Test
    fun kaiAloneOrKaiSomethingElseDoesNotWakeAnyone() {
        assertFalse(VoiceIntentGate.hasWakePrefix("hey kai"))
        assertFalse(VoiceIntentGate.hasWakePrefix("hey kai, how are you"))
        assertFalse(VoiceIntentGate.hasWakePrefix("hello kairo"))
        assertFalse(VoiceIntentGate.hasWakePrefix("hey kai ran away"))
    }

    @Test
    fun onlyHeyHelloOrSunoPlusANameWakesASleepingAssistant() {
        listOf("Hey Jarvis", "hello jarvis", "Suno Jarvis", "सुनो जार्विस", "Hey Kai-raa", "hello kyraa", "Suno Kai ra").forEach {
            assertTrue(it, VoiceIntentGate.hasStandbyWakePrefix(it))
        }
        listOf("Jarvis", "okay jarvis", "ok jarvis", "hi jarvis", "sun jarvis", "wake up jarvis", "Kyraa", "ok kyraa", "hi kyraa", "what is force").forEach {
            assertFalse(it, VoiceIntentGate.hasStandbyWakePrefix(it))
        }
    }

    @Test
    fun kyraaIsNotWokenByHerBareNameOrByAMentionInASentence() {
        assertFalse(VoiceIntentGate.hasWakePrefix("Kyraa"))
        assertFalse(VoiceIntentGate.hasWakePrefix("I told hello kyraa about it"))
        assertFalse(VoiceIntentGate.hasWakePrefix("hey kyraax open it"))
    }
}
