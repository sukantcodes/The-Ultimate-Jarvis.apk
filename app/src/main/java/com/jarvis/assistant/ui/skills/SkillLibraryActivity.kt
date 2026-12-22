package com.jarvis.assistant.ui.skills

import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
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
import com.jarvis.assistant.skills.library.SkillLibraryStore
import com.jarvis.assistant.skills.library.SkillLibrarySync
import com.jarvis.assistant.skills.library.UserSkillEntry
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.StudioColors
import com.jarvis.assistant.ui.glass.StudioUiTheme
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Personal Skill Library Screen (Liquid-Glass dynamic theme, zero static hex colors).
 * Lets Sukant upload & save custom skills (.md/.txt instructions + image/video/PDF/text reference files),
 * inspect honest storage usage, delete with confirmation, and sync strictly with his own Supabase account.
 */
class SkillLibraryActivity : AppCompatActivity() {

    private val store by lazy { SkillLibraryStore.get(applicationContext) }
    private val cloudSync by lazy { SkillLibrarySync(applicationContext) }

    private lateinit var colors: StudioColors
    private lateinit var contentColumn: LinearLayout
    private lateinit var tvStorageSummary: TextView
    private lateinit var tvSyncStatus: TextView
    private lateinit var progressSync: ProgressBar

    private var pendingInstructionNameInput: EditText? = null
    private var pendingInstructionBodyInput: EditText? = null
    private var pendingInstructionFileName: String = "SKILL.md"
    private var activeSkillIdForReferenceAttach: String? = null
    private var activeDetailRefresh: (() -> Unit)? = null

