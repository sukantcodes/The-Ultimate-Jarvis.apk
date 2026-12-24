package com.jarvis.assistant.tools.builtin

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.*
import com.jarvis.assistant.tools.files.AtomicFiles
import java.io.File
import java.io.IOException

internal fun JsonObject.str(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive }?.asString
internal fun JsonObject.int(name: String): Int? = get(name)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() }
internal fun JsonObject.bool(name: String): Boolean? = get(name)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asBoolean }.getOrNull() }

/** Largest file the read/search tools will load, so a huge file can not exhaust memory. */
private const val MAX_READ_BYTES = 2_000_000L
/** Per-file cap for append_file so a runaway loop cannot exhaust device storage (D63). */
private const val MAX_APPEND_FILE_BYTES = 10L * 1024 * 1024
private val PROTECTED_NAMES = setOf(".git", ".jarvis")

/** True when any path segment is protected (.git/.jarvis), not just the final name. */
private fun isProtected(f: File): Boolean =
    f.path.replace('\\', '/').split('/').any { it in PROTECTED_NAMES }

object FileTools {
    fun all(): List<Tool> = listOf(ListFiles, ReadFile, WriteFile, EditFile, AppendFile, MakeDirectory, MovePath, DeletePath, SearchFiles)

    private fun isText(f: File): Boolean = f.inputStream().use { s ->
        val buf = ByteArray(minOf(4096, f.length().toInt())); val n = s.read(buf)
        (0 until maxOf(n, 0)).none { buf[it].toInt() == 0 }
    }

