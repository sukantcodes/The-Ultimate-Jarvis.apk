package com.jarvis.assistant.ui.files

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.filesys.FileCategory
import com.jarvis.assistant.filesys.FileOrganizerEngine
import com.jarvis.assistant.filesys.IndexedFileEntry
import com.jarvis.assistant.filesys.OrganizePreset
import com.jarvis.assistant.filesys.SearchQuerySpec
import com.jarvis.assistant.filesys.UniversalFileManager
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.premium.PremiumOptionList
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * JARVIS Universal File Access & Intelligent Organizer Hub.
 * Supports multi-source indexing (Internal Shared Storage, Downloads, MediaStore, SD Cards,
 * USB OTG / SAF Persistable Trees), fuzzy search, SHA-256 duplicates, storage breakdown,
 * dry-run organization previews, operation history, and verified WhatsApp attachment sharing.
 */
class UniversalFilesActivity : AppCompatActivity() {

    private lateinit var manager: UniversalFileManager
    private lateinit var etSearch: EditText
    private lateinit var tvPermissionStatus: TextView
    private lateinit var contentContainer: LinearLayout
    private lateinit var colors: ChatThemeColors

    private var activeTab = 0 // 0=Browse, 1=Storage, 2=Duplicates, 3=Organize, 4=History
    private var selectedCategory: FileCategory? = null
    private var currentResults: List<IndexedFileEntry> = emptyList()

