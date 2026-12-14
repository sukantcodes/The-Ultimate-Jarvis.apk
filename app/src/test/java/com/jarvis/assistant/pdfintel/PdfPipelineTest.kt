package com.jarvis.assistant.pdfintel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PdfPipelineTest {
    private val root = File("src/main/assets/pdf_styles").takeIf { it.isDirectory } ?: File("app/src/main/assets/pdf_styles")
    private val source = DirPdfAssetSource(root)
    private val catalog = PdfCatalog.load(source)

    /** A body with real depth: many words and four kinds of visual structure, so it clears the quality floor. */
    private val RICH = "<h2>Overview</h2><div class=\"callout\">Key idea</div><table><thead><tr><th>A</th></tr></thead><tr><td>1</td></tr></table><ul><li>point</li></ul><h2>Details</h2><h3>More</h3><p>" + "substance ".repeat(1900) + "</p>"

    private fun json(body: String, questions: Int = 0, title: String = "Physics Notes", rich: Boolean = true) =
        """{"metadata":{"title":"$title","page_size":"A4","orientation":"portrait","language":"English"},
        "asset_requests":[{"slot_id":"fig1","type":"data_chart","spec":"{\"type\":\"bar\",\"labels\":[\"a\",\"b\"],\"series\":[{\"name\":\"s\",\"values\":[1,2]}]}","caption":"Chart"}],
        "document_html":${org.json.JSONObject.quote(if (rich) RICH + body else body)},
        "self_check_manifest":{"total_sections":1,"total_questions":$questions,"equations_count":0,"tables_count":0}}"""

    private class FakeGenerator(val replies: MutableList<String>) : PdfContentGenerator {
        val prompts = mutableListOf<String>()
        override suspend fun generate(prompt: String): String { prompts += prompt; if (replies.isEmpty()) throw PdfGenerationException("provider down"); return replies.removeAt(0) }
    }

    /** "Renders" by writing the visible text of the HTML body; the inspector reads it back as one page. */
    private class FakeRenderer(val onRender: (String) -> Unit = {}) : PdfRenderer {
        override val engineName = "fake"
        var renders = 0
        val htmls = mutableListOf<String>()
        override suspend fun render(html: String, options: PdfLayoutOptions, title: String, out: File): PdfRenderOutput {
            renders++; htmls += html; onRender(html)
            out.writeText(html.substringAfter("<body").replace(Regex("(?is)<script.*?</script>"), "").replace(Regex("<[^>]+>"), " "))
            return PdfRenderOutput(null)
        }
    }
    private class FakeInspector(val title: String? = "Physics Notes") : PdfInspector {
        override suspend fun inspect(file: File) = PdfInspection(1, listOf(file.readText()), title, file.length())
    }

    private fun pipeline(gen: PdfContentGenerator, r: PdfRenderer = FakeRenderer(), insp: PdfInspector = FakeInspector(), repairs: Int = 2) =
        PdfPipeline(catalog, source, gen, r, insp, maxRepairs = repairs, generationTimeoutMs = 5_000, renderTimeoutMs = 5_000)

    private fun tmp() = File.createTempFile("pdfintel", ".pdf").also { it.deleteOnExit() }

    @Test fun happyPathProducesAVerifiedDocumentWithStagesInOrder() = runBlocking {
        val stages = mutableListOf<PdfStage>()
        val gen = FakeGenerator(mutableListOf(json("<h1>Laws of Motion</h1><p>Force equals mass times acceleration.</p><figure data-slot=\"fig1\"></figure>")))
        val out = pipeline(gen).run(PdfJob("make physics notes for printing", output = tmp())) { stages += it.stage }
        assertTrue(out.toString(), out is PdfOutcome.Done)
        out as PdfOutcome.Done
        assertTrue(out.report.issues.toString(), out.verified)
        assertEquals(1, out.modelCalls)
        assertEquals(listOf(PdfStage.UNDERSTANDING, PdfStage.SELECTING_DESIGN, PdfStage.PREPARING_CONTENT, PdfStage.GENERATING_VISUALS, PdfStage.RENDERING, PdfStage.VALIDATING, PdfStage.READY), stages)
        assertTrue(gen.prompts[0].contains("OUTPUT CONTRACT"))
        assertTrue(gen.prompts[0].length < 45_000)
    }

    @Test fun omittedQuestionIsRepairedByAskingTheModelOnceMore() = runBlocking {
        val qs = listOf("What is the SI unit of force?", "State Newton's second law of motion.")
        val gen = FakeGenerator(mutableListOf(json("<h1>Q</h1><p>1. What is the SI unit of force?</p>", 2), json("<h1>Q</h1><p>1. What is the SI unit of force?</p><p>2. State Newton's second law of motion.</p>", 2)))
        val out = pipeline(gen).run(PdfJob("make a question paper", questions = qs, output = tmp())) as PdfOutcome.Done
        assertTrue(out.verified)
        assertEquals(1, out.repairsUsed)
        assertEquals(2, out.modelCalls)
        assertTrue(gen.prompts[1].contains("CORRECTIONS REQUIRED"))
    }

    @Test fun stillBrokenAfterTwoRepairsIsDeliveredAsUnverified() = runBlocking {
        val bad = json("<h1>Q</h1><p>only one</p>", 2)
        val gen = FakeGenerator(mutableListOf(bad, bad, bad))
        val out = pipeline(gen).run(PdfJob("make a question paper", questions = listOf("What is force in physics?", "Define velocity and speed clearly."), output = tmp())) as PdfOutcome.Done
        assertFalse(out.verified)
        assertEquals(2, out.repairsUsed)
        assertTrue(out.report.critical.any { it.code == "CONTENT_OMISSION" })
    }

    @Test fun invalidStructureIsRetriedThenReported() = runBlocking {
        val gen = FakeGenerator(mutableListOf("nonsense", "{}", "still not json"))
        val out = pipeline(gen).run(PdfJob("make notes", output = tmp()))
        assertTrue(out is PdfOutcome.Failed && out.stage == PdfStage.PREPARING_CONTENT)
        assertEquals(3, gen.prompts.size)
        val recovers = FakeGenerator(mutableListOf("nonsense", json("<h1>Ok</h1><p>Body text for notes here.</p>")))
        assertTrue(pipeline(recovers).run(PdfJob("make notes", output = tmp())) is PdfOutcome.Done)
    }

    @Test fun providerFailureIsReportedNotThrown() = runBlocking {
        val out = pipeline(FakeGenerator(mutableListOf())).run(PdfJob("make notes", output = tmp()))
        assertTrue(out is PdfOutcome.Failed && out.message.contains("provider down"))
    }

    @Test fun unreadableSourceStopsBeforeAnyModelCall() = runBlocking {
        val gen = FakeGenerator(mutableListOf(json("x")))
        val out = pipeline(gen).run(PdfJob("convert this exactly", sourceText = "  ", hasSource = true, output = tmp()))
        assertTrue(out is PdfOutcome.Failed && out.stage == PdfStage.READING_SOURCE)
        assertTrue(gen.prompts.isEmpty())
        val garbled = "Q\uFFFD".repeat(100)
        assertTrue(pipeline(gen).run(PdfJob("convert", sourceText = garbled, output = tmp())) is PdfOutcome.Failed)
    }

    @Test fun verbatimSourceQuestionsAreExtractedAndEnforced() = runBlocking {
        val src = "1. What is the SI unit of force?\n2. State Newton's second law of motion.\n3. Define momentum and give its unit."
        assertEquals(3, PdfQuestionExtractor.extract(src).size)
        val gen = FakeGenerator(mutableListOf(json("<p>1. What is the SI unit of force?</p>", 3), json("<p>1. What is the SI unit of force?</p><p>2. State Newton's second law of motion.</p>", 3), json("<p>1. What is the SI unit of force?</p>", 3)))
        val out = pipeline(gen).run(PdfJob("convert this exactly as it is", sourceText = src, output = tmp())) as PdfOutcome.Done
        assertFalse(out.verified)
        assertEquals(PdfFidelity.VERBATIM, out.fidelity.mode)
        assertTrue(gen.prompts[0].contains("VERBATIM_PRESERVE"))
    }

    @Test fun sensitiveDocumentsCarryTheDisclaimerIntoThePdf() = runBlocking {
        val gen = FakeGenerator(mutableListOf(json("<h1>Diabetes</h1><p>Overview text for the sheet.</p>")))
        val out = pipeline(gen).run(PdfJob("make a medical info sheet about diabetes", output = tmp())) as PdfOutcome.Done
        assertNotNull(out.selection.disclaimer)
        assertTrue(out.verified)
        assertTrue(out.file.readText().contains("INFORMATIONAL NOTICE"))
    }

    @Test fun changeStyleReusesContentWithoutCallingTheModel() = runBlocking {
        val gen = FakeGenerator(mutableListOf(json("<h1>Laws</h1><p>Force equals mass times acceleration.</p>")))
        val r = FakeRenderer()
        val p = pipeline(gen, r)
        val first = p.run(PdfJob("make physics notes", mode = PdfSelectionMode.AUTO, output = tmp())) as PdfOutcome.Done
        val second = p.restyle(first.saved, "bento_grid", tmp()) as PdfOutcome.Done
        assertEquals("bento_grid", second.styleId)
        assertEquals(0, second.modelCalls)
        assertEquals(1, gen.prompts.size)
        assertEquals(2, r.renders)
        assertTrue(r.htmls[1].contains("Force equals mass times acceleration."))
        assertTrue(r.htmls[0] != r.htmls[1])
    }

    @Test fun savedDocumentSurvivesTheSidecarRoundTrip() = runBlocking {
        val p = pipeline(FakeGenerator(mutableListOf(json("<h1>A</h1><p>Body text of the document.</p>"))))
        val d = p.run(PdfJob("make notes", output = tmp())) as PdfOutcome.Done
        val back = PdfSavedDocumentCodec.fromJson(PdfSavedDocumentCodec.toJson(d.saved), catalog)!!
        assertEquals(d.saved.plan, back.plan)
        assertEquals(d.saved.styleId, back.styleId)
        assertEquals(d.saved.fidelity, back.fidelity)
        assertTrue(PdfSavedDocumentCodec.fromJson("garbage", catalog) == null)
    }

    @Test fun cancellationStopsThePipelineCleanly() = runBlocking {
        val slow = object : PdfContentGenerator { override suspend fun generate(prompt: String): String { delay(10_000); return "" } }
        var outcome: PdfOutcome? = null
        val job: Job = launch { outcome = pipeline(slow).run(PdfJob("make notes", output = tmp())) }
        delay(300); job.cancel(); job.join()
        assertTrue(outcome == null || outcome is PdfOutcome.Cancelled)
    }

    @Test fun generationTimeoutIsReported() = runBlocking {
        val slow = object : PdfContentGenerator { override suspend fun generate(prompt: String): String { delay(10_000); return "" } }
        val p = PdfPipeline(catalog, source, slow, FakeRenderer(), FakeInspector(), generationTimeoutMs = 200)
        val out = p.run(PdfJob("make notes", output = tmp()))
        assertTrue(out.toString(), out is PdfOutcome.Failed && out.message.contains("too long"))
    }

    @Test fun deterministicRepairsFixLayoutWithoutTheModel() = runBlocking {
        val gen = FakeGenerator(mutableListOf(json("<h1>T</h1><p>Some text content here.</p><div class=\"page-break\"></div>")))
        var n = 0
        val r = object : PdfRenderer {
            override val engineName = "fake"
            override suspend fun render(html: String, options: PdfLayoutOptions, title: String, out: File): PdfRenderOutput {
                n++
                out.writeText(html.substringAfter("<body").replace(Regex("(?is)<script.*?</script>"), "").replace(Regex("<[^>]+>"), " "))
                return PdfRenderOutput(null)
            }
        }
        // First inspection reports a blank last page; once the trailing break is removed the second render is clean.
        val insp = object : PdfInspector {
            override suspend fun inspect(file: File) = if (n == 1) PdfInspection(2, listOf(file.readText(), ""), "Physics Notes", file.length()) else PdfInspection(1, listOf(file.readText()), "Physics Notes", file.length())
        }
        val out = pipeline(gen, r, insp).run(PdfJob("make notes", output = tmp())) as PdfOutcome.Done
        assertTrue(out.verified)
        assertEquals(1, out.repairsUsed)
        assertEquals(1, out.modelCalls)
        assertFalse(out.saved.plan.documentHtml.contains("page-break"))
    }

    @Test fun thinOrFlatNewDocumentsAreRepairedByAskingForMoreDepth() = runBlocking {
        val gen = FakeGenerator(mutableListOf(json("<h1>Notes</h1><p>Short text only.</p>", rich = false), json("<h1>Notes</h1><p>Now with depth.</p>")))
        val out = pipeline(gen).run(PdfJob("make physics notes", output = tmp())) as PdfOutcome.Done
        assertTrue(out.report.issues.toString(), out.verified)
        assertEquals(1, out.repairsUsed)
        assertTrue(gen.prompts[1].contains("CORRECTIONS REQUIRED"))
        assertTrue(gen.prompts[1].contains("words") || gen.prompts[1].contains("visual structure"))
    }

    @Test fun conversionsOfUserSourceAreNeverPaddedByTheQualityFloor() {
        val verbatim = PdfRequirements(fidelity = PdfFidelity.VERBATIM).withQualityFloor(null, PdfFidelity.VERBATIM)
        assertEquals(0, verbatim.minWords)
        val fresh = PdfRequirements().withQualityFloor(catalog.documentType("research_paper"), PdfFidelity.NEW_DOCUMENT)
        assertTrue(fresh.minWords in 300..1800 && fresh.minComponents == 3)
    }

    @Test fun richComponentDetectionCountsDistinctKinds() {
        assertEquals(setOf("table", "callout", "list"), PdfQualityValidator().richComponents("<table></table><div class=\"callout\"></div><ul></ul>"))
        assertTrue(PdfQualityValidator().richComponents("<p>just text</p>").isEmpty())
    }

    @Test fun repairsAddMissingTableHeaders() {
        val fixed = PdfRepairs.addMissingThead("<table><tr><th>A</th></tr><tr><td>1</td></tr></table>")
        assertTrue(fixed, fixed.contains("<thead><tr><th>A</th></tr></thead>") && fixed.contains("<tbody>"))
    }

    @Test fun composerAppliesThemeSizeAndStripsModelCss() {
        val plan = (PdfDocumentPlanParser.parse(json("<style>body{color:red}</style><h1>T</h1><script>x()</script><figure data-slot=\"fig1\"></figure>")) as PdfPlanResult.Ok).plan
        val resolved = PdfAssetResolver.resolve(plan.assetRequests)
        val c = PdfHtmlComposer(source, catalog).compose(plan, "dark_premium", PdfLayoutOptions("Letter", true, print = true, watermark = true, language = "Hindi"), "INFORMATIONAL NOTICE: x", resolved.svgBySlot)
        assertFalse(c.html.contains("color:red") || c.html.contains("x()"))
        assertTrue(c.html.contains("@page { size: letter landscape; }"))
        assertTrue(c.html.contains("lang=\"hi\"") && c.html.contains("Created By Jarvis") && c.html.contains("disclaimer-banner") && c.html.contains("<svg"))
        assertTrue(c.styleId != "dark_premium")
        assertTrue(c.warnings.any { it.contains("screen-first") })
    }

    @Test fun chartAndDiagramResolverRejectBadInputAndStripActiveSvg() {
        assertTrue(PdfAssetResolver.chart("{\"type\":\"line\",\"labels\":[\"a\",\"b\"],\"series\":[{\"name\":\"s\",\"values\":[1,3]}]}")!!.contains("<polyline"))
        assertEquals(null, PdfAssetResolver.chart("{\"labels\":[\"a\"],\"series\":[{\"values\":[1,2]}]}"))
        assertEquals(null, PdfAssetResolver.diagram("no svg here"))
        val svg = PdfAssetResolver.diagram("<svg viewBox=\"0 0 10 10\" onload=\"x()\"><script>a()</script><circle r=\"2\"/></svg>")!!
        assertFalse(svg.contains("script") || svg.contains("onload"))
        assertTrue(svg.contains("max-width:100%"))
    }
}
