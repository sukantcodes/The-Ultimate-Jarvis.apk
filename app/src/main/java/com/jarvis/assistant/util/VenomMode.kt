package com.jarvis.assistant.util

import com.jarvis.assistant.JarvisApp

/**
 * Pitch Venom Black: true black, monochrome, flat. While it is the selected theme the whole app drops liquid glass, glow and
 * every accent colour, runs the display at its highest refresh rate, keeps the frame governor at full speed and doubles touch
 * response. This is the one place that answers "is Venom on?".
 */
object VenomMode {
    const val KEY = "venom"

    fun isKey(themeKey: String?): Boolean = themeKey == KEY

    fun active(): Boolean = try { JarvisApp.instance.preferences.appTheme == KEY } catch (_: Throwable) { false }
}
