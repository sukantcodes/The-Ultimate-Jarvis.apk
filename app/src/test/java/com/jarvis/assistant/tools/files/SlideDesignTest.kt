package com.jarvis.assistant.tools.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlideDesignTest {
    private fun slides(content: String) = SlideDesigner.pptx(content).parts
        .filter { it.first.matches(Regex("ppt/slides/slide\\d+\\.xml")) }.map { it.second }

    private val picture = DocImage(byteArrayOf(1, 2, 3), 800, 600)

    @Test
    fun everyDesignMakesWellFormedSlides() {
        val deck = "Cover\nSubtitle\n---\nAgenda\n[AGENDA]\n---\nPart\n[SECTION]\n---\nYears\n1901 | Start\n1921 | Growth\n1951 | Today\n---\nSides\n[COMPARE]\n## Old\nA\n## New\nB\n---\n" +
            "Table\n| A | B |\n|---|---|\n| 1 | 2 |\n---\nSales\n[CHART Units]\nJan: 4\nFeb: 9\n---\nWords\n[QUOTE]\n> Be curious\nSomeone\n---\nSteps\n[STEPS]\nPlan\nBuild\n---\nThank You"
        val covers = PdfStyle.designs.map { style ->
            val all = slides("design: ${style.name}\n$deck")
            assertEquals(10, all.size)
            all.forEach { assertEquals(null, XmlScan.balancedError(it)) }
            all[0]
        }
        assertEquals(covers.size, covers.toSet().size)
        assertNotEquals(covers[0], covers[1])
    }

    @Test
    fun layoutsFollowTheContent() {
        val all = slides("Cover\n---\nAgenda\n[AGENDA]\n---\nTable\n| Item | Cost |\n|---|---|\n| Panel | 100 |\n---\nSales\n[CHART Units]\nJan: 4\nFeb: 9")
        assertTrue("agenda lists later titles", all[1].contains(">Table<") && all[1].contains(">Sales<"))
        assertTrue("native table", all[2].contains("<a:tbl>") && !all[2].contains("|---"))
        assertTrue("chart labels", all[3].contains(">Jan<") && all[3].contains(">9<"))
        assertTrue("tags are not printed", all.none { it.contains("[AGENDA]") || it.contains("[CHART") })
    }

    @Test
    fun sloppyModelOutputStillBecomesSlides() {
        val all = slides("```markdown\n**Design: noir**\n## Slide 1: My Topic\nSubtitle\n## Second\n- one\n- two\n```")
        assertEquals(2, all.size)
        assertTrue(all[0].contains(">My Topic<"))
        assertTrue(!all.joinToString().contains("```") && !all.joinToString().contains("Design:"))
    }

    @Test
    fun picturesGetTheirOwnRelationships() {
        val parts = SlideDesigner.pptx("Cover\n---\nPlaces\n![A](a)\n![B](b)", mapOf("a" to picture, "b" to DocImage(byteArrayOf(4), 600, 800)))
        assertEquals(2, parts.media.size)
        val xml = parts.parts.toMap()
        assertTrue(xml.getValue("ppt/slides/slide2.xml").let { it.contains("r:embed=\"rId2\"") && it.contains("r:embed=\"rId3\"") })
        assertTrue(xml.getValue("ppt/slides/_rels/slide2.xml.rels").contains("image2.jpg"))
    }

    @Test
    fun reviewUnderstandsTagsAndTables() {
        val issues = DocumentReview.check("deck.pptx", "design: royal\nCover\nSub\n---\nAgenda\n[AGENDA]\n---\nData\n| A | B |\n|---|---|\n| 1 | 2 |\n| 3 | 4 |\n| 5 | 6 |\n| 7 | 8 |\n| 9 | 10 |\n| 11 | 12 |")
        assertTrue(issues.toString(), issues.none { it.toString().contains("bullets") })
    }
}
