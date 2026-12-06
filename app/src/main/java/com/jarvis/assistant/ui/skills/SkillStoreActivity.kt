package com.jarvis.assistant.ui.skills

import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.creation.skills.InstallStage
import com.jarvis.assistant.creation.skills.InstalledUniversalSkill
import com.jarvis.assistant.creation.skills.LicenseStatus
import com.jarvis.assistant.creation.skills.SecurityStatus
import com.jarvis.assistant.creation.skills.SkillCatalogEntry
import com.jarvis.assistant.creation.skills.SkillDeliveryMode
import com.jarvis.assistant.creation.skills.SkillInstallProgress
import com.jarvis.assistant.creation.skills.UniversalSkillCatalog
import com.jarvis.assistant.creation.skills.UniversalSkillEngine
import com.jarvis.assistant.creation.skills.UniversalSkillRuntime
import com.jarvis.assistant.skills.CatalogEntry
import com.jarvis.assistant.skills.Skill
import com.jarvis.assistant.skills.SkillParser
import com.jarvis.assistant.skills.SkillStore
import com.jarvis.assistant.skills.lifetime.LifetimeSkill
import com.jarvis.assistant.skills.lifetime.LifetimeSkills
import com.jarvis.assistant.skills.lifetime.SkillKind
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings > Skill Store. Unified management hub for:
 *  - Voice Playbooks (installed + downloadable GitHub store)
 *  - Native Universal Creation Skills Engine (Bundled APK, Private-Storage Core auto-packs,
 *    and Verified 18-Repo Dynamic GitHub Skills with security inspection, licensing & rollback)
 */
class SkillStoreActivity : AppCompatActivity() {

