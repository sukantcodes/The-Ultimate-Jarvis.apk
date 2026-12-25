package com.jarvis.assistant.artifacts

import android.content.Context
import com.jarvis.assistant.data.DatabaseSafetyNet
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

@Entity(
    tableName = "chat_file_artifacts",
    indices = [Index(value = ["turnId"]), Index(value = ["internalPath"])]
)
data class ArtifactEntity(
    @PrimaryKey val id: String,
    val turnId: String,
    val fileName: String,
    val internalPath: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val sourceTag: String,
    val savedToDownloads: Boolean,
    val downloadedUri: String?,
    val createdAtMs: Long,
    val fileMissing: Boolean
) {
    fun toModel(): ChatFileArtifact = ChatFileArtifact(
        id = id,
        turnId = turnId,
        fileName = fileName,
        internalPath = internalPath,
        mimeType = mimeType,
        fileSizeBytes = fileSizeBytes,
        sourceTag = sourceTag,
        savedToDownloads = savedToDownloads,
        downloadedUri = downloadedUri,
        createdAtMs = createdAtMs,
        fileMissing = fileMissing
    )

    companion object {
        fun fromModel(m: ChatFileArtifact): ArtifactEntity = ArtifactEntity(
            id = m.id,
            turnId = m.turnId,
            fileName = m.fileName,
            internalPath = m.internalPath,
            mimeType = m.mimeType,
            fileSizeBytes = m.fileSizeBytes,
            sourceTag = m.sourceTag,
            savedToDownloads = m.savedToDownloads,
            downloadedUri = m.downloadedUri,
            createdAtMs = m.createdAtMs,
            fileMissing = m.fileMissing
        )
    }
}

@Entity(
    tableName = "email_reply_actions",
    indices = [Index(value = ["turnId"]), Index(value = ["threadId"])]
)
data class EmailActionEntity(
    @PrimaryKey val actionId: String,
    val turnId: String,
    val threadId: String,
    val toAddress: String,
    val subject: String,
    val body: String,
    val inReplyToMessageId: String?,
    val referencesHeader: String?,
    val status: String,
    val draftId: String?,
    val sentMessageId: String?,
    val threadUrl: String,
    val statusMessage: String,
    val updatedAtMs: Long
) {
    fun toModel(): EmailReplyAction = EmailReplyAction(
        actionId = actionId,
        turnId = turnId,
        threadId = threadId,
        to = toAddress,
        subject = subject,
        body = body,
        inReplyToMessageId = inReplyToMessageId,
        references = referencesHeader,
        status = runCatching { EmailActionStatus.valueOf(status) }.getOrDefault(EmailActionStatus.PENDING_APPROVAL),
        draftId = draftId,
        sentMessageId = sentMessageId,
        threadUrl = threadUrl,
        statusMessage = statusMessage,
        updatedAtMs = updatedAtMs
    )

    companion object {
        fun fromModel(m: EmailReplyAction): EmailActionEntity = EmailActionEntity(
            actionId = m.actionId,
            turnId = m.turnId,
            threadId = m.threadId,
            toAddress = m.to,
            subject = m.subject,
            body = m.body,
            inReplyToMessageId = m.inReplyToMessageId,
            referencesHeader = m.references,
            status = m.status.name,
            draftId = m.draftId,
            sentMessageId = m.sentMessageId,
            threadUrl = m.threadUrl,
            statusMessage = m.statusMessage,
            updatedAtMs = m.updatedAtMs
        )
    }
}

@Dao
interface ArtifactDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArtifacts(items: List<ArtifactEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArtifact(item: ArtifactEntity)

    @Query("SELECT * FROM chat_file_artifacts WHERE turnId = :turnId ORDER BY createdAtMs ASC")
    suspend fun getArtifactsForTurn(turnId: String): List<ArtifactEntity>

    @Query("SELECT * FROM chat_file_artifacts ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun getRecentArtifacts(limit: Int = 100): List<ArtifactEntity>

    @Query("SELECT * FROM chat_file_artifacts WHERE id = :id LIMIT 1")
    suspend fun getArtifactById(id: String): ArtifactEntity?

    @Query("DELETE FROM chat_file_artifacts WHERE turnId = :turnId")
    suspend fun deleteArtifactsForTurn(turnId: String)

    @Query("DELETE FROM chat_file_artifacts")
    suspend fun clearAllArtifacts()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEmailAction(item: EmailActionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEmailActions(items: List<EmailActionEntity>)

    @Query("SELECT * FROM email_reply_actions WHERE turnId = :turnId ORDER BY updatedAtMs ASC")
    suspend fun getEmailActionsForTurn(turnId: String): List<EmailActionEntity>

    @Query("SELECT * FROM email_reply_actions WHERE actionId = :actionId LIMIT 1")
    suspend fun getEmailActionById(actionId: String): EmailActionEntity?

    @Query("SELECT * FROM email_reply_actions WHERE status = 'PENDING_APPROVAL' ORDER BY updatedAtMs DESC LIMIT 1")
    suspend fun getLatestPendingEmailAction(): EmailActionEntity?

    @Query("DELETE FROM email_reply_actions WHERE turnId = :turnId")
    suspend fun deleteEmailActionsForTurn(turnId: String)

    @Query("DELETE FROM email_reply_actions")
    suspend fun clearAllEmailActions()
}

@Database(
    entities = [ArtifactEntity::class, EmailActionEntity::class],
    version = 1,
    exportSchema = false
)
abstract class ArtifactDatabase : RoomDatabase() {
    abstract fun artifactDao(): ArtifactDao

    companion object {
        private const val DB_NAME = "jarvis_artifacts.db"

        @Volatile
        private var instance: ArtifactDatabase? = null
        @Volatile
        private var cachedContext: Context? = null

        fun getInstance(context: Context): ArtifactDatabase {
            val appCtx = context.applicationContext
            val existing = instance
            if (existing != null && cachedContext === appCtx) return existing
            return synchronized(this) {
                val cur = instance
                if (cur != null && cachedContext === appCtx) return@synchronized cur
                runCatching { cur?.close() }
                DatabaseSafetyNet.snapshotIfVersionChanges(appCtx, DB_NAME, 1)
                Room.databaseBuilder(
                    appCtx,
                    ArtifactDatabase::class.java,
                    DB_NAME
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also {
                        cachedContext = appCtx
                        instance = it
                    }
            }
        }
    }
}
