package com.jarvis.assistant.pdfintel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Proves every bundled asset family is reachable by the code that is supposed to use it, and that using it produces the expected output. */
class PdfLibraryTest {
    private val root = File("src/main/assets/pdf_styles").takeIf { it.isDirectory } ?: File("app/src/main/assets/pdf_styles")
    private val source = DirPdfAssetSource(root)
    private val catalog = PdfCatalog.load(source)
    private val lib = PdfLibrary(source, catalog)

    @Test fun everyStyleHasItsOwnDecorationsChartKitThemeAndTemplates() {
        for (s in catalog.styles) {
            for (d in PdfLibrary.Decoration.values()) assertNotNull("${d.name} for ${s.id}", lib.decoration(d, s.id))
            assertTrue("chart kit ${s.id}", source.exists("chart_kits/chart_style_${s.id}.json"))
            assertTrue("theme ${s.id}", source.exists("pdf_runtime/themes/${s.id}.css"))
            assertTrue("cover template ${s.id}", source.exists("templates/covers/${s.id}_cover.html"))
            assertTrue("showcase ${s.id}", source.exists("templates/styles/${s.id}_showcase.html"))
            val pal = lib.palette(s.id)
            assertTrue("icons for $pal", lib.iconNames(pal).size >= 30 && lib.badgeNames(pal).size >= 20 && lib.stepShapes(pal).size >= 3)
        }
    }

    @Test fun everyDocumentTypeSubjectAndQuestionTypeHasATemplate() {
        for (d in catalog.documentTypes) assertTrue(d.id, source.exists("templates/document_types/${d.id}.html"))
        for (s in catalog.subjects) assertTrue(s.id, source.exists("templates/subjects/${s.id}.html"))
        for (q in catalog.questionTypes) assertTrue(q.id, source.exists("templates/questions/${q.id}.html"))
    }

    @Test fun everyBundledFileIsReachableByTheLibraryOrTheCatalogue() {
        val styles = catalog.styles.map { it.id }.toSet()
        val unreachable = mutableListOf<String>()
        fun walk(dir: String, check: (String) -> Boolean) { for (f in source.list(dir)) { val p = "$dir/$f"; if (source.list(p).isNotEmpty()) walk(p, check) else if (!check(p)) unreachable += p } }
        val usedPalettes = styles.map { lib.palette(it) }.toSet() + PdfLibrary.LIGHT_PALETTE
        walk("svg_assets/icons") { it.substringAfter("icons/").substringBefore('/') in usedPalettes }
        walk("svg_assets/step_markers") { it.substringAfter("step_markers/").substringBefore('/') in usedPalettes }
        walk("svg_assets/badges_and_stamps") { it.substringAfter("badges_and_stamps/").substringBefore('/') in usedPalettes }
        walk("svg_assets/dividers") { it.substringAfter("divider_").removeSuffix(".svg") in styles }
        walk("svg_assets/headers_and_banners") { it.substringAfter("banner_").removeSuffix(".svg") in styles }
        walk("svg_assets/frames_and_borders") { f -> f.substringAfter("frame_").removeSuffix(".svg") in styles || f.substringAfterLast('/').removeSuffix(".svg") in lib.ornamentNames() }
        walk("svg_assets/patterns") { f -> f.substringAfter("pattern_").removeSuffix(".svg").let { it in styles || it in lib.patternNames() } }
        walk("svg_assets/cover_artworks") { f -> f.substringAfter("cover_style_").removeSuffix(".svg") in styles || f.substringAfterLast("cover_").removeSuffix(".svg") in lib.coverArtNames() }
        val allDiagrams = PdfLibrary.SUBJECT_PREFIX.keys.flatMap { lib.diagramIds(it) }.toSet() + lib.diagramIds(null)
        walk("svg_assets/diagram_templates") { it.substringAfterLast('/').removeSuffix(".svg") in allDiagrams }
        val kits = source.list("chart_kits")
        for (k in kits) if (!(k.removePrefix("chart_style_").removeSuffix(".json") in styles || k.startsWith("chart_theme_"))) unreachable += "chart_kits/$k"
        walk("templates/covers") { f -> f.substringAfterLast('/').removeSuffix("_cover.html").let { it in styles } || f.substringAfterLast('/').startsWith("cover_") }
        walk("templates/styles") { it.substringAfterLast('/').removeSuffix("_showcase.html") in styles }
        walk("templates/document_types") { catalog.documentType(it.substringAfterLast('/').removeSuffix(".html")) != null }
        walk("templates/subjects") { catalog.subject(it.substringAfterLast('/').removeSuffix(".html")) != null }
        walk("templates/questions") { catalog.questionType(it.substringAfterLast('/').removeSuffix(".html")) != null }
        assertEquals("files nothing can reach: ${unreachable.take(12)} (${unreachable.size})", emptyList<String>(), unreachable)
    }

