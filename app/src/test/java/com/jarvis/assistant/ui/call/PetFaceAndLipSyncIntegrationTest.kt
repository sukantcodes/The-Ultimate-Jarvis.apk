package com.jarvis.assistant.ui.call

import com.jarvis.assistant.audio.AudioFrequencyData
import com.jarvis.assistant.ui.call.lipsync.LipSyncEngine
import com.jarvis.assistant.ui.call.lipsync.PetFaceTrackerMath
import com.jarvis.assistant.ui.call.lipsync.Viseme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PetFaceAndLipSyncIntegrationTest {

    private fun buildSyntheticPetFrame(
        w: Int,
        h: Int,
        bgColor: Int,
        leftEyeX: Int,
        leftEyeY: Int,
        rightEyeX: Int,
        rightEyeY: Int,
        smileX: Int,
        smileY: Int
    ): IntArray {
        val pixels = IntArray(w * h) { bgColor }
        val cream = (0xFF shl 24) or (244 shl 16) or (228 shl 8) or 204
        val dark = (0xFF shl 24) or (18 shl 16) or (18 shl 8) or 22

        val cx = (leftEyeX + rightEyeX) / 2
        val cy = (leftEyeY + rightEyeY) / 2
        // Paint warm cream face oval
        for (y in (cy - h / 8)..(cy + h / 8)) {
            if (y !in 0 until h) continue
            for (x in (cx - w / 4)..(cx + w / 4)) {
                if (x !in 0 until w) continue
                val nx = (x - cx).toFloat() / (w / 4f)
                val ny = (y - cy).toFloat() / (h / 8f)
                if (nx * nx + ny * ny <= 1f) pixels[y * w + x] = cream
            }
        }
        // Paint two circular dark eyes
        fun paintCircle(px: Int, py: Int, r: Int, c: Int) {
            for (y in (py - r)..(py + r)) {
                for (x in (px - r)..(px + r)) {
                    if (x in 0 until w && y in 0 until h && (x - px) * (x - px) + (y - py) * (y - py) <= r * r) {
                        pixels[y * w + x] = c
                    }
                }
            }
        }
        paintCircle(leftEyeX, leftEyeY, 3, dark)
        paintCircle(rightEyeX, rightEyeY, 3, dark)
        // Paint small dark smile arc below eyes
        for (dx in -4..4) {
            val sx = smileX + dx
            val sy = smileY + if (dx * dx < 4) 1 else 0
            if (sx in 0 until w && sy in 0 until h) pixels[sy * w + sx] = dark
        }
        return pixels
    }

    @Test
    fun `face tracker locks onto real mouth on both light and dark backgrounds`() {
        val w = 112
        val h = 192
        val white = (0xFF shl 24) or (255 shl 16) or (255 shl 8) or 255
        val black = (0xFF shl 24)
        for (bg in listOf(white, black)) {
            val frame = buildSyntheticPetFrame(
                w = w, h = h, bgColor = bg,
                leftEyeX = 45, leftEyeY = 65,
                rightEyeX = 67, rightEyeY = 65,
                smileX = 56, smileY = 71
            )
            val anchor = PetFaceTrackerMath.locateFaceAndMouth(frame, w, h, null)
            assertEquals(1f, anchor.confidence, 0.01f)
            assertEquals(0.50f, anchor.centerXNorm, 0.04f)
            assertEquals(71f / h, anchor.centerYNorm, 0.03f)
            assertTrue("Expected cream face color, got ${anchor.skinColorArgb}", anchor.skinColorArgb != bg)
        }
    }

    @Test
    fun `face tracker tracks head tilt angle accurately`() {
        val w = 112
        val h = 192
        val black = (0xFF shl 24)
        val frame = buildSyntheticPetFrame(
            w = w, h = h, bgColor = black,
            leftEyeX = 45, leftEyeY = 63,
            rightEyeX = 67, rightEyeY = 68,
            smileX = 55, smileY = 72
        )
        val anchor = PetFaceTrackerMath.locateFaceAndMouth(frame, w, h, null)
        assertTrue("Expected positive tilt angle, got ${anchor.tiltDeg}", anchor.tiltDeg > 5f)
    }

    @Test
    fun `pre-buffered streaming words survive jitter buffer before speaking starts`() {
        var lastOpen = 0f
        val engine = LipSyncEngine { open, _, _, _, _ -> lastOpen = open }
        // Text arrives BEFORE AudioTrack begins speaking!
        engine.speakStreamingDelta("Namaste Sukant", nowMs = 1000L)
        val queuedBefore = engine.pendingCueCount()
        assertTrue("Expected queued visemes before speaking", queuedBefore > 4)

        // Tick while still !isSpeaking (during 250ms jitter buffer) — queue must NOT be cleared!
        engine.tick(nowMs = 1050L, isSpeaking = false, acoustic = AudioFrequencyData())
        assertEquals(queuedBefore, engine.pendingCueCount())

        // Now AudioTrack starts speaking with real voice energy -> visemes pop & mouth opens!
        val voiced = AudioFrequencyData(amplitude = 0.55f, pitchHz = 450f, bass = 0.35f, mid = 0.52f, high = 0.12f)
        engine.tick(nowMs = 1250L, isSpeaking = true, acoustic = voiced)
        assertTrue("Expected queue to start popping once voiced speaking begins", engine.pendingCueCount() < queuedBefore)
        engine.tick(nowMs = 1310L, isSpeaking = true, acoustic = voiced)
        assertTrue("Expected mouth to open visibly on voiced speech, got $lastOpen", lastOpen > 0.15f)
    }

    @Test
    fun `acoustic formant classifier differentiates vowels sibilants and silence`() {
        assertEquals(Viseme.SILENCE, LipSyncEngine.classifyAcousticViseme(AudioFrequencyData(amplitude = 0.01f)))
        assertEquals(
            Viseme.SZ,
            LipSyncEngine.classifyAcousticViseme(AudioFrequencyData(amplitude = 0.35f, pitchHz = 2200f, bass = 0.08f, mid = 0.22f, high = 0.42f))
        )
        assertEquals(
            Viseme.OO,
            LipSyncEngine.classifyAcousticViseme(AudioFrequencyData(amplitude = 0.32f, pitchHz = 380f, bass = 0.55f, mid = 0.28f, high = 0.08f))
        )
        assertEquals(
            Viseme.AA,
            LipSyncEngine.classifyAcousticViseme(AudioFrequencyData(amplitude = 0.58f, pitchHz = 520f, bass = 0.32f, mid = 0.56f, high = 0.16f))
        )
    }

    @Test
    fun `barge-in interrupt smoothly closes mouth forward within 80ms`() {
        var lastOpen = 0f
        val engine = LipSyncEngine { open, _, _, _, _ -> lastOpen = open }
        engine.speakStreamingDelta("Aaaa", nowMs = 0L)
        val loud = AudioFrequencyData(amplitude = 0.8f, pitchHz = 500f, bass = 0.4f, mid = 0.7f, high = 0.2f)
        engine.tick(nowMs = 100L, isSpeaking = true, acoustic = loud)
        engine.tick(nowMs = 160L, isSpeaking = true, acoustic = loud)
        val openWhileSpeaking = lastOpen
        assertTrue("Expected mouth open > 0.3 while speaking, got $openWhileSpeaking", openWhileSpeaking > 0.3f)

        engine.interrupt(nowMs = 170L)
        assertEquals(0, engine.pendingCueCount())
        engine.tick(nowMs = 200L, isSpeaking = false, acoustic = AudioFrequencyData())
        val midClose = lastOpen
        assertTrue("Expected smooth forward close (not snap), got mid=$midClose open=$openWhileSpeaking", midClose < openWhileSpeaking && midClose > Viseme.SILENCE.open)
        engine.tick(nowMs = 260L, isSpeaking = false, acoustic = AudioFrequencyData())
        assertEquals(Viseme.SILENCE.open, lastOpen, 0.01f)
    }

    @Test
    fun `defaultForAspect picks letterboxed square mouth anchor for bundled 480x480 clips`() {
        val portrait = PetFaceTrackerMath.defaultForAspect(448f / 768f)
        assertEquals(0.368f, portrait.centerYNorm, 0.001f)

        val square = PetFaceTrackerMath.defaultForAspect(1.0f)
        assertEquals(0.460f, square.centerYNorm, 0.001f)
    }
}
