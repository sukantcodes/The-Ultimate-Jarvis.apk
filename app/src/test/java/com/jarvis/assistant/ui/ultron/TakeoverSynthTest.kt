package com.jarvis.assistant.ui.ultron

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TakeoverSynthTest {

    @Test
    fun bothScoresHaveTheRightLengthAndNeverClip() {
        for (style in TakeoverSynth.Style.values()) {
            val pcm = TakeoverSynth.render(style)
            assertEquals((TakeoverSynth.LENGTH_S * TakeoverSynth.SAMPLE_RATE).toInt(), pcm.size)
            val peak = pcm.maxOf { abs(it.toInt()) }
            assertTrue("$style peak $peak", peak in 25_000..32_767)
            assertEquals(0, pcm.first().toInt())
        }
    }

    @Test
    fun theSlamIsTheLoudestMomentOfEachScore() {
        for (style in TakeoverSynth.Style.values()) {
            val pcm = TakeoverSynth.render(style)
            val sr = TakeoverSynth.SAMPLE_RATE
            fun rms(fromS: Float, toS: Float): Double {
                val a = (fromS * sr).toInt(); val b = (toS * sr).toInt()
                var s = 0.0
                for (i in a until b) s += pcm[i].toDouble() * pcm[i]
                return Math.sqrt(s / (b - a))
            }
            val slam = rms(TakeoverSynth.BOOM_AT_S, TakeoverSynth.BOOM_AT_S + 0.3f)
            val before = rms(0.2f, 2.8f)
            assertTrue("$style slam $slam vs before $before", slam > before * 1.5)
        }
    }

    @Test
    fun thetwoScoresAreDifferent() {
        val a = TakeoverSynth.render(TakeoverSynth.Style.BREACH)
        val b = TakeoverSynth.render(TakeoverSynth.Style.CORRUPTION)
        var diff = 0
        for (i in a.indices step 50) if (abs(a[i] - b[i]) > 500) diff++
        assertTrue(diff > 200)
    }
}
