package com.jarvis.assistant.selfimprove

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.UUID

/** A problem or idea JARVIS noticed on its own and wants to talk to the owner about. */
data class Observation(
    val id: String,
    val source: String,
    val text: String,
    val count: Int,
    val firstSeen: Long,
    val lastSeen: Long
)

/**
 * A small private notebook of things JARVIS noticed (a tool that keeps failing, an awkward answer). Nothing here is sent
 * anywhere: it only lets JARVIS bring the topic up with the owner and discuss it before anything is proposed.
 *
 * Storage is injected so the logic is plain Kotlin and can be unit tested.
 */
class ObservationLog(
    private val read: () -> String?,
    private val write: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().take(8) }
) {
    private val gson = Gson()
    private val listType = TypeToken.getParameterized(List::class.java, Observation::class.java).type

    /** Records a problem. The same text from the same source only raises the counter instead of adding a duplicate. */
    @Synchronized
    fun add(source: String, text: String): Observation? {
        val cleaned = clean(text)
        if (cleaned.length < MIN_TEXT) return null
        val now = clock()
        val origin = source.take(MAX_SOURCE)
        val all = load().toMutableList()
        val existing = all.indexOfFirst { it.source == origin && it.text == cleaned }
        val saved = if (existing >= 0) {
            all[existing].copy(count = all[existing].count + 1, lastSeen = now).also { all[existing] = it }
        } else {
            Observation(newId(), origin, cleaned, 1, now, now).also { all.add(it) }
        }
        store(all.sortedByDescending { it.lastSeen }.take(MAX_ITEMS))
        return saved
    }

    @Synchronized
    fun list(): List<Observation> = load().sortedByDescending { it.lastSeen }

    @Synchronized
    fun dismiss(id: String): Boolean {
        val all = load()
        val kept = all.filterNot { it.id == id }
        if (kept.size == all.size) return false
        store(kept)
        return true
    }

    private fun load(): List<Observation> {
        val raw = read() ?: return emptyList()
        return try {
            val parsed: List<Observation>? = gson.fromJson(raw, listType)
            parsed.orEmpty().filter { it.id.isNotBlank() && it.text.isNotBlank() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun store(items: List<Observation>) = write(gson.toJson(items))

    private fun clean(text: String): String =
        text.replace(CONTROL, " ").replace(WHITESPACE, " ").trim().take(MAX_TEXT)

    companion object {
        const val MAX_ITEMS = 25
        const val MAX_TEXT = 300
        const val MAX_SOURCE = 60
        const val MIN_TEXT = 8
        private val CONTROL = Regex("[\\p{Cntrl}&&[^\\n\\t]]")
        private val WHITESPACE = Regex("\\s+")
    }
}
