package com.jarvis.assistant.filesys

import android.content.Context
import android.content.Intent
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.AndroidConfirmer
import com.jarvis.assistant.tools.ConfirmRequest
import com.jarvis.assistant.tools.Decision
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.ui.files.UniversalFilesActivity
import java.io.File

private fun JsonObject.str(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

/**
 * AI Tool Suite for JARVIS Universal File Access & Intelligent Organizer (`universal_files`).
 */
class UniversalFileTools(private val appContext: Context) {
    private val manager by lazy { UniversalFileManager.get(appContext) }

    fun all(): List<Tool> = listOf(
        UfSearchFiles(),
        UfFindDuplicates(),
        UfStorageAnalysis(),
        UfPreviewOrganize(),
        UfApplyOrganize(),
        UfPrepareWhatsAppShare(),
        UfOpenHub()
    )

    inner class UfSearchFiles : Tool {
        override val spec = ToolSpec(
            name = "uf_search_files",
            description = "Search user files across internal shared storage, Downloads, Documents, Pictures, Videos, Music, APKs, Archives, SD cards, and USB OTG / SAF folders using natural queries, fuzzy filenames, extensions, folder filters, date ranges, or largest-first sorting.",
            params = listOf(
                ToolParam("query", required = true, description = "Search query (e.g. 'Physics practical PDF', 'video downloaded last week', 'largest files in Downloads', 'apk')."),
                ToolParam("extension", description = "Optional extension filter (e.g. 'pdf', 'apk', 'mp4')."),
                ToolParam("folder", description = "Optional folder substring filter (e.g. 'Downloads', 'Pictures')."),
                ToolParam("largest_first", type = "boolean", description = "Sort matching results by file size descending."),
                ToolParam("refresh", type = "boolean", description = "Rescan storage before searching (default false unless index empty).")
            ),
            risk = Risk.READ,
            group = "universal_files"
        )

        override fun describe(args: JsonObject) = "Search files: ${args.str("query") ?: "*"}"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val q = args.str("query")?.trim().orEmpty()
            val refresh = args.get("refresh")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
            ctx.progress("Searching device & storage index…")
            if (refresh) manager.refreshIndex()
            val baseSpec = FileOrganizerEngine.parseNaturalQuery(q)
            val ext = args.str("extension")?.trim()?.trimStart('.')
            val folder = args.str("folder")?.trim()
            val largest = args.get("largest_first")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: baseSpec.largestFirst
            val finalSpec = baseSpec.copy(
                extensions = if (!ext.isNullOrBlank()) setOf(ext.lowercase()) else baseSpec.extensions,
                folderContains = folder?.takeIf { it.isNotBlank() } ?: baseSpec.folderContains,
                largestFirst = largest,
                limit = 25
            )
            val results = manager.searchStructured(finalSpec)
            val perms = manager.getPermissionSummary()
            if (results.isEmpty()) {
                val hint = if (!perms.allFilesAccess && !perms.mediaAccess) {
                    "\nNote: Storage permissions have not been granted yet. Ask the user to grant All Files / SAF folder access in Universal Files Hub."
                } else ""
                return ToolResult.Ok("No matching files found for \"$q\".$hint")
            }
            val text = buildString {
                appendLine("Found ${results.size} file(s) matching \"$q\":")
                results.forEachIndexed { idx, scored ->
                    val f = scored.entry
                    appendLine("${idx + 1}. ${f.name} [${f.category.label} | ${UniversalFileManager.formatBytes(f.sizeBytes)} | ${f.sourceKind.label}]")
                    appendLine("   Path: ${f.path.ifBlank { f.uriString }}")
                }
            }.trim()
            return ToolResult.Ok(text)
        }
    }

    inner class UfFindDuplicates : Tool {
        override val spec = ToolSpec(
            name = "uf_find_duplicates",
            description = "Find byte-identical duplicate images, videos, PDFs, APKs, and files using size bucketing and SHA-256 verification.",
            params = listOf(
                ToolParam("category", description = "Optional filter: PHOTO, SCREENSHOT, PDF, APK, VIDEO, DOCUMENT.")
            ),
            risk = Risk.READ,
            group = "universal_files"
        )

        override fun describe(args: JsonObject) = "Scan for SHA-256 duplicate files"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            ctx.progress("Scanning file sizes & SHA-256 hashes…")
            val categoryArg = args.str("category")?.trim()?.takeIf { it.isNotEmpty() }
            val catFilter = categoryArg?.uppercase()?.let { runCatching { FileCategory.valueOf(it) }.getOrNull() }
            if (categoryArg != null && catFilter == null)
                return ToolResult.Error("Unknown category \"$categoryArg\". Use PHOTO, SCREENSHOT, PDF, APK, VIDEO or DOCUMENT.")
            val allGroups = manager.findDuplicates()
            val groups = if (catFilter != null) {
                allGroups.filter { grp -> grp.entries.any { it.category == catFilter } }
            } else allGroups

            if (groups.isEmpty()) return ToolResult.Ok("No duplicate files detected.")
            val totalReclaim = groups.sumOf { it.reclaimableBytes }
            val out = buildString {
                appendLine("Detected ${groups.size} duplicate group(s) (~${UniversalFileManager.formatBytes(totalReclaim)} reclaimable):")
                groups.take(12).forEachIndexed { idx, grp ->
                    appendLine("${idx + 1}. ${grp.entries.first().name} (${UniversalFileManager.formatBytes(grp.sizeBytes)} x ${grp.entries.size}, sha=${grp.sha256.take(10)})")
                    grp.entries.forEach { e -> appendLine("   - ${e.path.ifBlank { e.uriString }}") }
                }
            }.trim()
            return ToolResult.Ok(out)
        }
    }

    inner class UfStorageAnalysis : Tool {
        override val spec = ToolSpec(
            name = "uf_storage_analysis",
            description = "Analyze storage usage across Photos, Screenshots, Videos, Documents, PDFs, APKs, Archives, Audio, and surface the largest files and reclaimable duplicates.",
            params = listOf(ToolParam("refresh", type = "boolean", description = "Re-index storage before analyzing (default true).")),
            risk = Risk.READ,
            group = "universal_files"
        )

        override fun describe(args: JsonObject) = "Analyze storage footprint & categories"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            ctx.progress("Analyzing storage usage…")
            val refresh = args.get("refresh")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true
            if (refresh) manager.refreshIndex()
            val report = manager.analyzeStorage()
            val out = buildString {
                appendLine("Storage Analysis: ${report.totalFiles} indexed files totaling ${UniversalFileManager.formatBytes(report.totalBytes)}")
                appendLine("Reclaimable Duplicate Space: ${UniversalFileManager.formatBytes(report.totalReclaimableDuplicateBytes)} (${report.duplicateGroups.size} groups)")
                appendLine("\nBy Category:")
                report.byCategory.take(10).forEach { st ->
                    appendLine("  - ${st.category.label}: ${st.count} files (${UniversalFileManager.formatBytes(st.totalBytes)})")
                }
                appendLine("\nLargest Files:")
                report.largestFiles.take(8).forEachIndexed { idx, f ->
                    appendLine("  ${idx + 1}. ${f.name} (${UniversalFileManager.formatBytes(f.sizeBytes)}) -> ${f.path.ifBlank { f.uriString }}")
                }
            }.trim()
            return ToolResult.Ok(out)
        }
    }

    inner class UfPreviewOrganize : Tool {
        override val spec = ToolSpec(
            name = "uf_preview_organize",
            description = "Preview a non-destructive intelligent file organization plan (Downloads cleanup, Videos sorted by Year/Month, or Screenshots separated from Photos) before moving anything.",
            params = listOf(
                ToolParam("preset", required = true, description = "One of: ORGANIZE_DOWNLOADS, SORT_VIDEOS_BY_DATE, SEPARATE_SCREENSHOTS")
            ),
            risk = Risk.READ,
            group = "universal_files"
        )

        override fun describe(args: JsonObject) = "Preview file organization (${args.str("preset") ?: "preset"})"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val preset = runCatching { OrganizePreset.valueOf(args.str("preset")?.trim()?.uppercase().orEmpty()) }
                .getOrNull() ?: return ToolResult.Error("Unknown preset \"${args.str("preset") ?: ""}\". Use ORGANIZE_DOWNLOADS, SORT_VIDEOS_BY_DATE or SEPARATE_SCREENSHOTS.")
            ctx.progress("Building organization preview…")
            if (manager.cachedEntries().isEmpty()) manager.refreshIndex()
            val plan = manager.previewOrganize(preset)
            if (plan.items.isEmpty()) {
                return ToolResult.Ok("Everything is already organized for ${preset.label} (0 pending moves).")
            }
            val out = buildString {
                appendLine("Organization Preview — ${plan.title}: ${plan.items.size} move(s) planned (no files moved yet):")
                plan.items.take(20).forEachIndexed { i, it ->
                    appendLine("${i + 1}. ${it.entry.name} -> ${it.destinationPath}")
                }
                if (plan.items.size > 20) appendLine("... and ${plan.items.size - 20} more.")
                appendLine("\nCall uf_apply_organize with the same preset if the user approves these moves.")
            }.trim()
            return ToolResult.Ok(out)
        }
    }

    inner class UfApplyOrganize : Tool {
        override val spec = ToolSpec(
            name = "uf_apply_organize",
            description = "Execute an organization plan (move/sort/rename files) ONLY after explicit user confirmation.",
            params = listOf(
                ToolParam("preset", required = true, description = "One of: ORGANIZE_DOWNLOADS, SORT_VIDEOS_BY_DATE, SEPARATE_SCREENSHOTS")
            ),
            risk = Risk.WRITE,
            group = "universal_files"
        )

        override fun describe(args: JsonObject) = "Apply organization (${args.str("preset") ?: ""})"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val preset = runCatching { OrganizePreset.valueOf(args.str("preset")?.trim()?.uppercase().orEmpty()) }
                .getOrNull() ?: return ToolResult.Error("Unknown preset \"${args.str("preset") ?: ""}\". Use ORGANIZE_DOWNLOADS, SORT_VIDEOS_BY_DATE or SEPARATE_SCREENSHOTS.")
            if (manager.cachedEntries().isEmpty()) manager.refreshIndex()
            val plan = manager.previewOrganize(preset)
            if (plan.items.isEmpty()) return ToolResult.Ok("No files needed moving for ${preset.label}.")

            val confirm = AndroidConfirmer.confirm(
                ConfirmRequest(
                    tool = "uf_apply_organize",
                    group = "universal_files",
                    summary = "Move & organize ${plan.items.size} file(s) using '${plan.title}'. Sample: ${plan.items.first().entry.name} -> ${plan.items.first().destinationPath}",
                    risk = Risk.WRITE,
                    destructive = true,
                    source = "UniversalFileManager"
                )
            )
            if (confirm == Decision.DENY) {
                return ToolResult.Denied("File organization cancelled by user.")
            }

            ctx.progress("Applying ${plan.items.size} verified file moves…")
            val result = manager.executeOrganizePlan(plan)
            val detail = buildString {
                append("Organization: ${result.succeeded} moved, ${result.failed} failed.")
                if (result.movedFiles.isNotEmpty()) append("\n").append(result.movedFiles.take(12).joinToString("\n"))
                if (result.errors.isNotEmpty()) append("\nFailures:\n").append(result.errors.take(12).joinToString("\n"))
            }
            // Nothing moved = failure, not a Done step; partial success says so plainly.
            return if (result.succeeded == 0 && result.failed > 0) ToolResult.Error(detail) else ToolResult.Ok(detail)
        }
    }

    inner class UfPrepareWhatsAppShare : Tool {
        override val spec = ToolSpec(
            name = "uf_prepare_whatsapp_share",
            description = "Locate a requested file, inspect matching recipients, request explicit user confirmation of BOTH recipient and file, and open the Android/WhatsApp attachment chooser safely. Never silently sends private files.",
            params = listOf(
                ToolParam("file_query", required = true, description = "Filename or natural description of the file to send (e.g. 'Physics practical PDF')."),
                ToolParam("recipient", description = "Optional friend/contact name to verify against Contacts."),
                ToolParam("whatsapp_variant", description = "Optional package: 'com.whatsapp' (default) or 'com.whatsapp.w4b' (Business).")
            ),
            risk = Risk.DESTRUCTIVE,
            group = "universal_files"
        )

        override fun describe(args: JsonObject) = "Verify & prepare WhatsApp share for '${args.str("file_query") ?: "file"}'"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val q = args.str("file_query")?.trim().orEmpty()
            val recipient = args.str("recipient")?.trim().orEmpty()
            if (q.isBlank()) return ToolResult.Error("Specify which file to share via WhatsApp.")

            ctx.progress("Locating requested file & recipient details…")
            val matches = manager.searchNatural(q)
            val chosen = matches.firstOrNull()?.entry
                ?: return ToolResult.Error("Could not find any accessible file matching \"$q\".")

            val prep = manager.prepareWhatsAppShare(chosen, recipient)
            val contactLine = when {
                !prep.contactsPermissionGranted -> "Contacts permission unavailable — verify recipient manually inside WhatsApp."
                prep.matchingContacts.isEmpty() && recipient.isNotBlank() -> "No contact named \"$recipient\" found — verify recipient inside WhatsApp chooser."
                prep.matchingContacts.isNotEmpty() -> "Matched contact(s): ${prep.matchingContacts.joinToString { "${it.displayName} (${it.phoneNumber})" }}"
                else -> "Recipient: select directly in WhatsApp."
            }

            val decision = AndroidConfirmer.confirm(
                ConfirmRequest(
                    tool = "uf_prepare_whatsapp_share",
                    group = "universal_files",
                    summary = "Confirm sharing private file on WhatsApp:\nFile: ${chosen.name} (${UniversalFileManager.formatBytes(chosen.sizeBytes)})\nPath: ${chosen.path.ifBlank { chosen.uriString }}\n$contactLine",
                    risk = Risk.DESTRUCTIVE,
                    destructive = true,
                    source = "WhatsAppFileShare"
                )
            )
            if (decision == Decision.DENY) {
                return ToolResult.Denied("WhatsApp file attachment cancelled — nothing was shared.")
            }

            val pkg = args.str("whatsapp_variant")?.takeIf { it == "com.whatsapp.w4b" } ?: "com.whatsapp"
            val sendIntent = manager.buildWhatsAppAttachmentIntent(prep, pkg)
            val chooser = Intent.createChooser(sendIntent, "Verify Recipient & Send ${chosen.name}").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val launched = runCatching { appContext.startActivity(chooser); true }.getOrDefault(false)
            val fileObj = File(chosen.path)
            val artifacts = if (fileObj.isFile && chosen.path.startsWith(ctx.workspace.root.absolutePath)) {
                listOf(ToolArtifact(ctx.workspace.relative(fileObj), fileObj.name, chosen.mimeType.ifBlank { "*/*" }))
            } else emptyList()

            return if (launched) {
                ToolResult.Ok(
                    "Prepared verified WhatsApp attachment sheet for '${chosen.name}' (${UniversalFileManager.formatBytes(chosen.sizeBytes)}).\n$contactLine\nUser can confirm recipient and tap Send inside WhatsApp.",
                    artifacts
                )
            } else {
                ToolResult.Error("Prepared file URI for '${chosen.name}', but no compatible share handler/WhatsApp app could be launched.")
            }
        }
    }

    inner class UfOpenHub : Tool {
        override val spec = ToolSpec(
            name = "uf_open_hub",
            description = "Open JARVIS's Universal Files & Intelligent Organizer interactive screen.",
            params = listOf(ToolParam("query", description = "Optional prefilled search filter.")),
            risk = Risk.READ,
            group = "universal_files"
        )

        override fun describe(args: JsonObject) = "Open Universal Files Hub"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            UniversalFilesActivity.launch(appContext, args.str("query"))
            return ToolResult.Ok("Opened JARVIS Universal Files & Organizer Hub.")
        }
    }
}
