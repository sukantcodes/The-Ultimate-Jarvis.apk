package com.jarvis.assistant.provider

import org.junit.Assert.*
import org.junit.Test

class SteeringBoxTest {
    @Test fun a_waiting_message_keeps_the_task_open_until_it_is_read() {
        val box = SteeringBox()
        assertTrue(box.offer("  use blue  "))
        assertFalse(box.closeIfEmpty())
        assertEquals(listOf("use blue"), box.drain())
        assertTrue(box.closeIfEmpty())
        assertFalse(box.offer("too late"))
    }
}
