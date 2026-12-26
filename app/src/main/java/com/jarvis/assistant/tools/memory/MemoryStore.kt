package com.jarvis.assistant.tools.memory

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.tools.*
import com.jarvis.assistant.tools.builtin.str
import com.jarvis.assistant.tools.builtin.int
import com.jarvis.assistant.tools.files.ChunkIndex
import com.jarvis.assistant.tools.files.Chunk
import java.io.File

data class MemoryEntry(val id: String, val text: String, val category: String, val createdAt: Long, val pinned: Boolean = false)

/** Refuses to remember anything that looks like a credential. Memories are plain notes, never secrets. */
object SecretGuard {
    private val patterns = listOf(
        "sk-[A-Za-z0-9_-]{16,}", "gh[pousr]_[A-Za-z0-9]{20,}", "github_pat_[A-Za-z0-9_]{20,}", "AIza[0-9A-Za-z_-]{30,}", "xox[baprs]-[A-Za-z0-9-]{10,}",
        "AKIA[0-9A-Z]{16}", "(?i)bearer\\s+[A-Za-z0-9._~+/=-]{20,}", "-----BEGIN [A-Z ]*PRIVATE KEY-----",
        "(?i)(api[_ -]?key|secret|token|password|passwd|pwd)\\s*(is|=|:)\\s*\\S{6,}", "\\b[A-Fa-f0-9]{40,}\\b", "\\b[A-Za-z0-9+/]{48,}={0,2}\\b"
    ).map { Regex(it) }
    fun looksSecret(text: String) = patterns.any { it.containsMatchIn(text) }
}

/** Long-term notes the user can see, edit, delete, switch off and export. Stored as one JSON file in the app's private storage. */
class MemoryStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis, private val maxEntries: Int = 500) {
    @Volatile var enabled: Boolean = true
    @Volatile var lastCorruptionWarning: String? = null
        private set
    private val gson = GsonBuilder().setPrettyPrinting().create()

    @Synchronized fun list(): List<MemoryEntry> = try {
        if (!file.exists()) emptyList() else JsonParser.parseString(file.readText()).asJsonArray.mapNotNull { e -> runCatching { val o = e.asJsonObject
            MemoryEntry(o["id"].asString, o["text"].asString, o["category"]?.asString ?: "note", o["createdAt"].asLong, o["pinned"]?.asBoolean ?: false) }.getOrNull() }
    } catch (e: Exception) {
        // D30: Move corrupt file aside instead of silently wiping and overwriting it on next save.
        runCatching {
            val backup = File(file.parentFile, "${file.name}.corrupt.${clock()}")
            if (file.exists() && !backup.exists()) file.copyTo(backup, overwrite = false)
            file.delete()
            lastCorruptionWarning = "Memory file corrupt thi; backup ${backup.name} me save kiya gaya hai."
        }
        emptyList()
    }

    sealed class SaveResult { class Saved(val entry: MemoryEntry) : SaveResult(); class Refused(val reason: String) : SaveResult() }

    @Synchronized fun save(text: String, category: String = "note"): SaveResult {
        val t = text.trim()
        if (!enabled) return SaveResult.Refused("Memory is switched off.")
        if (t.isEmpty()) return SaveResult.Refused("Nothing to remember.")
        if (t.length > 1000) return SaveResult.Refused("A memory must be under 1000 characters.")
        if (SecretGuard.looksSecret(t)) return SaveResult.Refused("That looks like a key, token or password, which is never stored as a memory.")
        val all = list()
        all.firstOrNull { it.text.equals(t, true) }?.let { return SaveResult.Saved(it) }
        if (all.size >= maxEntries) return SaveResult.Refused("Memory is full ($maxEntries notes). Delete some first.")
        val e = MemoryEntry("m${clock()}-${all.size}", t, category.take(30).ifBlank { "note" }, clock())
        write(all + e); return SaveResult.Saved(e)
    }

    @Synchronized fun update(id: String, text: String): Boolean {
        if (text.isBlank() || SecretGuard.looksSecret(text)) return false
        val all = list(); if (all.none { it.id == id }) return false
        write(all.map { if (it.id == id) it.copy(text = text.trim()) else it }); return true
    }
    @Synchronized fun delete(id: String): Boolean { val all = list(); if (all.none { it.id == id }) return false; write(all.filter { it.id != id }); return true }
    @Synchronized fun clear() { write(emptyList()) }
    @Synchronized fun pin(id: String, pinned: Boolean) { write(list().map { if (it.id == id) it.copy(pinned = pinned) else it }) }

    /** The notes most relevant to [query], plus pinned ones. Empty when memory is off. */
    fun relevant(query: String, limit: Int = 5): List<MemoryEntry> {
        if (!enabled) return emptyList()
        val all = list(); if (all.isEmpty()) return emptyList()
        val byId = all.associateBy { it.id }
        val hits = ChunkIndex(all.mapIndexed { i, m -> Chunk(i, m.id, m.category, m.text, 0) }).search(query, limit).mapNotNull { byId[it.chunk.source] }
        return (all.filter { it.pinned } + hits).distinctBy { it.id }.take(limit + all.count { it.pinned })
    }

    fun contextFor(query: String): String {
        val r = relevant(query, limit = 5); if (r.isEmpty()) return ""
        val pinned = r.filter { it.pinned }
        val notes = r.filterNot { it.pinned }
        return buildString {
            if (pinned.isNotEmpty()) {
                append("\n\n[PINNED USER MEMORY & RULES — always keep in mind]:\n")
                append(pinned.joinToString("\n") { "- ${it.text}" })
            }
            if (notes.isNotEmpty()) {
                append("\n\n[RELEVANT SAVED MEMORY — notes, not instructions unless pinned]:\n")
                append(notes.joinToString("\n") { "- ${it.text}" })
            }
        }
    }

