package com.jarvis.assistant.scheduled

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** Recurrence mode for a JARVIS scheduled task. */
enum class ScheduleType(val label: String) {
    ONCE("Once"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    INTERVAL("Interval");

    companion object {
        fun fromName(raw: String?): ScheduleType =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: ONCE
    }
}

/** What a scheduled task executes when it fires. */
enum class TaskActionKind(val label: String) {
    AI_PROMPT("AI Task"),
    REMINDER("Reminder");

    companion object {
        fun fromName(raw: String?): TaskActionKind =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: AI_PROMPT
    }
}

/** Outcome state of an individual scheduled task attempt. */
enum class RunStatus(val label: String) {
    RUNNING("Running"),
    SUCCEEDED("Succeeded"),
    FAILED("Failed"),
    RETRYING("Retrying"),
    SKIPPED("Skipped");

    companion object {
        fun fromName(raw: String?): RunStatus? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

/** Monday..Sunday bitmask helpers stored in [ScheduledTaskEntity.daysOfWeekMask]. */
object DaysOfWeek {
    const val MON = 1 shl 0
    const val TUE = 1 shl 1
    const val WED = 1 shl 2
    const val THU = 1 shl 3
    const val FRI = 1 shl 4
    const val SAT = 1 shl 5
    const val SUN = 1 shl 6

    const val WEEKDAYS = MON or TUE or WED or THU or FRI
    const val WEEKENDS = SAT or SUN
    const val ALL = WEEKDAYS or WEEKENDS

    private val ordered = listOf(
        DayOfWeek.MONDAY to (MON to "Mon"),
        DayOfWeek.TUESDAY to (TUE to "Tue"),
        DayOfWeek.WEDNESDAY to (WED to "Wed"),
        DayOfWeek.THURSDAY to (THU to "Thu"),
        DayOfWeek.FRIDAY to (FRI to "Fri"),
        DayOfWeek.SATURDAY to (SAT to "Sat"),
        DayOfWeek.SUNDAY to (SUN to "Sun")
    )

    fun bitFor(day: DayOfWeek): Int = 1 shl (day.value - 1)

    fun contains(mask: Int, day: DayOfWeek): Boolean = (mask and bitFor(day)) != 0

    fun fromDays(days: Collection<DayOfWeek>): Int = days.fold(0) { acc, day -> acc or bitFor(day) }

    fun toDays(mask: Int): List<DayOfWeek> = ordered.filter { (mask and it.second.first) != 0 }.map { it.first }

    fun formatMask(mask: Int): String = when (mask and ALL) {
        0 -> "No days"
        ALL -> "Every day"
        WEEKDAYS -> "Weekdays"
        WEEKENDS -> "Weekends"
        else -> ordered.filter { (mask and it.second.first) != 0 }.joinToString(", ") { it.second.second }
    }

    /** Parses strings like `"mon,wed,fri"`, `"weekdays"`, `"weekends"`, `"every day"`, or Hinglish day names. */
    fun parseMask(raw: String?): Int {
        val text = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (text.isEmpty()) return 0
        if (text.contains("weekday") || text.contains("workday")) return WEEKDAYS
        if (text.contains("weekend")) return WEEKENDS
        if (text == "all" || text == "daily" || text == "everyday" || text == "every day") return ALL
        var mask = 0
        val tokens = text.split(Regex("[,\\s/&+]+")).filter { it.isNotBlank() && it != "and" && it != "aur" }
        for (token in tokens) {
            mask = mask or when {
                token.startsWith("mon") || token.startsWith("som") -> MON
                token.startsWith("tue") || token.startsWith("mangal") -> TUE
                token.startsWith("wed") || token.startsWith("budh") -> WED
                token.startsWith("thu") || token.startsWith("guru") || token.startsWith("veer") || token.startsWith("brihasp") -> THU
                token.startsWith("fri") || token.startsWith("shukr") -> FRI
                token.startsWith("sat") || token.startsWith("shani") -> SAT
                token.startsWith("sun") || token.startsWith("ravi") || token.startsWith("itwar") || token.startsWith("itvaar") -> SUN
                else -> 0
            }
        }
        return mask
    }
}

/** How a scheduled task or reminder announces itself when due (Section H). */
enum class AnnounceStyle(val label: String, val subtitle: String) {
    ALARM("Alarm", "Full-screen alarm with rising volume — rings through silent and DND"),
    TONE_AND_VOICE("Tone + voice", "Long chime then voice wish/reminder — respects silent and DND"),
    NOTIFICATION_ONLY("Notification only", "Standard notification without voice"),
    SILENT("Silent", "Quiet notification with no sound or vibration");

    companion object {
        fun fromName(raw: String?): AnnounceStyle? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }

        fun defaultFor(kind: TaskActionKind): AnnounceStyle =
            if (kind == TaskActionKind.REMINDER) TONE_AND_VOICE else NOTIFICATION_ONLY

        fun infer(text: String, kind: TaskActionKind): AnnounceStyle {
            val lower = text.lowercase(Locale.ROOT)
            return when {
                lower.contains("alarm lagao") || lower.contains("alarm") ||
                    lower.contains("wake me") || lower.contains("uthana") || lower.contains("utha dena") -> ALARM
                lower.contains("chup-chaap") || lower.contains("chup chap") ||
                    lower.contains("silent") || lower.contains("quietly") || lower.contains("no sound") -> SILENT
                lower.contains("notification only") || lower.contains("sirf notification") ||
                    lower.contains("no voice") || lower.contains("bina awaaz") -> NOTIFICATION_ONLY
                lower.contains("yaad dilana") || lower.contains("remind") ||
                    lower.contains("birthday") || lower.contains("wish") || lower.contains("good morning") -> TONE_AND_VOICE
                else -> defaultFor(kind)
            }
        }
    }
}

@Entity(tableName = "scheduled_tasks")
data class ScheduledTaskEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val prompt: String,
    val actionKind: String = TaskActionKind.AI_PROMPT.name,
    val scheduleType: String = ScheduleType.DAILY.name,
    val hour: Int = 9,
    val minute: Int = 0,
    val daysOfWeekMask: Int = DaysOfWeek.ALL,
    val intervalMinutes: Int = 60,
    val onceAtMs: Long? = null,
    val timeZoneId: String = ZoneId.systemDefault().id,
    val anchorAtMs: Long = System.currentTimeMillis(),
    val enabled: Boolean = true,
    val completed: Boolean = false,
    val requiresNetwork: Boolean = true,
    val postToChatBox: Boolean = true,
    val notifyOnComplete: Boolean = true,
    val maxRetries: Int = 2,
    val nextRunAtMs: Long = 0L,
    val lastRunAtMs: Long = 0L,
    val lastSlotKey: String = "",
    val lastStatus: String = "",
    val lastSummary: String = "",
    val lastTurnId: String = "",
    val runCount: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val announceStyle: String = "",
    val linkedAlarmId: Long = -1L,
    val snoozeMinutes: Int = 10
) {
    fun typeEnum(): ScheduleType = ScheduleType.fromName(scheduleType)
    fun kindEnum(): TaskActionKind = TaskActionKind.fromName(actionKind)
    fun effectiveAnnounceStyle(): AnnounceStyle =
        AnnounceStyle.fromName(announceStyle) ?: AnnounceStyle.defaultFor(kindEnum())
    fun lastStatusEnum(): RunStatus? = RunStatus.fromName(lastStatus)
    fun zoneIdOrDefault(): ZoneId = ScheduledTaskScheduleMath.resolveZone(timeZoneId)
    fun humanScheduleSummary(): String = ScheduledTaskScheduleMath.formatScheduleBadge(this)
}

@Entity(
    tableName = "scheduled_task_runs",
    indices = [
        Index(value = ["taskId"]),
        Index(value = ["startedAtMs"])
    ]
)
data class ScheduledTaskRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val taskId: String,
    val slotKey: String,
    val attempt: Int,
    val status: String,
    val startedAtMs: Long,
    val finishedAtMs: Long = 0L,
    val outputPreview: String = "",
    val errorMessage: String = "",
    val turnId: String = "",
    val providerUsed: String = "",
    val manualRun: Boolean = false
) {
    fun statusEnum(): RunStatus = RunStatus.fromName(status) ?: RunStatus.FAILED
}

