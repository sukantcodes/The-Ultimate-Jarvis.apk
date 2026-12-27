package com.jarvis.assistant.ui.chat

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jarvis.assistant.R
import com.jarvis.assistant.agent.AgentManager
import com.jarvis.assistant.agent.AgentRun
import com.jarvis.assistant.agent.AgentStatus
import com.jarvis.assistant.agent.TodoStatus
import com.jarvis.assistant.provider.TurnActivity

/**
 * Additions inside the composer card while a task runs: the subagent pill, the plan's steps bar and the
 * steering messages just sent. It is GONE when there is nothing real to show.
 */
class AgentDockView(context: Context) : LinearLayout(context) {
    private val pill = line().apply { gravity = Gravity.CENTER }
    private val header = line()
    private val list = LinearLayout(context).apply { orientation = VERTICAL }
    private val sent = line()
    private var expanded = false
    private var turn: TurnActivity? = null
    private var manager: AgentManager? = null
    private var sheet: BottomSheetDialog? = null
    private var sheetBody: LinearLayout? = null
    private val notes = ArrayList<String>()

    init {
        orientation = VERTICAL
        visibility = GONE
        addView(pill)
        addView(header)
        addView(list)
        addView(sent)
        header.setOnClickListener { expanded = !expanded; render() }
        pill.setOnClickListener { openSheet() }
    }

    fun showTurns(all: Map<String, TurnActivity>) {
        val running = all.values.lastOrNull { it.running }
        if (running?.turnId != turn?.turnId) notes.clear()
        turn = running
        render()
    }

    fun showAgents(agents: AgentManager) {
        manager = agents
        render()
    }

    fun addSteer(text: String) {
        notes += text
        render()
    }

    private fun render() {
        val plan = turn?.plan.orEmpty()
        val active = manager?.list().orEmpty().count { it.status == AgentStatus.RUNNING }
        val doing = plan.count { it.status == TodoStatus.IN_PROGRESS }
        val done = plan.count { it.status == TodoStatus.DONE }

        pill.visibility = if (active > 0) VISIBLE else GONE
        pill.text = "$active ${if (active == 1) "subagent" else "subagents"} running  ›"
        pill.setTextColor(ChatThemeColors.accent(context))

        header.visibility = if (plan.isEmpty()) GONE else VISIBLE
        val state = when {
            doing > 0 -> "$doing ${if (doing == 1) "step" else "steps"} in progress"
            done == plan.size -> "All steps done"
            else -> "Plan"
        }
        header.text = "$state    $done/${plan.size}  ${if (expanded) "⌄" else "⌃"}"

        list.removeAllViews()
        list.visibility = if (expanded && plan.isNotEmpty()) VISIBLE else GONE
        if (expanded) plan.forEach { item ->
            val mark = when (item.status) {
                TodoStatus.DONE -> "✓"
                TodoStatus.IN_PROGRESS -> "◌"
                TodoStatus.PENDING -> "○"
            }
            list.addView(line(minHeight = 32).apply {
                text = "$mark  ${item.text}"
                if (item.status == TodoStatus.DONE) setTextColor(ChatThemeColors.textSecondary(context))
            })
        }

        sent.visibility = if (notes.isEmpty()) GONE else VISIBLE
        sent.text = notes.joinToString("\n") { "You added: $it" }

        visibility = if (turn != null && (plan.isNotEmpty() || notes.isNotEmpty()) || active > 0) VISIBLE else GONE
        fillSheet()
    }

    private fun openSheet() {
        val body = LinearLayout(context).apply {
            orientation = VERTICAL
            setBackgroundResource(R.drawable.deck_composer_surface)
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        sheetBody = body
        sheet = BottomSheetDialog(context).apply {
            setContentView(ScrollView(context).apply { addView(body) })
            setOnDismissListener { sheet = null; sheetBody = null }
            show()
        }
        fillSheet()
    }

    private fun fillSheet() {
        val body = sheetBody ?: return
        val runs = manager?.list().orEmpty()
        val (active, finished) = runs.partition { it.status == AgentStatus.RUNNING }
        body.removeAllViews()
        body.addView(line().apply { text = "Subagents · Active ${active.size}" })
        (active + finished.take(5)).forEach { body.addView(row(it)) }
    }

    private fun row(run: AgentRun) = line(minHeight = 56).apply {
        val running = run.status == AgentStatus.RUNNING
        val detail = if (running) run.activity.ifBlank { "Running…" } else run.status.name.lowercase()
        text = "${run.agent}: ${run.task.take(80)}\n$detail" + if (running) "   ■ Tap to stop" else ""
        if (running) setOnClickListener { manager?.stop(run.id) }
    }

    private fun line(minHeight: Int = 44) = TextView(context).apply {
        this.minHeight = dp(minHeight)
        gravity = Gravity.CENTER_VERTICAL
        textSize = 13f
        setPadding(dp(6), dp(2), dp(6), dp(2))
        setTextColor(ChatThemeColors.textPrimary(context))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
