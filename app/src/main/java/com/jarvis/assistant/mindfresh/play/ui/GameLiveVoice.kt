package com.jarvis.assistant.mindfresh.play.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.audio.AudioPlayer
import com.jarvis.assistant.audio.AudioRecorder
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.network.GeminiLiveWebSocket
import com.jarvis.assistant.provider.TaskRouteResolution
import com.jarvis.assistant.provider.TaskRouter
import com.jarvis.assistant.provider.TaskType
import com.jarvis.assistant.security.AiEngineStore
import com.jarvis.assistant.study.StudyBoardController
import com.jarvis.assistant.voice.VoiceGenderStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * JARVIS's real live voice during a game: the same Gemini Live session, voice and microphone pipeline that JARVIS uses for
 * conversation, so he hears the person speak, answers in real time with emotion, and plays his own moves by calling the
 * game's tools. The game's rules engine still checks every move he names.
 */
class GameLiveVoice(context: Context, private val host: Host) {
    interface Host {
        /** The session became ready (true) or dropped (false). On a reconnect the host should re-sync the position. */
        fun onReady(ready: Boolean, status: String)
        /** A game tool was called. Runs on the main thread; the returned JSON goes back to JARVIS. */
        fun onToolCall(name: String, args: JSONObject): JSONObject
        fun onAssistantText(chunk: String)
        fun onUserText(chunk: String)
        fun onTurnDone()
        fun onProblem(message: String)
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    private var socket: GeminiLiveWebSocket? = null
    private var player: AudioPlayer? = null
    private var recorder: AudioRecorder? = null
    @Volatile private var ready = false
    @Volatile private var active = false
    private var wakePaused = false
    private var savedDeclarations: (() -> JSONArray?)? = null
    private var savedTemperature: Double? = null
    private var savedNoInterruption = false
    /** After his move is played JARVIS has had his one line: anything he still says before that turn ends is dropped. */
    @Volatile private var dropUntilTurnEnd = false

    // Turn-taking: JARVIS is never cut off by the game's own messages, and a move is only played once he has finished talking.
    private val outbox = ArrayDeque<Pair<String, Long>>()
    @Volatile private var generating = false
    @Volatile private var lastActivityAt = 0L
    private val drainTick = object : Runnable {
        override fun run() {
            if (!active) { outbox.clear(); return }
            if (outbox.isNotEmpty()) {
                val waited = System.currentTimeMillis() - outbox.first().second
                if (isIdle() || waited > MAX_QUEUE_WAIT_MS) {
                    val (text, _) = outbox.removeFirst()
                    if (ready) { dropUntilTurnEnd = false; generating = true; lastActivityAt = System.currentTimeMillis(); socket?.sendClientContent(text) }
                }
            }
            if (outbox.isNotEmpty()) main.postDelayed(this, 150)
        }
    }
    private val unmuteTick = Runnable { updateMic() }

    fun isReady() = ready
    fun isActive() = active

    /** Why a live game voice cannot start here, or null when it can. */
    fun unavailableReason(): String? {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return "MIC_PERMISSION"
        if (AiEngineStore(app).useGroq) return "Live game voice needs the Gemini voice engine, which is switched off in settings."
        if (TaskRouter.getRouteForTask(app, TaskType.VOICE_CONVERSATION) !is TaskRouteResolution.Gemini) return "Live game voice needs the Gemini voice route."
        if (!com.jarvis.assistant.auth.AuthManager.isSignedIn && JarvisApp.instance.preferences.effectiveCommGeminiApiKey().isBlank()) {
            return "Add your Gemini API key in Settings (API & Connection) or sign in for server fallback tokens."
        }
        return null
    }

