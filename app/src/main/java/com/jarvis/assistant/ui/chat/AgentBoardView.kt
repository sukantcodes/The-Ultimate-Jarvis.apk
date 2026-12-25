package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jarvis.assistant.agent.AgentManager
import com.jarvis.assistant.agent.AgentRun
import com.jarvis.assistant.agent.AgentStatus
import com.jarvis.assistant.tools.ToolRuntime
import com.jarvis.assistant.ui.settings.AgentRunsActivity
import com.jarvis.assistant.ui.settings.UiKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The working agents, inside the chat. Collapsed it is one line. Opened it lists them in one column on a phone and two
 * or three on wider screens, and never takes more than a small share of the chat's height; the list scrolls instead.
 */
class AgentBoardView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    private val prefs = context.getSharedPreferences("agent_board", Context.MODE_PRIVATE)
    private var expanded = prefs.getBoolean("expanded", false)
    private var manager: AgentManager? = null
    private var scope: CoroutineScope? = null

    private val title: TextView = UiKit.text(context, "", 13f, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val stop = UiKit.button(context, "Stop") { manager?.stopTeam() }
    private val list = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroll = object : ScrollView(context) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            // The parent shrinks when the keyboard opens, so the board shrinks with it.
            val room = (this@AgentBoardView.parent as? View)?.height?.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
            val share = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 0.22f else 0.28f
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec((room * share).toInt(), MeasureSpec.AT_MOST))
        }
    }

    init {
        orientation = VERTICAL
        visibility = GONE
        val pad = UiKit.dp(context, 12)
        setPadding(pad, UiKit.dp(context, 4), pad, UiKit.dp(context, 4))
        val header = UiKit.row(context)
        header.addView(title, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(stop)
        header.setOnClickListener {
            expanded = !expanded
            prefs.edit().putBoolean("expanded", expanded).apply()
            render()
        }
        addView(header, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.addView(list)
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val s = CoroutineScope(Job() + Dispatchers.Main.immediate).also { scope = it }
        s.launch {
            val agents = runCatching { withContext(Dispatchers.IO) { ToolRuntime.get(context.applicationContext).agents } }.getOrNull() ?: return@launch
            manager = agents
            agents.changes.collect {
                render()
                // Activity lines can change many times a second; a short pause merges them.
                delay(250)
            }
        }
    }

    override fun onDetachedFromWindow() {
        scope?.cancel(); scope = null
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        render()
    }

    private fun render() {
        val agents = manager ?: return
        val all = agents.list()
        val headline = agents.headline
        val running = all.filter { it.status == AgentStatus.RUNNING }
        val teamWorking = headline != null && !headline.startsWith("Team finished")
        if (running.isEmpty() && headline == null) { visibility = GONE; return }
        visibility = VISIBLE
        val shown = if (headline == null) running
        else all.filter { it.startedAt >= agents.teamStartedAt }.sortedBy { it.status != AgentStatus.RUNNING }
        val done = shown.count { it.status == AgentStatus.DONE }
        val counts = if (running.isEmpty()) "$done done" else "${running.size} working · $done done"
        title.text = "${if (expanded) "▾" else "▸"} ${headline ?: "Agents"} · $counts"
        stop.visibility = if (teamWorking) VISIBLE else GONE
        scroll.visibility = if (expanded) VISIBLE else GONE
        list.removeAllViews()
        if (!expanded) return
        val columns = (resources.configuration.screenWidthDp / 320).coerceIn(1, 3)
        shown.take(24).chunked(columns).forEach { group ->
            val row = UiKit.row(context)
            repeat(columns) { i ->
                val cell = group.getOrNull(i)?.let(::line) ?: View(context)
                row.addView(cell, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            list.addView(row)
        }
        if (!teamWorking && running.isEmpty()) {
            list.addView(UiKit.button(context, "Dismiss") { agents.headline = null })
        }
    }

    private fun line(run: AgentRun): TextView {
        val mark = when {
            run.status == AgentStatus.RUNNING -> "⏳"
            run.status == AgentStatus.DONE && !run.report.startsWith("FAILED:") -> "✓"
            else -> "✕"
        }
        val name = run.agent.removePrefix("team:").removePrefix("agent_").removePrefix("custom:")
        val detail = if (run.status == AgentStatus.RUNNING) run.activity.ifEmpty { "working" } else run.status.name.lowercase()
        return UiKit.text(context, "$mark $name\n$detail", 12f).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, UiKit.dp(context, 4), UiKit.dp(context, 8), UiKit.dp(context, 4))
            contentDescription = "$name, $detail"
            setOnClickListener { context.startActivity(Intent(context, AgentRunsActivity::class.java)) }
        }
    }
}
