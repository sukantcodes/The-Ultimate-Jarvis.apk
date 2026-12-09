package com.jarvis.assistant.ui.chat

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.HorizontalScrollView
import kotlin.math.abs

/**
 * A [HorizontalScrollView] that keeps sideways drags for itself.
 *
 * Code blocks in the ChatBox scroll horizontally. Those blocks sit inside the chat
 * RecyclerView, which sits inside the app's DrawerLayout. By default a left/right pan
 * over code bubbles up the view tree: DrawerLayout reads it as an edge/content swipe and
 * opens the navigation drawer, and the RecyclerView can also grab it. The result is that
 * panning code sideways yanks the drawer open or jitters the list.
 *
 * The fix is the standard, reliable one: as soon as the user's gesture is clearly
 * horizontal (and there is somewhere to scroll), ask every ancestor not to intercept, so
 * the pan stays with the code. A clearly vertical gesture is handed back immediately so
 * the chat list keeps scrolling, and the hold is always released on UP/CANCEL. No framework
 * internals are touched, so it behaves identically on every supported API level.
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

    private fun hold(disallow: Boolean) {
        // ViewGroup forwards this request up the whole ancestor chain, so one call reaches
        // both the RecyclerView and the DrawerLayout.
        parent?.requestDisallowInterceptTouchEvent(disallow)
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
                // Provisionally hold only if there is room to pan; a one-screen-wide block
                // should never block the list from scrolling vertically.
                if (canPanSideways()) hold(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (decided) return
                val dx = abs(ev.x - downX)
                val dy = abs(ev.y - downY)
                when {
                    dx > touchSlop && dx >= dy -> { decided = true; hold(true) }
                    dy > touchSlop && dy > dx -> { decided = true; hold(false) }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                decided = false
                hold(false)
            }
        }
    }
}
