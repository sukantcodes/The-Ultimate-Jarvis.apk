package com.jarvis.assistant.ui.skills

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.creation.skills.InstallStage
import com.jarvis.assistant.creation.skills.InstalledUniversalSkill
import com.jarvis.assistant.creation.skills.LicenseStatus
import com.jarvis.assistant.creation.skills.SecurityStatus
import com.jarvis.assistant.creation.skills.SkillCatalogEntry
import com.jarvis.assistant.creation.skills.SkillCategory
import com.jarvis.assistant.creation.skills.SkillDeliveryMode
import com.jarvis.assistant.creation.skills.SkillInstallProgress
import com.jarvis.assistant.creation.skills.UniversalSkillCatalog
import com.jarvis.assistant.creation.skills.UniversalSkillEngine
import com.jarvis.assistant.creation.skills.UniversalSkillRuntime
import com.jarvis.assistant.skills.CatalogEntry
import com.jarvis.assistant.skills.Skill
import com.jarvis.assistant.skills.SkillParser
import com.jarvis.assistant.skills.SkillPermissionManager
import com.jarvis.assistant.skills.SkillPermissionScope
import com.jarvis.assistant.skills.SkillStore
import com.jarvis.assistant.skills.lifetime.LifetimeSkills
import com.jarvis.assistant.skills.lifetime.SkillKind
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.premium.PremiumOptionList
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * JARVIS Skill Store Marketplace Hub — Black Liquid-Glass UI.
 * Unifies:
 *  - Featured / Popular / Recent / Installed marketplace discovery tabs
 *  - 8 Marketplace Categories (Frontend, 3D/Motion, Docs/PDF, Slides/ODF, Eng/QA, Browser, Files/Media, Voice)
 *  - Rich Skill Detail Inspector with Dependencies, Changelog, Per-Skill Isolated Permission Toggles,
 *    Custom Settings, Rollback, Install/Update progress, and Local SAF Import / Export.
 */
class SkillStoreActivity : AppCompatActivity() {

    private enum class MarketTab(val label: String) {
        FEATURED("Featured"),
        POPULAR("Popular"),
        RECENT("Recent"),
        INSTALLED("Installed")
    }

    private enum class MarketCategory(val label: String) {
        ALL("All"),
        FRONTEND("Frontend UI"),
        THREE_D_MOTION("3D & Motion"),
        DOCS_PDF("Docs & PDF"),
        SLIDES_ODF("Slides & ODF"),
        ENG_QA("Eng & QA"),
        BROWSER_WEB("Browser & Web"),
        FILES_MEDIA("Files & Media"),
        VOICE_LIFETIME("Voice & Lifetime")
    }

    private val store by lazy { SkillStore.get(applicationContext) }
    private val lifetime by lazy { LifetimeSkills.get(applicationContext) }
    private val creationEngine: UniversalSkillEngine by lazy { UniversalSkillRuntime.get(applicationContext) }
    private val permissionsMgr by lazy { SkillPermissionManager.get(applicationContext) }

    private lateinit var colors: ChatThemeColors
    private lateinit var content: LinearLayout
    private lateinit var tvProgressBanner: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var progressCard: LinearLayout

