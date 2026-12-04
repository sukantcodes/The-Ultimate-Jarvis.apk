package com.jarvis.assistant.artifacts

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ArtifactSelectionTest {
    private val root = createTempDir()
    private fun file(path: String) = File(root, path).apply { parentFile.mkdirs(); writeText("content") }

    @Test fun onlyTheRequestedFileIsDelivered() {
        val made = listOf(file("notes.md"), file("make.py"), file("report.pdf"), file("data.json"))
        val out = ArtifactSelection.select("create a PDF report", made, emptyList(), root)
        assertEquals(listOf("report.pdf"), out.map { (it as ArtifactSelection.Delivery.Single).file.name })
    }

    @Test fun aWebsiteIsOneZipWithEveryFile() {
        val made = listOf(file("projects/cafe/index.html"), file("projects/cafe/styles.css"))
        file("projects/cafe/js/script.js"); file("projects/cafe/.env")
        val out = ArtifactSelection.select("make a website for my cafe", made, emptyList(), root).single() as ArtifactSelection.Delivery.Project
        assertEquals("cafe.zip", out.zipName)
        assertEquals(setOf("index.html", "styles.css", "js/script.js"), out.files.keys)
    }
}
