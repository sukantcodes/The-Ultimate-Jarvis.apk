package com.jarvis.assistant.comm.voip

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.network.NetworkGuard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * Authenticated WebSocket signaling client for VoIP WebRTC SDP offer/answer & ICE candidate exchange.
 * NOTE: A native WebRTC peer-connection binary (e.g., `io.github.webrtc-sdk:android`) and deployed
 * signaling + STUN/TURN infrastructure are still required before real two-device audio calls can run.
 */
class WebRtcSignalingClient(
    private val signalingWssUrl: String,
    private val onSignal: (type: String, payload: JsonObject) -> Unit,
    private val onError: (String) -> Unit
) {
    private val http = OkHttpClient.Builder()
        .addInterceptor(NetworkGuard.shared)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile
    private var ws: WebSocket? = null

    suspend fun connect(): Result<Unit> {
        if (!signalingWssUrl.startsWith("wss://")) {
            return Result.failure(IllegalArgumentException("VoIP signaling URL must use wss://"))
        }
        val token = when (val t = AuthManager.validAccessToken()) {
            is AuthResult.Success -> t.value
            is AuthResult.Failure -> return Result.failure(IllegalStateException("Sign in required for VoIP signaling."))
        }
        val req = Request.Builder()
            .url(signalingWssUrl)
            .header("Authorization", "Bearer $token")
            .build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _connected.value = true
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull() ?: return
                val type = obj.get("type")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString ?: return
                onSignal(type, obj)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _connected.value = false
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _connected.value = false
                onError(t.message ?: "Signaling connection failed")
            }
        })
        return Result.success(Unit)
    }

    fun sendOffer(callId: String, sdp: String): Boolean = sendSignal("offer", callId) {
        addProperty("sdp", sdp)
    }

    fun sendAnswer(callId: String, sdp: String): Boolean = sendSignal("answer", callId) {
        addProperty("sdp", sdp)
    }

    fun sendIceCandidate(callId: String, candidate: String, sdpMid: String, sdpMLineIndex: Int): Boolean =
        sendSignal("ice_candidate", callId) {
            addProperty("candidate", candidate)
            addProperty("sdpMid", sdpMid)
            addProperty("sdpMLineIndex", sdpMLineIndex)
        }

    fun sendHangup(callId: String, reason: String): Boolean = sendSignal("hangup", callId) {
        addProperty("reason", reason)
    }

    private fun sendSignal(type: String, callId: String, populate: JsonObject.() -> Unit): Boolean {
        val socket = ws ?: return false
        val msg = JsonObject().apply {
            addProperty("type", type)
            addProperty("call_id", callId)
            populate()
        }
        return socket.send(msg.toString())
    }

    fun close() {
        _connected.value = false
        ws?.close(1000, "client_closed")
        ws = null
    }
}
