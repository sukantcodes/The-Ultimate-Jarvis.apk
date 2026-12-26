package com.jarvis.assistant.scheduled

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class NaturalScheduleParserTest {

    private val istZone: ZoneId = ZoneId.of("Asia/Kolkata")
    // Fixed reference: Friday, 2026-12-25 14:00:00 IST
    private val baseZdt: ZonedDateTime = ZonedDateTime.of(2026, 12, 25, 14, 0, 0, 0, istZone)
    private val baseMs: Long = baseZdt.toInstant().toEpochMilli()

    private fun parseOk(input: String, nowMs: Long = baseMs, zone: ZoneId = istZone): ParsedScheduleSpec {
        val result = NaturalScheduleParser.parse(input, nowMs, zone)
        assertTrue("Expected Ok for '$input' but got $result", result is ParseResult.Ok)
        return (result as ParseResult.Ok).spec
    }

    @Test
    fun parsesRelativeEnglishAndHinglish() {
        val enMins = parseOk("in 20 minutes drink water")
        assertEquals(ScheduleType.ONCE, enMins.scheduleType)
        assertEquals(baseZdt.plusMinutes(20).toInstant().toEpochMilli(), enMins.onceAtMs)
        assertEquals("drink water", enMins.remainingPrompt)

        val hiMins = parseOk("20 minute baad chai peena")
        assertEquals(ScheduleType.ONCE, hiMins.scheduleType)
        assertEquals(baseZdt.plusMinutes(20).toInstant().toEpochMilli(), hiMins.onceAtMs)
        assertEquals("chai peena", hiMins.remainingPrompt)

        val enHours = parseOk("in 2 hours check build")
        assertEquals(ScheduleType.ONCE, enHours.scheduleType)
        assertEquals(baseZdt.plusHours(2).toInstant().toEpochMilli(), enHours.onceAtMs)
        assertEquals("check build", enHours.remainingPrompt)

        val halfHour = parseOk("aadhe ghante baad")
        assertEquals(ScheduleType.ONCE, halfHour.scheduleType)
        assertEquals(baseZdt.plusMinutes(30).toInstant().toEpochMilli(), halfHour.onceAtMs)
    }

    @Test
    fun parsesIntervalsEnglishAndHinglish() {
        val m30 = parseOk("every 30 minutes")
        assertEquals(ScheduleType.INTERVAL, m30.scheduleType)
        assertEquals(30, m30.intervalMinutes)

        val h2 = parseOk("every 2 hours")
        assertEquals(ScheduleType.INTERVAL, h2.scheduleType)
        assertEquals(120, h2.intervalMinutes)

        val hi2 = parseOk("har 2 ghante paani piyo")
        assertEquals(ScheduleType.INTERVAL, hi2.scheduleType)
        assertEquals(120, hi2.intervalMinutes)
        assertEquals("paani piyo", hi2.remainingPrompt)

        val hourly = parseOk("hourly")
        assertEquals(ScheduleType.INTERVAL, hourly.scheduleType)
        assertEquals(60, hourly.intervalMinutes)

        val compound = parseOk("every 1 hour 30 minutes")
        assertEquals(ScheduleType.INTERVAL, compound.scheduleType)
        assertEquals(90, compound.intervalMinutes)
    }

    @Test
    fun rejectsTooShortInterval() {
        val res = NaturalScheduleParser.parse("every 5 minutes", baseMs, istZone)
        assertTrue("Expected Unrecognized for <15m interval, got $res", res is ParseResult.Unrecognized)
    }

    @Test
    fun parsesDailyEnglishAndHinglish() {
        val d1 = parseOk("daily at 8 am")
        assertEquals(ScheduleType.DAILY, d1.scheduleType)
        assertEquals(8, d1.hour)
        assertEquals(0, d1.minute)

        val d2 = parseOk("every day at 9:30 pm check emails")
        assertEquals(ScheduleType.DAILY, d2.scheduleType)
        assertEquals(21, d2.hour)
        assertEquals(30, d2.minute)
        assertEquals("check emails", d2.remainingPrompt)

        val d3 = parseOk("har roz subah 7 baje")
        assertEquals(ScheduleType.DAILY, d3.scheduleType)
        assertEquals(7, d3.hour)
        assertEquals(0, d3.minute)

        val d4 = parseOk("roz raat 10 baje journal likho")
        assertEquals(ScheduleType.DAILY, d4.scheduleType)
        assertEquals(22, d4.hour)
        assertEquals(0, d4.minute)
        assertEquals("journal likho", d4.remainingPrompt)

        val d5 = parseOk("every morning at 8")
        assertEquals(ScheduleType.DAILY, d5.scheduleType)
        assertEquals(8, d5.hour)
        assertEquals(0, d5.minute)
    }

    @Test
    fun parsesWeeklyAndWeekdaysAndWeekends() {
        val w1 = parseOk("every monday and friday at 7:30")
        assertEquals(ScheduleType.WEEKLY, w1.scheduleType)
        assertEquals(DaysOfWeek.MON or DaysOfWeek.FRI, w1.daysOfWeekMask)
        assertEquals(7, w1.hour)
        assertEquals(30, w1.minute)

        val w2 = parseOk("weekdays at 9 am standup")
        assertEquals(ScheduleType.WEEKLY, w2.scheduleType)
        assertEquals(DaysOfWeek.WEEKDAYS, w2.daysOfWeekMask)
        assertEquals(9, w2.hour)
        assertEquals(0, w2.minute)
        assertEquals("standup", w2.remainingPrompt)

        val w3 = parseOk("weekends at 10:30 am")
        assertEquals(ScheduleType.WEEKLY, w3.scheduleType)
        assertEquals(DaysOfWeek.WEEKENDS, w3.daysOfWeekMask)
        assertEquals(10, w3.hour)
        assertEquals(30, w3.minute)

        val w4 = parseOk("har somwar aur shukrawar subah 8 baje")
        assertEquals(ScheduleType.WEEKLY, w4.scheduleType)
        assertEquals(DaysOfWeek.MON or DaysOfWeek.FRI, w4.daysOfWeekMask)
        assertEquals(8, w4.hour)
    }

    @Test
    fun parsesTodayAndTomorrowEnglishAndHinglish() {
        val t1 = parseOk("tomorrow at 9 am")
        assertEquals(ScheduleType.ONCE, t1.scheduleType)
        val t1Zdt = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(t1.onceAtMs!!), istZone)
        assertEquals(26, t1Zdt.dayOfMonth)
        assertEquals(9, t1Zdt.hour)
        assertEquals(0, t1Zdt.minute)

        val t2 = parseOk("kal subah 10 baje call mom")
        assertEquals(ScheduleType.ONCE, t2.scheduleType)
        val t2Zdt = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(t2.onceAtMs!!), istZone)
        assertEquals(26, t2Zdt.dayOfMonth)
        assertEquals(10, t2Zdt.hour)
        assertEquals("call mom", t2.remainingPrompt)

        val t3 = parseOk("today at 6 pm")
        assertEquals(ScheduleType.ONCE, t3.scheduleType)
        val t3Zdt = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(t3.onceAtMs!!), istZone)
        assertEquals(25, t3Zdt.dayOfMonth)
        assertEquals(18, t3Zdt.hour)

        val t4 = parseOk("aaj shaam 6 baje")
        assertEquals(ScheduleType.ONCE, t4.scheduleType)
        val t4Zdt = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(t4.onceAtMs!!), istZone)
        assertEquals(25, t4Zdt.dayOfMonth)
        assertEquals(18, t4Zdt.hour)

        val pastToday = NaturalScheduleParser.parse("today at 9 am", baseMs, istZone)
        assertTrue("Expected Unrecognized for past time today, got $pastToday", pastToday is ParseResult.Unrecognized)
    }

    @Test
    fun parsesIsoDatetimeAndExplicit24HourTime() {
        val isoOffset = parseOk("2026-12-27T11:15:00+05:30")
        assertEquals(ScheduleType.ONCE, isoOffset.scheduleType)
        assertEquals(11, isoOffset.hour)
        assertEquals(15, isoOffset.minute)
        assertNotNull(isoOffset.onceAtMs)

        val isoLocal = parseOk("2026-12-28 08:45 sync notes")
        assertEquals(ScheduleType.ONCE, isoLocal.scheduleType)
        assertEquals(8, isoLocal.hour)
        assertEquals(45, isoLocal.minute)
        assertEquals("sync notes", isoLocal.remainingPrompt)

        val t24 = parseOk("18:45")
        assertEquals(ScheduleType.ONCE, t24.scheduleType)
        assertEquals(18, t24.hour)
        assertEquals(45, t24.minute)
    }

    @Test
    fun returnsNeedsClarificationForAmbiguousTimes() {
        val r1 = NaturalScheduleParser.parse("at 8", baseMs, istZone)
        assertTrue("Expected NeedsClarification for 'at 8', got $r1", r1 is ParseResult.NeedsClarification)

        val r2 = NaturalScheduleParser.parse("daily at 8", baseMs, istZone)
        assertTrue("Expected NeedsClarification for 'daily at 8', got $r2", r2 is ParseResult.NeedsClarification)

        val r3 = NaturalScheduleParser.parse("tomorrow at 9", baseMs, istZone)
        assertTrue("Expected NeedsClarification for 'tomorrow at 9', got $r3", r3 is ParseResult.NeedsClarification)

        val r4 = NaturalScheduleParser.parse("8", baseMs, istZone)
        assertTrue("Expected NeedsClarification for '8', got $r4", r4 is ParseResult.NeedsClarification)

        val r5 = NaturalScheduleParser.parse("kal 10 baje", baseMs, istZone)
        assertTrue("Expected NeedsClarification for 'kal 10 baje', got $r5", r5 is ParseResult.NeedsClarification)
    }

    @Test
    fun returnsUnrecognizedForGarbageOrEmpty() {
        assertTrue(NaturalScheduleParser.parse("", baseMs, istZone) is ParseResult.Unrecognized)
        assertTrue(NaturalScheduleParser.parse("maybe sometime soon", baseMs, istZone) is ParseResult.Unrecognized)
    }

    @org.junit.Test
    fun dopaharElevenIsBeforeNoon() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val now = java.time.ZonedDateTime.of(2026, 12, 25, 6, 0, 0, 0, zone).toInstant().toEpochMilli()
        for ((phrase, hour) in listOf("har din dopahar 11 baje" to 11, "har din dopahar 2 baje" to 14, "har din dopahar 12 baje" to 12)) {
            val parsed = NaturalScheduleParser.parse(phrase, now, zone) as ParseResult.Ok
            org.junit.Assert.assertEquals(phrase, hour, parsed.spec.hour)
        }
    }
}
