package com.jarvis.assistant.ui.chat

import android.view.View
import android.view.animation.PathInterpolator
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion

class ChatItemAnimator : DefaultItemAnimator() {

    /** An overshooting curve: the row rises past its resting line, then settles back onto it. */
    private val land = PathInterpolator(0.34f, 1.42f, 0.45f, 1f)

    init {
        addDuration = 320L
        moveDuration = 220L
        removeDuration = 160L
        supportsChangeAnimations = false
    }

    override fun onAddStarting(item: RecyclerView.ViewHolder) {
        val v = item.itemView
        if (!GlassMotion.animationsOn(v)) return
        val answerShown = v.findViewById<View>(R.id.layoutAssistantContainer)?.visibility == View.VISIBLE
        val activityShown = v.findViewById<View>(R.id.inlineActivity)?.visibility == View.VISIBLE
        val userShown = v.findViewById<View>(R.id.layoutUserContainer)?.visibility == View.VISIBLE
        val glass = v.findViewById<View>(R.id.layoutAssistantGlass)?.takeIf { it.visibility == View.VISIBLE }
        val side = when {
            userShown && !answerShown && !activityShown -> 1
            !userShown && (answerShown || activityShown || glass != null) -> -1
            else -> 0
        }
        val d = v.resources.displayMetrics.density
        v.animate().cancel()
        v.alpha = 0f
        v.pivotY = v.height.toFloat()
        v.translationY = 26f * d
        v.translationX = side * 10f * d
        v.scaleX = 0.96f
        v.scaleY = 0.92f
        v.animate()
            .alpha(1f)
            .translationY(0f)
            .translationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(addDuration)
            .setInterpolator(land)
            .start()
    }

    override fun onAddFinished(item: RecyclerView.ViewHolder) {
        LiquidMotion.settle(item.itemView)
    }

    override fun endAnimation(item: RecyclerView.ViewHolder) {
        super.endAnimation(item)
        LiquidMotion.settle(item.itemView)
    }
}
