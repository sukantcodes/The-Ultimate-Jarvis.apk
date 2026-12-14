package com.jarvis.assistant.pdfintel

import java.io.File

/** Read-only access to the bundled `pdf_styles/` library. Abstracted so the same code runs on Android assets and in JVM unit tests. */
interface PdfAssetSource {
    /** Text of [path] relative to the library root, or null when it does not exist or cannot be read. */
    fun readText(path: String): String?

    fun exists(path: String): Boolean = readText(path) != null

    /** File names directly inside [dir] (not paths), sorted; empty when the folder does not exist. */
    fun list(dir: String): List<String> = emptyList()

    companion object {
        /** Only plain relative paths inside the library are allowed: no traversal, no absolute paths, no schemes. */
        fun isSafePath(path: String): Boolean =
            path.isNotBlank() && !path.startsWith("/") && !path.contains("..") && !path.contains("\\") && !path.contains(":")
    }
}

/** Library rooted at a normal folder (JVM tests, or a future downloaded update of the library). */
class DirPdfAssetSource(private val root: File) : PdfAssetSource {
    override fun readText(path: String): String? {
        if (!PdfAssetSource.isSafePath(path)) return null
        val f = File(root, path)
        return runCatching { if (f.isFile) f.readText(Charsets.UTF_8) else null }.getOrNull()
    }

    override fun list(dir: String): List<String> =
        if (!PdfAssetSource.isSafePath(dir)) emptyList() else File(root, dir).list()?.sorted().orEmpty()
}
