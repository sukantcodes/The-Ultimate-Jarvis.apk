package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.artifacts.ArtifactDownloader
import com.jarvis.assistant.artifacts.ArtifactOpener
import com.jarvis.assistant.artifacts.ChatFileArtifact
import com.jarvis.assistant.artifacts.JarvisFileProvider
import com.jarvis.assistant.artifacts.UniversalArtifactRegistry
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Renders universal downloadable/openable [ChatFileArtifact] cards inside existing chat bubbles.
 * Synchronizes 100% with the active Jarvis theme via [ThemeManager] and [ChatThemeColors].
 */
object ArtifactCardBinder {
    /** A flat card surface: theme card fill, hairline rim. No glass, no gradient. */
    private fun flatSurface(context: Context, radiusDp: Float): android.graphics.drawable.Drawable =
        ChatThemeColors.cardDrawable(
            context,
            ChatThemeColors.attr(context, com.jarvis.assistant.R.attr.themeCardBg),
            ChatThemeColors.cardBorder(context),
            radiusDp,
            1f
        )


    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun bind(
        container: LinearLayout,
        turnId: String,
        artifacts: List<ChatFileArtifact>,
        onNeedLegacyStoragePermission: (() -> Unit)? = null
    ) {
        if (artifacts.isEmpty()) {
            container.visibility = View.GONE
            container.removeAllViews()
            container.tag = null
            return
        }
        container.visibility = View.VISIBLE
        val sig = artifacts.joinToString("|") {
            "${it.id}:${it.savedToDownloads}:${it.downloadedUri}:${it.fileMissing}:${it.fileSizeBytes}"
        } + "::" + ChatThemeColors.signature()
        if (container.tag == sig) return
        container.tag = sig

        container.removeAllViews()
        // One "Artifact" button per answer. The files Jarvis created are inside it, each one downloadable on its own.
        container.addView(buildArtifactButton(container.context, turnId, artifacts, onNeedLegacyStoragePermission))
    }

