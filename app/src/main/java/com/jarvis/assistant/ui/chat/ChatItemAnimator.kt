package com.jarvis.assistant.ui.chat

import android.view.View
import android.view.animation.PathInterpolator
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion

class ChatItemAnimator : DefaultItemAnimator() {

    /** Fast launch, long soft landing, no bounce: the row glides into place. */
    private val glide = PathInterpolator(0.16f, 1f, 0.3f, 1f)

    init {
        addDuration = 460L
        moveDuration = 320L
        removeDuration = 160L
        supportsChangeAnimations = false
    }

    override fun onAddStarting(item: RecyclerView.ViewHolder) {
        val v = item.itemView
        if (!GlassMotion.animationsOn(v)) return
        val answerShown = v.findViewById<View>(R.id.layoutAssistantContainer)?.visibility == View.VISIBLE
        val userShown = v.findViewById<View>(R.id.layoutUserContainer)?.visibility == View.VISIBLE
        val sending = userShown && !answerShown
        val d = v.resources.displayMetrics.density
        v.animate().cancel()
        v.alpha = 0f
        // What you send lifts out of the typing box (bottom right); a reply just breathes in from below.
        v.pivotX = if (sending) v.width.toFloat() else 0f
        v.pivotY = v.height.toFloat()
        v.translationY = (if (sending) 44f else 12f) * d
        val from = if (sending) 0.9f else 1f
        v.scaleX = from
        v.scaleY = from
        v.animate()
            .withLayer()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(addDuration)
            .setInterpolator(glide)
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
