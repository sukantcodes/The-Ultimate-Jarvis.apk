package com.jarvis.assistant.ui.chat.dynamic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicResponseEngineTest {
    private val entropy = """{"schema_version":"1.0","response_id":"r1","language":"en","mode":"Ask","status":"complete","blocks":[{"id":"b1","type":"definition_card","data":{"term":"Entropy","definition":"Measure of disorder."}},{"id":"b2","type":"formula_card","data":{"formula":"ΔS = q/T"}}]}"""

    @Test fun registryHas89() { assertEquals(89, ComponentRegistry.TYPES.size); assertEquals(89, ComponentRegistry.TYPES.toSet().size) }

    @Test fun parsesFencedEnvelope() {
        val raw = "Intro\n```jarvis-ui\n$entropy\n```\nOutro"
        val ex = DynamicResponseParser.extract(raw)
        assertNotNull(ex.response); assertEquals(2, ex.response!!.blocks.size)
        assertEquals("definition_card", ex.response!!.blocks[0].type)
        assertTrue(ex.remainder.contains("Intro")); assertTrue(ex.remainder.contains("Outro"))
    }

    @Test fun parsesBareEnvelope() {
        val ex = DynamicResponseParser.extract(entropy)
        assertNotNull(ex.response); assertEquals("r1", ex.response!!.responseId)
    }

    @Test fun rejectsUnknownTypeAndBadVersion() {
        assertNull(DynamicResponseParser.parseEnvelope("""{"schema_version":"9.9","response_id":"x","language":"en","blocks":[{"id":"b1","type":"rich_text","data":{}}]}"""))
        val bad = DynamicResponseParser.parseEnvelope("""{"schema_version":"1.0","response_id":"x","language":"en","blocks":[{"id":"b1","type":"evil_html","data":{}}]}""")
        assertNull(bad) // no valid blocks -> null, caller falls back to markdown
    }

    @Test fun dedupesBlockIds() {
        val r = DynamicResponseParser.parseEnvelope("""{"schema_version":"1.0","response_id":"x","language":"en","blocks":[{"id":"b1","type":"rich_text","data":{"text":"a"}},{"id":"b1","type":"rich_text","data":{"text":"b"}}]}""")
        assertEquals(1, r!!.blocks.size)
    }

    @Test fun partialStreamingSalvage() {
        val partial = "```jarvis-ui\n{\"schema_version\":\"1.0\",\"response_id\":\"s\",\"language\":\"en\",\"blocks\":[{\"id\":\"b1\",\"type\":\"rich_text\",\"data\":{\"text\":\"hi\"}},{\"id\":\"b2\",\"typ"
        val ex = DynamicResponseParser.extract(partial)
        assertTrue(ex.partial)
        assertNotNull(ex.response)
        assertTrue(ex.response!!.blocks.any { it.id == "b1" })
    }

    @Test fun filtersDangerousActions() {
        val r = DynamicResponseParser.parseEnvelope("""{"schema_version":"1.0","response_id":"x","language":"en","blocks":[{"id":"b1","type":"rich_text","data":{"text":"a"},"actions":[{"kind":"run_shell","label":"x"},{"kind":"copy","label":"Copy"}]}]}""")
        assertEquals(1, r!!.blocks[0].actions.size)
        assertEquals("copy", r.blocks[0].actions[0].get("kind").asString)
    }

    @Test fun selectorPlans() {
        assertEquals("definition_card", ResponseSelector.plan("What is entropy?").first().type)
        assertEquals("comparison_table", ResponseSelector.plan("Compare Java and Python").first().type)
        assertEquals("quiz", ResponseSelector.plan("Make a quiz on chemistry").first().type)
        assertTrue(ResponseSelector.plan("Write code", modeKey = "ask").none { it.type == "code_block" })
        assertTrue(ResponseSelector.plan("Write a C program", modeKey = "code").any { it.type == "code_block" })
        assertTrue(ResponseSelector.promptDirective("ask").contains("jarvis-ui"))
    }

    @Test fun closeJsonBalances() {
        assertEquals("{\"a\":{\"b\":1}}", DynamicResponseParser.closeJson("{\"a\":{\"b\":1"))
    }

    @Test fun askFilterRemovesCodeBlocksKeepsRichText() {
        val raw = "```jarvis-ui\n{\"schema_version\":\"1.0\",\"response_id\":\"a1\",\"language\":\"en\",\"blocks\":[{\"id\":\"b1\",\"type\":\"rich_text\",\"data\":{\"text\":\"Entropy measures disorder.\"}},{\"id\":\"b2\",\"type\":\"code_block\",\"data\":{\"language\":\"python\",\"code\":\"print(1)\"}}]}\n```"
        val filtered = DynamicResponseParser.filterCodeFamilyFromRaw(raw)
        val ex = DynamicResponseParser.extract(filtered)
        assertNotNull(ex.response)
        assertEquals(listOf("rich_text"), ex.response!!.blocks.map { it.type })
    }

    @Test fun askFilterAllCodeReturnsRemainderOnly() {
        val raw = "Before\n```jarvis-ui\n{\"schema_version\":\"1.0\",\"response_id\":\"a2\",\"language\":\"en\",\"blocks\":[{\"id\":\"b1\",\"type\":\"code_block\",\"data\":{\"code\":\"x\"}}]}\n```\nAfter"
        val filtered = DynamicResponseParser.filterCodeFamilyFromRaw(raw)
        val ex = DynamicResponseParser.extract(filtered)
        assertNull(ex.response)
        assertTrue(filtered.contains("Before") && filtered.contains("After"))
        assertTrue(!filtered.contains("code_block"))
    }

    @Test fun envelopeRoundTrips() {
        val json = DynamicResponseParser.parseEnvelope(entropy)!!.toEnvelopeJson()
        val again = DynamicResponseParser.parseEnvelope(json)
        assertNotNull(again)
        assertEquals("r1", again!!.responseId)
        assertEquals(2, again.blocks.size)
        assertEquals("definition_card", again.blocks[0].type)
    }

    @Test fun spokenTextIsReadableAndCodeFree() {
        val env = DynamicResponseParser.parseEnvelope("""{"schema_version":"1.0","response_id":"s9","language":"en","blocks":[{"id":"b1","type":"rich_text","data":{"title":"Entropy","text":"Measure of disorder."}},{"id":"b2","type":"code_block","data":{"language":"python","code":"print(42)"}}]}""")!!
        val spoken = env.spokenText()
        assertTrue(spoken.contains("Entropy"))
        assertTrue(spoken.contains("Measure of disorder."))
        assertTrue(!spoken.contains("print(42)"))
        assertTrue(!spoken.contains("jarvis-ui"))
        assertTrue(!spoken.contains("{"))
    }

    @Test fun capsBlocksAt200() {
        val many = (1..205).map { """{"id":"b$it","type":"rich_text","data":{"text":"t$it"}}""" }.joinToString(",")
        val r = DynamicResponseParser.parseEnvelope("""{"schema_version":"1.0","response_id":"cap","language":"en","blocks":[$many]}""")
        assertEquals(200, r!!.blocks.size)
    }

    @Test fun selectorOrderDefinitionBeatsCodeVerb() {
        // "what is a function" is a definition question, not a code request.
        assertEquals("definition_card", ResponseSelector.plan("What is a function in mathematics?").first().type)
    }

    @Test fun askDirectiveForbidsCodeBlocks() {
        assertTrue(ResponseSelector.promptDirective("ask").contains("never emit code_block"))
        assertTrue(!ResponseSelector.promptDirective("code").contains("never emit code_block"))
    }

    @Test fun directiveIsMandatoryNotOptional() {
        val d = ResponseSelector.promptDirective("ask")
        assertTrue(d.contains("MANDATORY"))
        assertTrue(d.contains("MUST be exactly ONE fenced jarvis-ui block"))
        assertTrue(!d.contains("optional"))
        assertTrue(!d.contains("If unsure, answer in normal markdown"))
        // Even a one-line reply must be structured.
        assertTrue(d.contains("direct_answer"))
    }

    @Test fun turnDirectiveNamesPlannedComponents() {
        assertTrue(ResponseSelector.turnDirective("What is entropy?", "ask").contains("definition_card"))
        assertTrue(ResponseSelector.turnDirective("Compare Java and Python", "code").contains("comparison_table"))
        assertTrue(ResponseSelector.turnDirective("Write a C program", "code").contains("code_block"))
        // Ask turns never plan code components.
        assertTrue(!ResponseSelector.turnDirective("Write a C program", "ask").contains("code_block"))
        assertTrue(ResponseSelector.turnDirective("", "ask").isEmpty())
        assertTrue(ResponseSelector.turnDirective("Summarise photosynthesis in detail please", "develop").contains("jarvis-ui"))
    }
}
