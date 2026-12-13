package com.jarvis.assistant.ui.ultron

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Builds the sound of Ultron's arrival as raw 16-bit mono PCM, no audio files needed. Pure Kotlin so it can be tested
 * on the JVM. Two scores, matching the two animations:
 *  - BREACH (from Jarvis): rising machine drone, alarm beeps, cracking glass, digital stutter, a riser, then the slam.
 *  - CORRUPTION (from Kyraa): a music box that goes flat and wrong, a heartbeat that races and flatlines, dread, then the slam.
 * Both end in a deep boom at [BOOM_AT_S], the instant his mark lands on screen.
 */
object TakeoverSynth {

    enum class Style { BREACH, CORRUPTION }

    const val SAMPLE_RATE = 22_050
    const val LENGTH_S = 4.4f
    const val BOOM_AT_S = 3.6f
    /** When each heartbeat lands in the Kyraa score (they race, then the line goes flat at [FLATLINE_AT_S]). The animation pulses on the same beats. */
    val HEARTBEATS_S = floatArrayOf(0.6f, 1.35f, 1.935f, 2.29f)
    const val FLATLINE_AT_S = 2.35f
    private const val TWO_PI = (2.0 * PI).toFloat()

    fun render(style: Style): ShortArray {
        val n = (LENGTH_S * SAMPLE_RATE).toInt()
        val out = FloatArray(n)
        val rnd = Random(if (style == Style.BREACH) 11 else 22)
        when (style) {
            Style.BREACH -> breach(out, rnd)
            Style.CORRUPTION -> corruption(out, rnd)
        }
        boom(out, BOOM_AT_S)
        return finish(out)
    }

    // ---------------------------------------------------------------------------------------------------------

    private fun breach(out: FloatArray, rnd: Random) {
        // machine drone climbing in pitch and volume toward the slam
        var ph = 0f
        add(out, 0f, LENGTH_S) { t ->
            val f = 40f + 38f * (t / BOOM_AT_S).coerceAtMost(1f)
            ph += TWO_PI * f / SAMPLE_RATE
            (sin(ph) + 0.5f * sin(ph * 2.003f)) * (0.07f + 0.22f * (t / BOOM_AT_S).coerceAtMost(1f))
        }
        // breach alarm: alternating square beeps
        for (k in 0 until 8) {
            val f = if (k % 2 == 0) 880f else 660f
            add(out, 0.45f + k * 0.2f, 0.16f) { t ->
                val s = if (sin(TWO_PI * f * t) > 0f) 1f else -1f
                s * 0.07f * attackRelease(t, 0.16f, 0.004f, 0.03f)
            }
        }
        // glass cracking: sharp, bright transients
        for (at in floatArrayOf(1.5f, 1.95f, 2.45f, 2.8f)) {
            var prev = 0f
            add(out, at, 0.25f) { t ->
                val nz = rnd.nextFloat() * 2f - 1f
                val hp = nz - prev
                prev = nz
                hp * exp(-t * 26f) * 0.4f
            }
        }
        // digital stutter bursts
        repeat(8) {
            val st = 1.0f + rnd.nextFloat() * 2.3f
            val d = 0.03f + rnd.nextFloat() * 0.05f
            val f = 200f + rnd.nextFloat() * 1800f
            add(out, st, d) { t -> (if (sin(TWO_PI * f * t) > 0f) 1f else -1f) * 0.1f + (rnd.nextFloat() - 0.5f) * 0.2f }
        }
        riser(out, 2.55f, 1.05f, 0.3f)
    }

