package com.jarvis.assistant.identity.ui

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.R
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIIdentityRegistry
import com.jarvis.assistant.identity.AIVoiceManager
import com.jarvis.assistant.identity.AnimationIntensity
import com.jarvis.assistant.identity.HudQuality
import com.jarvis.assistant.identity.hud.IdentityHudView
import com.jarvis.assistant.ui.kyraa.KyraaModeActivity
import com.jarvis.assistant.ui.ultron.UltronModeActivity
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

/**
 * Single unified Modes hub launched from the ONE "Modes" tile on the Home Screen.
 *
 * Displays all 10 AI identities (JARVIS, ULTRON, KYRAA, VISION, EDITH, ARES, FRIDAY, K2, HAL, VENOM)
 * with live animated HUD previews. Tapping any card launches that mode's own dedicated, bespoke
 * full-screen Activity (preserving UltronModeActivity and KyraaModeActivity intact).
 * Long-pressing any card switches to that mode immediately with its full-screen transition overlay.
 *
 * Zero static hex color literals: dynamically synchronized with the active app theme via ThemeManager.
 */
class ModesActivity : AppCompatActivity() {

    companion object {
        fun open(context: Context) {
            context.startActivity(Intent(context, ModesActivity::class.java))
        }

        /** Launches the dedicated, bespoke full-screen Mode Activity for any of the 10 identities. */
        fun openModeScreen(context: Context, id: AIIdentityId) {
            val targetClass: Class<out AppCompatActivity> = when (id) {
                AIIdentityId.JARVIS -> JarvisModeActivity::class.java
                AIIdentityId.ULTRON -> UltronModeActivity::class.java
                AIIdentityId.KYRAA -> KyraaModeActivity::class.java
                AIIdentityId.VISION -> VisionModeActivity::class.java
                AIIdentityId.EDITH -> EdithModeActivity::class.java
                AIIdentityId.ARES -> AresModeActivity::class.java
                AIIdentityId.FRIDAY -> FridayModeActivity::class.java
                AIIdentityId.K2 -> K2ModeActivity::class.java
                AIIdentityId.HAL -> HalModeActivity::class.java
                AIIdentityId.VENOM -> VenomModeActivity::class.java
            }
            context.startActivity(Intent(context, targetClass))
        }
    }

    private lateinit var rootScroll: ScrollView
    private lateinit var backBtn: android.widget.ImageView
    private lateinit var titleTv: TextView
    private lateinit var subtitleTv: TextView
    private lateinit var spotlightActiveTv: TextView
    private lateinit var sectionModesTv: TextView
    private lateinit var sectionHudTv: TextView
    private lateinit var perfCard: LinearLayout
    private lateinit var qualityLabelTv: TextView
    private lateinit var intensityLabelTv: TextView
    private lateinit var spotlightCard: LinearLayout
    private lateinit var spotlightHud: IdentityHudView
    private lateinit var spotlightName: TextView
    private lateinit var spotlightMeta: TextView
    private lateinit var spotlightOpenBtn: TextView

