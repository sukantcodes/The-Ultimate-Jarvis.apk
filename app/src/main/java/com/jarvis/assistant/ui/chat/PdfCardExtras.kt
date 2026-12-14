package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.artifacts.ChatFileArtifact
import com.jarvis.assistant.artifacts.UniversalArtifactRegistry
import com.jarvis.assistant.pdfintel.PdfIntelRuntime
import com.jarvis.assistant.pdfintel.PdfMedium
import com.jarvis.assistant.pdfintel.PdfOutcome
import com.jarvis.assistant.pdfintel.PdfRequestProfile
import com.jarvis.assistant.pdfintel.PdfSelectionMode
import com.jarvis.assistant.pdfintel.PdfStyleRecommendation
import com.jarvis.assistant.pdfintel.PdfStyleRouter
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Adds the PDF-specific parts to the existing file card without changing its layout: for a PDF made by the PDF intelligence system it
 * shows title, style, page count and size, and a working "Change Style" button. Other files are left exactly as they were.
 */
object PdfCardExtras {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun attach(card: View, turnId: String, artifact: ChatFileArtifact) {
        if (!artifact.fileName.endsWith(".pdf", ignoreCase = true) || card !is LinearLayout) return
        val ctx = card.context
        val file = File(artifact.internalPath)
        scope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { PdfIntelRuntime.store(ctx).find(file) }.getOrNull() } ?: return@launch
            val catalog = PdfIntelRuntime.catalog(ctx)
            val pages = withContext(Dispatchers.IO) { pageCount(file) }
            val styleName = catalog.style(saved.styleId)?.name ?: saved.styleId
            val meta = card.findViewById<TextView>(R.id.tvArtifactMeta)
            val name = card.findViewById<TextView>(R.id.tvArtifactName)
            name?.text = saved.plan.metadata.title
            val info = "$styleName • ${if (pages > 0) "$pages page${if (pages == 1) "" else "s"} • " else ""}${size(file.length())} • ${saved.fidelity.label}"
            meta?.text = info
            if (card.findViewWithTag<View>(TAG) != null) return@launch
            val density = ctx.resources.displayMetrics.density
            val accent = ThemeManager.getThemeAccentColor()
            val button = TextView(ctx).apply {
                tag = TAG
                text = "Change Style"
                gravity = Gravity.CENTER
                minHeight = (44 * density).toInt(); minWidth = (48 * density).toInt()
                setPadding((14 * density).toInt(), (8 * density).toInt(), (14 * density).toInt(), (8 * density).toInt())
                textSize = 12.5f
                typeface = com.jarvis.assistant.util.JarvisFonts.bold
                setTextColor(accent)
                background = ThemeManager.createDynamicBadgeDrawable(ColorUtils.setAlphaComponent(accent, 34), ColorUtils.setAlphaComponent(accent, 24), 12f, ctx)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (8 * density).toInt() }
                contentDescription = "Change the style of this PDF"
            }
            LiquidMotion.pressFeel(button)
            button.setOnClickListener { chooseStyle(ctx, turnId, artifact, file, button, saved.selection.subjectId, saved.selection.questionTypeId, saved.selection.documentTypeId, saved.layout.print, saved.styleId) }
            card.addView(button)
        }
    }

    private fun chooseStyle(ctx: Context, turnId: String, artifact: ChatFileArtifact, file: File, button: TextView, subject: String?, question: String?, docType: String?, print: Boolean, current: String) {
        val catalog = PdfIntelRuntime.catalog(ctx)
        val family = catalog.documentType(docType)?.familyId ?: "educational"
        val ranked: List<PdfStyleRecommendation> = PdfStyleRouter(catalog).select(
            PdfRequestProfile(family, docType, subject, question, if (print) PdfMedium.PRINT else PdfMedium.HYBRID), PdfSelectionMode.RECOMMEND,
        ).ranked.filter { it.styleId != current }
        val all = catalog.styles.filter { it.id != current }.sortedBy { it.name }
        val labels = ArrayList<String>(); val ids = ArrayList<String>()
        for (r in ranked) { labels += "★ ${r.styleName} — ${r.reason}${if (r.printFriendly) "" else " (screen-first)"}"; ids += r.styleId }
        for (s in all) { if (s.id in ids) continue; labels += s.name + if (s.printFriendly) "" else " (screen-first)"; ids += s.id }
        MaterialAlertDialogBuilder(ctx, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Change style")
            .setItems(labels.toTypedArray()) { _, i -> restyle(ctx, turnId, artifact, file, button, ids[i]) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun restyle(ctx: Context, turnId: String, artifact: ChatFileArtifact, file: File, button: TextView, styleId: String) {
        button.isEnabled = false
        scope.launch {
            val outcome = PdfIntelRuntime.restyle(ctx, file, styleId) { e -> button.text = e.stage.label + "…" }
            button.isEnabled = true
            button.text = "Change Style"
            when (outcome) {
                is PdfOutcome.Done -> {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val updated = JarvisApp.instance.chatRepository.updateFileArtifact(turnId, artifact.id) { cur -> cur.copy(fileSizeBytes = file.length()) } ?: artifact.copy(fileSizeBytes = file.length())
                            UniversalArtifactRegistry.get(ctx).upsertArtifacts(listOf(updated))
                        }
                    }
                    (button.parent as? View)?.findViewById<TextView>(R.id.tvArtifactMeta)?.text =
                        "${outcome.styleName} • ${outcome.pageCount} page${if (outcome.pageCount == 1) "" else "s"} • ${size(outcome.bytes)} • ${outcome.fidelity.mode.label}"
                    Toast.makeText(ctx, if (outcome.verified) "Style changed to ${outcome.styleName}" else "Style changed, but validation found problems", Toast.LENGTH_LONG).show()
                }
                is PdfOutcome.Failed -> Toast.makeText(ctx, outcome.message, Toast.LENGTH_LONG).show()
                else -> Toast.makeText(ctx, "The style was not changed.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun pageCount(file: File): Int = runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } }
    }.getOrDefault(0)

    private fun size(bytes: Long) = if (bytes >= 1_048_576) String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0) else "${maxOf(1, bytes / 1024)} KB"
    private const val TAG = "pdf_change_style"
}