    private var catalog: List<CatalogEntry> = emptyList()
    private var catalogStatus: String = "Tap Sync / Refresh to update catalog."
    private var loading = false
    private var creationBusy = false
    private var creationProgress = SkillInstallProgress()
    private var query = ""
    private var activeTab = MarketTab.FEATURED
    private var activeCategory = MarketCategory.ALL
    private var pendingExportJson: String = ""

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) handleImportUri(uri)
    }

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null && pendingExportJson.isNotBlank()) {
            runCatching {
                contentResolver.openOutputStream(uri)?.use { it.write(pendingExportJson.toByteArray(Charsets.UTF_8)) }
                Toast.makeText(this, "Skill bundle exported successfully", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this, "Export failed: ${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        colors = ChatThemeColors.of(this)
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()

        val rootFrame = FrameLayout(this)
        rootFrame.addView(GlassBackdropView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(36))
        }

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnBack = TextView(this).apply {
            text = "←"
            textSize = 20f
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            setTextColor(colors.textPrimary)
            setOnClickListener { finish() }
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "Skill Marketplace"
            textSize = 22f
            typeface = JarvisFonts.display(this@SkillStoreActivity)
            setTextColor(colors.textPrimary)
        })
        titleCol.addView(TextView(this).apply {
            text = "Isolated Playbooks • Creation Packs • Least-Privilege Scopes"
            textSize = 11.5f
            setTextColor(colors.textSecondary)
        })
        header.addView(btnBack)
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(pillChip("+ Import", secondary, colors.cardBg) {
            importLauncher.launch(arrayOf("application/json", "text/markdown", "text/plain", "*/*"))
        })
        mainColumn.addView(header)

        // Search box
        mainColumn.addView(searchBox(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        // Marketplace Tabs
        val tabsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val tabsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, dp(4)) }
        MarketTab.entries.forEach { t ->
            tabsRow.addView(pillChip(t.label, accent, colors.cardBg) {
                activeTab = t
                render()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply { marginEnd = dp(6) })
        }
        tabsScroll.addView(tabsRow)
        mainColumn.addView(tabsScroll)

        // Categories Strip
        val catScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val catRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(2), 0, dp(8)) }
        MarketCategory.entries.forEach { cat ->
            catRow.addView(pillChip(cat.label, colors.textPrimary, colors.cardBg) {
                activeCategory = cat
                render()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply { marginEnd = dp(6) })
        }
        catScroll.addView(catRow)
        mainColumn.addView(catScroll)

        // Progress Indicator Card
        progressCard = card().apply { visibility = View.GONE }
        tvProgressBanner = text("", 12.5f, primary = true)
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
        }
        progressCard.addView(tvProgressBanner)
        progressCard.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).apply {
            topMargin = dp(6)
        })
        mainColumn.addView(progressCard)

        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mainColumn.addView(content)
        scroll.addView(mainColumn)
        rootFrame.addView(scroll)
        setContentView(rootFrame)

        catalog = store.cachedCatalog()
        if (catalog.isNotEmpty()) catalogStatus = "${catalog.size} catalog playbooks cached."
        lifecycleScope.launch {
            creationEngine.progress.collectLatest { p ->
                creationProgress = p
                updateProgressCard()
                render()
            }
        }
        render()
        refreshCatalog()
    }

    private fun searchBox() = EditText(this).apply {
        hint = "Search skills, Chromium, FLUX, 3D, PPTX, QA..."
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(colors.textPrimary)
        setHintTextColor(colors.textSecondary)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        background = ThemeManager.createDynamicCardDrawable(
            ColorUtils.setAlphaComponent(ThemeManager.getThemeAccentColor(), 80),
            colors.cardBg,
            16f,
            1f,
            this@SkillStoreActivity
        )
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim()?.lowercase().orEmpty()
                render()
            }
        })
    }

    private fun updateProgressCard() {
        val active = creationBusy || creationProgress.stage in setOf(
            InstallStage.PREPARING, InstallStage.DOWNLOADING, InstallStage.VERIFYING_SECURITY, InstallStage.INSTALLING
        )
        progressCard.visibility = if (active || creationProgress.failedSkills.isNotEmpty()) View.VISIBLE else View.GONE
        val msg = creationProgress.message.ifBlank { creationProgress.currentSkillName }
        tvProgressBanner.text = "${creationProgress.stage.name}: $msg"
        val pct = if (creationProgress.totalCount > 0) {
            (creationProgress.completedCount * 100 / creationProgress.totalCount).coerceIn(0, 100)
        } else 35
        progressBar.progress = pct
    }

    private fun matchesCategory(entry: SkillCatalogEntry): Boolean = when (activeCategory) {
        MarketCategory.ALL -> true
        MarketCategory.FRONTEND -> entry.category == SkillCategory.FRONTEND_DESIGN
        MarketCategory.THREE_D_MOTION -> entry.category == SkillCategory.THREE_D_WEB || entry.category == SkillCategory.ANIMATION_MOTION
        MarketCategory.DOCS_PDF -> entry.category == SkillCategory.DOCUMENT_PDF
        MarketCategory.SLIDES_ODF -> entry.category == SkillCategory.DOCUMENT_OOXML || entry.category == SkillCategory.DOCUMENT_ODF
        MarketCategory.ENG_QA -> entry.category == SkillCategory.SOFTWARE_ENGINEERING || entry.category == SkillCategory.TESTING_QA
        MarketCategory.BROWSER_WEB -> entry.triggers.any { "web" in it || "playwright" in it || "frontend" in it } || entry.category == SkillCategory.TESTING_QA
        MarketCategory.FILES_MEDIA -> entry.category == SkillCategory.ASSET_PIPELINE
        MarketCategory.VOICE_LIFETIME -> false
    }

    private fun render() {
        content.removeAllViews()
        val accent = ThemeManager.getThemeAccentColor()

        // Action Bar Card
        val quickCard = card()
        val quickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        quickRow.addView(button(if (creationBusy) "Syncing..." else "Sync Core Packs") {
            if (!creationBusy) syncCoreCreationPacks()
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        quickRow.addView(button("+ GitHub Repo") { askForCustomGitHubSkill() },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        quickRow.addView(button("+ Custom Skill") { askForLifetimeSkill() },
            LinearLayout.LayoutParams(0, dp(48), 1f))
        quickCard.addView(quickRow)
        content.addView(quickCard)

        val installedCreation = creationEngine.listInstalled()
        val installedById = installedCreation.associateBy { it.skillId }

        if (activeTab == MarketTab.INSTALLED) {
            renderInstalledView(installedCreation)
            return
        }

        // Universal Creation Catalog filtered by Tab, Category & Query
        var entries = UniversalSkillCatalog.entries.filter { entry ->
            matchesCategory(entry) && (
                query.isEmpty() ||
                    entry.name.lowercase().contains(query) ||
                    entry.description.lowercase().contains(query) ||
                    entry.canonicalRepository.lowercase().contains(query) ||
                    entry.triggers.any { it.lowercase().contains(query) }
                )
        }
        entries = when (activeTab) {
            MarketTab.FEATURED -> entries.filter { it.autoCoreApproved || it.priority >= 90 }.sortedByDescending { it.priority }
            MarketTab.POPULAR -> entries.sortedByDescending { it.priority }
            MarketTab.RECENT -> entries.reversed()
            MarketTab.INSTALLED -> entries
        }

        val catalogCard = card()
        catalogCard.addView(text("${activeTab.label} Creation Packs (${entries.size})", 17f, primary = true, bold = true))
        catalogCard.addView(text("Catalog v${UniversalSkillCatalog.CATALOG_VERSION} · Sandboxed skill permissions & SHA-256 verification", 11.5f, primary = false).apply {
            setPadding(0, dp(2), 0, dp(8))
        })
        if (entries.isEmpty()) {
            catalogCard.addView(text("No catalog skills match \"$query\" in ${activeCategory.label}.", 13f, primary = false))
        } else {
            entries.forEachIndexed { idx, entry ->
                if (idx > 0) catalogCard.addView(divider())
                catalogCard.addView(creationCatalogRow(entry, installedById[entry.id]))
            }
        }
        content.addView(catalogCard)

        // Voice / Lifetime Playbook Store section
        if (activeCategory == MarketCategory.ALL || activeCategory == MarketCategory.VOICE_LIFETIME) {
            renderPlaybooksCard()
        }
    }

    private fun renderInstalledView(installedCreation: List<InstalledUniversalSkill>) {
        val uniCard = card()
        uniCard.addView(text("Installed Creation Skills (${installedCreation.size})", 17f, primary = true, bold = true))
        val filtered = installedCreation.filter {
            query.isEmpty() || it.name.lowercase().contains(query) || it.repository.lowercase().contains(query)
        }
        if (filtered.isEmpty()) {
            uniCard.addView(text("No matching installed creation packs.", 13f, primary = false))
        } else {
            filtered.forEachIndexed { idx, sk ->
                if (idx > 0) uniCard.addView(divider())
                uniCard.addView(creationInstalledRow(sk))
            }
        }
        content.addView(uniCard)
        renderPlaybooksCard()
    }

    private fun renderPlaybooksCard() {
        val installedPlaybooks = store.installed().filter {
            query.isEmpty() || it.name.lowercase().contains(query) || it.description.lowercase().contains(query)
        }
        val playCard = card()
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(text("Playbook & Lifetime Skills (${installedPlaybooks.size})", 17f, primary = true, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(actionLink(if (loading) "Loading..." else "Refresh Repo") { refreshCatalog() })
        playCard.addView(top)

        installedPlaybooks.forEachIndexed { idx, sk ->
            if (idx > 0) playCard.addView(divider())
            playCard.addView(installedRow(sk))
        }

        val lifetimeSkills = lifetime.all().filter {
            query.isEmpty() || it.name.lowercase().contains(query) || it.description.lowercase().contains(query)
        }
        if (lifetimeSkills.isNotEmpty()) {
            playCard.addView(divider())
            playCard.addView(text("Lifetime Skills (${lifetimeSkills.size})", 14f, primary = true, bold = true).apply {
                setPadding(0, dp(10), 0, dp(4))
            })
            lifetimeSkills.forEach { ls ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = dp(52)
                }
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(text("${ls.name} (${ls.kind.label})", 14f, primary = true, bold = true))
                col.addView(text(ls.description.ifBlank { ls.body.take(80) }, 11.5f, primary = false))
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(actionLink("Permissions") {
                    openSkillPermissionDialog("lifetime:${ls.id}", ls.name, null)
                })
                row.addView(actionLink("Export") {
                    pendingExportJson = permissionsMgr.exportSkillJson("lifetime:${ls.id}", ls.name, ls.description, ls.body)
                    exportLauncher.launch("${ls.name.replace(" ", "_")}.jarvis-skill.json")
                })
                playCard.addView(row)
            }
        }

        if (catalog.isNotEmpty()) {
            playCard.addView(divider())
            playCard.addView(text("GitHub Store Index (${catalog.size})", 14f, primary = true, bold = true).apply {
                setPadding(0, dp(10), 0, dp(4))
            })
            catalog.filter {
                query.isEmpty() || it.name.lowercase().contains(query) || it.description.lowercase().contains(query)
            }.take(16).forEach { entry ->
                val installed = store.find(entry.name)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8), 0, dp(8))
                }
                val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                info.addView(text(entry.name, 14.5f, primary = true, bold = true))
                info.addView(text(entry.description, 12f, primary = false))
                row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val label = if (installed == null) "Install" else if (installed.updated != entry.updated) "Update" else "Ready"
                row.addView(button(label) {
                    if (label != "Ready") installFromStore(entry)
                })
                playCard.addView(row)
            }
        }
        content.addView(playCard)
    }

    private fun creationInstalledRow(skill: InstalledUniversalSkill): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(text(skill.name, 15f, primary = true, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(statusBadge(skill.securityStatus.name, skill.securityStatus == SecurityStatus.VERIFIED))
        info.addView(header)

        val granted = permissionsMgr.getGrantedScopes(skill.skillId, skill.category)
        info.addView(
            text(
                "${skill.category.name} · v${skill.commitHash.take(8)} · Scopes: ${granted.size}",
                11.5f,
                primary = false
            ).apply { setPadding(0, dp(2), dp(8), dp(4)) }
        )

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        actions.addView(actionLink("Details & Scopes") { showCreationSkillInspectDialog(skill) })
        if (!skill.rollbackCommitHash.isNullOrBlank()) {
            actions.addView(actionLink("Rollback") {
                lifecycleScope.launch {
                    val res = creationEngine.rollbackSkill(skill.skillId)
                    Toast.makeText(this@SkillStoreActivity, res.fold({ "Rolled back ${it.name}" }, { it.message ?: "Rollback failed" }), Toast.LENGTH_SHORT).show()
                    render()
                }
            })
        }
        if (skill.deliveryMode != SkillDeliveryMode.BUNDLED_APK) {
            actions.addView(actionLink("Remove") {
                lifecycleScope.launch {
                    creationEngine.removeSkill(skill.skillId)
                    render()
                }
            })
        }
        info.addView(actions)
        row.addView(info)

        val toggle = SwitchCompat(this).apply {
            minWidth = dp(48)
            minHeight = dp(48)
            isChecked = skill.enabled && !skill.quarantined
            isEnabled = !skill.quarantined
            ThemeManager.tintSwitch(this)
            contentDescription = "Enable creation skill ${skill.name}"
            setOnCheckedChangeListener { _, checked ->
                lifecycleScope.launch {
                    creationEngine.setSkillEnabled(skill.skillId, checked)
                    render()
                }
            }
        }
        row.addView(toggle)
        return row
    }

    private fun creationCatalogRow(entry: SkillCatalogEntry, installed: InstalledUniversalSkill?): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(text(entry.name, 15f, primary = true, bold = true))
        info.addView(
            text(
                "${entry.author} · ${entry.canonicalRepository} @ ${entry.pinnedCommitSha.take(8)} · ${entry.licenseSpdx}\n${entry.description}",
                12f,
                primary = false
            ).apply { setPadding(0, dp(2), dp(8), dp(2)) }
        )
        val metaLine = buildString {
            if (entry.dependencies.isNotEmpty()) append("Deps: ${entry.dependencies.joinToString()} · ")
            append("Formats: ${entry.supportedFormats.joinToString()}")
        }
        info.addView(text(metaLine, 11f, primary = false))
        info.setOnClickListener {
            if (installed != null) {
                showCreationSkillInspectDialog(installed)
            } else {
                showCatalogPreviewDialog(entry)
            }
        }
        row.addView(info)

        val label = when {
            installed == null -> "Install"
            installed.commitHash != entry.pinnedCommitSha -> "Update"
            else -> "Open"
        }
        val btn = button(label) {
            if (installed != null && label == "Open") {
                showCreationSkillInspectDialog(installed)
                return@button
            }
            if (creationBusy) return@button
            if (entry.licenseStatus == LicenseStatus.UNSPECIFIED_LICENSE) {
                PremiumDialog.confirm(
                    this,
                    "Verify Unspecified License",
                    "${entry.canonicalRepository} has no explicit SPDX LICENSE file. ${entry.licenseNote}\n\nProceed with security-scanned private installation?",
                    "Approve & Install",
                    "Cancel",
                    isDestructive = false
                ) { ok -> if (ok) installCatalogSkill(entry.id, approveUnlicensed = true) }
            } else {
                installCatalogSkill(entry.id, approveUnlicensed = false)
            }
        }
        row.addView(btn)
        return row
    }

    private fun showCatalogPreviewDialog(entry: SkillCatalogEntry) {
        val msg = buildString {
            appendLine("Author: ${entry.author}")
            appendLine("Repository: ${entry.canonicalRepository}")
            appendLine("Pinned Commit: ${entry.pinnedCommitSha}")
            appendLine("Category: ${entry.category.name}")
            appendLine("License: ${entry.licenseSpdx} (${entry.licenseNote})")
            appendLine("Dependencies: ${entry.dependencies.ifEmpty { listOf("None (Standalone)") }.joinToString()}")
            appendLine("Runtime Requirements: ${entry.runtimeRequirements.ifEmpty { listOf("Android Built-in") }.joinToString()}")
            appendLine("\nDescription:\n${entry.description}")
        }
        PremiumDialog.confirm(
            this,
            entry.name,
            msg.trim(),
            "Install Skill",
            "Close",
            isDestructive = false
        ) { install ->
            if (install) installCatalogSkill(entry.id, entry.licenseStatus == LicenseStatus.UNSPECIFIED_LICENSE)
        }
    }

    private fun showCreationSkillInspectDialog(skill: InstalledUniversalSkill) {
        val body = creationEngine.readSkillInstructions(skill.skillId)
            ?: "Skill content unavailable or quarantined (${skill.securityStatus})."
        val granted = permissionsMgr.getGrantedScopes(skill.skillId, skill.category)
        val details = buildString {
            appendLine("ID: ${skill.skillId} | Category: ${skill.category.name}")
            appendLine("Author: ${skill.author} | Version/SHA: ${skill.commitHash}")
            appendLine("License: ${skill.licenseSpdx} (${skill.licenseStatus})")
            appendLine("Security: ${skill.securityStatus} | Compatibility: ${skill.compatibilityStatus}")
            appendLine("Dependencies: ${skill.dependencies.ifEmpty { listOf("None") }.joinToString()}")
            appendLine("Isolated Scopes Active (${granted.size}): ${granted.joinToString { it.label }.ifBlank { "None (Sandbox strictly restricted)" }}")
            val customCfg = permissionsMgr.getCustomConfig(skill.skillId)
            if (customCfg.isNotBlank()) appendLine("Custom Config: $customCfg")
            if (skill.updateHistory.isNotEmpty()) {
                appendLine("\nChangelog / History:")
                skill.updateHistory.takeLast(5).forEach { appendLine("- ${it.action}: ${it.summary}") }
            }
            appendLine("\n--- Playbook Preview ---\n")
            append(body.take(2600))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        box.addView(TextView(this).apply {
            text = details
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(colors.textPrimary)
            setTextIsSelectable(true)
        })
        val scroller = ScrollView(this).apply { addView(box) }
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(skill.name)
            .setView(scroller)
            .setPositiveButton("Permissions & Config") { _, _ ->
                openSkillPermissionDialog(skill.skillId, skill.name, skill.category)
            }
            .setNeutralButton("Export JSON") { _, _ ->
                pendingExportJson = permissionsMgr.exportSkillJson(skill.skillId, skill.name, skill.description, body, skill.category)
                exportLauncher.launch("${skill.skillId.replace(":", "_")}.jarvis-skill.json")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun openSkillPermissionDialog(skillId: String, title: String, category: SkillCategory?) {
        val currentScopes = permissionsMgr.getGrantedScopes(skillId, category)
        val options = SkillPermissionScope.entries.map { scope ->
            val enabled = scope in currentScopes
            PremiumOptionList.Option(
                scope.name,
                "${if (enabled) "✓" else "○"} ${scope.label}",
                scope.summary
            )
        } + PremiumOptionList.Option("__cfg__", "✎ Edit Custom Skill Config", permissionsMgr.getCustomConfig(skillId).ifBlank { "Set custom behavior hints/parameters" })

        val listView = PremiumOptionList(this, options, null).onSelect { chosen ->
            if (chosen.id == "__cfg__") {
                val et = EditText(this).apply {
                    setText(permissionsMgr.getCustomConfig(skillId))
                    hint = "Custom config / style parameters for $title"
                    setTextColor(colors.textPrimary)
                    setHintTextColor(colors.textSecondary)
                }
                PremiumDialog.create(this, "Custom Config: $title", customView = et, positiveText = "Save", negativeText = "Cancel") {
                    permissionsMgr.setCustomConfig(skillId, et.text?.toString().orEmpty())
                    Toast.makeText(this, "Saved skill config", Toast.LENGTH_SHORT).show()
                }.show()
            } else {
                val scope = SkillPermissionScope.valueOf(chosen.id)
                val next = !permissionsMgr.isScopeGranted(skillId, scope, category)
                permissionsMgr.setScopeGranted(skillId, scope, next, category)
                Toast.makeText(this, "${scope.label}: ${if (next) "Granted" else "Revoked"}", Toast.LENGTH_SHORT).show()
                render()
            }
        }.view
        PremiumDialog.create(this, "Isolated Permissions: $title", customView = listView, negativeText = "Done").show()
    }

    private fun handleImportUri(uri: Uri) {
        val raw = runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull().orEmpty()
        val parsed = permissionsMgr.parseImportedBundle(raw)
        if (parsed == null) {
            Toast.makeText(this, "Could not parse valid skill file (.json / SKILL.md).", Toast.LENGTH_LONG).show()
            return
        }
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                lifetime.install(SkillKind.COMMAND_STYLE, parsed.name, parsed.description, parsed.body, "local://import")
            }
            parsed.grantedScopes.forEach { s ->
                runCatching { SkillPermissionScope.valueOf(s) }.getOrNull()?.let { sc ->
                    permissionsMgr.setScopeGranted("lifetime:${saved.id}", sc, true)
                }
            }
            if (parsed.customConfig.isNotBlank()) {
                permissionsMgr.setCustomConfig("lifetime:${saved.id}", parsed.customConfig)
            }
            Toast.makeText(this@SkillStoreActivity, "Imported '${saved.name}' into Skill Store!", Toast.LENGTH_SHORT).show()
            render()
        }
    }

    private fun installedRow(skill: Skill): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(text("${skill.name} (${if (skill.builtIn) "built-in" else "store"})", 14.5f, primary = true, bold = true))
        info.addView(text(skill.description, 12f, primary = false))
        val links = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        links.addView(actionLink("Inspect") { showDetails(skill) })
        links.addView(actionLink("Permissions") { openSkillPermissionDialog("playbook:${skill.name}", skill.name, null) })
        links.addView(actionLink("Export") {
            pendingExportJson = permissionsMgr.exportSkillJson("playbook:${skill.name}", skill.name, skill.description, skill.body)
            exportLauncher.launch("${skill.name}.jarvis-skill.json")
        })
        info.addView(links)
        row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(SwitchCompat(this).apply {
            minWidth = dp(48); minHeight = dp(48)
            isChecked = store.isEnabled(skill.name)
            ThemeManager.tintSwitch(this)
            setOnCheckedChangeListener { _, checked -> store.setEnabled(skill.name, checked) }
        })
        return row
    }

    private fun showDetails(skill: Skill) {
        val tv = TextView(this).apply {
            text = "${skill.description}\n\n${skill.body.take(3500)}"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(colors.textPrimary)
            setTextIsSelectable(true)
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(skill.name)
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Close", null)
            .show()
    }

    private fun syncCoreCreationPacks() {
        creationBusy = true; render()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { creationEngine.ensureCorePrivateSkillsInstalled(forceRefresh = false) }
            creationBusy = false; creationProgress = result
            Toast.makeText(this@SkillStoreActivity, result.message, Toast.LENGTH_LONG).show()
            render()
        }
    }

    private fun installCatalogSkill(entryId: String, approveUnlicensed: Boolean) {
        creationBusy = true; render()
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { creationEngine.installCatalogEntry(entryId, allowManualUnlicensed = approveUnlicensed) }
            creationBusy = false
            res.fold(
                onSuccess = { Toast.makeText(this@SkillStoreActivity, "${it.name} installed", Toast.LENGTH_SHORT).show() },
                onFailure = { Toast.makeText(this@SkillStoreActivity, it.message ?: "Install failed", Toast.LENGTH_LONG).show() }
            )
            render()
        }
    }

    private fun askForCustomGitHubSkill() {
        val input = EditText(this).apply {
            hint = "owner/repo or https://github.com/owner/repo"
            setSingleLine()
            setTextColor(colors.textPrimary); setHintTextColor(colors.textSecondary)
        }
        PremiumDialog.create(this, "Install GitHub Skill", "Repo must contain SKILL.md (security-scanned before loading).", customView = input, positiveText = "Inspect & Install", negativeText = "Cancel") {
            val raw = input.text.toString().trim()
            if (raw.isNotEmpty()) {
                creationBusy = true; render()
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) { creationEngine.installFromGitHubUrlOrRepo(raw, allowManualApproval = false) }
                    creationBusy = false
                    res.fold(
                        onSuccess = { Toast.makeText(this@SkillStoreActivity, "Installed ${it.name}", Toast.LENGTH_SHORT).show() },
                        onFailure = { Toast.makeText(this@SkillStoreActivity, it.message ?: "Security/download error", Toast.LENGTH_LONG).show() }
                    )
                    render()
                }
            }
        }.show()
    }

    private fun askForLifetimeSkill() {
        val body = EditText(this).apply {
            hint = "Paste Markdown SKILL.md / instructions..."
            minLines = 4
            setTextColor(colors.textPrimary); setHintTextColor(colors.textSecondary)
        }
        PremiumDialog.create(this, "Add Custom Lifetime Skill", "Saved locally with isolated permissions.", customView = body, positiveText = "Install", negativeText = "Cancel") {
            val raw = body.text.toString().trim()
            if (raw.isNotBlank()) {
                lifecycleScope.launch {
                    val parsed = withContext(Dispatchers.IO) { SkillParser.parse(raw) }
                    val name = parsed?.name ?: "Custom Skill"
                    val desc = parsed?.description ?: "User custom skill"
                    val sk = withContext(Dispatchers.IO) { lifetime.install(SkillKind.COMMAND_STYLE, name, desc, parsed?.body ?: raw, "") }
                    Toast.makeText(this@SkillStoreActivity, "Installed ${sk.name}", Toast.LENGTH_SHORT).show()
                    render()
                }
            }
        }.show()
    }

    private fun refreshCatalog() {
        if (loading) return
        loading = true
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { store.fetchCatalog() }
            loading = false
            res.fold(
                onSuccess = { catalog = it; catalogStatus = "${it.size} store skills"; render() },
                onFailure = { catalogStatus = it.message ?: "Refresh failed"; render() }
            )
        }
    }

    private fun installFromStore(entry: CatalogEntry) {
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { store.install(entry) }
            res.fold(
                onSuccess = { Toast.makeText(this@SkillStoreActivity, "${it.name} installed", Toast.LENGTH_SHORT).show() },
                onFailure = { Toast.makeText(this@SkillStoreActivity, it.message ?: "Install failed", Toast.LENGTH_SHORT).show() }
            )
            render()
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun text(value: String, sizeSp: Float, primary: Boolean, bold: Boolean = false) = TextView(this).apply {
        text = value; setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(if (primary) colors.textPrimary else colors.textSecondary)
        if (bold) typeface = JarvisFonts.bold
    }
    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
        background = ThemeManager.createDynamicCardDrawable(ColorUtils.setAlphaComponent(ThemeManager.getThemeAccentColor(), 75), colors.cardBg, 20f, 1f, this@SkillStoreActivity)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
    }
    private fun divider() = View(this).apply {
        setBackgroundColor(ColorUtils.setAlphaComponent(colors.textSecondary, 55))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
    }
    private fun actionLink(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); typeface = JarvisFonts.bold
        setTextColor(ThemeManager.getThemeAccentColor()); minWidth = dp(48); minHeight = dp(48)
        gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), dp(12), dp(4))
        setOnClickListener { ViewSprings.pop(it, 1f, 0.94f); onClick() }
    }
    private fun statusBadge(label: String, verified: Boolean) = TextView(this).apply {
        text = label; setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f); typeface = JarvisFonts.bold
        setTextColor(colors.textPrimary)
        val c = if (verified) ThemeManager.getThemeSuccessColor() else ThemeManager.getThemeWarningColor()
        background = ThemeManager.createDynamicBadgeDrawable(ColorUtils.setAlphaComponent(c, 95), ColorUtils.setAlphaComponent(ThemeManager.getThemeSecondaryColor(), 95), 10f, this@SkillStoreActivity)
        setPadding(dp(8), dp(3), dp(8), dp(3))
    }
    private fun button(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; gravity = Gravity.CENTER; minWidth = dp(48); minHeight = dp(48)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); typeface = JarvisFonts.bold; setTextColor(colors.textPrimary)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = ThemeManager.createDynamicCardDrawable(ThemeManager.getThemeAccentColor(), colors.cardBg, 14f, 1f, this@SkillStoreActivity)
        setOnClickListener { ViewSprings.pop(it, 1f, 0.94f); onClick() }
    }
    private fun pillChip(label: String, textColor: Int, fillColor: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label; gravity = Gravity.CENTER; minWidth = dp(48); minHeight = dp(48)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); typeface = JarvisFonts.body(this@SkillStoreActivity); setTextColor(textColor)
        setPadding(dp(12), dp(4), dp(12), dp(4))
        background = ThemeManager.createDynamicCardDrawable(ColorUtils.setAlphaComponent(textColor, 85), fillColor, 14f, 1f, this@SkillStoreActivity)
        setOnClickListener { ViewSprings.pop(it, 1f, 0.94f); onClick() }
    }
}
