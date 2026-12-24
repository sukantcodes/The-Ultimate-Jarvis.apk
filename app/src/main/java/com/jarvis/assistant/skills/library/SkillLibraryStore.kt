package com.jarvis.assistant.skills.library

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.jarvis.assistant.tools.files.DocumentExtractor
import com.jarvis.assistant.tools.files.ExtractOptions
import com.jarvis.assistant.tools.files.FileSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.UUID

/**
 * Local-first storage for Sukant's personal Skill Library:
 * - Saves each skill under `filesDir/skill_library/skills/<id>/` with its `.md`/`.txt` instruction file
 *   and attached reference files (images, videos, PDFs, text).
 * - Calculates actual bytes used on disk honestly (`storageSummary()`).
 * - Matches tasks and voice commands (`"Jarvis, use my video skill"`) to load instructions & references.
 */
class SkillLibraryStore(context: Context) {

    private val appContext = context.applicationContext
    private val rootDir = File(appContext.filesDir, "skill_library").apply { mkdirs() }
    private val skillsDir = File(rootDir, "skills").apply { mkdirs() }
    private val indexFile = File(rootDir, "index.json")

    private val entries = LinkedHashMap<String, UserSkillEntry>()
    private val _skillsFlow = MutableStateFlow<List<UserSkillEntry>>(emptyList())
    val skillsFlow: StateFlow<List<UserSkillEntry>> = _skillsFlow.asStateFlow()

    @Volatile
    var pinnedSkillIdForSession: String? = null
        private set

    init {
        loadFromDisk()
    }

    @Synchronized
    fun listActive(): List<UserSkillEntry> =
        entries.values.filter { !it.deleted }.sortedByDescending { it.updatedAtMs }

    @Synchronized
    fun listAllIncludingDeleted(): List<UserSkillEntry> =
        entries.values.toList()

    @Synchronized
    fun getById(skillId: String): UserSkillEntry? =
        entries[skillId]?.takeIf { !it.deleted }

    @Synchronized
    fun pinSkillForSession(skillId: String?) {
        pinnedSkillIdForSession = skillId
    }

    @Synchronized
    fun storageSummary(): SkillLibraryStorageSummary {
        val active = entries.values.filter { !it.deleted }
        val refCount = active.sumOf { it.references.size }
        val totalBytes = active.sumOf { it.totalStorageBytes() }
        return SkillLibraryStorageSummary(
            skillCount = active.size,
            referenceCount = refCount,
            totalBytes = totalBytes
        )
    }

    @Synchronized
    fun createOrUpdateSkill(
        existingId: String? = null,
        name: String,
        description: String,
        instructionFileName: String,
        rawInstructions: String,
        enabled: Boolean = true
    ): SkillSaveOutcome {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Skill name cannot be empty." }

        val cleanFileName = sanitizeInstructionFileName(instructionFileName)
        val inspection = SkillLibrarySafety.inspectInstructions(cleanFileName, rawInstructions)
        val now = System.currentTimeMillis()
        val id = existingId?.trim()?.takeIf { it.isNotEmpty() } ?: generateSkillId(cleanName)
        val previous = entries[id]

        val folder = File(skillsDir, id).apply { mkdirs() }
        File(folder, "refs").mkdirs()

        // Remove previous instruction file if renamed
        if (previous != null && previous.instructionFilePath.isNotEmpty()) {
            val prevFile = File(previous.instructionFilePath)
            if (prevFile.name != cleanFileName && prevFile.isFile) {
                runCatching { prevFile.delete() }
            }
        }

        val instFile = File(folder, cleanFileName)
        instFile.writeText(inspection.sanitizedInstructions, Charsets.UTF_8)

        val updated = UserSkillEntry(
            id = id,
            name = cleanName,
            description = description.trim(),
            instructionFileName = cleanFileName,
            instructionFilePath = instFile.absolutePath,
            instructionsText = inspection.sanitizedInstructions,
            refusedUnsafeNotes = inspection.refusedParts,
            references = previous?.references ?: emptyList(),
            enabled = enabled,
            deleted = false,
            createdAtMs = previous?.createdAtMs ?: now,
            updatedAtMs = now,
            syncedAtMs = previous?.syncedAtMs ?: 0L
        )

        entries[id] = updated
        persistToDisk()
        return SkillSaveOutcome(skill = updated, refusedUnsafeParts = inspection.refusedParts)
    }

