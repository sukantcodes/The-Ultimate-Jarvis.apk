package com.jarvis.assistant.updates

import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure responsive layout math shared by the Updates tab, Software Updates screen,
 * and Update Popup so phone, 320dp, tablet, landscape, and fontScale >= 1.3 stay consistent.
 */
object UpdatesLayoutRules {

    const val MAX_CONTENT_WIDTH_DP = 560
    const val MAX_POPUP_WIDTH_DP = 420
    const val POPUP_MAX_HEIGHT_FRACTION = 0.86f
    const val DRAG_DISMISS_DISTANCE_DP = 96f
    const val DRAG_DISMISS_VELOCITY_DP_S = 800f

    fun contentHorizontalPaddingDp(screenWidthDp: Int): Int = when {
        screenWidthDp >= 640 -> ((screenWidthDp - MAX_CONTENT_WIDTH_DP) / 2).coerceAtLeast(20)
        screenWidthDp < 360 -> 14
        else -> 20
    }

    fun shouldStackHeroActions(screenWidthDp: Int, fontScale: Float): Boolean =
        screenWidthDp < 360 || fontScale >= 1.3f

    fun shouldStackPopupButtons(screenWidthDp: Int, fontScale: Float): Boolean =
        screenWidthDp < 340 || fontScale >= 1.3f

    fun popupCardWidthDp(screenWidthDp: Int): Int =
        min((screenWidthDp - 32).coerceAtLeast(260), MAX_POPUP_WIDTH_DP)

    fun popupOrbSizeDp(screenHeightDp: Int): Int =
        if (screenHeightDp in 1..480) 56 else 76

    fun popupTitleSp(screenHeightDp: Int): Float =
        if (screenHeightDp in 1..480) 21f else 25f

    fun orbitHeightDp(screenHeightDp: Int, showSteps: Boolean): Int {
        val cap = if (showSteps) 244 else 188
        if (screenHeightDp <= 0) return cap
        val frac = if (showSteps) 0.36f else 0.28f
        return min(cap, (screenHeightDp * frac).roundToInt().coerceAtLeast(116))
    }
}
