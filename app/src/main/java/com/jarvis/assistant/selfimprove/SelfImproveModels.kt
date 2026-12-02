package com.jarvis.assistant.selfimprove

import com.google.gson.JsonObject

/** A proposal as the server reports it. Only fields the app needs; nothing sensitive is ever returned. */
data class Proposal(
    val id: String,
    val title: String,
    val problem: String,
    val plan: String,
    val risk: String,
    val status: String,
    val prUrl: String?,
    val runUrl: String?,
    val result: String?,
    val updatedAt: String
) {
    val isDraft: Boolean get() = status == STATUS_DRAFT
    val isActive: Boolean get() = status == "approved" || status == "running"

    /** Plain-language status for the owner. */
    val statusLabel: String
        get() = when (status) {
            "draft" -> "Waiting for your approval"
            "approved" -> "Starting"
            "running" -> "Being written and tested"
            "pr_open" -> "Ready for you to merge"
            "merged" -> "Merged, building the update"
            "published" -> "Published to your phone"
            "failed" -> "Did not work (nothing changed)"
            "rejected" -> "Rejected"
            else -> status
        }

    companion object {
        const val STATUS_DRAFT = "draft"
    }
}

data class PipelineStatus(
    val paused: Boolean,
    val running: Boolean,
    val runsToday: Int,
    val maxRunsPerDay: Int,
    val openDrafts: Int,
    val configured: Boolean
)

/** Pure parsing, kept apart from the network code so it can be unit tested. */
object SelfImproveParsing {
    private fun JsonObject.text(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }

    private fun JsonObject.number(key: String): Int =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() } ?: 0

    private fun JsonObject.flag(key: String): Boolean =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asBoolean }.getOrNull() } ?: false

    fun proposal(o: JsonObject): Proposal? {
        val id = o.text("id") ?: return null
        val title = o.text("title") ?: return null
        return Proposal(
            id = id,
            title = title,
            problem = o.text("problem").orEmpty(),
            plan = o.text("plan").orEmpty(),
            risk = o.text("risk") ?: "low",
            status = o.text("status") ?: "draft",
            prUrl = o.text("pr_url"),
            runUrl = o.text("run_url"),
            result = o.text("result_summary"),
            updatedAt = o.text("updated_at").orEmpty()
        )
    }

    fun proposals(body: JsonObject): List<Proposal> {
        val array = body.get("proposals")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return array.mapNotNull { e -> e.takeIf { it.isJsonObject }?.asJsonObject?.let(::proposal) }
    }

    fun status(o: JsonObject) = PipelineStatus(
        paused = o.flag("paused"),
        running = o.flag("running"),
        runsToday = o.number("runs_today"),
        maxRunsPerDay = o.number("max_runs_per_day"),
        openDrafts = o.number("open_drafts"),
        configured = o.flag("configured")
    )
}
