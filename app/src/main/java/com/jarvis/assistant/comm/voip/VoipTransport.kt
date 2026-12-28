package com.jarvis.assistant.comm.voip

/**
 * Clean WebRTC media/signaling abstraction layer for dedicated VoIP calling.
 * Keeps `CallSessionManager` decoupled from any specific WebRTC native dependency so
 * the APK remains lean until signaling server endpoints and TURN credentials are provisioned.
 */
interface VoipTransport {
    val transportName: String
    val isReady: Boolean

    suspend fun startIncoming(callId: String): Result<Unit>
    suspend fun startOutgoing(callId: String, remoteTarget: String): Result<Unit>
    suspend fun sendPcmAudio(pcm16k: ByteArray)
    suspend fun setHumanTakeover(enabled: Boolean)
    suspend fun end(callId: String, reason: String)
}

/**
 * Honest unconfigured transport used when no external WebRTC signaling/TURN backend
 * has been attached yet. Fails clearly with an explicit diagnostic message.
 */
object UnconfiguredWebRtcTransport : VoipTransport {
    override val transportName: String = "webrtc_unconfigured"
    override val isReady: Boolean = false

    private fun notConfigured() = Result.failure<Unit>(
        IllegalStateException("WebRTC signaling/TURN server is not configured yet. Use in-app Gemini Live Voice Call until provisioned.")
    )

    override suspend fun startIncoming(callId: String): Result<Unit> = notConfigured()
    override suspend fun startOutgoing(callId: String, remoteTarget: String): Result<Unit> = notConfigured()
    override suspend fun sendPcmAudio(pcm16k: ByteArray) = Unit
    override suspend fun setHumanTakeover(enabled: Boolean) = Unit
    override suspend fun end(callId: String, reason: String) = Unit
}
