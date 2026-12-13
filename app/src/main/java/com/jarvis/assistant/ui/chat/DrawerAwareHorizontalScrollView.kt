package com.jarvis.assistant.ui.chat

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.HorizontalScrollView
import com.jarvis.assistant.util.HorizontalPanGuard
import kotlin.math.abs

/**
 * A [HorizontalScrollView] that keeps sideways drags for itself and locks out the drawer.
 *
 * Code blocks in the ChatBox scroll horizontally. Those blocks sit inside the chat
 * RecyclerView, inside a [GuardedDrawerLayout]. Two mechanisms want to open the drawer
 * on a horizontal swipe:
 *  1. DrawerLayout's own edge/content swipe detection (blocked via requestDisallowInterceptTouchEvent).
 *  2. MainActivity's dispatchTouchEvent, which calls openDrawer() programmatically on any
 *     ≥56dp horizontal swipe across the whole surface — above the view hierarchy, so the
 *     disallow chain never reaches it.
 *
 * Both are blocked by holding [HorizontalPanGuard] together with the standard disallow call,
 * so [GuardedDrawerLayout.openDrawer] also stands down while this view owns the gesture.
 *
 * A clearly vertical gesture releases everything immediately so the chat list keeps scrolling.
 * UP/CANCEL always release, so the guard can never stay held between independent gestures.
 */
class DrawerAwareHorizontalScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : HorizontalScrollView(context, attrs, defStyleAttr) {

    private var downX = 0f
    private var downY = 0f
    private var decided = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private fun lockDrawer(lock: Boolean) {
        // 1. Standard Android ancestor chain (covers DrawerLayout's own intercept).
        parent?.requestDisallowInterceptTouchEvent(lock)
        // 2. Process-wide guard (covers MainActivity's dispatchTouchEvent path).
        if (lock) HorizontalPanGuard.claim() else HorizontalPanGuard.release()
    }

    private fun canPanSideways(): Boolean = canScrollHorizontally(-1) || canScrollHorizontally(1)

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        track(ev)
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        track(ev)
        return super.onTouchEvent(ev)
    }

    private fun track(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                decided = false
                // Provisionally claim only when there is content to pan — an already-
                // at-rest block should never swallow a vertical scroll.
                if (canPanSideways()) lockDrawer(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (decided) { lockDrawer(true); return }
                val dx = abs(ev.x - downX)
                val dy = abs(ev.y - downY)
                when {
                    dx > touchSlop && dx >= dy -> { decided = true; lockDrawer(true) }
                    dy > touchSlop && dy > dx  -> { decided = true; lockDrawer(false) }
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                decided = false
                lockDrawer(false)
            }
        }
    }
}