    private fun buildArtifactButton(
        ctx: Context,
        turnId: String,
        artifacts: List<ChatFileArtifact>,
        onNeedLegacyStoragePermission: (() -> Unit)?
    ): View {
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val accent = ThemeManager.getThemeAccentColor()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = flatSurface(ctx, 20f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            isClickable = true
            isFocusable = true
        }
        row.addView(TextView(ctx).apply {
            text = if (artifacts.size == 1) artifacts[0].displayTypeBadge() else "${artifacts.size}"
            setTextColor(accent)
            textSize = 11f
            typeface = com.jarvis.assistant.util.JarvisFonts.bold
            gravity = android.view.Gravity.CENTER
            minWidth = dp(46)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = badgeBg(ctx, accent, 36)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(10) }
        })
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(ctx).apply {
            text = "Artifact"
            setTextColor(ChatThemeColors.textPrimary(ctx))
            textSize = 14.5f
            typeface = com.jarvis.assistant.util.JarvisFonts.bold
        })
        col.addView(TextView(ctx).apply {
            text = if (artifacts.size == 1) artifacts[0].fileName else "${artifacts.size} files created by Jarvis"
            setTextColor(ChatThemeColors.textSecondary(ctx))
            textSize = 12f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        row.addView(col)
        row.addView(TextView(ctx).apply {
            text = "Open"
            setTextColor(accent)
            textSize = 12.5f
            typeface = com.jarvis.assistant.util.JarvisFonts.bold
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = badgeBg(ctx, accent, 34)
        })
        LiquidMotion.pressFeel(row)
        row.setOnClickListener { showArtifactSheet(ctx, turnId, artifacts, onNeedLegacyStoragePermission) }
        return row
    }

    private fun showArtifactSheet(
        ctx: Context,
        turnId: String,
        artifacts: List<ChatFileArtifact>,
        onNeedLegacyStoragePermission: (() -> Unit)?
    ) {
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(ctx)
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(20))
        }
        root.addView(TextView(ctx).apply {
            text = "Artifact • ${artifacts.size} file(s)"
            setTextColor(ChatThemeColors.textPrimary(ctx))
            textSize = 17f
            typeface = com.jarvis.assistant.util.JarvisFonts.bold
            setPadding(dp(4), 0, 0, dp(10))
        })
        val inflater = LayoutInflater.from(ctx)
        for (artifact in artifacts) {
            val view = inflater.inflate(R.layout.layout_file_artifact_card, list, false)
            bindCardView(view, turnId, artifact, onNeedLegacyStoragePermission)
            list.addView(view)
        }
        root.addView(android.widget.ScrollView(ctx).apply { addView(list) })
        dialog.setContentView(root)
        ChatThemeColors.applyBottomSheetSurface(dialog, root)
        dialog.show()
    }

    private fun buildBatchZipBanner(
        ctx: Context,
        artifacts: List<ChatFileArtifact>,
        onNeedLegacyStoragePermission: (() -> Unit)?
    ): View {
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val accent = ThemeManager.getThemeAccentColor()
        val success = ThemeManager.getThemeSuccessColor()
        val textPrimary = ChatThemeColors.textPrimary(ctx)
        val textSecondary = ChatThemeColors.textSecondary(ctx)
        val validCount = artifacts.count { File(it.internalPath).let { f -> f.isFile && f.length() > 0 } }

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = flatSurface(ctx, 20f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val labelCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        labelCol.addView(TextView(ctx).apply {
            text = "Collection • ${artifacts.size} artifact(s)"
            setTextColor(textPrimary)
            textSize = 13.5f
            typeface = com.jarvis.assistant.util.JarvisFonts.bold
        })
        labelCol.addView(TextView(ctx).apply {
            text = "$validCount ready on device • Package all into ZIP"
            setTextColor(textSecondary)
            textSize = 11.5f
        })
        row.addView(labelCol)

        val zipBtn = TextView(ctx).apply {
            text = "Download All ZIP"
            gravity = android.view.Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(44)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            textSize = 12f
            typeface = com.jarvis.assistant.util.JarvisFonts.bold
            setTextColor(accent)
            background = badgeBg(ctx, accent, 34)
            isEnabled = validCount > 0
            alpha = if (validCount > 0) 1f else 0.5f
        }
        LiquidMotion.pressFeel(zipBtn)
        zipBtn.setOnClickListener {
            zipBtn.isEnabled = false
            zipBtn.text = "Zipping…"
            scope.launch {
                val res = ArtifactDownloader.saveBatchAsZipToDownloads(ctx, "jarvis_collection_${System.currentTimeMillis() / 1000}", artifacts)
                when (res) {
                    is ArtifactDownloader.Outcome.Saved -> {
                        zipBtn.text = "ZIP Saved ✓"
                        zipBtn.setTextColor(success)
                        zipBtn.background = badgeBg(ctx, success, 34)
                        zipBtn.isEnabled = true
                        Toast.makeText(ctx, "Saved ${res.displayLocation}", Toast.LENGTH_SHORT).show()
                    }
                    is ArtifactDownloader.Outcome.Failed -> {
                        zipBtn.text = "Download All ZIP"
                        zipBtn.isEnabled = true
                        if (res.needsLegacyStoragePermission) onNeedLegacyStoragePermission?.invoke()
                        Toast.makeText(ctx, res.reason, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        row.addView(zipBtn)
        return row
    }

    private fun bindCardView(
        cardView: View,
        turnId: String,
        artifact: ChatFileArtifact,
        onNeedLegacyStoragePermission: (() -> Unit)?
    ) {
        val ctx = cardView.context
        val accent = ThemeManager.getThemeAccentColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val textPrimary = ChatThemeColors.textPrimary(ctx)
        val textSecondary = ChatThemeColors.textSecondary(ctx)

        // A flat slab with a hairline rim; the accent lives in the type badge and the Open key, not in a glass frame.
        cardView.setTag(com.jarvis.assistant.ui.glass.LiquidTouch.SKIP_TAG_KEY, true)
        cardView.background = ChatThemeColors.cardDrawable(
            ctx,
            ChatThemeColors.attr(ctx, com.jarvis.assistant.R.attr.themeCardBg),
            ChatThemeColors.cardBorder(ctx),
            20f,
            1f
        )

        val badge = cardView.findViewById<TextView>(R.id.tvArtifactBadge)
        val nameTv = cardView.findViewById<TextView>(R.id.tvArtifactName)
        val metaTv = cardView.findViewById<TextView>(R.id.tvArtifactMeta)
        val statusTv = cardView.findViewById<TextView>(R.id.tvArtifactStatus)
        val btnOpen = cardView.findViewById<TextView>(R.id.btnArtifactOpen)
        val btnMore = cardView.findViewById<TextView>(R.id.btnArtifactMore)

        val internalExists = File(artifact.internalPath).isFile
        val isMissing = artifact.fileMissing || (!internalExists && artifact.downloadedUri.isNullOrBlank())

        badge.text = artifact.displayTypeBadge()
        badge.setTextColor(accent)
        badge.background = badgeBg(ctx, accent, 36)

        nameTv.text = artifact.fileName
        nameTv.setTextColor(textPrimary)

        val sourceLabel = when (artifact.sourceTag) {
            "gmail_audit_pdf" -> "Gmail Audit PDF"
            "terminal_or_workspace" -> "Generated File"
            else -> "Jarvis Artifact"
        }
        metaTv.text = "${artifact.formattedSize()} • ${artifact.mimeType} • $sourceLabel"
        metaTv.setTextColor(textSecondary)

        when {
            isMissing -> {
                statusTv.visibility = View.VISIBLE
                statusTv.text = "⚠ Local file unavailable — re-generate or check Downloads/Jarvis"
                statusTv.setTextColor(warning)
            }
            artifact.savedToDownloads -> {
                statusTv.visibility = View.VISIBLE
                statusTv.text = "✓ Saved to Downloads/Jarvis"
                statusTv.setTextColor(success)
            }
            else -> {
                statusTv.visibility = View.GONE
            }
        }

        // Dynamic button styling (zero hardcoded colors). Open stays visible
        // as the primary action; Download/Share move behind the header ⋯ menu.
        btnOpen.background = badgeBg(ctx, accent, 34)
        btnOpen.setTextColor(accent)
        btnOpen.isEnabled = !isMissing
        btnOpen.alpha = if (isMissing) 0.5f else 1f
        LiquidMotion.pressFeel(btnOpen)

        btnMore.setTextColor(textSecondary)
        LiquidMotion.pressFeel(btnMore)

        btnOpen.setOnClickListener {
            when (val res = ArtifactOpener.openArtifact(ctx, artifact)) {
                is ArtifactOpener.OpenOutcome.Failed ->
                    Toast.makeText(ctx, res.reason, Toast.LENGTH_LONG).show()
                else -> Unit
            }
        }

        // Live state for the menu, mirroring the old Download button's
        // text/enabled changes (menu is rebuilt on every ⋯ tap).
        var savedToDownloads = artifact.savedToDownloads
        var downloading = false

        fun download() {
            downloading = true
            val priorStatusVisibility = statusTv.visibility
            val priorStatusText = statusTv.text
            val priorStatusColor = statusTv.currentTextColor
            statusTv.visibility = View.VISIBLE
            statusTv.text = "Saving…"
            statusTv.setTextColor(textSecondary)
            scope.launch {
                val res = ArtifactDownloader.saveToDownloads(ctx, artifact)
                downloading = false
                when (res) {
                    is ArtifactDownloader.Outcome.Saved -> {
                        val updated = withContext(Dispatchers.IO) {
                            val updatedArt = JarvisApp.instance.chatRepository.updateFileArtifact(turnId, artifact.id) { cur ->
                                cur.copy(savedToDownloads = true, downloadedUri = res.uriString, fileMissing = false)
                            } ?: artifact.copy(savedToDownloads = true, downloadedUri = res.uriString, fileMissing = false)
                            UniversalArtifactRegistry.get(ctx).upsertArtifacts(listOf(updatedArt))
                            updatedArt
                        }
                        savedToDownloads = true
                        statusTv.visibility = View.VISIBLE
                        statusTv.text = "✓ Saved to ${res.displayLocation}"
                        statusTv.setTextColor(success)
                        Toast.makeText(ctx, "Saved to ${res.displayLocation}", Toast.LENGTH_SHORT).show()
                        @Suppress("UNUSED_VARIABLE")
                        val keep = updated
                    }
                    is ArtifactDownloader.Outcome.Failed -> {
                        statusTv.visibility = priorStatusVisibility
                        statusTv.text = priorStatusText
                        statusTv.setTextColor(priorStatusColor)
                        if (res.needsLegacyStoragePermission) {
                            onNeedLegacyStoragePermission?.invoke()
                        }
                        Toast.makeText(ctx, res.reason, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        btnMore.setOnClickListener { anchor ->
            showCardMenu(
                anchor,
                listOf(
                    CardMenuItem(
                        if (savedToDownloads) "Saved ✓" else "Download",
                        enabled = internalExists && !downloading
                    ) { download() },
                    CardMenuItem("Share", enabled = !isMissing) { shareArtifact(ctx, artifact) }
                )
            )
        }

        // PDFs made by the PDF intelligence system get their title, style, page count and a Change Style button.
        PdfCardExtras.attach(cardView, turnId, artifact)
    }

    /** One entry in a card's ⋯ overflow menu. */
    private data class CardMenuItem(val title: String, val enabled: Boolean = true, val action: () -> Unit)

    /** Muse-style card overflow: secondary actions behind ⋯, same handlers as the old buttons. */
    private fun showCardMenu(anchor: View, items: List<CardMenuItem>) {
        val menu = android.widget.PopupMenu(anchor.context, anchor, android.view.Gravity.END)
        items.forEachIndexed { index, item ->
            menu.menu.add(android.view.Menu.NONE, index, index, item.title).isEnabled = item.enabled
        }
        menu.setOnMenuItemClickListener { chosen ->
            items.getOrNull(chosen.itemId)?.takeIf { it.enabled }?.action?.invoke()
            true
        }
        menu.show()
    }

    private fun badgeBg(ctx: Context, color: Int, alpha: Int) = ChatThemeColors.pillDrawable(
        ctx,
        ColorUtils.setAlphaComponent(color, alpha),
        strokeColor = ColorUtils.setAlphaComponent(color, (alpha + 40).coerceAtMost(255)),
        cornerRadiusDp = 12f
    )

    private fun shareArtifact(context: Context, artifact: ChatFileArtifact) {
        val file = File(artifact.internalPath)
        val uri: Uri? = when {
            file.isFile -> runCatching { JarvisFileProvider.uriForFile(context, file) }.getOrNull()
            !artifact.downloadedUri.isNullOrBlank() -> Uri.parse(artifact.downloadedUri)
            else -> null
        }
        if (uri == null) {
            Toast.makeText(context, "Unable to create share URI for this file.", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = ChatFileArtifact.guessMimeType(artifact.fileName, artifact.mimeType)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, artifact.fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Share ${artifact.fileName}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }.onFailure {
            Toast.makeText(context, "No share target available on device.", Toast.LENGTH_SHORT).show()
        }
    }
}
