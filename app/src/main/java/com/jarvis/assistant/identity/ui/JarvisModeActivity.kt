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
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

/**
 * JARVIS Mode — Refined Arc-Reactor Command Sanctuary.
 * Sapphire vault backdrop, luminous orbital hero chamber, 2x2 Demeanor Matrix, and isolated voice console.
 */
class JarvisModeActivity : AppCompatActivity(), JarvisOwnsTheme {

    private val identityId = AIIdentityId.JARVIS
    private val pal by lazy { AIIdentityRegistry.palette(identityId) }
    private lateinit var heroHud: IdentityHudView
    private lateinit var statusChip: TextView
    private lateinit var ctaTitle: TextView
    private lateinit var ctaSub: TextView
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
        ModeUiPrimitives.staggerIn3D(revealList, baseDelayMs = 25L, stepMs = 44L, offsetY = 34f, tiltDeg = 16f)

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

    private fun buildScreen(): View {
        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(42))
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            col.setPadding(dp(18), bars.top + dp(12), dp(18), bars.bottom + dp(34))
            insets
        }
        scroll.addView(col)

        // Header bar
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(ModeUiPrimitives.backButton(this, pal, 24f), LinearLayout.LayoutParams(dp(48), dp(48)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titles.addView(ModeUiPrimitives.text(this, "JARVIS", 24f, pal.textPrimary, JarvisFonts.hudBold, 0.14f))
        titles.addView(ModeUiPrimitives.text(this, "PRIMARY COMMAND CORE", 10f, pal.secondary, JarvisFonts.monoBold, 0.18f).apply {
            setPadding(0, dp(4), 0, 0)
        })
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        btnDefault = ModeUiPrimitives.text(this, "SET DEFAULT", 10.5f, pal.primary, JarvisFonts.monoBold, 0.08f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = ModeUiPrimitives.roundedCard(this@JarvisModeActivity, pal.surface, pal.border, 24f)
            setOnClickListener {
                AIIdentityManager.setDefaultIdentity(this@JarvisModeActivity, identityId)
                Toast.makeText(this@JarvisModeActivity, "JARVIS set as default mode", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        ModeUiPrimitives.addRipple(this, btnDefault, pal.primary, 24f)
        ModeUiPrimitives.springPress(btnDefault)
        top.addView(btnDefault)
        col.addView(top)
        revealList += top

        // Luminous Sanctuary Hero Card
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(22), dp(18), dp(20))
            background = ModeUiPrimitives.roundedCard(this@JarvisModeActivity, ColorUtils.setAlphaComponent(pal.cardBg, 224), pal.border, 30f, 1.4f)
        }
        ModeUiPrimitives.lift(this, hero, 8f, ColorUtils.setAlphaComponent(pal.primary, 90))
        hero.addView(ModeUiPrimitives.text(this, "○   ◈   ◎   ◈   ○", 12f, pal.secondary, JarvisFonts.displayMedium, 0.18f))

        val cfg = AIIdentityManager.hudSettings(this)
        heroHud = IdentityHudView(this).apply {
            configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
            setIdentity(identityId, playActivation = cfg.activationEffectsEnabled)
            setInteractive3D(enabled = true, enableMotionTilt = true, preserveLongClick = false)
        }
        hero.addView(heroHud, LinearLayout.LayoutParams(dp(236), dp(236)).apply { topMargin = dp(4) })
        hero.addView(ModeUiPrimitives.text(this, "DRAG TO ORBIT 3D · TAP FOR IMPULSE", 9f, pal.muted, JarvisFonts.monoBold, 0.14f).apply {
            setPadding(0, dp(2), 0, dp(2))
        })
        hero.addView(ModeUiPrimitives.buildStatePreviewBar(this, pal, heroHud, chipRadiusDp = 20f))

        hero.addView(ModeUiPrimitives.text(this, "Refined. Poised. Always Ready.", 14.5f, pal.textSecondary, JarvisFonts.roundMedium).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        statusChip = ModeUiPrimitives.text(this, "", 11f, pal.textPrimary, JarvisFonts.monoBold, 0.14f).apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        hero.addView(statusChip, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
        col.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        revealList += hero

        // Luminous pill CTA button
        val cta = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
            background = ModeUiPrimitives.roundedCard(this@JarvisModeActivity, pal.primary, pal.secondary, 36f, 1.5f)
            setOnClickListener {
                it.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
                heroHud.applyKineticImpulse(-2.4f, 3.6f, 0f, 0f, 1.2f)
                ModeUiPrimitives.activateIdentity(this@JarvisModeActivity, identityId)
                refresh()
            }
        }
        ModeUiPrimitives.attach3DTilt(this, cta, pal.textPrimary, 36f, maxTiltDeg = 7.5f, liftDp = 14f, applyRipple = true)
        ModeUiPrimitives.lift(this, cta, 10f, ColorUtils.setAlphaComponent(pal.primary, 130))
        val ctaCopy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ctaTitle = ModeUiPrimitives.text(this, "ENGAGE JARVIS", 16f, if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary, JarvisFonts.hudBold, 0.10f)
        ctaSub = ModeUiPrimitives.text(this, "Restore primary command core", 11.5f, if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary, JarvisFonts.roundRegular)
        ctaCopy.addView(ctaTitle); ctaCopy.addView(ctaSub)
        cta.addView(ctaCopy, LinearLayout.LayoutParams(0, -2, 1f))
        cta.addView(ModeUiPrimitives.text(this, "→", 22f, if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary, JarvisFonts.displayBold))
        col.addView(cta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        revealList += cta

        // 2x2 Demeanor Matrix (real prompt specialization)
        col.addView(sectionLabel("◈  DEMEANOR PROFILE"))
        val grid = GridLayout(this).apply { columnCount = 2 }
        ModeTraitCatalog.optionsFor(identityId).forEach { opt ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
                minimumHeight = dp(104)
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    AIIdentityManager.setModeTraitKey(this@JarvisModeActivity, identityId, opt.key)
                    heroHud.applyKineticImpulse(-1.6f, 2.5f, 0f, 0f, 0.95f)
                    refreshTraits()
                }
            }
            val titleTv = ModeUiPrimitives.text(this, "${opt.glyph}  ${opt.title}", 13.5f, pal.textPrimary, JarvisFonts.roundSemibold)
            card.addView(titleTv)
            card.addView(ModeUiPrimitives.text(this, opt.subtitle, 11.5f, pal.textSecondary, JarvisFonts.roundRegular).apply {
                setPadding(0, dp(6), 0, 0)
            })
            ModeUiPrimitives.attach3DTilt(this, card, pal.secondary, 20f, maxTiltDeg = 10f, liftDp = 12f, applyRipple = true)
            traitBoxes[opt.key] = card to titleTv
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0
                setMargins(dp(4), dp(5), dp(4), dp(5))
            }
            grid.addView(card, lp)
        }
        col.addView(grid)
        revealList += grid

        // Isolated Voice Console Card
        col.addView(sectionLabel("◎  VOICE SYNTHESIS MATRIX"))
        val voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = ModeUiPrimitives.roundedCard(this@JarvisModeActivity, ColorUtils.setAlphaComponent(pal.cardBg, 224), pal.border, 24f)
        }
        voiceCtrl = ModeUiPrimitives.VoiceControlController(this, identityId, pal, heroHud)
        voiceCard.addView(voiceCtrl.build(containerRadiusDp = 22f, rowRadiusDp = 14f))
        col.addView(voiceCard)
        revealList += voiceCard

        return scroll
    }

    private fun sectionLabel(lbl: String): TextView =
        ModeUiPrimitives.text(this, lbl, 11f, pal.secondary, JarvisFonts.hudBold, 0.16f).apply {
            setPadding(dp(4), dp(24), 0, dp(10))
        }

    private fun refresh() {
        val active = AIIdentityManager.currentId(this) == identityId
        val isDefault = AIIdentityManager.defaultIdentity(this) == identityId
        statusChip.text = when {
            active && isDefault -> "ACTIVE • DEFAULT"
            active -> "ONLINE NOW"
            isDefault -> "DEFAULT STANDBY"
            else -> "STANDBY"
        }
        statusChip.background = ModeUiPrimitives.roundedCard(this, if (active) pal.primary else pal.surface, if (active) pal.secondary else pal.border, 100f)
        statusChip.setTextColor(if (active && ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary)
        ctaTitle.text = if (active) "JARVIS IS ONLINE" else "ENGAGE JARVIS"
        ctaSub.text = if (active) "Primary command core active" else "Switch voice & HUD back to JARVIS"
        btnDefault.text = if (isDefault) "DEFAULT ✓" else "SET DEFAULT"
        refreshTraits()
        if (::voiceCtrl.isInitialized) voiceCtrl.refresh()
    }

    private fun refreshTraits() {
        val selected = AIIdentityManager.modeTraitKey(this, identityId)
        traitBoxes.forEach { (key, pair) ->
            val on = key == selected
            pair.first.background = ModeUiPrimitives.roundedCard(
                this,
                fill = if (on) ColorUtils.blendARGB(pal.cardBg, pal.primary, 0.24f) else ColorUtils.setAlphaComponent(pal.cardBg, 210),
                stroke = if (on) pal.secondary else pal.border,
                radiusDp = 20f,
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
