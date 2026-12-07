package com.jarvis.assistant.ui.chat

import android.view.View
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.chat.liquid.LiquidPane

/**
 * Gemini 4 Carbon Chat list item animator:
 * Crisp magnetic snap-in for user messages and smooth Carbon materialization + perimeter rim sweep
 * for JARVIS replies. Respects the system animation scale.
 */
class ChatItemAnimator : DefaultItemAnimator() {

    init {
        addDuration = 380L
        moveDuration = 280L
        removeDuration = 160L
        supportsChangeAnimations = false
    }

    override fun onAddStarting(item: RecyclerView.ViewHolder) {
        val v = item.itemView
        val answerShown = v.findViewById<View>(R.id.layoutAssistantContainer)?.visibility == View.VISIBLE
        val activityShown = v.findViewById<View>(R.id.inlineActivity)?.visibility == View.VISIBLE
        val userShown = v.findViewById<View>(R.id.layoutUserContainer)?.visibility == View.VISIBLE
        val glass = v.findViewById<View>(R.id.layoutAssistantGlass)?.takeIf { it.visibility == View.VISIBLE }
        val user = v.findViewById<View>(R.id.tvUserMessage)?.takeIf { it.visibility == View.VISIBLE }
        val side = when {
            userShown && !answerShown && !activityShown -> 1
            !userShown && (answerShown || activityShown || glass != null) -> -1
            else -> 0
        }
        LiquidMotion.arrive(v, fade = false, riseDp = 16f, side = side)
        val glintTarget = if (side >= 0) (user ?: glass) else glass
        glintTarget?.let { LiquidPane.glint(it, delayMs = 140L) }
    }

    override fun onAddFinished(item: RecyclerView.ViewHolder) {
        LiquidMotion.settle(item.itemView)
    }

    override fun endAnimation(item: RecyclerView.ViewHolder) {
        super.endAnimation(item)
        LiquidMotion.settle(item.itemView)
    }
}