    private fun corruption(out: FloatArray, rnd: Random) {
        // a music box that slowly goes flat and wrong
        val notes = floatArrayOf(1046.5f, 1318.5f, 1568f, 1318.5f, 1046.5f, 1568f, 1318.5f)
        for ((i, base) in notes.withIndex()) {
            val sag = if (i >= 3) 1f - 0.07f * (i - 2) else 1f
            val f = base * sag
            add(out, 0.1f + i * 0.3f, 0.9f) { t ->
                (sin(TWO_PI * f * t) * exp(-t * 5f) * 0.17f + sin(TWO_PI * f * 2.01f * t) * exp(-t * 9f) * 0.06f)
            }
        }
        // heartbeat that races, then a flatline tone
        for (at in HEARTBEATS_S) {
            add(out, at, 0.16f) { t -> sin(TWO_PI * 58f * t) * exp(-t * 22f) * 0.7f }
            add(out, at + 0.17f, 0.14f) { t -> sin(TWO_PI * 52f * t) * exp(-t * 24f) * 0.45f }
        }
        add(out, FLATLINE_AT_S, 0.8f) { t -> sin(TWO_PI * 1000f * t) * 0.09f * attackRelease(t, 0.8f, 0.006f, 0.01f) }
        // dread: two low notes beating against each other, getting louder
        add(out, 1.2f, LENGTH_S - 1.2f) { t ->
            val k = (t / 2.4f).coerceAtMost(1f)
            (sin(TWO_PI * 48f * t) + sin(TWO_PI * 51.3f * t)) * (0.05f + 0.17f * k)
        }
        // whispering hiss that creeps in after the flatline
        var lp = 0f
        add(out, 3.0f, 0.65f) { t ->
            lp += 0.35f * ((rnd.nextFloat() * 2f - 1f) - lp)
            lp * 0.28f * (t / 0.65f)
        }
    }

    private fun riser(out: FloatArray, startS: Float, durS: Float, gain: Float) {
        var lp = 0f
        val rnd = Random(5)
        add(out, startS, durS) { t ->
            lp += 0.25f * ((rnd.nextFloat() * 2f - 1f) - lp)
            val k = t / durS
            lp * gain * k * k
        }
    }

    /** The slam: a deep falling sine, a burst of low noise and a cold metallic ring. */
    private fun boom(out: FloatArray, at: Float) {
        var ph = 0f
        add(out, at, 1.3f) { t ->
            val f = 28f + 130f * exp(-t * 2.6f)
            ph += TWO_PI * f / SAMPLE_RATE
            sin(ph) * exp(-t * 2.2f) * 0.95f
        }
        var lp = 0f
        val rnd = Random(9)
        add(out, at, 0.7f) { t ->
            lp += 0.12f * ((rnd.nextFloat() * 2f - 1f) - lp)
            lp * exp(-t * 6f) * 1.6f
        }
        add(out, at, 0.9f) { t -> sin(TWO_PI * 210f * t) * sin(TWO_PI * 317f * t) * exp(-t * 5f) * 0.18f }
    }

    // ---------------------------------------------------------------------------------------------------------

    private inline fun add(out: FloatArray, startS: Float, durS: Float, gen: (Float) -> Float) {
        val s0 = (startS * SAMPLE_RATE).toInt()
        val count = (durS * SAMPLE_RATE).toInt()
        for (i in 0 until count) {
            val idx = s0 + i
            if (idx < 0 || idx >= out.size) break
            out[idx] += gen(i / SAMPLE_RATE.toFloat())
        }
    }

    private fun attackRelease(t: Float, total: Float, attack: Float, release: Float): Float {
        val a = (t / attack).coerceIn(0f, 1f)
        val r = ((total - t) / release).coerceIn(0f, 1f)
        return a * r
    }

    /** Fades the ends, scales the loudest point to 0.9 and converts to 16-bit. */
    private fun finish(out: FloatArray): ShortArray {
        var peak = 0.0001f
        for (v in out) if (kotlin.math.abs(v) > peak) peak = kotlin.math.abs(v)
        val scale = 0.9f / peak
        val fadeIn = (0.03f * SAMPLE_RATE).toInt()
        val fadeOut = (0.15f * SAMPLE_RATE).toInt()
        val pcm = ShortArray(out.size)
        for (i in out.indices) {
            var g = scale
            if (i < fadeIn) g *= i / fadeIn.toFloat()
            if (i > out.size - fadeOut) g *= (out.size - i) / fadeOut.toFloat()
            pcm[i] = (out[i] * g * 32767f).toInt().coerceIn(-32767, 32767).toShort()
        }
        return pcm
    }
}
