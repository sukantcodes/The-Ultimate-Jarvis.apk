package com.jarvis.assistant.clock

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Persistent controller for the Jarvis Clock Suite's live functions:
 * countdown timer (with background AlarmManager trigger), precision stopwatch + laps,
 * and curated world clock zones.
 */
object ClockTimerManager {

    private const val PREFS = "jarvis_clock_suite"
    const val CHANNEL_TIMER = "jarvis_clock_timer"
    const val NOTIF_ID_TIMER = 7301
    const val ACTION_TIMER_FIRED = "com.jarvis.assistant.clock.ACTION_TIMER_FIRED"
    const val ACTION_TIMER_DISMISS = "com.jarvis.assistant.clock.ACTION_TIMER_DISMISS"
    const val EXTRA_LABEL = "timer_label"

    // Timer keys
    private const val KEY_TIMER_TOTAL_MS = "t_total_ms"
    private const val KEY_TIMER_REMAINING_MS = "t_rem_ms"
    private const val KEY_TIMER_END_ELAPSED = "t_end_elap"
    private const val KEY_TIMER_RUNNING = "t_running"
    private const val KEY_TIMER_LABEL = "t_label"

    // Stopwatch keys
    private const val KEY_SW_RUNNING = "sw_running"
    private const val KEY_SW_BASE_ELAPSED = "sw_base_elap"
    private const val KEY_SW_ACCUM_MS = "sw_accum_ms"
    private const val KEY_SW_LAPS = "sw_laps"

    // World clock keys
    private const val KEY_WORLD_ZONES = "world_zones"

    data class StopwatchLap(val index: Int, val lapMs: Long, val totalMs: Long)

    data class WorldZoneInfo(
        val zoneId: String,
        val city: String,
        val offsetBadge: String
    )