    @Test fun everyChartKitThemeLoadsAndAccessibleStylesGetTheColourBlindSafeKit() {
        for (s in catalog.styles) { val t = lib.chartTheme(s.id); assertTrue(s.id, t.series.size >= 3) }
        val acc = catalog.styles.first { it.id.startsWith("accessible") }.id
        val okabe = PdfLibrary(source, catalog).chartTheme(acc)
        assertTrue(okabe.series.size >= 5)
        assertTrue(lib.chartTheme("academic_formal").series != lib.chartTheme("dark_premium").series)
    }

    @Test fun decorateAppliesDividerBannerCoverArtAndTokens() {
        val warnings = mutableListOf<String>()
        val (body, css) = lib.decorate("<h1>T</h1><hr><p><span data-icon=\"calendar\"></span> due <span data-badge=\"proof\"></span> <span data-step=\"circle-3\"></span> <span data-icon=\"nope_zzz\"></span></p><div data-ornament=\"signature_block\"></div>", "academic_formal", warnings)
        assertTrue(body.contains("jv-divider") && body.contains("jv-banner") && body.contains("jv-icon") && body.contains("jv-badge") && body.contains("jv-step") && body.contains("jv-ornament"))
        assertFalse(body.contains("<hr") || body.contains("data-icon"))
        assertTrue(warnings.any { it.contains("nope_zzz") })
        assertTrue(css.contains(".jv-divider"))
        val withCover = lib.decorate("<div class=\"cover-page\"><div class=\"cover-art\" data-art=\"educational\"></div><h1>T</h1></div>", "academic_formal", mutableListOf())
        assertTrue(withCover.first.contains("jv-cover-art") && !withCover.first.contains("jv-banner"))
        assertTrue(withCover.second.contains(".cover-page{background-image"))
        assertTrue(lib.decorate("<div data-pattern=\"graph_paper\">x</div>", "academic_formal", mutableListOf()).first.contains("background-image:url('data:image/svg+xml"))
    }

    @Test fun lightToneTokensUseTheWhiteSetForDarkBackgrounds() {
        val (body, _) = lib.decorate("<div class=\"dark\"><span data-icon=\"calendar\" data-tone=\"light\"></span></div>", "academic_formal", mutableListOf())
        assertTrue(body.contains("jv-icon") && body.contains("#FFFFFF", ignoreCase = true))
    }

    @Test fun templateExamplesAreBoundedSafeAndCarryTheirCss() {
        val ex = lib.examples("ncert_notes", "jarvis_hud_study", "chemistry", "explain")
        assertTrue(ex.used.size >= 4 && ex.promptText.length <= PdfLibrary.MAX_TOTAL + 600)
        assertTrue(ex.promptText.contains("STRUCTURE EXAMPLES"))
        assertFalse(ex.promptText.contains("<style") || ex.promptText.contains("<script"))
        assertTrue(ex.css.isNotBlank() && !ex.css.contains("@import") && !ex.css.contains("http"))
        assertTrue(ex.used.any { it.contains("template_textbook_ncert") } && ex.used.any { it.contains("template_jarvis_hud_study") })
    }

    @Test fun libraryNoteListsRealNamesOnly() {
        val note = PdfOutputContract.libraryNote(lib, "academic_formal", "chemistry")
        assertTrue(note.contains("data-icon") && note.contains("calendar") && note.contains("library_diagram") && note.contains("signature_block") && note.contains("graph_paper"))
        for (id in lib.diagramIds("chemistry")) assertNotNull(id, lib.diagram(id))
        assertTrue(lib.diagramIds("chemistry").all { it.startsWith("chem_") || it.startsWith("fw_") || it.startsWith("diagram_") })
    }

    @Test fun unsafeNamesNeverEscapeTheLibrary() {
        assertEquals(null, lib.icon("navy_corporate", "../../catalog/index"))
        assertEquals(null, lib.diagram("../x"))
        assertEquals(null, lib.ornament("not_a_real_one"))
    }
}
