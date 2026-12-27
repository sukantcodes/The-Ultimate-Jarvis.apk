package com.jarvis.assistant.audio.wake

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.util.Log
import com.jarvis.assistant.audio.AudioUtils
import com.jarvis.assistant.audio.OnDeviceVoiceActivityDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Explicit 4-state machine for the unified single-mic wake pipeline (Section E).
 */
enum class WakePipelineState {
    /** Keyword spotter + VAD only. Audio rotates strictly in 3s RAM ring buffer, never saved. */
    SLEEP_LISTENING,
    /** Actively streaming live audio (plus pre-wake buffer) to ASR / Gemini. */
    AWAKE,
    /** Task/tool work is running; mic stays live for mid-work questions & steering. */
    WORKING,
    /** Assistant audio/TTS is playing; KWS is OFF to prevent self-wake, AEC + VAD stay ON for barge-in. */
    SPEAKING
}

/** Snapshot emitted immediately when a wake phrase fires. */
data class WakeEvent(
    val hit: KwsHit,
    /** Pre-wake RAM ring buffer window (default 1.5s) for uninterrupted opening words & pre-wake context memory. */
    val preWakePcm: ByteArray,
    val detectedAtMs: Long = System.currentTimeMillis()
)

/**
 * Single owner of the `AudioRecord` microphone stream across standby wake, active speech,
 * mid-work steering, and AEC-backed barge-in (Section E Phase 1–3).
 *
 * Replaces the old Vosk SpeechService -> close -> AudioRecorder -> close -> Vosk rotation
 * so opening words are never cut and mic handoff latency disappears.
 */
