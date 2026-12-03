package com.jarvis.assistant.artifacts

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Central registry managing internal artifact staging, Room persistence, missing-file verification,
 * and binding generated files and email action cards cleanly onto chat turns.
 */
class UniversalArtifactRegistry(context: Context) {

    private val appContext: Context = context.applicationContext
    private val db: ArtifactDatabase = ArtifactDatabase.getInstance(appContext)
    private val dao: ArtifactDao = db.artifactDao()

    fun artifactsDir(): File = File(appContext.filesDir, "artifacts").apply { mkdirs() }

    /**
     * Registers a file on disk for attachment to [turnId]. If [sourceFile] lives outside
     * app-private storage (for example in a shared Termux directory), copies a persistent snapshot
     * into `filesDir/artifacts/` so it remains safely downloadable across app restarts and FileProvider URIs.
     */
    suspend fun prepareArtifactForTurn(
        sourceFile: File,
        turnId: String,
        mimeType: String? = null,
        sourceTag: String = "jarvis",
        displayName: String? = null
    ): ChatFileArtifact? = withContext(Dispatchers.IO) {
        if (!sourceFile.isFile || !sourceFile.canRead()) return@withContext null
        val canonicalSource = runCatching { sourceFile.canonicalFile }.getOrElse { sourceFile }
        val allowedRoots = listOf(
            artifactsDir(),
            File(appContext.filesDir, "workspace"),
            File(appContext.filesDir, "chat_attachments")
        ).mapNotNull { runCatching { it.canonicalFile }.getOrNull() }

        val alreadyInPrivateRoot = allowedRoots.any { root ->
            canonicalSource.path == root.path || canonicalSource.path.startsWith(root.path + File.separator)
        }

        val finalFile = if (alreadyInPrivateRoot) {
            canonicalSource
        } else {
            val cleanBase = (displayName ?: canonicalSource.name).replace(Regex("[^A-Za-z0-9._-]"), "_")
            val dest = uniqueFileIn(artifactsDir(), cleanBase)
            runCatching { canonicalSource.copyTo(dest, overwrite = false) }.getOrNull() ?: return@withContext null
            dest
        }

        val name = (displayName ?: finalFile.name).ifBlank { finalFile.name }
        val resolvedMime = ChatFileArtifact.guessMimeType(name, mimeType)
        val artifact = ChatFileArtifact(
            id = UUID.randomUUID().toString(),
            turnId = turnId,
            fileName = name,
            internalPath = finalFile.absolutePath,
            mimeType = resolvedMime,
            fileSizeBytes = finalFile.length(),
            sourceTag = sourceTag,
            savedToDownloads = false,
            downloadedUri = null,
            createdAtMs = System.currentTimeMillis(),
            fileMissing = !finalFile.isFile
        )
        runCatching { dao.upsertArtifact(ArtifactEntity.fromModel(artifact)) }
        artifact
    }

    suspend fun upsertArtifacts(artifacts: List<ChatFileArtifact>) = withContext(Dispatchers.IO) {
        if (artifacts.isEmpty()) return@withContext
        runCatching { dao.upsertArtifacts(artifacts.map(ArtifactEntity::fromModel)) }
    }

    suspend fun upsertEmailActions(actions: List<EmailReplyAction>) = withContext(Dispatchers.IO) {
        if (actions.isEmpty()) return@withContext
        runCatching { dao.upsertEmailActions(actions.map(EmailActionEntity::fromModel)) }
    }

    suspend fun upsertEmailAction(action: EmailReplyAction) = withContext(Dispatchers.IO) {
        runCatching { dao.upsertEmailAction(EmailActionEntity.fromModel(action)) }
    }

    suspend fun getArtifactsForTurn(turnId: String): List<ChatFileArtifact> = withContext(Dispatchers.IO) {
        runCatching {
            dao.getArtifactsForTurn(turnId).map { entity ->
                val f = File(entity.internalPath)
                val missing = !f.isFile
                if (missing != entity.fileMissing) {
                    runCatching { dao.upsertArtifact(entity.copy(fileMissing = missing)) }
                }
                entity.copy(fileMissing = missing).toModel()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun getEmailActionsForTurn(turnId: String): List<EmailReplyAction> = withContext(Dispatchers.IO) {
        runCatching { dao.getEmailActionsForTurn(turnId).map { it.toModel() } }.getOrDefault(emptyList())
    }

    suspend fun getLatestPendingEmailAction(): EmailReplyAction? = withContext(Dispatchers.IO) {
        runCatching { dao.getLatestPendingEmailAction()?.toModel() }.getOrNull()
    }

    suspend fun deleteTurnData(turnId: String) = withContext(Dispatchers.IO) {
        runCatching {
            dao.deleteArtifactsForTurn(turnId)
            dao.deleteEmailActionsForTurn(turnId)
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        runCatching {
            dao.clearAllArtifacts()
            dao.clearAllEmailActions()
        }
    }

    companion object {
        @Volatile
        private var instance: UniversalArtifactRegistry? = null
        @Volatile
        private var cachedContext: Context? = null

        fun get(context: Context): UniversalArtifactRegistry {
            val appCtx = context.applicationContext
            val existing = instance
            if (existing != null && cachedContext === appCtx) return existing
            return synchronized(this) {
                val cur = instance
                if (cur != null && cachedContext === appCtx) return@synchronized cur
                UniversalArtifactRegistry(appCtx).also {
                    cachedContext = appCtx
                    instance = it
                }
            }
        }

        private fun uniqueFileIn(dir: File, fileName: String): File {
            var candidate = File(dir, fileName)
            if (!candidate.exists()) return candidate
            val stem = fileName.substringBeforeLast('.', fileName)
            val ext = fileName.substringAfterLast('.', "")
            for (idx in 1..999) {
                val nextName = if (ext.isNotEmpty() && fileName.contains('.')) {
                    "${stem}_$idx.$ext"
                } else {
                    "${fileName}_$idx"
                }
                candidate = File(dir, nextName)
                if (!candidate.exists()) return candidate
            }
            return File(dir, "${System.currentTimeMillis()}_$fileName")
        }
    }
}