    private val store by lazy { SkillStore.get(applicationContext) }
    private val lifetime by lazy { LifetimeSkills.get(applicationContext) }
    private val creationEngine: UniversalSkillEngine by lazy { UniversalSkillRuntime.get(applicationContext) }
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private var catalog: List<CatalogEntry> = emptyList()
    private var catalogStatus: String = "Tap Refresh to see what is available."
    private var loading = false
    private var creationBusy = false
    private var creationProgress = SkillInstallProgress()
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply { isFillViewport = true }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(40))
        }
        scroll.addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
        ThemeManager.applyDynamicBackground(scroll)

        // Title, intro and search stay put; only the cards below are redrawn, so typing in search keeps focus.
        root.addView(text("Skill Store", 26f, primary = true, bold = true))
        root.addView(text("Skills are playbooks that teach Jarvis how to do a job properly. Enabled skills are offered to the AI.", 13f, primary = false).apply {
            setPadding(0, dp(4), 0, dp(14))
        })
        root.addView(searchBox())
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        catalog = store.cachedCatalog()
        if (catalog.isNotEmpty()) catalogStatus = "${catalog.size} skills (saved list). Refreshing..."
        lifecycleScope.launch {
            creationEngine.progress.collectLatest { p ->
                creationProgress = p
                render()
            }
        }
        render()
        refreshCatalog()
    }

    private fun searchBox() = EditText(this).apply {
        hint = "Search skills"
        setSingleLine()
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        contentDescription = "Search skills"
        textSize = 14f
        minHeight = dp(48)
        setTextColor(themeColor(R.attr.themeTextPrimary, ThemeManager.getThemeAccentColor()))
        setHintTextColor(themeColor(R.attr.themeTextMuted, ThemeManager.getThemeSecondaryColor()))
        setPadding(dp(18), dp(12), dp(18), dp(12))
        background = ThemeManager.createDynamicCardDrawable(
            strokeColor = themeColor(R.attr.themeCardBorder, ThemeManager.getThemeAccentColor()),
            fillColor = themeColor(R.attr.themeCardBg, ThemeManager.getThemeSecondaryColor()),
            cornerRadiusDp = 22f,
            strokeWidthDp = 1f,
            context = this@SkillStoreActivity
        )
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty().trim().lowercase()
                render()
            }
        })
    }

    private fun matches(name: String, description: String) =
        query.isEmpty() || name.lowercase().contains(query) || description.lowercase().contains(query)

    // ---- Drawing -----------------------------------------------------------------------------

    private fun render() {
        content.removeAllViews()
        renderLifetimeSkillsSection()

        val allSkills = store.installed()
        val skills = allSkills.filter { matches(it.name, it.description) }
        val enabled = allSkills.count { store.isEnabled(it.name) }

        val installedCard = card()
        installedCard.addView(text("Installed skills", 18f, primary = true, bold = true))
        installedCard.addView(text("$enabled of ${allSkills.size} enabled. Changes apply from the next conversation.", 12f, primary = false).apply {
            setPadding(0, dp(2), 0, dp(8))
        })
        val bulk = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dp(6)) }
        bulk.addView(button("Enable all") { store.setAllEnabled(true); render() }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = 0 })
        bulk.addView(button("Disable all") { store.setAllEnabled(false); render() })
        installedCard.addView(bulk)
        if (allSkills.isEmpty()) installedCard.addView(text("No skills installed yet.", 14f, primary = false))
        else if (skills.isEmpty()) installedCard.addView(text("No installed skill matches \"$query\".", 14f, primary = false))
        skills.forEachIndexed { index, skill ->
            if (index > 0) installedCard.addView(divider())
            installedCard.addView(installedRow(skill))
        }
        content.addView(installedCard)

        val storeCard = card()
        storeCard.addView(text("Skill store", 18f, primary = true, bold = true))
        storeCard.addView(text("github.com/${store.repo}", 12f, primary = false).apply { setPadding(0, dp(2), 0, dp(8)) })

        val installedByName = allSkills.associateBy { it.name }
        val shown = catalog.filter { matches(it.name, it.description) }
        val updatable = catalog.filter { entry ->
            val have = installedByName[entry.name]
            have != null && !have.builtIn && entry.updated.isNotBlank() && have.updated != entry.updated
        }
        if (catalog.any { installedByName[it.name]?.builtIn == true }) {
            storeCard.addView(text("Skills marked Built in already ship with Jarvis, adapted to Jarvis's own tools, so they work offline and are not replaced by the store copy.", 12f, primary = false).apply {
                setPadding(0, 0, 0, dp(6))
            })
        }
        if (updatable.isNotEmpty()) {
            storeCard.addView(button("Update all (${updatable.size})") { if (!loading) updateAll(updatable) }.apply {
                (layoutParams as LinearLayout.LayoutParams).marginStart = 0
            })
        }
        if (catalog.isNotEmpty() && shown.isEmpty()) {
            storeCard.addView(text("No store skill matches \"$query\".", 14f, primary = false).apply { setPadding(0, dp(8), 0, 0) })
        }
        shown.forEachIndexed { index, entry ->
            if (index > 0) storeCard.addView(divider())
            storeCard.addView(storeRow(entry, installedByName[entry.name]))
        }

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        footer.addView(text(if (loading) "Working..." else catalogStatus, 13f, primary = false).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        footer.addView(button("Source") { askForSource() })
        footer.addView(button(if (loading) "..." else "Refresh") { if (!loading) refreshCatalog() })
        storeCard.addView(footer)
        content.addView(storeCard)

        renderUniversalCreationSkillsSection()
    }

    // ---- Lifetime skills ---------------------------------------------------------------------

    private fun renderLifetimeSkillsSection() {
        val all = lifetime.all()
        val card = card()
        card.addView(text("Lifetime skills", 18f, primary = true, bold = true))
        card.addView(text("Skills you add here are kept for life in your logged-in Google account. Website skills are used automatically on every website Jarvis builds, Document skills on every document, presentation or spreadsheet.", 12f, primary = false).apply {
            setPadding(0, dp(2), 0, dp(8))
        })
        card.addView(text(lifetime.status, 12f, primary = false).apply { setPadding(0, 0, 0, dp(8)) })
        SkillKind.values().forEach { kind ->
            val group = all.filter { it.kind == kind && matches(it.name, it.description) }
            card.addView(text("${kind.label} (${group.size})", 15f, primary = true, bold = true).apply { setPadding(0, dp(8), 0, dp(4)) })
            if (group.isEmpty()) card.addView(text("Nothing here yet.", 13f, primary = false))
            group.forEachIndexed { index, skill ->
                if (index > 0) card.addView(divider())
                card.addView(lifetimeRow(skill))
            }
        }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, 0) }
        actions.addView(button("Add skill") { askForLifetimeSkill() }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = 0 })
        actions.addView(button("Sync now") {
            lifecycleScope.launch { withContext(Dispatchers.IO) { lifetime.syncNow() }; render() }
        })
        card.addView(actions)
        content.addView(card)
    }

    private fun lifetimeRow(skill: LifetimeSkill): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, dp(10)) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(skill.name, 15f, primary = true, bold = true).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        if (skill.builtIn) head.addView(badge("Built in"))
        head.addView(SwitchCompat(this).apply {
            isChecked = skill.enabled
            contentDescription = "Use ${skill.name}"
            setOnCheckedChangeListener { _, on -> lifetime.setEnabled(skill, on) }
        })
        row.addView(head)
        if (skill.description.isNotBlank()) row.addView(text(skill.description, 12f, primary = false))
        if (!skill.builtIn) {
            row.addView(actionLink("Remove") {
                MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                    .setTitle("Remove ${skill.name}?")
                    .setMessage("It is removed from this phone and from your Google account.")
                    .setPositiveButton("Remove") { _, _ -> lifetime.remove(skill.id); render() }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
        }
        return row
    }

    private fun askForLifetimeSkill() {
        val kinds = SkillKind.values()
        var chosen = 0
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = EditText(this).apply { hint = "Skill name (optional when a link is used)"; setSingleLine() }
        val source = EditText(this).apply { hint = "GitHub link to a SKILL.md (optional)"; setSingleLine() }
        val body = EditText(this).apply { hint = "Or paste the skill text here"; minLines = 4; maxLines = 8; gravity = Gravity.TOP or Gravity.START }
        val shelf = android.widget.RadioGroup(this).apply { orientation = LinearLayout.VERTICAL }
        kinds.forEachIndexed { i, k ->
            shelf.addView(android.widget.RadioButton(this).apply { id = 1000 + i; text = k.label; isChecked = i == 0; setOnClickListener { chosen = i } })
        }
        form.addView(shelf); form.addView(name); form.addView(source); form.addView(body)
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Add a skill for life")
            .setView(form)
            .setPositiveButton("Install") { _, _ ->
                val kind = kinds[chosen]
                val link = source.text.toString().trim()
                val text = body.text.toString().trim()
                if (link.isEmpty() && text.isEmpty()) {
                    Toast.makeText(this, "Add a GitHub link or paste the skill text.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        if (text.isNotEmpty()) runCatching {
                            val parsed = com.jarvis.assistant.skills.lifetime.LifetimeSkillText.parse(text, name.text.toString())
                            lifetime.install(kind, name.text.toString().ifBlank { parsed?.name.orEmpty() }, parsed?.description.orEmpty(), parsed?.body ?: text, link)
                        } else lifetime.installFromUrl(kind, link, name.text.toString().trim())
                    }
                    result.fold(
                        onSuccess = { Toast.makeText(this@SkillStoreActivity, "Installed ${it.name} for life", Toast.LENGTH_SHORT).show() },
                        onFailure = { Toast.makeText(this@SkillStoreActivity, it.message ?: "Could not install the skill", Toast.LENGTH_LONG).show() }
                    )
                    render()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderUniversalCreationSkillsSection() {
        val installedCreation = creationEngine.listInstalled()
            .filter {
                query.isEmpty() ||
                    it.name.lowercase().contains(query) ||
                    it.repository.lowercase().contains(query) ||
                    it.supportedFormats.any { f -> f.lowercase().contains(query) } ||
                    it.triggers.any { t -> t.lowercase().contains(query) }
            }

        val engineCard = card()
        engineCard.addView(text("Universal Creation Skills Engine", 18f, primary = true, bold = true))
        val bundledCount = creationEngine.listInstalled().count { it.deliveryMode == SkillDeliveryMode.BUNDLED_APK }
        val privateCount = creationEngine.listInstalled().count { it.deliveryMode != SkillDeliveryMode.BUNDLED_APK }
        val summaryLine = buildString {
            append("$bundledCount bundled offline • $privateCount private-storage GitHub pack(s)")
            if (creationProgress.stage != InstallStage.IDLE && creationProgress.message.isNotBlank()) {
                append("\n${creationProgress.message}")
            }
            if (creationProgress.failedSkills.isNotEmpty()) {
                append("\nRetry needed: ${creationProgress.failedSkills.keys.joinToString()}")
            }
        }
        engineCard.addView(text(summaryLine, 12f, primary = false).apply { setPadding(0, dp(4), 0, dp(10)) })

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        controls.addView(button(if (creationBusy) "Syncing..." else "Sync Core Packs") {
            if (!creationBusy) syncCoreCreationPacks()
        }.apply {
            isEnabled = !creationBusy
            alpha = if (creationBusy) 0.55f else 1f
            (layoutParams as LinearLayout.LayoutParams).marginStart = 0
        })
        controls.addView(button("Add GitHub Repo") { askForCustomGitHubSkill() })
        engineCard.addView(controls)

        installedCreation.forEachIndexed { idx, skill ->
            if (idx > 0) engineCard.addView(divider())
            engineCard.addView(creationInstalledRow(skill))
        }
        content.addView(engineCard)

        val catalogCard = card()
        catalogCard.addView(text("Verified 18-Repo Creation Catalog", 18f, primary = true, bold = true))
        catalogCard.addView(
            text(
                "Deduplicated UI/UX, 3D WebGL/R3F/GSAP, OOXML/PDF, and OpenDocument sources.",
                12f,
                primary = false
            ).apply { setPadding(0, dp(2), 0, dp(8)) }
        )

        val matchingEntries = UniversalSkillCatalog.entries.filter { e ->
            query.isEmpty() ||
                e.name.lowercase().contains(query) ||
                e.description.lowercase().contains(query) ||
                e.canonicalRepository.lowercase().contains(query) ||
                e.triggers.any { it.lowercase().contains(query) } ||
                e.supportedFormats.any { it.lowercase().contains(query) }
        }
        val installedIds = creationEngine.listInstalled().associateBy { it.skillId }
        if (matchingEntries.isEmpty()) {
            catalogCard.addView(text("No catalog entry matches \"$query\".", 13f, primary = false))
        }
        matchingEntries.forEachIndexed { idx, entry ->
            if (idx > 0) catalogCard.addView(divider())
            catalogCard.addView(creationCatalogRow(entry, installedIds[entry.id]))
        }
        content.addView(catalogCard)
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

        info.addView(
            text(
                "${skill.deliveryMode.name.lowercase().replace('_', ' ')} • ${skill.licenseSpdx} • ${skill.commitHash.take(10)}",
                12f,
                primary = false
            ).apply { setPadding(0, dp(2), dp(8), dp(4)) }
        )

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        actions.addView(actionLink("Inspect") { showCreationSkillInspectDialog(skill) })
        if (!skill.rollbackCommitHash.isNullOrBlank()) {
            actions.addView(actionLink("Rollback") {
                lifecycleScope.launch {
                    val res = creationEngine.rollbackSkill(skill.skillId)
                    Toast.makeText(
                        this@SkillStoreActivity,
                        res.fold({ "Rolled back ${it.name}" }, { it.message ?: "Rollback failed" }),
                        Toast.LENGTH_SHORT
                    ).show()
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
                "${entry.canonicalRepository} @ ${entry.pinnedCommitSha.take(8)} • ${entry.licenseSpdx}\n${entry.description}",
                12f,
                primary = false
            ).apply { setPadding(0, dp(2), dp(8), dp(2)) }
        )
        if (entry.licenseStatus == LicenseStatus.UNSPECIFIED_LICENSE) {
            info.addView(
                text("Manual approval required: no explicit SPDX license file.", 11f, primary = false).apply {
                    setTextColor(ThemeManager.getThemeWarningColor())
                }
            )
        }
        row.addView(info)

        val label = when {
            installed == null -> "Install"
            installed.commitHash != entry.pinnedCommitSha -> "Update"
            else -> "Installed"
        }
        val btn = button(label) {
            if (creationBusy) return@button
            if (entry.licenseStatus == LicenseStatus.UNSPECIFIED_LICENSE) {
                MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                    .setTitle("Verify Unspecified License")
                    .setMessage("${entry.canonicalRepository} has no explicit SPDX LICENSE file. ${entry.licenseNote}\n\nProceed with security-scanned private installation?")
                    .setPositiveButton("Approve & Install") { _, _ -> installCatalogSkill(entry.id, approveUnlicensed = true) }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                installCatalogSkill(entry.id, approveUnlicensed = false)
            }
        }.apply {
            isEnabled = !creationBusy && label != "Installed"
            alpha = if (isEnabled) 1f else 0.55f
        }
        row.addView(btn)
        return row
    }

    private fun syncCoreCreationPacks() {
        creationBusy = true
        render()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                creationEngine.ensureCorePrivateSkillsInstalled(forceRefresh = false)
            }
            creationBusy = false
            creationProgress = result
            Toast.makeText(this@SkillStoreActivity, result.message, Toast.LENGTH_LONG).show()
            render()
        }
    }

    private fun installCatalogSkill(entryId: String, approveUnlicensed: Boolean) {
        creationBusy = true
        render()
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                creationEngine.installCatalogEntry(entryId, allowManualUnlicensed = approveUnlicensed)
            }
            creationBusy = false
            res.fold(
                onSuccess = { Toast.makeText(this@SkillStoreActivity, "${it.name} ready", Toast.LENGTH_SHORT).show() },
                onFailure = { Toast.makeText(this@SkillStoreActivity, it.message ?: "Install failed", Toast.LENGTH_LONG).show() }
            )
            render()
        }
    }

    private fun askForCustomGitHubSkill() {
        val input = EditText(this).apply {
            hint = "owner/repo or https://github.com/owner/repo"
            setSingleLine()
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Install GitHub Skill")
            .setMessage("Enter a GitHub repository containing SKILL.md. JARVIS inspects scripts, secrets patterns, and license metadata before loading.")
            .setView(input)
            .setPositiveButton("Inspect & Install") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isNotEmpty()) {
                    creationBusy = true
                    render()
                    lifecycleScope.launch {
                        val res = withContext(Dispatchers.IO) {
                            creationEngine.installFromGitHubUrlOrRepo(raw, allowManualApproval = false)
                        }
                        creationBusy = false
                        res.fold(
                            onSuccess = { Toast.makeText(this@SkillStoreActivity, "Installed ${it.name}", Toast.LENGTH_SHORT).show() },
                            onFailure = { Toast.makeText(this@SkillStoreActivity, it.message ?: "Security/download error", Toast.LENGTH_LONG).show() }
                        )
                        render()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCreationSkillInspectDialog(skill: InstalledUniversalSkill) {
        val body = creationEngine.readSkillInstructions(skill.skillId)
            ?: "Skill content unavailable or quarantined (${skill.securityStatus})."
        val details = buildString {
            appendLine("ID: ${skill.skillId}")
            appendLine("Repo: ${skill.canonicalRepository} @ ${skill.commitHash}")
            appendLine("Author: ${skill.author}")
            appendLine("License: ${skill.licenseSpdx} (${skill.licenseStatus})")
            appendLine("Security: ${skill.securityStatus} | Quarantined=${skill.quarantined}")
            appendLine("Location: ${skill.installLocation}")
            if (skill.securityFindings.isNotEmpty()) {
                appendLine("\nSecurity findings:")
                skill.securityFindings.forEach { appendLine("- [${it.severity}] ${it.code}: ${it.detail}") }
            }
            if (skill.updateHistory.isNotEmpty()) {
                appendLine("\nHistory:")
                skill.updateHistory.takeLast(5).forEach { appendLine("- ${it.action}: ${it.summary}") }
            }
            appendLine("\n--- Playbook Preview ---\n")
            append(body.take(3000))
        }
        val tv = TextView(this).apply {
            text = details
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextIsSelectable(true)
            setPadding(dp(22), dp(10), dp(22), dp(10))
        }
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(skill.name)
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Close", null)
            .show()
    }

    private fun actionLink(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        setTextColor(ThemeManager.getThemeAccentColor())
        minWidth = dp(48)
        minHeight = dp(44)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), dp(14), dp(6))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun statusBadge(label: String, verified: Boolean) = TextView(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        setTextColor(themeColor(R.attr.themeTextPrimary, ThemeManager.getThemeAccentColor()))
        val start = if (verified) ThemeManager.getThemeSuccessColor() else ThemeManager.getThemeWarningColor()
        val end = ThemeManager.getThemeSecondaryColor()
        background = ThemeManager.createDynamicBadgeDrawable(start, end, 10f, this@SkillStoreActivity).apply {
            alpha = 90
        }
        setPadding(dp(8), dp(3), dp(8), dp(3))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        }
    }

    /** Full steps of a skill, so you can read exactly what the AI will be told before you switch it on. */
    private fun showDetails(skill: Skill) {
        val preview = skill.body.let { if (it.length > 3500) it.take(3500).trimEnd() + "\n\n... (shortened)" else it }
        val message = TextView(this).apply {
            text = "${skill.description}\n\n${if (skill.builtIn) "Built in" else "Store skill"}" +
                (if (skill.updated.isNotBlank() && !skill.builtIn) " \u00b7 version ${skill.updated}" else "") +
                "\n\n$preview"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextIsSelectable(true)
            setPadding(dp(22), dp(8), dp(22), dp(8))
        }
        val scroller = ScrollView(this).apply { addView(message) }
        MaterialAlertDialogBuilder(this, com.jarvis.assistant.R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(skill.name)
            .setView(scroller)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun installedRow(skill: Skill): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        title.addView(text(skill.name, 16f, primary = true, bold = true))
        title.addView(badge(if (skill.builtIn) "built-in" else "store"))
        info.addView(title)
        info.addView(text(skill.description, 13f, primary = false).apply { setPadding(0, dp(2), dp(8), 0) })
        info.addView(text("View steps", 12f, primary = true, bold = true).apply {
            setPadding(0, dp(6), dp(8), dp(2))
            contentDescription = "View the steps of ${skill.name}"
            setOnClickListener { showDetails(skill) }
        })
        if (!skill.builtIn) {
            info.addView(text("Remove", 12f, primary = true, bold = true).apply {
                setPadding(0, dp(6), dp(8), dp(2))
                setOnClickListener {
                    MaterialAlertDialogBuilder(this@SkillStoreActivity, com.jarvis.assistant.R.style.ThemeOverlay_Jarvis_MaterialDialog)
                        .setTitle("Remove ${skill.name}?")
                        .setMessage("You can install it again from the store.")
                        .setPositiveButton("Remove") { _, _ -> store.uninstall(skill.name); render() }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            })
        }
        row.addView(info)

        val toggle = SwitchCompat(this).apply {
            minWidth = dp(48)
            minHeight = dp(48)
            isChecked = store.isEnabled(skill.name)
            ThemeManager.tintSwitch(this)
            contentDescription = "Enable ${skill.name}"
            setOnCheckedChangeListener { _, checked ->
                store.setEnabled(skill.name, checked)
                render()
            }
        }
        row.addView(toggle)
        return row
    }

    private fun storeRow(entry: CatalogEntry, have: Skill?): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(text(entry.name, 16f, primary = true, bold = true))
        info.addView(text(entry.description, 13f, primary = false).apply { setPadding(0, dp(2), dp(8), 0) })
        row.addView(info)

        val label = when {
            have?.builtIn == true -> "Built in"
            have == null -> "Install"
            have.updated != entry.updated && entry.updated.isNotBlank() -> "Update"
            else -> "Installed"
        }
        val action = button(label) {
            if (label == "Installed" || label == "Built in") return@button
            install(entry)
        }
        action.isEnabled = label != "Installed" && label != "Built in" && !loading
        action.alpha = if (action.isEnabled) 1f else 0.55f
        row.addView(action)
        return row
    }

    // ---- Actions -----------------------------------------------------------------------------

    private fun refreshCatalog() {
        loading = true
        render()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.fetchCatalog() } }
            loading = false
            result.onSuccess {
                catalog = it
                catalogStatus = "${it.size} skills available"
            }.onFailure {
                val reason = it.message?.takeIf { m -> m.isNotBlank() } ?: "Could not reach the store."
                catalogStatus = if (catalog.isNotEmpty()) "$reason Showing the saved list." else "$reason Tap Refresh to try again."
            }
            render()
        }
    }

    private fun install(entry: CatalogEntry) {
        loading = true
        render()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { store.install(entry) }
            loading = false
            result.onSuccess {
                Toast.makeText(this@SkillStoreActivity, "${it.name} installed", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this@SkillStoreActivity, it.message ?: "Install failed", Toast.LENGTH_LONG).show()
            }
            render()
        }
    }

    private fun updateAll(entries: List<CatalogEntry>) {
        loading = true
        render()
        lifecycleScope.launch {
            var done = 0
            var firstError: String? = null
            for (entry in entries) {
                val result = withContext(Dispatchers.IO) { store.install(entry) }
                result.onSuccess { done++ }.onFailure { if (firstError == null) firstError = it.message }
            }
            loading = false
            val message = if (firstError == null) "$done skill(s) updated" else "$done updated. ${firstError}"
            Toast.makeText(this@SkillStoreActivity, message, Toast.LENGTH_LONG).show()
            render()
        }
    }

    private fun askForSource() {
        val input = EditText(this).apply {
            setText(store.repo)
            hint = "owner/repository"
            setSingleLine()
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        MaterialAlertDialogBuilder(this, com.jarvis.assistant.R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Skill store source")
            .setMessage("A GitHub repository that has index.json and a skills/ folder. Only use stores you trust: installed skills give instructions to the AI that controls your phone.")
            .setView(input)
            .setPositiveButton("Use this") { _, _ ->
                val repo = input.text.toString().trim()
                if (SkillParser.isValidRepo(repo)) {
                    store.repo = repo
                    catalog = emptyList()
                    catalogStatus = "Tap Refresh to see what is available."
                    refreshCatalog()
                } else {
                    Toast.makeText(this, "Use the form owner/repository", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Default") { _, _ ->
                store.repo = SkillStore.DEFAULT_REPO
                catalog = emptyList()
                refreshCatalog()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- View helpers ------------------------------------------------------------------------

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun themeColor(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (theme.resolveAttribute(attr, tv, true)) tv.data else fallback
    }

    private fun text(value: String, sizeSp: Float, primary: Boolean, bold: Boolean = false) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(
            themeColor(
                if (primary) R.attr.themeTextPrimary else R.attr.themeTextMuted,
                if (primary) ThemeManager.getThemeAccentColor() else ThemeManager.getThemeSecondaryColor()
            )
        )
        if (bold) typeface = com.jarvis.assistant.util.JarvisFonts.bold
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = ThemeManager.createDynamicCardDrawable(
            strokeColor = themeColor(R.attr.themeCardBorder, ThemeManager.getThemeAccentColor()),
            fillColor = themeColor(R.attr.themeCardBg, ThemeManager.getThemeSecondaryColor()),
            cornerRadiusDp = 24f,
            strokeWidthDp = 1f,
            context = this@SkillStoreActivity
        )
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(16)
        }
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(themeColor(R.attr.themeCardBorder, ThemeManager.getThemeSecondaryColor()))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun badge(label: String) = TextView(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(themeColor(R.attr.themeTextMuted, ThemeManager.getThemeSecondaryColor()))
        setPadding(dp(8), dp(2), dp(8), dp(2))
        background = ThemeManager.createDynamicCardDrawable(
            strokeColor = themeColor(R.attr.themeCardBorder, ThemeManager.getThemeAccentColor()),
            fillColor = themeColor(R.attr.themeChipBg, ThemeManager.getThemeSecondaryColor()),
            cornerRadiusDp = 10f,
            strokeWidthDp = 1f,
            context = this@SkillStoreActivity
        )
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        }
    }

    private fun button(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        minWidth = dp(48)
        minHeight = dp(48)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        setTextColor(themeColor(R.attr.themeTextPrimary, ThemeManager.getThemeAccentColor()))
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = ThemeManager.createDynamicCardDrawable(
            strokeColor = ThemeManager.getThemeAccentColor(),
            fillColor = themeColor(R.attr.themeChipBg, ThemeManager.getThemeSecondaryColor()),
            cornerRadiusDp = 18f,
            strokeWidthDp = 1f,
            context = this@SkillStoreActivity
        )
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        }
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }
}
