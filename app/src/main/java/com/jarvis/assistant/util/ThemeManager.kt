package com.jarvis.assistant.util

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowInsetsControllerCompat
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object ThemeManager {

    private val _themeChanges = MutableSharedFlow<Long>(replay = 0, extraBufferCapacity = 16)
    val themeChanges: SharedFlow<Long> = _themeChanges.asSharedFlow()

    private val VISUAL_SETTING_IDS = setOf(
        "app_theme", "custom_theme_color", "custom_theme_color_2",
        "crystal_background", "crystal_blur_enabled", "crystal_blur_strength", "crystal_dim",
        "liquid_glass_enabled", "liquid_glass_strength", "app_font", "colored_text",
        "settings_scene", "settings_icon_shape", "touch_glow", "liquid_touch_enabled",
        "bubble_3d_enabled", "orb_animation", "orb_glow", "orb_size", "orb_speed", "orb_hue",
        "ultron_orb_color_1", "ultron_orb_color_2", "ui_refresh_rate"
    )

    fun notifyThemeChanged() {
        runCatching { _themeChanges.tryEmit(System.nanoTime()) }
    }

    fun notifyIfVisualSetting(settingId: String) {
        if (settingId in VISUAL_SETTING_IDS) notifyThemeChanged()
    }

    fun isLight(colorInt: Int): Boolean {
        val r = Color.red(colorInt) / 255.0
        val g = Color.green(colorInt) / 255.0
        val b = Color.blue(colorInt) / 255.0
        val lum = 0.299 * r + 0.587 * g + 0.114 * b
        return lum > 0.55
    }

    // ---- Custom colours ----------------------------------------------------------------------

    private fun parseOr(hex: String?, fallback: Int): Int =
        try { Color.parseColor(hex?.trim().orEmpty()) } catch (_: Exception) { fallback }

    /** The two colours of the custom theme. A plain single-colour theme returns the same colour twice. */
    private fun customColors(): Pair<Int, Int> {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val first = parseOr(prefs?.customThemeColor, Color.parseColor("#2F6BFF"))
        val second = prefs?.customThemeColor2?.takeIf { it.isNotBlank() }?.let { parseOr(it, first) } ?: first
        return first to second
    }

    private fun hsl(color: Int): FloatArray = FloatArray(3).also { ColorUtils.colorToHSL(color, it) }

    /** Dark or light UI for a custom theme, judged on the average of its colours. */
    private fun customIsLight(first: Int, second: Int): Boolean =
        isLight(ColorUtils.blendARGB(first, second, 0.5f))

    /**
     * The colour that drives buttons, icons and highlights. For a blend this is whichever of the two
     * colours stands out best, so a "black x blue" blend uses the blue rather than the near-black.
     */
    private fun accentSource(first: Int, second: Int, lightUi: Boolean): Int {
        fun score(c: Int): Float {
            val h = hsl(c)
            val target = if (lightUi) 0.42f else 0.62f
            return h[1] * (1f - kotlin.math.abs(h[2] - target))
        }
        return if (score(second) > score(first)) second else first
    }

    private fun customStyleRes(accent: Int, lightUi: Boolean): Int {
        val h = hsl(accent)
        // Greys and near-whites have no hue worth matching: use the neutral custom styles.
        if (h[1] < 0.10f) {
            return if (lightUi) R.style.Theme_JarvisAssistant_CustomLight else R.style.Theme_JarvisAssistant_CustomDark
        }
        val table = if (lightUi) CustomThemeStyles.LIGHT else CustomThemeStyles.DARK
        val index = (Math.round(h[0] / 15f)) % table.size
        return table[index]
    }

    /** Canvas colour under the glow: a very dark (or very pale) tint of the accent hue, never a flat patch. */
    private fun customBaseColor(accent: Int, lightUi: Boolean): Int {
        val h = hsl(accent)
        val sat = if (h[1] < 0.10f) 0f else 0.45f
        return ColorUtils.HSLToColor(floatArrayOf(h[0], sat, if (lightUi) 0.96f else 0.055f))
    }

    fun getThemeBgColor(themeKey: String, customHex: String?): Int {
        com.jarvis.assistant.identity.AIIdentityRegistry.getByThemeKey(themeKey)?.let { return it.palette.background }
        return when (themeKey) {
            "clean_dark" -> Color.parseColor("#131314")
            "clean_light" -> Color.parseColor("#FAF9F5")
            "venom" -> Color.BLACK
            "dark" -> Color.parseColor("#070914")
            "red" -> Color.parseColor("#11080E")
            "ultron" -> Color.parseColor("#0B0A09")
            "sunset" -> Color.parseColor("#FFF0EA")
            "crystal" -> Color.parseColor("#0A1220")
            "custom" -> {
                val (first, second) = customColors()
                val light = customIsLight(first, second)
                customBaseColor(accentSource(first, second, light), light)
            }
            else -> Color.parseColor("#EEF2F9")
        }
    }

    /** The theme on screen right now: an active mode's skin, otherwise the theme picked in Settings. */
    fun liveThemeKey(): String = try {
        com.jarvis.assistant.persona.PersonaMode.effectiveThemeKey(JarvisApp.instance)
    } catch (_: Throwable) { "clean_dark" }

    /** Returns the centralized dynamic palette for any of the nine AI identities. */
    fun paletteForIdentity(id: com.jarvis.assistant.identity.AIIdentityId): com.jarvis.assistant.identity.AIIdentityPalette =
        com.jarvis.assistant.identity.AIIdentityRegistry.palette(id)

    /** Resolves the active `@style/Theme.JarvisAssistant.*` resource ID for activities, services, and overlays. */
    fun resolveThemeResId(themeKey: String? = null): Int {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val key = themeKey ?: try {
            com.jarvis.assistant.persona.PersonaMode.effectiveThemeKey(JarvisApp.instance)
        } catch (_: Throwable) { prefs?.appTheme ?: "clean_dark" }
        return when (key) {
            "dark" -> R.style.Theme_JarvisAssistant_Dark
            "red" -> R.style.Theme_JarvisAssistant_Red
            "ultron" -> R.style.Theme_JarvisAssistant_Ultron
            "vision" -> R.style.Theme_JarvisAssistant_Vision
            "edith" -> R.style.Theme_JarvisAssistant_Edith
            "ares" -> R.style.Theme_JarvisAssistant_Ares
            "friday" -> R.style.Theme_JarvisAssistant_Friday
            "k2" -> R.style.Theme_JarvisAssistant_K2
            "hal" -> R.style.Theme_JarvisAssistant_Hal
            "venom_ai" -> R.style.Theme_JarvisAssistant_VenomAi
            "sunset" -> R.style.Theme_JarvisAssistant_Sunset
            "crystal" -> R.style.Theme_JarvisAssistant_Crystal
            "custom" -> {
                val (first, second) = customColors()
                val light = customIsLight(first, second)
                val accent = accentSource(first, second, light)
                customStyleRes(accent, light)
            }
            else -> R.style.Theme_JarvisAssistant_Light
        }
    }

    /** Wraps any non-Activity context (e.g. Service, VoiceInteractionSession, Overlay) with the active Jarvis theme & font. */
    fun themedContext(context: Context): Context {
        val wrapped = androidx.appcompat.view.ContextThemeWrapper(context, resolveThemeResId())
        runCatching { wrapped.theme.applyStyle(AppFont.current.overlay, true) }
        return wrapped
    }

    /** Safely resolves a color theme attribute from [context], falling back to [fallback] if absent. */
    fun resolveAttrColor(context: Context, @androidx.annotation.AttrRes attrRes: Int, fallback: Int): Int {
        val value = android.util.TypedValue()
        if (!context.theme.resolveAttribute(attrRes, value, true)) return fallback
        if (value.resourceId != 0) {
            return try {
                androidx.core.content.ContextCompat.getColor(context, value.resourceId)
            } catch (_: Exception) {
                if (value.data != 0) value.data else fallback
            }
        }
        return if (value.data != 0) value.data else fallback
    }

    private val appliedSignature = java.util.WeakHashMap<Activity, String>()

    /** Everything that changes how a screen looks: the theme, custom colours, font and the look switches. */
    fun appearanceSignature(): String = try {
        val p = JarvisApp.instance.preferences
        "${com.jarvis.assistant.persona.PersonaMode.effectiveThemeKey(JarvisApp.instance)}|${p.customThemeSignature}|${p.appFont}|" +
            "${p.coloredText}|${p.liquidGlassEnabled}|${p.crystalBackground}"
    } catch (_: Throwable) { "" }

    /**
     * Only the screen where the colour was picked used to refresh; screens below it in the back stack kept the old colours
     * until they were closed and reopened. Now every screen checks, when it comes back to the front, whether it still matches.
     */
    fun installFollower(app: android.app.Application) {
        app.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                // These already compare and refresh themselves.
                if (activity is com.jarvis.assistant.ui.home.MainActivity ||
                    activity is com.jarvis.assistant.ui.studyboard.StudyBoardActivity ||
                    activity is com.jarvis.assistant.ui.studyboard.StudyHistoryActivity) return
                val stamped = appliedSignature[activity] ?: return
                val now = appearanceSignature()
                if (now.isNotEmpty() && now != stamped) {
                    appliedSignature[activity] = now
                    activity.recreate()
                }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: android.os.Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: Activity) { appliedSignature.remove(activity) }
        })
    }

    fun applyTheme(activity: Activity) {
        if (activity is JarvisOwnsTheme) return
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val themeKey = try {
            com.jarvis.assistant.persona.PersonaMode.effectiveThemeKey(activity)
        } catch (_: Throwable) { prefs?.appTheme ?: "clean_dark" }
        val isCustom = themeKey == "custom"

        val (themeRes, isLightStatusBar, bgColor) = when (themeKey) {
            "clean_dark" -> Triple(R.style.Theme_JarvisAssistant_CleanDark, false, Color.parseColor("#131314"))
            "clean_light" -> Triple(R.style.Theme_JarvisAssistant_CleanLight, true, Color.parseColor("#FAF9F5"))
            "venom" -> Triple(R.style.Theme_JarvisAssistant_Venom, false, Color.BLACK)
            "dark" -> Triple(R.style.Theme_JarvisAssistant_Dark, false, Color.parseColor("#070914"))
            "red" -> Triple(R.style.Theme_JarvisAssistant_Red, false, Color.parseColor("#11080E"))
            "ultron" -> Triple(R.style.Theme_JarvisAssistant_Ultron, false, Color.parseColor("#0B0A09"))
            "vision", "edith", "ares", "friday", "k2", "hal", "venom_ai" -> {
                val pal = com.jarvis.assistant.identity.AIIdentityRegistry.getByThemeKey(themeKey)?.palette
                    ?: paletteForIdentity(com.jarvis.assistant.identity.AIIdentityId.fromKey(themeKey))
                Triple(resolveThemeResId(themeKey), pal.isLight, pal.background)
            }
            "sunset" -> Triple(R.style.Theme_JarvisAssistant_Sunset, true, Color.parseColor("#FFF0EA"))
            "crystal" -> Triple(R.style.Theme_JarvisAssistant_Crystal, false, Color.parseColor("#0A1220"))
            "custom" -> {
                val (first, second) = customColors()
                val light = customIsLight(first, second)
                val accent = accentSource(first, second, light)
                Triple(customStyleRes(accent, light), light, customBaseColor(accent, light))
            }
            else -> Triple(R.style.Theme_JarvisAssistant_Light, true, Color.parseColor("#EEF2F9"))
        }

        activity.setTheme(themeRes)
        // The picked app font as a theme overlay: text without its own font, dialogs and sheets all start in it.
        try { activity.theme.applyStyle(AppFont.current.overlay, true); com.jarvis.assistant.ui.glass.AppFonts.stamp(activity) } catch (_: Throwable) {}
        if (activity is JarvisAtmosphericScreen) {
            activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                try { activity.window.setBackgroundBlurRadius(0) } catch (_: Throwable) {}
            }
            activity.window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            activity.window.decorView.background = ColorDrawable(Color.TRANSPARENT)
            activity.window.statusBarColor = Color.TRANSPARENT
            activity.window.navigationBarColor = Color.TRANSPARENT
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                activity.window.isStatusBarContrastEnforced = false
                activity.window.isNavigationBarContrastEnforced = false
            }
            val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            applyPreferredRefreshRate(activity)
            return
        }
        // Remember what this screen was themed with, so it can refresh itself if the colours change while it is in the back stack.
        appliedSignature[activity] = appearanceSignature()
        if (themeKey == "crystal") {
            // Transparent theme: ONE drawable on the window paints the chosen 4K Daydream scene (or lets the phone wallpaper show
            // through), with the dim and blur the person picked. It also owns the window's wallpaper flag and system blur.
            com.jarvis.assistant.ui.glass.CrystalBackdrop.install(activity)
        } else {
            activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                try { activity.window.setBackgroundBlurRadius(0) } catch (_: Throwable) {}
            }
            activity.window.setBackgroundDrawable(createThemeBackgroundDrawable(themeKey))
            // Keep the decor transparent so the window background stays continuous behind content.
            activity.window.decorView.background = ColorDrawable(Color.TRANSPARENT)
        }

        if (isCustom || themeKey == "crystal") {
            // The glow is painted ONCE, on the window. Painting it again on the content view (which is a
            // different size) or putting solid bars over it is what made rectangle edges and corners show.
            activity.window.statusBarColor = Color.TRANSPARENT
            activity.window.navigationBarColor = Color.TRANSPARENT
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                activity.window.isStatusBarContrastEnforced = false
                activity.window.isNavigationBarContrastEnforced = false
            }
        } else {
            activity.window.statusBarColor = bgColor
            activity.window.navigationBarColor = bgColor
        }

        val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
        controller.isAppearanceLightStatusBars = isLightStatusBar
        controller.isAppearanceLightNavigationBars = isLightStatusBar

        // The window owns the continuous canvas. Keep the content host transparent so it
        // cannot paint a second, differently-sized copy over the same screen.
        val content = try { activity.findViewById<View>(android.R.id.content) } catch (_: Exception) { null }
        content?.background = ColorDrawable(Color.TRANSPARENT)
        activity.window.decorView.post {
            try {
                activity.findViewById<View>(android.R.id.content)?.background = ColorDrawable(Color.TRANSPARENT)
            } catch (_: Exception) {}
        }
        applyPreferredRefreshRate(activity)
    }

    /**
     * Refresh rates reported by the active physical display. The app can request only a rate the
     * display advertises; Android/ColorOS remains free to choose another rate for power or thermal
     * reasons.
     */
    @Suppress("DEPRECATION")
    fun supportedRefreshRates(activity: Activity): List<Int> = try {
        activity.windowManager.defaultDisplay.supportedModes
            .map { mode -> kotlin.math.round(mode.refreshRate).toInt() }
            .filter { it in 60..144 }
            .distinct()
            .sorted()
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * Apply the saved preference. A specific rate is requested as-is; "system" (the default) now means
     * "highest rate the display supports", so JARVIS runs at 120 Hz on 120 Hz panels. It no longer clears
     * the request, which used to let the system fall back to 60 Hz.
     */
    fun applyPreferredRefreshRate(activity: Activity) {
        val requested = try {
            JarvisApp.instance.preferences.uiRefreshRate.toIntOrNull()
        } catch (_: Exception) {
            null
        }
        DisplayRefreshRateController.apply(activity, requested)
    }

    /** Alpha derived from the user's persisted Liquid Glass strength (0..100%). */
    fun getLiquidGlassAlpha(): Int {
        val strength = try { JarvisApp.instance.preferences.liquidGlassStrength } catch (_: Exception) { 60 }
        return (strength.coerceIn(0, 100) * 255 / 100)
    }

    /**
     * What a WebView orb needs to match the app theme exactly: whether the UI is light, plus the two
     * theme accent colours as hex. (Guessing light/dark from a colour name made light themes such as
     * Sunset render with a dark-background palette and wash out.)
     */
    fun getOrbThemeSpec(themeKey: String? = null): Triple<Boolean, String, String> {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val key = themeKey ?: liveThemeKey()
        // Pitch Venom Black has no colours at all: the orb is white and grey.
        if (key == "venom") return Triple(false, "#FFFFFF", "#8C8C8C")
        if (key == "ultron") return Triple(false, "#FFB000", "#FF3D00")
        val (first, second) = themeGlowColors(key)
        fun hex(c: Int) = String.format("#%06X", 0xFFFFFF and c)
        return Triple(isLight(getThemeBgColor(key, null)), hex(first), hex(second))
    }

    /** Accent used by runtime-tinted UI elements, including custom themes. */
    /**
     * Readable label colour for a solid fill in the current accent colour.
     * Venom (white accent) gets dark ink; a dark accent gets white ink.
     */
    @androidx.annotation.ColorInt
    fun accentInk(): Int {
        val accent = getThemeAccentColor()
        val dark = Color.rgb(15, 23, 42)
        return if (ColorUtils.calculateContrast(Color.WHITE, accent) >=
            ColorUtils.calculateContrast(dark, accent)
        ) Color.WHITE else dark
    }

    fun getThemeAccentColor(): Int {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val key = try {
            if (prefs != null) com.jarvis.assistant.persona.PersonaMode.effectiveThemeKey(JarvisApp.instance) else (prefs?.appTheme ?: "clean_dark")
        } catch (_: Throwable) { prefs?.appTheme ?: "clean_dark" }
        com.jarvis.assistant.identity.AIIdentityRegistry.getByThemeKey(key)?.let { return it.palette.primary }
        return when (key) {
            "clean_dark" -> Color.parseColor("#8AB4F8")
            "clean_light" -> Color.parseColor("#C96442")
            "venom" -> Color.WHITE
            "dark" -> Color.parseColor("#5B8CFF")
            "red" -> Color.parseColor("#FF5C8A")
            "ultron" -> Color.parseColor("#FFB020")
            "sunset" -> Color.parseColor("#FF6A3D")
            "crystal" -> Color.parseColor("#7FD4FF")
            "custom" -> {
                val (first, second) = customColors()
                val light = customIsLight(first, second)
                val chosen = accentSource(first, second, light)
                // Neutral custom swatches use the same readable fallback accent as their static theme
                // style, rather than tinting icons white-on-white or black-on-black.
                val h = hsl(chosen)
                if (h[1] < 0.10f) {
                    if (light) Color.parseColor("#2F6BFF") else Color.parseColor("#5B8CFF")
                } else {
                    h[2] = if (light) h[2].coerceAtMost(0.46f) else h[2].coerceAtLeast(0.58f)
                    ColorUtils.HSLToColor(h)
                }
            }
            else -> Color.parseColor("#2F6BFF")
        }
    }

    /** Secondary accent color used for dual-tone highlights, gradients, and tri-color progress bars. */
    fun getThemeSecondaryColor(): Int {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val key = try {
            if (prefs != null) com.jarvis.assistant.persona.PersonaMode.effectiveThemeKey(JarvisApp.instance) else (prefs?.appTheme ?: "clean_dark")
        } catch (_: Throwable) { prefs?.appTheme ?: "clean_dark" }
        com.jarvis.assistant.identity.AIIdentityRegistry.getByThemeKey(key)?.let { return it.palette.secondary }
        return when (key) {
            "clean_dark" -> Color.parseColor("#C58AF9")
            "clean_light" -> Color.parseColor("#6A9BCC")
            "venom" -> Color.parseColor("#BDBDBD")
            "dark" -> Color.parseColor("#A78BFA")
            "red" -> Color.parseColor("#C084FC")
            "ultron" -> Color.parseColor("#FF5C33")
            "sunset" -> Color.parseColor("#E879A8")
            "crystal" -> Color.parseColor("#C4B5FD")
            "custom" -> {
                val (first, second) = customColors()
                if (first != second) second else {
                    val h = hsl(first)
                    h[0] = (h[0] + 35f) % 360f
                    ColorUtils.HSLToColor(h)
                }
            }
            else -> Color.parseColor("#8B5CF6")
        }
    }

    /** High-contrast success green harmonized with the active theme. */
    fun getThemeSuccessColor(): Int = if (com.jarvis.assistant.util.VenomMode.active()) Color.parseColor("#E6E6E6") else Color.parseColor("#00E676")

    /** High-contrast warning amber harmonized with the active theme. */
    fun getThemeWarningColor(): Int = if (com.jarvis.assistant.util.VenomMode.active()) Color.parseColor("#BDBDBD") else Color.parseColor("#FFD700")

    /** Whether the currently active app theme uses a light background canvas. */
    fun isCurrentThemeLight(): Boolean {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        // The theme actually on screen: a character skin overrides the one picked in Settings.
        val key = try {
            com.jarvis.assistant.persona.PersonaMode.effectiveThemeKey(JarvisApp.instance)
        } catch (_: Throwable) { prefs?.appTheme ?: "clean_dark" }
        return isLight(getThemeBgColor(key, null))
    }

    /** The two colours the Home orb should use for the custom theme (same colour twice for a single colour). */
    fun getCustomOrbColors(): Pair<String, String> {
        val (first, second) = customColors()
        fun hex(c: Int) = String.format("#%06X", 0xFFFFFF and c)
        return hex(first) to hex(second)
    }

    /**
     * One shared, full-canvas ambient background for every built-in and custom palette.
     * A single renderer avoids small view-bound glow patches and duplicated gradients.
     */
    private fun themeGlowColors(themeKey: String): Pair<Int, Int> {
        com.jarvis.assistant.identity.AIIdentityRegistry.getByThemeKey(themeKey)?.let {
            return it.palette.primary to it.palette.secondary
        }
        return when (themeKey) {
            "clean_dark" -> Color.parseColor("#8AB4F8") to Color.parseColor("#C58AF9")
            "clean_light" -> Color.parseColor("#C96442") to Color.parseColor("#6A9BCC")
            "venom" -> Color.BLACK to Color.BLACK
            "dark" -> Color.parseColor("#5B8CFF") to Color.parseColor("#A78BFA")
            "red" -> Color.parseColor("#FF5C8A") to Color.parseColor("#C084FC")
            "ultron" -> Color.parseColor("#FFB020") to Color.parseColor("#FF5C33")
            "sunset" -> Color.parseColor("#FF6A3D") to Color.parseColor("#E879A8")
            "crystal" -> Color.parseColor("#8FD9FF") to Color.parseColor("#C9B8FF")
            "custom" -> customColors()
            else -> Color.parseColor("#2F6BFF") to Color.parseColor("#8B5CF6")
        }
    }

    private fun createThemeBackgroundDrawable(themeKey: String): Drawable {
        if (themeKey == "crystal") return com.jarvis.assistant.ui.glass.CrystalMirrorDrawable()
        // Clean themes are deliberately flat: one solid canvas colour, no ambient glow.
        if (themeKey == "clean_dark" || themeKey == "clean_light" || themeKey == "venom") return ColorDrawable(getThemeBgColor(themeKey, null))
        val base = getThemeBgColor(themeKey, null)
        val (first, second) = themeGlowColors(themeKey)
        return AmbientGlowDrawable(base, first, second, isLight(base))
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    /**
     * Paints the chosen colour(s) into the background as feathered glows. Both gradients fade to a
     * fully transparent copy of their own colour (not transparent black), so no grey rim or hard
     * edge can appear, and nothing here is a solid accent fill that could read as a patch.
     */
    private class AmbientGlowDrawable(
        private val baseColor: Int,
        private val firstColor: Int,
        private val secondColor: Int,
        private val lightCanvas: Boolean
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }

        private var glows: List<Shader> = emptyList()

        override fun onBoundsChange(area: android.graphics.Rect) {
            super.onBoundsChange(area)
            if (area.isEmpty) { glows = emptyList(); return }
            val width = area.width().toFloat()
            val height = area.height().toFloat()
            val big = maxOf(width, height)
            // Keep pearl palettes luminous but restrained; darker palettes retain richer colour.
            val strongA = if (lightCanvas) 0x22 else 0x48
            val softA = if (lightCanvas) 0x16 else 0x30
            glows = listOf(
                glow(area.left + width * 0.82f, area.top + height * 0.10f, big * 0.95f, firstColor, strongA),
                glow(area.left + width * 0.10f, area.top + height * 0.88f, big * 0.85f, secondColor, strongA),
                glow(area.left + width * 0.08f, area.top + height * 0.38f, big * 0.55f, secondColor, softA / 2),
                glow(area.left + width * 0.92f, area.top + height * 0.66f, big * 0.55f, firstColor, softA / 2)
            )
        }

        // Shaders are built once per size; draw() allocates nothing.
        override fun draw(canvas: Canvas) {
            val area = bounds
            if (area.isEmpty) return
            canvas.drawColor(baseColor)
            for (g in glows) { paint.shader = g; canvas.drawRect(area, paint) }
            paint.shader = null
        }

        private fun glow(cx: Float, cy: Float, radius: Float, color: Int, alpha: Int): Shader = RadialGradient(
            cx, cy, radius.coerceAtLeast(1f),
            intArrayOf(
                withAlpha(color, alpha),
                withAlpha(color, (alpha * 0.55f).toInt()),
                withAlpha(color, (alpha * 0.18f).toInt()),
                withAlpha(color, 0)
            ),
            floatArrayOf(0f, 0.38f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )

        override fun setAlpha(alpha: Int) { paint.alpha = alpha.coerceIn(0, 255); invalidateSelf() }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    /**
     * Fragment roots share the activity's single screen-sized ambient canvas. Keeping these
     * roots transparent prevents each tab from restarting the gradient at a different height.
     */
    fun applyFragmentBackground(view: View) {
        view.background = ColorDrawable(Color.TRANSPARENT)
    }

    /**
     * ChatBox root canvas: the SAME full-bounds theme renderer the window paints, applied locally.
     * The shared transparent root left the composer's backdrop capture sampling an unpainted
     * (transparent → black) region — the full-width black slab. Crystal stays transparent so the
     * window mirror shows through untouched.
     */
    fun applyChatCanvasBackground(view: View) {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val themeKey = liveThemeKey()
        if (themeKey == "crystal") {
            view.background = ColorDrawable(Color.TRANSPARENT)
            return
        }
        view.background = createThemeBackgroundDrawable(themeKey)
    }

    fun applyDynamicBackground(view: View) {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val themeKey = liveThemeKey()
        // A screen on the shared glass backdrop must not get a second painted background over it.
        if (com.jarvis.assistant.ui.glass.GlassScreens.coversBackground(view)) { view.background = null; return }
        // Crystal Mirror is painted once by the window (a second veil here would double it and hide the wallpaper).
        if (themeKey == "crystal") { view.background = ColorDrawable(Color.TRANSPARENT); return }
        // Use the same full-bounds renderer for every activity and fragment, including Updates.
        view.background = createThemeBackgroundDrawable(themeKey)
    }

    fun getThemeBackgroundColor(context: Context): Int =
        com.jarvis.assistant.ui.chat.ChatThemeColors.opaqueThemeBase(context)

    fun getThemeCardColor(context: Context): Int =
        com.jarvis.assistant.ui.chat.ChatThemeColors.sheetCardFillColor(context)

    fun getThemeTextPrimaryColor(context: Context): Int =
        com.jarvis.assistant.ui.chat.ChatThemeColors.textPrimary(context)

    fun getThemeTextSecondaryColor(context: Context): Int =
        com.jarvis.assistant.ui.chat.ChatThemeColors.textSecondary(context)

    /**
     * Convenience card drawable bound strictly to dynamic theme stroke and fill attributes.
     */
    fun createDynamicCardDrawable(
        context: Context,
        cornerRadiusDp: Float = 14f,
        strokeWidthDp: Float = 1f
    ): Drawable = createDynamicCardDrawable(
        strokeColor = com.jarvis.assistant.ui.chat.ChatThemeColors.cardBorder(context),
        fillColor = com.jarvis.assistant.ui.chat.ChatThemeColors.sheetCardFillColor(context),
        cornerRadiusDp = cornerRadiusDp,
        strokeWidthDp = strokeWidthDp,
        context = context
    )

    /**
     * Programmatically creates a card background with dynamic theme stroke and fill,
     * ensuring that changing the theme immediately updates all card containers.
     */
    fun createDynamicCardDrawable(
        strokeColor: Int,
        fillColor: Int = 0x1A101A2E,
        cornerRadiusDp: Float = 14f,
        strokeWidthDp: Float = 1.5f,
        context: Context
    ): Drawable {
        val density = context.resources.displayMetrics.density
        return android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusDp * density
            setColor(fillColor)
            setStroke((strokeWidthDp * density).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    /**
     * Programmatically creates a dynamic gradient badge background bound to theme accents.
     */
    fun createDynamicBadgeDrawable(
        startColor: Int,
        endColor: Int,
        cornerRadiusDp: Float = 12f,
        context: Context
    ): Drawable {
        val density = context.resources.displayMetrics.density
        return android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(startColor, endColor)
        ).apply {
            cornerRadius = cornerRadiusDp * density
        }
    }

    /**
     * Tints an Android switch thumb and track dynamically using the active theme accent.
     */
    fun tintSwitch(switch: android.widget.CompoundButton, accentColor: Int = getThemeAccentColor()) {
        val ctx = switch.context
        val muted = com.jarvis.assistant.ui.chat.ChatThemeColors.textMuted(ctx)
        val secondary = com.jarvis.assistant.ui.chat.ChatThemeColors.textSecondary(ctx)
        val trackStates = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        val trackColors = intArrayOf(
            ColorUtils.setAlphaComponent(accentColor, 130),
            ColorUtils.setAlphaComponent(muted, 95)
        )
        val trackColorList = android.content.res.ColorStateList(trackStates, trackColors)

        val thumbStates = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        val thumbColors = intArrayOf(
            accentColor,
            ColorUtils.setAlphaComponent(secondary, 235)
        )
        val thumbColorList = android.content.res.ColorStateList(thumbStates, thumbColors)

        when (switch) {
            is androidx.appcompat.widget.SwitchCompat -> {
                switch.trackTintList = trackColorList
                switch.thumbTintList = thumbColorList
            }
            is android.widget.Switch -> {
                switch.trackTintList = trackColorList
                switch.thumbTintList = thumbColorList
            }
            else -> {
                androidx.core.widget.CompoundButtonCompat.setButtonTintList(switch, thumbColorList)
            }
        }
    }
}
