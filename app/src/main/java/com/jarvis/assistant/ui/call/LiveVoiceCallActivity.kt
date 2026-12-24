package com.jarvis.assistant.ui.call

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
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
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.ThemeManager
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Full-screen Muse-style in-app Live Voice Call screen, accessible ONLY from Chatbox.
 *
 * Upgraded with the complete Jarvis Live Call Muse Pack:
 * - All 21 theme-tinted `ic_call_*.xml` vector drawables actively wired
 * - 8-state [CallState] machine + single-layer blended [PetGesture] transforms (never double-overlaid)
 * - 60fps [LipSyncEngine] + [MouthOverlayView] (Hindi digraph + Devanagari visemes, 55ms ease-out morph,
 *   14Hz rate cap, amplitude-scaled open, 80ms barge-in close)
 * - 60fps [CallWaveformView] (44dp height, 4dp bars/gaps, 3-dot thinking pulse)
 * - Swipe-down dismiss with spring-back, tap squash-stretch, long-press heart pop reaction
 * - Preserves 100% of existing features (448x768 portrait pet card, MediaProjection Android 14+ screen share,
 *   persistent transcript, audio route picker, proximity wake lock, grief guard, persona & pet colour).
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
    private var proximityLock: PowerManager.WakeLock? = null
    private var callStartLocalMs = 0L
    private var lastHeroW = 0
    private var lastHeroH = 0
    private var currentCardCornerDp = 28f
    private var dragStartY = 0f
    private var lastGestureAtMs = 0L

    private val petFaceTracker = PetFaceTracker()
    private val lipSyncEngine = LipSyncEngine { open, width, round, teeth, tongue ->
        if (::binding.isInitialized) {
            binding.callMouthOverlay.setMouth(open, width, round, teeth, tongue)
        }
    }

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
            val acousticFrame = if (speaking) JarvisConversationService.currentPlaybackFrame() else null

            // Track real pet eyes, smile, head tilt, and exact cream skin tone (~10Hz throttled, zero alloc).
            if (speaking || mouthOverlayAlpha > 0.05f) {
                val anchor = petFaceTracker.track(
                    frameGrabber = { bmp -> binding.callPetView.grabCurrentFrameInto(bmp) },
                    nowMs = now,
                    force = mouthOverlayAlpha < 0.05f && speaking
                )
                binding.callMouthOverlay.setFaceAnchor(anchor)
            }

            lipSyncEngine.tick(now, speaking, acousticFrame)

            // Fade smoothly to 1.0 when speaking so the feathered skin mask cleanly replaces the static smile.
            val targetAlpha = if (speaking) 1f else 0f
            mouthOverlayAlpha += (targetAlpha - mouthOverlayAlpha) * if (speaking) 0.42f else 0.28f
            if (mouthOverlayAlpha < 0.02f && !speaking) mouthOverlayAlpha = 0f
            binding.callMouthOverlay.setActiveAlpha(mouthOverlayAlpha)

            // Gentle amplitude-driven head bob on the pet + mouth pair (never fights frameCallPetContainer gestures).
            if (speaking && GlassMotion.animationsOn(binding.callPetView)) {
                val rawAmp = acousticFrame?.amplitude ?: JarvisConversationService.audioLevel.value
                val amp = LiveCallController.ringAmplitude(rawAmp)
                val bob = -amp * 4.5f * resources.displayMetrics.density *
                    (0.5f + 0.5f * sin((now / 120.0)).toFloat())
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
        val error = ChatThemeColors.error(this)
        val cardBorder = ChatThemeColors.cardBorder(this)
        val surfaceFill = ChatThemeColors.sheetSubtleFillColor(this)
        val d = resources.displayMetrics.density

        binding.tvCallStatus.setTextColor(accent)
        binding.layoutCallErrorBanner.background = GradientDrawable().apply {
            cornerRadius = 14f * d
            setColor(ColorUtils.setAlphaComponent(error, 34))
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(error, 130))
        }
        binding.btnCallEnd.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(error)
        }
        binding.btnCallEnd.imageTintList = ColorStateList.valueOf(ChatThemeColors.onColor(error))

        listOf(
            binding.btnCallMute,
            binding.btnCallSpeaker,
            binding.btnCallScreenShare,
            binding.btnCallHeart
        ).forEach { btn ->
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(surfaceFill)
                setStroke((1f * d).toInt().coerceAtLeast(1), cardBorder)
            }
        }
        binding.tvCallPetName.background = GradientDrawable().apply {
            cornerRadius = 20f * d
            setColor(surfaceFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), cardBorder)
        }
        binding.ivCallPetBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(surfaceFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(error, 140))
        }
        applyPetCardBorder(currentCardCornerDp)
        binding.callVoiceRing.refreshTheme()
        binding.callWaveformView.refreshTheme()
        binding.callMouthOverlay.refreshTheme()
        binding.callPetView.onThemeChanged()
    }

    private fun applyPetCardBorder(cornerDp: Float) {
        val d = resources.displayMetrics.density
        val cardBorder = ChatThemeColors.cardBorder(this)
        binding.callPetView.foreground = GradientDrawable().apply {
            cornerRadius = cornerDp * d
            setColor(Color.TRANSPARENT)
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(cardBorder, 150))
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
                binding.layoutCallHero.post { updateHeroPetGeometry(w, h) }
            }
        }
        binding.layoutCallHero.post {
            updateHeroPetGeometry(binding.layoutCallHero.width, binding.layoutCallHero.height)
        }
    }

    private fun updateHeroPetGeometry(availW: Int, availH: Int) {
        if (availW <= 0 || availH <= 0) return
        if (availW == lastHeroW && availH == lastHeroH) return
        lastHeroW = availW
        lastHeroH = availH

        val d = resources.displayMetrics.density
        val ringPadPx = ((if (availH < 260f * d) 12f else 18f) * d).toInt()
        val nameBlockPx = binding.btnCallPetNameWrap.measuredHeight.takeIf { it > 0 } ?: (52f * d).toInt()
        val safetyPx = (10f * d).toInt()
        val maxPetWPx = (224f * d).toInt()

        val size = LiveCallController.computePortraitPetSize(
            availWidthPx = availW,
            availHeightPx = availH,
            ringPadPx = ringPadPx,
            nameBlockPx = nameBlockPx,
            maxPetWidthPx = maxPetWPx,
            safetyMarginPx = safetyPx
        )
        val petLp = binding.callPetView.layoutParams
        if (petLp.width != size.widthPx || petLp.height != size.heightPx) {
            petLp.width = size.widthPx
            petLp.height = size.heightPx
            binding.callPetView.layoutParams = petLp
        }
        // Match callMouthOverlay 1:1 with callPetView so normalized (0..1) face coordinates never drift.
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

        val cornerDp = (size.widthPx / d * 0.14f).coerceIn(14f, 28f)
        currentCardCornerDp = cornerDp
        binding.callPetView.cardCornerRadiusDp = cornerDp
        applyPetCardBorder(cornerDp)
        binding.callVoiceRing.setCardGeometry(size.widthPx, size.heightPx, cornerDp * d)
    }

    /** Swipe-down to minimize call cleanly with spring-back if incomplete (`SWIPE_DISMISS` spec: 350ms). */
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
            showMoreMenu()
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

        // Tap pet: barge-in interrupt if speaking (80ms mouth close), else tap squash-stretch + flip (unless grief active!)
        binding.callPetView.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (JarvisConversationService.conversationState.value == ConversationState.SPEAKING) {
                triggerBargeInInterrupt()
            } else if (!transcript.hasGriefContent()) {
                playPetGesture(PetGesture.TAP_REACTION)
                binding.callPetView.setState(JollyPetView.State.FLIP, immediate = true)
            }
        }

        // Long-press pet: Muse heart pop reaction (guarded during grief)
        binding.callPetView.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            triggerHeartReaction()
            true
        }

        binding.layoutCallCaptions.setOnClickListener { showFullTranscriptDialog() }

        // Primary 5-button Muse dock
        binding.btnCallMute.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            ViewSprings.pop(it, 0.90f, 1f)
            val nextMuted = !JarvisConversationService.isMicMuted.value
            JarvisConversationService.setMicMuted(nextMuted)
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
                val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenShareLauncher.launch(mpm.createScreenCaptureIntent())
            }
        }

        binding.btnCallHeart.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            ViewSprings.pop(it, 0.88f, 1f)
            triggerHeartReaction()
        }

        binding.btnCallEnd.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            endedByUser = true
            connectingRequested = false
            lipSyncEngine.interrupt(SystemClock.uptimeMillis())
            playPetGesture(PetGesture.WAVE_HI)
            val durationMs = System.currentTimeMillis() - (JarvisConversationService.callStartedAtMs.value ?: callStartLocalMs)
            JarvisConversationService.stopScreenCapture()
            JarvisConversationService.endLiveCall(this)
            releaseProximity()
            showCallEndSummary(durationMs)
        }

        // Secondary Muse actions strip (all 21 icons actively used!)
        binding.btnCallKeyboard.setOnClickListener {
            ViewSprings.pop(it, 0.90f, 1f)
            // Switch smoothly back to Chatbox composer while keeping live session warm
            finish()
        }

        binding.btnCallChat.setOnClickListener {
            ViewSprings.pop(it, 0.90f, 1f)
            showFullTranscriptDialog()
        }

        binding.btnCallHand.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            ViewSprings.pop(it, 0.90f, 1f)
            triggerBargeInInterrupt()
        }

        binding.btnCallPausePlay.setOnClickListener {
            ViewSprings.pop(it, 0.90f, 1f)
            when {
                JarvisConversationService.conversationState.value == ConversationState.SPEAKING -> triggerBargeInInterrupt()
                !JarvisConversationService.isSessionOn.value -> ensureMicAndStart()
                JarvisConversationService.isMicMuted.value -> JarvisConversationService.setMicMuted(false)
                else -> JarvisConversationService.setMicMuted(true)
            }
        }

        binding.btnCallShare.setOnClickListener {
            ViewSprings.pop(it, 0.90f, 1f)
            shareTranscript()
        }

        binding.btnCallPlus.setOnClickListener {
            ViewSprings.pop(it, 0.90f, 1f)
            showMoreMenu()
        }

        binding.btnCallCameraFlip.setOnClickListener {
            ViewSprings.pop(it, 0.90f, 1f)
            if (JarvisConversationService.isScreenSharing.value) {
                JarvisConversationService.stopScreenCapture()
                JarvisConversationService.demoteFromMediaProjection()
                Toast.makeText(this, "Screen share band kiya gaya.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Exact barge-in rule: mouth closes in 80ms, state flashes INTERRUPTED then returns to LISTENING. */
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

    /**
     * Single-layer blended gesture driver implementing all 11 gestures from `animation-spec.json`.
     * Cancels prior animation cleanly before starting a new one so two gestures NEVER overlay.
     */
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
                    .withEndAction {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(260L).start()
                    }.start()
            }
            PetGesture.HAPPY_BOUNCE, PetGesture.LONG_PRESS_HEART -> {
                v.animate().translationY(-CallAnimationSpec.HAPPY_BOUNCE_DP * d)
                    .scaleX(1.03f).scaleY(1.03f).setDuration(240L)
                    .setInterpolator(OvershootInterpolator(1.4f))
                    .withEndAction {
                        v.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(300L).start()
                    }.start()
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
                        val tag = when {
                            on && status.equals("LIVE", ignoreCase = true) -> "● LIVE"
                            on -> "● CONNECTING"
                            connectingRequested -> "● CALLING"
                            else -> "● ENDED"
                        }
                        binding.tvCallStatus.text = "$tag · ${LiveCallController.formatDuration(System.currentTimeMillis() - started)}"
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

                        // Voice ring + waveform + lip-sync amplitude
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

                        if (stateChanged) {
                            playPetGesture(nextState.defaultGesture)
                        }

                        // Dynamic theme tints
                        val accent = ChatThemeColors.accent(this@LiveVoiceCallActivity)
                        val error = ChatThemeColors.error(this@LiveVoiceCallActivity)
                        val primary = ChatThemeColors.textPrimary(this@LiveVoiceCallActivity)
                        val secondary = ChatThemeColors.textSecondary(this@LiveVoiceCallActivity)

                        binding.btnCallMute.setImageResource(if (snap.muted) R.drawable.ic_call_mic_mute else R.drawable.ic_call_mic)
                        binding.btnCallMute.imageTintList = ColorStateList.valueOf(if (snap.muted) error else primary)
                        binding.tvCallMuteLabel.text = if (snap.muted) "Unmute" else "Mic"
                        binding.btnCallMute.contentDescription = if (snap.muted) "Unmute microphone" else "Mute microphone"

                        binding.btnCallPausePlay.setImageResource(
                            if (nextState == CallState.SPEAKING) R.drawable.ic_call_pause else R.drawable.ic_call_play
                        )
                        binding.ivCallWaveformIcon.imageTintList = ColorStateList.valueOf(
                            when (nextState) {
                                CallState.SPEAKING, CallState.LISTENING -> accent
                                CallState.ERROR, CallState.MUTED -> error
                                else -> secondary
                            }
                        )

                        // Corner badge on pet card (muted / interrupted / connecting)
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

                        // Pet video state (CALL_IDLE hero loop; WORKING/MAKING only during active tools/thinking)
                        val workRunning = ProviderRuntime.chatEngine(this@LiveVoiceCallActivity).workProgress.value.isWorking
                        val petTarget = when {
                            workRunning -> JollyPetView.State.MAKING
                            snap.state == ConversationState.THINKING -> JollyPetView.State.WORKING
                            else -> JollyPetView.State.CALL_IDLE
                        }
                        if (binding.callPetView.state != petTarget && !binding.callPetView.state.oneShot) {
                            binding.callPetView.setState(petTarget, immediate = false)
                        }
                        binding.tvCallStatus.setTextColor(if (snap.muted) error else accent)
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

                // Live assistant captions -> ALSO feeds real streaming word deltas into LipSyncEngine!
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

                // Screen sharing visual state + Camera/Stop flip button
                launch {
                    JarvisConversationService.isScreenSharing.collect { sharing ->
                        val accent = ChatThemeColors.accent(this@LiveVoiceCallActivity)
                        val primary = ChatThemeColors.textPrimary(this@LiveVoiceCallActivity)
                        binding.btnCallScreenShare.setImageResource(if (sharing) R.drawable.ic_call_video else R.drawable.ic_call_video_off)
                        binding.btnCallScreenShare.imageTintList = ColorStateList.valueOf(if (sharing) accent else primary)
                        binding.tvCallShareLabel.text = if (sharing) "Sharing" else "Share"
                        binding.btnCallCameraFlip.visibility = if (sharing) View.VISIBLE else View.GONE
                    }
                }

                // Live Chatbox work chip
                launch {
                    ProviderRuntime.chatEngine(this@LiveVoiceCallActivity).workProgress.collect { prog ->
                        if (prog.isWorking) {
                            binding.tvCallWorkChip.visibility = View.VISIBLE
                            binding.tvCallWorkChip.text = "⚙ ${prog.actionText.ifBlank { "Working…" }.take(38)}"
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

    private fun showMoreMenu() {
        val curPersona = PersonaMode.current(this)
        val nextPersona = if (curPersona == PersonaMode.Persona.JARVIS) PersonaMode.Persona.KYRAA else PersonaMode.Persona.JARVIS
        val curColour = PetAnimationManager.current(this).displayName
        val captionAction = if (captionsEnabled) "Captions band karo" else "Captions chalu karo"
        val items = arrayOf(
            captionAction,
            "Audio output (${binding.btnAudioRoute.text.toString().removeSuffix(" ▾")})",
            "Pet Colour ($curColour)",
            "Switch persona to ${nextPersona.display}",
            "Full transcript dekho",
            "ChatBox me transcript save karo"
        )
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Call Settings")
            .setItems(items) { _, idx ->
                when (idx) {
                    0 -> {
                        captionsEnabled = !captionsEnabled
                        refreshCaptionVisibility()
                    }
                    1 -> showAudioRouteDialog()
                    2 -> PetAnimationManager.showColourPickerDialog(this) { binding.callPetView.onThemeChanged() }
                    3 -> {
                        JarvisConversationService.requestPersonaSwitch(this, nextPersona)
                        updatePetNameDisplay(PetNamePrefs.displayName(this))
                        Toast.makeText(this, "Switched to ${nextPersona.display}", Toast.LENGTH_SHORT).show()
                    }
                    4 -> showFullTranscriptDialog()
                    5 -> saveTranscriptToChatbox()
                }
            }
            .setNegativeButton("Band karo", null)
            .show()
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
            .setNeutralButton("Save to ChatBox") { _, _ -> saveTranscriptToChatbox() }
            .setNegativeButton("Close", null)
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
        lipSyncRunning = false
        if (::binding.isInitialized) {
            binding.callMouthOverlay.removeCallbacks(lipSyncTicker)
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        updatePetNameDisplay(PetNamePrefs.displayName(this))
        binding.callPetView.onThemeChanged()
        applyPetCardBorder(currentCardCornerDp)
        binding.callVoiceRing.refreshTheme()
        binding.callWaveformView.refreshTheme()
        binding.callMouthOverlay.refreshTheme()
        if (currentCallState == CallState.SPEAKING) startLipSyncLoop()
    }

    override fun onDestroy() {
        lipSyncRunning = false
        if (::binding.isInitialized) {
            binding.callMouthOverlay.removeCallbacks(lipSyncTicker)
        }
        petFaceTracker.release()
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
