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
 * The one screen every character mode uses: header, a single animated emblem, activate button,
 * personality cards and voice settings, painted entirely in that character's palette.
 *
 * Deliberately light: one animated view, no tilt sensors, no parallax backdrop and no 3D card
 * physics, so it scrolls smoothly on mid-range phones.
 */
abstract class BaseModeActivity(
    private val identityId: AIIdentityId,
    private val tagline: String
) : AppCompatActivity(), JarvisOwnsTheme {

    private val pal by lazy { AIIdentityRegistry.palette(identityId) }
    private val profile by lazy { AIIdentityRegistry.get(identityId) }
    private lateinit var heroHud: IdentityHudView
    private lateinit var statusChip: TextView
    private lateinit var activateBtn: TextView
    private lateinit var defaultBtn: TextView
    private lateinit var voiceCtrl: ModeUiPrimitives.VoiceControlController
    private val traitCards = LinkedHashMap<String, Pair<LinearLayout, TextView>>()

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
            isAppearanceLightStatusBars = pal.isLight
            isAppearanceLightNavigationBars = pal.isLight
        }
        AIIdentityManager.ensureLoaded(this)
        setContentView(buildScreen())
        refresh()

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
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            // A soft wash of the character colour at the top, fading into its background.
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(ColorUtils.blendARGB(pal.background, pal.primary, 0.16f), pal.background, pal.background)
            )
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            col.setPadding(dp(20), bars.top + dp(12), dp(20), bars.bottom + dp(32))
            insets
        }
        scroll.addView(col)

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(ModeUiPrimitives.backButton(this, pal, 24f), LinearLayout.LayoutParams(dp(48), dp(48)))
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        defaultBtn = label("", 13f, pal.textPrimary, JarvisFonts.roundSemibold).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(18), 0, dp(18), 0)
            background = card(pal.surface, pal.border, 24f)
            setOnClickListener {
                AIIdentityManager.setDefaultIdentity(this@BaseModeActivity, identityId)
                Toast.makeText(this@BaseModeActivity, "${profile.displayName} set as default mode", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        ModeUiPrimitives.addRipple(this, defaultBtn, pal.primary, 24f)
        top.addView(defaultBtn)
        col.addView(top)

        val cfg = AIIdentityManager.hudSettings(this)
        heroHud = IdentityHudView(this).apply {
            configure(cfg.quality, cfg.intensity, cfg.audioReactiveEnabled, preview = false)
            setIdentity(identityId, playActivation = cfg.activationEffectsEnabled)
        }
        col.addView(heroHud, LinearLayout.LayoutParams(dp(216), dp(216)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(4)
        })

        col.addView(label(profile.displayName, 30f, pal.textPrimary, JarvisFonts.hudBold).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.08f
            setPadding(0, dp(8), 0, 0)
        })
        col.addView(label(profile.roleTitle, 14f, pal.primary, JarvisFonts.roundSemibold).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        col.addView(label(tagline, 14f, pal.textSecondary, JarvisFonts.roundRegular).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), 0)
        })
        statusChip = label("", 12f, pal.textPrimary, JarvisFonts.roundSemibold).apply {
            setPadding(dp(14), dp(7), dp(14), dp(7))
        }
        col.addView(statusChip, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(12)
        })

        activateBtn = label("", 16f, onColor(pal.primary), JarvisFonts.roundSemibold).apply {
            gravity = Gravity.CENTER
            background = card(pal.primary, pal.primary, 28f)
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                ModeUiPrimitives.activateIdentity(this@BaseModeActivity, identityId)
                refresh()
            }
        }
        ModeUiPrimitives.addRipple(this, activateBtn, onColor(pal.primary), 28f)
        ModeUiPrimitives.springPress(activateBtn)
        col.addView(activateBtn, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(18) })

        col.addView(section("Personality"))
        val grid = GridLayout(this).apply { columnCount = 2 }
        ModeTraitCatalog.optionsFor(identityId).forEach { opt ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = dp(104)
                setPadding(dp(14), dp(14), dp(14), dp(14))
                setOnClickListener {
                    AIIdentityManager.setModeTraitKey(this@BaseModeActivity, identityId, opt.key)
                    refreshTraits()
                }
            }
            val title = label(opt.title, 14.5f, pal.textPrimary, JarvisFonts.roundSemibold)
            box.addView(title)
            box.addView(label(opt.subtitle, 12f, pal.textSecondary, JarvisFonts.roundRegular).apply {
                setPadding(0, dp(6), 0, 0)
            })
            ModeUiPrimitives.addRipple(this, box, pal.primary, 20f)
            traitCards[opt.key] = box to title
            grid.addView(box, GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply {
                width = 0
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
        col.addView(grid)

        col.addView(section("Voice"))
        val voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = card(pal.cardBg, pal.border, 24f)
        }
        voiceCtrl = ModeUiPrimitives.VoiceControlController(this, identityId, pal, heroHud)
        voiceCard.addView(voiceCtrl.build(containerRadiusDp = 22f, rowRadiusDp = 14f))
        col.addView(voiceCard)
        return scroll
    }

    private fun refresh() {
        val active = AIIdentityManager.currentId(this) == identityId
        val isDefault = AIIdentityManager.defaultIdentity(this) == identityId
        statusChip.text = if (active) "● Active now" else "○ Standby"
        statusChip.background = card(
            if (active) ColorUtils.blendARGB(pal.background, pal.primary, 0.24f) else pal.surface,
            if (active) pal.primary else pal.border,
            100f
        )
        activateBtn.text = if (active) "${profile.displayName} is active" else "Activate ${profile.displayName}"
        defaultBtn.text = if (isDefault) "Default ✓" else "Set default"
        refreshTraits()
        if (::voiceCtrl.isInitialized) voiceCtrl.refresh()
    }

    private fun refreshTraits() {
        val selected = AIIdentityManager.modeTraitKey(this, identityId)
        traitCards.forEach { (key, pair) ->
            val on = key == selected
            pair.first.background = card(
                if (on) ColorUtils.blendARGB(pal.cardBg, pal.primary, 0.22f) else pal.cardBg,
                if (on) pal.primary else pal.border,
                20f
            )
            pair.second.text = ModeTraitCatalog.optionsFor(identityId).first { it.key == key }.title + if (on) "  ✓" else ""
        }
    }

    private fun section(title: String) = label(title, 15f, pal.textPrimary, JarvisFonts.roundSemibold).apply {
        setPadding(dp(4), dp(26), 0, dp(8))
    }

    private fun label(value: String, size: Float, color: Int, face: android.graphics.Typeface) =
        ModeUiPrimitives.text(this, value, size, color, face)

    private fun card(fill: Int, stroke: Int, radius: Float) = ModeUiPrimitives.roundedCard(this, fill, stroke, radius)

    /** Whichever of the palette's text or background reads better on [fill]. */
    private fun onColor(fill: Int): Int = readableOn(fill, pal.textPrimary, pal.background)

    private fun dp(v: Int): Int = ModeUiPrimitives.dp(this, v)

    override fun onPause() {
        if (::voiceCtrl.isInitialized) voiceCtrl.stopPreview()
        heroHud.pauseRendering()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        heroHud.resumeRendering()
    }
}

/** Returns whichever of [first] or [second] has the higher contrast against the opaque colour [fill]. */
internal fun readableOn(fill: Int, first: Int, second: Int): Int =
    if (ColorUtils.calculateContrast(first, fill) >= ColorUtils.calculateContrast(second, fill)) first else second
