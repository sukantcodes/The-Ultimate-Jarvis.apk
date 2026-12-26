package com.jarvis.assistant.audio

import com.jarvis.assistant.util.MicTrail
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.security.AiEngineStore
import com.jarvis.assistant.study.voice.StudyVoiceCodec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Recognizer
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * The typing box's own microphone. It records with AudioRecord, so it does not depend on the phone's
 * speech service (which on many phones opens and then hears nothing). Words appear live through the
 * offline Vosk model when it is installed; the finished recording is written out by Groq Whisper or
 * Gemini when a key is set, otherwise by the offline words.
 */
class InAppDictation(private val context: Context, private val listener: Listener) {


    interface Listener {
        fun onLevel(db: Float)
        fun onPartial(text: String)
        /** The person stopped talking. Call [finish]. */
        fun onEndOfSpeech()
        fun onFailed(message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val pcm = ByteArrayOutputStream()
    @Volatile private var recording = false
    @Volatile private var closed = false
    @Volatile private var offlineText = ""
    @Volatile private var heardSpeech = false
    @Volatile private var activeRecord: AudioRecord? = null
    private var thread: Thread? = null

    /** Needs RECORD_AUDIO already granted. */
    fun start() {
        if (recording) return
        recording = true
        closed = false
        thread = Thread({ capture() }, "jarvis-dictation").also { it.start() }
    }

    private fun post(action: () -> Unit) {
        main.post { if (!closed) action() }
    }

    @SuppressLint("MissingPermission")
    private fun open(source: Int): AudioRecord? = try {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK_BYTES * 4))
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release(); null
        } else {
            record.startRecording()
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                activeRecord = record
                record
            } else {
                record.release()
                null
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun capture() {
        var source = 0
        var record: AudioRecord? = null
        var vosk: Recognizer? = null
        try {
            MicTrail.mark(context, "open-recorder")
            record = open(SOURCES[0]) ?: open(SOURCES[1]).also { source = 1 }
            if (record == null) {
                post { listener.onFailed("The microphone is busy. Close other apps that record and tap the mic again.") }
                return
            }
            vosk = if (MicTrail.offlineWordsDisabled(context)) null else VoskModelManager.model?.let {
                MicTrail.mark(context, "offline-words")
                runCatching { Recognizer(it, RATE.toFloat()) }.getOrNull()
            }
            MicTrail.mark(context, "listening")
            val endpointer = DictationEndpointer(endSilenceMs = 3500)
            val chunk = ByteArray(CHUNK_BYTES)
            val committed = StringBuilder()
            var lastShown = ""
            var silentMs = 0
            while (recording) {
                val n = record?.read(chunk, 0, chunk.size) ?: break
                // stop()/cancel() unblocks read() on purpose; do not report that as a failure.
                if (!recording) break
                if (n <= 0) {
                    post { listener.onFailed("The microphone stopped. Tap the mic to try again.") }
                    return
                }
                synchronized(pcm) { pcm.write(chunk, 0, n) }
                val rms = rms(chunk, n)
                val ms = n / BYTES_PER_MS
                post { listener.onLevel((20.0 * log10(rms + 1.0)).toFloat()) }

                // Exact digital silence means Android is muting us on this source: try the other one once.
                silentMs = if (rms == 0.0) silentMs + ms else 0
                if (silentMs >= 1500) {
                    silentMs = 0
                    activeRecord = null
                    record?.release()
                    record = if (source == 0) open(SOURCES[1]).also { source = 1 } else null
                    if (record == null) {
                        post { listener.onFailed("Android is muting the microphone. Turn on mic access in Quick Settings, and check no other app or call is using it.") }
                        return
                    }
                }

                var newWords = false
                vosk?.let { rec ->
                    val shown = if (rec.acceptWaveForm(chunk, n)) {
                        val text = JSONObject(rec.result).optString("text")
                        if (text.isNotBlank()) committed.append(text).append(' ')
                        committed.toString().trim()
                    } else {
                        (committed.toString() + JSONObject(rec.partialResult).optString("partial")).trim()
                    }
                    if (shown.isNotBlank() && shown != lastShown) {
                        lastShown = shown
                        offlineText = shown
                        newWords = true
                        post { listener.onPartial(shown) }
                    }
                }

                val verdict = endpointer.feed(rms, ms, newWords)
                heardSpeech = endpointer.heardSpeech
                if (verdict == DictationEndpointer.Verdict.FINISHED) {
                    post { listener.onEndOfSpeech() }
                    break
                }
                if (verdict == DictationEndpointer.Verdict.NOTHING_HEARD) {
                    post { listener.onFailed("I didn't hear anything. Tap the mic and speak a little closer.") }
                    break
                }
            }
        } catch (e: Throwable) {
            // Errors too (a missing native library, out of memory): report, never take the app down.
            if (recording) post { listener.onFailed("Could not record: ${e.message}") }
        } finally {
            activeRecord = null
            runCatching { record?.stop() }
            runCatching { record?.release() }
            runCatching { vosk?.close() }
        }
    }

    /**
     * Stops recording and returns what was said ("" when nothing was). Blocking: call off the main thread.
     * [tappedSend] sends the audio to the writer even if the loudness detector was unsure.
     */
    fun finish(tappedSend: Boolean): String {
        stopThread()
        val audio = synchronized(pcm) { pcm.toByteArray() }
        val engines = DictationCloud.engines(context)
        if (audio.size < RATE / 2) return if (engines.isEmpty()) offlineText.trim() else ""
        val audioPeak = peak(audio)
        val minPeak = if (tappedSend) MIN_SEND_PEAK else MIN_FALLBACK_PEAK
        if (!heardSpeech && audioPeak < minPeak) return if (engines.isEmpty()) offlineText.trim() else ""
        if (engines.isEmpty()) return offlineText.trim()

        val wav = StudyVoiceCodec.pcm16ToWav(amplify(audio), RATE, 1)
        lastError = null
        val errors = ArrayList<String>()
        for (engine in engines) {
            val result = runCatching { DictationCloud.transcribe(engine, wav) }
            val text = result.getOrNull()
            if (text != null) return text.trim()
            val reason = result.exceptionOrNull()?.message ?: "${engine.label} failed"
            errors += reason.replace(engine.key, "***")
        }
        lastError = errors.joinToString(" | ").ifBlank { null }
        return ""
    }

    /** Why the online writers failed on the last [finish], if they did. */
    @Volatile
    var lastError: String? = null
        private set

    fun cancel() {
        closed = true
        recording = false
        // Wake the blocking read() at once so the microphone is free for wake-word monitoring.
        runCatching { activeRecord?.stop() }
    }

    private fun stopThread() {
        recording = false
        runCatching { activeRecord?.stop() }
        runCatching { thread?.join(1500) }
    }

    companion object {
        private const val RATE = 16_000
        private const val BYTES_PER_MS = 32
        private const val CHUNK_BYTES = 3_200
        private const val MIN_FALLBACK_PEAK = 150
        private const val MIN_SEND_PEAK = 100
        private val SOURCES = intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)

        /** True when offline Vosk partial words can be shown live while recording. */
        fun hasOfflinePartial(context: Context): Boolean =
            VoskModelManager.model != null && !MicTrail.offlineWordsDisabled(context)

        /**
         * True when our own recording should be used: an online writer is available, or (only when the
         * phone has no speech recognizer of its own) the offline English engine.
         */
        fun canTranscribe(context: Context): Boolean =
            DictationCloud.engines(context).isNotEmpty() ||
                (!android.speech.SpeechRecognizer.isRecognitionAvailable(context) &&
                    hasOfflinePartial(context))

        private fun sample(b: ByteArray, i: Int): Int = (b[i].toInt() and 0xFF) or (b[i + 1].toInt() shl 8)

        private fun rms(b: ByteArray, n: Int): Double {
            var sum = 0.0
            var i = 0
            while (i + 1 < n) {
                val s = sample(b, i).toDouble()
                sum += s * s
                i += 2
            }
            return sqrt(sum / maxOf(1, n / 2))
        }

        private fun peak(b: ByteArray): Int {
            var max = 0
            var i = 0
            while (i + 1 < b.size) {
                max = maxOf(max, kotlin.math.abs(sample(b, i)))
                i += 2
            }
            return max
        }

        /** Raises a quiet recording (some phones record very softly) so the writer hears it clearly. */
        private fun amplify(b: ByteArray): ByteArray {
            val peak = peak(b)
            if (peak == 0) return b
            val gain = minOf(12f, 26_000f / peak)
            if (gain <= 1.2f) return b
            val out = ByteArray(b.size)
            var i = 0
            while (i + 1 < b.size) {
                val v = (sample(b, i) * gain).toInt().coerceIn(-32768, 32767)
                out[i] = v.toByte()
                out[i + 1] = (v shr 8).toByte()
                i += 2
            }
            return out
        }
    }
}
