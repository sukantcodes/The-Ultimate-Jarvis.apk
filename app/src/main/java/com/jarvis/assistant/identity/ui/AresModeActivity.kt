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
 * ARES Mode — Armored Reactor Weapons Deck.
 * Obsidian bunker backdrop, electric-red hazard rule strips, sharp bevel plates, `hudBlack`
 * impact typography, 2x2 Combat Doctrine armor grid, and slam-lock ENGAGE ARES trigger.
 */
class AresModeActivity : AppCompatActivity(), JarvisOwnsTheme {

    private val identityId = AIIdentityId.ARES
    private val pal by lazy { AIIdentityRegistry.palette(identityId) }
    private lateinit var heroHud: IdentityHudView
    private lateinit var statusStrip: TextView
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
        ModeUiPrimitives.staggerIn3D(revealList, baseDelayMs = 15L, stepMs = 34L, offsetY = 42f, tiltDeg = 24f)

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

    private fun armor(fill: Int, stroke: Int, chDp: Float = 14f, strokeDp: Float = 1.6f) =
        ModeUiPrimitives.ChamferCardDrawable(fill, stroke, ModeUiPrimitives.dpf(this, chDp), ModeUiPrimitives.dpf(this, strokeDp))

    private fun hazardRule(): View = View(this).apply {
        setBackgroundColor(pal.primary)
    }

    private fun buildScreen(): View {
        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            col.setPadding(dp(16), bars.top + dp(12), dp(16), bars.bottom + dp(34))
            insets
        }
        scroll.addView(col)

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(ModeUiPrimitives.backButton(this, pal, 4f), LinearLayout.LayoutParams(dp(48), dp(48)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        titles.addView(ModeUiPrimitives.text(this, "ARES", 28f, pal.secondary, JarvisFonts.hudBlack, 0.16f))
        titles.addView(ModeUiPrimitives.text(this, "TACTICAL REACTOR CORE", 9.5f, pal.primary, JarvisFonts.monoBold, 0.22f))
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        btnDefault = ModeUiPrimitives.text(this, "LOCK DEF", 10.5f, pal.secondary, JarvisFonts.monoBold, 0.10f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = armor(pal.surface, pal.primary, 8f, 1.3f)
            setOnClickListener {
                AIIdentityManager.setDefaultIdentity(this@AresModeActivity, identityId)
                Toast.makeText(this@AresModeActivity, "ARES locked as default mode", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        ModeUiPrimitives.springPress(btnDefault)
        top.addView(btnDefault)
        col.addView(top)
        col.addView(hazardRule(), LinearLayout.LayoutParams(-1, dp(2)).apply { topMargin = dp(10) })
        revealList += top

        // Armored Reactor Stage
        val deck = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(16), dp(12), dp(14))
            background = armor(ColorUtils.setAlphaComponent(pal.cardBg, 232), pal.primary, 18f, 1.8f)
        }
        val cfg = AIIdentityManager.hudSettings(this)
        heroHud = IdentityHudView(this).apply {
            configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
            setIdentity(identityId, playActivation = cfg.activationEffectsEnabled)
            setInteractive3D(enabled = true, enableMotionTilt = true, preserveLongClick = false)
        }
        deck.addView(heroHud, LinearLayout.LayoutParams(dp(250), dp(250)))
        deck.addView(ModeUiPrimitives.text(this, "ROTATE REACTOR 3D · TAP FOR SHOCKWAVE", 9f, pal.muted, JarvisFonts.monoBold, 0.14f).apply {
            setPadding(0, dp(2), 0, dp(2))
        })
        deck.addView(ModeUiPrimitives.buildStatePreviewBar(this, pal, heroHud, chipRadiusDp = 2f))
        statusStrip = ModeUiPrimitives.text(this, "", 11f, pal.secondary, JarvisFonts.monoBold, 0.18f).apply {
            setPadding(0, dp(10), 0, 0)
        }
        deck.addView(statusStrip)
        col.addView(deck, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        revealList += deck

        // Bold slam-lock CTA bar
        ctaBtn = ModeUiPrimitives.text(this, "▲  ENGAGE ARES  ▲", 16f, pal.secondary, JarvisFonts.hudBlack, 0.16f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(58)
            background = armor(pal.primary, pal.secondary, 10f, 2f)
            setOnClickListener {
                it.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
                heroHud.applyKineticImpulse(-2.8f, 4.2f, 0f, 0f, 1.3f)
                ModeUiPrimitives.activateIdentity(this@AresModeActivity, identityId)
                refresh()
            }
        }
        ModeUiPrimitives.attach3DTilt(this, ctaBtn, pal.secondary, 6f, maxTiltDeg = 8.5f, liftDp = 14f, applyRipple = false)
        ModeUiPrimitives.lift(this, ctaBtn, 10f, ColorUtils.setAlphaComponent(pal.primary, 150))
        col.addView(ctaBtn, LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(14) })
        revealList += ctaBtn

        // 2x2 Combat Doctrine armor grid
        col.addView(ModeUiPrimitives.text(this, "▲  COMBAT DOCTRINE", 11f, pal.primary, JarvisFonts.hudBold, 0.18f).apply {
            setPadding(dp(2), dp(24), 0, dp(10))
        })
        val grid = GridLayout(this).apply { columnCount = 2 }
        ModeTraitCatalog.optionsFor(identityId).forEach { opt ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = dp(102)
                setPadding(dp(12), dp(14), dp(12), dp(14))
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    AIIdentityManager.setModeTraitKey(this@AresModeActivity, identityId, opt.key)
                    heroHud.applyKineticImpulse(-2.1f, 3.0f, 0f, 0f, 1.05f)
                    refreshTraits()
                }
            }
            val titleTv = ModeUiPrimitives.text(this, "${opt.glyph} ${opt.title.uppercase()}", 12f, pal.secondary, JarvisFonts.hudBold, 0.08f)
            card.addView(titleTv)
            card.addView(ModeUiPrimitives.text(this, opt.subtitle, 11f, pal.textSecondary, JarvisFonts.roundRegular).apply {
                setPadding(0, dp(6), 0, 0)
            })
            ModeUiPrimitives.attach3DTilt(this, card, pal.primary, 8f, maxTiltDeg = 11f, liftDp = 12f, applyRipple = false)
            traitBoxes[opt.key] = card to titleTv
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0
                setMargins(dp(4), dp(5), dp(4), dp(5))
            }
            grid.addView(card, lp)
        }
        col.addView(grid)
        revealList += grid

