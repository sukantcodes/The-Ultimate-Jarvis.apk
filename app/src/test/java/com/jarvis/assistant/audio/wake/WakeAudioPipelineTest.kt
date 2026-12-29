package com.jarvis.assistant.audio.wake

import com.jarvis.assistant.audio.VoiceIntentGate
import com.jarvis.assistant.audio.WakeGuardPolicy
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeAudioPipelineTest {

    @Test
    fun ringBufferKeepsExactTrailingPreWakeWindowAndDiscardsOlderAudio() {
        val ring = PcmRingBuffer(sampleRateHz = 16_000, capacityMs = 3_000L)
        // Write 4 seconds of audio (2 bytes per sample -> 32 bytes/ms -> 128,000 bytes)
        val firstSecond = ByteArray(32_000) { 1 }
        val secondSecond = ByteArray(32_000) { 2 }
        val thirdSecond = ByteArray(32_000) { 3 }
        val fourthSecond = ByteArray(32_000) { 4 }

        ring.write(firstSecond)
        ring.write(secondSecond)
        ring.write(thirdSecond)
        ring.write(fourthSecond)

        // Older 1st second must be overwritten forever
        assertEquals(96_000, ring.bufferedBytes())
        assertEquals(3_000L, ring.bufferedMs())

        val preWake = ring.snapshotLastMs(1_500L)
        assertEquals(48_000, preWake.size)
        // First 16,000 bytes come from trailing half of 3rd second (value 3)
        assertEquals(3.toByte(), preWake[0])
        assertEquals(3.toByte(), preWake[15_999])
        // Remaining 32,000 bytes come from 4th second (value 4)
        assertEquals(4.toByte(), preWake[16_000])
        assertEquals(4.toByte(), preWake[47_999])
    }

    @Test
    fun preConnectQueueHoldsFullUtteranceAndDrainsInOrder() {
        val q = UtterancePreConnectQueue(maxBytes = 100)
        q.enqueue(byteArrayOf(1, 2, 3, 4))
        q.enqueue(byteArrayOf(5, 6, 7, 8))
        assertEquals(8, q.sizeBytes())
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), q.drainMerged())
        assertTrue(q.isEmpty())

        // Overflow drops oldest chunks while preserving newest
        q.enqueue(ByteArray(60) { 10 })
        q.enqueue(ByteArray(60) { 20 })
        assertEquals(60, q.sizeBytes())
        assertEquals(20.toByte(), q.drainMerged()[0])
    }

    @Test
    fun patienceGateRequiresTwoConsecutiveFrames() {
        val gate = PatienceGate(patienceFrames = 2)
        assertFalse(gate.offer("hey jarvis", nowMs = 1_000L))
        assertTrue(gate.offer("hey jarvis", nowMs = 1_100L))
        // Resets after firing
        assertFalse(gate.offer("hey jarvis", nowMs = 1_200L))
        // Gap too long resets count
        assertFalse(gate.offer("hey jarvis", nowMs = 2_000L))
    }

    @Test
    fun keywordCatalogCoversJarvisOnlyAndStrictBareJarvis() {
        val text = KwsKeywordCatalog.toSherpaKeywordsText()
        assertTrue("Expected JARVIS entries in keywords", text.contains("@JARVIS_"))
        for (target in VoiceIntentGate.WakeTarget.entries) {
            if (target != VoiceIntentGate.WakeTarget.JARVIS) {
                assertFalse("Alternate mode ${target.name} must not appear in wake catalog", text.contains("@${target.name}_"))
            }
        }

        val bareJarvis = KwsKeywordCatalog.matchPhrase("jarvis")
        assertNotNull(bareJarvis)
        assertTrue(bareJarvis!!.isBareName)
        assertEquals(VoiceIntentGate.WakeTarget.JARVIS, bareJarvis.target)

        // Alternate AI modes must never appear in standby KWS
        assertNull(KwsKeywordCatalog.matchPhrase("kyraa"))
        assertNull(KwsKeywordCatalog.matchPhrase("hey kyraa"))
        assertNull(KwsKeywordCatalog.matchPhrase("hey venom"))
        assertNull(KwsKeywordCatalog.matchPhrase("hey k2"))
        assertNull(KwsKeywordCatalog.matchPhrase("hey ultron"))

        // Bare Jarvis threshold respects toggle and media strictness
        assertNull(KwsKeywordCatalog.requiredScore(bareJarvis, KwsConfig(allowBareJarvis = false), mediaPlaying = false))
        val quietBar = KwsKeywordCatalog.requiredScore(bareJarvis, KwsConfig(allowBareJarvis = true), mediaPlaying = false)!!
        val mediaBar = KwsKeywordCatalog.requiredScore(bareJarvis, KwsConfig(allowBareJarvis = true), mediaPlaying = true)!!
        assertTrue(mediaBar > quietBar)
    }

    @Test
    fun wakeGuardPolicySupportsBareJarvisOnlyWithStrictChecks() {
        val bareClean = WakeGuardPolicy.Heard(
            words = listOf("jarvis"),
            nameConfidence = 0.92,
            averageConfidence = 0.92,
            minWordConfidence = 0.92,
            durationSeconds = 0.70,
            leadingUnknownCount = 0,
            totalUnknownCount = 0,
            strictWakePhrase = true,
            kyraa = false
        )
        assertEquals(WakeGuardPolicy.Verdict.REJECT_NOT_A_WAKE_PHRASE, WakeGuardPolicy.evaluate(bareClean, false, allowBareJarvis = false))
        assertEquals(WakeGuardPolicy.Verdict.ACCEPT, WakeGuardPolicy.evaluate(bareClean, false, allowBareJarvis = true))
        assertEquals(WakeGuardPolicy.Verdict.REJECT_MEDIA_PLAYING, WakeGuardPolicy.evaluate(bareClean, true, allowBareJarvis = true))
        assertEquals(
            WakeGuardPolicy.Verdict.REJECT_TOO_MUCH_NOISE,
            WakeGuardPolicy.evaluate(bareClean.copy(totalUnknownCount = 1), false, allowBareJarvis = true)
        )
        assertEquals(
            WakeGuardPolicy.Verdict.REJECT_LOW_CONFIDENCE,
            WakeGuardPolicy.evaluate(bareClean.copy(nameConfidence = 0.80, minWordConfidence = 0.80), false, allowBareJarvis = true)
        )
        assertTrue(WakeGuardPolicy.acceptRecognizerFinalText("jarvis", mediaPlaying = false, allowBareJarvis = true))
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("jarvis", mediaPlaying = true, allowBareJarvis = true))
        assertFalse(WakeGuardPolicy.acceptRecognizerFinalText("jarvis open youtube", mediaPlaying = false, allowBareJarvis = true))
    }

    @Test
    fun micOwnershipCoordinatorEnforcesHardCallBoundary() {
        MicOwnershipCoordinator.resetForTest()
        MicOwnershipCoordinator.acquire(MicOwner.WAKE_PIPELINE)
        assertEquals(MicOwner.WAKE_PIPELINE, MicOwnershipCoordinator.currentOwner())
        assertFalse(MicOwnershipCoordinator.isMicTakenOutsideWake())

        MicOwnershipCoordinator.acquire(MicOwner.CHATBOX_CALL)
        assertEquals(MicOwner.CHATBOX_CALL, MicOwnershipCoordinator.currentOwner())
        assertTrue(MicOwnershipCoordinator.isChatboxCallActive())
        assertTrue(MicOwnershipCoordinator.isMicTakenOutsideWake())

        MicOwnershipCoordinator.release(MicOwner.CHATBOX_CALL)
        assertEquals(MicOwner.WAKE_PIPELINE, MicOwnershipCoordinator.currentOwner())
        assertFalse(MicOwnershipCoordinator.isChatboxCallActive())
        MicOwnershipCoordinator.resetForTest()
    }

    @Test
    fun selfEchoGuardRejectsAssistantTtsAndAllowsRealUserSpeech() {
        val guard = SelfEchoGuard()
        guard.recordAssistantSpeech("Aaj mausam bahut accha hai, aur aapka website build ready ho gaya hai.")

        assertTrue(guard.isLikelySelfEcho("aapka website build ready ho gaya hai"))
        assertTrue(guard.isLikelySelfEcho("aaj mausam bahut accha"))
        assertFalse(guard.isLikelySelfEcho("ruko ek minute calculator kholo"))
        assertFalse(guard.isLikelySelfEcho("stop karo aur naya gaana chalao"))
    }
}