    val AVAILABLE_ZONES: List<WorldZoneInfo> = listOf(
        WorldZoneInfo("Asia/Kolkata", "Kolkata", "IST"),
        WorldZoneInfo("UTC", "UTC", "GMT+0"),
        WorldZoneInfo("America/New_York", "New York", "EST/EDT"),
        WorldZoneInfo("Europe/London", "London", "GMT/BST"),
        WorldZoneInfo("Asia/Tokyo", "Tokyo", "JST"),
        WorldZoneInfo("Asia/Dubai", "Dubai", "GST"),
        WorldZoneInfo("Asia/Singapore", "Singapore", "SGT"),
        WorldZoneInfo("Europe/Paris", "Paris", "CET"),
        WorldZoneInfo("Australia/Sydney", "Sydney", "AEST"),
        WorldZoneInfo("America/Los_Angeles", "San Francisco", "PST/PDT"),
        WorldZoneInfo("America/Toronto", "Toronto", "EST/EDT"),
        WorldZoneInfo("Europe/Berlin", "Berlin", "CET")
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ── Countdown Timer ──────────────────────────────────────────────────────────────────────────

    fun ensureTimerChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_TIMER) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_TIMER,
                    "Jarvis Countdown Timers",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Alerts when a Jarvis countdown timer finishes."
                    enableVibration(true)
                }
            )
        }
    }

    fun isTimerRunning(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getBoolean(KEY_TIMER_RUNNING, false)) return false
        val end = p.getLong(KEY_TIMER_END_ELAPSED, 0L)
        return SystemClock.elapsedRealtime() < end
    }

    fun timerTotalMs(context: Context): Long =
        prefs(context).getLong(KEY_TIMER_TOTAL_MS, 5 * 60_000L).coerceAtLeast(1_000L)

    fun timerLabel(context: Context): String =
        prefs(context).getString(KEY_TIMER_LABEL, null)?.takeIf { it.isNotBlank() } ?: "Focus Timer"

    fun timerRemainingMs(context: Context, nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        val p = prefs(context)
        val running = p.getBoolean(KEY_TIMER_RUNNING, false)
        return if (running) {
            val end = p.getLong(KEY_TIMER_END_ELAPSED, 0L)
            (end - nowElapsedMs).coerceAtLeast(0L)
        } else {
            p.getLong(KEY_TIMER_REMAINING_MS, timerTotalMs(context)).coerceAtLeast(0L)
        }
    }

    fun timerProgress(context: Context): Float {
        val total = timerTotalMs(context).coerceAtLeast(1L)
        val rem = timerRemainingMs(context)
        return (rem.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    }

    fun setTimerPreset(context: Context, seconds: Long, label: String = "Focus Timer") {
        cancelTimerAlarm(context)
        val ms = (seconds * 1000L).coerceIn(1_000L, 24 * 3600_000L)
        prefs(context).edit()
            .putLong(KEY_TIMER_TOTAL_MS, ms)
            .putLong(KEY_TIMER_REMAINING_MS, ms)
            .putBoolean(KEY_TIMER_RUNNING, false)
            .putString(KEY_TIMER_LABEL, label)
            .apply()
    }

    fun startOrResumeTimer(context: Context) {
        val rem = timerRemainingMs(context)
        val startMs = if (rem > 0L) rem else timerTotalMs(context)
        val endElapsed = SystemClock.elapsedRealtime() + startMs
        val endWall = System.currentTimeMillis() + startMs
        prefs(context).edit()
            .putLong(KEY_TIMER_REMAINING_MS, startMs)
            .putLong(KEY_TIMER_END_ELAPSED, endElapsed)
            .putBoolean(KEY_TIMER_RUNNING, true)
            .apply()
        scheduleTimerAlarm(context, endWall, timerLabel(context))
    }

    fun pauseTimer(context: Context) {
        val rem = timerRemainingMs(context)
        cancelTimerAlarm(context)
        prefs(context).edit()
            .putLong(KEY_TIMER_REMAINING_MS, rem)
            .putBoolean(KEY_TIMER_RUNNING, false)
            .apply()
    }

    fun addMinuteToTimer(context: Context) {
        val wasRunning = isTimerRunning(context)
        val currentRem = timerRemainingMs(context)
        val nextRem = (currentRem + 60_000L).coerceAtMost(24 * 3600_000L)
        val nextTotal = maxOf(timerTotalMs(context), nextRem)
        val edit = prefs(context).edit()
            .putLong(KEY_TIMER_TOTAL_MS, nextTotal)
            .putLong(KEY_TIMER_REMAINING_MS, nextRem)
        if (wasRunning) {
            val endElapsed = SystemClock.elapsedRealtime() + nextRem
            val endWall = System.currentTimeMillis() + nextRem
            edit.putLong(KEY_TIMER_END_ELAPSED, endElapsed)
            edit.apply()
            scheduleTimerAlarm(context, endWall, timerLabel(context))
        } else {
            edit.apply()
        }
    }

    fun resetTimer(context: Context) {
        cancelTimerAlarm(context)
        val total = timerTotalMs(context)
        prefs(context).edit()
            .putLong(KEY_TIMER_REMAINING_MS, total)
            .putBoolean(KEY_TIMER_RUNNING, false)
            .apply()
    }

    fun clearCompletedStateIfExpired(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getBoolean(KEY_TIMER_RUNNING, false)) return false
        val end = p.getLong(KEY_TIMER_END_ELAPSED, 0L)
        if (SystemClock.elapsedRealtime() >= end) {
            p.edit()
                .putLong(KEY_TIMER_REMAINING_MS, 0L)
                .putBoolean(KEY_TIMER_RUNNING, false)
                .apply()
            return true
        }
        return false
    }

    private fun scheduleTimerAlarm(context: Context, triggerAtWallMs: Long, label: String) {
        ensureTimerChannel(context)
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = timerPendingIntent(context, label)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtWallMs, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtWallMs, pi)
            }
        }
    }

    fun cancelTimerAlarm(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(timerPendingIntent(context, timerLabel(context)))
    }

    private fun timerPendingIntent(context: Context, label: String): PendingIntent {
        val intent = Intent(context.applicationContext, TimerAlarmReceiver::class.java).apply {
            action = ACTION_TIMER_FIRED
            putExtra(EXTRA_LABEL, label)
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            NOTIF_ID_TIMER,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    // ── Precision Stopwatch ──────────────────────────────────────────────────────────────────────

    fun isStopwatchRunning(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SW_RUNNING, false)

    fun stopwatchElapsedMs(context: Context, nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        val p = prefs(context)
        val accum = p.getLong(KEY_SW_ACCUM_MS, 0L)
        return if (p.getBoolean(KEY_SW_RUNNING, false)) {
            val base = p.getLong(KEY_SW_BASE_ELAPSED, nowElapsedMs)
            (accum + (nowElapsedMs - base)).coerceAtLeast(0L)
        } else {
            accum.coerceAtLeast(0L)
        }
    }

    fun startStopwatch(context: Context) {
        if (isStopwatchRunning(context)) return
        prefs(context).edit()
            .putBoolean(KEY_SW_RUNNING, true)
            .putLong(KEY_SW_BASE_ELAPSED, SystemClock.elapsedRealtime())
            .apply()
    }

    fun pauseStopwatch(context: Context) {
        if (!isStopwatchRunning(context)) return
        val total = stopwatchElapsedMs(context)
        prefs(context).edit()
            .putBoolean(KEY_SW_RUNNING, false)
            .putLong(KEY_SW_ACCUM_MS, total)
            .apply()
    }

    fun resetStopwatch(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_SW_RUNNING, false)
            .putLong(KEY_SW_ACCUM_MS, 0L)
            .putString(KEY_SW_LAPS, "")
            .apply()
    }

    fun recordLap(context: Context): List<StopwatchLap> {
        val total = stopwatchElapsedMs(context)
        val current = stopwatchLaps(context)
        val prevTotal = current.firstOrNull()?.totalMs ?: 0L
        val lapDelta = (total - prevTotal).coerceAtLeast(0L)
        val newEntry = StopwatchLap(current.size + 1, lapDelta, total)
        val updated = listOf(newEntry) + current
        val serialized = updated.take(50).joinToString(";") { "${it.index},${it.lapMs},${it.totalMs}" }
        prefs(context).edit().putString(KEY_SW_LAPS, serialized).apply()
        return updated
    }

    fun stopwatchLaps(context: Context): List<StopwatchLap> {
        val raw = prefs(context).getString(KEY_SW_LAPS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(';').mapNotNull { token ->
            val parts = token.split(',')
            if (parts.size != 3) null else {
                val idx = parts[0].toIntOrNull()
                val lap = parts[1].toLongOrNull()
                val tot = parts[2].toLongOrNull()
                if (idx != null && lap != null && tot != null) StopwatchLap(idx, lap, tot) else null
            }
        }
    }

    // ── World Clocks ─────────────────────────────────────────────────────────────────────────────

    fun selectedWorldZones(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_WORLD_ZONES, null)
        if (raw.isNullOrBlank()) {
            return listOf("America/New_York", "Europe/London", "Asia/Tokyo")
        }
        return raw.split('|').filter { it.isNotBlank() }.distinct()
    }

    fun addWorldZone(context: Context, zoneId: String) {
        val cur = selectedWorldZones(context).toMutableList()
        if (zoneId !in cur) {
            cur += zoneId
            prefs(context).edit().putString(KEY_WORLD_ZONES, cur.joinToString("|")).apply()
        }
    }

    fun removeWorldZone(context: Context, zoneId: String) {
        val cur = selectedWorldZones(context).filterNot { it == zoneId }
        prefs(context).edit().putString(KEY_WORLD_ZONES, cur.joinToString("|")).apply()
    }

    fun cityNameFor(zoneId: String): String =
        AVAILABLE_ZONES.firstOrNull { it.zoneId == zoneId }?.city
            ?: zoneId.substringAfterLast('/').replace('_', ' ')

    fun formatWorldRow(
        context: Context,
        zoneId: String,
        settings: ClockSettings,
        nowInstant: Instant = Instant.now()
    ): Pair<String, String> {
        val zone = runCatching { ZoneId.of(zoneId) }.getOrElse { ZoneId.systemDefault() }
        val localZone = ZoneId.systemDefault()
        val remoteNow = ZonedDateTime.ofInstant(nowInstant, zone)
        val localNow = ZonedDateTime.ofInstant(nowInstant, localZone)

        val pattern = if (ClockFormat.is24Hour(context, settings)) "HH:mm" else "h:mm a"
        val timeText = remoteNow.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))

        val diffSec = remoteNow.offset.totalSeconds - localNow.offset.totalSeconds
        val diffAbs = abs(diffSec)
        val hrs = diffAbs / 3600
        val mins = (diffAbs % 3600) / 60
        val offsetLabel = when {
            diffSec == 0 -> "Same time"
            else -> {
                val amt = if (mins == 0) "${hrs}h" else "${hrs}h ${mins}m"
                if (diffSec > 0) "+$amt ahead" else "-$amt behind"
            }
        }
        val dayRel = when {
            remoteNow.toLocalDate().isAfter(localNow.toLocalDate()) -> "Tomorrow"
            remoteNow.toLocalDate().isBefore(localNow.toLocalDate()) -> "Yesterday"
            else -> "Today"
        }
        return timeText to "$dayRel · $offsetLabel"
    }

    // ── Pure Formatting Helpers (Unit Tested) ────────────────────────────────────────────────────

    fun formatDuration(ms: Long): String {
        val totalSec = ((ms + 999L) / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun formatStopwatch(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val totalSec = clamped / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        val cs = (clamped % 1000L) / 10L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d.%02d", h, m, s, cs)
        } else {
            String.format(Locale.US, "%02d:%02d.%02d", m, s, cs)
        }
    }
}