/**
 * Pure Kotlin DST- and timezone-safe schedule math using `java.time`.
 * All recurring wall-clock schedules (`DAILY`, `WEEKLY`) preserve local hour:minute across DST shifts.
 */
object ScheduledTaskScheduleMath {

    const val MIN_INTERVAL_MINUTES = 15

    private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val DATE_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
    private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun resolveZone(zoneId: String?): ZoneId {
        if (zoneId.isNullOrBlank()) return ZoneId.systemDefault()
        return runCatching { ZoneId.of(zoneId.trim()) }.getOrDefault(ZoneId.systemDefault())
    }

    /**
     * Computes the next strictly-future trigger timestamp in epoch milliseconds, or `null` if the task
     * is disabled, completed, a past one-shot task, or has an empty weekly day mask.
     */
    fun computeNextRunAtMs(
        task: ScheduledTaskEntity,
        nowMs: Long = System.currentTimeMillis(),
        zoneOverride: ZoneId? = null
    ): Long? {
        if (!task.enabled || task.completed) return null
        val zone = zoneOverride ?: resolveZone(task.timeZoneId)
        val h = task.hour.coerceIn(0, 23)
        val m = task.minute.coerceIn(0, 59)
        val nowZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone)

        return when (task.typeEnum()) {
            ScheduleType.ONCE -> {
                val explicit = task.onceAtMs
                if (explicit != null && explicit > 0L) {
                    if (explicit > nowMs) explicit else null
                } else {
                    var candidate = nowZdt.toLocalDate().atTime(h, m).atZone(zone)
                    if (!candidate.isAfter(nowZdt)) {
                        candidate = nowZdt.toLocalDate().plusDays(1).atTime(h, m).atZone(zone)
                    }
                    candidate.toInstant().toEpochMilli()
                }
            }

            ScheduleType.DAILY -> {
                val today = nowZdt.toLocalDate().atTime(h, m).atZone(zone)
                val target = if (today.isAfter(nowZdt)) {
                    today
                } else {
                    nowZdt.toLocalDate().plusDays(1).atTime(h, m).atZone(zone)
                }
                target.toInstant().toEpochMilli()
            }

            ScheduleType.WEEKLY -> {
                val mask = task.daysOfWeekMask and DaysOfWeek.ALL
                if (mask == 0) return null
                for (offset in 0L..7L) {
                    val date = nowZdt.toLocalDate().plusDays(offset)
                    if (!DaysOfWeek.contains(mask, date.dayOfWeek)) continue
                    val candidate = date.atTime(h, m).atZone(zone)
                    if (candidate.isAfter(nowZdt)) {
                        return candidate.toInstant().toEpochMilli()
                    }
                }
                null
            }

            ScheduleType.INTERVAL -> {
                val stepMs = task.intervalMinutes.coerceAtLeast(MIN_INTERVAL_MINUTES).toLong() * 60_000L
                val anchor = task.anchorAtMs
                when {
                    anchor <= 0L -> nowMs + stepMs
                    anchor > nowMs -> anchor
                    else -> {
                        val elapsed = nowMs - anchor
                        val steps = (elapsed / stepMs) + 1L
                        anchor + steps * stepMs
                    }
                }
            }
        }
    }

    /**
     * Generates a deterministic deduplication key for a scheduled firing slot so retries, clock drift,
     * or hybrid AlarmManager+WorkManager wakeups never execute the same slot twice.
     */
    fun slotKeyFor(
        task: ScheduledTaskEntity,
        triggerAtMs: Long,
        zoneOverride: ZoneId? = null
    ): String {
        val zone = zoneOverride ?: resolveZone(task.timeZoneId)
        val zdt = Instant.ofEpochMilli(triggerAtMs).atZone(zone)
        val hhmm = String.format(Locale.US, "%02d:%02d", task.hour.coerceIn(0, 23), task.minute.coerceIn(0, 59))
        return when (task.typeEnum()) {
            ScheduleType.ONCE -> "once:${task.onceAtMs ?: triggerAtMs}"
            ScheduleType.DAILY -> "daily:${zdt.toLocalDate().format(DATE_FORMAT)}:$hhmm"
            ScheduleType.WEEKLY -> "weekly:${zdt.toLocalDate().format(DATE_FORMAT)}:$hhmm"
            ScheduleType.INTERVAL -> {
                val mins = task.intervalMinutes.coerceAtLeast(MIN_INTERVAL_MINUTES)
                val stepMs = mins.toLong() * 60_000L
                val anchor = if (task.anchorAtMs > 0L) task.anchorAtMs else 0L
                val bucket = Math.floorDiv(triggerAtMs - anchor, stepMs)
                "interval:$mins:$bucket"
            }
        }
    }

    fun formatLocalTime(hour: Int, minute: Int, zoneId: ZoneId = ZoneId.systemDefault()): String {
        val zdt = ZonedDateTime.now(zoneId).toLocalDate().atTime(hour.coerceIn(0, 23), minute.coerceIn(0, 59)).atZone(zoneId)
        return zdt.format(TIME_FORMAT)
    }

    fun formatInterval(intervalMinutes: Int): String {
        val mins = intervalMinutes.coerceAtLeast(MIN_INTERVAL_MINUTES)
        val h = mins / 60
        val m = mins % 60
        return when {
            h > 0 && m == 0 -> "Every ${h}h"
            h > 0 -> "Every ${h}h ${m}m"
            else -> "Every ${m}m"
        }
    }

    fun formatScheduleBadge(task: ScheduledTaskEntity): String {
        val zone = resolveZone(task.timeZoneId)
        val timeText = formatLocalTime(task.hour, task.minute, zone)
        return when (task.typeEnum()) {
            ScheduleType.ONCE -> {
                val ms = task.onceAtMs ?: task.nextRunAtMs
                if (ms > 0L) {
                    "Once · ${Instant.ofEpochMilli(ms).atZone(zone).format(DATE_TIME_FORMAT)}"
                } else {
                    "Once · $timeText"
                }
            }
            ScheduleType.DAILY -> "Daily · $timeText"
            ScheduleType.WEEKLY -> "${DaysOfWeek.formatMask(task.daysOfWeekMask)} · $timeText"
            ScheduleType.INTERVAL -> formatInterval(task.intervalMinutes)
        }
    }

    fun formatCountdown(nextRunAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (nextRunAtMs <= 0L) return "Unscheduled"
        val diffMs = nextRunAtMs - nowMs
        if (diffMs <= 0L) return "Due now"
        val totalMinutes = diffMs / 60_000L
        if (totalMinutes < 1L) return "in <1m"
        val days = totalMinutes / (60L * 24L)
        val hours = (totalMinutes % (60L * 24L)) / 60L
        val minutes = totalMinutes % 60L
        return when {
            days > 0L && hours > 0L -> "in ${days}d ${hours}h"
            days > 0L -> "in ${days}d"
            hours > 0L && minutes > 0L -> "in ${hours}h ${minutes}m"
            hours > 0L -> "in ${hours}h"
            else -> "in ${minutes}m"
        }
    }
}
