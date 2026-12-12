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
import com.jarvis.assistant.background.JarvisWakeWordService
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

    fun isReady() = ready
    fun isActive() = active

    /** Why a live game voice cannot start here, or null when it can. */
    fun unavailableReason(): String? {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return "MIC_PERMISSION"
        if (AiEngineStore(app).useGroq) return "Live game voice needs the Gemini voice engine, which is switched off in settings."
        if (TaskRouter.getRouteForTask(app, TaskType.VOICE_CONVERSATION) !is TaskRouteResolution.Gemini) return "Live game voice needs the Gemini voice route."
        if (JarvisApp.instance.preferences.apiKey.isBlank()) return "Add your Gemini API key in JARVIS settings to talk live."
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
        GeminiLiveWebSocket.extraDeclarations = { declarations() }
        GeminiLiveWebSocket.temperatureOverride = 0.95
        pauseWake()

        val pl = AudioPlayer(
            onPlaybackStateChanged = { playing -> recorder?.isMuted?.set(playing) },
            onPlaybackAmplitude = { }
        ).apply { start() }
        player = pl

        val rec = AudioRecorder { chunk, _, _ -> if (chunk.isNotEmpty() && ready) socket?.sendAudioChunk(chunk) }
        recorder = rec
        if (!rec.start(sc)) { stop(); return "The microphone could not be opened." }

        val ws = GeminiLiveWebSocket(
            apiKey = prefs.apiKey.trim(),
            model = prefs.aiModel,
            voiceName = VoiceGenderStore(app).voiceFor(prefs.voice),
            systemPrompt = systemPrompt,
            listener = listener
        )
        socket = ws
        ws.connect(sc)
        return null
    }

    fun send(text: String): Boolean = ready && socket?.sendClientContent(text) == true

    fun stop() {
        if (!active && socket == null) return
        active = false
        ready = false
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
        override fun onAudioDataReceived(pcmData: ByteArray) { player?.enqueueAudio(pcmData) }
        override fun onAssistantTextReceived(textChunk: String) { main.post { if (active) host.onAssistantText(textChunk) } }
        override fun onUserTextReceived(textChunk: String) { main.post { if (active) host.onUserText(textChunk) } }
        override fun onInterrupted() { player?.flush() }
        override fun onTurnCompleted() {
            player?.notifyTurnComplete()
            main.post { if (active) host.onTurnDone() }
        }
        override fun onError(message: String, isFatal: Boolean, errorCode: String?) {
            if (isFatal) ready = false
            main.post { if (active) host.onProblem(message) }
        }
        override fun onToolCall(callId: String, name: String, args: JSONObject) {
            main.post {
                val result = if (!active) JSONObject().put("error", "The game has ended.") else try {
                    if (name in GAME_TOOLS) host.onToolCall(name, args) else JSONObject().put("error", "That is not available while a game is on. Stay in the game.")
                } catch (e: Exception) {
                    JSONObject().put("error", "Tool failed: ${e.javaClass.simpleName}")
                }
                socket?.sendToolResponse(callId, name, result)
            }
        }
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
        runCatching { if (JarvisWakeWordService.isRunning()) JarvisWakeWordService.stopService(app) }
    }

    private fun resumeWake() {
        if (!wakePaused) return
        wakePaused = false
        runCatching { StudyBoardController.setNarrating(false) }
        runCatching { JarvisConversationService.onStudyBoardNarrationChanged(app, false) }
    }

    companion object {
        val GAME_TOOLS = setOf("play_move", "explain", "game_state")
    }
}
