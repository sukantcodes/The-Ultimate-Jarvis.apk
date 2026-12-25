package com.jarvis.assistant.ui.settings

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.agent.AgentRun
import com.jarvis.assistant.agent.AgentStatus
import com.jarvis.assistant.tools.ToolRuntime
import com.jarvis.assistant.util.ThemeManager

/** Live list of agents: what each one is doing, its report, and a Stop button. */
class AgentRunsActivity : AppCompatActivity() {
    private lateinit var body: LinearLayout
    private val agents by lazy { ToolRuntime.get(applicationContext).agents }
    private val handler = Handler(Looper.getMainLooper())
    private var shown: List<AgentRun>? = null
    private val refresh = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 1_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ThemeManager.applyDynamicBackground(root)
        val bar = UiKit.row(this).apply { setPadding(UiKit.dp(context, 8), UiKit.dp(context, 12), UiKit.dp(context, 16), UiKit.dp(context, 8)) }
        bar.addView(UiKit.button(this, "‹ Back") { finish() })
        bar.addView(UiKit.text(this, "  Agents", 20f, bold = true))
        root.addView(bar)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; val p = UiKit.dp(context, 16); setPadding(p, 0, p, p) }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() { super.onResume(); shown = null; handler.post(refresh) }
    override fun onPause() { handler.removeCallbacks(refresh); super.onPause() }

    private fun render() {
        val runs = agents.list()
        // Rebuilding only on change keeps the scroll position and lets Stop be tapped.
        if (runs == shown) return
        shown = runs
        body.removeAllViews()
        if (runs.isEmpty()) {
            body.addView(UiKit.text(this, "No agents have run yet. Ask Jarvis to use an agent and it will appear here.", 14f, muted = true))
        }
        runs.forEach { run ->
            val card = UiKit.card(this)
            card.addView(UiKit.text(this, "${run.agent.removePrefix("agent_").removePrefix("custom:")} · ${run.status.name.lowercase()}", 16f, bold = true))
            card.addView(UiKit.text(this, run.task.take(200), 13f))
            val detail = if (run.status == AgentStatus.RUNNING) run.activity else run.report.take(1_500)
            if (detail.isNotEmpty()) card.addView(UiKit.text(this, detail, 12f, muted = true))
            if (run.status == AgentStatus.RUNNING) card.addView(UiKit.button(this, "Stop") { agents.stop(run.id); render() })
            body.addView(card)
        }
    }
}
