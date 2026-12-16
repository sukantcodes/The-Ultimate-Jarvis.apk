package ai.antigem.data.local

import android.content.Context
import android.content.SharedPreferences
import ai.antigem.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Independent backup & restore manager for JARVIS WorkSpace (`ai.jarrvis`) settings, agent configurations,
 * and project index. Never reads or includes `com.jarvis.assistant` production data, and excludes secrets
 * (tokens, passwords, API keys, Private Space keys) unless explicitly requested after warning the user.
 */
object WorkSpaceBackupManager {

    const val FORMAT = "jarvis-workspace-backup-v1"
    const val MANIFEST_ENTRY = "workspace-backup-manifest.json"
    private const val PREFS_BUNDLE_ENTRY = "preferences-bundle.json"

    /** Non-sensitive SharePreferences suites safe for portability across installs. */
    internal val SAFE_PREF_SUITES = listOf(
        "agent_prefs",
        "claude_code_prefs",
        "codex_prefs",
        "opencode_prefs",
        "dsh_prefs",
        "local_agent_prefs",
        "global_context",
        "anti_gem_terminal_prefs",
        "termux_ide_prefs",
        "jarvis_prefs",
        "jarvis_managers",
        "home_screen",
        "backups",
        "app_update_prefs",
        "chat_alerts",
        "agent_memory",
        "first_setup"
    )

    /** Preference suites that store sensitive credentials/tokens and are skipped unless explicitly opted in. */
    private val SENSITIVE_SUITES = setOf(
        "private_space",
        "private_space_auth",
        "pc_pairing",
        "home_links",
        "mini_app_mcp_ask"
    )

    private val SENSITIVE_KEY_TOKENS = listOf(
        "token", "secret", "password", "passwd", "api_key", "apikey", "private_key",
        "auth_header", "cookie", "credential", "master_key", "pin_hash", "recovery_key"
    )

    data class BackupResult(
        val file: File,
        val suiteCount: Int,
        val keyCount: Int,
        val skippedSecretKeys: Int,
        val includesSecrets: Boolean
    )

    data class RestorePreview(
        val file: File,
        val format: String,
        val packageId: String,
        val versionName: String,
        val versionCode: Int,
        val createdAtIso: String,
        val includesSecrets: Boolean,
        val suiteCount: Int,
        val totalKeys: Int,
        val suiteNames: List<String>,
        val skippedSecretKeys: Int,
        val warning: String?
    )

    data class RestoreResult(
        val restoredSuites: Int,
        val restoredKeys: Int,
        val skippedForeignOrSecret: Int
    )

    fun isSensitivePreferenceKey(key: String): Boolean {
        val lower = key.lowercase(Locale.US)
        return SENSITIVE_KEY_TOKENS.any { lower.contains(it) }
    }

    /**
     * Builds the serialized JSON bundle from plain Map<String, Map<String, Any?>> data.
     * Separated from Android Context so JVM unit tests verify filtering and manifest checksums directly.
     */
    internal fun buildBundleJson(
        suites: Map<String, Map<String, Any?>>,
        includeSecrets: Boolean
    ): Triple<JSONObject, Int, Int> {
        val suitesObj = JSONObject()
        var totalKeys = 0
        var skippedSecrets = 0
        for ((suite, entries) in suites) {
            if (!includeSecrets && suite in SENSITIVE_SUITES) {
                skippedSecrets += entries.size
                continue
            }
            val suiteJson = JSONObject()
            for ((k, v) in entries) {
                if (!includeSecrets && isSensitivePreferenceKey(k)) {
                    skippedSecrets++
                    continue
                }
                val encoded = encodePrefValue(v) ?: continue
                suiteJson.put(k, encoded)
                totalKeys++
            }
            if (suiteJson.length() > 0) {
                suitesObj.put(suite, suiteJson)
            }
        }
        return Triple(suitesObj, totalKeys, skippedSecrets)
    }

