package com.jarvis.assistant.ui.goals

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight goals projection built directly atop existing Scheduled Tasks + LifeMemory (Section F #3).
 * Never duplicates scheduling or memory storage: reminders delegate to [ScheduledTaskScheduler].
 */
class GoalsStore(context: Context) {

    data class Goal(
        val id: String,
        val title: String,
        val targetDateText: String,
        val progressPercent: Int,
        val completed: Boolean,
        val linkedScheduledTaskId: String? = null,
        val createdAtMs: Long = System.currentTimeMillis()
    )

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun list(): List<Goal> {
        val raw = prefs.getString(KEY_GOALS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        Goal(
                            id = o.optString("id"),
                            title = o.optString("title"),
                            targetDateText = o.optString("targetDateText"),
                            progressPercent = o.optInt("progressPercent", 0).coerceIn(0, 100),
                            completed = o.optBoolean("completed", false),
                            linkedScheduledTaskId = o.optString("linkedScheduledTaskId").takeIf { it.isNotBlank() },
                            createdAtMs = o.optLong("createdAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun add(title: String, targetDateText: String, linkedTaskId: String? = null): Goal {
        val goal = Goal(
            id = "goal_${System.currentTimeMillis()}",
            title = title.trim(),
            targetDateText = targetDateText.trim(),
            progressPercent = 0,
            completed = false,
            linkedScheduledTaskId = linkedTaskId
        )
        save(listOf(goal) + list())
        return goal
    }

    @Synchronized
    fun updateProgress(id: String, percent: Int, completed: Boolean = percent >= 100) {
        val clamped = if (completed) 100 else percent.coerceIn(0, 100)
        save(list().map { if (it.id == id) it.copy(progressPercent = clamped, completed = completed) else it })
    }

    @Synchronized
    fun toggleComplete(id: String) {
        save(list().map {
            if (it.id == id) {
                val nowDone = !it.completed
                it.copy(completed = nowDone, progressPercent = if (nowDone) 100 else minOf(it.progressPercent, 80))
            } else it
        })
    }

    @Synchronized
    fun delete(id: String) {
        save(list().filterNot { it.id == id })
    }

    private fun save(goals: List<Goal>) {
        val arr = JSONArray()
        for (g in goals) {
            arr.put(
                JSONObject()
                    .put("id", g.id)
                    .put("title", g.title)
                    .put("targetDateText", g.targetDateText)
                    .put("progressPercent", g.progressPercent)
                    .put("completed", g.completed)
                    .put("linkedScheduledTaskId", g.linkedScheduledTaskId.orEmpty())
                    .put("createdAtMs", g.createdAtMs)
            )
        }
        prefs.edit().putString(KEY_GOALS, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "jarvis_goals_tracker"
        private const val KEY_GOALS = "goals_json"
    }
}
