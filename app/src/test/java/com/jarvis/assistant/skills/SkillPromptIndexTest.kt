package com.jarvis.assistant.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the skill index that voice and chat receive: no enabled skill may silently drop out of the prompt, and the
 * block must stay small enough for engines with tight token limits.
 */
class SkillPromptIndexTest {

    private fun skill(name: String, description: String) = Skill(name, description, "body", "built-in", true)

    private val skillsDir: File = listOf(
        File("src/main/assets/skills"),
        File("app/src/main/assets/skills")
    ).firstOrNull { it.isDirectory } ?: error("skills folder not found from ${File(".").absolutePath}")

    private fun shipped(): List<Skill> =
        skillsDir.listFiles { f -> f.name.endsWith(".md") }!!.sortedBy { it.name }.map { file ->
            val parsed = SkillParser.parse(file.readText())!!
            Skill(parsed.name, parsed.description, parsed.body, "built-in", true)
        }

    @Test
    fun noSkillsGivesAnEmptyBlock() {
        assertEquals("", SkillPromptIndex.build(emptyList()))
        assertEquals("", SkillPromptIndex.build(emptyList(), compact = true))
    }

    @Test
    fun everySkillIsNamedEvenWhenTheBudgetRunsOut() {
        val many = (1..150).map { skill("skill-%03d".format(it), "x".repeat(130)) }
        for (compact in listOf(false, true)) {
            val text = SkillPromptIndex.build(many, compact)
            for (s in many) assertTrue("${s.name} is missing (compact=$compact)", text.contains(s.name))
            assertTrue("names-only line expected (compact=$compact)", text.contains("More skills (names only"))
        }
    }

    @Test
    fun compactBlockIsShorterThanTheFullBlock() {
        val many = (1..60).map { skill("skill-%03d".format(it), "y".repeat(120)) }
        assertTrue(SkillPromptIndex.build(many, compact = true).length < SkillPromptIndex.build(many, compact = false).length)
    }

    @Test
    fun smallListsKeepFullDescriptionsAndNoNamesOnlyLine() {
        val text = SkillPromptIndex.build(listOf(skill("alpha", "Does alpha things"), skill("beta", "Does beta things")))
        assertTrue(text.contains("- alpha: Does alpha things"))
        assertTrue(text.contains("- beta: Does beta things"))
        assertTrue(!text.contains("More skills"))
        assertTrue(text.contains("=== END OF SKILLS ==="))
    }

    @Test
    fun everyShippedSkillReachesBothVoiceAndChatPrompts() {
        val all = shipped()
        assertTrue("expected the full skill pack, found ${all.size}", all.size >= 80)
        val full = SkillPromptIndex.build(all, compact = false)
        val compact = SkillPromptIndex.build(all, compact = true)
        for (s in all) {
            assertTrue("${s.name} missing from the full prompt", full.contains(s.name))
            assertTrue("${s.name} missing from the compact (Groq) prompt", compact.contains(s.name))
        }
        assertTrue("full block is ${full.length} characters", full.length <= 14_000)
        assertTrue("compact block is ${compact.length} characters", compact.length <= 6_500)
    }
}
