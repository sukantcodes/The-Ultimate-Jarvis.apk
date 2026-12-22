package com.jarvis.assistant.agent

import com.google.gson.JsonParser
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Skills name phone tools the way voice does; typed chat registers them as phone_*. Both must reach the same tool. */
class PhoneToolAliasTest {

    private val chatTools = listOf("phone_open_app", "phone_inspect_screen", "phone_call", "phone_send_whatsapp", "phone_media_control", "read_file")
    private val voiceTools = listOf("open_app", "inspect_screen", "call_contact", "send_whatsapp_message", "read_file")

    @Test
    fun voiceNamesResolveToThePhoneToolsInTypedChat() {
        assertEquals("phone_open_app", ToolCallRepair.resolveName("open_app", chatTools))
        assertEquals("phone_inspect_screen", ToolCallRepair.resolveName("inspect_screen", chatTools))
        assertEquals("phone_call", ToolCallRepair.resolveName("call_contact", chatTools))
        assertEquals("phone_send_whatsapp", ToolCallRepair.resolveName("send_whatsapp_message", chatTools))
        assertEquals("phone_media_control", ToolCallRepair.resolveName("media_playback_control", chatTools))
    }

    @Test
    fun voiceRegistryKeepsItsOwnNames() {
        assertEquals("open_app", ToolCallRepair.resolveName("open_app", voiceTools))
        assertEquals("call_contact", ToolCallRepair.resolveName("call_contact", voiceTools))
    }

    @Test
    fun aVoiceNameWithoutATypedChatEquivalentStaysUnknown() {
        assertNull(ToolCallRepair.resolveName("click_ui_element", chatTools))
    }

    @Test
    fun argumentsAreRenamedToTheTypedChatParameters() {
        val openApp = ToolSpec("phone_open_app", "x", listOf(ToolParam("app_name", required = true)), Risk.WRITE, "phone")
        val fixed = ToolCallRepair.repair(ToolCall("1", "open_app", JsonParser.parseString("""{"name":"YouTube"}""").asJsonObject, "t"), listOf(openApp))
        assertEquals("phone_open_app", fixed.name)
        assertEquals("YouTube", fixed.args.get("app_name").asString)

        val whatsapp = ToolSpec("phone_send_whatsapp", "x", listOf(ToolParam("recipient_name", required = true), ToolParam("message", required = true)), Risk.EXECUTE, "phone")
        val sent = ToolCallRepair.repair(ToolCall("2", "send_whatsapp_message", JsonParser.parseString("""{"contact":"Maa","message":"hi"}""").asJsonObject, "t"), listOf(whatsapp))
        assertEquals("phone_send_whatsapp", sent.name)
        assertEquals("Maa", sent.args.get("recipient_name").asString)

        val call = ToolSpec("phone_call", "x", listOf(ToolParam("contact_or_number", required = true)), Risk.EXECUTE, "phone")
        val dialed = ToolCallRepair.repair(ToolCall("3", "call_contact", JsonParser.parseString("""{"name":"Papa"}""").asJsonObject, "t"), listOf(call))
        assertEquals("phone_call", dialed.name)
        assertEquals("Papa", dialed.args.get("contact_or_number").asString)
    }
}
