package com.jarvis.assistant.agentcore

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.jarvis.assistant.util.ThemeManager

/**
 * Agent Core screen: connector playbooks, built-in tools, system prompt and
 * guides bundled in assets/agent. Simple list + search + detail, themed with
 * ThemeManager so it follows the user's selected theme.
 */
class AgentCoreActivity : Activity() {

    private enum class Tab { CONNECTORS, TOOLS, DOCS }

    private var tab = Tab.CONNECTORS
    private lateinit var listBox: LinearLayout
    private lateinit var searchBox: EditText
    private lateinit var backendTitle: TextView
    private lateinit var backendSub: TextView

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager.applyTheme(this)
        BuiltInTools.registerAll()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        ThemeManager.applyDynamicBackground(root)

        root.addView(TextView(this).apply {
            text = "Agent Core"
            textSize = 24f
            setTextColor(ThemeManager.getThemeAccentColor())
        })
        root.addView(TextView(this).apply {
            text = "System prompt, connector guides, tools aur memory — sab app ke andar. " +
                "Account wale connector tabhi chalenge jab account official tareeke se connected ho."
            textSize = 14f
            setPadding(0, dp(4), 0, dp(12))
        })

        root.addView(backendStatusRow())

        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun tabButton(label: String, value: Tab): Button = Button(this).apply {
            text = label
            minHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { tab = value; render() }
        }
        tabRow.addView(tabButton("Connectors", Tab.CONNECTORS))
        tabRow.addView(tabButton("Tools", Tab.TOOLS))
        tabRow.addView(tabButton("Guides", Tab.DOCS))
        root.addView(tabRow)

        searchBox = EditText(this).apply {
            hint = "Search karo — jaise instagram, gmail, calculator"
            minHeight = dp(48)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) = render()
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        root.addView(searchBox)

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(listBox)
        })

        setContentView(root)
        refreshBackendStatus()
        render()
    }

    override fun onResume() {
        super.onResume()
        // Login state may have changed while this screen was in background.
        if (::backendTitle.isInitialized) refreshBackendStatus()
    }

    /** Backend (Supabase) status card between subtitle and tabs. Tap = live connection test. */
    private fun backendStatusRow(): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(56)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ThemeManager.getThemeAccentColor(),
                context = this@AgentCoreActivity
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            backendTitle = TextView(this@AgentCoreActivity).apply {
                text = "Supabase Backend"
                textSize = 16f
                setTextColor(ThemeManager.getThemeAccentColor())
            }
            backendSub = TextView(this@AgentCoreActivity).apply { textSize = 13f }
            addView(backendTitle)
            addView(backendSub)
            setOnClickListener { testBackend() }
        }

    private fun refreshBackendStatus() {
        if (!::backendSub.isInitialized) return
        backendSub.text = SupabaseBackend.status(this).summary()
    }

    private fun testBackend() {
        backendSub.text = "Backend test ho raha hai…"
        Thread {
            val result = ToolRegistry.execute(this, "backend_test", "", approved = false, source = "chat")
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshBackendStatus()
                when (result) {
                    is ToolResult.Ok -> showDoc("Supabase Backend", result.output)
                    is ToolResult.Failed -> Toast.makeText(
                        this, result.error.userMessage, Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    private fun row(title: String, subtitle: String, onTap: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(56)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ThemeManager.getThemeAccentColor(),
                context = this@AgentCoreActivity
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            addView(TextView(this@AgentCoreActivity).apply {
                text = title; textSize = 16f
                setTextColor(ThemeManager.getThemeAccentColor())
            })
            if (subtitle.isNotEmpty()) addView(TextView(this@AgentCoreActivity).apply {
                text = subtitle; textSize = 13f
            })
            setOnClickListener { onTap() }
        }

    private fun render() {
        if (!::listBox.isInitialized) return
        listBox.removeAllViews()
        val query = if (::searchBox.isInitialized) searchBox.text.toString() else ""
        when (tab) {
            Tab.CONNECTORS -> {
                val items = ConnectorRegistry.search(this, query)
                listBox.addView(TextView(this).apply {
                    text = "${items.size} connector guides app ke andar hain. Kisi par tap karke poori guide padho."
                    textSize = 13f; setPadding(0, dp(8), 0, dp(8))
                })
                items.forEach { c ->
                    listBox.addView(row(c.title, "Guide padho — account connect karne ka sahi tareeka aur limits") {
                        showDoc(c.title, ConnectorRegistry.readDoc(this, c))
                    })
                }
            }
            Tab.TOOLS -> {
                val q = query.trim().lowercase()
                ToolRegistry.all()
                    .filter { q.isEmpty() || it.name.contains(q) || it.description.lowercase().contains(q) }
                    .forEach { tool ->
                        val badge = when {
                            tool.requiresApproval -> "Approval lagega"
                            tool.write -> "Device par likhega"
                            else -> "Sirf padhega"
                        }
                        listBox.addView(row(tool.name, "${tool.description} · $badge") { runTool(tool) })
                    }
            }
            Tab.DOCS -> {
                val docs = listOf(
                    "JARVIS System Prompt" to "agent/JARVIS-SYSTEM-PROMPT.md",
                    "Persona" to "agent/persona.md",
                    "Operating Notes" to "agent/operating-notes.md",
                    "Final Guide — Error-Free Integrate" to "agent/guides/FINAL-Guide-Skills-Integrate.txt",
                    "Skills Execute Guide" to "agent/guides/Skills-Execute-Guide.txt",
                    "Memory Template" to "agent/memory-template.md"
                )
                val q = query.trim().lowercase()
                docs.filter { q.isEmpty() || it.first.lowercase().contains(q) }.forEach { (title, path) ->
                    listBox.addView(row(title, path) { showDoc(title, ConnectorRegistry.readAsset(this, path)) })
                }
            }
        }
        if (listBox.childCount == 0) {
            listBox.addView(TextView(this).apply {
                text = "Kuch nahi mila. Dusra naam try karo."
                textSize = 14f; setPadding(0, dp(16), 0, 0)
            })
        }
    }

    private fun showDoc(title: String, body: String) {
        val scroll = ScrollView(this).apply {
            addView(TextView(this@AgentCoreActivity).apply {
                text = body; textSize = 13f; setPadding(dp(16), dp(16), dp(16), dp(16))
                setTextIsSelectable(true)
            })
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("Band karo", null)
            .show()
    }

    private fun runTool(tool: AgentTool) {
        val input = EditText(this).apply {
            hint = tool.inputHint
            minHeight = dp(48)
        }
        val needsInput = tool.name !in setOf("date_time", "recall", "backend_test")
        val builder = AlertDialog.Builder(this)
            .setTitle(tool.name)
            .setMessage(tool.description + if (tool.requiresApproval) "\n\nYe kaam tumhari approval se hoga." else "")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Chalao") { _, _ ->
                val text = if (needsInput) input.text.toString() else ""
                Thread {
                    val result = ToolRegistry.execute(this, tool.name, text, approved = true)
                    runOnUiThread {
                        when (result) {
                            is ToolResult.Ok -> showDoc(tool.name, result.output)
                            is ToolResult.Failed -> Toast.makeText(
                                this, result.error.userMessage, Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }.start()
            }
        if (needsInput) builder.setView(input)
        builder.show()
    }
}
