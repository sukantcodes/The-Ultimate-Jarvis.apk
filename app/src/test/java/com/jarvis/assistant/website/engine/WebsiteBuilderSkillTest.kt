package com.jarvis.assistant.website.engine

import com.jarvis.assistant.skills.SkillParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WebsiteBuilderSkillTest {
    private fun skillFile(): File =
        listOf("src/main/assets/skills/website-builder.md", "app/src/main/assets/skills/website-builder.md")
            .map { File(it) }
            .first { it.exists() }

    @Test
    fun builtInSkillParsesAndRoutesToTheWebsiteEngine() {
        val skill = SkillParser.parse(skillFile().readText())

        assertNotNull(skill)
        assertEquals("website-builder", skill!!.name)
        assertTrue(skill.description.isNotBlank())
        listOf("website_generate", "website_design_families", "website_inspect", "preview_start", "project_export").forEach { tool ->
            assertTrue("skill must mention $tool", skill.body.contains(tool))
        }
    }

    @Test
    fun skillNeverPromisesLiveIntegrations() {
        val body = SkillParser.parse(skillFile().readText())!!.body

        assertTrue(body.contains("backend"))
        assertTrue(body.contains("integration boundary"))
        assertTrue(body.contains("sirf isi phone"))
    }
}
