package com.jarvis.assistant.scheduled

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Parsed schedule specification returned by [NaturalScheduleParser]. */
data class ParsedScheduleSpec(
    val scheduleType: ScheduleType,
    val hour: Int,
    val minute: Int,
    val daysOfWeekMask: Int = DaysOfWeek.ALL,
    val intervalMinutes: Int = 60,
    val onceAtMs: Long? = null,
    val displayLabel: String,
    /** Original text with the recognized schedule phrase removed (useful when typing quick commands). */
    val remainingPrompt: String = ""
)

sealed class ParseResult {
    data class Ok(val spec: ParsedScheduleSpec) : ParseResult()
    data class NeedsClarification(val question: String) : ParseResult()
    data class Unrecognized(val reason: String) : ParseResult()
}

/**
 * Pure Kotlin `java.time` parser supporting English & Hinglish natural schedules.
 * Zero Android dependencies so it runs directly in fast JVM unit tests.
 */
object NaturalScheduleParser {

    private val TIME_FMT = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val DATE_TIME_FMT = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)

    private val ISO_OFFSET_REGEX = Regex(
        """\b(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2})?(?:Z|[+-]\d{2}:?\d{2}))\b""",
        RegexOption.IGNORE_CASE
    )
    private val ISO_LOCAL_REGEX = Regex(
        """\b(\d{4}-\d{2}-\d{2})[T\s](\d{1,2}):(\d{2})(?::\d{2})?\b"""
    )

    private val EVERY_COMPOUND_REGEX = Regex(
        """\b(?:every|har)\s+(\d+|ek|one)\s*(?:hours?|hrs?|hr|ghante?|ghanta)\s*(?:and|aur|,)?\s*(\d+|aadha|half)\s*(?:minutes?|mins?|min|m)\b""",
        RegexOption.IGNORE_CASE
    )
    private val EVERY_INTERVAL_REGEX = Regex(
        """\b(?:every|har)\s+(?:(\d+(?:\.\d+)?|ek|one|aadhe|aadha|half)\s+)?(hours?|hrs?|hr|ghante?|ghanta|minutes?|mins?|min)\b""",
        RegexOption.IGNORE_CASE
    )
    private val IN_COMPOUND_REGEX = Regex(
        """\b(?:in|after)\s+(\d+|ek|one)\s*(?:hours?|hrs?|hr)\s*(?:and|,)?\s*(\d+)\s*(?:minutes?|mins?|min)\b""",
        RegexOption.IGNORE_CASE
    )
    private val IN_RELATIVE_REGEX = Regex(
        """\b(?:in|after)\s+(\d+(?:\.\d+)?|ek|one|aadhe|aadha|half)\s*(days?|d|hours?|hrs?|hr|h|minutes?|mins?|min|m)\b""",
        RegexOption.IGNORE_CASE
    )
    private val BAAD_COMPOUND_REGEX = Regex(
        """\b(\d+|ek|one)\s*(?:hours?|hrs?|hr|ghante?|ghanta)\s*(?:aur|and)?\s*(\d+)\s*(?:minutes?|mins?|min)\s*(?:ke\s+)?baad\b""",
        RegexOption.IGNORE_CASE
    )
    private val BAAD_RELATIVE_REGEX = Regex(
        """\b(\d+(?:\.\d+)?|ek|one|aadhe|aadha|half)\s*(din|days?|ghante?|ghanta|hours?|hrs?|hr|minutes?|mins?|min)\s*(?:ke\s+)?baad\b""",
        RegexOption.IGNORE_CASE
    )
    private val AADHE_GHANTE_BAAD_REGEX = Regex(
        """\b(?:aadhe|adhe)\s+ghante?\s*(?:ke\s+)?baad\b""",
        RegexOption.IGNORE_CASE
    )

    private val DAY_WORD_REGEX = Regex(
        """\b(monday|mon|somwar|somvaar|tuesday|tue|tues|mangalwar|mangalvaar|wednesday|wed|budhwar|budhvaar|thursday|thu|thur|thurs|guruwar|guruvaar|veerwar|friday|fri|shukrawar|shukravaar|saturday|sat|shaniwar|shanivaar|sunday|sun|raviwar|ravivaar|itwar|itvaar)\b""",
        RegexOption.IGNORE_CASE
    )

    private val PERIOD_REGEX = Regex(
        """\b(subah|morning|dopahar|afternoon|shaam|sham|evening|raat|night|tonight)\b""",
        RegexOption.IGNORE_CASE
    )

    private val TIME_WITH_MERIDIEM_REGEX = Regex(
        """\b(?:at\s+)?(\d{1,2})(?::(\d{2}))?\s*(a\.?\s*m\.?|p\.?\s*m\.?)\b""",
        RegexOption.IGNORE_CASE
    )
    private val TIME_COLON_REGEX = Regex(
        """\b(?:at\s+)?(\d{1,2}):(\d{2})\b""",
        RegexOption.IGNORE_CASE
    )
    private val TIME_BAJE_REGEX = Regex(
        """\b(\d{1,2})(?::(\d{2}))?\s*baje\b""",
        RegexOption.IGNORE_CASE
    )
    private val TIME_AT_BARE_REGEX = Regex(
        """\bat\s+(\d{1,2})\b""",
        RegexOption.IGNORE_CASE
    )
    private val BARE_HOUR_ONLY_REGEX = Regex("""^\s*(\d{1,2})\s*$""")

    private val DAILY_MARKER_REGEX = Regex(
        """\b(?:daily|everyday|every\s+day|har\s+roz|har\s+din|har\s+subah|har\s+shaam|har\s+sham|har\s+raat|rozana|roz|every\s+morning|every\s+afternoon|every\s+evening|every\s+night)\b""",
        RegexOption.IGNORE_CASE
    )
    private val WEEKDAYS_MARKER_REGEX = Regex(
        """\b(?:every\s+|on\s+)?(?:weekdays?|workdays?)\b""",
        RegexOption.IGNORE_CASE
    )
    private val WEEKENDS_MARKER_REGEX = Regex(
        """\b(?:every\s+|on\s+)?weekends?\b""",
        RegexOption.IGNORE_CASE
    )
    private val DAY_AFTER_TOMORROW_REGEX = Regex(
        """\b(?:day\s+after\s+tomorrow|parso|parson)\b""",
        RegexOption.IGNORE_CASE
    )
    private val TOMORROW_REGEX = Regex("""\b(?:tomorrow|tmrw|tmr|kal)\b""", RegexOption.IGNORE_CASE)
    private val TODAY_REGEX = Regex("""\b(?:today|tonight|aaj)\b""", RegexOption.IGNORE_CASE)
    private val HOURLY_REGEX = Regex("""\bhourly\b""", RegexOption.IGNORE_CASE)

    fun parse(
        input: String,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): ParseResult {
        val raw = input.trim()
        if (raw.isEmpty()) {
            return ParseResult.Unrecognized("Enter a time like 'daily at 8 am', 'in 20 minutes', or 'kal subah 10 baje'.")
        }
        val nowZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneId)

        // 1. ISO-8601 timestamp with offset / Z
        ISO_OFFSET_REGEX.find(raw)?.let { m ->
            val parsed = runCatching { OffsetDateTime.parse(m.groupValues[1]).atZoneSameInstant(zoneId) }.getOrNull()
            if (parsed != null) {
                val targetMs = parsed.toInstant().toEpochMilli()
                if (targetMs <= nowMs) {
                    return ParseResult.Unrecognized("That date and time has already passed.")
                }
                return ParseResult.Ok(
                    ParsedScheduleSpec(
                        scheduleType = ScheduleType.ONCE,
                        hour = parsed.hour,
                        minute = parsed.minute,
                        onceAtMs = targetMs,
                        displayLabel = "Once · ${parsed.format(DATE_TIME_FMT)}",
                        remainingPrompt = stripMatch(raw, m.range)
                    )
                )
            }
        }

        // 2. ISO local datetime: YYYY-MM-DD HH:mm or YYYY-MM-DDTHH:mm
        ISO_LOCAL_REGEX.find(raw)?.let { m ->
            val date = runCatching { LocalDate.parse(m.groupValues[1]) }.getOrNull()
            val h = m.groupValues[2].toIntOrNull()
            val min = m.groupValues[3].toIntOrNull()
            if (date != null && h != null && h in 0..23 && min != null && min in 0..59) {
                val target = LocalDateTime.of(date, java.time.LocalTime.of(h, min)).atZone(zoneId)
                val targetMs = target.toInstant().toEpochMilli()
                if (targetMs <= nowMs) {
                    return ParseResult.Unrecognized("That date and time has already passed.")
                }
                return ParseResult.Ok(
                    ParsedScheduleSpec(
                        scheduleType = ScheduleType.ONCE,
                        hour = h,
                        minute = min,
                        onceAtMs = targetMs,
                        displayLabel = "Once · ${target.format(DATE_TIME_FMT)}",
                        remainingPrompt = stripMatch(raw, m.range)
                    )
                )
            }
        }

        // 3. Repeating intervals: "every 1 hour 30 minutes", "every 30 minutes", "har 2 ghante", "hourly"
        EVERY_COMPOUND_REGEX.find(raw)?.let { m ->
            val hrs = parseNumberWord(m.groupValues[1]) ?: 1.0
            val mins = parseNumberWord(m.groupValues[2]) ?: 0.0
            val totalMins = (hrs * 60 + mins).toInt()
            return buildIntervalResult(totalMins, nowZdt, stripMatch(raw, m.range))
        }
        EVERY_INTERVAL_REGEX.find(raw)?.let { m ->
            val qtyToken = m.groupValues[1]
            val qty = if (qtyToken.isBlank()) 1.0 else parseNumberWord(qtyToken) ?: 1.0
            val unit = m.groupValues[2].lowercase(Locale.ROOT)
            val totalMins = if (isHourUnit(unit)) (qty * 60.0).toInt() else qty.toInt()
            return buildIntervalResult(totalMins, nowZdt, stripMatch(raw, m.range))
        }
        HOURLY_REGEX.find(raw)?.let { m ->
            return buildIntervalResult(60, nowZdt, stripMatch(raw, m.range))
        }

        // 4. Relative one-shot: "in 20 minutes", "20 minute baad", "in 2 hours", "aadhe ghante baad"
        IN_COMPOUND_REGEX.find(raw)?.let { m ->
            val hrs = parseNumberWord(m.groupValues[1]) ?: 0.0
            val mins = parseNumberWord(m.groupValues[2]) ?: 0.0
            return buildRelativeOnceResult(((hrs * 60 + mins) * 60).toLong(), nowZdt, stripMatch(raw, m.range))
        }
        BAAD_COMPOUND_REGEX.find(raw)?.let { m ->
            val hrs = parseNumberWord(m.groupValues[1]) ?: 0.0
            val mins = parseNumberWord(m.groupValues[2]) ?: 0.0
            return buildRelativeOnceResult(((hrs * 60 + mins) * 60).toLong(), nowZdt, stripMatch(raw, m.range))
        }
        AADHE_GHANTE_BAAD_REGEX.find(raw)?.let { m ->
            return buildRelativeOnceResult(30L * 60L, nowZdt, stripMatch(raw, m.range))
        }
        IN_RELATIVE_REGEX.find(raw)?.let { m ->
            val qty = parseNumberWord(m.groupValues[1]) ?: return ParseResult.Unrecognized("Could not read the duration.")
            val unit = m.groupValues[2].lowercase(Locale.ROOT)
            val seconds = unitToSeconds(qty, unit)
            return buildRelativeOnceResult(seconds, nowZdt, stripMatch(raw, m.range))
        }
        BAAD_RELATIVE_REGEX.find(raw)?.let { m ->
            val qty = parseNumberWord(m.groupValues[1]) ?: return ParseResult.Unrecognized("Could not read the duration.")
            val unit = m.groupValues[2].lowercase(Locale.ROOT)
            val seconds = unitToSeconds(qty, unit)
            return buildRelativeOnceResult(seconds, nowZdt, stripMatch(raw, m.range))
        }

        // 5. Extract time of day + period hint for recurring & calendar schedules
        val periodMatch = PERIOD_REGEX.find(raw)
        val period = periodMatch?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        val timeParse = extractTimeOfDay(raw, period)
        if (timeParse is TimeExtract.Ambiguous) {
            return ParseResult.NeedsClarification(timeParse.question)
        }
        if (timeParse is TimeExtract.Invalid) {
            return ParseResult.Unrecognized(timeParse.reason)
        }

        val weekdaysMatch = WEEKDAYS_MARKER_REGEX.find(raw)
        val weekendsMatch = WEEKENDS_MARKER_REGEX.find(raw)
        val dayMatches = DAY_WORD_REGEX.findAll(raw).toList()
        val dailyMatch = DAILY_MARKER_REGEX.find(raw)
        val dayAfterTomorrowMatch = DAY_AFTER_TOMORROW_REGEX.find(raw)
        val tomorrowMatch = TOMORROW_REGEX.find(raw)
        val todayMatch = TODAY_REGEX.find(raw)

        val resolvedTime = when (timeParse) {
            is TimeExtract.Found -> timeParse.hour to timeParse.minute
            is TimeExtract.None -> defaultHourForPeriod(period)?.let { it to 0 }
            else -> null
        }

        val rangesToStrip = ArrayList<IntRange>()
        periodMatch?.range?.let(rangesToStrip::add)
        if (timeParse is TimeExtract.Found) rangesToStrip.add(timeParse.range)

        // 6. Weekly (weekdays / weekends / explicit days of week)
        if (weekdaysMatch != null || weekendsMatch != null || dayMatches.isNotEmpty()) {
            val mask = when {
                weekdaysMatch != null -> {
                    rangesToStrip.add(weekdaysMatch.range)
                    DaysOfWeek.WEEKDAYS
                }
                weekendsMatch != null -> {
                    rangesToStrip.add(weekendsMatch.range)
                    DaysOfWeek.WEEKENDS
                }
                else -> {
                    dayMatches.forEach { rangesToStrip.add(it.range) }
                    dayMatches.fold(0) { acc, match -> acc or dayTokenToBit(match.groupValues[1]) }
                }
            }
            if (mask == 0) return ParseResult.Unrecognized("Could not recognize which days of the week to repeat.")
            if (resolvedTime == null) {
                return ParseResult.NeedsClarification("What time on ${DaysOfWeek.formatMask(mask)} should this run?")
            }
            val (h, min) = resolvedTime
            val timeStr = formatTime(h, min, zoneId)
            val label = "${DaysOfWeek.formatMask(mask)} · $timeStr"
            return ParseResult.Ok(
                ParsedScheduleSpec(
                    scheduleType = ScheduleType.WEEKLY,
                    hour = h,
                    minute = min,
                    daysOfWeekMask = mask,
                    displayLabel = label,
                    remainingPrompt = stripRanges(raw, rangesToStrip, removeConnectors = true)
                )
            )
        }

        // 7. Daily ("daily at 8 am", "every day at 9:30 pm", "har roz subah 7 baje", "roz raat 10 baje")
        if (dailyMatch != null) {
            rangesToStrip.add(dailyMatch.range)
            if (resolvedTime == null) {
                return ParseResult.NeedsClarification("What time each day should this run?")
            }
            val (h, min) = resolvedTime
            val label = "Daily · ${formatTime(h, min, zoneId)}"
            return ParseResult.Ok(
                ParsedScheduleSpec(
                    scheduleType = ScheduleType.DAILY,
                    hour = h,
                    minute = min,
                    daysOfWeekMask = DaysOfWeek.ALL,
                    displayLabel = label,
                    remainingPrompt = stripRanges(raw, rangesToStrip, removeConnectors = true)
                )
            )
        }

        // 8. One-shot relative date ("tomorrow", "kal", "today", "aaj", "day after tomorrow", "parso")
        if (dayAfterTomorrowMatch != null || tomorrowMatch != null || todayMatch != null) {
            val dayOffset = when {
                dayAfterTomorrowMatch != null -> {
                    rangesToStrip.add(dayAfterTomorrowMatch.range)
                    2L
                }
                tomorrowMatch != null -> {
                    rangesToStrip.add(tomorrowMatch.range)
                    1L
                }
                else -> {
                    rangesToStrip.add(todayMatch!!.range)
                    0L
                }
            }
            if (resolvedTime == null) {
                val whichDay = when (dayOffset) {
                    0L -> "today"
                    1L -> "tomorrow"
                    else -> "that day"
                }
                return ParseResult.NeedsClarification("What time $whichDay should this run?")
            }
            val (h, min) = resolvedTime
            val target = nowZdt.toLocalDate().plusDays(dayOffset).atTime(h, min).atZone(zoneId)
            val targetMs = target.toInstant().toEpochMilli()
            if (dayOffset == 0L && targetMs <= nowMs) {
                return ParseResult.Unrecognized("${formatTime(h, min, zoneId)} today has already passed. Try 'tomorrow at ${formatTime(h, min, zoneId)}' or a later time.")
            }
            return ParseResult.Ok(
                ParsedScheduleSpec(
                    scheduleType = ScheduleType.ONCE,
                    hour = h,
                    minute = min,
                    onceAtMs = targetMs,
                    displayLabel = "Once · ${target.format(DATE_TIME_FMT)}",
                    remainingPrompt = stripRanges(raw, rangesToStrip, removeConnectors = true)
                )
            )
        }

        // 9. Standalone explicit time (e.g., "9:30 am", "18:45", "subah 7 baje")
        if (resolvedTime != null) {
            val (h, min) = resolvedTime
            var target = nowZdt.toLocalDate().atTime(h, min).atZone(zoneId)
            if (!target.isAfter(nowZdt)) {
                target = nowZdt.toLocalDate().plusDays(1).atTime(h, min).atZone(zoneId)
            }
            return ParseResult.Ok(
                ParsedScheduleSpec(
                    scheduleType = ScheduleType.ONCE,
                    hour = h,
                    minute = min,
                    onceAtMs = target.toInstant().toEpochMilli(),
                    displayLabel = "Once · ${target.format(DATE_TIME_FMT)}",
                    remainingPrompt = stripRanges(raw, rangesToStrip, removeConnectors = true)
                )
            )
        }

        return ParseResult.Unrecognized(
            "Try phrases like 'daily at 8 am', 'every 2 hours', 'in 20 minutes', 'weekdays at 9 am', or 'kal subah 10 baje'."
        )
    }

    private sealed class TimeExtract {
        object None : TimeExtract()
        data class Found(val hour: Int, val minute: Int, val range: IntRange) : TimeExtract()
        data class Ambiguous(val question: String) : TimeExtract()
        data class Invalid(val reason: String) : TimeExtract()
    }

    private fun extractTimeOfDay(raw: String, period: String?): TimeExtract {
        // Explicit AM/PM always wins
        TIME_WITH_MERIDIEM_REGEX.find(raw)?.let { m ->
            val hRaw = m.groupValues[1].toIntOrNull() ?: return TimeExtract.Invalid("Invalid hour.")
            val min = if (m.groupValues[2].isEmpty()) 0 else m.groupValues[2].toIntOrNull() ?: 0
            if (hRaw !in 1..12 || min !in 0..59) {
                return TimeExtract.Invalid("Time '$hRaw:${min.toString().padStart(2, '0')}' is out of range.")
            }
            val isPm = m.groupValues[3].lowercase(Locale.ROOT).startsWith("p")
            val hour24 = when {
                isPm && hRaw < 12 -> hRaw + 12
                !isPm && hRaw == 12 -> 0
                else -> hRaw
            }
            return TimeExtract.Found(hour24, min, m.range)
        }

        // Hinglish "X baje"
        TIME_BAJE_REGEX.find(raw)?.let { m ->
            val hRaw = m.groupValues[1].toIntOrNull() ?: return TimeExtract.Invalid("Invalid hour.")
            val min = if (m.groupValues[2].isEmpty()) 0 else m.groupValues[2].toIntOrNull() ?: 0
            if (hRaw !in 0..23 || min !in 0..59) {
                return TimeExtract.Invalid("Time is out of range.")
            }
            if (hRaw in 1..12 && period == null && m.groupValues[2].isEmpty()) {
                return TimeExtract.Ambiguous("Did you mean $hRaw:00 AM or $hRaw:00 PM?")
            }
            val hour24 = applyPeriod(hRaw, period)
            return TimeExtract.Found(hour24, min, m.range)
        }

        // Explicit HH:mm (treated as 24-hour time if no period hint, or period-adjusted when 1..12 + Hinglish/English period)
        TIME_COLON_REGEX.find(raw)?.let { m ->
            val hRaw = m.groupValues[1].toIntOrNull() ?: return TimeExtract.Invalid("Invalid hour.")
            val min = m.groupValues[2].toIntOrNull() ?: return TimeExtract.Invalid("Invalid minute.")
            if (hRaw !in 0..23 || min !in 0..59) {
                return TimeExtract.Invalid("Time '$hRaw:${min.toString().padStart(2, '0')}' is out of range.")
            }
            val hour24 = if (period != null && hRaw in 1..12) applyPeriod(hRaw, period) else hRaw
            return TimeExtract.Found(hour24, min, m.range)
        }

        // "at 8" without AM/PM or minutes
        TIME_AT_BARE_REGEX.find(raw)?.let { m ->
            val hRaw = m.groupValues[1].toIntOrNull() ?: return TimeExtract.Invalid("Invalid hour.")
            if (hRaw !in 0..23) return TimeExtract.Invalid("Hour $hRaw is out of range (use 0–23 or AM/PM).")
            if (hRaw in 1..12 && period == null) {
                return TimeExtract.Ambiguous("Did you mean $hRaw:00 AM or $hRaw:00 PM?")
            }
            val hour24 = if (period != null) applyPeriod(hRaw, period) else hRaw
            return TimeExtract.Found(hour24, 0, m.range)
        }

        // Just a bare number like "8"
        BARE_HOUR_ONLY_REGEX.find(raw)?.let { m ->
            val hRaw = m.groupValues[1].toIntOrNull() ?: return TimeExtract.None
            if (hRaw in 1..12 && period == null) {
                return TimeExtract.Ambiguous("Did you mean $hRaw:00 AM or $hRaw:00 PM?")
            }
            if (hRaw in 13..23) {
                return TimeExtract.Found(hRaw, 0, m.range)
            }
        }

        return TimeExtract.None
    }

    private fun applyPeriod(hour: Int, period: String?): Int {
        if (period == null || hour !in 1..12) return hour
        return when (period) {
            "subah", "morning" -> if (hour == 12) 0 else hour
            // "dopahar 11 baje" is late morning; only 1 to 5 there is after noon.
            "dopahar", "afternoon" -> if (hour in 1..5) hour + 12 else hour
            "shaam", "sham", "evening" -> if (hour < 12) hour + 12 else 12
            "raat", "night", "tonight" -> when {
                hour == 12 -> 0
                hour in 4..11 -> hour + 12
                else -> hour
            }
            else -> hour
        }
    }

    private fun defaultHourForPeriod(period: String?): Int? = when (period) {
        "subah", "morning" -> 8
        "dopahar", "afternoon" -> 14
        "shaam", "sham", "evening" -> 18
        "raat", "night", "tonight" -> 21
        else -> null
    }

    private fun buildIntervalResult(totalMinutes: Int, nowZdt: ZonedDateTime, remainingPrompt: String): ParseResult {
        if (totalMinutes < ScheduledTaskScheduleMath.MIN_INTERVAL_MINUTES) {
            return ParseResult.Unrecognized(
                "Repeating intervals must be at least ${ScheduledTaskScheduleMath.MIN_INTERVAL_MINUTES} minutes to protect battery life. Use 'in $totalMinutes minutes' for a one-time task."
            )
        }
        val capped = totalMinutes.coerceAtMost(60 * 24 * 30)
        val firstRun = nowZdt.plusMinutes(capped.toLong())
        return ParseResult.Ok(
            ParsedScheduleSpec(
                scheduleType = ScheduleType.INTERVAL,
                hour = firstRun.hour,
                minute = firstRun.minute,
                intervalMinutes = capped,
                displayLabel = ScheduledTaskScheduleMath.formatInterval(capped),
                remainingPrompt = remainingPrompt
            )
        )
    }

    private fun buildRelativeOnceResult(totalSeconds: Long, nowZdt: ZonedDateTime, remainingPrompt: String): ParseResult {
        if (totalSeconds < 30L) {
            return ParseResult.Unrecognized("Delay must be at least 1 minute.")
        }
        val target = nowZdt.plusSeconds(totalSeconds)
        return ParseResult.Ok(
            ParsedScheduleSpec(
                scheduleType = ScheduleType.ONCE,
                hour = target.hour,
                minute = target.minute,
                onceAtMs = target.toInstant().toEpochMilli(),
                displayLabel = "Once · ${target.format(DATE_TIME_FMT)}",
                remainingPrompt = remainingPrompt
            )
        )
    }

    private fun parseNumberWord(token: String): Double? {
        val clean = token.trim().lowercase(Locale.ROOT)
        return when (clean) {
            "ek", "one", "a", "an" -> 1.0
            "aadha", "aadhe", "half" -> 0.5
            else -> clean.toDoubleOrNull()
        }
    }

    private fun isHourUnit(unit: String): Boolean =
        unit.startsWith("hour") || unit.startsWith("hr") || unit == "h" || unit.startsWith("ghant")

    private fun isDayUnit(unit: String): Boolean =
        unit.startsWith("day") || unit == "d" || unit == "din"

    private fun unitToSeconds(qty: Double, unit: String): Long = when {
        isDayUnit(unit) -> (qty * 86_400.0).toLong()
        isHourUnit(unit) -> (qty * 3_600.0).toLong()
        else -> (qty * 60.0).toLong()
    }

    private fun dayTokenToBit(token: String): Int {
        val t = token.lowercase(Locale.ROOT)
        return when {
            t.startsWith("mon") || t.startsWith("som") -> DaysOfWeek.MON
            t.startsWith("tue") || t.startsWith("mangal") -> DaysOfWeek.TUE
            t.startsWith("wed") || t.startsWith("budh") -> DaysOfWeek.WED
            t.startsWith("thu") || t.startsWith("guru") || t.startsWith("veer") -> DaysOfWeek.THU
            t.startsWith("fri") || t.startsWith("shukr") -> DaysOfWeek.FRI
            t.startsWith("sat") || t.startsWith("shani") -> DaysOfWeek.SAT
            t.startsWith("sun") || t.startsWith("ravi") || t.startsWith("itw") || t.startsWith("itv") -> DaysOfWeek.SUN
            else -> 0
        }
    }

    private fun formatTime(hour: Int, minute: Int, zoneId: ZoneId): String =
        ZonedDateTime.now(zoneId).toLocalDate().atTime(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
            .atZone(zoneId).format(TIME_FMT)

    private fun stripMatch(raw: String, range: IntRange): String =
        stripRanges(raw, listOf(range), removeConnectors = false)

    private fun stripRanges(raw: String, ranges: List<IntRange>, removeConnectors: Boolean): String {
        val chars = raw.toCharArray()
        for (range in ranges) {
            val start = range.first.coerceIn(0, chars.size)
            val end = (range.last + 1).coerceIn(start, chars.size)
            for (i in start until end) chars[i] = ' '
        }
        var cleaned = String(chars).replace(Regex("\\s+"), " ").trim()
        if (removeConnectors) {
            cleaned = cleaned
                .replace(Regex("^(?:(?:every|on|at|and|aur|har|ko|,|:|-|–)+\\s+)+", RegexOption.IGNORE_CASE), "")
                .replace(Regex("(?:\\s+(?:every|on|at|and|aur|har|ko|,|:|-|–)+)+$", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\b(?:and|aur)\\s*$", RegexOption.IGNORE_CASE), "")
                .replace(Regex("^\\s*(?:and|aur)\\b", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+"), " ")
                .trim(' ', ',', '.', ';', ':', '-', '–')
        } else {
            cleaned = cleaned.trim(' ', ',', '.', ';', ':', '-', '–')
        }
        return cleaned
    }
}
