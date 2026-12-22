package com.jarvis.assistant.identity.ui

import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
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
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

/**
 * VISION Mode — Spatial Mind-Prism Gallery.
 * Editorial pearl-silver chamfered architecture, 3D Mind-Prism stage, serif/mono pairing,
 * 3-column Cognitive Focus triptych, and refined crystalline voice studio.
 */
class VisionModeActivity : AppCompatActivity(), JarvisOwnsTheme {

    private val identityId = AIIdentityId.VISION
    private val pal by lazy { AIIdentityRegistry.palette(identityId) }
    private lateinit var heroHud: IdentityHudView
    private lateinit var statusLine: TextView
    private lateinit var ctaLabel: TextView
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
        ModeUiPrimitives.staggerIn3D(revealList, baseDelayMs = 30L, stepMs = 52L, offsetY = 30f, tiltDeg = 14f)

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

    private fun chamfer(fill: Int, stroke: Int, chDp: Float = 14f, strokeDp: Float = 1f) =
        ModeUiPrimitives.ChamferCardDrawable(fill, stroke, ModeUiPrimitives.dpf(this, chDp), ModeUiPrimitives.dpf(this, strokeDp))

    private fun buildScreen(): View {
        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            col.setPadding(dp(20), bars.top + dp(14), dp(20), bars.bottom + dp(38))
            insets
        }
        scroll.addView(col)

