package com.jarvis.assistant.provider

import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.tools.phone.PhoneActionTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Features that existed but could not be reached from the ChatBox: phone actions, lookups in Ask/Code, other languages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatReachFixesTest {

    private fun spec(name: String, group: String) = ToolSpec(name, "d", listOf(ToolParam("x")), Risk.READ, group)

    private val specs = listOf(
        spec("read_file", "files"), spec("web_search", "web"), spec("memory_save", "memory"), spec("memory_search", "memory"),
        spec("memory_list", "memory"), spec("memory_delete", "memory"), spec("phone_set_volume", "phone"), spec("phone_call", "phone"),
        spec("search_gmail", "gmail"), spec("github_list_repos", "github")
    )

    // ---- phone tools ----------------------------------------------------------------------------------------------

    @Test fun phoneToolsAreBuiltWithValidUniqueNames() {
        val tools = PhoneActionTools.all(RuntimeEnvironment.getApplication())
        val names = tools.map { it.spec.name }
        assertTrue("phone tools exist", names.size >= 12)
        assertEquals("no duplicate tool names", names.size, names.toSet().size)
        assertTrue(names.all { Regex("[a-z][a-z0-9_]{1,63}").matches(it) })
        assertTrue(tools.all { it.spec.group == "phone" })
        for (n in listOf("phone_open_app", "phone_call", "phone_send_whatsapp", "phone_set_volume", "phone_flashlight", "clock_set_alarm", "home_control_device".takeIf { false } ?: "phone_device_status")) {
            assertTrue("$n is offered", n in names)
        }
    }

    @Test fun callsAndMessagesAlwaysAskButVolumeDoesNot() {
        val byName = PhoneActionTools.all(RuntimeEnvironment.getApplication()).associateBy { it.spec.name }
        assertEquals(Risk.EXECUTE, byName.getValue("phone_call").spec.risk)
        assertEquals(Risk.EXECUTE, byName.getValue("phone_send_whatsapp").spec.risk)
        assertEquals(Risk.WRITE, byName.getValue("phone_set_volume").spec.risk)
        assertEquals(Risk.READ, byName.getValue("phone_device_status").spec.risk)
    }

    // ---- tool selection ---------------------------------------------------------------------------------------------

    @Test fun memoryIsAlwaysOfferedInDevelopMode() {
        val names = ToolProfileSelector.select(ChatWorkMode.DEVELOP, "build a landing page", specs).allowedToolNames ?: specs.map { it.name }.toSet()
        assertTrue("memory_save" in names && "memory_search" in names)
        assertFalse("gmail stays out of a coding task", "search_gmail" in names)
    }

    @Test fun phoneToolsComeInOnlyWhenThePhoneIsMentioned() {
        val coding = ToolProfileSelector.select(ChatWorkMode.DEVELOP, "build a landing page", specs).allowedToolNames ?: specs.map { it.name }.toSet()
        assertFalse("phone_call" in coding)
        val phone = ToolProfileSelector.select(ChatWorkMode.DEVELOP, "call mom and turn the volume up", specs).allowedToolNames ?: specs.map { it.name }.toSet()
        assertTrue("phone_call" in phone && "phone_set_volume" in phone)
        val hinglish = ToolProfileSelector.select(ChatWorkMode.DEVELOP, "awaaz badhao", specs).allowedToolNames ?: specs.map { it.name }.toSet()
        assertTrue("phone_set_volume" in hinglish)
    }

    @Test fun aRequestInDevanagariMatchesRelevantDomainWithoutDumpingAllTools() {
        val names = ToolProfileSelector.select(ChatWorkMode.DEVELOP, "मम्मी को कॉल करो", specs).allowedToolNames ?: specs.map { it.name }.toSet()
        assertTrue("phone_call must match Devanagari call phrase", "phone_call" in names)
        assertTrue("memory stays available", "memory_save" in names)
        assertFalse("unrelated gmail must not be dumped for a phone call", "search_gmail" in names)
        assertFalse("unrelated github must not be dumped for a phone call", "github_list_repos" in names)
    }

    // ---- Ask / Code lookups -----------------------------------------------------------------------------------------

    @Test fun askAndCodeStillHaveNoToolsForOrdinaryQuestions() {
        assertFalse(ChatWorkMode.ASK.usesTools); assertFalse(ChatWorkMode.CODE.usesTools)
        assertFalse(LookupIntent.matches(ChatWorkMode.ASK, "how do I print in python"))
        assertFalse(LookupIntent.matches(ChatWorkMode.CODE, "a hello script"))
        assertTrue(ChatWorkMode.ASK.instruction.contains("The user asked") && ChatWorkMode.CODE.instruction.contains("never create files"))
    }

    @Test fun askAndCodeGetOnlyReadOnlyLookupsWhenAskedForFreshFacts() {
        assertTrue(LookupIntent.matches(ChatWorkMode.ASK, "what is the latest news about electric cars"))
        assertTrue(LookupIntent.matches(ChatWorkMode.ASK, "आज का मौसम"))
        assertTrue(LookupIntent.matches(ChatWorkMode.CODE, "look up the documentation for fetch"))
        assertFalse("develop is never limited this way", LookupIntent.matches(ChatWorkMode.DEVELOP, "latest news"))
        for (t in ChatWorkMode.ASK.lookupTools + ChatWorkMode.CODE.lookupTools) {
            assertFalse("$t can not change anything", t.startsWith("write_") || t.startsWith("edit_") || t.startsWith("delete_") || t == "terminal_run")
        }
    }
}
