package com.jarvis.assistant.ui.studyboard

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.study.StudyProfile

/** Study Board settings: who is learning, how they want to be taught, and how the board behaves. */
class StudyPrefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("jarvis_study_prefs", Context.MODE_PRIVATE)

    var level: String
        get() = p.getString("level", "Auto") ?: "Auto"
        set(v) { p.edit().putString("level", v.ifBlank { "Auto" }).apply() }
    var language: String
        get() = p.getString("language", "Auto") ?: "Auto"
        set(v) { p.edit().putString("language", v.ifBlank { "Auto" }).apply() }
    var depth: StudyProfile.Depth
        get() = runCatching { StudyProfile.Depth.valueOf(p.getString("depth", "AUTO") ?: "AUTO") }.getOrDefault(StudyProfile.Depth.AUTO)
        set(v) { p.edit().putString("depth", v.name).apply() }
    /** "auto" follows the app theme; "dark" is a dark board with light ink; "light" is the classic white board. */
    var boardTheme: String
        get() = p.getString("board_theme", "auto") ?: "auto"
        set(v) { p.edit().putString("board_theme", v).apply() }

    /** When on, questions about recent or changing things (latest versions, news, prices) are researched on the web before teaching. */
    var webResearch: Boolean
        get() = p.getBoolean("web_research", true)
        set(v) { p.edit().putBoolean("web_research", v).apply() }
    var voiceOn: Boolean
        get() = p.getBoolean("voice_on", true)
        set(v) { p.edit().putBoolean("voice_on", v).apply() }
    /** Auto, English or Hindi: the language of narration and of the microphone. */
    var voiceLanguage: String
        get() = p.getString("voice_lang", "Auto") ?: "Auto"
        set(v) { p.edit().putString("voice_lang", v.ifBlank { "Auto" }).apply() }
    var speed: Float
        get() = p.getFloat("speed", 1f).coerceIn(SPEED_MIN, SPEED_MAX)
        set(v) { p.edit().putFloat("speed", v.coerceIn(SPEED_MIN, SPEED_MAX)).apply() }
    var notesOn: Boolean
        get() = p.getBoolean("notes_on", true)
        set(v) { p.edit().putBoolean("notes_on", v).apply() }

    /** The small "Thinking / Writing / Reading" label in the top bar (never on the board itself). */
    var statusOn: Boolean
        get() = p.getBoolean("status_on", true)
        set(v) { p.edit().putBoolean("status_on", v).apply() }
    /** The sleek stylus nib shown on the board while sketching strokes and sweeping fills. */
    var penOn: Boolean
        get() = p.getBoolean("pen_on", true)
        set(v) { p.edit().putBoolean("pen_on", v).apply() }

    /** Which AI answers the board: your Gemini API key (default) or the active custom provider. */
    var provider: String
        get() = p.getString("ai_provider", PROVIDER_GEMINI) ?: PROVIDER_GEMINI
        set(v) { p.edit().putString("ai_provider", v.ifBlank { PROVIDER_GEMINI }).apply() }

    companion object {
        const val PROVIDER_GEMINI = "gemini"
        const val PROVIDER_CUSTOM = "custom"
        const val SPEED_MIN = 0.4f
        const val SPEED_MAX = 3f

        const val GRID_OFF = "off"
        const val GRID_SUBTLE = "subtle"
        const val GRID_NORMAL = "normal"
        const val GRID_BOLD = "bold"
    }
    /** Whether the teacher remembers earlier questions of this session when answering the next one. */
    var memoryOn: Boolean
        get() = p.getBoolean("memory_on", true)
        set(v) { p.edit().putBoolean("memory_on", v).apply() }
    var memoryJson: String
        get() = p.getString("memory_json", "") ?: ""
        set(v) { p.edit().putString("memory_json", v).apply() }

    /** Subtle tactile feedback on chrome buttons, step taps, bookmark toggles and playback transitions. */
    var hapticsOn: Boolean
        get() = p.getBoolean("haptics_on", true)
        set(v) { p.edit().putBoolean("haptics_on", v).apply() }

    /** When a lesson finishes, keep teaching the next queued prompt automatically without waiting for tap. */
    var autoPlayNext: Boolean
        get() = p.getBoolean("auto_play_next", false)
        set(v) { p.edit().putBoolean("auto_play_next", v).apply() }

    /** Follow the active pen tip by auto-scrolling the board as the teacher writes. */
    var followPen: Boolean
        get() = p.getBoolean("follow_pen", true)
        set(v) { p.edit().putBoolean("follow_pen", v).apply() }

    /** Blueprint dot-grid intensity on the board paper: off, subtle, normal, bold. */
    var gridDensity: String
        get() = (p.getString("grid_density", GRID_NORMAL) ?: GRID_NORMAL).let {
            if (it in VALID_GRID) it else GRID_NORMAL
        }
        set(v) {
            val safe = if (v in VALID_GRID) v else GRID_NORMAL
            p.edit().putString("grid_density", safe).apply()
        }

    /** Persist the user's last zoom so Study Board re-opens at the familiar level. */
    var lastZoom: Float
        get() = p.getFloat("last_zoom", 1f).let { if (it.isFinite()) it.coerceIn(0.25f, 4f) else 1f }
        set(v) { if (v.isFinite()) p.edit().putFloat("last_zoom", v.coerceIn(0.25f, 4f)).apply() }

    /**
     * Encoded per-lesson bookmark map (see [StudyBoardState.encode]). Never read step indices from this
     * directly: use [bookmarksFor] / [saveBookmarks] so bookmarks stay scoped to the lesson they belong to.
     */
    var bookmarksJson: String
        get() = p.getString("bookmarks_json", "") ?: ""
        set(v) { p.edit().putString("bookmarks_json", v).apply() }

    /** Bookmarked step indices for one lesson; empty when [lessonKey] is null or unknown. */
    fun bookmarksFor(lessonKey: String?): Set<Int> = StudyBoardState.bookmarksFor(bookmarksJson, lessonKey)

    /** Stores [steps] for [lessonKey] (empty set removes that lesson). No-op for a null key. */
    fun saveBookmarks(lessonKey: String?, steps: Set<Int>) {
        if (!StudyBoardState.isValidKey(lessonKey)) return
        bookmarksJson = StudyBoardState.withBookmarks(bookmarksJson, lessonKey, steps)
    }

    fun clearAllBookmarks() {
        p.edit().remove("bookmarks_json").apply()
    }

    /** Highest zoom override already shown as a tip; prevents the overview-hint from reappearing forever. */
    var overviewTipShown: Boolean
        get() = p.getBoolean("overview_tip_shown", false)
        set(v) { p.edit().putBoolean("overview_tip_shown", v).apply() }

    /** Recently asked checkup questions, so new quizzes never repeat them. */
    fun recentQuizQuestions(): List<String> =
        (p.getString("recent_quiz_questions", "") ?: "").split('\u001F').filter { it.isNotBlank() }

    fun rememberQuizQuestions(questions: List<String>) {
        val all = (recentQuizQuestions() + questions.map { it.replace('\u001F', ' ').take(160) }).takeLast(40)
        p.edit().putString("recent_quiz_questions", all.joinToString("\u001F")).apply()
    }

    fun profile(): StudyProfile = StudyProfile(
        level = level, language = language, depth = depth,
        userAge = runCatching { JarvisApp.instance.preferences.userAge }.getOrDefault("")
    )

    /**
     * Reset only session-scoped state (does not touch user-chosen settings). Bookmarks are lesson-scoped and
     * belong to saved lessons, so they survive; use [clearAllBookmarks] to wipe them explicitly.
     */
    fun clearSession() {
        p.edit()
            .remove("memory_json")
            .remove("last_zoom")
            .apply()
    }
}

private val VALID_GRID = setOf(
    StudyPrefs.GRID_OFF,
    StudyPrefs.GRID_SUBTLE,
    StudyPrefs.GRID_NORMAL,
    StudyPrefs.GRID_BOLD
)
