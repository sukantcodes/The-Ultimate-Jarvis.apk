package com.jarvis.assistant.backup

import android.content.Context
import android.content.SharedPreferences
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.jarvis.assistant.provider.SecureBackend
import com.jarvis.assistant.util.LauncherIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Whole-app export and import. Values locked to this install's Android Keystore are decrypted into the
 * password-protected file and locked again with the new install's key when restored.
 */
object JarvisBackup {
    private const val TAG = "JarvisBackup"
    private const val FORMAT = 1
    private const val STATE = "jarvis_restore_state"
    private const val DIRECT_VAULT = "jarvis_provider_keys_direct"
    private const val ENCRYPTED_MARK = "__androidx_security_crypto_encrypted_prefs_key_keyset__"

    // The device identity depends on a hardware key that can never leave the phone, so only these values
    // are dropped and the device is linked again. Every device-link setting is kept.
    private val SKIP_KEYS = mapOf("jarvis_udn" to setOf("device_id", "cap_hash", "enrollment_prompted"))
    private val SKIP_PREFS = setOf(
        STATE, DIRECT_VAULT, "jarvis_vault_state",
        "__androidx_security_crypto_encrypted_prefs__", "WebViewChromiumPrefs"
    )
    private val SKIP_DIRS = setOf("Cache", "Code Cache", "GPUCache", "cache")

    private fun staging(c: Context) = File(c.noBackupFilesDir, "restore_pending")
    private fun dataDir(c: Context) = File(c.applicationInfo.dataDir)
    private fun prefNames(c: Context): List<String> =
        File(dataDir(c), "shared_prefs").listFiles().orEmpty()
            .filter { it.name.endsWith(".xml") }.map { it.name.removeSuffix(".xml") }
            .filterNot { it in SKIP_PREFS }

    private fun versionCode(c: Context): Long {
        val info = c.packageManager.getPackageInfo(c.packageName, 0)
        @Suppress("DEPRECATION")
        return if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }

    private fun encrypted(c: Context, name: String): SharedPreferences = EncryptedSharedPreferences.create(
        c, name, MasterKey.Builder(c).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    // ---- Export --------------------------------------------------------------------------------

    /** Writes everything to [target]. Returns the names of anything that could not be read. */
    fun export(context: Context, target: Uri, password: CharArray): List<String> {
        val c = context.applicationContext
        val problems = ArrayList<String>()
        var media = 0
        val sink = c.contentResolver.openOutputStream(target, "wt") ?: error("Cannot write to that file.")
        ZipOutputStream(BackupCrypto.encrypting(sink.buffered(), password)).use { zip ->
            fun text(name: String, value: String) {
                zip.putNextEntry(ZipEntry(name)); zip.write(value.toByteArray()); zip.closeEntry()
            }
            fun file(name: String, source: File) {
                try {
                    source.inputStream().use { input ->
                        zip.putNextEntry(ZipEntry(name)); input.copyTo(zip); zip.closeEntry()
                    }
                } catch (e: java.io.FileNotFoundException) {
                    problems.add(source.name) // removed or unreadable while exporting
                }
            }
            fun tree(prefix: String, dir: File, webCache: Boolean = false) {
                val children = dir.listFiles()
                if (children == null) { problems.add("folder ${dir.name}"); return }
                if (children.isEmpty()) { zip.putNextEntry(ZipEntry("$prefix/")); zip.closeEntry() }
                children.forEach { f ->
                    when {
                        Files.isSymbolicLink(f.toPath()) -> problems.add("shortcut ${f.name}")
                        f.isDirectory -> if (!webCache || f.name !in SKIP_DIRS) tree("$prefix/${f.name}", f, webCache)
                        webCache && (f.name.endsWith(".lock") || f.name == "SingletonLock") -> Unit
                        else -> file("$prefix/${f.name}", f)
                    }
                }
            }

            text("manifest.json", JSONObject()
                .put("format", FORMAT).put("package", c.packageName).put("versionCode", versionCode(c))
                .put("icon", LauncherIcons.current(c).id).toString())

            val prefs = JSONObject()
            for (name in prefNames(c)) {
                try {
                    val xml = File(dataDir(c), "shared_prefs/$name.xml").readText()
                    val locked = xml.contains(ENCRYPTED_MARK)
                    val all = (if (locked) encrypted(c, name) else c.getSharedPreferences(name, Context.MODE_PRIVATE)).all
                    val values = JSONObject()
                    for ((k, v) in all) {
                        if (k in SKIP_KEYS[name].orEmpty()) continue
                        // A setting that only links to a file outside the app would break on reinstall.
                        if (v is String && v.startsWith("content://") && !v.startsWith("content://${c.packageName}")) {
                            val entry = "media/${media++}"
                            if (copyLinked(c, v, entry, zip)) {
                                values.put(k, JSONArray().put("m").put(entry))
                                continue
                            }
                            problems.add("$k ($name) points to a folder or file outside the app; choose it again after restoring")
                        }
                        val (type, value) = when (v) {
                            is Boolean -> "b" to v
                            is Int -> "i" to v
                            is Long -> "l" to v
                            is Float -> "f" to v.toString()
                            is String -> "s" to v
                            is Set<*> -> "a" to JSONArray(v.toList())
                            else -> continue
                        }
                        values.put(k, JSONArray().put(type).put(value))
                    }
                    prefs.put(name, JSONObject().put("locked", locked).put("values", values))
                } catch (e: Exception) {
                    Log.w(TAG, "Could not read settings $name: ${e.javaClass.simpleName}")
                    problems.add(name)
                }
            }
            text("prefs.json", prefs.toString())

            // API keys kept in the vault's fallback store are locked with their own key.
            val vault = JSONObject()
            val direct = c.getSharedPreferences(DIRECT_VAULT, Context.MODE_PRIVATE).all.keys
            for (k in direct) {
                val value = SecureBackend.store(c)?.get(k)
                if (value != null) vault.put(k, value) else problems.add("API key $k")
            }
            text("vault.json", vault.toString())

            val databases = File(dataDir(c), "databases")
            databases.listFiles().orEmpty()
                .filter { f -> listOf("-wal", "-shm", "-journal").none { f.name.endsWith(it) } }
                .forEach { db -> if (!copyDatabase(db, ::file)) problems.add("${db.name} was busy; export again") }
            tree("files", c.filesDir)
            dataDir(c).listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("app_") }
                .forEach { tree("app/${it.name}", it, webCache = true) }
            c.getExternalFilesDir(null)?.let { tree("external", it) }
            c.noBackupFilesDir.listFiles().orEmpty()
                .filterNot { it.name == "restore_pending" || it.name.startsWith("androidx.work") }
                .forEach { if (it.isDirectory) tree("private/${it.name}", it) else file("private/${it.name}", it) }
        }
        // Read the finished file back before telling anyone it is safe to uninstall.
        val input = c.contentResolver.openInputStream(target) ?: error("Saved, but the file could not be read back.")
        BackupCrypto.decrypting(input.buffered(), password).use { plain ->
            val rest = ByteArray(64 * 1024)
            while (plain.read(rest) >= 0) Unit
        }
        return problems
    }

