package com.jarvis.assistant.audio.wake

import android.content.Context
import android.util.Log
import com.jarvis.assistant.audio.JarvisWakeWordGrammar
import com.jarvis.assistant.audio.VoskModelManager
import com.jarvis.assistant.audio.VoiceIntentGate
import com.jarvis.assistant.audio.WakeGuardPolicy
import org.json.JSONObject
import org.vosk.Recognizer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Primary Apache-2.0 neural Keyword Spotter adapter for **sherpa-onnx** (Zipformer int8 KWS).
 *
 * Notice on packaging: the large native sherpa-onnx AAR (~10-15 MB per ABI) and the
 * ~5-13 MB Zipformer int8 model files are NOT bundled inside the APK by default so APK size
 * stays lean until approved. When the AAR classes (`com.k2fsa.sherpa.onnx.KeywordSpotter`)
 * and model directory (`filesDir/models/sherpa-kws/`) are present, this class binds and runs
 * neural frame-by-frame keyword spotting with 2-frame patience and Hinglish accent variants.
 *
 * Never uses non-commercial CC BY-NC-SA pretrained openWakeWord models (Rule 14).
 */
class SherpaKwsSpotter(
    private val context: Context,
    initialConfig: KwsConfig = KwsConfig()
) : KeywordSpotter {

    @Volatile private var config: KwsConfig = initialConfig
    private val patienceGate = PatienceGate(initialConfig.patienceFrames)

    private var nativeSpotter: Any? = null
    private var nativeStream: Any? = null
    private var readyState = false
    private var reason = "Not initialized"

    override val engineName: String = "sherpa-onnx-kws"
    override val isReady: Boolean get() = readyState
    override val statusReason: String get() = reason

    init {
        tryInitialize()
    }

    private fun modelDir(): File = File(context.applicationContext.filesDir, MODEL_RELATIVE_DIR)

    private fun tryInitialize() {
        val dir = modelDir()
        val encoder = dir.listFiles()?.firstOrNull { it.name.startsWith("encoder") && it.name.endsWith(".onnx") }
        val decoder = dir.listFiles()?.firstOrNull { it.name.startsWith("decoder") && it.name.endsWith(".onnx") }
        val joiner = dir.listFiles()?.firstOrNull { it.name.startsWith("joiner") && it.name.endsWith(".onnx") }
        val tokens = File(dir, "tokens.txt").takeIf { it.isFile }

        if (encoder == null || decoder == null || joiner == null || tokens == null) {
            readyState = false
            reason = "sherpa-onnx Zipformer int8 model not installed in ${dir.name}/ (~13 MB Apache-2.0)"
            return
        }

        val keywordsFile = File(dir, "keywords.txt")
        if (!keywordsFile.isFile || keywordsFile.length() == 0L) {
            runCatching { keywordsFile.writeText(KwsKeywordCatalog.toSherpaKeywordsText()) }
        }

        // Bind sherpa-onnx Kotlin API via reflection so builds succeed cleanly without bundling native AAR yet.
        try {
            val transducerCls = Class.forName("com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig")
            val modelCls = Class.forName("com.k2fsa.sherpa.onnx.OnlineModelConfig")
            val featCls = Class.forName("com.k2fsa.sherpa.onnx.FeatureConfig")
            val kwsCfgCls = Class.forName("com.k2fsa.sherpa.onnx.KeywordSpotterConfig")
            val kwsCls = Class.forName("com.k2fsa.sherpa.onnx.KeywordSpotter")

            val transducer = transducerCls.getDeclaredConstructor().newInstance().apply {
                setFieldIfPresent(this, "encoder", encoder.absolutePath)
                setFieldIfPresent(this, "decoder", decoder.absolutePath)
                setFieldIfPresent(this, "joiner", joiner.absolutePath)
            }
            val modelConfig = modelCls.getDeclaredConstructor().newInstance().apply {
                setFieldIfPresent(this, "transducer", transducer)
                setFieldIfPresent(this, "tokens", tokens.absolutePath)
                setFieldIfPresent(this, "numThreads", 2)
                setFieldIfPresent(this, "provider", "cpu")
            }
            val featConfig = featCls.getDeclaredConstructor().newInstance().apply {
                setFieldIfPresent(this, "sampleRate", PcmRingBuffer.SAMPLE_RATE_HZ)
                setFieldIfPresent(this, "featureDim", 80)
            }
            val spotterConfig = kwsCfgCls.getDeclaredConstructor().newInstance().apply {
                setFieldIfPresent(this, "featConfig", featConfig)
                setFieldIfPresent(this, "modelConfig", modelConfig)
                setFieldIfPresent(this, "keywordsFile", keywordsFile.absolutePath)
                setFieldIfPresent(this, "keywordsScore", 1.5f)
                setFieldIfPresent(this, "keywordsThreshold", config.scoreThreshold)
            }

            val spotter = kwsCls.getConstructor(kwsCfgCls).newInstance(spotterConfig)
            val stream = kwsCls.getMethod("createStream").invoke(spotter)
            nativeSpotter = spotter
            nativeStream = stream
            readyState = true
            reason = "sherpa-onnx Zipformer KWS active"
            Log.i(TAG, "sherpa-onnx neural KWS initialized from ${dir.absolutePath}")
        } catch (e: ClassNotFoundException) {
            readyState = false
            reason = "sherpa-onnx native runtime AAR not bundled in this build"
            Log.i(TAG, reason)
        } catch (t: Throwable) {
            readyState = false
            reason = "sherpa-onnx initialization failed: ${t.message}"
            Log.w(TAG, reason, t)
        }
    }

    private fun setFieldIfPresent(target: Any, fieldName: String, value: Any) {
        val f = runCatching { target.javaClass.getDeclaredField(fieldName) }.getOrNull() ?: return
        f.isAccessible = true
        f.set(target, value)
    }

    override fun updateConfig(config: KwsConfig) {
        this.config = config
        patienceGate.updatePatience(config.patienceFrames)
    }

    override fun feedChunk(pcm16Mono: ByteArray, length: Int, mediaPlaying: Boolean): KwsHit? {
        val spotter = nativeSpotter ?: return null
        val stream = nativeStream ?: return null
        if (!readyState || length < 2) return null

        val sampleCount = length / 2
        val floats = FloatArray(sampleCount)
        val bb = ByteBuffer.wrap(pcm16Mono, 0, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            floats[i] = bb.short / 32768.0f
        }

        return try {
            stream.javaClass.getMethod("acceptWaveform", FloatArray::class.java, Int::class.javaPrimitiveType)
                .invoke(stream, floats, PcmRingBuffer.SAMPLE_RATE_HZ)
            val isReadyMethod = spotter.javaClass.getMethod("isReady", stream.javaClass)
            val decodeMethod = spotter.javaClass.getMethod("decode", stream.javaClass)
            val resultMethod = spotter.javaClass.getMethod("getResult", stream.javaClass)

            while (isReadyMethod.invoke(spotter, stream) == true) {
                decodeMethod.invoke(spotter, stream)
            }
            val resultObj = resultMethod.invoke(spotter, stream) ?: return null
            val keyword = resultObj.javaClass.getMethod("getKeyword").invoke(resultObj) as? String ?: return null
            if (keyword.isBlank()) return null

            val entry = KwsKeywordCatalog.matchPhrase(keyword) ?: return null
            val minScore = KwsKeywordCatalog.requiredScore(entry, config, mediaPlaying) ?: return null
            // sherpa-onnx KeywordSpotter already gates emission against keywordsThreshold;
            // apply our patience gate + bare/media policy here.
            val confidence = maxOf(config.scoreThreshold, minScore)
            if (!patienceGate.offer(entry.phrase)) return null

            spotter.javaClass.getMethod("reset", stream.javaClass).invoke(spotter, stream)
            KwsHit(
                keyword = entry.phrase,
                target = entry.target,
                score = confidence,
                isBareName = entry.isBareName,
                engineName = engineName
            )
        } catch (t: Throwable) {
            Log.w(TAG, "sherpa-onnx KWS decode error: ${t.message}")
            null
        }
    }

    override fun reset() {
        patienceGate.reset()
        val spotter = nativeSpotter ?: return
        val stream = nativeStream ?: return
        runCatching { spotter.javaClass.getMethod("reset", stream.javaClass).invoke(spotter, stream) }
    }

    override fun close() {
        readyState = false
        val spotter = nativeSpotter
        val stream = nativeStream
        nativeSpotter = null
        nativeStream = null
        runCatching { stream?.javaClass?.getMethod("release")?.invoke(stream) }
        runCatching { spotter?.javaClass?.getMethod("release")?.invoke(spotter) }
    }

    companion object {
        private const val TAG = "SherpaKwsSpotter"
        const val MODEL_RELATIVE_DIR = "models/sherpa-kws"

        fun isModelInstalled(context: Context): Boolean {
            val dir = File(context.applicationContext.filesDir, MODEL_RELATIVE_DIR)
            if (!dir.isDirectory) return false
            val files = dir.listFiles().orEmpty()
            return files.any { it.name.startsWith("encoder") && it.name.endsWith(".onnx") } &&
                files.any { it.name.startsWith("decoder") && it.name.endsWith(".onnx") } &&
                files.any { it.name.startsWith("joiner") && it.name.endsWith(".onnx") } &&
                File(dir, "tokens.txt").isFile
        }
    }
}