    /** Opens the session. Returns an error message, or null when it is connecting. */
    fun start(systemPrompt: String): String? {
        if (active) return null
        unavailableReason()?.let { return it }
        val prefs = JarvisApp.instance.preferences
        active = true
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = sc

        savedDeclarations = GeminiLiveWebSocket.extraDeclarations
        savedTemperature = GeminiLiveWebSocket.temperatureOverride
        savedNoInterruption = GeminiLiveWebSocket.noInterruption
        GeminiLiveWebSocket.extraDeclarations = { declarations() }
        pauseWake()

        try {
            val pl = AudioPlayer(
                onPlaybackStateChanged = { playing -> if (playing) recorder?.isMuted?.set(true) else main.post { updateMic() } },
                onPlaybackAmplitude = { }
            ).apply { start() }
            player = pl

            val rec = AudioRecorder { chunk, _, _ -> if (chunk.isNotEmpty() && ready) socket?.sendAudioChunk(chunk) }
            recorder = rec
            if (!rec.start(sc)) { stop(); return "The microphone could not be opened." }

            val voiceName = VoiceGenderStore(app).voiceFor(prefs.voice)
            val byokKey = prefs.effectiveCommGeminiApiKey()
            sc.launch {
                val ephemeral = if (byokKey.isBlank()) {
                    when (val tok = com.jarvis.assistant.comm.voice.GeminiLiveTokenClient.requestEphemeralToken(prefs.aiModel)) {
                        is com.jarvis.assistant.comm.voice.GeminiLiveTokenClient.Outcome.Issued -> tok.session
                        else -> null
                    }
                } else {
                    null
                }
                if (!active) return@launch
                if (byokKey.isBlank() && ephemeral == null) {
                    main.post {
                        host.onProblem("No personal Communication/Voice Gemini key is saved in Settings and server-side GEMINI_API_KEY is not configured.")
                        stop()
                    }
                    return@launch
                }
                val ws = GeminiLiveWebSocket(
                    apiKey = if (ephemeral != null) "" else byokKey,
                    model = ephemeral?.model ?: prefs.aiModel,
                    voiceName = voiceName,
                    systemPrompt = systemPrompt,
                    listener = listener,
                    sessionTemperature = 0.95,
                    sessionNoInterruption = true,
                    ephemeralToken = ephemeral?.token,
                    ephemeralWsUrl = ephemeral?.wsUrl,
                    ephemeralAuthScheme = ephemeral?.authScheme ?: "Token"
                )
                socket = ws
                ws.connect(sc)
            }
        } catch (e: Exception) {
            stop()
            return "Live voice could not start (${e.javaClass.simpleName})."
        }
        return null
    }

    /** True when JARVIS is not generating, nothing is queued to play and the last syllable has been heard. */
    private fun isIdle(): Boolean {
        val quietFor = System.currentTimeMillis() - lastActivityAt
        val stillGenerating = generating && quietFor < GENERATION_STALE_MS
        return !stillGenerating && (player?.remainingMs() ?: 0L) <= 0L && quietFor > 250
    }

    /** Keeps the mic closed while JARVIS is audible and for a short tail after, so his own voice never interrupts him. */
    private fun updateMic() {
        main.removeCallbacks(unmuteTick)
        val left = player?.remainingMs() ?: 0L
        if (left > 0L) { recorder?.isMuted?.set(true); main.postDelayed(unmuteTick, left + MIC_TAIL_MS); return }
        val sinceActivity = System.currentTimeMillis() - lastActivityAt
        if (generating && sinceActivity < MIC_TAIL_MS) { main.postDelayed(unmuteTick, MIC_TAIL_MS); return }
        recorder?.isMuted?.set(false)
    }

    /**
     * Sends a game message to JARVIS, but never while he is talking: a client message interrupts whatever he is saying, so it
     * waits in a queue until he is quiet (or for at most [MAX_QUEUE_WAIT_MS], in case a turn-end signal is lost).
     */
    fun send(text: String): Boolean {
        if (!ready) return false
        outbox.addLast(text to System.currentTimeMillis())
        main.removeCallbacks(drainTick)
        main.post(drainTick)
        return true
    }

    fun stop() {
        if (!active && socket == null) return
        active = false
        ready = false
        generating = false
        dropUntilTurnEnd = false
        GeminiLiveWebSocket.noInterruption = savedNoInterruption
        outbox.clear()
        main.removeCallbacks(drainTick); main.removeCallbacks(unmuteTick)
        runCatching { socket?.disconnect() }
        socket = null
        runCatching { recorder?.stop() }
        recorder = null
        runCatching { player?.flush(); player?.release() }
        player = null
        GeminiLiveWebSocket.extraDeclarations = savedDeclarations
        GeminiLiveWebSocket.temperatureOverride = savedTemperature
        resumeWake()
        scope?.cancel()
        scope = null
    }

