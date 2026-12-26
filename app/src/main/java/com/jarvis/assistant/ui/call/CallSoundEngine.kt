package com.jarvis.assistant.ui.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Local soft-sine procedural call sound engine (Section I).
 *
 * Honesty note (Rule 14 / Rule 15): Muse's proprietary internal audio files are not copied here.
 * These are locally synthesized soft-sine chimes tuned to the same warm, calm, unmistakable feel
 * (connect rises, disconnect falls, gentle ringing loop, subtle ticks). Zero network, zero delay,
 * never overlaps itself, respects silent mode for tap/mute ticks while connect/disconnect stay audible
 * on call audio volume.
 */
class CallSoundEngine(context: Context) {

    enum class Sound {
        CONNECT,
        DISCONNECT,
        RINGING_PULSE,
        MUTE,
        UNMUTE,
        ERROR,
        BARGE_IN,
        TAP
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val cache = HashMap<Sound, ShortArray>()
    private var activeTrack: AudioTrack? = null
    private var ringJob: Job? = null
    private val lock = Any()

    init {
        // Synthesize tiny PCM buffers once (~300 KB total RAM)
        for (s in Sound.entries) {
            cache[s] = synthesize(s)
        }
    }

    fun play(sound: Sound) {
        if (sound == Sound.TAP || sound == Sound.MUTE || sound == Sound.UNMUTE) {
            val ringer = audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
            if (ringer != AudioManager.RINGER_MODE_NORMAL) return
        }
        stopRinging()
        scope.launch { playPcmOnce(sound) }
    }

    /** Loops soft ringing chime until [stopRinging] or [play] (e.g. CONNECT / ERROR) stops it immediately. */
    fun startRinging() {
        stopRinging()
        ringJob = scope.launch {
            while (isActive) {
                playPcmOnce(Sound.RINGING_PULSE)
                delay(1_350L)
            }
        }
    }

    fun stopRinging() {
        ringJob?.cancel()
        ringJob = null
        stopActiveTrack()
    }

    fun release() {
        stopRinging()
        scope.cancel()
        synchronized(lock) { cache.clear() }
    }

    private fun stopActiveTrack() {
        synchronized(lock) {
            val t = activeTrack
            activeTrack = null
            if (t != null) {
                runCatching { t.pause() }
                runCatching { t.flush() }
                runCatching { t.release() }
            }
        }
    }

    private fun playPcmOnce(sound: Sound) {
        val pcm = synchronized(lock) { cache[sound] } ?: return
        stopActiveTrack()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val byteLen = pcm.size * 2
        try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(byteLen, AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            synchronized(lock) { activeTrack = track }
            track.play()
            val sleepMs = (pcm.size * 1000L) / SAMPLE_RATE + 40L
            Thread.sleep(sleepMs)
            synchronized(lock) {
                if (activeTrack === track) activeTrack = null
            }
            runCatching { track.stop() }
            runCatching { track.release() }
        } catch (t: Throwable) {
            Log.w(TAG, "CallSoundEngine failed for $sound: ${t.message}")
        }
    }

    companion object {
        private const val TAG = "CallSoundEngine"
        private const val SAMPLE_RATE = 24_000

        /** Pure-JVM soft-sine waveform generator so chimes can also be sanity-tested without Android. */
        internal fun synthesize(sound: Sound): ShortArray = when (sound) {
            // Rising warm harmonic pair (C5 -> G5)
            Sound.CONNECT -> renderChime(listOf(Tone(523.25, 0, 190, 0.28), Tone(783.99, 100, 290, 0.26)))
            // Falling warm harmonic pair (E5 -> A4)
            Sound.DISCONNECT -> renderChime(listOf(Tone(659.25, 0, 180, 0.25), Tone(440.0, 95, 290, 0.24)))
            // Gentle double chime pulse for connecting/ringing
            Sound.RINGING_PULSE -> renderChime(listOf(Tone(440.0, 0, 240, 0.16), Tone(554.37, 170, 290, 0.14)))
            // Soft downward tick
            Sound.MUTE -> renderChime(listOf(Tone(420.0, 0, 85, 0.16)))
            // Soft upward tick
            Sound.UNMUTE -> renderChime(listOf(Tone(620.0, 0, 85, 0.16)))
            // Low gentle double-bump error tone
            Sound.ERROR -> renderChime(listOf(Tone(280.0, 0, 140, 0.24), Tone(220.0, 150, 200, 0.22)))
            // Tiny crisp neutral tick on barge-in
            Sound.BARGE_IN -> renderChime(listOf(Tone(510.0, 0, 55, 0.12)))
            // Subtle tactile tap
            Sound.TAP -> renderChime(listOf(Tone(680.0, 0, 35, 0.09)))
        }

        private data class Tone(val freqHz: Double, val startMs: Int, val durationMs: Int, val gain: Double)

        private fun renderChime(tones: List<Tone>): ShortArray {
            val totalMs = tones.maxOf { it.startMs + it.durationMs } + 25
            val totalSamples = (SAMPLE_RATE * totalMs) / 1000
            val mix = DoubleArray(totalSamples)

            for (t in tones) {
                val startIdx = (SAMPLE_RATE * t.startMs) / 1000
                val len = (SAMPLE_RATE * t.durationMs) / 1000
                for (i in 0 until len) {
                    val idx = startIdx + i
                    if (idx >= totalSamples) break
                    val sec = i.toDouble() / SAMPLE_RATE
                    val norm = i.toDouble() / len.coerceAtLeast(1)
                    // Smooth 14ms cosine-like attack + gentle exponential decay
                    val attack = (i.toDouble() / (SAMPLE_RATE * 0.014)).coerceAtMost(1.0)
                    val decay = exp(-3.4 * norm)
                    val env = attack * decay
                    // Fundamental + faint 2nd harmonic for warm organic feel
                    val wave = sin(2.0 * PI * t.freqHz * sec) + 0.14 * sin(2.0 * PI * (t.freqHz * 2.0) * sec)
                    mix[idx] += wave * t.gain * env
                }
            }

            return ShortArray(totalSamples) { i ->
                (mix[i].coerceIn(-0.98, 0.98) * 32767.0).toInt().toShort()
            }
        }
    }
}
