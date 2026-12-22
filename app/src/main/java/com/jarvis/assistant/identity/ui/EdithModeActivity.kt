package com.jarvis.assistant.identity.ui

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
 * EDITH Mode — Satellite Surveillance & Tactical Radar Console.
 * Midnight-navy atmospheric backdrop, corner-bracket targeting frames, monospace telemetry strips,
 * spherical radar centerpiece, 2x2 Surveillance Protocol matrix, and cyan command terminal.
 */
class EdithModeActivity : AppCompatActivity(), JarvisOwnsTheme {

    private val identityId = AIIdentityId.EDITH
    private val pal by lazy { AIIdentityRegistry.palette(identityId) }
    private lateinit var heroHud: IdentityHudView
    private lateinit var telemetryBanner: TextView
    private lateinit var ctaBtn: TextView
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
        val (host, tiltL) = ModeUiPrimitives.wrapParallaxBackdrop(this, identityId, buildScreen())
        backdropTiltListener = tiltL
        setContentView(host)
        refresh()
        ModeUiPrimitives.staggerIn3D(revealList, baseDelayMs = 20L, stepMs = 38L, offsetY = 28f, tiltDeg = 18f)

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

    private fun bracket(fill: Int, stroke: Int, chDp: Float = 9f, strokeDp: Float = 1.5f) =
        ModeUiPrimitives.ChamferCardDrawable(fill, stroke, ModeUiPrimitives.dpf(this, chDp), ModeUiPrimitives.dpf(this, strokeDp), cornerBracketsOnly = true)

    private fun buildScreen(): View {
        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            col.setPadding(dp(16), bars.top + dp(12), dp(16), bars.bottom + dp(34))
            insets
        }
        scroll.addView(col)

        // Tactical telemetry header
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(ModeUiPrimitives.backButton(this, pal, 6f), LinearLayout.LayoutParams(dp(48), dp(48)))
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        titleCol.addView(ModeUiPrimitives.text(this, "E.D.I.T.H.", 22f, pal.textPrimary, JarvisFonts.monoBold, 0.16f))
        titleCol.addView(ModeUiPrimitives.text(this, "SEC-GRID // ORBITAL RECON", 10f, pal.primary, JarvisFonts.mono, 0.14f).apply {
            setPadding(0, dp(3), 0, 0)
        })
        top.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        btnDefault = ModeUiPrimitives.text(this, "DEFAULT", 10f, pal.primary, JarvisFonts.monoBold, 0.10f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = bracket(ColorUtils.setAlphaComponent(pal.surface, 200), pal.primary, 8f, 1.3f)
            setOnClickListener {
                AIIdentityManager.setDefaultIdentity(this@EdithModeActivity, identityId)
                Toast.makeText(this@EdithModeActivity, "EDITH set as default mode", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        ModeUiPrimitives.springPress(btnDefault)
        top.addView(btnDefault)
        col.addView(top)
        revealList += top

        // Status telemetry bar
        telemetryBanner = ModeUiPrimitives.text(this, "", 10.5f, pal.secondary, JarvisFonts.monoBold, 0.12f).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = ModeUiPrimitives.roundedCard(this@EdithModeActivity, ColorUtils.setAlphaComponent(pal.surface, 220), pal.border, 4f)
        }
        col.addView(telemetryBanner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        revealList += telemetryBanner

        // Bracketed radar theater
        val radarStage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14), dp(16), dp(14), dp(14))
            background = bracket(ColorUtils.setAlphaComponent(pal.cardBg, 210), pal.primary, 12f, 1.6f)
        }
        val cfg = AIIdentityManager.hudSettings(this)
        heroHud = IdentityHudView(this).apply {
            configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
            setIdentity(identityId, playActivation = cfg.activationEffectsEnabled)
            setInteractive3D(enabled = true, enableMotionTilt = true, preserveLongClick = false)
        }
        radarStage.addView(heroHud, LinearLayout.LayoutParams(dp(250), dp(250)))
        radarStage.addView(ModeUiPrimitives.text(this, "ORBIT GLOBE 3D · TAP SCAN PULSE", 9f, pal.muted, JarvisFonts.monoBold, 0.14f).apply {
            setPadding(0, dp(2), 0, dp(2))
        })
        radarStage.addView(ModeUiPrimitives.buildStatePreviewBar(this, pal, heroHud, chipRadiusDp = 4f))
        col.addView(radarStage, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        revealList += radarStage

        // Crisp Cyan Engage Terminal button
        ctaBtn = ModeUiPrimitives.text(this, "INITIALIZE EDITH RADAR", 13.5f, pal.background, JarvisFonts.monoBold, 0.14f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(56)
            background = ModeUiPrimitives.roundedCard(this@EdithModeActivity, pal.primary, pal.secondary, 6f, 1.5f)
            setOnClickListener {
                it.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
                heroHud.applyKineticImpulse(-2.0f, 3.0f, 0f, 0f, 1.2f)
                ModeUiPrimitives.activateIdentity(this@EdithModeActivity, identityId)
                refresh()
            }
        }
        ModeUiPrimitives.attach3DTilt(this, ctaBtn, pal.textPrimary, 6f, maxTiltDeg = 7f, liftDp = 12f, applyRipple = true)
        col.addView(ctaBtn, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(14) })
        revealList += ctaBtn

