package com.jarvis.assistant.ui.call

import android.Manifest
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
import android.util.DisplayMetrics
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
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
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.JollyPetView
import com.jarvis.assistant.ui.chat.PetAnimationManager
import com.jarvis.assistant.ui.chat.PetNamePrefs
import com.jarvis.assistant.ui.chat.PetNameSheet
import com.jarvis.assistant.ui.settings.ApiConnectionActivity
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Full-screen in-app Live Voice Call screen, accessible ONLY from Chatbox.
 *
 * Reuses [JarvisConversationService] for audio, wake/standby, Gemini Live / Groq Live,
 * screen sharing, and persona switching — this Activity only observes state & sends controls.
 * Back minimizes back to Chatbox while the foreground call keeps running.
 */
class LiveVoiceCallActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLiveVoiceCallBinding
    private val transcript: CallTranscriptStore get() = LiveCallController.activeTranscript
    private var captionsEnabled = true
    private var connectingRequested = false
    private var endedByUser = false
    private var sawSessionActive = false
    private var summaryShown = false
    private var lastUserCaption = ""
    private var lastAssistantCaption = ""
    private var endSummaryDialog: androidx.appcompat.app.AlertDialog? = null
    private var proximityLock: PowerManager.WakeLock? = null
    private var callStartLocalMs = 0L
    private var lastHeroW = 0
    private var lastHeroH = 0
    private var currentCardCornerDp = 28f

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            ensureMicAndStart()
        } else {
            Toast.makeText(this, "Live call ke liye Mic permission zaroori hai.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        // Proceed to battery check / call start after user responds to notification prompt.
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
            // Android 14+ strictly requires calling startForeground(MEDIA_PROJECTION) AFTER consent result.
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
        binding.callPetView.enable(JollyPetView.State.CALL_IDLE)

        // Back minimizes to Chatbox without hanging up.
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

        binding.tvCallStatus.setTextColor(accent)
        binding.tvCallError.background = GradientDrawable().apply {
            cornerRadius = 14f * resources.displayMetrics.density
            setColor(ColorUtils.setAlphaComponent(error, 34))
            setStroke((1f * resources.displayMetrics.density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(error, 130))
        }
        binding.btnCallEnd.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(error)
        }
        binding.btnCallEnd.imageTintList = ColorStateList.valueOf(Color.WHITE)

        listOf(binding.btnCallMute, binding.btnCallScreenShare, binding.btnCallCaptions).forEach { btn ->
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(surfaceFill)
                setStroke((1f * resources.displayMetrics.density).toInt().coerceAtLeast(1), cardBorder)
            }
        }
        val d = resources.displayMetrics.density
        binding.tvCallPetName.background = GradientDrawable().apply {
            cornerRadius = 20f * d
            setColor(surfaceFill)
            setStroke((1f * d).toInt().coerceAtLeast(1), cardBorder)
        }
        applyPetCardBorder(currentCardCornerDp)
        binding.callVoiceRing.refreshTheme()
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
        val ringPadPx = ((if (availH < 280f * d) 12f else 20f) * d).toInt()
        val nameBlockPx = binding.btnCallPetNameWrap.measuredHeight.takeIf { it > 0 } ?: (52f * d).toInt()
        val safetyPx = (12f * d).toInt()
        val maxPetWPx = (212f * d).toInt()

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

    private fun setupButtons() {
        binding.btnCallMinimize.setOnClickListener { finish() }

        binding.btnAudioRoute.setOnClickListener { showAudioRouteDialog() }

        binding.btnCallMore.setOnClickListener { showMoreMenu() }

        binding.btnCallPetNameWrap.setOnClickListener {
            PetNameSheet.show(this, firstTime = false) { name ->
                updatePetNameDisplay(name)
            }
        }

        // Tap pet = gentle interrupt if speaking, else playful wave/flip (unless grief active!).
        binding.callPetView.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (JarvisConversationService.conversationState.value == ConversationState.SPEAKING) {
                JarvisConversationService.interruptPlayback()
            } else if (!transcript.hasGriefContent()) {
                binding.callPetView.setState(JollyPetView.State.FLIP, immediate = true)
            }
        }

        binding.layoutCallCaptions.setOnClickListener { showFullTranscriptDialog() }

        binding.btnCallMute.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val nextMuted = !JarvisConversationService.isMicMuted.value
            JarvisConversationService.setMicMuted(nextMuted)
        }

        binding.btnCallScreenShare.setOnClickListener {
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
                // Launch consent FIRST; elevateToMediaProjection() runs in screenShareLauncher after RESULT_OK (Android 14+).
                val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenShareLauncher.launch(mpm.createScreenCaptureIntent())
            }
        }

        binding.btnCallCaptions.setOnClickListener {
            captionsEnabled = !captionsEnabled
            refreshCaptionVisibility()
            binding.tvCallCaptionsLabel.text = if (captionsEnabled) "Captions" else "CC Off"
            binding.btnCallCaptions.alpha = if (captionsEnabled) 1f else 0.55f
        }

        binding.btnCallEnd.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            endedByUser = true
            connectingRequested = false
            val durationMs = System.currentTimeMillis() - (JarvisConversationService.callStartedAtMs.value ?: callStartLocalMs)
            JarvisConversationService.stopScreenCapture()
            JarvisConversationService.endLiveCall(this)
            releaseProximity()
            showCallEndSummary(durationMs)
        }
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
            // JarvisConversationService.beginActiveConversation checks hasAllRequiredPermissions (incl. battery opt).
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
            // Fresh call: clear stale transcript from a previous call.
            transcript.clear()
            lastUserCaption = ""
            lastAssistantCaption = ""
            summaryShown = false
            sawSessionActive = false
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
                // Live duration ticker (1 Hz — lightweight, pauses in background).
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

                // Voice-reactive ring + pet state transitions.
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
                            // Service stopped externally (notification Stop, incoming call, or error).
                            sawSessionActive = false
                            val durMs = System.currentTimeMillis() - callStartLocalMs
                            releaseProximity()
                            showCallEndSummary(durMs)
                        }
                        binding.tvCallPhase.text = LiveCallController.phaseLabel(
                            snap.isOn, snap.status, snap.state, snap.muted, connectingRequested
                        )
                        binding.callVoiceRing.setVoiceState(
                            level = snap.level,
                            speaking = snap.state == ConversationState.SPEAKING,
                            isMuted = snap.muted
                        )
                        // Mute button state
                        val accent = ChatThemeColors.accent(this@LiveVoiceCallActivity)
                        val error = ChatThemeColors.error(this@LiveVoiceCallActivity)
                        val primary = ChatThemeColors.textPrimary(this@LiveVoiceCallActivity)
                        binding.btnCallMute.setImageResource(if (snap.muted) R.drawable.ic_mic_mute_jarvis else R.drawable.ic_dyn_mic)
                        binding.btnCallMute.imageTintList = ColorStateList.valueOf(if (snap.muted) error else primary)
                        binding.tvCallMuteLabel.text = if (snap.muted) "Unmute" else "Mute"
                        binding.btnCallMute.contentDescription = if (snap.muted) "Unmute microphone" else "Mute microphone"

                        // Pet clip selection: CALL_IDLE is priority 8 (hero loop during call);
                        // switch gently only when thinking/working or building!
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

                // Live transcripts (sticky: keep last sentence softly visible until the next utterance starts).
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
                launch {
                    JarvisConversationService.liveAssistantResponse.collect { text ->
                        if (text.isNotBlank()) {
                            transcript.record(CallTranscriptStore.Speaker.ASSISTANT, text)
                            lastAssistantCaption = SecretRedactor().redact(text)
                            val name = PetNamePrefs.displayName(this@LiveVoiceCallActivity)
                            binding.tvCallAssistantCaption.text = "$name: $lastAssistantCaption"
                            binding.tvCallAssistantCaption.alpha = 1f
                        } else if (lastAssistantCaption.isNotBlank()) {
                            binding.tvCallAssistantCaption.alpha = 0.72f
                        }
                        refreshCaptionVisibility()
                    }
                }

                // Audio route chip + proximity wake lock (EARPIECE only!).
                launch {
                    JarvisConversationService.audioRoute.collect { route ->
                        val label = LiveCallController.routeLabel(route, JarvisConversationService.isHeadsetConnected())
                        binding.btnAudioRoute.text = "$label ▾"
                        if (route == HeadsetAudioRouter.AudioRoute.EARPIECE) acquireProximity() else releaseProximity()
                    }
                }

                // Screen sharing visual state.
                launch {
                    JarvisConversationService.isScreenSharing.collect { sharing ->
                        val tint = if (sharing) ChatThemeColors.accent(this@LiveVoiceCallActivity) else ChatThemeColors.textPrimary(this@LiveVoiceCallActivity)
                        binding.btnCallScreenShare.imageTintList = ColorStateList.valueOf(tint)
                        binding.tvCallShareLabel.text = if (sharing) "Sharing" else "Share"
                    }
                }

                // Live Chatbox work chip (handoff while on call — honest step/elapsed, zero fake %).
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

                // Honest error banner.
                launch {
                    JarvisConversationService.liveError.collect { err ->
                        if (err == null) {
                            binding.tvCallError.visibility = View.GONE
                        } else {
                            binding.tvCallError.visibility = View.VISIBLE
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
        val items = arrayOf(
            "Audio output (${binding.btnAudioRoute.text.toString().removeSuffix(" ▾")})",
            "Pet Colour ($curColour)",
            "Switch persona to ${nextPersona.display}",
            "Full transcript dekho",
            "ChatBox me transcript save karo"
        )
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Call Options")
            .setItems(items) { _, idx ->
                when (idx) {
                    0 -> showAudioRouteDialog()
                    1 -> PetAnimationManager.showColourPickerDialog(this) { binding.callPetView.onThemeChanged() }
                    2 -> {
                        JarvisConversationService.requestPersonaSwitch(this, nextPersona)
                        updatePetNameDisplay(PetNamePrefs.displayName(this))
                        Toast.makeText(this, "Switched to ${nextPersona.display}", Toast.LENGTH_SHORT).show()
                    }
                    3 -> showFullTranscriptDialog()
                    4 -> saveTranscriptToChatbox()
                }
            }
            .setNegativeButton("Band karo", null)
            .show()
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
            userText = "📞 Live Call ($dur)",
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

    override fun onResume() {
        super.onResume()
        updatePetNameDisplay(PetNamePrefs.displayName(this))
        binding.callPetView.onThemeChanged()
        applyPetCardBorder(currentCardCornerDp)
        binding.callVoiceRing.refreshTheme()
    }

    override fun onDestroy() {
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
