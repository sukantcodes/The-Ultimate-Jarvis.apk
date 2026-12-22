package com.jarvis.assistant.agents.opencode

import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Bundle is an Android class: it only works in a plain unit test under Robolectric.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkspaceOpenCodeShareClientTest {

    @Test
    fun acceptsRunningEnabledWorkspaceConfig() {
        val result = WorkspaceOpenCodeShareClient.parse(bundle())
        assertTrue(result.isSuccess)
        val config = result.getOrThrow()
        assertEquals("http://127.0.0.1:4321", config.bridgeUrl)
        assertEquals("x-agabcdefghijkl_9qx", config.framedHeaderName)
        assertEquals("X-AntiGem-Key", config.edgeHeaderName)
        assertEquals("edge-secret-value", config.edgeHeaderValue)
    }

    @Test
    fun rejectsDisabledBridgeAndInvalidHeader() {
        assertFalse(WorkspaceOpenCodeShareClient.parse(bundle().apply {
            putBoolean(WorkspaceOpenCodeShareClient.KEY_OPENCODE_ENABLED, false)
        }).isSuccess)
        assertFalse(WorkspaceOpenCodeShareClient.parse(bundle().apply {
            putString(WorkspaceOpenCodeShareClient.KEY_FRAMED_HEADER, "Authorization")
        }).isSuccess)
    }

    @Test
    fun rejectsNotRunningAndInvalidUrl() {
        assertFalse(WorkspaceOpenCodeShareClient.parse(bundle().apply {
            putBoolean(WorkspaceOpenCodeShareClient.KEY_BRIDGE_RUNNING, false)
        }).isSuccess)
        assertFalse(WorkspaceOpenCodeShareClient.parse(bundle().apply {
            putString(WorkspaceOpenCodeShareClient.KEY_BRIDGE_URL, "file:///tmp/bridge")
        }).isSuccess)
    }

    private fun bundle() = Bundle().apply {
        putBoolean(WorkspaceOpenCodeShareClient.KEY_OK, true)
        putBoolean(WorkspaceOpenCodeShareClient.KEY_BRIDGE_RUNNING, true)
        putBoolean(WorkspaceOpenCodeShareClient.KEY_BRIDGE_STATUS_KNOWN, true)
        putBoolean(WorkspaceOpenCodeShareClient.KEY_OPENCODE_ENABLED, true)
        putBoolean(WorkspaceOpenCodeShareClient.KEY_OPENCODE_INSTALLED, true)
        putString(WorkspaceOpenCodeShareClient.KEY_BRIDGE_URL, "http://127.0.0.1:4321/")
        putString(WorkspaceOpenCodeShareClient.KEY_FRAMED_HEADER, "x-agabcdefghijkl_9qx")
        putString(WorkspaceOpenCodeShareClient.KEY_EDGE_HEADER_NAME, "X-AntiGem-Key")
        putString(WorkspaceOpenCodeShareClient.KEY_EDGE_HEADER_VALUE, "edge-secret-value")
    }
}
