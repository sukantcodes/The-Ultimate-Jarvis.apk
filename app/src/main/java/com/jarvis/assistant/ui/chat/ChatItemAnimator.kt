package com.jarvis.assistant.ui.chat

import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion

class ChatItemAnimator : DefaultItemAnimator() {

    private val easeOut = DecelerateInterpolator(2.2f)

    init {
        addDuration = 360L
        moveDuration = 260L
        removeDuration = 180L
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
        v.translationY = 14f * d
        v.translationX = side * 6f * d
        v.scaleX = 0.975f
        v.scaleY = 0.975f
        v.animate()
            .alpha(1f)
            .translationY(0f)
            .translationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(addDuration)
            .setInterpolator(easeOut)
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