    private fun copyLinked(c: Context, uri: String, entry: String, zip: ZipOutputStream): Boolean {
        val stream = try { c.contentResolver.openInputStream(Uri.parse(uri)) } catch (e: Exception) { null } ?: return false
        stream.use { zip.putNextEntry(ZipEntry(entry)); it.copyTo(zip); zip.closeEntry() }
        return true
    }

    /** Holds SQLite's write lock while copying, so the database and its journal match. */
    private fun copyDatabase(db: File, add: (String, File) -> Unit): Boolean {
        var locked = false
        val parts = listOf(db, File(db.path + "-wal"), File(db.path + "-journal"))
        var open: SQLiteDatabase? = null
        try {
            var flags = SQLiteDatabase.OPEN_READWRITE
            if (parts[1].exists()) flags = flags or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING
            // The default error handler deletes a database it dislikes; never allow that during a backup.
            open = SQLiteDatabase.openDatabase(db.path, null, flags, DatabaseErrorHandler { })
            open.beginTransactionNonExclusive()
            locked = true
        } catch (e: Exception) {
            Log.w(TAG, "Copying ${db.name} without a lock: ${e.javaClass.simpleName}")
        }
        try {
            parts.filter { it.exists() }.forEach { add("databases/${it.name}", it) }
        } finally {
            runCatching { if (open?.inTransaction() == true) open.endTransaction() }
            runCatching { open?.close() }
        }
        return locked
    }

    // ---- Import --------------------------------------------------------------------------------