    private val cardViews = LinkedHashMap<AIIdentityId, LinearLayout>()
    private val cardHuds = LinkedHashMap<AIIdentityId, IdentityHudView>()
    private val cardBadges = LinkedHashMap<AIIdentityId, TextView>()
    private val qualityChips = LinkedHashMap<HudQuality, TextView>()
    private val intensityChips = LinkedHashMap<AnimationIntensity, TextView>()
    private lateinit var switchAudioReactive: SwitchCompat
    private lateinit var switchActivationFx: SwitchCompat
    private lateinit var switchDeactivationFx: SwitchCompat
    private val revealList = ArrayList<View>()
    private var suppress = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        AIIdentityManager.ensureLoaded(this)
        setContentView(buildScreen())
        refreshAll()
        ModeUiPrimitives.staggerIn3D(revealList, baseDelayMs = 20L, stepMs = 34L, offsetY = 38f, tiltDeg = 20f)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { AIIdentityManager.activeIdentity.collect { refreshSpotlightAndCards() } }
                launch { AIIdentityManager.hudSettings.collect { refreshHudStrip() } }
                launch { ThemeManager.themeChanges.collect { refreshAll() } }
            }
        }
    }

    private fun themeFallbackBg(): Int = ThemeManager.getThemeBgColor(
        try { com.jarvis.assistant.persona.PersonaMode.effectiveThemeKey(this) } catch (_: Throwable) { "dark" },
        null
    )
    private fun bgColor(): Int = ThemeManager.resolveAttrColor(this, R.attr.themeBg, themeFallbackBg())
    private fun cardBgColor(): Int = ThemeManager.resolveAttrColor(this, R.attr.themeCardBg, themeFallbackBg())
    private fun borderColor(): Int = ThemeManager.resolveAttrColor(this, R.attr.themeCardBorder, ThemeManager.getThemeAccentColor())
    private fun textPrimary(): Int = ThemeManager.resolveAttrColor(this, R.attr.themeTextPrimary, ThemeManager.getThemeAccentColor())
    private fun textSecondary(): Int = ThemeManager.resolveAttrColor(this, R.attr.themeTextSecondary, ThemeManager.getThemeSecondaryColor())
    private fun accent(): Int = ThemeManager.getThemeAccentColor()

    private fun buildScreen(): View {
        rootScroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(bgColor())
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(rootScroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            col.setPadding(dp(16), bars.top + dp(12), dp(16), bars.bottom + dp(34))
            insets
        }
        rootScroll.addView(col)

        // Header
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val backPal = AIIdentityRegistry.palette(AIIdentityManager.currentId(this))
        backBtn = ModeUiPrimitives.backButton(this, backPal, 18f).apply {
            background = ModeUiPrimitives.roundedCard(this@ModesActivity, cardBgColor(), borderColor(), 18f)
            imageTintList = android.content.res.ColorStateList.valueOf(textPrimary())
        }
        top.addView(backBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titleTv = ModeUiPrimitives.text(this, "MODES", 24f, textPrimary(), JarvisFonts.hudBold, 0.16f)
        subtitleTv = ModeUiPrimitives.text(this, "10 bespoke AI intelligences · tap to enter", 11.5f, textSecondary(), JarvisFonts.roundRegular).apply {
            setPadding(0, dp(3), 0, 0)
        }
        titles.addView(titleTv)
        titles.addView(subtitleTv)
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(top)
        revealList += top

        // Active Mode Spotlight Hero Banner
        spotlightCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(16), dp(14))
        }
        val cfg = AIIdentityManager.hudSettings(this)
        spotlightHud = IdentityHudView(this).apply {
            configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
            setIdentity(AIIdentityManager.currentId(this@ModesActivity), playActivation = true)
            setInteractive3D(enabled = true, enableMotionTilt = true, preserveLongClick = false)
        }
        spotlightCard.addView(spotlightHud, LinearLayout.LayoutParams(dp(98), dp(98)))
        val spotCopy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(10), 0) }
        spotlightActiveTv = ModeUiPrimitives.text(this, "ACTIVE · 3D INTERACTIVE", 9.5f, accent(), JarvisFonts.monoBold, 0.16f)
        spotCopy.addView(spotlightActiveTv)
        spotlightName = ModeUiPrimitives.text(this, "", 20f, textPrimary(), JarvisFonts.hudBold, 0.10f).apply {
            setPadding(0, dp(3), 0, 0)
        }
        spotlightMeta = ModeUiPrimitives.text(this, "", 11.5f, textSecondary(), JarvisFonts.roundRegular).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        }
        spotCopy.addView(spotlightName); spotCopy.addView(spotlightMeta)
        spotlightCard.addView(spotCopy, LinearLayout.LayoutParams(0, -2, 1f))
        spotlightOpenBtn = ModeUiPrimitives.text(this, "OPEN", 11f, bgColor(), JarvisFonts.monoBold, 0.10f).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener { openModeScreen(this@ModesActivity, AIIdentityManager.currentId(this@ModesActivity)) }
        }
        ModeUiPrimitives.attach3DTilt(this, spotlightOpenBtn, textPrimary(), 22f, maxTiltDeg = 7f, liftDp = 8f, applyRipple = true)
        ModeUiPrimitives.attach3DTilt(this, spotlightCard, accent(), 26f, maxTiltDeg = 5.5f, liftDp = 12f, applyRipple = false)
        spotlightCard.addView(spotlightOpenBtn)
        col.addView(spotlightCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        revealList += spotlightCard

        // 2-Column Responsive Showcase Grid of All 10 Modes
        sectionModesTv = ModeUiPrimitives.text(this, "ALL MODES  ·  HOLD TO QUICK-SWITCH", 10.5f, textSecondary(), JarvisFonts.monoBold, 0.14f).apply {
            setPadding(dp(4), dp(22), 0, dp(10))
        }
        col.addView(sectionModesTv)
        val grid = GridLayout(this).apply { columnCount = 2 }
        AIIdentityId.ALL.forEach { id ->
            val profile = AIIdentityRegistry.get(id)
            val p = profile.palette
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(10), dp(12), dp(10), dp(12))
                minimumHeight = dp(168)
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    openModeScreen(this@ModesActivity, id)
                }
                setOnLongClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    ModeUiPrimitives.activateIdentity(this@ModesActivity, id)
                    spotlightHud.applyKineticImpulse(-2.2f, 3.6f, 0f, 0f, 1.2f)
                    refreshSpotlightAndCards()
                    true
                }
            }
            val badgeRow = LinearLayout(this).apply { gravity = Gravity.END }
            val badgeTv = ModeUiPrimitives.text(this, "", 8.5f, p.textPrimary, JarvisFonts.monoBold, 0.10f).apply {
                setPadding(dp(7), dp(3), dp(7), dp(3))
            }
            badgeRow.addView(badgeTv)
            card.addView(badgeRow, LinearLayout.LayoutParams(-1, -2))
            cardBadges[id] = badgeTv

            val miniHud = IdentityHudView(this).apply {
                configure(HudQuality.PERFORMANCE, cfg.intensity, audioReactiveEnabled = false, preview = true)
                setIdentity(id, playActivation = false)
            }
            card.addView(miniHud, LinearLayout.LayoutParams(dp(76), dp(76)).apply { topMargin = dp(2) })
            cardHuds[id] = miniHud

            card.addView(ModeUiPrimitives.text(this, profile.displayName, 14f, p.textPrimary, JarvisFonts.hudBold, 0.12f).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(8), 0, 0)
            })
            card.addView(ModeUiPrimitives.text(this, profile.roleTitle, 10.5f, p.textSecondary, JarvisFonts.roundRegular).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            })
            card.addView(ModeUiPrimitives.text(this, "Voice: ${profile.voiceProfile.defaultGeminiVoice}", 9.5f, p.primary, JarvisFonts.monoBold).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(5), 0, 0)
            })
            ModeUiPrimitives.attach3DTilt(this, card, p.primary, 22f, maxTiltDeg = 10.5f, liftDp = 14f, applyRipple = true)
            cardViews[id] = card
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply {
                width = 0
                setMargins(dp(5), dp(6), dp(5), dp(6))
            }
            grid.addView(card, lp)
            revealList += card
        }
        col.addView(grid)

        // Global HUD Performance & Motion Strip (lives inside Modes hub, NOT Settings!)
        sectionHudTv = ModeUiPrimitives.text(this, "HUD ENGINE & MOTION", 10.5f, textSecondary(), JarvisFonts.monoBold, 0.14f).apply {
            setPadding(dp(4), dp(24), 0, dp(10))
        }
        col.addView(sectionHudTv)
        perfCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = ModeUiPrimitives.roundedCard(this@ModesActivity, cardBgColor(), borderColor(), 22f)
        }
        qualityLabelTv = ModeUiPrimitives.text(this, "Rendering Quality (OPPO K10 4G tuned)", 12f, textSecondary(), JarvisFonts.roundMedium)
        perfCard.addView(qualityLabelTv)
        val qRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        HudQuality.entries.forEach { q ->
            val chip = ModeUiPrimitives.text(this, q.name, 10.5f, textPrimary(), JarvisFonts.monoBold).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener {
                    AIIdentityManager.updateHudSettings(this@ModesActivity, AIIdentityManager.hudSettings(this@ModesActivity).copy(quality = q))
                }
            }
            qualityChips[q] = chip
            qRow.addView(chip, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        }
        perfCard.addView(qRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(12) })

        intensityLabelTv = ModeUiPrimitives.text(this, "Animation Intensity", 12f, textSecondary(), JarvisFonts.roundMedium)
        perfCard.addView(intensityLabelTv)
        val iRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        AnimationIntensity.entries.forEach { intensity ->
            val chip = ModeUiPrimitives.text(this, intensity.label.uppercase(), 10.5f, textPrimary(), JarvisFonts.monoBold).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener {
                    AIIdentityManager.updateHudSettings(this@ModesActivity, AIIdentityManager.hudSettings(this@ModesActivity).copy(intensity = intensity))
                }
            }
            intensityChips[intensity] = chip
            iRow.addView(chip, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        }
        perfCard.addView(iRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(8) })

        switchAudioReactive = SwitchCompat(this).apply {
            text = "Audio-Reactive Visualizer"
            minimumHeight = dp(48)
            setOnCheckedChangeListener { _, checked ->
                if (!suppress) AIIdentityManager.updateHudSettings(this@ModesActivity, AIIdentityManager.hudSettings(this@ModesActivity).copy(audioReactiveEnabled = checked))
            }
        }
        switchActivationFx = SwitchCompat(this).apply {
            text = "Activation Transitions"
            minimumHeight = dp(48)
            setOnCheckedChangeListener { _, checked ->
                if (!suppress) AIIdentityManager.updateHudSettings(this@ModesActivity, AIIdentityManager.hudSettings(this@ModesActivity).copy(activationEffectsEnabled = checked))
            }
        }
        switchDeactivationFx = SwitchCompat(this).apply {
            text = "Deactivation Dissolution"
            minimumHeight = dp(48)
            setOnCheckedChangeListener { _, checked ->
                if (!suppress) AIIdentityManager.updateHudSettings(this@ModesActivity, AIIdentityManager.hudSettings(this@ModesActivity).copy(deactivationEffectsEnabled = checked))
            }
        }
        for (sw in listOf(switchAudioReactive, switchActivationFx, switchDeactivationFx)) {
            perfCard.addView(sw, LinearLayout.LayoutParams(-1, dp(48)))
        }
        col.addView(perfCard)
        revealList += perfCard

        return rootScroll
    }

    private fun refreshAll() {
        val bg = bgColor()
        val cardBg = cardBgColor()
        val border = borderColor()
        val txtP = textPrimary()
        val txtS = textSecondary()
        rootScroll.setBackgroundColor(bg)
        backBtn.background = ModeUiPrimitives.roundedCard(this, cardBg, border, 18f)
        backBtn.imageTintList = android.content.res.ColorStateList.valueOf(txtP)
        titleTv.setTextColor(txtP)
        subtitleTv.setTextColor(txtS)
        spotlightActiveTv.setTextColor(accent())
        sectionModesTv.setTextColor(txtS)
        sectionHudTv.setTextColor(txtS)
        perfCard.background = ModeUiPrimitives.roundedCard(this, cardBg, border, 22f)
        qualityLabelTv.setTextColor(txtS)
        intensityLabelTv.setTextColor(txtS)
        refreshSpotlightAndCards()
        refreshHudStrip()
    }

    private fun refreshSpotlightAndCards() {
        val activeId = AIIdentityManager.currentId(this)
        val defaultId = AIIdentityManager.defaultIdentity(this)
        val activeProfile = AIIdentityRegistry.get(activeId)
        val ap = activeProfile.palette

        spotlightCard.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(ColorUtils.blendARGB(ap.cardBg, ap.primary, 0.14f), ap.background)
        ).apply {
            cornerRadius = ModeUiPrimitives.dpf(this@ModesActivity, 26f)
            setStroke(dp(1), ap.primary)
        }
        spotlightHud.setIdentity(activeId, playActivation = false)
        spotlightName.text = activeProfile.displayName
        spotlightName.setTextColor(ap.textPrimary)
        spotlightMeta.text = "${activeProfile.roleTitle} · ${AIVoiceManager.resolveGeminiVoiceName(this, activeId)}"
        spotlightMeta.setTextColor(ap.textSecondary)
        spotlightOpenBtn.background = ModeUiPrimitives.roundedCard(this, ap.primary, ap.secondary, 22f)
        spotlightOpenBtn.setTextColor(if (ThemeManager.isLight(ap.primary)) ap.background else ap.textPrimary)

        cardViews.forEach { (id, view) ->
            val p = AIIdentityRegistry.palette(id)
            val isActive = id == activeId
            val isDefault = id == defaultId
            view.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    if (isActive) ColorUtils.blendARGB(p.cardBg, p.primary, 0.20f) else p.cardBg,
                    p.background
                )
            ).apply {
                cornerRadius = ModeUiPrimitives.dpf(this@ModesActivity, 22f)
                setStroke(dp(if (isActive) 2 else 1), if (isActive) p.primary else p.border)
            }
            cardBadges[id]?.let { b ->
                when {
                    isActive && isDefault -> { b.text = "ACTIVE • DEF"; b.visibility = View.VISIBLE; b.background = ModeUiPrimitives.roundedCard(this, p.primary, p.primary, 8f); b.setTextColor(if (ThemeManager.isLight(p.primary)) p.background else p.textPrimary) }
                    isActive -> { b.text = "ACTIVE"; b.visibility = View.VISIBLE; b.background = ModeUiPrimitives.roundedCard(this, p.primary, p.primary, 8f); b.setTextColor(if (ThemeManager.isLight(p.primary)) p.background else p.textPrimary) }
                    isDefault -> { b.text = "DEFAULT"; b.visibility = View.VISIBLE; b.background = ModeUiPrimitives.roundedCard(this, p.surface, p.border, 8f); b.setTextColor(p.textSecondary) }
                    else -> { b.text = " "; b.visibility = View.INVISIBLE }
                }
            }
        }
    }

    private fun refreshHudStrip() {
        val cfg = AIIdentityManager.hudSettings(this)
        val acc = accent()
        val txtP = textPrimary()
        val txtS = textSecondary()
        val onTxt = if (ThemeManager.isLight(acc)) bgColor() else txtP

        qualityChips.forEach { (q, tv) ->
            val on = q == cfg.quality
            tv.background = ModeUiPrimitives.roundedCard(this, if (on) acc else bgColor(), if (on) acc else borderColor(), 14f)
            tv.setTextColor(if (on) onTxt else txtS)
        }
        intensityChips.forEach { (i, tv) ->
            val on = i == cfg.intensity
            tv.background = ModeUiPrimitives.roundedCard(this, if (on) acc else bgColor(), if (on) acc else borderColor(), 14f)
            tv.setTextColor(if (on) onTxt else txtS)
        }
        suppress = true
        switchAudioReactive.isChecked = cfg.audioReactiveEnabled
        switchActivationFx.isChecked = cfg.activationEffectsEnabled
        switchDeactivationFx.isChecked = cfg.deactivationEffectsEnabled
        for (sw in listOf(switchAudioReactive, switchActivationFx, switchDeactivationFx)) {
            sw.setTextColor(txtP)
            ThemeManager.tintSwitch(sw, acc)
        }
        suppress = false
    }

    private fun dp(v: Int): Int = ModeUiPrimitives.dp(this, v)

    override fun onPause() {
        spotlightHud.pauseRendering()
        cardHuds.values.forEach { it.pauseRendering() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        spotlightHud.resumeRendering()
        cardHuds.values.forEach { it.resumeRendering() }
    }
}
