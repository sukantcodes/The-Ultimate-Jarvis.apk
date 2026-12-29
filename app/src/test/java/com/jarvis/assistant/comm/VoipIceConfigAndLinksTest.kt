package com.jarvis.assistant.comm

import com.jarvis.assistant.comm.voip.VoipIceConfig
import com.jarvis.assistant.ui.common.ApiKeyLinks
import com.jarvis.assistant.ui.connectors.TermuxSetupGuide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoipIceConfigAndLinksTest {

    @Test
    fun iceServersIncludePublicStunAndOptionalTurn() {
        val stunOnly = VoipIceConfig.buildIceServerSpecs(null, null, null)
        assertTrue(stunOnly.isNotEmpty())
        assertTrue(stunOnly.none { it.isTurn })
        assertTrue(stunOnly.any { it.urls.any { u -> u.startsWith("stun:") } })

        val withTurn = VoipIceConfig.buildIceServerSpecs(
            "turn:turn.cloudflare.com:3478, turns:turn.cloudflare.com:5349",
            "user1",
            "pass1"
        )
        val turnEntries = withTurn.filter { it.isTurn }
        assertEquals(1, turnEntries.size)
        assertEquals(2, turnEntries.first().urls.size)
        assertEquals("user1", turnEntries.first().username)
        assertEquals("pass1", turnEntries.first().credential)

        val invalidTurnIgnored = VoipIceConfig.buildIceServerSpecs("http://not-a-turn.example", "u", "p")
        assertTrue(invalidTurnIgnored.none { it.isTurn })
    }

    @Test
    fun roomCodeAndChannelTopicHashingAreValidAndDeterministic() {
        val code = VoipIceConfig.generateRoomCode()
        assertTrue(VoipIceConfig.isValidRoomCode(code))
        assertFalse(VoipIceConfig.isValidRoomCode("123"))

        val t1 = VoipIceConfig.roomChannelTopic("ab-cd-2345")
        val t2 = VoipIceConfig.roomChannelTopic("ABCD2345")
        assertEquals(t1, t2)
        assertTrue(t1.startsWith("realtime:voip_"))
        assertFalse(t1.contains("ABCD"))
        assertNotEquals(t1, VoipIceConfig.roomChannelTopic("WXYZ6789"))
    }

    @Test
    fun supabaseRealtimeWssUrlConvertsHttpsCorrectly() {
        val wss = VoipIceConfig.supabaseRealtimeWssUrl("https://yeggjbjcoaaoqntqyjdv.supabase.co/", "pk_123")
        assertTrue(wss.startsWith("wss://yeggjbjcoaaoqntqyjdv.supabase.co/realtime/v1/websocket?"))
        assertTrue(wss.contains("apikey=pk_123"))
        assertTrue(wss.contains("vsn=1.0.0"))
        assertEquals("", VoipIceConfig.supabaseRealtimeWssUrl("https://example.supabase.co", ""))
    }

    @Test
    fun apiKeyLinksAndTermuxUrlsUseHttpsAndValidCommands() {
        assertEquals(ApiKeyLinks.GEMINI, ApiKeyLinks.providerKeyUrl("gemini")?.second)
        assertEquals(ApiKeyLinks.GROQ, ApiKeyLinks.providerKeyUrl("groq")?.second)
        assertEquals(ApiKeyLinks.ELEVENLABS, ApiKeyLinks.providerKeyUrl("elevenlabs")?.second)
        assertTrue(ApiKeyLinks.mcpTokenUrl("notion", "Notion").second.startsWith("https://"))
        assertTrue(ApiKeyLinks.mcpTokenUrl("github", "GitHub").second.startsWith("https://"))
        assertTrue(ApiKeyLinks.TERMUX_FDROID.startsWith("https://f-droid.org/"))
        assertTrue(ApiKeyLinks.TERMUX_GITHUB.startsWith("https://github.com/termux/"))
        assertTrue(TermuxSetupGuide.CMD_ALLOW_EXTERNAL_APPS.contains("allow-external-apps=true"))
        assertEquals("jpkg engine termux", TermuxSetupGuide.CMD_SWITCH_ENGINE)
        assertTrue(TermuxSetupGuide.CMD_WHATSAPP_HEALTH.contains(":47311/health"))
    }
}
