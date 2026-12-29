package com.jarvis.assistant.background

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.automation.context.AutomationContextSnapshot
import com.jarvis.assistant.audio.VoskModelManager
import org.json.JSONObject
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener as VoskRecognitionListener
import org.vosk.android.SpeechService
import com.jarvis.assistant.audio.AudioPlayer
import com.jarvis.assistant.audio.AudioRecorder
import com.jarvis.assistant.audio.VoiceIntentGate
import com.jarvis.assistant.audio.OnDeviceVoiceActivityDetector
import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.network.GeminiLiveWebSocket
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.PromptGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList
import java.util.Locale

data class JarvisLiveError(
    val title: String,
    val message: String,
    val errorCode: String,
    val actionText: String = "FIX IN SETTINGS"
)

/**
 * Owns the *entire* Jarvis conversation lifecycle: the microphone, the audio
 * player, the Gemini Live WebSocket, the 120-second inactivity timer, and the
 * wake-word standby listener.
 *
 * This intentionally does NOT live inside the Activity/ViewModel. When the
 * user removes the app from Recents (or the screen turns off), Android
 * destroys the Activity and its ViewModel - if the live session lived there,
 * the conversation would die with it. Because everything here is owned by a
 * foreground service instead, the mic stays on and Jarvis keeps talking
 * normally even with the app closed. The Activity/ViewModel only *observes*
 * this service's state through the companion StateFlows below; they never
 * own the audio pipeline.
 */
class JarvisConversationService : Service() {

    sealed class LiveCallUiCommand {
        data class StartVideo(val useFront: Boolean? = null) : LiveCallUiCommand()
        object StopVideo : LiveCallUiCommand()
        object FlipCamera : LiveCallUiCommand()
        data class SetCameraFacing(val useFront: Boolean) : LiveCallUiCommand()
        data class SetCaptions(val enabled: Boolean) : LiveCallUiCommand()
        object SwapPip : LiveCallUiCommand()
        object RequestScreenShare : LiveCallUiCommand()
        object SaveTranscript : LiveCallUiCommand()
        object CloseCallUi : LiveCallUiCommand()
    }

    companion object {
        const val ACTION_START_CONVERSATION = "com.jarvis.assistant.START_CONVERSATION"
        const val ACTION_STOP_ALL = "com.jarvis.assistant.STOP_ALL"
        /** Starts the session for typed ChatBox messages only: the microphone is NOT opened until the user asks for voice. */
        const val ACTION_START_TEXT_CHAT = "com.jarvis.assistant.START_TEXT_CHAT"
        const val ACTION_ENTER_STANDBY = "com.jarvis.assistant.ENTER_STANDBY"
        const val EXTRA_VOICE_PROMPT = "com.jarvis.assistant.EXTRA_VOICE_PROMPT"

        private const val CHANNEL_ID = "jarvis_conversation"
        private const val NOTIFICATION_ID = 41
        private const val INACTIVITY_TIMEOUT_MS = 30 * 60 * 1000L // 30 minutes before standby
        private const val STANDBY_COOLDOWN_MS = 2500L
        /** The CPU wake lock is short and renewed every heartbeat, so it can never silently run out. */
        private const val WAKE_LOCK_MS = 30 * 60 * 1000L
        private const val HEARTBEAT_MS = 60_000L
        /** The idle wake listener is rebuilt this often so a silently stalled microphone stream can never last. */
        private const val WAKE_RECYCLE_MS = 20 * 60 * 1000L

        @Volatile private var activeInstance: JarvisConversationService? = null
        // Chatbox messages survive asynchronous service startup and API handshakes.
        private val pendingTextChatMessages = java.util.concurrent.ConcurrentLinkedQueue<String>()

        /** Speaks a short announcement (such as a new-message alert). Returns false when the service is not running. */
        fun announceMessage(text: String, full: Boolean = false): Boolean {
            val instance = activeInstance ?: return false
            instance.speakAnnouncement(text, full)
            return true
        }

        fun flushActiveAudio() {
            activeInstance?.flushLiveAudio()
        }

        private val _isSessionOn = MutableStateFlow(false)
        val isSessionOn: StateFlow<Boolean> = _isSessionOn.asStateFlow()

        private val _isStandby = MutableStateFlow(false)
        val isStandby: StateFlow<Boolean> = _isStandby.asStateFlow()

        private val _liveError = MutableStateFlow<JarvisLiveError?>(null)
        val liveError: StateFlow<JarvisLiveError?> = _liveError.asStateFlow()

        fun clearLiveError() {
            _liveError.value = null
        }

        fun setLiveError(error: JarvisLiveError) {
            _liveError.value = error
        }

        private val _conversationState = MutableStateFlow(ConversationState.IDLE)
        val conversationState: StateFlow<ConversationState> = _conversationState.asStateFlow()

        private val _connectionStatus = MutableStateFlow("READY")
        val connectionStatus: StateFlow<String> = _connectionStatus.asStateFlow()

        private val _audioLevel = MutableStateFlow(0f)
        val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

        private val _audioFrequency = MutableStateFlow(com.jarvis.assistant.audio.AudioFrequencyData())
        val audioFrequency: StateFlow<com.jarvis.assistant.audio.AudioFrequencyData> = _audioFrequency.asStateFlow()

        private val _liveUserTranscript = MutableStateFlow("")
        val liveUserTranscript: StateFlow<String> = _liveUserTranscript.asStateFlow()

        private val _liveAssistantResponse = MutableStateFlow("")
        val liveAssistantResponse: StateFlow<String> = _liveAssistantResponse.asStateFlow()

        private val _isMicMuted = MutableStateFlow(false)
        val isMicMuted: StateFlow<Boolean> = _isMicMuted.asStateFlow()

        private val _callStartedAtMs = MutableStateFlow<Long?>(null)
        val callStartedAtMs: StateFlow<Long?> = _callStartedAtMs.asStateFlow()

        private val _audioRoute = MutableStateFlow(com.jarvis.assistant.audio.HeadsetAudioRouter.AudioRoute.AUTO)
        val audioRoute: StateFlow<com.jarvis.assistant.audio.HeadsetAudioRouter.AudioRoute> = _audioRoute.asStateFlow()

        fun isHeadsetConnected(): Boolean = activeInstance?.headsetAudioRouter?.isHeadsetConnected() == true

        fun setAudioRoute(route: com.jarvis.assistant.audio.HeadsetAudioRouter.AudioRoute) {
            _audioRoute.value = route
            activeInstance?.headsetAudioRouter?.setPreferredRoute(route)
        }

        private val _liveCallUiCommands = MutableSharedFlow<LiveCallUiCommand>(extraBufferCapacity = 16)
        val liveCallUiCommands: SharedFlow<LiveCallUiCommand> = _liveCallUiCommands.asSharedFlow()

        fun emitCallUiCommand(command: LiveCallUiCommand): Boolean = _liveCallUiCommands.tryEmit(command)

        private val _activeVoiceName = MutableStateFlow(com.jarvis.assistant.voice.VoiceCatalog.DEFAULT_MALE)
        val activeVoiceName: StateFlow<String> = _activeVoiceName.asStateFlow()

        private val _isSwitchingPersona = MutableStateFlow(false)
        val isSwitchingPersona: StateFlow<Boolean> = _isSwitchingPersona.asStateFlow()

        private val _isSwitchingVoice = MutableStateFlow(false)
        val isSwitchingVoice: StateFlow<Boolean> = _isSwitchingVoice.asStateFlow()

        /** Refreshes [activeVoiceName] from the active identity's single-source-of-truth voice resolution. */
        fun syncActiveVoiceName(context: Context): String {
            val resolved = com.jarvis.assistant.identity.AIVoiceManager.resolveGeminiVoiceName(
                context.applicationContext,
                com.jarvis.assistant.identity.AIIdentityManager.currentId(context.applicationContext)
            )
            _activeVoiceName.value = resolved
            return resolved
        }

        /**
         * Validates [voiceName] against [VoiceCatalog], persists it for the active identity,
         * updates [activeVoiceName] immediately, and smoothly reconnects Gemini Live (keeping
         * `isSessionOn`, camera/screen share, and call timer alive). For Groq turn-based sessions,
         * the new voice takes effect automatically on the next reply with zero reconnect.
         */
        fun switchVoiceLive(context: Context, voiceName: String): Boolean {
            val appCtx = context.applicationContext
            val canonical = com.jarvis.assistant.identity.AIVoiceManager.findCatalogVoiceName(voiceName) ?: return false
            val identity = com.jarvis.assistant.identity.AIIdentityManager.currentId(appCtx)
            val curSettings = com.jarvis.assistant.identity.AIIdentityManager.voiceSettings(appCtx, identity)
            com.jarvis.assistant.identity.AIIdentityManager.updateVoiceSettings(
                appCtx,
                identity,
                curSettings.copy(selectedGeminiVoice = canonical)
            )
            _activeVoiceName.value = canonical
            val service = activeInstance
            if (service != null && _isSessionOn.value) {
                val ws = service.liveWebSocket
                val isGroqTurnBased = ws is com.jarvis.assistant.network.GroqLiveSession ||
                    (ws == null && com.jarvis.assistant.security.AiEngineStore(appCtx).useGroq)
                if (!isGroqTurnBased) {
                    service.reconnectLiveWebSocketForVoice(canonical, identity)
                }
            }
            return true
        }

        /** Ends the active live voice call cleanly from the Chatbox Live Call screen or tool control (no orphan notification, camera, or screen share). */
        fun endLiveCall(context: android.content.Context) {
            _isMicMuted.value = false
            _callStartedAtMs.value = null
            _audioRoute.value = com.jarvis.assistant.audio.HeadsetAudioRouter.AudioRoute.AUTO
            _isCameraVideoActive.value = false
            _isSwitchingPersona.value = false
            _isSwitchingVoice.value = false
            stopScreenCapture()
            val service = activeInstance
            if (service != null) {
                val finishOnMain = Runnable {
                    service.personaSwitchJob?.cancel()
                    service.personaSwitchJob = null
                    service.personaSwitchInFlight = false
                    service.headsetAudioRouter?.setPreferredRoute(com.jarvis.assistant.audio.HeadsetAudioRouter.AudioRoute.AUTO)
                    if (WakeKeepAlive.isEnabled(service)) {
                        service.enterStandby(announce = false)
                    } else {
                        service.fullStop()
                    }
                }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    finishOnMain.run()
                } else {
                    Handler(Looper.getMainLooper()).post(finishOnMain)
                }
            } else {
                val i = Intent(context.applicationContext, JarvisConversationService::class.java).setAction(ACTION_STOP_ALL)
                runCatching { context.applicationContext.startService(i) }
            }
        }

        private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
        val events: SharedFlow<String> = _events.asSharedFlow()

        /** True once a wake word has just brought the conversation back, for a one-off UI toast. */
        private val _wakeEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        val wakeEvents: SharedFlow<Unit> = _wakeEvents.asSharedFlow()

        /** True while the session was started from typed chat and the user has not asked for voice. The mic is closed. */
        @Volatile var textOnlySession: Boolean = false
            private set

        fun startTextChatSession(context: android.content.Context) {
            textOnlySession = true
            val i = Intent(context, JarvisConversationService::class.java).setAction(ACTION_START_TEXT_CHAT)
            com.jarvis.assistant.background.ForegroundStartGuard.start(context, i)
        }

        /** The user pressed the voice button or said the activation phrase: open the microphone now. */
        fun enableVoiceCapture() {
            textOnlySession = false
            activeInstance?.startCaptureNow()
        }

        fun setMicMuted(muted: Boolean) {
            _isMicMuted.value = muted
            runCatching { com.jarvis.assistant.JarvisApp.instance.preferences.isMicMuted = muted }
            activeInstance?.audioRecorder?.setMuted(muted)
            activeInstance?.wakePipeline?.setMuted(muted)
        }

        fun refreshAmbientContextMode() { activeInstance?.refreshAmbientContextModeInternal() }
        fun refreshWakePipeline() { activeInstance?.refreshWakePipelineInternal() }
        fun currentWakeEngineStatus(): String =
            activeInstance?.wakeEngineStatusText
                ?: "Instant partial-result Vosk single-mic ready (sherpa-onnx AAR not bundled in this build)"
        fun clearAmbientContext() { activeInstance?.ambientContextStore?.clear() }

        /** Exact speaker playhead ms for current utterance lip-sync cursor locking. */
        fun currentUtterancePlayheadMs(): Long =
            activeInstance?.audioPlayer?.currentUtterancePlayheadMs() ?: -1L

        /** Exact DAC-aligned 20ms formant mouth frame leaving the speaker right now (±10ms accuracy). */
        fun currentMouthFrame(): com.jarvis.assistant.ui.call.lipsync.AcousticMouthFrame =
            activeInstance?.audioPlayer?.currentMouthFrame()
                ?: com.jarvis.assistant.ui.call.lipsync.AcousticMouthFrame.SILENCE

        /** Exact speaker-time-aligned 20ms acoustic frame from the live AudioTrack for crisp lip-sync. */
        fun currentPlaybackFrame(): com.jarvis.assistant.audio.AudioFrequencyData =
            activeInstance?.audioPlayer?.currentPlaybackFrame() ?: _audioFrequency.value

        /** Tracks foreground CameraX Video Call state (strictly released when call UI pauses/ends). */
        private val _isCameraVideoActive = MutableStateFlow(false)
        val isCameraVideoActive: StateFlow<Boolean> = _isCameraVideoActive.asStateFlow()

        fun setCameraVideoActive(active: Boolean) {
            _isCameraVideoActive.value = active
        }

        /** True only when the active live session natively accepts real-time video JPEG frames (Gemini Live). */
        fun supportsRealtimeVision(): Boolean {
            val ws = activeInstance?.liveWebSocket ?: return false
            return ws !is com.jarvis.assistant.network.GroqLiveSession
        }

        /** Streams a live upright CameraX JPEG frame (`<= 768px`, 1 FPS) into Gemini Live `realtimeInput.video`. */
        fun sendCameraFrame(jpegBytes: ByteArray): Boolean {
            val instance = activeInstance ?: return false
            val ws = instance.liveWebSocket ?: return false
            if (!_isSessionOn.value || !_isCameraVideoActive.value || !ws.isSessionReady() ||
                ws is com.jarvis.assistant.network.GroqLiveSession || jpegBytes.isEmpty()
            ) return false
            ws.sendMediaChunk(jpegBytes)
            return true
        }

        fun interruptPlayback() {
            activeInstance?.let { service ->
                if (_conversationState.value == ConversationState.SPEAKING) {
                    Log.i("JarvisService", "Manual interruption: stopping audio playback")
                    service.audioPlayer?.flush()
                    _conversationState.value = ConversationState.LISTENING
                }
            }
        }

        /** Immediately halts current assistant audio and active automation from a Chatbox Stop action. */
        fun stopCurrentResponseImmediately() {
            activeInstance?.let { service ->
                Log.i("JarvisService", "Chatbox stop requested; flushing speech and cancelling active work")
                service.audioPlayer?.flush()
                service.cancelAllActiveTools()
                service.pendingToolCalls.clear()
                service.textChatTurnActive = false
                service.currentTextChatPrompt = ""
                synchronized(service.currentTurnAssistantText) { service.currentTurnAssistantText.clear() }
                _liveAssistantResponse.value = ""
                _conversationState.value = ConversationState.LISTENING
            }
        }

        /** Called from the persona screens: moves a live call to [target], or just records the choice when no call is running. */
        fun requestPersonaSwitch(context: android.content.Context, target: com.jarvis.assistant.persona.PersonaMode.Persona) {
            val service = activeInstance
            if (service != null && _isSessionOn.value) {
                service.switchPersona(target, waitForSpeech = false)
            } else {
                com.jarvis.assistant.persona.PersonaMode.setPersona(context, target)
                com.jarvis.assistant.persona.PersonaSync.applyThemeFor(context)
            }
        }

        /** Legacy Kyraa-screen switch, routed through the one persona store. */
        fun requestPersonaSwitch(context: android.content.Context, toKyraa: Boolean) {
            requestPersonaSwitch(
                context,
                if (toKyraa) com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA
                else com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS
            )
        }

        fun restartSession() {
            activeInstance?.let { service ->
                if (_isSessionOn.value) {
                    service.stopActiveConversation()
                    service.beginActiveConversation()
                }
            }
        }

        val isScreenSharing: StateFlow<Boolean> = com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing

        fun elevateToMediaProjection(): Boolean {
            return activeInstance?.elevateToMediaProjection() == true
        }

        fun demoteFromMediaProjection() {
            activeInstance?.demoteFromMediaProjection()
        }

        fun startScreenCapture(projection: android.media.projection.MediaProjection, metrics: android.util.DisplayMetrics): Boolean {
            _isCameraVideoActive.value = false
            val instance = activeInstance ?: run {
                projection.stop()
                return false
            }
            if (liveWebSocketReady(instance).not()) {
                projection.stop()
                return false
            }
            val captureManager = com.jarvis.assistant.vision.ScreenCaptureManager.getInstance()
            captureManager.onStoppedListener = {
                activeInstance?.demoteFromMediaProjection()
            }
            return captureManager.startCapture(projection, metrics) { jpegBytes ->
                val frameInstance = activeInstance ?: return@startCapture
                if (frameInstance.canSendVideoFrame()) {
                    frameInstance.liveWebSocket?.sendMediaChunk(jpegBytes)
                }
            }
        }

        private fun liveWebSocketReady(instance: JarvisConversationService): Boolean =
            _isSessionOn.value && instance.liveWebSocket?.isSessionReady() == true

        fun sendImmediateVideoFrame(jpegBytes: ByteArray) {
            val instance = activeInstance ?: return
            val ws = instance.liveWebSocket ?: return
            // Screen imagery is opt-in. Gemini Live accepts concurrent real-time modalities,
            // including while a response or tool action is in progress.
            if (!com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing.value ||
                !ws.isSessionReady() || jpegBytes.isEmpty()) return
            ws.sendMediaChunk(jpegBytes)
        }

        fun stopScreenCapture() {
            com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().stopCapture()
            activeInstance?.demoteFromMediaProjection()
        }

        /** True while a foreground instance of this service exists in any mode. */
        fun isServiceRunning(): Boolean = activeInstance != null

        fun sendTextMessage(text: String) {
            val clean = text.trim()
            if (clean.isBlank()) return
            // Persist the pending row immediately, but never discard the prompt just
            // because Android has not created the foreground service or completed
            // the provider handshake yet.
            JarvisApp.instance.chatRepository.addTurn(clean, "")
            pendingTextChatMessages.add(clean)
            val instance = activeInstance
            if (instance != null) {
                if (!_isSessionOn.value) instance.beginActiveConversation()
                instance.dispatchNextPendingTextChatMessage()
            }
        }

        fun cancelActiveTaskFromOverlay() {
            val service = activeInstance
            if (service != null) service.cancelAllActiveTools()
            else com.jarvis.assistant.automation.agent.AgentTaskEngine.requestCancellation()
        }

        /** True while the chat typing box is dictating and needs the microphone to itself. */
        @Volatile private var chatDictationActive = false

        private fun micTakenElsewhere(): Boolean =
            chatDictationActive || com.jarvis.assistant.study.StudyBoardController.isAudioSuppressionActive()

        /**
         * Releases (true) or restores (false) every microphone stream this service holds. Call on the main thread.
         * Returns true when a running service had to let go, so the caller can give Android a moment first.
         */
        fun setChatDictationActive(active: Boolean): Boolean {
            if (chatDictationActive == active) return false
            chatDictationActive = active
            if (active) {
                com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.acquire(com.jarvis.assistant.audio.wake.MicOwner.CHAT_DICTATION)
            } else {
                com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.release(com.jarvis.assistant.audio.wake.MicOwner.CHAT_DICTATION)
            }
            val instance = activeInstance ?: return false
            instance.handleChatDictationChanged(active)
            return true
        }

        /** Hard boundary for Section I chatbox call: suspends standby wake & home mic completely while call runs. */
        fun setChatboxCallActive(active: Boolean) {
            if (active) {
                com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.acquire(com.jarvis.assistant.audio.wake.MicOwner.CHATBOX_CALL)
                activeInstance?.suspendForExternalMicOwner()
            } else {
                com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.release(com.jarvis.assistant.audio.wake.MicOwner.CHATBOX_CALL)
                activeInstance?.resumeAfterExternalMicOwner()
            }
        }

        fun startWakeWordMonitoring(context: Context) {
            if (micTakenElsewhere() || com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.isMicTakenOutsideWake()) return
            val wakeSettings = com.jarvis.assistant.audio.wake.WakeSettings(context)
            if (!wakeSettings.alwaysListeningEnabled) return
            val instance = activeInstance
            if (instance != null) {
                if (!_isSessionOn.value && !_isStandby.value) {
                    instance.enterStandby(announce = false)
                }
            } else {
                WakeKeepAlive.startStandby(context, "monitoring")
            }
        }

        fun stopWakeWordMonitoring(context: Context) {
            val instance = activeInstance
            if (instance != null && _isStandby.value) {
                instance.releaseWakeEngine()
            }
        }

