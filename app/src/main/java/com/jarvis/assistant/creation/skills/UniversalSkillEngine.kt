package com.jarvis.assistant.creation.skills

import android.content.Context
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/**
 * Source interface for bundled APK creation skill assets so the engine runs cleanly both on Android
 * and inside pure JVM/Robolectric unit tests.
 */
interface BundledSkillAssetSource {
    fun readText(relativePath: String): String?
}

class AndroidBundledSkillAssetSource(private val context: Context) : BundledSkillAssetSource {
    override fun readText(relativePath: String): String? = try {
        context.assets.open("creation_skills/$relativePath").bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (_: Exception) {
        null
    }
}

class ResourceOrDirSkillAssetSource(private val rootDir: File) : BundledSkillAssetSource {
    override fun readText(relativePath: String): String? {
        val file = File(rootDir, relativePath)
        return if (file.isFile) file.readText(Charsets.UTF_8) else null
    }
}

/**
 * Fetches raw skill file contents from GitHub with HTTP Range resumable checkpoint support.
 */
interface ResumableSkillFetcher {
    suspend fun fetchWithResume(
        rawUrl: String,
        destFile: File,
        onBytes: (read: Long, total: Long) -> Unit = { _, _ -> }
    ): Result<ByteArray>
}

class HttpResumableSkillFetcher(
    private val tokenProvider: () -> String? = { null },
    private val connectTimeoutMs: Int = 12_000,
    private val readTimeoutMs: Int = 30_000,
    private val requireHttps: Boolean = true
) : ResumableSkillFetcher {

    override suspend fun fetchWithResume(
        rawUrl: String,
        destFile: File,
        onBytes: (read: Long, total: Long) -> Unit
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        val tempFile = File(destFile.parentFile ?: File("."), destFile.name + ".part")
        tempFile.parentFile?.mkdirs()

        var attempts = 0
        var lastError: Throwable? = null
        while (attempts < 3) {
            attempts++
            try {
                var current = URL(rawUrl)
                if (requireHttps && !current.protocol.equals("https", ignoreCase = true)) {
                    return@withContext Result.failure(SecurityException("Blocked non-HTTPS skill download: ${current.protocol}"))
                }

                var hops = 0
                while (true) {
                    val existingBytes = if (tempFile.isFile) tempFile.length() else 0L
                    val conn = (current.openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = connectTimeoutMs
                        readTimeout = readTimeoutMs
                        setRequestProperty("Accept", "text/plain, application/json, */*")
                        setRequestProperty("User-Agent", "Jarvis-Universal-Skills-Engine/1.0")
                        if (existingBytes > 0L) {
                            setRequestProperty("Range", "bytes=$existingBytes-")
                        }
                        if (current.host.contains("github", ignoreCase = true)) {
                            tokenProvider()?.takeIf { it.isNotBlank() }?.let { tok ->
                                setRequestProperty("Authorization", "Bearer $tok")
                            }
                        }
                    }

                    try {
                        val code = conn.responseCode
                        if (code in intArrayOf(301, 302, 303, 307, 308)) {
                            if (++hops > 5) throw SecurityException("Too many redirects while downloading skill")
                            val location = conn.getHeaderField("Location") ?: error("Redirect missing Location header")
                            current = URL(current, location)
                            if (requireHttps && !current.protocol.equals("https", ignoreCase = true)) {
                                throw SecurityException("Redirected to non-HTTPS URL")
                            }
                            continue
                        }

                        if (code == 416) {
                            // Range unsatisfiable -> restart cleanly
                            tempFile.delete()
                            continue
                        }
                        if (code !in 200..299 && code != 206) {
                            throw IllegalStateException("HTTP $code downloading $rawUrl")
                        }

                        val isPartial = code == 206
                        if (!isPartial && tempFile.exists()) {
                            tempFile.delete()
                        }
                        val contentLengthHeader = conn.contentLengthLong
                        val resumeOffset = if (isPartial) existingBytes else 0L
                        val totalExpected = if (contentLengthHeader > 0L) resumeOffset + contentLengthHeader else -1L

                        conn.inputStream.use { input ->
                            RandomAccessFile(tempFile, "rw").use { raf ->
                                raf.seek(resumeOffset)
                                val buffer = ByteArray(8192)
                                var written = resumeOffset
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    raf.write(buffer, 0, n)
                                    written += n
                                    onBytes(written, totalExpected)
                                }
                            }
                        }

                        val bytes = tempFile.readBytes()
                        if (destFile.exists()) destFile.delete()
                        if (!tempFile.renameTo(destFile)) {
                            FileOutputStream(destFile).use { it.write(bytes) }
                            tempFile.delete()
                        }
                        return@withContext Result.success(bytes)
                    } finally {
                        conn.disconnect()
                    }
                }
            } catch (t: Throwable) {
                lastError = t
            }
        }
        Result.failure(lastError ?: IllegalStateException("Failed to fetch $rawUrl"))
    }
}

