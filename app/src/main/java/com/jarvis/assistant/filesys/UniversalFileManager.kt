package com.jarvis.assistant.filesys

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.jarvis.assistant.artifacts.JarvisFileProvider
import com.jarvis.assistant.gallery.GalleryPermissionManager
import com.jarvis.assistant.util.ContactCaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.Locale

data class StoragePermissionsSummary(
    val allFilesAccess: Boolean,
    val mediaAccess: Boolean,
    val safTreeCount: Int,
    val secondaryVolumes: List<String>
)

data class WhatsAppRecipientMatch(
    val displayName: String,
    val phoneNumber: String
)

data class WhatsAppSharePreparation(
    val entry: IndexedFileEntry,
    val shareUri: Uri,
    val mimeType: String,
    val recipientQuery: String,
    val matchingContacts: List<WhatsAppRecipientMatch>,
    val contactsPermissionGranted: Boolean
)

/**
 * Permission-aware JARVIS Universal File Access & Indexing Engine.
 * Discovers files across Internal Shared Storage, Downloads, Documents, MediaStore,
 * external SD cards / USB OTG paths, persisted SAF document trees, and JARVIS Workspace.
 */
class UniversalFileManager(private val appContext: Context) {

    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val metaDir = File(appContext.filesDir, "workspace/.jarvis_files").apply { mkdirs() }
    private val indexFile = File(metaDir, "file_index.json")
    private val historyFile = File(metaDir, "operation_history.jsonl")
    private val rulesFile = File(metaDir, "custom_rules.json")
    private val sharedCacheDir = File(appContext.filesDir, "artifacts/shared").apply { mkdirs() }
    private val gson: Gson = GsonBuilder().create()
    private val indexLock = Any()
    @Volatile private var cachedIndex: List<IndexedFileEntry> = emptyList()

    init {
        loadCachedIndex()
    }

