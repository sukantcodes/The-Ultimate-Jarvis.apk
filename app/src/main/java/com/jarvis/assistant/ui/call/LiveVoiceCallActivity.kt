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
import com.jarvis.assistant.ui.call.lipsync.PetFaceTracker
import com.jarvis.assistant.ui.call.lipsync.PetGesture
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.GlassMotion
import com.jarvis.assistant.ui.chat.JollyPetView
import com.jarvis.assistant.ui.chat.PetAnimationManager
import com.jarvis.assistant.ui.chat.PetNamePrefs
import com.jarvis.assistant.ui.chat.PetNameSheet
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.settings.ApiConnectionActivity
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.ThemeManager
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Flagship liquid-glass in-app Live Voice & Video Call screen (Chatbox-only).
 *
 * Upgraded across all 3 pillars:
 * 1. **Immediate, Live, Accurate Lip-Sync:** Driven directly at 60fps from DAC-aligned
 *    `AudioTrack.getPlaybackHeadPosition()` 20ms Goertzel formant slices ([LipSyncDsp])
 *    via [LipSyncEngine], with aspect-aware [PetFaceTracker] lock across 448x768 & 480x480 clips.
 * 2. **Premium Minimal Liquid-Glass UI:** Full-bleed [GlassBackdropView], voice-reactive glow,
 *    compact combined status/route pill, floating 5-button glass capsule dock, and a sleek
 *    `More` bottom sheet (zero clutter, zero lost features, zero static hex colors).
 * 3. **Real Working CameraX Video Call:** Foreground lifecycle-bound [LiveCameraController]
 *    streaming upright JPEG frames (`<= 768px`, 1 FPS) directly to Gemini Live `realtimeInput.video`,
 *    with seamless tap-to-swap PiP (full camera ↔ full pet), front/back flip, live privacy badge,
 *    mutual exclusion with Screen Share, and honest warning on non-vision engines (Groq).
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
    private var currentCardCornerDp = 28f
    private var dragStartY = 0f
    private var lastGestureAtMs = 0L

    /** When true and camera video is ON, Camera fills the full backdrop and Pet floats in PiP. */
    private var cameraFullScreen = true
    private var pendingStartVideoAfterPerm = false

    private val petFaceTracker = PetFaceTracker()
    private val lipSyncEngine = LipSyncEngine { open, width, round, teeth, tongue ->
        if (::binding.isInitialized) {
            binding.callMouthOverlay.setMouth(open, width, round, teeth, tongue)
        }
    }

    private lateinit var cameraController: LiveCameraController

    private var mouthOverlayAlpha = 0f
    private var lipSyncRunning = false
    private val lipSyncTicker = object : Runnable {
        override fun run() {
            if (!lipSyncRunning || isFinishing || isDestroyed) {
                lipSyncRunning = false
                return
            }
            val now = SystemClock.uptimeMillis()
            val speaking = currentCallState == CallState.SPEAKING
            val mouthFrame = if (speaking) JarvisConversationService.currentMouthFrame() else null

            // Track real pet eyes, smile, head tilt, and exact cream skin tone (aspect-aware, throttled).
            if (speaking || mouthOverlayAlpha > 0.05f) {
                val anchor = petFaceTracker.track(
                    frameGrabber = { bmp -> binding.callPetView.grabCurrentFrameInto(bmp) },
                    nowMs = now,
                    force = mouthOverlayAlpha < 0.05f && speaking,
                    videoAspectHint = binding.callPetView.currentVideoAspect()
                )
                binding.callMouthOverlay.setFaceAnchor(anchor)
            }

            lipSyncEngine.tick(
                nowMs = now,
                isSpeaking = speaking,
                acoustic = mouthFrame?.frequencyData,
                mouthFrame = mouthFrame
            )

            // Instant expressive fade-in (~2 frames) so mouth animation starts visibly on word 1.
            val targetAlpha = if (speaking) 1f else 0f
            mouthOverlayAlpha += (targetAlpha - mouthOverlayAlpha) * if (speaking) 0.62f else 0.34f
            if (mouthOverlayAlpha < 0.02f && !speaking) mouthOverlayAlpha = 0f
            binding.callMouthOverlay.setActiveAlpha(mouthOverlayAlpha)

            // Subtle ambient backdrop glow pulsing with real speaker loudness.
            val rawAmp = mouthFrame?.amplitude ?: JarvisConversationService.audioLevel.value
            val amp = LiveCallController.ringAmplitude(rawAmp)
            if (cameraController.isActive.value && cameraFullScreen) {
                binding.callAmbientGlow.alpha = 0f
            } else {
                val targetGlow = when (currentCallState) {
                    CallState.SPEAKING -> 0.28f + amp * 0.42f
                    CallState.LISTENING -> 0.18f + amp * 0.22f
                    CallState.THINKING -> 0.22f
                    else -> 0.16f
                }
                binding.callAmbientGlow.alpha += (targetGlow - binding.callAmbientGlow.alpha) * 0.25f
            }

            // Gentle amplitude-driven head bob on the pet + mouth pair (synchronized 1:1).
            if (speaking && GlassMotion.animationsOn(binding.callPetView)) {
                val bob = -amp * 4.0f * resources.displayMetrics.density *
                    (0.5f + 0.5f * sin((now / 115.0)).toFloat())
                binding.callPetView.translationY = bob
                binding.callMouthOverlay.translationY = bob
            } else {
                val curBob = binding.callPetView.translationY
                if (kotlin.math.abs(curBob) > 0.2f) {
                    val nextBob = curBob * 0.72f
                    binding.callPetView.translationY = nextBob
                    binding.callMouthOverlay.translationY = nextBob
                } else if (curBob != 0f) {
                    binding.callPetView.translationY = 0f
                    binding.callMouthOverlay.translationY = 0f
                }
            }

            if (speaking || mouthOverlayAlpha > 0.01f || kotlin.math.abs(binding.callPetView.translationY) > 0.2f) {
                binding.callMouthOverlay.postOnAnimation(this)
            } else {
                lipSyncRunning = false
            }
        }
    }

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
            // Mutual exclusion: stop live camera cleanly before starting screen projection.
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
        binding.callPetView.usePortraitCardOutline = true
        binding.callPetView.cardCornerRadiusDp = currentCardCornerDp
        binding.callVoiceRing.useRoundedRectMode = true

        styleChrome()
        updatePetNameDisplay(PetNamePrefs.displayName(this))
        setupHeroGeometry()
        setupSwipeToDismiss()
        binding.callPetView.enable(JollyPetView.State.CALL_IDLE)
        playPetGesture(PetGesture.WAVE_HI)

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
            if (isLight) 196 else 168
        )
        val buttonFill = ColorUtils.setAlphaComponent(
            ChatThemeColors.sheetSubtleFillColor(this),
            if (isLight) 208 else 182
        )
        val strokeColor = ColorUtils.setAlphaComponent(cardBorder, if (isLight) 130 else 108)
        val d = resources.displayMetrics.density

        // Ambient radial aura behind hero (zero static hex colors).
        binding.callAmbientGlow.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = resources.displayMetrics.widthPixels * 0.72f
            setGradientCenter(0.5f, 0.42f)
            colors = intArrayOf(
                ColorUtils.setAlphaComponent(accent, if (isLight) 54 else 72),
                ColorUtils.setAlphaComponent(secondary, if (isLight) 22 else 34),
                Color.TRANSPARENT
            )
        }

        // Camera video readability scrims tinted from active theme base.
        binding.viewCallTopScrim.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                ColorUtils.setAlphaComponent(baseBg, 190),
                Color.TRANSPARENT
            )
        )
        binding.viewCallBottomScrim.background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(
                ColorUtils.setAlphaComponent(baseBg, 224),
                ColorUtils.setAlphaComponent(baseBg, 130),
                Color.TRANSPARENT
            )
        )

        // Floating liquid-glass status pill + dock capsule.
        binding.layoutCallStatusPill.background = GradientDrawable().apply {
            cornerRadius = 22f * d
            setColor(glassFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
        }
        binding.viewCallStatusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accent)
        }
        binding.tvCallCamBadge.background = GradientDrawable().apply {
            cornerRadius = 18f * d
            setColor(ColorUtils.setAlphaComponent(error, if (isLight) 215 else 198))
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(ChatThemeColors.onColor(error), 70))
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

        binding.layoutCallDockPill.background = GradientDrawable().apply {
            cornerRadius = 36f * d
            setColor(glassFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
        }

        binding.btnCallMinimize.background = circleGlassDrawable(buttonFill, strokeColor, d)
        binding.btnCallMore.background = circleGlassDrawable(buttonFill, strokeColor, d)
        binding.btnCallCameraFlip.background = circleGlassDrawable(buttonFill, strokeColor, d)

        listOf(
            binding.btnCallMute,
            binding.btnCallVideo,
            binding.btnCallSpeaker,
            binding.btnCallScreenShare
        ).forEach { btn ->
            btn.background = circleGlassDrawable(buttonFill, strokeColor, d)
        }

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
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(error, 140))
        }

        applyPetCardBorder(currentCardCornerDp)
        refreshDockButtonStates()
        binding.callVoiceRing.refreshTheme()
        binding.callWaveformView.refreshTheme()
        binding.callMouthOverlay.refreshTheme()
        binding.callGlassBackdrop.refreshScene()
        binding.callPetView.onThemeChanged()
    }

    private fun refreshDockButtonStates() {
        val accent = ChatThemeColors.accent(this)
        val error = ChatThemeColors.error(this)
        val primary = ChatThemeColors.textPrimary(this)
        val cardBorder = ChatThemeColors.cardBorder(this)
        val isLight = ChatThemeColors.isLight(this)
        val neutralFill = ColorUtils.setAlphaComponent(
            ChatThemeColors.sheetSubtleFillColor(this),
            if (isLight) 208 else 182
        )
        val d = resources.displayMetrics.density

        val muted = JarvisConversationService.isMicMuted.value
        binding.btnCallMute.setImageResource(if (muted) R.drawable.ic_call_mic_mute else R.drawable.ic_call_mic)
        binding.btnCallMute.background = circleGlassDrawable(
            if (muted) ColorUtils.setAlphaComponent(error, 215) else neutralFill,
            if (muted) error else ColorUtils.setAlphaComponent(cardBorder, 110),
            d
        )
        binding.btnCallMute.imageTintList = ColorStateList.valueOf(if (muted) ChatThemeColors.onColor(error) else primary)
        binding.tvCallMuteLabel.text = if (muted) "Unmute" else "Mic"

        val camActive = ::cameraController.isInitialized && cameraController.isActive.value
        binding.btnCallVideo.setImageResource(if (camActive) R.drawable.ic_call_video else R.drawable.ic_call_video_off)
        binding.btnCallVideo.background = circleGlassDrawable(
            if (camActive) accent else neutralFill,
            if (camActive) accent else ColorUtils.setAlphaComponent(cardBorder, 110),
            d
        )
        binding.btnCallVideo.imageTintList = ColorStateList.valueOf(if (camActive) ChatThemeColors.onColor(accent) else primary)
        binding.tvCallVideoLabel.text = if (camActive) "Stop Vid" else "Video"

        val sharing = JarvisConversationService.isScreenSharing.value
        binding.btnCallScreenShare.background = circleGlassDrawable(
            if (sharing) accent else neutralFill,
            if (sharing) accent else ColorUtils.setAlphaComponent(cardBorder, 110),
            d
        )
        binding.btnCallScreenShare.imageTintList = ColorStateList.valueOf(if (sharing) ChatThemeColors.onColor(accent) else primary)
        binding.tvCallShareLabel.text = if (sharing) "Sharing" else "Screen"
    }

    private fun circleGlassDrawable(fill: Int, stroke: Int, d: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke((1f * d).toInt().coerceAtLeast(1), stroke)
        }

    private fun applyPetCardBorder(cornerDp: Float) {
        val d = resources.displayMetrics.density
        val cardBorder = ChatThemeColors.cardBorder(this)
        val alpha = if (cameraController.isActive.value && cameraFullScreen) 165 else 88
        binding.callPetView.foreground = GradientDrawable().apply {
            cornerRadius = cornerDp * d
            setColor(Color.TRANSPARENT)
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(cardBorder, alpha))
        }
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
        val camOn = cameraController.isActive.value
        val petInPip = camOn && cameraFullScreen

        // Layout Camera Host (full-bleed vs floating rounded PiP card without rebinding CameraX!).
        applyCameraLayout(camOn = camOn, fullBleed = cameraFullScreen, d = d)

        val petGroupLp = binding.layoutCallPetGroup.layoutParams as FrameLayout.LayoutParams
        val ringPadPx: Int
        val size: LiveCallController.PortraitSize

        if (petInPip) {
            ringPadPx = (8f * d).toInt()
            val pipW = (availW * 0.25f).toInt().coerceIn((88f * d).toInt(), (116f * d).toInt())
            val pipH = (pipW * (LiveCallController.CALL_PORTRAIT_VIDEO_H / LiveCallController.CALL_PORTRAIT_VIDEO_W)).toInt()
            size = LiveCallController.PortraitSize(pipW, pipH)
            petGroupLp.gravity = Gravity.TOP or Gravity.END
            petGroupLp.marginEnd = (14f * d).toInt()
            petGroupLp.topMargin = (10f * d).toInt()
            binding.btnCallPetNameWrap.visibility = View.GONE
        } else {
            ringPadPx = ((if (availH < 260f * d) 12f else 20f) * d).toInt()
            val nameBlockPx = binding.btnCallPetNameWrap.measuredHeight.takeIf { it > 0 } ?: (50f * d).toInt()
            val safetyPx = (12f * d).toInt()
            val maxPetWPx = (232f * d).toInt()
            size = LiveCallController.computePortraitPetSize(
                availWidthPx = availW,
                availHeightPx = availH,
                ringPadPx = ringPadPx,
                nameBlockPx = nameBlockPx,
                maxPetWidthPx = maxPetWPx,
                safetyMarginPx = safetyPx
            )
            petGroupLp.gravity = Gravity.CENTER
            petGroupLp.marginEnd = 0
            petGroupLp.topMargin = 0
            binding.btnCallPetNameWrap.visibility = View.VISIBLE
        }
        binding.layoutCallPetGroup.layoutParams = petGroupLp

        val petLp = binding.callPetView.layoutParams
        if (petLp.width != size.widthPx || petLp.height != size.heightPx) {
            petLp.width = size.widthPx
            petLp.height = size.heightPx
            binding.callPetView.layoutParams = petLp
        }
        val mouthLp = binding.callMouthOverlay.layoutParams
        if (mouthLp.width != size.widthPx || mouthLp.height != size.heightPx) {
            mouthLp.width = size.widthPx
            mouthLp.height = size.heightPx
            binding.callMouthOverlay.layoutParams = mouthLp
        }
        binding.callMouthOverlay.translationY = binding.callPetView.translationY

        val boxW = size.widthPx + ringPadPx * 2
        val boxH = size.heightPx + ringPadPx * 2
        val boxLp = binding.frameCallPetContainer.layoutParams
        if (boxLp.width != boxW || boxLp.height != boxH) {
            boxLp.width = boxW
            boxLp.height = boxH
            binding.frameCallPetContainer.layoutParams = boxLp
        }
        val maxNameW = (availW - (48f * d).toInt()).coerceAtLeast((88f * d).toInt())
        binding.tvCallPetName.maxWidth = maxNameW

        val cornerDp = (size.widthPx / d * (if (petInPip) 0.16f else 0.145f)).coerceIn(14f, 30f)
        currentCardCornerDp = cornerDp
        binding.callPetView.cardCornerRadiusDp = cornerDp
        applyPetCardBorder(cornerDp)
        binding.callVoiceRing.setCardGeometry(size.widthPx, size.heightPx, cornerDp * d)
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
            val pipH = (146f * d).toInt()
            lp.width = pipW
            lp.height = pipH
            lp.gravity = Gravity.TOP or Gravity.END
            lp.topMargin = (96f * d).toInt()
            lp.marginEnd = (16f * d).toInt()
            host.elevation = 10f * d
            host.foreground = GradientDrawable().apply {
                cornerRadius = cornerPx
                setColor(Color.TRANSPARENT)
                setStroke((1.5f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(ChatThemeColors.accent(this@LiveVoiceCallActivity), 190))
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

        // Tap pet: swap PiP in Video Call full-camera mode, else barge-in interrupt when speaking, else squash-stretch wave.
        binding.callPetView.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (cameraController.isActive.value && cameraFullScreen) {
                cameraFullScreen = false
                updateHeroPetGeometry(binding.layoutCallHero.width, binding.layoutCallHero.height, force = true)
            } else if (JarvisConversationService.conversationState.value == ConversationState.SPEAKING) {
                triggerBargeInInterrupt()
            } else if (!transcript.hasGriefContent()) {
                playPetGesture(PetGesture.TAP_REACTION)
                binding.callPetView.setState(JollyPetView.State.FLIP, immediate = true)
            }
        }

        binding.callPetView.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            triggerHeartReaction()
            true
        }

        binding.layoutCallCaptions.setOnClickListener { showFullTranscriptDialog() }

        // Camera Flip button & privacy badge tap both switch Front <-> Back live.
        binding.btnCallCameraFlip.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            ViewSprings.pop(it, 0.88f, 1f)
            cameraController.flipCamera()
        }
        binding.tvCallCamBadge.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            cameraController.flipCamera()
        }

        // Primary 5-button liquid-glass dock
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
            playPetGesture(PetGesture.WAVE_HI)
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
        // Mutual exclusion: Screen Share and Camera Video never fight over realtimeInput.video.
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

    /** Exact barge-in rule: mouth closes cleanly within 65–80ms and returns to LISTENING. */
    private fun triggerBargeInInterrupt() {
        lipSyncEngine.interrupt(SystemClock.uptimeMillis())
        JarvisConversationService.interruptPlayback()
        isInterruptedFlash = true
        binding.tvCallPhase.text = CallState.INTERRUPTED.statusLine
        binding.ivCallPetBadge.setImageResource(R.drawable.ic_call_hand)
        binding.ivCallPetBadge.imageTintList = ColorStateList.valueOf(ChatThemeColors.warning(this))
        binding.ivCallPetBadge.visibility = View.VISIBLE
        playPetGesture(PetGesture.LISTENING_TILT)
        lifecycleScope.launch {
            delay(650L)
            isInterruptedFlash = false
        }
    }

    private fun triggerHeartReaction() {
        if (transcript.hasGriefContent()) return
        playPetGesture(PetGesture.LONG_PRESS_HEART)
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

    private fun playPetGesture(gesture: PetGesture) {
        if (!GlassMotion.animationsOn(binding.frameCallPetContainer)) return
        val now = SystemClock.uptimeMillis()
        if (now - lastGestureAtMs < 120L && gesture != PetGesture.LONG_PRESS_HEART) return
        lastGestureAtMs = now

        val v = binding.frameCallPetContainer
        val d = resources.displayMetrics.density
        v.animate().cancel()

        when (gesture) {
            PetGesture.LISTENING_TILT -> {
                v.animate().rotation(CallAnimationSpec.LISTENING_TILT_DEG).translationY(0f)
                    .scaleX(1f).scaleY(1f).setDuration(gesture.durationMs).start()
            }
            PetGesture.THINKING_LOOK_UP -> {
                v.animate().rotation(CallAnimationSpec.THINKING_TILT_DEG).translationY(-6f * d)
                    .scaleX(1f).scaleY(1f).setDuration(gesture.durationMs).start()
            }
            PetGesture.SAD_DROOP -> {
                v.animate().rotation(CallAnimationSpec.ERROR_DROOP_DEG).translationY(8f * d)
                    .scaleX(0.98f).scaleY(0.98f).setDuration(gesture.durationMs).start()
            }
            PetGesture.SLEEPING -> {
                v.animate().rotation(0f).translationY(0f)
                    .scaleX(CallAnimationSpec.SLEEP_BREATH_SCALE).scaleY(CallAnimationSpec.SLEEP_BREATH_SCALE)
                    .setDuration(1200L).start()
            }
            PetGesture.TAP_REACTION -> {
                v.scaleX = CallAnimationSpec.TAP_SQUASH_SCALE
                v.scaleY = CallAnimationSpec.TAP_SQUASH_SCALE
                v.animate().scaleX(CallAnimationSpec.TAP_STRETCH_SCALE).scaleY(CallAnimationSpec.TAP_STRETCH_SCALE)
                    .setDuration(220L)
                    .withEndAction { v.animate().scaleX(1f).scaleY(1f).setDuration(260L).start() }.start()
            }
            PetGesture.HAPPY_BOUNCE, PetGesture.LONG_PRESS_HEART -> {
                v.animate().translationY(-CallAnimationSpec.HAPPY_BOUNCE_DP * d)
                    .scaleX(1.03f).scaleY(1.03f).setDuration(240L)
                    .setInterpolator(OvershootInterpolator(1.4f))
                    .withEndAction { v.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(300L).start() }.start()
            }
            PetGesture.WAVE_HI -> {
                v.animate().rotation(-5f).setDuration(180L).withEndAction {
                    v.animate().rotation(5f).setDuration(220L).withEndAction {
                        v.animate().rotation(0f).setDuration(220L).start()
                    }.start()
                }.start()
            }
            PetGesture.NOD_YES -> {
                v.animate().rotation(0f).translationY(5f * d).setDuration(180L).withEndAction {
                    v.animate().translationY(0f).setDuration(220L).start()
                }.start()
            }
            PetGesture.SHAKE_NO -> {
                v.animate().rotation(-4f).setDuration(140L).withEndAction {
                    v.animate().rotation(4f).setDuration(140L).withEndAction {
                        v.animate().rotation(0f).setDuration(180L).start()
                    }.start()
                }.start()
            }
            PetGesture.SWIPE_DISMISS -> Unit
        }
    }

    private fun startLipSyncLoop() {
        if (lipSyncRunning || !::binding.isInitialized) return
        lipSyncRunning = true
        binding.callMouthOverlay.postOnAnimation(lipSyncTicker)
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
                // Live duration ticker (1 Hz)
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

                // Core CallState machine + lip-sync + waveform + single-layer gesture sync
                launch {
                    combine(
                        JarvisConversationService.isSessionOn,
                        JarvisConversationService.connectionStatus,
                        JarvisConversationService.conversationState,
                        JarvisConversationService.isMicMuted,
                        JarvisConversationService.audioLevel
                    ) { on, status, state, muted, level ->
                        CallUiSnap(on, status, state, muted, level)
                    }.collect { snap ->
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

                        val hasErr = JarvisConversationService.liveError.value != null
                        val nextState = CallStateMapper.resolve(
                            isSessionOn = snap.isOn,
                            connectionStatus = snap.status,
                            conversationState = snap.state,
                            isMicMuted = snap.muted,
                            isConnecting = connectingRequested,
                            hasError = hasErr,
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

                        binding.callVoiceRing.setVoiceState(
                            level = snap.level,
                            speaking = nextState == CallState.SPEAKING,
                            isMuted = snap.muted
                        )
                        binding.callWaveformView.setState(nextState.waveformMode, snap.level)
                        lipSyncEngine.setAmplitude(LiveCallController.ringAmplitude(snap.level))
                        if (nextState == CallState.SPEAKING) {
                            startLipSyncLoop()
                        } else if (stateChanged) {
                            val clearQueue = nextState == CallState.LISTENING || nextState == CallState.INTERRUPTED || nextState == CallState.ENDED
                            if (nextState == CallState.INTERRUPTED) {
                                lipSyncEngine.interrupt(SystemClock.uptimeMillis())
                            } else {
                                lipSyncEngine.toSilence(SystemClock.uptimeMillis(), clearQueue = clearQueue)
                            }
                            startLipSyncLoop()
                        }

                        if (stateChanged) playPetGesture(nextState.defaultGesture)

                        val accent = ChatThemeColors.accent(this@LiveVoiceCallActivity)
                        val error = ChatThemeColors.error(this@LiveVoiceCallActivity)
                        val success = ChatThemeColors.success(this@LiveVoiceCallActivity)
                        val primary = ChatThemeColors.textPrimary(this@LiveVoiceCallActivity)
                        val secondary = ChatThemeColors.textSecondary(this@LiveVoiceCallActivity)
                        val cardBorder = ChatThemeColors.cardBorder(this@LiveVoiceCallActivity)
                        val isLight = ChatThemeColors.isLight(this@LiveVoiceCallActivity)
                        val neutralFill = ColorUtils.setAlphaComponent(
                            ChatThemeColors.sheetSubtleFillColor(this@LiveVoiceCallActivity),
                            if (isLight) 208 else 182
                        )
                        val d = resources.displayMetrics.density

                        // Status dot reflects live connection accurately.
                        val dotColor = when {
                            snap.muted || nextState == CallState.ERROR -> error
                            snap.isOn && snap.status.equals("LIVE", ignoreCase = true) -> success
                            else -> accent
                        }
                        binding.viewCallStatusDot.background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(dotColor)
                        }

                        // Mute pill highlights cleanly in error tint when muted.
                        binding.btnCallMute.setImageResource(if (snap.muted) R.drawable.ic_call_mic_mute else R.drawable.ic_call_mic)
                        binding.btnCallMute.background = circleGlassDrawable(
                            if (snap.muted) ColorUtils.setAlphaComponent(error, 215) else neutralFill,
                            if (snap.muted) ColorUtils.setAlphaComponent(error, 255) else ColorUtils.setAlphaComponent(cardBorder, 110),
                            d
                        )
                        binding.btnCallMute.imageTintList = ColorStateList.valueOf(
                            if (snap.muted) ChatThemeColors.onColor(error) else primary
                        )
                        binding.tvCallMuteLabel.text = if (snap.muted) "Unmute" else "Mic"
                        binding.btnCallMute.contentDescription = if (snap.muted) "Unmute microphone" else "Mute microphone"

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

                        val workRunning = ProviderRuntime.chatEngine(this@LiveVoiceCallActivity).workProgress.value.isWorking
                        val petTarget = when {
                            workRunning -> JollyPetView.State.MAKING
                            snap.state == ConversationState.THINKING -> JollyPetView.State.WORKING
                            else -> JollyPetView.State.CALL_IDLE
                        }
                        if (binding.callPetView.state != petTarget && !binding.callPetView.state.oneShot) {
                            binding.callPetView.setState(petTarget, immediate = false)
                        }
                    }
                }

                // Live CameraX Video Call visual state
                launch {
                    cameraController.isActive.collect { active ->
                        val accent = ChatThemeColors.accent(this@LiveVoiceCallActivity)
                        val primary = ChatThemeColors.textPrimary(this@LiveVoiceCallActivity)
                        val cardBorder = ChatThemeColors.cardBorder(this@LiveVoiceCallActivity)
                        val isLight = ChatThemeColors.isLight(this@LiveVoiceCallActivity)
                        val neutralFill = ColorUtils.setAlphaComponent(
                            ChatThemeColors.sheetSubtleFillColor(this@LiveVoiceCallActivity),
                            if (isLight) 208 else 182
                        )
                        val d = resources.displayMetrics.density

                        binding.btnCallVideo.setImageResource(if (active) R.drawable.ic_call_video else R.drawable.ic_call_video_off)
                        binding.btnCallVideo.background = circleGlassDrawable(
                            if (active) accent else neutralFill,
                            if (active) accent else ColorUtils.setAlphaComponent(cardBorder, 110),
                            d
                        )
                        binding.btnCallVideo.imageTintList = ColorStateList.valueOf(
                            if (active) ChatThemeColors.onColor(accent) else primary
                        )
                        binding.tvCallVideoLabel.text = if (active) "Stop Vid" else "Video"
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

                // Live user captions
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

                // Live assistant captions (feeds secondary word hints only; speaker audio leads timing!)
                launch {
                    JarvisConversationService.liveAssistantResponse.collect { text ->
                        if (text.isNotBlank()) {
                            transcript.record(CallTranscriptStore.Speaker.ASSISTANT, text)
                            lastAssistantCaption = SecretRedactor().redact(text)
                            val name = PetNamePrefs.displayName(this@LiveVoiceCallActivity)
                            binding.tvCallAssistantCaption.text = "$name: $lastAssistantCaption"
                            binding.tvCallAssistantCaption.alpha = 1f
                            lipSyncEngine.speakStreamingDelta(text, SystemClock.uptimeMillis())
                            startLipSyncLoop()
                        } else {
                            lipSyncEngine.resetTranscript()
                            if (lastAssistantCaption.isNotBlank()) {
                                binding.tvCallAssistantCaption.alpha = 0.72f
                            }
                        }
                        refreshCaptionVisibility()
                    }
                }

                // Audio route + Speaker icon + proximity wake lock (EARPIECE only!)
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

                // Screen sharing visual state
                launch {
                    JarvisConversationService.isScreenSharing.collect { sharing ->
                        val accent = ChatThemeColors.accent(this@LiveVoiceCallActivity)
                        val primary = ChatThemeColors.textPrimary(this@LiveVoiceCallActivity)
                        val cardBorder = ChatThemeColors.cardBorder(this@LiveVoiceCallActivity)
                        val isLight = ChatThemeColors.isLight(this@LiveVoiceCallActivity)
                        val neutralFill = ColorUtils.setAlphaComponent(
                            ChatThemeColors.sheetSubtleFillColor(this@LiveVoiceCallActivity),
                            if (isLight) 208 else 182
                        )
                        val d = resources.displayMetrics.density

                        binding.btnCallScreenShare.background = circleGlassDrawable(
                            if (sharing) accent else neutralFill,
                            if (sharing) accent else ColorUtils.setAlphaComponent(cardBorder, 110),
                            d
                        )
                        binding.btnCallScreenShare.imageTintList = ColorStateList.valueOf(
                            if (sharing) ChatThemeColors.onColor(accent) else primary
                        )
                        binding.tvCallShareLabel.text = if (sharing) "Sharing" else "Screen"
                    }
                }

                // Live Chatbox work chip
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

                // Honest dismissible error banner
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
        binding.tvCallUserCaption.visibility =
            if (captionsEnabled && binding.tvCallUserCaption.text.isNotBlank()) View.VISIBLE else View.GONE
        binding.tvCallAssistantCaption.visibility =
            if (captionsEnabled && binding.tvCallAssistantCaption.text.isNotBlank()) View.VISIBLE else View.GONE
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

    /** Clean liquid-glass bottom sheet keeping all secondary call tools uncluttered & accessible. */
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

        // Drag handle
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
        ) { PetAnimationManager.showColourPickerDialog(this) { binding.callPetView.onThemeChanged() } }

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
        // Privacy guarantee: foreground-only camera immediately turns OFF when leaving the call screen.
        if (::cameraController.isInitialized && cameraController.isActive.value) {
            stopCameraVideoCall()
        }
        lipSyncRunning = false
        if (::binding.isInitialized) {
            binding.callMouthOverlay.removeCallbacks(lipSyncTicker)
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        updatePetNameDisplay(PetNamePrefs.displayName(this))
        styleChrome()
        if (currentCallState == CallState.SPEAKING) startLipSyncLoop()
    }

    override fun onDestroy() {
        lipSyncRunning = false
        if (::binding.isInitialized) {
            binding.callMouthOverlay.removeCallbacks(lipSyncTicker)
        }
        if (::cameraController.isInitialized) {
            cameraController.release()
            JarvisConversationService.setCameraVideoActive(false)
        }
        petFaceTracker.release()
        moreSheetDialog?.dismiss()
        moreSheetDialog = null
        endSummaryDialog?.dismiss()
        endSummaryDialog = null
        releaseProximity()
        super.onDestroy()
    }

    private data class CallUiSnap(
        val isOn: Boolean,
        val status: String,
        val state: ConversationState,
        val muted: Boolean,
        val level: Float
    )

    companion object {
        fun launch(context: Context) {
            val intent = Intent(context, LiveVoiceCallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            context.startActivity(intent)
        }
    }
}
