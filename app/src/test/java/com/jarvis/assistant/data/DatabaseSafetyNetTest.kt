package com.jarvis.assistant.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatabaseSafetyNetTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun create(name: String, version: Int) {
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use {
            it.execSQL("CREATE TABLE notes (body TEXT)")
            it.execSQL("INSERT INTO notes VALUES ('keep me')")
            it.version = version
        }
    }

    @Test
    fun sameVersionAndMissingDatabaseAreLeftAlone() {
        assertNull(DatabaseSafetyNet.snapshotIfVersionChanges(context, "absent.db", 1))
        create("same.db", 1)
        assertNull(DatabaseSafetyNet.snapshotIfVersionChanges(context, "same.db", 1))
    }

    @Test
    fun versionChangeKeepsTheRows() {
        create("old.db", 1)
        val folder = DatabaseSafetyNet.snapshotIfVersionChanges(context, "old.db", 2)
        assertNotNull(folder)
        SQLiteDatabase.openDatabase(File(folder, "old.db").path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("SELECT body FROM notes", null).use {
                it.moveToFirst()
                assertEquals("keep me", it.getString(0))
            }
        }
    }
}
