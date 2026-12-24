package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class AudioPlayer(
    private val onPlaybackStateChanged: (isPlaying: Boolean) -> Unit,
    private val onPlaybackAmplitude: (amplitude: Float) -> Unit,
    private val onPlaybackFrame: ((AudioFrequencyData) -> Unit)? = null
) {
    private class ScheduledAcousticFrame(val playAtNanos: Long, val frame: AudioFrequencyData)

    companion object {
        private const val TAG = "AudioPlayer"
        const val SAMPLE_RATE = 24000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_OUT_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        // 25ms window at 24kHz 16-bit mono = 600 samples = 1200 bytes (~40Hz syllable/formant precision).
        private const val WINDOW_BYTES = 1200
        private const val MAX_SCHEDULED_FRAMES = 180
    }

    private var audioTrack: AudioTrack? = null
    private val trackLock = Any()
    private val audioQueue = LinkedBlockingQueue<ByteArray>()
    private val isRunning = AtomicBoolean(false)
    private val isPlayingState = AtomicBoolean(false)
    private var playbackThread: Thread? = null

    init {
        initAudioTrack()
    }

    private fun initAudioTrack() {
        val minBufferSize = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        // 96,000 bytes = 2 full seconds of 24kHz 16-bit mono PCM headroom.
        // Guarantees zero buffer underruns across network jitter and prevents deadlock.
        val bufferSize = maxOf(minBufferSize * 8, 96000)

        // USAGE_MEDIA maps to STREAM_MUSIC, ensuring audio plays strictly through the
        // phone's LOUDSPEAKER (or connected headphones), NEVER the call earpiece speaker.
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(CHANNEL_CONFIG)
            .setEncoding(AUDIO_FORMAT)
            .build()

        // Standard performance mode prevents MediaTek/Qualcomm FastMixer DMA ring buffer underrun loops ("aaaaaaaa")
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioTrack = track
    }

    private val isTurnComplete = AtomicBoolean(false)
    /** Bumped by every flush so audio picked up before an interruption is never played after it. */
    private val flushGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    /** Wall-clock time (nanoTime) at which everything handed to the speaker so far will have finished sounding. */
    @Volatile private var playEndNanos = 0L

    /** Speaker-time-aligned 25ms acoustic frames so lip-sync matches the exact sound leaving the speaker. */
    private val frameLock = Any()
    private val scheduledFrames = ArrayDeque<ScheduledAcousticFrame>()

    /** Returns the exact 25ms acoustic frame currently leaving the speaker (or silence if idle/empty). */
    fun currentPlaybackFrame(nowNanos: Long = System.nanoTime()): AudioFrequencyData {
        synchronized(frameLock) {
            // Discard stale frames older than 35ms behind wall-clock playback time.
            while (scheduledFrames.size > 1 && scheduledFrames.first().playAtNanos + 35_000_000L < nowNanos) {
                scheduledFrames.removeFirst()
            }
            val head = scheduledFrames.firstOrNull() ?: return AudioFrequencyData()
            // If we haven't reached the head frame yet, wait briefly instead of running ahead.
            if (head.playAtNanos > nowNanos + 40_000_000L) return AudioFrequencyData()
            return head.frame
        }
    }

    private fun scheduleAcousticFrames(chunk: ByteArray, writtenBytes: Int, startPlayNanos: Long) {
        if (writtenBytes < 16) return
        val endOffset = writtenBytes and 1.inv()
        val bytesPerMs = SAMPLE_RATE * 2 / 1000
        var offset = 0
        synchronized(frameLock) {
            while (offset < endOffset) {
                val len = minOf(WINDOW_BYTES, endOffset - offset) and 1.inv()
                if (len < 16) break
                val playAt = startPlayNanos + (offset.toLong() / bytesPerMs) * 1_000_000L
                val frame = AudioUtils.analyzeFrequency(chunk, len, sampleRate = SAMPLE_RATE, offset = offset)
                scheduledFrames.addLast(ScheduledAcousticFrame(playAt, frame))
                while (scheduledFrames.size > MAX_SCHEDULED_FRAMES) {
                    scheduledFrames.removeFirst()
                }
                offset += len
            }
        }
    }

    private fun clearScheduledFrames() {
        synchronized(frameLock) { scheduledFrames.clear() }
    }

    /** Milliseconds of already-queued or already-written speech still to be heard; 0 when the speaker is silent. */
    fun remainingMs(): Long {
        val tail = (playEndNanos - System.nanoTime()) / 1_000_000L
        val queuedBytes = audioQueue.sumOf { it.size }
        val queuedMs = queuedBytes * 1000L / (SAMPLE_RATE * 2)
        return maxOf(0L, tail) + queuedMs
    }

    private fun noteWritten(bytes: Int): Long {
        val now = System.nanoTime()
        val startPlay = maxOf(playEndNanos, now)
        val durationNanos = bytes.toLong() * 1_000_000_000L / (SAMPLE_RATE * 2)
        playEndNanos = startPlay + durationNanos
        return startPlay
    }

    fun notifyTurnComplete() {
        isTurnComplete.set(true)
    }

    fun start() {
        if (isRunning.get()) return
        isRunning.set(true)

        playbackThread = Thread {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            } catch (_: Exception) {}
            var silenceCounter = 0
            while (isRunning.get()) {
                try {
                    // If not currently playing, wait for chunks and start AudioTrack before writing
                    if (!isPlayingState.get()) {
                        val firstChunk = audioQueue.poll(30, TimeUnit.MILLISECONDS)
                        if (firstChunk != null && firstChunk.isNotEmpty()) {
                            isTurnComplete.set(false)
                            // Short jitter buffer: collect about a quarter of a second of speech before starting, so a
                            // slow network does not make the first words stutter.
                            val generation = flushGeneration.get()
                            val pending = ArrayList<ByteArray>()
                            pending.add(firstChunk)
                            var buffered = firstChunk.size
                            val prebufferUntil = System.nanoTime() + 250_000_000L
                            while (buffered < 12_000 && System.nanoTime() < prebufferUntil && !isTurnComplete.get()) {
                                val more = audioQueue.poll(15, TimeUnit.MILLISECONDS) ?: continue
                                if (more.isNotEmpty()) { pending.add(more); buffered += more.size }
                            }
                            if (generation != flushGeneration.get()) continue
                            isPlayingState.set(true)
                            silenceCounter = 0
                            onPlaybackStateChanged(true)

                            // Start hardware track immediately so write() streams smoothly without blocking
                            synchronized(trackLock) {
                                audioTrack?.let { track ->
                                    if (track.state == AudioTrack.STATE_INITIALIZED && track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                                        try {
                                            track.play()
                                        } catch (e: Exception) {
                                            Log.e(TAG, "Error calling play(): ${e.message}")
                                        }
                                    }
                                }
                            }

                            for (piece in pending) {
                                if (generation != flushGeneration.get()) break
                                writeToTrack(piece)
                            }
                            val liveFrame = currentPlaybackFrame()
                            onPlaybackFrame?.invoke(liveFrame)
                            onPlaybackAmplitude(liveFrame.amplitude)
                        }
                        continue
                    }

                    // Currently playing: stream incoming chunks to the hardware AudioTrack
                    val chunk = audioQueue.poll(20, TimeUnit.MILLISECONDS)
                    if (chunk != null && chunk.isNotEmpty()) {
                        silenceCounter = 0
                        writeToTrack(chunk)
                        val liveFrame = currentPlaybackFrame()
                        onPlaybackFrame?.invoke(liveFrame)
                        onPlaybackAmplitude(liveFrame.amplitude)
                    } else {
                        silenceCounter++
                        // Emit live speaker-aligned acoustic frame even between network packets so lip-sync stays exact.
                        if (isPlayingState.get()) {
                            val liveFrame = currentPlaybackFrame()
                            onPlaybackFrame?.invoke(liveFrame)
                            onPlaybackAmplitude(liveFrame.amplitude)
                        }
                        // Clean turn completion:
                        // 1. If Gemini signaled turnComplete: wait 6 cycles (~120ms) of empty queue
                        //    so the hardware AudioTrack buffer has rendered out to the speaker cleanly.
                        // 2. If Gemini is still generating (turnComplete not yet received): wait 25 cycles (~500ms)
                        //    to tolerate normal chunk gaps and network jitter without cutting off speech.
                        val shouldFinish = (isTurnComplete.get() && silenceCounter >= 6) || (silenceCounter >= 25)

                        if (shouldFinish && isPlayingState.get()) {
                            clearScheduledFrames()
                            isPlayingState.set(false)
                            onPlaybackStateChanged(false)
                            onPlaybackFrame?.invoke(AudioFrequencyData())
                            onPlaybackAmplitude(0f)
                        }
                    }
                } catch (e: InterruptedException) {
                    break
                } catch (e: Exception) {
                    Log.e(TAG, "Error in playback worker: ${e.message}")
                }
            }
        }.apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun enqueueAudio(pcmData: ByteArray) {
        if (pcmData.size >= 16) {
            val validLen = pcmData.size and 1.inv()
            val aligned = if (validLen == pcmData.size) pcmData else pcmData.copyOf(validLen)
            audioQueue.offer(aligned)
        }
    }

    /**
     * Instantly flushes audio playback upon interruption.
     */
    fun flush() {
        flushGeneration.incrementAndGet()
        audioQueue.clear()
        clearScheduledFrames()
        playEndNanos = 0L
        isTurnComplete.set(true)
        synchronized(trackLock) {
            try {
                audioTrack?.let {
                    if (it.state == AudioTrack.STATE_INITIALIZED) {
                        try { it.pause() } catch (_: Exception) {}
                        try { it.flush() } catch (_: Exception) {}
                        try { it.stop() } catch (_: Exception) {}
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error flushing AudioTrack: ${e.message}")
            }
        }
        if (isPlayingState.getAndSet(false)) {
            onPlaybackStateChanged(false)
            onPlaybackFrame?.invoke(AudioFrequencyData())
            onPlaybackAmplitude(0f)
        }
    }

    fun isPlaying(): Boolean = isPlayingState.get() || !audioQueue.isEmpty()

    fun hasQueuedAudio(): Boolean = isPlayingState.get() || !audioQueue.isEmpty()

    fun release() {
        isRunning.set(false)
        playbackThread?.interrupt()
        playbackThread = null
        audioQueue.clear()

        synchronized(trackLock) {
            try {
                audioTrack?.let {
                    if (it.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        it.stop()
                    }
                    it.release()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error releasing AudioTrack: ${e.message}")
            } finally {
                audioTrack = null
            }
        }
    }

    private fun writeToTrack(chunk: ByteArray) {
        synchronized(trackLock) {
            var track = audioTrack
            if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
                initAudioTrack()
                track = audioTrack
            }
            track?.let { t ->
                if (t.state == AudioTrack.STATE_INITIALIZED && t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    try { t.play() } catch (_: Exception) {}
                }
                val written = t.write(chunk, 0, chunk.size)
                if (written > 0) {
                    val startPlay = noteWritten(written)
                    scheduleAcousticFrames(chunk, written, startPlay)
                }
                if (written < 0) {
                    Log.w(TAG, "AudioTrack write failed ($written). Reinitializing AudioTrack...")
                    try { t.release() } catch (_: Exception) {}
                    initAudioTrack()
                    audioTrack?.let { reloaded ->
                        try {
                            if (reloaded.state == AudioTrack.STATE_INITIALIZED) {
                                reloaded.play()
                                reloaded.write(chunk, 0, chunk.size)
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Error playing recreated track: ${e.message}")
                        }
                    }
                }
            }
        }
    }
}
