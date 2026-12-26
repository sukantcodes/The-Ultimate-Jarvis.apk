package com.jarvis.assistant.util

import kotlin.math.abs

/** When a finger movement may open the navigation drawer: a clear rightward swipe that began near the left side. */
object DrawerSwipe {
    /** Wide enough to reach past the system back-gesture area, narrow enough to leave carousels and the dock alone. */
    const val START_ZONE_DP = 72f
    private const val MIN_TRAVEL_DP = 56f

    fun mayStart(x: Float, density: Float, onDock: Boolean, childScrolls: Boolean): Boolean =
        x <= START_ZONE_DP * density && !onDock && !childScrolls

    fun isHorizontal(dx: Float, dy: Float, density: Float): Boolean =
        abs(dx) >= MIN_TRAVEL_DP * density && abs(dx) > abs(dy) * 1.35f
}
