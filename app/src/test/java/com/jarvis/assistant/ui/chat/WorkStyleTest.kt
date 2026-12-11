package com.jarvis.assistant.ui.chat

import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.provider.WorkActivityStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class WorkStyleTest {
    @Test fun every_chat_mode_has_its_own_work_style() {
        for (mode in ChatWorkMode.values()) assertEquals(mode.key, WorkStyle.of(mode.key).key)
        assertEquals(ChatWorkMode.values().size, WorkStyle.values().size)
    }

    @Test fun unknown_or_missing_mode_falls_back_to_develop() {
        assertEquals(WorkStyle.DEVELOP, WorkStyle.of(null))
        assertEquals(WorkStyle.DEVELOP, WorkStyle.of("nonsense"))
    }

    @Test fun each_mode_words_its_running_and_finished_states_differently() {
        val running = WorkStyle.values().map { it.title(ChecklistPhase.RUNNING) }
        val done = WorkStyle.values().map { it.title(ChecklistPhase.DONE) }
        assertEquals(running.size, running.toSet().size)
        assertEquals(done.size, done.toSet().size)
        assertNotEquals(WorkStyle.ASK.title(ChecklistPhase.RUNNING), WorkStyle.ASK.title(ChecklistPhase.DONE))
    }

    @Test fun a_turn_remembers_the_mode_it_began_in() {
        val store = WorkActivityStore()
        store.begin("a", ChatWorkMode.DEBUG.key)
        store.begin("b")
        assertEquals("debug", store.get("a")?.mode)
        assertEquals("develop", store.get("b")?.mode)
    }
}
