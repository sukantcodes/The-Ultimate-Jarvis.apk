package com.jarvis.assistant.scheduled

import android.app.NotificationManager
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduledAnnouncementTest {

    @Test
    fun infersAnnounceStyleFromHindiAndEnglishPhrases() {
        assertEquals(AnnounceStyle.ALARM, AnnounceStyle.infer("Subah 6 baje alarm lagao", TaskActionKind.REMINDER))
        assertEquals(AnnounceStyle.ALARM, AnnounceStyle.infer("Wake me up at 7am", TaskActionKind.REMINDER))
        assertEquals(AnnounceStyle.SILENT, AnnounceStyle.infer("Chup-chaap daily news summary bhej dena", TaskActionKind.AI_PROMPT))
        assertEquals(AnnounceStyle.NOTIFICATION_ONLY, AnnounceStyle.infer("Sirf notification dena", TaskActionKind.REMINDER))
        assertEquals(AnnounceStyle.TONE_AND_VOICE, AnnounceStyle.infer("Dawai yaad dilana", TaskActionKind.AI_PROMPT))
        assertEquals(AnnounceStyle.TONE_AND_VOICE, AnnounceStyle.infer("Drink water", TaskActionKind.REMINDER))
        assertEquals(AnnounceStyle.NOTIFICATION_ONLY, AnnounceStyle.infer("Fetch stock briefing", TaskActionKind.AI_PROMPT))
    }

    @Test
    fun buildsWarmShortSpokenAnnouncements() {
        val birthday = ScheduledAnnouncementPlayer.buildSpokenAnnouncement(
            title = "Rohan's Birthday",
            prompt = "Wish Rohan",
            kind = TaskActionKind.REMINDER,
            outputSummary = "",
            userName = "Sukant"
        )
        assertTrue(birthday.contains("Happy Birthday"))
        assertTrue(birthday.contains("Sukant"))

        val med = ScheduledAnnouncementPlayer.buildSpokenAnnouncement(
            title = "Dawai",
            prompt = "Dawai lene",
            kind = TaskActionKind.REMINDER,
            outputSummary = "",
            userName = "Sukant"
        )
        assertEquals("Sukant, Dawai lene ka time ho gaya hai.", med)

        val ai = ScheduledAnnouncementPlayer.buildSpokenAnnouncement(
            title = "Morning Brief",
            prompt = "Summarize news",
            kind = TaskActionKind.AI_PROMPT,
            outputSummary = "Three major tech updates today.",
            userName = "Sukant"
        )
        assertTrue(ai.contains("Morning Brief complete"))
        assertTrue(ai.contains("Three major tech updates today."))
    }

    @Test
    fun respectsSilentAndDndModes() {
        assertFalse(
            ScheduledAnnouncementPlayer.isSilentOrDnd(
                AudioManager.RINGER_MODE_NORMAL,
                NotificationManager.INTERRUPTION_FILTER_ALL
            )
        )
        assertTrue(
            ScheduledAnnouncementPlayer.isSilentOrDnd(
                AudioManager.RINGER_MODE_SILENT,
                NotificationManager.INTERRUPTION_FILTER_ALL
            )
        )
        assertTrue(
            ScheduledAnnouncementPlayer.isSilentOrDnd(
                AudioManager.RINGER_MODE_VIBRATE,
                NotificationManager.INTERRUPTION_FILTER_ALL
            )
        )
        assertTrue(
            ScheduledAnnouncementPlayer.isSilentOrDnd(
                AudioManager.RINGER_MODE_NORMAL,
                NotificationManager.INTERRUPTION_FILTER_PRIORITY
            )
        )
    }
}
