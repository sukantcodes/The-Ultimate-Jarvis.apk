package com.jarvis.assistant.skills.lifetime

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.File

/**
 * The skills of one account, kept in a JSON file on the phone so they survive restarts, updates and being offline.
 * [owner] is the signed-in user's id, or "guest"; each owner has a separate file, so switching accounts never mixes skills.
 */
class LifetimeSkillStore(private val dir: File, private val owner: () -> String, private val clock: () -> Long = { System.currentTimeMillis() }) {

    private fun fileFor(who: String) = File(dir, who.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "guest" } + ".json")

    @Synchronized
    fun all(includeDeleted: Boolean = false): List<LifetimeSkill> = readFile(fileFor(owner())).filter { includeDeleted || !it.deleted }

    @Synchronized
    fun find(idOrName: String): LifetimeSkill? {
        val key = idOrName.trim().lowercase()
        if (key.isEmpty()) return null
        return all().firstOrNull { it.id.lowercase() == key || it.name.lowercase() == key || LifetimeSkill.slug(it.name) == LifetimeSkill.slug(key) }
    }

    /** Adds a skill, or updates the one with the same shelf and name, keeping its original install date. */
    @Synchronized
    fun save(kind: SkillKind, name: String, description: String, body: String, source: String): LifetimeSkill {
        val now = clock()
        val cleanName = name.trim().take(LifetimeSkill.MAX_NAME_CHARS)
        val id = LifetimeSkill.idFor(kind, cleanName)
        val existing = readFile(fileFor(owner()))
        val old = existing.firstOrNull { it.id == id }
        val skill = LifetimeSkill(
            id = id, kind = kind, name = cleanName, description = description.trim().take(LifetimeSkill.MAX_DESCRIPTION_CHARS),
            body = body.trim().take(LifetimeSkill.MAX_BODY_CHARS), source = source.trim().take(500),
            enabled = true, deleted = false, createdAtMs = old?.createdAtMs ?: now, updatedAtMs = now
        )
        writeFile(fileFor(owner()), existing.filter { it.id != id } + skill)
        return skill
    }

    /** Switches a skill on or off without losing it. */
    @Synchronized
    fun setEnabled(id: String, enabled: Boolean): Boolean {
        val list = readFile(fileFor(owner()))
        val old = list.firstOrNull { it.id == id && !it.deleted } ?: return false
        writeFile(fileFor(owner()), list.filter { it.id != id } + old.copy(enabled = enabled, updatedAtMs = clock()))
        return true
    }

    /** Removing keeps a marker so the removal also reaches the cloud copy and other phones. */
    @Synchronized
    fun remove(id: String): Boolean {
        val list = readFile(fileFor(owner()))
        val old = list.firstOrNull { it.id == id && !it.deleted } ?: return false
        writeFile(fileFor(owner()), list.filter { it.id != id } + old.copy(deleted = true, body = "", updatedAtMs = clock()))
        return true
    }

    /** Merges lists from another place (the cloud, or the guest file). The newer change of each skill wins. Returns what changed locally. */
    @Synchronized
    fun merge(incoming: List<LifetimeSkill>): List<LifetimeSkill> {
        val local = readFile(fileFor(owner())).associateBy { it.id }.toMutableMap()
        val changed = ArrayList<LifetimeSkill>()
        for (skill in incoming) {
            val mine = local[skill.id]
            if (mine == null || skill.updatedAtMs > mine.updatedAtMs) {
                local[skill.id] = skill
                changed += skill
            }
        }
        if (changed.isNotEmpty()) writeFile(fileFor(owner()), local.values.toList())
        return changed
    }

    /** Skills saved before signing in are carried into the account once, then the guest file is set aside. */
    @Synchronized
    fun adoptGuestSkills(): Int {
        if (owner() == "guest") return 0
        val guest = fileFor("guest")
        if (!guest.isFile) return 0
        val skills = readFile(guest).filter { !it.deleted }
        val moved = merge(skills).size
        guest.renameTo(File(dir, "guest.migrated.json.bak"))
        return moved
    }

    private fun readFile(file: File): List<LifetimeSkill> =
        if (file.isFile) LifetimeSkill.listFromJson(runCatching { file.readText() }.getOrDefault("")) else emptyList()

    private fun writeFile(file: File, skills: List<LifetimeSkill>) {
        dir.mkdirs()
        val root = JsonObject()
        root.addProperty("version", 1)
        val array = JsonArray()
        skills.sortedBy { it.createdAtMs }.forEach { array.add(it.toJson()) }
        root.add("skills", array)
        val temp = File(dir, file.name + ".tmp")
        temp.writeText(root.toString())
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }
}