    private val listener = object : GeminiLiveWebSocket.Listener {
        override fun onConnectionStateChanged(status: String) {
            val nowReady = status == "LIVE"
            ready = nowReady
            main.post { if (active) host.onReady(nowReady, status) }
        }
        override fun onAudioDataReceived(pcmData: ByteArray) { generating = true; lastActivityAt = System.currentTimeMillis(); if (!dropUntilTurnEnd) player?.enqueueAudio(pcmData) }
        override fun onAssistantTextReceived(textChunk: String) { generating = true; lastActivityAt = System.currentTimeMillis(); if (!dropUntilTurnEnd) main.post { if (active) host.onAssistantText(textChunk) } }
        override fun onUserTextReceived(textChunk: String) { dropUntilTurnEnd = false; main.post { if (active) host.onUserText(textChunk) } }
        // A model "interrupted" signal never wipes speech that is already queued: he finishes the sentence he started.
        override fun onInterrupted() { generating = false; lastActivityAt = System.currentTimeMillis(); dropUntilTurnEnd = false }
        override fun onTurnCompleted() {
            generating = false; lastActivityAt = System.currentTimeMillis(); dropUntilTurnEnd = false
            player?.notifyTurnComplete()
            main.post { if (active) host.onTurnDone() }
        }
        override fun onError(message: String, isFatal: Boolean, errorCode: String?) {
            if (isFatal) ready = false
            main.post { if (active) host.onProblem(message) }
        }
        override fun onToolCall(callId: String, name: String, args: JSONObject) {
            generating = true; lastActivityAt = System.currentTimeMillis()
            main.post {
                if (name == "play_move") runWhenSpeechEnds(System.currentTimeMillis()) { answerTool(callId, name, args) }
                else answerTool(callId, name, args)
            }
        }
    }

    /** Runs [block] once JARVIS has finished saying what he was saying (the move he announces is played after his words). */
    private fun runWhenSpeechEnds(since: Long, block: () -> Unit) {
        if (!active) return
        val left = player?.remainingMs() ?: 0L
        val timedOut = System.currentTimeMillis() - since > MAX_MOVE_WAIT_MS
        if (left <= 0L || timedOut) {
            // A short beat after the last word, like a person who finishes the sentence and then reaches for the piece.
            main.postDelayed({ if (active) block() }, MOVE_BEAT_MS)
        } else main.postDelayed({ runWhenSpeechEnds(since, block) }, minOf(left, 200L).coerceAtLeast(60L))
    }

    private fun answerTool(callId: String, name: String, args: JSONObject) {
        val result = if (!active) JSONObject().put("error", "The game has ended.") else try {
            if (name in GAME_TOOLS) host.onToolCall(name, args) else JSONObject().put("error", "That is not available while a game is on. Stay in the game.")
        } catch (e: Exception) {
            JSONObject().put("error", "Tool failed: ${e.javaClass.simpleName}")
        }
        lastActivityAt = System.currentTimeMillis()
        if (name == "play_move" && result.optBoolean("ok", false)) {
            dropUntilTurnEnd = true
            main.postDelayed({ dropUntilTurnEnd = false }, DROP_SAFETY_MS) // never swallow a later turn if the end signal is lost
        }
        socket?.sendToolResponse(callId, name, result)
    }

    private fun declarations(): JSONArray = JSONArray().apply {
        put(decl("play_move", "Plays YOUR move in the game. Pass the move written exactly as one of the legal moves you were given.", mapOf("move" to "The move, exactly as in the legal move list."), listOf("move")))
        put(decl("explain", "Asks the game engine to explain something about the position or the rules correctly: why a move is legal or illegal, how a piece moves, the best move, threats, who is winning. Use it for any doubt, then explain the answer in your own words.", mapOf("question" to "The doubt, in the person's own words."), listOf("question")))
        put(decl("game_state", "Returns the current position and the legal moves for the side to move.", emptyMap(), emptyList()))
    }

    private fun decl(name: String, description: String, props: Map<String, String>, required: List<String>): JSONObject = JSONObject().apply {
        put("name", name)
        put("description", description)
        if (props.isNotEmpty()) put("parameters", JSONObject().apply {
            put("type", "OBJECT")
            put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, JSONObject().put("type", "STRING").put("description", v)) } })
            put("required", JSONArray(required))
        })
    }

    private fun pauseWake() {
        if (wakePaused) return
        wakePaused = true
        runCatching { StudyBoardController.setNarrating(true) }
        runCatching { JarvisConversationService.onStudyBoardNarrationChanged(app, true) }
    }

    private fun resumeWake() {
        if (!wakePaused) return
        wakePaused = false
        runCatching { StudyBoardController.setNarrating(false) }
        runCatching { JarvisConversationService.onStudyBoardNarrationChanged(app, false) }
    }

    companion object {
        val GAME_TOOLS = setOf("play_move", "explain", "game_state")
        private const val MAX_QUEUE_WAIT_MS = 20_000L
        private const val GENERATION_STALE_MS = 8_000L
        private const val MAX_MOVE_WAIT_MS = 25_000L
        private const val MOVE_BEAT_MS = 350L
        private const val MIC_TAIL_MS = 450L
        private const val DROP_SAFETY_MS = 9_000L
    }
}
