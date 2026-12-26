package com.jarvis.assistant.scheduled

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Shared tool suite (group `"scheduled_tasks"`) automatically available in ChatBox,
 * Gemini Live Voice, and Groq Live Voice once registered in `ToolRuntime.build()`.
 */
object ScheduledTaskTools {

    const val GROUP = "scheduled_tasks"
    private val TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

    fun all(context: Context): List<Tool> {
        val app = context.applicationContext
        return listOf(
            createTool(app),
            listTool(app),
            updateTool(app),
            toggleTool(app),
            deleteTool(app),
            runNowTool(app),
            historyTool(app)
        )
    }

    private fun createTool(app: Context) = object : Tool {
        override val spec = ToolSpec(
            name = "schedule_create",
            description = "Create a scheduled JARVIS AI prompt or reminder. Supports natural English/Hinglish time phrases (like 'daily at 8 am', 'every 2 hours', 'in 20 minutes', 'kal subah 10 baje') or structured schedule fields.",
            params = listOf(
                ToolParam("title", "string", "Short label for the scheduled task", required = true),
                ToolParam("prompt", "string", "AI instruction or reminder message to run/deliver", required = true),
                ToolParam("natural_time", "string", "Natural English/Hinglish schedule phrase (preferred when available)"),
                ToolParam("schedule_type", "string", "Structured type when not using natural_time", enumValues = listOf("ONCE", "DAILY", "WEEKLY", "INTERVAL")),
                ToolParam("hour", "integer", "Hour 0-23 (local timezone)"),
                ToolParam("minute", "integer", "Minute 0-59"),
                ToolParam("days", "string", "Weekly days like 'mon,wed,fri', 'weekdays', or 'weekends'"),
                ToolParam("interval_minutes", "integer", "Interval in minutes (>= 15) for INTERVAL"),
                ToolParam("action_kind", "string", "Run an AI prompt or show a simple reminder", enumValues = listOf("AI_PROMPT", "REMINDER")),
                ToolParam("requires_network", "boolean", "Whether AI prompt requires internet (default true)"),
                ToolParam("post_to_chatbox", "boolean", "Deliver result into ChatBox (default true)"),
                ToolParam("notify", "boolean", "Post Android notification when complete (default true)"),
                ToolParam("announce_style", "string", "How to announce when due: ALARM (bypasses silent/DND), TONE_AND_VOICE (respects silent/DND), NOTIFICATION_ONLY, or SILENT", enumValues = listOf("ALARM", "TONE_AND_VOICE", "NOTIFICATION_ONLY", "SILENT")),
                ToolParam("snooze_minutes", "integer", "Snooze duration in minutes (5 or 10)")
            ),
            risk = Risk.WRITE,
            group = GROUP
        )

        override fun describe(args: JsonObject): String =
            "Create scheduled task \"${args.str("title")}\" (${args.str("natural_time").ifBlank { args.str("schedule_type").ifBlank { "schedule" } }})"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val title = args.str("title")
            val prompt = args.str("prompt").ifBlank { title }
            if (title.isBlank()) return ToolResult.Error("title is required.")

            val nowMs = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val natural = args.str("natural_time")

            val scheduleType: ScheduleType
            val hour: Int
            val minute: Int
            val daysMask: Int
            val intervalMinutes: Int
            val onceAtMs: Long?

            if (natural.isNotBlank()) {
                when (val parsed = NaturalScheduleParser.parse(natural, nowMs, zone)) {
                    is ParseResult.Ok -> {
                        scheduleType = parsed.spec.scheduleType
                        hour = parsed.spec.hour
                        minute = parsed.spec.minute
                        daysMask = parsed.spec.daysOfWeekMask
                        intervalMinutes = parsed.spec.intervalMinutes
                        onceAtMs = parsed.spec.onceAtMs
                    }
                    is ParseResult.NeedsClarification -> return ToolResult.Error("Clarification needed: ${parsed.question}")
                    is ParseResult.Unrecognized -> return ToolResult.Error(parsed.reason)
                }
            } else {
                scheduleType = ScheduleType.fromName(args.str("schedule_type").ifBlank { "ONCE" })
                hour = (args.int("hour") ?: 9).coerceIn(0, 23)
                minute = (args.int("minute") ?: 0).coerceIn(0, 59)
                val parsedMask = DaysOfWeek.parseMask(args.str("days"))
                daysMask = if (scheduleType == ScheduleType.WEEKLY) {
                    if (parsedMask == 0) return ToolResult.Error("Specify days (e.g. 'mon,wed,fri', 'weekdays', 'weekends') for WEEKLY schedule.")
                    parsedMask
                } else DaysOfWeek.ALL
                intervalMinutes = (args.int("interval_minutes") ?: 60).coerceAtLeast(ScheduledTaskScheduleMath.MIN_INTERVAL_MINUTES)
                onceAtMs = if (scheduleType == ScheduleType.ONCE) {
                    val temp = ScheduledTaskEntity(
                        title = title,
                        prompt = prompt,
                        scheduleType = ScheduleType.ONCE.name,
                        hour = hour,
                        minute = minute,
                        timeZoneId = zone.id
                    )
                    ScheduledTaskScheduleMath.computeNextRunAtMs(temp, nowMs, zone)
                } else null
            }

            val kind = TaskActionKind.fromName(args.str("action_kind").ifBlank { "AI_PROMPT" })
            val announceStyle = AnnounceStyle.fromName(args.str("announce_style"))
                ?: AnnounceStyle.infer("$title $prompt $natural", kind)
            val snoozeMinutes = (args.int("snooze_minutes") ?: 10).coerceIn(5, 60)
            val entity = ScheduledTaskEntity(
                title = title,
                prompt = prompt,
                actionKind = kind.name,
                scheduleType = scheduleType.name,
                hour = hour,
                minute = minute,
                daysOfWeekMask = daysMask,
                intervalMinutes = intervalMinutes,
                onceAtMs = onceAtMs,
                timeZoneId = zone.id,
                anchorAtMs = nowMs,
                enabled = true,
                completed = false,
                requiresNetwork = if (kind == TaskActionKind.REMINDER) false else args.bool("requires_network", true),
                postToChatBox = args.bool("post_to_chatbox", true),
                notifyOnComplete = args.bool("notify", true),
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
                announceStyle = announceStyle.name,
                snoozeMinutes = snoozeMinutes
            )

            val nextRunAtMs = ScheduledTaskScheduler.schedule(app, entity)
            val saved = ScheduledTaskDatabase.get(app).dao().getById(entity.id) ?: entity.copy(nextRunAtMs = nextRunAtMs)
            return ToolResult.Ok(taskToJson(saved).toString())
        }
    }

    private fun listTool(app: Context) = object : Tool {
        override val spec = ToolSpec(
            name = "schedule_list",
            description = "List JARVIS scheduled tasks and reminders with next run time, status, and IDs.",
            params = listOf(
                ToolParam("status", "string", "Optional filter", enumValues = listOf("all", "active", "paused", "completed"))
            ),
            risk = Risk.READ,
            group = GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val filter = args.str("status").lowercase(Locale.ROOT).ifBlank { "all" }
            val tasks = ScheduledTaskDatabase.get(app).dao().listAll().filter { task ->
                when (filter) {
                    "active" -> task.enabled && !task.completed
                    "paused" -> !task.enabled && !task.completed
                    "completed" -> task.completed
                    else -> true
                }
            }
            val arr = JsonArray().apply { tasks.forEach { add(taskToJson(it)) } }
            val out = JsonObject().apply {
                addProperty("count", tasks.size)
                add("tasks", arr)
            }
            return ToolResult.Ok(out.toString())
        }
    }

    private fun updateTool(app: Context) = object : Tool {
        override val spec = ToolSpec(
            name = "schedule_update",
            description = "Update an existing scheduled task's title, prompt, time, kind, or delivery options.",
            params = listOf(
                ToolParam("id", "string", "Task ID (full ID, prefix, or exact title)", required = true),
                ToolParam("title", "string", "New title"),
                ToolParam("prompt", "string", "New AI prompt or reminder text"),
                ToolParam("natural_time", "string", "New English/Hinglish schedule phrase"),
                ToolParam("action_kind", "string", "AI_PROMPT or REMINDER", enumValues = listOf("AI_PROMPT", "REMINDER")),
                ToolParam("requires_network", "boolean", "Whether AI task requires internet"),
                ToolParam("post_to_chatbox", "boolean", "Post output to ChatBox"),
                ToolParam("notify", "boolean", "Send notification when complete"),
                ToolParam("announce_style", "string", "ALARM (bypasses silent/DND), TONE_AND_VOICE (respects silent/DND), NOTIFICATION_ONLY, or SILENT", enumValues = listOf("ALARM", "TONE_AND_VOICE", "NOTIFICATION_ONLY", "SILENT")),
                ToolParam("snooze_minutes", "integer", "Snooze duration in minutes (5 or 10)")
            ),
            risk = Risk.WRITE,
            group = GROUP
        )

        override fun describe(args: JsonObject): String = "Update scheduled task \"${args.str("id")}\""

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val existing = findTask(app, args.str("id"))
                ?: return ToolResult.Error("No scheduled task found matching '${args.str("id")}'.")
            val nowMs = System.currentTimeMillis()
            val zone = existing.zoneIdOrDefault()

            var updated = existing.copy(
                title = args.str("title").ifBlank { existing.title },
                prompt = args.str("prompt").ifBlank { existing.prompt },
                actionKind = args.str("action_kind").takeIf { it.isNotBlank() }?.let { TaskActionKind.fromName(it).name } ?: existing.actionKind,
                requiresNetwork = if (args.has("requires_network")) args.bool("requires_network", existing.requiresNetwork) else existing.requiresNetwork,
                postToChatBox = if (args.has("post_to_chatbox")) args.bool("post_to_chatbox", existing.postToChatBox) else existing.postToChatBox,
                notifyOnComplete = if (args.has("notify")) args.bool("notify", existing.notifyOnComplete) else existing.notifyOnComplete,
                announceStyle = args.str("announce_style").takeIf { it.isNotBlank() }?.let { AnnounceStyle.fromName(it)?.name } ?: existing.announceStyle,
                snoozeMinutes = args.int("snooze_minutes")?.coerceIn(5, 60) ?: existing.snoozeMinutes,
                updatedAtMs = nowMs
            )

            val natural = args.str("natural_time")
            if (natural.isNotBlank()) {
                when (val parsed = NaturalScheduleParser.parse(natural, nowMs, zone)) {
                    is ParseResult.Ok -> {
                        updated = updated.copy(
                            scheduleType = parsed.spec.scheduleType.name,
                            hour = parsed.spec.hour,
                            minute = parsed.spec.minute,
                            daysOfWeekMask = parsed.spec.daysOfWeekMask,
                            intervalMinutes = parsed.spec.intervalMinutes,
                            onceAtMs = parsed.spec.onceAtMs,
                            anchorAtMs = nowMs,
                            completed = false,
                            enabled = true
                        )
                    }
                    is ParseResult.NeedsClarification -> return ToolResult.Error("Clarification needed: ${parsed.question}")
                    is ParseResult.Unrecognized -> return ToolResult.Error(parsed.reason)
                }
            }

            if (updated.kindEnum() == TaskActionKind.REMINDER) {
                updated = updated.copy(requiresNetwork = false)
            }
            ScheduledTaskScheduler.schedule(app, updated)
            val saved = ScheduledTaskDatabase.get(app).dao().getById(updated.id) ?: updated
            return ToolResult.Ok(taskToJson(saved).toString())
        }
    }

    private fun toggleTool(app: Context) = object : Tool {
        override val spec = ToolSpec(
            name = "schedule_toggle",
            description = "Enable or pause a scheduled task.",
            params = listOf(
                ToolParam("id", "string", "Task ID (full ID, prefix, or exact title)", required = true),
                ToolParam("enabled", "boolean", "true to enable/resume, false to pause", required = true)
            ),
            risk = Risk.WRITE,
            group = GROUP
        )

        override fun describe(args: JsonObject): String =
            "${if (args.bool("enabled", true)) "Enable" else "Pause"} scheduled task \"${args.str("id")}\""

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val existing = findTask(app, args.str("id"))
                ?: return ToolResult.Error("No scheduled task found matching '${args.str("id")}'.")
            val enable = args.bool("enabled", true)
            val next = existing.copy(
                enabled = enable,
                completed = if (enable && existing.typeEnum() == ScheduleType.ONCE && (existing.onceAtMs ?: 0L) > System.currentTimeMillis()) false else existing.completed,
                updatedAtMs = System.currentTimeMillis()
            )
            ScheduledTaskScheduler.schedule(app, next)
            val saved = ScheduledTaskDatabase.get(app).dao().getById(next.id) ?: next
            return ToolResult.Ok(taskToJson(saved).toString())
        }
    }

    private fun deleteTool(app: Context) = object : Tool {
        override val spec = ToolSpec(
            name = "schedule_delete",
            description = "Permanently delete a scheduled task and cancel its future runs.",
            params = listOf(
                ToolParam("id", "string", "Task ID (full ID, prefix, or exact title)", required = true)
            ),
            risk = Risk.DESTRUCTIVE,
            group = GROUP
        )

        override fun describe(args: JsonObject): String = "Permanently delete scheduled task \"${args.str("id")}\""

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val existing = findTask(app, args.str("id"))
                ?: return ToolResult.Error("No scheduled task found matching '${args.str("id")}'.")
            ScheduledTaskScheduler.cancel(app, existing.id)
            ScheduledTaskScheduler.removeLinkedAlarm(app, existing.linkedAlarmId)
            val dao = ScheduledTaskDatabase.get(app).dao()
            dao.deleteRunsForTask(existing.id)
            dao.deleteById(existing.id)
            return ToolResult.Ok("Deleted scheduled task '${existing.title}' (${existing.id}).")
        }
    }

    private fun runNowTool(app: Context) = object : Tool {
        override val spec = ToolSpec(
            name = "schedule_run_now",
            description = "Enqueue an immediate background run of a scheduled task and return right away.",
            params = listOf(
                ToolParam("id", "string", "Task ID (full ID, prefix, or exact title)", required = true)
            ),
            risk = Risk.WRITE,
            group = GROUP
        )

        override fun describe(args: JsonObject): String = "Run scheduled task \"${args.str("id")}\" right now"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val existing = findTask(app, args.str("id"))
                ?: return ToolResult.Error("No scheduled task found matching '${args.str("id")}'.")
            val ok = ScheduledTaskScheduler.runNow(app, existing.id)
            return if (ok) {
                ToolResult.Ok("Queued immediate run for '${existing.title}' (${existing.id}). Results will appear in ChatBox/notifications shortly.")
            } else {
                ToolResult.Error("Could not enqueue '${existing.title}'.")
            }
        }
    }

    private fun historyTool(app: Context) = object : Tool {
        override val spec = ToolSpec(
            name = "schedule_history",
            description = "Show recent run attempts and outcomes for a scheduled task.",
            params = listOf(
                ToolParam("id", "string", "Task ID (full ID, prefix, or exact title)", required = true),
                ToolParam("limit", "integer", "Max runs to return (default 10)")
            ),
            risk = Risk.READ,
            group = GROUP
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val existing = findTask(app, args.str("id"))
                ?: return ToolResult.Error("No scheduled task found matching '${args.str("id")}'.")
            val limit = (args.int("limit") ?: 10).coerceIn(1, 50)
            val runs = ScheduledTaskDatabase.get(app).dao().listRunsForTask(existing.id, limit)
            val zone = existing.zoneIdOrDefault()
            val arr = JsonArray().apply {
                for (r in runs) {
                    add(
                        JsonObject().apply {
                            addProperty("id", r.id)
                            addProperty("status", r.status)
                            addProperty("attempt", r.attempt)
                            addProperty("manual", r.manualRun)
                            addProperty("started_at", Instant.ofEpochMilli(r.startedAtMs).atZone(zone).format(TS_FMT))
                            if (r.providerUsed.isNotBlank()) addProperty("provider", r.providerUsed)
                            if (r.outputPreview.isNotBlank()) addProperty("output", r.outputPreview)
                            if (r.errorMessage.isNotBlank()) addProperty("error", r.errorMessage)
                            if (r.turnId.isNotBlank()) addProperty("turn_id", r.turnId)
                        }
                    )
                }
            }
            val out = JsonObject().apply {
                addProperty("task_id", existing.id)
                addProperty("title", existing.title)
                addProperty("count", runs.size)
                add("runs", arr)
            }
            return ToolResult.Ok(out.toString())
        }
    }

    private suspend fun findTask(app: Context, ref: String): ScheduledTaskEntity? {
        val clean = ref.trim()
        if (clean.isEmpty()) return null
        val dao = ScheduledTaskDatabase.get(app).dao()
        dao.getById(clean)?.let { return it }
        val all = dao.listAll()
        if (clean.length >= 6) {
            val prefixMatches = all.filter { it.id.startsWith(clean, ignoreCase = true) }
            if (prefixMatches.size == 1) return prefixMatches.first()
        }
        return all.firstOrNull { it.title.equals(clean, ignoreCase = true) }
    }

    private fun taskToJson(task: ScheduledTaskEntity): JsonObject = JsonObject().apply {
        val zone = task.zoneIdOrDefault()
        addProperty("id", task.id)
        addProperty("title", task.title)
        addProperty("prompt", task.prompt)
        addProperty("action_kind", task.actionKind)
        addProperty("schedule_type", task.scheduleType)
        addProperty("schedule_label", task.humanScheduleSummary())
        addProperty("enabled", task.enabled)
        addProperty("completed", task.completed)
        addProperty("requires_network", task.requiresNetwork)
        addProperty("post_to_chatbox", task.postToChatBox)
        addProperty("notify", task.notifyOnComplete)
        addProperty("announce_style", task.effectiveAnnounceStyle().name)
        addProperty("snooze_minutes", task.snoozeMinutes)
        if (task.linkedAlarmId > 0L) addProperty("linked_alarm_id", task.linkedAlarmId)
        addProperty("run_count", task.runCount)
        if (task.nextRunAtMs > 0L) {
            addProperty("next_run_at", Instant.ofEpochMilli(task.nextRunAtMs).atZone(zone).format(TS_FMT))
            addProperty("next_run_in", ScheduledTaskScheduleMath.formatCountdown(task.nextRunAtMs))
        }
        if (task.lastStatus.isNotBlank()) addProperty("last_status", task.lastStatus)
        if (task.lastSummary.isNotBlank()) addProperty("last_summary", task.lastSummary)
    }

    private fun JsonObject.str(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()

    private fun JsonObject.int(key: String): Int? =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() }

    private fun JsonObject.bool(key: String, default: Boolean): Boolean =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asBoolean }.getOrNull() } ?: default
}
