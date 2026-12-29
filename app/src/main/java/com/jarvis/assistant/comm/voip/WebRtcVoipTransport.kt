package com.jarvis.assistant.comm.voip

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.auth.SupabaseConfig
import com.jarvis.assistant.data.preferences.AppPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * Production WebRTC peer-to-peer audio transport powered by `io.getstream:stream-webrtc-android:1.3.10`.
 *
 * - Signaling: Uses built-in Supabase Realtime Broadcast (`wss://<supabase>/realtime/v1/websocket`)
 *   automatically with zero extra server setup, OR a custom `wss://` signaling server if configured.
 * - ICE: Uses Google + Cloudflare public STUN servers by default, plus optional user-configured
 *   encrypted TURN relay (needed only on strict symmetric NAT / restrictive carrier networks).
 */
class WebRtcVoipTransport(
    context: Context,
    private val prefsProvider: () -> AppPreferences = { AppPreferences(context.applicationContext) }
) : VoipTransport {
    private val appContext = context.applicationContext

    override val transportName: String = "stream_webrtc_1_3_10"
    override val isReady: Boolean get() = isConfigured(appContext, prefsProvider())

    private val _status = MutableStateFlow("Idle")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _remoteEnded = MutableStateFlow<String?>(null)
    val remoteEnded: StateFlow<String?> = _remoteEnded.asStateFlow()

    private var factory: PeerConnectionFactory? = null
    private var adm: JavaAudioDeviceModule? = null
    private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null
    private var realtimeSignaling: SupabaseRealtimeSignaling? = null
    private var customSignaling: WebRtcSignalingClient? = null
    private var activeCallId: String = ""
    private var isCaller: Boolean = false
    private val signalLock = Any()
    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()
    private var remoteDescriptionSet: Boolean = false
    private var offerSent: Boolean = false
    private var pendingOfferSdp: String? = null

    override suspend fun startIncoming(callId: String): Result<Unit> =
        startSession(callId = callId, roomCode = callId, caller = false)

    override suspend fun startOutgoing(callId: String, remoteTarget: String): Result<Unit> =
        startSession(callId = callId, roomCode = remoteTarget, caller = true)

    suspend fun joinRoom(callId: String, roomCode: String): Result<Unit> =
        startSession(callId = callId, roomCode = roomCode, caller = false)

    private suspend fun startSession(callId: String, roomCode: String, caller: Boolean): Result<Unit> {
        if (!isReady) {
            return Result.failure(IllegalStateException("Configure Supabase or a custom wss:// signaling URL first."))
        }
        if (!VoipIceConfig.isValidRoomCode(roomCode)) {
            return Result.failure(IllegalArgumentException("Enter a room code with at least 6 letters/numbers."))
        }
        end(activeCallId, "restart")
        activeCallId = callId
        isCaller = caller
        synchronized(signalLock) {
            remoteDescriptionSet = false
            offerSent = false
            pendingOfferSdp = null
            pendingRemoteCandidates.clear()
        }
        _remoteEnded.value = null
        _status.value = "Initializing WebRTC audio…"

        return try {
            val prefs = prefsProvider()
            val iceServers = VoipIceConfig.buildIceServerSpecs(
                turnUrl = prefs.voipTurnUrl,
                turnUsername = prefs.voipTurnUsername,
                turnCredential = prefs.voipTurnCredential
            ).map { spec ->
                val builder = PeerConnection.IceServer.builder(spec.urls)
                if (spec.username.isNotBlank()) builder.setUsername(spec.username)
                if (spec.credential.isNotBlank()) builder.setPassword(spec.credential)
                builder.createIceServer()
            }

            ensureFactoryInitialized()
            val audioModule = JavaAudioDeviceModule.builder(appContext)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()
            adm = audioModule

            val pcf = PeerConnectionFactory.builder()
                .setAudioDeviceModule(audioModule)
                .createPeerConnectionFactory()
            factory = pcf

            val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            }
            val pc = pcf.createPeerConnection(rtcConfig, pcObserver)
                ?: error("Could not create WebRTC PeerConnection.")
            peerConnection = pc

            val audioConstraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            }
            val source = pcf.createAudioSource(audioConstraints)
            audioSource = source
            val track = pcf.createAudioTrack("jarvis_voip_audio_$callId", source)
            track.setEnabled(true)
            localAudioTrack = track
            pc.addTrack(track, listOf("jarvis_voip_stream"))

            _status.value = "Connecting signaling…"
            val customUrl = prefs.voipSignalingUrl
            if (customUrl.startsWith("wss://")) {
                val client = WebRtcSignalingClient(
                    signalingWssUrl = customUrl,
                    onSignal = { type, payload -> handleRemoteSignal(type, payload) },
                    onError = { err -> _status.value = "Signaling error: $err" }
                )
                customSignaling = client
                client.connect().getOrElse { throw it }
                if (caller) createAndSendOffer()
                else _status.value = "Waiting for caller offer…"
            } else {
                val topic = VoipIceConfig.roomChannelTopic(roomCode)
                val rt = SupabaseRealtimeSignaling(
                    topic = topic,
                    onSignal = { type, payload -> handleRemoteSignal(type, payload) },
                    onJoined = {
                        if (caller) {
                            _status.value = "Room ready · Sending offer…"
                            createAndSendOffer()
                        } else {
                            val deferredOffer = synchronized(signalLock) {
                                val s = pendingOfferSdp
                                pendingOfferSdp = null
                                s
                            }
                            if (deferredOffer != null) {
                                applyOfferAndAnswer(deferredOffer)
                            } else {
                                _status.value = "Room ready · Waiting for caller…"
                            }
                        }
                    },
                    onError = { err -> _status.value = "Signaling error: $err" }
                )
                realtimeSignaling = rt
                rt.connect().getOrElse { throw it }
            }
            Result.success(Unit)
        } catch (t: Throwable) {
            _status.value = "Failed: ${t.message ?: t.javaClass.simpleName}"
            end(callId, "init_failed")
            Result.failure(t)
        }
    }

    private fun createAndSendOffer() {
        val pc = peerConnection ?: return
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
        }
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription) {
                pc.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        synchronized(signalLock) { offerSent = true }
                        _status.value = "Calling peer · Waiting for answer…"
                        sendOffer(desc.description)
                    }
                    override fun onSetFailure(error: String) {
                        _status.value = "Local SDP failed: $error"
                    }
                }, desc)
            }
            override fun onCreateFailure(error: String) {
                _status.value = "Offer creation failed: $error"
            }
        }, constraints)
    }

    private fun handleRemoteSignal(type: String, payload: JsonObject) {
        when (type) {
            "offer" -> {
                val sdp = payload.str("sdp") ?: return
                if (!isCaller) {
                    if (peerConnection != null) {
                        applyOfferAndAnswer(sdp)
                    } else {
                        synchronized(signalLock) { pendingOfferSdp = sdp }
                    }
                }
            }
            "answer" -> {
                val sdp = payload.str("sdp") ?: return
                val pc = peerConnection ?: return
                val shouldApply = synchronized(signalLock) { isCaller && offerSent && !remoteDescriptionSet }
                if (shouldApply) {
                    pc.setRemoteDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            synchronized(signalLock) { remoteDescriptionSet = true }
                            flushPendingCandidates(pc)
                            _status.value = "Answer accepted · Connecting audio…"
                        }
                        override fun onSetFailure(error: String) {
                            _status.value = "Remote answer failed: $error"
                        }
                    }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
                }
            }
            "ice_candidate" -> {
                val candStr = payload.str("candidate") ?: return
                val mid = payload.str("sdpMid") ?: "0"
                val mLine = payload.get("sdpMLineIndex")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
                val ice = IceCandidate(mid, mLine, candStr)
                val pc = peerConnection
                val addNow = synchronized(signalLock) {
                    if (pc != null && remoteDescriptionSet) {
                        true
                    } else {
                        pendingRemoteCandidates.add(ice)
                        false
                    }
                }
                if (addNow) pc?.addIceCandidate(ice)
            }
            "takeover" -> {
                val enabled = payload.get("enabled")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
                _status.value = if (enabled) "Human takeover active" else "Connected (WebRTC Audio)"
            }
            "hangup" -> {
                val reason = payload.str("reason") ?: "remote_hangup"
                _status.value = "Call ended by peer"
                _remoteEnded.value = reason
            }
        }
    }

    private fun applyOfferAndAnswer(sdp: String) {
        val pc = peerConnection ?: return
        _status.value = "Offer received · Answering…"
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                remoteDescriptionSet = true
                flushPendingCandidates(pc)
                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
                }
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(answerDesc: SessionDescription) {
                        pc.setLocalDescription(object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                _status.value = "Answer sent · Connecting audio…"
                                sendAnswer(answerDesc.description)
                            }
                            override fun onSetFailure(error: String) {
                                _status.value = "Local answer failed: $error"
                            }
                        }, answerDesc)
                    }
                    override fun onCreateFailure(error: String) {
                        _status.value = "Answer creation failed: $error"
                    }
                }, constraints)
            }
            override fun onSetFailure(error: String) {
                _status.value = "Remote offer failed: $error"
            }
        }, SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    private fun flushPendingCandidates(pc: PeerConnection) {
        val snapshot = synchronized(signalLock) {
            val copy = pendingRemoteCandidates.toList()
            pendingRemoteCandidates.clear()
            copy
        }
        snapshot.forEach { pc.addIceCandidate(it) }
    }

    private fun sendOffer(sdp: String) {
        realtimeSignaling?.sendOffer(activeCallId, sdp)
        customSignaling?.sendOffer(activeCallId, sdp)
    }

    private fun sendAnswer(sdp: String) {
        realtimeSignaling?.sendAnswer(activeCallId, sdp)
        customSignaling?.sendAnswer(activeCallId, sdp)
    }

    private fun sendCandidate(c: IceCandidate) {
        realtimeSignaling?.sendIceCandidate(activeCallId, c.sdp, c.sdpMid ?: "0", c.sdpMLineIndex)
        customSignaling?.sendIceCandidate(activeCallId, c.sdp, c.sdpMid ?: "0", c.sdpMLineIndex)
    }

    fun setLocalMicEnabled(enabled: Boolean) {
        runCatching { localAudioTrack?.setEnabled(enabled) }
    }

    override suspend fun sendPcmAudio(pcm16k: ByteArray) {
        // Live peer audio flows directly through WebRTC JavaAudioDeviceModule microphone pipeline.
    }

    override suspend fun setHumanTakeover(enabled: Boolean) {
        realtimeSignaling?.sendTakeover(activeCallId, enabled)
        _status.value = if (enabled) "Human takeover active" else "Connected (WebRTC Audio)"
    }

    override suspend fun end(callId: String, reason: String) {
        if (activeCallId.isNotEmpty() && reason != "init_failed" && reason != "restart") {
            runCatching { realtimeSignaling?.sendHangup(activeCallId, reason) }
            runCatching { customSignaling?.sendHangup(activeCallId, reason) }
        }
        runCatching { realtimeSignaling?.close() }
        realtimeSignaling = null
        runCatching { customSignaling?.close() }
        customSignaling = null
        runCatching { localAudioTrack?.dispose() }
        localAudioTrack = null
        runCatching { audioSource?.dispose() }
        audioSource = null
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        runCatching { factory?.dispose() }
        factory = null
        runCatching { adm?.release() }
        adm = null
        pendingRemoteCandidates.clear()
        remoteDescriptionSet = false
        offerSent = false
        pendingOfferSdp = null
        if (reason != "restart" && reason != "init_failed") {
            _status.value = "Ended"
        }
        activeCallId = ""
    }

    private val pcObserver = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            _status.value = when (state) {
                PeerConnection.IceConnectionState.CHECKING -> "Negotiating network path…"
                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED -> "Connected (WebRTC Audio)"
                PeerConnection.IceConnectionState.DISCONNECTED -> "Reconnecting audio…"
                PeerConnection.IceConnectionState.FAILED ->
                    "Connection failed (strict NAT may need a TURN relay in API Settings)"
                PeerConnection.IceConnectionState.CLOSED -> "Ended"
                else -> _status.value
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit

        override fun onIceCandidate(candidate: IceCandidate) {
            sendCandidate(candidate)
        }

        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(dc: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<out MediaStream>) {
            _status.value = "Remote audio track linked"
        }
    }

    private abstract class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String) = Unit
        override fun onSetFailure(error: String) = Unit
    }

    private fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString

    private fun ensureFactoryInitialized() {
        synchronized(INIT_LOCK) {
            if (!initialized) {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(appContext)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions()
                )
                initialized = true
            }
        }
    }

    companion object {
        private val INIT_LOCK = Any()
        @Volatile private var initialized = false

        fun isConfigured(context: Context, prefs: AppPreferences = AppPreferences(context.applicationContext)): Boolean {
            val hasSignaling = SupabaseConfig.isConfigured || prefs.voipSignalingUrl.startsWith("wss://")
            return hasSignaling && hasWebRtcClass()
        }

        fun hasWebRtcClass(): Boolean = try {
            Class.forName("org.webrtc.PeerConnectionFactory")
            true
        } catch (_: Throwable) {
            false
        }
    }
}
