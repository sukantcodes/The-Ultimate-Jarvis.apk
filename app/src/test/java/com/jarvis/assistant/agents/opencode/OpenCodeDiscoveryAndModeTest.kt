package com.jarvis.assistant.agents.opencode

import com.jarvis.assistant.agents.model.AgentRuntimeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeDiscoveryAndModeTest {

    @Test
    fun `runtime mode defaults to BRIDGE_HTTP instead of TERMUX_LOCAL`() {
        assertEquals(AgentRuntimeMode.BRIDGE_HTTP, AgentRuntimeMode.fromId(null))
        assertEquals(AgentRuntimeMode.BRIDGE_HTTP, AgentRuntimeMode.fromId(""))
        assertEquals(AgentRuntimeMode.BRIDGE_HTTP, AgentRuntimeMode.fromId("unknown"))
        assertEquals(AgentRuntimeMode.TERMUX_LOCAL, AgentRuntimeMode.fromId("termux_local"))
        assertEquals(AgentRuntimeMode.DIRECT_OPENCODE, AgentRuntimeMode.fromId("direct_opencode"))
    }

    @Test
    fun `stale bridge url detection catches legacy 4321 and empty strings`() {
        assertEquals("", OpenCodePreferences.DEFAULT_BRIDGE_URL)
        assertTrue(WorkspaceOpenCodeShareClient.isStaleBridgeUrl(""))
        assertTrue(WorkspaceOpenCodeShareClient.isStaleBridgeUrl("http://127.0.0.1:4321"))
        assertTrue(WorkspaceOpenCodeShareClient.isStaleBridgeUrl("http://127.0.0.1:4321/"))
        assertFalse(WorkspaceOpenCodeShareClient.isStaleBridgeUrl("http://127.0.0.1:1250"))
        assertFalse(WorkspaceOpenCodeShareClient.isStaleBridgeUrl("http://127.0.0.1:1252"))
    }
}