    object ListFiles : Tool {
        override val spec = ToolSpec("list_files", "List files and folders inside the workspace or device internal storage (e.g. /sdcard, /storage/emulated/0).",
            listOf(ToolParam("path", description = "Folder, relative to the workspace or absolute device path (e.g. /sdcard, /storage/emulated/0). Default: the workspace root."), ToolParam("recursive", "boolean", "List sub-folders too.")),
            Risk.READ, "files")
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val dir = ctx.workspace.resolve(args.str("path") ?: ".")
            if (!dir.isDirectory) return ToolResult.Error("Not a folder: ${args.str("path") ?: "."}")
            val recursive = args.bool("recursive") == true
            // Bounded during the walk (not after walking the whole tree): stop at 501 entries
            // and never descend into .git/.jarvis, so a huge tree cannot freeze the turn.
            val found = ArrayList<File>()
            if (recursive) {
                dir.walkTopDown()
                    .onEnter { it == dir || it.name !in PROTECTED_NAMES }
                    .drop(1)
                    .takeWhile { found.size <= 500 }
                    .forEach { found += it }
            } else {
                dir.listFiles()?.take(501)?.let { found += it }
            }
            val truncated = found.size > 500
            val items = found.take(500).sortedBy { it.path }
            if (items.isEmpty()) return ToolResult.Ok("(empty)")
            val body = items.joinToString("\n") { f -> ctx.workspace.relative(f) + if (f.isDirectory) "/" else "  (${f.length()} bytes)" }
            return ToolResult.Ok(if (truncated) "$body\n… (more entries not shown; list a sub-folder)" else body)
        }
    }

    object ReadFile : Tool {
        override val spec = ToolSpec("read_file", "Read a text file from the workspace or device storage.",
            listOf(ToolParam("path", required = true, description = "File path relative to the workspace or absolute device path (e.g. /sdcard/notes.txt)."), ToolParam("max_chars", "integer", "Stop after this many characters (default 20000).")),
            Risk.READ, "files")
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val f = ctx.workspace.resolve(args.str("path")!!)
            if (!f.isFile) return ToolResult.Error("No such file: ${args.str("path")}")
            if (f.length() > MAX_READ_BYTES) return ToolResult.Error("The file is ${f.length()} bytes, too large to read at once. Search it or read it in parts.")
            if (!isText(f)) return ToolResult.Error("This looks like a binary file; it can not be read as text.")
            val limit = (args.int("max_chars") ?: 20_000).coerceIn(1, 200_000)
            val text = f.readText()
            com.jarvis.assistant.agent.FileReadTracker.markKnown(f)
            return ToolResult.Ok(if (text.length > limit) text.take(limit) + "\n… (${text.length - limit} more characters)" else text)
        }
    }

    object WriteFile : Tool {
        override val spec = ToolSpec("write_file", "Create a file in the workspace or device internal storage, or replace it when overwrite is true.",
            listOf(ToolParam("path", required = true, description = "File path relative to the workspace or absolute device path (e.g. /sdcard/notes.txt)."), ToolParam("content", required = true, description = "Full file contents."), ToolParam("overwrite", "boolean", "Replace the file if it already exists.")),
            Risk.WRITE, "files")
        override fun describe(args: JsonObject) = "Write ${args.str("path")} (${args.str("content")?.length ?: 0} characters)"
        override fun isDestructive(args: JsonObject, ctx: ToolContext): Boolean =
            runCatching { ctx.workspace.resolve(args.str("path") ?: "").let { it.exists() && args.bool("overwrite") == true } }.getOrDefault(false)
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val f = ctx.workspace.resolve(args.str("path")!!)
            if (f == ctx.workspace.root || f.isDirectory) return ToolResult.Error("That path is a folder.")
            if (f.exists() && args.bool("overwrite") != true) return ToolResult.Error("${args.str("path")} already exists. Set overwrite to true to replace it.")
            if (isProtected(f)) return ToolResult.Error("${f.name} is protected.")
            val content = args.str("content")!!
            if (f.path.startsWith(ctx.workspace.root.path) && ctx.workspace.sizeOf() + content.length > MAX_WORKSPACE_BYTES) {
                return ToolResult.Error("The workspace is full. Delete something first.")
            }
            val toWrite = if (f.extension.lowercase() in setOf("html", "htm")) com.jarvis.assistant.tools.files.JarvisMark.markHtml(content) else content
            try { AtomicFiles.writeTextAtomically(f, toWrite) }
            catch (e: IOException) { return ToolResult.Error("Could not write ${args.str("path")}: ${e.message}. The previous file, if any, is unchanged.") }
            com.jarvis.assistant.agent.FileReadTracker.markKnown(f)
            return ToolResult.Ok("Wrote ${ctx.workspace.relative(f)} (${f.length()} bytes).", listOf(ToolArtifact(f.path, f.name, mimeOf(f.name))))
        }
    }

    object EditFile : Tool {
        override val spec = ToolSpec(
            "edit_file",
            "Replace an exact existing snippet inside a workspace or device storage text file without rewriting the whole file.",
            listOf(
                ToolParam("path", required = true, description = "File path relative to workspace or absolute device path."),
                ToolParam("target", required = true, description = "Exact existing text to replace (must match whitespace)."),
                ToolParam("replacement", required = true, description = "Replacement text."),
                ToolParam("replace_all", "boolean", "Replace every occurrence instead of requiring a single match.")
            ),
            Risk.WRITE,
            "files"
        )

        override fun describe(args: JsonObject) = "Edit ${args.str("path")}"

        override fun isDestructive(args: JsonObject, ctx: ToolContext): Boolean =
            runCatching { ctx.workspace.resolve(args.str("path") ?: "").exists() }.getOrDefault(true)

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val pathStr = args.str("path") ?: return ToolResult.Error("path is required.")
            val f = ctx.workspace.resolve(pathStr)
            if (!f.isFile) return ToolResult.Error("No such file: $pathStr")
            if (f.name in PROTECTED_NAMES || f.path.contains("/.jarvis/") || f.path.contains("/.git/")) {
                return ToolResult.Error("${f.name} is protected.")
            }
            if (f.length() > MAX_READ_BYTES) return ToolResult.Error("The file is too large to edit safely with edit_file.")
            if (!isText(f)) return ToolResult.Error("This looks like a binary file; edit_file only modifies text files.")

            com.jarvis.assistant.agent.FileReadTracker.checkBeforeEdit(f, ctx.workspace.relative(f))?.let { return ToolResult.Error(it) }
            val target = args.str("target") ?: args.str("old_text") ?: args.str("old_string")
                ?: return ToolResult.Error("target text is required.")
            if (target.isEmpty()) return ToolResult.Error("target text must not be empty.")
            val replacement = args.str("replacement") ?: args.str("new_text") ?: args.str("new_string") ?: ""
            val replaceAll = args.bool("replace_all") == true

            val raw = f.readText()
            // Normalize CRLF lookups smoothly if file uses CRLF while model supplied LF
            val usesCrlf = "\r\n" in raw && "\r\n" !in target
            val searchTarget = if (usesCrlf) target.replace("\n", "\r\n") else target
            val applyReplacement = if (usesCrlf) replacement.replace("\n", "\r\n") else replacement

            var count = 0
            var idx = raw.indexOf(searchTarget)
            while (idx >= 0) {
                count++
                idx = raw.indexOf(searchTarget, idx + searchTarget.length)
            }
            if (count == 0) {
                return ToolResult.Error("Target text was not found in ${ctx.workspace.relative(f)}. Read the file again and copy exact lines and indentation.")
            }
            if (count > 1 && !replaceAll) {
                return ToolResult.Error("Target text matches $count places in ${ctx.workspace.relative(f)}. Include more surrounding lines or pass replace_all=true.")
            }
            val updated = if (replaceAll) raw.replace(searchTarget, applyReplacement) else {
                val at = raw.indexOf(searchTarget)
                raw.substring(0, at) + applyReplacement + raw.substring(at + searchTarget.length)
            }
            if (f.path.startsWith(ctx.workspace.root.path) && ctx.workspace.sizeOf() + (updated.length - raw.length).coerceAtLeast(0) > MAX_WORKSPACE_BYTES) {
                return ToolResult.Error("The workspace is full. Delete something first.")
            }
            try { AtomicFiles.writeTextAtomically(f, updated) }
            catch (e: IOException) { return ToolResult.Error("Could not edit ${ctx.workspace.relative(f)}: ${e.message}. The file is unchanged.") }
            com.jarvis.assistant.agent.FileReadTracker.markKnown(f)
            val totalLines = updated.count { it == '\n' } + 1
            return ToolResult.Ok(
                "Updated ${ctx.workspace.relative(f)} ($count replacement${if (count == 1) "" else "s"}, now $totalLines lines).",
                listOf(ToolArtifact(f.path, f.name, mimeOf(f.name)))
            )
        }
    }

    object AppendFile : Tool {
        override val spec = ToolSpec("append_file", "Add text to the end of a workspace or device storage file (created if missing).",
            listOf(ToolParam("path", required = true, description = "File path relative to workspace or absolute device path."), ToolParam("content", required = true)), Risk.WRITE, "files")
        override fun describe(args: JsonObject) = "Append ${args.str("content")?.length ?: 0} characters to ${args.str("path")}"
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val f = ctx.workspace.resolve(args.str("path")!!)
            if (f.isDirectory) return ToolResult.Error("That path is a folder.")
            if (isProtected(f)) return ToolResult.Error("${f.name} is protected.")
            val addition = args.str("content")!!
            val addBytes = addition.toByteArray(Charsets.UTF_8)
            val before = if (f.isFile) f.length() else 0L
            if (before + addBytes.size > MAX_APPEND_FILE_BYTES) {
                return ToolResult.Error("File would exceed the ${MAX_APPEND_FILE_BYTES / (1024 * 1024)} MB append safety cap.")
            }
            if (f.path.startsWith(ctx.workspace.root.path) && ctx.workspace.sizeOf() + addBytes.size > MAX_WORKSPACE_BYTES) {
                return ToolResult.Error("The workspace is full. Delete something first.")
            }
            try {
                f.parentFile?.mkdirs()
                java.io.FileOutputStream(f, true).use { out ->
                    out.write(addBytes); out.flush(); out.fd.sync()
                }
            } catch (e: IOException) { return ToolResult.Error("Could not append to ${args.str("path")}: ${e.message}") }
            if (!f.isFile || f.length() != before + addBytes.size)
                return ToolResult.Error("Append to ${args.str("path")} could not be verified; check the file before retrying.")
            com.jarvis.assistant.agent.FileReadTracker.markKnown(f)
            return ToolResult.Ok("Appended to ${ctx.workspace.relative(f)}.")
        }
    }

    object MakeDirectory : Tool {
        override val spec = ToolSpec("make_directory", "Create a folder in the workspace or device internal storage (e.g. /sdcard/MyFolder).", listOf(ToolParam("path", required = true, description = "Folder path relative to workspace or absolute device path.")), Risk.WRITE, "files")
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val d = ctx.workspace.resolve(args.str("path")!!)
            return if (d.isDirectory || d.mkdirs()) ToolResult.Ok("Folder ready: ${ctx.workspace.relative(d)}") else ToolResult.Error("Could not create the folder.")
        }
    }

    object MovePath : Tool {
        override val spec = ToolSpec("move_path", "Move or rename a file or folder inside the workspace or device storage.",
            listOf(ToolParam("from", required = true), ToolParam("to", required = true)), Risk.WRITE, "files")
        override fun describe(args: JsonObject) = "Move ${args.str("from")} to ${args.str("to")}"
        override fun isDestructive(args: JsonObject, ctx: ToolContext) = runCatching { ctx.workspace.resolve(args.str("to") ?: "").exists() }.getOrDefault(false)
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val from = ctx.workspace.resolve(args.str("from")!!); val to = ctx.workspace.resolve(args.str("to")!!)
            if (!from.exists()) return ToolResult.Error("Nothing at ${args.str("from")}.")
            if (from == ctx.workspace.root) return ToolResult.Error("The workspace itself can not be moved.")
            if (from.parent == null) return ToolResult.Error("The root folder can not be moved.")
            if (to.exists()) return ToolResult.Error("${args.str("to")} already exists. Delete it first, or choose another name.")
            if (isProtected(to)) return ToolResult.Error("${to.name} is protected.")
            to.parentFile?.mkdirs()
            if (from.renameTo(to)) return ToolResult.Ok("Moved to ${ctx.workspace.relative(to)}.")
            // Cross-filesystem (workspace <-> /sdcard): rename cannot do it. Copy to a unique
            // temp beside the destination, rename that into place, and only then delete the
            // source, so a failed copy leaves the original exactly where it was.
            return try {
                if (from.isDirectory) {
                    val staging = AtomicFiles.uniqueTempSibling(to, ".move-tmp")
                    staging.delete()
                    from.copyRecursively(staging, overwrite = false)
                    AtomicFiles.moveReplace(staging, to)
                } else {
                    val staging = AtomicFiles.uniqueTempSibling(to, ".move-tmp")
                    from.inputStream().use { input -> java.io.FileOutputStream(staging).use { out -> input.copyTo(out); out.flush(); out.fd.sync() } }
                    if (staging.length() != from.length()) { staging.delete(); throw IOException("copy size mismatch") }
                    AtomicFiles.moveReplace(staging, to)
                }
                if (!from.deleteRecursively()) ToolResult.Ok("Copied to ${ctx.workspace.relative(to)}, but the original could not be deleted.")
                else ToolResult.Ok("Moved to ${ctx.workspace.relative(to)}.")
            } catch (e: Exception) {
                ToolResult.Error("The move failed: ${e.message}. The original is unchanged.")
            }
        }
    }

    object DeletePath : Tool {
        override val spec = ToolSpec("delete_path", "Delete a file or folder (and everything in it) from the workspace or device storage.",
            listOf(ToolParam("path", required = true)), Risk.DESTRUCTIVE, "files")
        override fun describe(args: JsonObject) = "DELETE ${args.str("path")} permanently"
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val f = ctx.workspace.resolve(args.str("path")!!)
            if (f == ctx.workspace.root) return ToolResult.Error("The workspace root can not be deleted.")
            if (f.parent == null || f.path == "/" || f.path == "/sdcard" || f.path == "/storage/emulated/0") {
                return ToolResult.Error("The root storage folder can not be deleted.")
            }
            if (!f.exists()) return ToolResult.Error("Nothing at ${args.str("path")}.")
            val count = if (f.isDirectory) f.walkTopDown().count() else 1
            return if (f.deleteRecursively()) ToolResult.Ok("Deleted ${args.str("path")} ($count item${if (count == 1) "" else "s"}).") else ToolResult.Error("Some items could not be deleted.")
        }
    }

    object SearchFiles : Tool {
        override val spec = ToolSpec("search_files", "Search text inside files (case-insensitive) in the workspace or device storage.",
            listOf(ToolParam("query", required = true), ToolParam("path", description = "Folder to search. Default: the workspace root.")), Risk.READ, "files")
        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val root = ctx.workspace.resolve(args.str("path") ?: ".")
            val q = args.str("query")!!.lowercase()
            if (q.isBlank()) return ToolResult.Error("Give something to search for.")
            val hits = ArrayList<String>()
            var visited = 0
            var skippedUnreadable = 0
            var truncated = false
            // One unreadable file must not fail the whole search, and the walk is bounded.
            for (f in root.walkTopDown().onEnter { it == root || it.name !in PROTECTED_NAMES }) {
                if (ctx.cancelled) { truncated = true; break }
                if (hits.size >= 100) { truncated = true; break }
                if (!f.isFile || f.length() > MAX_READ_BYTES) continue
                if (++visited > 20_000) { truncated = true; break }
                try {
                    if (!isText(f)) continue
                    f.useLines { lines -> lines.forEachIndexed { i, line -> if (hits.size < 100 && line.lowercase().contains(q)) hits += "${ctx.workspace.relative(f)}:${i + 1}: ${line.trim().take(200)}" } }
                } catch (e: Exception) {
                    skippedUnreadable++
                }
            }
            val notes = buildString {
                if (skippedUnreadable > 0) append("\n($skippedUnreadable unreadable file(s) skipped)")
                if (truncated) append("\n(search stopped early; results may be incomplete)")
            }
            return ToolResult.Ok((if (hits.isEmpty()) "No matches." else hits.joinToString("\n")) + notes)
        }
    }

    const val MAX_WORKSPACE_BYTES = 500L * 1024 * 1024

    fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "txt", "md", "kt", "java", "py", "js", "ts", "css", "sh", "gradle" -> "text/plain"
        "html", "htm" -> "text/html"; "json" -> "application/json"; "xml" -> "application/xml"; "csv" -> "text/csv"
        "pdf" -> "application/pdf"; "zip" -> "application/zip"; "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "svg" -> "image/svg+xml"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        else -> "application/octet-stream"
    }
}
