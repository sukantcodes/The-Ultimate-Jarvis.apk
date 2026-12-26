package com.jarvis.assistant.scheduled

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduledTaskScheduleMathTest {

    private val nyZone: ZoneId = ZoneId.of("America/New_York")
    private val istZone: ZoneId = ZoneId.of("Asia/Kolkata")

    @Test
    fun dailyAdvancesToNextDayWhenPassed() {
        val now = ZonedDateTime.of(2026, 12, 25, 10, 0, 0, 0, istZone)
        val task = ScheduledTaskEntity(
            title = "Morning",
            prompt = "Check tasks",
            scheduleType = ScheduleType.DAILY.name,
            hour = 9,
            minute = 30,
            timeZoneId = istZone.id
        )
        val next = ScheduledTaskScheduleMath.computeNextRunAtMs(task, now.toInstant().toEpochMilli())!!
        val nextZdt = Instant.ofEpochMilli(next).atZone(istZone)
        assertEquals(26, nextZdt.dayOfMonth)
        assertEquals(9, nextZdt.hour)
        assertEquals(30, nextZdt.minute)
    }

    @Test
    fun dailyRunsSameDayWhenBeforeTarget() {
        val now = ZonedDateTime.of(2026, 12, 25, 8, 59, 0, 0, istZone)
        val task = ScheduledTaskEntity(
            title = "Morning",
            prompt = "Check tasks",
            scheduleType = ScheduleType.DAILY.name,
            hour = 9,
            minute = 0,
            timeZoneId = istZone.id
        )
        val next = ScheduledTaskScheduleMath.computeNextRunAtMs(task, now.toInstant().toEpochMilli())!!
        val nextZdt = Instant.ofEpochMilli(next).atZone(istZone)
        assertEquals(25, nextZdt.dayOfMonth)
        assertEquals(9, nextZdt.hour)
        assertEquals(0, nextZdt.minute)
    }

    @Test
    fun dailyPreservesWallClockAcrossSpringForwardDst() {
        // US DST spring forward: 2026-03-08 02:00 jumps to 03:00 in America/New_York
        val beforeDst = ZonedDateTime.of(2026, 3, 7, 10, 0, 0, 0, nyZone)
        val task = ScheduledTaskEntity(
            title = "Briefing",
            prompt = "Summary",
            scheduleType = ScheduleType.DAILY.name,
            hour = 9,
            minute = 0,
            timeZoneId = nyZone.id
        )
        val next = ScheduledTaskScheduleMath.computeNextRunAtMs(task, beforeDst.toInstant().toEpochMilli())!!
        val nextZdt = Instant.ofEpochMilli(next).atZone(nyZone)
        assertEquals(8, nextZdt.dayOfMonth)
        assertEquals(9, nextZdt.hour)
        assertEquals(0, nextZdt.minute)
        // Elapsed wall time is 23h instead of 24h across spring-forward night!
        val mar7At9 = ZonedDateTime.of(2026, 3, 7, 9, 0, 0, 0, nyZone).toInstant().toEpochMilli()
        assertEquals(23L * 3600_000L, next - mar7At9)
    }

    @Test
    fun dailyPreservesWallClockAcrossFallBackDst() {
        // US DST fall back: 2026-11-01 02:00 repeats 01:00 in America/New_York
        val beforeFallBack = ZonedDateTime.of(2026, 10, 31, 10, 0, 0, 0, nyZone)
        val task = ScheduledTaskEntity(
            title = "Briefing",
            prompt = "Summary",
            scheduleType = ScheduleType.DAILY.name,
            hour = 9,
            minute = 0,
            timeZoneId = nyZone.id
        )
        val next = ScheduledTaskScheduleMath.computeNextRunAtMs(task, beforeFallBack.toInstant().toEpochMilli())!!
        val nextZdt = Instant.ofEpochMilli(next).atZone(nyZone)
        assertEquals(1, nextZdt.dayOfMonth)
        assertEquals(9, nextZdt.hour)
        assertEquals(0, nextZdt.minute)
        // Elapsed time from Oct 31 09:00 EDT to Nov 1 09:00 EST is 25h.
        val oct31At9 = ZonedDateTime.of(2026, 10, 31, 9, 0, 0, 0, nyZone).toInstant().toEpochMilli()
        assertEquals(25L * 3600_000L, next - oct31At9)
    }

    @Test
    fun weeklySkipsUnselectedDaysAndWrapsAroundWeek() {
        // 2026-12-25 is Friday
        val fridayNoon = ZonedDateTime.of(2026, 12, 25, 12, 0, 0, 0, istZone)
        val task = ScheduledTaskEntity(
            title = "Mon+Fri",
            prompt = "Report",
            scheduleType = ScheduleType.WEEKLY.name,
            hour = 9,
            minute = 0,
            daysOfWeekMask = DaysOfWeek.MON or DaysOfWeek.FRI,
            timeZoneId = istZone.id
        )
        val next = ScheduledTaskScheduleMath.computeNextRunAtMs(task, fridayNoon.toInstant().toEpochMilli())!!
        val nextZdt = Instant.ofEpochMilli(next).atZone(istZone)
        assertEquals(DayOfWeek.MONDAY, nextZdt.dayOfWeek)
        assertEquals(28, nextZdt.dayOfMonth)
        assertEquals(9, nextZdt.hour)

        val emptyMask = task.copy(daysOfWeekMask = 0)
        assertNull(ScheduledTaskScheduleMath.computeNextRunAtMs(emptyMask, fridayNoon.toInstant().toEpochMilli()))
    }

    @Test
    fun intervalStepsStrictlyForwardWithoutDrift() {
        val anchor = ZonedDateTime.of(2026, 12, 25, 10, 0, 0, 0, istZone).toInstant().toEpochMilli()
        val task = ScheduledTaskEntity(
            title = "Hydrate",
            prompt = "Water",
            scheduleType = ScheduleType.INTERVAL.name,
            intervalMinutes = 30,
            anchorAtMs = anchor,
            timeZoneId = istZone.id
        )
        // At 10:12, next run should be 10:30 (not 10:42).
        val at1012 = anchor + 12L * 60_000L
        assertEquals(anchor + 30L * 60_000L, ScheduledTaskScheduleMath.computeNextRunAtMs(task, at1012))

        // Exactly at 10:30, next run must advance to 11:00.
        val at1030 = anchor + 30L * 60_000L
        assertEquals(anchor + 60L * 60_000L, ScheduledTaskScheduleMath.computeNextRunAtMs(task, at1030))

        // After 5h offline (15:05), skips missed backlog and lands cleanly on 15:30.
        val at1505 = anchor + (5L * 60L + 5L) * 60_000L
        assertEquals(anchor + (5L * 60L + 30L) * 60_000L, ScheduledTaskScheduleMath.computeNextRunAtMs(task, at1505))
    }

    @Test
    fun onceAndDisabledAndCompletedReturnNullappropriately() {
        val now = ZonedDateTime.of(2026, 12, 25, 10, 0, 0, 0, istZone).toInstant().toEpochMilli()
        val futureOnce = ScheduledTaskEntity(
            title = "Once",
            prompt = "Ping",
            scheduleType = ScheduleType.ONCE.name,
            onceAtMs = now + 600_000L
        )
        assertNotNull(ScheduledTaskScheduleMath.computeNextRunAtMs(futureOnce, now))
        assertNull(ScheduledTaskScheduleMath.computeNextRunAtMs(futureOnce.copy(enabled = false), now))
        assertNull(ScheduledTaskScheduleMath.computeNextRunAtMs(futureOnce.copy(completed = true), now))
        assertNull(ScheduledTaskScheduleMath.computeNextRunAtMs(futureOnce.copy(onceAtMs = now - 1_000L), now))
    }

    @Test
    fun slotKeysAreStablePerSlotAndDistinctAcrossSlots() {
        val anchor = ZonedDateTime.of(2026, 12, 25, 9, 0, 0, 0, istZone).toInstant().toEpochMilli()
        val daily = ScheduledTaskEntity(
            title = "Daily",
            prompt = "Check",
            scheduleType = ScheduleType.DAILY.name,
            hour = 9,
            minute = 0,
            timeZoneId = istZone.id
        )
        val sameSlotA = ScheduledTaskScheduleMath.slotKeyFor(daily, anchor)
        val sameSlotB = ScheduledTaskScheduleMath.slotKeyFor(daily, anchor + 15L * 60_000L)
        val nextDaySlot = ScheduledTaskScheduleMath.slotKeyFor(daily, anchor + 24L * 3600_000L)
        assertEquals(sameSlotA, sameSlotB)
        assertNotEquals(sameSlotA, nextDaySlot)

        val interval = ScheduledTaskEntity(
            title = "Every30m",
            prompt = "Stretch",
            scheduleType = ScheduleType.INTERVAL.name,
            intervalMinutes = 30,
            anchorAtMs = anchor,
            timeZoneId = istZone.id
        )
        val intA = ScheduledTaskScheduleMath.slotKeyFor(interval, anchor + 1_000L)
        val intB = ScheduledTaskScheduleMath.slotKeyFor(interval, anchor + 29L * 60_000L)
        val intNext = ScheduledTaskScheduleMath.slotKeyFor(interval, anchor + 30L * 60_000L)
        assertEquals(intA, intB)
        assertNotEquals(intA, intNext)
    }

    @Test
    fun daysOfWeekHelpersAndFormatting() {
        assertEquals("Weekdays", DaysOfWeek.formatMask(DaysOfWeek.WEEKDAYS))
        assertEquals("Weekends", DaysOfWeek.formatMask(DaysOfWeek.WEEKENDS))
        assertEquals("Every day", DaysOfWeek.formatMask(DaysOfWeek.ALL))
        assertEquals("Mon, Fri", DaysOfWeek.formatMask(DaysOfWeek.MON or DaysOfWeek.FRI))
        assertEquals(DaysOfWeek.MON or DaysOfWeek.WED or DaysOfWeek.FRI, DaysOfWeek.parseMask("mon, wed, fri"))
        assertEquals(DaysOfWeek.WEEKDAYS, DaysOfWeek.parseMask("weekdays"))

        val now = 1_700_000_000_000L
        assertEquals("Due now", ScheduledTaskScheduleMath.formatCountdown(now - 5_000L, now))
        assertEquals("in <1m", ScheduledTaskScheduleMath.formatCountdown(now + 20_000L, now))
        assertEquals("in 1h 42m", ScheduledTaskScheduleMath.formatCountdown(now + (102L * 60_000L), now))
        assertEquals("in 2d 3h", ScheduledTaskScheduleMath.formatCountdown(now + ((51L * 60L) * 60_000L), now))
        assertEquals("Every 1h 30m", ScheduledTaskScheduleMath.formatInterval(90))
        assertEquals("Every 2h", ScheduledTaskScheduleMath.formatInterval(120))
        assertEquals("Every 30m", ScheduledTaskScheduleMath.formatInterval(30))
    }
}
