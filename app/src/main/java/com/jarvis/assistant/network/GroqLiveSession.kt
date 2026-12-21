package com.jarvis.assistant.network
import com.jarvis.assistant.persona.PersonaMode

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A Groq-powered replacement for the Gemini Live session. It plugs into the same service by offering the
 * same methods and callbacks, but works turn by turn:
 *   microphone audio -> Groq Whisper (speech to text) -> Groq chat model with the same phone tools
 *   -> Android text-to-speech -> audio back to Jarvis.
 */
class GroqLiveSession(
    private val context: Context,
    private val groqKey: String,
    private val chatModel: String,
    voiceName: String,
    private val systemPromptText: String,
    private val groqListener: GeminiLiveWebSocket.Listener,
    /**
     * A user-configured OpenAI-compatible provider. When set, speech-to-text and chat go to that provider with its
     * own address, credentials and models; Groq's address and key are not used.
     */
    private val custom: com.jarvis.assistant.provider.ResolvedProvider? = null
) : GeminiLiveWebSocket(groqKey, "", voiceName, systemPromptText, groqListener) {

    private val engineName: String get() = custom?.name ?: "Groq"
    private val baseUrl: String get() = custom?.baseUrl ?: BASE
    private val sttModel: String get() = custom?.sttModelId?.takeIf { it.isNotBlank() } ?: STT_MODEL
    private val httpClient: OkHttpClient get() = if (custom != null) customHttp else http
    private var useCompletionTokens = false

    /** Request builder with the right address and credentials for the active engine (Groq key, or the custom provider's own auth). */
    private fun newRequest(path: String): Request.Builder {
        if (custom == null) {
            return Request.Builder().url("$BASE$path")
                .header("Authorization", "Bearer $groqKey")
                .header("User-Agent", "JarvisAndroid/1.0")
        }
        val spec = com.jarvis.assistant.provider.ProviderAuth.withExtraHeaders(
            com.jarvis.assistant.provider.ProviderAuth.apply(
                com.jarvis.assistant.provider.HttpRequestSpec("POST", com.jarvis.assistant.provider.ProviderUrl.join(custom.baseUrl, path), emptyMap()),
                custom.auth
            ), custom.extraHeaders
        )
        val b = Request.Builder().url(spec.url).header("User-Agent", "JarvisAndroid/1.0")
        spec.headers.forEach { (k, v) -> b.header(k, v) }
        return b
    }

    private val genderStore = com.jarvis.assistant.voice.VoiceGenderStore(context)
    /** Called with what the user said before the language model runs. Return true to handle it locally and skip the model. */
    var userTextInterceptor: (suspend (String) -> Boolean)? = null

    private val ready = AtomicBoolean(false)
    private val activeTurns = AtomicInteger(0)
    private val turnMutex = Mutex()
    private var sessionJob: Job? = null
    private var sessionScope: CoroutineScope? = null

    private val history = ArrayList<JSONObject>()
    private var toolList: JSONArray = JSONArray()
    private var systemMessage: JSONObject = JSONObject()
    private val pendingTools = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()

    // --- voice activity detection ---
    private val vadLock = Any()
    private val utterance = ByteArrayOutputStream()
    private val preRoll = ArrayDeque<ByteArray>()
    private var preRollBytes = 0
    private var inSpeech = false
    private var voicedRunMs = 0
    private var speechMs = 0
    private var silenceMs = 0
    private var noiseFloor = 300.0

    // --- text to speech ---
    private var tts: TextToSpeech? = null
    private val ttsReady = CompletableDeferred<Boolean>()
    private val ttsWaiters = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val ttsCounter = AtomicInteger(0)
    private var ttsLocale: Locale? = null

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {}

        override fun onDone(utteranceId: String?) {
            if (utteranceId != null) ttsWaiters.remove(utteranceId)?.complete(true)
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onError(utteranceId: String?) {
            if (utteranceId != null) ttsWaiters.remove(utteranceId)?.complete(false)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            if (utteranceId != null) ttsWaiters.remove(utteranceId)?.complete(false)
        }
    }

    // ------------------------------------------------------------------------------------------
    // Session lifecycle
    // ------------------------------------------------------------------------------------------

    override fun isSessionReady(): Boolean = ready.get()

    override fun connect(scope: CoroutineScope) {
        val job = SupervisorJob(scope.coroutineContext[Job])
        sessionJob = job
        sessionScope = CoroutineScope(scope.coroutineContext + job)

        val keyMissing = if (custom != null)
            custom.auth.method != com.jarvis.assistant.provider.AuthMethod.NONE && (custom.auth.secret == null || custom.auth.secret.isBlank)
        else groqKey.isBlank()
        if (custom != null && keyMissing) {
            groqListener.onError("No API key is saved for ${custom.name}. Add it in API Key & Model Settings.", true, "CUSTOM_KEY_MISSING")
            groqListener.onConnectionStateChanged("OFFLINE")
            return
        }
        if (custom == null && keyMissing) {
            groqListener.onError(
                "No Groq API key saved. Open Settings > AI Engine and enter your Groq key.",
                true,
                "GROQ_KEY_MISSING"
            )
            groqListener.onConnectionStateChanged("OFFLINE")
            return
        }
        groqListener.onConnectionStateChanged("CONNECTING...")

        Handler(Looper.getMainLooper()).post {
            try {
                tts = TextToSpeech(context.applicationContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        tts?.setOnUtteranceProgressListener(progressListener)
                        ttsReady.complete(true)
                    } else {
                        ttsReady.complete(false)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Text-to-speech could not start: ${e.message}")
                ttsReady.complete(false)
            }
        }

        sessionScope?.launch(Dispatchers.Default) {
            toolList = buildTools()
            systemMessage = JSONObject()
                .put("role", "system")
                .put("content", compactPrompt())
            synchronized(history) { history.clear() }
            ready.set(true)
            groqListener.onConnectionStateChanged("LIVE")
        }
    }

    override fun disconnect() {
        ready.set(false)
        for (waiter in pendingTools.values) {
            waiter.complete(JSONObject().put("error", "Session closed"))
        }
        pendingTools.clear()
        sessionJob?.cancel()
        sessionJob = null
        sessionScope = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        groqListener.onConnectionStateChanged("OFFLINE")
    }

    override fun sendToolResponse(callId: String, functionName: String, result: JSONObject) {
        pendingTools[callId]?.complete(result)
    }

    override fun sendMediaChunk(jpegBytes: ByteArray) {
        // Groq's chat models used here do not take images.
    }

    override fun sendAudioStreamEnd() {
        var finished: ByteArray? = null
        synchronized(vadLock) {
            if (inSpeech && speechMs >= MIN_SPEECH_MS) finished = utterance.toByteArray()
            resetVad()
        }
        finished?.let { startVoiceTurn(it) }
    }

    override fun sendClientContent(text: String): Boolean {
        if (!ready.get() || text.isBlank()) return false
        val scope = sessionScope ?: return false
        activeTurns.incrementAndGet()
        return try {
            scope.launch(Dispatchers.IO) {
                try {
                    turnMutex.withLock { respond(text) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reportException(e)
                } finally {
                    activeTurns.decrementAndGet()
                }
            }
            true
        } catch (e: Exception) {
            activeTurns.decrementAndGet()
            Log.e(TAG, "Could not queue Groq text turn: ${e.message}", e)
            false
        }
    }

    // ------------------------------------------------------------------------------------------
    // Listening: simple energy-based voice detection
    // ------------------------------------------------------------------------------------------

    override fun sendAudioChunk(pcm16k: ByteArray) {
        if (!ready.get() || activeTurns.get() > 0 || pcm16k.isEmpty()) return
        var finished: ByteArray? = null
        synchronized(vadLock) {
            val ms = pcm16k.size / 32
            val level = rms(pcm16k)
            val threshold = max(MIN_SPEECH_RMS, noiseFloor * 2.8)
            val voiced = level > threshold

            if (!inSpeech) {
                addPreRoll(pcm16k)
                if (voiced) {
                    voicedRunMs += ms
                    if (voicedRunMs >= START_MS) {
                        inSpeech = true
                        utterance.reset()
                        for (piece in preRoll) utterance.write(piece)
                        preRoll.clear()
                        preRollBytes = 0
                        speechMs = voicedRunMs
                        silenceMs = 0
                    }
                } else {
                    voicedRunMs = 0
                    noiseFloor = noiseFloor * 0.95 + level * 0.05
                }
            } else {
                utterance.write(pcm16k)
                if (voiced) {
                    speechMs += ms
                    silenceMs = 0
                } else {
                    silenceMs += ms
                }
                val totalMs = utterance.size() / 32
                if (silenceMs >= END_SILENCE_MS || totalMs >= MAX_UTTERANCE_MS) {
                    if (speechMs >= MIN_SPEECH_MS) finished = utterance.toByteArray()
                    resetVad()
                }
            }
        }
        finished?.let { startVoiceTurn(it) }
    }

    private fun resetVad() {
        inSpeech = false
        voicedRunMs = 0
        speechMs = 0
        silenceMs = 0
        utterance.reset()
        preRoll.clear()
        preRollBytes = 0
    }

    private fun addPreRoll(chunk: ByteArray) {
        preRoll.addLast(chunk.copyOf())
        preRollBytes += chunk.size
        while (preRollBytes > PRE_ROLL_BYTES && preRoll.isNotEmpty()) {
            preRollBytes -= preRoll.removeFirst().size
        }
    }

    private fun rms(pcm: ByteArray): Double {
        val samples = pcm.size / 2
        if (samples == 0) return 0.0
        var sum = 0.0
        var i = 0
        while (i + 1 < pcm.size) {
            val v = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
            val s = v.toShort().toInt()
            sum += s.toDouble() * s.toDouble()
            i += 2
        }
        return sqrt(sum / samples)
    }

    private fun startVoiceTurn(pcm: ByteArray) {
        if (activeTurns.get() > 0) return
        val scope = sessionScope ?: return
        activeTurns.incrementAndGet()
        scope.launch(Dispatchers.IO) {
            try {
                turnMutex.withLock {
                    val text = transcribe(pcm)
                    if (!text.isNullOrBlank() && !isNoiseText(text)) {
                        groqListener.onUserTextReceived(text)
                        val handledLocally = try {
                            userTextInterceptor?.invoke(text) ?: false
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            false
                        }
                        if (handledLocally) groqListener.onTurnCompleted() else respond(text)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportException(e)
            } finally {
                activeTurns.decrementAndGet()
            }
        }
    }

    private fun isNoiseText(text: String): Boolean {
        val t = text.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]+"), " ").trim()
        if (t.length < 2) return true
        return t in setOf("thank you", "thanks for watching", "you", "bye", "thanks")
    }

    // ------------------------------------------------------------------------------------------
    // Groq: speech to text, chat with tools
    // ------------------------------------------------------------------------------------------

    private suspend fun transcribe(pcm: ByteArray): String? {
        if (custom != null && (custom.sttModelId.isBlank() || custom.sttModelId == "none")) {
            val local = transcribeWithVosk(pcm)
            if (!local.isNullOrBlank()) return local
        }
        try {
            val wav = pcmToWav(pcm, 16_000)
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", sttModel)
                .addFormDataPart("response_format", "json")
                .addFormDataPart("temperature", "0")
                .addFormDataPart("file", "speech.wav", wav.toRequestBody(WAV_TYPE))
                .build()
            val request = newRequest("/audio/transcriptions")
                .post(body)
                .build()
            val (code, raw, retryAfter) = httpClient.newCall(request).execute().use {
                Triple(it.code, it.body?.string().orEmpty(), it.header("retry-after"))
            }
            if (code in 200..299) {
                val text = JSONObject(raw).optString("text", "").trim()
                if (text.isNotBlank()) return text
            } else {
                Log.w(TAG, "Cloud transcription returned code $code, attempting Vosk fallback")
                val local = transcribeWithVosk(pcm)
                if (!local.isNullOrBlank()) return local
                reportHttpError(code, raw, retryAfter)
                return null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cloud transcription call failed: ${e.message}, attempting Vosk fallback")
            val local = transcribeWithVosk(pcm)
            if (!local.isNullOrBlank()) return local
            return null
        }
        return transcribeWithVosk(pcm)
    }

    private fun transcribeWithVosk(pcm: ByteArray): String? {
        return try {
            val app = context.applicationContext
            if (com.jarvis.assistant.audio.VoskModelManager.model == null) {
                com.jarvis.assistant.audio.VoskModelManager.init(app, CoroutineScope(Dispatchers.IO))
                var waited = 0
                while (com.jarvis.assistant.audio.VoskModelManager.model == null && waited < 2000) {
                    Thread.sleep(100)
                    waited += 100
                }
            }
            val model = com.jarvis.assistant.audio.VoskModelManager.model ?: return null
            org.vosk.Recognizer(model, 16000.0f).use { rec ->
                if (rec.acceptWaveForm(pcm, pcm.size)) {
                    val res = JSONObject(rec.result).optString("text").trim()
                    if (res.isNotBlank()) res else null
                } else {
                    val finalRes = JSONObject(rec.finalResult).optString("text").trim()
                    if (finalRes.isNotBlank()) finalRes else null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Offline Vosk fallback transcription failed: ${e.message}")
            null
        }
    }

    /** Returns the assistant message, or null after the error was reported. */
    private suspend fun chat(): JSONObject? {
        var sendTools = toolList.length() > 0
        var retriedToolFailure = false
        for (attempt in 0 until 3) {
            val body = JSONObject().apply {
                put("model", chatModel)
                put("messages", JSONArray().apply {
                    put(systemMessage)
                    synchronized(history) { history.forEach { put(it) } }
                })
                if (sendTools) {
                    put("tools", toolList)
                    put("tool_choice", "auto")
                }
                put("temperature", custom?.temperature ?: 0.5)
                put(if (useCompletionTokens) "max_completion_tokens" else "max_tokens", custom?.maxTokens ?: 500)
            }
            val request = newRequest("/chat/completions")
                .post(body.toString().toRequestBody(JSON_TYPE))
                .build()
            val (code, raw, retryAfter) = httpClient.newCall(request).execute().use {
                Triple(it.code, it.body?.string().orEmpty(), it.header("retry-after"))
            }
            if (code in 200..299) {
                // Count what the provider says this request used, whether or not the answer turns out to be readable.
                com.jarvis.assistant.provider.TokenUsageParser.openAiFromText(raw)?.let { com.jarvis.assistant.provider.ChatTokenLedger.record(it) }
                return try {
                    JSONObject(raw).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                } catch (e: Exception) {
                    reportHttpError(500, raw, null)
                    null
                }
            }
            if (custom != null && code == 400 && !useCompletionTokens && raw.contains("max_completion_tokens")) {
                useCompletionTokens = true
                continue
            }
            if (code == 400 && raw.contains("tool_use_failed") && !retriedToolFailure) {
                retriedToolFailure = true
                continue
            }
            if (sendTools && (code == 400 || code == 413 || code == 422)) {
                Log.w(TAG, "$engineName rejected the tool list (HTTP $code). Retrying without tools.")
                sendTools = false
                continue
            }
            reportHttpError(code, raw, retryAfter)
            return null
        }
        reportHttpError(400, "", null)
        return null
    }

    private suspend fun reportException(e: Exception) {
        Log.e(TAG, "$engineName turn failed: " + e.javaClass.simpleName + if (custom == null) " " + e.message else "")
        groqListener.onError(
            "$engineName network error: " + e.javaClass.simpleName + (if (custom == null) e.message?.let { " - " + it.take(100) }.orEmpty() else ""),
            false,
            "GROQ_NETWORK"
        )
        speak("I could not reach $engineName. Please check your internet connection and try again.")
        groqListener.onTurnCompleted()
    }

    private suspend fun reportHttpError(code: Int, raw: String, retryAfter: String?) {
        val detail = try {
            JSONObject(raw).optJSONObject("error")?.optString("message", "").orEmpty()
        } catch (e: Exception) {
            ""
        }
        Log.w(TAG, if (custom == null) "Groq HTTP $code ${detail.take(160)}" else "$engineName HTTP $code")
        when (code) {
            401, 403 -> {
                groqListener.onError(
                    if (custom == null) "Groq rejected the API key. Check it in Settings > AI Engine."
                    else "${custom.name} rejected the API key. Check it in API Key & Model Settings.",
                    true,
                    if (custom == null) "GROQ_KEY_INVALID" else "CUSTOM_KEY_INVALID"
                )
                groqListener.onConnectionStateChanged("ERROR \u2022 INVALID KEY")
            }
            429 -> {
                val wait = retryAfter?.trim()?.toIntOrNull()
                val tail = if (wait != null && wait in 1..120) " Try again in about $wait seconds." else " Please wait a moment."
                speak(if (custom == null) "Groq's limit has been reached.$tail You can switch to Gemini in Settings."
                      else "$engineName's limit has been reached.$tail")
                groqListener.onTurnCompleted()
            }
            else -> {
                groqListener.onError("$engineName error " + code + (if (custom == null) ": " + detail.take(140) else ""), false, if (custom == null) "GROQ_HTTP_ERROR" else "CUSTOM_HTTP_ERROR")
                speak("Sorry, $engineName returned an error. Please try again.")
                groqListener.onTurnCompleted()
            }
        }
    }

    private suspend fun respond(userText: String) {
        addHistory(JSONObject().put("role", "user").put("content", userText))
        var rounds = 0
        while (rounds < 5) {
            rounds++
            val message = chat() ?: return
            val calls = message.optJSONArray("tool_calls")
            if (calls != null && calls.length() > 0) {
                addHistory(
                    JSONObject()
                        .put("role", "assistant")
                        .put("content", contentOf(message))
                        .put("tool_calls", calls)
                )
                val waiting = ArrayList<Pair<String, CompletableDeferred<JSONObject>>>()
                for (i in 0 until calls.length()) {
                    val call = calls.optJSONObject(i) ?: continue
                    val id = call.optString("id", "call_" + System.nanoTime() + "_" + i)
                    val function = call.optJSONObject("function")
                    val name = function?.optString("name", "").orEmpty()
                    val args = try {
                        val rawArgs = function?.optString("arguments", "{}").orEmpty()
                        JSONObject(if (rawArgs.isBlank()) "{}" else rawArgs)
                    } catch (e: Exception) {
                        JSONObject()
                    }
                    val waiter = CompletableDeferred<JSONObject>()
                    pendingTools[id] = waiter
                    waiting.add(Pair(id, waiter))
                    groqListener.onToolCall(id, name, args)
                }
                for ((id, waiter) in waiting) {
                    val result = withTimeoutOrNull(60_000L) { waiter.await() }
                        ?: JSONObject().put("error", "The tool took too long to answer.")
                    pendingTools.remove(id)
                    addHistory(
                        JSONObject()
                            .put("role", "tool")
                            .put("tool_call_id", id)
                            .put("content", result.toString().take(3000))
                    )
                }
                continue
            }

            val text = contentOf(message).trim()
            addHistory(JSONObject().put("role", "assistant").put("content", text))
            if (text.isNotBlank()) {
                groqListener.onAssistantTextReceived(text)
                speak(text)
            }
            groqListener.onTurnCompleted()
            return
        }
        groqListener.onTurnCompleted()
    }

    private fun contentOf(message: JSONObject): String =
        if (message.isNull("content")) "" else message.optString("content", "")

    private fun addHistory(message: JSONObject) {
        synchronized(history) {
            history.add(message)
            while (history.size > MAX_HISTORY) history.removeAt(0)
            while (history.isNotEmpty() && history[0].optString("role") != "user") history.removeAt(0)
        }
    }

    // ------------------------------------------------------------------------------------------
    // Prompt and tools (kept short so Groq's per-minute token limits are not used up)
    // ------------------------------------------------------------------------------------------

    private fun compactPrompt(): String {
        val marker = "=== ACTIVITY LOG"
        val markerIndex = systemPromptText.indexOf(marker)
        val base = if (markerIndex >= 0) systemPromptText.substring(0, markerIndex) else systemPromptText
        val log = if (markerIndex >= 0) systemPromptText.substring(markerIndex).take(3_500) else ""
        val skills = try {
            com.jarvis.assistant.skills.SkillStore.get(context).promptSection(compact = true)
        } catch (_: Exception) { "" }
        val studyLive = com.jarvis.assistant.study.StudyBoardController.promptContextSection()
        val kyraa = when (PersonaMode.current(context)) {
            PersonaMode.Persona.KYRAA -> com.jarvis.assistant.persona.KyraaPrompt.compact(com.jarvis.assistant.persona.KyraaMode.mood(context))
            PersonaMode.Persona.ULTRON -> com.jarvis.assistant.persona.UltronPrompt.compact(
                PersonaMode.ultronMood(context), PersonaMode.ultronTemperament(context)
            )
            PersonaMode.Persona.JARVIS -> ""
        }
        val lifeMemory = if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) "" else try {
            kotlinx.coroutines.runBlocking { com.jarvis.assistant.lifememory.LifeMemory.compactSection(context) }
        } catch (_: Throwable) { "" }
        return kyraa + lifeMemory + base.take(3_500) + com.jarvis.assistant.util.ConfirmationPolicy.promptSection() + genderStore.promptSection() + skills + studyLive + "\n\n" + log + "\n\n" +
            "ENGINE NOTES: You are running on the $engineName engine. Reply in one to three short, natural spoken sentences in the " +
            "user's language. Never use markdown, lists, emojis or asterisks. When the user asks " +
            "you to do something on the phone, call the matching tool instead of describing it. " +
            "When the user asks to explain a study question, solve homework, draw a diagram, answer a quiz question, ask a follow-up doubt during or after explanation, or control the Study Board, " +
            "call study_board_explain (mode='doubt' for follow-ups, 'new' for fresh questions, or 'auto') or study_board_control immediately (use action='get_state' if asked what is written on the board or what happened), and reply with only a brief 2-5 word confirmation. " +
            "Say a task is done only after the tool result says success. If a tool result starts with REFUSED, follow its instructions exactly."
    }

    private fun buildTools(): JSONArray {
        val out = JSONArray()
        val declarations = try {
            allToolDeclarations()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read tool list: ${e.message}")
            JSONArray()
        }
        for (i in 0 until declarations.length()) {
            val d = declarations.optJSONObject(i) ?: continue
            val name = d.optString("name", "")
            if (name.isBlank()) continue
            val params = d.optJSONObject("parameters")
                ?: JSONObject().put("type", "OBJECT").put("properties", JSONObject())
            val function = JSONObject()
                .put("name", name)
                .put("description", firstSentence(d.optString("description", ""), 140))
                .put("parameters", convertSchema(params, 70))
            out.put(JSONObject().put("type", "function").put("function", function))
        }
        return out
    }

    private fun convertSchema(src: JSONObject, descMax: Int): JSONObject {
        val out = JSONObject()
        val keys = src.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = src.get(key)
            when {
                key == "type" && value is String -> out.put(key, value.lowercase(Locale.ROOT))
                key == "description" && value is String -> out.put(key, firstSentence(value, descMax))
                key == "items" && value is JSONObject -> out.put(key, convertSchema(value, descMax))
                key == "properties" && value is JSONObject -> {
                    val props = JSONObject()
                    val names = value.keys()
                    while (names.hasNext()) {
                        val propName = names.next()
                        val child = value.optJSONObject(propName)
                        props.put(propName, if (child != null) convertSchema(child, descMax) else value.get(propName))
                    }
                    out.put(key, props)
                }
                else -> out.put(key, value)
            }
        }
        if (out.optString("type") == "array" && !out.has("items")) {
            out.put("items", JSONObject().put("type", "string"))
        }
        return out
    }

    private fun firstSentence(text: String, maxChars: Int): String {
        val t = text.trim().replace(Regex("\\s+"), " ")
        val cut = t.indexOf(". ")
        val base = if (cut in 20..maxChars) t.substring(0, cut + 1) else t
        return if (base.length <= maxChars) base else base.substring(0, maxChars - 1).trimEnd() + "\u2026"
    }

    // ------------------------------------------------------------------------------------------
    // Speaking: Android text-to-speech turned into the PCM the player expects (24 kHz, 16-bit, mono)
    // ------------------------------------------------------------------------------------------

    private suspend fun speak(rawText: String) {
        val clean = sanitizeForSpeech(rawText)
        if (clean.isBlank()) return
        for (part in splitForSpeech(clean)) {
            val pcm = synthesize(part) ?: continue
            var offset = 0
            while (offset < pcm.size) {
                val end = min(offset + OUT_CHUNK_BYTES, pcm.size)
                groqListener.onAudioDataReceived(pcm.copyOfRange(offset, end))
                offset = end
            }
        }
    }

    private fun sanitizeForSpeech(text: String): String =
        text.replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "\$1")
            .replace(Regex("[*_#`~>|]"), "")
            .replace(Regex("[\\p{So}\\p{Sk}]"), "")
            .replace(Regex("[ \\t]+"), " ")
            .trim()

    private fun splitForSpeech(text: String): List<String> {
        val pieces = Regex("(?<=[.!?\u0964])\\s+|\\n+").split(text).map { it.trim() }.filter { it.isNotEmpty() }
        val merged = ArrayList<String>()
        var current = StringBuilder()
        for (piece in pieces) {
            if (current.isNotEmpty()) current.append(' ')
            current.append(piece)
            if (current.length >= 60) {
                merged.add(current.toString())
                current = StringBuilder()
            }
        }
        if (current.isNotEmpty()) merged.add(current.toString())
        return merged.map { if (it.length > 600) it.take(600) else it }
    }

    private suspend fun synthesize(text: String): ByteArray? {
        val ok = withTimeoutOrNull(4_000L) { ttsReady.await() } ?: false
        val engine = tts
        if (!ok || engine == null) return null

        val wanted = if (text.any { it in '\u0900'..'\u097F' }) Locale("hi", "IN") else Locale("en", "IN")
        if (ttsLocale != wanted) {
            val result = engine.setLanguage(wanted)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.US)
            }
            ttsLocale = wanted
        }

        try {
            engine.setPitch(genderStore.pitch())
        } catch (_: Exception) {
        }

        val id = "groq_tts_" + ttsCounter.incrementAndGet()
        val done = CompletableDeferred<Boolean>()
        ttsWaiters[id] = done
        val file = File(context.cacheDir, "$id.wav")
        try {
            val rc = engine.synthesizeToFile(text, Bundle(), file, id)
            if (rc != TextToSpeech.SUCCESS) {
                ttsWaiters.remove(id)
                return null
            }
            val finished = withTimeoutOrNull(15_000L) { done.await() } ?: false
            ttsWaiters.remove(id)
            if (!finished || !file.exists()) return null
            return wavToPcm24k(file.readBytes())
        } catch (e: Exception) {
            Log.w(TAG, "Speech synthesis failed: ${e.message}")
            return null
        } finally {
            try {
                file.delete()
            } catch (_: Exception) {
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // WAV helpers
    // ------------------------------------------------------------------------------------------

    private fun pcmToWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val out = ByteArray(44 + pcm.size)
        fun ascii(offset: Int, s: String) {
            for (i in s.indices) out[offset + i] = s[i].code.toByte()
        }
        fun int32(offset: Int, v: Int) {
            out[offset] = (v and 0xFF).toByte()
            out[offset + 1] = ((v shr 8) and 0xFF).toByte()
            out[offset + 2] = ((v shr 16) and 0xFF).toByte()
            out[offset + 3] = ((v shr 24) and 0xFF).toByte()
        }
        fun int16(offset: Int, v: Int) {
            out[offset] = (v and 0xFF).toByte()
            out[offset + 1] = ((v shr 8) and 0xFF).toByte()
        }
        ascii(0, "RIFF")
        int32(4, 36 + pcm.size)
        ascii(8, "WAVE")
        ascii(12, "fmt ")
        int32(16, 16)
        int16(20, 1)
        int16(22, 1)
        int32(24, sampleRate)
        int32(28, sampleRate * 2)
        int16(32, 2)
        int16(34, 16)
        ascii(36, "data")
        int32(40, pcm.size)
        System.arraycopy(pcm, 0, out, 44, pcm.size)
        return out
    }

    private fun leInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun leShort(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    /** Reads a 16-bit WAV file and returns mono 24 kHz little-endian PCM, or null when it cannot be read. */
    private fun wavToPcm24k(bytes: ByteArray): ByteArray? {
        if (bytes.size < 44) return null
        val channels = leShort(bytes, 22)
        val sampleRate = leInt(bytes, 24)
        val bits = leShort(bytes, 34)
        if (bits != 16 || channels < 1 || sampleRate < 4_000) return null

        var pos = 12
        var dataStart = -1
        var dataLen = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val len = leInt(bytes, pos + 4)
            if (id == "data") {
                dataStart = pos + 8
                dataLen = if (len <= 0 || dataStart + len > bytes.size) bytes.size - dataStart else len
                break
            }
            if (len < 0) break
            pos += 8 + len
        }
        if (dataStart < 0 || dataLen <= 0) return null

        val frames = dataLen / (2 * channels)
        if (frames <= 0) return null
        val mono = ShortArray(frames)
        for (f in 0 until frames) {
            var sum = 0
            for (c in 0 until channels) {
                val o = dataStart + (f * channels + c) * 2
                sum += (bytes[o].toInt() and 0xFF or (bytes[o + 1].toInt() shl 8)).toShort().toInt()
            }
            mono[f] = (sum / channels).toShort()
        }

        if (sampleRate == OUTPUT_RATE) {
            val out = ByteArray(frames * 2)
            for (i in 0 until frames) {
                val v = mono[i].toInt()
                out[2 * i] = (v and 0xFF).toByte()
                out[2 * i + 1] = ((v shr 8) and 0xFF).toByte()
            }
            return out
        }

        val ratio = sampleRate.toDouble() / OUTPUT_RATE.toDouble()
        val outLen = (frames / ratio).toInt()
        val out = ByteArray(outLen * 2)
        for (i in 0 until outLen) {
            val position = i * ratio
            val index = position.toInt()
            val frac = position - index
            val s0 = mono[min(index, frames - 1)].toInt()
            val s1 = mono[min(index + 1, frames - 1)].toInt()
            val v = (s0 + (s1 - s0) * frac).toInt().coerceIn(-32768, 32767)
            out[2 * i] = (v and 0xFF).toByte()
            out[2 * i + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    companion object {
        private const val TAG = "GroqLiveSession"
        private const val BASE = "https://api.groq.com/openai/v1"
        private const val STT_MODEL = "whisper-large-v3-turbo"
        private const val OUTPUT_RATE = 24_000
        private const val OUT_CHUNK_BYTES = 4_800
        private const val MAX_HISTORY = 14

        private const val MIN_SPEECH_RMS = 700.0
        private const val START_MS = 100
        private const val MIN_SPEECH_MS = 300
        private const val END_SILENCE_MS = 900
        private const val MAX_UTTERANCE_MS = 15_000
        private const val PRE_ROLL_BYTES = 12_800

        private val JSON_TYPE = "application/json".toMediaType()
        private val WAV_TYPE = "audio/wav".toMediaType()
        private val customHttp: OkHttpClient by lazy {
            http.newBuilder().followRedirects(false).followSslRedirects(false).build()
        }
        private val http: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
