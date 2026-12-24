package com.jarvis.assistant.ui.call

import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.ui.call.lipsync.CallAnimationSpec
import com.jarvis.assistant.ui.call.lipsync.CallState
import com.jarvis.assistant.ui.call.lipsync.CallStateMapper
import com.jarvis.assistant.ui.call.lipsync.LipSyncEngine
import com.jarvis.assistant.ui.call.lipsync.PetGesture
import com.jarvis.assistant.ui.call.lipsync.PhonemeMapper
import com.jarvis.assistant.ui.call.lipsync.Viseme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LipSyncAndCallStateTest {

    @Test
    fun `visemes match animation-spec exact parameters`() {
        assertEquals(10, Viseme.entries.size)
        assertEquals(0.05f, Viseme.SILENCE.open, 0.001f)
        assertEquals(1.00f, Viseme.AA.open, 0.001f)
        assertEquals(1.00f, Viseme.EE.width, 0.001f)
        assertEquals(1.00f, Viseme.OO.round, 0.001f)
        assertEquals(0.00f, Viseme.MBP.open, 0.001f)
        assertEquals(1.00f, Viseme.FV.teeth, 0.001f)
        assertEquals(0.70f, Viseme.SZ.teeth, 0.001f)
        assertEquals(1.00f, Viseme.TH.tongue, 0.001f)
        assertEquals(11, PetGesture.entries.size)
        assertEquals(8, CallState.entries.size)
    }

    @Test
    fun `PhonemeMapper handles Hindi digraphs and Devanagari characters`() {
        val kh = PhonemeMapper.wordToVisemes("khana")
        assertEquals(Viseme.KG, kh[0])
        assertEquals(Viseme.AA, kh[1])

        assertEquals(Viseme.MBP, PhonemeMapper.wordToVisemes("bhai")[0])
        assertEquals(Viseme.FV, PhonemeMapper.wordToVisemes("phool")[0])
        assertEquals(Viseme.TH, PhonemeMapper.wordToVisemes("dhan")[0])
        assertEquals(Viseme.SZ, PhonemeMapper.wordToVisemes("jhum")[0])
        assertEquals(Viseme.SZ, PhonemeMapper.wordToVisemes("chai")[0])
        assertEquals(Viseme.SZ, PhonemeMapper.wordToVisemes("sham")[0])

        val hiSeq = PhonemeMapper.textToTimedSequence("नमस्ते,!")
        assertTrue(hiSeq.any { it.viseme == Viseme.TH })
        assertTrue(hiSeq.any { it.durationMs == CallAnimationSpec.PUNCTUATION_PAUSE_MS })
    }

    @Test
    fun `LipSyncEngine blends smoothly over 55ms scales by amplitude and closes on barge-in`() {
        var lastOpen = -1f
        var lastWidth = -1f
        val engine = LipSyncEngine { open, width, _, _, _ ->
            lastOpen = open
            lastWidth = width
        }

        engine.setAmplitude(1f)
        engine.speakWord("aa", nowMs = 100L)
        engine.tick(nowMs = 100L, isSpeaking = true)
        val openAtStart = lastOpen
        engine.tick(nowMs = 155L, isSpeaking = true) // full 55ms blend
        assertTrue("Expected mouth to open smoothly after 55ms blend", lastOpen > openAtStart)
        assertTrue(lastWidth > 0.5f)

        // Barge-in closes mouth within 80ms and clears pending queue
        engine.speakStreamingDelta("hello jarvis world how are you", nowMs = 200L)
        engine.interrupt(nowMs = 210L)
        assertEquals(0, engine.pendingCueCount())
        engine.tick(nowMs = 290L, isSpeaking = false)
        assertTrue("Expected mouth nearly closed after 80ms barge-in", lastOpen <= 0.1f)
    }

    @Test
    fun `LipSyncEngine falls back to amplitude when word queue is empty`() {
        var lastOpen = 0f
        val engine = LipSyncEngine { open, _, _, _, _ -> lastOpen = open }
        engine.setAmplitude(0.9f)
        engine.setAmplitude(0.9f)
        engine.setAmplitude(0.9f)
        engine.tick(nowMs = 500L, isSpeaking = true)
        assertTrue("Expected amplitude fallback to open mouth", lastOpen > 0.5f)
    }

    @Test
    fun `CallStateMapper resolves all 8 states deterministically`() {
        assertEquals(CallState.ENDED, CallStateMapper.resolve(true, "LIVE", ConversationState.LISTENING, false, false, false, isEnded = true, false))
        assertEquals(CallState.ERROR, CallStateMapper.resolve(true, "LIVE", ConversationState.LISTENING, false, false, hasError = true, false, false))
        assertEquals(CallState.CONNECTING, CallStateMapper.resolve(false, "READY", ConversationState.IDLE, false, isConnecting = true, false, false, false))
        assertEquals(CallState.INTERRUPTED, CallStateMapper.resolve(true, "LIVE", ConversationState.LISTENING, false, false, false, false, isInterrupted = true))
        assertEquals(CallState.SPEAKING, CallStateMapper.resolve(true, "LIVE", ConversationState.SPEAKING, false, false, false, false, false))
        assertEquals(CallState.MUTED, CallStateMapper.resolve(true, "LIVE", ConversationState.LISTENING, isMicMuted = true, false, false, false, false))
        assertEquals(CallState.THINKING, CallStateMapper.resolve(true, "LIVE", ConversationState.THINKING, false, false, false, false, false))
        assertEquals(CallState.LISTENING, CallStateMapper.resolve(true, "LIVE", ConversationState.LISTENING, false, false, false, false, false))
    }
}
