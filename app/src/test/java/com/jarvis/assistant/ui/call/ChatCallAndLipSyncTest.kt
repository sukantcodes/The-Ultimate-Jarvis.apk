package com.jarvis.assistant.ui.call

import com.jarvis.assistant.ui.call.lipsync.PhonemeMapper
import com.jarvis.assistant.ui.call.lipsync.SpeechTextAligner
import com.jarvis.assistant.ui.call.lipsync.Viseme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatCallAndLipSyncTest {

    @Test
    fun callIntentRecognizesExplicitCommandsAndBlocksRemindersOrThirdParty() {
        assertEquals(ChatCallIntent.Action.START_AUDIO_CALL, ChatCallIntent.parse("call karo"))
        assertEquals(ChatCallIntent.Action.START_AUDIO_CALL, ChatCallIntent.parse("Jarvis, call lagao"))
        assertEquals(ChatCallIntent.Action.START_VIDEO_CALL, ChatCallIntent.parse("video call karo"))
        assertEquals(ChatCallIntent.Action.START_VIDEO_CALL, ChatCallIntent.parse("Hey Jarvis start a video call"))
        assertEquals(ChatCallIntent.Action.END_CALL, ChatCallIntent.parse("call band karo", isCallCurrentlyActive = true))

        // Must NEVER connect on reminders, past/future talk, or calling another person
        assertEquals(ChatCallIntent.Action.NONE, ChatCallIntent.parse("kal call karna hai"))
        assertEquals(ChatCallIntent.Action.NONE, ChatCallIntent.parse("mummy ko call karo"))
        assertEquals(ChatCallIntent.Action.NONE, ChatCallIntent.parse("remind me to call rahul"))
        assertEquals(ChatCallIntent.Action.NONE, ChatCallIntent.parse("call mat karo"))
    }

    @Test
    fun callSoundEngineSynthesizesValidWaveformsForEveryState() {
        for (sound in CallSoundEngine.Sound.entries) {
            val pcm = CallSoundEngine.synthesize(sound)
            assertTrue("Sound $sound should have non-empty samples", pcm.size > 400)
            assertTrue("Sound $sound should have audible energy", pcm.any { it != 0.toShort() })
        }
    }

    @Test
    fun proactiveCallCoachNudgesTwiceThenSleepsAndResetsOnUserSpeech() {
        val coach = ProactiveCallCoach(silenceThresholdMs = 8_000L, maxSilencePrompts = 2, cameraCooldownMs = 10_000L)
        coach.onCallConnected(0L)

        assertNull(coach.checkSilenceNudge(5_000L, proactiveEnabled = true, isSpeakingOrBusy = false))
        val first = coach.checkSilenceNudge(8_500L, proactiveEnabled = true, isSpeakingOrBusy = false)
        assertNotNull(first)
        assertFalse(coach.isSleepingQuietly())

        val second = coach.checkSilenceNudge(17_000L, proactiveEnabled = true, isSpeakingOrBusy = false)
        assertNotNull(second)
        assertTrue(first != second)
        assertTrue(coach.isSleepingQuietly())

        // No 3rd nagging prompt
        assertNull(coach.checkSilenceNudge(30_000L, proactiveEnabled = true, isSpeakingOrBusy = false))

        // Speaking wakes coach back up cleanly
        coach.onUserSpoke(31_000L)
        assertFalse(coach.isSleepingQuietly())
        assertTrue(coach.allowCameraReaction(32_000L, proactiveEnabled = true, userSpeaking = false))
        assertFalse(coach.allowCameraReaction(35_000L, proactiveEnabled = true, userSpeaking = false))
        assertFalse(coach.allowCameraReaction(45_000L, proactiveEnabled = true, userSpeaking = true))
    }

    @Test
    fun phonemeMapperAndAlignerSupportHindiHinglishEnglishAndPlayheadSeek() {
        // Bilabial closure in Hindi/Hinglish/English
        assertTrue(PhonemeMapper.wordToVisemes("bhaai").contains(Viseme.MBP))
        assertTrue(PhonemeMapper.wordToVisemes("पानी").contains(Viseme.MBP))
        assertTrue(PhonemeMapper.wordToVisemes("phir").contains(Viseme.FV))
        assertTrue(PhonemeMapper.wordToVisemes("thoda").contains(Viseme.TH))
        assertTrue(PhonemeMapper.wordToVisemes("मकान").contains(Viseme.MBP))

        val aligner = SpeechTextAligner()
        aligner.setText("Namaste Sukant, aapka website ready hai!")
        val first = aligner.seekToPlayheadMs(20L, voiced = true)
        val mid = aligner.seekToPlayheadMs(600L, voiced = true)
        assertNotNull(first)
        assertNotNull(mid)
        // Re-seeking backward works deterministically with zero cumulative drift
        assertEquals(first, aligner.seekToPlayheadMs(20L, voiced = true))
        assertNull(aligner.seekToPlayheadMs(200L, voiced = false))
    }
}
