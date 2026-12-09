package com.jarvis.assistant.util

import android.os.SystemClock

/**
 * Process-wide signal that a horizontally-scrolling surface (the code blocks and live-code
 * viewports in the ChatBox) owns the current drag gesture.
 *
 * Why this exists: [com.jarvis.assistant.ui.home.MainActivity.dispatchTouchEvent] opens the
 * navigation drawer from any sufficiently horizontal swipe anywhere on the app surface. That
 * detection happens at the Activity level, *above* the view hierarchy, so the usual
 * `requestDisallowInterceptTouchEvent` chain a child uses to keep a pan to itself never
 * reaches it. The result is that panning code left/right drags the drawer open.
 *
 * A code scroller calls [claim] the moment its gesture is decided to be horizontal, and the
 * drawer ([com.jarvis.assistant.ui.chat.GuardedDrawerLayout]) refuses to open while the claim
 * is [isHeld]. The claim is released on UP/CANCEL and, as a safety net, self-expires so a lost
 * CANCEL event can never leave the drawer stuck closed.
 */
object HorizontalPanGuard {

    /** How long a single claim stays valid without an explicit release. One gesture is far shorter. */
    private const val MAX_HOLD_MS = 1_200L

    @Volatile private var claimedAtMs = 0L

    /** Marks the in-flight gesture as owned by a horizontal pan surface. */
    fun claim() {
        claimedAtMs = SystemClock.uptimeMillis()
    }

    /** Clears the claim at the end of a gesture. Idempotent. */
    fun release() {
        claimedAtMs = 0L
    }

    /** True while a horizontal pan owns the current gesture (with a self-expiry safety fence). */
    fun isHeld(): Boolean {
        val at = claimedAtMs
        return at != 0L && SystemClock.uptimeMillis() - at < MAX_HOLD_MS
    }
}
