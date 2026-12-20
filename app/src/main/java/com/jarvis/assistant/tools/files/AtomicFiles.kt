package com.jarvis.assistant.tools.files

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Crash-safe file replacement: write to a unique temp file in the same folder, flush it to
 * storage, then rename over the target. The old file stays intact until the new one is
 * complete, and parallel writers never share a temp name. A failed write deletes only its
 * own temp file; it never truncates or deletes the target.
 */
object AtomicFiles {

    /** A fresh, unique temp file beside [target] (same filesystem, so the rename is atomic). */
    fun uniqueTempSibling(target: File, suffix: String = ".tmp"): File {
        val parent = target.absoluteFile.parentFile ?: File(".")
        parent.mkdirs()
        val stem = target.name.take(40).ifBlank { "jarvis" }
        return File.createTempFile(".$stem.", suffix, parent)
    }

    fun writeBytesAtomically(target: File, bytes: ByteArray) {
        val tmp = uniqueTempSibling(target)
        try {
            FileOutputStream(tmp).use { out -> out.write(bytes); out.flush(); out.fd.sync() }
            moveReplace(tmp, target)
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    fun writeTextAtomically(target: File, text: String, charset: java.nio.charset.Charset = Charsets.UTF_8) =
        writeBytesAtomically(target, text.toByteArray(charset))

    /**
     * Renames [tmp] over [target], replacing it. Never falls back to copying over the target
     * (that would truncate the old file before the new bytes are safely in place); if the
     * rename cannot be done, the target is left untouched and an [IOException] is thrown.
     */
    fun moveReplace(tmp: File, target: File) {
        target.absoluteFile.parentFile?.mkdirs()
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return
        } catch (e: AtomicMoveNotSupportedException) {
            // Same-folder rename without the atomic flag is still a rename, not a copy.
        }
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return
        } catch (e: IOException) {
            if (tmp.renameTo(target)) return
            throw IOException("Could not replace ${target.name}: ${e.message}", e)
        }
    }
}