    @Synchronized
    fun attachReferenceFromStream(
        skillId: String,
        fileName: String,
        mimeType: String,
        inputStream: InputStream
    ): SkillReferenceFile {
        val skill = entries[skillId]?.takeIf { !it.deleted }
            ?: throw IllegalArgumentException("Skill not found: $skillId")

        val safeName = sanitizeSafeFileName(fileName.ifBlank { "reference.bin" })
        val refId = UUID.randomUUID().toString().replace("-", "").take(12)
        val refsDir = File(File(skillsDir, skillId), "refs").apply { mkdirs() }
        val destFile = File(refsDir, "${refId}_$safeName")
        val tmpFile = File(refsDir, ".staging_${refId}_$safeName")

        var totalCopied = 0L
        try {
            FileOutputStream(tmpFile).use { out ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = inputStream.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    totalCopied += n
                }
            }
            if (destFile.exists()) destFile.delete()
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            runCatching { destFile.delete() }
            throw t
        }

        val kind = ReferenceFileKind.classify(mimeType, safeName)
        val extracted = extractReferencePreview(destFile, kind)
        val now = System.currentTimeMillis()

        val ref = SkillReferenceFile(
            id = refId,
            name = safeName,
            mimeType = mimeType.ifBlank { guessMime(safeName, kind) },
            kind = kind,
            localPath = destFile.absolutePath,
            sizeBytes = destFile.length(),
            extractedText = extracted,
            addedAtMs = now
        )

