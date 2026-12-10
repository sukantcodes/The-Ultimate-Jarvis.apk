package com.jarvis.assistant.provider

import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolSpec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentToolsReachChatBoxTest {
    private fun spec(name: String, group: String) = ToolSpec(name, "x", listOf(ToolParam("task")), Risk.READ, group)

    private val specs = listOf(
        spec("read_file", "files"), spec("write_file", "files"), spec("todo_write", "tasks"),
        spec("agent_explore", "agent"), spec("agent_review", "agent"), spec("agent_worker", "agent"),
        spec("gmail_send", "gmail"), spec("maps_route", "maps")
    )

    @Test fun develop_mode_always_offers_the_helper_agents() {
        val sel = ToolProfileSelector.select(ChatWorkMode.DEVELOP, "build me a website for my shop", specs)
        val names = sel.allowedToolNames ?: specs.map { it.name }.toSet()
        listOf("agent_explore", "agent_review", "agent_worker", "todo_write").forEach { assertTrue(it, it in names) }
        assertFalse("unrelated domain tools stay out", "gmail_send" in names)
    }

    @Test fun debug_mode_offers_the_read_only_agents_but_not_the_worker() {
        val names = ToolProfileSelector.select(ChatWorkMode.DEBUG, "find the bug", specs).allowedToolNames.orEmpty()
        assertTrue("agent_explore" in names && "agent_review" in names)
        assertFalse("agent_worker" in names)
    }

    @Test fun modes_without_tools_offer_none() {
        assertTrue(ToolProfileSelector.select(ChatWorkMode.ASK, "hi", specs).allowedToolNames.orEmpty().isEmpty())
    }
}
