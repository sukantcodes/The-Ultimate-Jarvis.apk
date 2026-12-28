package com.jarvis.assistant.comm.voip

import android.content.Context
import com.jarvis.assistant.comm.client.JcieApiClient
import com.jarvis.assistant.comm.voice.GeminiLiveSessionController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Dedicated VoIP call session coordinator integrated with Gemini Live, caller disclosure/consent,
 * human takeover, failure recovery, and cloud audit persistence via `jcie-api`.
 * Complements existing `JarvisCallManager` (self-managed `core-telecom` incoming rings).
 */
class CallSessionManager(
    context: Context,
    private val transport: VoipTransport = UnconfiguredWebRtcTransport,
    val liveController: GeminiLiveSessionController = GeminiLiveSessionController()
) {
    private val appContext = context.applicationContext
    private val audio = AudioSessionManager(appContext)

    enum class Direction(val wireValue: String) { INCOMING("inbound"), OUTGOING("outbound") }

    data class ActiveCall(
        val callId: String,
        val direction: Direction,
        val remotePartyLabel: String,
        val consentDisclosed: Boolean,
        val humanTakeover: Boolean,
        val status: String,
        val startedAtMs: Long,
        val lastError: String? = null
    )

    private val _activeCall = MutableStateFlow<ActiveCall?>(null)
    val activeCall: StateFlow<ActiveCall?> = _activeCall.asStateFlow()

    val aiDisclosureAnnouncement: String =
        "Hello, you are speaking with JARVIS, an AI assistant. You may ask for a human at any time."

    suspend fun startVoipCall(
        direction: Direction,
        remotePartyLabel: String,
        consentConfirmed: Boolean,
        speakerOn: Boolean = false
    ): Result<ActiveCall> {
        if (!consentConfirmed) {
            return Result.failure(IllegalArgumentException("Caller AI disclosure and consent must be confirmed."))
        }
        val callId = UUID.randomUUID().toString()
        if (!transport.isReady) {
            JcieApiClient.recordCall(
                context = appContext,
                callKind = "voip_webrtc",
                direction = direction.wireValue,
                remotePartyLabel = remotePartyLabel,
                consentDisclosed = consentConfirmed,
                humanTakeover = false,
                durationSeconds = 0,
                status = "failed",
                summaryText = "WebRTC transport not configured.",
                failureReason = "webrtc_not_configured"
            )
            return Result.failure(IllegalStateException("WebRTC signaling/TURN backend is not configured."))
        }
        val startResult = when (direction) {
            Direction.INCOMING -> transport.startIncoming(callId)
            Direction.OUTGOING -> transport.startOutgoing(callId, remotePartyLabel)
        }
        if (startResult.isFailure) {
            return Result.failure(startResult.exceptionOrNull() ?: IllegalStateException("VoIP start failed"))
        }

        audio.acquire(speakerOn = speakerOn)
        val call = ActiveCall(
            callId = callId,
            direction = direction,
            remotePartyLabel = remotePartyLabel.take(80),
            consentDisclosed = true,
            humanTakeover = false,
            status = "active",
            startedAtMs = System.currentTimeMillis()
        )
        _activeCall.value = call
        return Result.success(call)
    }

    suspend fun switchToHumanTakeover(reason: String = "user_takeover") {
        val current = _activeCall.value ?: return
        liveController.requestHumanTakeover(reason)
        transport.setHumanTakeover(true)
        _activeCall.value = current.copy(humanTakeover = true, status = "human_takeover")
    }

    suspend fun endCall(reason: String = "completed", summaryOverride: String? = null) {
        val current = _activeCall.value ?: return
        transport.end(current.callId, reason)
        audio.release()
        val ended = liveController.endSession(summaryOverride)
        val durationSec = ((System.currentTimeMillis() - current.startedAtMs) / 1000L)
            .toInt()
            .coerceAtLeast(0)
        _activeCall.value = null
        JcieApiClient.recordCall(
            context = appContext,
            callKind = "voip_gemini_live",
            direction = current.direction.wireValue,
            remotePartyLabel = current.remotePartyLabel,
            consentDisclosed = current.consentDisclosed,
            humanTakeover = current.humanTakeover,
            durationSeconds = durationSec,
            status = "ended",
            summaryText = ended.summary
        )
    }
}