    private val pickInstructionLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { store.readInstructionFileFromUri(uri) }
            }.onSuccess { (fileName, text) ->
                val lower = fileName.lowercase(Locale.ROOT)
                if (!lower.endsWith(".md") && !lower.endsWith(".txt")) {
                    Toast.makeText(
                        this@SkillLibraryActivity,
                        "Instruction file should be .md or .txt (saved as $fileName.md).",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                pendingInstructionFileName = fileName
                pendingInstructionBodyInput?.setText(text)
                if (pendingInstructionNameInput?.text?.isNullOrBlank() == true) {
                    val suggested = fileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ')
                    pendingInstructionNameInput?.setText(suggested)
                }
                Toast.makeText(this@SkillLibraryActivity, "Loaded $fileName", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(this@SkillLibraryActivity, err.message ?: "Failed to read instruction file", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val pickReferenceLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val targetSkillId = activeSkillIdForReferenceAttach ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            setSyncBusy(true, "Attaching reference file…")
            val result = withContext(Dispatchers.IO) {
                runCatching { store.attachReferenceFromUri(targetSkillId, uri) }
            }
            setSyncBusy(false)
            result.onSuccess { ref ->
                Toast.makeText(this@SkillLibraryActivity, "Attached ${ref.name}", Toast.LENGTH_SHORT).show()
                activeDetailRefresh?.invoke()
                refreshScreen()
                triggerBackgroundSyncIfAvailable()
            }.onFailure { err ->
                Toast.makeText(this@SkillLibraryActivity, err.message ?: "Could not attach reference file", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        colors = StudioUiTheme.colors(this)
        val rootFrame = FrameLayout(this)
        rootFrame.addView(
            GlassBackdropView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        )

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(36))
        }

        // Top Bar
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
            contentDescription = "Back"
            setOnClickListener { finish() }
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(text("Skill Library", 22f, primary = true, bold = true))
        titleCol.addView(text("Personal Skills • Instructions (.md/.txt) • References", 11.5f, primary = false))
        header.addView(btnBack)
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(pillChip("+ Add Skill", colors.accent, colors.cardBg) {
            showAddOrEditSkillDialog(existing = null)
        })
        mainColumn.addView(header)

        // Storage & Cloud Sync Card
        val statusCard = card()
        tvStorageSummary = text("", 13f, primary = true, bold = true)
        tvSyncStatus = text("", 12f, primary = false)
        progressSync = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            visibility = View.GONE
        }
        val syncBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val syncBtn = button("Sync Account") { syncNowManual() }
        syncBtnRow.addView(syncBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        statusCard.addView(tvStorageSummary)
        statusCard.addView(tvSyncStatus, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })
        statusCard.addView(progressSync, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })
        statusCard.addView(syncBtnRow)
        mainColumn.addView(statusCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        contentColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mainColumn.addView(contentColumn)

        scroll.addView(mainColumn)
        rootFrame.addView(scroll)
        setContentView(rootFrame)

        lifecycleScope.launch {
            store.skillsFlow.collectLatest {
                refreshScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshScreen()
    }

    private fun refreshScreen() {
        val summary = store.storageSummary()
        tvStorageSummary.text = "Storage used: ${summary.formatHuman()} · ${summary.skillCount} skills · ${summary.referenceCount} references"
        if (progressSync.visibility != View.VISIBLE) {
            tvSyncStatus.text = if (cloudSync.isConfiguredAndSignedIn()) {
                "Account signed in · Private sync with your Supabase account ready"
            } else {
                "Local storage active (sign in with Google to sync across devices)"
            }
        }

        contentColumn.removeAllViews()
        val skills = store.listActive()
        if (skills.isEmpty()) {
            val emptyCard = card()
            emptyCard.addView(text("No personal skills uploaded yet", 16f, primary = true, bold = true))
            emptyCard.addView(
                text(
                    "Tap + Add Skill to upload a .md or .txt playbook and attach images, videos, PDFs, or text references.",
                    13f,
                    primary = false
                ),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6)
                }
            )
            contentColumn.addView(emptyCard)
            return
        }

        skills.forEach { skill ->
            contentColumn.addView(buildSkillCard(skill))
        }
    }

    private fun buildSkillCard(skill: UserSkillEntry): View {
        val c = card()
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleStack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleStack.addView(text(skill.name, 16f, primary = true, bold = true))
        titleStack.addView(
            text(
                skill.description.ifBlank { skill.instructionFileName },
                12.5f,
                primary = false
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            }
        )
        topRow.addView(titleStack, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val toggle = SwitchCompat(this).apply {
            isChecked = skill.enabled
            minWidth = dp(48)
            minHeight = dp(48)
            ThemeManager.tintSwitch(this)
            setOnCheckedChangeListener { _, checked ->
                store.setEnabled(skill.id, checked)
                triggerBackgroundSyncIfAvailable()
            }
        }
        topRow.addView(toggle)
        c.addView(topRow)

        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(6))
        }
        val sizeStr = formatBytes(skill.totalStorageBytes())
        badgeRow.addView(
            statusBadge("${skill.references.size} refs · $sizeStr", positive = true),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
        )
        if (skill.refusedUnsafeNotes.isNotEmpty()) {
            badgeRow.addView(statusBadge("${skill.refusedUnsafeNotes.size} unsafe rule(s) refused", positive = false))
        }
        c.addView(badgeRow)

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actionsRow.addView(actionLink("View & References") { showSkillDetailDialog(skill.id) })
        actionsRow.addView(actionLink("Edit") { showAddOrEditSkillDialog(existing = skill) })
        actionsRow.addView(actionLink("Delete", warning = true) { confirmAndDeleteSkill(skill) })
        c.addView(actionsRow)

        return c
    }

    private fun showAddOrEditSkillDialog(existing: UserSkillEntry?) {
        pendingInstructionFileName = existing?.instructionFileName ?: "SKILL.md"
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }

        val nameInput = EditText(this).apply {
            hint = "Skill name (e.g. Video Skill)"
            setText(existing?.name.orEmpty())
            setTextColor(colors.textPrimary)
            setHintTextColor(colors.textSecondary)
            minHeight = dp(48)
        }
        val descInput = EditText(this).apply {
            hint = "Short description (when should Jarvis use this?)"
            setText(existing?.description.orEmpty())
            setTextColor(colors.textPrimary)
            setHintTextColor(colors.textSecondary)
            minHeight = dp(48)
        }
        val uploadBtn = button("Upload .md / .txt Instruction File") {
            pickInstructionLauncher.launch(arrayOf("text/markdown", "text/plain", "text/*"))
        }
        val bodyInput = EditText(this).apply {
            hint = "Skill instructions (.md / .txt)..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 5
            maxLines = 10
            setText(existing?.instructionsText.orEmpty())
            setTextColor(colors.textPrimary)
            setHintTextColor(colors.textSecondary)
        }

        pendingInstructionNameInput = nameInput
        pendingInstructionBodyInput = bodyInput

        container.addView(nameInput)
        container.addView(descInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        container.addView(uploadBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
            bottomMargin = dp(8)
        })
        container.addView(bodyInput)

        val scroll = ScrollView(this).apply { addView(container) }
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(if (existing == null) "Add Personal Skill" else "Edit ${existing.name}")
            .setView(scroll)
            .setPositiveButton("Save Locally") { _, _ ->
                val name = nameInput.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) {
                    Toast.makeText(this, "Please enter a skill name.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val outcome = store.createOrUpdateSkill(
                    existingId = existing?.id,
                    name = name,
                    description = descInput.text?.toString().orEmpty(),
                    instructionFileName = pendingInstructionFileName,
                    rawInstructions = bodyInput.text?.toString().orEmpty()
                )
                refreshScreen()
                if (outcome.refusedUnsafeParts.isNotEmpty()) {
                    showUnsafeRefusalDialog(outcome.skill.name, outcome.refusedUnsafeParts)
                } else {
                    Toast.makeText(this, "Saved '${outcome.skill.name}' locally.", Toast.LENGTH_SHORT).show()
                }
                triggerBackgroundSyncIfAvailable()
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener {
                pendingInstructionNameInput = null
                pendingInstructionBodyInput = null
            }
            .show()
    }

    private fun showSkillDetailDialog(skillId: String) {
        val bodyLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        val dialog = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Skill Details")
            .setView(ScrollView(this).apply { addView(bodyLayout) })
            .setPositiveButton("Done", null)
            .create()

        fun populate() {
            val skill = store.getById(skillId)
            if (skill == null) {
                dialog.dismiss()
                return
            }
            dialog.setTitle(skill.name)
            bodyLayout.removeAllViews()

            bodyLayout.addView(
                text(
                    "File: ${skill.instructionFileName} · Storage: ${formatBytes(skill.totalStorageBytes())}",
                    12f,
                    primary = false,
                    bold = true
                )
            )
            if (skill.description.isNotBlank()) {
                bodyLayout.addView(
                    text(skill.description, 13f, primary = true),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(6)
                    }
                )
            }
            if (skill.refusedUnsafeNotes.isNotEmpty()) {
                bodyLayout.addView(
                    text(
                        "Safety notice: Some unsafe parts were refused:\n• ${skill.refusedUnsafeNotes.joinToString("\n• ")}",
                        12f,
                        primary = true
                    ).apply { setTextColor(ThemeManager.getThemeWarningColor()) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(8)
                    }
                )
            }

            bodyLayout.addView(
                text("Instructions", 13.5f, primary = true, bold = true),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(12)
                }
            )
            bodyLayout.addView(
                text(skill.instructionsText.ifBlank { "(Empty instructions)" }, 12.5f, primary = false),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(4)
                }
            )

            bodyLayout.addView(
                text("Attached Reference Files (${skill.references.size})", 13.5f, primary = true, bold = true),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(14)
                    bottomMargin = dp(6)
                }
            )

            skill.references.forEach { ref ->
                val refRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                val label = text("[${ref.kind.label}] ${ref.name} (${formatBytes(ref.actualBytesOnDisk())})", 12f, primary = true)
                val removeBtn = actionLink("Remove", warning = true) {
                    store.removeReference(skill.id, ref.id)
                    populate()
                    refreshScreen()
                    triggerBackgroundSyncIfAvailable()
                }
                refRow.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                refRow.addView(removeBtn)
                bodyLayout.addView(refRow)
            }

            val attachBtn = button("+ Attach Reference (Image / Video / PDF / Text)") {
                activeSkillIdForReferenceAttach = skill.id
                pickReferenceLauncher.launch(arrayOf("image/*", "video/*", "application/pdf", "text/*"))
            }
            bodyLayout.addView(
                attachBtn,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(10)
                }
            )
        }

        activeDetailRefresh = { populate() }
        dialog.setOnDismissListener { activeDetailRefresh = null }
        populate()
        dialog.show()
    }

    private fun confirmAndDeleteSkill(skill: UserSkillEntry) {
        val freed = formatBytes(skill.totalStorageBytes())
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Delete '${skill.name}'?")
            .setMessage(
                "This permanently deletes the instruction file and ${skill.references.size} attached reference file(s) " +
                    "($freed) from device storage and your synced account."
            )
            .setPositiveButton("Delete") { _, _ ->
                store.deleteSkill(skill.id)
                refreshScreen()
                Toast.makeText(this, "Deleted '${skill.name}' ($freed freed).", Toast.LENGTH_SHORT).show()
                triggerBackgroundSyncIfAvailable()
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun showUnsafeRefusalDialog(skillName: String, refused: List<String>) {
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Unsafe parts refused in '$skillName'")
            .setMessage(
                "Your skill was saved without these unsafe instructions:\n\n• " +
                    refused.joinToString("\n• ")
            )
            .setPositiveButton("Understood", null)
            .show()
    }

    private fun syncNowManual() {
        lifecycleScope.launch {
            setSyncBusy(true, "Syncing Skill Library with your account…")
            val outcome = withContext(Dispatchers.IO) { cloudSync.syncNow() }
            setSyncBusy(false)
            when (outcome) {
                is SkillLibrarySync.SyncOutcome.Synced -> {
                    val warn = if (outcome.warnings.isNotEmpty()) " (${outcome.warnings.first()})" else ""
                    tvSyncStatus.text = "Synced: ${outcome.uploadedSkills} pushed, ${outcome.pulledSkills} pulled$warn"
                    refreshScreen()
                }
                is SkillLibrarySync.SyncOutcome.NotAvailable -> {
                    tvSyncStatus.text = outcome.reason
                }
                is SkillLibrarySync.SyncOutcome.Failed -> {
                    tvSyncStatus.text = "Sync failed: ${outcome.reason}"
                }
            }
        }
    }

    private fun triggerBackgroundSyncIfAvailable() {
        if (!cloudSync.isConfiguredAndSignedIn()) return
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { cloudSync.syncNow() }
        }
    }

    private fun setSyncBusy(busy: Boolean, label: String = "") {
        progressSync.isIndeterminate = busy
        progressSync.visibility = if (busy) View.VISIBLE else View.GONE
        if (label.isNotBlank()) tvSyncStatus.text = label
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun text(value: String, sizeSp: Float, primary: Boolean, bold: Boolean = false) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(if (primary) colors.textPrimary else colors.textSecondary)
        if (bold) typeface = JarvisFonts.bold
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = ThemeManager.createDynamicCardDrawable(
            ColorUtils.setAlphaComponent(ThemeManager.getThemeAccentColor(), 75),
            colors.cardBg,
            20f,
            1f,
            this@SkillLibraryActivity
        )
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun statusBadge(label: String, positive: Boolean) = TextView(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = JarvisFonts.bold
        setTextColor(colors.textPrimary)
        val c = if (positive) ThemeManager.getThemeSuccessColor() else ThemeManager.getThemeWarningColor()
        background = ThemeManager.createDynamicBadgeDrawable(
            ColorUtils.setAlphaComponent(c, 95),
            ColorUtils.setAlphaComponent(ThemeManager.getThemeSecondaryColor(), 95),
            10f,
            this@SkillLibraryActivity
        )
        setPadding(dp(8), dp(4), dp(8), dp(4))
    }

    private fun actionLink(label: String, warning: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = JarvisFonts.bold
        setTextColor(if (warning) ThemeManager.getThemeWarningColor() else ThemeManager.getThemeAccentColor())
        minWidth = dp(48)
        minHeight = dp(48)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(4), dp(14), dp(4))
        setOnClickListener {
            ViewSprings.pop(it, 1f, 0.94f)
            onClick()
        }
    }

    private fun button(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        minWidth = dp(48)
        minHeight = dp(48)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = JarvisFonts.bold
        setTextColor(colors.textPrimary)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = ThemeManager.createDynamicCardDrawable(
            ThemeManager.getThemeAccentColor(),
            colors.cardBg,
            14f,
            1f,
            this@SkillLibraryActivity
        )
        setOnClickListener {
            ViewSprings.pop(it, 1f, 0.94f)
            onClick()
        }
    }

    private fun pillChip(label: String, textColor: Int, fillColor: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        minWidth = dp(48)
        minHeight = dp(48)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = JarvisFonts.bold
        setTextColor(textColor)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = ThemeManager.createDynamicCardDrawable(
            ColorUtils.setAlphaComponent(textColor, 85),
            fillColor,
            14f,
            1f,
            this@SkillLibraryActivity
        )
        setOnClickListener {
            ViewSprings.pop(it, 1f, 0.94f)
            onClick()
        }
    }
}
