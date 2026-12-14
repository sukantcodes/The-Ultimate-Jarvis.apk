package com.jarvis.assistant.ui.chat

import android.content.Context
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.pdfintel.PdfCreationSettings
import com.jarvis.assistant.pdfintel.PdfIntelRuntime
import com.jarvis.assistant.pdfintel.PdfMedium
import com.jarvis.assistant.pdfintel.PdfSelectionMode

/** The chat's PDF controls: style mode, page size, orientation, digital/print and, in Manual mode, the category and style. */
object PdfSettingsDialog {

    fun show(context: Context) {
        val settings = PdfCreationSettings(context)
        val catalog = runCatching { PdfIntelRuntime.catalog(context) }.getOrNull()
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }

        fun label(text: String) = TextView(context).apply { this.text = text; textSize = 12.5f; setPadding(0, dp(14), 0, dp(4)); alpha = 0.8f }
        fun toggle(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit): MaterialButtonToggleGroup {
            val g = MaterialButtonToggleGroup(context).apply { isSingleSelection = true; isSelectionRequired = true }
            val ids = HashMap<Int, String>()
            for ((value, text) in options) {
                val b = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    id = View.generateViewId(); this.text = text; minHeight = dp(44); minimumHeight = dp(44); isAllCaps = false
                }
                ids[b.id] = value; g.addView(b)
            }
            ids.entries.firstOrNull { it.value == selected }?.let { g.check(it.key) }
            g.addOnButtonCheckedListener { _, id, checked -> if (checked) ids[id]?.let(onPick) }
            return g
        }

        val manualBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val styleNote = TextView(context).apply { textSize = 12f; alpha = 0.8f }
        fun buildManual() {
            manualBox.removeAllViews()
            if (catalog == null) { manualBox.addView(TextView(context).apply { text = "The style library could not be loaded." }); return }
            val families = catalog.families
            val famSpinner = Spinner(context).apply { minimumHeight = dp(44) }
            val styleSpinner = Spinner(context).apply { minimumHeight = dp(44) }
            famSpinner.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, families.map { it.name.ifBlank { it.id } })
            val savedFam = settings.manualFamilyId
            famSpinner.setSelection(families.indexOfFirst { it.id == savedFam }.coerceAtLeast(0))
            fun fillStyles() {
                val fam = families[famSpinner.selectedItemPosition]
                val styles = catalog.styles.filter { fam.id in it.categories }.sortedBy { it.name }
                styleSpinner.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, styles.map { it.name + if (it.printFriendly) "" else "  (screen-first)" })
                styleSpinner.setSelection(styles.indexOfFirst { it.id == settings.manualStyleId }.coerceAtLeast(0))
                settings.manualFamilyId = fam.id
                styles.getOrNull(styleSpinner.selectedItemPosition)?.let { settings.manualStyleId = it.id; styleNote.text = if (it.printFriendly) "Print-friendly" else "Screen-first: Print mode will swap it for an ink-safe style" }
                styleSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        styles.getOrNull(pos)?.let { s -> settings.manualStyleId = s.id; styleNote.text = if (s.printFriendly) "Print-friendly" else "Screen-first: Print mode will swap it for an ink-safe style" }
                    }
                    override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
                }
            }
            famSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) { fillStyles() }
                override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
            }
            manualBox.addView(label("Category")); manualBox.addView(famSpinner)
            manualBox.addView(label("Visual style")); manualBox.addView(styleSpinner); manualBox.addView(styleNote)
            fillStyles()
        }
        fun refreshManual(mode: PdfSelectionMode) {
            manualBox.visibility = if (mode == PdfSelectionMode.MANUAL) View.VISIBLE else View.GONE
            if (mode == PdfSelectionMode.MANUAL && manualBox.childCount == 0) buildManual()
        }

        root.addView(label("Style selection"))
        root.addView(toggle(listOf("AUTO" to "Auto", "RECOMMEND" to "Recommend", "MANUAL" to "Manual"), settings.mode.name) {
            settings.mode = PdfSelectionMode.valueOf(it); refreshManual(settings.mode)
        })
        val hint = TextView(context).apply { textSize = 11.5f; alpha = 0.7f; setPadding(0, dp(4), 0, 0); text = "Auto picks the best-fitting style and rotates it so PDFs do not all look alike. Recommend does the same and lists the next best three under Change Style on the PDF card. Manual always uses the style you pick below." }
        root.addView(hint)
        root.addView(label("Page size"))
        root.addView(toggle(listOf("A4" to "A4", "Letter" to "Letter", "A3" to "A3", "A5" to "A5"), settings.pageSize) { settings.pageSize = it })
        root.addView(label("Orientation"))
        root.addView(toggle(listOf("P" to "Portrait", "L" to "Landscape"), if (settings.landscape) "L" else "P") { settings.landscape = it == "L" })
        root.addView(label("Output"))
        root.addView(toggle(listOf("DIGITAL" to "Digital", "HYBRID" to "Either", "PRINT" to "Print"), settings.medium.name) { settings.medium = PdfMedium.valueOf(it) })
        root.addView(manualBox)
        refreshManual(settings.mode)

        MaterialAlertDialogBuilder(context, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("PDF design")
            .setView(android.widget.ScrollView(context).apply { addView(root) })
            .setPositiveButton("Done", null)
            .show()
    }
}
