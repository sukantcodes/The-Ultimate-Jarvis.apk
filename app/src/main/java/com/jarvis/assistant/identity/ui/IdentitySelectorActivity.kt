package com.jarvis.assistant.identity.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityProfile
import com.jarvis.assistant.identity.AIIdentityRegistry
import com.jarvis.assistant.identity.AIIdentityState
import com.jarvis.assistant.identity.AIVoiceManager
import com.jarvis.assistant.identity.AnimationIntensity
import com.jarvis.assistant.identity.HudQuality
import com.jarvis.assistant.identity.IdentityVoiceSettings
import com.jarvis.assistant.identity.hud.IdentityHudView
import com.jarvis.assistant.persona.PersonaMode
import com.jarvis.assistant.tts.model.VoiceEngineType
import com.jarvis.assistant.ui.ultron.PersonaSwitchAnimator
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Dedicated studio screen for all nine AI identities (JARVIS, ULTRON, KYRAA, VISION, EDITH, ARES,
 * FRIDAY, K2, HAL) with live individual HUD previews, isolated per-identity voice controls, real
 * voice preview playback, and adaptive HUD performance settings.
 *
 * Strictly zero static hex color literals: every color, surface, stroke, badge, and switch tint
 * resolves dynamically from [ThemeManager] and the selected identity's centralized palette.
 */
class IdentitySelectorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IDENTITY_ID = "extra_identity_id"

        fun open(context: android.content.Context, id: AIIdentityId) {
            val intent = android.content.Intent(context, IdentitySelectorActivity::class.java).apply {
                putExtra(EXTRA_IDENTITY_ID, id.key)
            }
            context.startActivity(intent)
        }
    }

    private lateinit var selectedId: AIIdentityId
    private val cardViews = LinkedHashMap<AIIdentityId, LinearLayout>()
    private val cardHudViews = LinkedHashMap<AIIdentityId, IdentityHudView>()
    private val cardStatusDots = LinkedHashMap<AIIdentityId, View>()
    private val statePreviewChips = LinkedHashMap<AIIdentityState, TextView>()
    private var previewState: AIIdentityState = AIIdentityState.IDLE

    private lateinit var heroCard: LinearLayout
    private lateinit var heroHud: IdentityHudView
    private lateinit var heroName: TextView
    private lateinit var heroRole: TextView
    private lateinit var heroSummary: TextView
    private lateinit var heroActiveBadge: TextView
    private lateinit var btnActivate: TextView
    private lateinit var btnSetDefault: TextView
    private lateinit var btnClassicMode: TextView

    private lateinit var voiceCard: LinearLayout
    private lateinit var availabilityBadge: TextView
    private lateinit var availabilityDetail: TextView
    private lateinit var switchVoiceEnabled: SwitchCompat
    private lateinit var rowVoicePicker: LinearLayout
    private lateinit var tvVoicePickerValue: TextView
    private lateinit var rowEnginePicker: LinearLayout
    private lateinit var tvEnginePickerValue: TextView
    private lateinit var rowLanguagePicker: LinearLayout
    private lateinit var tvLanguagePickerValue: TextView
    private lateinit var tvLanguageNote: TextView
    private lateinit var tvSpeedLabel: TextView
    private lateinit var seekSpeed: SeekBar
    private lateinit var tvVolumeLabel: TextView
    private lateinit var seekVolume: SeekBar
    private lateinit var btnPreviewVoice: TextView
    private lateinit var btnResetVoice: TextView
    private lateinit var tvVoiceError: TextView

    private lateinit var hudCard: LinearLayout
    private val qualityChips = LinkedHashMap<HudQuality, TextView>()
    private val intensityChips = LinkedHashMap<AnimationIntensity, TextView>()
    private lateinit var switchAudioReactive: SwitchCompat
    private lateinit var switchActivationFx: SwitchCompat
    private lateinit var switchDeactivationFx: SwitchCompat
    private lateinit var rootScroll: ScrollView

    private var previewPlaying = false
    private var suppressSeekCallbacks = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        AIIdentityManager.ensureLoaded(this)
        val extraKey = intent?.getStringExtra(EXTRA_IDENTITY_ID)
        selectedId = AIIdentityId.findExact(extraKey) ?: AIIdentityManager.currentId(this)

        setContentView(buildUi())
        ViewCompat.setOnApplyWindowInsetsListener(rootScroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        refreshAll()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AIIdentityManager.activeIdentity.collect { refreshCardsAndHero() }
                }
                launch {
                    AIIdentityManager.audioSignal.collect { frame ->
                        if (frame.identityId == selectedId || frame.source == com.jarvis.assistant.identity.AudioSignalFrame.Source.NONE) {
                            heroHud.submitAudioSignal(frame)
                        }
                    }
                }
                launch {
                    AIIdentityManager.hudSettings.collect {
                        refreshHudControls()
                    }
                }
                launch {
                    ThemeManager.themeChanges.collect {
                        refreshAll()
                    }
                }
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density
    private fun minTouch(): Int = dp(48)

    private fun selectedPalette(): AIIdentityPalette = ThemeManager.paletteForIdentity(selectedId)

    private fun makeCardBg(strokeColor: Int, fillColor: Int, radiusDp: Float = 20f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(radiusDp)
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }

    private fun addRipple(view: View, color: Int, radiusDp: Float) {
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dpf(radiusDp)
        }
        view.foreground = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(color, 64)), null, mask)
        view.isClickable = true
        view.isFocusable = true
    }

    private fun springPress(view: View) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(85).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(OvershootInterpolator(2.1f)).start()
            }
            false
        }
    }

    private fun label(text: String, sp: Float, color: Int, bold: Boolean = false, mono: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sp
            setTextColor(color)
            typeface = when {
                mono -> JarvisFonts.hudBold
                bold -> JarvisFonts.roundBold
                else -> JarvisFonts.roundMedium
            }
            includeFontPadding = false
        }

    private fun buildUi(): View {
        val pal = selectedPalette()
        rootScroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(pal.background)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(36))
            clipChildren = false
            clipToPadding = false
        }
        rootScroll.addView(col)

        // Header bar (48dp+ back button)
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = minTouch()
        }
        val back = ImageView(this).apply {
            setImageResource(R.drawable.ic_kyraa_back)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "Back"
            background = makeCardBg(pal.border, pal.cardBg, 24f)
            imageTintList = ColorStateList.valueOf(pal.primary)
            setOnClickListener { finish() }
        }
        addRipple(back, pal.primary, 24f)
        springPress(back)
        header.addView(back, LinearLayout.LayoutParams(minTouch(), minTouch()))

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        titleCol.addView(label("AI IDENTITIES", 18f, pal.textPrimary, mono = true).apply { letterSpacing = 0.14f })
        titleCol.addView(label("10 distinct intelligences · isolated cloud voices", 11.5f, pal.textSecondary).apply {
            setPadding(0, dp(3), 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        header.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(header, LinearLayout.LayoutParams(-1, -2))

        // Responsive live HUD preview carousel (all 9 identities)
        val carouselScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(0, dp(14), 0, dp(8))
        }
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        AIIdentityId.ALL.forEach { id ->
            val p = AIIdentityRegistry.get(id)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(8), dp(10), dp(8), dp(10))
                minimumWidth = dp(92)
                minimumHeight = dp(116)
                background = makeCardBg(p.palette.border, p.palette.cardBg, 18f)
                contentDescription = "${p.displayName} identity preview"
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    stopPreview()
                    selectedId = id
                    val cfg = AIIdentityManager.hudSettings(this@IdentitySelectorActivity)
                    previewState = if (cfg.activationEffectsEnabled) AIIdentityState.ACTIVATING else AIIdentityState.IDLE
                    refreshAll()
                }
            }
            val dot = View(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(p.palette.primary) }
            }
            card.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                gravity = Gravity.END
                bottomMargin = dp(2)
            })
            val miniHud = IdentityHudView(this).apply {
                val cfg = AIIdentityManager.hudSettings(this@IdentitySelectorActivity)
                configure(quality = HudQuality.PERFORMANCE, intensity = cfg.intensity, audioReactiveEnabled = false, preview = true)
                setIdentity(id, playActivation = false)
            }
            card.addView(miniHud, LinearLayout.LayoutParams(dp(64), dp(64)))
            card.addView(label(p.displayName, 11f, p.palette.textPrimary, mono = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(6), 0, 0)
            })
            addRipple(card, p.palette.primary, 18f)
            springPress(card)
            cardViews[id] = card
            cardHudViews[id] = miniHud
            cardStatusDots[id] = dot
            strip.addView(card, LinearLayout.LayoutParams(dp(96), -2).apply { marginEnd = dp(10) })
        }
        carouselScroll.addView(strip)
        col.addView(carouselScroll, LinearLayout.LayoutParams(-1, -2))

        // Hero live HUD stage card
        heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = makeCardBg(pal.border, pal.cardBg, 26f)
        }
        heroActiveBadge = label("", 10.5f, pal.background, mono = true).apply {
            setPadding(dp(12), dp(5), dp(12), dp(5))
            letterSpacing = 0.14f
        }
        heroCard.addView(heroActiveBadge, LinearLayout.LayoutParams(-2, -2))

        heroHud = IdentityHudView(this).apply {
            val cfg = AIIdentityManager.hudSettings(this@IdentitySelectorActivity)
            configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
            setIdentity(selectedId, playActivation = true)
        }
        heroCard.addView(heroHud, LinearLayout.LayoutParams(dp(248), dp(248)).apply { topMargin = dp(8) })

        // Compact state choreography preview chips (never fabricates audio signals; real voice preview feeds audio)
        val stateScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val stateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(6))
        }
        val previewStates = listOf(
            AIIdentityState.ACTIVATING to "BOOT",
            AIIdentityState.IDLE to "IDLE",
            AIIdentityState.LISTENING to "LISTEN",
            AIIdentityState.THINKING to "THINK",
            AIIdentityState.SPEAKING to "SPEAK",
            AIIdentityState.INTERRUPTED to "INTERRUPT",
            AIIdentityState.DEACTIVATING to "DISSOLVE",
            AIIdentityState.ERROR to "ERROR"
        )
        previewStates.forEach { (st, lbl) ->
            val chip = label(lbl, 10f, pal.textSecondary, mono = true).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(44)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    previewState = st
                    if (st == AIIdentityState.ACTIVATING) {
                        heroHud.replayActivation()
                    } else {
                        heroHud.setIdentityState(st)
                    }
                    refreshStateChips()
                }
            }
            springPress(chip)
            statePreviewChips[st] = chip
            stateRow.addView(chip, LinearLayout.LayoutParams(-2, dp(44)).apply { marginEnd = dp(6) })
        }
        stateScroll.addView(stateRow)
        heroCard.addView(stateScroll, LinearLayout.LayoutParams(-1, -2))

        heroName = label("", 26f, pal.textPrimary, mono = true).apply {
            letterSpacing = 0.16f
            gravity = Gravity.CENTER
        }
        heroRole = label("", 11.5f, pal.primary, mono = true).apply {
            letterSpacing = 0.18f
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
        heroSummary = label("", 13f, pal.textSecondary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(14))
        }
        heroCard.addView(heroName)
        heroCard.addView(heroRole)
        heroCard.addView(heroSummary)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        btnActivate = label("ACTIVATE", 13f, pal.background, mono = true).apply {
            gravity = Gravity.CENTER
            minimumHeight = minTouch()
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setOnClickListener { activateSelected(it) }
        }
        btnSetDefault = label("SET DEFAULT", 12f, pal.textPrimary, mono = true).apply {
            gravity = Gravity.CENTER
            minimumHeight = minTouch()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                AIIdentityManager.setDefaultIdentity(this@IdentitySelectorActivity, selectedId)
                Toast.makeText(this@IdentitySelectorActivity, "${selectedId.displayName} set as default identity", Toast.LENGTH_SHORT).show()
                refreshCardsAndHero()
            }
        }
        springPress(btnActivate)
        springPress(btnSetDefault)
        actionRow.addView(btnActivate, LinearLayout.LayoutParams(0, minTouch(), 1.35f).apply { marginEnd = dp(10) })
        actionRow.addView(btnSetDefault, LinearLayout.LayoutParams(0, minTouch(), 1f))
        heroCard.addView(actionRow, LinearLayout.LayoutParams(-1, -2))

        btnClassicMode = label("OPEN CLASSIC MODE SCREEN", 11.5f, pal.textPrimary, mono = true).apply {
            gravity = Gravity.CENTER
            minimumHeight = minTouch()
            visibility = View.GONE
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener {
                when (selectedId) {
                    AIIdentityId.KYRAA -> startActivity(android.content.Intent(this@IdentitySelectorActivity, com.jarvis.assistant.ui.kyraa.KyraaModeActivity::class.java))
                    AIIdentityId.ULTRON -> startActivity(android.content.Intent(this@IdentitySelectorActivity, com.jarvis.assistant.ui.ultron.UltronModeActivity::class.java))
                    else -> Unit
                }
            }
        }
        springPress(btnClassicMode)
        heroCard.addView(btnClassicMode, LinearLayout.LayoutParams(-1, minTouch()).apply { topMargin = dp(10) })
        col.addView(heroCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // Voice Profile & Isolation Controls Card
        col.addView(sectionHeading("VOICE PROFILE & ISOLATION"))
        voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        availabilityBadge = label("", 11f, pal.textPrimary, mono = true).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        availabilityDetail = label("", 12f, pal.textSecondary).apply {
            setPadding(0, dp(6), 0, dp(10))
        }
        voiceCard.addView(availabilityBadge, LinearLayout.LayoutParams(-2, -2))
        voiceCard.addView(availabilityDetail, LinearLayout.LayoutParams(-1, -2))

        switchVoiceEnabled = SwitchCompat(this).apply {
            text = "Voice Enabled"
            textSize = 14f
            typeface = JarvisFonts.roundSemibold
            minimumHeight = minTouch()
            setOnCheckedChangeListener { _, checked ->
                if (suppressSeekCallbacks) return@setOnCheckedChangeListener
                updateCurrentVoiceSettings { it.copy(enabled = checked) }
                refreshVoiceCard()
            }
        }
        voiceCard.addView(switchVoiceEnabled, LinearLayout.LayoutParams(-1, minTouch()))

        val (vRow, vVal) = buildPickerRow("Synthetic Voice") { showVoicePicker() }
        rowVoicePicker = vRow; tvVoicePickerValue = vVal
        voiceCard.addView(vRow, LinearLayout.LayoutParams(-1, minTouch()).apply { topMargin = dp(4) })

        val (eRow, eVal) = buildPickerRow("Synthesis Provider") { showEnginePicker() }
        rowEnginePicker = eRow; tvEnginePickerValue = eVal
        voiceCard.addView(eRow, LinearLayout.LayoutParams(-1, minTouch()).apply { topMargin = dp(4) })

        val (lRow, lVal) = buildPickerRow("Language") { showLanguagePicker() }
        rowLanguagePicker = lRow; tvLanguagePickerValue = lVal
        voiceCard.addView(lRow, LinearLayout.LayoutParams(-1, minTouch()).apply { topMargin = dp(4) })

        tvLanguageNote = label("", 11f, pal.muted).apply { setPadding(dp(4), dp(2), dp(4), dp(10)) }
        voiceCard.addView(tvLanguageNote, LinearLayout.LayoutParams(-1, -2))

        tvSpeedLabel = label("Speaking Speed: 1.00x", 13f, pal.textPrimary, bold = true)
        seekSpeed = SeekBar(this).apply {
            max = 85 // maps 0.65..1.50
            minimumHeight = minTouch()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val speed = 0.65f + progress / 100f
                    tvSpeedLabel.text = String.format("Speaking Speed: %.2fx", speed)
                    if (fromUser && !suppressSeekCallbacks) updateCurrentVoiceSettings { it.copy(speed = speed) }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        }
        voiceCard.addView(tvSpeedLabel)
        voiceCard.addView(seekSpeed, LinearLayout.LayoutParams(-1, minTouch()))

        tvVolumeLabel = label("Voice Volume: 100%", 13f, pal.textPrimary, bold = true).apply {
            setPadding(0, dp(6), 0, 0)
        }
        seekVolume = SeekBar(this).apply {
            max = 100
            minimumHeight = minTouch()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    tvVolumeLabel.text = "Voice Volume: $progress%"
                    if (fromUser && !suppressSeekCallbacks) updateCurrentVoiceSettings { it.copy(volume = progress / 100f) }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        }
        voiceCard.addView(tvVolumeLabel)
        voiceCard.addView(seekVolume, LinearLayout.LayoutParams(-1, minTouch()))

        tvVoiceError = label("", 12f, pal.accent).apply {
            visibility = View.GONE
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        voiceCard.addView(tvVoiceError, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        val previewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        btnPreviewVoice = label("PREVIEW VOICE", 12.5f, pal.background, mono = true).apply {
            gravity = Gravity.CENTER
            minimumHeight = minTouch()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener { togglePreviewVoice() }
        }
        btnResetVoice = label("RESET", 12f, pal.textSecondary, mono = true).apply {
            gravity = Gravity.CENTER
            minimumHeight = minTouch()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener {
                stopPreview()
                AIIdentityManager.resetVoiceSettings(this@IdentitySelectorActivity, selectedId)
                refreshVoiceCard()
                Toast.makeText(this@IdentitySelectorActivity, "${selectedId.displayName} voice reset to default", Toast.LENGTH_SHORT).show()
            }
        }
        springPress(btnPreviewVoice)
        springPress(btnResetVoice)
        previewRow.addView(btnPreviewVoice, LinearLayout.LayoutParams(0, minTouch(), 1.5f).apply { marginEnd = dp(10) })
        previewRow.addView(btnResetVoice, LinearLayout.LayoutParams(0, minTouch(), 0.8f))
        voiceCard.addView(previewRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        col.addView(voiceCard, LinearLayout.LayoutParams(-1, -2))

        // HUD Quality & Animation Settings Card
        col.addView(sectionHeading("HUD QUALITY & MOTION"))
        hudCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        hudCard.addView(label("Rendering Quality (OPPO K10 4G tuned)", 12.5f, pal.textSecondary))
        val qRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        HudQuality.entries.forEach { q ->
            val chip = label(q.name, 11f, pal.textPrimary, mono = true).apply {
                gravity = Gravity.CENTER
                minimumHeight = minTouch()
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener {
                    updateHudSettings { it.copy(quality = q) }
                }
            }
            qualityChips[q] = chip
            qRow.addView(chip, LinearLayout.LayoutParams(0, minTouch(), 1f).apply { marginEnd = dp(6) })
        }
        hudCard.addView(qRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(12) })

        hudCard.addView(label("Animation Intensity", 12.5f, pal.textSecondary))
        val iRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        AnimationIntensity.entries.forEach { intensity ->
            val chip = label(intensity.label.uppercase(), 11f, pal.textPrimary, mono = true).apply {
                gravity = Gravity.CENTER
                minimumHeight = minTouch()
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener {
                    updateHudSettings { it.copy(intensity = intensity) }
                }
            }
            intensityChips[intensity] = chip
            iRow.addView(chip, LinearLayout.LayoutParams(0, minTouch(), 1f).apply { marginEnd = dp(6) })
        }
        hudCard.addView(iRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(10) })

        switchAudioReactive = SwitchCompat(this).apply {
            text = "Audio-Reactive Visualizer"
            textSize = 14f
            minimumHeight = minTouch()
            setOnCheckedChangeListener { _, checked ->
                if (!suppressSeekCallbacks) updateHudSettings { it.copy(audioReactiveEnabled = checked) }
            }
        }
        switchActivationFx = SwitchCompat(this).apply {
            text = "Activation Effects"
            textSize = 14f
            minimumHeight = minTouch()
            setOnCheckedChangeListener { _, checked ->
                if (!suppressSeekCallbacks) updateHudSettings { it.copy(activationEffectsEnabled = checked) }
            }
        }
        switchDeactivationFx = SwitchCompat(this).apply {
            text = "Deactivation Effects"
            textSize = 14f
            minimumHeight = minTouch()
            setOnCheckedChangeListener { _, checked ->
                if (!suppressSeekCallbacks) updateHudSettings { it.copy(deactivationEffectsEnabled = checked) }
            }
        }
        hudCard.addView(switchAudioReactive, LinearLayout.LayoutParams(-1, minTouch()))
        hudCard.addView(switchActivationFx, LinearLayout.LayoutParams(-1, minTouch()))
        hudCard.addView(switchDeactivationFx, LinearLayout.LayoutParams(-1, minTouch()))
        col.addView(hudCard, LinearLayout.LayoutParams(-1, -2))

        return rootScroll
    }

    private fun sectionHeading(text: String): TextView = label(text, 11.5f, selectedPalette().textSecondary, mono = true).apply {
        letterSpacing = 0.16f
        setPadding(dp(4), dp(22), dp(4), dp(10))
    }

    private fun buildPickerRow(title: String, onClick: () -> Unit): Pair<LinearLayout, TextView> {
        val pal = selectedPalette()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            minimumHeight = minTouch()
            setOnClickListener { onClick() }
        }
        val t = label(title, 13.5f, pal.textPrimary, bold = true)
        val v = label("", 12.5f, pal.primary).apply {
            gravity = Gravity.END
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(v, LinearLayout.LayoutParams(0, -2, 1.2f))
        return row to v
    }

    private fun updateCurrentVoiceSettings(transform: (IdentityVoiceSettings) -> IdentityVoiceSettings) {
        val current = AIIdentityManager.voiceSettings(this, selectedId)
        AIIdentityManager.updateVoiceSettings(this, selectedId, transform(current))
    }

    private fun updateHudSettings(transform: (com.jarvis.assistant.identity.IdentityHudSettings) -> com.jarvis.assistant.identity.IdentityHudSettings) {
        val next = transform(AIIdentityManager.hudSettings(this))
        AIIdentityManager.updateHudSettings(this, next)
        heroHud.configure(next.quality, next.intensity, next.audioReactiveEnabled, preview = false)
        refreshHudControls()
    }

    private fun activateSelected(view: View) {
        view.performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS
        )
        val prev = AIIdentityManager.currentId(this)
        val targetPersona = PersonaMode.Persona.fromIdentityId(selectedId)
        JarvisConversationService.requestPersonaSwitch(this, targetPersona)
        if (prev != selectedId) {
            PersonaSwitchAnimator.showByIdentity(this, prev, selectedId)
        }
        refreshAll()
    }

    private fun togglePreviewVoice() {
        if (previewPlaying) {
            stopPreview()
            return
        }
        tvVoiceError.visibility = View.GONE
        previewPlaying = true
        btnPreviewVoice.text = "STOP PREVIEW"
        heroHud.setIdentityState(AIIdentityState.SPEAKING)
        AIVoiceManager.previewIdentityVoice(
            context = this,
            identityId = selectedId,
            onError = { err ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    previewPlaying = false
                    btnPreviewVoice.text = "PREVIEW VOICE"
                    heroHud.setIdentityState(AIIdentityState.ERROR)
                    tvVoiceError.text = "${err.message}: ${err.actionableHint}"
                    tvVoiceError.visibility = View.VISIBLE
                }
            },
            onComplete = {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    previewPlaying = false
                    btnPreviewVoice.text = "PREVIEW VOICE"
                    heroHud.setIdentityState(AIIdentityState.IDLE)
                }
            }
        )
    }

    private fun stopPreview() {
        if (previewPlaying) {
            AIVoiceManager.stopAll(this)
            previewPlaying = false
            if (::btnPreviewVoice.isInitialized) btnPreviewVoice.text = "PREVIEW VOICE"
            if (::heroHud.isInitialized) heroHud.setIdentityState(AIIdentityState.IDLE)
        }
    }

    private fun showVoicePicker() {
        val vp = AIIdentityRegistry.voiceProfile(selectedId)
        val current = AIIdentityManager.voiceSettings(this, selectedId)
        if (VoiceEngineType.fromId(current.preferredEngine) == VoiceEngineType.CLOUD_ELEVENLABS) {
            val input = EditText(this).apply {
                hint = "Unique ElevenLabs Voice ID"
                setText(current.customElevenLabsVoiceId.orEmpty())
                setSingleLine()
            }
            MaterialAlertDialogBuilder(this)
                .setTitle("${selectedId.displayName} · ElevenLabs Voice ID")
                .setMessage("Enter a unique ElevenLabs voice ID dedicated to ${selectedId.displayName} so voices never mix.")
                .setView(input)
                .setPositiveButton("Save") { _, _ ->
                    updateCurrentVoiceSettings { it.copy(customElevenLabsVoiceId = input.text?.toString()?.trim()) }
                    refreshVoiceCard()
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        val voices = vp.allowedGeminiVoices
        val chosenIdx = voices.indexOf(current.selectedGeminiVoice ?: vp.defaultGeminiVoice).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("${selectedId.displayName} · Voice Profile")
            .setSingleChoiceItems(voices.toTypedArray(), chosenIdx) { dialog, which ->
                updateCurrentVoiceSettings { it.copy(selectedGeminiVoice = voices[which]) }
                refreshVoiceCard()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEnginePicker() {
        val options = arrayOf(VoiceEngineType.CLOUD_GEMINI, VoiceEngineType.CLOUD_ELEVENLABS)
        val labels = arrayOf("Gemini Cloud Voice", "ElevenLabs (Unique Voice ID required)")
        val current = VoiceEngineType.fromId(AIIdentityManager.voiceSettings(this, selectedId).preferredEngine)
        val idx = options.indexOf(current).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("Voice Synthesis Provider")
            .setSingleChoiceItems(labels, idx) { dialog, which ->
                updateCurrentVoiceSettings { it.copy(preferredEngine = options[which].id) }
                refreshVoiceCard()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showLanguagePicker() {
        val langs = AIIdentityRegistry.get(selectedId).supportedLanguages
        val labels = langs.map { it.label }.toTypedArray()
        val current = AIIdentityManager.voiceSettings(this, selectedId).language
        val idx = langs.indexOfFirst { it.code.equals(current, true) }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("${selectedId.displayName} · Voice Language")
            .setSingleChoiceItems(labels, idx) { dialog, which ->
                updateCurrentVoiceSettings { it.copy(language = langs[which].code) }
                refreshVoiceCard()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshAll() {
        if (!::heroHud.isInitialized) return
        val pal = selectedPalette()
        rootScroll.setBackgroundColor(pal.background)
        refreshCardsAndHero()
        refreshVoiceCard()
        refreshHudControls()
    }

    private fun refreshCardsAndHero() {
        val activeId = AIIdentityManager.currentId(this)
        val defaultId = AIIdentityManager.defaultIdentity(this)
        val profile = AIIdentityRegistry.get(selectedId)
        val pal = profile.palette

        cardViews.forEach { (id, view) ->
            val p = AIIdentityRegistry.palette(id)
            val isSelected = id == selectedId
            val isActive = id == activeId
            view.background = makeCardBg(
                strokeColor = if (isSelected) p.primary else p.border,
                fillColor = if (isSelected) ColorUtils.blendARGB(p.cardBg, p.primary, 0.14f) else p.cardBg,
                radiusDp = 18f
            ).apply { if (isSelected) setStroke(dp(2), p.primary) }
            cardStatusDots[id]?.alpha = if (isActive) 1f else 0.25f
        }

        heroCard.background = makeCardBg(pal.border, pal.cardBg, 26f)
        val cfg = AIIdentityManager.hudSettings(this)
        heroHud.configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
        heroHud.setIdentity(selectedId, playActivation = cfg.activationEffectsEnabled)

        heroName.text = profile.displayName
        heroName.setTextColor(pal.textPrimary)
        heroRole.text = profile.roleTitle.uppercase()
        heroRole.setTextColor(pal.primary)
        heroSummary.text = "${profile.personalitySummary}\n${profile.voiceProfile.voiceDirection}"
        heroSummary.setTextColor(pal.textSecondary)

        val isActive = selectedId == activeId
        val isDefault = selectedId == defaultId
        heroActiveBadge.text = when {
            isActive && isDefault -> "ACTIVE • DEFAULT"
            isActive -> "ACTIVE NOW"
            isDefault -> "DEFAULT IDENTITY"
            else -> "STANDBY"
        }
        heroActiveBadge.background = ThemeManager.createDynamicBadgeDrawable(pal.primary, pal.secondary, 100f, this)
        heroActiveBadge.setTextColor(if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary)

        btnActivate.text = if (isActive) "ACTIVE" else "ACTIVATE ${profile.displayName}"
        btnActivate.background = makeCardBg(pal.primary, pal.primary, 24f)
        btnActivate.setTextColor(if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary)
        addRipple(btnActivate, pal.textPrimary, 24f)

        btnSetDefault.text = if (isDefault) "DEFAULT ✓" else "SET DEFAULT"
        btnSetDefault.background = makeCardBg(pal.border, pal.surface, 24f)
        btnSetDefault.setTextColor(pal.textPrimary)
        addRipple(btnSetDefault, pal.primary, 24f)

        btnClassicMode.visibility = if (selectedId == AIIdentityId.KYRAA || selectedId == AIIdentityId.ULTRON) View.VISIBLE else View.GONE
        btnClassicMode.text = "OPEN CLASSIC ${profile.displayName} MODE"
        btnClassicMode.background = makeCardBg(pal.border, pal.surface, 20f)
        btnClassicMode.setTextColor(pal.primary)
        addRipple(btnClassicMode, pal.primary, 20f)

        refreshStateChips()
    }

    private fun refreshStateChips() {
        val pal = selectedPalette()
        statePreviewChips.forEach { (st, chip) ->
            val active = st == previewState
            chip.background = makeCardBg(
                strokeColor = if (active) pal.primary else pal.border,
                fillColor = if (active) pal.primary else pal.surface,
                radiusDp = 12f
            )
            chip.setTextColor(
                if (active) (if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary) else pal.textSecondary
            )
        }
    }

    private fun refreshVoiceCard() {
        val pal = selectedPalette()
        val settings = AIIdentityManager.voiceSettings(this, selectedId)
        val avail = AIVoiceManager.checkAvailability(this, selectedId)
        val engine = VoiceEngineType.fromId(settings.preferredEngine)
        val profile = AIIdentityRegistry.get(selectedId)

        voiceCard.background = makeCardBg(pal.border, pal.cardBg, 22f)
        availabilityBadge.text = avail.statusLabel.uppercase()
        availabilityBadge.setTextColor(if (avail.isAvailable) pal.background else pal.textPrimary)
        availabilityBadge.background = makeCardBg(
            strokeColor = if (avail.isAvailable) pal.primary else pal.accent,
            fillColor = if (avail.isAvailable) pal.primary else pal.surface,
            radiusDp = 12f
        )
        availabilityDetail.text = avail.detail
        availabilityDetail.setTextColor(pal.textSecondary)

        suppressSeekCallbacks = true
        switchVoiceEnabled.isChecked = settings.enabled
        switchVoiceEnabled.setTextColor(pal.textPrimary)
        ThemeManager.tintSwitch(switchVoiceEnabled, pal.primary)

        rowVoicePicker.background = makeCardBg(pal.border, pal.surface, 14f)
        tvVoicePickerValue.text = if (engine == VoiceEngineType.CLOUD_ELEVENLABS) {
            settings.customElevenLabsVoiceId?.takeIf { it.isNotBlank() }?.take(14) ?: "Tap to set ID"
        } else {
            AIVoiceManager.resolveGeminiVoiceName(this, selectedId)
        }
        tvVoicePickerValue.setTextColor(pal.primary)

        rowEnginePicker.background = makeCardBg(pal.border, pal.surface, 14f)
        tvEnginePickerValue.text = if (engine == VoiceEngineType.CLOUD_ELEVENLABS) "ElevenLabs" else "Gemini Cloud"
        tvEnginePickerValue.setTextColor(pal.primary)

        rowLanguagePicker.background = makeCardBg(pal.border, pal.surface, 14f)
        val langInfo = profile.supportedLanguages.firstOrNull { it.code.equals(settings.language, true) }
            ?: profile.supportedLanguages.first()
        tvLanguagePickerValue.text = langInfo.label
        tvLanguagePickerValue.setTextColor(pal.primary)
        tvLanguageNote.text = if (engine == VoiceEngineType.CLOUD_ELEVENLABS) langInfo.elevenLabsNote() else langInfo.note
        tvLanguageNote.setTextColor(pal.muted)

        seekSpeed.progress = ((settings.speed - 0.65f) * 100f).roundToInt().coerceIn(0, 85)
        tvSpeedLabel.text = String.format("Speaking Speed: %.2fx", settings.speed)
        tvSpeedLabel.setTextColor(pal.textPrimary)

        seekVolume.progress = (settings.volume * 100f).roundToInt().coerceIn(0, 100)
        tvVolumeLabel.text = "Voice Volume: ${seekVolume.progress}%"
        tvVolumeLabel.setTextColor(pal.textPrimary)

        seekSpeed.progressTintList = ColorStateList.valueOf(pal.primary)
        seekSpeed.thumbTintList = ColorStateList.valueOf(pal.primary)
        seekVolume.progressTintList = ColorStateList.valueOf(pal.primary)
        seekVolume.thumbTintList = ColorStateList.valueOf(pal.primary)
        suppressSeekCallbacks = false

        tvVoiceError.setTextColor(pal.accent)
        tvVoiceError.background = makeCardBg(pal.accent, pal.surface, 12f)
        btnPreviewVoice.background = makeCardBg(pal.primary, pal.primary, 24f)
        btnPreviewVoice.setTextColor(if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary)
        btnResetVoice.background = makeCardBg(pal.border, pal.surface, 24f)
        btnResetVoice.setTextColor(pal.textSecondary)
    }

    private fun com.jarvis.assistant.identity.VoiceLanguageSupport.elevenLabsNote(): String =
        if (elevenLabsSupported) note else "Not natively guaranteed on ElevenLabs; Gemini Cloud Voice recommended for $label."

    private fun refreshHudControls() {
        val pal = selectedPalette()
        val cfg = AIIdentityManager.hudSettings(this)
        hudCard.background = makeCardBg(pal.border, pal.cardBg, 22f)

        qualityChips.forEach { (q, chip) ->
            val selected = q == cfg.quality
            chip.background = makeCardBg(if (selected) pal.primary else pal.border, if (selected) pal.primary else pal.surface, 14f)
            chip.setTextColor(if (selected) (if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary) else pal.textSecondary)
        }
        intensityChips.forEach { (i, chip) ->
            val selected = i == cfg.intensity
            chip.background = makeCardBg(if (selected) pal.primary else pal.border, if (selected) pal.primary else pal.surface, 14f)
            chip.setTextColor(if (selected) (if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary) else pal.textSecondary)
        }

        suppressSeekCallbacks = true
        switchAudioReactive.isChecked = cfg.audioReactiveEnabled
        switchActivationFx.isChecked = cfg.activationEffectsEnabled
        switchDeactivationFx.isChecked = cfg.deactivationEffectsEnabled
        for (sw in listOf(switchAudioReactive, switchActivationFx, switchDeactivationFx)) {
            sw.setTextColor(pal.textPrimary)
            ThemeManager.tintSwitch(sw, pal.primary)
        }
        suppressSeekCallbacks = false
    }

    override fun onPause() {
        stopPreview()
        heroHud.pauseRendering()
        cardHudViews.values.forEach { it.pauseRendering() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        heroHud.resumeRendering()
        cardHudViews.values.forEach { it.resumeRendering() }
    }
}
