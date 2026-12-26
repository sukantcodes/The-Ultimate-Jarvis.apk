package com.jarvis.assistant.audio.wake

import com.jarvis.assistant.audio.OwnerVoiceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SpeakerVerificationTest {

    private fun pcmWithAmplitude(durationSec: Double, amplitude: Short): ByteArray {
        val sampleCount = (16_000 * durationSec).toInt()
        val buf = ByteBuffer.allocate(sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            val s = if (i % 2 == 0) amplitude else (-amplitude).toShort()
            buf.putShort(s)
        }
        return buf.array()
    }

    @Test
    fun enrollmentClipQualityRejectsShortQuietAndClipped() {
        val shortClip = pcmWithAmplitude(0.4, 2000)
        assertFalse(OwnerVoiceManager.evaluateEnrollmentClip(shortClip).accepted)

        val quietClip = pcmWithAmplitude(1.5, 50)
        assertFalse(OwnerVoiceManager.evaluateEnrollmentClip(quietClip).accepted)

        val clipped = pcmWithAmplitude(1.5, 30000)
        assertFalse(OwnerVoiceManager.evaluateEnrollmentClip(clipped).accepted)

        val clean = pcmWithAmplitude(1.6, 2200)
        assertTrue(OwnerVoiceManager.evaluateEnrollmentClip(clean).accepted)
    }

    @Test
    fun stageThresholdsAreStricterForSensitiveActionsAndLooserForWakeAck() {
        val base = OwnerVoiceManager.DEFAULT_THRESHOLD // 0.80f
        val wakeThr = TwoStageSpeakerVerifier.thresholdForStage(base, TwoStageSpeakerVerifier.Stage.WAKE_PHRASE)
        val cmdThr = TwoStageSpeakerVerifier.thresholdForStage(base, TwoStageSpeakerVerifier.Stage.COMMAND_CONFIRM)
        val activeThr = TwoStageSpeakerVerifier.thresholdForStage(base, TwoStageSpeakerVerifier.Stage.ACTIVE_UTTERANCE)
        val sensitiveThr = TwoStageSpeakerVerifier.thresholdForStage(base, TwoStageSpeakerVerifier.Stage.SENSITIVE_ACTION)

        assertTrue(sensitiveThr < cmdThr)
        assertEquals(base, cmdThr, 0.0001f)
        assertTrue(wakeThr > cmdThr)
        assertTrue(activeThr > cmdThr)
    }
}
