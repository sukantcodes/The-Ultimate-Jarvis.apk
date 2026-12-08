package com.jarvis.assistant.tools.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlideAnimationsTest {

    @Test
    fun catalogHasOver100ValidAnimationCombosAcrossAllCategoriesAnd3D() {
        assertTrue("Expected >= 100 combos, got ${SlideAnimations.all.size}", SlideAnimations.all.size >= 100)
        assertEquals(SlideAnimations.all.size, SlideAnimations.all.map { it.id }.distinct().size)

        val cats = SlideAnimations.all.map { it.category }.toSet()
        assertTrue(AnimationCategory.ENTRANCE in cats)
        assertTrue(AnimationCategory.EMPHASIS in cats)
        assertTrue(AnimationCategory.MOTION_PATH in cats)
        assertTrue(AnimationCategory.EXIT in cats)

        val effects3d = SlideAnimations.all.map { it.previewEffect }.toSet()
        for (req in listOf("spin", "swivel", "flip", "zoom_depth", "float", "orbit")) {
            assertTrue("Missing 3D-feeling animation $req", req in effects3d)
        }

        val ids = listOf(2, 3, 4, 5)
        for (combo in SlideAnimations.all) {
            val timingXml = SlideAnimations.buildTimingXml(ids, combo)
            assertEquals("${combo.id} produced invalid XML", null, XmlScan.balancedError(timingXml))
            assertTrue("${combo.id} missing target shape ids", ids.all { timingXml.contains("spid=\"$it\"") })
        }
    }

    @Test
    fun elementsStaggerInReadingOrderWithSmoothShortTimings() {
        val deck = SlideDesigner.pptx(
            "motion: swivel\n" +
                "Architecture\nSub\n---\n" +
                "Core Stack\nLayer One\nLayer Two\nLayer Three\nLayer Four\n---\n" +
                "Thank You\nQuestions"
        )
        val slide2 = deck.parts.toMap().getValue("ppt/slides/slide2.xml")
        assertEquals(null, XmlScan.balancedError(slide2))
        val delays = Regex("""<p:cond delay="(\d+)"/>""").findAll(slide2)
            .map { it.groupValues[1].toInt() }
            .filter { it > 0 }
            .toList()
        assertTrue("Expected staggered delays > 0 on slide 2", delays.isNotEmpty())
        assertTrue("Stagger delays should remain smooth & short (<= 1600ms), got $delays", delays.all { it <= 1600 })
    }
}
