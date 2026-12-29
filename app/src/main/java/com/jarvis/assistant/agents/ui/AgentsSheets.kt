package com.jarvis.assistant.agents.ui

import android.app.Activity
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.agents.core.AgentRegistry
import com.jarvis.assistant.agents.model.AgentCustomModel
import com.jarvis.assistant.agents.model.AgentCustomProvider
import com.jarvis.assistant.agents.model.AgentKind
import com.jarvis.assistant.agents.model.AgentModelInfo
import com.jarvis.assistant.agents.model.AgentRuntimeMode
import com.jarvis.assistant.agents.model.OpenCodeReleaseInfo
import com.jarvis.assistant.agents.opencode.OpenCodeAgentBackend
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Complete functional BottomSheets for JARVIS Agents Mode:
 * 1. Agent Picker (all 6 AgentKind entries; honest status for non-OpenCode agents)
 * 2. Sessions Manager (list, resume, new, rename, fork, delete)
 * 3. Composer Model & Provider Picker (dynamic catalog, search, provider chips, capabilities, variants)
 * 4. Custom Provider Editor (OpenAI / OpenAI-Responses / Anthropic + encrypted vault key + real /models fetch)
 * 5. Runtime, Install (confirmed download size), Update, Uninstall, MCP & Diagnostics console
 */
object AgentsSheets {

