package com.jarvis.assistant.identity.ui

import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.HorizontalScrollView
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
 * FRIDAY Mode — Fluid Liquid-Glass Studio.
 * Violet/cyan/lavender aurora backdrop, ultra-rounded 32dp translucent glass cards, horizontal
 * pill vibe selector, AGSL liquid-glass centerpiece, and glowing silk-gradient CTA.
 */
class FridayModeActivity : AppCompatActivity(), JarvisOwnsTheme {

    private val identityId = AIIdentityId.FRIDAY
    private val pal by lazy { AIIdentityRegistry.palette(identityId) }
    private lateinit var heroHud: IdentityHudView
    private lateinit var vibeCaption: TextView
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
        val (host, tiltL) = ModeUiPrimitives.wrapParallaxBackdrop(this, identityId, buildScreen())
        backdropTiltListener = tiltL
        setContentView(host)
        refresh()
        ModeUiPrimitives.staggerIn3D(revealList, baseDelayMs = 25L, stepMs = 48L, offsetY = 36f, tiltDeg = 20f)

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

    private fun silkGradient(radiusDp: Float = 36f): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(pal.primary, pal.secondary)
        ).apply {
            cornerRadius = ModeUiPrimitives.dpf(this@FridayModeActivity, radiusDp)
            setStroke(dp(1), ColorUtils.setAlphaComponent(pal.accent, 180))
        }

    private fun glassCard(radiusDp: Float = 32f, fillAlpha: Int = 188, strokeColor: Int = pal.border): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ColorUtils.setAlphaComponent(pal.cardBg, fillAlpha),
                ColorUtils.setAlphaComponent(pal.surface, (fillAlpha * 0.88f).toInt())
            )
        ).apply {
            cornerRadius = ModeUiPrimitives.dpf(this@FridayModeActivity, radiusDp)
            setStroke(dp(1), strokeColor)
        }

    private fun buildScreen(): View {
        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            col.setPadding(dp(18), bars.top + dp(12), dp(18), bars.bottom + dp(38))
            insets
        }
        scroll.addView(col)

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(ModeUiPrimitives.backButton(this, pal, 24f), LinearLayout.LayoutParams(dp(48), dp(48)))
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titleCol.addView(ModeUiPrimitives.text(this, "Friday", 28f, pal.textPrimary, JarvisFonts.displayBold, 0.02f))
        titleCol.addView(ModeUiPrimitives.text(this, "FLUID LIQUID-GLASS ALLY", 10f, pal.secondary, JarvisFonts.roundSemibold, 0.16f))
        top.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        btnDefault = ModeUiPrimitives.text(this, "Default", 12f, pal.accent, JarvisFonts.roundSemibold).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = glassCard(24f, 180, pal.border)
            setOnClickListener {
                AIIdentityManager.setDefaultIdentity(this@FridayModeActivity, identityId)
                Toast.makeText(this@FridayModeActivity, "Friday set as default mode", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        ModeUiPrimitives.springPress(btnDefault)
        top.addView(btnDefault)
        col.addView(top)
        revealList += top

        // Floating translucent liquid-glass orb pavilion
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(18), dp(16), dp(18))
            background = glassCard(34f, 175, ColorUtils.setAlphaComponent(pal.accent, 130))
        }
        ModeUiPrimitives.lift(this, hero, 10f, ColorUtils.setAlphaComponent(pal.primary, 110))
        val cfg = AIIdentityManager.hudSettings(this)
        heroHud = IdentityHudView(this).apply {
            configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
            setIdentity(identityId, playActivation = cfg.activationEffectsEnabled)
            setInteractive3D(enabled = true, enableMotionTilt = true, preserveLongClick = false)
        }
        hero.addView(heroHud, LinearLayout.LayoutParams(dp(250), dp(250)))
        hero.addView(ModeUiPrimitives.text(this, "SWIRL GLASS 3D · TAP FOR RIPPLE", 9f, pal.muted, JarvisFonts.roundBold, 0.14f).apply {
            setPadding(0, dp(2), 0, dp(2))
        })
        hero.addView(ModeUiPrimitives.buildStatePreviewBar(this, pal, heroHud, chipRadiusDp = 22f))
        vibeCaption = ModeUiPrimitives.text(this, "", 13f, pal.textSecondary, JarvisFonts.roundMedium).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(10), dp(10), 0)
        }
        hero.addView(vibeCaption)
        col.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        revealList += hero

        // Silk violet-cyan gradient call pill
        val cta = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(58)
            background = silkGradient(36f)
            setOnClickListener {
                it.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
                heroHud.applyKineticImpulse(-2.2f, 3.4f, 0f, 0f, 1.15f)
                ModeUiPrimitives.activateIdentity(this@FridayModeActivity, identityId)
                refresh()
            }
        }
        ctaTitle = ModeUiPrimitives.text(this, "✦  Bring Friday Online", 16f, pal.background, JarvisFonts.roundBold, 0.04f)
        cta.addView(ctaTitle)
        ModeUiPrimitives.attach3DTilt(this, cta, pal.textPrimary, 36f, maxTiltDeg = 8f, liftDp = 14f, applyRipple = true)
        ModeUiPrimitives.lift(this, cta, 10f, ColorUtils.setAlphaComponent(pal.secondary, 120))
        col.addView(cta, LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(16) })
        revealList += cta

        // Horizontal pill-carousel Conversation Vibe selector (unique to FRIDAY!)
        col.addView(ModeUiPrimitives.text(this, "CONVERSATION VIBE", 11f, pal.accent, JarvisFonts.roundBold, 0.16f).apply {
            setPadding(dp(6), dp(26), 0, dp(10))
        })
        val hScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val hRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ModeTraitCatalog.optionsFor(identityId).forEach { opt ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                minimumWidth = dp(168)
                minimumHeight = dp(104)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    AIIdentityManager.setModeTraitKey(this@FridayModeActivity, identityId, opt.key)
                    heroHud.applyKineticImpulse(-1.6f, 2.8f, 0f, 0f, 0.95f)
                    refreshTraits()
                }
            }
            val titleTv = ModeUiPrimitives.text(this, "${opt.glyph}  ${opt.title}", 14f, pal.textPrimary, JarvisFonts.roundBold)
            card.addView(titleTv)
            card.addView(ModeUiPrimitives.text(this, opt.subtitle, 11.5f, pal.textSecondary, JarvisFonts.roundRegular).apply {
                setPadding(0, dp(6), 0, 0)
            })
            ModeUiPrimitives.attach3DTilt(this, card, pal.accent, 28f, maxTiltDeg = 11f, liftDp = 12f, applyRipple = true)
            traitBoxes[opt.key] = card to titleTv
            hRow.addView(card, LinearLayout.LayoutParams(dp(178), -2).apply { marginEnd = dp(10) })
        }
        hScroll.addView(hRow)
        col.addView(hScroll)
        revealList += hScroll

        // Translucent Glass Voice Studio
        col.addView(ModeUiPrimitives.text(this, "HER VOICE  ·  IRISH-ENGLISH CADENCE", 11f, pal.secondary, JarvisFonts.roundBold, 0.14f).apply {
            setPadding(dp(6), dp(26), 0, dp(10))
        })
        val voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = glassCard(30f, 196, ColorUtils.setAlphaComponent(pal.secondary, 110))
        }
        voiceCtrl = ModeUiPrimitives.VoiceControlController(this, identityId, pal, heroHud)
        voiceCard.addView(voiceCtrl.build(containerRadiusDp = 28f, rowRadiusDp = 18f))
        col.addView(voiceCard)
        revealList += voiceCard

        return scroll
    }

    private fun refresh() {
        val active = AIIdentityManager.currentId(this) == identityId
        val isDefault = AIIdentityManager.defaultIdentity(this) == identityId
        vibeCaption.text = if (active) "Live & right here with you." else "Quick-thinking, grounded, ready whenever you call."
        ctaTitle.text = if (active) "✦  Friday Is Listening" else "✦  Bring Friday Online"
        btnDefault.text = if (isDefault) "Default ✓" else "Default"
        refreshTraits()
        if (::voiceCtrl.isInitialized) voiceCtrl.refresh()
    }

    private fun refreshTraits() {
        val selected = AIIdentityManager.modeTraitKey(this, identityId)
        traitBoxes.forEach { (key, pair) ->
            val on = key == selected
            pair.first.background = glassCard(
                radiusDp = 28f,
                fillAlpha = if (on) 225 else 160,
                strokeColor = if (on) pal.secondary else pal.border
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