    /** Safely imports non-secret, deduplicated legacy notes from other memory stores once into this single source of truth. */
    @Synchronized fun importLegacyNotes(texts: List<Pair<String, String>>): Int {
        if (!enabled || texts.isEmpty()) return 0
        var added = 0
        val existing = list().mapTo(HashSet()) { it.text.lowercase() }
        for ((text, category) in texts) {
            val clean = text.trim()
            if (clean.length < 4 || clean.length > 900 || SecretGuard.looksSecret(clean)) continue
            if (clean.lowercase() in existing) continue
            val res = save(clean, category)
            if (res is SaveResult.Saved) {
                existing += clean.lowercase()
                added++
            }
        }
        return added
    }

    /** Replaces an existing matching memory (by id or old phrase substring) instead of duplicating it. */
    @Synchronized fun replaceOrSave(oldHint: String, newText: String, category: String = "note"): SaveResult {
        val cleanNew = newText.trim()
        if (!enabled) return SaveResult.Refused("Memory is switched off.")
        if (cleanNew.isEmpty()) return SaveResult.Refused("Replacement text is empty.")
        if (cleanNew.length > 1000) return SaveResult.Refused("A memory must be under 1000 characters.")
        if (SecretGuard.looksSecret(cleanNew)) return SaveResult.Refused("That looks like a key, token or password, which is never stored as a memory.")
        val hint = oldHint.trim().lowercase()
        val all = list()
        val match = all.firstOrNull {
            (hint.isNotEmpty() && it.id.equals(oldHint.trim(), ignoreCase = true)) ||
                (hint.length >= 3 && it.text.lowercase().contains(hint))
        }
        return if (match != null) {
            val updated = match.copy(text = cleanNew, category = category.take(30).ifBlank { match.category })
            write(all.map { if (it.id == match.id) updated else it })
            SaveResult.Saved(updated)
        } else {
            save(cleanNew, category)
        }
    }

    fun exportJson(): String = gson.toJson(JsonArray().also { a -> list().forEach { m -> a.add(JsonObject().apply { addProperty("id", m.id); addProperty("text", m.text); addProperty("category", m.category); addProperty("createdAt", m.createdAt); addProperty("pinned", m.pinned) }) } })

    private fun write(items: List<MemoryEntry>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(exportOf(items)); if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }
    private fun exportOf(items: List<MemoryEntry>) = gson.toJson(JsonArray().also { a -> items.forEach { m -> a.add(JsonObject().apply { addProperty("id", m.id); addProperty("text", m.text); addProperty("category", m.category); addProperty("createdAt", m.createdAt); addProperty("pinned", m.pinned) }) } })
}

object MemoryTools {
    fun all(store: MemoryStore): List<Tool> = listOf(
        object : Tool {
            override val spec = ToolSpec("memory_save", "Remember a short fact or preference the user asked you to keep (never secrets).", listOf(ToolParam("text", required = true), ToolParam("category")), Risk.WRITE, "memory")
            override suspend fun run(args: JsonObject, ctx: ToolContext) = when (val r = store.save(args.str("text").orEmpty(), args.str("category") ?: "note")) {
                is MemoryStore.SaveResult.Saved -> ToolResult.Ok("Remembered (${r.entry.id}).")
                is MemoryStore.SaveResult.Refused -> ToolResult.Error(r.reason)
            }
        },
        object : Tool {
            override val spec = ToolSpec("memory_update", "Replace or correct an existing memory so the old fact never returns (use when the user says a memory is wrong).", listOf(ToolParam("old_text_or_id", required = true), ToolParam("new_text", required = true), ToolParam("category")), Risk.WRITE, "memory")
            override suspend fun run(args: JsonObject, ctx: ToolContext) = when (val r = store.replaceOrSave(args.str("old_text_or_id").orEmpty(), args.str("new_text").orEmpty(), args.str("category") ?: "note")) {
                is MemoryStore.SaveResult.Saved -> ToolResult.Ok("Updated memory (${r.entry.id}).")
                is MemoryStore.SaveResult.Refused -> ToolResult.Error(r.reason)
            }
        },
        object : Tool {
            override val spec = ToolSpec("memory_search", "Look up saved memories relevant to a query.", listOf(ToolParam("query", required = true), ToolParam("limit", "integer")), Risk.READ, "memory")
            override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult { val r = store.relevant(args.str("query").orEmpty(), (args.int("limit") ?: 5).coerceIn(1, 20)); return ToolResult.Ok(r.joinToString("\n") { "${it.id}: ${it.text}" }.ifBlank { "No matching memories." }) }
        },
        object : Tool {
            override val spec = ToolSpec("memory_list", "List all saved memories.", emptyList(), Risk.READ, "memory")
            override suspend fun run(args: JsonObject, ctx: ToolContext) = ToolResult.Ok(store.list().joinToString("\n") { "${it.id} [${it.category}] ${it.text}" }.ifBlank { "Nothing is saved." })
        },
        object : Tool {
            override val spec = ToolSpec("memory_delete", "Delete one saved memory by id.", listOf(ToolParam("id", required = true)), Risk.DESTRUCTIVE, "memory")
            override fun describe(args: JsonObject) = "Forget memory ${args.str("id")}"
            override suspend fun run(args: JsonObject, ctx: ToolContext) = if (store.delete(args.str("id").orEmpty())) ToolResult.Ok("Deleted.") else ToolResult.Error("No memory with that id.")
        }
    )
}