        // 2x2 Surveillance Protocol Matrix
        col.addView(ModeUiPrimitives.text(this, "┌─ SURVEILLANCE PROTOCOL", 10.5f, pal.primary, JarvisFonts.monoBold, 0.16f).apply {
            setPadding(dp(2), dp(24), 0, dp(10))
        })
        val grid = GridLayout(this).apply { columnCount = 2 }
        ModeTraitCatalog.optionsFor(identityId).forEach { opt ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = dp(100)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    AIIdentityManager.setModeTraitKey(this@EdithModeActivity, identityId, opt.key)
                    heroHud.applyKineticImpulse(-1.6f, 2.2f, 0f, 0f, 0.9f)
                    refreshTraits()
                }
            }
            val titleTv = ModeUiPrimitives.text(this, "${opt.glyph} ${opt.title.uppercase()}", 11.5f, pal.textPrimary, JarvisFonts.monoBold, 0.08f)
            card.addView(titleTv)
            card.addView(ModeUiPrimitives.text(this, opt.subtitle, 11f, pal.textSecondary, JarvisFonts.roundRegular).apply {
                setPadding(0, dp(6), 0, 0)
            })
            ModeUiPrimitives.attach3DTilt(this, card, pal.secondary, 6f, maxTiltDeg = 10f, liftDp = 11f, applyRipple = false)
            traitBoxes[opt.key] = card to titleTv
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            grid.addView(card, lp)
        }
        col.addView(grid)
        revealList += grid

        // Security-conscious Voice Terminal
        col.addView(ModeUiPrimitives.text(this, "┌─ ENCRYPTED VOICE UPLINK", 10.5f, pal.primary, JarvisFonts.monoBold, 0.16f).apply {
            setPadding(dp(2), dp(24), 0, dp(10))
        })
        val voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = bracket(ColorUtils.setAlphaComponent(pal.cardBg, 224), pal.border, 10f, 1.3f)
        }
        voiceCtrl = ModeUiPrimitives.VoiceControlController(this, identityId, pal, heroHud)
        voiceCard.addView(voiceCtrl.build(containerRadiusDp = 4f, rowRadiusDp = 4f))
        col.addView(voiceCard)
        revealList += voiceCard

        return scroll
    }

    private fun refresh() {
        val active = AIIdentityManager.currentId(this) == identityId
        val isDefault = AIIdentityManager.defaultIdentity(this) == identityId
        telemetryBanner.text = when {
            active -> "SWEEP: ACTIVE   ·   CLEARANCE: VERIFIED   ·   LINK: ONLINE"
            else -> "SWEEP: STANDBY   ·   CLEARANCE: READY   ·   LINK: IDLE"
        }
        ctaBtn.text = if (active) "EDITH LINK ONLINE" else "INITIALIZE EDITH RADAR"
        btnDefault.text = if (isDefault) "DEF ✓" else "DEFAULT"
        refreshTraits()
        if (::voiceCtrl.isInitialized) voiceCtrl.refresh()
    }

    private fun refreshTraits() {
        val selected = AIIdentityManager.modeTraitKey(this, identityId)
        traitBoxes.forEach { (key, pair) ->
            val on = key == selected
            pair.first.background = bracket(
                fill = if (on) ColorUtils.blendARGB(pal.cardBg, pal.primary, 0.22f) else ColorUtils.setAlphaComponent(pal.surface, 200),
                stroke = if (on) pal.secondary else pal.border,
                chDp = 8f,
                strokeDp = if (on) 1.6f else 1f
            )
            pair.second.setTextColor(if (on) pal.secondary else pal.textPrimary)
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
