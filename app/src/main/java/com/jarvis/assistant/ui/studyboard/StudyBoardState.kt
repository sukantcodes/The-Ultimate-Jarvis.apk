package com.jarvis.assistant.ui.studyboard

/**
 * Pure, Android-free helpers for Study Board persisted state (bookmarks, grid styling, zoom restore).
 * Kept free of android.* and org.json so every rule here is covered by plain JVM unit tests.
 */
object StudyBoardState {

    /** Lessons whose bookmarks are retained; the least recently written lesson is dropped first. */
    const val MAX_LESSONS = 24
    const val MAX_BOOKMARKS_PER_LESSON = 200

    private const val SESSION_PREFIX = "s:"
    private const val TOPIC_PREFIX = "t:"
    private const val MAX_ID_LEN = 64
    private val WHITESPACE = Regex("\\s+")

    // ----- lesson keys -------------------------------------------------------------------------------------

    /**
     * Stable identity for a lesson so bookmarks never leak onto a different lesson that happens to reuse the
     * same step numbers. Prefers the saved session id; falls back to a normalised topic hash for unsaved
     * lessons. Returns null when neither is usable (bookmarks are then kept in memory only).
     */
    fun lessonKey(sessionId: String?, topic: String?): String? {
        val id = sessionId.orEmpty().trim().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(MAX_ID_LEN)
        if (id.isNotEmpty()) return SESSION_PREFIX + id
        val t = topic.orEmpty().trim().lowercase().replace(WHITESPACE, " ")
        if (t.isEmpty()) return null
        return TOPIC_PREFIX + Integer.toHexString(t.hashCode())
    }

    fun isValidKey(key: String?): Boolean {
        if (key == null || key.length < 3 || key.length > MAX_ID_LEN + 2) return false
        if (!key.startsWith(SESSION_PREFIX) && !key.startsWith(TOPIC_PREFIX)) return false
        return key.substring(2).all { it.isLetterOrDigit() || it == '-' || it == '_' }
    }

    // ----- bookmark codec -----------------------------------------------------------------------------------
    // Format: "key=1,4,7;key2=0,3". Order of entries = recency (last is most recent).

    fun decode(raw: String?): LinkedHashMap<String, Set<Int>> {
        val out = LinkedHashMap<String, Set<Int>>()
        if (raw.isNullOrBlank()) return out
        for (entry in raw.split(';')) {
            val eq = entry.indexOf('=')
            if (eq <= 0) continue
            val key = entry.substring(0, eq).trim()
            if (!isValidKey(key)) continue
            val steps = entry.substring(eq + 1).split(',')
                .mapNotNull { it.trim().toIntOrNull() }
                .filter { it >= 0 }
                .distinct()
                .take(MAX_BOOKMARKS_PER_LESSON)
                .toCollection(LinkedHashSet())
            if (steps.isEmpty()) continue
            out.remove(key) // a duplicate key later in the string wins and becomes most recent
            out[key] = steps
        }
        return out
    }

    fun encode(map: Map<String, Set<Int>>): String =
        map.entries
            .filter { isValidKey(it.key) && it.value.any { s -> s >= 0 } }
            .takeLast(MAX_LESSONS)
            .joinToString(";") { (key, steps) ->
                key + "=" + steps.filter { it >= 0 }.distinct().sorted().take(MAX_BOOKMARKS_PER_LESSON).joinToString(",")
            }

    fun bookmarksFor(raw: String?, key: String?): Set<Int> =
        if (!isValidKey(key)) emptySet() else decode(raw)[key].orEmpty()

    /** Returns the new encoded string with [steps] stored for [key] (empty set removes the lesson). */
    fun withBookmarks(raw: String?, key: String?, steps: Set<Int>): String {
        val map = decode(raw)
        if (!isValidKey(key)) return encode(map)
        val k = key!!
        map.remove(k)
        val clean = steps.filter { it >= 0 }.toSet()
        if (clean.isNotEmpty()) map[k] = clean // re-inserted last = most recently used
        return encode(map)
    }

    // ----- board paper grid ---------------------------------------------------------------------------------

    /** Dot-grid styling in board units (1000-wide space). [alpha] is 0..255 applied to the paper accent. */
    data class GridSpec(val visible: Boolean, val spacing: Float, val dotRadius: Float, val alpha: Int)

    fun gridSpec(density: String?): GridSpec = when (density) {
        StudyPrefs.GRID_OFF -> GridSpec(visible = false, spacing = 40f, dotRadius = 0f, alpha = 0)
        StudyPrefs.GRID_SUBTLE -> GridSpec(visible = true, spacing = 48f, dotRadius = 1.3f, alpha = 22)
        StudyPrefs.GRID_BOLD -> GridSpec(visible = true, spacing = 32f, dotRadius = 2.0f, alpha = 58)
        else -> GridSpec(visible = true, spacing = 40f, dotRadius = 1.6f, alpha = 36)
    }

    /** Cycles off -> subtle -> normal -> bold -> off, for a single-tap settings chip. */
    fun nextGridDensity(current: String?): String = when (current) {
        StudyPrefs.GRID_OFF -> StudyPrefs.GRID_SUBTLE
        StudyPrefs.GRID_SUBTLE -> StudyPrefs.GRID_NORMAL
        StudyPrefs.GRID_NORMAL -> StudyPrefs.GRID_BOLD
        else -> StudyPrefs.GRID_OFF
    }

    fun gridLabel(density: String?): String = when (density) {
        StudyPrefs.GRID_OFF -> "Off"
        StudyPrefs.GRID_SUBTLE -> "Subtle"
        StudyPrefs.GRID_BOLD -> "Bold"
        else -> "Normal"
    }

    // ----- zoom restore -------------------------------------------------------------------------------------

    /**
     * Clamps a persisted zoom into what the board can legally show right now. [fitAll] is the board's current
     * fit-all overview zoom; the floor mirrors StudyBoardView.minAllowedZoom() = min(1, fitAll).
     * Non-finite or non-positive values fall back to 1x.
     */
    fun restoredZoom(saved: Float, fitAll: Float, maxZoom: Float = StudyBoardView.MAX_ZOOM): Float {
        if (!saved.isFinite() || saved <= 0f) return 1f
        val floor = if (fitAll.isFinite() && fitAll > 0f) minOf(1f, fitAll) else 1f
        val ceil = if (maxZoom.isFinite() && maxZoom >= floor) maxZoom else floor
        return saved.coerceIn(floor, ceil)
    }
}