class WakeAudioPipeline(
    private val spotter: KeywordSpotter,
    private val mediaPlayingProvider: () -> Boolean,
    private val preWakeMsProvider: () -> Long = { WakeSettings.DEFAULT_PRE_WAKE_MS },
    private val voiceThresholdProvider: () -> Float = { 0.028f },
    private val callbacks: Callbacks
) {
    interface Callbacks {
        /** Fired immediately (locally, <250ms target) on wake hit before any network connect. */
        fun onLocalWakeAck(event: WakeEvent)
        /** Fired in AWAKE / WORKING for each live 20ms PCM chunk. */
        fun onLiveAudioChunk(chunk: ByteArray, amplitude: Float, isSpeech: Boolean)
        /** Fired in SPEAKING when VAD detects probable user barge-in voice. */
        fun onBargeInCandidate(chunk: ByteArray, preSpeechPcm: ByteArray, amplitude: Float)
        /** Fired on pipeline error (e.g. AudioRecord busy / revoked permission). */
        fun onPipelineError(message: String)
    }

    private val _state = MutableStateFlow(WakePipelineState.SLEEP_LISTENING)
    val state: StateFlow<WakePipelineState> = _state.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    val ringBuffer = PcmRingBuffer(PcmRingBuffer.SAMPLE_RATE_HZ, PcmRingBuffer.MAX_DURATION_MS)
    val preConnectQueue = UtterancePreConnectQueue()
    val selfEchoGuard = SelfEchoGuard()

    private val vad = OnDeviceVoiceActivityDetector()
    private val runningFlag = AtomicBoolean(false)
    private var captureJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var autoGainControl: AutomaticGainControl? = null

    private var lastSpeechAtMs = 0L
    private var bargeInConsecutiveSpeechFrames = 0
    private var bargeInCooldownUntilMs = 0L
    @Volatile private var isMuted = false

    fun setMuted(muted: Boolean) {
        isMuted = muted
    }

    /** Transitions the pipeline state without ever tearing down or reopening the AudioRecord. */
    fun transitionTo(newState: WakePipelineState) {
        val old = _state.value
        if (old == newState) return
        _state.value = newState
        bargeInConsecutiveSpeechFrames = 0
        when (newState) {
            WakePipelineState.SLEEP_LISTENING -> {
                spotter.reset()
                preConnectQueue.clear()
            }
            WakePipelineState.SPEAKING -> {
                // Critical Section E rule: KWS strictly OFF during SPEAKING so Jarvis saying "Jarvis" never self-wakes.
                spotter.reset()
                bargeInCooldownUntilMs = System.currentTimeMillis() + 260L
            }
            WakePipelineState.AWAKE, WakePipelineState.WORKING -> Unit
        }
        Log.d(TAG, "Pipeline state: $old -> $newState")
    }

    fun updateKwsConfig(config: KwsConfig) {
        spotter.updateConfig(config)
    }

    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope, initialState: WakePipelineState = WakePipelineState.SLEEP_LISTENING): Boolean {
        if (runningFlag.get()) {
            transitionTo(initialState)
            return true
        }
        if (MicOwnershipCoordinator.isMicTakenOutsideWake()) {
            Log.i(TAG, "Deferring WakeAudioPipeline start: mic owned by ${MicOwnershipCoordinator.currentOwner()}")
            return false
        }

        val minBuf = AudioRecord.getMinBufferSize(
            PcmRingBuffer.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf == AudioRecord.ERROR || minBuf == AudioRecord.ERROR_BAD_VALUE) {
            callbacks.onPipelineError("Invalid AudioRecord buffer size")
            return false
        }
        val bufSize = maxOf(minBuf * 4, 32_000)

        return try {
            val record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                PcmRingBuffer.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                callbacks.onPipelineError("AudioRecord failed to initialize")
                return false
            }

            attachAudioEffects(record.audioSessionId)
            record.startRecording()
            audioRecord = record
            _state.value = initialState
            runningFlag.set(true)
            _isRunning.value = true
            MicOwnershipCoordinator.acquire(
                if (initialState == WakePipelineState.SLEEP_LISTENING) MicOwner.WAKE_PIPELINE else MicOwner.HOME_CONVERSATION
            )

            captureJob = scope.launch(Dispatchers.IO) {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
                readLoop(record, bufSize)
            }
            Log.i(TAG, "WakeAudioPipeline started (engine=${spotter.engineName}, state=$initialState)")
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start WakeAudioPipeline: ${t.message}", t)
            stop()
            callbacks.onPipelineError("Mic pipeline error: ${t.message}")
            false
        }
    }

    private fun attachAudioEffects(sessionId: Int) {
        if (AcousticEchoCanceler.isAvailable()) {
            runCatching {
                echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        }
        if (NoiseSuppressor.isAvailable()) {
            runCatching {
                noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }
        if (AutomaticGainControl.isAvailable()) {
            runCatching {
                autoGainControl = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
            }
        }
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.readLoop(initialRecord: AudioRecord, bufSize: Int) {
        val chunk = ByteArray(PcmRingBuffer.CHUNK_BYTES_20MS)
        var currentRecord: AudioRecord? = initialRecord
        var consecutiveErrors = 0

        while (isActive && runningFlag.get()) {
            val rec = currentRecord ?: break
            val read = try {
                rec.read(chunk, 0, chunk.size)
            } catch (t: Throwable) {
                Log.w(TAG, "AudioRecord.read threw: ${t.message}")
                -1
            }

            if (read > 0) {
                consecutiveErrors = 0
                val copy = if (read == chunk.size) chunk.copyOf() else chunk.copyOf(read)
                processFrame(copy)
            } else if (read < 0) {
                consecutiveErrors++
                delay(40L)
                if (consecutiveErrors > 10 && runningFlag.get()) {
                    Log.w(TAG, "Too many AudioRecord read errors ($read); attempting recovery")
                    currentRecord = recoverRecord(currentRecord, bufSize)
                    consecutiveErrors = 0
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun recoverRecord(old: AudioRecord?, bufSize: Int): AudioRecord? {
        runCatching { old?.stop() }
        runCatching { old?.release() }
        delay(350L)
        if (!runningFlag.get() || MicOwnershipCoordinator.isMicTakenOutsideWake()) return null
        return try {
            val newRec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                PcmRingBuffer.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            )
            if (newRec.state == AudioRecord.STATE_INITIALIZED) {
                attachAudioEffects(newRec.audioSessionId)
                newRec.startRecording()
                audioRecord = newRec
                newRec
            } else {
                newRec.release()
                null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "WakeAudioPipeline auto-recovery failed: ${t.message}")
            null
        }
    }

    /** Processes one 20ms frame inside the single capture loop. Visible for deterministic JVM testing. */
    internal fun processFrame(pcmChunk: ByteArray) {
        // Always overwrite the 3-second RAM ring buffer first (zero disk, zero cloud).
        ringBuffer.write(pcmChunk, pcmChunk.size)

        val freq = AudioUtils.analyzeFrequency(pcmChunk, pcmChunk.size, PcmRingBuffer.SAMPLE_RATE_HZ)
        val isSpeech = vad.isSpeech(pcmChunk, freq.amplitude, voiceThresholdProvider())
        val now = System.currentTimeMillis()
        if (isSpeech) lastSpeechAtMs = now

        when (_state.value) {
            WakePipelineState.SLEEP_LISTENING -> {
                val mediaPlaying = mediaPlayingProvider()
                val hit = spotter.feedChunk(pcmChunk, pcmChunk.size, mediaPlaying)
                if (hit != null) {
                    val preWakeBytes = ringBuffer.snapshotLastMs(preWakeMsProvider())
                    // Seed pre-connect queue immediately so zero words are lost while WS opens
                    preConnectQueue.clear()
                    if (preWakeBytes.isNotEmpty()) preConnectQueue.enqueue(preWakeBytes)
                    val event = WakeEvent(hit = hit, preWakePcm = preWakeBytes, detectedAtMs = now)
                    transitionTo(WakePipelineState.AWAKE)
                    callbacks.onLocalWakeAck(event)
                }
            }

            WakePipelineState.AWAKE, WakePipelineState.WORKING -> {
                if (!isMuted) {
                    callbacks.onLiveAudioChunk(pcmChunk, freq.amplitude, isSpeech)
                }
            }

            WakePipelineState.SPEAKING -> {
                if (isMuted) return
                // Keep mic live with hardware AEC; KWS stays OFF; VAD watches for real barge-in.
                if (now < bargeInCooldownUntilMs) return
                if (isSpeech && freq.amplitude > voiceThresholdProvider() * 1.45f) {
                    bargeInConsecutiveSpeechFrames++
                    // Require ~100ms (5 frames) of sustained voiced speech to avoid click/echo false interrupts.
                    if (bargeInConsecutiveSpeechFrames >= BARGE_IN_MIN_FRAMES) {
                        bargeInConsecutiveSpeechFrames = 0
                        bargeInCooldownUntilMs = now + 450L
                        val preSpeech = ringBuffer.snapshotLastMs(1_000L)
                        callbacks.onBargeInCandidate(pcmChunk, preSpeech, freq.amplitude)
                    }
                } else {
                    bargeInConsecutiveSpeechFrames = (bargeInConsecutiveSpeechFrames - 1).coerceAtLeast(0)
                }
            }
        }
    }

    /** Timestamp of last real VAD-confirmed speech frame (never reset by silent noise). */
    fun lastSpeechTimestampMs(): Long = lastSpeechAtMs

    fun stop() {
        runningFlag.set(false)
        _isRunning.value = false
        val job = captureJob
        captureJob = null
        job?.cancel()

        runCatching { echoCanceler?.release() }
        runCatching { noiseSuppressor?.release() }
        runCatching { autoGainControl?.release() }
        echoCanceler = null
        noiseSuppressor = null
        autoGainControl = null

        val rec = audioRecord
        audioRecord = null
        if (rec != null) {
            runCatching { if (rec.state == AudioRecord.STATE_INITIALIZED) rec.stop() }
            if (job == null || job.isCompleted) {
                runCatching { rec.release() }
            } else {
                job.invokeOnCompletion { runCatching { rec.release() } }
            }
        }

        ringBuffer.clear()
        preConnectQueue.clear()
        spotter.reset()
        MicOwnershipCoordinator.release(MicOwner.WAKE_PIPELINE)
        MicOwnershipCoordinator.release(MicOwner.HOME_CONVERSATION)
    }

    fun release() {
        stop()
        runCatching { vad.close() }
        runCatching { spotter.close() }
    }

    companion object {
        private const val TAG = "WakeAudioPipeline"
        private const val BARGE_IN_MIN_FRAMES = 5
    }
}