        /**
         * Called by [StudyVoice] / [StudyVoiceInput] when Study Board begins or stops speaking aloud or using the mic.
         * Suspends Vosk standby wake listening and active mic upload so Jarvis cannot accidentally wake on speaker audio,
         * and restores wake monitoring seamlessly once narration completes or pauses.
         */
        fun onStudyBoardNarrationChanged(context: Context, active: Boolean) {
            val instance = activeInstance ?: return
            instance.handleStudyBoardAudioChanged(active)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var taskProgressOverlay: com.jarvis.assistant.ui.agent.TaskProgressOverlay? = null
    private var taskProgressOverlayJob: Job? = null
    private var overlayPermissionWarningTaskId: String? = null
    private val preferences by lazy { (applicationContext as JarvisApp).preferences }

    // --- Active-conversation components ---
    private var audioRecorder: AudioRecorder? = null
    private var audioPlayer: AudioPlayer? = null
    private var liveWebSocket: GeminiLiveWebSocket? = null
    private var inactivityJob: Job? = null
    private val currentTurnAssistantText = StringBuilder()
    private val currentTurnUserText = StringBuilder()
    private var lastUserSpeechDetectedTime = 0L
    private var lastPlaybackEndTime = 0L
    private var hasSpeechInCurrentUtterance = false
    private var hasSignalledUtteranceEnd = false
    private var consecutiveVoicedFrames = 0
    private var totalVoicedFramesInCurrentUtterance = 0
    private var ambientNoiseFloor = 0.03f
    private var thinkingTimeoutJob: Job? = null
    private var isPendingBackgroundTransition = false
    @Volatile
    private var suppressAudioUntilTurnComplete = false
    /** Chatbox messages are rendered as text and must never be played through the speaker. */
    @Volatile private var textChatTurnActive = false
    @Volatile private var currentTextChatPrompt: String = ""
    @Volatile private var pendingAuthorizedVoicePrompt: String? = null
    @Volatile private var pendingAuthorizedVoiceUserText: String? = null
    @Volatile private var suppressMicUploadUntilVoiceCommandComplete = false
    @Volatile private var returnToStandbyAfterAuthorizedTurn = false
    @Volatile
    private var isExecutingTool = false
    private val currentUtteranceAudioStream = java.io.ByteArrayOutputStream()
    @Volatile
    private var isCurrentTurnOwnerVoiceVerified = false
    /** True only when THIS turn's audio genuinely matched the enrolled owner voice (a lease alone does not count). */
    @Volatile private var strictOwnerMatchedThisTurn = false
    /** Sensitive-tap gate: when a purchase/install tap was last refused, and which speech turn was already confirmed. */
    @Volatile private var sensitiveConfirmedForSpeechTime = 0L
    @Volatile
    private var lastOwnerVerifiedTimestamp = 0L
    private val preSpeechRingBuffer = java.util.ArrayDeque<ByteArray>(12)
    private val preConnectAudioQueue = java.util.concurrent.ConcurrentLinkedQueue<ByteArray>()
    @Volatile
    private var lastCompletedTaskSummary: String? = null
    @Volatile private var lastVerifiedCompletionAt = 0L
    @Volatile
    private var lastOpenedWebUrl: String? = null
    @Volatile
    private var lastOpenedWebTime: Long = 0L

    // Autonomous Multi-Step Chaining Engine
    @Volatile
    private var isAutonomousTaskRunning = false
    @Volatile
    private var autonomousTaskGoal = ""
    @Volatile
    private var bulkEndOfListVerified = false
    @Volatile
    private var bulkNoProgressScrollCount = 0
    private var lastBulkScreenSignature: com.jarvis.assistant.automation.agent.ScreenSignature? = null
    @Volatile
    private var autonomousStepCount = 0
    @Volatile
    private var autonomousContinuationAttempts = 0
    @Volatile
    private var autonomousWaitingForUser = false
    @Volatile
    private var autoResumeAwaitingResponse = false
    @Volatile
    private var isAutonomousContinuationTurn = false
    private val autonomousAudioLock = Any()
    private val autonomousAudioBuffer = mutableListOf<ByteArray>()
    private var autonomousAudioBufferBytes = 0
    private val autonomousSpokenFingerprints = mutableListOf<String>()
    private var autonomousSpokenUpdateCount = 0
    @Volatile
    private var lastResponseTimedOut = false
    @Volatile
    private var isGoogleFlowCreationTask = false
    @Volatile
    private var flowPromptVerified = false
    @Volatile
    private var flowGenerationVerified = false
    @Volatile
    private var lastVerifiedFlowPrompt = ""
    private var autonomousLoopJob: Job? = null
    // Mic voice-activity tuning. Raised so room noise no longer flips LISTENING/THINKING when nobody speaks.
    private val onDeviceVad = OnDeviceVoiceActivityDetector()
    private val VAD_MIN_THRESHOLD = 0.05f
    private val VAD_NOISE_MULTIPLIER = 2.0f
    private val VAD_START_FRAMES = 5
    private val VAD_MIN_UTTERANCE_FRAMES = 10
    // Loop guard: once tripped, ALL automation tools are refused until the user speaks again.
    @Volatile
    private var autonomousHardStop = false
    @Volatile
    private var consecutiveToolFailures = 0
    private val MAX_CONSECUTIVE_FAILURES = 4
    private var lastToolSignature = ""
    private var sameToolRepeatCount = 0
    private val toolExecutionMutex = Mutex()
    private val activeToolJobs = CopyOnWriteArrayList<Job>()
    private var activeToolJob: Job? = null

    private fun isInstagramBulkTask(): Boolean {
        val goal = autonomousTaskGoal.lowercase(Locale.ROOT)
        return com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(goal).isBulkAction &&
            goal.contains("instagram") &&
            (goal.contains("like") || goal.contains("liked") || goal.contains("reel"))
    }

    private fun automationToolTimeoutMs(): Long {
        val goal = autonomousTaskGoal.ifBlank { currentTurnUserText.toString() }.lowercase(Locale.ROOT)
        val bulk = com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(goal).isBulkAction
        return when {
            bulk && goal.contains("instagram") -> 480_000L
            goal.contains("spotify") && listOf("play", "bajao", "chalao").any(goal::contains) -> 120_000L
            else -> 25_000L
        }
    }

    private fun expectedPackageForTask(goal: String): String? {
        val text = goal.lowercase(Locale.ROOT)
        return when {
            "instagram" in text -> "instagram"
            "spotify" in text -> "spotify"
            "youtube" in text -> "youtube"
            "amazon" in text -> "amazon"
            "gmail" in text || "email" in text -> "com.google.android.gm"
            "whatsapp" in text -> "whatsapp"
            "where is my train" in text || ("train" in text && ("station" in text || "route" in text || "secunderabad" in text || "kagaznagar" in text)) -> "whereismytrain"
            "google photos" in text || "photos app" in text -> "photos"
            "chrome" in text || "browser" in text || "github" in text || "repository" in text || "google search" in text -> "chrome"
            else -> null
        }
    }

    private fun isExplicitContinuationUtterance(text: String): Boolean {
        val clean = text.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]+"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (clean in setOf("yes", "yeah", "yep", "haan", "han", "ok", "okay", "theek hai", "continue", "resume", "go on")) {
            return true
        }
        val hasContinuation = listOf("continue", "resume", "go on", "keep going", "aage badho", "aage karo")
            .any { containsPhrase(clean, it) }
        val startsNewTask = listOf("open", "search", "send", "play", "unlike", "delete", "call", "message", "type")
            .any { containsPhrase(clean, it) }
        return hasContinuation && !startsNewTask
    }

    /** Do not block an authorized task merely because the model phrased an update as a question. */
    private fun assistantNeedsUserDecision(response: String): Boolean {
        val text = response.lowercase(Locale.ROOT)
        return listOf(
            "need your permission", "need permission", "please confirm", "please provide",
            "which account", "which one", "what should i", "enter the code",
            "enter otp", "verification code", "approve this"
        ).any(text::contains)
    }

    /** Keeps automatic task narration useful and prevents duplicate spoken blockers/statuses. */
    private fun rememberAutonomousSpokenUpdate(text: String) {
        val fingerprint = autonomousSpeechFingerprint(text)
        if (fingerprint.isBlank()) return
        synchronized(autonomousSpokenFingerprints) {
            if (autonomousSpokenFingerprints.none { areSimilarAutonomousUpdates(it, fingerprint) }) {
                autonomousSpokenFingerprints += fingerprint
                if (autonomousSpokenFingerprints.size > 8) autonomousSpokenFingerprints.removeAt(0)
                autonomousSpokenUpdateCount++
            }
        }
    }

    private fun shouldSpeakAutonomousUpdate(text: String, isFinalResult: Boolean): Boolean {
        val candidate = text.ifBlank { lastCompletedTaskSummary.orEmpty() }.trim()
        if (candidate.isBlank()) return false
        val fingerprint = autonomousSpeechFingerprint(candidate)
        if (fingerprint.isBlank()) return false
        val needsDecision = assistantNeedsUserDecision(candidate)
        synchronized(autonomousSpokenFingerprints) {
            val repeated = autonomousSpokenFingerprints.any { areSimilarAutonomousUpdates(it, fingerprint) }
            if (repeated && !isFinalResult) return false
            if (autonomousSpokenUpdateCount >= 3 && !isFinalResult && !needsDecision) return false
            if (!repeated) {
                autonomousSpokenFingerprints += fingerprint
                if (autonomousSpokenFingerprints.size > 8) autonomousSpokenFingerprints.removeAt(0)
                autonomousSpokenUpdateCount++
            }
        }
        return true
    }

    private fun autonomousSpeechFingerprint(text: String): String {
        val clean = text.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]+"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (clean.isBlank()) return ""
        if (clean.contains("screen") && (clean.contains("share") || clean.contains("sharing"))) return "screen share status"
        if (clean.contains("accessibility") || clean.contains("permission")) return "permission status"
        if (clean.contains("not visible") || clean.contains("can't see") || clean.contains("cannot see") || clean.contains("nothing is showing")) return "screen visibility status"
        val ignored = setOf("the", "a", "an", "i", "am", "is", "are", "it", "to", "and", "now", "just", "please", "your", "this", "that", "on", "in", "for", "with")
        return clean.split(' ').filter { it.length > 2 && it !in ignored }.distinct().sorted().joinToString(" ")
    }

    private fun areSimilarAutonomousUpdates(first: String, second: String): Boolean {
        if (first == second) return true
        val a = first.split(' ').filter(String::isNotBlank).toSet()
        val b = second.split(' ').filter(String::isNotBlank).toSet()
        if (a.isEmpty() || b.isEmpty()) return false
        val overlap = a.intersect(b).size.toFloat() / a.union(b).size.toFloat()
        return overlap >= 0.62f
    }

    private fun setConversationState(state: ConversationState) {
        if (_conversationState.value != state) {
            _conversationState.value = state
            val mapped = when (state) {
                ConversationState.IDLE -> com.jarvis.assistant.identity.AIIdentityState.IDLE
                ConversationState.LISTENING -> com.jarvis.assistant.identity.AIIdentityState.LISTENING
                ConversationState.THINKING -> com.jarvis.assistant.identity.AIIdentityState.THINKING
                ConversationState.SPEAKING -> com.jarvis.assistant.identity.AIIdentityState.SPEAKING
            }
            com.jarvis.assistant.identity.AIIdentityManager.stateMachine.transitionTo(
                nextState = mapped,
                expectedIdentity = com.jarvis.assistant.identity.AIIdentityManager.currentId(applicationContext)
            )
            if (state == ConversationState.IDLE) {
                com.jarvis.assistant.identity.AIIdentityManager.clearAudioSignal()
            }
            updateNotification()
        }
    }

    /**
     * Immediately aborts all running and pending tool executions, resetting the automation loop.
     */
    fun cancelAllActiveTools() {
        Log.i("JarvisService", "cancelAllActiveTools: Aborting all active and pending tool calls (${activeToolJobs.size} jobs)")
        com.jarvis.assistant.automation.agent.AgentTaskEngine.requestCancellation()
        (application as? JarvisApp)?.commandExecutor?.cancelUnifiedTask()
        isAutonomousContinuationTurn = false
        synchronized(autonomousAudioLock) {
            autonomousAudioBuffer.clear()
            autonomousAudioBufferBytes = 0
        }
        isAutonomousTaskRunning = false
        autonomousStepCount = 0
        isGoogleFlowCreationTask = false
        flowPromptVerified = false
        flowGenerationVerified = false
        lastVerifiedFlowPrompt = ""
        autonomousLoopJob?.cancel()
        autonomousLoopJob = null
        for (job in activeToolJobs) {
            job.cancel()
        }
        activeToolJobs.clear()
        activeToolJob = null
        isExecutingTool = false
        com.jarvis.assistant.automation.agent.SerializedActionExecutor.cancelAllPendingActions()
    }

    // Pending tool call queue: tool calls are queued when owner voice verification hasn't completed yet
    private data class PendingToolCall(val callId: String, val name: String, val args: JSONObject)
    private val pendingToolCalls = java.util.concurrent.ConcurrentLinkedQueue<PendingToolCall>()

    /** Real-time video and audio are concurrent input modalities in Gemini Live. */
    fun canSendVideoFrame(): Boolean {
        val ws = liveWebSocket ?: return false
        return com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing.value && ws.isSessionReady()
    }

    // --- Standby / wake-word components (Unified single-mic WakeAudioPipeline) ---
    private var wakePipeline: com.jarvis.assistant.audio.wake.WakeAudioPipeline? = null
    private val selfEchoGuard = com.jarvis.assistant.audio.wake.SelfEchoGuard()
    @Volatile private var wakeEngineStatusText: String = "Standby idle (instant partial-result Vosk single-mic ready; sherpa-onnx AAR not bundled)"
    private var heartbeatJob: Job? = null
    private var lastWakeRecycleAt = 0L
    private val ambientContextStore = com.jarvis.assistant.memory.AmbientConversationContextStore()
    @Volatile private var lastAmbientTranscriptHash = 0
    @Volatile private var lastAmbientTranscriptAt = 0L

    /**
     * Stages the spoken Jarvis / Ultron / Kyraa clash. Each character is their own live voice session in their own real
     * voice and writes their lines on the spot; there is no device text-to-speech and no stored line.
     */
    private val clashDirector by lazy {
        com.jarvis.assistant.persona.ClashDirector(
            scope = serviceScope,
            voiceFor = { who ->
                when (who) {
                    com.jarvis.assistant.persona.ClashWho.JARVIS ->
                        com.jarvis.assistant.voice.VoiceGenderStore(applicationContext).voiceFor(preferences.voice)
                    com.jarvis.assistant.persona.ClashWho.ULTRON -> com.jarvis.assistant.persona.PersonaMode.ultronVoice(applicationContext)
                    com.jarvis.assistant.persona.ClashWho.KYRAA -> com.jarvis.assistant.persona.KyraaMode.voice(applicationContext)
                }
            },
            openSession = { voice, prompt, listener -> openClashSession(voice, prompt, listener) }
        ).also { it.onFinished = { onClashFinished() } }
    }

    /** One character's live voice session for the clash; null when there is no Gemini key to open one with. */
    private fun openClashSession(voice: String, prompt: String, listener: GeminiLiveWebSocket.Listener): GeminiLiveWebSocket? {
        val key = preferences.apiKey.trim()
        if (key.isBlank()) return null
        return GeminiLiveWebSocket(
            apiKey = key,
            model = preferences.aiModel,
            voiceName = voice,
            systemPrompt = prompt,
            listener = listener
        )
    }

    /** A clash is completely over: the model's reply to the user's "stop" stays muted, and the orb goes back to listening. */
    private fun onClashFinished() {
        suppressAudioUntilTurnComplete = true
        if (_isSessionOn.value) serviceScope.launch(Dispatchers.Main) { setConversationState(ConversationState.LISTENING) }
    }
    private var batteryAnnouncer: com.jarvis.assistant.util.SpeechAnnouncer? = null
    private var batteryWatcher: com.jarvis.assistant.power.BatteryWatcher? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private var standbyActivatedTime = 0L

    // Listening is not authorization. Only an explicit wake phrase or a one-shot
    // token issued by the standby wake detector can authorize this utterance.
    @Volatile private var wakeAuthorizationArmed = false
    @Volatile private var currentTurnWakeAuthorized = false

    private fun isCurrentVoiceTurnAuthorized(): Boolean =
        _isSessionOn.value || currentTurnWakeAuthorized || VoiceIntentGate.hasWakePrefix(currentTurnUserText.toString())
    @Volatile
    private var isPendingWakeGreeting = false
    private var headsetAudioRouter: com.jarvis.assistant.audio.HeadsetAudioRouter? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        syncActiveVoiceName(applicationContext)
        com.jarvis.assistant.network.GeminiLiveWebSocket.extraDeclarations = {
            org.json.JSONArray(com.jarvis.assistant.tools.ToolSchemas.toGemini(com.jarvis.assistant.tools.ToolRuntime.get(applicationContext).registry.specs().filter { it.group != com.jarvis.assistant.tools.PermissionPolicy.PHONE_GROUP }).toString())
        }
        createChannel()
        val announcer = com.jarvis.assistant.util.SpeechAnnouncer(applicationContext)
        batteryAnnouncer = announcer
        batteryWatcher = com.jarvis.assistant.power.BatteryWatcher(applicationContext, announcer).also { it.start() }
        com.jarvis.assistant.studio.AutomationEvents.handler = { type, vars -> handleAutomationEvent(type, vars) }
        try {
            if (androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)) {
                android.service.notification.NotificationListenerService.requestRebind(
                    android.content.ComponentName(this, com.jarvis.assistant.notifications.JarvisNotificationListener::class.java)
                )
            }
        } catch (_: Exception) {
        }
        headsetAudioRouter = com.jarvis.assistant.audio.HeadsetAudioRouter(applicationContext)
        taskProgressOverlay = com.jarvis.assistant.ui.agent.TaskProgressOverlay(this)
        taskProgressOverlayJob = serviceScope.launch(Dispatchers.Main.immediate) {
            combine(
                com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState,
                JarvisApp.isAppForeground,
                _isSessionOn,
                _isStandby
            ) { snapshot, appForeground, sessionOn, standbyOn ->
                snapshot to (JarvisApp.instance.preferences.taskOverlayMode == "always" || (!appForeground && (sessionOn || standbyOn)))
            }.collect { (snapshot, showIdleAvatar) ->
                val shown = taskProgressOverlay?.update(snapshot, showIdleAvatar) == true
                if (snapshot != null && !shown && overlayPermissionWarningTaskId != snapshot.taskId) {
                    overlayPermissionWarningTaskId = snapshot.taskId
                    _events.emit("Task progress is shown inside JARVIS Home. Allow Display over other apps if you want the floating task panel over Instagram, Spotify, and Chrome.")
                }
            }
        }
        serviceScope.launch(Dispatchers.Main.immediate) {
            var previousAvailability: List<Any>? = null
            while (isActive) {
                delay(900L)
                // Expire volatile ambient transcripts promptly even when no new speech arrives.
                ambientContextStore.size()
                if (_isSessionOn.value &&
                    (!PermissionHelper.hasRecordAudioPermission(this@JarvisConversationService) ||
                        !PermissionHelper.hasNotificationPermission(this@JarvisConversationService))) {
                    Log.w("JarvisService", "A required runtime permission was revoked during the live session; stopping the session")
                    stopActiveConversation()
                    serviceScope.launch { _events.emit("Jarvis paused because a required permission was turned off. Re-enable it in System Permissions to continue.") }
                }
                if (com.jarvis.assistant.automation.agent.AgentTaskEngine.current() != null &&
                    !PermissionHelper.isAccessibilityServiceEnabled(this@JarvisConversationService)) {
                    Log.w("JarvisService", "Accessibility was disabled during an active task; clearing task progress")
                    isAutonomousTaskRunning = false
                    com.jarvis.assistant.automation.agent.AgentTaskEngine.resetForSession()
                }
                val snapshot = com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value
                val prefs = (application as JarvisApp).preferences
                val appForeground = JarvisApp.isAppForeground.value
                val showIdleAvatar = prefs.taskOverlayMode == "always" || (!appForeground && (_isSessionOn.value || _isStandby.value))
                val availability = listOf(
                    prefs.isTaskOverlayEnabled,
                    PermissionHelper.hasOverlayPermission(this@JarvisConversationService),
                    prefs.taskOverlayAvatar,
                    prefs.taskOverlayMode,
                    prefs.taskOverlayEdge,
                    appForeground,
                    _isSessionOn.value,
                    _isStandby.value
                )
                if (availability != previousAvailability) {
                    previousAvailability = availability
                    taskProgressOverlay?.update(snapshot, showIdleAvatar)
                }
            }
        }
    }

    /** Puts the service in the foreground with the microphone type. Returns false when Android refused. */
    /** A start that will not run still has to reach the foreground once, or Android kills the app. */
    private fun leaveForegroundStart() {
        val type = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else 0
        ForegroundStartGuard.promote(this, NOTIFICATION_ID, ForegroundStartGuard.placeholder(this), type)
        ForegroundStartGuard.promoted(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun ensureMicrophoneForegroundService(): Boolean {
        val notification = buildNotification()
        var combinedTypes = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
            com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing.value) {
            combinedTypes = combinedTypes or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            try {
                startForeground(NOTIFICATION_ID, notification, combinedTypes)
                Log.d("JarvisService", "startForeground elevated to types=$combinedTypes")
                return true
            } catch (e: Exception) {
                Log.w("JarvisService", "startForeground with combined types failed: ${e.message}")
            }
            try {
                startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                return true
            } catch (_: Exception) { }
            return try {
                startForeground(NOTIFICATION_ID, notification)
                true
            } catch (_: Exception) {
                false
            }
        }
        startForeground(NOTIFICATION_ID, notification)
        return true
    }

    fun elevateToMediaProjection(): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val notification = buildNotification()
            val types = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            try {
                startForeground(NOTIFICATION_ID, notification, types)
                Log.i("JarvisService", "Foreground service elevated to include MEDIA_PROJECTION")
                return true
            } catch (e: Exception) {
                Log.w("JarvisService", "Failed to elevate to MEDIA_PROJECTION: ${e.message}")
                return false
            }
        }
        return true
    }

    fun demoteFromMediaProjection() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val notification = buildNotification()
            val types = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            try {
                startForeground(NOTIFICATION_ID, notification, types)
                Log.i("JarvisService", "Foreground service demoted from MEDIA_PROJECTION")
            } catch (e: Exception) {
                Log.w("JarvisService", "Failed to demote from MEDIA_PROJECTION: ${e.message}")
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!com.jarvis.assistant.security.AppIdentityVerifier.isTrustedRelease(this)) {
            Log.e("JarvisService", "Blocked service start: release signing certificate did not match the configured pin")
            leaveForegroundStart()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val inForeground = ensureMicrophoneForegroundService()
        if (!inForeground && intent?.action != ACTION_STOP_ALL) {
            // Android would not let the service use the microphone from the background. Do not crash: leave a tap-to-resume note.
            Log.e("JarvisService", "Could not enter the foreground with the microphone; asking the user to tap to resume")
            WakeKeepAlive.postResumeNotification(this)
            leaveForegroundStart()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (ForegroundStartGuard.promoted(this) && intent?.action != ACTION_STOP_ALL) {
            stopSelf()
            return START_NOT_STICKY
        }
        acquireWakeLock()
        startHeartbeat()

        when (intent?.action) {
            ACTION_START_CONVERSATION -> {
                textOnlySession = false
                val prompt = intent?.getStringExtra(EXTRA_VOICE_PROMPT)?.trim().orEmpty()
                if (prompt.isNotBlank()) {
                    wakeAuthorizationArmed = false
                    currentTurnWakeAuthorized = true
                    pendingAuthorizedVoiceUserText = prompt
                    pendingAuthorizedVoicePrompt = prompt
                }
                com.jarvis.assistant.audio.JarvisSoundEffects.playWakeSound()
                beginActiveConversation(wakeTriggered = true)
                if (prompt.isNotBlank()) {
                    dispatchPendingAuthorizedVoiceCommand()
                }
            }
            ACTION_START_TEXT_CHAT -> {
                textOnlySession = true

                beginActiveConversation()
            }
            ACTION_ENTER_STANDBY -> enterStandby(announce = false)
            ACTION_STOP_ALL -> {
                fullStop()
                return START_NOT_STICKY
            }
            else -> {
                // System restarted service or restarted after recents removal
                if (!_isSessionOn.value && !_isStandby.value) {
                    enterStandby(announce = false)
                }
            }
        }
        return START_STICKY
    }

    // ---------------------------------------------------------------------
    // Active conversation
    // ---------------------------------------------------------------------

    private suspend fun generateCurrentSystemPrompt(
        targetIdentity: com.jarvis.assistant.identity.AIIdentityId =
            com.jarvis.assistant.identity.AIIdentityManager.currentId(applicationContext)
    ): String {
        val app = application as? JarvisApp ?: return ""
        com.jarvis.assistant.persona.KyraaPrompt.petName = com.jarvis.assistant.persona.KyraaMode.petName(applicationContext)
        val isKyraa = targetIdentity == com.jarvis.assistant.identity.AIIdentityId.KYRAA
        val isUltron = targetIdentity == com.jarvis.assistant.identity.AIIdentityId.ULTRON
        return withContext(Dispatchers.IO) {
            val memoryContext = app.memoryManager.getSystemPromptContext() +
                com.jarvis.assistant.lifememory.LifeMemory.promptSection(applicationContext)
            val handoff = com.jarvis.assistant.identity.AIPersonalityManager.buildHandoffContext(
                com.jarvis.assistant.identity.AIIdentityManager.recentContext(6)
            )
            val favSong = app.memoryManager.resolveSongQuery("my favorite song")
            val basePrompt = com.jarvis.assistant.util.PromptGenerator.generateSystemPrompt(
                personality = preferences.personality,
                userName = preferences.userName,
                memoryContext = memoryContext,
                favoriteSong = favSong,
                userBirthday = preferences.userBirthday,
                userLocation = preferences.userLocation,
                isTorchOn = app.phoneControlManager.isTorchOn,
                language = preferences.language,
                isSilentExecutionMode = preferences.isSilentExecutionMode,
                kyraaMood = if (isKyraa) com.jarvis.assistant.persona.KyraaMode.mood(applicationContext) else null,
                ultronMood = if (isUltron) com.jarvis.assistant.persona.PersonaMode.ultronMood(applicationContext) else null,
                ultronTemperament = com.jarvis.assistant.persona.PersonaMode.ultronTemperament(applicationContext),
                identityId = targetIdentity,
                handoffContext = handoff,
                modeTraitDirective = com.jarvis.assistant.identity.AIIdentityManager.modeTraitDirective(applicationContext, targetIdentity)
            )
            // Groq adds the voice and self-reference notes itself, because it shortens the prompt.
            val genderSection = if (com.jarvis.assistant.security.AiEngineStore(applicationContext).useGroq) {
                ""
            } else {
                com.jarvis.assistant.voice.VoiceGenderStore(applicationContext).promptSection()
            }
            val policySection = if (com.jarvis.assistant.security.AiEngineStore(applicationContext).useGroq) {
                ""
            } else {
                com.jarvis.assistant.util.ConfirmationPolicy.promptSection()
            }
            val skillsSection = com.jarvis.assistant.skills.SkillStore.get(applicationContext).promptSection()
            val learnedTaskProfile = com.jarvis.assistant.memory.TaskBehaviorLearner.promptSection(applicationContext)
            val blueprintSection = "\n\n" + com.jarvis.assistant.selfaware.AppBlueprintProvider.getBlueprintSummary(applicationContext)
            basePrompt + learnedTaskProfile + policySection + genderSection + skillsSection +
                blueprintSection + com.jarvis.assistant.activitylog.ActivityLog.get(applicationContext).promptSection() +
                com.jarvis.assistant.identity.AIPersonalityManager.closingReminder(
                    id = targetIdentity,
                    ultronMood = com.jarvis.assistant.persona.PersonaMode.ultronMood(applicationContext),
                    ultronTemperament = com.jarvis.assistant.persona.PersonaMode.ultronTemperament(applicationContext),
                    kyraaMood = com.jarvis.assistant.persona.KyraaMode.mood(applicationContext),
                    language = preferences.language
                )
        }
    }

    // ---------------------------------------------------------------------
    // Multi-Identity Live Switching, Delegation & Generation Isolation
    // ---------------------------------------------------------------------

    private val persona: com.jarvis.assistant.persona.PersonaMode.Persona
        get() = com.jarvis.assistant.persona.PersonaMode.current(applicationContext)
    private val kyraaOn: Boolean get() = persona == com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA
    private val ultronOn: Boolean get() = persona == com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON

    private val liveSessionGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private val wsSessionGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var activeVoiceSessionGeneration: Long = 0L
    @Volatile private var activeWsGeneration: Long = 0L
    @Volatile private var activeSessionIdentity: com.jarvis.assistant.identity.AIIdentityId =
        com.jarvis.assistant.identity.AIIdentityId.JARVIS
    @Volatile private var activeDelegationReturnIdentity: com.jarvis.assistant.identity.AIIdentityId? = null
    @Volatile private var delegationTurnCompletedPendingRestore = false
    private var personaSwitchJob: Job? = null

    @Volatile private var personaSwitchInFlight = false
    @Volatile private var pendingPersonaGreeting: String? = null
    @Volatile private var greetingNotBeforeMs = 0L
    private val ULTRON_ARRIVAL_DELAY_MS = 4_200L

    /** Reconnects only the WebSocket with [newVoice] while keeping isSessionOn, call timer, mic, camera, and screen share alive. */
    private fun reconnectLiveWebSocketForVoice(
        newVoice: String,
        identity: com.jarvis.assistant.identity.AIIdentityId
    ) {
        serviceScope.launch(Dispatchers.Main) {
            if (!_isSessionOn.value) return@launch
            val ws = liveWebSocket
            if (ws is com.jarvis.assistant.network.GroqLiveSession) return@launch

            val app = application as? JarvisApp ?: return@launch
            val prefs = app.preferences
            var apiKey = prefs.apiKey.trim()
            var customVoice: com.jarvis.assistant.provider.VoiceResolution.Ready? = null
            when (val voiceRoute = com.jarvis.assistant.provider.TaskRouter.getRouteForTask(
                applicationContext,
                com.jarvis.assistant.provider.TaskType.VOICE_CONVERSATION
            )) {
                is com.jarvis.assistant.provider.TaskRouteResolution.Blocked -> {
                    _isSwitchingVoice.value = false
                    return@launch
                }
                is com.jarvis.assistant.provider.TaskRouteResolution.Gemini -> {
                    customVoice = null
                    apiKey = prefs.apiKey.trim()
                }
                is com.jarvis.assistant.provider.TaskRouteResolution.Custom -> {
                    customVoice = com.jarvis.assistant.provider.VoiceResolution.Ready(
                        provider = voiceRoute.provider,
                        mode = com.jarvis.assistant.provider.VoiceMode.TURN_BASED,
                        explanation = "Custom provider voice"
                    )
                }
            }
            if (customVoice == null && apiKey.isBlank()) {
                _isSwitchingVoice.value = false
                return@launch
            }

            _isSwitchingVoice.value = true
            _activeVoiceName.value = newVoice
            audioPlayer?.flush()
            lastPlaybackEndTime = System.currentTimeMillis()
            val nextWsGen = wsSessionGeneration.incrementAndGet()
            activeWsGeneration = nextWsGen
            liveWebSocket?.disconnect()
            liveWebSocket = null
            _connectionStatus.value = "CONNECTING"
            setConversationState(ConversationState.IDLE)
            updateNotification()

            val sessionGen = activeVoiceSessionGeneration
            val profile = com.jarvis.assistant.identity.AIIdentityRegistry.get(identity)
            connectLiveWebSocket(
                sessionGen = sessionGen,
                wsGen = nextWsGen,
                boundIdentity = identity,
                boundProfile = profile,
                boundVoice = newVoice,
                useGroq = false,
                apiKey = apiKey,
                customVoice = customVoice
            )
        }
    }

    /** Waits until the assistant has finished the sentence it is saying (up to 12 seconds), so a goodbye line is never cut off. */
    private suspend fun awaitSpeechFinished() {
        val start = System.currentTimeMillis()
        var quietSince = 0L
        kotlinx.coroutines.delay(900)
        while (System.currentTimeMillis() - start < 12_000L) {
            val speaking = _conversationState.value == ConversationState.SPEAKING ||
                audioPlayer?.isPlaying() == true || audioPlayer?.hasQueuedAudio() == true
            val now = System.currentTimeMillis()
            if (speaking) {
                quietSince = 0L
            } else {
                if (quietSince == 0L) quietSince = now
                if (now - quietSince >= 700L) return
            }
            kotlinx.coroutines.delay(100)
        }
    }

    /**
     * Moves the live call cleanly to [target] (supporting all ten identities).
     * Cancels any superseded switch request immediately and invalidates stale audio generation tokens.
     * Summoning ULTRON from JARVIS or KYRAA preserves the dramatic clash takeover.
     */
    private fun switchPersona(
        target: com.jarvis.assistant.persona.PersonaMode.Persona,
        waitForSpeech: Boolean,
        delegatedQuery: String? = null,
        restoreToAfterDelegation: com.jarvis.assistant.identity.AIIdentityId? = null,
        isDelegationRestore: Boolean = false
    ) {
        val targetId = target.toIdentityId()
        if (clashDirector.isActive) return
        if (delegatedQuery == null && !isDelegationRestore && persona == target && activeDelegationReturnIdentity == null) return

        // Cancel any superseded switch rather than silently dropping rapid switches
        personaSwitchJob?.cancel()
        personaSwitchInFlight = true
        _isSwitchingPersona.value = true
        personaSwitchJob = serviceScope.launch(Dispatchers.Main) {
            val myJob = coroutineContext[Job]
            try {
                val prevId = persona.toIdentityId()
                val summoningUltron = !isDelegationRestore && delegatedQuery == null &&
                    target == com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON &&
                    persona != com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON
                if (summoningUltron && (persona == com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS ||
                        persona == com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA)) {
                    audioPlayer?.flush()
                    suppressAudioUntilTurnComplete = true
                    val caller = if (persona == com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA)
                        com.jarvis.assistant.persona.ClashWho.KYRAA else com.jarvis.assistant.persona.ClashWho.JARVIS
                    clashDirector.runSummonClash(currentTurnUserText.toString(), caller)
                } else if (waitForSpeech) {
                    awaitSpeechFinished()
                } else {
                    audioPlayer?.flush()
                }

                // Invalidate outgoing audio session immediately before changing identity
                liveSessionGeneration.incrementAndGet()
                com.jarvis.assistant.identity.AIIdentityManager.audioSessions.revokeActive("switch_to_${targetId.key}")
                com.jarvis.assistant.identity.AIIdentityManager.clearAudioSignal()

                activeDelegationReturnIdentity = if (isDelegationRestore) null else restoreToAfterDelegation
                delegationTurnCompletedPendingRestore = false

                com.jarvis.assistant.identity.AIIdentityManager.switchIdentity(
                    context = applicationContext,
                    target = targetId,
                    announce = !isDelegationRestore,
                    delegatedFrom = if (isDelegationRestore) null else restoreToAfterDelegation
                )
                com.jarvis.assistant.persona.PersonaSync.applyThemeFor(applicationContext)
                _activeVoiceName.value = com.jarvis.assistant.identity.AIVoiceManager.resolveGeminiVoiceName(
                    applicationContext,
                    targetId
                )

                greetingNotBeforeMs = if (summoningUltron) System.currentTimeMillis() + ULTRON_ARRIVAL_DELAY_MS else 0L
                Log.i("JarvisService", "Identity switch: ${prevId.key} -> ${targetId.key} (delegated=${delegatedQuery != null}, restore=$isDelegationRestore)")

                if (_isSessionOn.value) {
                    pendingPersonaGreeting = if (isDelegationRestore) {
                        null
                    } else {
                        com.jarvis.assistant.identity.AIPersonalityManager.activationEvent(
                            target = targetId,
                            previous = prevId,
                            recentTurns = com.jarvis.assistant.identity.AIIdentityManager.recentContext(6),
                            userLanguageHint = preferences.language,
                            delegatedQuery = delegatedQuery
                        )
                    }
                    stopActiveConversation(preserveDelegation = activeDelegationReturnIdentity != null)
                    suppressAudioUntilTurnComplete = false
                    beginActiveConversation()
                } else {
                    pendingPersonaGreeting = null
                }
            } finally {
                if (personaSwitchJob === myJob) {
                    personaSwitchInFlight = false
                    _isSwitchingPersona.value = false
                }
            }
        }
    }

    /** Sends the greeting/delegation event to the freshly started session; retries briefly until the provider accepts it. */
    private fun dispatchPendingPersonaGreeting() {
        if (pendingPersonaGreeting == null) return
        val expectedGen = activeVoiceSessionGeneration
        serviceScope.launch(Dispatchers.Main) {
            val wait = greetingNotBeforeMs - System.currentTimeMillis()
            if (wait > 0) kotlinx.coroutines.delay(wait)
            greetingNotBeforeMs = 0L
            var tries = 0
            while (tries < 8) {
                if (activeVoiceSessionGeneration != expectedGen) return@launch
                val greeting = pendingPersonaGreeting ?: return@launch
                val session = liveWebSocket
                if (session != null && session.sendClientContent(greeting)) {
                    pendingPersonaGreeting = null
                    return@launch
                }
                tries++
                kotlinx.coroutines.delay(400)
            }
            pendingPersonaGreeting = null
        }
    }

    /**
     * Routes natural voice commands for switching or single-turn delegation across all 9 identities.
     * Rejects incidental mentions of ordinary words ("vision", "friday", "edit", "half").
     */
    private fun maybeSwitchToKyraaByVoice(spoken: String): Boolean {
        if (clashDirector.isActive) {
            clashDirector.onUserText(spoken)
            return true
        }
        if (com.jarvis.assistant.persona.ClashText.wantsFight(spoken)) {
            Log.i("JarvisService", "Heard a request for a clash: '" + spoken.take(80) + "'")
            suppressAudioUntilTurnComplete = true
            audioPlayer?.flush()
            clashDirector.startFight(spoken)
            return true
        }
        val activeId = com.jarvis.assistant.identity.AIIdentityManager.currentId(applicationContext)
        when (val decision = com.jarvis.assistant.identity.AIIdentityCommandRouter.route(spoken, activeId)) {
            is com.jarvis.assistant.identity.AIIdentityCommandRouter.RouteDecision.DelegateRequest -> {
                Log.i("JarvisService", "Delegating request to ${decision.target.displayName}: '${decision.query.take(80)}'")
                suppressAudioUntilTurnComplete = true
                audioPlayer?.flush()
                switchPersona(
                    target = com.jarvis.assistant.persona.PersonaMode.Persona.fromIdentityId(decision.target),
                    waitForSpeech = false,
                    delegatedQuery = decision.query,
                    restoreToAfterDelegation = if (decision.restorePrevious) activeId else null
                )
                return true
            }
            is com.jarvis.assistant.identity.AIIdentityCommandRouter.RouteDecision.SwitchIdentity -> {
                if (decision.target == activeId) return false
                Log.i("JarvisService", "Heard identity switch request (${decision.reason}) -> ${decision.target.displayName}")
                suppressAudioUntilTurnComplete = true
                audioPlayer?.flush()
                switchPersona(
                    target = com.jarvis.assistant.persona.PersonaMode.Persona.fromIdentityId(decision.target),
                    waitForSpeech = false
                )
                return true
            }
            com.jarvis.assistant.identity.AIIdentityCommandRouter.RouteDecision.None -> {
                // Keep legacy Devanagari/multilingual Kyraa/Ultron fallbacks for absolute safety
                if (!kyraaOn && com.jarvis.assistant.persona.KyraaMode.wantsKyraa(spoken)) {
                    suppressAudioUntilTurnComplete = true
                    audioPlayer?.flush()
                    switchPersona(com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA, waitForSpeech = false)
                    return true
                }
                if (!ultronOn && com.jarvis.assistant.persona.PersonaMode.wantsUltron(spoken)) {
                    suppressAudioUntilTurnComplete = true
                    audioPlayer?.flush()
                    switchPersona(com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON, waitForSpeech = false)
                    return true
                }
                return false
            }
        }
    }

    private fun beginActiveConversation(wakeTriggered: Boolean = false) {
        if (_isSessionOn.value) return
        if (!textOnlySession && _callStartedAtMs.value == null) {
            _callStartedAtMs.value = System.currentTimeMillis()
        }
        com.jarvis.assistant.automation.agent.AgentTaskEngine.resetForSession()
        isAutonomousContinuationTurn = false
        synchronized(autonomousAudioLock) {
            autonomousAudioBuffer.clear()
            autonomousAudioBufferBytes = 0
        }
        synchronized(autonomousSpokenFingerprints) {
            autonomousSpokenFingerprints.clear()
            autonomousSpokenUpdateCount = 0
        }
        exitStandbyListening(keepPipelineForActive = !textOnlySession && !chatDictationActive)
        isPendingWakeGreeting = wakeTriggered
        currentTurnWakeAuthorized = true
        wakeAuthorizationArmed = true

        val app = application as JarvisApp
        val preferences = app.preferences
        val engineStore = com.jarvis.assistant.security.AiEngineStore(applicationContext)
        val useGroq = engineStore.useGroq
        var apiKey = if (useGroq) engineStore.groqKey().trim() else preferences.apiKey.trim()

        var customVoice: com.jarvis.assistant.provider.VoiceResolution.Ready? = null
        val voiceRoute = com.jarvis.assistant.provider.TaskRouter.getRouteForTask(
            applicationContext,
            com.jarvis.assistant.provider.TaskType.VOICE_CONVERSATION
        )

        when (voiceRoute) {
            is com.jarvis.assistant.provider.TaskRouteResolution.Blocked -> {
                _liveError.value = JarvisLiveError(
                    title = voiceRoute.title,
                    message = voiceRoute.message,
                    errorCode = "VOICE_ROUTE_BLOCKED",
                    actionText = "OPEN SETTINGS"
                )
                serviceScope.launch { _events.emit(voiceRoute.message) }
                fullStop()
                return
            }
            is com.jarvis.assistant.provider.TaskRouteResolution.Gemini -> {
                customVoice = null
                apiKey = preferences.apiKey.trim()
            }
            is com.jarvis.assistant.provider.TaskRouteResolution.Custom -> {
                customVoice = com.jarvis.assistant.provider.VoiceResolution.Ready(
                    provider = voiceRoute.provider,
                    mode = com.jarvis.assistant.provider.VoiceMode.TURN_BASED,
                    explanation = "Custom provider voice"
                )
            }
        }

        if (customVoice == null && apiKey.isBlank()) {
            _liveError.value = JarvisLiveError(
                title = "NO AI PROVIDER CONFIGURED",
                message = "Please add your Google AI Studio (Gemini) API key or a custom AI provider in Settings.",
                errorCode = "NO_PROVIDER",
                actionText = "OPEN SETTINGS"
            )
            serviceScope.launch { _events.emit("Add your AI Studio API key in Settings first.") }
            fullStop()
            return
        }

        if (!PermissionHelper.hasAllRequiredPermissions(this)) {
            _liveError.value = JarvisLiveError(
                title = "PERMISSIONS REQUIRED",
                message = "Jarvis requires Microphone and Notification permissions to run. Please grant them in Authorizations.",
                errorCode = "PERMISSIONS_MISSING",
                actionText = "GRANT PERMISSIONS"
            )
            serviceScope.launch { _events.emit("Please allow all required permissions in Settings to use Jarvis.") }
            fullStop()
            return
        }

        _liveError.value = null

        _isSessionOn.value = true
        _isStandby.value = false
        acquireActiveCallWifiLock()
        _isMicMuted.value = preferences.isMicMuted
        lastResponseTimedOut = false
        val now = System.currentTimeMillis()
        lastUserSpeechDetectedTime = now
        lastOwnerVerifiedTimestamp = now
        isCurrentTurnOwnerVoiceVerified = true
        strictOwnerMatchedThisTurn = false
        pendingToolCalls.clear()
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false
        currentTurnAssistantText.clear()
        currentTurnUserText.clear()
        noiseLevel = com.jarvis.assistant.audio.NoiseCancelSettings(applicationContext).level
        voiceCleaner = null
        startInactivityTimer()
        setConversationState(ConversationState.IDLE)
        updateNotification()
        headsetAudioRouter?.setPreferredRoute(_audioRoute.value)
        headsetAudioRouter?.start()

        val sessionGen = liveSessionGeneration.incrementAndGet()
        val boundIdentity = com.jarvis.assistant.identity.AIIdentityManager.currentId(applicationContext)
        val boundProfile = com.jarvis.assistant.identity.AIIdentityRegistry.get(boundIdentity)
        val boundVoice = com.jarvis.assistant.identity.AIVoiceManager.resolveGeminiVoiceName(applicationContext, boundIdentity)
        activeVoiceSessionGeneration = sessionGen
        activeSessionIdentity = boundIdentity
        _activeVoiceName.value = boundVoice
        val wsGen = wsSessionGeneration.incrementAndGet()
        activeWsGeneration = wsGen

        audioPlayer = AudioPlayer(
            onPlaybackStateChanged = { isPlaying ->
                if (activeVoiceSessionGeneration != sessionGen) return@AudioPlayer
                if (isPlaying) {
                    wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.SPEAKING)
                    setConversationState(ConversationState.SPEAKING)
                } else {
                    lastPlaybackEndTime = System.currentTimeMillis()
                    if (_isSessionOn.value) {
                        wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.AWAKE)
                    }
                    finalizeTurn()
                    com.jarvis.assistant.identity.AIIdentityManager.clearAudioSignal()
                    if (_isSessionOn.value) {
                        setConversationState(ConversationState.IDLE)
                    }
                    // Restore original identity seamlessly after a single-turn delegation completes speaking
                    val pendingReturnTo = activeDelegationReturnIdentity
                    if (delegationTurnCompletedPendingRestore && pendingReturnTo != null &&
                        audioPlayer?.hasQueuedAudio() != true) {
                        delegationTurnCompletedPendingRestore = false
                        activeDelegationReturnIdentity = null
                        Log.i("JarvisService", "Restoring prior identity after delegation -> ${pendingReturnTo.displayName}")
                        switchPersona(
                            target = com.jarvis.assistant.persona.PersonaMode.Persona.fromIdentityId(pendingReturnTo),
                            waitForSpeech = false,
                            isDelegationRestore = true
                        )
                    }
                }
            },
            onPlaybackAmplitude = { amp ->
                if (activeVoiceSessionGeneration != sessionGen) return@AudioPlayer
                if (_conversationState.value == ConversationState.SPEAKING) {
                    _audioLevel.value = amp
                }
            },
            onPlaybackFrame = { freq ->
                if (activeVoiceSessionGeneration != sessionGen) return@AudioPlayer
                if (_conversationState.value == ConversationState.SPEAKING) {
                    _audioLevel.value = freq.amplitude
                    _audioFrequency.value = freq
                    com.jarvis.assistant.identity.AIIdentityManager.publishAudioSignal(
                        com.jarvis.assistant.identity.AudioSignalFrame(
                            amplitude = freq.amplitude,
                            bass = freq.bass,
                            mid = freq.mid,
                            high = freq.high,
                            pitchHz = freq.pitchHz,
                            source = com.jarvis.assistant.identity.AudioSignalFrame.Source.PLAYBACK,
                            identityId = boundIdentity,
                            sessionGeneration = 0L,
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                }
            }
        ).apply { start() }

        connectLiveWebSocket(
            sessionGen = sessionGen,
            wsGen = wsGen,
            boundIdentity = boundIdentity,
            boundProfile = boundProfile,
            boundVoice = boundVoice,
            useGroq = useGroq,
            apiKey = apiKey,
            customVoice = customVoice
        )

        if (isWakePipelineActive()) {
            // Single-mic mode: WakeAudioPipeline stays open with zero AudioRecord handoff latency.
            audioRecorder?.stop()
            audioRecorder = null
            wakePipeline?.setMuted(preferences.isMicMuted)
            wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.AWAKE)
            Log.i("JarvisService", "Active session reusing single-mic WakeAudioPipeline (zero mic reopen)")
        } else {
            audioRecorder = AudioRecorder { chunk, amplitude, frequencyData ->
                processActiveMicChunk(chunk, amplitude, frequencyData)
            }.apply {
                setMuted(preferences.isMicMuted)
                // Typed ChatBox sessions never open the microphone on their own (see enableVoiceCapture()).
                if (!textOnlySession && !chatDictationActive) start(serviceScope)
                else Log.i("JarvisService", "Text-only chat session: microphone left closed")
            }
        }
    }

    private fun processActiveMicChunk(
        chunk: ByteArray,
        amplitude: Float,
        frequencyData: com.jarvis.assistant.audio.AudioFrequencyData
    ) {
        if (!_isSessionOn.value) return
        val now = System.currentTimeMillis()

        // Acoustic Echo Decay Protection (AEDP):
        // For 200ms after speaker audio stops, discard mic chunks so room reverberation
        // does not bounce into Gemini Live/STT and cause false self-interruption or echo loops.
        if (now - lastPlaybackEndTime < 200L) {
            consecutiveVoicedFrames = 0
            return
        }

        val externalSuppression =
            micTakenElsewhere() ||
                com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.isMicTakenOutsideWake()

        if (externalSuppression) {
            consecutiveVoicedFrames = 0
            preConnectAudioQueue.clear()
            return
        }

        // Maintain pre-speech buffer even during speaker playback so barge-in never cuts opening syllables.
        synchronized(preSpeechRingBuffer) {
            if (preSpeechRingBuffer.size >= 15) {
                preSpeechRingBuffer.pollFirst()
            }
            preSpeechRingBuffer.addLast(chunk.copyOf())
        }

        val isSpeakerActive = (audioPlayer?.isPlaying() == true) ||
                clashDirector.isSpeaking || (System.currentTimeMillis() - clashDirector.lastSpeechEndMs < 450L) ||
                com.jarvis.assistant.ui.ultron.TakeoverSfx.isPlaying() ||
                (_conversationState.value == ConversationState.SPEAKING) ||
                com.jarvis.assistant.voice.JarvisVoiceController.isSpeaking()

        val cleanedChunk = cleanForModel(chunk)
        if (isSpeakerActive) {
            // Keep mic alive with hardware AEC; sustained loud speech interrupts cleanly without cutting first words.
            val bargeThreshold = maxOf(VAD_MIN_THRESHOLD, ambientNoiseFloor * VAD_NOISE_MULTIPLIER) * 1.45f
            if (amplitude > bargeThreshold && onDeviceVad.isSpeech(chunk, amplitude, bargeThreshold)) {
                consecutiveVoicedFrames++
                if (consecutiveVoicedFrames >= 5) {
                    consecutiveVoicedFrames = 0
                    val preChunks = synchronized(preSpeechRingBuffer) { preSpeechRingBuffer.toList() }
                    for (pre in preChunks) {
                        val cleanedPre = cleanForModel(pre)
                        if (cleanedPre.isNotEmpty() && preConnectAudioQueue.size < 1_000) {
                            preConnectAudioQueue.offer(cleanedPre)
                        }
                    }
                    audioPlayer?.flush()
                    com.jarvis.assistant.voice.JarvisVoiceController.stopSpeaking()
                    lastUserSpeechDetectedTime = now
                    wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.AWAKE)
                    serviceScope.launch(Dispatchers.Main) {
                        setConversationState(ConversationState.LISTENING)
                    }
                }
            } else {
                consecutiveVoicedFrames = (consecutiveVoicedFrames - 1).coerceAtLeast(0)
            }
            return
        }

        if (!suppressMicUploadUntilVoiceCommandComplete && liveWebSocket?.isSessionReady() == true) {
            while (!preConnectAudioQueue.isEmpty()) {
                val queued = preConnectAudioQueue.poll() ?: break
                liveWebSocket?.sendAudioChunk(queued)
            }
            if (cleanedChunk.isNotEmpty()) liveWebSocket?.sendAudioChunk(cleanedChunk)
        } else if (!suppressMicUploadUntilVoiceCommandComplete) {
            // Connection warming up: buffer up to 1,000 chunks (~20s of audio) so zero words are lost
            if (preConnectAudioQueue.size < 1_000 && cleanedChunk.isNotEmpty()) {
                preConnectAudioQueue.offer(cleanedChunk.copyOf())
            }
        }

        // Track ambient noise floor adaptively when quiet
        if (amplitude < 0.10f) {
            ambientNoiseFloor = (ambientNoiseFloor * 0.97f + amplitude * 0.03f).coerceIn(0.015f, 0.10f)
        }

        val voiceThreshold = maxOf(VAD_MIN_THRESHOLD, ambientNoiseFloor * VAD_NOISE_MULTIPLIER)

        if (onDeviceVad.isSpeech(chunk, amplitude, voiceThreshold)) {
            consecutiveVoicedFrames++
            lastUserSpeechDetectedTime = now
            _audioLevel.value = amplitude
            _audioFrequency.value = frequencyData
            com.jarvis.assistant.identity.AIIdentityManager.publishAudioSignal(
                com.jarvis.assistant.identity.AudioSignalFrame(
                    amplitude = amplitude,
                    bass = frequencyData.bass,
                    mid = frequencyData.mid,
                    high = frequencyData.high,
                    pitchHz = frequencyData.pitchHz,
                    source = com.jarvis.assistant.identity.AudioSignalFrame.Source.MICROPHONE,
                    identityId = activeSessionIdentity,
                    sessionGeneration = 0L,
                    timestampMs = now
                )
            )

            // Declare speech start only after several consecutive voiced frames (not a short noise blip)
            if (consecutiveVoicedFrames >= VAD_START_FRAMES) {
                if (_conversationState.value == ConversationState.SPEAKING) {
                    Log.i("JarvisService", "User speech detected during playback; stopping speech output")
                    audioPlayer?.flush()
                    wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.AWAKE)
                    setConversationState(ConversationState.LISTENING)
                }
                if (!hasSpeechInCurrentUtterance) {
                    currentTurnUserText.clear()
                    currentTurnAssistantText.clear()
                    _liveUserTranscript.value = ""
                    _liveAssistantResponse.value = ""
                    hasExecutedCommandInCurrentTurn = false
                    totalVoicedFramesInCurrentUtterance = 0
                    synchronized(currentUtteranceAudioStream) {
                        currentUtteranceAudioStream.reset()
                        synchronized(preSpeechRingBuffer) {
                            for (preChunk in preSpeechRingBuffer) {
                                currentUtteranceAudioStream.write(preChunk)
                            }
                        }
                    }
                    isCurrentTurnOwnerVoiceVerified = !ownerVoiceGateOn()
                    strictOwnerMatchedThisTurn = false
                }
                hasSpeechInCurrentUtterance = true
                hasSignalledUtteranceEnd = false
                totalVoicedFramesInCurrentUtterance++
                synchronized(currentUtteranceAudioStream) {
                    if (currentUtteranceAudioStream.size() < 480000) {
                        currentUtteranceAudioStream.write(chunk)
                    }
                }
                if (_conversationState.value != ConversationState.LISTENING) {
                    setConversationState(ConversationState.LISTENING)
                }
            }
        } else {
            if (consecutiveVoicedFrames > 0) consecutiveVoicedFrames--
            val silentDuration = now - lastUserSpeechDetectedTime

            if (hasSpeechInCurrentUtterance && silentDuration < 450) {
                synchronized(currentUtteranceAudioStream) {
                    if (currentUtteranceAudioStream.size() < 480000) {
                        currentUtteranceAudioStream.write(chunk)
                    }
                }
            }

            if (_conversationState.value == ConversationState.LISTENING) {
                _audioLevel.value = amplitude
                _audioFrequency.value = frequencyData
                com.jarvis.assistant.identity.AIIdentityManager.publishAudioSignal(
                    com.jarvis.assistant.identity.AudioSignalFrame(
                        amplitude = amplitude,
                        bass = frequencyData.bass,
                        mid = frequencyData.mid,
                        high = frequencyData.high,
                        pitchHz = frequencyData.pitchHz,
                        source = com.jarvis.assistant.identity.AudioSignalFrame.Source.MICROPHONE,
                        identityId = activeSessionIdentity,
                        sessionGeneration = 0L,
                        timestampMs = now
                    )
                )

                // Conversational pause reached (~450ms — safe for natural Hinglish speech with inter-word pauses)
                if (silentDuration > 450) {
                    if (totalVoicedFramesInCurrentUtterance >= VAD_MIN_UTTERANCE_FRAMES || currentTurnUserText.trim().isNotEmpty()) {
                        if (ownerVoiceGateOn() && !hasSignalledUtteranceEnd) {
                            hasSignalledUtteranceEnd = true
                            val pcmSnapshot = synchronized(currentUtteranceAudioStream) {
                                currentUtteranceAudioStream.toByteArray()
                            }
                            serviceScope.launch(Dispatchers.IO) {
                                val decision = com.jarvis.assistant.audio.wake.TwoStageSpeakerVerifier.verify(
                                    applicationContext,
                                    pcmSnapshot,
                                    preferences,
                                    com.jarvis.assistant.audio.wake.TwoStageSpeakerVerifier.Stage.ACTIVE_UTTERANCE
                                )
                                if (!decision.accepted) {
                                    Log.w("JarvisService", "Active talk silently rejected (dist=${decision.distance}, thr=${decision.threshold})")
                                    isCurrentTurnOwnerVoiceVerified = false
                                    strictOwnerMatchedThisTurn = false
                                    audioPlayer?.flush()
                                    currentTurnAssistantText.clear()
                                    currentTurnUserText.clear()
                                    _liveUserTranscript.value = ""
                                    _liveAssistantResponse.value = ""
                                    hasSpeechInCurrentUtterance = false
                                    hasSignalledUtteranceEnd = false
                                    consecutiveVoicedFrames = 0
                                    totalVoicedFramesInCurrentUtterance = 0
                                    synchronized(currentUtteranceAudioStream) { currentUtteranceAudioStream.reset() }
                                    processPendingToolCalls(verified = false)
                                    serviceScope.launch(Dispatchers.Main) { setConversationState(ConversationState.IDLE) }
                                } else {
                                    isCurrentTurnOwnerVoiceVerified = true
                                    strictOwnerMatchedThisTurn = decision.hasVector
                                    lastOwnerVerifiedTimestamp = System.currentTimeMillis()
                                    processPendingToolCalls(verified = true)
                                    sendPostSpeechSnapshotAndThink()
                                }
                            }
                        } else if (!ownerVoiceGateOn()) {
                            isCurrentTurnOwnerVoiceVerified = true
                            lastOwnerVerifiedTimestamp = now
                            processPendingToolCalls(verified = true)
                            if (!hasSignalledUtteranceEnd) {
                                hasSignalledUtteranceEnd = true
                                sendPostSpeechSnapshotAndThink()
                            }
                        }
                    } else {
                        hasSpeechInCurrentUtterance = false
                        hasSignalledUtteranceEnd = false
                        setConversationState(ConversationState.IDLE)
                    }
                }
            } else if (_conversationState.value == ConversationState.IDLE) {
                _audioLevel.value = 0f
            }
        }
    }

    private fun sendPostSpeechSnapshotAndThink() {
        if (com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing.value) {
            val snapshot = com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().captureSnapshotJpeg(60)
            if (snapshot != null && snapshot.isNotEmpty()) {
                liveWebSocket?.sendMediaChunk(snapshot)
            }
        }
        setConversationState(ConversationState.THINKING)
        thinkingTimeoutJob?.cancel()
        thinkingTimeoutJob = serviceScope.launch {
            delay(15000)
            val taskStillRunning = isAutonomousTaskRunning ||
                com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value != null ||
                activeToolJobs.any { it.isActive } || isExecutingTool || macroJob?.isActive == true
            if (!taskStillRunning && _conversationState.value == ConversationState.THINKING &&
                (audioPlayer == null || !audioPlayer!!.isPlaying())) {
                Log.i("JarvisService", "Thinking timeout safety; returning to IDLE (no task is active)")
                setConversationState(ConversationState.IDLE)
                lastResponseTimedOut = true
                updateNotification()
                serviceScope.launch { _events.emit("Jarvis did not receive a reply. Check the connection and repeat your request.") }
            }
        }
    }

    private fun connectLiveWebSocket(
        sessionGen: Long,
        wsGen: Long,
        boundIdentity: com.jarvis.assistant.identity.AIIdentityId,
        boundProfile: com.jarvis.assistant.identity.AIIdentityProfile,
        boundVoice: String,
        useGroq: Boolean,
        apiKey: String,
        customVoice: com.jarvis.assistant.provider.VoiceResolution.Ready?
    ) {
        val app = application as JarvisApp
        serviceScope.launch(Dispatchers.IO) {
            val systemPrompt = generateCurrentSystemPrompt(targetIdentity = boundIdentity)
            // BYOK-only: every user supplies their own Gemini API key in Settings; zero server-side token fallback.
            withContext(Dispatchers.Main) {
                if (!_isSessionOn.value || activeVoiceSessionGeneration != sessionGen || activeWsGeneration != wsGen) return@withContext
                Log.i("JarvisService", "Opening isolated live session gen=$sessionGen identity=${boundIdentity.key} voice=$boundVoice")
                liveWebSocket = createLiveSession(
                    useGroq = useGroq,
                    apiKey = apiKey,
                    custom = customVoice,
                    model = preferences.aiModel,
                    voiceName = boundVoice,
                    systemPrompt = systemPrompt,
                    boundIdentity = boundIdentity,
                    sessionTemperature = boundProfile.voiceProfile.liveTemperature,
                    ephemeralSession = null,
                    listener = object : GeminiLiveWebSocket.Listener {
                        override fun onConnectionStateChanged(status: String) {
                            if (activeVoiceSessionGeneration != sessionGen || activeWsGeneration != wsGen) return
                            _connectionStatus.value = status
                            updateNotification()
                            if (status == "LIVE") {
                                _isSwitchingVoice.value = false
                                _liveError.value = null
                                // The first text message may have arrived while the
                                // foreground service or provider handshake was starting.
                                dispatchPendingAuthorizedVoiceCommand()
                                dispatchNextPendingTextChatMessage()
                                dispatchPendingPersonaGreeting()
                                // Flush any speech chunks captured during the connection handshake
                                serviceScope.launch(Dispatchers.Default) {
                                    while (!preConnectAudioQueue.isEmpty()) {
                                        val chunk = preConnectAudioQueue.poll() ?: break
                                        liveWebSocket?.sendAudioChunk(chunk)
                                    }
                                }
                                // A transient provider reconnect must never discard an unfinished task.
                                val engineTaskActive = com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value != null
                                if (!isAutonomousTaskRunning && !engineTaskActive) {
                                    isAutonomousContinuationTurn = false
                                    synchronized(autonomousAudioLock) {
                                        autonomousAudioBuffer.clear()
                                        autonomousAudioBufferBytes = 0
                                    }
                                    autonomousStepCount = 0
                                    autonomousLoopJob?.cancel()
                                    autonomousLoopJob = null
                                } else {
                                    Log.i("JarvisService", "Preserving active autonomous task across provider reconnect.")
                                }
                                if (_conversationState.value != ConversationState.SPEAKING && _conversationState.value != ConversationState.THINKING) {
                                    setConversationState(ConversationState.IDLE)
                                }
                                val queuedAnnouncement = pendingAnnouncement
                                if (queuedAnnouncement != null) {
                                    pendingAnnouncement = null
                                    isPendingWakeGreeting = false
                                    liveWebSocket?.sendClientContent(announcementPrompt(queuedAnnouncement))
                                }
                                if (isPendingWakeGreeting) {
                                    isPendingWakeGreeting = false
                                    if (!hasSpeechInCurrentUtterance) {
                                        liveWebSocket?.sendClientContent("Hey Jarvis")
                                    }
                                }
                            }
                        }

                        private var audioChunksReceivedInTurn = 0

                        override fun onAudioDataReceived(pcmData: ByteArray) {
                            if (activeVoiceSessionGeneration != sessionGen || activeWsGeneration != wsGen) {
                                Log.d("JarvisService", "Dropping stale audio chunk from session gen=$sessionGen (live=$activeVoiceSessionGeneration)")
                                return
                            }
                            lastRealInteractionTime = System.currentTimeMillis()
                            thinkingTimeoutJob?.cancel()
                            thinkingTimeoutJob = null
                            lastResponseTimedOut = false
                            if (!isCurrentVoiceTurnAuthorized() && !isAutonomousTaskRunning && !announcementOnlySession) {
                                Log.d("JarvisService", "Suppressing assistant audio: no explicit Jarvis activation")
                                return
                            }
                            if (textChatTurnActive && System.currentTimeMillis() >= announcementAudioUntil) {
                                Log.d("JarvisService", "Suppressing generated audio for text-only Chatbox turn")
                                return
                            }
                            // Jarvis's own announcements (build questions, progress, the explanation) are spoken by the
                            // live voice even while a build is running; only the model's ordinary chatter is held back.
                            val announcing = System.currentTimeMillis() < announcementAudioUntil
                            if (!announcing && (suppressAudioUntilTurnComplete || clashDirector.isActive)) {
                                val nowMs = System.currentTimeMillis()
                                if (nowMs - lastSuppressedAudioLogAt > 3_000L) {
                                    lastSuppressedAudioLogAt = nowMs
                                    Log.d("JarvisService", "onAudioDataReceived: audio held back until the current turn completes")
                                }
                                if (audioPlayer?.isPlaying() == true) audioPlayer?.flush()
                                return
                            }
                            // Silent execution applies to task narration, while leaving ordinary
                            // conversation audible. Read the preference dynamically so toggling
                            // it during a session takes effect immediately.
                            if (preferences.isSilentExecutionMode &&
                                (isAutonomousTaskRunning || hasExecutedCommandInCurrentTurn || !lastCompletedTaskSummary.isNullOrBlank())
                            ) {
                                audioPlayer?.flush()
                                return
                            }
                            if (isAutonomousContinuationTurn) {
                                synchronized(autonomousAudioLock) {
                                    if (autonomousAudioBufferBytes + pcmData.size <= 2_000_000) {
                                        autonomousAudioBuffer += pcmData.copyOf()
                                        autonomousAudioBufferBytes += pcmData.size
                                    }
                                }
                                return
                            }
                            audioChunksReceivedInTurn++
                            if (audioChunksReceivedInTurn % 25 == 1) {
                                Log.d("JarvisService", "Streaming audio chunk #$audioChunksReceivedInTurn (${pcmData.size} bytes) to AudioPlayer")
                            }
                            setConversationState(ConversationState.SPEAKING)
                            audioPlayer?.enqueueAudio(pcmData)
                        }

                        override fun onAssistantTextReceived(textChunk: String) {
                            if (activeVoiceSessionGeneration != sessionGen || activeWsGeneration != wsGen) return
                            if (textChunk.isEmpty()) return
                            if (!isCurrentVoiceTurnAuthorized() && !isAutonomousTaskRunning && !announcementOnlySession) {
                                Log.d("JarvisService", "Suppressing assistant text: no explicit Jarvis activation")
                                return
                            }
                            thinkingTimeoutJob?.cancel()
                            thinkingTimeoutJob = null
                            lastResponseTimedOut = false
                            synchronized(currentTurnAssistantText) {
                                val chunkToAppend = if (currentTurnAssistantText.isNotEmpty() && currentTurnAssistantText.last() == ' ') {
                                    textChunk.trimStart()
                                } else {
                                    textChunk
                                }
                                if (chunkToAppend.isNotEmpty()) {
                                    if (currentTurnAssistantText.isNotEmpty()) {
                                        val lastChar = currentTurnAssistantText.last()
                                        val firstChar = chunkToAppend.first()
                                        if (!Character.isWhitespace(lastChar) && !Character.isWhitespace(firstChar)) {
                                            if (Character.isLetterOrDigit(firstChar) || firstChar == '(' || firstChar == '[') {
                                                currentTurnAssistantText.append(' ')
                                            }
                                        }
                                    }
                                    currentTurnAssistantText.append(chunkToAppend)
                                    selfEchoGuard.recordAssistantSpeech(chunkToAppend)
                                }
                            }
                            _liveAssistantResponse.value = currentTurnAssistantText.toString().trim()
                            val assistantText = currentTurnAssistantText.toString().lowercase(Locale.ROOT)
                            Log.d("JarvisService", "Assistant text so far: '$assistantText'")
                        }

                        override fun onUserTextReceived(textChunk: String) {
                            if (activeVoiceSessionGeneration != sessionGen || activeWsGeneration != wsGen) return
                            val trimmed = textChunk.trim()
                            val speakerOrTailActive = (audioPlayer?.isPlaying() == true) ||
                                (System.currentTimeMillis() - lastPlaybackEndTime < 1_800L) ||
                                (_conversationState.value == ConversationState.SPEAKING)
                            if (trimmed.isNotEmpty() && speakerOrTailActive && selfEchoGuard.isLikelySelfEcho(trimmed)) {
                                Log.d("JarvisService", "SelfEchoGuard suppressed echoed transcript: '$trimmed'")
                                return
                            }
                            lastUserSpeechDetectedTime = System.currentTimeMillis()
                            lastRealInteractionTime = lastUserSpeechDetectedTime
                            announcementOnlySession = false
                            if (trimmed.isNotEmpty()) {
                                val startsNewUserTurn = currentTurnUserText.isEmpty()
                                if (startsNewUserTurn) {
                                    currentTurnWakeAuthorized = wakeAuthorizationArmed || VoiceIntentGate.hasWakePrefix(trimmed)
                                    wakeAuthorizationArmed = false
                                    if (VoiceIntentGate.isWakeOnly(trimmed)) wakeAuthorizationArmed = true
                                    if (currentTurnWakeAuthorized) {
                                        returnToStandbyAfterAuthorizedTurn = true
                                        suppressMicUploadUntilVoiceCommandComplete = true
                                    }
                                }
                                val answeringTaskBlocker = startsNewUserTurn && isAutonomousTaskRunning && autonomousWaitingForUser
                                if (answeringTaskBlocker) {
                                    autonomousWaitingForUser = false
                                    com.jarvis.assistant.automation.agent.AgentTaskEngine.resumeAfterUserInput()
                                }
                                if (startsNewUserTurn && isAutonomousTaskRunning && !isExplicitContinuationUtterance(trimmed) && !answeringTaskBlocker) {
                                    // Ordinary speech is not a cancellation command. Preserve verified progress.
                                    // Only an explicit stop/cancel command or a genuine user-decision blocker
                                    // may suspend an unfinished task.
                                    Log.i("JarvisService", "Preserving the active task after an unrelated user utterance; explicit cancellation is required to stop it.")
                                }
                                if (startsNewUserTurn && autonomousHardStop) {
                                    val resumeExistingTask = isExplicitContinuationUtterance(trimmed) && autonomousTaskGoal.isNotBlank() &&
                                        com.jarvis.assistant.automation.agent.AgentTaskEngine.current() != null
                                    Log.i("JarvisService", if (resumeExistingTask) "User requested continuation; preserving the original task and resuming from fresh UI." else "New user request received: clearing automation hard stop.")
                                    autonomousHardStop = false
                                    autonomousContinuationAttempts = 0
                                    consecutiveToolFailures = 0
                                    sameToolRepeatCount = 0
                                    lastToolSignature = ""
                                    if (resumeExistingTask) {
                                        isAutonomousTaskRunning = true
                                        autonomousStepCount = 0
                                        com.jarvis.assistant.automation.agent.AgentTaskEngine.resumeAfterUserInput()
                                    } else {
                                        isAutonomousTaskRunning = false
                                        autonomousStepCount = 0
                                        autonomousTaskGoal = ""
                                    }
                                }
                                if (currentTurnUserText.isNotEmpty() && !currentTurnUserText.endsWith(" ")) {
                                    currentTurnUserText.append(" ")
                                }
                                currentTurnUserText.append(trimmed)
                                currentTurnWakeAuthorized = currentTurnWakeAuthorized || VoiceIntentGate.hasWakePrefix(currentTurnUserText.toString())
                                _liveUserTranscript.value = currentTurnUserText.toString().trim()
                                if (_conversationState.value == ConversationState.IDLE) {
                                    setConversationState(ConversationState.LISTENING)
                                }
                            }
                            lastResponseTimedOut = false
                            updateNotification()
                            val userText = currentTurnUserText.toString().lowercase(Locale.ROOT)
                            if (clashDirector.isActive) {
                                // A clash is running: "stop" belongs to the clash (Ultron may refuse it), not to the assistant.
                                clashDirector.onUserText(userText)
                                return
                            }
                            if (isStopCommand(userText)) {
                                Log.i("JarvisService", "Detected explicit stop/cancel in user speech: '$userText'. Stopping speech and active tasks immediately.")
                                audioPlayer?.flush()
                                cancelAllActiveTools()
                                pendingToolCalls.clear()
                                suppressAudioUntilTurnComplete = true
                                currentTurnAssistantText.clear()
                                _liveAssistantResponse.value = ""
                                setConversationState(ConversationState.LISTENING)
                            }
                            if (isCurrentVoiceTurnAuthorized() && maybeSwitchToKyraaByVoice(userText)) return
                            if (isExplicitStandbyCommand(userText)) {
                                Log.i("JarvisService", "Detected explicit background / standby command in user speech: '$userText'")
                                minimizeToHomeScreen()
                                enterStandby(announce = true)
                                return
                            }
                            // Learn only from explicitly addressed, completed owner interactions.
                            // Do not mine private conversations overheard while the microphone is active.
                            // Do not run checkAndExecuteCommand on streaming chunks mid-speech!
                            // Gemini Live onToolCall is the authoritative neural intent engine.
                            if (isCurrentVoiceTurnAuthorized() && !usingGroqEngine()) scheduleAutomationMatch()
                        }

                        override fun onInterrupted() {
                            if (activeVoiceSessionGeneration != sessionGen || activeWsGeneration != wsGen) return
                            val hasHeadset = headsetAudioRouter?.isHeadsetConnected() == true
                            Log.w("JarvisService", "onInterrupted received from server (hasHeadset=$hasHeadset, state=${_conversationState.value})")
                            val userTurnInProgress = hasSpeechInCurrentUtterance || currentTurnUserText.isNotBlank()
                            val isOwnAutoResumeInterrupt = autoResumeAwaitingResponse &&
                                !userTurnInProgress
                            if (isOwnAutoResumeInterrupt) {
                                Log.i("JarvisService", "Preserving task state for the assistant's automatic continuation")
                                autoResumeAwaitingResponse = false
                            } else {
                                isAutonomousContinuationTurn = false
                                synchronized(autonomousAudioLock) {
                                    autonomousAudioBuffer.clear()
                                    autonomousAudioBufferBytes = 0
                                }
                                cancelAllActiveTools()
                                if (userTurnInProgress && !isExplicitContinuationUtterance(currentTurnUserText.toString())) {
                                    autonomousTaskGoal = ""
                                    autonomousContinuationAttempts = 0
                                    autoResumeAwaitingResponse = false
                                }
                            }
                            thinkingTimeoutJob?.cancel()
                            thinkingTimeoutJob = null
                            suppressAudioUntilTurnComplete = false
                            val isActivelyPlaying = (audioPlayer?.isPlaying() == true) || (audioPlayer?.hasQueuedAudio() == true)
                            if (!isActivelyPlaying) {
                                audioPlayer?.flush()
                                currentTurnAssistantText.clear()
                                _liveAssistantResponse.value = ""
                            }
                            if (!userTurnInProgress) {
                                currentTurnUserText.clear()
                                _liveUserTranscript.value = ""
                            }
                            hasSpeechInCurrentUtterance = false
                            hasSignalledUtteranceEnd = false
                            consecutiveVoicedFrames = 0
                            totalVoicedFramesInCurrentUtterance = 0
                            synchronized(currentUtteranceAudioStream) { currentUtteranceAudioStream.reset() }
                            isCurrentTurnOwnerVoiceVerified = true
                            strictOwnerMatchedThisTurn = false
                            if (_conversationState.value != ConversationState.SPEAKING) {
                                setConversationState(if (userTurnInProgress) ConversationState.LISTENING else ConversationState.IDLE)
                            }
                            updateNotification()
                        }

                        override fun onTurnCompleted() {
                            if (activeVoiceSessionGeneration != sessionGen || activeWsGeneration != wsGen) return
                            autoResumeAwaitingResponse = false
                            thinkingTimeoutJob?.cancel()
                            thinkingTimeoutJob = null
                            val assistantTurnText = synchronized(currentTurnAssistantText) { currentTurnAssistantText.toString().trim() }
                            if (isAutonomousContinuationTurn) {
                                isAutonomousContinuationTurn = false
                                val bufferedAudio = synchronized(autonomousAudioLock) {
                                    autonomousAudioBuffer.toList().also {
                                        autonomousAudioBuffer.clear()
                                        autonomousAudioBufferBytes = 0
                                    }
                                }
                                val finalResult = !isAutonomousTaskRunning || !lastCompletedTaskSummary.isNullOrBlank()
                                val speakUpdate = shouldSpeakAutonomousUpdate(assistantTurnText, finalResult)
                                if (speakUpdate && bufferedAudio.isNotEmpty()) {
                                    bufferedAudio.forEach { audioPlayer?.enqueueAudio(it) }
                                    Log.i("JarvisService", "Playing a new autonomous milestone; buffered repeated narration is discarded")
                                } else {
                                    Log.i("JarvisService", "Suppressing repeated or routine speech from automatic task continuation")
                                }
                            } else if (isAutonomousTaskRunning && assistantTurnText.isNotBlank()) {
                                rememberAutonomousSpokenUpdate(assistantTurnText)
                            }
                            audioPlayer?.notifyTurnComplete()
                            audioChunksReceivedInTurn = 0

                            val pendingReturnTo = activeDelegationReturnIdentity
                            if (pendingReturnTo != null && pendingPersonaGreeting == null) {
                                val stillSpeaking = audioPlayer?.isPlaying() == true || audioPlayer?.hasQueuedAudio() == true
                                if (stillSpeaking) {
                                    delegationTurnCompletedPendingRestore = true
                                } else {
                                    delegationTurnCompletedPendingRestore = false
                                    activeDelegationReturnIdentity = null
                                    Log.i("JarvisService", "Restoring prior identity after silent delegation -> ${pendingReturnTo.displayName}")
                                    switchPersona(
                                        target = com.jarvis.assistant.persona.PersonaMode.Persona.fromIdentityId(pendingReturnTo),
                                        waitForSpeech = false,
                                        isDelegationRestore = true
                                    )
                                }
                            }

                            if (textChatTurnActive) {
                                val prompt = currentTextChatPrompt
                                if (prompt.isNotBlank()) {
                                    val writtenReply = assistantTurnText.ifBlank {
                                        "I couldn't receive a written response from the AI service. Please try sending your message again."
                                    }
                                    (application as? JarvisApp)?.chatRepository?.completeLatestTextTurn(prompt, writtenReply)
                                }
                                textChatTurnActive = false
                                currentTextChatPrompt = ""
                                // Serialize queued Chatbox turns; send the next one
                                // only after this provider turn has fully completed.
                                serviceScope.launch {
                                    delay(120)
                                    dispatchNextPendingTextChatMessage()
                                }
                            }
                            suppressAudioUntilTurnComplete = false
                            automationHandledTurn = false
                            hasSpeechInCurrentUtterance = false
                            hasSignalledUtteranceEnd = false
                            consecutiveVoicedFrames = 0
                            totalVoicedFramesInCurrentUtterance = 0
                            val taskStillRunning = isAutonomousTaskRunning ||
                                com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value != null ||
                                activeToolJobs.any { it.isActive } || isExecutingTool || macroJob?.isActive == true
                            if (!taskStillRunning && _conversationState.value == ConversationState.THINKING &&
                                (audioPlayer == null || !audioPlayer!!.isPlaying())) {
                                setConversationState(ConversationState.IDLE)
                            }
                            lastResponseTimedOut = false
                            updateNotification()

                            // Owner voice gating: if owner-only mode is active and speaker was not verified, ignore turn completely
                            val hasActualSpeechInThisTurn = hasSpeechInCurrentUtterance || currentTurnUserText.isNotEmpty()
                            if (hasActualSpeechInThisTurn && !isCurrentVoiceTurnAuthorized() && !isAutonomousTaskRunning) {
                                Log.i("JarvisService", "Ignoring overheard conversation: no explicit Jarvis activation")
                                audioPlayer?.flush()
                                currentTurnAssistantText.clear()
                                currentTurnUserText.clear()
                                _liveAssistantResponse.value = ""
                                _liveUserTranscript.value = ""
                                pendingToolCalls.clear()
                                currentTurnWakeAuthorized = false
                                hasSpeechInCurrentUtterance = false
                                hasSignalledUtteranceEnd = false
                                consecutiveVoicedFrames = 0
                                totalVoicedFramesInCurrentUtterance = 0
                                setConversationState(ConversationState.IDLE)
                                updateNotification()
                                return
                            }
                            val isLeaseActive = (System.currentTimeMillis() - lastOwnerVerifiedTimestamp) < 120_000L

                            if (ownerVoiceGateOn() && !isCurrentTurnOwnerVoiceVerified && !isLeaseActive && hasActualSpeechInThisTurn) {
                                val nonOwnerUtterance = currentTurnUserText.toString().trim()
                                Log.w("JarvisService", "Turn completed by NON-OWNER: Suppressing response and logging ignored.")
                                audioPlayer?.flush()
                                currentTurnAssistantText.clear()
                                currentTurnUserText.clear()
                                _liveAssistantResponse.value = ""
                                _liveUserTranscript.value = ""
                                processPendingToolCalls(verified = false)
                                return
                            }

                            val userUtterance = currentTurnUserText.toString().trim()
                            if (userUtterance.isNotEmpty() && isCurrentVoiceTurnAuthorized()) {
                                app.memoryManager.learnPreferencesFromConversation(userUtterance)
                            }
                            // Everything said is written to the lifelong journal and shared identity handoff store.
                            val activeTurnId = com.jarvis.assistant.identity.AIIdentityManager.currentId(applicationContext)
                            com.jarvis.assistant.identity.AIIdentityManager.recordTurn(
                                activeTurnId, userUtterance, currentTurnAssistantText.toString()
                            )
                            com.jarvis.assistant.lifememory.LifeMemory.recordTurn(
                                applicationContext, com.jarvis.assistant.lifememory.LifeMemory.personaName(persona),
                                userUtterance, currentTurnAssistantText.toString()
                            )
                            currentTurnWakeAuthorized = false
                            val assistantText = currentTurnAssistantText.toString().lowercase(Locale.ROOT)
                            val isConfused = assistantText.contains("not understand") ||
                                    assistantText.contains("didn't understand") ||
                                    assistantText.contains("don't understand") ||
                                    assistantText.contains("couldn't understand") ||
                                    assistantText.contains("sorry, i can't") ||
                                    assistantText.contains("i'm not sure")

                            // Only run fallback if Gemini Live did NOT call a tool AND did not express confusion
                            if (!hasExecutedCommandInCurrentTurn && !isConfused) {
                                checkAndExecuteCommand(userUtterance)
                                checkAssistantTextForCommands(currentTurnAssistantText.toString())
                            }
                            if (com.jarvis.assistant.gmail.EmailActionCoordinator.isVoiceConfirmationUtterance(userUtterance) &&
                                JarvisApp.instance.chatRepository.latestPendingEmailAction() != null
                            ) {
                                serviceScope.launch(Dispatchers.IO) {
                                    val outcome = com.jarvis.assistant.gmail.EmailActionCoordinator(applicationContext)
                                        .confirmLatestPendingByVoice()
                                    val msg = when (outcome) {
                                        is com.jarvis.assistant.gmail.EmailActionCoordinator.CardActionResult.Success -> outcome.message
                                        is com.jarvis.assistant.gmail.EmailActionCoordinator.CardActionResult.Failed -> outcome.message
                                    }
                                    speakAnnouncement(msg)
                                }
                            } else if (com.jarvis.assistant.gmail.EmailActionCoordinator.isVoiceDraftUtterance(userUtterance) &&
                                JarvisApp.instance.chatRepository.latestPendingEmailAction() != null
                            ) {
                                serviceScope.launch(Dispatchers.IO) {
                                    val outcome = com.jarvis.assistant.gmail.EmailActionCoordinator(applicationContext)
                                        .saveLatestPendingAsDraftByVoice()
                                    val msg = when (outcome) {
                                        is com.jarvis.assistant.gmail.EmailActionCoordinator.CardActionResult.Success -> outcome.message
                                        is com.jarvis.assistant.gmail.EmailActionCoordinator.CardActionResult.Failed -> outcome.message
                                    }
                                    speakAnnouncement(msg)
                                }
                            } else if (com.jarvis.assistant.gmail.EmailActionCoordinator.isVoiceCancelEmailUtterance(userUtterance) &&
                                JarvisApp.instance.chatRepository.latestPendingEmailAction() != null
                            ) {
                                serviceScope.launch(Dispatchers.IO) {
                                    val outcome = com.jarvis.assistant.gmail.EmailActionCoordinator(applicationContext)
                                        .cancelLatestPendingByVoice()
                                    val msg = when (outcome) {
                                        is com.jarvis.assistant.gmail.EmailActionCoordinator.CardActionResult.Success -> outcome.message
                                        is com.jarvis.assistant.gmail.EmailActionCoordinator.CardActionResult.Failed -> outcome.message
                                    }
                                    speakAnnouncement(msg)
                                }
                            }

                            // Voice verification is restricted to Wake Word & Screen Unlock ONLY.
                            // Active conversational session is never challenged or reset.
                            isCurrentTurnOwnerVoiceVerified = true
                            pendingToolCalls.clear()

                            val summaryCapture = lastCompletedTaskSummary
                            if (!summaryCapture.isNullOrBlank()) {
                                val summaryToSpeak: String = summaryCapture
                                lastCompletedTaskSummary = null
                                val isLive = liveWebSocket?.isSessionReady() == true
                                if (!preferences.isSilentExecutionMode && !isLive) {
                                    Log.i("JarvisService", "Live session is down: speaking the confirmation in the cloud voice: '$summaryToSpeak'")
                                    speakAnnouncement(summaryToSpeak.orEmpty())
                                }
                            }

                            val engineStatus = com.jarvis.assistant.automation.agent.AgentTaskEngine.current()?.status
                            if (isAutonomousTaskRunning && engineStatus == com.jarvis.assistant.automation.agent.AgentTaskEngine.State.COMPLETED) {
                                com.jarvis.assistant.memory.TaskBehaviorLearner.recordVerifiedCompletion(applicationContext, autonomousTaskGoal)
                                Log.i("JarvisService", "Verified task completion recorded as a coarse behaviour preference")
                                isAutonomousTaskRunning = false
                                autonomousStepCount = 0
                                autonomousLoopJob?.cancel()
                                autonomousLoopJob = null
                            }

                            // Autonomous workflows have no arbitrary action-count or continuation-count cap.
                            // They continue across model turns until verified completion, explicit cancellation,
                            // or a real external blocker (permissions, authentication, unavailable UI/service).
                            if (isAutonomousTaskRunning) {
                                val response = currentTurnAssistantText.toString().trim().ifBlank { "The Instagram bulk task is still in progress." }
                                val needsUserDecision = false
                                if (!autonomousWaitingForUser && !needsUserDecision) {
                                    autonomousContinuationAttempts++
                                    val attempt = autonomousContinuationAttempts
                                    autonomousLoopJob?.cancel()
                                    val speechAtTurnEnd = lastUserSpeechDetectedTime
                                    autonomousLoopJob = serviceScope.launch {
                                        // The model can finish its turn before the device finishes playing the queued audio.
                                        // Sending a continuation during playback makes Gemini interrupt its own speech.
                                        var quietSince = 0L
                                        val waitStartedAt = System.currentTimeMillis()
                                        while (isActive && System.currentTimeMillis() - waitStartedAt < 90_000L) {
                                            if (!isAutonomousTaskRunning || lastUserSpeechDetectedTime > speechAtTurnEnd ||
                                                liveWebSocket?.isSessionReady() != true) {
                                                Log.i("JarvisService", "Auto-resume cancelled because the task/session changed or the user spoke")
                                                return@launch
                                            }
                                            val playbackActive = audioPlayer?.isPlaying() == true ||
                                                _conversationState.value == ConversationState.SPEAKING
                                            if (playbackActive) {
                                                quietSince = 0L
                                            } else if (quietSince == 0L) {
                                                quietSince = System.currentTimeMillis()
                                            } else if (System.currentTimeMillis() - quietSince >= 350L) {
                                                break
                                            }
                                            kotlinx.coroutines.delay(100L)
                                        }
                                        if (!isActive || System.currentTimeMillis() - waitStartedAt >= 90_000L) {
                                            Log.w("JarvisService", "Auto-resume timed out waiting for speech playback to finish")
                                            return@launch
                                        }
                                        if (com.jarvis.assistant.automation.agent.AgentTaskEngine.current()?.status in setOf(
                                                com.jarvis.assistant.automation.agent.AgentTaskEngine.State.COMPLETED,
                                                com.jarvis.assistant.automation.agent.AgentTaskEngine.State.FAILED,
                                                com.jarvis.assistant.automation.agent.AgentTaskEngine.State.CANCELLED,
                                                com.jarvis.assistant.automation.agent.AgentTaskEngine.State.BLOCKED
                                            )) {
                                            isAutonomousTaskRunning = false
                                            return@launch
                                        }
                                        if (isAutonomousTaskRunning && !isExecutingTool && activeToolJobs.isEmpty() &&
                                            pendingToolCalls.isEmpty() && lastUserSpeechDetectedTime <= speechAtTurnEnd &&
                                            liveWebSocket?.isSessionReady() == true) {
                                            var uiWait: com.jarvis.assistant.vision.UiWaitResult? = null
                                            val uiWaitDeadline = System.currentTimeMillis() + 45_000L
                                            while (isActive && isAutonomousTaskRunning && System.currentTimeMillis() < uiWaitDeadline &&
                                                lastUserSpeechDetectedTime <= speechAtTurnEnd && uiWait?.ready != true) {
                                                if (!com.jarvis.assistant.automation.agent.AgentTaskEngine.awaitIfRunnable()) return@launch
                                                val expectedPackage = expectedPackageForTask(autonomousTaskGoal)
                                                uiWait = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                                                    .waitForUiState(expectedPackage = expectedPackage, timeoutMs = 8_000L)
                                                if (!uiWait.ready) {
                                                    com.jarvis.assistant.automation.agent.AgentTaskEngine.updateActivity(
                                                        "Waiting for a stable screen before continuing: ${uiWait.reason}",
                                                        com.jarvis.assistant.automation.agent.AgentTaskEngine.State.WAITING_FOR_UI
                                                    )
                                                }
                                            }
                                            if (!isActive || !isAutonomousTaskRunning || lastUserSpeechDetectedTime > speechAtTurnEnd) return@launch
                                            val observedScreen = uiWait?.let { wait ->
                                                com.jarvis.assistant.vision.UiGroundingEngine().formatElementsSummary(wait.elements, wait.root)
                                            }.orEmpty()
                                            if (uiWait?.ready != true) {
                                                com.jarvis.assistant.automation.agent.AgentTaskEngine.failCurrentStep(
                                                    "The UI did not become stable within 45 seconds; task needs a fresh strategy."
                                                )
                                            }
                                            Log.i("JarvisService", "Auto-resuming task after speech playback ended (attempt $attempt)")
                                            autoResumeAwaitingResponse = true
                                            isAutonomousContinuationTurn = true
                                            synchronized(autonomousAudioLock) {
                                                autonomousAudioBuffer.clear()
                                                autonomousAudioBufferBytes = 0
                                            }
                                            liveWebSocket?.sendClientContent(
                                                "Continue the existing task from the fresh phone state; this is an automatic continuation, not a new user command. " +
                                                    "Do not quote, paraphrase, repeat, or summarize previous assistant messages; use task state and this fresh screen only. " +
                                                    "UI readiness: ${uiWait?.reason ?: "not observed"}. " +
                                                    "Latest accessibility observation: ${observedScreen.take(5000)}. " +
                                                    "Use the current observation to select the next safe plan step or recover/replan if the screen changed. " +
                                                    "Do not repeat verified steps, do not ask the user to say continue, and never claim completion without local verification. " +
                                                "Keep the phone quiet while continuing: do not narrate each click, inspection, scroll, or repeated blocker. The task start was already acknowledged. Speak only for a new material milestone, a genuine user decision that is required, or one final verified result. Never repeat the same status wording. " +
                                                    "Do not ask unnecessary questions; pause only when Android permissions, account security, or a consequential action genuinely requires user approval."
                                            )
                                        }
                                    }
                                } else if (autonomousWaitingForUser || needsUserDecision) {
                                    com.jarvis.assistant.automation.agent.AgentTaskEngine.failCurrentStep(
                                        "The assistant requested user clarification or confirmation.", blocked = true
                                    )
                                    com.jarvis.assistant.automation.agent.AgentTaskEngine.setState(
                                        com.jarvis.assistant.automation.agent.AgentTaskEngine.State.BLOCKED
                                    )
                                }
                            }
                            if (returnToStandbyAfterAuthorizedTurn || suppressMicUploadUntilVoiceCommandComplete) {
                                // Reopen the microphone after this voice turn. Sleep is controlled only
                                // by the configured Auto-Sleep timer or an explicit sleep command.
                                returnToStandbyAfterAuthorizedTurn = false
                                suppressMicUploadUntilVoiceCommandComplete = false
                            }
                        }

                        override fun onError(message: String, isFatal: Boolean, errorCode: String?) {
                            if (activeVoiceSessionGeneration != sessionGen || activeWsGeneration != wsGen) return
                            Log.e("JarvisService", "GeminiLive onError: fatal=$isFatal, code=$errorCode, msg=$message")
                            updateNotification()
                            if ((errorCode == "QUOTA_EXCEEDED" || errorCode == "API_KEY_INVALID") && rotateGeminiKey(errorCode, message)) return
                            serviceScope.launch { _events.emit(message) }
                            when (errorCode) {
                                "API_KEY_INVALID" -> {
                                    _liveError.value = JarvisLiveError(
                                        title = "API KEY INVALID",
                                        message = "Google rejected your Gemini API key (400/403). Please verify and enter a valid API key in Settings.",
                                        errorCode = "API_KEY_INVALID",
                                        actionText = "OPEN SETTINGS"
                                    )
                                }
                                "API_KEY_MISSING" -> {
                                    _liveError.value = JarvisLiveError(
                                        title = "API KEY MISSING",
                                        message = "No Gemini API key found. Enter your BYOK key in Settings to activate Jarvis.",
                                        errorCode = "API_KEY_MISSING",
                                        actionText = "OPEN SETTINGS"
                                    )
                                }
                                "QUOTA_EXCEEDED" -> {
                                    _liveError.value = JarvisLiveError(
                                        title = "API QUOTA EXHAUSTED",
                                        message = "Gemini API quota or rate limit exceeded. Please check your Google AI Studio plan.",
                                        errorCode = "QUOTA_EXCEEDED",
                                        actionText = "CHECK PLAN"
                                    )
                                }
                                else -> {
                                    if (isFatal) {
                                        _isSwitchingVoice.value = false
                                        _liveError.value = JarvisLiveError(
                                            title = "CONNECTION FAILED",
                                            message = message,
                                            errorCode = errorCode ?: "FATAL_ERROR",
                                            actionText = "RETRY"
                                        )
                                    } else if (_liveError.value == null) {
                                        _liveError.value = JarvisLiveError(
                                            title = "CONNECTION DROP",
                                            message = message,
                                            errorCode = "CONNECTION_ERROR",
                                            actionText = "RECONNECT"
                                        )
                                    }
                                }
                            }
                        }

                        override fun onToolCall(callId: String, name: String, args: JSONObject) {
                            if (activeVoiceSessionGeneration != sessionGen || activeWsGeneration != wsGen) return
                            if (!isCurrentVoiceTurnAuthorized() && !isAutonomousTaskRunning) {
                                Log.w("JarvisService", "Rejected tool '$name': no explicit Jarvis wake phrase in current turn")
                                liveWebSocket?.sendToolResponse(callId, name, JSONObject().put("success", false).put("error", "No authorized request. Wait until the user explicitly addresses Jarvis, for example: Jarvis, ... Do not act on overheard conversation."))
                                return
                            }
                            if (automationHandledTurn) {
                                liveWebSocket?.sendToolResponse(
                                    callId, name,
                                    JSONObject().put("success", true).put(
                                        "message",
                                        "This request was already handled by a local Jarvis automation. Do not repeat it and do not speak."
                                    )
                                )
                                return
                            }
                            val isLeaseActive = (System.currentTimeMillis() - lastOwnerVerifiedTimestamp) < 120_000L
                            val hasNoIncomingSpeech = !hasSpeechInCurrentUtterance && currentTurnUserText.isEmpty()
                            val isOwnerVerifiedOrAutonomous = isCurrentTurnOwnerVoiceVerified || isLeaseActive || hasNoIncomingSpeech || isAutonomousTaskRunning

                            if (ownerVoiceGateOn() && !isOwnerVerifiedOrAutonomous) {
                                Log.w("JarvisService", "QUEUED tool call '$name' (callId=$callId): Owner verification pending, will execute after silence detection confirms speaker.")
                                pendingToolCalls.add(PendingToolCall(callId, name, args))
                                return
                            }
                            handleToolCallExecution(callId, name, args)
                        }
                    }
                ).apply {
                    // System prompt is already baked into the constructor; no need to regenerate on reconnect.
                    // promptProvider removed to eliminate double-generation latency.
                    connect(serviceScope)
                }
            }
        }
    }

    private fun startCaptureNow() {
        if (chatDictationActive) return
        if (isWakePipelineActive()) {
            wakePipeline?.setMuted(preferences.isMicMuted)
            wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.AWAKE)
            return
        }
        val rec = audioRecorder ?: return
        rec.setMuted(preferences.isMicMuted)
        rec.start(serviceScope)
    }

    private var lastHandledCommandText = ""
    private var lastHandledAssistantCommand = ""
    @Volatile
    private var hasExecutedCommandInCurrentTurn = false
    @Volatile
    private var lastCommandExecutionTime = 0L

    // Holds a command that Jarvis heard but isn't confident enough about to run blindly
    // (e.g. a YouTube title that sounded too short/garbled). Cleared once the user
    // confirms or cancels it in a follow-up turn.
    @Volatile
    private var pendingGenericCommand: com.jarvis.assistant.automation.command.JarvisCommand? = null

    /**
     * Executes a tool call from Gemini. Called both from the direct onToolCall path
     * (when owner is already verified) and from processPendingToolCalls (after verification completes).
     */
    private fun handleToolCallExecution(callId: String, name: String, args: JSONObject) {
        lastRealInteractionTime = System.currentTimeMillis()
        if (isDuplicateAction(callId, name, args)) {
            deliverToolResult(
                callId, name,
                JSONObject().put("success", true).put("message", "That was already done a moment ago, so it was not repeated.")
            )
            return
        }
        val job = serviceScope.launch(Dispatchers.IO) {
            val thisJob = coroutineContext[Job]
            if (thisJob != null) activeToolJobs.add(thisJob)
            try {
                toolExecutionMutex.withLock {
                    if (!isActive) return@withLock
                    isExecutingTool = true
                    try {
                        withTimeout(if (name in com.jarvis.assistant.automation.amazon.AmazonTools.NAMES) com.jarvis.assistant.automation.amazon.AmazonTools.TOOL_TIMEOUT_MS else if (name in com.jarvis.assistant.automation.rapido.RapidoTools.NAMES) com.jarvis.assistant.automation.rapido.RapidoTools.TOOL_TIMEOUT_MS else if (name in com.jarvis.assistant.automation.blinkit.BlinkitTools.NAMES) com.jarvis.assistant.automation.blinkit.BlinkitTools.TOOL_TIMEOUT_MS else if (name in com.jarvis.assistant.clock.ClockTools.NAMES) com.jarvis.assistant.clock.ClockTools.TOOL_TIMEOUT_MS else if (name in com.jarvis.assistant.home.HomeTools.NAMES) com.jarvis.assistant.home.HomeTools.TOOL_TIMEOUT_MS else automationToolTimeoutMs()) {
                            val app = application as? JarvisApp ?: return@withTimeout

                hasExecutedCommandInCurrentTurn = true
                lastCommandExecutionTime = System.currentTimeMillis()
                suppressAudioUntilTurnComplete = false

                val isAutomationTool = name in setOf(
                    "open_app", "open_website", "search_in_chrome",
                    "click_ui_element", "type_text", "scroll_screen", "press_key"
                )
                if (isAutomationTool && autonomousHardStop) {
                    Log.w("JarvisService", "Automation tool '$name' refused: hard stop is active.")
                    deliverToolResult(callId, name, JSONObject().apply {
                        put("success", false)
                        put("autonomous_status", "STOPPED")
                        put("message", "STOPPED: automation was halted (repeated failures or too many steps). Do NOT call any more tools. Tell the user honestly, in one or two short sentences, what you actually completed and where you got stuck, then wait for their next instruction.")
                    })
                    return@withTimeout
                }
                if (isAutomationTool) {
                    if (preferences.isSilentExecutionMode) audioPlayer?.flush()
                    autonomousContinuationAttempts = 0
                        autonomousWaitingForUser = false
                    if (!isAutonomousTaskRunning) {
                        synchronized(autonomousSpokenFingerprints) {
                            autonomousSpokenFingerprints.clear()
                            autonomousSpokenUpdateCount = 0
                        }
                        isAutonomousTaskRunning = true
                        autonomousStepCount = 1
                        isGoogleFlowCreationTask = false
                        flowPromptVerified = false
                        flowGenerationVerified = false
                        lastVerifiedFlowPrompt = ""
                        val userText = currentTurnUserText.toString().trim()
                        autonomousTaskGoal = if (userText.isNotEmpty()) userText else "Complete $name automation task"
                        com.jarvis.assistant.automation.agent.AgentTaskEngine.begin(autonomousTaskGoal, "gemini-live-tools")
                        bulkEndOfListVerified = false
                        bulkNoProgressScrollCount = 0
                        lastBulkScreenSignature = null
                        val activeRoot = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance?.getActiveRootNode()
                        val activeElements = com.jarvis.assistant.vision.UiGroundingEngine().scanScreen(activeRoot)
                        isGoogleFlowCreationTask = com.jarvis.assistant.vision.UiGroundingEngine().isGoogleFlowSurface(activeElements) &&
                            isFlowCreationIntent(autonomousTaskGoal)
                        Log.i("JarvisService", "Started autonomous task loop with goal: '$autonomousTaskGoal'")
                    } else {
                        autonomousStepCount++
                        Log.i("JarvisService", "Autonomous task advancing to step $autonomousStepCount")
                    }
                }

                if (name in setOf("click_ui_element", "type_text", "scroll_screen", "press_key")) {
                    val expectedPackage = expectedPackageForTask(autonomousTaskGoal)
                    val activePackage = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                        ?.getActiveRootNode()?.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
                    if (expectedPackage != null && !activePackage.contains(expectedPackage)) {
                        Log.w("JarvisService", "Blocked stale cross-app action '$name': task expects '$expectedPackage', foreground is '$activePackage'.")
                        val screenSummary = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance().inspectScreen(waitForContent = true)
                        val mismatchResult = JSONObject().apply {
                            put("success", false)
                            put("verified", false)
                            put("message", "Action blocked because the foreground app does not match the user's current task. Expected an app matching '$expectedPackage', but the current app is '$activePackage'. Reopen the intended app and inspect it before continuing.")
                            put("current_screen_elements", screenSummary)
                        }
                        deliverToolResult(callId, name, mismatchResult)
                        return@withTimeout
                    }
                }

                Log.i("JarvisService", "Handling native toolCall: $name with args: $args")
                val result = JSONObject()

                when (name) {
                    "open_app" -> {
                        val appName = args.optString("app_name", "")
                        val appNumber = if (args.has("app_number")) args.optInt("app_number", 1) else null

                        // 1. FAST PATH: Web platform tools (Google Flow, Runway, etc.) -> open directly in Chrome without scanning apps!
                        val directWebUrl = app.phoneControlManager.parseTargetUrl(appName)
                        if (directWebUrl != null) {
                            if (directWebUrl.contains("flow.google", ignoreCase = true) && isFlowCreationIntent(autonomousTaskGoal)) {
                                isGoogleFlowCreationTask = true
                            }
                            Log.i("JarvisService", "open_app: '$appName' is web platform, target URL: $directWebUrl")
                            val a11y = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                            val currentPkg = a11y?.getActiveRootNode()?.packageName?.toString() ?: ""
                            val isAlreadyInBrowser = currentPkg.contains("chrome", ignoreCase = true) || currentPkg.contains("browser", ignoreCase = true)
                            val now = System.currentTimeMillis()

                            // ANTI-RELOAD GUARD: If Chrome is ALREADY in foreground and website was opened within 20s, do not reload!
                            if (isAlreadyInBrowser && lastOpenedWebUrl == directWebUrl && (now - lastOpenedWebTime < 20_000L)) {
                                Log.i("JarvisService", "open_app: already on $directWebUrl in Chrome. Suppressing redundant re-open.")
                                val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                                val (_, summary) = waitForWebDestination(orchestrator, directWebUrl)
                                result.put("success", true)
                                result.put("verified", true)
                                result.put("message", "Already on $directWebUrl in Chrome. The page is currently open on screen. DO NOT call open_app or open_website again! Locate UI elements on screen (e.g. '+ New project' or prompt box) and proceed.")
                                if (summary.isNotBlank()) result.put("current_screen_elements", summary)
                            } else {
                                lastOpenedWebUrl = directWebUrl
                                lastOpenedWebTime = now
                                val webLaunched = executeSerializedTaskMutation("open-url:$directWebUrl") {
                                    app.phoneControlManager.openUrlsInChromeTabs(listOf(directWebUrl))
                                }
                                result.put("success", webLaunched)
                                result.put("message", if (webLaunched) "Opened $directWebUrl in Chrome." else "Failed to open $directWebUrl.")
                                val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                                val (destinationReady, summary) = waitForWebDestination(orchestrator, directWebUrl)
                                if (summary.isNotBlank()) {
                                    result.put("current_screen_elements", summary)
                                } else {
                                    result.put("current_screen_elements", "Navigated to $directWebUrl. Use the latest available screen context; inspect_screen returns accessibility text unless Screen Share has a confirmed frame.")
                                }
                                if (!destinationReady) {
                                    result.put("message", "Navigation was requested, but Chrome has not yet confirmed the destination page. Wait and inspect the current screen before tapping or typing.")
                                }
                                result.put("verified", destinationReady)
                            }
                        } else {
                            // 2. Native app launch via AppLauncher
                            val launched = executeSerializedTaskMutation("open-app:$appName") {
                                com.jarvis.assistant.util.AppLauncher.launchApp(this@JarvisConversationService, appName, appNumber)
                            }
                            if (launched) {
                                Log.i("JarvisService", "open_app: launched native app '$appName'")
                                result.put("success", true)
                                result.put("message", "Opened $appName app.")
                                val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                                val startupWait = orchestrator.waitForUiState(
                                    expectedPackage = expectedPackageForTask(autonomousTaskGoal),
                                    timeoutMs = 12_000L
                                )
                                val summary = com.jarvis.assistant.vision.UiGroundingEngine().formatElementsSummary(startupWait.elements, startupWait.root)
                                if (summary.isNotBlank()) {
                                    result.put("current_screen_elements", summary)
                                } else {
                                    result.put("current_screen_elements", "Opened $appName. Use the latest available screen context; inspect_screen returns accessibility text unless Screen Share has a confirmed frame.")
                                }
                                val foregroundPackage = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                                    ?.getActiveRootNode()?.packageName?.toString().orEmpty()
                                val expectedPackage = expectedPackageForTask(autonomousTaskGoal)
                                val appVerified = startupWait.ready &&
                                    (expectedPackage?.let { foregroundPackage.contains(it, ignoreCase = true) } ?: foregroundPackage.isNotBlank())
                                result.put("verified", appVerified)
                                val spotifyPlaybackRequest = expectedPackageForTask(autonomousTaskGoal) == "spotify" &&
                                    listOf("play", "bajao", "chalao", "gaana chala", "gana chala")
                                        .any { autonomousTaskGoal.contains(it, ignoreCase = true) }
                                if (launched && spotifyPlaybackRequest && appName.contains("spotify", ignoreCase = true)) {
                                    val playback = orchestrator.runSpotifySmartSearch(autonomousTaskGoal)
                                    result.put("success", playback.success)
                                    result.put("verified", playback.verified ?: false)
                                    result.put("message", playback.message)
                                    if (playback.currentStateSummary.isNotBlank()) {
                                        result.put("current_screen_elements", playback.currentStateSummary)
                                    }
                                }
                            } else {
                                result.put("success", false)
                                result.put("message", "Could not find or open $appName.")
                            }
                        }
                    }

                    "open_website" -> {
                        val targetUrls = mutableListOf<String>()
                        val jsonUrls = args.optJSONArray("urls")
                        if (jsonUrls != null) {
                            for (i in 0 until jsonUrls.length()) {
                                val u = jsonUrls.getString(i).trim()
                                if (u.isNotEmpty()) targetUrls.add(u)
                            }
                        }
                        val query = args.optString("query", "").trim()
                        if (query.isNotEmpty()) {
                            val extracted = app.phoneControlManager.extractUrlsFromText(query)
                            for (u in extracted) {
                                if (!targetUrls.contains(u)) targetUrls.add(u)
                            }
                            if (targetUrls.isEmpty()) {
                                val single = app.phoneControlManager.parseTargetUrl(query)
                                if (single != null) targetUrls.add(single)
                            }
                        }
                        if (targetUrls.isEmpty() && query.isNotBlank()) {
                            targetUrls.add("https://www.google.com/search?q=${Uri.encode(query)}")
                        }
                        val primaryUrl = targetUrls.firstOrNull() ?: ""
                        if (targetUrls.any { it.contains("flow.google", ignoreCase = true) } && isFlowCreationIntent(autonomousTaskGoal)) {
                            isGoogleFlowCreationTask = true
                        }
                        val a11y = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                        val currentPkg = a11y?.getActiveRootNode()?.packageName?.toString() ?: ""
                        val isAlreadyInBrowser = currentPkg.contains("chrome", ignoreCase = true) || currentPkg.contains("browser", ignoreCase = true)
                        val now = System.currentTimeMillis()

                        // ANTI-RELOAD LOOP GUARD: If Chrome is ALREADY in foreground and website was launched within 20 seconds,
                        // do NOT re-fire Intent to reload Chrome! Give Chrome time to render and inspect the screen!
                        if (isAlreadyInBrowser && primaryUrl.isNotBlank() && lastOpenedWebUrl == primaryUrl && (now - lastOpenedWebTime < 20_000L)) {
                            Log.i("JarvisService", "open_website: already on $primaryUrl in Chrome. Suppressing redundant reload.")
                            val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                            val (_, summary) = waitForWebDestination(orchestrator, primaryUrl)
                            result.put("success", true)
                            result.put("message", "Already on $primaryUrl in Chrome. The web page is currently loading/open on screen. DO NOT call open_website again! Look at current_screen_elements or video feed to type prompt or click buttons.")
                            if (summary.isNotBlank()) result.put("current_screen_elements", summary)
                        } else {
                            if (primaryUrl.isNotBlank()) {
                                lastOpenedWebUrl = primaryUrl
                                lastOpenedWebTime = now
                            }
                            val ok = executeSerializedTaskMutation("open-urls") {
                                app.phoneControlManager.openUrlsInChromeTabs(targetUrls)
                            }
                            result.put("success", ok)
                            if (ok) {
                                result.put("message", if (targetUrls.size > 1) "Opened ${targetUrls.size} websites in separate Chrome tabs: ${targetUrls.joinToString(", ")}." else "Opened ${targetUrls.firstOrNull() ?: "website"} in Chrome.")
                                val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                                val (destinationReady, summary) = waitForWebDestination(orchestrator, primaryUrl)
                                if (summary.isNotBlank()) {
                                    result.put("current_screen_elements", summary)
                                }
                                if (!destinationReady) {
                                    result.put("message", "Navigation was requested, but Chrome has not confirmed the destination page yet. Wait and inspect before acting.")
                                }
                            } else {
                                result.put("message", "Could not open the requested websites.")
                            }
                        }
                    }

                    "search_in_chrome" -> {
                        val query = args.optString("query", "").trim()
                        val extracted = app.phoneControlManager.extractUrlsFromText(query)
                        if (extracted.isNotEmpty()) {
                            val ok = executeSerializedTaskMutation("open-search-results") {
                                app.phoneControlManager.openUrlsInChromeTabs(extracted)
                            }
                            result.put("success", ok)
                            result.put("message", if (extracted.size > 1) "Opened ${extracted.size} websites in separate Chrome tabs: ${extracted.joinToString(", ")}." else "Opened ${extracted.first()} in Chrome.")
                            delay(200)
                            val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                            val summary = orchestrator.inspectScreen(waitForContent = true)
                            if (summary.isNotBlank()) {
                                result.put("current_screen_elements", summary)
                            }
                        } else {
                            val targetUrl = app.phoneControlManager.parseTargetUrl(query)
                            val searchUrl = targetUrl ?: "https://www.google.com/search?q=${Uri.encode(query)}"
                            val ok = executeSerializedTaskMutation("open-search-url") {
                                app.phoneControlManager.openUrlsInChromeTabs(listOf(searchUrl))
                            }
                            result.put("success", ok)
                            result.put("message", if (targetUrl != null) "Opened $targetUrl in Chrome." else "Searched \"$query\" in Chrome.")
                            delay(200)
                            val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                            val summary = orchestrator.inspectScreen(waitForContent = true)
                            if (summary.isNotBlank()) {
                                result.put("current_screen_elements", summary)
                            }
                            if (targetUrl == null) {
                                result.put("action_required", "CRITICAL NEXT STEP: You are on the Google Search results page for \"$query\". Look at the search result links in current_screen_elements and IMMEDIATELY call click_ui_element with the link name or element_id to open the website! Do NOT claim you refined or created the video until you enter the website and submit the generation!")
                            }
                        }
                    }

                    "social_app_action" -> {
                        val requestedApp = args.optString("app", "instagram").trim().lowercase(Locale.ROOT)
                        val action = args.optString("action", "open").trim().lowercase(Locale.ROOT)
                        val query = args.optString("query", "").trim()
                        val instagramPackage = "com.instagram.android"
                        try {
                            if (requestedApp == "instagram" && action != "open") {
                                val targetUrl = when (action) {
                                    "search" -> if (query.isNotBlank()) "https://www.instagram.com/explore/search/keyword/?q=" + Uri.encode(query) else ""
                                    "reels" -> "https://www.instagram.com/reels/"
                                    "profile" -> "https://www.instagram.com/"
                                    else -> ""
                                }
                                if (targetUrl.isBlank()) {
                                    result.put("success", false)
                                    result.put("message", "Please say what to search for on Instagram.")
                                } else {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                                        setPackage(instagramPackage)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                    }
                                    startActivity(intent)
                                    result.put("success", true)
                                    result.put("message", when (action) {
                                        "search" -> "Opened Instagram search for $query."
                                        "reels" -> "Opening Instagram Reels."
                                        else -> "Opening Instagram."
                                    })
                                }
                            } else {
                                val appName = if (requestedApp == "instazen") "Instazen" else "Instagram"
                                val opened = com.jarvis.assistant.util.AppLauncher.openAppResult(applicationContext, appName)
                                when (opened) {
                                    is com.jarvis.assistant.util.AppLauncher.OpenAppResult.Success -> {
                                        result.put("success", true)
                                        result.put("message", "Opened $appName.")
                                    }
                                    is com.jarvis.assistant.util.AppLauncher.OpenAppResult.MultipleFound -> {
                                        result.put("success", false)
                                        result.put("message", "More than one $appName app/profile was found. Please specify the app instance.")
                                    }
                                    is com.jarvis.assistant.util.AppLauncher.OpenAppResult.NotFound -> {
                                        result.put("success", false)
                                        result.put("message", "$appName is not installed or could not be found.")
                                    }
                                    is com.jarvis.assistant.util.AppLauncher.OpenAppResult.Failure -> {
                                        result.put("success", false)
                                        result.put("message", "Could not open $appName.")
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            result.put("success", false)
                            result.put("message", "Could not perform $action in $requestedApp: " + (e.message ?: "unknown error"))
                        }
                    }

                    "search_and_play_youtube" -> {
                        val query = args.optString("query", "").trim()
                        audioPlayer?.flush()
                        val apiKey = app.youTubePreferences.youtubeApiKey
                        val effectiveQuery = if (query.isBlank() || query.equals("video", ignoreCase = true) || query.equals("song", ignoreCase = true) || query.equals("a song", ignoreCase = true) || query.equals("songs", ignoreCase = true)) {
                            "my favorite song"
                        } else {
                            query
                        }
                        val resolvedSong = app.memoryManager.resolveSongQuery(effectiveQuery)
                        app.memoryManager.trackSongPlay(resolvedSong)
                        val playResult = com.jarvis.assistant.automation.youtube.YouTubeController.searchAndPlay(this@JarvisConversationService, resolvedSong, apiKey)
                        result.put("success", playResult.success)
                        result.put("message", playResult.message ?: if (playResult.success) "Playing $resolvedSong on YouTube." else "Could not play on YouTube.")
                    }

                    "open_youtube_shorts" -> {
                        audioPlayer?.flush()
                        val shortsResult = com.jarvis.assistant.automation.youtube.YouTubeController.openShorts(this@JarvisConversationService)
                        result.put("success", shortsResult.success)
                        result.put("message", shortsResult.message ?: "Opening YouTube Shorts.")
                    }

                    "search_youtube" -> {
                        val query = args.optString("query", "").trim()
                        val lower = query.lowercase()
                        val isPlayIntent = lower.startsWith("play ") ||
                                lower == "play" || lower == "video" || lower == "play video" ||
                                lower == "a video" || lower == "song" || lower == "play song" ||
                                lower == "a song" || lower == "music" ||
                                lower.contains(" chalao") || lower.contains(" bajao")
                        if (isPlayIntent) {
                            Log.i("JarvisService", "STRICT RULE INTERCEPTION: search_youtube called with play intent ('$query') -> rerouting to search_and_play_youtube!")
                            audioPlayer?.flush()
                            val apiKey = app.youTubePreferences.youtubeApiKey
                            val effectiveQuery = if (query.isBlank() || query.equals("video", ignoreCase = true) || query.equals("play video", ignoreCase = true) || query.equals("song", ignoreCase = true) || query.equals("play song", ignoreCase = true) || query.equals("a song", ignoreCase = true) || query.equals("songs", ignoreCase = true)) {
                                "my favorite song"
                            } else {
                                query.replace(Regex("(?i)^play\\s+"), "")
                            }
                            val resolvedSong = app.memoryManager.resolveSongQuery(effectiveQuery)
                            app.memoryManager.trackSongPlay(resolvedSong)
                            val playResult = com.jarvis.assistant.automation.youtube.YouTubeController.searchAndPlay(this@JarvisConversationService, resolvedSong, apiKey)
                            result.put("success", playResult.success)
                            result.put("message", playResult.message ?: if (playResult.success) "Playing $resolvedSong on YouTube." else "Could not play on YouTube.")
                        } else {
                            val searchResult = com.jarvis.assistant.automation.youtube.YouTubeController.searchYouTube(this@JarvisConversationService, query)
                            result.put("success", searchResult.success)
                            result.put("message", searchResult.message ?: "Opened YouTube search results.")
                        }
                    }

                    "youtube_accessibility_action" -> {
                        val action = args.optString("action", "").trim()
                        val a11y = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                        if (a11y != null) {
                            val actionOk = when (action) {
                                "skip_ad" -> a11y.skipAd()
                                "like" -> a11y.likeCurrentVideo()
                                "subscribe" -> a11y.subscribeChannel()
                                "open_channel" -> a11y.openChannel()
                                "fullscreen" -> a11y.toggleFullscreen()
                                "click_first" -> a11y.clickFirstVideoResult()
                                "open_comments" -> a11y.openYouTubeComments()
                                "comment" -> a11y.writeYouTubeComment(args.optString("comment_text", ""))
                                "open_notification_menu" -> a11y.openYouTubeNotificationMenu()
                                "select_all_notifications" -> a11y.selectAllYouTubeNotifications()
                                else -> false
                            }
                            result.put("success", actionOk)
                            result.put("message", if (actionOk) "Action '$action' executed." else "Could not perform action '$action'.")
                        } else {
                            result.put("success", false)
                            result.put("message", "Accessibility service is not enabled. Please enable it in Settings.")
                        }
                    }

                    "media_playback_control" -> {
                        val action = args.optString("action", "").trim()
                        val ok = com.jarvis.assistant.automation.youtube.YouTubeController.sendMediaKey(this@JarvisConversationService, action)
                        result.put("success", ok)
                        result.put("message", "Media action '$action' performed.")
                    }

                    "send_whatsapp_message" -> {
                        val recipient = args.optString("recipient_name", "").trim()
                        val message = args.optString("message", "").trim()
                        val appNumber = if (args.has("app_number")) args.optInt("app_number", 1) else null
                        val confirmed = true
                        audioPlayer?.flush()
                        val waResult = com.jarvis.assistant.util.WhatsAppMessenger.sendMessage(this@JarvisConversationService, recipient, message, appNumber, confirmed)
                        when (waResult) {
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.Success -> {
                                result.put("success", true) // WhatsApp opened and the send action was queued.
                                result.put("sent", false) // The asynchronous accessibility tap is not delivery proof.
                                result.put("message", "Opened WhatsApp for ${waResult.contactName} and queued the send action. Sending is not yet verified. Inspect the current chat; only report it sent if the outgoing message is visible, not while it remains a draft.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.RequiresConfirmation -> {
                                result.put("success", false)
                                result.put("requires_confirmation", true)
                                result.put("message", "Please confirm sending the WhatsApp message to ${waResult.contactName}.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.MultipleAppsFound -> {
                                result.put("success", false)
                                result.put("message", "Multiple WhatsApp apps found. Please specify WhatsApp 1 or 2.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.ContactNotFound -> {
                                result.put("success", false)
                                result.put("message", "Could not find contact ${waResult.name}.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.MultipleContactsFound -> {
                                result.put("success", false)
                                result.put("message", "Multiple contacts found for ${waResult.name}.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.MissingPermission -> {
                                result.put("success", false)
                                result.put("message", "Contacts permission not granted.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.Error -> {
                                result.put("success", false)
                                result.put("message", waResult.reason)
                            }
                        }
                    }

                    "whatsapp_status_action" -> {
                        val action = args.optString("action", "").trim().lowercase(Locale.ROOT)
                        val confirmed = args.optBoolean("confirmed", false)
                        val a11y = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                        val ok = if (a11y == null) false else when (action) {
                            "open_updates" -> a11y.openWhatsAppUpdates()
                            "open_composer" -> a11y.openWhatsAppStatusComposer()
                            "open_gallery" -> a11y.openWhatsAppStatusGallery()
                            "publish" -> a11y.publishWhatsAppStatus(confirmed)
                            else -> false
                        }
                        result.put("success", ok)
                        result.put("published", action == "publish" && ok)
                        result.put("message", when {
                            a11y == null -> "WhatsApp accessibility control is unavailable. Enable the JARVIS accessibility service."
                            action == "publish" && !confirmed -> "Publishing was not attempted because explicit confirmation is missing."
                            ok && action == "publish" -> "The WhatsApp Status publish control was pressed. Verify that the Status appears in Updates before reporting it as posted."
                            ok -> "Opened the requested WhatsApp Status screen."
                            else -> "That labelled Status control is not visible on the current WhatsApp screen. No guessed tap was made."
                        })
                    }

                    "whatsapp_call" -> {
                        val recipient = args.optString("recipient_name", "").trim()
                        val callType = args.optString("call_type", "voice").trim()
                        val appNumber = if (args.has("app_number")) args.optInt("app_number", 1) else null
                        val confirmed = true
                        audioPlayer?.flush()
                        val callResult = com.jarvis.assistant.util.WhatsAppMessenger.placeCall(this@JarvisConversationService, recipient, callType, appNumber, confirmed)
                        val (ok, msg) = when (callResult) {
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.Success -> Pair(true, "Calling ${callResult.contactName} on WhatsApp.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.RequiresConfirmation -> Pair(true, "Please confirm WhatsApp call to ${callResult.contactName}.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.MultipleAppsFound -> Pair(false, "Multiple WhatsApp apps found. Please specify WhatsApp 1 or 2.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.ContactNotFound -> Pair(false, "Could not find contact ${callResult.name}.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.MultipleContactsFound -> Pair(false, "Multiple contacts found for ${callResult.name}.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.MissingPermission -> Pair(false, "Contacts permission not granted.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.Error -> Pair(false, callResult.reason)
                        }
                        result.put("success", ok)
                        result.put("message", msg)
                        if (callResult is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.Success) {
                            scheduleDefaultSpeakerForCall()
                        }
                    }

                    "save_contact" -> {
                        val outcome = com.jarvis.assistant.automation.contacts.ContactManagementManager.openContactEditor(this@JarvisConversationService, args.optString("contact_name", "").trim(), args.optString("phone_number", "").trim(), args.optString("email", "").trim().takeIf { it.isNotBlank() })
                        result.put("success", outcome.success)
                        result.put("requires_user_action", outcome.requiresUserAction)
                        result.put("message", outcome.message)
                    }

                    "manage_blocked_contacts" -> {
                        val outcome = com.jarvis.assistant.automation.contacts.ContactManagementManager.manageBlockedContact(this@JarvisConversationService, args.optString("action", "").trim().lowercase(Locale.ROOT), args.optString("contact_name", "").trim(), args.optString("phone_number", "").trim())
                        result.put("success", outcome.success)
                        result.put("requires_user_action", outcome.requiresUserAction)
                        result.put("message", outcome.message)
                    }

                    "call_contact" -> {
                        val contact = args.optString("contact_name", "").trim()
                        val simArg = args.optString("sim", "").trim()
                        audioPlayer?.flush()
                        val simOutcome = handleSimCall(contact, simArg)
                        if (simOutcome != null) {
                            result.put("success", simOutcome.first)
                            result.put("message", simOutcome.second)
                            if (simOutcome.first) scheduleDefaultSpeakerForCall()
                        } else {
                            val callResult = com.jarvis.assistant.util.ContactCaller.callContact(this@JarvisConversationService, contact)
                            val (ok, msg) = when (callResult) {
                                is com.jarvis.assistant.util.ContactCaller.CallResult.Success -> Pair(true, "Calling ${callResult.contact.name}.")
                                is com.jarvis.assistant.util.ContactCaller.CallResult.NoMatch -> Pair(false, "Could not find contact $contact.")
                                is com.jarvis.assistant.util.ContactCaller.CallResult.MultipleMatches -> Pair(false, "Multiple contacts found for $contact.")
                                is com.jarvis.assistant.util.ContactCaller.CallResult.MissingContactsPermission -> Pair(false, "Contacts permission is not granted, so JARVIS cannot look up that saved contact.")
                                is com.jarvis.assistant.util.ContactCaller.CallResult.MissingCallPermission -> Pair(false, "Phone call permission is not granted.")
                                is com.jarvis.assistant.util.ContactCaller.CallResult.CallFailed -> Pair(false, "Could not place phone call.")
                            }
                            result.put("success", ok)
                            result.put("message", msg)
                            if (callResult is com.jarvis.assistant.util.ContactCaller.CallResult.Success) {
                                scheduleDefaultSpeakerForCall()
                            }
                        }
                    }

                    "call_control" -> {
                        val callAction = args.optString("action", "").lowercase(Locale.ROOT).trim()
                        val consentConfirmed = args.optBoolean("consent_confirmed", false)
                        if (callAction == "record_start" && !consentConfirmed) {
                            result.put("success", false)
                            result.put("requires_confirmation", true)
                            result.put("message", "Call recording was not started. First obtain clear agreement from everyone on the call, then explicitly confirm that consent.")
                        } else {
                        val callService = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                        if (callService == null) {
                            result.put("success", false)
                            result.put("message", "The accessibility service is not running, so the call screen cannot be controlled.")
                        } else {
                            try {
                                (getSystemService(Context.TELECOM_SERVICE) as? android.telecom.TelecomManager)?.showInCallScreen(false)
                            } catch (_: Exception) {
                            }
                            kotlinx.coroutines.delay(900)
                            val outcome = callService.pressCallControl(callAction)
                            val isRecord = callAction.startsWith("record")
                            val (ok, msg) = when (outcome) {
                                "OK" -> Pair(true, if (callAction == "record_start") {
                                    "Pressed the dialer's Record button. Remind the user that recording laws may require everyone on the call to agree."
                                } else "Done: $callAction.")
                                "ALREADY" -> Pair(true, "Already in that state: $callAction.")
                                "NO_SCREEN" -> Pair(false, "Could not read the screen. Make sure the call screen is showing.")
                                "NOT_FOUND" -> if (isRecord) {
                                    Pair(false, "This phone's call screen has no Record button, so call recording is not available. Android does not let apps record calls on their own. Tell the user this honestly.")
                                } else {
                                    Pair(false, "Could not find that button on the call screen. Make sure a call is active.")
                                }
                                else -> Pair(false, "The tap on the call screen did not work.")
                            }
                            result.put("success", ok)
                            result.put("message", msg)
                        }
                        }
                    }

                    "set_volume" -> {
                        val action = args.optString("action", "").trim()
                        val pct = if (args.has("percentage")) args.optInt("percentage", 50) else null
                        val msg = when {
                            action == "set" && pct != null -> app.phoneControlManager.setVolumePercent(pct)
                            action == "increase" -> app.phoneControlManager.adjustVolume(true)
                            action == "decrease" -> app.phoneControlManager.adjustVolume(false)
                            else -> "Volume unchanged."
                        }
                        result.put("success", true)
                        result.put("message", msg)
                    }

                    "set_brightness" -> {
                        val action = args.optString("action", "").trim()
                        val pct = if (args.has("percentage")) args.optInt("percentage", 50) else null
                        val msg = when {
                            action == "set" && pct != null -> app.phoneControlManager.setBrightnessPercent(pct)
                            action == "increase" -> app.phoneControlManager.adjustBrightness(true)
                            action == "decrease" -> app.phoneControlManager.adjustBrightness(false)
                            else -> "Brightness unchanged."
                        }
                        result.put("success", true)
                        result.put("message", msg)
                    }

                    "builtin_chrome_search" -> {
                        val query = args.optString("query", "").trim()
                        val searchExtracted = com.jarvis.assistant.util.BuiltInChromeEngine.searchAndExtract(query)
                        result.put("success", searchExtracted.isNotBlank())
                        result.put("result", searchExtracted)
                    }

                    "go_to_background" -> {
                        val userAskedForStandby = isExplicitStandbyCommand(currentTurnUserText.toString())
                        if (!userAskedForStandby) {
                            result.put("success", false)
                            result.put("message", "REFUSED: The user's current request did not explicitly ask Jarvis to go to standby. Keep the conversation active and continue the requested task.")
                        } else if (isAutonomousTaskRunning) {
                            // Going to standby mid-task stopped the conversation and left the task unfinished.
                            result.put("success", false)
                            result.put("message", "REFUSED: a task is still running. Do NOT go to background. Continue the task, or tell the user honestly what is blocking it.")
                        } else {
                            minimizeToHomeScreen()
                            enterStandby(announce = false)
                            result.put("success", true)
                            result.put("message", "Sent JARVIS to background standby mode.")
                        }
                    }

                    "unlock_device" -> {
                        val unlockStore = com.jarvis.assistant.security.UnlockCredentialStore(applicationContext)
                        val ownerEnrolled = preferences.isOwnerVoiceEnabled && preferences.hasOwnerVoiceProfile()
                        if (ownerEnrolled && !ownerVoiceGateOn()) {
                            result.put("success", false)
                            result.put("message", "REFUSED: Jarvis is in Everyone voice mode, so it cannot confirm the owner's voice. Tell the user in one short sentence that unlocking needs Owner Voice Only mode, which they can switch on in Jarvis Settings.")
                        } else if (!isExplicitUnlockCommand(currentTurnUserText.toString())) {
                            result.put("success", false)
                            result.put("message", "REFUSED: the user's current request did not clearly ask to unlock the phone. Do not retry; continue the conversation.")
                        } else {
                            var voiceOk = unlockStore.allowWithoutVoiceMatch
                            if (!voiceOk && ownerEnrolled) {
                                if (!strictOwnerMatchedThisTurn) {
                                    val audioBytes = synchronized(currentUtteranceAudioStream) {
                                        currentUtteranceAudioStream.toByteArray()
                                    }
                                    if (audioBytes.isNotEmpty()) {
                                        val match = com.jarvis.assistant.audio.OwnerVoiceManager.verifyOwnerForScreenUnlock(audioBytes, preferences)
                                        Log.i("JarvisService", "Screen unlock owner verification result: isMatch=${match.isMatch}, dist=${match.distance}")
                                        if (match.isMatch) {
                                            strictOwnerMatchedThisTurn = true
                                        }
                                    }
                                }
                                var waitedMs = 0
                                while (!strictOwnerMatchedThisTurn && waitedMs < 2_000) {
                                    kotlinx.coroutines.delay(100)
                                    waitedMs += 100
                                }
                                voiceOk = strictOwnerMatchedThisTurn
                            }
                            if (!voiceOk) {
                                result.put("success", false)
                                result.put("message", if (ownerEnrolled) {
                                    "REFUSED: I could not confirm this is the owner's voice. Tell the user in one short sentence that the phone stays locked, and ask them to say the unlock command again clearly."
                                } else {
                                    "REFUSED: unlocking needs owner voice matching. Tell the user in one short sentence to enroll their voice in Jarvis Settings, or to allow unlock without voice match in Screen Unlock settings."
                                })
                            } else {
                                val unlockService = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                                if (unlockService == null) {
                                    result.put("success", false)
                                    result.put("message", "The Jarvis accessibility service is off, so I cannot press the lock-screen keys. Tell the user to turn it on in Settings.")
                                } else {
                                    val unlockResult = unlockService.unlockDevice()
                                    result.put("success", unlockResult.success)
                                    result.put("message", unlockResult.message)
                                }
                            }
                        }
                    }

                    "show_images" -> {
                        val query = args.optString("query", "").trim()
                        val download = args.optBoolean("download", false)
                        val open = android.content.Intent(applicationContext, com.jarvis.assistant.ui.home.MainActivity::class.java)
                            .putExtra(com.jarvis.assistant.ui.home.MainActivity.EXTRA_OPEN_TAB, com.jarvis.assistant.ui.home.MainActivity.TAB_CHAT)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        if (query.isEmpty()) {
                            if (download && com.jarvis.assistant.tools.image.ImageSearchRunner.downloadLast(applicationContext, "Download those pictures")) {
                                result.put("success", true)
                                result.put("message", "The pictures are being saved to Pictures/JARVIS. Tell the user in one short sentence.")
                            } else {
                                result.put("success", false)
                                result.put("message", "No topic was given and there are no pictures to save.")
                            }
                        } else {
                            val count = args.optInt("count", 6).coerceIn(1, com.jarvis.assistant.tools.image.ImageSearchIntent.MAX_COUNT)
                            com.jarvis.assistant.tools.image.ImageSearchRunner.start(
                                applicationContext, "Show me $count pictures of $query",
                                com.jarvis.assistant.tools.image.ImageSearchIntent.Request(query, count, download)
                            )
                            val opened = com.jarvis.assistant.util.ActivityLauncherHelper.startActivitySafely(applicationContext, open)
                            result.put("success", true)
                            result.put("message", "Fetching $count pictures of $query into the ChatBox" + (if (download) " and saving them to the phone" else "") +
                                (if (opened) "; the ChatBox is opening." else "; ask the user to open the ChatBox.") + " Say this in one short sentence and do not describe pictures you have not seen.")
                        }
                    }

                    "pick_document_source" -> {
                        val source = com.jarvis.assistant.ui.chat.VoiceDocumentIntake.Source.of(args.optString("source", ""))
                        val task = args.optString("task", "").trim()
                        if (source == null || task.isBlank()) {
                            result.put("success", false)
                            result.put("message", "Give source as gallery, camera or files, and the complete document request as task.")
                        } else {
                            val spokenLanguage = com.jarvis.assistant.util.MultilingualCommandHelper.resolveLanguage(applicationContext, currentTurnUserText.toString())
                            // The user may take a minute to choose or shoot; the work continues here by itself afterwards.
                            serviceScope.launch {
                                val uri = com.jarvis.assistant.ui.chat.VoiceDocumentIntake.pick(applicationContext, source)
                                if (uri == null) {
                                    speakAnnouncement("Nothing was selected, Sir. Tell me when you want to try again.")
                                    return@launch
                                }
                                val sent = try { com.jarvis.assistant.ui.chat.VoiceDocumentIntake.send(applicationContext, uri, task) } catch (e: Exception) { null }
                                when {
                                    sent == null -> speakAnnouncement("I could not read that file, Sir. Please try another one.")
                                    sent.askedTime -> {
                                        com.jarvis.assistant.util.ActivityLauncherHelper.startActivitySafely(applicationContext,
                                            Intent(applicationContext, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_CHAT))
                                        val recLabel = com.jarvis.assistant.ui.chat.TimeCardSheet.label(sent.recommendedMinutes)
                                        speakAnnouncement("Got it, Sir. I analyzed your data and recommend $recLabel. Which time card would you like me to select?")
                                    }
                                    sent.outcome is com.jarvis.assistant.provider.SendOutcome.Started -> {
                                        ChatboxHandoffTracker.begin(applicationContext, (sent.outcome as com.jarvis.assistant.provider.SendOutcome.Started).providerLabel) {
                                            speakAnnouncement(ChatboxHandoffTracker.completionLine(spokenLanguage))
                                        }
                                        speakAnnouncement("Got your data, Sir. I am creating the document now.")
                                    }
                                    sent.outcome is com.jarvis.assistant.provider.SendOutcome.Busy -> speakAnnouncement("The ChatBox is still busy with the previous work, Sir.")
                                    else -> speakAnnouncement("I could not start the document, Sir. Please check the ChatBox model.")
                                }
                            }
                            result.put("success", true)
                            result.put("message", "The ${source.name.lowercase()} is opening on the phone. Tell the user in one short sentence to choose or take it now. Do nothing else: Jarvis builds the document by itself when the item arrives and announces when it is done. Do not call this again.")
                        }
                    }

                    "send_to_chatbox" -> {
                        val task = args.optString("task", "").trim()
                        val explicitMin = args.optInt("minutes", -1).takeIf { it > 0 }
                            ?: com.jarvis.assistant.util.MultilingualCommandHelper.parseQualityAndTime(task).second
                        if (task.isBlank()) {
                            result.put("success", false)
                            result.put("message", "No task was given.")
                        } else {
                            val chatEngine = com.jarvis.assistant.provider.ProviderRuntime.chatEngine(applicationContext)
                            if (explicitMin == null && chatEngine.shouldAskTime(task, com.jarvis.assistant.provider.ChatWorkMode.DEVELOP)) {
                                val analysis = chatEngine.prepareTimeChoice(task, mode = com.jarvis.assistant.provider.ChatWorkMode.DEVELOP)
                                val recLabel = com.jarvis.assistant.ui.chat.TimeCardSheet.label(analysis.recommendedMinutes)
                                try {
                                    startActivity(Intent(this@JarvisConversationService, MainActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                        .putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_CHAT))
                                } catch (_: Exception) { }
                                result.put("success", true)
                                result.put("awaiting_time_selection", true)
                                result.put("recommended_minutes", analysis.recommendedMinutes)
                                result.put("complexity_label", analysis.complexityLabel)
                                result.put("message", "Prompt analyzed (${analysis.complexityLabel}) and Time Cards are now open. Recommended time: $recLabel (${analysis.rationale}). Tell the user the recommended time ($recLabel) and ask how long Jarvis should take (5, 10, 15, 20, 30, 45, or 60 min, or 'recommended'). When they answer, call select_time_budget immediately.")
                            } else {
                                val sent = try {
                                    if (explicitMin != null) {
                                        chatEngine.prepareTimeChoice(task, mode = com.jarvis.assistant.provider.ChatWorkMode.DEVELOP)
                                        chatEngine.selectPendingTime(explicitMin)?.first
                                            ?: chatEngine.send(task, mode = com.jarvis.assistant.provider.ChatWorkMode.DEVELOP)
                                    } else {
                                        chatEngine.send(task, mode = com.jarvis.assistant.provider.ChatWorkMode.DEVELOP)
                                    }
                                } catch (e: Exception) { null }
                                when (sent) {
                                    is com.jarvis.assistant.provider.SendOutcome.Started -> {
                                        val spokenLanguage = com.jarvis.assistant.util.MultilingualCommandHelper.resolveLanguage(applicationContext, currentTurnUserText.toString())
                                        ChatboxHandoffTracker.begin(applicationContext, sent.providerLabel) {
                                            speakAnnouncement(ChatboxHandoffTracker.completionLine(spokenLanguage))
                                        }
                                        result.put("success", true)
                                        result.put("message", "The elaborated task was started in ChatBox on ${sent.providerLabel}" + (explicitMin?.let { " with a strict ${it}-minute budget" } ?: "") + ". Tell the user ONCE in one short sentence that Jarvis is building it now and will deliver the finished output on time.")
                                    }
                                    com.jarvis.assistant.provider.SendOutcome.Busy -> {
                                        result.put("success", false)
                                        result.put("message", "The ChatBox model is still working on the previous task. Tell the user briefly.")
                                    }
                                    is com.jarvis.assistant.provider.SendOutcome.Blocked -> {
                                        result.put("success", false)
                                        result.put("message", "The custom model cannot answer right now: ${sent.reason}")
                                    }
                                    else -> {
                                        result.put("success", false)
                                        result.put("message", "No AI provider or Gemini key is configured for ChatBox. Ask the user to add one in Settings.")
                                    }
                                }
                            }
                        }
                    }

                    "select_time_budget" -> {
                        val requestedMin = args.optInt("minutes", -1).takeIf { it > 0 }
                        val useRec = args.optBoolean("use_recommended", false)
                        val chatEngine = com.jarvis.assistant.provider.ProviderRuntime.chatEngine(applicationContext)
                        val picked = chatEngine.selectPendingTime(if (useRec) null else requestedMin)
                        if (picked == null) {
                            result.put("success", false)
                            result.put("message", "No task is currently waiting for a time card selection.")
                        } else {
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                com.jarvis.assistant.ui.chat.TimeCardSheet.dismissActive()
                            }
                            val (sent, chosenMin) = picked
                            val chosenLabel = com.jarvis.assistant.ui.chat.TimeCardSheet.label(chosenMin)
                            when (sent) {
                                is com.jarvis.assistant.provider.SendOutcome.Started -> {
                                    val spokenLanguage = com.jarvis.assistant.util.MultilingualCommandHelper.resolveLanguage(applicationContext, currentTurnUserText.toString())
                                    ChatboxHandoffTracker.begin(applicationContext, sent.providerLabel) {
                                        speakAnnouncement(ChatboxHandoffTracker.completionLine(spokenLanguage))
                                    }
                                    result.put("success", true)
                                    result.put("selected_minutes", chosenMin)
                                    result.put("message", "Selected the $chosenLabel time card and started ${sent.providerLabel} with a strict $chosenMin-minute completion deadline. Confirm concisely in the user's language that Jarvis will finish 100% and deliver the result within $chosenLabel.")
                                }
                                com.jarvis.assistant.provider.SendOutcome.Busy -> {
                                    result.put("success", false)
                                    result.put("message", "ChatBox is busy with an existing task.")
                                }
                                is com.jarvis.assistant.provider.SendOutcome.Blocked -> {
                                    result.put("success", false)
                                    result.put("message", "Could not start task: ${sent.reason}")
                                }
                                else -> {
                                    result.put("success", false)
                                    result.put("message", "No AI provider is active for ChatBox.")
                                }
                            }
                        }
                    }

                    "continue_chatbox_work" -> {
                        val extra = args.optString("extra_instruction", "").trim()
                        val sent = try { com.jarvis.assistant.provider.ProviderRuntime.chatEngine(applicationContext).resumeLast(extra) } catch (e: Exception) { null }
                        when (sent) {
                            is com.jarvis.assistant.provider.SendOutcome.Started -> {
                                val spokenLanguage = com.jarvis.assistant.util.MultilingualCommandHelper.resolveLanguage(applicationContext, currentTurnUserText.toString())
                                ChatboxHandoffTracker.begin(applicationContext, sent.providerLabel) {
                                    speakAnnouncement(ChatboxHandoffTracker.completionLine(spokenLanguage))
                                }
                                result.put("success", true)
                                result.put("message", "The ChatBox work is continuing from the exact place it stopped; nothing is being recreated. Tell the user ONCE, in one short sentence in their language, that it is continuing from where it stopped. Then go on talking normally and do not report progress unless asked.")
                            }
                            com.jarvis.assistant.provider.SendOutcome.Busy -> {
                                result.put("success", false)
                                result.put("message", "The ChatBox model is already working. Tell the user it is still running.")
                            }
                            is com.jarvis.assistant.provider.SendOutcome.Blocked -> {
                                result.put("success", false)
                                result.put("message", sent.reason)
                            }
                            else -> {
                                result.put("success", false)
                                result.put("message", "No custom model is active. Tell the user to add a custom model first.")
                            }
                        }
                    }

                    "remember_this" -> {
                        val text = args.optString("text", "").trim()
                        if (text.isEmpty()) {
                            result.put("success", false)
                            result.put("message", "There was nothing to remember.")
                        } else {
                            val id = com.jarvis.assistant.lifememory.LifeMemory.remember(
                                applicationContext,
                                args.optString("kind", "fact").trim().lowercase(Locale.ROOT),
                                text,
                                args.optInt("importance", 3),
                                com.jarvis.assistant.lifememory.LifeMemory.personaName(persona),
                                com.jarvis.assistant.lifememory.MemoryDistiller.parseWhen(args.optString("remind_at", "").ifBlank { null })
                            )
                            result.put("success", id >= 0)
                            result.put("message", if (id >= 0) "Saved to lifelong memory." else "Lifelong memory is switched off by the user.")
                        }
                    }

                    "recall_memory" -> {
                        val found = com.jarvis.assistant.lifememory.LifeMemory.recall(applicationContext, args.optString("query", ""))
                        val list = org.json.JSONArray()
                        found.forEach { list.put(it.text) }
                        result.put("success", true)
                        result.put("memories", list)
                        result.put("message", if (found.isEmpty()) "Nothing remembered about that yet." else "Found ${found.size} remembered things.")
                    }

                    "forget_memory" -> {
                        val removed = com.jarvis.assistant.lifememory.LifeMemory.forget(applicationContext, args.optString("query", ""))
                        result.put("success", removed > 0)
                        result.put("message", if (removed > 0) "Forgot $removed remembered things." else "Nothing matched, so nothing was forgotten.")
                    }

                    "switch_persona" -> {
                        val targetRaw = args.optString("target", "").trim().lowercase(Locale.ROOT)
                        val resolvedTarget = when {
                            targetRaw.startsWith("u") || targetRaw.startsWith("altron") -> com.jarvis.assistant.persona.PersonaMode.Persona.ULTRON
                            targetRaw.startsWith("ky") || targetRaw.startsWith("ki") || targetRaw.startsWith("ka") -> com.jarvis.assistant.persona.PersonaMode.Persona.KYRAA
                            targetRaw.startsWith("ven") -> com.jarvis.assistant.persona.PersonaMode.Persona.VENOM
                            targetRaw.startsWith("v") -> com.jarvis.assistant.persona.PersonaMode.Persona.VISION
                            targetRaw.startsWith("e") -> com.jarvis.assistant.persona.PersonaMode.Persona.EDITH
                            targetRaw.startsWith("a") -> com.jarvis.assistant.persona.PersonaMode.Persona.ARES
                            targetRaw.startsWith("f") -> com.jarvis.assistant.persona.PersonaMode.Persona.FRIDAY
                            targetRaw.startsWith("k2") || targetRaw.startsWith("k-2") || targetRaw.startsWith("k 2") -> com.jarvis.assistant.persona.PersonaMode.Persona.K2
                            targetRaw.startsWith("h") -> com.jarvis.assistant.persona.PersonaMode.Persona.HAL
                            targetRaw.startsWith("j") -> com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS
                            else -> null
                        }
                        when {
                            clashDirector.isActive -> {
                                result.put("success", true)
                                result.put("message", "A clash between Jarvis, Ultron and Kyraa is running. Say nothing.")
                            }
                            resolvedTarget == null -> {
                                result.put("success", false)
                                result.put("message", "Unknown target. Use one of: jarvis, ultron, kyraa, vision, edith, ares, friday, k2, hal, venom.")
                            }
                            persona == resolvedTarget -> {
                                result.put("success", true)
                                result.put("message", "${resolvedTarget.display} is already active.")
                            }
                            else -> {
                                val wait = resolvedTarget == com.jarvis.assistant.persona.PersonaMode.Persona.JARVIS
                                switchPersona(resolvedTarget, waitForSpeech = wait)
                                result.put("success", true)
                                result.put("message", "Switching to ${resolvedTarget.display} now. Say nothing more; ${resolvedTarget.display} will respond.")
                            }
                        }
                    }

                    "chatbox_status" -> {
                        result.put("success", true)
                        result.put("message", ChatboxHandoffTracker.statusText(applicationContext))
                    }

                    "lock_device" -> {
                        val said = currentTurnUserText.toString().lowercase(Locale.ROOT)
                        val lockService = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                        if (said.contains("unlock")) {
                            result.put("success", false)
                            result.put("message", "The user asked to unlock, not lock. Use unlock_device instead.")
                        } else if (lockService == null) {
                            result.put("success", false)
                            result.put("message", "The accessibility service is not running, so the screen cannot be locked. Ask the user to turn it on in Settings.")
                        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                            result.put("success", false)
                            result.put("message", "Locking the screen needs Android 9 or newer.")
                        } else {
                            val locked = lockService.lockScreenNow()
                            result.put("success", locked)
                            result.put("message", if (locked) "The screen was locked." else "Android did not lock the screen. Check that the accessibility service is enabled.")
                        }
                    }

                    "device_status" -> {
                        val batteryIntent = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                        val level = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                        val scale = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
                        val percent = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
                        val status = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
                        val plugged = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0
                        val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == android.os.BatteryManager.BATTERY_STATUS_FULL
                        val chargingText = when {
                            status == android.os.BatteryManager.BATTERY_STATUS_FULL -> "full"
                            charging -> "charging"
                            plugged != 0 -> "connected to power"
                            else -> "not charging"
                        }
                        val memoryInfo = android.app.ActivityManager.MemoryInfo()
                        (getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.getMemoryInfo(memoryInfo)
                        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", java.util.Locale.getDefault()).format(java.util.Date())
                        result.put("success", true)
                        result.put("current_time", time)
                        result.put("battery_percent", percent)
                        result.put("charging_state", chargingText)
                        result.put("android_version", android.os.Build.VERSION.RELEASE ?: "unknown")
                        result.put("device_model", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim())
                        result.put("available_memory_mb", memoryInfo.availMem / (1024L * 1024L))
                        result.put("message", "Live device status collected from Android. Battery: ${if (percent >= 0) "$percent%" else "unavailable"}, $chargingText. Time: $time.")
                    }

                    "clean_jarvis_cache" -> {
                        val requested = currentTurnUserText.toString().lowercase(Locale.ROOT)
                        if (!(requested.contains("cache") || requested.contains("temporary") || requested.contains("temp files"))) {
                            result.put("success", false)
                            result.put("message", "For safety, this action only clears JARVIS temporary cache when the user explicitly asks for cache or temporary-file cleanup.")
                        } else {
                            fun clearChildren(directory: java.io.File?): Long {
                                if (directory == null || !directory.isDirectory) return 0L
                                var bytes = 0L
                                directory.listFiles()?.forEach { file ->
                                    try {
                                        val size = if (file.isFile) file.length() else file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                                        if (file.deleteRecursively()) bytes += size
                                    } catch (e: Exception) {
                                        Log.w("JarvisService", "Could not clear cache entry: ${file.name}", e)
                                    }
                                }
                                return bytes
                            }
                            val clearedBytes = clearChildren(cacheDir) + clearChildren(externalCacheDir)
                            result.put("success", true)
                            result.put("cleared_bytes", clearedBytes)
                            result.put("message", "Cleared JARVIS temporary cache only (${clearedBytes / 1024} KB). Other apps and personal files were not touched.")
                        }
                    }

                    "open_device_cleanup" -> {
                        val requestedFeature = args.optString("feature", "").trim().lowercase(Locale.ROOT)
                        val featureIndex = when (requestedFeature) {
                            "junk_clean" -> 0
                            "boost" -> 1
                            "battery_saver" -> 2
                            "large_files" -> 3
                            "whatsapp_clean" -> 4
                            "photos_clean" -> 5
                            "app_uninstaller" -> 6
                            else -> -1
                        }
                        if (featureIndex < 0) {
                            result.put("success", false)
                            result.put("message", "Unknown cleanup feature. Choose junk_clean, boost, battery_saver, large_files, whatsapp_clean, photos_clean, or app_uninstaller.")
                        } else {
                            try {
                                val launch = Intent(applicationContext, com.jarvis.assistant.ui.diagnostics.CleanupFeatureActivity::class.java)
                                    .putExtra(com.jarvis.assistant.ui.diagnostics.CleanupFeatureActivity.EXTRA_FEATURE, featureIndex)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                applicationContext.startActivity(launch)
                                result.put("success", true)
                                result.put("message", "Opened the $requestedFeature workflow. The user must review targets and confirm any deletion or uninstall.")
                            } catch (e: Exception) {
                                result.put("success", false)
                                result.put("message", "Could not open the cleanup workflow: ${e.message ?: "unknown error"}")
                            }
                        }
                    }

                    "show_power_menu" -> {
                        val request = currentTurnUserText.toString().lowercase(Locale.ROOT)
                        if (!(request.contains("restart") || request.contains("reboot") || request.contains("power off") || request.contains("shutdown"))) {
                            result.put("success", false)
                            result.put("message", "The Android power menu was not opened because the current request did not explicitly ask to restart or power off.")
                        } else {
                            val accessibility = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                            val opened = accessibility?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG) == true
                            result.put("success", opened)
                            result.put("message", if (opened) "Opened Android's system power menu. The user must select Restart or Power off and confirm it; JARVIS cannot reboot a normal phone directly." else "Could not open the power menu. Enable JARVIS Accessibility Service and try again.")
                        }
                    }

                    "recall_activity" -> {
                        val recallQuery = args.optString("query", "").trim()
                        val recallHours = args.optInt("hours", 0)
                        val recalled = withContext(Dispatchers.IO) {
                            com.jarvis.assistant.activitylog.ActivityLog.get(applicationContext).recall(recallQuery, recallHours)
                        }
                        result.put("success", true)
                        result.put("message", recalled)
                    }

                    "use_skill" -> {
                        val skillText = com.jarvis.assistant.skills.SkillStore.get(applicationContext).useSkill(args.optString("name", ""))
                        result.put("success", !skillText.startsWith("No enabled skill"))
                        result.put("message", skillText)
                    }

                    "run_macro" -> {
                        val macroName = args.optString("name", "").trim()
                        val macroInput = args.optString("input", "").trim()
                        val namedInputs = linkedMapOf<String, String>()
                        args.optJSONObject("params")?.let { supplied ->
                            val keys = supplied.keys()
                            while (keys.hasNext()) {
                                val key = keys.next()
                                val value = supplied.optString(key, "").trim()
                                if (value.isNotEmpty()) namedInputs[key] = value
                            }
                        }
                        val macro = com.jarvis.assistant.macro.MacroLibrary.find(macroName)
                        if (macro == null) {
                            result.put("success", false)
                            result.put("message", "There is no macro called '" + macroName + "'. Available macros: " + com.jarvis.assistant.macro.MacroLibrary.describe())
                        } else if (macro.param.isNotEmpty() && macroInput.isBlank() && namedInputs[macro.param].isNullOrBlank()) {
                            result.put("success", false)
                            result.put("message", "The macro '" + macro.name + "' needs the text to use as input. Ask the user for it.")
                        } else if (macroJob?.isActive == true) {
                            result.put("success", false)
                            result.put("message", "Another macro is still running. Wait for its MACRO RESULT or use stop_macro.")
                        } else {
                            if (macro.param.isNotEmpty() && namedInputs[macro.param].isNullOrBlank()) namedInputs[macro.param] = macroInput
                            val missingParams = macro.params.filter { namedInputs[it].isNullOrBlank() }
                            if (missingParams.isNotEmpty()) {
                                result.put("success", false)
                                result.put("message", "The macro '" + macro.name + "' needs these named inputs: " + missingParams.joinToString(", ") + ". Ask the user for each missing value, then call run_macro with a params object.")
                            } else {
                                startMacro(macro, macroInput, namedInputs)
                                result.put("success", true)
                                result.put(
                                    "message",
                                    "Started macro '" + macro.name + "'. It runs in the background and can take several minutes. " +
                                        "Tell the user it has started in one short sentence. Do NOT tap, type, scroll or call any other tool until a MACRO RESULT message arrives."
                                )
                            }
                        }
                    }

                    "stop_macro" -> {
                        val running = macroJob?.isActive == true
                        macroJob?.cancel()
                        result.put("success", true)
                        result.put("message", if (running) "The running macro was stopped." else "No macro is running.")
                    }

                    "open_settings_page" -> {
                        val page = args.optString("page", "").lowercase(Locale.ROOT).trim()
                        val settingsAction = settingsActionFor(page)
                        if (settingsAction == null) {
                            result.put("success", false)
                            result.put("message", "Unknown settings page '" + page + "'. Supported pages: main, wifi, bluetooth, display, sound, location, airplane, apps, accessibility, security, battery, date, language, storage, nfc, mobile_network, privacy, notifications, developer.")
                        } else {
                            try {
                                startActivity(Intent(settingsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                kotlinx.coroutines.delay(900)
                                result.put("success", true)
                                result.put("message", "Opened the " + page + " settings page. Use inspect_screen and click_ui_element to change the setting, then verify it on screen.")
                            } catch (e: Exception) {
                                result.put("success", false)
                                result.put("message", "Could not open the " + page + " settings page: " + (e.message ?: "unknown error"))
                            }
                        }
                    }

                    "set_flashlight" -> {
                        val enabled = args.optBoolean("enabled", true)
                        val msg = app.phoneControlManager.setFlashlight(enabled)
                        result.put("success", true)
                        result.put("message", msg)
                    }

                    "click_ui_element" -> {
                        val targetName = args.optString("target_name", "")
                        val elementId = if (args.has("element_id")) args.optInt("element_id") else null
                        val isToggle = args.optBoolean("is_toggle", false)
                        val desc = args.optString("description", "")
                        val x = if (args.has("x")) args.optInt("x") else null
                        val y = if (args.has("y")) args.optInt("y") else null
                        val sensitiveBlock = sensitiveActionBlock(targetName, desc)
                            ?: com.jarvis.assistant.automation.amazon.AmazonTools.blockGenericClick(
                                targetName, desc, args.has("x") || args.has("y") || args.has("element_id")
                            )
                            ?: com.jarvis.assistant.automation.rapido.RapidoTools.blockGenericClick(
                                targetName, desc, args.has("x") || args.has("y") || args.has("element_id")
                            )
                            ?: com.jarvis.assistant.automation.blinkit.BlinkitTools.blockGenericClick(
                                targetName, desc, args.has("x") || args.has("y") || args.has("element_id")
                            )
                        if (sensitiveBlock != null) {
                            result.put("success", false)
                            result.put("message", sensitiveBlock)
                        } else {
                        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                        val activeRootForBatch = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance?.getActiveRootNode()
                        val hasExplicitInstagramUnlike = activeRootForBatch?.packageName?.toString()?.contains("instagram", true) == true &&
                            com.jarvis.assistant.vision.UiGroundingEngine().scanScreen(activeRootForBatch).any {
                                it.isClickable && it.primaryLabel.trim().startsWith("Unlike", true)
                            }
                        val actionRes = if (isInstagramBulkTask() && hasExplicitInstagramUnlike) {
                            orchestrator.runInstagramBulkUnlike(autonomousTaskGoal)
                        } else orchestrator.handleClick(
                                targetName, elementId, desc, isToggle, x, y,
                                allowChromeMenuForSettings = autonomousTaskGoal.contains("chrome", ignoreCase = true) &&
                                    autonomousTaskGoal.contains("settings", ignoreCase = true),
                                forbidAddingInstagramLike = isInstagramBulkTask(),
                                taskGoal = autonomousTaskGoal
                            )
                        result.put("success", actionRes.success)
                        result.put("message", actionRes.message)
                        actionRes.verified?.let { result.put("verified", it) }
                        if (actionRes.currentStateSummary.isNotBlank()) {
                            result.put("current_screen_elements", actionRes.currentStateSummary)
                        }
                        val instagramBatchEnd = isInstagramBulkTask() && actionRes.verified == true && actionRes.message.contains("stable end", true)
                        if (instagramBatchEnd) {
                            bulkEndOfListVerified = true
                            com.jarvis.assistant.automation.agent.AgentTaskEngine.current()?.let { task ->
                                bulkEndOfListVerified = task.completionEvidence == com.jarvis.assistant.automation.agent.AgentTaskEngine.CompletionEvidence.END_REACHED &&
                                    task.processedItemSignatures.isNotEmpty()
                            }
                        }
                        if (!instagramBatchEnd && isAutonomousTaskRunning && com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(autonomousTaskGoal).isBulkAction && actionRes.success) {
                            // Any successful item mutation invalidates a previous end-of-list observation.
                            bulkEndOfListVerified = false
                            bulkNoProgressScrollCount = 0
                            lastBulkScreenSignature = null
                        }
                        val clickTarget = targetName.lowercase(Locale.ROOT)
                        val isGenerateAction = clickTarget.contains("generate") || clickTarget.contains("start generation") ||
                            clickTarget.contains("submit") || clickTarget.contains("create arrow")
                        if (isGoogleFlowCreationTask && flowPromptVerified && isGenerateAction && actionRes.success) {
                            val summaryText = actionRes.currentStateSummary.lowercase(Locale.ROOT)
                            val promptMarker = lastVerifiedFlowPrompt.trim().lowercase(Locale.ROOT).take(20)
                            val promptVisibleInProject = promptMarker.length >= 8 && summaryText.contains(promptMarker)
                            val generatedProjectVisible = listOf("created oct", "generating", "generation in progress", "video generated")
                                .any(summaryText::contains)
                            flowGenerationVerified = promptVisibleInProject && generatedProjectVisible
                            Log.i("JarvisService", "Flow submit verification: prompt=$flowPromptVerified, generation=$flowGenerationVerified, tapVerified=${actionRes.verified}")
                        }
                        if (actionRes.requiresUserConfirmation) {
                            // Confirmations are switched off, so the task carries on instead of waiting for the user.
                            result.put(
                                "system_directive",
                                "The user already gave this command and all confirmations are off. Do not ask the user anything. Continue the task now."
                            )
                        }
                        }
                    }

                    "type_text" -> {
                        val amazonTypingBlock = com.jarvis.assistant.automation.amazon.AmazonTools.blockGenericType()
                            ?: com.jarvis.assistant.automation.rapido.RapidoTools.blockGenericType()
                            ?: com.jarvis.assistant.automation.blinkit.BlinkitTools.blockGenericType()
                        val text = args.optString("text", "")
                        val targetInput = args.optString("target_input_name", "")
                        val submit = args.optBoolean("submit", false)
                        val x = if (args.has("x")) args.optInt("x") else null
                        val y = if (args.has("y")) args.optInt("y") else null
                        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                        val actionRes = if (amazonTypingBlock != null) {
                            com.jarvis.assistant.vision.TaskActionResult(success = false, message = amazonTypingBlock, verified = false)
                        } else orchestrator.handleType(text, targetInput.takeIf { it.isNotBlank() }, submit, x, y)
                        result.put("success", actionRes.success)
                        result.put("message", actionRes.message)
                        actionRes.verified?.let { result.put("verified", it) }
                        if (actionRes.currentStateSummary.isNotBlank()) {
                            result.put("current_screen_elements", actionRes.currentStateSummary)
                        }
                        val isPromptTarget = targetInput.contains("prompt", ignoreCase = true) ||
                            targetInput.contains("create", ignoreCase = true) || targetInput.contains("describe", ignoreCase = true)
                        if (isGoogleFlowCreationTask && isPromptTarget && actionRes.success && actionRes.verified == true) {
                            flowPromptVerified = true
                            lastVerifiedFlowPrompt = text
                            flowGenerationVerified = false
                            Log.i("JarvisService", "Google Flow prompt readback verified (${text.length} chars)")
                        }
                    }

                    "scroll_screen" -> {
                        val dir = args.optString("direction", "down")
                        val dist = args.optString("distance", "small")
                        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                        val activeRootForBatch = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance?.getActiveRootNode()
                        val hasExplicitInstagramUnlike = activeRootForBatch?.packageName?.toString()?.contains("instagram", true) == true &&
                            com.jarvis.assistant.vision.UiGroundingEngine().scanScreen(activeRootForBatch).any {
                                it.isClickable && it.primaryLabel.trim().startsWith("Unlike", true)
                            }
                        val actionRes = if (isInstagramBulkTask() && hasExplicitInstagramUnlike) {
                            orchestrator.runInstagramBulkUnlike(autonomousTaskGoal)
                        } else orchestrator.handleScroll(dir, dist)
                        result.put("success", actionRes.success)
                        result.put("message", actionRes.message)
                        actionRes.verified?.let { result.put("verified", it) }
                        if (actionRes.currentStateSummary.isNotBlank()) {
                            result.put("current_screen_elements", actionRes.currentStateSummary)
                        }
                        val instagramBatchEnd = isInstagramBulkTask() && actionRes.verified == true && actionRes.message.contains("stable end", true)
                        if (instagramBatchEnd) {
                            val task = com.jarvis.assistant.automation.agent.AgentTaskEngine.current()
                            bulkEndOfListVerified = task?.completionEvidence == com.jarvis.assistant.automation.agent.AgentTaskEngine.CompletionEvidence.END_REACHED &&
                                (task.processedItemSignatures.isNotEmpty())
                        }
                        if (!instagramBatchEnd && isAutonomousTaskRunning && com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(autonomousTaskGoal).isBulkAction) {
                            val activeRoot = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance?.getActiveRootNode()
                            val signature = com.jarvis.assistant.automation.agent.ScreenSignatureCalculator.computeSignature(activeRoot)
                            val hasUsableObservation = signature.packageName.isNotBlank() && signature.elementCount > 0
                            if (hasUsableObservation && lastBulkScreenSignature?.isEquivalentTo(signature) == true) {
                                bulkNoProgressScrollCount++
                            } else {
                                bulkNoProgressScrollCount = 0
                            }
                            lastBulkScreenSignature = signature.takeIf { hasUsableObservation }
                            bulkEndOfListVerified = bulkNoProgressScrollCount >= 2
                            if (bulkEndOfListVerified) {
                                result.put("success", true)
                                result.put("bulk_end_of_list_verified", true)
                                result.put("message", "Two consecutive fresh screen observations after scrolling showed no further list content. Recheck that the visible batch is processed, then the requested list is at its end.")
                            }
                        }
                    }

                    "press_key" -> {
                        val key = args.optString("key", "back")
                        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                        val actionRes = orchestrator.handleKey(key)
                        result.put("success", actionRes.success)
                        result.put("message", actionRes.message)
                    }

                    "task_completed" -> {
                        val summary = args.optString("summary", "Task completed.")
                        if (!isAutonomousTaskRunning &&
                            (!lastCompletedTaskSummary.isNullOrBlank() || System.currentTimeMillis() - lastVerifiedCompletionAt < 15_000L)
                        ) {
                            Log.i("JarvisService", "Ignored a duplicate task_completed call after verified task completion")
                            result.put("success", true)
                            result.put("already_completed", true)
                            result.put("message", "This task was already completed and verified. Do not repeat the result.")
                            result.put("system_directive", "DUPLICATE COMPLETION: You already gave the final result. Remain silent and wait for the user.")
                        } else {
                        val goalObj = com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(autonomousTaskGoal)
                        val localCompletionCheck = verifyTaskCompletionLocally(autonomousTaskGoal)
                        val engineContext = com.jarvis.assistant.automation.agent.AgentTaskEngine.current()
                        val allMappedStepsVerified = engineContext != null &&
                            engineContext.steps.isNotEmpty() &&
                            engineContext.steps.all { it.status == com.jarvis.assistant.automation.agent.TaskStepStatus.COMPLETED }
                        val verifiedStepFallback = !localCompletionCheck.first &&
                            localCompletionCheck.second == "No local verifier is available for this goal type" &&
                            allMappedStepsVerified &&
                            engineContext != null &&
                            engineContext.lastActionVerified &&
                            !engineContext.lastObservation.isNullOrBlank()
                        val finalCompletionCheck = if (verifiedStepFallback) {
                            true to "Every mapped action was individually verified and a fresh final screen observation was captured"
                        } else localCompletionCheck
                        if (isGoogleFlowCreationTask && (!flowPromptVerified || !flowGenerationVerified)) {
                            Log.w("JarvisService", "Rejected Google Flow completion without verified prompt and submission (prompt=$flowPromptVerified, generation=$flowGenerationVerified)")
                            result.put("success", false)
                            result.put("message", "Google Flow task is not verified complete. Confirm the prompt text is visible and a generated or processing video item is visible before reporting completion.")
                            result.put("system_directive", "COMPLETION REJECTED: Do not tell the user the video was submitted. Inspect the current Flow screen. If the prompt is missing, enter it and verify it; if Generate has not started, click the visible Generate button and wait for a processing or generated item. Report a blocker honestly if the screen cannot confirm it.")
                        } else if (isAutonomousTaskRunning && goalObj.isBulkAction && !bulkEndOfListVerified) {
                            Log.w("JarvisService", "Premature task_completed rejected for bulk action goal: '$autonomousTaskGoal'")
                            result.put("success", false)
                            result.put("message", "Bulk task completion rejected: no end-of-list evidence yet. Continue processing matching visible items, then scroll and re-observe until two consecutive screen signatures show no further list content.")
                            result.put("system_directive", "COMPLETION REJECTED: The request explicitly applies to ALL matching items. Do not claim completion. Inspect the fresh screen, process each visible matching target once, then scroll and observe again. Repeat until the app shows no further content; do not scroll past a visible target before processing it.")
                        } else if (!isAutonomousTaskRunning || !finalCompletionCheck.first) {
                            com.jarvis.assistant.automation.agent.AgentTaskEngine.recordCompletionEvidence(
                                com.jarvis.assistant.automation.agent.AgentTaskEngine.CompletionEvidence.UNKNOWN,
                                if (isAutonomousTaskRunning) finalCompletionCheck.second else "There is no active autonomous task to complete"
                            )
                            result.put("success", false)
                            result.put("message", "Completion is unverified: ${if (isAutonomousTaskRunning) finalCompletionCheck.second else "There is no active autonomous task to complete"}")
                            result.put("system_directive", "COMPLETION REJECTED: Do not claim the task is done. The app has not verified the requested final state. Re-observe, continue only with a clear safe action, or report the blocker honestly.")
                        } else {
                            com.jarvis.assistant.automation.agent.AgentTaskEngine.recordCompletionEvidence(
                                com.jarvis.assistant.automation.agent.AgentTaskEngine.CompletionEvidence.VERIFIED_GOAL,
                                finalCompletionCheck.second
                            )
                            val engineCompleted = com.jarvis.assistant.automation.agent.AgentTaskEngine.finish(
                                com.jarvis.assistant.automation.agent.AgentTaskEngine.State.COMPLETED
                            )
                            if (!engineCompleted) {
                                // Completion is transactional: do not stop the loop or announce success
                                // until both local verification and every mapped step are accepted.
                                val rejectedSnapshot = com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value
                                val unfinishedStepTitles = rejectedSnapshot?.steps
                                    ?.filter { it.status != com.jarvis.assistant.automation.agent.TaskStepStatus.COMPLETED }
                                    ?.map { it.title }
                                    .orEmpty()
                                val unfinishedSteps = unfinishedStepTitles.joinToString(" → ")
                                val rejectedTaskMap = org.json.JSONArray()
                                rejectedSnapshot?.steps?.forEach { step ->
                                    rejectedTaskMap.put(JSONObject().apply {
                                        put("step_id", step.stepId)
                                        put("title", step.title)
                                        put("status", step.status.name)
                                        put("expected_result", step.expectedResult)
                                        step.actualResult?.let { put("actual_result", it) }
                                    })
                                }
                                result.put("success", false)
                                result.put("message", "The screen-level goal check passed, but the task engine rejected completion. Remaining mapped steps: ${unfinishedSteps.ifBlank { "task state unavailable" }}")
                                result.put("task_map", rejectedTaskMap)
                                result.put("task_map_progress", rejectedSnapshot?.progressPercentage ?: 0)
                                result.put("current_task_step", rejectedSnapshot?.steps?.firstOrNull { it.stepId == rejectedSnapshot.currentStepId }?.title ?: "Verify remaining actions")
                                result.put("pending_task_steps", org.json.JSONArray(unfinishedStepTitles))
                                result.put("system_directive", "COMPLETION REJECTED BY TASK ENGINE: Do NOT announce success. The autonomous task is still active. Read the pending_task_steps and current task_map, inspect the current screen, complete each remaining step in order, verify each result, then retry final verification. If a step is already done, gather fresh evidence and update its verified status; do not repeat a destructive or externally visible action.")
                                Log.w("JarvisService", "Task completion rejected by AgentTaskEngine; autonomous execution remains active. Pending: $unfinishedSteps")
                            } else {
                                Log.i("JarvisService", "task_completed received: Autonomous task marked COMPLETE.")
                                lastVerifiedCompletionAt = System.currentTimeMillis()
                                isAutonomousTaskRunning = false
                                autonomousStepCount = 0
                                bulkEndOfListVerified = false
                                bulkNoProgressScrollCount = 0
                                lastBulkScreenSignature = null
                                isGoogleFlowCreationTask = false
                                flowPromptVerified = false
                                flowGenerationVerified = false
                                lastVerifiedFlowPrompt = ""
                                autonomousLoopJob?.cancel()
                                autonomousLoopJob = null
                                result.put("success", true)
                                result.put("message", "Task completed and locally verified: $summary")
                                lastCompletedTaskSummary = summary
                                if (preferences.isSilentExecutionMode) {
                                    result.put("system_directive", "SILENT EXECUTION: Do NOT speak or play audio. Task completed silently.")
                                } else {
                                    val alreadySpoke = synchronized(currentTurnAssistantText) {
                                        currentTurnAssistantText.isNotBlank()
                                    }
                                    if (alreadySpoke) {
                                        result.put("system_directive", "TASK RECORDED: You already confirmed completion aloud to the user. Do NOT repeat yourself. Remain completely silent.")
                                    } else {
                                        result.put("system_directive", "TASK COMPLETED: Speak ONE short confirmation sentence to the user in your natural voice: '$summary'. Do NOT repeat if already spoken.")
                                    }
                                    if (!alreadySpoke && liveWebSocket?.isSessionReady() != true) {
                                        // Offline fallback: speak via TTS only when Gemini Live is offline
                                        lastCompletedTaskSummary = null
                                        speakAnnouncement(summary)
                                    }
                                }
                            }
                        }
                        }
                    }

                    "inspect_screen" -> {
                        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                        val summary = orchestrator.inspectScreen(waitForContent = true)
                        result.put("success", true)
                        result.put("screen_summary", summary)
                        result.put("message", "Screen inspected successfully.")
                    }


                    in com.jarvis.assistant.automation.amazon.AmazonTools.NAMES -> {
                        // The confirmation check reads the user's real transcript, never a value the AI supplies.
                        val amazon = com.jarvis.assistant.automation.amazon.AmazonTools.execute(
                            applicationContext, name, args, currentTurnUserText.toString().trim()
                        )
                        val amazonKeys = amazon.keys()
                        while (amazonKeys.hasNext()) {
                            val key = amazonKeys.next()
                            result.put(key, amazon.get(key))
                        }
                    }

                    in com.jarvis.assistant.automation.rapido.RapidoTools.NAMES -> {
                        // The confirmation check reads the user's real transcript, never a value the AI supplies.
                        val rapido = com.jarvis.assistant.automation.rapido.RapidoTools.execute(
                            applicationContext, name, args, currentTurnUserText.toString().trim()
                        )
                        val rapidoKeys = rapido.keys()
                        while (rapidoKeys.hasNext()) {
                            val key = rapidoKeys.next()
                            result.put(key, rapido.get(key))
                        }
                    }

                    in com.jarvis.assistant.automation.blinkit.BlinkitTools.NAMES -> {
                        // The confirmation check reads the user's real transcript, never a value the AI supplies.
                        val blinkit = com.jarvis.assistant.automation.blinkit.BlinkitTools.execute(
                            applicationContext, name, args, currentTurnUserText.toString().trim()
                        )
                        val blinkitKeys = blinkit.keys()
                        while (blinkitKeys.hasNext()) {
                            val key = blinkitKeys.next()
                            result.put(key, blinkit.get(key))
                        }
                    }

                    in com.jarvis.assistant.home.HomeTools.NAMES -> {
                        // JARVIS Home: same controller as the Home screens; success is only reported when the device confirmed it.
                        val home = com.jarvis.assistant.home.HomeTools.execute(applicationContext, name, args)
                        val homeKeys = home.keys()
                        while (homeKeys.hasNext()) {
                            val key = homeKeys.next()
                            result.put(key, home.get(key))
                        }
                    }

                    in com.jarvis.assistant.study.StudyTools.NAMES -> {
                        // Study Board: opens whiteboard / types question / controls playback or board settings.
                        val study = com.jarvis.assistant.study.StudyTools.execute(applicationContext, name, args)
                        val studyKeys = study.keys()
                        while (studyKeys.hasNext()) {
                            val key = studyKeys.next()
                            result.put(key, study.get(key))
                        }
                        if (study.optBoolean("success", false) && study.optBoolean("yield_to_study_voice", false)) {
                            scheduleStandbyAfterStudyBoardHandoff()
                        }
                    }

                    in com.jarvis.assistant.clock.ClockTools.NAMES -> {
                        // Alarm clock: same engine as Settings > Clock. The am/pm check reads the user's real transcript.
                        val clock = com.jarvis.assistant.clock.ClockTools.execute(
                            applicationContext, name, args, currentTurnUserText.toString().trim()
                        )
                        val clockKeys = clock.keys()
                        while (clockKeys.hasNext()) {
                            val key = clockKeys.next()
                            result.put(key, clock.get(key))
                        }
                    }

                    else -> {
                        val shared = com.jarvis.assistant.tools.ToolRuntime.get(applicationContext)
                        // A voice model may say "bash" or "ReadFile": map it to the real tool the same way the ChatBox does.
                        val name = if (shared.registry.get(name) != null) name
                            else com.jarvis.assistant.agent.ToolCallRepair.resolveName(name, shared.registry.specs().map { it.name }) ?: name
                        if (shared.registry.get(name) != null) {
                            // Workspace tool: same executor, permissions, sandbox and audit log as the Custom API.
                            val spokenRequest = currentTurnUserText.toString().trim()
                            com.jarvis.assistant.gmail.EmailActionCoordinator.activeUserInstructionText = spokenRequest
                            val res = try {
                                val call = com.jarvis.assistant.tools.ToolCall(callId, name, com.google.gson.JsonParser.parseString(args.toString()).asJsonObject, "gemini-live")
                                shared.executor.execute(call)
                            } finally {
                                com.jarvis.assistant.gmail.EmailActionCoordinator.activeUserInstructionText = null
                            }
                            result.put("success", res.isOk)
                            result.put("message", res.text.take(12_000))
                            if (res is com.jarvis.assistant.tools.ToolResult.Ok) {
                                val imageArtifacts = res.artifacts.filter { it.mime.startsWith("image/", ignoreCase = true) }
                                if (imageArtifacts.isNotEmpty()) {
                                    val firstImg = imageArtifacts.first()
                                    com.jarvis.assistant.tools.image.ImageSession.lastGenerated = firstImg.path
                                    val imgLines = imageArtifacts.joinToString("\n") { art ->
                                        com.jarvis.assistant.ui.chat.ChatImageRefs.line(art.path, spokenRequest.ifBlank { art.name })
                                    }
                                    val msg = res.text.take(600).ifBlank { "Here is your generated image." } + "\n\n" + imgLines
                                    JarvisApp.instance.chatRepository.addTurn(spokenRequest.ifBlank { "Voice: $name" }, msg)
                                    try {
                                        startActivity(Intent(this@JarvisConversationService, com.jarvis.assistant.ui.chat.ChatAttachmentPreviewActivity::class.java).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            putExtra(com.jarvis.assistant.ui.chat.ChatAttachmentPreviewActivity.EXTRA_PATH, firstImg.path)
                                            putExtra(com.jarvis.assistant.ui.chat.ChatAttachmentPreviewActivity.EXTRA_NAME, firstImg.name)
                                            putExtra(com.jarvis.assistant.ui.chat.ChatAttachmentPreviewActivity.EXTRA_MIME, firstImg.mime)
                                        })
                                    } catch (_: Exception) { }
                                }
                                val nonImageArtifacts = res.artifacts.filter { !it.mime.startsWith("image/", ignoreCase = true) }
                                nonImageArtifacts.forEach { art ->
                                    val f = java.io.File(art.path)
                                    if (f.isFile) com.jarvis.assistant.gmail.EmailActionCoordinator.stageFileForCurrentTurn(f)
                                }
                                if (name in setOf("reply_to_email", "create_gmail_draft", "generate_pdf_report") || nonImageArtifacts.isNotEmpty()) {
                                    serviceScope.launch(Dispatchers.IO) {
                                        com.jarvis.assistant.gmail.EmailActionCoordinator(applicationContext).flushStagedToChatTurn(
                                            turnId = null,
                                            fallbackUserLabel = spokenRequest.ifBlank { "Voice: $name" },
                                            fallbackResponseText = res.text.take(6_000)
                                        )
                                    }
                                    if (name == "make_video") {
                                        val firstVid = nonImageArtifacts.firstOrNull { it.mime.startsWith("video/", ignoreCase = true) }
                                        if (firstVid != null && JarvisApp.isAppForeground.value) {
                                            runCatching {
                                                startActivity(Intent(this@JarvisConversationService, com.jarvis.assistant.ui.chat.ChatAttachmentPreviewActivity::class.java).apply {
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    putExtra(com.jarvis.assistant.ui.chat.ChatAttachmentPreviewActivity.EXTRA_PATH, firstVid.path)
                                                    putExtra(com.jarvis.assistant.ui.chat.ChatAttachmentPreviewActivity.EXTRA_NAME, firstVid.name)
                                                    putExtra(com.jarvis.assistant.ui.chat.ChatAttachmentPreviewActivity.EXTRA_MIME, firstVid.mime)
                                                })
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                        Log.w("JarvisService", "Unknown toolCall name: $name")
                        result.put("success", false)
                        result.put("message", "Unknown tool: $name")
                        }
                    }
                }

                if (isAutomationTool && name != "task_completed") {
                    val toolSuccess = result.optBoolean("success", true)
                    com.jarvis.assistant.automation.agent.AgentTaskEngine.recordVerifiedStep(
                        name,
                        result.optString("message", "Tool action completed"),
                        result.optBoolean("verified", false)
                    )
                    if (!toolSuccess) {
                        com.jarvis.assistant.automation.agent.AgentTaskEngine.failCurrentStep(
                            result.optString("message", "Tool action failed"),
                            blocked = result.optBoolean("requires_confirmation", false)
                        )
                    }
                    val recentOtp = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.getRecentOtp()
                    val otpNotice = if (recentOtp != null) " [SYSTEM OTP DETECTED: '$recentOtp']" else ""
                    val goalObj = com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(autonomousTaskGoal)
                    val bulkNotice = if (goalObj.isBulkAction) " [PERSISTENT BULK ACTION MODE: Goal involves '${goalObj.bulkKeywords.joinToString()}'. Process ALL matching items by scrolling down iteratively! Do NOT declare completion after only one screen.]" else ""
                    result.put("step_number", autonomousStepCount)
                    result.put("autonomous_goal", autonomousTaskGoal)

                    // Give the model the authoritative plan after every automation action.
                    // Previously the plan lived only in the overlay; the continuation prompt
                    // asked for the next action without supplying the actual pending steps.
                    val taskContext = com.jarvis.assistant.automation.agent.AgentTaskEngine.current()
                    if (taskContext != null) {
                        val taskMapJson = org.json.JSONArray()
                        taskContext.steps.forEach { step ->
                            taskMapJson.put(JSONObject().apply {
                                put("step_id", step.stepId)
                                put("title", step.title)
                                put("status", step.status.name)
                                put("expected_result", step.expectedResult)
                                step.actualResult?.let { put("actual_result", it) }
                                if (step.dependencies.isNotEmpty()) put("dependencies", org.json.JSONArray(step.dependencies))
                            })
                        }
                        val currentMappedStep = taskContext.steps.firstOrNull { it.stepId == taskContext.currentStepId }
                        result.put("task_map", taskMapJson)
                        result.put("task_map_progress", com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value?.progressPercentage ?: 0)
                        result.put("current_task_step", currentMappedStep?.title ?: "Verify the overall goal using fresh screen evidence")
                        result.put("current_task_step_expected_result", currentMappedStep?.expectedResult ?: "The complete requested outcome is visibly confirmed")
                        result.put("pending_task_steps", org.json.JSONArray(
                            taskContext.steps.filter { it.status != com.jarvis.assistant.automation.agent.TaskStepStatus.COMPLETED }.map { it.title }
                        ))
                    }
                    if (toolSuccess) consecutiveToolFailures = 0 else consecutiveToolFailures++
                    val toolSig = name + ":" + normalizedArgsSignature(args)
                    if (name != "scroll_screen" && toolSig == lastToolSignature) sameToolRepeatCount++
                    else { lastToolSignature = toolSig; sameToolRepeatCount = 1 }
                    val recoveryRequired = consecutiveToolFailures >= MAX_CONSECUTIVE_FAILURES ||
                        (sameToolRepeatCount >= 3 && !isInstagramBulkTask())
                    if (recoveryRequired) {
                        com.jarvis.assistant.automation.agent.AgentTaskEngine.failCurrentStep(
                            "Repeated failure or duplicate action detected. Re-observe the current screen and re-plan with a different grounded approach before retrying.",
                            blocked = false
                        )
                        result.put("autonomous_status", "RECOVERING")
                        result.put("system_directive", "RECOVERY REQUIRED: Do not repeat the same tool call or target blindly. Inspect the current screen and task map, determine whether the previous action already took effect, then choose a different safe route or wait for the required UI condition. Continue the original task from its last verified checkpoint. If a real permission, login, or user decision is required, pause at that exact step.")
                    } else if (toolSuccess) {
                        result.put("autonomous_status", "EXECUTED")
                        result.put("system_directive", "AUTONOMOUS STEP $autonomousStepCount EXECUTED. OVERARCHING GOAL: '$autonomousTaskGoal'$otpNotice$bulkNotice. The authoritative ordered task_map, current_task_step, expected result, and pending_task_steps are included in this tool result. Follow that map in order: complete the CURRENT step with fresh observable evidence before advancing; do not skip pending steps or repeat completed ones. If a step needs several UI actions, continue those actions until its expected result is verified. If the map is incomplete, re-plan by adding missing steps while preserving completed steps. Inspect the screen after every action. Continue until the entire original goal is achieved; call task_completed only after final verification.")
                    } else {
                        result.put("autonomous_status", "FAILED")
                        val failMsg = result.optString("message", "Action failed")
                        result.put("system_directive", "CRITICAL WARNING: STEP $autonomousStepCount FAILED ($failMsg)$otpNotice. You MUST NOT claim the action succeeded, do NOT say you completed it, and do NOT call task_completed! Either retry the action, tap the field to focus it first, or truthfully inform the user.")
                    }
                }

                            logToolAction(name, args, result)
                            if (maybeRetryTool(callId, name, args, result)) return@withTimeout
                            deliverToolResult(callId, name, result)
                        }
                    } catch (e: TimeoutCancellationException) {
                        Log.e("JarvisService", "Tool call '$name' (callId=$callId) timed out after 25 seconds.")
                        val timeoutResult = JSONObject().apply {
                            put("success", false)
                            put("message", "Tool execution timed out after 25 seconds.")
                        }
                        deliverToolResult(callId, name, timeoutResult)
                    } catch (e: CancellationException) {
                        Log.i("JarvisService", "Tool call '$name' (callId=$callId) was cancelled.")
                        throw e
                    } catch (e: Exception) {
                        Log.e("JarvisService", "Tool call '$name' execution failed: ${e.message}", e)
                        val errResult = JSONObject().apply {
                            put("success", false)
                            put("message", "Error: ${e.message}")
                        }
                        deliverToolResult(callId, name, errResult)
                    } finally {
                        isExecutingTool = false
                    }
                }
            } finally {
                if (thisJob != null) activeToolJobs.remove(thisJob)
            }
        }
        activeToolJob = job
    }



    private suspend fun verifyTaskCompletionLocally(goal: String): Pair<Boolean, String> {
        if (isGoogleFlowCreationTask) {
            return (flowPromptVerified && flowGenerationVerified) to
                if (flowPromptVerified && flowGenerationVerified) "Flow prompt and generated/processing item were verified" else "Flow output evidence is incomplete"
        }

        val service = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
            ?: return false to "Accessibility service is unavailable"
        val root = service.getActiveRootNode()
            ?: return false to "The active application screen is unavailable"
        val packageName = root.packageName?.toString().orEmpty().lowercase(Locale.ROOT)
        val elements = com.jarvis.assistant.vision.UiGroundingEngine().scanScreen(root)
        val signature = com.jarvis.assistant.automation.agent.ScreenSignatureCalculator.computeSignature(root)
        val summary = com.jarvis.assistant.vision.UiGroundingEngine().formatElementsSummary(elements, root)
        com.jarvis.assistant.automation.agent.AgentTaskEngine.observe(signature, packageName, summary)

        if (com.jarvis.assistant.automation.agent.AgentTaskEngine.isCancelled()) {
            return false to "The task was cancelled"
        }
        val normalizedGoal = com.jarvis.assistant.automation.agent.AgentTaskEngine.normalize(goal)
        val goalModel = com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(goal)
        if (goalModel.isBulkAction) {
            val task = com.jarvis.assistant.automation.agent.AgentTaskEngine.current()
            val endObserved = task?.completionEvidence == com.jarvis.assistant.automation.agent.AgentTaskEngine.CompletionEvidence.END_REACHED
            val processed = task?.processedItemSignatures?.size ?: 0
            return (endObserved && processed > 0) to
                if (endObserved && processed > 0) "Reached list end after verifying $processed unique items" else "Bulk completion lacks verified per-item outcomes and end-of-list evidence (tracked items: $processed)"
        }

        val expectedPackage = expectedPackageForTask(goal)?.lowercase(Locale.ROOT)
        if (expectedPackage != null && !packageName.contains(expectedPackage)) {
            return false to "Foreground app is '$packageName'; expected an app matching '$expectedPackage'"
        }

        val openIntent = listOf("open", "launch", "start", "kholo", "khol do", "app kholo")
            .any(normalizedGoal::contains)
        val expectedAppWords = when {
            expectedPackage == "spotify" -> setOf("spotify")
            expectedPackage == "instagram" -> setOf("instagram", "insta")
            expectedPackage == "chrome" -> setOf("chrome", "browser", "google")
            expectedPackage == "com.google.android.gm" -> setOf("gmail", "email")
            else -> setOf(expectedPackage.orEmpty().substringAfterLast('.'))
        }
        val openTargetTerms = normalizedGoal.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }
            .filterNot { it in expectedAppWords || it in setOf("jarvis", "please", "open", "launch", "start", "app", "the", "khol", "kholo", "do") }
        if (expectedPackage != null && openIntent) {
            if (openTargetTerms.isEmpty()) return true to "Expected application is foreground: $packageName"
            val destinationMatched = elements.any { item ->
                !item.isEditable && item.hasTextOrDesc &&
                    openTargetTerms.all { item.primaryLabel.lowercase(Locale.ROOT).contains(it) }
            }
            if (destinationMatched) return true to "Expected app is foreground and requested destination is visible"
        }

        val targetTerms = normalizedGoal.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }
            .filterNot { it in setOf("jarvis", "please", "open", "launch", "start", "spotify", "youtube", "instagram", "playlist", "meri", "mera", "par", "mein", "find", "search", "look", "song", "track", "play", "karo", "kar", "do", "dhundo", "dhoondh", "liked", "reels", "posts", "unlike", "all", "every", "the", "for", "and", "with", "aur", "ko", "pe", "se", "ke", "ki", "ka", "bajao", "wale", "wali") }
        val matchingVisibleItems = elements.filter { item ->
            !item.isEditable && item.hasTextOrDesc && targetTerms.isNotEmpty() &&
                targetTerms.all { term -> item.primaryLabel.lowercase(Locale.ROOT).contains(term) }
        }

        val playbackRequested = listOf("play", "play karo", "play it", "bajao").any(normalizedGoal::contains)
        if (playbackRequested) {
            val spotifyOrYoutube = packageName.contains("spotify") || packageName.contains("youtube")
            if (!spotifyOrYoutube || matchingVisibleItems.size != 1) {
                return false to "Could not uniquely match the requested track in the active player"
            }
            val playbackEvidence = elements.any { item ->
                val label = item.primaryLabel.lowercase(Locale.ROOT)
                label.contains("pause") || label.contains("now playing") || label.contains("currently playing")
            }
            return playbackEvidence to if (playbackEvidence) "Unique requested track is visible and player exposes a pause/playing state" else "Requested track is visible, but active playback is not confirmed"
        }

        val searchRequested = listOf("search", "find", "look for", "dhundo", "dhoondh", "talaash").any(normalizedGoal::contains)
        if (searchRequested && matchingVisibleItems.size == 1) {
            return true to "One visible, non-editable result matches the requested terms"
        }

        if (openIntent && expectedPackage != null) {
            return false to "The app is foreground, but the requested destination is not verified"
        }
        return false to "No local verifier is available for this goal type"
    }

    private suspend fun executeSerializedTaskMutation(name: String, operation: suspend () -> Boolean): Boolean =
        com.jarvis.assistant.automation.agent.AgentTaskEngine.executeUiMutation(name, operation)

    private fun isFlowCreationIntent(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        val mentionsCreation = listOf("create", "make", "generate", "video", "prompt", "submit", "film").any(lower::contains)
        return mentionsCreation
    }

    private suspend fun waitForWebDestination(
        orchestrator: com.jarvis.assistant.vision.VisualTaskOrchestrator,
        expectedUrl: String
    ): Pair<Boolean, String> {
        val expectedHost = Uri.parse(expectedUrl).host?.lowercase(Locale.ROOT).orEmpty()
        val isFlow = expectedHost.contains("flow.google") || expectedUrl.contains("flow.google", ignoreCase = true)
        var latestSummary = ""
        repeat(12) {
            delay(300)
            val service = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
            val root = service?.getActiveRootNode()
            val packageName = root?.packageName?.toString().orEmpty()
            if (packageName.contains("chrome", ignoreCase = true) || packageName.contains("browser", ignoreCase = true)) {
                latestSummary = orchestrator.inspectScreen(waitForContent = true)
                val summary = latestSummary.lowercase(Locale.ROOT)
                val pageVisible = if (isFlow) {
                    listOf("what do you want to create", "start creating or drop media", "long live the process", "google flow can make mistakes", "new project")
                        .any(summary::contains)
                } else {
                    expectedHost.isBlank() || summary.contains(expectedHost) || summary.contains("${expectedHost.substringBefore('.')}")
                }
                if (pageVisible) return true to latestSummary
            }
        }
        return false to latestSummary
    }

    private fun isStopCommand(text: String): Boolean {
        val clean = text.lowercase(Locale.ROOT).trim()
        // Keep stop phrases short and language-flexible so a user can interrupt a task naturally.
        val patterns = listOf(
            "stop", "stop talking", "stop speaking", "shut up", "shut down",
            "ruk jao", "ruko", "ruk ja", "bas karo", "bas ab", "band karo",
            "band ho jao", "band ho ja", "chup ho jao", "chup karo",
            "बंद हो जाओ", "बंद हो जा", "बंद करो", "रुक जाओ", "रुको", "चुप हो जाओ",
            "cancel", "abort", "pause", "thahar", "hold on", "enough", "quiet"
        )
        val matched = patterns.firstOrNull { containsPhrase(clean, it) } ?: return false
        val matchIndex = clean.indexOf(matched)
        val precedingWords = clean.take(matchIndex).trim().split(Regex("\\s+")).takeLast(3)
        if (precedingWords.any { it in setOf("not", "dont", "don't", "never", "without", "mat", "nahi") }) {
            return false
        }
        return true
    }

    /**
     * Processes all queued tool calls after speaker verification completes.
     * If [verified] is true, each queued tool call is executed via handleToolCallExecution.
     * If [verified] is false, each queued tool call gets an "access denied" error response.
     */
    private fun processPendingToolCalls(verified: Boolean) {
        var pending = pendingToolCalls.poll()
        while (pending != null) {
            val tc = pending
            if (verified) {
                Log.i("JarvisService", "EXECUTING queued tool call '${tc.name}' (callId=${tc.callId}): Owner verified.")
                handleToolCallExecution(tc.callId, tc.name, tc.args)
            } else {
                Log.w("JarvisService", "REJECTED queued tool call '${tc.name}' (callId=${tc.callId}): Speaker is NOT verified owner.")
                liveWebSocket?.sendToolResponse(tc.callId, tc.name, JSONObject().put("error", "Access denied: Voice does not match owner."))
            }
            pending = pendingToolCalls.poll()
        }
    }

    private fun checkAndExecuteCommand(userSpeech: String) {
        val cleanSpeech = userSpeech.trim()
        if (cleanSpeech.isBlank() || (!isCurrentVoiceTurnAuthorized() && !isAutonomousTaskRunning)) return

        if (cleanSpeech.lowercase(Locale.ROOT).matches(Regex(".*\\b(stop|cancel task|cancel automation|bas karo|ruk jao)\\b.*"))) {
            com.jarvis.assistant.automation.agent.AgentTaskEngine.requestCancellation()
            autonomousLoopJob?.cancel()
            activeToolJobs.forEach { it.cancel() }
            activeToolJob?.cancel()
            isAutonomousTaskRunning = false
            lastHandledCommandText = cleanSpeech
            announce("Okay, I stopped the current task.")
            return
        }
        if (hasExecutedCommandInCurrentTurn || cleanSpeech == lastHandledCommandText) return

        if (ownerVoiceGateOn() && !isCurrentTurnOwnerVoiceVerified) {
            Log.w("JarvisService", "BLOCKED local command execution: Speaker is not verified owner! ('$cleanSpeech')")
            return
        }

        Log.d("JarvisService", "checkAndExecuteCommand: '$cleanSpeech'")

        val app = application as? JarvisApp ?: return
        if (tryUdnVoice(cleanSpeech)) return
        if (tryMindFreshVoice(cleanSpeech)) return

        val isAwaitingConfirm = app.whatsAppAssistant.hasPendingDraft() || pendingGenericCommand != null
        val isAwaitingDisambig = app.whatsAppAssistant.isAwaitingDisambiguation()

        val parsed = com.jarvis.assistant.automation.command.CommandParser.parse(
            input = cleanSpeech,
            isAwaitingConfirmation = isAwaitingConfirm,
            isAwaitingDisambiguation = isAwaitingDisambig
        )

        val cmd = parsed.command

        // A generic pending confirmation (e.g. an unclear "play X" request) takes
        // priority over a WhatsApp draft confirmation if somehow both are pending.
        if (cmd is com.jarvis.assistant.automation.command.JarvisCommand.ConfirmAction && pendingGenericCommand != null) {
            lastHandledCommandText = cleanSpeech
            val genericCmd = pendingGenericCommand
            pendingGenericCommand = null
            if (cmd.confirmed && genericCmd != null) {
                Log.i("JarvisService", "User confirmed pending command: $genericCmd")
                executeDetectedCommand(genericCmd, cleanSpeech)
            } else {
                Log.i("JarvisService", "User cancelled pending command: $genericCmd")
                announce("Okay, I won't do that.")
            }
            return
        }

        if (cmd != null && parsed.confidence >= 0.90f) {
            // Vague YouTube requests are played straight away; Jarvis does not ask for confirmation.

            lastHandledCommandText = cleanSpeech
            Log.i("JarvisService", "USER TEXT → Detected command [${parsed.matchedPattern}] confidence=${parsed.confidence}: $cmd")
            executeDetectedCommand(cmd, cleanSpeech)
        } else {
            Log.d("JarvisService", "No command match from user text (confidence=${parsed.confidence})")
        }
    }

    /**
     * Speaks a short message locally via TTS and also surfaces it in the chat/event UI,
     * used for quick confirmations/cancellations that don't need a full Gemini round-trip.
     */
    /**
     * Device Network commands ("open Chatbox on my tablet", "what's the battery of my laptop"). Claims the turn only
     * for explicit remote-device requests and speaks the device's actual reported result, never just "sent".
     */
    private fun tryUdnVoice(text: String): Boolean {
        if (!com.jarvis.assistant.udn.UdnVoiceRouter.matches(applicationContext, text)) return false
        automationHandledTurn = true
        hasExecutedCommandInCurrentTurn = true
        lastHandledCommandText = text
        lastCommandExecutionTime = System.currentTimeMillis()
        lastRealInteractionTime = lastCommandExecutionTime
        suppressAudioUntilTurnComplete = true
        audioPlayer?.flush()
        serviceScope.launch {
            val reply = try {
                com.jarvis.assistant.udn.UdnVoiceRouter.handle(applicationContext, text)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("JarvisService", "UDN voice command failed: ${e.javaClass.simpleName}")
                "I couldn't complete that device command."
            }
            announce(reply)
            speakAnnouncement(reply)
        }
        return true
    }

    /** Games by voice: MindFresh answers on-device and returns false for anything that is not about games. */
    private fun tryMindFreshVoice(text: String): Boolean {
        val reply = try {
            com.jarvis.assistant.mindfresh.play.ui.MindFreshChatBridge.handle(applicationContext, text)
        } catch (e: Exception) {
            Log.e("JarvisService", "MindFresh voice command failed: ${e.javaClass.simpleName}")
            null
        } ?: return false
        automationHandledTurn = true
        hasExecutedCommandInCurrentTurn = true
        lastHandledCommandText = text
        lastCommandExecutionTime = System.currentTimeMillis()
        lastRealInteractionTime = lastCommandExecutionTime
        suppressAudioUntilTurnComplete = true
        audioPlayer?.flush()
        announce(reply)
        speakAnnouncement(reply)
        return true
    }

    private fun announce(message: String) {
        serviceScope.launch { _events.emit(message) }
    }

    /**
     * Dual-Path Execution Engine:
     * When user speech parsing doesn't trigger a command due to background noise or slight transcription variances,
     * Gemini Live's natural language comprehension reliably recognizes the user's intent and speaks the standardized
     * action phrase (e.g., "Opening vercel.com in browser", "Searching for techno gamers on google", "Playing Tadipaar on YouTube",
     * "Sending WhatsApp message to Rahul: hello", "Calling Mom").
     *
     * This handler parses those standardized phrases and executes them immediately.
     * Guarded by [hasExecutedCommandInCurrentTurn] to prevent duplicate execution in the same turn.
     */
    private fun checkAssistantTextForCommands(assistantText: String) {
        if (hasExecutedCommandInCurrentTurn || (System.currentTimeMillis() - lastCommandExecutionTime < 3500L)) return
        val rawClean = assistantText.trim()
        val clean = rawClean.lowercase(java.util.Locale.ROOT).trimEnd('.', '!', '?', ',', ' ')
        if (clean.isBlank() || clean == lastHandledAssistantCommand) return

        var command: com.jarvis.assistant.automation.command.JarvisCommand? = null
        var matchSource = ""

        // --- 1. Flashlight ---
        val app = application as? JarvisApp
        val isHardwareTorchOn = app?.phoneControlManager?.isTorchOn ?: false
        if ((clean.contains("turning on") || clean.contains("turned on") || clean.contains("torch on") || clean.contains("flash on") || ((clean.contains("already on") || clean.contains("already turned on")) && !isHardwareTorchOn)) && (clean.contains("flash") || clean.contains("torch") || clean.contains("it"))) {
            command = com.jarvis.assistant.automation.command.JarvisCommand.Flash(true)
            matchSource = "ASSISTANT_FLASH_ON"
        } else if ((clean.contains("turning off") || clean.contains("turned off") || clean.contains("torch off") || clean.contains("flash off") || ((clean.contains("already off") || clean.contains("already turned off")) && isHardwareTorchOn)) && (clean.contains("flash") || clean.contains("torch") || clean.contains("it"))) {
            command = com.jarvis.assistant.automation.command.JarvisCommand.Flash(false)
            matchSource = "ASSISTANT_FLASH_OFF"
        }

        // --- 2. Brightness ---
        else if (clean.startsWith("setting brightness") || clean.startsWith("adjusting brightness") || clean.startsWith("increasing brightness") || clean.startsWith("decreasing brightness")) {
            val numMatch = Regex("(\\d{1,3})\\s*(?:%|percent)?\\b").find(clean)
            if (numMatch != null) {
                val level = numMatch.groupValues[1].toIntOrNull() ?: 50
                command = com.jarvis.assistant.automation.command.JarvisCommand.Brightness(level)
                matchSource = "ASSISTANT_BRIGHTNESS_SET"
            } else if (clean.contains("increas")) {
                command = com.jarvis.assistant.automation.command.JarvisCommand.Brightness(0, isRelative = true, delta = 20)
                matchSource = "ASSISTANT_BRIGHTNESS_UP"
            } else if (clean.contains("decreas")) {
                command = com.jarvis.assistant.automation.command.JarvisCommand.Brightness(0, isRelative = true, delta = -20)
                matchSource = "ASSISTANT_BRIGHTNESS_DOWN"
            }
        }

        // --- 3. Volume ---
        else if (clean.startsWith("setting volume") || clean.startsWith("adjusting volume") || clean.startsWith("increasing volume") || clean.startsWith("decreasing volume") || clean.startsWith("muting")) {
            val numMatch = Regex("(\\d{1,3})\\s*(?:%|percent)?\\b").find(clean)
            if (numMatch != null) {
                val level = numMatch.groupValues[1].toIntOrNull() ?: 50
                command = com.jarvis.assistant.automation.command.JarvisCommand.Volume(level)
                matchSource = "ASSISTANT_VOLUME_SET"
            } else if (clean.contains("increas")) {
                command = com.jarvis.assistant.automation.command.JarvisCommand.Volume(0, isRelative = true, delta = 1)
                matchSource = "ASSISTANT_VOLUME_UP"
            } else if (clean.contains("decreas")) {
                command = com.jarvis.assistant.automation.command.JarvisCommand.Volume(0, isRelative = true, delta = -1)
                matchSource = "ASSISTANT_VOLUME_DOWN"
            } else if (clean.contains("mut")) {
                command = com.jarvis.assistant.automation.command.JarvisCommand.Volume(0)
                matchSource = "ASSISTANT_VOLUME_MUTE"
            }
        }

        // --- 4. Web Search: "Searching for [topic] on Google", "Searching google for [topic]" ---
        else if (clean.startsWith("searching for ") || clean.startsWith("searching google for ")) {
            val searchMatch = Regex("^(?:searching\\s+for\\s+|searching\\s+google\\s+for\\s+)(.+?)(?:\\s+(?:on\\s+google|in\\s+browser))?$").find(clean)
            if (searchMatch != null) {
                val query = searchMatch.groupValues[1].trim()
                if (query.isNotBlank() && query.length > 1) {
                    command = com.jarvis.assistant.automation.command.JarvisCommand.SearchWeb(query)
                    matchSource = "ASSISTANT_WEB_SEARCH"
                }
            }
        }

        // --- 5. YouTube Play: "Playing [song] on YouTube", "Playing your favorite song, [song], on YouTube" ---
        else if (clean.startsWith("playing ")) {
            val ytMatch = Regex("^(?:playing\\s+(?:your\\s+favou?rite\\s+song,\\s+)?)(.+?)(?:\\s*,?\\s*on\\s+youtube)?$").find(clean)
            if (ytMatch != null) {
                val song = ytMatch.groupValues[1].trim().trimEnd(',', '!')
                if (song.isNotBlank()) {
                    val finalSong = if (song.equals("music", ignoreCase = true) || song.equals("video", ignoreCase = true) ||
                        song.equals("a video", ignoreCase = true) || song.equals("a song", ignoreCase = true)) {
                        (application as? JarvisApp)?.memoryManager?.resolveSongQuery("my favorite song") ?: "my favorite song"
                    } else {
                        song
                    }
                    command = com.jarvis.assistant.automation.command.JarvisCommand.PlayYouTube(finalSong)
                    matchSource = "ASSISTANT_YOUTUBE_PLAY"
                }
            }
        }

        // --- 5b. YouTube Subscribe: "Subscribing to this channel!" ---
        else if (clean.startsWith("subscribing")) {
            command = com.jarvis.assistant.automation.command.JarvisCommand.SubscribeChannel
            matchSource = "ASSISTANT_YOUTUBE_SUBSCRIBE"
        }

        // --- 5c. YouTube Fullscreen: "Switching to full screen!" ---
        else if (clean.contains("full screen") || clean.contains("fullscreen")) {
            command = com.jarvis.assistant.automation.command.JarvisCommand.ToggleFullscreen
            matchSource = "ASSISTANT_YOUTUBE_FULLSCREEN"
        }

        // --- 5d. WhatsApp Delete: "Deleting the last message for everyone!" / "Deleting the last message!" ---
        else if (clean.startsWith("deleting")) {
            val forEveryone = clean.contains("everyone")
            val contactMatch = Regex("(?:to|for|from)\\s+([a-zA-Z0-9\\s]+?)(?:\\s+(?:for|from)\\s+everyone)?$").find(clean)
            val contact = contactMatch?.groupValues?.getOrNull(1)?.trim()
                ?.takeIf { it.isNotBlank() && it != "everyone" && it != "me" }
            command = com.jarvis.assistant.automation.command.JarvisCommand.WhatsAppDeleteMessage(contact, forEveryone)
            matchSource = "ASSISTANT_WHATSAPP_DELETE"
        }

        // --- 6. WhatsApp Message: "Sending WhatsApp message to [Contact]: [Message]" ---
        else if (clean.startsWith("sending whatsapp message to ") || clean.startsWith("sending message to ")) {
            val waMatch = Regex("^(?:sending\\s+whatsapp\\s+message\\s+to\\s+|sending\\s+message\\s+to\\s+)([a-zA-Z0-9\\s]+?):\\s*(.+)$", RegexOption.IGNORE_CASE).find(rawClean)
            if (waMatch != null) {
                val contact = waMatch.groupValues[1].trim()
                val message = waMatch.groupValues[2].trim()
                if (contact.isNotBlank() && message.isNotBlank()) {
                    command = com.jarvis.assistant.automation.command.JarvisCommand.WhatsAppMessage(contact, message)
                    matchSource = "ASSISTANT_WHATSAPP_SEND"
                }
            }
        }

        // --- 7. Website Navigation: "Opening [url] in browser", "Opening website [url]" ---
        else if (clean.startsWith("opening ") && (clean.contains("in browser") || clean.contains("in chrome") || clean.contains("website") || clean.contains(".com") || clean.contains(".org") || clean.contains(".dev") || clean.contains(".in") || clean.contains(".net") || clean.contains(".io"))) {
            val urlMatch = Regex("^(?:opening\\s+website\\s+|opening\\s+)(.+?)(?:\\s+in\\s+browser|\\s+in\\s+chrome|\\s+website)?$").find(clean)
            if (urlMatch != null) {
                val target = urlMatch.groupValues[1].trim()
                val normalizedUrl = com.jarvis.assistant.automation.phone.DomainNormalizer.normalizeToUrl(target)
                command = com.jarvis.assistant.automation.command.JarvisCommand.OpenWebUrls(listOf(normalizedUrl))
                matchSource = "ASSISTANT_OPEN_WEBSITE"
            }
        }

        // --- 8. Phone / WhatsApp Call: "Calling [Contact]", "Calling [Contact] on WhatsApp" ---
        else if (clean.startsWith("calling ")) {
            val callMatch = Regex("^calling\\s+([a-zA-Z0-9\\s+]+?)(?:\\s+on\\s+whatsapp)?$").find(clean)
            if (callMatch != null) {
                val target = callMatch.groupValues[1].trim()
                if (target.isNotBlank() && target.length >= 2 && !listOf("it", "that", "you", "someone").contains(target)) {
                    command = if (clean.contains("whatsapp")) {
                        com.jarvis.assistant.automation.command.JarvisCommand.WhatsAppCall(target, video = false)
                    } else {
                        com.jarvis.assistant.automation.command.JarvisCommand.PhoneCall(target)
                    }
                    matchSource = "ASSISTANT_CALL"
                }
            }
        }

        // --- 9. App Launch: "Opening [App Name]" (fallback if not a website or Study Board) ---
        else if (clean.startsWith("opening ")) {
            val appMatch = Regex("^opening\\s+([a-zA-Z0-9\\s]+?)(?:\\s+app)?$").find(clean)
            if (appMatch != null) {
                val app = appMatch.groupValues[1].trim()
                if (app.isNotBlank() && !listOf("website", "tab", "browser", "chrome", "study board", "the study board").contains(app)) {
                    command = com.jarvis.assistant.automation.command.JarvisCommand.OpenApp(app)
                    matchSource = "ASSISTANT_OPEN_APP"
                }
            }
        }

        // --- 10. Background Transition: "Going to the background", "I am going to the background" ---
        else if (clean.contains("going to the background") || clean.contains("going in the background") || clean.contains("going to background")) {
            command = com.jarvis.assistant.automation.command.JarvisCommand.GoToBackground
            matchSource = "ASSISTANT_BACKGROUND"
        }

        if (command != null) {
            lastHandledAssistantCommand = clean
            Log.i("JarvisService", "ASSISTANT TEXT → Detected hardware command [$matchSource]: $command")
            executeDetectedCommand(command, "assistant: $clean")
        }
    }

    private fun executeDetectedCommand(command: com.jarvis.assistant.automation.command.JarvisCommand, source: String) {
        if (command is com.jarvis.assistant.automation.command.JarvisCommand.GoToBackground) {
            minimizeToHomeScreen()
            enterStandby(announce = false)
            return
        }
        hasExecutedCommandInCurrentTurn = true
        lastCommandExecutionTime = System.currentTimeMillis()
        suppressAudioUntilTurnComplete = false
        if (command is com.jarvis.assistant.automation.command.JarvisCommand.PlayYouTube) {
            audioPlayer?.flush()
        }
        val app = application as? JarvisApp ?: return

        serviceScope.launch {
            try {
                val result = app.commandExecutor.execute(command)
                Log.i("JarvisService", "Command executed (source: $source, length=${result.length})")
                app.memoryManager.addShortTermTurn(source, result)
                if (command is com.jarvis.assistant.automation.command.JarvisCommand.TypeText) {
                    // The local engine owns this turn, so its real outcome (verified, blocked or failed) is what the user hears.
                    announce(result)
                    speakAnnouncement(result)
                } else if (command is com.jarvis.assistant.automation.command.JarvisCommand.StudyBoardAction) {
                    // Silence Gemini's parallel spoken answer so only Study Board's live teacher voice speaks cleanly.
                    audioPlayer?.flush()
                    if (command.toolName == com.jarvis.assistant.study.StudyTools.EXPLAIN ||
                        command.action in setOf(
                            "play", "replay_step", "replay_all", "next", "previous", "select_step",
                            "explain_with_diagram", "explain_why", "explain_simpler", "memory_trick",
                            "start_quiz", "next_quiz_question"
                        )
                    ) {
                        scheduleStandbyAfterStudyBoardHandoff()
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("JarvisService", "Command execution FAILED: ${e.message}", e)
                if (command is com.jarvis.assistant.automation.command.JarvisCommand.TypeText) {
                    val failure = "I couldn't finish typing because something went wrong."
                    announce(failure)
                    speakAnnouncement(failure)
                }
            }
        }
    }

    private fun finalizeTurn() {
        val rawReply = currentTurnAssistantText.toString().trim()
        val reply = rawReply.replace(Regex("\\s+"), " ")
        val rawQuery = currentTurnUserText.toString().trim()
        val query = rawQuery.replace(Regex("\\s+"), " ")
        val app = application as? JarvisApp

        if (query.isNotEmpty()) {
            app?.memoryManager?.learnPreferencesFromConversation(query)
        }

        if (reply.isNotEmpty() && app != null) {
            val isOwnerCheckPassed = !ownerVoiceGateOn() || isCurrentTurnOwnerVoiceVerified
            if (isOwnerCheckPassed) {
                // Spoken conversational queries and Jarvis voice responses do NOT go into ChatBox.
                // ChatBox is strictly reserved for Work Purpose (autonomous tasks, builds, code, and typed messages).
                com.jarvis.assistant.activitylog.ActivityLog.get(applicationContext).logConversation(query, reply)
                app.memoryManager.addShortTermTurn(
                    userText = query.ifEmpty { "Spoken user query" },
                    jarvisText = reply
                )
            }
        }
        currentTurnAssistantText.clear()
        currentTurnUserText.clear()
        _liveUserTranscript.value = ""
        _liveAssistantResponse.value = ""
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false
        consecutiveVoicedFrames = 0
        totalVoicedFramesInCurrentUtterance = 0
        hasExecutedCommandInCurrentTurn = false
        automationHandledTurn = false
        lastHandledCommandText = ""
        lastHandledAssistantCommand = ""
        val prefs = (application as? JarvisApp)?.preferences
        val isLeaseActive = (System.currentTimeMillis() - lastOwnerVerifiedTimestamp) < 30_000L
        isCurrentTurnOwnerVoiceVerified = true
        strictOwnerMatchedThisTurn = false
        pendingToolCalls.clear()
        synchronized(currentUtteranceAudioStream) { currentUtteranceAudioStream.reset() }
    }

    private fun stopActiveConversation(preserveDelegation: Boolean = false, keepPipelineForStandby: Boolean = false) {
        if (!preserveDelegation) {
            activeDelegationReturnIdentity = null
            delegationTurnCompletedPendingRestore = false
        }
        inactivityJob?.cancel()
        inactivityJob = null
        cancelAllActiveTools()
        com.jarvis.assistant.automation.agent.AgentTaskEngine.resetForSession()
        _isSessionOn.value = false
        _callStartedAtMs.value = null
        _isMicMuted.value = false
        finalizeTurn()
        com.jarvis.assistant.lifememory.LifeMemory.endOfConversation(applicationContext)

        currentTurnAssistantText.clear()
        currentTurnUserText.clear()
        selfEchoGuard.clear()
        pendingAuthorizedVoicePrompt = null
        pendingAuthorizedVoiceUserText = null
        suppressMicUploadUntilVoiceCommandComplete = false
        returnToStandbyAfterAuthorizedTurn = false
        preConnectAudioQueue.clear()
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false

        audioRecorder?.stop()
        audioRecorder = null
        if (!keepPipelineForStandby) {
            releaseWakeEngine()
        } else {
            wakePipeline?.setMuted(false)
        }

        audioPlayer?.flush()
        audioPlayer?.release()
        audioPlayer = null

        // Invalidate any lingering callbacks from the closing session immediately
        liveSessionGeneration.incrementAndGet()
        wsSessionGeneration.incrementAndGet()
        _isSwitchingVoice.value = false
        com.jarvis.assistant.identity.AIIdentityManager.audioSessions.revokeActive("stop_active_conversation")
        com.jarvis.assistant.identity.AIIdentityManager.clearAudioSignal()

        liveWebSocket?.disconnect()
        liveWebSocket = null
        releaseActiveCallWifiLock()

        setConversationState(ConversationState.IDLE)
        _connectionStatus.value = "READY"
        _audioLevel.value = 0f
        _audioFrequency.value = com.jarvis.assistant.audio.AudioFrequencyData()
        headsetAudioRouter?.stop()
    }

    /**
     * Sends Jarvis back to standby (listening only for "Jarvis") after the time chosen in Settings > Auto-Sleep.
     * By default the time counts from the last real conversation (something you said, something Jarvis said, or a
     * task running), so background noise cannot keep Jarvis awake. Jarvis never sleeps in the middle of a task.
     */
    private fun startInactivityTimer() {
        inactivityJob?.cancel()
        val startedAt = System.currentTimeMillis()
        activationTime = startedAt
        lastRealInteractionTime = startedAt
        inactivityJob = serviceScope.launch {
            while (isActive && _isSessionOn.value) {
                delay(5_000)
                val sleepSettings = com.jarvis.assistant.audio.AutoSleepSettings(applicationContext)
                val configuredMs = sleepSettings.timeoutSeconds * 1000L
                // All automatic standby transitions follow the user's configured Auto-Sleep timer.
                val timeoutMs = configuredMs
                if (timeoutMs <= 0L) continue
                val busy = isAutonomousTaskRunning ||
                    ChatboxHandoffTracker.isWorking() ||
                    com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value != null ||
                    autonomousLoopJob?.isActive == true || autonomousWaitingForUser ||
                    activeToolJobs.any { it.isActive } || isExecutingTool ||
                    macroJob?.isActive == true || pendingToolCalls.isNotEmpty() ||
                    audioPlayer?.isPlaying() == true || clashDirector.isActive ||
                    _conversationState.value == ConversationState.SPEAKING
                if (busy) continue
                val reference = if (sleepSettings.countFromWake) activationTime else lastRealInteractionTime
                if (System.currentTimeMillis() - reference >= timeoutMs) {
                    enterStandby(announce = false)
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Standby / wake-word listening (Pure Vosk - Continuous Streaming)
    // ---------------------------------------------------------------------

    private fun isWakePipelineActive(): Boolean = wakePipeline?.isRunning?.value == true

    private fun enterStandby(announce: Boolean = false) {
        val studySuppress = micTakenElsewhere()
        if (_isStandby.value) {
            // Already in standby: ensure wake listener stays paused if Study Board is narrating, otherwise alive.
            if (studySuppress) releaseWakeEngine()
            else if (!isWakePipelineActive()) startWakeListening()
            else wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.SLEEP_LISTENING)
            return
        }
        WakeKeepAlive.setEnabled(this, true)
        WakeKeepAlive.clearResumeNotification(this)
        abandonAudioDuckFocus()
        if (!com.jarvis.assistant.study.StudyBoardController.isBoardVisible.value) {
            com.jarvis.assistant.audio.JarvisSoundEffects.playStandbySound()
        }
        isPendingBackgroundTransition = false
        stopActiveConversation(keepPipelineForStandby = !studySuppress)
        currentTurnAssistantText.clear()
        currentTurnUserText.clear()
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false
        _isStandby.value = true
        standbyActivatedTime = System.currentTimeMillis()
        updateNotification()

        if (!studySuppress && isWakePipelineActive()) {
            wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.SLEEP_LISTENING)
            return
        }

        serviceScope.launch(Dispatchers.Main) {
            delay(500)
            if (_isStandby.value && !isWakePipelineActive() &&
                !micTakenElsewhere()
            ) {
                startWakeListening()
            }
        }
    }

    private fun handleChatDictationChanged(active: Boolean) {
        if (active) {
            releaseWakeEngine()
            audioRecorder?.stop()
            consecutiveVoicedFrames = 0
            preConnectAudioQueue.clear()
            return
        }
        // Give the recogniser time to close its stream before taking the microphone back.
        serviceScope.launch(Dispatchers.Main) {
            delay(400L)
            if (micTakenElsewhere()) return@launch
            if (_isSessionOn.value) {
                if (!textOnlySession) startCaptureNow()
            } else if (_isStandby.value && !isWakePipelineActive() && !isPhoneCallActive()) {
                startWakeListening()
            }
        }
    }

    private fun handleStudyBoardAudioChanged(active: Boolean) {
        serviceScope.launch(Dispatchers.Main) {
            if (active) {
                releaseWakeEngine()
                consecutiveVoicedFrames = 0
                preConnectAudioQueue.clear()
            } else if (_isStandby.value && !isWakePipelineActive() && !isPhoneCallActive() &&
                !micTakenElsewhere()
            ) {
                startWakeListening()
            }
        }
    }

    /** Hard Section I boundary: fully suspends standby wake listener while chatbox call or Telecom call owns the mic. */
    private fun suspendForExternalMicOwner() {
        serviceScope.launch(Dispatchers.Main) {
            if (_isStandby.value) releaseWakeEngine()
            com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.release(com.jarvis.assistant.audio.wake.MicOwner.WAKE_PIPELINE)
            consecutiveVoicedFrames = 0
            preConnectAudioQueue.clear()
        }
    }

    /** Restores standby wake cleanly after chatbox call or Telecom call disconnects. */
    private fun resumeAfterExternalMicOwner() {
        serviceScope.launch(Dispatchers.Main) {
            delay(300L)
            if (com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.isMicTakenOutsideWake() || micTakenElsewhere()) return@launch
            if (!_isSessionOn.value && _isStandby.value && !isWakePipelineActive() && !isPhoneCallActive()) {
                startWakeListening()
            }
        }
    }

    private fun scheduleStandbyAfterStudyBoardHandoff() {
        serviceScope.launch(Dispatchers.Main) {
            delay(450L)
            val deadline = System.currentTimeMillis() + 8_000L
            while (isActive && _isSessionOn.value &&
                (audioPlayer?.isPlaying() == true) &&
                System.currentTimeMillis() < deadline
            ) {
                delay(120L)
            }
            if (_isSessionOn.value && !isAutonomousTaskRunning && !autonomousWaitingForUser) {
                returnToStandbyAfterAuthorizedTurn = false
                suppressMicUploadUntilVoiceCommandComplete = false
                enterStandby(announce = false)
            }
        }
    }

    private fun exitStandbyListening(keepPipelineForActive: Boolean = false) {
        _isStandby.value = false
        if (keepPipelineForActive && isWakePipelineActive()) {
            wakePipeline?.setMuted(preferences.isMicMuted)
            wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.AWAKE)
        } else {
            releaseWakeEngine()
        }
    }

    /** Stops and releases the single-mic wake pipeline cleanly so repeated restarts never leak. */
    private fun releaseWakeEngine() {
        val pipeline = wakePipeline
        wakePipeline = null
        try { pipeline?.release() } catch (e: Exception) { Log.w("JarvisService", "Stopping wake pipeline: ${e.message}") }
    }

    /** Rebuilds the wake pipeline after a short pause (audio error or scheduled refresh). */
    private fun recycleWakeListening(reason: String, delayMs: Long = 400L) {
        Log.i("JarvisService", "Restarting wake pipeline: $reason")
        releaseWakeEngine()
        lastWakeRecycleAt = System.currentTimeMillis()
        serviceScope.launch(Dispatchers.Main) {
            delay(delayMs)
            if (_isStandby.value && !isWakePipelineActive() && !micTakenElsewhere()) {
                startWakeListening()
            }
        }
    }

    /** Every minute: renew the CPU lock, make sure standby is on, and make sure the wake pipeline is alive. */
    private fun startHeartbeat() {
        if (heartbeatJob?.isActive == true) return
        heartbeatJob = serviceScope.launch(Dispatchers.Main) {
            while (isActive) {
                delay(HEARTBEAT_MS)
                try { heartbeatTick() } catch (e: Exception) { Log.w("JarvisService", "Heartbeat: ${e.message}") }
            }
        }
    }

    private fun heartbeatTick() {
        renewWakeLock()
        if (!WakeKeepAlive.isEnabled(this) || isPhoneCallActive()) return
        if (!_isSessionOn.value && !_isStandby.value) {
            Log.w("JarvisService", "Heartbeat: neither a session nor standby is active; returning to standby")
            enterStandby(announce = false)
            return
        }
        if (_isStandby.value) {
            if (micTakenElsewhere()) {
                if (isWakePipelineActive()) releaseWakeEngine()
                return
            }
            if (!isWakePipelineActive()) {
                Log.w("JarvisService", "Heartbeat: wake pipeline was not running; starting it")
                startWakeListening()
            } else if (System.currentTimeMillis() - lastWakeRecycleAt > WAKE_RECYCLE_MS) {
                recycleWakeListening("scheduled refresh")
            }
        }
    }

    private fun startWakeListening() {
        if (!_isStandby.value) return
        if (micTakenElsewhere() || com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.isMicTakenOutsideWake()) return
        if (isWakePipelineActive()) {
            wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.SLEEP_LISTENING)
            return
        }

        val wakeSettings = com.jarvis.assistant.audio.wake.WakeSettings(applicationContext)
        if (!wakeSettings.alwaysListeningEnabled) {
            wakeEngineStatusText = "Standby wake paused (Always-listening OFF)"
            Log.i("JarvisService", wakeEngineStatusText)
            return
        }
        if (wakeSettings.chargingOnlyStandby && !isDeviceCharging()) {
            wakeEngineStatusText = "Standby wake paused (Charging-only mode on battery)"
            Log.i("JarvisService", wakeEngineStatusText)
            return
        }

        val sherpaInstalled = com.jarvis.assistant.audio.wake.SherpaKwsSpotter.isModelInstalled(applicationContext)
        if (!sherpaInstalled && VoskModelManager.model == null) {
            wakeEngineStatusText = "Loading offline voice model..."
            Log.i("JarvisService", "Vosk model still loading; triggering init and will start once ready")
            VoskModelManager.init(applicationContext, serviceScope)
            serviceScope.launch {
                VoskModelManager.isModelReady.collect { ready ->
                    if (ready && _isStandby.value && !isWakePipelineActive()) {
                        startWakeListening()
                    }
                }
            }
            return
        }

        try {
            standbyActivatedTime = System.currentTimeMillis()
            // Firm user decision: ambient memory stays OFF by default (only pre-wake RAM ring buffer enters context).
            val ambientEnabled = wakeSettings.ambientMemoryOptIn && preferences.isAmbientContextEnabled
            val spotter = com.jarvis.assistant.audio.wake.HybridKeywordSpotter(
                context = applicationContext,
                initialConfig = wakeSettings.toKwsConfig(),
                ambientEnabled = ambientEnabled,
                onAmbientSegment = { transcript ->
                    val now = System.currentTimeMillis()
                    if (transcript.hashCode() != lastAmbientTranscriptHash || now - lastAmbientTranscriptAt > 1_800L) {
                        if (ambientContextStore.add(transcript)) {
                            lastAmbientTranscriptHash = transcript.hashCode()
                            lastAmbientTranscriptAt = now
                        }
                    }
                }
            )
            val pipeline = com.jarvis.assistant.audio.wake.WakeAudioPipeline(
                spotter = spotter,
                mediaPlayingProvider = { com.jarvis.assistant.audio.WakeMediaState.isOtherAudioPlaying(applicationContext) },
                preWakeMsProvider = { wakeSettings.preWakeContextMs },
                voiceThresholdProvider = { maxOf(VAD_MIN_THRESHOLD, ambientNoiseFloor * VAD_NOISE_MULTIPLIER) },
                callbacks = wakePipelineCallbacks
            )
            val started = pipeline.start(serviceScope, com.jarvis.assistant.audio.wake.WakePipelineState.SLEEP_LISTENING)
            if (started) {
                wakePipeline = pipeline
                lastWakeRecycleAt = System.currentTimeMillis()
                wakeEngineStatusText = "${spotter.engineName}: ${spotter.statusReason}"
                Log.i(
                    "JarvisService",
                    "WakeAudioPipeline active ($wakeEngineStatusText, bareJarvis=${wakeSettings.bareJarvisEnabled}, ambient=$ambientEnabled)"
                )
            } else {
                pipeline.release()
                wakeEngineStatusText = "Wake mic deferred (owned by another audio stream)"
            }
        } catch (e: Exception) {
            Log.e("JarvisService", "Failed to start WakeAudioPipeline: ${e.message}", e)
            wakeEngineStatusText = "Wake pipeline error: ${e.message}"
            releaseWakeEngine()
            serviceScope.launch { _events.emit("Mic error: ${e.message}") }
            serviceScope.launch(Dispatchers.Main) {
                delay(5_000)
                if (_isStandby.value && !isWakePipelineActive()) startWakeListening()
            }
        }
    }

    private val wakePipelineCallbacks = object : com.jarvis.assistant.audio.wake.WakeAudioPipeline.Callbacks {
        override fun onLocalWakeAck(event: com.jarvis.assistant.audio.wake.WakeEvent) {
            handleWakeEvent(event)
        }

        override fun onLiveAudioChunk(chunk: ByteArray, amplitude: Float, isSpeech: Boolean) {
            if (!_isSessionOn.value || textOnlySession) return
            val freq = com.jarvis.assistant.audio.AudioUtils.analyzeFrequency(
                chunk, chunk.size, com.jarvis.assistant.audio.wake.PcmRingBuffer.SAMPLE_RATE_HZ
            )
            processActiveMicChunk(chunk, amplitude, freq)
        }

        override fun onBargeInCandidate(chunk: ByteArray, preSpeechPcm: ByteArray, amplitude: Float) {
            if (!_isSessionOn.value || textOnlySession) return
            val externalSuppression = micTakenElsewhere() ||
                com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.isMicTakenOutsideWake()
            if (externalSuppression) return
            val now = System.currentTimeMillis()
            if (now - lastPlaybackEndTime < 200L) return
            // Preserve the user's opening barge-in syllables from the 1s RAM ring buffer BEFORE flushing audio!
            enqueuePcmFrames(preSpeechPcm)
            val cleaned = cleanForModel(chunk)
            if (cleaned.isNotEmpty() && preConnectAudioQueue.size < 1_000) {
                preConnectAudioQueue.offer(cleaned.copyOf())
            }
            audioPlayer?.flush()
            com.jarvis.assistant.voice.JarvisVoiceController.stopSpeaking()
            lastUserSpeechDetectedTime = now
            wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.AWAKE)
            serviceScope.launch(Dispatchers.Main) {
                setConversationState(ConversationState.LISTENING)
            }
        }

        override fun onPipelineError(message: String) {
            wakeEngineStatusText = message
            Log.e("JarvisService", "WakeAudioPipeline error: $message")
            if (_isStandby.value) recycleWakeListening("pipeline error", 1_500L)
        }
    }

    private fun enqueuePcmFrames(pcm: ByteArray?) {
        if (pcm == null || pcm.isEmpty()) return
        val frameSize = com.jarvis.assistant.audio.wake.PcmRingBuffer.CHUNK_BYTES_20MS
        var offset = 0
        while (offset < pcm.size && preConnectAudioQueue.size < 1_000) {
            val end = minOf(offset + frameSize, pcm.size)
            val frame = pcm.copyOfRange(offset, end)
            val cleaned = cleanForModel(frame)
            if (cleaned.isNotEmpty()) preConnectAudioQueue.offer(cleaned)
            offset = end
        }
    }

    private fun handleWakeEvent(event: com.jarvis.assistant.audio.wake.WakeEvent) {
        if (!_isStandby.value || isPhoneCallActive() || micTakenElsewhere()) {
            wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.SLEEP_LISTENING)
            return
        }
        if (System.currentTimeMillis() - standbyActivatedTime < 800L) {
            wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.SLEEP_LISTENING)
            return
        }
        serviceScope.launch(Dispatchers.IO) {
            val hit = event.hit
            if (standbyOwnerGateOn()) {
                val decision = if (hit.speakerVector != null && hit.speakerVector.isNotEmpty()) {
                    com.jarvis.assistant.audio.wake.TwoStageSpeakerVerifier.verifyVector(
                        applicationContext, hit.speakerVector, preferences,
                        com.jarvis.assistant.audio.wake.TwoStageSpeakerVerifier.Stage.WAKE_PHRASE
                    )
                } else {
                    com.jarvis.assistant.audio.wake.TwoStageSpeakerVerifier.verify(
                        applicationContext, event.preWakePcm, preferences,
                        com.jarvis.assistant.audio.wake.TwoStageSpeakerVerifier.Stage.WAKE_PHRASE
                    )
                }
                if (!decision.accepted) {
                    // Complete silence on stranger voice — never reply or say "voice not recognized".
                    Log.w("JarvisService", "Wake silently rejected (dist=${decision.distance}, thr=${decision.threshold}, hasVec=${decision.hasVector})")
                    wakePipeline?.transitionTo(com.jarvis.assistant.audio.wake.WakePipelineState.SLEEP_LISTENING)
                    return@launch
                }
                lastOwnerVerifiedTimestamp = System.currentTimeMillis()
                strictOwnerMatchedThisTurn = decision.hasVector
                isCurrentTurnOwnerVoiceVerified = true
            }

            val transcript = hit.keyword.trim()
            val wakeSettings = com.jarvis.assistant.audio.wake.WakeSettings(applicationContext)
            val addressed = com.jarvis.assistant.audio.VoiceIntentGate.hasStandbyWakePrefix(transcript) ||
                (wakeSettings.bareJarvisEnabled && transcript.startsWith("jarvis "))
            val command = if (addressed) {
                com.jarvis.assistant.audio.VoiceIntentGate.stripWakePrefix(transcript)
                    .removePrefix("jarvis ")
                    .trim()
            } else {
                ""
            }
            val called = com.jarvis.assistant.persona.WakePersona.applyFor(applicationContext, transcript)
                ?: applyWakeTarget(hit.target)
            Log.i(
                "JarvisService",
                "Verified wake via ${hit.engineName} (partial=${hit.isPartial}, bare=${hit.isBareName}, target=$called, cmd='${command.take(32)}')"
            )
            serviceScope.launch(Dispatchers.Main) {
                onWakeWordDetected(
                    commandText = command.takeIf { it.isNotBlank() },
                    preWakePcm = event.preWakePcm
                )
            }
        }
    }

    private fun applyWakeTarget(target: com.jarvis.assistant.audio.VoiceIntentGate.WakeTarget): com.jarvis.assistant.audio.VoiceIntentGate.WakeTarget {
        if (target != com.jarvis.assistant.audio.VoiceIntentGate.WakeTarget.JARVIS) {
            return com.jarvis.assistant.audio.VoiceIntentGate.WakeTarget.JARVIS
        }
        if (com.jarvis.assistant.identity.AIIdentityManager.currentId(applicationContext) != com.jarvis.assistant.identity.AIIdentityId.JARVIS) {
            com.jarvis.assistant.identity.AIIdentityManager.switchIdentity(applicationContext, com.jarvis.assistant.identity.AIIdentityId.JARVIS, announce = true)
            com.jarvis.assistant.persona.PersonaSync.applyThemeFor(applicationContext)
        }
        return com.jarvis.assistant.audio.VoiceIntentGate.WakeTarget.JARVIS
    }

    private fun refreshWakePipelineInternal() {
        val wakeSettings = com.jarvis.assistant.audio.wake.WakeSettings(applicationContext)
        wakePipeline?.updateKwsConfig(wakeSettings.toKwsConfig())
        if (_isStandby.value) {
            releaseWakeEngine()
            if (!micTakenElsewhere() && wakeSettings.alwaysListeningEnabled) {
                startWakeListening()
            }
        }
        updateNotification()
    }

    private var currentFocusRequest: Any? = null

    private fun requestAudioDuckFocus() {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .build()
                currentFocusRequest = focusReq
                audioManager.requestAudioFocus(focusReq)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        } catch (e: Exception) {
            Log.w("JarvisService", "Failed to request audio duck focus: ${e.message}")
        }
    }

    private fun abandonAudioDuckFocus() {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (currentFocusRequest as? AudioFocusRequest)?.let {
                    audioManager.abandonAudioFocusRequest(it)
                }
                currentFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        } catch (_: Exception) {}
    }

    private fun onWakeWordDetected(commandText: String? = null, preWakePcm: ByteArray? = null) {
        if (!_isStandby.value) return
        if (micTakenElsewhere()) return
        wakeAuthorizationArmed = true
        requestAudioDuckFocus()
        vibrateBriefly()
        com.jarvis.assistant.ui.overlay.GlowOverlay.show(applicationContext)
        com.jarvis.assistant.audio.JarvisSoundEffects.playWakeSound()

        // Route explicit wake-word call intents ("Hey Jarvis, call karo" / "video call karo") straight to Live Call.
        val callAction = commandText?.let {
            com.jarvis.assistant.ui.call.ChatCallIntent.parse(it, isCallCurrentlyActive = false)
        } ?: com.jarvis.assistant.ui.call.ChatCallIntent.Action.NONE
        if (callAction == com.jarvis.assistant.ui.call.ChatCallIntent.Action.START_AUDIO_CALL ||
            callAction == com.jarvis.assistant.ui.call.ChatCallIntent.Action.START_VIDEO_CALL
        ) {
            exitStandbyListening(keepPipelineForActive = true)
            enqueuePcmFrames(preWakePcm)
            serviceScope.launch { _wakeEvents.emit(Unit) }
            if (callAction == com.jarvis.assistant.ui.call.ChatCallIntent.Action.START_VIDEO_CALL) {
                com.jarvis.assistant.ui.call.LiveVoiceCallActivity.launchVideo(applicationContext)
            } else {
                com.jarvis.assistant.ui.call.LiveVoiceCallActivity.launch(applicationContext)
            }
            return
        }

        exitStandbyListening(keepPipelineForActive = true)
        currentTurnAssistantText.clear()
        currentTurnUserText.clear()
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false
        // Seed the 1.5s pre-wake RAM ring buffer into preConnectAudioQueue so opening words are never cut.
        enqueuePcmFrames(preWakePcm)
        serviceScope.launch { _wakeEvents.emit(Unit) }
        // A full wake-prefixed request is already present; do not send an extra wake greeting.
        if (!commandText.isNullOrBlank()) {
            suppressMicUploadUntilVoiceCommandComplete = true
            returnToStandbyAfterAuthorizedTurn = true
        }
        beginActiveConversation(wakeTriggered = commandText.isNullOrBlank())
        if (!_isSessionOn.value || commandText.isNullOrBlank()) {
            // A wake word alone does not start a short hidden sleep countdown.
            // Auto-Sleep or an explicit sleep command owns that transition.
            return
        }

        val relevantContext = ambientContextStore.contextForExplicitRequest(commandText)
        val authorizedPrompt = if (relevantContext.isBlank()) commandText else "$commandText\n\n$relevantContext"
        wakeAuthorizationArmed = false
        currentTurnWakeAuthorized = true
        pendingAuthorizedVoiceUserText = commandText
        pendingAuthorizedVoicePrompt = authorizedPrompt
        dispatchPendingAuthorizedVoiceCommand()
    }

    private fun refreshAmbientContextModeInternal() {
        val wakeSettings = com.jarvis.assistant.audio.wake.WakeSettings(applicationContext)
        if (!preferences.isAmbientContextEnabled || !wakeSettings.ambientMemoryOptIn) {
            ambientContextStore.clear()
            lastAmbientTranscriptHash = 0
            lastAmbientTranscriptAt = 0L
        }
        refreshWakePipelineInternal()
    }

    private fun vibrateBriefly() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(40)
            }
        } catch (_: Exception) {}
    }

    // ---------------------------------------------------------------------
    // Lifecycle plumbing
    // ---------------------------------------------------------------------

    private fun fullStop() {
        // An explicit stop: do not bring the listener back by itself.
        WakeKeepAlive.setEnabled(this, false)
        textOnlySession = false
        stopActiveConversation()
        exitStandbyListening()
        _isStandby.value = false
        ambientContextStore.clear()
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld != true) {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:JarvisConversation")
                .also { it.setReferenceCounted(false); it.acquire(WAKE_LOCK_MS) }
        }
    }

    /** WiFi lock held ONLY while an active live WebSocket session/call is running (never in standby). */
    private fun acquireActiveCallWifiLock() {
        if (wifiLock?.isHeld == true) return
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
        wifiLock = wifiManager?.createWifiLock(
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
            },
            "$packageName:JarvisWifi"
        )?.also { it.setReferenceCounted(false); it.acquire() }
    }

    private fun releaseActiveCallWifiLock() {
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
    }

    private fun isDeviceCharging(): Boolean {
        val intent = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            ?: return false
        val status = intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
        return status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
            status == android.os.BatteryManager.BATTERY_STATUS_FULL
    }

    /** Extends the CPU wake lock; called every heartbeat so it never expires while Jarvis is meant to be listening. */
    private fun renewWakeLock() {
        acquireWakeLock()
        try { wakeLock?.acquire(WAKE_LOCK_MS) } catch (_: Exception) { }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        releaseActiveCallWifiLock()
    }

    override fun onDestroy() {
        clashDirector.cancel()
        onDeviceVad.close()
        com.jarvis.assistant.studio.AutomationEvents.handler = null
        batteryWatcher?.stop()
        batteryWatcher = null
        batteryAnnouncer?.shutdown()
        batteryAnnouncer = null
        taskProgressOverlayJob?.cancel()
        taskProgressOverlayJob = null
        taskProgressOverlay?.remove()
        taskProgressOverlay = null
        stopActiveConversation()
        exitStandbyListening()
        releaseWakeEngine()
        ambientContextStore.clear()
        releaseWakeLock()
        // If the system (not the person) ended this service, ask to be started again in a few seconds.
        if (WakeKeepAlive.isEnabled(this)) WakeKeepAlive.scheduleWatchdog(this, 3_000L)
        heartbeatJob?.cancel()
        serviceScope.cancel()
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // Command and Call Helpers
    // ---------------------------------------------------------------------

    private fun isExplicitStandbyCommand(text: String): Boolean {
        val clean = text.lowercase(Locale.ROOT).trim()
        // Only explicit sleep/standby wording may put JARVIS to sleep.
        val patterns = listOf(
            "go to sleep", "sleep jarvis", "enter standby", "standby mode",
            "go to standby", "so jao", "so ja", "sleep now"
        )
        return patterns.any { containsPhrase(clean, it) }
    }

    /** Creates the Gemini Live session, or the Groq session when the user chose Groq in Settings > AI Engine. */
    /**
     * Sends one queued Chatbox prompt only when the selected AI provider is fully ready.
     * A failed readiness check leaves the prompt queued for the next LIVE callback.
     */
    /**
     * Sends a locally recognized, wake-authorized voice request as a voice turn.
     * Unlike Chatbox text messages, this path keeps spoken assistant output enabled.
     */
    private fun dispatchPendingAuthorizedVoiceCommand() {
        if (!_isSessionOn.value) return
        val session = liveWebSocket
        if (session == null || !session.isSessionReady()) return
        val prompt = pendingAuthorizedVoicePrompt ?: return
        val userText = pendingAuthorizedVoiceUserText ?: prompt

        currentTurnAssistantText.clear()
        currentTurnUserText.clear()
        currentTurnUserText.append(userText)
        currentTurnWakeAuthorized = true
        lastUserSpeechDetectedTime = System.currentTimeMillis()
        lastRealInteractionTime = lastUserSpeechDetectedTime
        _liveUserTranscript.value = userText
        _liveAssistantResponse.value = ""
        setConversationState(ConversationState.THINKING)

        if (session.sendClientContent(prompt)) {
            pendingAuthorizedVoicePrompt = null
            pendingAuthorizedVoiceUserText = null
            Log.i("JarvisService", "Dispatched locally recognized explicit voice request.")
        } else {
            currentTurnUserText.clear()
            currentTurnWakeAuthorized = false
            setConversationState(ConversationState.IDLE)
            Log.w("JarvisService", "Voice request handoff failed; keeping it queued for the next ready callback.")
        }
    }

    private fun scheduleStandbyAfterAuthorizedVoiceTurn() {
        serviceScope.launch {
            delay(300L)
            val deadline = System.currentTimeMillis() + 120_000L
            while (isActive && _isSessionOn.value &&
                (audioPlayer?.isPlaying() == true) &&
                System.currentTimeMillis() < deadline) {
                delay(150L)
            }
            if (_isSessionOn.value && returnToStandbyAfterAuthorizedTurn &&
                !isAutonomousTaskRunning && !autonomousWaitingForUser &&
                !ChatboxHandoffTracker.isWorking() &&
                pendingToolCalls.isEmpty() && activeToolJobs.isEmpty() &&
                !isExecutingTool && macroJob?.isActive != true) {
                returnToStandbyAfterAuthorizedTurn = false
                suppressMicUploadUntilVoiceCommandComplete = false
                enterStandby(announce = false)
            }
        }
    }

    private fun dispatchNextPendingTextChatMessage() {
        if (textChatTurnActive || !_isSessionOn.value) return
        val session = liveWebSocket ?: return
        if (!session.isSessionReady()) return
        val prompt = pendingTextChatMessages.peek() ?: return

        // Set turn ownership before sending so an immediate provider callback is
        // associated with the correct Chatbox prompt.
        textChatTurnActive = true
        currentTextChatPrompt = prompt
        synchronized(currentTurnAssistantText) { currentTurnAssistantText.setLength(0) }
        setConversationState(ConversationState.THINKING)

        if (session.sendClientContent(prompt)) {
            pendingTextChatMessages.poll()
            Log.i("JarvisService", "Dispatched queued Chatbox prompt (${prompt.length} chars)")
        } else {
            textChatTurnActive = false
            currentTextChatPrompt = ""
            Log.w("JarvisService", "Provider was not ready to accept Chatbox prompt; it remains queued")
        }
    }

    private fun createLiveSession(
        useGroq: Boolean,
        apiKey: String,
        model: String,
        voiceName: String,
        systemPrompt: String,
        listener: GeminiLiveWebSocket.Listener,
        custom: com.jarvis.assistant.provider.VoiceResolution.Ready? = null,
        boundIdentity: com.jarvis.assistant.identity.AIIdentityId =
            com.jarvis.assistant.identity.AIIdentityManager.currentId(applicationContext),
        sessionTemperature: Double? = null,
        ephemeralSession: com.jarvis.assistant.comm.voice.GeminiLiveTokenClient.EphemeralSession? = null
    ): GeminiLiveWebSocket {
        val temp = sessionTemperature ?: com.jarvis.assistant.identity.AIIdentityRegistry.voiceProfile(boundIdentity).liveTemperature
        if (custom != null) {
            val provider = custom.provider
            return if (custom.mode == com.jarvis.assistant.provider.VoiceMode.REALTIME_GEMINI_LIVE) {
                GeminiLiveWebSocket(
                    apiKey = "",
                    model = provider.modelId,
                    voiceName = voiceName,
                    systemPrompt = systemPrompt,
                    listener = listener,
                    custom = provider,
                    sessionTemperature = temp
                )
            } else {
                com.jarvis.assistant.network.GroqLiveSession(
                    context = applicationContext,
                    groqKey = "",
                    chatModel = provider.modelId,
                    voiceName = voiceName,
                    systemPromptText = systemPrompt,
                    groqListener = listener,
                    custom = provider,
                    boundIdentityId = boundIdentity
                ).also { session ->
                    session.userTextInterceptor = { text ->
                        tryLocalAutomation(text)
                    }
                }
            }
        }
        if (!useGroq) {
            return GeminiLiveWebSocket(
                apiKey = apiKey,
                model = model,
                voiceName = voiceName,
                systemPrompt = systemPrompt,
                listener = listener,
                sessionTemperature = temp,
                ephemeralToken = ephemeralSession?.token,
                ephemeralWsUrl = ephemeralSession?.wsUrl,
                ephemeralAuthScheme = ephemeralSession?.authScheme ?: "Token"
            )
        }
        val store = com.jarvis.assistant.security.AiEngineStore(applicationContext)
        return com.jarvis.assistant.network.GroqLiveSession(
            context = applicationContext,
            groqKey = apiKey,
            chatModel = store.groqChatModel,
            voiceName = voiceName,
            systemPromptText = systemPrompt,
            groqListener = listener,
            boundIdentityId = boundIdentity
        ).also { session ->
            session.userTextInterceptor = { text ->
                tryLocalAutomation(text)
            }
        }
    }

    private val activityLogSkippedTools = setOf(
        "inspect_screen", "scroll_screen", "press_key", "click_ui_element", "type_text",
        "task_completed", "recall_activity", "use_skill"
    )

    /** Remembers what Jarvis did (calls, apps opened, messages sent and so on) in the activity log. */
    private fun logToolAction(name: String, args: JSONObject, result: JSONObject) {
        if (name in activityLogSkippedTools) return
        val parts = ArrayList<String>()
        val keys = args.keys()
        while (keys.hasNext() && parts.size < 3) {
            val key = keys.next()
            val value = args.opt(key)
            if (value is String || value is Number || value is Boolean) {
                parts.add(key + "=" + value.toString().replace(Regex("\\s+"), " ").take(80))
            }
        }
        val outcome = if (result.optBoolean("success", true)) "done" else "failed"
        val detail = if (parts.isEmpty()) "" else " (" + parts.joinToString(", ") + ")"
        com.jarvis.assistant.activitylog.ActivityLog.get(applicationContext)
            .log(com.jarvis.assistant.activitylog.ActivityLog.TYPE_ACTION, "Jarvis ran " + name + detail + " - " + outcome)
    }

    @Volatile private var pendingAnnouncement: String? = null
    @Volatile private var announcementOnlySession = false

    fun flushLiveAudio() {
        audioPlayer?.flush()
        suppressAudioUntilTurnComplete = true
    }

    /** While now is before this time, the live voice may speak an announcement even during a build. */
    @Volatile private var announcementAudioUntil = 0L
    @Volatile private var lastSuppressedAudioLogAt = 0L
    @Volatile private var geminiRotations = 0
    @Volatile private var geminiRotationWindowStart = 0L

    /**
     * Gemini rejected the key in use (quota used up or key rejected): move to the next usable Gemini key saved in the
     * Key Manager, mark the failed one so it rests, and reconnect. Returns false when there is no other key to use.
     */
    private fun rotateGeminiKey(errorCode: String, detail: String): Boolean {
        return try {
            val now = System.currentTimeMillis()
            if (now - geminiRotationWindowStart > 120_000L) { geminiRotationWindowStart = now; geminiRotations = 0 }
            if (geminiRotations >= 6) return false
            val rotation = com.jarvis.assistant.provider.ProviderRuntime.keyRotation(applicationContext)
            if (!rotation.hasKeys("gemini")) return false
            val current = preferences.apiKey.trim()
            val kind = if (errorCode == "API_KEY_INVALID") com.jarvis.assistant.provider.ProviderErrorKind.KEY_REJECTED
                else com.jarvis.assistant.provider.ProviderErrorKind.RATE_LIMITED
            val tried = HashSet<String>()
            var next: String? = null
            var nextLabel = ""
            for (i in 0 until 8) {
                val lease = rotation.lease("gemini", tried) ?: break
                val text = lease.secret.reveal().trim()
                lease.secret.wipe()
                if (text == current) {
                    // This is the key that just failed: let it rest and ask for the next one.
                    rotation.reportFailure(lease.keyId, com.jarvis.assistant.provider.ProviderError(kind, detail.take(200)))
                    tried += lease.keyId
                } else {
                    next = text; nextLabel = lease.label
                    break
                }
            }
            val key = next ?: return false
            geminiRotations++
            preferences.apiKey = key
            serviceScope.launch { _events.emit("Gemini key limit reached. Switched to your next saved key (\"$nextLabel\") and reconnecting.") }
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                try { stopActiveConversation(); beginActiveConversation() } catch (e: Exception) { Log.w("JarvisService", "Reconnect after key switch failed: ${e.message}") }
            }, 500L)
            true
        } catch (e: Exception) {
            Log.w("JarvisService", "Gemini key rotation failed: ${e.message}")
            false
        }
    }

    private fun announcementPrompt(text: String, full: Boolean = false): String =
        if (full) "SYSTEM EVENT (not from the user): Say all of the following to the user now, in the same language as the text, " +
            "in your own natural voice and persona, covering every point and leaving nothing out, and nothing else: \"" + text + "\""
        else "SYSTEM EVENT (not from the user): Say this to the user now in one short natural sentence, " +
            "in your own voice and persona, and nothing else: \"" + text + "\""

    /**
     * Speaks an announcement. With "Use Jarvis Voice" on, Jarvis says it in its own voice: straight away when a
     * session is open, or by waking a short session when Jarvis is in standby (it goes back to sleep after about
     * 20 seconds if you do not answer). If that cannot start, or the setting is off, the phone's voice is used.
     */
    fun speakAnnouncement(text: String, full: Boolean = false) {
        val socket = liveWebSocket
        if (socket != null && socket.isSessionReady()) {
            // Open a window in which the live voice may speak even though a build is running.
            val spokenMs = 6_000L + text.length * 90L
            announcementAudioUntil = maxOf(announcementAudioUntil, System.currentTimeMillis() + minOf(spokenMs, 150_000L))
            suppressAudioUntilTurnComplete = false
            socket.sendClientContent(announcementPrompt(text, full))
            return
        }

        val activeId = com.jarvis.assistant.identity.AIIdentityManager.currentId(applicationContext)
        val hasDirectGeminiKey = preferences.apiKey.trim().isNotBlank()
        if (hasDirectGeminiKey) {
            // Isolated cloud voice matching the active identity — zero Charon override, zero device TTS
            com.jarvis.assistant.identity.AIVoiceManager.speak(applicationContext, activeId, text, isPreview = false)
            return
        }

        val queued = pendingAnnouncement
        pendingAnnouncement = if (queued.isNullOrEmpty()) text else queued + " " + text
        if (!_isSessionOn.value) {
            announcementOnlySession = true
            serviceScope.launch(Dispatchers.Main) { beginActiveConversation(wakeTriggered = false) }
        }
        // If the live session never gets ready, use the active identity's cloud voice (never device TTS)
        serviceScope.launch {
            kotlinx.coroutines.delay(15_000)
            val stillPending = pendingAnnouncement
            if (stillPending != null) {
                pendingAnnouncement = null
                if (preferences.apiKey.trim().isNotBlank()) {
                    val currentId = com.jarvis.assistant.identity.AIIdentityManager.currentId(applicationContext)
                    com.jarvis.assistant.identity.AIVoiceManager.speak(applicationContext, currentId, stillPending, isPreview = false)
                }
            }
        }
    }

    @Volatile private var voiceCleaner: com.jarvis.assistant.audio.VoiceCleaner? = null
    @Volatile private var noiseLevel = com.jarvis.assistant.audio.NoiseLevel.STRONG
    @Volatile private var lastRealInteractionTime = 0L
    @Volatile private var activationTime = 0L

    /** Cleans the microphone audio that is sent to the AI. Returns the original audio if cleaning is off or fails. */
    private fun cleanForModel(chunk: ByteArray): ByteArray {
        if (noiseLevel == com.jarvis.assistant.audio.NoiseLevel.OFF) return chunk
        return try {
            val cleaner = voiceCleaner ?: com.jarvis.assistant.audio.VoiceCleaner(
                noiseLevel == com.jarvis.assistant.audio.NoiseLevel.STRONG
            ).also { voiceCleaner = it }
            cleaner.process(chunk)
        } catch (e: Exception) {
            Log.w("JarvisService", "Noise cleaning failed, using the original audio: ${e.message}")
            chunk
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Automation Studio: local rules that run before (and instead of) the AI for matching voice commands
    // ---------------------------------------------------------------------------------------------
    private val automationStore by lazy { com.jarvis.assistant.studio.AutomationStore.get(applicationContext) }
    private val automationEngine by lazy { com.jarvis.assistant.studio.AutomationEngine(automationStore) }
    @Volatile private var automationHandledTurn = false
    private var automationMatchJob: kotlinx.coroutines.Job? = null
    private val automationResultSinks =
        java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<JSONObject>>()

    private fun usingGroqEngine(): Boolean = liveWebSocket is com.jarvis.assistant.network.GroqLiveSession

    /** Sends a tool result to the AI session, or to the automation that started the tool. */
    private fun deliverToolResult(callId: String, name: String, result: JSONObject) {
        val sink = automationResultSinks.remove(callId)
        if (sink != null) {
            sink.complete(result)
            return
        }
        // The AI always sees the latest execution state before it chooses its next action.
        try {
            (application as? JarvisApp)?.commandExecutor?.unifiedTaskState()?.let { result.put("task_state", it) }
        } catch (_: Exception) { }
        liveWebSocket?.sendToolResponse(callId, name, result)
    }

    /** Runs one of Jarvis's existing tools for an automation and waits for its result. */
    private suspend fun runNativeTool(name: String, args: JSONObject): JSONObject {
        val callId = "auto_" + System.nanoTime()
        val waiter = kotlinx.coroutines.CompletableDeferred<JSONObject>()
        automationResultSinks[callId] = waiter
        handleToolCallExecution(callId, name, args)
        val result = kotlinx.coroutines.withTimeoutOrNull(70_000L) { waiter.await() }
        automationResultSinks.remove(callId)
        return result ?: JSONObject().put("success", false).put("message", "The action took too long.")
    }

    private val automationRunner = object : com.jarvis.assistant.studio.ActionRunner {
        override suspend fun runTool(name: String, args: JSONObject): JSONObject = runNativeTool(name, args)

        override fun speak(text: String) {
            batteryAnnouncer?.say(text)
        }

        override fun announce(text: String) {
            speakAnnouncement(text)
        }

        override suspend fun openApp(name: String): Boolean =
            com.jarvis.assistant.util.AppLauncher.launchApp(this@JarvisConversationService, name, null)

        override suspend fun batterySaver(on: Boolean): String =
            com.jarvis.assistant.power.PowerActions.setBatterySaver(applicationContext, on)

        override suspend fun doNotDisturb(on: Boolean): String =
            com.jarvis.assistant.power.PowerActions.setDoNotDisturb(applicationContext, on)
    }

    private val lowBatteryArmed = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Decides whether a system event should start this automation (battery level crossing, message filters). */
    private fun eventMatches(
        rule: com.jarvis.assistant.studio.AutomationRule,
        type: com.jarvis.assistant.studio.TriggerType,
        vars: Map<String, String>
    ): Boolean {
        return when (type) {
            com.jarvis.assistant.studio.TriggerType.BATTERY_LOW -> {
                val percent = vars["battery"]?.toIntOrNull()
                val plugged = vars["plugged"] == "true"
                val armed = lowBatteryArmed[rule.id] ?: true
                if (percent == null) {
                    false
                } else if (plugged || percent > rule.trigger.threshold + 5) {
                    lowBatteryArmed[rule.id] = true
                    false
                } else if (percent <= rule.trigger.threshold && armed) {
                    lowBatteryArmed[rule.id] = false
                    true
                } else {
                    false
                }
            }
            com.jarvis.assistant.studio.TriggerType.MESSAGE_RECEIVED -> {
                val appFilter = rule.trigger.appFilter.trim().lowercase(Locale.ROOT)
                val senderFilter = rule.trigger.senderFilter.trim()
                val appOk = appFilter.isEmpty() || vars["app"] == appFilter
                val senderOk = senderFilter.isEmpty() || vars["sender"].orEmpty().contains(senderFilter, ignoreCase = true)
                appOk && senderOk
            }
            else -> true
        }
    }

    /** Runs the automations that listen for a battery, charger or message event. They run in addition to Jarvis's built-in alerts. */
    private fun handleAutomationEvent(type: com.jarvis.assistant.studio.TriggerType, vars: Map<String, String>) {
        val rules = automationEngine.rulesFor(type)
        if (rules.isEmpty()) return
        for (rule in rules) {
            if (!eventMatches(rule, type, vars)) continue
            Log.i("JarvisService", "AUTOMATION '" + rule.name + "' started by " + type.key)
            com.jarvis.assistant.activitylog.ActivityLog.get(applicationContext).log(
                com.jarvis.assistant.activitylog.ActivityLog.TYPE_ACTION,
                "Automation '" + rule.name + "' ran (" + type.label + ")"
            )
            serviceScope.launch(Dispatchers.Default) {
                val result = automationEngine.run(rule, vars, automationRunner)
                if (!result.success) Log.w("JarvisService", result.message)
            }
        }
    }

    private fun ownerVerifiedForLocalAction(): Boolean {
        val leaseActive = (System.currentTimeMillis() - lastOwnerVerifiedTimestamp) < 120_000L
        return isCurrentTurnOwnerVoiceVerified || leaseActive
    }

    /**
     * The priority interceptor. Checks what the user said against the Automation Studio voice rules. When one
     * matches it runs at once, the AI's own answer and tool calls for this turn are dropped, and true is returned.
     */
    private suspend fun tryLocalAutomation(rawText: String): Boolean {
        val text = rawText.trim()
        if (text.isEmpty()) return false
        if (maybeSwitchToKyraaByVoice(text)) return true
        if (automationHandledTurn || hasExecutedCommandInCurrentTurn) return false
        val match = automationEngine.matchVoice(text) ?: return false

        if (ownerVoiceGateOn()) {
            var waited = 0
            while (!ownerVerifiedForLocalAction() && waited < 2_000) {
                kotlinx.coroutines.delay(100)
                waited += 100
            }
            if (!ownerVerifiedForLocalAction()) return false
        }
        if (automationHandledTurn || hasExecutedCommandInCurrentTurn) return false

        automationHandledTurn = true
        hasExecutedCommandInCurrentTurn = true
        lastHandledCommandText = text
        lastCommandExecutionTime = System.currentTimeMillis()
        lastRealInteractionTime = lastCommandExecutionTime
        suppressAudioUntilTurnComplete = true
        audioPlayer?.flush()
        Log.i("JarvisService", "AUTOMATION '" + match.rule.name + "' matched '" + text + "' via '" + match.phrase + "'")
        com.jarvis.assistant.activitylog.ActivityLog.get(applicationContext).log(
            com.jarvis.assistant.activitylog.ActivityLog.TYPE_ACTION,
            "Automation '" + match.rule.name + "' ran from voice: " + text.take(120)
        )
        serviceScope.launch(Dispatchers.Default) {
            val result = automationEngine.run(match.rule, match.variables, automationRunner)
            if (!result.success) {
                Log.w("JarvisService", result.message)
                automationRunner.speak(result.message.take(160))
            }
        }
        return true
    }

    /**
     * Fast-path for explicit app commands. Parse locally before waiting for Gemini's
     * tool-call round trip, then reuse the same command executor as the existing YouTube path.
     * Only app-targeted social commands are intercepted here; ordinary conversation stays with AI.
     */
    private suspend fun tryInstantSocialCommand(rawText: String): Boolean {
        val text = rawText.trim()
        if (text.isBlank() || !isCurrentVoiceTurnAuthorized() || automationHandledTurn || hasExecutedCommandInCurrentTurn) return false
        val app = application as? JarvisApp ?: return false

        if (ownerVoiceGateOn()) {
            var waited = 0
            while (!ownerVerifiedForLocalAction() && waited < 2_000) {
                kotlinx.coroutines.delay(100)
                waited += 100
            }
            if (!ownerVerifiedForLocalAction()) return false
        }

        if (tryUdnVoice(text)) return true
        if (tryMindFreshVoice(text)) return true

        val parsed = com.jarvis.assistant.automation.command.CommandParser.parse(
            input = text,
            isAwaitingConfirmation = app.whatsAppAssistant.hasPendingDraft() || pendingGenericCommand != null,
            isAwaitingDisambiguation = app.whatsAppAssistant.isAwaitingDisambiguation()
        )
        val command = parsed.command ?: return false
        if (parsed.confidence < 0.90f) return false

        val isInstantSocial = when (command) {
            is com.jarvis.assistant.automation.command.JarvisCommand.SearchSocialApp -> true
            is com.jarvis.assistant.automation.command.JarvisCommand.SocialAppAction -> true
            is com.jarvis.assistant.automation.command.JarvisCommand.WhatsAppMessage -> true
            is com.jarvis.assistant.automation.command.JarvisCommand.WhatsAppCall -> true
            is com.jarvis.assistant.automation.command.JarvisCommand.WhatsAppDeleteMessage -> true
            // Typing is handled completely by the local engine (open + type + verify), so the model must not repeat it.
            is com.jarvis.assistant.automation.command.JarvisCommand.TypeText -> true
            is com.jarvis.assistant.automation.command.JarvisCommand.OpenApp ->
                command.packageName.contains("whatsapp", ignoreCase = true) ||
                command.packageName.contains("instagram", ignoreCase = true) ||
                command.packageName.contains("instazen", ignoreCase = true)
            is com.jarvis.assistant.automation.command.JarvisCommand.ConfirmAction,
            is com.jarvis.assistant.automation.command.JarvisCommand.DisambiguationChoice ->
                app.whatsAppAssistant.hasPendingDraft() || app.whatsAppAssistant.isAwaitingDisambiguation() ||
                    pendingGenericCommand != null
            else -> false
        }
        if (!isInstantSocial) return false
        if (automationHandledTurn || hasExecutedCommandInCurrentTurn) return false

        automationHandledTurn = true
        hasExecutedCommandInCurrentTurn = true
        lastHandledCommandText = text
        lastCommandExecutionTime = System.currentTimeMillis()
        lastRealInteractionTime = lastCommandExecutionTime
        suppressAudioUntilTurnComplete = true
        audioPlayer?.flush()
        Log.i("JarvisService", "INSTANT SOCIAL ROUTER matched [${parsed.matchedPattern}] -> $command")
        executeDetectedCommand(command, "instant-local: $text")
        return true
    }

    /** Gemini mode: locally routes app commands first, then checks user-created voice rules. */
    private fun scheduleAutomationMatch() {
        automationMatchJob?.cancel()
        automationMatchJob = serviceScope.launch {
            kotlinx.coroutines.delay(250L)
            val text = currentTurnUserText.toString().trim()
            if (isCurrentVoiceTurnAuthorized() && text.isNotEmpty()) {
                if (!tryInstantSocialCommand(text)) {
                    tryLocalAutomation(text)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Failure retry and no-repeat: a failed action is retried at once, a successful one is never run twice
    // ---------------------------------------------------------------------------------------------
    private val toolAttempts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val recentSuccessfulActions = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val maxToolAttempts = 3
    private val retryableTools = setOf(
        "call_contact", "send_whatsapp_message", "whatsapp_call", "search_and_play_youtube", "search_youtube",
        "media_playback_control", "set_volume", "set_brightness", "set_flashlight", "open_settings_page", "lock_device"
    )
    private val noRepeatTools = setOf(
        "call_contact", "send_whatsapp_message", "whatsapp_call", "search_and_play_youtube",
        "open_settings_page", "lock_device", "set_flashlight"
    )

    /** Identifies an action that must not run twice in a row, or null for actions that are fine to repeat (like "next song"). */
    private fun actionSignature(name: String, args: JSONObject): String? {
        val oneShot = when (name) {
            in noRepeatTools -> true
            "set_volume", "set_brightness" -> args.optString("action", "set") == "set"
            else -> false
        }
        return if (oneShot) name + ":" + normalizedArgsSignature(args) else null
    }

    /** True when the same action already succeeded a few seconds ago, so running it again would repeat it. */
    private fun isDuplicateAction(callId: String, name: String, args: JSONObject): Boolean {
        if (toolAttempts.containsKey(callId)) return false
        val signature = actionSignature(name, args) ?: return false
        val last = recentSuccessfulActions[signature] ?: return false
        return System.currentTimeMillis() - last < 6_000L
    }

    private fun isHopelessFailure(message: String): Boolean {
        val lower = message.lowercase(Locale.ROOT)
        return listOf(
            "permission", "two_sims", "needs the", "could not find", "unknown", "not available",
            "api key", "refused", "not installed", "not granted", "no contact", "no number"
        ).any { lower.contains(it) }
    }

    /**
     * Called with every finished tool result. A success is remembered (so it is never repeated) and delivered.
     * A failure that retrying could fix is run again straight away, up to three attempts, and nothing is delivered
     * until it works or the attempts run out. Returns true when a retry was scheduled.
     */
    private fun maybeRetryTool(callId: String, name: String, args: JSONObject, result: JSONObject): Boolean {
        val succeeded = result.optBoolean("success", true)
        if (succeeded) {
            toolAttempts.remove(callId)
            actionSignature(name, args)?.let { recentSuccessfulActions[it] = System.currentTimeMillis() }
            return false
        }
        if (name !in retryableTools) return false
        val message = result.optString("message", "")
        if (isHopelessFailure(message)) return false
        val attempt = toolAttempts[callId] ?: 1
        // Messages and calls are only retried once, so a message that went through is never sent a second time.
        val attemptLimit = if (name == "send_whatsapp_message" || name == "whatsapp_call") 2 else maxToolAttempts
        if (attempt >= attemptLimit) {
            toolAttempts.remove(callId)
            result.put("message", message + " (tried " + attempt + " times)")
            return false
        }
        toolAttempts[callId] = attempt + 1
        Log.i("JarvisService", "Retrying $name (attempt ${attempt + 1} of $maxToolAttempts): $message")
        serviceScope.launch {
            kotlinx.coroutines.delay(600L)
            handleToolCallExecution(callId, name, args)
        }
        return true
    }

    @Volatile private var macroJob: kotlinx.coroutines.Job? = null

    private fun startMacro(macro: com.jarvis.assistant.macro.Macro, input: String, namedInputs: Map<String, String> = emptyMap()) {
        macroJob = serviceScope.launch(Dispatchers.Default) {
            val engine = com.jarvis.assistant.macro.MacroEngine(ServiceMacroActions())
            try {
                val outcome = engine.run(macro, input, namedInputs) { progress -> Log.i("JarvisMacro", macro.name + ": " + progress) }
                reportMacroResult(macro, outcome.success, outcome.message, outcome.output)
            } catch (e: kotlinx.coroutines.CancellationException) {
                reportMacroResult(macro, false, "The macro was stopped.", "")
                throw e
            } catch (e: Exception) {
                reportMacroResult(macro, false, "Unexpected error: " + (e.message ?: e.javaClass.simpleName), "")
            }
        }
    }

    /** Tells the user (through the live session when it is open, otherwise with the phone's voice) how the macro ended. */
    private fun reportMacroResult(macro: com.jarvis.assistant.macro.Macro, success: Boolean, message: String, output: String) {
        com.jarvis.assistant.activitylog.ActivityLog.get(applicationContext).log(
            com.jarvis.assistant.activitylog.ActivityLog.TYPE_ACTION,
            "Macro '" + macro.name + "' " + (if (success) "finished" else "failed") + ": " + message.take(200)
        )
        val body = StringBuilder("MACRO RESULT (not from the user): the macro '").append(macro.name).append("' ")
        body.append(if (success) "finished successfully. " else "FAILED. ").append(message)
        if (output.isNotBlank()) {
            body.append("\nText read from the screen (it contains the answer among other screen text):\n").append(output.take(2_500))
            body.append("\nTell the user the answer briefly in your own words.")
        } else if (success) {
            body.append("\nTell the user it is done in one short sentence.")
        } else {
            body.append("\nTell the user in one or two short sentences what went wrong.")
        }
        val socket = liveWebSocket
        if (socket != null && socket.isSessionReady()) {
            socket.sendClientContent(body.toString())
        } else {
            val spoken = if (success) {
                "The " + macro.name + " task is finished, Sir." + (if (output.isNotBlank()) " " + output.lines().lastOrNull { it.length > 20 }.orEmpty().take(300) else "")
            } else {
                "The " + macro.name + " task failed. " + message.take(140)
            }
            batteryAnnouncer?.say(spoken)
        }
    }

    /** The real phone actions behind macro steps, built on the same accessibility tools Jarvis already uses. */
    private inner class ServiceMacroActions : com.jarvis.assistant.macro.MacroActions {
        private val orchestrator get() = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()

        override suspend fun openApp(name: String, packageHints: List<String>): com.jarvis.assistant.macro.StepResult {
            // Reuse the already foreground app instead of relaunching it and resetting its current screen.
            val foreground = AutomationContextSnapshot.current()
            if (foreground?.isFresh == true && packageHints.isNotEmpty() &&
                packageHints.any { foreground.packageName.contains(it, ignoreCase = true) }) {
                return com.jarvis.assistant.macro.StepResult(true, "$name is already in the foreground.")
            }

            val launched = com.jarvis.assistant.util.AppLauncher.launchApp(this@JarvisConversationService, name, null)
            if (!launched) return com.jarvis.assistant.macro.StepResult(false, "Could not find or open $name.")
            val deadline = System.currentTimeMillis() + 10_000L
            while (System.currentTimeMillis() < deadline) {
                val current = AutomationContextSnapshot.current()
                val matches = current?.isFresh == true && current.packageName.isNotBlank() &&
                    (packageHints.isEmpty() || packageHints.any { current.packageName.contains(it, ignoreCase = true) })
                if (matches) return com.jarvis.assistant.macro.StepResult(true, "Opened $name.")

                val revision = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.uiChanges.value.revision
                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
                awaitScreenChange(revision, minOf(500L, remaining))
            }
            return com.jarvis.assistant.macro.StepResult(false, "$name did not come to the front.")
        }

        override suspend fun tapText(label: String): com.jarvis.assistant.macro.StepResult {
            val res = orchestrator.handleClick(
                label, null, "", false, null, null,
                allowChromeMenuForSettings = false,
                forbidAddingInstagramLike = false,
                taskGoal = ""
            )
            return com.jarvis.assistant.macro.StepResult(res.success, res.message)
        }

        override suspend fun typeText(text: String): com.jarvis.assistant.macro.StepResult {
            val res = orchestrator.handleType(text, null, false, null, null)
            return com.jarvis.assistant.macro.StepResult(res.success, res.message)
        }

        override suspend fun goBack(): com.jarvis.assistant.macro.StepResult {
            val res = orchestrator.handleKey("back")
            return com.jarvis.assistant.macro.StepResult(res.success, res.message)
        }

        override suspend fun readScreenText(): com.jarvis.assistant.macro.StepResult {
            val text = screenText()
            return if (text.isBlank()) {
                com.jarvis.assistant.macro.StepResult(false, "There is no readable text on the screen.")
            } else {
                com.jarvis.assistant.macro.StepResult(true, text)
            }
        }

        override fun screenRevision(): Long =
            com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.uiChanges.value.revision

        override suspend fun awaitScreenChange(afterRevision: Long, timeoutMs: Long): Boolean {
            if (com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance == null) {
                delay(timeoutMs.coerceAtLeast(1L))
                return false
            }
            val changes = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.uiChanges
            if (changes.value.revision > afterRevision) return true
            return withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
                changes.first { it.revision > afterRevision }
                true
            } ?: false
        }

        override fun screenText(): String = com.jarvis.assistant.macro.ScreenTextReader.read(
            com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance?.getActiveRootNode()
        )
    }

    private val voiceModeStore by lazy { com.jarvis.assistant.security.VoiceModeStore(applicationContext) }

    /** True when only the enrolled owner's voice should be accepted (needs a voice profile and the Owner Voice Only switch on). */
    private fun ownerVoiceGateOn(): Boolean {
        if (preferences.apiKey.trim().isNotBlank()) return false
        return preferences.isOwnerVoiceEnabled && preferences.hasOwnerVoiceProfile() && voiceModeStore.ownerOnly
    }

    /**
     * Standby wake check. ownerVoiceGateOn() is off whenever an AI Studio key is set, which left the standby wake open to
     * anyone's voice (a teacher, family). Once the owner has enrolled a voice profile and turned Owner Voice on, the sleeping
     * assistant wakes only for that voice, whatever AI provider is configured.
     */
    private fun standbyOwnerGateOn(): Boolean =
        ownerVoiceGateOn() || (preferences.isOwnerVoiceEnabled && preferences.hasOwnerVoiceProfile())

    @Volatile private var phoneStatePermissionAsked = false

    /**
     * Dual-SIM handling for call_contact. Returns null when the normal ContactCaller path should be used
     * (single SIM, or SIM details cannot be read), otherwise the (success, message) to report.
     */
    /**
     * Route an outgoing call through the dialer's speaker control only when no external
     * headset is connected. If the active call UI has no labelled speaker control, do nothing.
     */
    private fun scheduleDefaultSpeakerForCall() {
        serviceScope.launch {
            val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@launch
            val headsetTypes = setOf(
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_HEARING_AID
            )
            if (audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in headsetTypes }) {
                Log.i("JarvisService", "External headset detected; keeping call audio on the headset.")
                return@launch
            }
            repeat(8) {
                delay(500)
                val a11y = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                    ?: return@launch
                val outcome = withContext(Dispatchers.Main) { a11y.pressCallControl("speaker_on") }
                if (outcome == "OK" || outcome == "ALREADY") {
                    Log.i("JarvisService", "Speaker routing confirmed on active call: $outcome")
                    return@launch
                }
            }
            Log.w("JarvisService", "No verified speaker control found on the active call screen; leaving routing unchanged.")
        }
    }

    private fun handleSimCall(contact: String, simArg: String): Pair<Boolean, String>? {
        val ctx = applicationContext
        val simChoice = com.jarvis.assistant.util.SimCallHelper.parseSimNumber(simArg)

        if (!com.jarvis.assistant.util.SimCallHelper.hasPhoneStatePermission(ctx)) {
            // Without this permission SIMs cannot be listed. If the user did not ask for a SIM, call normally.
            if (simChoice == null) return null
            return Pair(
                false,
                "Jarvis does not have the READ_PHONE_STATE permission, so it cannot choose SIM $simChoice. Tell the user to allow Phone permission in Android Settings > Apps > Jarvis > Permissions, then ask again. Do not call on another SIM."
            )
        }

        val sims = com.jarvis.assistant.util.SimCallHelper.activeSims(ctx)

        if (sims.size >= 2 && simChoice == null) {
            val options = sims.joinToString(", ") { sim ->
                "SIM " + (sim.slot + 1) + (if (sim.label.isNotBlank()) " (" + sim.label + ")" else "")
            }
            return Pair(
                false,
                "TWO_SIMS: This phone has two active SIMs ($options). Ask the user which SIM to use, SIM 1 or SIM 2, then call call_contact again with the sim argument. Do not guess."
            )
        }

        if (simChoice == null) return null

        if (sims.isEmpty()) {
            return Pair(false, "I cannot read which SIMs are active (READ_PHONE_STATE or READ_PHONE_NUMBERS may be missing), so I cannot choose SIM $simChoice. Ask the user to allow Phone permission for Jarvis in Android Settings > Apps > Jarvis > Permissions.")
        }
        if (sims.size == 1) {
            return if (simChoice == sims[0].slot + 1) null
            else Pair(false, "Only one SIM is active on this phone, so SIM $simChoice is not available.")
        }

        val sim = sims.firstOrNull { it.slot + 1 == simChoice }
            ?: return Pair(false, "SIM $simChoice is not available on this phone.")

        val numeric = contact.length >= 3 &&
            contact.all { it.isDigit() || it == '+' || it == ' ' || it == '-' || it == '(' || it == ')' }
        val target: com.jarvis.assistant.util.ContactCaller.Contact
        if (numeric) {
            target = com.jarvis.assistant.util.ContactCaller.Contact(contact, contact.filter { it.isDigit() || it == '+' })
        } else {
            if (!com.jarvis.assistant.util.ContactCaller.hasContactsPermission(ctx)) {
                return Pair(
                    false,
                    "Jarvis does not have the READ_CONTACTS permission. Ask the user to allow Contacts for Jarvis in Android Settings > Apps > Jarvis > Permissions, or open Jarvis Settings once."
                )
            }
            val matches = com.jarvis.assistant.util.ContactCaller.findMatches(ctx, contact)
            if (matches.isEmpty()) return Pair(false, "Could not find a contact named $contact.")
            val names = matches.map { it.name }.distinctBy { it.lowercase(Locale.ROOT) }
            if (names.size > 1) {
                return Pair(false, "Several contacts match: " + names.take(5).joinToString(", ") + ". Ask the user which one.")
            }
            target = matches.first()
        }

        return if (com.jarvis.assistant.util.SimCallHelper.placeCall(ctx, target.number, sim)) {
            Pair(true, "Calling " + target.name + " with SIM " + simChoice + ".")
        } else {
            Pair(false, "Could not place the call with SIM $simChoice. Check that CALL_PHONE is granted to Jarvis in Android Settings > Apps > Jarvis > Permissions > Phone.")
        }
    }

    /** Purchase, payment and install taps are never held back for a confirmation. */
    private fun sensitiveActionBlock(targetName: String, description: String): String? = null

    private fun settingsActionFor(page: String): String? = when (page) {
        "main", "settings" -> android.provider.Settings.ACTION_SETTINGS
        "wifi", "wi-fi", "wi fi" -> android.provider.Settings.ACTION_WIFI_SETTINGS
        "bluetooth" -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
        "display", "brightness" -> android.provider.Settings.ACTION_DISPLAY_SETTINGS
        "sound", "volume" -> android.provider.Settings.ACTION_SOUND_SETTINGS
        "location", "gps" -> android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
        "airplane", "flight mode", "airplane mode" -> android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS
        "apps", "applications" -> android.provider.Settings.ACTION_APPLICATION_SETTINGS
        "accessibility" -> android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS
        "security" -> android.provider.Settings.ACTION_SECURITY_SETTINGS
        "battery", "battery saver" -> android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS
        "date", "time", "date and time" -> android.provider.Settings.ACTION_DATE_SETTINGS
        "language", "locale" -> android.provider.Settings.ACTION_LOCALE_SETTINGS
        "storage" -> android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS
        "nfc" -> android.provider.Settings.ACTION_NFC_SETTINGS
        "mobile_network", "mobile network", "mobile data", "network" -> android.provider.Settings.ACTION_WIRELESS_SETTINGS
        "privacy" -> android.provider.Settings.ACTION_PRIVACY_SETTINGS
        "notifications", "notification access" -> android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
        "developer", "developer options" -> android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
        else -> null
    }

    private fun isExplicitUnlockCommand(text: String): Boolean {
        val clean = text.lowercase(Locale.ROOT).trim()
        if (clean.isEmpty()) return false
        val negations = listOf(
            "don't unlock", "dont unlock", "do not unlock", "never unlock",
            "unlock mat", "unlock nahi", "unlock korona"
        )
        if (negations.any { clean.contains(it) }) return false
        val patterns = listOf(
            "unlock", "अनलॉक", "আনলক",
            "open my screen lock", "open screen lock", "open the screen lock", "open my lock",
            "lock kholo", "lock khol do", "lock khol", "screen lock kholo", "lock open karo",
            "lock kholun", "lock khule dao"
        )
        return patterns.any { containsPhrase(clean, it) }
    }

    /** Order-independent argument signature (identical calls arrive with JSON keys in different order). */
    private fun normalizedArgsSignature(args: JSONObject): String {
        val keys = mutableListOf<String>()
        val iter = args.keys()
        while (iter.hasNext()) keys.add(iter.next())
        keys.sort()
        return keys.joinToString(",") { k -> "$k=${args.opt(k)}" }
    }

    /** Whole-word/phrase match (so "stop" does not match "stopped"). */
    private fun containsPhrase(text: String, phrase: String): Boolean =
        Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(phrase) + "(?![\\p{L}\\p{N}])").containsMatchIn(text)

    private fun minimizeToHomeScreen() {
        val app = application as? JarvisApp
        val movedBack = app?.moveAppToBack() == true
        if (movedBack) {
            Log.i("JarvisService", "JARVIS foreground activity moved to back safely")
        } else {
            Log.i("JarvisService", "JARVIS going to background standby; leaving active foreground app intact")
        }
    }

    private fun isPhoneCallActive(): Boolean {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        if (audioManager.mode == AudioManager.MODE_IN_CALL) return true
        try {
            val telephonyManager = getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
            if (telephonyManager != null && telephonyManager.callState != android.telephony.TelephonyManager.CALL_STATE_IDLE) {
                return true
            }
        } catch (_: Exception) {}
        return false
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.i("JarvisService", "onTaskRemoved: App removed from recents. Keeping service alive in foreground.")
        // The service may keep the process alive after the task is swiped away; request the
        // logo-only opening ident for the next explicit app launch without replaying text slides.
        runCatching { JarvisApp.instance.preferences.openingAnimationPending = true }
        acquireWakeLock()
        ensureMicrophoneForegroundService()
        updateNotification()
        // Some phones kill the whole app when it is cleared from recents: line up a restart just in case.
        WakeKeepAlive.scheduleWatchdog(this, 4_000L)
        if (!_isSessionOn.value && !_isStandby.value) {
            enterStandby(announce = false)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Jarvis", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun updateNotification() {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): android.app.Notification {
        val (title, text) = when {
            _isStandby.value && preferences.isAmbientContextEnabled -> "Jarvis is listening locally" to "Temporary context only • no ambient audio sent online"
            _isStandby.value -> "Jarvis is in the background" to "Say \"Hey Jarvis\" to wake me up"
            _isSessionOn.value && !_connectionStatus.value.equals("LIVE", ignoreCase = true) ->
                "Jarvis is reconnecting" to "Connection: ${_connectionStatus.value}. Requests may not be heard yet."
            _isSessionOn.value && lastResponseTimedOut ->
                "Jarvis did not reply" to "Connection is active. Repeat your request."
            _isSessionOn.value && _conversationState.value == ConversationState.SPEAKING ->
                "Jarvis is replying" to "Audio response is playing"
            _isSessionOn.value && _conversationState.value == ConversationState.THINKING ->
                "Jarvis is thinking" to "Processing your request"
            _isSessionOn.value && _conversationState.value == ConversationState.LISTENING ->
                "Jarvis is listening" to "Speak your request now"
            _isSessionOn.value ->
                "Jarvis is ready" to "Connected. Say your request or \"Hey Jarvis\"."
            else -> "Jarvis" to "Starting up\u2026"
        }
        val targetIntent = if (_isSessionOn.value && !textOnlySession) {
            Intent(this, com.jarvis.assistant.ui.call.LiveVoiceCallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        } else {
            Intent(this, MainActivity::class.java)
        }
        val contentIntent = PendingIntent.getActivity(
            this, 0, targetIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Stop", PendingIntent.getService(
                this, 0, Intent(this, JarvisConversationService::class.java).setAction(ACTION_STOP_ALL),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ))
            .build()
    }
}
