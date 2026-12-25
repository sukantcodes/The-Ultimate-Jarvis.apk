package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.Intent
import android.util.AttributeSet
import android.view.View
import androidx.appcompat.widget.AppCompatTextView
import com.jarvis.assistant.agent.AgentManager
import com.jarvis.assistant.agent.AgentStatus
import com.jarvis.assistant.tools.ToolRuntime
import com.jarvis.assistant.ui.settings.AgentRunsActivity
import com.jarvis.assistant.ui.settings.UiKit

/** Live list of working agents inside the chat. Hidden when none are working; a tap opens reports and Stop. */
class AgentBoardView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : AppCompatTextView(context, attrs) {
    private val tick = object : Runnable {
        override fun run() {
            runCatching { render(ToolRuntime.get(context.applicationContext).agents) }
            postDelayed(this, 1_000L)
        }
    }

    init {
        val pad = UiKit.dp(context, 12)
        setPadding(pad, pad / 2, pad, pad / 2)
        textSize = 12f
        setTextColor(UiKit.text(context, "", 12f).currentTextColor)
        maxLines = 12
        visibility = View.GONE
        setOnClickListener { context.startActivity(Intent(context, AgentRunsActivity::class.java)) }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    // A GONE view is still attached, so the tick keeps running and can show it again.
    private fun render(agents: AgentManager) {
        val all = agents.list()
        val running = all.filter { it.status == AgentStatus.RUNNING }
        val headline = agents.headline
        val teamWorking = headline != null && !headline.startsWith("Team finished")
        val justFinished = headline != null && !teamWorking && running.isEmpty() &&
            agents.now() - (all.maxOfOrNull { it.startedAt } ?: 0L) < 600_000L
        if (running.isEmpty() && !teamWorking && !justFinished) { visibility = View.GONE; return }
        val shown = if (headline == null) running else all.filter { it.startedAt >= agents.teamStartedAt }.sortedBy { it.status != AgentStatus.RUNNING }
        val lines = shown.take(10).joinToString("\n") { run ->
            val mark = when (run.status) {
                AgentStatus.RUNNING -> "⏳"
                AgentStatus.DONE -> if (run.report.startsWith("FAILED:")) "✕" else "✓"
                else -> "✕"
            }
            val name = run.agent.removePrefix("team:").removePrefix("agent_").removePrefix("custom:")
            "$mark $name" + if (run.activity.isEmpty()) "" else " · ${run.activity.take(48)}"
        }
        val title = headline ?: "${running.size} agent(s) working"
        text = "$title  (tap for details)\n$lines"
        visibility = View.VISIBLE
    }
}
