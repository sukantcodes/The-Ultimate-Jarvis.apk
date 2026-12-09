package com.jarvis.assistant.ui.studyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyBoardStateTest {

    // ----- lesson keys -----

    @Test
    fun sessionIdWinsOverTopic() {
        assertEquals("s:abc-123", StudyBoardState.lessonKey("abc-123", "Photosynthesis"))
    }

    @Test
    fun topicKeyIsCaseAndWhitespaceInsensitive() {
        val a = StudyBoardState.lessonKey(null, "  Newton's   Laws ")
        val b = StudyBoardState.lessonKey("", "newton's laws")
        assertEquals(a, b)
        assertTrue(StudyBoardState.isValidKey(a))
    }

    @Test
    fun noIdentityGivesNullKey() {
        assertNull(StudyBoardState.lessonKey(null, null))
        assertNull(StudyBoardState.lessonKey("   ", "  "))
        assertNull(StudyBoardState.lessonKey(";=,", null))
    }

    @Test
    fun sessionIdIsSanitisedSoItCannotBreakTheEncoding() {
        val key = StudyBoardState.lessonKey("a;b=c,d", null)
        assertEquals("s:abcd", key)
    }

    // ----- bookmarks -----

    @Test
    fun bookmarksAreIsolatedPerLesson() {
        val k1 = StudyBoardState.lessonKey("lesson1", null)
        val k2 = StudyBoardState.lessonKey("lesson2", null)
        var raw = StudyBoardState.withBookmarks("", k1, setOf(2, 5))
        raw = StudyBoardState.withBookmarks(raw, k2, setOf(0))
        assertEquals(setOf(2, 5), StudyBoardState.bookmarksFor(raw, k1))
        assertEquals(setOf(0), StudyBoardState.bookmarksFor(raw, k2))
        assertTrue(StudyBoardState.bookmarksFor(raw, StudyBoardState.lessonKey("lesson3", null)).isEmpty())
    }

    @Test
    fun roundTripIsStable() {
        val k = StudyBoardState.lessonKey("x", null)
        val raw = StudyBoardState.withBookmarks("", k, setOf(9, 1, 4))
        assertEquals("s:x=1,4,9", raw)
        assertEquals(raw, StudyBoardState.encode(StudyBoardState.decode(raw)))
    }

    @Test
    fun emptySetRemovesLesson() {
        val k = StudyBoardState.lessonKey("x", null)
        val raw = StudyBoardState.withBookmarks("", k, setOf(1))
        assertEquals("", StudyBoardState.withBookmarks(raw, k, emptySet()))
    }

    @Test
    fun nullKeyNeverWrites() {
        val k = StudyBoardState.lessonKey("x", null)
        val raw = StudyBoardState.withBookmarks("", k, setOf(1))
        assertEquals(raw, StudyBoardState.withBookmarks(raw, null, setOf(3)))
        assertTrue(StudyBoardState.bookmarksFor(raw, null).isEmpty())
    }

    @Test
    fun corruptOrLegacyInputDecodesToEmptyWithoutThrowing() {
        assertTrue(StudyBoardState.decode("[1,2,3]").isEmpty())
        assertTrue(StudyBoardState.decode("{\"a\":1}").isEmpty())
        assertTrue(StudyBoardState.decode(";;=;bad=1;s:=2").isEmpty())
        val partly = StudyBoardState.decode("s:ok=1,x,-3,2;junk")
        assertEquals(setOf(1, 2), partly["s:ok"])
        assertEquals(1, partly.size)
    }

    @Test
    fun leastRecentlyWrittenLessonIsEvicted() {
        var raw = ""
        for (i in 0..StudyBoardState.MAX_LESSONS) {
            raw = StudyBoardState.withBookmarks(raw, "s:l$i", setOf(i))
        }
        val map = StudyBoardState.decode(raw)
        assertEquals(StudyBoardState.MAX_LESSONS, map.size)
        assertFalse(map.containsKey("s:l0"))
        assertTrue(map.containsKey("s:l${StudyBoardState.MAX_LESSONS}"))
    }

    @Test
    fun rewritingALessonRefreshesItsRecency() {
        var raw = ""
        for (i in 0 until StudyBoardState.MAX_LESSONS) {
            raw = StudyBoardState.withBookmarks(raw, "s:l$i", setOf(i))
        }
        raw = StudyBoardState.withBookmarks(raw, "s:l0", setOf(7)) // touch oldest
        raw = StudyBoardState.withBookmarks(raw, "s:new", setOf(1)) // forces one eviction
        val map = StudyBoardState.decode(raw)
        assertTrue(map.containsKey("s:l0"))
        assertFalse(map.containsKey("s:l1"))
    }

    @Test
    fun perLessonBookmarkCountIsCapped() {
        val raw = StudyBoardState.withBookmarks("", "s:big", (0 until 500).toSet())
        assertEquals(StudyBoardState.MAX_BOOKMARKS_PER_LESSON, StudyBoardState.bookmarksFor(raw, "s:big").size)
    }

    // ----- grid -----

    @Test
    fun gridSpecsAreOrderedByIntensity() {
        val off = StudyBoardState.gridSpec(StudyPrefs.GRID_OFF)
        val subtle = StudyBoardState.gridSpec(StudyPrefs.GRID_SUBTLE)
        val normal = StudyBoardState.gridSpec(StudyPrefs.GRID_NORMAL)
        val bold = StudyBoardState.gridSpec(StudyPrefs.GRID_BOLD)
        assertFalse(off.visible)
        assertTrue(subtle.alpha < normal.alpha && normal.alpha < bold.alpha)
        assertTrue(subtle.spacing > normal.spacing && normal.spacing > bold.spacing)
    }

    @Test
    fun unknownGridFallsBackToNormal() {
        assertEquals(StudyBoardState.gridSpec(StudyPrefs.GRID_NORMAL), StudyBoardState.gridSpec("weird"))
        assertEquals(StudyBoardState.gridSpec(StudyPrefs.GRID_NORMAL), StudyBoardState.gridSpec(null))
    }

    @Test
    fun gridCycleVisitsEveryDensityOnce() {
        val seen = mutableListOf<String>()
        var d = StudyPrefs.GRID_OFF
        repeat(4) { d = StudyBoardState.nextGridDensity(d); seen += d }
        assertEquals(listOf(StudyPrefs.GRID_SUBTLE, StudyPrefs.GRID_NORMAL, StudyPrefs.GRID_BOLD, StudyPrefs.GRID_OFF), seen)
        assertNotEquals("", StudyBoardState.gridLabel("weird"))
    }

    // ----- zoom -----

    @Test
    fun restoredZoomClampsToBoardRange() {
        assertEquals(1f, StudyBoardState.restoredZoom(Float.NaN, 0.5f), 0f)
        assertEquals(1f, StudyBoardState.restoredZoom(-2f, 0.5f), 0f)
        assertEquals(0.5f, StudyBoardState.restoredZoom(0.25f, 0.5f), 0f)
        assertEquals(1f, StudyBoardState.restoredZoom(0.25f, 1.7f), 0f) // fit-all > 1 never raises the floor past 1
        assertEquals(StudyBoardView.MAX_ZOOM, StudyBoardState.restoredZoom(99f, 0.5f), 0f)
        assertEquals(2f, StudyBoardState.restoredZoom(2f, 0.5f), 0f)
    }
}
