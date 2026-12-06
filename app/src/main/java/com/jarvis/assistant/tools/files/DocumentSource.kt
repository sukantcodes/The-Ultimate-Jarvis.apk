package com.jarvis.assistant.tools.files

import java.io.File

/**
 * The text a designed file was made from, kept beside it so a change request edits that text and rebuilds the file
 * (same name, same design) instead of starting again from nothing.
 */
internal object DocumentSource {
    val designed = setOf("pdf", "docx", "xlsx", "pptx")

    private fun sidecar(file: File) = File(File(file.absoluteFile.parentFile, ".jarvis-src"), file.name + ".txt")

    fun save(file: File, content: String) {
        if (file.extension.lowercase() !in designed) return
        runCatching {
            val target = sidecar(file)
            target.parentFile?.mkdirs()
            target.writeText(content, Charsets.UTF_8)
        }
    }

    /** The source, or null when the file was not made by Jarvis or was replaced since. */
    fun load(file: File): String? {
        val target = sidecar(file)
        if (!target.isFile || !file.isFile) return null
        // A file rewritten by something else (a newer time stamp than its source) no longer matches its source.
        if (file.lastModified() > target.lastModified() + 5_000) return null
        return runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
    }

    class EditResult(val content: String?, val problems: List<String>)

    /** Applies exact find/replace edits to [source]. Every edit must match exactly once unless it asks for all. */
    fun apply(source: String, edits: List<Edit>, append: String?): EditResult {
        var text = source
        val problems = ArrayList<String>()
        edits.forEachIndexed { i, e ->
            if (e.find.isEmpty()) { problems += "Edit ${i + 1}: 'find' is empty."; return@forEachIndexed }
            val count = Regex(Regex.escape(e.find)).findAll(text).count()
            when {
                count == 0 -> problems += "Edit ${i + 1}: the text was not found: \"${e.find.take(80)}\". ${closest(text, e.find)}"
                count > 1 && !e.all -> problems += "Edit ${i + 1}: \"${e.find.take(60)}\" appears $count times; include more surrounding text, or set all=true."
                else -> text = if (e.all) text.replace(e.find, e.replace) else text.replaceFirst(e.find, e.replace)
            }
        }
        if (problems.isNotEmpty()) return EditResult(null, problems)
        if (!append.isNullOrEmpty()) text = text.trimEnd() + "\n" + append
        return EditResult(text, emptyList())
    }

    class Edit(val find: String, val replace: String, val all: Boolean = false)

    private fun closest(text: String, find: String): String {
        val words = find.lowercase().split(Regex("\\W+")).filter { it.length > 3 }.toSet()
        if (words.isEmpty()) return ""
        val best = text.lines().filter { it.isNotBlank() }.maxByOrNull { line -> line.lowercase().split(Regex("\\W+")).count { it in words } } ?: return ""
        val score = best.lowercase().split(Regex("\\W+")).count { it in words }
        return if (score == 0) "" else "Closest line: \"${best.trim().take(120)}\"."
    }
}