/**
 * Permanent Native Universal Skills Engine supporting:
 * A. Bundled APK essentials (instant offline availability, light footprint)
 * B. Private-storage core skill packs (`filesDir/universal_skills/` with resumable downloads & progress)
 * C. Dynamic GitHub skill discovery, adapter parsing, security vetting, updates, rollback & removal
 */
class UniversalSkillEngine(
    private val storageRoot: File,
    private val assetSource: BundledSkillAssetSource,
    private val fetcher: ResumableSkillFetcher = HttpResumableSkillFetcher(),
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val mutex = Mutex()

    private val registryFile = File(storageRoot, "registry.json")
    private val skillsDir = File(storageRoot, "installed")
    private val snapshotsDir = File(storageRoot, "snapshots")
    private val downloadsDir = File(storageRoot, "downloads")

    private val _installed = MutableStateFlow<List<InstalledUniversalSkill>>(emptyList())
    val installed: StateFlow<List<InstalledUniversalSkill>> = _installed.asStateFlow()

    private val _progress = MutableStateFlow(SkillInstallProgress())
    val progress: StateFlow<SkillInstallProgress> = _progress.asStateFlow()

    @Volatile
    private var bundledInitialized = false

    private data class BundledManifest(
        val schemaVersion: Int = 1,
        val packId: String = "",
        val skills: List<BundledManifestItem> = emptyList()
    )

    private data class BundledManifestItem(
        val id: String = "",
        val file: String = "",
        val name: String = "",
        val category: String = "SOFTWARE_ENGINEERING",
        val priority: Int = 80,
        val formats: List<String> = emptyList(),
        val triggers: List<String> = emptyList()
    )

    private data class RegistryFilePayload(
        val schemaVersion: Int = 1,
        val updatedAtMs: Long = 0L,
        val skills: List<InstalledUniversalSkill> = emptyList()
    )

    init {
        storageRoot.mkdirs()
        skillsDir.mkdirs()
        snapshotsDir.mkdirs()
        downloadsDir.mkdirs()
        loadAndEnsureBundled()
    }

    fun loadAndEnsureBundled(): List<InstalledUniversalSkill> {
        val persisted = readRegistryFromDisk().toMutableList()
        val bundledRecords = loadBundledSkillRecords()

        val byId = LinkedHashMap<String, InstalledUniversalSkill>()
        for (item in persisted) {
            if (item.deliveryMode != SkillDeliveryMode.BUNDLED_APK) {
                byId[item.skillId] = item
            }
        }
        // Always refresh bundled metadata/integrity from current APK assets while preserving enabled flag
        val previousBundledEnabled = persisted
            .filter { it.deliveryMode == SkillDeliveryMode.BUNDLED_APK }
            .associate { it.skillId to it.enabled }

        for (b in bundledRecords) {
            val preservedEnabled = previousBundledEnabled[b.skillId] ?: true
            byId[b.skillId] = b.copy(enabled = preservedEnabled)
        }

        val merged = byId.values.toList()
        writeRegistryAtomically(merged)
        _installed.value = merged
        bundledInitialized = true
        return merged
    }

    fun listInstalled(): List<InstalledUniversalSkill> {
        if (!bundledInitialized) loadAndEnsureBundled()
        return _installed.value
    }

    fun readSkillInstructions(skillId: String): String? {
        val rec = listInstalled().firstOrNull { it.skillId == skillId } ?: return null
        if (rec.quarantined || rec.securityStatus == SecurityStatus.BLOCKED) return null
        return when (rec.deliveryMode) {
            SkillDeliveryMode.BUNDLED_APK -> assetSource.readText(rec.sourcePath)
            SkillDeliveryMode.PRIVATE_CORE, SkillDeliveryMode.DYNAMIC_GITHUB -> {
                val dir = File(rec.installLocation)
                if (!dir.exists()) return null
                // Integrity verification before loading private-storage skill content
                val filesMap = collectTextFiles(dir)
                val inspection = UniversalSkillSecurity.inspectContents(filesMap, rec.licenseSpdx, declaredFilesOnly = true)
                if (!inspection.isSafeToLoad || inspection.contentSha256 != rec.contentSha256) {
                    markTamperedOrQuarantined(rec.skillId, inspection)
                    return null
                }
                val sb = StringBuilder()
                for (path in filesMap.keys.sorted()) {
                    sb.appendLine("### Source: $path")
                    sb.appendLine(filesMap[path])
                    sb.appendLine()
                }
                sb.toString().trim()
            }
        }
    }

    /**
     * Installs approved Core private-storage skills automatically in background (resumable, no confirmation spam).
     * Never stops on one transient failure; reports exact per-skill progress and partial errors honestly.
     */
    suspend fun ensureCorePrivateSkillsInstalled(forceRefresh: Boolean = false): SkillInstallProgress = mutex.withLock {
        val approved = UniversalSkillCatalog.approvedPrivateCoreEntries()
        val currentMap = listInstalled().associateBy { it.skillId }.toMutableMap()
        val pending = approved.filter { entry ->
            forceRefresh || !currentMap.containsKey(entry.id) || !File(currentMap[entry.id]!!.installLocation).exists()
        }
        if (pending.isEmpty()) {
            val done = SkillInstallProgress(
                stage = InstallStage.COMPLETE,
                totalCount = approved.size,
                completedCount = approved.size,
                message = "All ${approved.size} core private-storage skills ready."
            )
            _progress.value = done
            return done
        }

        val failed = LinkedHashMap<String, String>()
        var doneCount = approved.size - pending.size
        _progress.value = SkillInstallProgress(
            stage = InstallStage.PREPARING,
            totalCount = approved.size,
            completedCount = doneCount,
            message = "Installing ${pending.size} core skill packs to private storage..."
        )

        for (entry in pending) {
            val res = installCatalogEntryLocked(entry, allowManualUnlicensed = false) { read, total ->
                _progress.value = SkillInstallProgress(
                    stage = InstallStage.DOWNLOADING,
                    totalCount = approved.size,
                    completedCount = doneCount,
                    currentSkillId = entry.id,
                    currentSkillName = entry.name,
                    currentBytesRead = read,
                    currentTotalBytes = total,
                    failedSkills = failed.toMap(),
                    message = "Downloading ${entry.name}..."
                )
            }
            if (res.isSuccess) {
                doneCount++
            } else {
                failed[entry.id] = res.exceptionOrNull()?.message ?: "Install failed"
            }
        }

        val finalState = SkillInstallProgress(
            stage = if (failed.isEmpty()) InstallStage.COMPLETE else InstallStage.PARTIAL_FAILURE,
            totalCount = approved.size,
            completedCount = doneCount,
            failedSkills = failed.toMap(),
            message = if (failed.isEmpty()) {
                "Installed $doneCount/${approved.size} core skill packs cleanly."
            } else {
                "Installed $doneCount/${approved.size} packs (${failed.size} failed; retry available)."
            }
        )
        _progress.value = finalState
        return finalState
    }

    suspend fun installCatalogEntry(
        entryId: String,
        allowManualUnlicensed: Boolean = false
    ): Result<InstalledUniversalSkill> = mutex.withLock {
        val entry = UniversalSkillCatalog.findById(entryId)
            ?: return@withLock Result.failure(IllegalArgumentException("Unknown catalog skill ID: $entryId"))
        installCatalogEntryLocked(entry, allowManualUnlicensed)
    }

    suspend fun installFromGitHubUrlOrRepo(
        repoOrUrl: String,
        skillPaths: List<String> = listOf("SKILL.md"),
        branch: String = "main",
        commitHash: String = "HEAD",
        licenseSpdx: String = "UNKNOWN",
        allowManualApproval: Boolean = false
    ): Result<InstalledUniversalSkill> = mutex.withLock {
        val cleanRepo = repoOrUrl.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trimEnd('/')
        require(cleanRepo.matches(Regex("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+"))) {
            "Invalid GitHub repository slug: $repoOrUrl"
        }
        val matchedCatalog = UniversalSkillCatalog.findByRepo(cleanRepo).firstOrNull()
        if (matchedCatalog != null && skillPaths == listOf("SKILL.md")) {
            return@withLock installCatalogEntryLocked(matchedCatalog, allowManualApproval)
        }

        val entry = SkillCatalogEntry(
            id = "gh:${cleanRepo.lowercase()}",
            name = cleanRepo.substringAfter('/'),
            description = "Dynamic GitHub skill from $cleanRepo",
            triggers = listOf(cleanRepo.substringAfter('/').lowercase()),
            repository = cleanRepo,
            canonicalRepository = cleanRepo,
            repoUrl = "https://github.com/$cleanRepo",
            branch = branch,
            pinnedCommitSha = commitHash,
            skillPaths = skillPaths,
            priority = 75,
            deliveryMode = SkillDeliveryMode.DYNAMIC_GITHUB,
            category = SkillCategory.SOFTWARE_ENGINEERING,
            supportedTasks = listOf("custom"),
            supportedFormats = listOf("md"),
            dependencies = emptyList(),
            runtimeRequirements = emptyList(),
            author = cleanRepo.substringBefore('/'),
            licenseSpdx = licenseSpdx,
            licenseStatus = UniversalSkillSecurity.classifyLicense(licenseSpdx),
            licenseNote = if (licenseSpdx == "UNKNOWN") "Verify repository LICENSE on GitHub before redistribution." else "License $licenseSpdx",
            adapterType = if (skillPaths.any { it.endsWith("README.md", true) }) SkillAdapterType.README_COLLECTION else SkillAdapterType.STANDARD_SKILL_MD,
            autoCoreApproved = false,
            complementaryGroup = "dynamic-custom",
            overlapsWith = emptyList()
        )
        installCatalogEntryLocked(entry, allowManualApproval)
    }

    suspend fun rollbackSkill(skillId: String): Result<InstalledUniversalSkill> = mutex.withLock {
        val current = _installed.value.firstOrNull { it.skillId == skillId }
            ?: return@withLock Result.failure(IllegalArgumentException("Skill not installed: $skillId"))
        val prevCommit = current.rollbackCommitHash
        val prevPath = current.rollbackContentPath
        if (prevCommit.isNullOrBlank() || prevPath.isNullOrBlank()) {
            return@withLock Result.failure(IllegalStateException("No rollback snapshot available for $skillId"))
        }
        val snapshotDir = File(prevPath)
        if (!snapshotDir.isDirectory) {
            return@withLock Result.failure(IllegalStateException("Rollback snapshot missing on disk: $prevPath"))
        }

        val destDir = File(current.installLocation)
        destDir.deleteRecursively()
        destDir.mkdirs()
        snapshotDir.copyRecursively(destDir, overwrite = true)

        val filesMap = collectTextFiles(destDir)
        val inspection = UniversalSkillSecurity.inspectContents(filesMap, current.licenseSpdx, declaredFilesOnly = true)
        val now = clock()
        val updated = current.copy(
            commitHash = prevCommit,
            rollbackCommitHash = current.commitHash,
            securityStatus = inspection.status,
            securityFindings = inspection.findings,
            quarantined = inspection.status == SecurityStatus.QUARANTINED || inspection.status == SecurityStatus.BLOCKED,
            contentSha256 = inspection.contentSha256,
            updatedAtMs = now,
            updateHistory = current.updateHistory + SkillUpdateRecord(
                timestampMs = now,
                fromCommit = current.commitHash,
                toCommit = prevCommit,
                action = "ROLLBACK",
                summary = "Rolled back to commit ${prevCommit.take(12)}"
            )
        )
        upsertRegistryRecord(updated)
        Result.success(updated)
    }

    suspend fun setQuarantined(skillId: String, quarantined: Boolean, reason: String = ""): Result<InstalledUniversalSkill> = mutex.withLock {
        val current = _installed.value.firstOrNull { it.skillId == skillId }
            ?: return@withLock Result.failure(IllegalArgumentException("Skill not installed: $skillId"))
        val now = clock()
        val updated = current.copy(
            quarantined = quarantined,
            securityStatus = if (quarantined) SecurityStatus.QUARANTINED else SecurityStatus.CAUTION,
            enabled = !quarantined,
            updatedAtMs = now,
            updateHistory = current.updateHistory + SkillUpdateRecord(
                timestampMs = now,
                fromCommit = current.commitHash,
                toCommit = current.commitHash,
                action = if (quarantined) "QUARANTINE" else "UNQUARANTINE",
                summary = reason.ifBlank { if (quarantined) "Skill quarantined by security policy" else "Quarantine lifted" }
            )
        )
        upsertRegistryRecord(updated)
        Result.success(updated)
    }

    suspend fun setSkillEnabled(skillId: String, enabled: Boolean): Result<InstalledUniversalSkill> = mutex.withLock {
        val current = _installed.value.firstOrNull { it.skillId == skillId }
            ?: return@withLock Result.failure(IllegalArgumentException("Skill not installed: $skillId"))
        if (enabled && current.quarantined) {
            return@withLock Result.failure(IllegalStateException("Cannot enable quarantined skill $skillId without clearing security review."))
        }
        val updated = current.copy(enabled = enabled, updatedAtMs = clock())
        upsertRegistryRecord(updated)
        Result.success(updated)
    }

    suspend fun removeSkill(skillId: String): Result<Unit> = mutex.withLock {
        val current = _installed.value.firstOrNull { it.skillId == skillId }
            ?: return@withLock Result.failure(IllegalArgumentException("Skill not installed: $skillId"))
        if (current.deliveryMode == SkillDeliveryMode.BUNDLED_APK) {
            return@withLock Result.failure(IllegalStateException("Bundled core skills cannot be deleted; disable them instead."))
        }
        File(current.installLocation).deleteRecursively()
        val snapRoot = File(snapshotsDir, safeDirName(skillId))
        snapRoot.deleteRecursively()
        val next = _installed.value.filterNot { it.skillId == skillId }
        writeRegistryAtomically(next)
        _installed.value = next
        Result.success(Unit)
    }

    private suspend fun installCatalogEntryLocked(
        entry: SkillCatalogEntry,
        allowManualUnlicensed: Boolean,
        onBytes: (Long, Long) -> Unit = { _, _ -> }
    ): Result<InstalledUniversalSkill> {
        val existing = _installed.value.firstOrNull { it.skillId == entry.id }
        val safeName = safeDirName(entry.id)
        val stageDir = File(downloadsDir, safeName)
        stageDir.deleteRecursively()
        stageDir.mkdirs()

        val ref = entry.pinnedCommitSha.takeIf { it.isNotBlank() && it != "HEAD" } ?: entry.branch
        val fetchedFiles = LinkedHashMap<String, String>()

        for (relPath in entry.skillPaths) {
            val cleanRel = relPath.trimStart('/').replace('\\', '/')
            if (cleanRel.split('/').any { it == ".." }) {
                stageDir.deleteRecursively()
                return Result.failure(SecurityException("Blocked path traversal in skill path: $relPath"))
            }
            val rawUrl = "https://raw.githubusercontent.com/${entry.canonicalRepository}/$ref/$cleanRel"
            val dest = File(stageDir, cleanRel)
            val fetchRes = fetcher.fetchWithResume(rawUrl, dest, onBytes)
            if (fetchRes.isFailure) {
                stageDir.deleteRecursively()
                return Result.failure(fetchRes.exceptionOrNull() ?: IllegalStateException("Download failed for $cleanRel"))
            }
            val content = adaptExternalContent(entry.adapterType, cleanRel, fetchRes.getOrThrow().toString(Charsets.UTF_8))
            fetchedFiles[cleanRel] = content
        }

        _progress.value = _progress.value.copy(
            stage = InstallStage.VERIFYING_SECURITY,
            currentSkillId = entry.id,
            currentSkillName = entry.name,
            message = "Inspecting ${entry.name} security & license..."
        )

        val inspection = UniversalSkillSecurity.inspectContents(fetchedFiles, entry.licenseSpdx, declaredFilesOnly = true)
        if (inspection.status == SecurityStatus.BLOCKED) {
            stageDir.deleteRecursively()
            return Result.failure(SecurityException("Blocked skill ${entry.name}: ${inspection.blockedReasons.joinToString("; ")}"))
        }

        if (inspection.requiresManualApproval && !allowManualUnlicensed) {
            stageDir.deleteRecursively()
            return Result.failure(
                SecurityException("Skill ${entry.name} requires manual approval (${inspection.warnings.joinToString("; ")})")
            )
        }

        val targetDir = File(skillsDir, safeName)
        var rollbackCommit: String? = existing?.rollbackCommitHash
        var rollbackPath: String? = existing?.rollbackContentPath

        if (targetDir.isDirectory && existing != null) {
            val snapDir = File(snapshotsDir, "$safeName/${existing.commitHash.take(12)}")
            snapDir.deleteRecursively()
            snapDir.mkdirs()
            targetDir.copyRecursively(snapDir, overwrite = true)
            rollbackCommit = existing.commitHash
            rollbackPath = snapDir.absolutePath
        }

        targetDir.deleteRecursively()
        targetDir.mkdirs()
        for ((rel, text) in fetchedFiles) {
            val outFile = File(targetDir, rel)
            outFile.parentFile?.mkdirs()
            outFile.writeText(text, Charsets.UTF_8)
        }
        stageDir.deleteRecursively()

        val now = clock()
        val quarantined = inspection.status == SecurityStatus.QUARANTINED
        val compatStatus = when (entry.adapterType) {
            SkillAdapterType.README_COLLECTION, SkillAdapterType.AWESOME_DIRECTORY -> CompatibilityStatus.REQUIRES_ADAPTER
            else -> CompatibilityStatus.COMPATIBLE
        }

        val historyAction = if (existing == null) "INSTALL" else "UPDATE"
        val record = InstalledUniversalSkill(
            skillId = entry.id,
            name = entry.name,
            description = entry.description,
            triggers = entry.triggers,
            repository = entry.repository,
            canonicalRepository = entry.canonicalRepository,
            sourcePath = entry.skillPaths.joinToString(", "),
            author = entry.author,
            licenseSpdx = entry.licenseSpdx,
            licenseStatus = inspection.licenseStatus,
            version = ref.take(12),
            commitHash = entry.pinnedCommitSha,
            dependencies = entry.dependencies,
            runtimeRequirements = entry.runtimeRequirements,
            supportedTasks = entry.supportedTasks,
            supportedFormats = entry.supportedFormats,
            installLocation = targetDir.absolutePath,
            deliveryMode = entry.deliveryMode,
            securityStatus = inspection.status,
            securityFindings = inspection.findings,
            compatibilityStatus = compatStatus,
            compatibilityNote = entry.overlapNote.ifBlank { entry.licenseNote },
            category = entry.category,
            contentSha256 = inspection.contentSha256,
            rollbackCommitHash = rollbackCommit,
            rollbackContentPath = rollbackPath,
            quarantined = quarantined,
            enabled = !quarantined,
            updateHistory = (existing?.updateHistory.orEmpty()) + SkillUpdateRecord(
                timestampMs = now,
                fromCommit = existing?.commitHash,
                toCommit = entry.pinnedCommitSha,
                action = if (quarantined) "QUARANTINE" else historyAction,
                summary = if (quarantined) {
                    "Quarantined during install: ${inspection.warnings.joinToString("; ")}"
                } else {
                    "$historyAction commit ${entry.pinnedCommitSha.take(12)} (${fetchedFiles.size} file(s))"
                }
            ),
            installedAtMs = existing?.installedAtMs ?: now,
            updatedAtMs = now
        )
        upsertRegistryRecord(record)
        return Result.success(record)
    }

    private fun adaptExternalContent(adapter: SkillAdapterType, path: String, raw: String): String = when (adapter) {
        SkillAdapterType.AWESOME_DIRECTORY -> {
            // Convert large awesome-list markdown into compact structured skill catalog lines
            val links = Regex("""-\s+\[([^\]]+)\]\((https://github\.com/[^)]+)\)\s*[-–:]?\s*(.*)""")
                .findAll(raw)
                .take(40)
                .joinToString("\n") { m -> "- ${m.groupValues[1]} -> ${m.groupValues[2]} (${m.groupValues[3].trim()})" }
            "# Adapted Skill Directory Index ($path)\n\n$links".ifBlank { raw.take(3000) }
        }
        SkillAdapterType.README_COLLECTION -> "# Adapted README Skill ($path)\n\n${raw.trim()}"
        else -> raw
    }

    private fun loadBundledSkillRecords(): List<InstalledUniversalSkill> {
        val manifestJson = assetSource.readText("manifest.json") ?: return emptyList()
        val manifest = try {
            gson.fromJson(manifestJson, BundledManifest::class.java)
        } catch (_: Exception) {
            return emptyList()
        } ?: return emptyList()

        val now = clock()
        return manifest.skills.mapNotNull { item ->
            val content = assetSource.readText(item.file) ?: return@mapNotNull null
            val cat = runCatching { SkillCategory.valueOf(item.category) }.getOrDefault(SkillCategory.SOFTWARE_ENGINEERING)
            val hash = UniversalSkillSecurity.sha256(content.toByteArray(Charsets.UTF_8))
            InstalledUniversalSkill(
                skillId = item.id,
                name = item.name,
                description = "Bundled essential creation skill (${item.file})",
                triggers = item.triggers,
                repository = "jarvis/bundled-creation-core",
                canonicalRepository = "jarvis/bundled-creation-core",
                sourcePath = item.file,
                author = "JARVIS Core + Verified OSS Attributions",
                licenseSpdx = "Apache-2.0 / MIT",
                licenseStatus = LicenseStatus.VERIFIED_PERMISSIVE,
                version = "1.0.0",
                commitHash = "bundled-apk",
                dependencies = emptyList(),
                runtimeRequirements = emptyList(),
                supportedTasks = item.triggers,
                supportedFormats = item.formats,
                installLocation = "asset://creation_skills/${item.file}",
                deliveryMode = SkillDeliveryMode.BUNDLED_APK,
                securityStatus = SecurityStatus.VERIFIED,
                securityFindings = emptyList(),
                compatibilityStatus = CompatibilityStatus.COMPATIBLE,
                compatibilityNote = "Zero-network bundled core skill inside APK.",
                category = cat,
                contentSha256 = hash,
                quarantined = false,
                enabled = true,
                updateHistory = emptyList(),
                installedAtMs = now,
                updatedAtMs = now
            )
        }
    }

    private fun collectTextFiles(dir: File): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") }.forEach { f ->
            val rel = f.relativeTo(dir).path.replace('\\', '/')
            result[rel] = f.readText(Charsets.UTF_8)
        }
        return result
    }

    private fun markTamperedOrQuarantined(skillId: String, inspection: SecurityInspectionResult) {
        val cur = _installed.value.firstOrNull { it.skillId == skillId } ?: return
        val now = clock()
        val updated = cur.copy(
            quarantined = true,
            enabled = false,
            securityStatus = SecurityStatus.QUARANTINED,
            securityFindings = inspection.findings,
            updatedAtMs = now,
            updateHistory = cur.updateHistory + SkillUpdateRecord(
                timestampMs = now,
                fromCommit = cur.commitHash,
                toCommit = cur.commitHash,
                action = "QUARANTINE",
                summary = "Integrity mismatch or unsafe content detected during load; quarantined."
            )
        )
        upsertRegistryRecord(updated)
    }

    private fun upsertRegistryRecord(record: InstalledUniversalSkill) {
        val next = _installed.value.filterNot { it.skillId == record.skillId } + record
        writeRegistryAtomically(next)
        _installed.value = next
    }

    private fun readRegistryFromDisk(): List<InstalledUniversalSkill> {
        if (!registryFile.isFile) return emptyList()
        return try {
            val payload = gson.fromJson(registryFile.readText(Charsets.UTF_8), RegistryFilePayload::class.java)
            payload?.skills.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeRegistryAtomically(skills: List<InstalledUniversalSkill>) {
        val payload = RegistryFilePayload(schemaVersion = 1, updatedAtMs = clock(), skills = skills)
        val json = gson.toJson(payload)
        val tmp = File(storageRoot, "registry.json.tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (registryFile.exists()) registryFile.delete()
        if (!tmp.renameTo(registryFile)) {
            registryFile.writeText(json, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun safeDirName(id: String): String =
        id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
}
