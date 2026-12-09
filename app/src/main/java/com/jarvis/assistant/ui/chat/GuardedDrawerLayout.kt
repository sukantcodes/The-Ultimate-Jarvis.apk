package com.jarvis.assistant.ui.chat

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.drawerlayout.widget.DrawerLayout
import com.jarvis.assistant.util.HorizontalPanGuard

/**
 * A [DrawerLayout] that refuses to open while a horizontal code pan owns the gesture.
 *
 * The ChatBox shows code in horizontally-scrolling viewports. Two separate mechanisms would
 * otherwise open the navigation drawer when the user pans that code sideways:
 *  1. DrawerLayout's own edge/content swipe detection in [onInterceptTouchEvent], and
 *  2. MainActivity's full-surface swipe handler, which calls [openDrawer] programmatically.
 *
 * Both are gated here on [HorizontalPanGuard]. A code scroller claims the guard as soon as its
 * drag is decided to be horizontal, so for the rest of that gesture this view neither intercepts
 * for a drag nor honours a programmatic open. Everything else — the hamburger tap, back-press
 * close, and swipes over non-code areas — is untouched, and [closeDrawer] is never blocked so the
 * drawer can always be dismissed.
 *
 * Subclassing keeps ViewBinding and every existing DrawerLayout call compiling unchanged.
 */
class GuardedDrawerLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : DrawerLayout(context, attrs, defStyleAttr) {

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (HorizontalPanGuard.isHeld()) return false
        return try {
            super.onInterceptTouchEvent(ev)
        } catch (_: Exception) {
            // DrawerLayout can throw on malformed multi-touch streams on some OEM builds;
            // never let a touch crash the whole activity.
            false
        }
    }

    // Both openDrawer(int gravity, …) overloads resolve the matching child view and delegate
    // to this one, so gating here covers every programmatic open, including MainActivity's.
    override fun openDrawer(drawerView: View, animate: Boolean) {
        if (HorizontalPanGuard.isHeld()) return
        super.openDrawer(drawerView, animate)
    }
}