    private fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).roundToInt()

    private fun makeSheet(activity: Activity, title: String, subtitle: String? = null): Triple<BottomSheetDialog, LinearLayout, LinearLayout> {
        val dlg = BottomSheetDialog(activity)
        val outer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 14), dp(activity, 18), dp(activity, 24))
        }
        val handle = View(activity).apply {
            val border = ChatThemeColors.cardBorder(activity)
            background = ChatThemeColors.pillDrawable(activity, border, border, 4f)
        }
        outer.addView(handle, LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(activity, 14)
        })
        outer.addView(TextView(activity).apply {
            text = title
            textSize = 18f
            setTextColor(ChatThemeColors.textPrimary(activity))
            typeface = JarvisFonts.bold
        })
        if (!subtitle.isNullOrBlank()) {
            outer.addView(TextView(activity).apply {
                text = subtitle
                textSize = 12f
                setTextColor(ChatThemeColors.textSecondary(activity))
                typeface = JarvisFonts.regular
                setPadding(0, dp(activity, 3), 0, dp(activity, 10))
            })
        }
        val scroll = ScrollView(activity).apply { overScrollMode = View.OVER_SCROLL_NEVER }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(activity, 6), 0, dp(activity, 12))
        }
        scroll.addView(body)
        outer.addView(scroll, LinearLayout.LayoutParams(-1, -2, 1f))
        ChatThemeColors.applyBottomSheetSurface(dlg, outer)
        dlg.setContentView(outer)
        return Triple(dlg, body, outer)
    }

    private fun actionPill(ctx: Context, label: String, primary: Boolean = false, onClick: () -> Unit): TextView {
        val accent = ChatThemeColors.accent(ctx)
        val bg = if (primary) accent else ChatThemeColors.sheetCardFillColor(ctx)
        val stroke = if (primary) accent else ChatThemeColors.cardBorder(ctx)
        val ink = if (primary) ChatThemeColors.onColor(accent) else ChatThemeColors.textPrimary(ctx)
        return TextView(ctx).apply {
            text = label
            textSize = 12.5f
            setTextColor(ink)
            typeface = JarvisFonts.semibold
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 44)
            setPadding(dp(ctx, 14), dp(ctx, 9), dp(ctx, 14), dp(ctx, 9))
            background = ChatThemeColors.cardDrawable(ctx, bg, stroke, 12f, 1f)
            setOnClickListener { onClick() }
        }
    }

    // -------------------------------------------------------------------------
    // 1. Agent Picker (multi-agent ready architecture; honest availability)
    // -------------------------------------------------------------------------
    fun showAgentPicker(activity: Activity, onSelected: (AgentKind) -> Unit) {
        val (dlg, body, _) = makeSheet(
            activity,
            "Select Coding Agent",
            "OpenCode is fully operational. Other Workspace agents are listed for readiness without mock stubs."
        )
        for (entry in AgentRegistry.listAll()) {
            val accent = ChatThemeColors.accent(activity)
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(activity, 64)
                setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12))
                background = ChatThemeColors.cardDrawable(
                    activity,
                    if (entry.operational) ColorUtils.blendARGB(ChatThemeColors.sheetCardFillColor(activity), accent, 0.14f)
                    else ChatThemeColors.sheetSubtleFillColor(activity),
                    if (entry.operational) accent else ChatThemeColors.cardBorder(activity),
                    14f,
                    if (entry.operational) 1.4f else 1f
                )
                setOnClickListener {
                    if (entry.operational) {
                        onSelected(entry.kind)
                        dlg.dismiss()
                    } else {
                        Toast.makeText(activity, "${entry.kind.displayName} is not yet integrated into JARVIS.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            val copy = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            copy.addView(TextView(activity).apply {
                text = entry.kind.displayName
                textSize = 14.5f
                setTextColor(ChatThemeColors.textPrimary(activity))
                typeface = JarvisFonts.semibold
            })
            copy.addView(TextView(activity).apply {
                text = entry.kind.tagline
                textSize = 11.5f
                setTextColor(ChatThemeColors.textSecondary(activity))
                typeface = JarvisFonts.regular
                setPadding(0, dp(activity, 3), 0, 0)
            })
            card.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            val badgeCol = if (entry.operational) ChatThemeColors.success(activity) else ChatThemeColors.textMuted(activity)
            card.addView(TextView(activity).apply {
                text = if (entry.operational) "LIVE" else "SOON"
                textSize = 10f
                setTextColor(ChatThemeColors.onColor(badgeCol))
                typeface = JarvisFonts.monoBold
                background = ChatThemeColors.pillDrawable(activity, badgeCol, badgeCol, 14f)
                setPadding(dp(activity, 8), dp(activity, 3), dp(activity, 8), dp(activity, 3))
            })
            body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 8) })
        }
        dlg.show()
    }

    // -------------------------------------------------------------------------
    // 2. Sessions Manager (create, resume, rename, fork, delete)
    // -------------------------------------------------------------------------
    fun showSessionsSheet(activity: Activity, backend: OpenCodeAgentBackend) {
        val (dlg, body, _) = makeSheet(
            activity,
            "OpenCode Sessions",
            "Stored independently from Main Chat history."
        )
        body.addView(actionPill(activity, "+ New OpenCode Session", primary = true) {
            backend.startNewChat()
            dlg.dismiss()
        }, LinearLayout.LayoutParams(-1, dp(activity, 46)).apply { bottomMargin = dp(activity, 12) })

        val currentId = backend.currentConversation.value?.id
        val list = backend.conversations.value
        if (list.isEmpty()) {
            body.addView(TextView(activity).apply {
                text = "No OpenCode sessions yet. Start a new chat above."
                textSize = 13f
                setTextColor(ChatThemeColors.textSecondary(activity))
                setPadding(dp(activity, 6), dp(activity, 18), dp(activity, 6), dp(activity, 18))
            })
        } else {
            val accent = ChatThemeColors.accent(activity)
            for (conv in list) {
                val selected = conv.id == currentId
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = ChatThemeColors.cardDrawable(
                        activity,
                        if (selected) ColorUtils.blendARGB(ChatThemeColors.sheetCardFillColor(activity), accent, 0.14f)
                        else ChatThemeColors.sheetCardFillColor(activity),
                        if (selected) accent else ChatThemeColors.cardBorder(activity),
                        14f,
                        if (selected) 1.4f else 1f
                    )
                    setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
                    setOnClickListener {
                        backend.selectConversation(conv.id)
                        dlg.dismiss()
                    }
                }
                val topRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                topRow.addView(TextView(activity).apply {
                    text = (if (conv.isActiveOnServer) "● " else "") + conv.title
                    textSize = 13.5f
                    setTextColor(ChatThemeColors.textPrimary(activity))
                    typeface = JarvisFonts.semibold
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (conv.modelId.isNotBlank()) {
                    topRow.addView(TextView(activity).apply {
                        text = conv.modelId.substringAfter('/')
                        textSize = 10f
                        setTextColor(accent)
                        typeface = JarvisFonts.monoBold
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                card.addView(topRow)
                val subRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(activity, 6), 0, 0)
                }
                subRow.addView(actionPill(activity, "Rename") {
                    val input = EditText(activity).apply { setText(conv.title); setSingleLine() }
                    MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                        .setTitle("Rename Session")
                        .setView(input)
                        .setPositiveButton("Save") { _, _ ->
                            backend.renameConversation(conv.id, input.text?.toString().orEmpty())
                            dlg.dismiss()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }, LinearLayout.LayoutParams(0, dp(activity, 36), 1f).apply { marginEnd = dp(activity, 6) })
                subRow.addView(actionPill(activity, "Fork") {
                    backend.forkConversation(conv.id)
                    dlg.dismiss()
                }, LinearLayout.LayoutParams(0, dp(activity, 36), 0.8f).apply { marginEnd = dp(activity, 6) })
                subRow.addView(actionPill(activity, "Delete") {
                    MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                        .setTitle("Delete Session?")
                        .setMessage("Remove '${conv.title}' from OpenCode and local cache?")
                        .setPositiveButton("Delete") { _, _ ->
                            backend.deleteConversation(conv.id)
                            dlg.dismiss()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }, LinearLayout.LayoutParams(0, dp(activity, 36), 0.9f))
                card.addView(subRow)
                body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 8) })
            }
        }
        dlg.show()
    }

    // -------------------------------------------------------------------------
    // 3. Composer Model & Provider Picker (REAL dynamic catalog + search + capabilities)
    // -------------------------------------------------------------------------
    fun showModelProviderSheet(
        activity: Activity,
        lifecycleOwner: LifecycleOwner,
        backend: OpenCodeAgentBackend
    ) {
        val (dlg, body, _) = makeSheet(
            activity,
            "Model & Provider",
            "Live catalog discovered from OpenCode — zero hardcoded model lists."
        )
        val topActions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        topActions.addView(actionPill(activity, "↻ Refresh") {
            backend.refreshModels()
            Toast.makeText(activity, "Refreshing OpenCode catalog…", Toast.LENGTH_SHORT).show()
            dlg.dismiss()
        }, LinearLayout.LayoutParams(0, dp(activity, 44), 1f).apply { marginEnd = dp(activity, 8) })
        topActions.addView(actionPill(activity, "+ Custom Provider", primary = true) {
            dlg.dismiss()
            showCustomProviderEditor(activity, lifecycleOwner, backend, existing = null)
        }, LinearLayout.LayoutParams(0, dp(activity, 44), 1.3f))
        body.addView(topActions, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 10) })

        val searchBox = EditText(activity).apply {
            hint = "Search models or providers…"
            setSingleLine()
            setTextColor(ChatThemeColors.textPrimary(activity))
            setHintTextColor(ChatThemeColors.textMuted(activity))
            background = ChatThemeColors.cardDrawable(activity, ChatThemeColors.sheetCardFillColor(activity), ChatThemeColors.cardBorder(activity), 12f, 1f)
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
        }
        body.addView(searchBox, LinearLayout.LayoutParams(-1, dp(activity, 46)).apply { bottomMargin = dp(activity, 10) })

        // Active model reasoning variant selector (only if active model declares variants)
        val activeModelId = backend.selectedModelId.value
        val activeModel = backend.models.value.firstOrNull { it.id == activeModelId }
        if (activeModel != null && activeModel.variants.isNotEmpty()) {
            body.addView(TextView(activity).apply {
                text = "Reasoning effort (${activeModel.displayName})"
                textSize = 11.5f
                setTextColor(ChatThemeColors.textSecondary(activity))
                typeface = JarvisFonts.semibold
                setPadding(dp(activity, 2), 0, 0, dp(activity, 6))
            })
            val vScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
            val vRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val curVar = backend.selectedVariant.value
            val options = listOf<String?>(null) + activeModel.variants
            options.forEach { v ->
                val isOn = v == curVar
                vRow.addView(actionPill(activity, v ?: "Default", primary = isOn) {
                    backend.selectVariant(v)
                    dlg.dismiss()
                }, LinearLayout.LayoutParams(-2, dp(activity, 38)).apply { marginEnd = dp(activity, 6) })
            }
            vScroll.addView(vRow)
            body.addView(vScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 10) })
        }

        // Provider filter chips
        val chipScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        chipScroll.addView(chipRow)
        body.addView(chipScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 10) })

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(listBox)

        // Custom providers list with Edit/Delete
        val customList = backend.customProviders.value
        if (customList.isNotEmpty()) {
            body.addView(TextView(activity).apply {
                text = "Saved Custom Providers"
                textSize = 11.5f
                setTextColor(ChatThemeColors.textSecondary(activity))
                typeface = JarvisFonts.semibold
                setPadding(dp(activity, 2), dp(activity, 14), 0, dp(activity, 6))
            })
            for (cp in customList) {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = ChatThemeColors.cardDrawable(activity, ChatThemeColors.sheetSubtleFillColor(activity), ChatThemeColors.cardBorder(activity), 12f, 1f)
                    setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 10), dp(activity, 8))
                }
                row.addView(TextView(activity).apply {
                    text = "${cp.name} (${cp.kind}) · ${cp.models.size} models"
                    textSize = 12f
                    setTextColor(ChatThemeColors.textPrimary(activity))
                    typeface = JarvisFonts.medium
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(actionPill(activity, "Edit") {
                    dlg.dismiss()
                    showCustomProviderEditor(activity, lifecycleOwner, backend, existing = cp)
                }, LinearLayout.LayoutParams(-2, dp(activity, 36)))
                body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 6) })
            }
        }

        val allModels = backend.models.value
        val providerEntries = (backend.providers.value.map { it.id to it.name } +
            allModels.map { it.providerId to it.providerName }).distinctBy { it.first }.sortedBy { it.second.lowercase() }
        var selectedProvider = backend.prefs.pickerProvider.value
        if (selectedProvider.isNotBlank() && providerEntries.none { it.first == selectedProvider }) {
            selectedProvider = ""
        }

        fun renderModels() {
            chipRow.removeAllViews()
            val chipItems = listOf("" to "All (${allModels.size})") + providerEntries
            for ((pid, pname) in chipItems) {
                val on = pid == selectedProvider
                chipRow.addView(actionPill(activity, pname, primary = on) {
                    selectedProvider = pid
                    backend.prefs.setPickerProvider(pid)
                    renderModels()
                }, LinearLayout.LayoutParams(-2, dp(activity, 36)).apply { marginEnd = dp(activity, 6) })
            }

            listBox.removeAllViews()
            val q = searchBox.text?.toString()?.trim()?.lowercase().orEmpty()
            val filtered = allModels.filter { m ->
                (selectedProvider.isBlank() || m.providerId == selectedProvider) &&
                    (q.isEmpty() || m.displayName.lowercase().contains(q) || m.id.lowercase().contains(q) || m.providerName.lowercase().contains(q))
            }
            if (filtered.isEmpty()) {
                listBox.addView(TextView(activity).apply {
                    text = if (allModels.isEmpty()) {
                        "No models discovered yet. Connect to a running OpenCode server and tap Refresh, or add a custom OpenAI/Anthropic provider."
                    } else {
                        "No models match '$q'."
                    }
                    textSize = 12.5f
                    setTextColor(ChatThemeColors.textSecondary(activity))
                    setPadding(dp(activity, 6), dp(activity, 14), dp(activity, 6), dp(activity, 14))
                })
                return
            }
            val accent = ChatThemeColors.accent(activity)
            for (m in filtered.take(160)) {
                val chosen = m.id == activeModelId
                val item = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = ChatThemeColors.cardDrawable(
                        activity,
                        if (chosen) ColorUtils.blendARGB(ChatThemeColors.sheetCardFillColor(activity), accent, 0.16f)
                        else ChatThemeColors.sheetCardFillColor(activity),
                        if (chosen) accent else ChatThemeColors.cardBorder(activity),
                        12f,
                        if (chosen) 1.4f else 1f
                    )
                    setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
                    setOnClickListener {
                        backend.selectModel(m.id)
                        dlg.dismiss()
                    }
                }
                val top = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                top.addView(TextView(activity).apply {
                    text = m.displayName
                    textSize = 13.5f
                    setTextColor(ChatThemeColors.textPrimary(activity))
                    typeface = JarvisFonts.semibold
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (chosen) {
                    top.addView(TextView(activity).apply {
                        text = "ACTIVE"
                        textSize = 9.5f
                        setTextColor(accent)
                        typeface = JarvisFonts.monoBold
                    })
                }
                item.addView(top)
                item.addView(TextView(activity).apply {
                    text = modelMetaLine(m)
                    textSize = 11f
                    setTextColor(ChatThemeColors.textSecondary(activity))
                    typeface = JarvisFonts.mono
                    setPadding(0, dp(activity, 3), 0, 0)
                })
                listBox.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 6) })
            }
            if (filtered.size > 160) {
                listBox.addView(TextView(activity).apply {
                    text = "Showing first 160 of ${filtered.size} models — narrow your search above."
                    textSize = 11f
                    setTextColor(ChatThemeColors.textMuted(activity))
                    setPadding(dp(activity, 4), dp(activity, 6), 0, 0)
                })
            }
        }

        val searchDebouncer = com.jarvis.assistant.ui.Debouncer(searchBox)
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = searchDebouncer.submit { renderModels() }
        })
        renderModels()
        dlg.show()
    }

    private fun modelMetaLine(m: AgentModelInfo): String = buildString {
        append(m.providerName)
        if (m.contextWindow > 0L) append(" · ").append(m.contextWindow / 1000L).append("k ctx")
        if (m.supportsTools) append(" · Tools")
        if (m.supportsImages) append(" · Vision")
        if (m.supportsReasoning) append(" · Reasoning")
        if (m.isFree) append(" · Free")
    }

    // -------------------------------------------------------------------------
    // 4. Custom Provider Editor (OpenAI / OpenAI-Responses / Anthropic)
    // -------------------------------------------------------------------------
    fun showCustomProviderEditor(
        activity: Activity,
        lifecycleOwner: LifecycleOwner,
        backend: OpenCodeAgentBackend,
        existing: AgentCustomProvider?
    ) {
        val (dlg, body, _) = makeSheet(
            activity,
            if (existing == null) "Add Custom Provider" else "Edit ${existing.name}",
            "API keys are encrypted in Android Keystore (or handled securely by your bridge) and never logged."
        )
        fun field(hintText: String, value: String, password: Boolean = false): EditText = EditText(activity).apply {
            hint = hintText
            setText(value)
            setSingleLine()
            if (password) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(ChatThemeColors.textPrimary(activity))
            setHintTextColor(ChatThemeColors.textMuted(activity))
            background = ChatThemeColors.cardDrawable(activity, ChatThemeColors.sheetCardFillColor(activity), ChatThemeColors.cardBorder(activity), 12f, 1f)
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
        }

        val etName = field("Provider name (e.g. OpenRouter, Local Ollama)", existing?.name.orEmpty())
        val etUrl = field("Base URL (https://api.example.com/v1)", existing?.baseUrl.orEmpty())
        val etKey = field(
            if (existing?.hasApiKey == true) "API key saved (${existing.apiKeyHint ?: "***"}) — blank keeps, '-' clears"
            else "API key (optional for local endpoints)",
            "",
            password = true
        )
        body.addView(etName, LinearLayout.LayoutParams(-1, dp(activity, 46)).apply { bottomMargin = dp(activity, 8) })

        var kind = existing?.kind ?: "openai"
        val kindRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val kindBtns = LinkedHashMap<String, TextView>()
        fun renderKinds() {
            kindBtns.forEach { (k, tv) ->
                val on = k == kind
                val acc = ChatThemeColors.accent(activity)
                tv.background = ChatThemeColors.cardDrawable(activity, if (on) acc else ChatThemeColors.sheetCardFillColor(activity), if (on) acc else ChatThemeColors.cardBorder(activity), 10f, 1f)
                tv.setTextColor(if (on) ChatThemeColors.onColor(acc) else ChatThemeColors.textPrimary(activity))
            }
        }
        for ((k, lbl) in listOf("openai" to "OpenAI", "openai-responses" to "Responses", "anthropic" to "Anthropic")) {
            val tv = actionPill(activity, lbl) { kind = k; renderKinds() }
            kindBtns[k] = tv
            kindRow.addView(tv, LinearLayout.LayoutParams(0, dp(activity, 40), 1f).apply { marginEnd = dp(activity, 6) })
        }
        renderKinds()
        body.addView(kindRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 8) })
        body.addView(etUrl, LinearLayout.LayoutParams(-1, dp(activity, 46)).apply { bottomMargin = dp(activity, 8) })
        body.addView(etKey, LinearLayout.LayoutParams(-1, dp(activity, 46)).apply { bottomMargin = dp(activity, 2) })
        val keyLinkHolder = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun refreshProviderKeyLink() {
            keyLinkHolder.removeAllViews()
            val match = com.jarvis.assistant.ui.common.ApiKeyLinks.providerKeyUrl(
                providerId = "",
                name = etName.text?.toString().orEmpty(),
                baseUrl = etUrl.text?.toString().orEmpty()
            ) ?: ("Find OpenAI-compatible API keys ↗" to "https://openrouter.ai/keys")
            keyLinkHolder.addView(
                com.jarvis.assistant.ui.common.ApiKeyLinks.createLinkView(activity, match.first, match.second)
            )
        }
        val linkWatcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = refreshProviderKeyLink()
        }
        etName.addTextChangedListener(linkWatcher)
        etUrl.addTextChangedListener(linkWatcher)
        refreshProviderKeyLink()
        body.addView(keyLinkHolder, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 8) })

        val discovered = ArrayList<AgentCustomModel>(existing?.models.orEmpty())
        val selectedIds = HashSet<String>(existing?.models?.map { it.id }.orEmpty())
        val modelsContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val statusTv = TextView(activity).apply {
            textSize = 11.5f
            setTextColor(ChatThemeColors.textSecondary(activity))
            setPadding(dp(activity, 2), dp(activity, 4), 0, dp(activity, 6))
        }

        fun renderDiscovered() {
            modelsContainer.removeAllViews()
            for (m in discovered.take(80)) {
                val cb = CheckBox(activity).apply {
                    isChecked = m.id in selectedIds
                    setTextColor(ChatThemeColors.textPrimary(activity))
                    text = buildString {
                        append(m.id)
                        if (m.contextLength > 0L) append(" (${m.contextLength / 1000L}k)")
                        if (m.images) append(" · Vision")
                        if (m.reasoning) append(" · Reason")
                        if (m.noTools) append(" · NoTools")
                    }
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedIds.add(m.id) else selectedIds.remove(m.id)
                    }
                }
                modelsContainer.addView(cb)
            }
        }
        renderDiscovered()

        body.addView(actionPill(activity, "Fetch Models from Endpoint") {
            val url = etUrl.text?.toString()?.trim().orEmpty()
            if (url.isBlank()) {
                statusTv.text = "Enter a base URL first."
                return@actionPill
            }
            statusTv.text = "Contacting endpoint /models…"
            lifecycleOwner.lifecycleScope.launch {
                backend.fetchCustomProviderModels(kind, url, etKey.text?.toString().orEmpty(), existing?.id.orEmpty())
                    .onSuccess { found ->
                        discovered.clear()
                        discovered.addAll(found)
                        if (selectedIds.isEmpty()) selectedIds.addAll(found.take(12).map { it.id })
                        statusTv.text = "Discovered ${found.size} models. Select which to save."
                        renderDiscovered()
                    }
                    .onFailure { e ->
                        statusTv.text = "Validation failed: ${e.message}"
                    }
            }
        }, LinearLayout.LayoutParams(-1, dp(activity, 44)).apply { bottomMargin = dp(activity, 6) })
        body.addView(statusTv)
        body.addView(modelsContainer)

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(actionPill(activity, "Save Provider", primary = true) {
            val name = etName.text?.toString()?.trim().orEmpty()
            val url = etUrl.text?.toString()?.trim().orEmpty()
            if (name.isBlank() || url.isBlank()) {
                Toast.makeText(activity, "Name and Base URL are required.", Toast.LENGTH_SHORT).show()
                return@actionPill
            }
            val chosenModels = discovered.filter { it.id in selectedIds }
            val keyInput = etKey.text?.toString()
            val req = AgentCustomProvider(
                id = existing?.id.orEmpty(),
                name = name,
                kind = kind,
                baseUrl = url,
                apiKey = if (existing == null || !keyInput.isNullOrBlank()) keyInput else null,
                models = chosenModels
            )
            lifecycleOwner.lifecycleScope.launch {
                backend.saveCustomProvider(req)
                    .onSuccess {
                        Toast.makeText(activity, "Saved $name", Toast.LENGTH_SHORT).show()
                        dlg.dismiss()
                    }
                    .onFailure { e ->
                        statusTv.text = "Save failed: ${e.message}"
                    }
            }
        }, LinearLayout.LayoutParams(0, dp(activity, 46), 1.4f).apply { marginEnd = dp(activity, 8) })

        if (existing != null) {
            btnRow.addView(actionPill(activity, "Delete") {
                lifecycleOwner.lifecycleScope.launch {
                    backend.deleteCustomProvider(existing.id)
                        .onSuccess {
                            Toast.makeText(activity, "Deleted ${existing.name}", Toast.LENGTH_SHORT).show()
                            dlg.dismiss()
                        }
                        .onFailure { e -> statusTv.text = "Delete failed: ${e.message}" }
                }
            }, LinearLayout.LayoutParams(0, dp(activity, 46), 0.7f))
        }
        body.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(activity, 12) })
        dlg.show()
    }

    // -------------------------------------------------------------------------
    // 5. Runtime, Install (explicit download confirmation!), MCP & Diagnostics
    // -------------------------------------------------------------------------
    fun showRuntimeAndSetupSheet(
        activity: Activity,
        lifecycleOwner: LifecycleOwner,
        backend: OpenCodeAgentBackend
    ) {
        val (dlg, body, _) = makeSheet(
            activity,
            "OpenCode Runtime & Setup",
            "Configure how JARVIS reaches OpenCode, manage installation safely, inspect diagnostics, and toggle MCP servers."
        )
        val prefs = backend.prefs

        // Runtime mode switcher
        body.addView(sectionTitle(activity, "RUNTIME MODE"))
        val modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val modeButtons = LinkedHashMap<AgentRuntimeMode, TextView>()
        var chosenMode = prefs.runtimeMode.value
        val etUrl = EditText(activity).apply {
            setSingleLine()
            setTextColor(ChatThemeColors.textPrimary(activity))
            setHintTextColor(ChatThemeColors.textMuted(activity))
            background = ChatThemeColors.cardDrawable(activity, ChatThemeColors.sheetCardFillColor(activity), ChatThemeColors.cardBorder(activity), 12f, 1f)
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
        }
        val etSecret = EditText(activity).apply {
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(ChatThemeColors.textPrimary(activity))
            setHintTextColor(ChatThemeColors.textMuted(activity))
            background = ChatThemeColors.cardDrawable(activity, ChatThemeColors.sheetCardFillColor(activity), ChatThemeColors.cardBorder(activity), 12f, 1f)
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
        }
        val etWorkDir = EditText(activity).apply {
            hint = "Project working directory (optional)"
            setText(prefs.workingDirectory.value)
            setSingleLine()
            setTextColor(ChatThemeColors.textPrimary(activity))
            setHintTextColor(ChatThemeColors.textMuted(activity))
            background = ChatThemeColors.cardDrawable(activity, ChatThemeColors.sheetCardFillColor(activity), ChatThemeColors.cardBorder(activity), 12f, 1f)
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
        }
        val modeNote = TextView(activity).apply {
            textSize = 11.5f
            setTextColor(ChatThemeColors.textSecondary(activity))
            setPadding(dp(activity, 2), dp(activity, 4), 0, dp(activity, 8))
        }

        val termuxGuideHolder = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun syncModeInputs() {
            val acc = ChatThemeColors.accent(activity)
            modeButtons.forEach { (m, tv) ->
                val on = m == chosenMode
                tv.background = ChatThemeColors.cardDrawable(activity, if (on) acc else ChatThemeColors.sheetCardFillColor(activity), if (on) acc else ChatThemeColors.cardBorder(activity), 10f, 1f)
                tv.setTextColor(if (on) ChatThemeColors.onColor(acc) else ChatThemeColors.textPrimary(activity))
            }
            modeNote.text = chosenMode.description
            termuxGuideHolder.removeAllViews()
            when (chosenMode) {
                AgentRuntimeMode.BRIDGE_HTTP -> {
                    etUrl.visibility = View.VISIBLE
                    etSecret.visibility = View.VISIBLE
                    etUrl.hint = "Bridge URL (e.g. http://127.0.0.1:4321)"
                    etUrl.setText(prefs.bridgeUrl.value)
                    etSecret.hint = if (prefs.hasBridgeToken()) "Bridge token saved — blank keeps" else "Bridge X-AG-Token / Bearer (optional)"
                }
                AgentRuntimeMode.DIRECT_OPENCODE -> {
                    etUrl.visibility = View.VISIBLE
                    etSecret.visibility = View.VISIBLE
                    etUrl.hint = "OpenCode URL (https://... or http://127.0.0.1:port)"
                    etUrl.setText(prefs.directServerUrl.value)
                    etSecret.hint = if (prefs.hasDirectPassword()) "Server password saved — blank keeps" else "OPENCODE_SERVER_PASSWORD"
                }
                AgentRuntimeMode.TERMUX_LOCAL -> {
                    etUrl.visibility = View.GONE
                    etSecret.visibility = View.GONE
                    termuxGuideHolder.addView(
                        com.jarvis.assistant.ui.connectors.TermuxSetupGuide.buildGuideView(
                            activity,
                            com.jarvis.assistant.ui.connectors.TermuxSetupGuide.Mode.OPENCODE_LOCAL
                        )
                    )
                }
            }
        }
        for (m in AgentRuntimeMode.entries) {
            val tv = actionPill(activity, m.label.replace(" ", "\n")) {
                chosenMode = m
                syncModeInputs()
            }.apply { textSize = 11f }
            modeButtons[m] = tv
            modeRow.addView(tv, LinearLayout.LayoutParams(0, dp(activity, 50), 1f).apply { marginEnd = dp(activity, 6) })
        }
        body.addView(modeRow)
        body.addView(modeNote)
        body.addView(termuxGuideHolder)
        body.addView(etUrl, LinearLayout.LayoutParams(-1, dp(activity, 46)).apply { bottomMargin = dp(activity, 8) })
        body.addView(etSecret, LinearLayout.LayoutParams(-1, dp(activity, 46)).apply { bottomMargin = dp(activity, 8) })
        body.addView(etWorkDir, LinearLayout.LayoutParams(-1, dp(activity, 46)).apply { bottomMargin = dp(activity, 10) })
        syncModeInputs()

        body.addView(actionPill(activity, "Connect to Workspace bridge") {
            lifecycleOwner.lifecycleScope.launch {
                val result = backend.importWorkspaceBridge()
                result.onSuccess {
                    chosenMode = AgentRuntimeMode.BRIDGE_HTTP
                    syncModeInputs()
                    backend.connect()
                    Toast.makeText(activity, "Connected to Workspace bridge", Toast.LENGTH_SHORT).show()
                    dlg.dismiss()
                }.onFailure { e ->
                    Toast.makeText(activity, "Workspace connection failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }, LinearLayout.LayoutParams(-1, dp(activity, 46)).apply { bottomMargin = dp(activity, 8) })

        body.addView(actionPill(activity, "Save & Connect", primary = true) {
            val isManualBridge = chosenMode == AgentRuntimeMode.BRIDGE_HTTP &&
                etSecret.text?.toString().orEmpty().isNotBlank()
            val shouldPin = chosenMode != AgentRuntimeMode.BRIDGE_HTTP || isManualBridge
            prefs.setRuntimeMode(chosenMode, userPinned = shouldPin)
            prefs.setWorkingDirectory(etWorkDir.text?.toString().orEmpty())
            val secret = etSecret.text?.toString().orEmpty()
            when (chosenMode) {
                AgentRuntimeMode.BRIDGE_HTTP -> {
                    prefs.clearWorkspaceBridgeHeaders()
                    prefs.setBridgeUrl(etUrl.text?.toString().orEmpty())
                    if (secret.isNotBlank()) prefs.saveBridgeToken(secret)
                }
                AgentRuntimeMode.DIRECT_OPENCODE -> {
                    prefs.setDirectServerUrl(etUrl.text?.toString().orEmpty())
                    if (secret.isNotBlank()) prefs.saveDirectPassword(secret)
                }
                AgentRuntimeMode.TERMUX_LOCAL -> Unit
            }
            backend.connect()
            dlg.dismiss()
        }, LinearLayout.LayoutParams(-1, dp(activity, 46)).apply { bottomMargin = dp(activity, 14) })

        // Diagnostics Card
        val d = backend.diagnostics.value
        val st = d.status
        body.addView(sectionTitle(activity, "STATUS & DIAGNOSTICS"))
        body.addView(TextView(activity).apply {
            text = buildString {
                append("Connection: ").append(d.connectionState.label).append('\n')
                append("Endpoint: ").append(d.endpointLabel).append('\n')
                append("Installed: ").append(if (st.installed) "Yes" else "No")
                st.version?.let { append(" (").append(it).append(')') }
                append('\n')
                st.archTarget?.let { append("Platform: ").append(it).append('\n') }
                st.glibcAvailable?.let { append("glibc loader: ").append(if (it) "Present" else "Missing").append('\n') }
                st.termuxInstalled?.let { append("Termux: ").append(if (it) "Installed" else "Missing").append(" · Perm: ").append(if (st.termuxPermissionGranted == true) "OK" else "Denied").append('\n') }
                append("SSE stream: ").append(if (d.eventStreamConnected) "Live" else "Closed").append('\n')
                append("Catalog: ").append(d.providerCount).append(" providers · ").append(d.modelCount).append(" models · ").append(d.sessionCount).append(" sessions")
                if (!d.lastError.isNullOrBlank()) append("\nLast error: ").append(d.lastError)
            }
            textSize = 11.5f
            setTextColor(ChatThemeColors.textPrimary(activity))
            typeface = JarvisFonts.mono
            setTextIsSelectable(true)
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
            background = ChatThemeColors.cardDrawable(activity, ChatThemeColors.sheetSubtleFillColor(activity), ChatThemeColors.cardBorder(activity), 12f, 1f)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 12) })

        // Server Lifecycle Controls
        body.addView(sectionTitle(activity, "RUNTIME PROCESS"))
        val procRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        procRow.addView(actionPill(activity, "Start") { backend.startRuntime(); dlg.dismiss() }, LinearLayout.LayoutParams(0, dp(activity, 44), 1f).apply { marginEnd = dp(activity, 6) })
        procRow.addView(actionPill(activity, "Restart") { backend.restartRuntime(); dlg.dismiss() }, LinearLayout.LayoutParams(0, dp(activity, 44), 1f).apply { marginEnd = dp(activity, 6) })
        procRow.addView(actionPill(activity, "Stop") { backend.stopRuntime(); dlg.dismiss() }, LinearLayout.LayoutParams(0, dp(activity, 44), 1f))
        body.addView(procRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 14) })

        // Install / Update / Uninstall (always confirms real download size before downloading!)
        body.addView(sectionTitle(activity, "OPENCODE INSTALLATION"))
        val instRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        instRow.addView(actionPill(activity, if (st.installed) "Check Update" else "Install OpenCode", primary = !st.installed) {
            if (!st.installed && prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
                backend.startBridgeInstall()
                dlg.dismiss()
                return@actionPill
            }
            lifecycleOwner.lifecycleScope.launch {
                val res = backend.checkForUpdates()
                res.onSuccess { rel -> confirmDownloadAndInstall(activity, rel, isUpdate = st.installed) {
                    backend.installOrUpdateConfirmed(rel, isUpdate = st.installed)
                    dlg.dismiss()
                } }.onFailure { e ->
                    Toast.makeText(activity, "Check failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }, LinearLayout.LayoutParams(0, dp(activity, 44), 1.4f).apply { marginEnd = dp(activity, 8) })
        instRow.addView(actionPill(activity, "Uninstall") {
            confirmUninstall(activity, backend, dlg)
        }, LinearLayout.LayoutParams(0, dp(activity, 44), 0.8f))
        body.addView(instRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 10) })

        // Active install/update log if any
        backend.cliJob.value?.let { job ->
            if (job.log.isNotBlank()) {
                body.addView(TextView(activity).apply {
                    text = "[${job.kind} ${if (job.running) "RUNNING" else "exit=${job.exitCode}"}]\n${job.log.takeLast(1400)}"
                    textSize = 10f
                    setTextColor(ChatThemeColors.textSecondary(activity))
                    typeface = JarvisFonts.mono
                    setTextIsSelectable(true)
                    setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 8))
                    background = ChatThemeColors.cardDrawable(activity, ChatThemeColors.sheetSubtleFillColor(activity), ChatThemeColors.cardBorder(activity), 10f, 1f)
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 12) })
            }
        }

        // MCP Servers (live in Workspace Bridge mode)
        body.addView(sectionTitle(activity, "MCP SERVERS"))
        if (prefs.runtimeMode.value != AgentRuntimeMode.BRIDGE_HTTP) {
            body.addView(TextView(activity).apply {
                text = "Remote MCP toggle/edit API is active when connected via Workspace Bridge mode."
                textSize = 11.5f
                setTextColor(ChatThemeColors.textSecondary(activity))
                setPadding(dp(activity, 2), dp(activity, 2), 0, dp(activity, 8))
            })
        } else {
            body.addView(actionPill(activity, "+ Add Remote MCP") {
                showAddMcpDialog(activity, lifecycleOwner, backend)
            }, LinearLayout.LayoutParams(-1, dp(activity, 42)).apply { bottomMargin = dp(activity, 8) })
            for (srv in backend.mcpServers.value) {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = ChatThemeColors.cardDrawable(activity, ChatThemeColors.sheetCardFillColor(activity), ChatThemeColors.cardBorder(activity), 10f, 1f)
                    setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 8), dp(activity, 6))
                }
                val sw = SwitchCompat(activity).apply {
                    text = "${srv.name} (${srv.status ?: srv.type})"
                    isChecked = srv.status != "disabled"
                    setTextColor(ChatThemeColors.textPrimary(activity))
                    ThemeManager.tintSwitch(this, ChatThemeColors.accent(activity))
                    setOnCheckedChangeListener { _, checked ->
                        lifecycleOwner.lifecycleScope.launch { backend.setMcpEnabled(srv.name, checked) }
                    }
                }
                row.addView(sw, LinearLayout.LayoutParams(0, dp(activity, 44), 1f))
                if (srv.saved) {
                    row.addView(actionPill(activity, "×") {
                        lifecycleOwner.lifecycleScope.launch { backend.removeMcp(srv.name) }
                    }, LinearLayout.LayoutParams(dp(activity, 44), dp(activity, 40)))
                }
                body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 6) })
            }
        }

        // Recent Redacted Logs
        if (d.recentLogs.isNotEmpty()) {
            body.addView(sectionTitle(activity, "RECENT LOGS (REDACTED)"))
            body.addView(TextView(activity).apply {
                text = d.recentLogs.takeLast(16).joinToString("\n")
                textSize = 10f
                setTextColor(ChatThemeColors.textSecondary(activity))
                typeface = JarvisFonts.mono
                setTextIsSelectable(true)
                setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 8))
                background = ChatThemeColors.cardDrawable(activity, ChatThemeColors.sheetSubtleFillColor(activity), ChatThemeColors.cardBorder(activity), 10f, 1f)
            })
        }

        dlg.show()
    }

    private fun confirmDownloadAndInstall(
        activity: Activity,
        rel: OpenCodeReleaseInfo,
        isUpdate: Boolean,
        onConfirm: () -> Unit
    ) {
        val action = if (isUpdate) "Update" else "Install"
        MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("$action OpenCode ${rel.version}?")
            .setMessage(
                "Package: ${rel.packageName}\n" +
                    "Platform: ${rel.targetPlatform}\n" +
                    "Download size: ${rel.sizeMbLabel}\n" +
                    "Integrity: ${if (!rel.integritySha512.isNullOrBlank()) "SHA-512 verified" else "Registry URL only"}\n\n" +
                    "Files stay inside ~/.opencode/bin. Continue?"
            )
            .setPositiveButton(action) { _, _ -> onConfirm() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmUninstall(activity: Activity, backend: OpenCodeAgentBackend, parentDlg: BottomSheetDialog) {
        MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Uninstall OpenCode")
            .setMessage("Choose whether to remove only JARVIS/user-owned binary files or also OpenCode's XDG data/login folders.")
            .setPositiveButton("Binary Only") { _, _ ->
                backend.uninstallConfirmed(deleteData = false)
                parentDlg.dismiss()
            }
            .setNeutralButton("Binary + Data") { _, _ ->
                backend.uninstallConfirmed(deleteData = true)
                parentDlg.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddMcpDialog(activity: Activity, lifecycleOwner: LifecycleOwner, backend: OpenCodeAgentBackend) {
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 12), dp(activity, 20), dp(activity, 4))
        }
        val etName = EditText(activity).apply { hint = "Server name"; setSingleLine() }
        val etUrl = EditText(activity).apply { hint = "https://mcp.example.com/sse"; setSingleLine() }
        col.addView(etName)
        col.addView(etUrl)
        MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Add Remote MCP Server")
            .setView(col)
            .setPositiveButton("Add") { _, _ ->
                val name = etName.text?.toString()?.trim().orEmpty()
                val url = etUrl.text?.toString()?.trim().orEmpty()
                if (name.isNotBlank() && url.isNotBlank()) {
                    lifecycleOwner.lifecycleScope.launch {
                        backend.addRemoteMcp(name, url, emptyMap())
                            .onSuccess { Toast.makeText(activity, "Added MCP $name", Toast.LENGTH_SHORT).show() }
                            .onFailure { Toast.makeText(activity, "MCP failed: ${it.message}", Toast.LENGTH_LONG).show() }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun sectionTitle(ctx: Context, title: String): TextView = TextView(ctx).apply {
        text = title
        textSize = 10.5f
        setTextColor(ChatThemeColors.accent(ctx))
        typeface = JarvisFonts.monoBold
        letterSpacing = 0.14f
        setPadding(dp(ctx, 2), dp(ctx, 8), 0, dp(ctx, 6))
    }
}
