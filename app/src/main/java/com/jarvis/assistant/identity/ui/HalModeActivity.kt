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
import kotlinx.coroutines.launch

/**
 * HAL Mode — Monolithic Optical Logic Chamber.
 * Extreme architectural symmetry, pure obsidian stillness, hairline 1px graphite borders,
 * centered 256dp fisheye optical lens dome, quiet 3-row Cadence selector, and restrained crimson border CTA.
 */
class HalModeActivity : AppCompatActivity(), JarvisOwnsTheme {

    private val identityId = AIIdentityId.HAL
    private val pal by lazy { AIIdentityRegistry.palette(identityId) }
    private lateinit var heroHud: IdentityHudView
    private lateinit var statusLine: TextView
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
        val (host, tiltL) = ModeUiPrimitives.wrapParallaxBackdrop(this, identityId, buildScreen(), maxShiftDp = 12f)
        backdropTiltListener = tiltL
        setContentView(host)
        refresh()
        ModeUiPrimitives.staggerIn3D(revealList, baseDelayMs = 40L, stepMs = 66L, offsetY = 18f, tiltDeg = 8f)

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

    private fun hairline(fill: Int, stroke: Int, radiusDp: Float = 4f) =
        ModeUiPrimitives.roundedCard(this, fill, stroke, radiusDp, 1f)

    private fun buildScreen(): View {
        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            col.setPadding(dp(26), bars.top + dp(16), dp(26), bars.bottom + dp(46))
            insets
        }
        scroll.addView(col)

