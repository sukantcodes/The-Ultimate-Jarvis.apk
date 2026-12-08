package com.jarvis.assistant.tools.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlideTransitionsTest {

    @Test
    fun catalogProvidesOver100ValidNativeTransitionsMostly3D() {
        assertTrue("Expected >= 100 transitions, got ${SlideTransitions.all.size}", SlideTransitions.all.size >= 100)
        assertEquals(SlideTransitions.all.size, SlideTransitions.all.map { it.id }.distinct().size)

        val nonCoreCount = SlideTransitions.all.count { it.tier != TransitionTier.CORE }
        assertTrue("Expected mostly 3D p14/p15/morph transitions, got $nonCoreCount/${SlideTransitions.all.size}", nonCoreCount > SlideTransitions.all.size / 2)

        for (t in SlideTransitions.all) {
            val wrapped = "<p:sld xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
                "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
                "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" " +
                "${SlideTransitions.NS_DECLS}><p:cSld><p:spTree/></p:cSld>${t.toXml()}</p:sld>"
            assertEquals("Transition ${t.id} produced invalid XML", null, XmlScan.balancedError(wrapped))
            if (t.tier != TransitionTier.CORE) {
                assertTrue("${t.id} missing mc:AlternateContent", wrapped.contains("<mc:AlternateContent>") && wrapped.contains("<mc:Choice") && wrapped.contains("<mc:Fallback>"))
            }
        }
    }

    @Test
    fun sequenceNeverRepeatsOnNeighbouringSlidesAndHonorsMoods() {
        for (mood in listOf("calm", "cinematic", "kinetic", "editorial", "tech", "cyber", "luxury", "glass", "isometric", "heritage")) {
            val seq = SlideTransitions.sequenceForDeck(10, mood, hasExplicitMood = true)
            assertEquals(10, seq.size)
            for (i in 1 until seq.size) {
                assertNotEquals("Adjacent repeat on $mood slide $i", seq[i - 1]?.id, seq[i]?.id)
                assertNotEquals("Adjacent family repeat on $mood slide $i", seq[i - 1]?.family, seq[i]?.family)
            }
        }

        val calmDeck = SlideDesigner.pptx("motion: calm\nCalm Title\nSub\n---\nPoint One\nAlpha\n---\nThank You\nDone")
        val calmSlide2 = calmDeck.parts.toMap().getValue("ppt/slides/slide2.xml")
        assertTrue(calmSlide2.contains("<p:transition") && XmlScan.balancedError(calmSlide2) == null)

        val cinematicDeck = SlideDesigner.pptx("motion: cinematic\nEpic Deck\nSub\n---\nSlide Two\nPoint A\n---\nSlide Three\nPoint B\n---\nThank You\nEnd")
        val cMap = cinematicDeck.parts.toMap()
        assertTrue((2..4).any { i -> cMap.getValue("ppt/slides/slide$i.xml").contains("<mc:AlternateContent>") })

        val staticDeck = SlideDesigner.pptx("motion: no animation\nStatic Deck\nSub\n---\nPoints\nOne\nTwo")
        val staticS2 = staticDeck.parts.toMap().getValue("ppt/slides/slide2.xml")
        assertFalse(staticS2.contains("<p:timing>"))

        val safeUnknown = SlideDesigner.pptx("motion: totally_unknown_xyz\nFallback Deck\nSub\n---\nPoints\nOne\nTwo")
        assertEquals(null, XmlScan.balancedError(safeUnknown.parts.toMap().getValue("ppt/slides/slide2.xml")))
    }

    @Test
    fun namedTransitionsAndConsecutiveAutoVarietyWork() {
        val cubeDeck = SlideDesigner.pptx("motion: cube\nCube Deck\nSub\n---\nOne\nAlpha\n---\nTwo\nBeta")
        assertTrue(cubeDeck.parts.toMap().getValue("ppt/slides/slide2.xml").contains("<p14:prism"))

        val seqA = SlideTransitions.sequenceForDeck(5, "cinematic", true).drop(1).map { it?.id }
        val seqB = SlideTransitions.sequenceForDeck(5, "cinematic", true).drop(1).map { it?.id }
        assertNotEquals("Consecutive decks should rotate transition ordering", seqA, seqB)
    }
}
