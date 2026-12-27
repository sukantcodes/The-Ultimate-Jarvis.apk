package com.jarvis.assistant.ui.call

import com.jarvis.assistant.ui.call.lipsync.AcousticMouthFrame
import com.jarvis.assistant.ui.call.lipsync.AdaptiveSpeechGain
import com.jarvis.assistant.ui.call.lipsync.LipSyncDsp
import com.jarvis.assistant.ui.call.lipsync.LipSyncEngine
import com.jarvis.assistant.ui.call.lipsync.Viseme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class LipSyncDspTest {

    private val sampleRate = 24_000
    private val frameSamples = 480 // 20ms at 24kHz

    private fun pcmFromSamples(samples: DoubleArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = samples[i].toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i * 2] = (s and 0xFF).toByte()
            out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun synthWave(vararg components: Pair<Double, Double>): ByteArray {
        val buf = DoubleArray(frameSamples)
        for (i in 0 until frameSamples) {
            var v = 0.0
            for ((freq, amp) in components) {
                v += amp * sin(2.0 * PI * freq * i / sampleRate)
            }
            buf[i] = v
        }
        return pcmFromSamples(buf)
    }

    @Test
    fun `silence frame returns unvoiced closed SILENCE`() {
        val bytes = ByteArray(frameSamples * 2)
        val frame = LipSyncDsp.analyzeFrame(bytes, bytes.size, sampleRate, gain = AdaptiveSpeechGain())
        assertFalse(frame.voiced)
        assertEquals(Viseme.SILENCE, frame.viseme)
        assertEquals(0f, frame.amplitude, 0.001f)
        assertTrue(frame.open <= 0.06f)
    }

    @Test
    fun `Goertzel formant analyzer separates AA OO EE MBP and SZ accurately`() {
        val aa = LipSyncDsp.analyzeFrame(synthWave(700.0 to 2600.0, 1150.0 to 900.0), frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain())
        assertTrue(aa.voiced)
        assertEquals(Viseme.AA, aa.viseme)
        assertTrue("Expected wide open AA, got ${aa.open}", aa.open > 0.70f)

        val oo = LipSyncDsp.analyzeFrame(synthWave(340.0 to 2200.0, 960.0 to 1800.0), frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain())
        assertEquals(Viseme.OO, oo.viseme)
        assertTrue("Expected high lip rounding for OO, got ${oo.round}", oo.round >= 0.70f)

        val ee = LipSyncDsp.analyzeFrame(synthWave(340.0 to 1800.0, 2150.0 to 2000.0), frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain())
        assertEquals(Viseme.EE, ee.viseme)
        assertTrue("Expected wide lip spread for EE, got ${ee.width}", ee.width >= 0.80f)

        val mbp = LipSyncDsp.analyzeFrame(synthWave(180.0 to 2400.0), frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain())
        assertEquals(Viseme.MBP, mbp.viseme)
        assertTrue("Expected closed hum for MBP, got ${mbp.open}", mbp.open <= 0.14f)

        val sz = LipSyncDsp.analyzeFrame(synthWave(4800.0 to 2200.0), frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain())
        assertEquals(Viseme.SZ, sz.viseme)
        assertTrue("Expected visible upper teeth for SZ, got ${sz.teeth}", sz.teeth >= 0.68f)

        val rng = Random(42)
        val hiss = DoubleArray(frameSamples) { rng.nextDouble(-2200.0, 2200.0) }
        val noisySz = LipSyncDsp.analyzeFrame(pcmFromSamples(hiss), frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain())
        assertEquals(Viseme.SZ, noisySz.viseme)
    }

    @Test
    fun `quiet speech still produces expressive mouth opening via adaptive gain`() {
        val gain = AdaptiveSpeechGain()
        val quietAa = LipSyncDsp.analyzeFrame(synthWave(680.0 to 1100.0), frameSamples * 2, sampleRate, gain = gain)
        assertTrue(quietAa.voiced)
        assertEquals(Viseme.AA, quietAa.viseme)
        assertTrue("Expected quiet AA to open visibly (>0.45), got ${quietAa.open}", quietAa.open > 0.45f)
    }

    @Test
    fun `AdaptiveSpeechGain tracks loud peaks immediately and decays gently`() {
        val gain = AdaptiveSpeechGain()
        val loud = gain.normalize(12_000.0)
        assertEquals(1f, loud, 0.01f)
        val afterQuiet = gain.normalize(0.0)
        assertEquals(0f, afterQuiet, 0.001f)
        val midAfterPeak = gain.normalize(6_000.0)
        assertTrue("Expected normalized mid-loudness between 0.3 and 0.9, got $midAfterPeak", midAfterPeak in 0.3f..0.9f)
    }

    @Test
    fun `audio-first LipSyncEngine ignores lagged transcript pauses during loud live speech`() {
        var lastOpen = 0f
        var lastRound = 0f
        val engine = LipSyncEngine { open, _, round, _, _ ->
            lastOpen = open
            lastRound = round
        }

        // Queue a punctuation-heavy transcript (would normally force long SILENCE pauses!)
        engine.speakStreamingDelta("... , . , hmm ... ,", nowMs = 100L)
        assertTrue(engine.pendingCueCount() > 3)

        // Real speaker outputs a loud open /a/ frame right now:
        val loudAa = AcousticMouthFrame(
            amplitude = 0.85f,
            open = 0.92f,
            width = 0.65f,
            round = 0.12f,
            voiced = true,
            viseme = Viseme.AA
        )
        engine.tick(nowMs = 120L, isSpeaking = true, mouthFrame = loudAa)
        engine.tick(nowMs = 160L, isSpeaking = true, mouthFrame = loudAa)
        // The words ("hmm") choose the shape; queued punctuation must not hold the lips shut.
        assertTrue("Expected the mouth to open despite queued pauses, got $lastOpen", lastOpen > 0.35f)
        assertTrue("Expected low rounding on AA, got $lastRound", lastRound < 0.3f)

        // Real speaker immediately pauses -> mouth shuts quickly (< 90ms)!
        engine.tick(nowMs = 200L, isSpeaking = true, mouthFrame = AcousticMouthFrame.SILENCE)
        engine.tick(nowMs = 250L, isSpeaking = true, mouthFrame = AcousticMouthFrame.SILENCE)
        engine.tick(nowMs = 310L, isSpeaking = true, mouthFrame = AcousticMouthFrame.SILENCE)
        assertTrue("Expected mouth to close fast during real speaker silence, got $lastOpen", lastOpen <= 0.08f)
    }

    private fun synthHarmonicSpeech(f0: Double, formants: List<Triple<Double, Double, Double>>, targetRms: Double = 4500.0): ByteArray {
        val buf = DoubleArray(frameSamples)
        for (i in 0 until frameSamples) {
            var v = 0.0
            var k = 1
            while (k * f0 < 6500.0) {
                val freq = k * f0
                var g = 0.0
                for ((fc, bw, w) in formants) {
                    val d = (freq - fc) / bw
                    g += w * kotlin.math.exp(-0.5 * d * d)
                }
                val glottal = 1.0 / maxOf(1.0, Math.pow(freq / 250.0, 0.7))
                v += g * glottal * sin(2.0 * PI * freq * i / sampleRate + k * 0.7)
                k++
            }
            buf[i] = v
        }
        val rms = kotlin.math.sqrt(buf.sumOf { it * it } / frameSamples).coerceAtLeast(1e-9)
        val scale = targetRms / rms
        for (i in buf.indices) buf[i] *= scale
        return pcmFromSamples(buf)
    }

    @Test
    fun `Goertzel analyzer classifies realistic male and female harmonic speech vowels accurately`() {
        val ws = LipSyncDsp.Workspace()

        val maleAa = LipSyncDsp.analyzeFrame(
            synthHarmonicSpeech(125.0, listOf(Triple(730.0, 120.0, 1.0), Triple(1090.0, 150.0, 0.7), Triple(2440.0, 220.0, 0.2))),
            frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain(), workspace = ws
        )
        assertEquals(Viseme.AA, maleAa.viseme)

        val femaleAa = LipSyncDsp.analyzeFrame(
            synthHarmonicSpeech(220.0, listOf(Triple(850.0, 130.0, 1.0), Triple(1220.0, 160.0, 0.7), Triple(2810.0, 240.0, 0.2))),
            frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain(), workspace = ws
        )
        assertEquals(Viseme.AA, femaleAa.viseme)

        val maleEe = LipSyncDsp.analyzeFrame(
            synthHarmonicSpeech(125.0, listOf(Triple(270.0, 90.0, 0.9), Triple(2290.0, 180.0, 1.0), Triple(3010.0, 250.0, 0.3))),
            frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain(), workspace = ws
        )
        assertEquals(Viseme.EE, maleEe.viseme)

        val femaleEe = LipSyncDsp.analyzeFrame(
            synthHarmonicSpeech(220.0, listOf(Triple(310.0, 90.0, 0.9), Triple(2790.0, 220.0, 1.0), Triple(3310.0, 260.0, 0.3))),
            frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain(), workspace = ws
        )
        assertEquals(Viseme.EE, femaleEe.viseme)

        val maleOo = LipSyncDsp.analyzeFrame(
            synthHarmonicSpeech(125.0, listOf(Triple(300.0, 90.0, 1.0), Triple(870.0, 130.0, 0.6), Triple(2240.0, 200.0, 0.1))),
            frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain(), workspace = ws
        )
        assertEquals(Viseme.OO, maleOo.viseme)

        val femaleOo = LipSyncDsp.analyzeFrame(
            synthHarmonicSpeech(220.0, listOf(Triple(370.0, 90.0, 1.0), Triple(950.0, 130.0, 0.6), Triple(2670.0, 220.0, 0.1))),
            frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain(), workspace = ws
        )
        assertEquals(Viseme.OO, femaleOo.viseme)

        val maleMbp = LipSyncDsp.analyzeFrame(
            synthHarmonicSpeech(125.0, listOf(Triple(240.0, 80.0, 1.0), Triple(1000.0, 180.0, 0.15)), targetRms = 2200.0),
            frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain(), workspace = ws
        )
        assertEquals(Viseme.MBP, maleMbp.viseme)

        val femaleMbp = LipSyncDsp.analyzeFrame(
            synthHarmonicSpeech(220.0, listOf(Triple(260.0, 80.0, 1.0), Triple(1050.0, 180.0, 0.15)), targetRms = 2200.0),
            frameSamples * 2, sampleRate, gain = AdaptiveSpeechGain(), workspace = ws
        )
        assertEquals(Viseme.MBP, femaleMbp.viseme)
    }
}
