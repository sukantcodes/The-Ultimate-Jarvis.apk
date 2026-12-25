package com.jarvis.assistant.skills

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SkillLibraryAssetsTest {
    private val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }

    @Test
    fun everyLibrarySkillCanBeInstalled() {
        val entries = JSONObject(File(assets, "skill_library/index.json").readText()).getJSONArray("skills")
        assertTrue(entries.length() >= 50)
        for (i in 0 until entries.length()) {
            val name = entries.getJSONObject(i).getString("name")
            val parsed = SkillParser.parse(File(assets, "skill_library/$name.md").readText())
            assertNotNull(name, parsed)
            assertEquals(name, parsed!!.name)
            // A built-in of the same name would block the install.
            assertFalse(name, File(assets, "skills/$name.md").exists())
        }
    }
}