        // Quiet minimal header
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(ModeUiPrimitives.backButton(this, pal, 24f), LinearLayout.LayoutParams(dp(48), dp(48)))
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        btnDefault = ModeUiPrimitives.text(this, "DEFAULT", 10f, pal.textSecondary, JarvisFonts.mono, 0.22f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = hairline(pal.background, pal.border, 2f)
            setOnClickListener {
                AIIdentityManager.setDefaultIdentity(this@HalModeActivity, identityId)
                Toast.makeText(this@HalModeActivity, "HAL set as default console", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        top.addView(btnDefault)
        col.addView(top, LinearLayout.LayoutParams(-1, -2))
        revealList += top

        // Centered Monolithic Optical Core
        val opticalCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(22), 0, dp(8))
        }
        opticalCol.addView(ModeUiPrimitives.text(this, "H  A  L", 28f, pal.textPrimary, JarvisFonts.mono, 0.42f))
        opticalCol.addView(ModeUiPrimitives.text(this, "OPTICAL LOGIC CONSOLE", 9.5f, pal.textSecondary, JarvisFonts.mono, 0.28f).apply {
            setPadding(0, dp(6), 0, dp(16))
        })
        val cfg = AIIdentityManager.hudSettings(this)
        heroHud = IdentityHudView(this).apply {
            configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
            setIdentity(identityId, playActivation = cfg.activationEffectsEnabled)
            setInteractive3D(enabled = true, enableMotionTilt = true, preserveLongClick = false)
        }
        opticalCol.addView(heroHud, LinearLayout.LayoutParams(dp(256), dp(256)))
        opticalCol.addView(ModeUiPrimitives.text(this, "TOUCH OPTICS TO INSPECT", 8.5f, pal.muted, JarvisFonts.mono, 0.22f).apply {
            setPadding(0, dp(4), 0, dp(2))
        })
        statusLine = ModeUiPrimitives.text(this, "", 10.5f, pal.primary, JarvisFonts.mono, 0.26f).apply {
            setPadding(0, dp(10), 0, dp(6))
        }
        opticalCol.addView(statusLine)
        opticalCol.addView(ModeUiPrimitives.buildStatePreviewBar(this, pal, heroHud, chipRadiusDp = 2f))
        col.addView(opticalCol, LinearLayout.LayoutParams(-1, -2))
        revealList += opticalCol

        // Minimalist crimson-bordered engage control
        ctaBtn = ModeUiPrimitives.text(this, "ENGAGE CONSOLE", 12.5f, pal.textPrimary, JarvisFonts.mono, 0.26f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(54)
            background = hairline(ColorUtils.setAlphaComponent(pal.primary, 36), pal.primary, 2f)
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                heroHud.applyKineticImpulse(-0.9f, 1.4f, 0f, 0f, 0.85f)
                ModeUiPrimitives.activateIdentity(this@HalModeActivity, identityId)
                refresh()
            }
        }
        ModeUiPrimitives.attach3DTilt(this, ctaBtn, pal.primary, 2f, maxTiltDeg = 4.5f, liftDp = 8f, applyRipple = false)
        col.addView(ctaBtn, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(20) })
        revealList += ctaBtn

        // Clean symmetrical divider
        col.addView(View(this).apply { setBackgroundColor(pal.border) }, LinearLayout.LayoutParams(dp(64), dp(1)).apply { topMargin = dp(32) })

        // Quiet 3-row Operational Cadence selector
        col.addView(ModeUiPrimitives.text(this, "OPERATIONAL CADENCE", 9.5f, pal.textSecondary, JarvisFonts.mono, 0.28f).apply {
            setPadding(0, dp(16), 0, dp(14))
        })
        ModeTraitCatalog.optionsFor(identityId).forEach { opt ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                minimumHeight = dp(68)
                setPadding(dp(18), dp(14), dp(18), dp(14))
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    AIIdentityManager.setModeTraitKey(this@HalModeActivity, identityId, opt.key)
                    heroHud.applyKineticImpulse(-0.7f, 1.1f, 0f, 0f, 0.7f)
                    refreshTraits()
                }
            }
            val titleTv = ModeUiPrimitives.text(this, opt.title.uppercase(), 12f, pal.textPrimary, JarvisFonts.mono, 0.22f)
            row.addView(titleTv)
            row.addView(ModeUiPrimitives.text(this, opt.subtitle, 11.5f, pal.textSecondary, JarvisFonts.roundRegular).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(5), 0, 0)
            })
            ModeUiPrimitives.attach3DTilt(this, row, pal.primary, 2f, maxTiltDeg = 4.5f, liftDp = 6f, applyRipple = false)
            traitBoxes[opt.key] = row to titleTv
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            revealList += row
        }

        // Restrained Audio Console
        col.addView(ModeUiPrimitives.text(this, "AUDIO CHANNEL", 9.5f, pal.textSecondary, JarvisFonts.mono, 0.28f).apply {
            setPadding(0, dp(26), 0, dp(12))
        })
        val voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = hairline(ColorUtils.setAlphaComponent(pal.surface, 224), pal.border, 2f)
        }
        voiceCtrl = ModeUiPrimitives.VoiceControlController(this, identityId, pal, heroHud)
        voiceCard.addView(voiceCtrl.build(containerRadiusDp = 2f, rowRadiusDp = 2f))
        col.addView(voiceCard, LinearLayout.LayoutParams(-1, -2))
        revealList += voiceCard

        return scroll
    }

    private fun refresh() {
        val active = AIIdentityManager.currentId(this) == identityId
        val isDefault = AIIdentityManager.defaultIdentity(this) == identityId
        statusLine.text = if (active) "NOMINAL  ·  ACTIVE" else "STANDBY  ·  QUIET"
        ctaBtn.text = if (active) "CONSOLE ACTIVE" else "ENGAGE CONSOLE"
        btnDefault.text = if (isDefault) "DEF ✓" else "DEFAULT"
        refreshTraits()
        if (::voiceCtrl.isInitialized) voiceCtrl.refresh()
    }

    private fun refreshTraits() {
        val selected = AIIdentityManager.modeTraitKey(this, identityId)
        traitBoxes.forEach { (key, pair) ->
            val on = key == selected
            pair.first.background = hairline(
                fill = if (on) ColorUtils.setAlphaComponent(pal.cardBg, 240) else pal.background,
                stroke = if (on) pal.primary else pal.border,
                radiusDp = 2f
            )
            pair.second.setTextColor(if (on) pal.accent else pal.textSecondary)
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
