package com.jarvis.assistant.ui.chat

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.core.widget.NestedScrollView

/**
 * NestedScrollView with smart bottom-following auto-scroll, clean parent RecyclerView touch isolation,
 * and dynamic viewport-aware height bounds driven by [ChatOutputWindowSizer].
 *
 * Used by the code artifact card, the prompt spec card and the live work step card layouts.
 * (Restored as its own file: it was accidentally removed together with the old InlineActivityView.)
 */
class AutoFollowNestedScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : NestedScrollView(context, attrs) {

    var minHeightDp: Int = 96
        set(value) {
            field = value.coerceIn(36, 420)
            if (maxHeightDp < field) maxHeightDp = field
        }
    var maxResizableHeightDp: Int = 560
        set(value) {
            field = value.coerceIn(minHeightDp, 900)
            if (maxHeightDp > field) maxHeightDp = field
        }
    var maxHeightDp: Int = 240
        set(value) {
            field = value.coerceIn(minHeightDp, maxResizableHeightDp)
            requestLayout()
        }

    @Volatile
    var userScrolledAway: Boolean = false
        private set

    var onScrollAwayChanged: ((Boolean) -> Unit)? = null

    private var programmaticScroll = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cap = (maxHeightDp * resources.displayMetrics.density).toInt()
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (canScrollVertically(1) || canScrollVertically(-1)) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val scrollable = canScrollVertically(1) || canScrollVertically(-1)
        if (scrollable) parent?.requestDisallowInterceptTouchEvent(true)
        when (ev.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.onTouchEvent(ev)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (programmaticScroll) return
        val atBottom = !canScrollVertically(1)
        val scrolledUp = t < oldt && !atBottom
        val nextAway = if (scrolledUp) true else if (atBottom) false else userScrolledAway
        if (nextAway != userScrolledAway) {
            userScrolledAway = nextAway
            onScrollAwayChanged?.invoke(nextAway)
        }
    }

    fun followBottomIfAnchored() {
        if (userScrolledAway) return
        scrollToLatest(animated = false)
    }

    fun scrollToLatest(animated: Boolean = true) {
        userScrolledAway = false
        onScrollAwayChanged?.invoke(false)
        post {
            val child = getChildAt(0) ?: return@post
            val targetY = (child.height + paddingBottom - height).coerceAtLeast(0)
            programmaticScroll = true
            try {
                if (animated) smoothScrollTo(0, targetY) else scrollTo(0, targetY)
            } finally {
                postDelayed({ programmaticScroll = false }, 180L)
            }
        }
    }

    fun resetScrollState() {
        userScrolledAway = false
        onScrollAwayChanged?.invoke(false)
        scrollTo(0, 0)
    }
}
