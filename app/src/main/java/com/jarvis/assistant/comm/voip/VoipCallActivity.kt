package com.jarvis.assistant.comm.voip

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.comm.voice.GeminiLiveSessionController
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.glass.LiquidGlass
import com.jarvis.assistant.ui.settings.ApiConnectionActivity
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

/**
 * Clean, responsive, theme-synchronized JARVIS VoIP calling screen powered by real WebRTC
 * (`io.getstream:stream-webrtc-android:1.3.10`), built-in Google/Cloudflare STUN, optional
 * encrypted TURN relay, and built-in Supabase Realtime signaling (or custom `wss://`).
 */
class VoipCallActivity : AppCompatActivity() {
    private val prefs by lazy { JarvisApp.instance.preferences }
    private lateinit var transport: WebRtcVoipTransport
    private lateinit var callManager: CallSessionManager

    private lateinit var etRoomCode: EditText
    private lateinit var cbConsent: CheckBox
    private lateinit var tvStatus: TextView
    private lateinit var tvIceInfo: TextView
    private lateinit var tvKeyInfo: TextView
    private lateinit var btnStartCall: MaterialButton
    private lateinit var btnJoinCall: MaterialButton
    private lateinit var btnMute: MaterialButton
    private lateinit var btnSpeaker: MaterialButton
    private lateinit var btnTakeover: MaterialButton
    private lateinit var btnEndCall: MaterialButton

