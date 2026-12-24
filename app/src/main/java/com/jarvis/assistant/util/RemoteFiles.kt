package com.jarvis.assistant.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.jarvis.assistant.ui.glass.CrystalBackdrop
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Downloads the files in [RemoteFileList] into app storage, once. A file is only used after its size and
 * SHA-256 match. Anything that fails is tried again the next time the app opens or the file is asked for.
 */
object RemoteFiles {
    private const val DIR = "remote"
    private const val RETRY_GAP_MS = 60_000L

    private val running = AtomicBoolean(false)
    @Volatile private var lastAttempt = 0L

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    /** The downloaded file, or null while it is not here yet. */
    fun file(context: Context, path: String): File? {
        val entry = RemoteFileList.ALL.firstOrNull { it.path == path } ?: return null
        val file = File(File(context.noBackupFilesDir, DIR), path)
        return file.takeIf { it.isFile && it.length() == entry.size }
    }

    /** Starts downloading whatever is missing, on a background thread. Safe to call often. */
    fun fetchMissing(context: Context, delayMs: Long = 0L) {
        val app = context.applicationContext
        val now = SystemClock.elapsedRealtime()
        if (lastAttempt != 0L && now - lastAttempt < RETRY_GAP_MS) return
        if (!running.compareAndSet(false, true)) return
        lastAttempt = now
        Thread({
            try {
                if (delayMs > 0) Thread.sleep(delayMs)
                var fetched = 0
                var failures = 0
                for (entry in RemoteFileList.ALL) {
                    if (file(app, entry.path) != null) continue
                    if (runCatching { download(app, entry) }.getOrDefault(false)) fetched++ else failures++
                    // No network: stop instead of timing out on every file.
                    if (failures >= 3 && fetched == 0) break
                }
                if (fetched > 0) Handler(Looper.getMainLooper()).post { runCatching { CrystalBackdrop.notifyChanged() } }
            } catch (_: Throwable) {
                // Never let a background download crash the app.
            } finally {
                running.set(false)
            }
        }, "jarvis-remote-files").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    private fun download(context: Context, entry: RemoteFileList.Entry): Boolean {
        val target = File(File(context.noBackupFilesDir, DIR), entry.path)
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        try {
            val request = Request.Builder().url(RemoteFileList.BASE_URL + entry.path).build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return false
                val body = response.body ?: return false
                part.outputStream().use { out -> body.byteStream().copyTo(out) }
            }
            if (part.length() != entry.size || sha256(part) != entry.sha256) return false
            target.delete()
            return part.renameTo(target)
        } finally {
            part.delete()
        }
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
