package com.jarvis.assistant.scheduled

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ScheduledTaskDao {

    @Query(
        """
        SELECT * FROM scheduled_tasks
        ORDER BY enabled DESC, completed ASC,
            CASE WHEN nextRunAtMs > 0 THEN 0 ELSE 1 END ASC,
            nextRunAtMs ASC,
            createdAtMs DESC
        """
    )
    fun observeAll(): Flow<List<ScheduledTaskEntity>>

    @Query("SELECT * FROM scheduled_task_runs WHERE taskId = :taskId ORDER BY startedAtMs DESC LIMIT :limit")
    fun observeRunsForTask(taskId: String, limit: Int = 50): Flow<List<ScheduledTaskRunEntity>>

    @Query("SELECT * FROM scheduled_task_runs WHERE taskId = :taskId ORDER BY startedAtMs DESC LIMIT :limit")
    suspend fun listRunsForTask(taskId: String, limit: Int = 50): List<ScheduledTaskRunEntity>

    @Query("SELECT * FROM scheduled_tasks ORDER BY createdAtMs DESC")
    suspend fun listAll(): List<ScheduledTaskEntity>

    @Query("SELECT * FROM scheduled_tasks WHERE enabled = 1 AND completed = 0")
    suspend fun listEnabled(): List<ScheduledTaskEntity>

    @Query("SELECT * FROM scheduled_tasks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ScheduledTaskEntity?

    @Upsert
    suspend fun upsert(task: ScheduledTaskEntity)

    @Query("DELETE FROM scheduled_tasks WHERE id = :id")
    suspend fun deleteById(id: String): Int

    @Query("DELETE FROM scheduled_task_runs WHERE taskId = :taskId")
    suspend fun deleteRunsForTask(taskId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRun(run: ScheduledTaskRunEntity): Long

    @Query("UPDATE scheduled_task_runs SET status = :status, finishedAtMs = :finishedAtMs, outputPreview = :outputPreview, errorMessage = :errorMessage, turnId = :turnId, providerUsed = :providerUsed WHERE id = :runId")
    suspend fun updateRun(
        runId: Long,
        status: String,
        finishedAtMs: Long,
        outputPreview: String,
        errorMessage: String,
        turnId: String,
        providerUsed: String
    )

    @Query(
        """
        DELETE FROM scheduled_task_runs
        WHERE id NOT IN (
            SELECT id FROM scheduled_task_runs ORDER BY startedAtMs DESC LIMIT :keep
        )
        """
    )
    suspend fun pruneOldRuns(keep: Int = 200)
}

@Database(
    entities = [ScheduledTaskEntity::class, ScheduledTaskRunEntity::class],
    version = 2,
    exportSchema = false
)
abstract class ScheduledTaskDatabase : RoomDatabase() {
    abstract fun dao(): ScheduledTaskDao

    companion object {
        const val DB_NAME = "jarvis_scheduled_tasks.db"

        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE scheduled_tasks ADD COLUMN announceStyle TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE scheduled_tasks ADD COLUMN linkedAlarmId INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE scheduled_tasks ADD COLUMN snoozeMinutes INTEGER NOT NULL DEFAULT 10")
            }
        }

        @Volatile private var instance: ScheduledTaskDatabase? = null

        fun get(context: Context): ScheduledTaskDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ScheduledTaskDatabase::class.java,
                DB_NAME
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }
    }
}
