package com.jarvis.assistant.ui.ultron

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log

/**
 * Plays the arrival sound built by [TakeoverSynth]. The microphone is held closed while it plays
 * ([isPlaying]), so the assistant never mistakes its own sound effect for the user speaking.
 */
object TakeoverSfx {

    private const val TAG = "TakeoverSfx"
    private const val TAIL_MS = 450L

    @Volatile private var playingUntil = 0L
    private var track: AudioTrack? = null
    private val cache = HashMap<TakeoverSynth.Style, ShortArray>()

    fun isPlaying(): Boolean = System.currentTimeMillis() < playingUntil

    @Synchronized
    fun play(style: TakeoverSynth.Style) {
        stop()
        try {
            val pcm = cache.getOrPut(style) { TakeoverSynth.render(style) }
            val bytes = pcm.size * 2
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(TakeoverSynth.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bytes)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            t.write(pcm, 0, pcm.size)
            t.setVolume(0.9f)
            t.play()
            track = t
            playingUntil = System.currentTimeMillis() + (TakeoverSynth.LENGTH_S * 1000f).toLong() + TAIL_MS
        } catch (e: Exception) {
            Log.w(TAG, "Could not play the arrival sound: ${e.message}")
            playingUntil = 0L
        }
    }

    @Synchronized
    fun stop() {
        try { track?.stop() } catch (_: Exception) {}
        try { track?.release() } catch (_: Exception) {}
        track = null
        playingUntil = 0L
    }
}
