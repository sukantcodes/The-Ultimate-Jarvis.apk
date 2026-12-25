package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.jarvis.assistant.ui.call.lipsync.AcousticMouthFrame
import com.jarvis.assistant.ui.call.lipsync.AdaptiveSpeechGain
import com.jarvis.assistant.ui.call.lipsync.LipSyncDsp
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class AudioPlayer(
    private val onPlaybackStateChanged: (isPlaying: Boolean) -> Unit,
    private val onPlaybackAmplitude: (amplitude: Float) -> Unit,
    private val onPlaybackFrame: ((AudioFrequencyData) -> Unit)? = null
) {
    /** Sample-coordinate indexed 20ms acoustic frame aligned directly to AudioTrack's hardware playhead. */
    private class ScheduledAcousticFrame(
        val startSample: Long,
        val endSample: Long,
        val mouth: AcousticMouthFrame
    )

    companion object {
        private const val TAG = "AudioPlayer"
        const val SAMPLE_RATE = 24000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_OUT_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        // 20ms window at 24kHz 16-bit mono = 480 samples = 960 bytes (tight 50Hz syllable/formant alignment).
        private const val WINDOW_BYTES = 960
        private const val PREBUFFER_BYTES = 4800 // ~100ms startup buffer for instant live response without stutter
        private const val PREBUFFER_WAIT_NANOS = 100_000_000L
        private const val MAX_SCHEDULED_FRAMES = 320
        private const val HEAD_STALL_FALLBACK_MS = 120L
    }

    private var audioTrack: AudioTrack? = null
    private val trackLock = Any()
    private val audioQueue = LinkedBlockingQueue<ByteArray>()
    private val isRunning = AtomicBoolean(false)
    private val isPlayingState = AtomicBoolean(false)
    private var playbackThread: Thread? = null

    private val isTurnComplete = AtomicBoolean(false)
    /** Bumped by every flush so audio picked up before an interruption is never played after it. */
    private val flushGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    /** Wall-clock estimate for remainingMs() tail reporting. */
    @Volatile private var playEndNanos = 0L

    /** Hardware DAC playhead tracking (wrap-safe unsigned 32-bit -> monotonic 64-bit sample counter). */
    private val frameLock = Any()
    private val scheduledFrames = ArrayDeque<ScheduledAcousticFrame>()
    private val speechGain = AdaptiveSpeechGain()
    private var totalSamplesWritten = 0L
    private var lastRawHead = 0L
    private var hardwareHeadSamples = 0L
    private var lastHeadAdvanceNanos = 0L
    private var headHasMoved = false
    private var lastObservedWriteStartNanos = 0L

    init {
        initAudioTrack()
    }

    private fun initAudioTrack() {
        val minBufferSize = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        // 96,000 bytes = 2 full seconds of 24kHz 16-bit mono PCM headroom to eliminate underruns.
        val bufferSize = maxOf(minBufferSize * 8, 96000)

        // USAGE_MEDIA maps to STREAM_MUSIC, playing through loudspeaker or connected headset (never earpiece).
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(CHANNEL_CONFIG)
            .setEncoding(AUDIO_FORMAT)
            .build()

        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioTrack = track
        resetPlaybackClockLocked()
    }

    private fun resetPlaybackClockLocked() {
        synchronized(frameLock) {
            scheduledFrames.clear()
            speechGain.reset()
            totalSamplesWritten = 0L
            lastRawHead = 0L
            hardwareHeadSamples = 0L
            lastHeadAdvanceNanos = 0L
            headHasMoved = false
            lastObservedWriteStartNanos = 0L
        }
    }

    /**
     * Reads the exact sample position currently leaving the speaker using `AudioTrack.getPlaybackHeadPosition()`,
     * immune to DMA startup latency, AudioTrack buffer depth, and 32-bit wraparound.
     */
    private fun currentHardwareSampleLocked(): Long {
        val now = System.nanoTime()
        val track = audioTrack
        if (track != null && track.state == AudioTrack.STATE_INITIALIZED) {
            val rawUnsigned = runCatching { track.playbackHeadPosition.toLong() and 0xFFFF_FFFFL }.getOrDefault(lastRawHead)
            if (rawUnsigned != lastRawHead) {
                val delta = if (rawUnsigned >= lastRawHead) {
                    rawUnsigned - lastRawHead
                } else {
                    // Unsigned 32-bit wraparound protection (~49.7 hours at 24kHz)
                    (0x1_0000_0000L - lastRawHead) + rawUnsigned
                }
                lastRawHead = rawUnsigned
                hardwareHeadSamples += delta
                lastHeadAdvanceNanos = now
                headHasMoved = true
            }
        }
        // If hardware playhead hasn't reported movement yet (first ~20ms of start or silent OEM HAL),
        // stay strictly bounded behind totalSamplesWritten without running ahead of speaker output.
        val extrapolated = when {
            headHasMoved -> {
                val sinceAdvanceMs = ((now - lastHeadAdvanceNanos) / 1_000_000L).coerceIn(0L, HEAD_STALL_FALLBACK_MS)
                hardwareHeadSamples + (sinceAdvanceMs * SAMPLE_RATE / 1000L)
            }
            lastObservedWriteStartNanos > 0L -> {
                val elapsedMs = ((now - lastObservedWriteStartNanos) / 1_000_000L).coerceIn(0L, 180L)
                // Compensate conservative ~40ms initial AudioTrack startup latency before first head tick.
                ((elapsedMs - 40L).coerceAtLeast(0L)) * SAMPLE_RATE / 1000L
            }
            else -> 0L
        }
        return extrapolated.coerceIn(0L, totalSamplesWritten)
    }

    /**
     * Returns the exact 20ms formant mouth frame leaving the speaker right now (±10ms accuracy).
     * Never drifts ahead of AudioTrack DMA latency and closes immediately on flush/silence.
     */
    fun currentMouthFrame(): AcousticMouthFrame {
        if (!isPlayingState.get()) return AcousticMouthFrame.SILENCE
        val samplePos = synchronized(trackLock) { currentHardwareSampleLocked() }
        synchronized(frameLock) {
            while (scheduledFrames.size > 1 && scheduledFrames.first().endSample <= samplePos) {
                scheduledFrames.removeFirst()
            }
            val head = scheduledFrames.firstOrNull() ?: return AcousticMouthFrame.SILENCE
            // If DAC hasn't reached the head slice yet, report silence so mouth never opens before sound.
            if (samplePos + (SAMPLE_RATE / 100L) < head.startSample) return AcousticMouthFrame.SILENCE
            if (samplePos > head.endSample + (SAMPLE_RATE / 12L)) return AcousticMouthFrame.SILENCE
            return head.mouth
        }
    }

    /** Returns the backward-compatible [AudioFrequencyData] currently leaving the speaker. */
    fun currentPlaybackFrame(nowNanos: Long = System.nanoTime()): AudioFrequencyData =
        currentMouthFrame().frequencyData

    private fun scheduleAcousticFrames(chunk: ByteArray, writtenBytes: Int, startSample: Long) {
        if (writtenBytes < 16) return
        val endOffset = writtenBytes and 1.inv()
        var offset = 0
        var cursorSample = startSample
        synchronized(frameLock) {
            if (lastObservedWriteStartNanos == 0L) {
                lastObservedWriteStartNanos = System.nanoTime()
            }
            while (offset < endOffset) {
                val len = minOf(WINDOW_BYTES, endOffset - offset) and 1.inv()
                if (len < 16) break
                val samplesInSlice = (len / 2).toLong()
                val mouth = LipSyncDsp.analyzeFrame(
                    pcmBytes = chunk,
                    length = len,
                    sampleRate = SAMPLE_RATE,
                    offset = offset,
                    gain = speechGain
                )
                scheduledFrames.addLast(
                    ScheduledAcousticFrame(
                        startSample = cursorSample,
                        endSample = cursorSample + samplesInSlice,
                        mouth = mouth
                    )
                )
                while (scheduledFrames.size > MAX_SCHEDULED_FRAMES) {
                    scheduledFrames.removeFirst()
                }
                cursorSample += samplesInSlice
                offset += len
            }
        }
    }

    private fun clearScheduledFrames() {
        resetPlaybackClockLocked()
    }

    /** Milliseconds of already-queued or already-written speech still to be heard; 0 when silent. */
    fun remainingMs(): Long {
        val sampleRemainingMs = synchronized(trackLock) {
            val head = currentHardwareSampleLocked()
            ((totalSamplesWritten - head).coerceAtLeast(0L) * 1000L) / SAMPLE_RATE
        }
        val tail = ((playEndNanos - System.nanoTime()) / 1_000_000L).coerceAtLeast(0L)
        val queuedBytes = audioQueue.sumOf { it.size }
        val queuedMs = queuedBytes * 1000L / (SAMPLE_RATE * 2)
        return maxOf(sampleRemainingMs, tail) + queuedMs
    }

    private fun noteWritten(bytes: Int): Long {
        val now = System.nanoTime()
        val durationNanos = bytes.toLong() * 1_000_000_000L / (SAMPLE_RATE * 2)
        playEndNanos = maxOf(playEndNanos, now) + durationNanos
        val startSample: Long
        synchronized(frameLock) {
            startSample = totalSamplesWritten
            totalSamplesWritten += (bytes / 2).toLong()
        }
        return startSample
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
                    if (!isPlayingState.get()) {
                        val firstChunk = audioQueue.poll(20, TimeUnit.MILLISECONDS)
                        if (firstChunk != null && firstChunk.isNotEmpty()) {
                            isTurnComplete.set(false)
                            // Short 100ms jitter buffer: immediate mouth/audio onset with zero stutter.
                            val generation = flushGeneration.get()
                            val pending = ArrayList<ByteArray>()
                            pending.add(firstChunk)
                            var buffered = firstChunk.size
                            val prebufferUntil = System.nanoTime() + PREBUFFER_WAIT_NANOS
                            while (buffered < PREBUFFER_BYTES && System.nanoTime() < prebufferUntil && !isTurnComplete.get()) {
                                val more = audioQueue.poll(10, TimeUnit.MILLISECONDS) ?: continue
                                if (more.isNotEmpty()) { pending.add(more); buffered += more.size }
                            }
                            if (generation != flushGeneration.get()) continue
                            isPlayingState.set(true)
                            silenceCounter = 0
                            onPlaybackStateChanged(true)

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

                    val chunk = audioQueue.poll(16, TimeUnit.MILLISECONDS)
                    if (chunk != null && chunk.isNotEmpty()) {
                        silenceCounter = 0
                        writeToTrack(chunk)
                        val liveFrame = currentPlaybackFrame()
                        onPlaybackFrame?.invoke(liveFrame)
                        onPlaybackAmplitude(liveFrame.amplitude)
                    } else {
                        silenceCounter++
                        val remainingSamples = synchronized(trackLock) {
                            (totalSamplesWritten - currentHardwareSampleLocked()).coerceAtLeast(0L)
                        }
                        if (isPlayingState.get()) {
                            val liveFrame = currentPlaybackFrame()
                            onPlaybackFrame?.invoke(liveFrame)
                            onPlaybackAmplitude(liveFrame.amplitude)
                        }
                        // Finish cleanly once DAC finishes draining after turnComplete (or ~480ms idle safety timeout).
                        val dacDrained = remainingSamples <= (SAMPLE_RATE / 40L) // <= 25ms left
                        val shouldFinish = (isTurnComplete.get() && dacDrained && silenceCounter >= 4) ||
                            (isTurnComplete.get() && silenceCounter >= 20) ||
                            (silenceCounter >= 32)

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

    /** Instantly flushes audio playback and mouth schedule upon interruption. */
    fun flush() {
        flushGeneration.incrementAndGet()
        audioQueue.clear()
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
            resetPlaybackClockLocked()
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
                resetPlaybackClockLocked()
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
                    val startSample = noteWritten(written)
                    scheduleAcousticFrames(chunk, written, startSample)
                }
                if (written < 0) {
                    Log.w(TAG, "AudioTrack write failed ($written). Reinitializing AudioTrack...")
                    try { t.release() } catch (_: Exception) {}
                    initAudioTrack()
                    audioTrack?.let { reloaded ->
                        try {
                            if (reloaded.state == AudioTrack.STATE_INITIALIZED) {
                                reloaded.play()
                                val retryWritten = reloaded.write(chunk, 0, chunk.size)
                                if (retryWritten > 0) {
                                    val startSample = noteWritten(retryWritten)
                                    scheduleAcousticFrames(chunk, retryWritten, startSample)
                                }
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
