package com.jarvis.assistant.tools.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Slide3DLibraryTest {

    @Test
    fun all3DObjectKindsGenerateValidGlbPngAndDrawingMlXml() {
        for (kind in Slide3DKind.values()) {
            val glb = SlideGlbBuilder.buildGlb(kind, "1D4ED8", "F59E0B")
            assertTrue("${kind.id} glb too small", glb.size > 200)
            assertEquals("Expected <= 16KB lightweight procedural GLB", true, glb.size < 16384)
            val bb = ByteBuffer.wrap(glb).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("glTF magic mismatch", 0x46546C67, bb.int)
            assertEquals("glTF version mismatch", 2, bb.int)
            assertEquals("glTF length mismatch", glb.size, bb.int)
            assertEquals(0, glb.size % 4)

            val png = SlideGlbBuilder.buildFallbackPng(kind, "1D4ED8", "F59E0B")
            assertTrue("${kind.id} png too small", png.size > 60)
            assertEquals(0x89.toByte(), png[0])
            assertEquals('P'.code.toByte(), png[1])
            assertEquals('N'.code.toByte(), png[2])
            assertEquals('G'.code.toByte(), png[3])
        }
    }

    @Test
    fun deckEmbedsDrawingMl3dMotionLoopsAndGlbWithFallback() {
        val parts = SlideDesigner.pptx(
            """
            design: iso_monolith
            3d: globe
            motion: cinematic
            Global Network Architecture
            Connecting 30 regions
            ---
            Core Infrastructure
            [3D cubes]
            Low-latency regional mesh
            Fault-tolerant routing
            ---
            Thank You
            Questions
            """.trimIndent()
        )
        val map = parts.parts.toMap()
        val slide1 = map.getValue("ppt/slides/slide1.xml")
        val slide2 = map.getValue("ppt/slides/slide2.xml")
        val slide2Rels = map.getValue("ppt/slides/_rels/slide2.xml.rels")
        val types = map.getValue("[Content_Types].xml")

        assertEquals(null, XmlScan.balancedError(slide1))
        assertEquals(null, XmlScan.balancedError(slide2))
        assertEquals(null, XmlScan.balancedError(slide2Rels))
        assertEquals(null, XmlScan.balancedError(types))

        assertTrue(slide1.contains("<a:scene3d>") && slide1.contains("<a:sp3d"))
        assertTrue(slide1.contains("repeatCount=\"indefinite\""))
        assertTrue(slide2.contains("Requires=\"am3d\"") && slide2.contains("<am3d:model3d") && slide2.contains("<mc:Fallback><p:pic>"))
        assertTrue(slide2Rels.contains(Slide3DLibrary.REL_MODEL3D))
        assertTrue(types.contains("Extension=\"glb\"") && types.contains("model/gltf-binary"))
        assertTrue(parts.media.keys.any { it.endsWith(".glb") })
        assertTrue(parts.media.keys.any { it.endsWith(".png") })
    }

    @Test
    fun disabling3dOrMotionOmitsContinuousLoopsCleanly() {
        val parts = SlideDesigner.pptx(
            "3d: none\nmotion: no animation\nStatic Deck\nSub\n---\nSummary\nClean point\n---\nThank You"
        )
        val slide1 = parts.parts.toMap().getValue("ppt/slides/slide1.xml")
        assertFalse(slide1.contains("Jarvis3D:"))
        assertFalse(slide1.contains("repeatCount=\"indefinite\""))
    }
}
