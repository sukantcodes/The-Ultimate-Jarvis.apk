package com.jarvis.assistant.lifememory

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * One thing worth remembering for life: a fact, a person, a like or dislike, a feeling, a plan, a promise, how the user sounds.
 * Shared by Jarvis and Kyraa, kept on the phone only.
 */
@Entity(tableName = "life_memories")
data class LifeMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val text: String,
    val importance: Int,
    val createdAt: Long,
    /** When it is due or happens, if it has a time (an interview, a birthday). */
    val eventAt: Long? = null,
    /** When to remind the user about it, if at all. */
    val remindAt: Long? = null,
    val reminded: Boolean = false,
    /** Who was talking when it was saved: "jarvis" or "kyraa". */
    val persona: String = "jarvis",
    val mentions: Int = 0,
    val lastMentionedAt: Long = 0L
)

/** One spoken exchange, in order, so nothing said is ever lost before it has been summarised. */
@Entity(tableName = "journal_turns")
data class JournalTurnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val persona: String,
    val userText: String,
    val assistantText: String,
    val summarized: Boolean = false
)

/** The recap of one stretch of conversation ("this morning with Kyraa"), kept forever. */
@Entity(tableName = "journal_summaries")
data class JournalSummaryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startAt: Long,
    val endAt: Long,
    val persona: String,
    val summary: String,
    val mood: String
)

@Dao
interface LifeDao {
    @Insert suspend fun insertMemory(m: LifeMemoryEntity): Long
    @Update suspend fun updateMemory(m: LifeMemoryEntity)

    @Query("SELECT * FROM life_memories ORDER BY importance DESC, createdAt DESC")
    suspend fun allMemories(): List<LifeMemoryEntity>

    @Query("SELECT * FROM life_memories ORDER BY createdAt DESC")
    fun memoriesFlow(): Flow<List<LifeMemoryEntity>>

    @Query("SELECT * FROM life_memories WHERE lower(text) = lower(:text) LIMIT 1")
    suspend fun findSame(text: String): LifeMemoryEntity?

    @Query("SELECT * FROM life_memories WHERE text LIKE '%' || :q || '%' ORDER BY importance DESC, createdAt DESC LIMIT :limit")
    suspend fun search(q: String, limit: Int): List<LifeMemoryEntity>

    @Query("DELETE FROM life_memories WHERE id = :id")
    suspend fun deleteMemory(id: Long)

    @Query("DELETE FROM life_memories WHERE text LIKE '%' || :q || '%'")
    suspend fun deleteMatching(q: String): Int

    @Query("SELECT COUNT(*) FROM life_memories")
    suspend fun memoryCount(): Int

    @Query("SELECT * FROM life_memories WHERE remindAt IS NOT NULL AND reminded = 0 ORDER BY remindAt ASC")
    suspend fun pendingReminders(): List<LifeMemoryEntity>

    @Query("UPDATE life_memories SET reminded = 1 WHERE id = :id")
    suspend fun markReminded(id: Long)

    @Insert suspend fun insertTurn(t: JournalTurnEntity): Long

    @Query("SELECT * FROM journal_turns WHERE summarized = 0 ORDER BY at ASC")
    suspend fun unsummarizedTurns(): List<JournalTurnEntity>

    @Query("SELECT * FROM journal_turns ORDER BY at DESC LIMIT :n")
    suspend fun lastTurns(n: Int): List<JournalTurnEntity>

    @Query("UPDATE journal_turns SET summarized = 1 WHERE id IN (:ids)")
    suspend fun markSummarized(ids: List<Long>)

    @Query("DELETE FROM journal_turns WHERE summarized = 1 AND at < :before")
    suspend fun pruneTurns(before: Long)

    @Query("SELECT COUNT(*) FROM journal_turns")
    suspend fun turnCount(): Int

    @Insert suspend fun insertSummary(s: JournalSummaryEntity): Long

    @Query("SELECT * FROM journal_summaries ORDER BY endAt DESC LIMIT :n")
    suspend fun lastSummaries(n: Int): List<JournalSummaryEntity>

    @Query("SELECT COUNT(*) FROM journal_summaries")
    suspend fun summaryCount(): Int

    @Query("DELETE FROM life_memories") suspend fun clearMemories()
    @Query("DELETE FROM journal_turns") suspend fun clearTurns()
    @Query("DELETE FROM journal_summaries") suspend fun clearSummaries()
}

@Database(entities = [LifeMemoryEntity::class, JournalTurnEntity::class, JournalSummaryEntity::class], version = 1, exportSchema = false)
abstract class LifeMemoryDatabase : RoomDatabase() {
    abstract fun dao(): LifeDao

    companion object {
        @Volatile private var instance: LifeMemoryDatabase? = null

        fun get(context: Context): LifeMemoryDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, LifeMemoryDatabase::class.java, "jarvis_life_memory.db")
                .build()
                .also { instance = it }
        }
    }
}
