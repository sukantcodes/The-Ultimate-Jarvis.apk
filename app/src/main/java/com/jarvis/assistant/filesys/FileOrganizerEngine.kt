package com.jarvis.assistant.filesys

import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

/**
 * Pure Kotlin + File IO Intelligent Organizer, Classifier, Fuzzy Searcher,
 * SHA-256 Duplicate Finder, Storage Analyzer & Audit-Logged Executor.
 */
object FileOrganizerEngine {

    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "raw", "dng")
    private val VIDEO_EXTS = setOf("mp4", "mkv", "mov", "webm", "avi", "3gp", "m4v")
    private val AUDIO_RECORD_EXTS = setOf("m4a", "amr", "3gpp", "opus", "ogg", "aac")
    private val MUSIC_EXTS = setOf("mp3", "flac", "wav", "aac", "m4a", "ogg")
    private val DOC_EXTS = setOf("doc", "docx", "txt", "md", "rtf", "odt", "pptx", "ppt", "xlsx", "xls", "csv", "json", "xml")
    private val ARCHIVE_EXTS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "tgz")
    private val CODE_EXTS = setOf("kt", "kts", "java", "py", "js", "ts", "tsx", "html", "css", "cpp", "c", "rs", "go", "gradle")

    fun classify(name: String, path: String, mimeType: String = ""): FileCategory {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val lowerName = name.lowercase(Locale.ROOT)
        val lowerPath = path.lowercase(Locale.ROOT)
        val lowerMime = mimeType.lowercase(Locale.ROOT)

        return when {
            ext == "apk" || ext == "apks" || ext == "xapk" || lowerMime == "application/vnd.android.package-archive" -> FileCategory.APK
            ext == "pdf" || lowerMime == "application/pdf" -> FileCategory.PDF
            ext in ARCHIVE_EXTS -> FileCategory.ARCHIVE
            ext in CODE_EXTS || "/projects/" in lowerPath || "/workspace/" in lowerPath -> FileCategory.PROJECT
            (ext in IMAGE_EXTS || lowerMime.startsWith("image/")) && (
                "screenshot" in lowerName || "/screenshots/" in lowerPath || lowerName.startsWith("scr_") || lowerName.startsWith("ss_")
                ) -> FileCategory.SCREENSHOT
            (ext in IMAGE_EXTS || lowerMime.startsWith("image/")) && (
                "wallpaper" in lowerName || "/wallpapers/" in lowerPath
                ) -> FileCategory.WALLPAPER
            (ext in IMAGE_EXTS || lowerMime.startsWith("image/")) && (
                "meme" in lowerName || "/memes/" in lowerPath
                ) -> FileCategory.MEME
            ext in IMAGE_EXTS || lowerMime.startsWith("image/") -> FileCategory.PHOTO
            (ext in VIDEO_EXTS || lowerMime.startsWith("video/")) && (
                "screen_record" in lowerName || "screenrecord" in lowerName || "screen-record" in lowerName ||
                    "/screenrecordings/" in lowerPath || "/screen recorder/" in lowerPath
                ) -> FileCategory.SCREEN_RECORDING
            ext in VIDEO_EXTS || lowerMime.startsWith("video/") -> FileCategory.VIDEO
            (ext in AUDIO_RECORD_EXTS || lowerMime.startsWith("audio/")) && (
                "recording" in lowerName || "voice" in lowerName || "/recordings/" in lowerPath ||
                    "/call" in lowerPath || "/voice" in lowerPath
                ) -> FileCategory.AUDIO_RECORDING
            ext in MUSIC_EXTS || lowerMime.startsWith("audio/") -> FileCategory.MUSIC
            ext in DOC_EXTS || lowerMime.startsWith("text/") -> FileCategory.DOCUMENT
            else -> FileCategory.OTHER
        }
    }

    /** Suggests a cleaner, human-readable filename while preserving extension cleanly. */
    fun suggestCleanFilename(entry: IndexedFileEntry): String {
        val ext = entry.extension.takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        val base = entry.name.removeSuffix(ext).trim()
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(entry.modifiedAtMs.takeIf { it > 0 } ?: System.currentTimeMillis()))
        val cleaned = base
            .replace(Regex("""\(\d+\)$"""), "")
            .replace(Regex("""[_-]+"""), " ")
            .replace(Regex("""\b(?:final|copy|v\d+|whatsapp image|img|vid|pxl)\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val readable = cleaned.ifBlank { entry.category.label.lowercase(Locale.ROOT).trimEnd('s') }
            .replace(" ", "_")
            .take(48)
        return "${dateStr}_${readable}$ext"
    }

    /** Fuzzy + exact + metadata file search with ranking score. */
    fun search(entries: List<IndexedFileEntry>, spec: SearchQuerySpec): List<ScoredFileResult> {
        val rawQ = spec.query.trim().lowercase(Locale.ROOT)
        val tokens = rawQ.split(Regex("""\s+""")).filter { it.isNotBlank() }
        val lowerFolder = spec.folderContains.trim().lowercase(Locale.ROOT)
        val extSet = spec.extensions.map { it.lowercase(Locale.ROOT).trimStart('.') }.toSet()

        val matches = ArrayList<ScoredFileResult>()
        for (entry in entries) {
            if (spec.categories.isNotEmpty() && entry.category !in spec.categories) continue
            if (extSet.isNotEmpty() && entry.extension.lowercase(Locale.ROOT) !in extSet) continue
            if (lowerFolder.isNotEmpty() && lowerFolder !in entry.path.lowercase(Locale.ROOT) && lowerFolder !in entry.folderLabel.lowercase(Locale.ROOT)) continue
            if (spec.modifiedAfterMs != null && entry.modifiedAtMs < spec.modifiedAfterMs) continue
            if (spec.modifiedBeforeMs != null && entry.modifiedAtMs > spec.modifiedBeforeMs) continue
            if (spec.minSizeBytes != null && entry.sizeBytes < spec.minSizeBytes) continue

            val score = if (rawQ.isEmpty()) {
                1.0
            } else {
                scoreEntry(entry, rawQ, tokens)
            }
            if (score > 0.0) {
                matches += ScoredFileResult(entry, score)
            }
        }

        val comparator = if (spec.largestFirst) {
            compareByDescending<ScoredFileResult> { it.entry.sizeBytes }.thenByDescending { it.score }
        } else {
            compareByDescending<ScoredFileResult> { it.score }.thenByDescending { it.entry.modifiedAtMs }
        }
        return matches.sortedWith(comparator).take(spec.limit.coerceIn(1, 200))
    }

    private fun scoreEntry(entry: IndexedFileEntry, fullQuery: String, tokens: List<String>): Double {
        val nameLower = entry.name.lowercase(Locale.ROOT)
        val nameNoExt = nameLower.substringBeforeLast('.')
        val pathLower = entry.path.lowercase(Locale.ROOT)

        if (nameLower == fullQuery || nameNoExt == fullQuery) return 100.0
        if (nameLower.startsWith(fullQuery)) return 85.0
        if (nameLower.contains(fullQuery)) return 72.0

        var matchedTokens = 0
        var partialScore = 0.0
        for (tok in tokens) {
            when {
                tok in nameLower -> {
                    matchedTokens++
                    partialScore += 28.0
                }
                tok in pathLower -> {
                    matchedTokens++
                    partialScore += 14.0
                }
                tok in entry.category.label.lowercase(Locale.ROOT) || tok == entry.extension.lowercase(Locale.ROOT) -> {
                    matchedTokens++
                    partialScore += 16.0
                }
                tok.length >= 3 -> {
                    // Fuzzy match against individual words in the filename
                    val words = nameNoExt.split(Regex("""[^a-z0-9]+""")).filter { it.isNotBlank() }
                    val bestDist = words.minOfOrNull { levenshtein(tok, it) } ?: Int.MAX_VALUE
                    val threshold = if (tok.length <= 4) 1 else 2
                    if (bestDist <= threshold) {
                        matchedTokens++
                        partialScore += (20.0 - bestDist * 6.0)
                    }
                }
            }
        }
        if (matchedTokens == 0) return 0.0
        val coverage = matchedTokens.toDouble() / tokens.size.coerceAtLeast(1)
        return if (coverage < 0.4 && tokens.size > 2) 0.0 else partialScore * (0.5 + 0.5 * coverage)
    }

    /** Parses natural commands like "open my Physics practical PDF" or "find the largest files in Downloads". */
    fun parseNaturalQuery(prompt: String, nowMs: Long = System.currentTimeMillis()): SearchQuerySpec {
        val lower = prompt.lowercase(Locale.ROOT)
        val cats = LinkedHashSet<FileCategory>()
        val exts = LinkedHashSet<String>()

        if ("pdf" in lower) { cats += FileCategory.PDF; exts += "pdf" }
        if ("apk" in lower) { cats += FileCategory.APK; exts += "apk" }
        if ("screenshot" in lower) cats += FileCategory.SCREENSHOT
        if ("video" in lower || "movie" in lower) cats += setOf(FileCategory.VIDEO, FileCategory.SCREEN_RECORDING)
        if ("photo" in lower || "image" in lower || "picture" in lower) cats += setOf(FileCategory.PHOTO, FileCategory.SCREENSHOT, FileCategory.WALLPAPER, FileCategory.MEME)
        if ("music" in lower || "song" in lower || "mp3" in lower) cats += FileCategory.MUSIC
        if ("recording" in lower || "audio" in lower) cats += FileCategory.AUDIO_RECORDING
        if ("archive" in lower || "zip" in lower) cats += FileCategory.ARCHIVE
        if ("document" in lower || "docx" in lower) cats += FileCategory.DOCUMENT

        val folder = when {
            "download" in lower -> "download"
            "document" in lower && "my document" !in lower -> "document"
            "dcim" in lower || "camera" in lower -> "dcim"
            "whatsapp" in lower -> "whatsapp"
            else -> ""
        }

        val modifiedAfter = when {
            "today" in lower -> nowMs - 24L * 3600_000L
            "yesterday" in lower -> nowMs - 48L * 3600_000L
            "last week" in lower || "this week" in lower -> nowMs - 7L * 24L * 3600_000L
            "last month" in lower || "this month" in lower -> nowMs - 30L * 24L * 3600_000L
            else -> null
        }

        val largestFirst = "largest" in lower || "biggest" in lower || "heaviest" in lower

        val stopWords = setOf(
            "open", "find", "show", "me", "my", "all", "the", "a", "an", "file", "files", "in", "from", "on",
            "downloaded", "download", "downloads", "last", "week", "month", "today", "yesterday", "largest",
            "biggest", "send", "share", "whatsapp", "friend", "to", "pdf", "apk", "video", "videos", "image",
            "images", "photo", "photos", "document", "documents", "duplicate", "duplicates", "please", "jarvis"
        )
        val cleanTerms = lower.split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 2 && it !in stopWords }
            .joinToString(" ")

        return SearchQuerySpec(
            query = cleanTerms,
            categories = cats,
            extensions = exts,
            folderContains = folder,
            modifiedAfterMs = modifiedAfter,
            largestFirst = largestFirst
        )
    }

    /** Size-bucketed exact SHA-256 duplicate finder (0-byte & inaccessible files ignored). */
    fun findDuplicates(
        entries: List<IndexedFileEntry>,
        hashReader: (IndexedFileEntry) -> String? = ::defaultSha256
    ): List<DuplicateGroup> {
        val bySize = entries.filter { it.sizeBytes > 0L }.groupBy { it.sizeBytes }
        val groups = ArrayList<DuplicateGroup>()
        for ((size, candidates) in bySize) {
            if (candidates.size < 2) continue
            val byHash = candidates.mapNotNull { entry ->
                val hash = hashReader(entry) ?: return@mapNotNull null
                hash to entry
            }.groupBy({ it.first }, { it.second })

            for ((hash, dupes) in byHash) {
                if (dupes.size >= 2) {
                    groups += DuplicateGroup(hash, size, dupes.sortedByDescending { it.modifiedAtMs })
                }
            }
        }
        return groups.sortedByDescending { it.reclaimableBytes }
    }

    fun analyzeStorage(entries: List<IndexedFileEntry>, duplicates: List<DuplicateGroup>): StorageAnalysisReport {
        val stats = entries.groupBy { it.category }.map { (cat, list) ->
            CategoryStorageStat(cat, list.size, list.sumOf { it.sizeBytes })
        }.sortedByDescending { it.totalBytes }
        return StorageAnalysisReport(
            totalFiles = entries.size,
            totalBytes = entries.sumOf { it.sizeBytes },
            byCategory = stats,
            largestFiles = entries.sortedByDescending { it.sizeBytes }.take(25),
            duplicateGroups = duplicates,
            totalReclaimableDuplicateBytes = duplicates.sumOf { it.reclaimableBytes }
        )
    }

    /** Builds a dry-run preview plan without touching files on disk. */
    fun previewOrganization(
        entries: List<IndexedFileEntry>,
        preset: OrganizePreset,
        storageRootDir: File,
        customRule: CustomOrganizeRule? = null
    ): OrganizePlan {
        val items = ArrayList<OrganizePlanItem>()
        var skipped = 0
        val yearMonthFmt = SimpleDateFormat("yyyy/yyyy-MM", Locale.US)

        for (entry in entries) {
            if (entry.path.isBlank() || entry.uriString.startsWith("content://com.android.externalstorage") && !File(entry.path).isFile) {
                // Local filesystem paths move directly cleanly; SAF URIs require DocumentContract move
                val f = File(entry.path)
                if (!f.isFile) {
                    skipped++
                    continue
                }
            }
            val file = File(entry.path)
            if (!file.isFile) {
                skipped++
                continue
            }

            val destSubdir: String? = when (preset) {
                OrganizePreset.ORGANIZE_DOWNLOADS -> {
                    val lowerPath = entry.path.lowercase(Locale.ROOT)
                    if ("/download" !in lowerPath) null
                    else when (entry.category) {
                        FileCategory.PDF -> "Download/Organized/PDFs"
                        FileCategory.DOCUMENT -> "Download/Organized/Documents"
                        FileCategory.APK -> "Download/Organized/APKs"
                        FileCategory.ARCHIVE -> "Download/Organized/Archives"
                        FileCategory.PHOTO, FileCategory.WALLPAPER, FileCategory.MEME -> "Download/Organized/Images"
                        FileCategory.SCREENSHOT -> "Pictures/Screenshots"
                        FileCategory.VIDEO, FileCategory.SCREEN_RECORDING -> "Download/Organized/Videos"
                        FileCategory.MUSIC, FileCategory.AUDIO_RECORDING -> "Download/Organized/Audio"
                        else -> null
                    }
                }
                OrganizePreset.SORT_VIDEOS_BY_DATE -> {
                    if (entry.category == FileCategory.VIDEO || entry.category == FileCategory.SCREEN_RECORDING) {
                        val ym = yearMonthFmt.format(Date(entry.modifiedAtMs.takeIf { it > 0 } ?: file.lastModified()))
                        "Movies/Organized/$ym"
                    } else null
                }
                OrganizePreset.SEPARATE_SCREENSHOTS -> {
                    if (entry.category == FileCategory.SCREENSHOT && "/screenshots" !in entry.path.lowercase(Locale.ROOT)) {
                        "Pictures/Screenshots"
                    } else null
                }
                OrganizePreset.CUSTOM_RULE -> {
                    val rule = customRule ?: return OrganizePlan(preset, preset.label, emptyList(), entries.size, false)
                    val catOk = rule.categories.isEmpty() || entry.category in rule.categories
                    val extOk = rule.extensions.isEmpty() || entry.extension.lowercase(Locale.ROOT) in rule.extensions
                    val folderOk = rule.sourceFolderContains.isBlank() || rule.sourceFolderContains.lowercase(Locale.ROOT) in entry.path.lowercase(Locale.ROOT)
                    if (catOk && extOk && folderOk) {
                        val baseDest = rule.destinationRelativeDir.trim('/')
                        if (rule.sortByYearMonth) "$baseDest/${yearMonthFmt.format(Date(entry.modifiedAtMs))}" else baseDest
                    } else null
                }
            }

            if (destSubdir == null) continue
            val destFolder = File(storageRootDir, destSubdir)
            val targetName = if (customRule?.renameCleanly == true) suggestCleanFilename(entry) else entry.name
            val destFile = resolveUniqueTarget(destFolder, targetName)
            if (file.parentFile?.absolutePath == destFile.parentFile?.absolutePath && file.name == destFile.name) {
                continue
            }

            items += OrganizePlanItem(
                entry = entry,
                sourcePath = file.absolutePath,
                destinationPath = destFile.absolutePath,
                suggestedName = destFile.name,
                action = "MOVE",
                reason = "${entry.category.label} -> $destSubdir"
            )
        }

        val title = if (preset == OrganizePreset.CUSTOM_RULE && customRule != null) customRule.name else preset.label
        return OrganizePlan(
            preset = preset,
            title = title,
            items = items,
            skippedCount = skipped,
            requiresUserConfirmation = items.isNotEmpty()
        )
    }

    /** Executes planned moves/renames safely across same or cross-mount filesystems and logs every step. */
    fun applyPlan(
        plan: OrganizePlan,
        onLog: (FileOperationLogEntry) -> Unit
    ): OrganizeExecutionResult {
        var ok = 0
        var fail = 0
        val moved = ArrayList<String>()
        val errs = ArrayList<String>()

        for (item in plan.items) {
            val src = File(item.sourcePath)
            val dst = resolveUniqueTarget(File(item.destinationPath).parentFile!!, File(item.destinationPath).name)
            dst.parentFile?.mkdirs()

            val success = try {
                if (!src.isFile) {
                    throw IllegalStateException("Source file missing: ${src.name}")
                }
                if (src.renameTo(dst)) {
                    true
                } else {
                    src.copyTo(dst, overwrite = false)
                    val copiedValid = dst.isFile && dst.length() == src.length()
                    if (!copiedValid) {
                        dst.delete()
                        throw IllegalStateException("Copy verification failed for ${src.name}")
                    }
                    if (!src.delete()) {
                        throw IllegalStateException("Moved copy succeeded but failed removing source ${src.name}")
                    }
                    true
                }
            } catch (ex: Exception) {
                errs += "${src.name}: ${ex.message}"
                onLog(FileOperationLogEntry(System.currentTimeMillis(), item.action, src.absolutePath, dst.absolutePath, false, ex.message ?: "error"))
                fail++
                false
            }
            if (success) {
                ok++
                moved += "${src.name} -> ${dst.parentFile?.name}/${dst.name}"
                onLog(FileOperationLogEntry(System.currentTimeMillis(), item.action, src.absolutePath, dst.absolutePath, true, item.reason))
            }
        }
        return OrganizeExecutionResult(ok, fail, moved, errs)
    }

    internal fun resolveUniqueTarget(dir: File, filename: String): File {
        val candidate = File(dir, filename)
        if (!candidate.exists()) return candidate
        val stem = filename.substringBeforeLast('.')
        val ext = filename.substringAfterLast('.', "").takeIf { it.isNotEmpty() && filename.contains('.') }?.let { ".$it" }.orEmpty()
        for (i in 2..999) {
            val next = File(dir, "$stem ($i)$ext")
            if (!next.exists()) return next
        }
        return File(dir, "${stem}_${System.currentTimeMillis()}$ext")
    }

    internal fun defaultSha256(entry: IndexedFileEntry): String? {
        val file = File(entry.path)
        if (!file.isFile || !file.canRead()) return null
        return runCatching {
            FileInputStream(file).use { sha256Stream(it) }
        }.getOrNull()
    }

    fun sha256Stream(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in a.indices) {
            curr[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                curr[j + 1] = min(min(curr[j] + 1, prev[j + 1] + 1), prev[j] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }
}
