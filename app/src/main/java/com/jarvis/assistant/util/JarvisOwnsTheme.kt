package com.jarvis.assistant.util

/**
 * Marker for a screen that paints its own colours and background (the Kyraa screen). The app-wide theme, including any animated
 * Crystal scene, is not applied to it, so nothing moves behind it.
 */
interface JarvisOwnsTheme

/**
 * Marker for a full-bleed animated sky screen (such as Jarvis Weather and Live Radar).
 * The active [ThemeManager] theme, attributes, font and accent colours are still applied so controls,
 * sheets and highlights stay 100% synchronised, while the window avoids opaque backdrop overdraw and
 * preserves light status/navigation bar icons over the live atmospheric sky.
 */
interface JarvisAtmosphericScreen