    private val safTreePicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            manager.persistSafTreeUri(uri)
            Toast.makeText(this, "Folder access granted & persisted!", Toast.LENGTH_SHORT).show()
            reloadAll()
        }
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        manager = UniversalFileManager.get(this)
        colors = ChatThemeColors.of(this)
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()

        val root = FrameLayout(this)
        root.addView(
            GlassBackdropView(this).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
        )

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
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
            minWidth = dp(48f)
            minHeight = dp(48f)
            setTextColor(colors.textPrimary)
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "Universal File Access"
            textSize = 19f
            typeface = JarvisFonts.display(this@UniversalFilesActivity)
            setTextColor(colors.textPrimary)
        }
        val btnSaf = chip("Add SD / USB", secondary, colors.cardBg) { safTreePicker.launch(null) }
        val btnScan = chip("↻ Scan", accent, ColorUtils.setAlphaComponent(accent, 34)) { reloadAll() }
        header.addView(btnBack)
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(btnSaf, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(6f) })
        header.addView(btnScan, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)))
        column.addView(header)

        // Permission banner card
        tvPermissionStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(colors.textSecondary)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 80), colors.cardBg, 14f, 1f, this@UniversalFilesActivity
            )
            minHeight = dp(48f)
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { requestAllFilesIfNeeded() }
        }
        column.addView(tvPermissionStatus, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6f)
        })

        // Search input
        etSearch = EditText(this).apply {
            hint = "Search files, Physics PDF, APKs, videos last week..."
            setHintTextColor(colors.textSecondary)
            setTextColor(colors.textPrimary)
            textSize = 13.5f
            isSingleLine = true
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 75), colors.cardBg, 14f, 1f, this@UniversalFilesActivity
            )
            intent.getStringExtra(EXTRA_QUERY)?.let { setText(it) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (activeTab == 0) runSearch()
                }
            })
        }
        column.addView(etSearch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
        })

        // Section Tabs
        val tabsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val tabsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8f), 0, dp(4f)) }
        listOf("Browse & Search", "Storage Analysis", "Duplicates", "Smart Organize", "History").forEachIndexed { idx, lbl ->
            tabsRow.addView(
                chip(lbl, accent, colors.cardBg) {
                    activeTab = idx
                    renderActiveTab()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(6f) }
            )
        }
        tabsScroll.addView(tabsRow)
        column.addView(tabsScroll)

        // Category filter strip (used on Browse tab)
        val catScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val catRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(2f), 0, dp(6f)) }
        catRow.addView(chip("All", colors.textPrimary, colors.cardBg) { selectedCategory = null; activeTab = 0; runSearch() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(6f) })
        listOf(FileCategory.PDF, FileCategory.DOCUMENT, FileCategory.PHOTO, FileCategory.SCREENSHOT, FileCategory.VIDEO, FileCategory.APK, FileCategory.ARCHIVE, FileCategory.MUSIC).forEach { cat ->
            catRow.addView(chip(cat.label, secondary, colors.cardBg) { selectedCategory = cat; activeTab = 0; runSearch() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(6f) })
        }
        catScroll.addView(catRow)
        column.addView(catScroll)

        // Scrollable content body
        val scroll = ScrollView(this)
        contentContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(contentContainer)
        column.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(column)
        setContentView(root)
        updatePermissionBanner()
        reloadAll()
    }

    private fun updatePermissionBanner() {
        val summary = manager.getPermissionSummary()
        val state = if (summary.allFilesAccess) {
            "All Files Access Enabled"
        } else if (summary.mediaAccess) {
            "Media Access Active (Tap here to unlock All Files for PDFs/APKs/Archives)"
        } else {
            "Limited Storage Access — Tap here to grant All Files or use 'Add SD / USB'"
        }
        val extra = if (summary.safTreeCount > 0 || summary.secondaryVolumes.isNotEmpty()) {
            " · SAF Folders: ${summary.safTreeCount} · External Volumes: ${summary.secondaryVolumes.size}"
        } else ""
        tvPermissionStatus.text = state + extra
    }

    private fun requestAllFilesIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            runCatching {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            }.onFailure {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            }
        } else {
            Toast.makeText(this, "Storage permission already active. Tap 'Add SD / USB' for removable drives.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun reloadAll() {
        updatePermissionBanner()
        lifecycleScope.launch {
            contentContainer.removeAllViews()
            contentContainer.addView(infoLine("Indexing accessible storage (Downloads, Documents, MediaStore, SAF, USB OTG)…"))
            manager.refreshIndex()
            updatePermissionBanner()
            renderActiveTab()
        }
    }

    private fun renderActiveTab() {
        when (activeTab) {
            0 -> runSearch()
            1 -> showStorageAnalysis()
            2 -> showDuplicates()
            3 -> showOrganizeTab()
            4 -> showHistoryTab()
        }
    }

    private fun runSearch() {
        lifecycleScope.launch {
            val q = etSearch.text?.toString().orEmpty().trim()
            val results = if (q.isNotBlank()) {
                val parsed = FileOrganizerEngine.parseNaturalQuery(q)
                val finalSpec = if (selectedCategory != null) parsed.copy(categories = setOf(selectedCategory!!)) else parsed
                manager.searchStructured(finalSpec, refreshIfEmpty = false).map { it.entry }
            } else {
                manager.searchStructured(
                    SearchQuerySpec(categories = selectedCategory?.let { setOf(it) } ?: emptySet(), limit = 80),
                    refreshIfEmpty = false
                ).map { it.entry }
            }
            currentResults = results
            contentContainer.removeAllViews()
            if (results.isEmpty()) {
                contentContainer.addView(infoLine("No files matched your filter (${manager.cachedEntries().size} indexed)."))
                return@launch
            }
            results.forEach { entry -> contentContainer.addView(fileRowCard(entry)) }
        }
    }

    private fun showStorageAnalysis() {
        lifecycleScope.launch {
            contentContainer.removeAllViews()
            contentContainer.addView(infoLine("Calculating storage breakdown…"))
            val report = manager.analyzeStorage()
            contentContainer.removeAllViews()
            contentContainer.addView(
                summaryCard(
                    "Total Indexed Footprint",
                    "${report.totalFiles} files · ${UniversalFileManager.formatBytes(report.totalBytes)}\nReclaimable duplicates: ${UniversalFileManager.formatBytes(report.totalReclaimableDuplicateBytes)}"
                )
            )
            report.byCategory.forEach { st ->
                contentContainer.addView(
                    summaryCard(st.category.label, "${st.count} files · ${UniversalFileManager.formatBytes(st.totalBytes)}")
                )
            }
            if (report.largestFiles.isNotEmpty()) {
                contentContainer.addView(infoLine("Largest Files:"))
                report.largestFiles.take(12).forEach { contentContainer.addView(fileRowCard(it)) }
            }
        }
    }

    private fun showDuplicates() {
        lifecycleScope.launch {
            contentContainer.removeAllViews()
            contentContainer.addView(infoLine("Scanning byte-identical files using size buckets & SHA-256…"))
            val groups = manager.findDuplicates()
            contentContainer.removeAllViews()
            if (groups.isEmpty()) {
                contentContainer.addView(infoLine("No byte-identical duplicate files found."))
                return@launch
            }
            groups.take(20).forEach { grp ->
                val accent = ThemeManager.getThemeWarningColor()
                val card = LinearLayout(this@UniversalFilesActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                    background = ThemeManager.createDynamicCardDrawable(
                        ColorUtils.setAlphaComponent(accent, 90), colors.cardBg, 14f, 1f, this@UniversalFilesActivity
                    )
                }
                card.addView(TextView(this@UniversalFilesActivity).apply {
                    text = "${grp.entries.first().name} · ${grp.entries.size} copies (${UniversalFileManager.formatBytes(grp.reclaimableBytes)} reclaimable)"
                    setTextColor(colors.textPrimary)
                    typeface = JarvisFonts.display(this@UniversalFilesActivity)
                    textSize = 13.5f
                })
                grp.entries.forEach { copy ->
                    card.addView(TextView(this@UniversalFilesActivity).apply {
                        text = "• ${copy.path.ifBlank { copy.uriString }}"
                        setTextColor(colors.textSecondary)
                        textSize = 11.5f
                        setPadding(0, dp(3f), 0, dp(3f))
                    })
                }
                val btnClean = chip("Remove Redundant Copies (${grp.entries.size - 1})", accent, colors.bg) {
                    val extras = grp.entries.drop(1)
                    PremiumDialog.confirm(
                        this@UniversalFilesActivity,
                        "Confirm Duplicate Deletion",
                        "Delete ${extras.size} older duplicate copy(s) of '${grp.entries.first().name}' and keep newest?\nThis permanently removes those copies.",
                        "Delete Copies",
                        "Cancel",
                        isDestructive = true
                    ) { ok ->
                        if (ok) {
                            lifecycleScope.launch {
                                val res = manager.deleteEntries(extras)
                                Toast.makeText(this@UniversalFilesActivity, "Deleted ${res.succeeded}, failed ${res.failed}", Toast.LENGTH_SHORT).show()
                                showDuplicates()
                            }
                        }
                    }
                }
                card.addView(btnClean, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { topMargin = dp(6f) })
                contentContainer.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8f)
                })
            }
        }
    }

    private fun showOrganizeTab() {
        contentContainer.removeAllViews()
        listOf(
            OrganizePreset.ORGANIZE_DOWNLOADS,
            OrganizePreset.SORT_VIDEOS_BY_DATE,
            OrganizePreset.SEPARATE_SCREENSHOTS
        ).forEach { preset ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
                background = ThemeManager.createDynamicCardDrawable(
                    ColorUtils.setAlphaComponent(ThemeManager.getThemeAccentColor(), 85), colors.cardBg, 14f, 1f, this@UniversalFilesActivity
                )
            }
            card.addView(TextView(this).apply {
                text = preset.label
                setTextColor(colors.textPrimary)
                typeface = JarvisFonts.display(this@UniversalFilesActivity)
                textSize = 14.5f
            })
            val preview = manager.previewOrganize(preset)
            card.addView(TextView(this).apply {
                text = if (preview.items.isEmpty()) "Already clean (0 pending moves)."
                else "Ready to organize ${preview.items.size} file(s): e.g. ${preview.items.first().entry.name} -> ${preview.items.first().destinationPath}"
                setTextColor(colors.textSecondary)
                textSize = 12f
                setPadding(0, dp(4f), 0, dp(8f))
            })
            if (preview.items.isNotEmpty()) {
                card.addView(
                    chip("Preview & Apply (${preview.items.size})", ThemeManager.getThemeSuccessColor(), colors.bg) {
                        val sample = preview.items.take(6).joinToString("\n") { "• ${it.entry.name} -> ${File(it.destinationPath).parentFile?.name}" }
                        PremiumDialog.confirm(
                            this@UniversalFilesActivity,
                            "Confirm File Organization",
                            "Apply '${preset.label}' across ${preview.items.size} file(s)?\n\n$sample",
                            "Apply Moves",
                            "Cancel",
                            isDestructive = false
                        ) { ok ->
                            if (ok) {
                                lifecycleScope.launch {
                                    val res = manager.executeOrganizePlan(preview)
                                    Toast.makeText(this@UniversalFilesActivity, "Moved ${res.succeeded} file(s) (${res.failed} failed)", Toast.LENGTH_SHORT).show()
                                    showOrganizeTab()
                                }
                            }
                        }
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f))
                )
            }
            contentContainer.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            })
        }
    }

    private fun showHistoryTab() {
        contentContainer.removeAllViews()
        val entries = manager.getOperationHistory(60)
        if (entries.isEmpty()) {
            contentContainer.addView(infoLine("No file move/rename/delete operations recorded yet."))
            return
        }
        val fmt = SimpleDateFormat("MMM d HH:mm", Locale.US)
        entries.forEach { log ->
            contentContainer.addView(
                summaryCard(
                    "${log.action} · ${if (log.success) "Success" else "Failed"} · ${fmt.format(Date(log.timestampMs))}",
                    "${File(log.sourcePath).name}\n-> ${log.destinationPath.ifBlank { log.details }}"
                )
            )
        }
    }

    private fun fileRowCard(entry: IndexedFileEntry): View {
        val accent = ThemeManager.getThemeAccentColor()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            minHeight = dp(56f)
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 65), colors.cardBg, 14f, 1f, this@UniversalFilesActivity
            )
        }
        val meta = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        meta.addView(TextView(this).apply {
            text = entry.name
            setTextColor(colors.textPrimary)
            typeface = JarvisFonts.body(this@UniversalFilesActivity)
            textSize = 13.5f
            maxLines = 2
        })
        meta.addView(TextView(this).apply {
            text = "${entry.category.label} · ${UniversalFileManager.formatBytes(entry.sizeBytes)} · ${entry.folderLabel}"
            setTextColor(colors.textSecondary)
            textSize = 11.5f
        })
        card.addView(meta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.setOnClickListener { openFileActions(entry) }

        val wrap = FrameLayout(this)
        wrap.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6f)
        })
        return wrap
    }

    private fun openFileActions(entry: IndexedFileEntry) {
        val suggested = FileOrganizerEngine.suggestCleanFilename(entry)
        val options = listOf(
            PremiumOptionList.Option("open", "Open File", "Launch compatible viewer for ${entry.name}"),
            PremiumOptionList.Option("whatsapp", "Send on WhatsApp (Verify Recipient)", "Confirm recipient & attachment before opening WhatsApp"),
            PremiumOptionList.Option("rename_preview", "Suggested Clean Name", suggested),
            PremiumOptionList.Option("delete", "Delete File", "Permanently remove (requires confirmation)")
        )
        val list = PremiumOptionList(this, options, null).onSelect { chosen ->
            when (chosen.id) {
                "open" -> {
                    val uri = manager.resolveShareableUri(entry)
                    val open = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, entry.mimeType.ifBlank { "*/*" })
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { startActivity(Intent.createChooser(open, "Open ${entry.name}")) }
                        .onFailure { Toast.makeText(this, "No app available to open this file type", Toast.LENGTH_SHORT).show() }
                }
                "whatsapp" -> {
                    val prep = manager.prepareWhatsAppShare(entry, "")
                    PremiumDialog.confirm(
                        this,
                        "Confirm WhatsApp Attachment",
                        "Verify before sharing:\nFile: ${entry.name} (${UniversalFileManager.formatBytes(entry.sizeBytes)})\nSource: ${entry.folderLabel}\n\nYou will pick & confirm the recipient inside WhatsApp before anything sends.",
                        "Continue to WhatsApp",
                        "Cancel",
                        isDestructive = false
                    ) { ok ->
                        if (ok) {
                            val sendIntent = manager.buildWhatsAppAttachmentIntent(prep)
                            runCatching { startActivity(Intent.createChooser(sendIntent, "Select WhatsApp Recipient")) }
                        }
                    }
                }
                "rename_preview" -> {
                    val f = File(entry.path)
                    if (f.isFile) {
                        PremiumDialog.confirm(
                            this,
                            "Rename File?",
                            "Rename:\n${f.name}\n\nTo suggested name:\n$suggested",
                            "Rename",
                            "Cancel",
                            isDestructive = false
                        ) { ok ->
                            if (ok) {
                                val target = File(f.parentFile, suggested)
                                if (!target.exists() && f.renameTo(target)) {
                                    Toast.makeText(this, "Renamed to $suggested", Toast.LENGTH_SHORT).show()
                                    reloadAll()
                                } else {
                                    Toast.makeText(this, "Rename failed (target exists or read-only)", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    } else {
                        Toast.makeText(this, "Suggested name: $suggested", Toast.LENGTH_LONG).show()
                    }
                }
                "delete" -> {
                    PremiumDialog.confirm(
                        this,
                        "Delete File?",
                        "Permanently delete '${entry.name}'?\nThis cannot be undone.",
                        "Delete",
                        "Cancel",
                        isDestructive = true
                    ) { ok ->
                        if (ok) {
                            lifecycleScope.launch {
                                val res = manager.deleteEntries(listOf(entry))
                                Toast.makeText(this@UniversalFilesActivity, if (res.succeeded > 0) "Deleted" else "Delete failed", Toast.LENGTH_SHORT).show()
                                reloadAll()
                            }
                        }
                    }
                }
            }
        }.view
        PremiumDialog.create(this, entry.name, customView = list, negativeText = "Close").show()
    }

    private fun summaryCard(title: String, body: String): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(ThemeManager.getThemeAccentColor(), 75), colors.cardBg, 14f, 1f, this@UniversalFilesActivity
            )
        }
        card.addView(TextView(this).apply {
            text = title
            setTextColor(colors.textPrimary)
            typeface = JarvisFonts.display(this@UniversalFilesActivity)
            textSize = 13.5f
        })
        card.addView(TextView(this).apply {
            text = body
            setTextColor(colors.textSecondary)
            textSize = 12f
        })
        val wrap = FrameLayout(this)
        wrap.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f) })
        return wrap
    }

    private fun infoLine(msg: String): TextView = TextView(this).apply {
        text = msg
        setTextColor(colors.textSecondary)
        textSize = 12.5f
        setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
    }

    private fun chip(label: String, textColor: Int, fillColor: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            minWidth = dp(48f)
            minHeight = dp(48f)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            setTextColor(textColor)
            typeface = JarvisFonts.body(this@UniversalFilesActivity)
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(textColor, 85), fillColor, 14f, 1f, this@UniversalFilesActivity
            )
            setOnClickListener { ViewSprings.pop(it, 1f, 0.94f); onClick() }
        }

    companion object {
        const val EXTRA_QUERY = "query"

        fun launch(context: Context, query: String? = null) {
            val i = Intent(context, UniversalFilesActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                query?.let { putExtra(EXTRA_QUERY, it) }
            }
            context.startActivity(i)
        }
    }
}
