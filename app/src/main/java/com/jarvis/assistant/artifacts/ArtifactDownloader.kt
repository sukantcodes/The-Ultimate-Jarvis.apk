package com.jarvis.assistant.artifacts

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Exports internal Jarvis artifacts cleanly into device public Downloads (`Downloads/Jarvis/`).
 * Uses scoped MediaStore Downloads on Android 10+ and direct public Downloads folder on Android 8-9.
 */
object ArtifactDownloader {

    sealed class Outcome {
        data class Saved(
            val uri: Uri,
            val uriString: String,
            val displayLocation: String,
            val exportedFileName: String
        ) : Outcome()

        data class Failed(val reason: String, val needsLegacyStoragePermission: Boolean = false) : Outcome()
    }

    suspend fun saveToDownloads(context: Context, artifact: ChatFileArtifact): Outcome =
        withContext(Dispatchers.IO) {
            val source = File(artifact.internalPath)
            if (!source.isFile || !source.canRead()) {
                return@withContext Outcome.Failed("Source file is missing from internal storage (${artifact.fileName}).")
            }

            val safeName = sanitizeDownloadName(artifact.fileName)
            val mime = ChatFileArtifact.guessMimeType(safeName, artifact.mimeType)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveViaMediaStoreQ(context, source, safeName, mime)
            } else {
                saveLegacyPreQ(context, source, safeName)
            }
        }

    /** Packages multiple workspace/chat artifacts into a validated ZIP and exports it to Downloads/Jarvis. */
    suspend fun saveBatchAsZipToDownloads(
        context: Context,
        zipBaseName: String,
        artifacts: List<ChatFileArtifact>
    ): Outcome = withContext(Dispatchers.IO) {
        val sources = artifacts.mapNotNull { art ->
            File(art.internalPath).takeIf { it.isFile && it.canRead() && it.length() > 0 }?.let { art to it }
        }
        if (sources.isEmpty()) {
            return@withContext Outcome.Failed("No valid internal files are available to package into ZIP.")
        }
        val cleanBase = sanitizeDownloadName(zipBaseName).removeSuffix(".zip") + ".zip"
        val tempDir = File(context.cacheDir, "artifact_zips").apply { mkdirs() }
        val zipFile = File(tempDir, cleanBase)
        try {
            val usedNames = HashSet<String>()
            java.util.zip.ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                for ((art, src) in sources) {
                    var entryName = sanitizeDownloadName(art.fileName)
                    var counter = 1
                    while (entryName in usedNames) {
                        val stem = art.fileName.substringBeforeLast('.', art.fileName)
                        val ext = art.fileName.substringAfterLast('.', "")
                        entryName = if (ext.isNotEmpty() && art.fileName.contains('.')) "${stem}_${counter++}.$ext" else "${stem}_${counter++}"
                    }
                    usedNames += entryName
                    zos.putNextEntry(java.util.zip.ZipEntry(entryName))
                    FileInputStream(src).use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            if (!zipFile.isFile || zipFile.length() <= 0) {
                return@withContext Outcome.Failed("Generated ZIP archive was empty.")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveViaMediaStoreQ(context, zipFile, cleanBase, "application/zip")
            } else {
                saveLegacyPreQ(context, zipFile, cleanBase)
            }
        } catch (t: Throwable) {
            Outcome.Failed("ZIP export failed: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            zipFile.delete()
        }
    }

    private fun saveViaMediaStoreQ(
        context: Context,
        source: File,
        fileName: String,
        mime: String
    ): Outcome {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Outcome.Failed("MediaStore Downloads unavailable below Android 10.")
        }
        val resolver = context.contentResolver
        val relativePath = Environment.DIRECTORY_DOWNLOADS + "/Jarvis/"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (t: Throwable) {
            return Outcome.Failed("Could not create MediaStore entry: ${t.message ?: t.javaClass.simpleName}")
        } ?: return Outcome.Failed("System Downloads provider refused creating the file.")

        return try {
            val out = resolver.openOutputStream(uri)
                ?: throw IllegalStateException("Downloads output stream returned null.")
            out.use { dst ->
                FileInputStream(source).use { src ->
                    src.copyTo(dst)
                }
            }
            val publish = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(uri, publish, null, null)
            Outcome.Saved(
                uri = uri,
                uriString = uri.toString(),
                displayLocation = "Downloads/Jarvis/$fileName",
                exportedFileName = fileName
            )
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            Outcome.Failed("Failed saving to Downloads/Jarvis: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacyPreQ(
        context: Context,
        source: File,
        fileName: String
    ): Outcome {
        val granted = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return Outcome.Failed(
                reason = "Storage permission is required on Android 8-9 to save files to Downloads.",
                needsLegacyStoragePermission = true
            )
        }
        return try {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Jarvis"
            )
            if (!dir.exists() && !dir.mkdirs()) {
                return Outcome.Failed("Could not create Downloads/Jarvis directory.")
            }
            val dest = uniqueFileIn(dir, fileName)
            FileInputStream(source).use { src ->
                FileOutputStream(dest).use { dst ->
                    src.copyTo(dst)
                }
            }
            val uri = Uri.fromFile(dest)
            Outcome.Saved(
                uri = uri,
                uriString = uri.toString(),
                displayLocation = "Downloads/Jarvis/${dest.name}",
                exportedFileName = dest.name
            )
        } catch (t: Throwable) {
            Outcome.Failed("Failed saving file: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    internal fun sanitizeDownloadName(name: String): String {
        val cleaned = name.trim().replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
        return cleaned.ifBlank { "jarvis_artifact_${System.currentTimeMillis()}" }
    }

    private fun uniqueFileIn(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val stem = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        for (i in 1..999) {
            val numbered = if (ext.isNotEmpty() && fileName.contains('.')) "${stem}_$i.$ext" else "${fileName}_$i"
            candidate = File(dir, numbered)
            if (!candidate.exists()) return candidate
        }
        return File(dir, "${System.currentTimeMillis()}_$fileName")
    }
}