    private fun encodePrefValue(value: Any?): JSONObject? = when (value) {
        is Boolean -> JSONObject().put("t", "b").put("v", value)
        is Int -> JSONObject().put("t", "i").put("v", value)
        is Long -> JSONObject().put("t", "l").put("v", value)
        is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
        is String -> JSONObject().put("t", "s").put("v", value)
        is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(value.filterIsInstance<String>()))
        else -> null
    }

    internal fun writeBackupZip(
        targetFile: File,
        packageId: String,
        versionName: String,
        versionCode: Int,
        suites: Map<String, Map<String, Any?>>,
        includeSecrets: Boolean,
        onProgress: (Float) -> Unit = {}
    ): BackupResult {
        require(!packageId.startsWith("com.jarvis.")) {
            "Refusing to include com.jarvis.* production data inside a WorkSpace backup."
        }
        targetFile.parentFile?.mkdirs()
        onProgress(0.1f)
        val (suitesObj, keyCount, skippedSecrets) = buildBundleJson(suites, includeSecrets)
        val bundleBytes = suitesObj.toString(2).toByteArray(Charsets.UTF_8)
        val bundleSha = sha256Hex(bundleBytes)
        onProgress(0.5f)

        val nowIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())

        val suiteNames = JSONArray()
        suitesObj.keys().forEach { suiteNames.put(it) }

        val manifest = JSONObject()
            .put("format", FORMAT)
            .put("package_id", packageId)
            .put("version_name", versionName)
            .put("version_code", versionCode)
            .put("created_at_iso", nowIso)
            .put("includes_secrets", includeSecrets)
            .put("suite_count", suitesObj.length())
            .put("key_count", keyCount)
            .put("skipped_secret_keys", skippedSecrets)
            .put("suites", suiteNames)
            .put("bundle_sha256", bundleSha)

        val manifestBytes = manifest.toString(2).toByteArray(Charsets.UTF_8)
        val tmp = File(targetFile.parentFile, ".${targetFile.name}.tmp")
        tmp.delete()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { zos ->
            zos.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zos.write(manifestBytes)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry(PREFS_BUNDLE_ENTRY))
            zos.write(bundleBytes)
            zos.closeEntry()
        }
        if (targetFile.exists()) targetFile.delete()
        if (!tmp.renameTo(targetFile)) {
            tmp.copyTo(targetFile, overwrite = true)
            tmp.delete()
        }
        onProgress(1.0f)
        return BackupResult(
            file = targetFile,
            suiteCount = suitesObj.length(),
            keyCount = keyCount,
            skippedSecretKeys = skippedSecrets,
            includesSecrets = includeSecrets
        )
    }

    fun exportWorkspaceSettings(
        context: Context,
        outputDir: File,
        includeSecrets: Boolean,
        onProgress: (Float) -> Unit = {}
    ): Result<BackupResult> = runCatching {
        val appContext = context.applicationContext
        val collected = LinkedHashMap<String, Map<String, Any?>>()
        val candidateNames = (SAFE_PREF_SUITES + if (includeSecrets) SENSITIVE_SUITES else emptyList()).distinct()
        for (name in candidateNames) {
            val prefs = appContext.getSharedPreferences(name, Context.MODE_PRIVATE)
            if (prefs.all.isNotEmpty()) {
                collected[name] = prefs.all.toMap()
            }
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(outputDir, "workspace_settings_$stamp.zip")
        writeBackupZip(
            targetFile = outFile,
            packageId = appContext.packageName,
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            suites = collected,
            includeSecrets = includeSecrets,
            onProgress = onProgress
        )
    }

    fun inspectBackupZip(
        file: File,
        expectedPackageId: String = "ai.jarrvis"
    ): Result<RestorePreview> = runCatching {
        require(file.isFile && file.canRead()) { "Backup archive not found or unreadable: ${file.name}" }
        ZipFile(file).use { zip ->
            val manifestEntry = zip.getEntry(MANIFEST_ENTRY)
                ?: throw IllegalArgumentException("Not a valid WorkSpace settings backup (missing $MANIFEST_ENTRY)")
            val bundleEntry = zip.getEntry(PREFS_BUNDLE_ENTRY)
                ?: throw IllegalArgumentException("Backup is incomplete (missing $PREFS_BUNDLE_ENTRY)")

            val manifest = JSONObject(zip.getInputStream(manifestEntry).bufferedReader().readText())
            val format = manifest.optString("format", "")
            require(format == FORMAT) { "Unsupported backup format: ${format.ifBlank { "unknown" }}" }

            val packageId = manifest.optString("package_id", "")
            require(packageId == expectedPackageId) {
                "Backup belongs to package '$packageId', expected '$expectedPackageId'. Refusing cross-app restore."
            }

            val bundleBytes = zip.getInputStream(bundleEntry).readBytes()
            val expectedSha = manifest.optString("bundle_sha256", "")
            if (expectedSha.isNotBlank()) {
                val actualSha = sha256Hex(bundleBytes)
                require(actualSha.equals(expectedSha, ignoreCase = true)) {
                    "Backup integrity check failed (SHA-256 mismatch)."
                }
            }
            val bundle = JSONObject(String(bundleBytes, Charsets.UTF_8))
            val suiteNames = mutableListOf<String>()
            var count = 0
            bundle.keys().forEach { name ->
                suiteNames += name
                count += bundle.optJSONObject(name)?.length() ?: 0
            }
            val includesSecrets = manifest.optBoolean("includes_secrets", false)
            val warning = if (includesSecrets) {
                "This backup includes sensitive credentials or tokens."
            } else null

            RestorePreview(
                file = file,
                format = format,
                packageId = packageId,
                versionName = manifest.optString("version_name", "unknown"),
                versionCode = manifest.optInt("version_code", 0),
                createdAtIso = manifest.optString("created_at_iso", ""),
                includesSecrets = includesSecrets,
                suiteCount = suiteNames.size,
                totalKeys = count,
                suiteNames = suiteNames,
                skippedSecretKeys = manifest.optInt("skipped_secret_keys", 0),
                warning = warning
            )
        }
    }

    fun restoreWorkspaceSettings(
        context: Context,
        backupFile: File,
        allowSecretKeys: Boolean
    ): Result<RestoreResult> = runCatching {
        val appContext = context.applicationContext
        val preview = inspectBackupZip(backupFile, expectedPackageId = appContext.packageName).getOrThrow()
        ZipFile(backupFile).use { zip ->
            val bundleEntry = zip.getEntry(PREFS_BUNDLE_ENTRY)
                ?: throw IllegalArgumentException("Missing $PREFS_BUNDLE_ENTRY")
            val bundle = JSONObject(zip.getInputStream(bundleEntry).bufferedReader().readText())
            var suitesApplied = 0
            var keysApplied = 0
            var skipped = 0

            val suiteIter = bundle.keys()
            while (suiteIter.hasNext()) {
                val suiteName = suiteIter.next()
                if (!allowSecretKeys && suiteName in SENSITIVE_SUITES) {
                    skipped += bundle.optJSONObject(suiteName)?.length() ?: 0
                    continue
                }
                val suiteJson = bundle.optJSONObject(suiteName) ?: continue
                val prefs = appContext.getSharedPreferences(suiteName, Context.MODE_PRIVATE)
                val editor = prefs.edit()
                var changedInSuite = 0
                val keyIter = suiteJson.keys()
                while (keyIter.hasNext()) {
                    val key = keyIter.next()
                    if (!allowSecretKeys && isSensitivePreferenceKey(key)) {
                        skipped++
                        continue
                    }
                    val entry = suiteJson.optJSONObject(key) ?: continue
                    if (applyDecodedValue(editor, key, entry)) {
                        keysApplied++
                        changedInSuite++
                    }
                }
                editor.apply()
                if (changedInSuite > 0) suitesApplied++
            }
            RestoreResult(restoredSuites = suitesApplied, restoredKeys = keysApplied, skippedForeignOrSecret = skipped)
        }
    }

    private fun applyDecodedValue(editor: SharedPreferences.Editor, key: String, entry: JSONObject): Boolean {
        return when (entry.optString("t")) {
            "b" -> { editor.putBoolean(key, entry.optBoolean("v")); true }
            "i" -> { editor.putInt(key, entry.optInt("v")); true }
            "l" -> { editor.putLong(key, entry.optLong("v")); true }
            "f" -> { editor.putFloat(key, entry.optDouble("v").toFloat()); true }
            "s" -> { editor.putString(key, entry.optString("v")); true }
            "ss" -> {
                val arr = entry.optJSONArray("v") ?: JSONArray()
                val set = LinkedHashSet<String>()
                for (i in 0 until arr.length()) set += arr.optString(i)
                editor.putStringSet(key, set)
                true
            }
            else -> false
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
