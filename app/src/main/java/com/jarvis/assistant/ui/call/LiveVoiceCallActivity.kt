package com.jarvis.assistant.ui.call

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.audio.HeadsetAudioRouter
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.databinding.ActivityLiveVoiceCallBinding
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIIdentityRegistry
import com.jarvis.assistant.identity.AIVoiceManager
import com.jarvis.assistant.persona.PersonaMode
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.tools.SecretRedactor
import com.jarvis.assistant.ui.call.lipsync.CallAnimationSpec
import com.jarvis.assistant.ui.call.lipsync.CallState
import com.jarvis.assistant.ui.call.lipsync.CallStateMapper
import com.jarvis.assistant.ui.call.lipsync.LipSyncEngine
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.GlassMotion
import com.jarvis.assistant.ui.chat.PetAnimationManager
import com.jarvis.assistant.ui.chat.PetNamePrefs
import com.jarvis.assistant.ui.chat.PetNameSheet
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.settings.ApiConnectionActivity
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.ThemeManager
import com.jarvis.assistant.voice.VoiceCatalog
import com.jarvis.assistant.voice.VoiceInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Flagship zero-lag liquid-glass Live Voice & Video Call screen (Chatbox-only).
 *
 * Key upgrades:
 * 1. **Zero-Lag Unified Pet Stage ([CallPetStageView]):** Studio-quality transparent mouthless
 *    Jolly portrait (`Red`, `Powder Blue`, or `Beige`) inside a soft theme-synced circular glass
 *    medallion with natural blinking, voice-reactive halo rings, and 1:1-locked mouth — zero
 *    white/black slab, zero `MediaPlayer` decoder cost, zero `TextureView.getBitmap()` stalls.
 * 2. **Audio-First Lock-Free Lip-Sync:** Driven on the stage's single vsync tick directly from
 *    non-blocking `AudioTimestamp`-aligned 20ms Goertzel formant slices ([AudioPlayer.currentMouthFrame]).
 * 3. **Zero UI-Thread Churn:** Discrete [CallState] updates chrome via `distinctUntilChanged()`;
 *    continuous audio level never allocates drawables or forces layout passes at 50Hz.
 * 4. **Complete CameraX Video Call + Full Voice/Persona Control:** Foreground lifecycle-bound
 *    [LiveCameraController], tap-to-swap PiP, front/back flip, mutual exclusion with Screen Share,
 *    30-voice picker chip & bottom sheet, 10-identity switcher, and instant direct hangup.
 */
class LiveVoiceCallActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLiveVoiceCallBinding
    private val transcript: CallTranscriptStore get() = LiveCallController.activeTranscript

    private var captionsEnabled = true
    private var connectingRequested = false
    private var endedByUser = false
    private var sawSessionActive = false
    private var errorDismissed = false
    private var isInterruptedFlash = false
    private var currentCallState: CallState = CallState.CONNECTING
    private var lastUserCaption = ""
    private var lastAssistantCaption = ""
    private var batteryDialog: androidx.appcompat.app.AlertDialog? = null
    private var moreSheetDialog: BottomSheetDialog? = null
    private var voiceSheetDialog: BottomSheetDialog? = null
    private var personaSheetDialog: BottomSheetDialog? = null
    private var statusDotPulse: AnimatorSet? = null
    private var statusDotPulsing = false
    private var proximityLock: PowerManager.WakeLock? = null
    private var callStartLocalMs = 0L
    private var lastHeroW = 0
    private var lastHeroH = 0
    private var dragStartY = 0f
    private var captionContainerVisible = false
    private var errorBannerVisible = false

    // Cached state-button drawables (zero per-frame allocations!)
    private var lastRenderedMuted: Boolean? = null
    private var lastRenderedCamActive: Boolean? = null
    private var lastRenderedSharing: Boolean? = null
    private var lastRenderedDotColor: Int = 0

    /** When true and camera video is ON, Camera fills the full backdrop and Pet floats in PiP. */
    private var cameraFullScreen = true
    private var pendingStartVideoAfterPerm = false
    private var pendingVideoUseFront: Boolean? = null
    private var pendingAutoStartVideo = false
    private var pendingAutoStartVideoFront: Boolean? = null

    private lateinit var callSoundEngine: com.jarvis.assistant.ui.call.CallSoundEngine
    private val proactiveCoach = com.jarvis.assistant.ui.call.ProactiveCallCoach()
    private val cameraSceneDetector = com.jarvis.assistant.ui.call.CameraSceneDetector()
    private var transcriptAutoSaved = false
    private var isIncomingJarvisCall = false
    private var incomingReasonSummary: String? = null
    private var incomingGreetingSent = false

    private val lipSyncEngine = LipSyncEngine { open, width, round, teeth, tongue ->
        if (::binding.isInitialized) {
            binding.callPetStage.setMouth(open, width, round, teeth, tongue)
        }
    }

    private lateinit var cameraController: LiveCameraController

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            ensureMicAndStart()
        } else {
            Toast.makeText(this, "Live call ke liye Mic permission zaroori hai.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        ensureMicAndStart()
    }

    private val cameraPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val shouldStart = pendingStartVideoAfterPerm
        val useFront = pendingVideoUseFront
        pendingStartVideoAfterPerm = false
        pendingVideoUseFront = null
        if (granted && shouldStart) {
            beginCameraVideoCall(useFront ?: cameraController.isFrontCamera.value)
        } else if (!granted) {
            MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                .setTitle("Camera permission chahiye")
                .setMessage("Video Call me JARVIS ko aapko aur aas-paas dekhne ke liye Camera permission zaroori hai.")
                .setPositiveButton("Settings") { _, _ -> PermissionHelper.openAppSettings(this) }
                .setNegativeButton("Abhi nahi", null)
                .show()
        }
    }

    private val screenShareLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, "Screen share permission cancel ho gayi.", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        try {
            if (!JarvisConversationService.isSessionOn.value ||
                !JarvisConversationService.connectionStatus.value.equals("LIVE", ignoreCase = true)
            ) {
                Toast.makeText(this, "Pehle call LIVE hone do, phir screen share karo.", Toast.LENGTH_LONG).show()
                return@registerForActivityResult
            }
            if (cameraController.isActive.value) {
                stopCameraVideoCall()
            }
            if (!JarvisConversationService.elevateToMediaProjection()) {
                Toast.makeText(this, "Screen capture service start nahi ho saki.", Toast.LENGTH_LONG).show()
                return@registerForActivityResult
            }
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mpm.getMediaProjection(result.resultCode, data) ?: run {
                JarvisConversationService.demoteFromMediaProjection()
                return@registerForActivityResult
            }
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            val started = JarvisConversationService.startScreenCapture(projection, metrics)
            if (!started) {
                JarvisConversationService.demoteFromMediaProjection()
                Toast.makeText(this, "Screen share start nahi ho saka.", Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            Toast.makeText(this, "Screen frames check ho rahe hain…", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                delay(2_500L)
                val cap = com.jarvis.assistant.vision.ScreenCaptureManager.getInstance()
                if (!cap.isSharing.value) return@launch
                if (cap.hasReceivedFrame.value) {
                    Toast.makeText(this@LiveVoiceCallActivity, "Screen sharing live hai.", Toast.LENGTH_SHORT).show()
                } else {
                    JarvisConversationService.stopScreenCapture()
                    JarvisConversationService.demoteFromMediaProjection()
                    Toast.makeText(this@LiveVoiceCallActivity, "Screen frames nahi mile, sharing band kar di.", Toast.LENGTH_LONG).show()
                }
            }
        } catch (e: Exception) {
            JarvisConversationService.demoteFromMediaProjection()
            Toast.makeText(this, "Screen share fail: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityLiveVoiceCallBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        callSoundEngine = com.jarvis.assistant.ui.call.CallSoundEngine(this)
        isIncomingJarvisCall = intent?.getBooleanExtra(EXTRA_IS_INCOMING_JARVIS_CALL, false) == true
        incomingReasonSummary = intent?.getStringExtra(EXTRA_INCOMING_REASON)
        JarvisConversationService.setChatboxCallActive(true)

        cameraController = LiveCameraController(this) { jpeg ->
            JarvisConversationService.sendCameraFrame(jpeg)
            val proactiveOn = com.jarvis.assistant.audio.wake.WakeSettings(this).callProactiveTalkEnabled
            val userSpeaking = currentCallState == CallState.LISTENING && JarvisConversationService.audioLevel.value > 0.14f
            if (proactiveOn && !userSpeaking && cameraSceneDetector.hasMeaningfulChange(jpeg, System.currentTimeMillis())) {
                JarvisConversationService.sendTextMessage(
                    "Camera view just changed meaningfully. Briefly comment on what you newly see and ask one friendly question in their language (Hinglish/English)."
                )
            }
        }

        // Two-way proactive silence check (6-10s pause -> max 2 gentle prompts, then peaceful wait).
        lifecycleScope.launch {
            while (true) {
                kotlinx.coroutines.delay(2_000L)
                val proactiveOn = com.jarvis.assistant.audio.wake.WakeSettings(this@LiveVoiceCallActivity).callProactiveTalkEnabled
                val busy = currentCallState != CallState.LISTENING ||
                    !JarvisConversationService.isSessionOn.value ||
                    JarvisConversationService.audioLevel.value > 0.10f
                val nudge = proactiveCoach.checkSilenceNudge(System.currentTimeMillis(), proactiveOn, busy)
                if (nudge != null) {
                    JarvisConversationService.sendTextMessage(nudge)
                }
            }
        }

        callStartLocalMs = JarvisConversationService.callStartedAtMs.value ?: System.currentTimeMillis()
        consumeLaunchIntent(intent)

        // Single unified 60/120fps tick driving lock-free audio-first lip-sync + playhead-locked viseme cursor!
        binding.callPetStage.onAnimationTick = { nowMs ->
            val mouthFrame = JarvisConversationService.currentMouthFrame()
            val playheadMs = JarvisConversationService.currentUtterancePlayheadMs()
            val speaking = mouthFrame.voiced || currentCallState == CallState.SPEAKING
            val rawAmp = if (speaking) mouthFrame.amplitude else JarvisConversationService.audioLevel.value
            binding.callPetStage.setVoiceLevel(rawAmp)
            lipSyncEngine.tick(
                nowMs = nowMs,
                isSpeaking = speaking,
                acoustic = mouthFrame.frequencyData,
                mouthFrame = mouthFrame,
                playheadMs = playheadMs
            )
        }

        styleChrome()
        updatePetNameDisplay(PetNamePrefs.displayName(this))
        updateVoiceChipDisplay(JarvisConversationService.syncActiveVoiceName(this))
        setupHeroGeometry()
        setupSwipeToDismiss()
        binding.callPetStage.triggerWave()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })

        setupButtons()
        observeCallState()

        if (savedInstanceState == null) {
            ensureMicAndStart()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeLaunchIntent(intent)
        if (pendingAutoStartVideo &&
            JarvisConversationService.isSessionOn.value &&
            JarvisConversationService.connectionStatus.value.equals("LIVE", ignoreCase = true)
        ) {
            val useFront = pendingAutoStartVideoFront
            pendingAutoStartVideo = false
            pendingAutoStartVideoFront = null
            startCameraVideoIfPermitted(useFront)
        }
    }

    private fun consumeLaunchIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_AUTO_START_VIDEO, false) == true) {
            pendingAutoStartVideo = true
            pendingAutoStartVideoFront = if (intent.hasExtra(EXTRA_CAMERA_FACING_FRONT)) {
                intent.getBooleanExtra(EXTRA_CAMERA_FACING_FRONT, true)
            } else {
                null
            }
        }
    }

    private fun styleChrome() {
        val accent = ChatThemeColors.accent(this)
        val secondary = ChatThemeColors.secondary(this)
        val error = ChatThemeColors.error(this)
        val baseBg = ChatThemeColors.opaqueThemeBase(this)
        val cardBorder = ChatThemeColors.cardBorder(this)
        val isLight = ChatThemeColors.isLight(this)
        val glassFill = ColorUtils.setAlphaComponent(
            ChatThemeColors.sheetSurfaceColor(this),
            if (isLight) 206 else 178
        )
        val buttonFill = ColorUtils.setAlphaComponent(
            ChatThemeColors.sheetSubtleFillColor(this),
            if (isLight) 216 else 188
        )
        val strokeColor = ColorUtils.setAlphaComponent(cardBorder, if (isLight) 128 else 104)
        val d = resources.displayMetrics.density

        // Serene layered ambient gradient backdrop (zero per-frame GPU redraw!).
        val topAura = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = resources.displayMetrics.widthPixels * 0.85f
            setGradientCenter(0.5f, 0.36f)
            colors = intArrayOf(
                ColorUtils.setAlphaComponent(accent, if (isLight) 42 else 62),
                Color.TRANSPARENT
            )
        }
        val lowerAura = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = resources.displayMetrics.widthPixels * 0.78f
            setGradientCenter(0.75f, 0.82f)
            colors = intArrayOf(
                ColorUtils.setAlphaComponent(secondary, if (isLight) 28 else 42),
                Color.TRANSPARENT
            )
        }
        val baseLayer = GradientDrawable().apply { setColor(baseBg) }
        binding.callAmbientBackdrop.background = LayerDrawable(arrayOf(baseLayer, topAura, lowerAura))

        // Camera video readability scrims tinted from active theme base.
        binding.viewCallTopScrim.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                ColorUtils.setAlphaComponent(baseBg, 196),
                Color.TRANSPARENT
            )
        )
        binding.viewCallBottomScrim.background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(
                ColorUtils.setAlphaComponent(baseBg, 228),
                ColorUtils.setAlphaComponent(baseBg, 132),
                Color.TRANSPARENT
            )
        )

        // Floating liquid-glass status pill + drag handle + badges + voice chip + caption card + dock capsule.
        binding.viewCallDragHandle.background = GradientDrawable().apply {
            cornerRadius = 3f * d
            setColor(ColorUtils.setAlphaComponent(ChatThemeColors.textSecondary(this@LiveVoiceCallActivity), if (isLight) 92 else 112))
        }
        binding.layoutCallStatusPill.background = GradientDrawable().apply {
            cornerRadius = 24f * d
            setColor(glassFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
        }
        lastRenderedDotColor = 0
        binding.tvCallCamBadge.background = GradientDrawable().apply {
            cornerRadius = 18f * d
            setColor(ColorUtils.setAlphaComponent(error, if (isLight) 220 else 206))
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(ChatThemeColors.onColor(error), 75))
        }
        binding.tvCallCamBadge.setTextColor(ChatThemeColors.onColor(error))

        binding.tvCallWorkChip.background = GradientDrawable().apply {
            cornerRadius = 18f * d
            setColor(glassFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
        }

        binding.layoutCallErrorBanner.background = GradientDrawable().apply {
            cornerRadius = 16f * d
            setColor(ColorUtils.setAlphaComponent(error, if (isLight) 44 else 58))
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(error, 150))
        }

        binding.layoutCallCaptions.background = GradientDrawable().apply {
            cornerRadius = 20f * d
            setColor(ColorUtils.setAlphaComponent(ChatThemeColors.sheetSurfaceColor(this@LiveVoiceCallActivity), if (isLight) 168 else 142))
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(cardBorder, if (isLight) 95 else 82))
        }

        binding.layoutCallDockPill.background = GradientDrawable().apply {
            cornerRadius = 38f * d
            setColor(glassFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
        }

        binding.btnCallMinimize.background = circleGlassDrawable(buttonFill, strokeColor, d)
        binding.btnCallMore.background = circleGlassDrawable(buttonFill, strokeColor, d)
        binding.btnCallCameraFlip.background = circleGlassDrawable(buttonFill, strokeColor, d)
        binding.btnCallSpeaker.background = circleGlassDrawable(buttonFill, strokeColor, d)

        val onError = ChatThemeColors.onColor(error)
        binding.btnCallEnd.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(error)
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(onError, 46))
        }
        binding.btnCallEnd.imageTintList = ColorStateList.valueOf(onError)

        binding.tvCallPetName.background = GradientDrawable().apply {
            cornerRadius = 20f * d
            setColor(glassFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
        }
        binding.tvCallVoiceChip.background = GradientDrawable().apply {
            cornerRadius = 18f * d
            setColor(ColorUtils.blendARGB(glassFill, accent, if (isLight) 0.10f else 0.14f))
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(accent, if (isLight) 96 else 112))
        }
        binding.tvCallVoiceChip.setTextColor(ChatThemeColors.textPrimary(this))
        binding.ivCallPetBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(glassFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(error, 150))
        }

        lastRenderedMuted = null
        lastRenderedCamActive = null
        lastRenderedSharing = null
        applyMuteButtonVisual(JarvisConversationService.isMicMuted.value)
        applyVideoButtonVisual(::cameraController.isInitialized && cameraController.isActive.value)
        applyShareButtonVisual(JarvisConversationService.isScreenSharing.value)
        applyStatusDotVisual(currentCallState, JarvisConversationService.isSessionOn.value, JarvisConversationService.connectionStatus.value, JarvisConversationService.isMicMuted.value)

        binding.callWaveformView.refreshTheme()
        binding.callPetStage.refreshTheme()
        refreshCaptionVisibility()
    }

    private fun applyMuteButtonVisual(muted: Boolean) {
        if (lastRenderedMuted == muted) return
        lastRenderedMuted = muted
        val error = ChatThemeColors.error(this)
        val primary = ChatThemeColors.textPrimary(this)
        val cardBorder = ChatThemeColors.cardBorder(this)
        val isLight = ChatThemeColors.isLight(this)
        val neutralFill = ColorUtils.setAlphaComponent(
            ChatThemeColors.sheetSubtleFillColor(this),
            if (isLight) 216 else 188
        )
        val d = resources.displayMetrics.density
        binding.btnCallMute.setImageResource(if (muted) R.drawable.ic_call_mic_mute else R.drawable.ic_call_mic)
        binding.btnCallMute.background = circleGlassDrawable(
            if (muted) ColorUtils.setAlphaComponent(error, 224) else neutralFill,
            if (muted) error else ColorUtils.setAlphaComponent(cardBorder, 108),
            d
        )
        binding.btnCallMute.imageTintList = ColorStateList.valueOf(if (muted) ChatThemeColors.onColor(error) else primary)
        binding.tvCallMuteLabel.text = if (muted) "Unmute" else "Mic"
        binding.btnCallMute.contentDescription = if (muted) "Unmute microphone" else "Mute microphone"
    }

    private fun applyVideoButtonVisual(camActive: Boolean) {
        if (lastRenderedCamActive == camActive) return
        lastRenderedCamActive = camActive
        val accent = ChatThemeColors.accent(this)
        val primary = ChatThemeColors.textPrimary(this)
        val cardBorder = ChatThemeColors.cardBorder(this)
        val isLight = ChatThemeColors.isLight(this)
        val neutralFill = ColorUtils.setAlphaComponent(
            ChatThemeColors.sheetSubtleFillColor(this),
            if (isLight) 216 else 188
        )
        val d = resources.displayMetrics.density
        binding.btnCallVideo.setImageResource(if (camActive) R.drawable.ic_call_video else R.drawable.ic_call_video_off)
        binding.btnCallVideo.background = circleGlassDrawable(
            if (camActive) accent else neutralFill,
            if (camActive) accent else ColorUtils.setAlphaComponent(cardBorder, 108),
            d
        )
        binding.btnCallVideo.imageTintList = ColorStateList.valueOf(if (camActive) ChatThemeColors.onColor(accent) else primary)
        binding.tvCallVideoLabel.text = if (camActive) "Stop Vid" else "Video"
    }

    private fun applyShareButtonVisual(sharing: Boolean) {
        if (lastRenderedSharing == sharing) return
        lastRenderedSharing = sharing
        val accent = ChatThemeColors.accent(this)
        val primary = ChatThemeColors.textPrimary(this)
        val cardBorder = ChatThemeColors.cardBorder(this)
        val isLight = ChatThemeColors.isLight(this)
        val neutralFill = ColorUtils.setAlphaComponent(
            ChatThemeColors.sheetSubtleFillColor(this),
            if (isLight) 216 else 188
        )
        val d = resources.displayMetrics.density
        binding.btnCallScreenShare.background = circleGlassDrawable(
            if (sharing) accent else neutralFill,
            if (sharing) accent else ColorUtils.setAlphaComponent(cardBorder, 108),
            d
        )
        binding.btnCallScreenShare.imageTintList = ColorStateList.valueOf(if (sharing) ChatThemeColors.onColor(accent) else primary)
        binding.tvCallShareLabel.text = if (sharing) "Sharing" else "Screen"
    }

    private fun applyStatusDotVisual(state: CallState, isOn: Boolean, status: String, muted: Boolean) {
        val isLive = isOn && status.equals("LIVE", ignoreCase = true)
        val dotColor = when {
            muted || state == CallState.ERROR -> ChatThemeColors.error(this)
            isLive -> ChatThemeColors.success(this)
            else -> ChatThemeColors.accent(this)
        }
        if (lastRenderedDotColor != dotColor) {
            lastRenderedDotColor = dotColor
            binding.viewCallStatusDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
            }
        }
        val shouldPulse = isLive && !muted && state != CallState.ERROR
        if (shouldPulse) startStatusDotPulse() else stopStatusDotPulse()
    }

    private fun startStatusDotPulse() {
        if (statusDotPulsing || !GlassMotion.animationsOn(binding.viewCallStatusDot)) return
        statusDotPulsing = true
        val dot = binding.viewCallStatusDot
        statusDotPulse?.cancel()
        val alphaAnim = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.40f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            duration = 950L
            interpolator = AccelerateDecelerateInterpolator()
        }
        val sxAnim = ObjectAnimator.ofFloat(dot, View.SCALE_X, 1f, 1.24f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            duration = 950L
            interpolator = AccelerateDecelerateInterpolator()
        }
        val syAnim = ObjectAnimator.ofFloat(dot, View.SCALE_Y, 1f, 1.24f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            duration = 950L
            interpolator = AccelerateDecelerateInterpolator()
        }
        statusDotPulse = AnimatorSet().apply {
            playTogether(alphaAnim, sxAnim, syAnim)
            start()
        }
    }

    private fun stopStatusDotPulse() {
        if (!statusDotPulsing && statusDotPulse == null) return
        statusDotPulsing = false
        statusDotPulse?.cancel()
        statusDotPulse = null
        if (::binding.isInitialized) {
            binding.viewCallStatusDot.alpha = 1f
            binding.viewCallStatusDot.scaleX = 1f
            binding.viewCallStatusDot.scaleY = 1f
        }
    }

    private fun circleGlassDrawable(fill: Int, stroke: Int, d: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke((1f * d).toInt().coerceAtLeast(1), stroke)
        }

    private fun updatePetNameDisplay(name: String) {
        binding.tvCallPetName.text = name
        binding.btnCallPetNameWrap.contentDescription = "$name. Companion name. Tap to rename."
    }

    private fun updateVoiceChipDisplay(voiceName: String) {
        val clean = voiceName.trim().ifBlank { VoiceCatalog.DEFAULT_MALE }
        binding.tvCallVoiceChip.text = "♪ $clean ▾"
        binding.btnCallVoiceChip.contentDescription = "Active voice: $clean. Tap to choose from all 30 voices."
    }

    private fun setupHeroGeometry() {
        binding.layoutCallHero.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            val w = r - l
            val h = b - t
            if (w != oldR - oldL || h != oldB - oldT) {
                binding.layoutCallHero.post { updateHeroPetGeometry(w, h, force = false) }
            }
        }
        binding.layoutCallHero.post {
            updateHeroPetGeometry(binding.layoutCallHero.width, binding.layoutCallHero.height, force = true)
        }
    }

    private fun updateHeroPetGeometry(availW: Int, availH: Int, force: Boolean) {
        if (availW <= 0 || availH <= 0) return
        if (!force && availW == lastHeroW && availH == lastHeroH) return
        lastHeroW = availW
        lastHeroH = availH

        val d = resources.displayMetrics.density
        val camOn = ::cameraController.isInitialized && cameraController.isActive.value
        val petInPip = camOn && cameraFullScreen

        applyCameraLayout(camOn = camOn, fullBleed = cameraFullScreen, d = d)
        binding.callPetStage.setPipMode(petInPip)

        val petGroupLp = binding.layoutCallPetGroup.layoutParams as FrameLayout.LayoutParams
        val stageSizePx: Int
        val badgeMarginPx: Int

        if (petInPip) {
            stageSizePx = (min(availW, availH) * 0.28f).toInt().coerceIn((88f * d).toInt(), (112f * d).toInt())
            badgeMarginPx = (4f * d).toInt()
            petGroupLp.gravity = Gravity.TOP or Gravity.END
            petGroupLp.marginEnd = (16f * d).toInt()
            petGroupLp.topMargin = (12f * d).toInt()
            binding.btnCallPetNameWrap.visibility = View.GONE
            binding.tvCallPhase.visibility = View.GONE
            binding.btnCallVoiceChip.visibility = View.GONE
        } else {
            val textBlockPx = (130f * d).toInt()
            val maxFromH = (availH - textBlockPx).coerceAtLeast((132f * d).toInt())
            val maxFromW = (availW - (28f * d).toInt()).coerceAtLeast((132f * d).toInt())
            stageSizePx = minOf(maxFromW, maxFromH, (310f * d).toInt())
            badgeMarginPx = (stageSizePx * 0.085f).toInt()
            petGroupLp.gravity = Gravity.CENTER
            petGroupLp.marginEnd = 0
            petGroupLp.topMargin = 0
            binding.btnCallPetNameWrap.visibility = View.VISIBLE
            binding.tvCallPhase.visibility = View.VISIBLE
            binding.btnCallVoiceChip.visibility = View.VISIBLE
        }
        binding.layoutCallPetGroup.layoutParams = petGroupLp

        val boxLp = binding.frameCallPetContainer.layoutParams
        if (boxLp.width != stageSizePx || boxLp.height != stageSizePx) {
            boxLp.width = stageSizePx
            boxLp.height = stageSizePx
            binding.frameCallPetContainer.layoutParams = boxLp
        }
        val badgeLp = binding.ivCallPetBadge.layoutParams as FrameLayout.LayoutParams
        badgeLp.marginEnd = badgeMarginPx
        badgeLp.bottomMargin = badgeMarginPx
        binding.ivCallPetBadge.layoutParams = badgeLp
        binding.tvCallPetName.maxWidth = (availW - (48f * d).toInt()).coerceAtLeast((96f * d).toInt())
        binding.tvCallVoiceChip.maxWidth = (availW - (48f * d).toInt()).coerceAtLeast((100f * d).toInt())
    }

    private fun applyCameraLayout(camOn: Boolean, fullBleed: Boolean, d: Float) {
        val host = binding.frameCallCameraHost
        if (!camOn) {
            host.visibility = View.GONE
            binding.viewCallTopScrim.visibility = View.GONE
            binding.viewCallBottomScrim.visibility = View.GONE
            binding.btnCallCameraFlip.visibility = View.GONE
            binding.tvCallCamBadge.visibility = View.GONE
            host.setOnClickListener(null)
            return
        }

        host.visibility = View.VISIBLE
        binding.btnCallCameraFlip.visibility = View.VISIBLE
        binding.tvCallCamBadge.visibility = View.VISIBLE
        val lp = host.layoutParams as FrameLayout.LayoutParams
        val cornerPx = if (fullBleed) 0f else 22f * d

        if (fullBleed) {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.gravity = Gravity.CENTER
            lp.topMargin = 0
            lp.marginEnd = 0
            host.elevation = 0f
            host.foreground = null
            binding.viewCallTopScrim.visibility = View.VISIBLE
            binding.viewCallBottomScrim.visibility = View.VISIBLE
            host.setOnClickListener(null)
            host.isClickable = false
        } else {
            val pipW = (104f * d).toInt()
            val pipH = (144f * d).toInt()
            lp.width = pipW
            lp.height = pipH
            lp.gravity = Gravity.TOP or Gravity.END
            lp.topMargin = (96f * d).toInt()
            lp.marginEnd = (16f * d).toInt()
            host.elevation = 10f * d
            host.foreground = GradientDrawable().apply {
                cornerRadius = cornerPx
                setColor(Color.TRANSPARENT)
                setStroke((1.5f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(ChatThemeColors.accent(this@LiveVoiceCallActivity), 195))
            }
            binding.viewCallTopScrim.visibility = View.GONE
            binding.viewCallBottomScrim.visibility = View.GONE
            host.isClickable = true
            host.contentDescription = "Live camera preview. Tap to expand full screen."
            host.setOnClickListener {
                cameraFullScreen = true
                updateHeroPetGeometry(binding.layoutCallHero.width, binding.layoutCallHero.height, force = true)
            }
        }

        host.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (cornerPx > 0f) outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
                else outline.setRect(0, 0, view.width, view.height)
            }
        }
        host.layoutParams = lp
    }

    /** Swipe-down from top bar minimizes call smoothly with spring-back. */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupSwipeToDismiss() {
        val threshold = 110f * resources.displayMetrics.density
        binding.layoutCallTopBar.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartY = ev.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (ev.rawY - dragStartY).coerceAtLeast(0f)
                    if (dy > 8f) {
                        binding.rootLiveCall.translationY = dy * 0.85f
                        binding.rootLiveCall.alpha = (1f - dy / (threshold * 3f)).coerceIn(0.6f, 1f)
                    }
                    dy > 24f
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dy = (ev.rawY - dragStartY).coerceAtLeast(0f)
                    if (dy >= threshold) {
                        binding.rootLiveCall.animate()
                            .translationY(binding.rootLiveCall.height.toFloat())
                            .alpha(0f)
                            .setDuration(CallAnimationSpec.GESTURE_SWIPE_DISMISS_MS)
                            .withEndAction { finish() }
                            .start()
                        true
                    } else {
                        binding.rootLiveCall.animate()
                            .translationY(0f)
                            .alpha(1f)
                            .setDuration(CallAnimationSpec.GESTURE_SWIPE_DISMISS_MS)
                            .setInterpolator(OvershootInterpolator(1.2f))
                            .start()
                        false
                    }
                }
                else -> false
            }
        }
    }

    private fun setupButtons() {
        listOf(
            binding.btnCallMinimize,
            binding.btnCallMore,
            binding.btnCallVoiceChip,
            binding.btnCallCameraFlip,
            binding.btnCallMute,
            binding.btnCallVideo,
            binding.btnCallSpeaker,
            binding.btnCallScreenShare,
            binding.btnCallEnd
        ).forEach { LiquidMotion.pressFeel(it) }

        binding.btnCallMinimize.setOnClickListener {
            ViewSprings.pop(it, 0.90f, 1f)
            finish()
        }

        binding.btnAudioRoute.setOnClickListener { showAudioRouteDialog() }
        binding.btnCallMore.setOnClickListener {
            ViewSprings.pop(it, 0.90f, 1f)
            showMoreSheet()
        }
        binding.btnCallErrorDismiss.setOnClickListener {
            errorDismissed = true
            binding.layoutCallErrorBanner.visibility = View.GONE
        }

        binding.btnCallPetNameWrap.setOnClickListener {
            PetNameSheet.show(this, firstTime = false) { name ->
                updatePetNameDisplay(name)
            }
        }

        binding.btnCallVoiceChip.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            ViewSprings.pop(it, 0.94f, 1f)
            showVoicePickerSheet()
        }

        // Tap pet: swap PiP in Video Call full-camera mode, else barge-in interrupt when speaking, else joyful tap bounce.
        binding.callPetStage.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (cameraController.isActive.value && cameraFullScreen) {
                cameraFullScreen = false
                updateHeroPetGeometry(binding.layoutCallHero.width, binding.layoutCallHero.height, force = true)
            } else if (JarvisConversationService.conversationState.value == ConversationState.SPEAKING) {
                triggerBargeInInterrupt()
            } else if (!transcript.hasGriefContent()) {
                binding.callPetStage.triggerTapBounce()
            }
        }

        binding.callPetStage.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            triggerHeartReaction()
            true
        }

        binding.layoutCallCaptions.setOnClickListener { showFullTranscriptDialog() }

        binding.btnCallCameraFlip.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            ViewSprings.pop(it, 0.88f, 1f)
            cameraController.flipCamera()
        }
        binding.tvCallCamBadge.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            cameraController.flipCamera()
        }

        binding.btnCallMute.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            ViewSprings.pop(it, 0.90f, 1f)
            JarvisConversationService.setMicMuted(!JarvisConversationService.isMicMuted.value)
        }

        binding.btnCallVideo.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            ViewSprings.pop(it, 0.90f, 1f)
            toggleVideoCall()
        }

        binding.btnCallSpeaker.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            ViewSprings.pop(it, 0.90f, 1f)
            val cur = JarvisConversationService.audioRoute.value
            val next = if (cur == HeadsetAudioRouter.AudioRoute.EARPIECE) {
                HeadsetAudioRouter.AudioRoute.SPEAKER
            } else {
                HeadsetAudioRouter.AudioRoute.EARPIECE
            }
            JarvisConversationService.setAudioRoute(next)
        }

        binding.btnCallScreenShare.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            ViewSprings.pop(it, 0.90f, 1f)
            if (JarvisConversationService.isScreenSharing.value) {
                JarvisConversationService.stopScreenCapture()
                JarvisConversationService.demoteFromMediaProjection()
            } else {
                requestScreenShareStart()
            }
        }

        // Direct instant hangup — NO confirmation dialog, NO end summary options.
        binding.btnCallEnd.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            cutCallAndCloseDirectly()
        }
    }

    private fun cutCallAndCloseDirectly() {
        if (endedByUser) return
        endedByUser = true
        connectingRequested = false
        autoSaveTranscriptOnce()
        stopStatusDotPulse()
        stopCameraVideoCall()
        if (::callSoundEngine.isInitialized) {
            callSoundEngine.play(com.jarvis.assistant.ui.call.CallSoundEngine.Sound.DISCONNECT)
        }
        lipSyncEngine.interrupt(SystemClock.uptimeMillis())
        JarvisConversationService.stopScreenCapture()
        JarvisConversationService.endLiveCall(this)
        JarvisConversationService.setChatboxCallActive(false)
        releaseProximity()
        finish()
    }

    private fun requestScreenShareStart() {
        if (!JarvisConversationService.isSessionOn.value ||
            !JarvisConversationService.connectionStatus.value.equals("LIVE", ignoreCase = true)
        ) {
            Toast.makeText(this, "Pehle call connect hone do, phir screen share karo.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!JarvisConversationService.supportsRealtimeVision()) {
            showVisionUnavailableMessage("Screen Share")
            return
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenShareLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun toggleVideoCall() {
        if (cameraController.isActive.value) {
            stopCameraVideoCall()
            return
        }
        startCameraVideoIfPermitted(useFront = null)
    }

    private fun startCameraVideoIfPermitted(useFront: Boolean?) {
        if (!JarvisConversationService.isSessionOn.value ||
            !JarvisConversationService.connectionStatus.value.equals("LIVE", ignoreCase = true)
        ) {
            Toast.makeText(this, "Pehle call LIVE hone do, phir Video Call chalu karo.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!JarvisConversationService.supportsRealtimeVision()) {
            showVisionUnavailableMessage("Video Call")
            return
        }
        if (!PermissionHelper.hasCameraPermission(this)) {
            pendingStartVideoAfterPerm = true
            pendingVideoUseFront = useFront
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        beginCameraVideoCall(useFront ?: cameraController.isFrontCamera.value)
    }

    private fun beginCameraVideoCall(useFront: Boolean = cameraController.isFrontCamera.value) {
        if (JarvisConversationService.isScreenSharing.value) {
            JarvisConversationService.stopScreenCapture()
            JarvisConversationService.demoteFromMediaProjection()
        }
        cameraFullScreen = true
        JarvisConversationService.setCameraVideoActive(true)
        cameraController.start(this, binding.callCameraPreview, useFront)
        updateHeroPetGeometry(binding.layoutCallHero.width, binding.layoutCallHero.height, force = true)
    }

    private fun stopCameraVideoCall() {
        cameraController.stop()
        JarvisConversationService.setCameraVideoActive(false)
        cameraFullScreen = true
        if (::binding.isInitialized) {
            updateHeroPetGeometry(binding.layoutCallHero.width, binding.layoutCallHero.height, force = true)
        }
    }

    private fun showVisionUnavailableMessage(feature: String) {
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("$feature vision ke liye Gemini Live chahiye")
            .setMessage("Abhi active voice engine audio-only hai (e.g. Groq live camera frames receive nahi karta). Settings me Gemini Live engine chuno taaki JARVIS aapko real time me dekh sake.")
            .setPositiveButton("Settings kholo") { _, _ ->
                startActivity(Intent(this, ApiConnectionActivity::class.java))
            }
            .setNegativeButton("Theek hai", null)
            .show()
    }

    private fun triggerBargeInInterrupt() {
        lipSyncEngine.interrupt(SystemClock.uptimeMillis())
        JarvisConversationService.interruptPlayback()
        isInterruptedFlash = true
        binding.tvCallPhase.text = CallState.INTERRUPTED.statusLine
        binding.callPetStage.setCallState(CallState.INTERRUPTED, JarvisConversationService.isMicMuted.value)
        binding.ivCallPetBadge.setImageResource(R.drawable.ic_call_hand)
        binding.ivCallPetBadge.imageTintList = ColorStateList.valueOf(ChatThemeColors.warning(this))
        binding.ivCallPetBadge.visibility = View.VISIBLE
        lifecycleScope.launch {
            delay(650L)
            isInterruptedFlash = false
        }
    }

    private fun triggerHeartReaction() {
        if (transcript.hasGriefContent()) return
        binding.callPetStage.triggerHappyReaction(1400L)
        val heart = binding.ivCallHeartPop
        heart.animate().cancel()
        heart.visibility = View.VISIBLE
        heart.alpha = 0f
        heart.scaleX = 0.4f
        heart.scaleY = 0.4f
        heart.translationY = 0f
        heart.animate()
            .alpha(1f)
            .scaleX(1.15f)
            .scaleY(1.15f)
            .translationY(-18f * resources.displayMetrics.density)
            .setDuration(260L)
            .setInterpolator(OvershootInterpolator(1.6f))
            .withEndAction {
                heart.animate()
                    .alpha(0f)
                    .translationY(-42f * resources.displayMetrics.density)
                    .setDuration(320L)
                    .withEndAction { heart.visibility = View.INVISIBLE }
                    .start()
            }
            .start()
    }

    private fun ensureMicAndStart() {
        if (!PermissionHelper.hasRecordAudioPermission(this)) {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            !PermissionHelper.hasNotificationPermission(this)
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (!JarvisConversationService.isSessionOn.value) {
            transcript.clear()
            lastUserCaption = ""
            lastAssistantCaption = ""
            sawSessionActive = false
            errorDismissed = false
        }
        beginLiveServiceCall()
    }

    private fun beginLiveServiceCall() {
        connectingRequested = true
        callStartLocalMs = JarvisConversationService.callStartedAtMs.value ?: System.currentTimeMillis()
        if (JarvisConversationService.isSessionOn.value && JarvisConversationService.textOnlySession) {
            JarvisConversationService.enableVoiceCapture()
        } else if (!JarvisConversationService.isSessionOn.value) {
            val intent = Intent(this, JarvisConversationService::class.java)
                .setAction(JarvisConversationService.ACTION_START_CONVERSATION)
            ContextCompat.startForegroundService(this, intent)
        }
    }

    private fun observeCallState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // 1. Live duration ticker (1 Hz)
                launch {
                    while (isActive) {
                        val started = JarvisConversationService.callStartedAtMs.value ?: callStartLocalMs
                        val on = JarvisConversationService.isSessionOn.value
                        val status = JarvisConversationService.connectionStatus.value
                        val label = when {
                            on && status.equals("LIVE", ignoreCase = true) -> "LIVE"
                            on -> "CONNECTING"
                            connectingRequested -> "CALLING"
                            else -> "ENDED"
                        }
                        binding.tvCallStatus.text = "$label · ${LiveCallController.formatDuration(System.currentTimeMillis() - started)}"
                        delay(1_000L)
                    }
                }

                // 2. Discrete CallState updates ONLY (zero 50Hz drawable allocations!)
                launch {
                    combine(
                        JarvisConversationService.isSessionOn,
                        JarvisConversationService.connectionStatus,
                        JarvisConversationService.conversationState,
                        JarvisConversationService.isMicMuted,
                        JarvisConversationService.liveError
                    ) { on, status, state, muted, err ->
                        DiscreteCallSnap(on, status, state, muted, err != null)
                    }.distinctUntilChanged().collect { snap ->
                        if (snap.isOn) {
                            sawSessionActive = true
                            connectingRequested = false
                            JarvisConversationService.callStartedAtMs.value?.let { callStartLocalMs = it }
                            if (pendingAutoStartVideo && snap.status.equals("LIVE", ignoreCase = true)) {
                                val useFront = pendingAutoStartVideoFront
                                pendingAutoStartVideo = false
                                pendingAutoStartVideoFront = null
                                startCameraVideoIfPermitted(useFront)
                            }
                        } else if (sawSessionActive && !endedByUser) {
                            // External or Jarvis-initiated hangup: close cleanly with zero dialog!
                            sawSessionActive = false
                            endedByUser = true
                            stopStatusDotPulse()
                            stopCameraVideoCall()
                            lipSyncEngine.interrupt(SystemClock.uptimeMillis())
                            releaseProximity()
                            finish()
                            return@collect
                        }

                        val nextState = CallStateMapper.resolve(
                            isSessionOn = snap.isOn,
                            connectionStatus = snap.status,
                            conversationState = snap.state,
                            isMicMuted = snap.muted,
                            isConnecting = connectingRequested,
                            hasError = snap.hasError,
                            isEnded = endedByUser,
                            isInterrupted = isInterruptedFlash
                        )

                        val stateChanged = nextState != currentCallState
                        val prevState = currentCallState
                        currentCallState = nextState

                        if (stateChanged && ::callSoundEngine.isInitialized) {
                            when (nextState) {
                                CallState.CONNECTING -> callSoundEngine.startRinging()
                                CallState.LISTENING -> {
                                    if (prevState == CallState.CONNECTING) {
                                        callSoundEngine.play(com.jarvis.assistant.ui.call.CallSoundEngine.Sound.CONNECT)
                                        proactiveCoach.onCallConnected(System.currentTimeMillis())
                                        if (isIncomingJarvisCall && !incomingGreetingSent) {
                                            incomingGreetingSent = true
                                            val opening = com.jarvis.assistant.ui.call.ProactiveCallCoach.callBehaviorInstruction(
                                                isIncomingJarvisCall = true,
                                                incomingReasonSummary = incomingReasonSummary
                                            )
                                            JarvisConversationService.sendTextMessage(opening)
                                        }
                                    } else {
                                        callSoundEngine.stopRinging()
                                    }
                                }
                                CallState.INTERRUPTED -> {
                                    callSoundEngine.play(com.jarvis.assistant.ui.call.CallSoundEngine.Sound.BARGE_IN)
                                    proactiveCoach.onUserSpoke(System.currentTimeMillis())
                                }
                                CallState.ERROR -> callSoundEngine.play(com.jarvis.assistant.ui.call.CallSoundEngine.Sound.ERROR)
                                CallState.MUTED -> callSoundEngine.play(com.jarvis.assistant.ui.call.CallSoundEngine.Sound.MUTE)
                                else -> {
                                    if (prevState == CallState.MUTED && nextState != CallState.ENDED) {
                                        callSoundEngine.play(com.jarvis.assistant.ui.call.CallSoundEngine.Sound.UNMUTE)
                                    }
                                }
                            }
                        }
                        if (nextState == CallState.SPEAKING) {
                            proactiveCoach.onAssistantSpoke(System.currentTimeMillis())
                        }

                        binding.tvCallPhase.text = if (nextState == CallState.SPEAKING) {
                            LiveCallController.phaseLabel(snap.isOn, snap.status, snap.state, snap.muted, connectingRequested)
                        } else {
                            nextState.statusLine
                        }

                        binding.callPetStage.setCallState(nextState, snap.muted)
                        binding.callWaveformView.setState(nextState.waveformMode, JarvisConversationService.audioLevel.value)

                        if (stateChanged && nextState != CallState.SPEAKING) {
                            val clearQueue = nextState == CallState.LISTENING ||
                                nextState == CallState.INTERRUPTED ||
                                nextState == CallState.ENDED
                            if (nextState == CallState.INTERRUPTED) {
                                lipSyncEngine.interrupt(SystemClock.uptimeMillis())
                            } else {
                                lipSyncEngine.toSilence(SystemClock.uptimeMillis(), clearQueue = clearQueue)
                            }
                        }

                        applyStatusDotVisual(nextState, snap.isOn, snap.status, snap.muted)
                        applyMuteButtonVisual(snap.muted)

                        val accent = ChatThemeColors.accent(this@LiveVoiceCallActivity)
                        val error = ChatThemeColors.error(this@LiveVoiceCallActivity)
                        val secondary = ChatThemeColors.textSecondary(this@LiveVoiceCallActivity)
                        binding.ivCallWaveformIcon.imageTintList = ColorStateList.valueOf(
                            when (nextState) {
                                CallState.SPEAKING, CallState.LISTENING -> accent
                                CallState.ERROR, CallState.MUTED -> error
                                else -> secondary
                            }
                        )

                        when (nextState) {
                            CallState.MUTED -> {
                                binding.ivCallPetBadge.setImageResource(R.drawable.ic_call_mic_mute)
                                binding.ivCallPetBadge.imageTintList = ColorStateList.valueOf(error)
                                binding.ivCallPetBadge.visibility = View.VISIBLE
                            }
                            CallState.INTERRUPTED -> {
                                binding.ivCallPetBadge.setImageResource(R.drawable.ic_call_hand)
                                binding.ivCallPetBadge.imageTintList = ColorStateList.valueOf(ChatThemeColors.warning(this@LiveVoiceCallActivity))
                                binding.ivCallPetBadge.visibility = View.VISIBLE
                            }
                            CallState.CONNECTING -> {
                                binding.ivCallPetBadge.setImageResource(R.drawable.ic_call_call)
                                binding.ivCallPetBadge.imageTintList = ColorStateList.valueOf(accent)
                                binding.ivCallPetBadge.visibility = View.VISIBLE
                            }
                            else -> binding.ivCallPetBadge.visibility = View.GONE
                        }
                    }
                }

                // 3. Lightweight continuous audio level -> waveform bars + lip-sync amplitude ONLY (zero chrome work!)
                launch {
                    JarvisConversationService.audioLevel.collect { level ->
                        binding.callWaveformView.setState(currentCallState.waveformMode, level)
                        lipSyncEngine.setAmplitude(LiveCallController.ringAmplitude(level))
                    }
                }

                // 4. Live CameraX Video Call state
                launch {
                    cameraController.isActive.collect { active ->
                        applyVideoButtonVisual(active)
                        updateHeroPetGeometry(binding.layoutCallHero.width, binding.layoutCallHero.height, force = true)
                    }
                }

                launch {
                    cameraController.lastError.collect { err ->
                        if (!err.isNullOrBlank()) {
                            Toast.makeText(this@LiveVoiceCallActivity, err, Toast.LENGTH_LONG).show()
                        }
                    }
                }

                launch {
                    cameraController.isFrontCamera.collect { isFront ->
                        binding.tvCallCamBadge.text = if (isFront) "● CAM · FRONT" else "● CAM · BACK"
                    }
                }

                // 5. Live user captions
                launch {
                    JarvisConversationService.liveUserTranscript.collect { text ->
                        if (text.isNotBlank()) {
                            transcript.record(CallTranscriptStore.Speaker.USER, text)
                            lastUserCaption = SecretRedactor().redact(text)
                            binding.tvCallUserCaption.text = "You: $lastUserCaption"
                            binding.tvCallUserCaption.alpha = 1f
                        } else if (lastUserCaption.isNotBlank()) {
                            binding.tvCallUserCaption.alpha = 0.65f
                        }
                        refreshCaptionVisibility()
                    }
                }

                // 6. Live assistant captions (feeds secondary word hints only; speaker audio leads timing!)
                launch {
                    JarvisConversationService.liveAssistantResponse.collect { text ->
                        if (text.isNotBlank()) {
                            transcript.record(CallTranscriptStore.Speaker.ASSISTANT, text)
                            lastAssistantCaption = SecretRedactor().redact(text)
                            val name = PetNamePrefs.displayName(this@LiveVoiceCallActivity)
                            binding.tvCallAssistantCaption.text = "$name: $lastAssistantCaption"
                            binding.tvCallAssistantCaption.alpha = 1f
                            lipSyncEngine.speakStreamingDelta(text, SystemClock.uptimeMillis())
                        } else {
                            lipSyncEngine.resetTranscript()
                            if (lastAssistantCaption.isNotBlank()) {
                                binding.tvCallAssistantCaption.alpha = 0.72f
                            }
                        }
                        refreshCaptionVisibility()
                    }
                }

                // 7. Audio route + proximity wake lock (EARPIECE only!)
                launch {
                    JarvisConversationService.audioRoute.collect { route ->
                        val label = LiveCallController.routeLabel(route, JarvisConversationService.isHeadsetConnected())
                        binding.btnAudioRoute.text = "$label ▾"
                        val isEarpiece = route == HeadsetAudioRouter.AudioRoute.EARPIECE
                        binding.btnCallSpeaker.setImageResource(
                            if (isEarpiece) R.drawable.ic_call_speaker_off else R.drawable.ic_call_speaker
                        )
                        binding.tvCallSpeakerLabel.text = if (isEarpiece) "Earpiece" else "Speaker"
                        if (isEarpiece) acquireProximity() else releaseProximity()
                    }
                }

                // 8. Screen sharing visual state
                launch {
                    JarvisConversationService.isScreenSharing.collect { sharing ->
                        applyShareButtonVisual(sharing)
                    }
                }

                // 9. Live Chatbox work chip
                launch {
                    ProviderRuntime.chatEngine(this@LiveVoiceCallActivity).workProgress.collect { prog ->
                        if (prog.isWorking) {
                            binding.tvCallWorkChip.visibility = View.VISIBLE
                            binding.tvCallWorkChip.text = "⚙ ${prog.actionText.ifBlank { "Working…" }.take(34)}"
                        } else {
                            binding.tvCallWorkChip.visibility = View.GONE
                        }
                    }
                }

                // 10. Honest dismissible error banner
                launch {
                    JarvisConversationService.liveError.collect { err ->
                        if (err == null) {
                            errorDismissed = false
                            animateErrorBanner(false)
                        } else if (!errorDismissed) {
                            binding.tvCallError.text = "${err.title}: ${err.message}"
                            binding.tvCallError.setOnClickListener {
                                startActivity(Intent(this@LiveVoiceCallActivity, ApiConnectionActivity::class.java))
                            }
                            animateErrorBanner(true)
                        }
                    }
                }

                // 11. Reactive active voice name & switching state
                launch {
                    combine(
                        JarvisConversationService.activeVoiceName,
                        JarvisConversationService.isSwitchingVoice
                    ) { voice, switching -> voice to switching }
                        .distinctUntilChanged()
                        .collect { (voice, switching) ->
                            if (switching) {
                                binding.tvCallVoiceChip.text = "♪ Switching to $voice…"
                            } else {
                                updateVoiceChipDisplay(voice)
                            }
                        }
                }

                // 12. Full Jarvis self-control UI command bus (from ChatBox / Gemini Live / Groq Live tool calls)
                launch {
                    JarvisConversationService.liveCallUiCommands.collect { cmd ->
                        when (cmd) {
                            is JarvisConversationService.LiveCallUiCommand.StartVideo -> {
                                startCameraVideoIfPermitted(cmd.useFront)
                            }
                            JarvisConversationService.LiveCallUiCommand.StopVideo -> {
                                stopCameraVideoCall()
                            }
                            JarvisConversationService.LiveCallUiCommand.FlipCamera -> {
                                if (cameraController.isActive.value) cameraController.flipCamera()
                                else startCameraVideoIfPermitted(null)
                            }
                            is JarvisConversationService.LiveCallUiCommand.SetCameraFacing -> {
                                if (cameraController.isActive.value) cameraController.setFrontCamera(cmd.useFront)
                                else startCameraVideoIfPermitted(cmd.useFront)
                            }
                            is JarvisConversationService.LiveCallUiCommand.SetCaptions -> {
                                captionsEnabled = cmd.enabled
                                refreshCaptionVisibility()
                            }
                            JarvisConversationService.LiveCallUiCommand.SwapPip -> {
                                if (cameraController.isActive.value) {
                                    cameraFullScreen = !cameraFullScreen
                                    updateHeroPetGeometry(binding.layoutCallHero.width, binding.layoutCallHero.height, force = true)
                                }
                            }
                            JarvisConversationService.LiveCallUiCommand.RequestScreenShare -> {
                                requestScreenShareStart()
                            }
                            JarvisConversationService.LiveCallUiCommand.SaveTranscript -> {
                                saveTranscriptToChatbox()
                            }
                            JarvisConversationService.LiveCallUiCommand.CloseCallUi -> {
                                endedByUser = true
                                stopStatusDotPulse()
                                stopCameraVideoCall()
                                lipSyncEngine.interrupt(SystemClock.uptimeMillis())
                                releaseProximity()
                                finish()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun animateErrorBanner(show: Boolean) {
        if (errorBannerVisible == show && binding.layoutCallErrorBanner.visibility == if (show) View.VISIBLE else View.GONE) return
        errorBannerVisible = show
        val banner = binding.layoutCallErrorBanner
        banner.animate().cancel()
        if (show) {
            banner.alpha = 0f
            banner.translationY = -8f * resources.displayMetrics.density
            banner.visibility = View.VISIBLE
            banner.animate().alpha(1f).translationY(0f).setDuration(200L).setInterpolator(DecelerateInterpolator()).start()
        } else {
            banner.animate().alpha(0f).setDuration(150L).withEndAction { banner.visibility = View.GONE }.start()
        }
    }

    private fun refreshCaptionVisibility() {
        val showUser = captionsEnabled && binding.tvCallUserCaption.text.isNotBlank()
        val showAssistant = captionsEnabled && binding.tvCallAssistantCaption.text.isNotBlank()
        binding.tvCallUserCaption.visibility = if (showUser) View.VISIBLE else View.GONE
        binding.tvCallAssistantCaption.visibility = if (showAssistant) View.VISIBLE else View.GONE
        val shouldShow = showUser || showAssistant
        if (captionContainerVisible == shouldShow) return
        captionContainerVisible = shouldShow
        val card = binding.layoutCallCaptions
        card.animate().cancel()
        if (shouldShow) {
            card.alpha = 0f
            card.translationY = 10f * resources.displayMetrics.density
            card.visibility = View.VISIBLE
            card.animate().alpha(1f).translationY(0f).setDuration(220L).setInterpolator(DecelerateInterpolator()).start()
        } else {
            card.animate().alpha(0f).setDuration(160L).withEndAction { card.visibility = View.INVISIBLE }.start()
        }
    }

    private fun showAudioRouteDialog() {
        val current = JarvisConversationService.audioRoute.value
        val items = arrayOf("Auto (Headset / Speaker)", "Speaker", "Earpiece", "Bluetooth / Wired Headset")
        val routes = arrayOf(
            HeadsetAudioRouter.AudioRoute.AUTO,
            HeadsetAudioRouter.AudioRoute.SPEAKER,
            HeadsetAudioRouter.AudioRoute.EARPIECE,
            HeadsetAudioRouter.AudioRoute.HEADSET
        )
        val checked = routes.indexOf(current).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Audio Output")
            .setSingleChoiceItems(items, checked) { dialog, idx ->
                JarvisConversationService.setAudioRoute(routes[idx])
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMoreSheet() {
        moreSheetDialog?.dismiss()
        val sheet = BottomSheetDialog(this)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val surface = ChatThemeColors.sheetSurfaceColor(this)
        val cardFill = ChatThemeColors.sheetCardFillColor(this)
        val primary = ChatThemeColors.textPrimary(this)
        val secondary = ChatThemeColors.textSecondary(this)
        val accent = ChatThemeColors.accent(this)
        val border = ChatThemeColors.cardBorder(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(26))
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(26f * d, 26f * d, 26f * d, 26f * d, 0f, 0f, 0f, 0f)
                setColor(surface)
                setStroke(dp(1), ColorUtils.setAlphaComponent(border, 120))
            }
        }

        root.addView(View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = 3f * d
                setColor(ColorUtils.setAlphaComponent(secondary, 100))
            }
        }, LinearLayout.LayoutParams(dp(40), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(14)
        })

        root.addView(TextView(this).apply {
            text = "Call Controls"
            textSize = 18f
            typeface = JarvisFonts.bold
            setTextColor(primary)
            setPadding(dp(4), 0, dp(4), dp(12))
        })

        fun addActionRow(iconRes: Int, title: String, subtitle: String, tint: Int = accent, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(54)
                setPadding(dp(12), dp(10), dp(14), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = 16f * d
                    setColor(cardFill)
                    setStroke(dp(1), ColorUtils.setAlphaComponent(border, 95))
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    sheet.dismiss()
                    onClick()
                }
            }
            val icon = ImageView(this).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(tint)
            }
            row.addView(icon, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(14) })
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(this).apply {
                text = title
                textSize = 14.5f
                typeface = JarvisFonts.semibold
                setTextColor(primary)
            })
            col.addView(TextView(this).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(secondary)
            })
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }

        val curColour = PetAnimationManager.current(this).displayName
        val routeText = binding.btnAudioRoute.text.toString().removeSuffix(" ▾")

        val scroll = ScrollView(this).apply { addView(root) }

        addActionRow(
            R.drawable.ic_call_hand,
            "Interrupt / Raise Hand",
            "Jarvis ko turant roko aur apni baat bolo",
            ChatThemeColors.warning(this)
        ) { triggerBargeInInterrupt() }

        addActionRow(
            R.drawable.ic_call_chat,
            if (captionsEnabled) "Captions: ON" else "Captions: OFF",
            "Live text subtitles dikhao ya chhupao"
        ) {
            captionsEnabled = !captionsEnabled
            refreshCaptionVisibility()
        }

        addActionRow(
            R.drawable.ic_call_speaker,
            "Audio Output ($routeText)",
            "Speaker, Earpiece, ya Bluetooth headset chuno"
        ) { showAudioRouteDialog() }

        addActionRow(
            R.drawable.ic_call_heart,
            "Send Heart Reaction",
            "Companion ke saath cute reaction play karo"
        ) { triggerHeartReaction() }

        addActionRow(
            R.drawable.ic_call_keyboard,
            "Switch to Chatbox Keyboard",
            "Call background me chalti rahegi"
        ) { finish() }

        addActionRow(
            R.drawable.ic_call_share,
            "Transcript & Share",
            "Full transcript dekho, copy ya ChatBox me save karo"
        ) { showFullTranscriptDialog() }

        addActionRow(
            R.drawable.ic_call_plus,
            "Pet Colour ($curColour)",
            "Red, Powder Blue, ya Beige chuno"
        ) {
            PetAnimationManager.showColourPickerDialog(this) { colour ->
                binding.callPetStage.loadPortrait(colour)
            }
        }

        val activeVoice = JarvisConversationService.activeVoiceName.value
        addActionRow(
            R.drawable.ic_call_speaker,
            "Change Voice ($activeVoice)",
            "Choose from all 30 male & female live voices"
        ) { showVoicePickerSheet() }

        addActionRow(
            R.drawable.ic_call_settings,
            "Switch Companion (${AIIdentityRegistry.get(AIIdentityManager.currentId(this)).displayName})",
            "Choose from all 10 AI companions"
        ) { showPersonaPickerSheet() }

        sheet.setContentView(scroll)
        sheet.show()
        moreSheetDialog = sheet
    }

    private fun showVoicePickerSheet() {
        voiceSheetDialog?.dismiss()
        val sheet = BottomSheetDialog(this, R.style.ThemeOverlay_Jarvis_BottomSheet)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val surface = ChatThemeColors.sheetSurfaceColor(this)
        val cardFill = ChatThemeColors.sheetCardFillColor(this)
        val primary = ChatThemeColors.textPrimary(this)
        val secondary = ChatThemeColors.textSecondary(this)
        val muted = ChatThemeColors.textMuted(this)
        val accent = ChatThemeColors.accent(this)
        val border = ChatThemeColors.cardBorder(this)
        val currentVoice = JarvisConversationService.syncActiveVoiceName(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(22))
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(26f * d, 26f * d, 26f * d, 26f * d, 0f, 0f, 0f, 0f)
                setColor(surface)
                setStroke(dp(1), ColorUtils.setAlphaComponent(border, 120))
            }
        }

        // Drag handle
        root.addView(View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = 3f * d
                setColor(ColorUtils.setAlphaComponent(secondary, 100))
            }
        }, LinearLayout.LayoutParams(dp(40), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(12)
        })

        // Title + count pill
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(4))
        }
        headerRow.addView(TextView(this).apply {
            text = "Jarvis Voice"
            textSize = 19f
            typeface = JarvisFonts.bold
            setTextColor(primary)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(TextView(this).apply {
            text = "${VoiceCatalog.female.size + VoiceCatalog.male.size} voices"
            textSize = 11.5f
            typeface = JarvisFonts.semibold
            setTextColor(accent)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = 14f * d
                setColor(ColorUtils.setAlphaComponent(accent, 28))
                setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 90))
            }
        })
        root.addView(headerRow)

        root.addView(TextView(this).apply {
            text = "Active: $currentVoice · Instant switch on Groq; smooth reconnect on Gemini Live"
            textSize = 12f
            typeface = JarvisFonts.regular
            setTextColor(secondary)
            setPadding(dp(4), 0, dp(4), dp(12))
        })

        // Search bar
        val searchInput = EditText(this).apply {
            hint = "Search voice name or style (e.g. Warm, Firm, Breeze)…"
            setHintTextColor(muted)
            setTextColor(primary)
            textSize = 14f
            typeface = JarvisFonts.regular
            isSingleLine = true
            minHeight = dp(48)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = 14f * d
                setColor(cardFill)
                setStroke(dp(1), ColorUtils.setAlphaComponent(border, 120))
            }
        }
        root.addView(searchInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })

        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            addView(listContainer)
        }
        val maxScrollH = (resources.displayMetrics.heightPixels * 0.56f).toInt()
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxScrollH))

        fun addSection(title: String, voices: List<VoiceInfo>) {
            if (voices.isEmpty()) return
            listContainer.addView(TextView(this).apply {
                text = title
                textSize = 12f
                typeface = JarvisFonts.semibold
                setTextColor(muted)
                letterSpacing = 0.06f
                setPadding(dp(4), dp(10), dp(4), dp(6))
            })
            voices.forEach { info ->
                val selected = info.name.equals(currentVoice, ignoreCase = true)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(52)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    background = GradientDrawable().apply {
                        cornerRadius = 14f * d
                        setColor(if (selected) ColorUtils.setAlphaComponent(accent, 30) else cardFill)
                        setStroke(
                            if (selected) (1.5f * d).toInt().coerceAtLeast(1) else dp(1),
                            if (selected) accent else ColorUtils.setAlphaComponent(border, 90)
                        )
                    }
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        sheet.dismiss()
                        if (!selected) {
                            val ok = JarvisConversationService.switchVoiceLive(this@LiveVoiceCallActivity, info.name)
                            if (ok) {
                                updateVoiceChipDisplay(info.name)
                                Toast.makeText(
                                    this@LiveVoiceCallActivity,
                                    "Voice set to ${info.name} (${info.style})",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                Toast.makeText(
                                    this@LiveVoiceCallActivity,
                                    "Could not switch voice to ${info.name}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(this).apply {
                    text = info.name
                    textSize = 15f
                    typeface = if (selected) JarvisFonts.bold else JarvisFonts.semibold
                    setTextColor(if (selected) accent else primary)
                })
                col.addView(TextView(this).apply {
                    text = info.style
                    textSize = 12f
                    typeface = JarvisFonts.regular
                    setTextColor(secondary)
                })
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (selected) {
                    row.addView(TextView(this).apply {
                        text = "✓ Active"
                        textSize = 12f
                        typeface = JarvisFonts.semibold
                        setTextColor(accent)
                    })
                }
                listContainer.addView(row, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) })
            }
        }

        fun renderVoices(query: String) {
            listContainer.removeAllViews()
            val q = query.trim().lowercase()
            val fem = VoiceCatalog.female.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.style.lowercase().contains(q) }
            val male = VoiceCatalog.male.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.style.lowercase().contains(q) }
            addSection("FEMALE (${fem.size})", fem)
            addSection("MALE (${male.size})", male)
            if (fem.isEmpty() && male.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = "No voices match \"$query\""
                    textSize = 13.5f
                    typeface = JarvisFonts.regular
                    setTextColor(secondary)
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(24), dp(12), dp(24))
                })
            }
        }

        renderVoices("")
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderVoices(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        sheet.setContentView(root)
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        sheet.show()
        voiceSheetDialog = sheet
    }

    private fun showPersonaPickerSheet() {
        personaSheetDialog?.dismiss()
        val sheet = BottomSheetDialog(this, R.style.ThemeOverlay_Jarvis_BottomSheet)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val surface = ChatThemeColors.sheetSurfaceColor(this)
        val cardFill = ChatThemeColors.sheetCardFillColor(this)
        val primary = ChatThemeColors.textPrimary(this)
        val secondary = ChatThemeColors.textSecondary(this)
        val accent = ChatThemeColors.accent(this)
        val border = ChatThemeColors.cardBorder(this)
        val currentId = AIIdentityManager.currentId(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(22))
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(26f * d, 26f * d, 26f * d, 26f * d, 0f, 0f, 0f, 0f)
                setColor(surface)
                setStroke(dp(1), ColorUtils.setAlphaComponent(border, 120))
            }
        }
        root.addView(View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = 3f * d
                setColor(ColorUtils.setAlphaComponent(secondary, 100))
            }
        }, LinearLayout.LayoutParams(dp(40), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(12)
        })
        root.addView(TextView(this).apply {
            text = "Switch Companion"
            textSize = 19f
            typeface = JarvisFonts.bold
            setTextColor(primary)
            setPadding(dp(4), 0, dp(4), dp(12))
        })

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        AIIdentityRegistry.allProfiles.forEach { profile ->
            val selected = profile.id == currentId
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(54)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = 14f * d
                    setColor(if (selected) ColorUtils.setAlphaComponent(accent, 30) else cardFill)
                    setStroke(
                        if (selected) (1.5f * d).toInt().coerceAtLeast(1) else dp(1),
                        if (selected) accent else ColorUtils.setAlphaComponent(border, 90)
                    )
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    sheet.dismiss()
                    if (!selected) {
                        val persona = PersonaMode.Persona.values().firstOrNull { p -> p.toIdentityId() == profile.id }
                        if (persona != null) {
                            JarvisConversationService.requestPersonaSwitch(this@LiveVoiceCallActivity, persona)
                        } else {
                            AIIdentityManager.switchIdentity(this@LiveVoiceCallActivity, profile.id, announce = true)
                        }
                        updatePetNameDisplay(PetNamePrefs.displayName(this@LiveVoiceCallActivity))
                        updateVoiceChipDisplay(JarvisConversationService.syncActiveVoiceName(this@LiveVoiceCallActivity))
                        Toast.makeText(this@LiveVoiceCallActivity, "Switched to ${profile.displayName}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(this).apply {
                text = profile.displayName
                textSize = 15f
                typeface = if (selected) JarvisFonts.bold else JarvisFonts.semibold
                setTextColor(if (selected) accent else primary)
            })
            col.addView(TextView(this).apply {
                text = "${profile.id.tagline} · Voice: ${AIVoiceManager.resolveGeminiVoiceName(this@LiveVoiceCallActivity, profile.id)}"
                textSize = 12f
                typeface = JarvisFonts.regular
                setTextColor(secondary)
            })
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (selected) {
                row.addView(TextView(this).apply {
                    text = "✓ Active"
                    textSize = 12f
                    typeface = JarvisFonts.semibold
                    setTextColor(accent)
                })
            }
            list.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })
        }
        val scroll = ScrollView(this).apply { addView(list) }
        val maxH = (resources.displayMetrics.heightPixels * 0.58f).toInt()
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH))
        sheet.setContentView(root)
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        sheet.show()
        personaSheetDialog = sheet
    }

    private fun shareTranscript() {
        val dur = LiveCallController.formatDuration(
            System.currentTimeMillis() - (JarvisConversationService.callStartedAtMs.value ?: callStartLocalMs)
        )
        val text = transcript.formatPlain(dur, PetNamePrefs.displayName(this))
        if (text.isBlank()) {
            Toast.makeText(this, "Share karne ke liye abhi transcript khaali hai.", Toast.LENGTH_SHORT).show()
            return
        }
        val i = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "JARVIS Live Call ($dur)")
            .putExtra(Intent.EXTRA_TEXT, text)
        runCatching { startActivity(Intent.createChooser(i, "Share transcript")) }
    }

    private fun showFullTranscriptDialog() {
        val dur = LiveCallController.formatDuration(
            System.currentTimeMillis() - (JarvisConversationService.callStartedAtMs.value ?: callStartLocalMs)
        )
        val text = transcript.formatPlain(dur, PetNamePrefs.displayName(this))
            .ifBlank { "Abhi tak koi caption capture nahi hua." }
        val tv = TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(ChatThemeColors.textPrimary(this@LiveVoiceCallActivity))
            setTextIsSelectable(true)
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, p / 2)
            setLineSpacing(0f, 1.25f)
        }
        val scroll = ScrollView(this).apply { addView(tv) }
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Call Transcript")
            .setView(scroll)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Call transcript", text))
                Toast.makeText(this, "Transcript copied", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Share") { _, _ -> shareTranscript() }
            .setNegativeButton("Save") { _, _ -> saveTranscriptToChatbox() }
            .show()
    }

    private fun saveTranscriptToChatbox(showToast: Boolean = true): Boolean {
        val dur = LiveCallController.formatDuration(
            System.currentTimeMillis() - (JarvisConversationService.callStartedAtMs.value ?: callStartLocalMs)
        )
        val name = PetNamePrefs.displayName(this)
        val body = transcript.formatPlain(dur, name)
        if (body.isBlank()) {
            if (showToast) {
                Toast.makeText(this, "Save karne ke liye abhi transcript khaali hai.", Toast.LENGTH_SHORT).show()
            }
            return false
        }
        JarvisApp.instance.chatRepository.addCompletedTurn(
            userText = "Live Call ($dur)",
            jarvisText = body
        )
        if (showToast) {
            Toast.makeText(this, "ChatBox me save ho gaya!", Toast.LENGTH_SHORT).show()
        }
        return true
    }

    private fun autoSaveTranscriptOnce() {
        if (transcriptAutoSaved || transcript.isEmpty()) return
        transcriptAutoSaved = true
        val entries = transcript.snapshot()
        saveTranscriptToChatbox(showToast = false)
        val userLines = entries
            .filter { it.speaker == CallTranscriptStore.Speaker.USER }
            .map { it.text }
            .filter { it.isNotBlank() }
        if (userLines.isNotEmpty()) {
            val appCtx = applicationContext
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                runCatching {
                    val memoryStore = com.jarvis.assistant.tools.ToolRuntime.get(appCtx).memory
                    userLines.forEach { line ->
                        com.jarvis.assistant.tools.memory.MemoryAutoExtractor.extractAndSave(line, memoryStore)
                    }
                }
            }
        }
    }

    private fun acquireProximity() {
        if (proximityLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            if (pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                proximityLock = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "jarvis:call_proximity")
                proximityLock?.acquire(60 * 60 * 1000L)
            }
        }
    }

    private fun releaseProximity() {
        runCatching {
            if (proximityLock?.isHeld == true) proximityLock?.release()
        }
        proximityLock = null
    }

    override fun onPause() {
        stopStatusDotPulse()
        if (::cameraController.isInitialized && cameraController.isActive.value) {
            stopCameraVideoCall()
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        updatePetNameDisplay(PetNamePrefs.displayName(this))
        updateVoiceChipDisplay(JarvisConversationService.syncActiveVoiceName(this))
        binding.callPetStage.loadPortrait(PetAnimationManager.current(this))
        styleChrome()
    }

    override fun onDestroy() {
        autoSaveTranscriptOnce()
        stopStatusDotPulse()
        if (::callSoundEngine.isInitialized) {
            callSoundEngine.release()
        }
        JarvisConversationService.setChatboxCallActive(false)
        if (::binding.isInitialized) {
            binding.callPetStage.onAnimationTick = null
        }
        if (::cameraController.isInitialized) {
            cameraController.release()
            JarvisConversationService.setCameraVideoActive(false)
        }
        moreSheetDialog?.dismiss()
        moreSheetDialog = null
        voiceSheetDialog?.dismiss()
        voiceSheetDialog = null
        personaSheetDialog?.dismiss()
        personaSheetDialog = null
        batteryDialog?.dismiss()
        batteryDialog = null
        releaseProximity()
        super.onDestroy()
    }

    private data class DiscreteCallSnap(
        val isOn: Boolean,
        val status: String,
        val state: ConversationState,
        val muted: Boolean,
        val hasError: Boolean
    )

    companion object {
        const val EXTRA_AUTO_START_VIDEO = "extra_auto_start_video"
        const val EXTRA_CAMERA_FACING_FRONT = "extra_camera_facing_front"
        const val EXTRA_IS_INCOMING_JARVIS_CALL = "extra_is_incoming_jarvis_call"
        const val EXTRA_INCOMING_REASON = "extra_incoming_reason"

        fun launch(context: Context) {
            val intent = Intent(context, LiveVoiceCallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }

        fun launchVideo(context: Context, useFrontCamera: Boolean = true) {
            val intent = Intent(context, LiveVoiceCallActivity::class.java)
                .putExtra(EXTRA_AUTO_START_VIDEO, true)
                .putExtra(EXTRA_CAMERA_FACING_FRONT, useFrontCamera)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }

        fun launchIncomingCall(context: Context, reasonSummary: String) {
            val intent = Intent(context, LiveVoiceCallActivity::class.java)
                .putExtra(EXTRA_IS_INCOMING_JARVIS_CALL, true)
                .putExtra(EXTRA_INCOMING_REASON, reasonSummary)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            context.startActivity(intent)
        }
    }
}
