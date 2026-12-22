package com.jarvis.assistant.identity.ui

import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIIdentityRegistry
import com.jarvis.assistant.identity.AudioSignalFrame
import com.jarvis.assistant.identity.ModeTraitCatalog
import com.jarvis.assistant.identity.hud.IdentityHudView
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisOwnsTheme
import kotlinx.coroutines.launch

/**
 * VENOM Mode — Biomechanical Symbiote Lair.
 * Wet obsidian backdrop with arterial crimson blooms & edge tendrils, glossy silver-rimmed
 * organic cards, 256dp living tendril centerpiece, 2x2 Temperament tiles, and deep crimson-silver CTA.
 */
class VenomModeActivity : AppCompatActivity(), JarvisOwnsTheme {

    private val identityId = AIIdentityId.VENOM
    private val pal by lazy { AIIdentityRegistry.palette(identityId) }
    private lateinit var heroHud: IdentityHudView
    private lateinit var pulseStatus: TextView
    private lateinit var ctaTitle: TextView
    private lateinit var btnDefault: TextView
    private lateinit var voiceCtrl: ModeUiPrimitives.VoiceControlController
    private var backdropTiltListener: ModeUiPrimitives.SensorTiltBus.Listener? = null
    private val traitBoxes = LinkedHashMap<String, Pair<LinearLayout, TextView>>()
    private val revealList = ArrayList<View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.background))
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = 0
        window.navigationBarColor = 0
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        AIIdentityManager.ensureLoaded(this)
        val (host, tiltL) = ModeUiPrimitives.wrapParallaxBackdrop(this, identityId, buildScreen(), maxShiftDp = 24f)
        backdropTiltListener = tiltL
        setContentView(host)
        refresh()
        ModeUiPrimitives.staggerIn3D(revealList, baseDelayMs = 20L, stepMs = 42L, offsetY = 40f, tiltDeg = 22f)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { AIIdentityManager.activeIdentity.collect { refresh() } }
                launch {
                    AIIdentityManager.audioSignal.collect { frame ->
                        if (frame.identityId == identityId || frame.source == AudioSignalFrame.Source.NONE) {
                            heroHud.submitAudioSignal(frame)
                        }
                    }
                }
            }
        }
    }

    private fun glossyCard(stroke: Int, radiusDp: Float = 22f, fillAlpha: Int = 228): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ColorUtils.setAlphaComponent(pal.cardBg, fillAlpha),
                ColorUtils.setAlphaComponent(pal.background, fillAlpha)
            )
        ).apply {
            cornerRadius = ModeUiPrimitives.dpf(this@VenomModeActivity, radiusDp)
            setStroke(dp(1), stroke)
        }

    private fun buildScreen(): View {
        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            col.setPadding(dp(18), bars.top + dp(12), dp(18), bars.bottom + dp(40))
            insets
        }
        scroll.addView(col)

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(ModeUiPrimitives.backButton(this, pal, 18f), LinearLayout.LayoutParams(dp(48), dp(48)))
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titleCol.addView(ModeUiPrimitives.text(this, "VENOM", 28f, pal.secondary, JarvisFonts.hudBlack, 0.18f))
        titleCol.addView(ModeUiPrimitives.text(this, "BIOMECHANICAL APEX CORE", 9.5f, pal.primary, JarvisFonts.monoBold, 0.20f))
        top.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        btnDefault = ModeUiPrimitives.text(this, "BIND DEF", 10.5f, pal.secondary, JarvisFonts.monoBold, 0.08f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = glossyCard(pal.primary, 16f, 200)
            setOnClickListener {
                AIIdentityManager.setDefaultIdentity(this@VenomModeActivity, identityId)
                Toast.makeText(this@VenomModeActivity, "VENOM bound as default mode", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        ModeUiPrimitives.springPress(btnDefault)
        top.addView(btnDefault)
        col.addView(top)
        revealList += top

        // Living Symbiote Stage
        val stage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(16), dp(12), dp(16))
            background = glossyCard(ColorUtils.setAlphaComponent(pal.primary, 160), 28f, 212)
        }
        ModeUiPrimitives.lift(this, stage, 12f, ColorUtils.setAlphaComponent(pal.primary, 110))
        val cfg = AIIdentityManager.hudSettings(this)
        heroHud = IdentityHudView(this).apply {
            configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
            setIdentity(identityId, playActivation = cfg.activationEffectsEnabled)
            setInteractive3D(enabled = true, enableMotionTilt = true, preserveLongClick = false)
        }
        stage.addView(heroHud, LinearLayout.LayoutParams(dp(256), dp(256)))
        stage.addView(ModeUiPrimitives.text(this, "DRAG TO ATTRACT SWARM · TAP SHOCKWAVE", 9f, pal.muted, JarvisFonts.monoBold, 0.12f).apply {
            setPadding(0, dp(2), 0, dp(2))
        })
        stage.addView(ModeUiPrimitives.buildStatePreviewBar(this, pal, heroHud, chipRadiusDp = 14f))
        pulseStatus = ModeUiPrimitives.text(this, "", 11f, pal.secondary, JarvisFonts.monoBold, 0.16f).apply {
            setPadding(0, dp(10), 0, 0)
        }
        stage.addView(pulseStatus)
        col.addView(stage, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        revealList += stage

        // Glossy Crimson-Silver CTA bar
        val ctaBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(pal.primary, pal.accent)
        ).apply {
            cornerRadius = ModeUiPrimitives.dpf(this@VenomModeActivity, 20f)
            setStroke(dp(1), pal.secondary)
        }
        val cta = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(58)
            background = ctaBg
            setOnClickListener {
                it.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
                heroHud.applyKineticImpulse(-2.6f, 4.0f, 0f, 0f, 1.35f)
                ModeUiPrimitives.activateIdentity(this@VenomModeActivity, identityId)
                refresh()
            }
        }
        ctaTitle = ModeUiPrimitives.text(this, "UNLEASH VENOM", 15.5f, pal.textPrimary, JarvisFonts.hudBlack, 0.18f)
        cta.addView(ctaTitle)
        ModeUiPrimitives.attach3DTilt(this, cta, pal.secondary, 20f, maxTiltDeg = 9f, liftDp = 14f, applyRipple = true)
        ModeUiPrimitives.lift(this, cta, 12f, ColorUtils.setAlphaComponent(pal.primary, 150))
        col.addView(cta, LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(16) })
        revealList += cta

        // 2x2 Symbiote Temperament Grid
        col.addView(ModeUiPrimitives.text(this, "◈  TEMPERAMENT", 11f, pal.primary, JarvisFonts.hudBold, 0.18f).apply {
            setPadding(dp(4), dp(26), 0, dp(10))
        })
        val grid = GridLayout(this).apply { columnCount = 2 }
        ModeTraitCatalog.optionsFor(identityId).forEach { opt ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = dp(104)
                setPadding(dp(14), dp(14), dp(14), dp(14))
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    AIIdentityManager.setModeTraitKey(this@VenomModeActivity, identityId, opt.key)
                    heroHud.applyKineticImpulse(-2.0f, 3.2f, 0f, 0f, 1.05f)
                    refreshTraits()
                }
            }
            val titleTv = ModeUiPrimitives.text(this, "${opt.glyph}  ${opt.title}", 13f, pal.secondary, JarvisFonts.hudBold, 0.08f)
            card.addView(titleTv)
            card.addView(ModeUiPrimitives.text(this, opt.subtitle, 11f, pal.textSecondary, JarvisFonts.roundRegular).apply {
                setPadding(0, dp(6), 0, 0)
            })
            ModeUiPrimitives.attach3DTilt(this, card, pal.secondary, 20f, maxTiltDeg = 11f, liftDp = 13f, applyRipple = false)
            traitBoxes[opt.key] = card to titleTv
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0
                setMargins(dp(4), dp(5), dp(4), dp(5))
            }
            grid.addView(card, lp)
        }
        col.addView(grid)
        revealList += grid

        // Arterial Voice Membrane
        col.addView(ModeUiPrimitives.text(this, "◆  VOICE MEMBRANE  ·  ORUS DEFAULT", 11f, pal.secondary, JarvisFonts.hudBold, 0.14f).apply {
            setPadding(dp(4), dp(26), 0, dp(10))
        })
        val voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = glossyCard(pal.border, 24f, 232)
        }
        voiceCtrl = ModeUiPrimitives.VoiceControlController(this, identityId, pal, heroHud)
        voiceCard.addView(voiceCtrl.build(containerRadiusDp = 18f, rowRadiusDp = 12f))
        col.addView(voiceCard)
        revealList += voiceCard

        return scroll
    }

    private fun refresh() {
        val active = AIIdentityManager.currentId(this) == identityId
        val isDefault = AIIdentityManager.defaultIdentity(this) == identityId
        pulseStatus.text = if (active) "●  SYMBIOTE ACTIVE  ·  DIRECT LINK" else "○  COILED IN STANDBY"
        pulseStatus.setTextColor(if (active) pal.primary else pal.secondary)
        ctaTitle.text = if (active) "VENOM IS ONLINE" else "UNLEASH VENOM"
        btnDefault.text = if (isDefault) "BOUND ✓" else "BIND DEF"
        refreshTraits()
        if (::voiceCtrl.isInitialized) voiceCtrl.refresh()
    }

    private fun refreshTraits() {
        val selected = AIIdentityManager.modeTraitKey(this, identityId)
        traitBoxes.forEach { (key, pair) ->
            val on = key == selected
            pair.first.background = glossyCard(
                stroke = if (on) pal.secondary else pal.border,
                radiusDp = 20f,
                fillAlpha = if (on) 244 else 206
            )
            pair.second.setTextColor(if (on) pal.primary else pal.secondary)
        }
    }

    private fun dp(v: Int): Int = ModeUiPrimitives.dp(this, v)

    override fun onPause() {
        backdropTiltListener?.let { ModeUiPrimitives.SensorTiltBus.unregister(it) }
        if (::voiceCtrl.isInitialized) voiceCtrl.stopPreview()
        heroHud.pauseRendering()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        backdropTiltListener?.let { ModeUiPrimitives.SensorTiltBus.register(this, it) }
        heroHud.resumeRendering()
    }
}