        // Airy editorial top bar
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(ModeUiPrimitives.backButton(this, pal, 10f), LinearLayout.LayoutParams(dp(48), dp(48)))
        val spacer = View(this)
        top.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        btnDefault = ModeUiPrimitives.text(this, "SET DEFAULT", 10f, pal.secondary, JarvisFonts.monoBold, 0.14f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = chamfer(ColorUtils.setAlphaComponent(pal.surface, 200), pal.border, 9f, 1f)
            setOnClickListener {
                AIIdentityManager.setDefaultIdentity(this@VisionModeActivity, identityId)
                Toast.makeText(this@VisionModeActivity, "VISION set as default mode", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        ModeUiPrimitives.springPress(btnDefault)
        top.addView(btnDefault)
        col.addView(top)
        revealList += top

        // Editorial centered Mind-Prism masthead
        val masthead = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(16), 0, dp(6))
        }
        masthead.addView(ModeUiPrimitives.text(this, "SYNTHETIC  ·  MIND-PRISM  ·  04", 10f, pal.accent, JarvisFonts.monoBold, 0.22f))
        masthead.addView(ModeUiPrimitives.text(this, "VISION", 42f, pal.textPrimary, JarvisFonts.serifSemibold, 0.24f).apply {
            setPadding(0, dp(6), 0, 0)
        })
        masthead.addView(ModeUiPrimitives.text(this, "Calm deduction. Lucid geometry. Unhurried precision.", 13f, pal.textSecondary, JarvisFonts.roundRegular).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), 0)
        })
        col.addView(masthead)
        revealList += masthead

        // Uncluttered open spatial prism stage
        val stage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(12), dp(12), dp(16))
            background = chamfer(ColorUtils.setAlphaComponent(pal.cardBg, 196), pal.border, 20f, 1.1f)
        }
        val cfg = AIIdentityManager.hudSettings(this)
        heroHud = IdentityHudView(this).apply {
            configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
            setIdentity(identityId, playActivation = cfg.activationEffectsEnabled)
            setInteractive3D(enabled = true, enableMotionTilt = true, preserveLongClick = false)
        }
        stage.addView(heroHud, LinearLayout.LayoutParams(dp(250), dp(250)))
        stage.addView(ModeUiPrimitives.text(this, "ORBIT PRISM 3D · TAP FOR IMPULSE", 9f, pal.muted, JarvisFonts.monoBold, 0.16f).apply {
            setPadding(0, dp(2), 0, dp(2))
        })
        stage.addView(ModeUiPrimitives.buildStatePreviewBar(this, pal, heroHud, chipRadiusDp = 6f))
        statusLine = ModeUiPrimitives.text(this, "", 10.5f, pal.accent, JarvisFonts.monoBold, 0.20f).apply {
            setPadding(0, dp(10), 0, 0)
        }
        stage.addView(statusLine)
        col.addView(stage, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        revealList += stage

        // Pearl-silver chamfered activate bar
        ctaLabel = ModeUiPrimitives.text(this, "BRING VISION ONLINE", 13.5f, pal.background, JarvisFonts.monoBold, 0.16f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(56)
            background = chamfer(pal.primary, pal.accent, 14f, 1.4f)
            setOnClickListener {
                it.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
                heroHud.applyKineticImpulse(-2.2f, 3.2f, 0f, 0f, 1.2f)
                ModeUiPrimitives.activateIdentity(this@VisionModeActivity, identityId)
                refresh()
            }
        }
        ModeUiPrimitives.attach3DTilt(this, ctaLabel, pal.accent, 10f, maxTiltDeg = 7f, liftDp = 12f, applyRipple = false)
        ModeUiPrimitives.lift(this, ctaLabel, 8f, ColorUtils.setAlphaComponent(pal.primary, 90))
        col.addView(ctaLabel, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(16) })
        revealList += ctaLabel

        // 3-column Cognitive Focus triptych (unique to VISION!)
        col.addView(ModeUiPrimitives.text(this, "COGNITIVE FOCUS", 10.5f, pal.secondary, JarvisFonts.monoBold, 0.22f).apply {
            setPadding(dp(2), dp(26), 0, dp(10))
        })
        val triptych = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ModeTraitCatalog.optionsFor(identityId).forEachIndexed { idx, opt ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                minimumHeight = dp(116)
                setPadding(dp(10), dp(14), dp(10), dp(14))
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    AIIdentityManager.setModeTraitKey(this@VisionModeActivity, identityId, opt.key)
                    heroHud.applyKineticImpulse(-1.4f, 2.2f, 0f, 0f, 0.9f)
                    refreshTraits()
                }
            }
            val glyphTv = ModeUiPrimitives.text(this, opt.glyph, 22f, pal.accent, JarvisFonts.displayMedium)
            val titleTv = ModeUiPrimitives.text(this, opt.title, 12.5f, pal.textPrimary, JarvisFonts.serifMedium).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            }
            card.addView(glyphTv)
            card.addView(titleTv)
            card.addView(ModeUiPrimitives.text(this, opt.subtitle, 10f, pal.textSecondary, JarvisFonts.roundRegular).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(5), 0, 0)
            })
            ModeUiPrimitives.attach3DTilt(this, card, pal.accent, 10f, maxTiltDeg = 11f, liftDp = 12f, applyRipple = false)
            traitBoxes[opt.key] = card to titleTv
            triptych.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply { if (idx > 0) marginStart = dp(8) })
        }
        col.addView(triptych)
        revealList += triptych

        // Acoustic Prism Voice Studio
        col.addView(ModeUiPrimitives.text(this, "ACOUSTIC CALIBRATION", 10.5f, pal.secondary, JarvisFonts.monoBold, 0.22f).apply {
            setPadding(dp(2), dp(26), 0, dp(10))
        })
        val voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = chamfer(ColorUtils.setAlphaComponent(pal.cardBg, 218), pal.border, 16f, 1f)
        }
        voiceCtrl = ModeUiPrimitives.VoiceControlController(this, identityId, pal, heroHud)
        voiceCard.addView(voiceCtrl.build(containerRadiusDp = 6f, rowRadiusDp = 4f))
        col.addView(voiceCard)
        revealList += voiceCard

        return scroll
    }

    private fun refresh() {
        val active = AIIdentityManager.currentId(this) == identityId
        val isDefault = AIIdentityManager.defaultIdentity(this) == identityId
        statusLine.text = if (active) "●  SYNTHESIS ACTIVE" else "○  STANDBY OBSERVATION"
        statusLine.setTextColor(if (active) pal.accent else pal.secondary)
        ctaLabel.text = if (active) "VISION ONLINE" else "BRING VISION ONLINE"
        ctaLabel.setTextColor(if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary)
        btnDefault.text = if (isDefault) "DEFAULT ✓" else "SET DEFAULT"
        refreshTraits()
        if (::voiceCtrl.isInitialized) voiceCtrl.refresh()
    }

    private fun refreshTraits() {
        val selected = AIIdentityManager.modeTraitKey(this, identityId)
        traitBoxes.forEach { (key, pair) ->
            val on = key == selected
            pair.first.background = chamfer(
                fill = if (on) ColorUtils.blendARGB(pal.cardBg, pal.primary, 0.16f) else ColorUtils.setAlphaComponent(pal.surface, 200),
                stroke = if (on) pal.accent else pal.border,
                chDp = 12f,
                strokeDp = if (on) 1.5f else 1f
            )
            pair.second.setTextColor(if (on) pal.primary else pal.textSecondary)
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
