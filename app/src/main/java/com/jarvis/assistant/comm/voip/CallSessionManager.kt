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
 * human takeover, audio routing, and cloud audit persistence via `jcie-api`.
 */
class CallSessionManager(
    context: Context,
    private val transport: VoipTransport = UnconfiguredWebRtcTransport,
    val liveController: GeminiLiveSessionController = GeminiLiveSessionController()
) {
    private val appContext = context.applicationContext
    private val audio = AudioSessionManager(
        context = appContext,
        onFocusLost = { audioSetMuted(true) },
        onFocusGained = { audioSetMuted(false) }
    )

    private fun audioSetMuted(muted: Boolean) {
        audio.setMuted(muted)
    }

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
                summaryText = "WebRTC peer-connection/TURN transport not configured.",
                failureReason = "webrtc_not_configured"
            )
            return Result.failure(IllegalStateException("WebRTC signaling/TURN backend is not configured."))
        }
        liveController.beginTokenFetch()
        liveController.onConnecting(usingEphemeralToken = true)
        if (!audio.acquire(speakerOn = speakerOn)) {
            liveController.fail("audio_focus_denied", "Unable to acquire voice communication audio focus.")
            return Result.failure(IllegalStateException("Audio focus denied; another call may be active."))
        }

        val startResult = try {
            when (direction) {
                Direction.INCOMING -> transport.startIncoming(callId)
                Direction.OUTGOING -> transport.startOutgoing(callId, remotePartyLabel)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
        if (startResult.isFailure) {
            audio.release()
            val errMsg = startResult.exceptionOrNull()?.message ?: "VoIP start failed"
            liveController.fail("voip_start_failed", errMsg)
            return Result.failure(startResult.exceptionOrNull() ?: IllegalStateException(errMsg))
        }

        liveController.onSessionActive("voip_webrtc")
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
        _activeCall.value = null
        try {
            transport.end(current.callId, reason)
        } finally {
            audio.release()
        }
        val ended = liveController.endSession(summaryOverride)
        val durationSec = ((System.currentTimeMillis() - current.startedAtMs) / 1000L)
            .toInt()
            .coerceAtLeast(0)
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
