package com.jarvis.assistant.ui.connectors

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.skills.LibrarySkill
import com.jarvis.assistant.skills.Skill
import com.jarvis.assistant.skills.SkillParser
import com.jarvis.assistant.skills.SkillPermissionManager
import com.jarvis.assistant.skills.SkillPromptIndex
import com.jarvis.assistant.skills.SkillStore
import com.jarvis.assistant.ui.Debouncer
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.glass.GlassMode
import com.jarvis.assistant.ui.glass.SettingsGlassKit
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.ui.settings.UiKit
import com.jarvis.assistant.ui.skills.SkillStoreActivity
import com.jarvis.assistant.util.JarvisFonts
import java.text.NumberFormat

/**
 * Skills manager: prompt-budget meter, category chips, debounced search, full playbook previews,
 * bulk enable/disable controls, custom editor, import/export, Try-in-Chat shortcut, and Skill Store link.
 */
class SkillsTab(private val activity: AppCompatActivity, private val importFile: () -> Unit) {
    private val store = SkillStore.get(activity)
    private val permissions by lazy { SkillPermissionManager.get(activity) }
    private val library by lazy { store.library() }
    private val budgetBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val chipRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private var query = ""
    private var selectedChip = CHIP_ALL
    private var openCategory: String? = null

    fun attach(body: LinearLayout) {
        body.addView(label("Skills are reusable playbooks. Toggle ON only the ones Jarvis should keep ready.", 12.5f, muted = true))

        // Live prompt-budget meter
        (budgetBox.parent as? ViewGroup)?.removeView(budgetBox)
        body.addView(budgetBox, fullWidthGap(10, topDp = 10))

        // Primary actions row
        val buttons = UiKit.row(activity)
        buttons.addView(
            makeButton("+ New Skill", outlined = false) { editor() },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
        )
        buttons.addView(
            makeButton("Import File", outlined = true) { importFile() },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
        )
        buttons.addView(
            makeButton("Skill Store", outlined = true) { openSkillStore() },
            LinearLayout.LayoutParams(0, dp(48), 1f)
        )
        body.addView(buttons, fullWidthGap(10))

        // Persistent debounced search
        val search = UiKit.input(activity, "Search skills, categories, or playbooks…", query).apply {
            typeface = JarvisFonts.regular
            textSize = 14f
            minHeight = dp(48)
            contentDescription = "Search skills"
        }
        val debouncer = Debouncer(search, 200L)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val next = s?.toString().orEmpty().trim()
                debouncer.submit {
                    if (!activity.isDestroyed && query != next) {
                        query = next
                        render()
                    }
                }
            }
        })
        body.addView(search, fullWidthGap(8))

        // Category filter chips
        (chipRow.parent as? ViewGroup)?.removeView(chipRow)
        val chipScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }
        body.addView(chipScroll, fullWidthGap(8))

        // Bulk toggle bar
        val bulkRow = UiKit.row(activity)
        bulkRow.addView(
            makeButton("Enable All", outlined = true) {
                store.setAllEnabled(true)
                toast("All installed skills enabled")
                render()
            },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) }
        )
        bulkRow.addView(
            makeButton("Disable All", outlined = true) {
                store.setAllEnabled(false)
                toast("All installed skills disabled")
                render()
            },
            LinearLayout.LayoutParams(0, dp(44), 1f)
        )
        body.addView(bulkRow, fullWidthGap(6))

        (list.parent as? ViewGroup)?.removeView(list)
        body.addView(list)
        render()
    }

    private fun chips(): List<String> {
        val libCategories = library.map { it.category }.distinct()
        return listOf(CHIP_ALL, CHIP_ENABLED, CHIP_INSTALLED, CHIP_BUILT_IN) + libCategories
    }

    private fun renderChips() {
        chipRow.removeAllViews()
        val accent = ChatThemeColors.accent(activity)
        val muted = ChatThemeColors.textSecondary(activity)
        val chipBg = ChatThemeColors.chipBg(activity)
        val border = ChatThemeColors.cardBorder(activity)
        chips().forEach { cat ->
            val active = selectedChip == cat
            val chip = TextView(activity).apply {
                text = cat
                textSize = 12.5f
                typeface = if (active) JarvisFonts.semibold else JarvisFonts.medium
                setTextColor(if (active) ChatThemeColors.onAccent(activity, accent) else muted)
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = ChatThemeColors.cardDrawable(
                    activity,
                    fillColor = if (active) accent else chipBg,
                    strokeColor = if (active) accent else ColorUtils.setAlphaComponent(border, 90),
                    cornerRadiusDp = 22f,
                    strokeWidthDp = 1f
                )
                isClickable = true
                isFocusable = true
                LiquidMotion.pressFeel(this)
                setOnClickListener {
                    if (selectedChip != cat) {
                        selectedChip = cat
                        render()
                    }
                }
            }
            chipRow.addView(
                chip,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply {
                    marginEnd = dp(8)
                }
            )
        }
    }

    private fun renderBudgetBar() {
        budgetBox.removeAllViews()
        val enabled = store.enabledSkills()
        val voiceUsed = estimateBudgetChars(enabled, SkillPromptIndex.COMPACT_DESCRIPTION)
        val chatUsed = estimateBudgetChars(enabled, SkillParser.MAX_DESCRIPTION)
        val fmt = NumberFormat.getIntegerInstance()

        val card = themedCard()
        val header = UiKit.row(activity)
        header.addView(label("Prompt Budget", 13.5f, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(badge("${enabled.size} ON", ChatThemeColors.accent(activity)))
        card.addView(header, fullWidthGap(8))

        card.addView(budgetMeterRow("Voice (compact)", voiceUsed, SkillPromptIndex.COMPACT_BUDGET, fmt), fullWidthGap(8))
        card.addView(budgetMeterRow("Chat (full)", chatUsed, SkillPromptIndex.FULL_BUDGET, fmt), fullWidthGap(6))

        val overflowNote = when {
            voiceUsed > SkillPromptIndex.COMPACT_BUDGET ->
                "Voice exceeded: extra skills stay name-only in voice prompts (still callable with use_skill)."
            chatUsed > SkillPromptIndex.FULL_BUDGET ->
                "Chat exceeded: extra skills stay name-only to keep prompts lean."
            else ->
                "All enabled skills fit with full trigger descriptions in voice and chat."
        }
        card.addView(label(overflowNote, 11.5f, muted = true))
        budgetBox.addView(card)
    }

    private fun budgetMeterRow(title: String, used: Int, limit: Int, fmt: NumberFormat): LinearLayout {
        val ratio = (used.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
        val color = when {
            used > limit -> ChatThemeColors.error(activity)
            ratio >= 0.8f -> ChatThemeColors.warning(activity)
            else -> ChatThemeColors.success(activity)
        }
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val top = UiKit.row(activity)
        top.addView(label(title, 11.5f, muted = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(label("${fmt.format(used)} / ${fmt.format(limit)} chars", 11.5f, bold = true, mono = true))
        box.addView(top, fullWidthGap(4))

        val track = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            background = ChatThemeColors.cardDrawable(
                activity,
                fillColor = ChatThemeColors.sheetSubtleFillColor(activity),
                strokeColor = Color.TRANSPARENT,
                cornerRadiusDp = 4f,
                strokeWidthDp = 0f
            )
        }
        val fillWeight = ratio.coerceAtLeast(if (used > 0) 0.02f else 0f)
        if (fillWeight > 0f) {
            track.addView(
                View(activity).apply {
                    background = ChatThemeColors.cardDrawable(
                        activity,
                        fillColor = color,
                        strokeColor = Color.TRANSPARENT,
                        cornerRadiusDp = 4f,
                        strokeWidthDp = 0f
                    )
                },
                LinearLayout.LayoutParams(0, dp(6), fillWeight)
            )
        }
        if (fillWeight < 1f) {
            track.addView(View(activity), LinearLayout.LayoutParams(0, dp(6), 1f - fillWeight))
        }
        box.addView(track, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)))
        return box
    }

    private fun estimateBudgetChars(skills: List<Skill>, maxDesc: Int): Int =
        skills.take(SkillPromptIndex.MAX_SKILLS).sumOf { skill ->
            ("- " + skill.name + ": " + SkillParser.shorten(skill.description, maxDesc) + "\n").length
        }

    private fun matches(name: String, description: String, category: String = ""): Boolean =
        query.isEmpty() ||
            name.contains(query, ignoreCase = true) ||
            description.contains(query, ignoreCase = true) ||
            category.contains(query, ignoreCase = true)

    fun render() {
        renderBudgetBar()
        renderChips()
        list.removeAllViews()

        val installed = store.installed()
        val installedNames = installed.map { it.name }.toSet()
        val (builtIn, added) = installed.partition { it.builtIn }

        val showInstalled = selectedChip == CHIP_ALL || selectedChip == CHIP_ENABLED || selectedChip == CHIP_INSTALLED
        val showBuiltIn = selectedChip == CHIP_ALL || selectedChip == CHIP_ENABLED || selectedChip == CHIP_BUILT_IN
        val showLibrary = selectedChip != CHIP_ENABLED && selectedChip != CHIP_INSTALLED && selectedChip != CHIP_BUILT_IN

        var renderedAny = false

        if (showInstalled) {
            val filtered = added.filter {
                (selectedChip != CHIP_ENABLED || store.isEnabled(it.name)) && matches(it.name, it.description, "installed")
            }
            if (filtered.isNotEmpty() || selectedChip == CHIP_INSTALLED || selectedChip == CHIP_ALL) {
                sectionHeader("Installed (${filtered.size})", filtered.takeIf { it.isNotEmpty() })
                if (filtered.isEmpty()) {
                    list.addView(label("No installed custom/library skills match. Install from the library below or create your own.", 12f, muted = true).apply {
                        setPadding(dp(4), dp(2), dp(4), dp(8))
                    })
                } else {
                    filtered.forEach { installedRow(it) }
                    renderedAny = true
                }
            }
        }

        if (showLibrary) {
            val filteredLib = library.filter { entry ->
                (selectedChip == CHIP_ALL || entry.category == selectedChip) &&
                    matches(entry.name, entry.description, entry.category)
            }
            if (filteredLib.isNotEmpty()) {
                heading("Bundled Library (${filteredLib.size})")
                val grouped = filteredLib.groupBy { it.category }
                grouped.forEach { (category, entries) ->
                    val expanded = query.isNotEmpty() || selectedChip != CHIP_ALL || openCategory == category
                    list.addView(
                        makeButton("${if (expanded) "▾" else "▸"} $category (${entries.size})", outlined = true) {
                            openCategory = if (openCategory == category) null else category
                            render()
                        },
                        fullWidthGap(6)
                    )
                    if (expanded) {
                        entries.forEach { entry ->
                            renderedAny = true
                            libraryRow(entry, isInstalled = entry.name in installedNames)
                        }
                    }
                }
            }
        }

        if (showBuiltIn) {
            val filteredBuiltIn = builtIn.filter {
                (selectedChip != CHIP_ENABLED || store.isEnabled(it.name)) && matches(it.name, it.description, "built-in")
            }
            if (filteredBuiltIn.isNotEmpty()) {
                sectionHeader("Built-in (${filteredBuiltIn.size})", filteredBuiltIn)
                val expanded = query.isNotEmpty() || selectedChip == CHIP_BUILT_IN || selectedChip == CHIP_ENABLED || openCategory == CHIP_BUILT_IN
                list.addView(
                    makeButton("${if (expanded) "▾" else "▸"} Jarvis Built-in Playbooks (${filteredBuiltIn.size})", outlined = true) {
                        openCategory = if (openCategory == CHIP_BUILT_IN) null else CHIP_BUILT_IN
                        render()
                    },
                    fullWidthGap(6)
                )
                if (expanded) {
                    filteredBuiltIn.forEach { installedRow(it) }
                    renderedAny = true
                }
            }
        }

        if (!renderedAny && selectedChip == CHIP_ENABLED) {
            list.addView(label("No skills are currently enabled.", 12.5f, muted = true).apply { setPadding(dp(4), dp(12), dp(4), dp(8)) })
        }
    }

    private fun sectionHeader(title: String, skillsInSection: List<Skill>?) {
        val row = UiKit.row(activity).apply { setPadding(dp(4), dp(14), 0, dp(4)) }
        row.addView(
            TextView(activity).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.08f
                typeface = JarvisFonts.bold
                setTextColor(ChatThemeColors.textMuted(activity))
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (!skillsInSection.isNullOrEmpty()) {
            val enableAction = TextView(activity).apply {
                text = "ON"
                textSize = 11f
                typeface = JarvisFonts.semibold
                setTextColor(ChatThemeColors.accent(activity))
                minHeight = dp(44)
                minWidth = dp(44)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(4), dp(10), dp(4))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    skillsInSection.forEach { store.setEnabled(it.name, true) }
                    toast("Enabled ${skillsInSection.size} skills")
                    render()
                }
            }
            val disableAction = TextView(activity).apply {
                text = "OFF"
                textSize = 11f
                typeface = JarvisFonts.semibold
                setTextColor(ChatThemeColors.textMuted(activity))
                minHeight = dp(44)
                minWidth = dp(44)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(4), dp(8), dp(4))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    skillsInSection.forEach { store.setEnabled(it.name, false) }
                    toast("Disabled ${skillsInSection.size} skills")
                    render()
                }
            }
            row.addView(enableAction)
            row.addView(disableAction)
        }
        list.addView(row)
    }

    private fun installedRow(skill: Skill) {
        val card = themedCard()
        card.isClickable = true
        card.isFocusable = true
        LiquidMotion.pressFeel(card)
        card.setOnClickListener { previewSkill(skill) }

        val topRow = UiKit.row(activity)
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(skill.name, 14.5f, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(label(skill.description, 12f, muted = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        topRow.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })

        val toggle = SwitchCompat(activity).apply {
            isChecked = store.isEnabled(skill.name)
            contentDescription = "Enable or disable ${skill.name}"
            styleSwitch(this)
            setOnCheckedChangeListener { _, on ->
                store.setEnabled(skill.name, on)
                renderBudgetBar()
            }
        }
        topRow.addView(toggle)
        card.addView(topRow)

        val bottomRow = UiKit.row(activity).apply { setPadding(0, dp(6), 0, 0) }
        bottomRow.addView(
            badge(
                if (skill.builtIn) "Built-in" else "Installed",
                if (skill.builtIn) ChatThemeColors.secondary(activity) else ChatThemeColors.accent(activity)
            )
        )
        bottomRow.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        bottomRow.addView(makeButton("Preview", outlined = true) { previewSkill(skill) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply {
            if (!skill.builtIn) marginEnd = dp(6)
        })
        if (!skill.builtIn) {
            bottomRow.addView(makeDangerButton("Remove") { confirmUninstall(skill) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        }
        card.addView(bottomRow)
        list.addView(card)
    }

    private fun libraryRow(entry: LibrarySkill, isInstalled: Boolean) {
        val card = themedCard()
        card.isClickable = true
        card.isFocusable = true
        LiquidMotion.pressFeel(card)
        card.setOnClickListener { previewLibrarySkill(entry, isInstalled) }

        card.addView(label(entry.name, 14.5f, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(label(entry.description, 12f, muted = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val meta = UiKit.row(activity).apply { setPadding(0, dp(8), 0, 0) }
        meta.addView(label(entry.source, 11f, muted = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        meta.addView(
            makeButton(if (isInstalled) "Installed" else "Install", outlined = isInstalled) {
                if (isInstalled) {
                    store.find(entry.name)?.let { previewSkill(it) }
                } else {
                    store.installFromLibrary(entry)
                        .onSuccess { toast("${entry.name} installed"); render() }
                        .onFailure { toast(it.message ?: "Could not install skill") }
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44))
        )
        card.addView(meta)
        list.addView(card)
    }

    // ---- Playbook Preview Sheets --------------------------------------------------------------------------------

    private fun previewSkill(skill: Skill) {
        val sheet = BottomSheetDialog(activity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
        val scroll = ScrollView(activity).apply { isVerticalScrollBarEnabled = false }
        val root = sheetRoot()
        scroll.addView(root)
        sheet.setContentView(scroll)
        ChatThemeColors.applyBottomSheetSurface(sheet, scroll)

        addGrabber(root)
        root.addView(label(skill.name, 18f, bold = true))
        val tagRow = UiKit.row(activity).apply { setPadding(0, dp(6), 0, dp(8)) }
        tagRow.addView(badge(if (skill.builtIn) "Built-in" else "Installed", ChatThemeColors.accent(activity)))
        tagRow.addView(label("  ·  ${skill.body.length} chars", 11.5f, muted = true, mono = true))
        root.addView(tagRow)
        root.addView(label(skill.description, 13f, muted = true), fullWidthGap(10))

        // Enabled switch
        val swRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(6), dp(10), dp(6))
            background = ChatThemeColors.cardDrawable(
                activity,
                fillColor = ChatThemeColors.sheetCardFillColor(activity),
                strokeColor = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(activity), 90),
                cornerRadiusDp = 16f
            )
        }
        swRow.addView(label("Skill enabled", 14f, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        swRow.addView(SwitchCompat(activity).apply {
            isChecked = store.isEnabled(skill.name)
            styleSwitch(this)
            setOnCheckedChangeListener { _, on ->
                store.setEnabled(skill.name, on)
                render()
            }
        })
        root.addView(swRow, fullWidthGap(10))

        // Playbook body
        root.addView(playbookBox(skill.body), fullWidthGap(12))

        // Actions: Try in Chat + Export/Share
        val actions = UiKit.row(activity)
        actions.addView(
            makeButton("Try in Chat", outlined = false) {
                sheet.dismiss()
                tryInChat(skill.name)
            },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
        )
        actions.addView(
            makeButton("Export / Share", outlined = true) {
                shareSkill(skill.name, skill.description, skill.body)
            },
            LinearLayout.LayoutParams(0, dp(48), 1f)
        )
        root.addView(actions, fullWidthGap(8))

        if (!skill.builtIn) {
            val manageRow = UiKit.row(activity)
            manageRow.addView(
                makeButton("Edit", outlined = true) {
                    sheet.dismiss()
                    editor(skill.name, skill.description, skill.body)
                },
                LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
            )
            manageRow.addView(
                makeDangerButton("Uninstall") {
                    confirmUninstall(skill) { sheet.dismiss() }
                },
                LinearLayout.LayoutParams(0, dp(48), 1f)
            )
            root.addView(manageRow)
        }

        sheet.show()
    }

    private fun previewLibrarySkill(entry: LibrarySkill, isInstalled: Boolean) {
        val raw = runCatching {
            activity.assets.open("skill_library/${entry.name}.md").bufferedReader().use { it.readText() }
        }.getOrNull()
        val parsed = raw?.let { SkillParser.parse(it) }
        val bodyText = parsed?.body ?: "Preview unavailable."

        val sheet = BottomSheetDialog(activity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
        val scroll = ScrollView(activity).apply { isVerticalScrollBarEnabled = false }
        val root = sheetRoot()
        scroll.addView(root)
        sheet.setContentView(scroll)
        ChatThemeColors.applyBottomSheetSurface(sheet, scroll)

        addGrabber(root)
        root.addView(label(entry.name, 18f, bold = true))
        val tagRow = UiKit.row(activity).apply { setPadding(0, dp(6), 0, dp(8)) }
        tagRow.addView(badge(entry.category, ChatThemeColors.accent(activity)))
        tagRow.addView(label("  ·  ${entry.source}", 11.5f, muted = true))
        root.addView(tagRow)
        root.addView(label(entry.description, 13f, muted = true), fullWidthGap(10))
        root.addView(playbookBox(bodyText), fullWidthGap(12))

        val actions = UiKit.row(activity)
        actions.addView(
            makeButton(if (isInstalled) "Installed — Try in Chat" else "Install Skill", outlined = false) {
                if (isInstalled) {
                    sheet.dismiss()
                    tryInChat(entry.name)
                } else {
                    store.installFromLibrary(entry)
                        .onSuccess {
                            sheet.dismiss()
                            toast("${entry.name} installed")
                            render()
                        }
                        .onFailure { toast(it.message ?: "Could not install skill") }
                }
            },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
        )
        actions.addView(
            makeButton("Share", outlined = true) {
                shareSkill(entry.name, entry.description, bodyText)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48))
        )
        root.addView(actions)
        sheet.show()
    }

    private fun playbookBox(body: String): LinearLayout {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(12)
            setPadding(p, p, p, p)
            background = ChatThemeColors.cardDrawable(
                activity,
                fillColor = ChatThemeColors.sheetCardFillColor(activity),
                strokeColor = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(activity), 85),
                cornerRadiusDp = 16f
            )
            addView(
                TextView(activity).apply {
                    text = body
                    textSize = 12f
                    typeface = JarvisFonts.mono
                    setTextColor(ChatThemeColors.textSecondary(activity))
                    setTextIsSelectable(true)
                }
            )
        }
    }

    private fun tryInChat(skillName: String) {
        val prompt = "Use the $skillName skill and follow its steps."
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("JARVIS skill prompt", prompt))
        toast("Prompt copied — paste in Chat to run $skillName")
        val intent = Intent(activity, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_CHAT)
        runCatching { activity.startActivity(intent) }
    }

    private fun shareSkill(name: String, description: String, body: String) {
        val jsonBundle = runCatching {
            permissions.exportSkillJson(skillId = name, name = name, description = description, body = body)
        }.getOrElse {
            "---\nname: $name\ndescription: $description\n---\n$body\n"
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "JARVIS Skill: $name")
            putExtra(Intent.EXTRA_TEXT, jsonBundle)
        }
        runCatching {
            activity.startActivity(Intent.createChooser(intent, "Export $name"))
        }.onFailure { toast("No share target available") }
    }

    private fun openSkillStore() {
        runCatching { activity.startActivity(Intent(activity, SkillStoreActivity::class.java)) }
            .onFailure { toast("Skill Store is unavailable") }
    }

    private fun confirmUninstall(skill: Skill, onDone: (() -> Unit)? = null) {
        MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Uninstall ${skill.name}?")
            .setMessage("Remove this skill playbook from your device? You can reinstall it anytime from the library or store.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Uninstall") { _, _ ->
                store.uninstall(skill.name)
                toast("${skill.name} removed")
                onDone?.invoke()
                render()
            }
            .show()
    }

    /** Custom skill editor: name, trigger description, and step-by-step instructions. */
    fun editor(name: String = "", description: String = "", steps: String = "") {
        val nameField = UiKit.input(activity, "Name (e.g. my-resume-writer)", name)
        val whenField = UiKit.input(activity, "When to use it (max 140 chars)", description)
        val stepsField = UiKit.input(activity, "Step-by-step instructions for Jarvis", steps).apply {
            setSingleLine(false)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 6
            maxLines = 12
            gravity = Gravity.TOP
        }
        val dialog = MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(if (name.isBlank()) "New Custom Skill" else "Edit Skill")
            .setView(
                ScrollView(activity).apply {
                    addView(
                        UiKit.form(
                            activity,
                            nameField, UiKit.gap(activity, 8),
                            whenField, UiKit.gap(activity, 8),
                            stepsField
                        )
                    )
                }
            )
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                store.saveCustom(nameField.text.toString(), whenField.text.toString(), stepsField.text.toString())
                    .onSuccess {
                        dialog.dismiss()
                        toast("${it.name} saved")
                        render()
                    }
                    .onFailure { toast(it.message ?: "Could not save skill") }
            }
        }
        dialog.show()
    }

    // ---- Styling primitives (zero static colors) ----------------------------------------------------------------

    private fun themedCard(): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        tag = SettingsGlassKit.CARD_TAG
        background = GlassMode.plainCardBackground(activity, dp(20).toFloat())
        val p = dp(14)
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(10) }
    }

    private fun heading(title: String) {
        list.addView(
            TextView(activity).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.08f
                typeface = JarvisFonts.bold
                setTextColor(ChatThemeColors.textMuted(activity))
                setPadding(dp(4), dp(14), 0, dp(6))
            }
        )
    }

    private fun label(text: String, sizeSp: Float, muted: Boolean = false, bold: Boolean = false, mono: Boolean = false): TextView =
        TextView(activity).apply {
            this.text = text
            textSize = sizeSp
            typeface = when {
                mono -> JarvisFonts.mono
                bold -> JarvisFonts.semibold
                else -> JarvisFonts.regular
            }
            setTextColor(if (muted) ChatThemeColors.textMuted(activity) else ChatThemeColors.textPrimary(activity))
        }

    private fun badge(text: String, color: Int): TextView = TextView(activity).apply {
        this.text = text
        textSize = 10.5f
        typeface = JarvisFonts.semibold
        setTextColor(ChatThemeColors.readableInkOverTint(activity, color, 0.14f))
        setPadding(dp(8), dp(3), dp(8), dp(3))
        background = ChatThemeColors.cardDrawable(
            activity,
            fillColor = ColorUtils.setAlphaComponent(color, 26),
            strokeColor = ColorUtils.setAlphaComponent(color, 90),
            cornerRadiusDp = 10f
        )
    }

    private fun makeButton(text: String, outlined: Boolean, onClick: () -> Unit): TextView {
        val accent = ChatThemeColors.accent(activity)
        val primary = ChatThemeColors.textPrimary(activity)
        val border = ChatThemeColors.cardBorder(activity)
        return TextView(activity).apply {
            this.text = text
            textSize = 12.5f
            typeface = JarvisFonts.semibold
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextColor(if (outlined) primary else ChatThemeColors.onAccent(activity, accent))
            background = ChatThemeColors.cardDrawable(
                activity,
                fillColor = if (outlined) ColorUtils.setAlphaComponent(primary, 14) else accent,
                strokeColor = if (outlined) ColorUtils.setAlphaComponent(border, 130) else accent,
                cornerRadiusDp = 14f
            )
            isClickable = true
            isFocusable = true
            LiquidMotion.pressFeel(this)
            setOnClickListener { onClick() }
        }
    }

    private fun makeDangerButton(text: String, onClick: () -> Unit): TextView {
        val err = ChatThemeColors.error(activity)
        return TextView(activity).apply {
            this.text = text
            textSize = 12.5f
            typeface = JarvisFonts.semibold
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextColor(err)
            background = ChatThemeColors.cardDrawable(
                activity,
                fillColor = ColorUtils.setAlphaComponent(err, 20),
                strokeColor = ColorUtils.setAlphaComponent(err, 110),
                cornerRadiusDp = 14f
            )
            isClickable = true
            isFocusable = true
            LiquidMotion.pressFeel(this)
            setOnClickListener { onClick() }
        }
    }

    private fun styleSwitch(switch: SwitchCompat) {
        val accent = ChatThemeColors.accent(activity)
        val muted = ChatThemeColors.textMuted(activity)
        val subtle = ChatThemeColors.sheetSubtleFillColor(activity)
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        switch.trackTintList = ColorStateList(
            states,
            intArrayOf(
                ColorUtils.setAlphaComponent(accent, 130),
                ColorUtils.blendARGB(subtle, muted, 0.35f)
            )
        )
        switch.thumbTintList = ColorStateList(
            states,
            intArrayOf(accent, ChatThemeColors.textSecondary(activity))
        )
        switch.minHeight = dp(48)
        switch.minWidth = dp(48)
    }

    private fun sheetRoot(): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(24))
    }

    private fun addGrabber(root: LinearLayout) {
        root.addView(
            View(activity).apply {
                background = ChatThemeColors.cardDrawable(
                    activity,
                    fillColor = ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(activity), 64),
                    strokeColor = Color.TRANSPARENT,
                    cornerRadiusDp = 2f,
                    strokeWidthDp = 0f
                )
            },
            LinearLayout.LayoutParams(dp(42), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(14)
            }
        )
    }

    private fun fullWidthGap(bottomDp: Int, topDp: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(topDp)
            bottomMargin = dp(bottomDp)
        }

    private fun dp(value: Int) = UiKit.dp(activity, value)

    private fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()

    private companion object {
        const val CHIP_ALL = "All"
        const val CHIP_ENABLED = "Enabled"
        const val CHIP_INSTALLED = "Installed"
        const val CHIP_BUILT_IN = "Built-in"
    }
}
