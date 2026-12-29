package com.jarvis.assistant.comm.voip

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.auth.SupabaseConfig
import com.jarvis.assistant.network.NetworkGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Zero-extra-server WebRTC signaling over Supabase Realtime Broadcast (Phoenix Channels v1.0.0).
 * Exchanges SDP offer/answer, trickle ICE candidates, takeover, and hangup messages between
 * two devices that share the same room code — no extra signaling VPS required.
 */
class SupabaseRealtimeSignaling(
    private val topic: String,
    private val onSignal: (type: String, payload: JsonObject) -> Unit,
    private val onJoined: () -> Unit,
    private val onError: (String) -> Unit
) {
    private val senderId = UUID.randomUUID().toString()
    private val refSeq = AtomicLong(1L)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var heartbeatJob: Job? = null

    private val http = OkHttpClient.Builder()
        .addInterceptor(NetworkGuard.shared)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile
    private var ws: WebSocket? = null

    suspend fun connect(): Result<Unit> {
        if (!SupabaseConfig.isConfigured) {
            return Result.failure(IllegalStateException("Supabase project is not configured in this build."))
        }
        val url = VoipIceConfig.supabaseRealtimeWssUrl(SupabaseConfig.url, SupabaseConfig.publishableKey)
        if (!url.startsWith("wss://")) {
            return Result.failure(IllegalStateException("Invalid Supabase Realtime URL."))
        }
        val accessToken = (AuthManager.validAccessToken() as? AuthResult.Success)?.value
        val req = Request.Builder()
            .url(url)
            .apply { if (!accessToken.isNullOrBlank()) header("Authorization", "Bearer $accessToken") }
            .build()

        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val joinMsg = JsonObject().apply {
                    addProperty("topic", topic)
                    addProperty("event", "phx_join")
                    add("payload", JsonObject().apply {
                        add("config", JsonObject().apply {
                            add("broadcast", JsonObject().apply {
                                addProperty("self", false)
                                addProperty("ack", false)
                            })
                        })
                        if (!accessToken.isNullOrBlank()) addProperty("access_token", accessToken)
                    })
                    addProperty("ref", refSeq.getAndIncrement().toString())
                }
                webSocket.send(joinMsg.toString())
                startHeartbeat(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull() ?: return
                val event = obj.get("event")?.takeIf { it.isJsonPrimitive }?.asString ?: return
                when (event) {
                    "phx_reply" -> {
                        val payload = obj.getAsJsonObject("payload")
                        val status = payload?.get("status")?.takeIf { it.isJsonPrimitive }?.asString
                        val replyTopic = obj.get("topic")?.takeIf { it.isJsonPrimitive }?.asString
                        if (replyTopic == topic && status == "ok" && !_connected.value) {
                            _connected.value = true
                            onJoined()
                        } else if (replyTopic == topic && status == "error") {
                            onError("Realtime channel rejected join. Ensure Realtime is enabled on Supabase.")
                        }
                    }
                    "broadcast" -> {
                        val payload = obj.getAsJsonObject("payload") ?: return
                        val innerEvent = payload.get("event")?.takeIf { it.isJsonPrimitive }?.asString ?: return
                        if (innerEvent != SIGNAL_EVENT) return
                        val data = payload.getAsJsonObject("payload") ?: return
                        val from = data.get("sender_id")?.takeIf { it.isJsonPrimitive }?.asString
                        if (from == senderId) return
                        val type = data.get("type")?.takeIf { it.isJsonPrimitive }?.asString ?: return
                        onSignal(type, data)
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _connected.value = false
                heartbeatJob?.cancel()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _connected.value = false
                heartbeatJob?.cancel()
                onError(t.message ?: "Realtime signaling connection failed.")
            }
        })
        return Result.success(Unit)
    }

    private fun startHeartbeat(socket: WebSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(25_000L)
                val hb = JsonObject().apply {
                    addProperty("topic", "phoenix")
                    addProperty("event", "heartbeat")
                    add("payload", JsonObject())
                    addProperty("ref", refSeq.getAndIncrement().toString())
                }
                if (!socket.send(hb.toString())) break
            }
        }
    }

    fun sendOffer(callId: String, sdp: String): Boolean = send("offer", callId) {
        addProperty("sdp", sdp)
    }

    fun sendAnswer(callId: String, sdp: String): Boolean = send("answer", callId) {
        addProperty("sdp", sdp)
    }

    fun sendIceCandidate(callId: String, candidate: String, sdpMid: String, sdpMLineIndex: Int): Boolean =
        send("ice_candidate", callId) {
            addProperty("candidate", candidate)
            addProperty("sdpMid", sdpMid)
            addProperty("sdpMLineIndex", sdpMLineIndex)
        }

    fun sendHangup(callId: String, reason: String): Boolean = send("hangup", callId) {
        addProperty("reason", reason)
    }

    fun sendTakeover(callId: String, enabled: Boolean): Boolean = send("takeover", callId) {
        addProperty("enabled", enabled)
    }

    private fun send(type: String, callId: String, populate: JsonObject.() -> Unit): Boolean {
        val socket = ws ?: return false
        val inner = JsonObject().apply {
            addProperty("sender_id", senderId)
            addProperty("type", type)
            addProperty("call_id", callId)
            populate()
        }
        val frame = JsonObject().apply {
            addProperty("topic", topic)
            addProperty("event", "broadcast")
            add("payload", JsonObject().apply {
                addProperty("type", "broadcast")
                addProperty("event", SIGNAL_EVENT)
                add("payload", inner)
            })
            addProperty("ref", refSeq.getAndIncrement().toString())
        }
        return socket.send(frame.toString())
    }

    fun close() {
        heartbeatJob?.cancel()
        val socket = ws
        if (socket != null) {
            runCatching {
                val leave = JsonObject().apply {
                    addProperty("topic", topic)
                    addProperty("event", "phx_leave")
                    add("payload", JsonObject())
                    addProperty("ref", refSeq.getAndIncrement().toString())
                }
                socket.send(leave.toString())
                socket.close(1000, "voip_closed")
            }
        }
        ws = null
        _connected.value = false
        scope.cancel()
    }

    companion object {
        const val SIGNAL_EVENT = "voip_signal"
    }
}