        // Reactor Voice Bay
        col.addView(ModeUiPrimitives.text(this, "⬢  VOICE TRANSMISSION BAY", 11f, pal.primary, JarvisFonts.hudBold, 0.18f).apply {
            setPadding(dp(2), dp(24), 0, dp(10))
        })
        val voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = armor(ColorUtils.setAlphaComponent(pal.cardBg, 232), pal.border, 12f, 1.4f)
        }
        voiceCtrl = ModeUiPrimitives.VoiceControlController(this, identityId, pal, heroHud)
        voiceCard.addView(voiceCtrl.build(containerRadiusDp = 2f, rowRadiusDp = 2f))
        col.addView(voiceCard)
        revealList += voiceCard

        return scroll
    }

    private fun refresh() {
        val active = AIIdentityManager.currentId(this) == identityId
        val isDefault = AIIdentityManager.defaultIdentity(this) == identityId
        statusStrip.text = if (active) "REACTOR: HOT   ·   DIRECT EXECUTION" else "REACTOR: ARMING   ·   STANDBY"
        ctaBtn.text = if (active) "▲  ARES ENGAGED  ▲" else "▲  ENGAGE ARES  ▲"
        btnDefault.text = if (isDefault) "LOCKED ✓" else "LOCK DEF"
        refreshTraits()
        if (::voiceCtrl.isInitialized) voiceCtrl.refresh()
    }

    private fun refreshTraits() {
        val selected = AIIdentityManager.modeTraitKey(this, identityId)
        traitBoxes.forEach { (key, pair) ->
            val on = key == selected
            pair.first.background = armor(
                fill = if (on) ColorUtils.blendARGB(pal.cardBg, pal.primary, 0.28f) else ColorUtils.setAlphaComponent(pal.surface, 220),
                stroke = if (on) pal.secondary else pal.border,
                chDp = 10f,
                strokeDp = if (on) 1.8f else 1f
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
