package com.jarvis.assistant.video

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.jarvis.assistant.video.engine.VideoRenderStagingCleaner
import java.io.File
import java.io.FileInputStream

/**
 * Publishes ONLY verified complete MP4 videos into the phone's Gallery (`Movies/Jarvis/`),
 * using `IS_PENDING = 1 -> 0` on Android 10+ and cleaning failed inserts so half-made videos
 * never appear in the gallery.
 */
object GalleryVideoPublisher {

    sealed interface PublishOutcome {
        data class Saved(val uriString: String, val displayLocation: String) : PublishOutcome
        data class Failed(val reason: String) : PublishOutcome
    }

    fun publishToGallery(context: Context, mp4File: File, displayName: String = mp4File.name): PublishOutcome {
        if (!mp4File.isFile || !mp4File.canRead() || mp4File.length() <= 0L) {
            return PublishOutcome.Failed("Video file is missing or empty; skipped gallery export.")
        }
        val cleanName = displayName
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .let { if (it.endsWith(".mp4", ignoreCase = true)) it else "$it.mp4" }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishMediaStoreQ(context, mp4File, cleanName)
        } else {
            publishLegacyPreQ(context, mp4File, cleanName)
        }
    }

    private fun publishMediaStoreQ(context: Context, source: File, fileName: String): PublishOutcome {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return PublishOutcome.Failed("MediaStore API 29+ unavailable.")
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Jarvis/")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri: Uri = try {
            resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        } catch (t: Throwable) {
            return PublishOutcome.Failed("Could not open Gallery MediaStore: ${t.message ?: t.javaClass.simpleName}")
        } ?: return PublishOutcome.Failed("Gallery MediaStore refused creating the video entry.")

        return try {
            resolver.openOutputStream(uri)?.use { dst ->
                FileInputStream(source).use { src -> src.copyTo(dst) }
            } ?: error("MediaStore output stream was null.")

            val finalize = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            resolver.update(uri, finalize, null, null)
            PublishOutcome.Saved(uri.toString(), "Movies/Jarvis/$fileName")
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            PublishOutcome.Failed("Gallery save failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    @Suppress("DEPRECATION")
    private fun publishLegacyPreQ(context: Context, source: File, fileName: String): PublishOutcome {
        val granted = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return PublishOutcome.Failed("Storage permission needed to save into Movies/Jarvis on Android 8-9.")
        }
        return try {
            val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            val jarvisDir = File(moviesDir, "Jarvis").apply { mkdirs() }
            val dest = File(jarvisDir, fileName)
            val tmp = File(jarvisDir, ".staging_${System.nanoTime()}_$fileName.tmp")
            try {
                source.copyTo(tmp, overwrite = true)
                check(tmp.length() > 0L) { "Copied file is empty." }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            MediaScannerConnection.scanFile(context.applicationContext, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
            PublishOutcome.Saved(Uri.fromFile(dest).toString(), "Movies/Jarvis/$fileName")
        } catch (t: Throwable) {
            PublishOutcome.Failed("Legacy gallery save failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}

/** Cleans any interrupted staging files on startup or failure so broken videos never linger. */
object VideoRenderCleanup {
    fun purgeOrphans(context: Context): Int {
        val app = context.applicationContext
        var count = 0
        count += VideoRenderStagingCleaner.purgeOrphanedStagingFiles(File(app.filesDir, "artifacts/videos"))
        count += VideoRenderStagingCleaner.purgeOrphanedStagingFiles(File(app.filesDir, "workspace/videos"))
        count += VideoRenderStagingCleaner.purgeOrphanedStagingFiles(File(app.cacheDir, "video_tts_staging"))
        File(app.cacheDir, "video_tts_staging").listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".wav") && f.lastModified() < System.currentTimeMillis() - 600_000L) {
                if (runCatching { f.delete() }.getOrDefault(false)) count++
            }
        }
        return count
    }
}