/**
 * Fallback spotter fed exclusively by the single [WakeAudioPipeline] AudioRecord
 * when the optional sherpa-onnx Zipformer model/AAR is not yet installed on device.
 *
 * Uses the existing local Vosk model without opening any competing microphone stream
 * and without legacy `JarvisWakeWordService`. Once sherpa-onnx is installed,
 * [HybridKeywordSpotter] routes strictly to [SherpaKwsSpotter] and retires this fallback.
 */
class VoskFrameFallbackSpotter(
    initialConfig: KwsConfig = KwsConfig()
) : KeywordSpotter {

    @Volatile private var config: KwsConfig = initialConfig
    private var recognizer: Recognizer? = null
    private var readyState = false
    private var reason = "Waiting for offline voice model"

    override val engineName: String = "vosk-single-mic-fallback"
    override val isReady: Boolean get() = readyState
    override val statusReason: String get() = reason

    init {
        ensureRecognizer()
    }

    @Synchronized
    private fun ensureRecognizer(): Recognizer? {
        recognizer?.let { return it }
        val model = VoskModelManager.model ?: return null
        return try {
            val grammarJson = buildGrammarJson(config.allowBareJarvis)
            val rec = Recognizer(model, PcmRingBuffer.SAMPLE_RATE_HZ.toFloat(), grammarJson)
            rec.setWords(true)
            VoskModelManager.speakerModel?.let { rec.setSpeakerModel(it) }
            recognizer = rec
            readyState = true
            reason = "Fallback wake listener active (install sherpa-onnx KWS pack for lower CPU & instant frame spotting)"
            rec
        } catch (t: Throwable) {
            readyState = false
            reason = "Fallback wake model unavailable: ${t.message}"
            null
        }
    }

    private fun buildGrammarJson(allowBareJarvis: Boolean): String {
        val phrases = if (allowBareJarvis) {
            JarvisWakeWordGrammar.phrases + JarvisWakeWordGrammar.jarvisNames
        } else {
            JarvisWakeWordGrammar.phrases
        }
        return (phrases + JarvisWakeWordGrammar.UNKNOWN_TOKEN)
            .joinToString(prefix = "[", postfix = "]", separator = ",") { "\"$it\"" }
    }

    @Synchronized
    override fun updateConfig(config: KwsConfig) {
        val bareChanged = this.config.allowBareJarvis != config.allowBareJarvis
        this.config = config
        if (bareChanged && recognizer != null) {
            close()
            ensureRecognizer()
        }
    }

    @Synchronized
    override fun feedChunk(pcm16Mono: ByteArray, length: Int, mediaPlaying: Boolean): KwsHit? {
        val rec = ensureRecognizer() ?: return null
        if (length <= 0) return null
        return try {
            val isFinal = rec.acceptWaveForm(if (length == pcm16Mono.size) pcm16Mono else pcm16Mono.copyOf(length), length)
            if (!isFinal) return null
            val jsonStr = rec.result
            if (jsonStr.isNullOrBlank()) return null
            parseResultJson(jsonStr, mediaPlaying)
        } catch (t: Throwable) {
            Log.w(TAG, "Fallback spotter chunk error: ${t.message}")
            null
        }
    }

    private fun parseResultJson(jsonStr: String, mediaPlaying: Boolean): KwsHit? {
        val json = JSONObject(jsonStr)
        val arr = json.optJSONArray("result") ?: return null
        if (arr.length() == 0) return null

        val words = mutableListOf<String>()
        val confs = mutableListOf<Double>()
        val starts = mutableListOf<Double>()
        val ends = mutableListOf<Double>()
        var leadingUnk = 0
        var totalUnk = 0

        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            val word = item.optString("word", "").trim().lowercase(Locale.ROOT)
            if (word == JarvisWakeWordGrammar.UNKNOWN_TOKEN) {
                totalUnk++
                if (words.isEmpty()) leadingUnk++
            } else if (word.isNotBlank()) {
                words += word
                confs += item.optDouble("conf", 0.0)
                starts += item.optDouble("start", 0.0)
                ends += item.optDouble("end", 0.0)
            }
        }
        if (words.isEmpty()) return null
        val transcript = words.joinToString(" ")
        val isBareJarvis = words.size == 1 && words[0] in JarvisWakeWordGrammar.jarvisNames
        val strictMatch = JarvisWakeWordGrammar.isValidFinalPhrase(transcript) ||
            (config.allowBareJarvis && isBareJarvis)
        if (!strictMatch) return null

        val nameIdx = words.indexOfFirst { it in JarvisWakeWordGrammar.nameWords }
        if (nameIdx < 0) return null
        val nameConf = confs[nameIdx]
        val avgConf = confs.average()
        val minConf = confs.minOrNull() ?: 0.0
        val duration = (ends.last() - starts.first()).coerceAtLeast(0.0)
        val kyraaOrUltron = JarvisWakeWordGrammar.isKyraaWord(words[nameIdx]) ||
            JarvisWakeWordGrammar.isUltronWord(words[nameIdx])

        val verdict = WakeGuardPolicy.evaluate(
            WakeGuardPolicy.Heard(
                words = words,
                nameConfidence = nameConf,
                averageConfidence = avgConf,
                minWordConfidence = minConf,
                durationSeconds = duration,
                leadingUnknownCount = leadingUnk,
                totalUnknownCount = totalUnk,
                strictWakePhrase = strictMatch,
                kyraa = kyraaOrUltron
            ),
            mediaPlaying = mediaPlaying,
            allowBareJarvis = config.allowBareJarvis
        )
        if (verdict != WakeGuardPolicy.Verdict.ACCEPT) return null

        val entry = KwsKeywordCatalog.matchPhrase(transcript)
        val target = entry?.target ?: VoiceIntentGate.WakeTarget.JARVIS
        return KwsHit(
            keyword = transcript,
            target = target,
            score = nameConf.toFloat(),
            isBareName = isBareJarvis,
            engineName = engineName
        )
    }

    @Synchronized
    override fun reset() {
        runCatching { recognizer?.reset() }
    }

    @Synchronized
    override fun close() {
        readyState = false
        val rec = recognizer
        recognizer = null
        runCatching { rec?.close() }
    }

    companion object {
        private const val TAG = "VoskFallbackSpotter"
    }
}

/** Selects [SherpaKwsSpotter] when available, otherwise falls back cleanly inside the single mic pipeline. */
class HybridKeywordSpotter(
    context: Context,
    initialConfig: KwsConfig = KwsConfig()
) : KeywordSpotter {
    private val primary = SherpaKwsSpotter(context, initialConfig)
    private val fallback = if (!primary.isReady) VoskFrameFallbackSpotter(initialConfig) else null

    private fun active(): KeywordSpotter = if (primary.isReady) primary else (fallback ?: primary)

    override val engineName: String get() = active().engineName
    override val isReady: Boolean get() = active().isReady
    override val statusReason: String get() = active().statusReason

    override fun updateConfig(config: KwsConfig) {
        primary.updateConfig(config)
        fallback?.updateConfig(config)
    }

    override fun feedChunk(pcm16Mono: ByteArray, length: Int, mediaPlaying: Boolean): KwsHit? =
        active().feedChunk(pcm16Mono, length, mediaPlaying)

    override fun reset() {
        primary.reset()
        fallback?.reset()
    }

    override fun close() {
        primary.close()
        fallback?.close()
    }
}