    private var muted = false
    private var speakerOn = true
    private var pendingAction: (() -> Unit)? = null

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            pendingAction?.invoke()
        } else {
            Toast.makeText(this, "Microphone permission is required for VoIP calls.", Toast.LENGTH_LONG).show()
        }
        pendingAction = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        transport = WebRtcVoipTransport(applicationContext) { prefs }
        callManager = CallSessionManager(
            context = applicationContext,
            transport = transport,
            liveController = GeminiLiveSessionController(),
            voipKeyProvider = { prefs.effectiveVoipGeminiApiKey() }
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ChatThemeColors.attr(this@VoipCallActivity, R.attr.themeBg, ThemeManager.getThemeAccentColor()))
        }
        LiquidGlass.installBackdrop(root, withBase = true)
        LiquidGlass.glassify(root)

        val primary = ChatThemeColors.textPrimary(this)
        val mutedInk = ChatThemeColors.textSecondary(this)
        val accent = ThemeManager.getThemeAccentColor()
        val cardBg = ChatThemeColors.attr(this, R.attr.themeCardBg, ColorUtils.setAlphaComponent(primary, 16))
        val border = ChatThemeColors.attr(this, R.attr.themeCardBorder, ColorUtils.setAlphaComponent(accent, 90))

        // Header bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(16), dp(16), dp(12))
        }
        header.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "‹ Back"
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(primary)
            setOnClickListener { finish() }
        })
        header.addView(TextView(this).apply {
            text = "JARVIS VoIP (WebRTC)"
            textSize = 19f
            setTextColor(primary)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(12), 0, 0, 0)
        })
        root.addView(header)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(24))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(body)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        // Status & Network card
        val statusCard = makeCard(cardBg, border)
        tvStatus = TextView(this).apply {
            text = "Ready · Enter or generate a room code"
            textSize = 15f
            setTextColor(primary)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        tvIceInfo = TextView(this).apply {
            textSize = 12f
            setTextColor(mutedInk)
            setPadding(0, dp(6), 0, 0)
        }
        tvKeyInfo = TextView(this).apply {
            textSize = 12f
            setTextColor(mutedInk)
            setPadding(0, dp(4), 0, 0)
        }
        statusCard.addView(tvStatus)
        statusCard.addView(tvIceInfo)
        statusCard.addView(tvKeyInfo)
        statusCard.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "VoIP Key & TURN Settings"
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(accent)
            setOnClickListener { startActivity(Intent(this@VoipCallActivity, ApiConnectionActivity::class.java)) }
        }, topMarginLp(10))
        body.addView(statusCard)

        // Room setup card
        val roomCard = makeCard(cardBg, border)
        roomCard.addView(TextView(this).apply {
            text = "Call Room Code"
            textSize = 14f
            setTextColor(primary)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        roomCard.addView(TextView(this).apply {
            text = "Share the same code between two devices. Caller taps Start Call, receiver taps Join Call."
            textSize = 12f
            setTextColor(mutedInk)
            setPadding(0, dp(2), 0, dp(8))
        })
        etRoomCode = EditText(this).apply {
            hint = "e.g. ABCD-2345"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setText(VoipIceConfig.generateRoomCode())
            setTextColor(primary)
            setHintTextColor(mutedInk)
            minimumHeight = dp(48)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = border,
                fillColor = ColorUtils.setAlphaComponent(accent, 14),
                cornerRadiusDp = 12f,
                strokeWidthDp = 1f,
                context = this@VoipCallActivity
            )
        }
        roomCard.addView(etRoomCode, LinearLayout.LayoutParams(-1, -2))

        val roomBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        roomBtnRow.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "New Code"
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(accent)
            setOnClickListener { etRoomCode.setText(VoipIceConfig.generateRoomCode()) }
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        roomBtnRow.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Copy Code"
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(accent)
            setOnClickListener {
                val code = etRoomCode.text?.toString().orEmpty().trim()
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("JARVIS VoIP Room", code))
                Toast.makeText(this@VoipCallActivity, "Room code copied", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        roomCard.addView(roomBtnRow, topMarginLp(8))

        cbConsent = CheckBox(this).apply {
            text = "I confirm caller AI/call disclosure consent for this session."
            textSize = 12f
            setTextColor(primary)
            minimumHeight = dp(48)
            isChecked = false
        }
        roomCard.addView(cbConsent, topMarginLp(6))

        val callBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnStartCall = MaterialButton(this).apply {
            text = "Start Call"
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(ChatThemeColors.onColor(accent))
            setOnClickListener { withMicPermission { beginCall(outgoing = true) } }
        }
        btnJoinCall = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Join Call"
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(accent)
            setOnClickListener { withMicPermission { beginCall(outgoing = false) } }
        }
        callBtns.addView(btnStartCall, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        callBtns.addView(btnJoinCall, LinearLayout.LayoutParams(0, dp(48), 1f))
        roomCard.addView(callBtns, topMarginLp(8))
        body.addView(roomCard)

        // Active call controls card
        val ctrlCard = makeCard(cardBg, border)
        ctrlCard.addView(TextView(this).apply {
            text = "Call Controls"
            textSize = 14f
            setTextColor(primary)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        })
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnMute = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Mute"
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(primary)
            setOnClickListener {
                muted = !muted
                transport.setLocalMicEnabled(!muted)
                text = if (muted) "Unmute" else "Mute"
            }
        }
        btnSpeaker = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Speaker: ON"
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(primary)
            setOnClickListener {
                speakerOn = !speakerOn
                callManager.setSpeaker(speakerOn)
                text = if (speakerOn) "Speaker: ON" else "Speaker: OFF"
            }
        }
        row1.addView(btnMute, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        row1.addView(btnSpeaker, LinearLayout.LayoutParams(0, dp(48), 1f))
        ctrlCard.addView(row1)

        btnTakeover = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Switch to Human Takeover"
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(accent)
            setOnClickListener {
                lifecycleScope.launch { callManager.switchToHumanTakeover() }
            }
        }
        ctrlCard.addView(btnTakeover, topMarginLp(8))

        btnEndCall = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "End Call"
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(ChatThemeColors.error(this@VoipCallActivity))
            setOnClickListener {
                lifecycleScope.launch {
                    callManager.endCall("user_hangup")
                    tvStatus.text = "Call ended"
                }
            }
        }
        ctrlCard.addView(btnEndCall, topMarginLp(8))
        body.addView(ctrlCard)

        observeState()
        refreshConfigSummary()
    }

    override fun onResume() {
        super.onResume()
        refreshConfigSummary()
    }

    private fun refreshConfigSummary() {
        val sigLabel = if (prefs.voipSignalingUrl.startsWith("wss://")) "Custom WSS" else "Supabase Realtime (built-in)"
        val turnLabel = if (prefs.voipTurnUrl.isNotBlank()) "STUN + Custom TURN" else "Public STUN only (add TURN if blocked on mobile NAT)"
        tvIceInfo.text = "Signaling: $sigLabel · ICE: $turnLabel"
        val keyLabel = when (prefs.voipGeminiKeySource()) {
            "dedicated" -> "Dedicated VoIP BYOK key (encrypted on-device)"
            "voice_fallback" -> "Sharing App Voice BYOK key (no server fallback)"
            else -> "Not set — add your own Gemini key in API Key & Model"
        }
        tvKeyInfo.text = "Gemini Key: $keyLabel"
    }

    private fun observeState() {
        lifecycleScope.launch {
            transport.status.collect { st ->
                tvStatus.text = st
            }
        }
        lifecycleScope.launch {
            transport.remoteEnded.collect { reason ->
                if (!reason.isNullOrBlank()) {
                    callManager.endCall(reason)
                }
            }
        }
    }

    private fun withMicPermission(block: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            block()
        } else {
            pendingAction = block
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun beginCall(outgoing: Boolean) {
        val code = VoipIceConfig.normalizeRoomCode(etRoomCode.text?.toString().orEmpty())
        if (!VoipIceConfig.isValidRoomCode(code)) {
            Toast.makeText(this, "Enter a valid room code (at least 6 letters/numbers).", Toast.LENGTH_SHORT).show()
            return
        }
        if (!cbConsent.isChecked) {
            Toast.makeText(this, "Confirm the caller disclosure checkbox first.", Toast.LENGTH_SHORT).show()
            return
        }
        muted = false
        btnMute.text = "Mute"
        lifecycleScope.launch {
            val res = callManager.startVoipCall(
                direction = if (outgoing) CallSessionManager.Direction.OUTGOING else CallSessionManager.Direction.INCOMING,
                remotePartyLabel = code,
                consentConfirmed = true,
                speakerOn = speakerOn
            )
            res.onFailure { err ->
                tvStatus.text = err.message ?: "Call could not start."
                Toast.makeText(this@VoipCallActivity, err.message ?: "Call could not start.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Always release audio/WebRTC safely on a detached scope so tracks don't leak after finish().
        if (isFinishing) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                runCatching { transport.end("", "activity_destroyed") }
            }
        }
    }

    private fun makeCard(bg: Int, border: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = ThemeManager.createDynamicCardDrawable(
            strokeColor = border,
            fillColor = bg,
            cornerRadiusDp = 16f,
            strokeWidthDp = 1f,
            context = this@VoipCallActivity
        )
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
    }

    private fun topMarginLp(topDp: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(topDp) }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
