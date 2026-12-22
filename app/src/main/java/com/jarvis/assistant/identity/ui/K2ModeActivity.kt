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
 * K2 Mode — Industrial Servo Bulkhead Bay.
 * Riveted gunmetal chassis plates (corner bolts on every card!), stencil monospace telemetry,
 * meshing toothed gear-train centerpiece, 3-step physical detent Candor rack, and furnace-amber switchbar.
 */
class K2ModeActivity : AppCompatActivity(), JarvisOwnsTheme {

    private val identityId = AIIdentityId.K2
    private val pal by lazy { AIIdentityRegistry.palette(identityId) }
    private lateinit var heroHud: IdentityHudView
    private lateinit var unitReadout: TextView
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
        ModeUiPrimitives.staggerIn3D(revealList, baseDelayMs = 20L, stepMs = 42L, offsetY = 24f, tiltDeg = 12f)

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

    private fun plate(fill: Int, stroke: Int, bolt: Int = pal.primary, radiusDp: Float = 8f, strokeDp: Float = 1.4f) =
        ModeUiPrimitives.RivetCardDrawable(
            fill = fill,
            stroke = stroke,
            boltColor = bolt,
            radiusPx = ModeUiPrimitives.dpf(this, radiusDp),
            strokePx = ModeUiPrimitives.dpf(this, strokeDp),
            insetPx = ModeUiPrimitives.dpf(this, 10f)
        )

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
        top.addView(ModeUiPrimitives.backButton(this, pal, 8f), LinearLayout.LayoutParams(dp(48), dp(48)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        titles.addView(ModeUiPrimitives.text(this, "UNIT K2", 24f, pal.textPrimary, JarvisFonts.monoBold, 0.16f))
        titles.addView(ModeUiPrimitives.text(this, "CHASSIS // SERVO-DETENT", 10f, pal.primary, JarvisFonts.mono, 0.16f))
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        btnDefault = ModeUiPrimitives.text(this, "SET DEF", 10.5f, pal.primary, JarvisFonts.monoBold, 0.10f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = plate(pal.surface, pal.border, pal.primary, 8f)
            setOnClickListener {
                AIIdentityManager.setDefaultIdentity(this@K2ModeActivity, identityId)
                Toast.makeText(this@K2ModeActivity, "K2 assigned as default unit", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        ModeUiPrimitives.springPress(btnDefault)
        top.addView(btnDefault)
        col.addView(top)
        revealList += top

        // Riveted Industrial Servo Bay
        val bay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(18), dp(16), dp(16))
            background = plate(ColorUtils.setAlphaComponent(pal.cardBg, 236), pal.accent, pal.primary, 10f, 1.6f)
        }
        unitReadout = ModeUiPrimitives.text(this, "", 10.5f, pal.primary, JarvisFonts.monoBold, 0.16f)
        bay.addView(unitReadout)
        val cfg = AIIdentityManager.hudSettings(this)
        heroHud = IdentityHudView(this).apply {
            configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
            setIdentity(identityId, playActivation = cfg.activationEffectsEnabled)
            setInteractive3D(enabled = true, enableMotionTilt = true, preserveLongClick = false)
        }
        bay.addView(heroHud, LinearLayout.LayoutParams(dp(250), dp(250)).apply { topMargin = dp(6) })
        bay.addView(ModeUiPrimitives.text(this, "TURN GYRO 3D · TAP DETENT IMPULSE", 9f, pal.muted, JarvisFonts.monoBold, 0.14f).apply {
            setPadding(0, dp(2), 0, dp(2))
        })
        bay.addView(ModeUiPrimitives.buildStatePreviewBar(this, pal, heroHud, chipRadiusDp = 6f))
        col.addView(bay, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        revealList += bay

        // Industrial Switchbar CTA
        ctaBtn = ModeUiPrimitives.text(this, "■  BOOT K2 UNIT  ■", 15f, pal.background, JarvisFonts.monoBold, 0.14f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(56)
            background = plate(pal.primary, pal.secondary, pal.background, 8f, 1.6f)
            setOnClickListener {
                it.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
                heroHud.applyKineticImpulse(-1.6f, 2.8f, 0f, 0f, 1.15f)
                ModeUiPrimitives.activateIdentity(this@K2ModeActivity, identityId)
                refresh()
            }
        }
        ModeUiPrimitives.attach3DTilt(this, ctaBtn, pal.secondary, 8f, maxTiltDeg = 6.5f, liftDp = 12f, applyRipple = false)
        col.addView(ctaBtn, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(14) })
        revealList += ctaBtn

        // 3-step Mechanical Candor / Dryness detent rack (unique vertical stacked plates!)
        col.addView(ModeUiPrimitives.text(this, "[01]  CANDOR & DRYNESS DETENT", 10.5f, pal.primary, JarvisFonts.monoBold, 0.16f).apply {
            setPadding(dp(4), dp(24), 0, dp(10))
        })
        ModeTraitCatalog.optionsFor(identityId).forEach { opt ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(74)
                setPadding(dp(18), dp(14), dp(18), dp(14))
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    AIIdentityManager.setModeTraitKey(this@K2ModeActivity, identityId, opt.key)
                    heroHud.applyKineticImpulse(-1.2f, 2.0f, 0f, 0f, 0.85f)
                    refreshTraits()
                }
            }
            val glyphTv = ModeUiPrimitives.text(this, opt.glyph, 22f, pal.primary, JarvisFonts.monoBold).apply {
                setPadding(0, 0, dp(14), 0)
            }
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val titleTv = ModeUiPrimitives.text(this, opt.title.uppercase(), 13f, pal.textPrimary, JarvisFonts.monoBold, 0.12f)
            copy.addView(titleTv)
            copy.addView(ModeUiPrimitives.text(this, opt.subtitle, 11.5f, pal.textSecondary, JarvisFonts.roundRegular).apply {
                setPadding(0, dp(4), 0, 0)
            })
            row.addView(glyphTv)
            row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            ModeUiPrimitives.attach3DTilt(this, row, pal.primary, 8f, maxTiltDeg = 7.5f, liftDp = 10f, applyRipple = false)
            traitBoxes[opt.key] = row to titleTv
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            revealList += row
        }

        // Riveted Acoustic Calibration Rack
        col.addView(ModeUiPrimitives.text(this, "[02]  ACOUSTIC OUTPUT RACK", 10.5f, pal.primary, JarvisFonts.monoBold, 0.16f).apply {
            setPadding(dp(4), dp(20), 0, dp(10))
        })
        val voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = plate(ColorUtils.setAlphaComponent(pal.cardBg, 236), pal.border, pal.primary, 10f, 1.3f)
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
        unitReadout.text = if (active) "STATUS: SERVOS ENGAGED  ·  DRY: NOMINAL" else "STATUS: POWERED STANDBY  ·  AWAITING ORDER"
        ctaBtn.text = if (active) "■  K2 UNIT ONLINE  ■" else "■  BOOT K2 UNIT  ■"
        btnDefault.text = if (isDefault) "DEF ✓" else "SET DEF"
        refreshTraits()
        if (::voiceCtrl.isInitialized) voiceCtrl.refresh()
    }

    private fun refreshTraits() {
        val selected = AIIdentityManager.modeTraitKey(this, identityId)
        traitBoxes.forEach { (key, pair) ->
            val on = key == selected
            pair.first.background = plate(
                fill = if (on) ColorUtils.blendARGB(pal.cardBg, pal.primary, 0.24f) else ColorUtils.setAlphaComponent(pal.surface, 226),
                stroke = if (on) pal.primary else pal.border,
                bolt = if (on) pal.secondary else pal.muted,
                radiusDp = 8f,
                strokeDp = if (on) 1.8f else 1.2f
            )
            pair.second.setTextColor(if (on) pal.primary else pal.textPrimary)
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
