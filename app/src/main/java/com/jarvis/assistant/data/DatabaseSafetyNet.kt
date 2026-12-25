package com.jarvis.assistant.data

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import java.io.File

/**
 * Copies a database aside before Room opens it with a different schema version.
 * Some Jarvis databases use destructive migration, which would otherwise erase the user's data for good.
 */
object DatabaseSafetyNet {
    private const val TAG = "DatabaseSafetyNet"
    private const val KEEP = 3

    fun snapshotDir(context: Context): File = File(context.noBackupFilesDir, "db_snapshots")

    /** Returns the snapshot folder that was written, or null when none was needed or the copy failed. */
    fun snapshotIfVersionChanges(context: Context, name: String, targetVersion: Int): File? = try {
        val db = context.getDatabasePath(name)
        val current = if (db.isFile) versionOf(db) else 0
        if (current == 0 || current == targetVersion) null else copy(context, db, current)
    } catch (e: Exception) {
        Log.e(TAG, "Could not snapshot $name", e)
        null
    }

    private fun versionOf(db: File): Int {
        // The default error handler deletes a database it considers corrupt, so pass one that does nothing.
        val keepFile = DatabaseErrorHandler { }
        return SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READWRITE, keepFile)
            .use { it.version }
    }

    private fun copy(context: Context, db: File, version: Int): File {
        val root = snapshotDir(context)
        val target = File(root, "${db.name}.v$version.${System.currentTimeMillis()}")
        check(target.mkdirs()) { "Cannot create $target" }
        for (suffix in listOf("", "-wal", "-shm")) {
            val source = File(db.path + suffix)
            if (source.isFile) source.copyTo(File(target, source.name))
        }
        root.listFiles { f -> f.name.startsWith("${db.name}.v") }
            ?.sortedByDescending { it.name.substringAfterLast('.').toLongOrNull() ?: 0L }
            ?.drop(KEEP)
            ?.forEach { it.deleteRecursively() }
        return target
    }
}