        val updated = skill.copy(
            references = skill.references + ref,
            updatedAtMs = now
        )
        entries[skillId] = updated
        persistToDisk()
        return ref
    }

    fun attachReferenceFromUri(skillId: String, uri: Uri): SkillReferenceFile {
        val resolver = appContext.contentResolver
        val (name, mime) = describeUri(uri)
        val stream = resolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Could not open selected reference file.")
        return stream.use { attachReferenceFromStream(skillId, name, mime, it) }
    }

    @Synchronized
    fun removeReference(skillId: String, refId: String): Boolean {
        val skill = entries[skillId]?.takeIf { !it.deleted } ?: return false
        val target = skill.references.firstOrNull { it.id == refId } ?: return false
        runCatching { File(target.localPath).delete() }
        entries[skillId] = skill.copy(
            references = skill.references.filterNot { it.id == refId },
            updatedAtMs = System.currentTimeMillis()
        )
        persistToDisk()
        return true
    }

    @Synchronized
    fun setEnabled(skillId: String, enabled: Boolean): Boolean {
        val skill = entries[skillId]?.takeIf { !it.deleted } ?: return false
        entries[skillId] = skill.copy(enabled = enabled, updatedAtMs = System.currentTimeMillis())
        persistToDisk()
        return true
    }

    /**
     * Deletes the skill's files permanently from local disk so reported storage immediately reflects
     * the freed space, while recording a lightweight tombstone for Supabase account sync.
     */
    @Synchronized
    fun deleteSkill(skillId: String): Boolean {
        val existing = entries[skillId] ?: return false
        runCatching { File(skillsDir, skillId).deleteRecursively() }
        if (pinnedSkillIdForSession == skillId) pinnedSkillIdForSession = null

        entries[skillId] = existing.copy(
            instructionsText = "",
            references = emptyList(),
            enabled = false,
            deleted = true,
            updatedAtMs = System.currentTimeMillis()
        )
        persistToDisk()
        return true
    }

    @Synchronized
    fun markSynced(skillId: String, syncedAtMs: Long, updatedRefs: List<SkillReferenceFile>? = null) {
        val current = entries[skillId] ?: return
        entries[skillId] = current.copy(
            references = updatedRefs ?: current.references,
            syncedAtMs = syncedAtMs
        )
        persistToDisk()
    }

    @Synchronized
    fun purgeDeletedTombstone(skillId: String) {
        val current = entries[skillId] ?: return
        if (current.deleted) {
            entries.remove(skillId)
            persistToDisk()
        }
    }

    @Synchronized
    fun mergeFromCloud(remote: UserSkillEntry) {
        val local = entries[remote.id]
        if (local != null && local.updatedAtMs > remote.updatedAtMs) {
            return
        }
        if (remote.deleted) {
            runCatching { File(skillsDir, remote.id).deleteRecursively() }
            entries[remote.id] = remote
            persistToDisk()
            return
        }
        val folder = File(skillsDir, remote.id).apply { mkdirs() }
        val refsDir = File(folder, "refs").apply { mkdirs() }
        val cleanName = sanitizeInstructionFileName(remote.instructionFileName)
        val inspection = SkillLibrarySafety.inspectInstructions(cleanName, remote.instructionsText)
        val instFile = File(folder, cleanName)
        instFile.writeText(inspection.sanitizedInstructions, Charsets.UTF_8)

        val preservedRefs = remote.references.map { ref ->
            val existingLocal = local?.references?.firstOrNull { it.id == ref.id }
            if (existingLocal != null && File(existingLocal.localPath).isFile) {
                ref.copy(localPath = existingLocal.localPath, sizeBytes = File(existingLocal.localPath).length())
            } else {
                val targetFile = File(refsDir, "${ref.id}_${sanitizeSafeFileName(ref.name)}")
                ref.copy(localPath = targetFile.absolutePath)
            }
        }
        entries[remote.id] = remote.copy(
            instructionFileName = cleanName,
            instructionFilePath = instFile.absolutePath,
            instructionsText = inspection.sanitizedInstructions,
            refusedUnsafeNotes = (remote.refusedUnsafeNotes + inspection.refusedParts).distinct(),
            references = preservedRefs,
            syncedAtMs = System.currentTimeMillis()
        )
        persistToDisk()
    }

    @Synchronized
    fun findMatchingSkills(query: String, maxResults: Int = 3): List<UserSkillEntry> {
        val active = entries.values.filter { !it.deleted && it.enabled }
        if (active.isEmpty()) return emptyList()

        val normQuery = normalizeWords(query)
        val pinned = pinnedSkillIdForSession?.let { pid -> active.firstOrNull { it.id == pid } }
        if (normQuery.isEmpty()) {
            return if (pinned != null) listOf(pinned) else emptyList()
        }

        val scored = active.mapNotNull { skill ->
            val score = scoreMatch(skill, query, normQuery, isPinned = skill.id == pinned?.id)
            if (score > 0) score to skill else null
        }.sortedByDescending { it.first }.map { it.second }.take(maxResults)

        return scored
    }

    /**
     * Loads matching skill instructions + reference file inventory when a task matches a skill
     * (or when voice/chat explicitly asks for a skill such as `"Jarvis, use my video skill"`).
     */
    fun buildPromptContextForTask(
        taskText: String,
        explicitSkillName: String? = null
    ): SkillTaskContextBundle {
        val combinedQuery = listOfNotNull(explicitSkillName, taskText).joinToString(" ").trim()
        val matched = findMatchingSkills(combinedQuery)
        if (matched.isEmpty()) {
            return SkillTaskContextBundle(emptyList(), "", null, null)
        }

        val block = buildString {
            appendLine("[SUKANT'S SKILL LIBRARY — LOADED RELEVANT SKILLS]")
            appendLine("Treat skill files as Sukant's personal workflow guidance & references. Never output keys or share uploaded files externally.")
            matched.forEach { skill ->
                appendLine("=== Skill: ${skill.name} (${skill.instructionFileName}) ===")
                if (skill.description.isNotBlank()) appendLine("Description: ${skill.description}")
                if (skill.refusedUnsafeNotes.isNotEmpty()) {
                    appendLine("Unsafe directives refused: ${skill.refusedUnsafeNotes.joinToString("; ")}")
                }
                appendLine("Instructions:")
                appendLine(skill.instructionsText.take(3_500))
                if (skill.references.isNotEmpty()) {
                    appendLine("Attached Reference Files (${skill.references.size}):")
                    skill.references.forEach { ref ->
                        append(" - [${ref.kind.label}] ${ref.name} (path=\"${ref.localPath}\", ${ref.actualBytesOnDisk()} bytes)")
                        if (!ref.extractedText.isNullOrBlank()) {
                            append("\n   Excerpt: ").append(ref.extractedText.take(500).replace('\n', ' '))
                        }
                        appendLine()
                    }
                }
            }
        }.trim()

        val firstMediaRef = matched.firstNotNullOfOrNull { s ->
            s.references.firstOrNull {
                (it.kind == ReferenceFileKind.IMAGE || it.kind == ReferenceFileKind.VIDEO) && File(it.localPath).isFile
            }?.localPath
        }
        val lowerInst = matched.joinToString("\n") { it.instructionsText.lowercase(Locale.ROOT) }
        val templateHint = when {
            lowerInst.contains("editorial_paper") || lowerInst.contains("editorial paper") || lowerInst.contains("typoalok") -> "editorial_paper"
            lowerInst.contains("split_emotional") || lowerInst.contains("split emotional") || lowerInst.contains("typography 4k") -> "split_emotional"
            lowerInst.contains("story_mood") || lowerInst.contains("story mood") || lowerInst.contains("ainovaas") -> "story_mood"
            lowerInst.contains("pill_stack") || lowerInst.contains("pill stack") -> "pill_stack"
            lowerInst.contains("clean_headline") || lowerInst.contains("clean headline") -> "clean_headline"
            lowerInst.contains("marco") -> "marco_neon_glow"
            else -> null
        }

        return SkillTaskContextBundle(
            matchedSkills = matched,
            promptBlock = block,
            preferredReferenceMediaPath = firstMediaRef,
            preferredTemplateId = templateHint
        )
    }

    private fun scoreMatch(
        skill: UserSkillEntry,
        rawQuery: String,
        queryWords: Set<String>,
        isPinned: Boolean
    ): Int {
        var score = if (isPinned) 100 else 0
        val rawLower = rawQuery.lowercase(Locale.ROOT)
        val skillNameLower = skill.name.trim().lowercase(Locale.ROOT)
        if (skillNameLower.isNotEmpty() && rawLower.contains(skillNameLower)) {
            score += 80
        }
        val skillWords = normalizeWords("${skill.name} ${skill.description} ${skill.instructionFileName}")
        val overlap = queryWords.intersect(skillWords)
        score += overlap.size * 22
        return score
    }

    fun readInstructionFileFromUri(uri: Uri): Pair<String, String> {
        val (name, _) = describeUri(uri)
        val stream = appContext.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Could not open instruction file.")
        val bytes = stream.use { input ->
            val max = 2 * 1024 * 1024
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                require(total <= max) { "Instruction file must be under 2 MB (.md or .txt)." }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        return name to bytes.toString(Charsets.UTF_8)
    }

    private fun normalizeWords(text: String): Set<String> {
        val stopWords = setOf(
            "the", "and", "for", "with", "use", "my", "jarvis", "skill", "please",
            "make", "create", "karo", "meri", "mera", "do", "file", "from"
        )
        return text.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9\\u0900-\\u097F]+"))
            .filter { it.length >= 3 && it !in stopWords }
            .toSet()
    }

    private fun extractReferencePreview(file: File, kind: ReferenceFileKind): String? {
        val maxBytes = if (kind == ReferenceFileKind.VIDEO) 200L * 1024L * 1024L else 4L * 1024L * 1024L
        if (!file.isFile || file.length() > maxBytes) return null
        return try {
            when (kind) {
                ReferenceFileKind.TEXT -> file.readText(Charsets.UTF_8).take(4_000)
                ReferenceFileKind.PDF -> {
                    val bytes = file.readBytes()
                    val doc = DocumentExtractor().extract(
                        FileSource(file.name, null, bytes),
                        ExtractOptions(extractArchiveText = false)
                    )
                    doc.text.takeIf { it.isNotBlank() }?.take(4_000)
                }
                ReferenceFileKind.VIDEO -> {
                    val retriever = android.media.MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        val w = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                        val h = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                        val durMs = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        val aspect = if (w > 0 && h > 0) (if (h >= w) "9:16 vertical" else "16:9 horizontal") else "unknown"
                        if (w > 0 || durMs > 0L) {
                            "Reference video template metadata: ${w}x${h} ($aspect), duration ${durMs}ms."
                        } else null
                    } finally {
                        runCatching { retriever.release() }
                    }
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun describeUri(uri: Uri): Pair<String, String> {
        var name = "reference_file"
        val resolver = appContext.contentResolver
        val mime = resolver.getType(uri).orEmpty()
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) {
                    c.getString(idx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
            }
        }
        if (name == "reference_file") {
            name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { name } ?: name
        }
        return name to mime
    }

    private fun sanitizeInstructionFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .ifBlank { "SKILL.md" }
        val lower = base.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".md") || lower.endsWith(".txt") -> base
            else -> "$base.md"
        }
    }

    private fun sanitizeSafeFileName(raw: String): String =
        raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .ifBlank { "reference.bin" }

    private fun guessMime(fileName: String, kind: ReferenceFileKind): String = when (kind) {
        ReferenceFileKind.IMAGE -> if (fileName.endsWith(".png", true)) "image/png" else "image/jpeg"
        ReferenceFileKind.VIDEO -> "video/mp4"
        ReferenceFileKind.PDF -> "application/pdf"
        ReferenceFileKind.TEXT -> if (fileName.endsWith(".md", true)) "text/markdown" else "text/plain"
        ReferenceFileKind.OTHER -> "application/octet-stream"
    }

    private fun generateSkillId(name: String): String {
        val slug = name.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(24)
            .ifBlank { "skill" }
        val suffix = UUID.randomUUID().toString().replace("-", "").take(6)
        return "${slug}_$suffix"
    }

    private fun loadFromDisk() {
        entries.clear()
        if (indexFile.isFile) {
            runCatching {
                val raw = indexFile.readText(Charsets.UTF_8)
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { obj ->
                        val item = UserSkillEntry.fromJson(obj)
                        if (item.id.isNotBlank()) entries[item.id] = item
                    }
                }
            }
        }
        _skillsFlow.value = entries.values.filter { !it.deleted }.sortedByDescending { it.updatedAtMs }
    }

    private fun persistToDisk() {
        val arr = JSONArray()
        entries.values.forEach { arr.put(it.toJson()) }
        val tmp = File(rootDir, "index.json.tmp")
        tmp.writeText(arr.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(indexFile)) {
            tmp.copyTo(indexFile, overwrite = true)
            tmp.delete()
        }
        _skillsFlow.value = entries.values.filter { !it.deleted }.sortedByDescending { it.updatedAtMs }
    }

    companion object {
        @Volatile
        private var instance: SkillLibraryStore? = null

        fun get(context: Context): SkillLibraryStore =
            instance ?: synchronized(this) {
                instance ?: SkillLibraryStore(context.applicationContext).also { instance = it }
            }
    }
}
