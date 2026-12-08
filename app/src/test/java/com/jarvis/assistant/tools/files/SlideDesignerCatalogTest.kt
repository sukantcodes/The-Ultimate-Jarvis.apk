package com.jarvis.assistant.tools.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlideDesignerCatalogTest {

    private fun slides(content: String, images: Map<String, DocImage> = emptyMap()) =
        SlideDesigner.pptx(content, images).parts
            .filter { it.first.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
            .map { it.second }

    private val picture = DocImage(byteArrayOf(1, 2, 3), 1200, 800)

    @Test
    fun catalogHasOver100NewDesignsAcross14FamiliesWithStructuralDiversity() {
        assertTrue("Expected >= 100 new designs, got ${SlideCatalog.newDesigns.size}", SlideCatalog.newDesigns.size >= 100)
        assertTrue("Expected >= 116 total designs, got ${SlideCatalog.allDesigns.size}", SlideCatalog.allDesigns.size >= 116)
        assertEquals(SlideCatalog.allDesigns.size, SlideCatalog.allDesigns.map { it.id }.distinct().size)

        val families = SlideCatalog.newDesigns.map { it.family }.distinct()
        assertTrue("Expected >= 12 design families, got ${families.size}", families.size >= 12)

        assertEquals(CoverComp.values().size, SlideCatalog.newDesigns.map { it.coverComp }.distinct().size)
        assertEquals(TitleTreatment.values().size, SlideCatalog.newDesigns.map { it.titleTreatment }.distinct().size)
        assertEquals(CardShape.values().size, SlideCatalog.newDesigns.map { it.cardShape }.distinct().size)
        assertEquals(BgArt.values().size, SlideCatalog.newDesigns.map { it.bgArt }.distinct().size)
        assertEquals(DecorationStyle.values().size, SlideCatalog.newDesigns.map { it.decoration }.distinct().size)
        assertEquals(FontPairing.values().size, SlideCatalog.newDesigns.map { it.fontPairing }.distinct().size)
        assertEquals(SlideTableStyle.values().size, SlideCatalog.newDesigns.map { it.tableStyle }.distinct().size)
        assertEquals(SlideChartStyle.values().size, SlideCatalog.newDesigns.map { it.chartStyle }.distinct().size)

        val uniqueCombos = SlideCatalog.newDesigns.map { "${it.structuralSignature}|${it.palette.id}" }.distinct().size
        assertEquals("Every new design should differ structurally or in combination", SlideCatalog.newDesigns.size, uniqueCombos)
    }

    @Test
    fun allDesignsGenerateValidXmlAndStructurallyDistinctCovers() {
        val sampleDeck = """
            Solar Futures
            Clean Microgrid Strategy
            ---
            Agenda
            [AGENDA]
            ---
            Overview
            [SECTION]
            Key milestones ahead
            ---
            Metrics
            42% | Cost Reduction
            12 MW | Peak Capacity
            ---
            Rollout
            2025 | Pilot Site
            2026 | City Grid
            2027 | Regional Link
            ---
            Comparison
            [COMPARE]
            ## Grid Tied
            Fast payback
            ## Off Grid
            Remote resilience
            ---
            Budget
            | Phase | Allocation |
            |---|---|
            | Phase 1 | 40 Cr |
            | Phase 2 | 75 Cr |
            ---
            Output
            [CHART Generation MWh]
            Q1: 120
            Q2: 185
            Q3: 240
            ---
            Vision
            [QUOTE]
            > Energy follows design.
            Project Lead
            ---
            Hero View
            [FULL]
            Clean panels over microgrid station
            ![Solar Microgrid](hero)
            ---
            Thank You
            Questions & Discussion
        """.trimIndent()

        val renderedCovers = ArrayList<String>()
        for (design in SlideCatalog.allDesigns) {
            val parts = SlideDesigner.pptx("design: ${design.id}\n$sampleDeck", mapOf("hero" to picture))
            val partMap = parts.parts.toMap()
            assertNotNull("${design.id} missing theme", partMap["ppt/theme/theme1.xml"])
            assertEquals("${design.id} theme unbalanced", null, XmlScan.balancedError(partMap.getValue("ppt/theme/theme1.xml")))
            val slideXmls = partMap.filterKeys { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }.values.toList()
            assertEquals("${design.id} slide count", 11, slideXmls.size)
            slideXmls.forEachIndexed { idx, xml ->
                assertEquals("${design.id} slide ${idx + 1} XML invalid", null, XmlScan.balancedError(xml))
            }
            renderedCovers += slideXmls[0]
        }
        assertEquals(SlideCatalog.allDesigns.size, renderedCovers.distinct().size)
    }

    @Test
    fun everyPaletteAndCustomColorMeetsWcagAaContrast() {
        val palettes = SlideCatalog.allDesigns.map { it.palette } +
            SlidePalettes.all +
            listOfNotNull(
                SlidePalettes.parseCustom("blue and gold"),
                SlidePalettes.parseCustom("dark emerald and copper"),
                SlidePalettes.parseCustom("crimson and ivory"),
                SlidePalettes.parseCustom("#1E3A8A #F59E0B")
            )
        for (p in palettes) {
            assertTrue("${p.id} ink/bgCanvas contrast", SlideColors.contrastRatio(p.ink, p.bgCanvas) >= 4.5)
            assertTrue("${p.id} surfaceInk/surface contrast", SlideColors.contrastRatio(p.surfaceInk, p.surface) >= 4.5)
            assertTrue("${p.id} muted/bgCanvas contrast", SlideColors.contrastRatio(p.muted, p.bgCanvas) >= 4.5)
            assertTrue("${p.id} onPrimary/primary contrast", SlideColors.contrastRatio(p.onPrimary, p.primary) >= 4.5)
            assertTrue("${p.id} onSecondary/secondary contrast", SlideColors.contrastRatio(p.onSecondary, p.secondary) >= 4.5)
        }
    }

    @Test
    fun customColorDirectivesHindiBengaliAndNonRepetitionWork() {
        val customXml = slides("design: swiss_grid\npalette: blue and gold\nOcean Grid\nBlue & Gold\n---\nSummary\nClean point")
        assertTrue(customXml[0].contains("1D4ED8") || customXml[0].contains("D4AF37"))

        val indicDeck = """
            design: heritage_shantiniketan
            शांतिनिकेतन एवं রবীন্দ্রনাথ
            ভারতীয় ঐতিহ্য এবং আধুনিক শিক্ষা
            ---
            मुख्य बिंदु
            गुरुदेव ने **प्रकृति** के बीच शिक्षा दी
            রবীন্দ্রনাথ ঠাকুরের দর্শন আজও জীবন্ত
            ---
            ধন্যবাদ
            প্রশ্ন আমন্ত্রিত
        """.trimIndent()
        val indicParts = SlideDesigner.pptx(indicDeck).parts.toMap()
        val s1 = indicParts.getValue("ppt/slides/slide1.xml")
        val s2 = indicParts.getValue("ppt/slides/slide2.xml")
        assertTrue(s1.contains("lang=\"hi-IN\"") || s1.contains("lang=\"bn-IN\""))
        assertTrue(s2.contains("Noto Sans Devanagari"))
        assertTrue(s2.contains("Noto Sans Bengali"))
        assertEquals(null, XmlScan.balancedError(s1))
        assertEquals(null, XmlScan.balancedError(s2))

        val firstAuto = SlideDesigner.deck("design: auto\nQuantum Computing Basics\nIntro\n---\nQubits\nSuperposition").design.id
        val secondAuto = SlideDesigner.deck("design: auto\nQuantum Computing Basics\nIntro\n---\nQubits\nSuperposition").design.id
        assertNotEquals("Consecutive auto decks should vary design", firstAuto, secondAuto)
    }

    @Test
    fun unknownHeadersFallBackSafelyAndCraftGuideStaysCompact() {
        val gen = DocumentGenerator(DocumentExtractor())
        val bytes = gen.create(
            "fallback.pptx",
            """
            design: nonexistent_style_xyz
            motion: hyper_turbo_invalid
            palette: ultraviolet_nonsense
            Cover Title
            Real subtitle
            ---
            Key Overview
            - Grounded observation
            ---
            Thank You
            Questions welcome
            """.trimIndent()
        ).bytes
        assertTrue("Expected valid fallback PPTX bytes", bytes.size > 1000)
        val entries = HashMap<String, String>()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (e.name.endsWith(".xml")) entries[e.name] = z.readBytes().toString(Charsets.UTF_8)
                e = z.nextEntry
            }
        }
        assertTrue(entries.containsKey("ppt/slides/slide1.xml"))
        assertTrue(entries.containsKey("ppt/slides/slide2.xml"))
        assertTrue(entries["ppt/slides/slide2.xml"]!!.contains("Grounded observation"))

        val craft = com.jarvis.assistant.provider.CraftLibrary.SLIDE_DESIGN
        assertTrue(craft.contains("design: auto"))
        assertTrue(craft.contains("motion: cinematic"))
        assertTrue("SLIDE_DESIGN must remain concise (got ${craft.length} chars)", craft.length < 2500)
    }
}