    fun getPermissionSummary(): StoragePermissionsSummary {
        val allFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            GalleryPermissionManager.hasAnyMediaAccess(appContext)
        }
        val mediaOk = GalleryPermissionManager.hasAnyMediaAccess(appContext)
        val safCount = getPersistedSafTrees().size
        val volumes = discoverMountedSecondaryRoots().map { it.name }
        return StoragePermissionsSummary(allFiles, mediaOk, safCount, volumes)
    }

    fun getPersistedSafTrees(): List<Uri> {
        val raw = prefs.getStringSet(KEY_SAF_TREES, emptySet()).orEmpty()
        return raw.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
    }

    fun persistSafTreeUri(uri: Uri): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { appContext.contentResolver.takePersistableUriPermission(uri, flags) }
            .onFailure {
                runCatching { appContext.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        val updated = prefs.getStringSet(KEY_SAF_TREES, emptySet()).orEmpty().toMutableSet()
        updated += uri.toString()
        prefs.edit().putStringSet(KEY_SAF_TREES, updated).apply()
        return true
    }

    fun getCustomRules(): List<CustomOrganizeRule> = synchronized(indexLock) {
        if (!rulesFile.isFile) return@synchronized emptyList()
        runCatching {
            val type = object : TypeToken<List<CustomOrganizeRule>>() {}.type
            gson.fromJson<List<CustomOrganizeRule>>(rulesFile.readText(), type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun saveCustomRule(rule: CustomOrganizeRule) = synchronized(indexLock) {
        val list = getCustomRules().toMutableList()
        list.removeAll { it.name.equals(rule.name, ignoreCase = true) }
        list += rule
        runCatching { rulesFile.writeText(gson.toJson(list)) }
    }

    fun getOperationHistory(limit: Int = 80): List<FileOperationLogEntry> = synchronized(indexLock) {
        if (!historyFile.isFile) return@synchronized emptyList()
        return@synchronized historyFile.readLines()
            .asReversed()
            .take(limit)
            .mapNotNull { line -> runCatching { gson.fromJson(line, FileOperationLogEntry::class.java) }.getOrNull() }
    }

    fun appendOperationLog(entry: FileOperationLogEntry) = synchronized(indexLock) {
        runCatching {
            historyFile.appendText(gson.toJson(entry) + "\n")
        }
    }

    fun cachedEntries(): List<IndexedFileEntry> = synchronized(indexLock) { cachedIndex }

    suspend fun refreshIndex(maxEntries: Int = 12_000): List<IndexedFileEntry> = withContext(Dispatchers.IO) {
        val collected = LinkedHashMap<String, IndexedFileEntry>()

        // 1. Direct filesystem roots (Internal Shared + Downloads + Documents + Mounted SD / USB OTG + Workspace)
        val roots = ArrayList<Pair<File, StorageSourceKind>>()
        val primary = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        if (primary != null && primary.exists() && primary.canRead()) {
            roots += primary to StorageSourceKind.INTERNAL_SHARED
        }
        discoverMountedSecondaryRoots().forEach { vol ->
            val kind = if ("usb" in vol.name.lowercase(Locale.ROOT) || "otg" in vol.name.lowercase(Locale.ROOT)) {
                StorageSourceKind.USB_OTG
            } else {
                StorageSourceKind.SD_CARD
            }
            roots += vol to kind
        }
        roots += File(appContext.filesDir, "workspace") to StorageSourceKind.JARVIS_WORKSPACE
        roots += File(appContext.filesDir, "artifacts") to StorageSourceKind.JARVIS_WORKSPACE

        for ((root, kind) in roots) {
            scanDirectoryRoot(root, kind, collected, maxEntries)
            if (collected.size >= maxEntries) break
        }

        // 2. MediaStore discovery (covers scoped media, APKs, PDFs, Documents on Android 10-14+)
        if (collected.size < maxEntries) {
            scanMediaStore(collected, maxEntries - collected.size)
        }

        // 3. Persistable SAF document trees (SD card folders, USB OTG drives granted via picker)
        if (collected.size < maxEntries) {
            for (treeUri in getPersistedSafTrees()) {
                scanSafTree(treeUri, collected, maxEntries)
                if (collected.size >= maxEntries) break
            }
        }

        val list = collected.values.sortedByDescending { it.modifiedAtMs }
        synchronized(indexLock) {
            cachedIndex = list
            runCatching { indexFile.writeText(gson.toJson(list)) }
        }
        list
    }

    suspend fun searchNatural(prompt: String, refreshIfEmpty: Boolean = true): List<ScoredFileResult> {
        var current = cachedEntries()
        if (current.isEmpty() && refreshIfEmpty) {
            current = refreshIndex()
        }
        val spec = FileOrganizerEngine.parseNaturalQuery(prompt)
        return FileOrganizerEngine.search(current, spec)
    }

    suspend fun searchStructured(spec: SearchQuerySpec, refreshIfEmpty: Boolean = true): List<ScoredFileResult> {
        var current = cachedEntries()
        if (current.isEmpty() && refreshIfEmpty) {
            current = refreshIndex()
        }
        return FileOrganizerEngine.search(current, spec)
    }

    suspend fun findDuplicates(): List<DuplicateGroup> = withContext(Dispatchers.IO) {
        var current = cachedEntries()
        if (current.isEmpty()) current = refreshIndex()
        FileOrganizerEngine.findDuplicates(current) { entry -> computeEntrySha256(entry) }
    }

    suspend fun analyzeStorage(): StorageAnalysisReport = withContext(Dispatchers.IO) {
        var current = cachedEntries()
        if (current.isEmpty()) current = refreshIndex()
        val dupes = FileOrganizerEngine.findDuplicates(current) { entry -> computeEntrySha256(entry) }
        FileOrganizerEngine.analyzeStorage(current, dupes)
    }

    fun previewOrganize(preset: OrganizePreset, customRule: CustomOrganizeRule? = null): OrganizePlan {
        val root = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()?.takeIf { it.canWrite() }
            ?: File(appContext.filesDir, "workspace")
        return FileOrganizerEngine.previewOrganization(cachedEntries(), preset, root, customRule)
    }

    suspend fun executeOrganizePlan(plan: OrganizePlan): OrganizeExecutionResult = withContext(Dispatchers.IO) {
        val res = FileOrganizerEngine.applyPlan(plan) { log -> appendOperationLog(log) }
        if (res.succeeded > 0) refreshIndex()
        res
    }

    suspend fun deleteEntries(entries: List<IndexedFileEntry>): OrganizeExecutionResult = withContext(Dispatchers.IO) {
        var ok = 0
        var fail = 0
        val deleted = ArrayList<String>()
        val errs = ArrayList<String>()

        for (entry in entries) {
            val done = runCatching {
                val f = File(entry.path)
                when {
                    f.isFile -> f.delete()
                    entry.uriString.startsWith("content://") -> {
                        val uri = Uri.parse(entry.uriString)
                        if (entry.sourceKind == StorageSourceKind.SAF_EXTERNAL || entry.sourceKind == StorageSourceKind.USB_OTG) {
                            DocumentsContract.deleteDocument(appContext.contentResolver, uri)
                        } else {
                            appContext.contentResolver.delete(uri, null, null) > 0
                        }
                    }
                    else -> false
                }
            }.getOrDefault(false)

            appendOperationLog(
                FileOperationLogEntry(
                    timestampMs = System.currentTimeMillis(),
                    action = "DELETE",
                    sourcePath = entry.path.ifBlank { entry.uriString },
                    destinationPath = "",
                    success = done,
                    details = if (done) "User-confirmed deletion" else "Failed deleting ${entry.name}"
                )
            )
            if (done) {
                ok++
                deleted += entry.name
            } else {
                fail++
                errs += "Could not delete ${entry.name} (missing write permission or scoped restriction)."
            }
        }
        if (ok > 0) refreshIndex()
        OrganizeExecutionResult(ok, fail, deleted, errs)
    }

    fun prepareWhatsAppShare(entry: IndexedFileEntry, recipientQuery: String): WhatsAppSharePreparation {
        val shareUri = resolveShareableUri(entry)
        val contactsOk = ContactCaller.hasContactsPermission(appContext)
        val matches = if (contactsOk && recipientQuery.isNotBlank()) {
            ContactCaller.findMatches(appContext, recipientQuery)
                .distinctBy { "${it.name}:${it.number}" }
                .take(8)
                .map { WhatsAppRecipientMatch(it.name, it.number) }
        } else {
            emptyList()
        }
        val mime = entry.mimeType.ifBlank { guessMime(entry.name) }
        return WhatsAppSharePreparation(
            entry = entry,
            shareUri = shareUri,
            mimeType = mime,
            recipientQuery = recipientQuery,
            matchingContacts = matches,
            contactsPermissionGranted = contactsOk
        )
    }

    fun buildWhatsAppAttachmentIntent(prep: WhatsAppSharePreparation, targetPackage: String = "com.whatsapp"): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = prep.mimeType
            putExtra(Intent.EXTRA_STREAM, prep.shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            val pm = appContext.packageManager
            val hasPkg = runCatching { pm.getPackageInfo(targetPackage, 0); true }.getOrDefault(false)
            if (hasPkg) setPackage(targetPackage)
        }
        return send
    }

    fun resolveShareableUri(entry: IndexedFileEntry): Uri {
        val f = File(entry.path)
        if (f.isFile) {
            runCatching { return JarvisFileProvider.uriForFile(appContext, f) }
            // Copy into FileProvider-covered internal cache only if external-path resolution failed
            val staged = File(sharedCacheDir, f.name)
            runCatching {
                f.copyTo(staged, overwrite = true)
                return JarvisFileProvider.uriForFile(appContext, staged)
            }
        }
        return Uri.parse(entry.uriString)
    }

    private fun computeEntrySha256(entry: IndexedFileEntry): String? {
        val file = File(entry.path)
        if (file.isFile && file.canRead()) {
            return runCatching { FileInputStream(file).use { FileOrganizerEngine.sha256Stream(it) } }.getOrNull()
        }
        if (entry.uriString.startsWith("content://")) {
            return runCatching {
                appContext.contentResolver.openInputStream(Uri.parse(entry.uriString))?.use {
                    FileOrganizerEngine.sha256Stream(it)
                }
            }.getOrNull()
        }
        return null
    }

    private fun scanDirectoryRoot(
        root: File,
        sourceKind: StorageSourceKind,
        out: MutableMap<String, IndexedFileEntry>,
        cap: Int
    ) {
        if (!root.exists() || !root.canRead()) return
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.addLast(root to 0)
        while (stack.isNotEmpty() && out.size < cap) {
            val (dir, depth) = stack.removeFirst()
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                if (out.size >= cap) break
                val name = child.name
                if (name.startsWith(".") && name != ".jarvis") continue
                if (child.isDirectory) {
                    if (name == "Android" || name == "node_modules" || name == ".git") continue
                    if (depth < 6) stack.addLast(child to (depth + 1))
                } else if (child.isFile && child.length() > 0L) {
                    val key = child.absolutePath
                    if (key !in out) {
                        val mime = guessMime(name)
                        out[key] = IndexedFileEntry(
                            id = "fs_${key.hashCode().toUInt()}",
                            name = name,
                            extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT),
                            path = key,
                            uriString = Uri.fromFile(child).toString(),
                            category = FileOrganizerEngine.classify(name, key, mime),
                            sourceKind = sourceKind,
                            sizeBytes = child.length(),
                            modifiedAtMs = child.lastModified(),
                            mimeType = mime,
                            folderLabel = child.parentFile?.name ?: root.name
                        )
                    }
                }
            }
        }
    }

    private fun scanMediaStore(out: MutableMap<String, IndexedFileEntry>, remainingCap: Int) {
        if (remainingCap <= 0) return
        val cr: ContentResolver = appContext.contentResolver
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Files.getContentUri("external")
        }
        val proj = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATA
        )
        runCatching {
            cr.query(collection, proj, "${MediaStore.Files.FileColumns.SIZE} > 0", null, "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC")?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                val modCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
                val dataCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)

                var count = 0
                while (cursor.moveToNext() && count < remainingCap) {
                    val id = if (idCol >= 0) cursor.getLong(idCol) else continue
                    val path = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                    val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else File(path).name
                    if (name.isBlank()) continue
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    if (size <= 0L) continue
                    val modMs = (if (modCol >= 0) cursor.getLong(modCol) else 0L) * 1000L
                    val mime = (if (mimeCol >= 0) cursor.getString(mimeCol) else null) ?: guessMime(name)
                    val contentUri = Uri.withAppendedPath(collection, id.toString())
                    val dedupeKey = path.ifBlank { contentUri.toString() }
                    if (dedupeKey in out) continue

                    val lowerPath = path.lowercase(Locale.ROOT)
                    val sourceKind = if ("/storage/emulated/" !in lowerPath && lowerPath.startsWith("/storage/")) {
                        StorageSourceKind.SD_CARD
                    } else {
                        StorageSourceKind.MEDIA_STORE
                    }
                    out[dedupeKey] = IndexedFileEntry(
                        id = "ms_$id",
                        name = name,
                        extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT),
                        path = path,
                        uriString = contentUri.toString(),
                        category = FileOrganizerEngine.classify(name, path, mime),
                        sourceKind = sourceKind,
                        sizeBytes = size,
                        modifiedAtMs = modMs,
                        mimeType = mime,
                        folderLabel = File(path).parentFile?.name ?: "MediaStore"
                    )
                    count++
                }
            }
        }
    }

    private fun scanSafTree(treeUri: Uri, out: MutableMap<String, IndexedFileEntry>, cap: Int) {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return
        val stack = ArrayDeque<Pair<String, Int>>()
        stack.addLast(rootDocId to 0)
        val cr = appContext.contentResolver
        val isUsb = "usb" in treeUri.toString().lowercase(Locale.ROOT)
        val sourceKind = if (isUsb) StorageSourceKind.USB_OTG else StorageSourceKind.SAF_EXTERNAL

        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        while (stack.isNotEmpty() && out.size < cap) {
            val (docId, depth) = stack.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            runCatching {
                cr.query(childrenUri, cols, null, null, null)?.use { c ->
                    val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                    while (c.moveToNext() && out.size < cap) {
                        val childId = if (idIdx >= 0) c.getString(idIdx) else continue
                        val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else continue
                        val mime = if (mimeIdx >= 0) c.getString(mimeIdx).orEmpty() else ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (depth < 5 && !name.startsWith(".")) stack.addLast(childId to (depth + 1))
                            continue
                        }
                        val size = if (sizeIdx >= 0) c.getLong(sizeIdx) else 0L
                        val mod = if (modIdx >= 0) c.getLong(modIdx) else 0L
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        val key = docUri.toString()
                        if (key !in out) {
                            out[key] = IndexedFileEntry(
                                id = "saf_${childId.hashCode().toUInt()}",
                                name = name,
                                extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT),
                                path = childId,
                                uriString = key,
                                category = FileOrganizerEngine.classify(name, childId, mime),
                                sourceKind = sourceKind,
                                sizeBytes = size,
                                modifiedAtMs = mod,
                                mimeType = mime.ifBlank { guessMime(name) },
                                folderLabel = rootDocId.substringAfterLast(':', "External")
                            )
                        }
                    }
                }
            }
        }
    }

    private fun discoverMountedSecondaryRoots(): List<File> {
        val storageDir = File("/storage")
        if (!storageDir.isDirectory || !storageDir.canRead()) return emptyList()
        return storageDir.listFiles().orEmpty().filter { dir ->
            dir.isDirectory &&
                dir.canRead() &&
                dir.name != "emulated" &&
                dir.name != "self"
        }
    }

    private fun loadCachedIndex() {
        runCatching {
            if (indexFile.isFile) {
                val type = object : TypeToken<List<IndexedFileEntry>>() {}.type
                val list: List<IndexedFileEntry> = gson.fromJson(indexFile.readText(), type) ?: emptyList()
                synchronized(indexLock) { cachedIndex = list }
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "jarvis_universal_files_prefs"
        private const val KEY_SAF_TREES = "persisted_saf_tree_uris"

        @Volatile private var instance: UniversalFileManager? = null

        fun get(context: Context): UniversalFileManager =
            instance ?: synchronized(this) {
                instance ?: UniversalFileManager(context.applicationContext).also { instance = it }
            }

        fun guessMime(filename: String): String {
            val ext = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: when (ext) {
                    "apk" -> "application/vnd.android.package-archive"
                    "pdf" -> "application/pdf"
                    "md" -> "text/markdown"
                    else -> "*/*"
                }
        }

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
            return String.format(Locale.US, "%.2f GB", mb / 1024.0)
        }
    }
}
