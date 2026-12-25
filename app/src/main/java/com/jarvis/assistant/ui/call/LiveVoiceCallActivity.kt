package com.jarvis.assistant.ui.call

import android.Manifest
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
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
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
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.audio.HeadsetAudioRouter
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.databinding.ActivityLiveVoiceCallBinding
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
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.settings.ApiConnectionActivity
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.ThemeManager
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
 * 4. **Complete CameraX Video Call:** Foreground lifecycle-bound [LiveCameraController], tap-to-swap
 *    PiP (full camera ↔ circular pet), front/back flip, mutual exclusion with Screen Share, and
 *    all secondary controls tucked neatly inside the `More` bottom sheet.
 */
class LiveVoiceCallActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLiveVoiceCallBinding
    private val transcript: CallTranscriptStore get() = LiveCallController.activeTranscript

    private var captionsEnabled = true
    private var connectingRequested = false
    private var endedByUser = false
    private var sawSessionActive = false
    private var summaryShown = false
    private var errorDismissed = false
    private var isInterruptedFlash = false
    private var currentCallState: CallState = CallState.CONNECTING
    private var lastUserCaption = ""
    private var lastAssistantCaption = ""
    private var endSummaryDialog: androidx.appcompat.app.AlertDialog? = null
    private var moreSheetDialog: BottomSheetDialog? = null
    private var proximityLock: PowerManager.WakeLock? = null
    private var callStartLocalMs = 0L
    private var lastHeroW = 0
    private var lastHeroH = 0
    private var dragStartY = 0f

    // Cached state-button drawables (zero per-frame allocations!)
    private var lastRenderedMuted: Boolean? = null
    private var lastRenderedCamActive: Boolean? = null
    private var lastRenderedSharing: Boolean? = null
    private var lastRenderedDotColor: Int = 0

    /** When true and camera video is ON, Camera fills the full backdrop and Pet floats in PiP. */
    private var cameraFullScreen = true
    private var pendingStartVideoAfterPerm = false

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
        pendingStartVideoAfterPerm = false
        if (granted && shouldStart) {
            beginCameraVideoCall()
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

        cameraController = LiveCameraController(this) { jpeg ->
            JarvisConversationService.sendCameraFrame(jpeg)
        }

        callStartLocalMs = JarvisConversationService.callStartedAtMs.value ?: System.currentTimeMillis()

        // Single unified 60/120fps tick driving lock-free audio-first lip-sync + voice halo!
        binding.callPetStage.onAnimationTick = { nowMs ->
            // The speaker decides: audible speech moves the mouth even if the state label lags.
            val mouthFrame = JarvisConversationService.currentMouthFrame()
            val speaking = mouthFrame.voiced || currentCallState == CallState.SPEAKING
            val rawAmp = if (speaking) mouthFrame.amplitude else JarvisConversationService.audioLevel.value
            binding.callPetStage.setVoiceLevel(rawAmp)
            lipSyncEngine.tick(
                nowMs = nowMs,
                isSpeaking = speaking,
                acoustic = mouthFrame.frequencyData,
                mouthFrame = mouthFrame
            )
        }

        styleChrome()
        updatePetNameDisplay(PetNamePrefs.displayName(this))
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

        // Floating liquid-glass status pill + badges + caption card + dock capsule.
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
            cornerRadius = 36f * d
            setColor(glassFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
        }

        binding.btnCallMinimize.background = circleGlassDrawable(buttonFill, strokeColor, d)
        binding.btnCallMore.background = circleGlassDrawable(buttonFill, strokeColor, d)
        binding.btnCallCameraFlip.background = circleGlassDrawable(buttonFill, strokeColor, d)
        binding.btnCallSpeaker.background = circleGlassDrawable(buttonFill, strokeColor, d)

        binding.btnCallEnd.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(error)
        }
        binding.btnCallEnd.imageTintList = ColorStateList.valueOf(ChatThemeColors.onColor(error))

        binding.tvCallPetName.background = GradientDrawable().apply {
            cornerRadius = 20f * d
            setColor(glassFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
        }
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
        val dotColor = when {
            muted || state == CallState.ERROR -> ChatThemeColors.error(this)
            isOn && status.equals("LIVE", ignoreCase = true) -> ChatThemeColors.success(this)
            else -> ChatThemeColors.accent(this)
        }
        if (lastRenderedDotColor == dotColor) return
        lastRenderedDotColor = dotColor
        binding.viewCallStatusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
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
        } else {
            val textBlockPx = (82f * d).toInt()
            val maxFromH = (availH - textBlockPx).coerceAtLeast((140f * d).toInt())
            val maxFromW = (availW - (28f * d).toInt()).coerceAtLeast((140f * d).toInt())
            stageSizePx = minOf(maxFromW, maxFromH, (316f * d).toInt())
            badgeMarginPx = (stageSizePx * 0.085f).toInt()
            petGroupLp.gravity = Gravity.CENTER
            petGroupLp.marginEnd = 0
            petGroupLp.topMargin = 0
            binding.btnCallPetNameWrap.visibility = View.VISIBLE
            binding.tvCallPhase.visibility = View.VISIBLE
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
                if (!JarvisConversationService.isSessionOn.value ||
                    !JarvisConversationService.connectionStatus.value.equals("LIVE", ignoreCase = true)
                ) {
                    Toast.makeText(this, "Pehle call connect hone do, phir screen share karo.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (!JarvisConversationService.supportsRealtimeVision()) {
                    showVisionUnavailableMessage("Screen Share")
                    return@setOnClickListener
                }
                val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenShareLauncher.launch(mpm.createScreenCaptureIntent())
            }
        }

        binding.btnCallEnd.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            endedByUser = true
            connectingRequested = false
            stopCameraVideoCall()
            lipSyncEngine.interrupt(SystemClock.uptimeMillis())
            binding.callPetStage.triggerWave()
            val durationMs = System.currentTimeMillis() - (JarvisConversationService.callStartedAtMs.value ?: callStartLocalMs)
            JarvisConversationService.stopScreenCapture()
            JarvisConversationService.endLiveCall(this)
            releaseProximity()
            showCallEndSummary(durationMs)
        }
    }

    private fun toggleVideoCall() {
        if (cameraController.isActive.value) {
            stopCameraVideoCall()
            return
        }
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
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        beginCameraVideoCall()
    }

    private fun beginCameraVideoCall() {
        if (JarvisConversationService.isScreenSharing.value) {
            JarvisConversationService.stopScreenCapture()
            JarvisConversationService.demoteFromMediaProjection()
        }
        cameraFullScreen = true
        JarvisConversationService.setCameraVideoActive(true)
        cameraController.start(this, binding.callCameraPreview, cameraController.isFrontCamera.value)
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
        if (!PermissionHelper.hasBatteryOptimizationPermission(this)) {
            endSummaryDialog?.dismiss()
            endSummaryDialog = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                .setTitle("Background call permission")
                .setMessage("Call background me na ruke, iske liye Jarvis ke liye Battery Optimization OFF (Unrestricted) kar do.")
                .setPositiveButton("Settings kholo") { _, _ ->
                    PermissionHelper.requestBatteryOptimization(this)
                }
                .setNegativeButton("Band karo") { _, _ -> finish() }
                .show()
            return
        }
        if (!JarvisConversationService.isSessionOn.value) {
            transcript.clear()
            lastUserCaption = ""
            lastAssistantCaption = ""
            summaryShown = false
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
                        } else if (sawSessionActive && !endedByUser && !summaryShown) {
                            sawSessionActive = false
                            stopCameraVideoCall()
                            val durMs = System.currentTimeMillis() - callStartLocalMs
                            releaseProximity()
                            showCallEndSummary(durMs)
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
                        currentCallState = nextState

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
                            binding.layoutCallErrorBanner.visibility = View.GONE
                        } else if (!errorDismissed) {
                            binding.layoutCallErrorBanner.visibility = View.VISIBLE
                            binding.tvCallError.text = "${err.title}: ${err.message}"
                            binding.tvCallError.setOnClickListener {
                                startActivity(Intent(this@LiveVoiceCallActivity, ApiConnectionActivity::class.java))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun refreshCaptionVisibility() {
        val showUser = captionsEnabled && binding.tvCallUserCaption.text.isNotBlank()
        val showAssistant = captionsEnabled && binding.tvCallAssistantCaption.text.isNotBlank()
        binding.tvCallUserCaption.visibility = if (showUser) View.VISIBLE else View.GONE
        binding.tvCallAssistantCaption.visibility = if (showAssistant) View.VISIBLE else View.GONE
        // Hide empty translucent card container completely until real captions appear.
        binding.layoutCallCaptions.visibility = if (showUser || showAssistant) View.VISIBLE else View.INVISIBLE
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

        val curPersona = PersonaMode.current(this)
        val nextPersona = if (curPersona == PersonaMode.Persona.JARVIS) PersonaMode.Persona.KYRAA else PersonaMode.Persona.JARVIS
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

        addActionRow(
            R.drawable.ic_call_settings,
            "Switch to ${nextPersona.display}",
            "Active voice companion persona badlo"
        ) {
            JarvisConversationService.requestPersonaSwitch(this, nextPersona)
            updatePetNameDisplay(PetNamePrefs.displayName(this))
            Toast.makeText(this, "Switched to ${nextPersona.display}", Toast.LENGTH_SHORT).show()
        }

        sheet.setContentView(scroll)
        sheet.show()
        moreSheetDialog = sheet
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

    private fun saveTranscriptToChatbox(): Boolean {
        val dur = LiveCallController.formatDuration(
            System.currentTimeMillis() - (JarvisConversationService.callStartedAtMs.value ?: callStartLocalMs)
        )
        val name = PetNamePrefs.displayName(this)
        val body = transcript.formatPlain(dur, name)
        if (body.isBlank()) {
            Toast.makeText(this, "Save karne ke liye abhi transcript khaali hai.", Toast.LENGTH_SHORT).show()
            return false
        }
        JarvisApp.instance.chatRepository.addCompletedTurn(
            userText = "Live Call ($dur)",
            jarvisText = body
        )
        Toast.makeText(this, "ChatBox me save ho gaya!", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun showCallEndSummary(durationMs: Long) {
        if (summaryShown || isFinishing || isDestroyed) return
        summaryShown = true
        val dur = LiveCallController.formatDuration(durationMs)
        val hasLines = !transcript.isEmpty()
        val msg = if (hasLines) {
            "Call duration: $dur\nKya is call ka transcript ChatBox me save karna hai?"
        } else {
            "Call duration: $dur"
        }
        val builder = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Call khatm hui")
            .setMessage(msg)
            .setCancelable(false)
            .setNegativeButton("Band karo") { _, _ ->
                transcript.clear()
                finish()
            }
            .setNeutralButton("Phir se call") { _, _ ->
                endedByUser = false
                summaryShown = false
                sawSessionActive = false
                errorDismissed = false
                transcript.clear()
                lastUserCaption = ""
                lastAssistantCaption = ""
                ensureMicAndStart()
            }
        if (hasLines) {
            builder.setPositiveButton("Save to ChatBox") { _, _ ->
                saveTranscriptToChatbox()
                transcript.clear()
                finish()
            }
        }
        endSummaryDialog?.dismiss()
        endSummaryDialog = builder.show()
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
        if (::cameraController.isInitialized && cameraController.isActive.value) {
            stopCameraVideoCall()
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        updatePetNameDisplay(PetNamePrefs.displayName(this))
        binding.callPetStage.loadPortrait(PetAnimationManager.current(this))
        styleChrome()
    }

    override fun onDestroy() {
        if (::binding.isInitialized) {
            binding.callPetStage.onAnimationTick = null
        }
        if (::cameraController.isInitialized) {
            cameraController.release()
            JarvisConversationService.setCameraVideoActive(false)
        }
        moreSheetDialog?.dismiss()
        moreSheetDialog = null
        endSummaryDialog?.dismiss()
        endSummaryDialog = null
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
        fun launch(context: Context) {
            val intent = Intent(context, LiveVoiceCallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            context.startActivity(intent)
        }
    }
}