    /** Decrypts and verifies the whole file into a holding area. Nothing live is touched here. */
    fun stage(context: Context, source: Uri, password: CharArray) {
        val c = context.applicationContext
        val dir = staging(c)
        dir.deleteRecursively()
        try {
            File(dir, "data/files").mkdirs()
            File(dir, "data/databases").mkdirs()
            val input = c.contentResolver.openInputStream(source) ?: error("Cannot read that file.")
            BackupCrypto.decrypting(input.buffered(), password).use { plain ->
                val zip = ZipInputStream(plain)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    val target = BackupCrypto.safeFile(dir, if (name.endsWith(".json") && '/' !in name) name else "data/$name")
                    if (entry.isDirectory) { target.mkdirs(); continue }
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                }
                // Read to the very end so that a cut-off file is detected.
                val rest = ByteArray(8192)
                while (plain.read(rest) >= 0) Unit
            }
            val manifest = JSONObject(File(dir, "manifest.json").readText())
            require(manifest.getInt("format") == FORMAT) { "This backup format is not supported." }
            require(manifest.getString("package") == c.packageName) { "This backup is from a different app." }
            require(manifest.getLong("versionCode") <= versionCode(c)) { "Update Jarvis first: this backup is from a newer version." }
            require(File(dir, "prefs.json").exists()) { "The backup is incomplete." }
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    /** The user said yes: apply the staged backup at the next start. */
    fun confirmRestore(context: Context) { File(staging(context), "ready").createNewFile() }

    fun discardRestore(context: Context) { staging(context).deleteRecursively() }

    /**
     * Must run first in Application.onCreate, before any database or settings file is opened. Folders are
     * moved, not copied, so this is quick, and it can safely run again if the phone stops it half way.
     */
    fun applyPendingRestore(context: Context) {
        val c = context.applicationContext
        val dir = staging(c)
        if (!File(dir, "ready").exists()) return
        val state = c.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        val attempts = state.getInt("attempts", 0)
        if (attempts >= 3) {
            File(dir, "ready").delete()
            state.edit().putInt("attempts", 0).putString("result", "Restore failed. Please import the backup again.").commit()
            return
        }
        state.edit().putInt("attempts", attempts + 1).commit()
        try {
            val data = File(dir, "data")
            fun move(from: File, to: File) {
                if (!from.exists()) return
                to.deleteRecursively()
                to.parentFile?.mkdirs()
                if (!from.renameTo(to)) {
                    from.copyRecursively(to, overwrite = true)
                    from.deleteRecursively()
                }
            }
            move(File(data, "files"), c.filesDir)
            move(File(data, "databases"), File(dataDir(c), "databases"))
            File(data, "app").listFiles().orEmpty().forEach { move(it, File(dataDir(c), it.name)) }
            c.getExternalFilesDir(null)?.let { move(File(data, "external"), it) }
            File(data, "private").listFiles().orEmpty().forEach { move(it, File(c.noBackupFilesDir, it.name)) }
            val mediaDir = File(c.filesDir, "restored_media")
            File(data, "media").listFiles().orEmpty().forEach { move(it, File(mediaDir, it.name)) }

            val prefs = JSONObject(File(dir, "prefs.json").readText())
            prefNames(c).forEach { c.deleteSharedPreferences(it) }
            for (name in prefs.keys()) {
                if (name in SKIP_PREFS) continue
                val item = prefs.getJSONObject(name)
                c.deleteSharedPreferences(name)
                val target = if (item.getBoolean("locked")) encrypted(c, name) else c.getSharedPreferences(name, Context.MODE_PRIVATE)
                val edit = target.edit()
                val values = item.getJSONObject("values")
                for (k in values.keys()) {
                    val pair = values.getJSONArray(k)
                    when (pair.getString(0)) {
                        "b" -> edit.putBoolean(k, pair.getBoolean(1))
                        "i" -> edit.putInt(k, pair.getInt(1))
                        "l" -> edit.putLong(k, pair.getLong(1))
                        "f" -> edit.putFloat(k, pair.getString(1).toFloat())
                        "s" -> edit.putString(k, pair.getString(1))
                        "m" -> edit.putString(k, Uri.fromFile(File(mediaDir, pair.getString(1).substringAfterLast('/'))).toString())
                        "a" -> pair.getJSONArray(1).let { a -> edit.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet()) }
                    }
                }
                check(edit.commit()) { "Could not save $name" }
            }
            val vault = JSONObject(File(dir, "vault.json").readText())
            for (k in vault.keys()) check(SecureBackend.store(c)?.put(k, vault.getString(k)) == true) { "Could not save an API key" }

            val icon = JSONObject(File(dir, "manifest.json").readText()).optString("icon")
            state.edit().putInt("attempts", 0).putBoolean("after", true).putString("icon", icon)
                .putString("result", "Your Jarvis data has been restored.").commit()
            dir.deleteRecursively()
        } catch (e: Exception) {
            // Keep the staged copy: the next start tries again.
            Log.e(TAG, "Restore failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** Re-creates what Android forgot with the uninstall: alarms, scheduled tasks and the chosen icon. */
    fun finishRestore(context: Context) {
        val c = context.applicationContext
        val state = c.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        if (!state.getBoolean("after", false)) return
        state.edit().putBoolean("after", false).apply()
        runCatching {
            LauncherIcons.STYLES.firstOrNull { it.id.toString() == state.getString("icon", null) }?.let { LauncherIcons.apply(c, it) }
            LauncherIcons.ensureScheduled(c)
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { com.jarvis.assistant.clock.ClockServices.engine(c).restoreAll(false) }
            runCatching { com.jarvis.assistant.home.automation.AutomationScheduler.rescheduleAll(c) }
            runCatching { com.jarvis.assistant.gmail.GmailReportScheduler.syncSchedule(c) }
            runCatching { com.jarvis.assistant.scheduled.ScheduledTaskScheduler.rescheduleAll(c) }
        }
    }

    fun consumeResult(context: Context): String? {
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        val text = state.getString("result", null) ?: return null
        state.edit().remove("result").apply()
        return text
    }
}
