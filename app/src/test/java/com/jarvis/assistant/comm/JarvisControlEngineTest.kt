package com.jarvis.assistant.comm

import com.jarvis.assistant.comm.control.JarvisControlEngine
import com.jarvis.assistant.tools.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class JarvisControlEngineTest {

    @Before
    fun reset() {
        JarvisControlEngine.clearForTests()
    }

    @Test
    fun tracksLifecycleTransitionsAndDuration() {
        JarvisControlEngine.onActionStart("a1", "phone_dnd_mode", "voice", "Set DND", JarvisControlEngine.ActionStatus.STARTED, startedAtMs = 100L)
        assertEquals(JarvisControlEngine.ActionStatus.STARTED, JarvisControlEngine.latestFor("a1")?.status)

        JarvisControlEngine.onActionFinish("a1", "phone_dnd_mode", "voice", "Set DND", ToolResult.Ok("ok"), startedAtMs = 100L, finishedAtMs = 350L)
        val rec = JarvisControlEngine.latestFor("a1")!!
        assertEquals(JarvisControlEngine.ActionStatus.COMPLETED, rec.status)
        assertEquals("ok", rec.resultPreview)
        assertNull(rec.error)
        assertEquals(250L, rec.durationMs)
    }

    @Test
    fun classifiesErrorsAndCancellationsAccurately() {
        JarvisControlEngine.onActionFinish("e1", "phone_location_last", "chat", "Location", ToolResult.Error("Permission denied"), startedAtMs = 10L, finishedAtMs = 20L)
        assertEquals(JarvisControlEngine.ActionStatus.FAILED, JarvisControlEngine.latestFor("e1")?.status)
        assertEquals("Permission denied", JarvisControlEngine.latestFor("e1")?.error)

        JarvisControlEngine.onActionFinish("c1", "shell_exec", "agent", "Build", ToolResult.Denied("Stopped before completion."), startedAtMs = 10L, finishedAtMs = 30L)
        assertEquals(JarvisControlEngine.ActionStatus.CANCELLED, JarvisControlEngine.latestFor("c1")?.status)
    }

    @Test
    fun ringBufferStaysBounded() {
        for (i in 0 until JarvisControlEngine.MAX_HISTORY + 15) {
            JarvisControlEngine.onActionFinish("id_$i", "phone_device_status", "test", "s", ToolResult.Ok("ok"), startedAtMs = i.toLong(), finishedAtMs = i + 1L)
        }
        assertEquals(JarvisControlEngine.MAX_HISTORY, JarvisControlEngine.history.value.size)
        assertTrue(JarvisControlEngine.latestFor("id_0") == null)
        assertTrue(JarvisControlEngine.latestFor("id_${JarvisControlEngine.MAX_HISTORY + 14}") != null)
    }
}
