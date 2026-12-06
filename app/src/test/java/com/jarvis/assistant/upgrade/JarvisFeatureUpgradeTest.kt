package com.jarvis.assistant.upgrade

import com.google.gson.JsonObject
import com.jarvis.assistant.presentation.AnimationSpec
import com.jarvis.assistant.presentation.DeckPreset
import com.jarvis.assistant.presentation.ElementAnimationType
import com.jarvis.assistant.presentation.PresentationAiEngine
import com.jarvis.assistant.presentation.PresentationPptxExporter
import com.jarvis.assistant.provider.ApiKeySecret
import com.jarvis.assistant.provider.AuthSpec
import com.jarvis.assistant.provider.AuthMethod
import com.jarvis.assistant.provider.ChatRequest
import com.jarvis.assistant.provider.ChatRole
import com.jarvis.assistant.provider.ChatMessage
import com.jarvis.assistant.provider.ModelInfo
import com.jarvis.assistant.provider.PromptDomainKind
import com.jarvis.assistant.provider.PromptEngineer
import com.jarvis.assistant.provider.ProviderProfile
import com.jarvis.assistant.provider.ProviderProtocol
import com.jarvis.assistant.provider.ResolvedProvider
import com.jarvis.assistant.provider.TaskTimeEstimator
import com.jarvis.assistant.provider.TimeBudgetDirective
import com.jarvis.assistant.provider.ToolChatLoop
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolBackend
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.tools.files.DocumentExtractor
import com.jarvis.assistant.tools.files.DocumentGenerator
import com.jarvis.assistant.tools.files.FileSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream

class JarvisFeatureUpgradeTest {

    @Test
    fun taskTimeEstimatorRecommendsValidBudgetsAcrossDomains() {
        val simpleDoc = TaskTimeEstimator.analyze("Create a clean monthly PDF summary report")
        assertTrue(simpleDoc.recommendedMinutes in TaskTimeEstimator.BUDGET_OPTIONS)
        assertEquals(5, simpleDoc.recommendedMinutes)

        val richWeb = TaskTimeEstimator.analyze("Build a full-stack interactive 3D e-commerce dashboard website with database")
        assertTrue(richWeb.recommendedMinutes in TaskTimeEstimator.BUDGET_OPTIONS)
        assertTrue(richWeb.recommendedMinutes >= 15)

        val largeDeck = TaskTimeEstimator.analyze("Create a 12 slides presentation for Series A investors")
        assertTrue(largeDeck.recommendedMinutes >= 10)
        assertTrue(TaskTimeEstimator.spokenRecommendation("Create a cafe website").contains("recommend"))
    }

    @Test
    fun promptEngineerProducesRichElaboratedMultiSectionSpecs() = runBlocking {
        val webSpec = PromptEngineer.engineer("create a luxury bakery website")
        assertEquals(PromptDomainKind.WEBSITE, webSpec.domain)
        assertTrue("Expected rich detailed prompt (>600 chars)", webSpec.enhancedPrompt.length > 600)
        assertTrue(webSpec.enhancedPrompt.contains("Visual System"))
        assertTrue(webSpec.enhancedPrompt.contains("Verification"))

        val sheetSpec = PromptEngineer.engineer("create an excel quarterly budget workbook")
        assertEquals(PromptDomainKind.DOCUMENT, sheetSpec.domain)
        assertTrue(sheetSpec.enhancedPrompt.contains("Overview"))
        assertTrue(sheetSpec.enhancedPrompt.contains("Excel"))

        val strictDirective = TimeBudgetDirective.text(5)
        assertTrue(strictDirective.contains("5 MINUTES HARD COMPLETION TARGET"))
        assertTrue(strictDirective.contains("100%"))
    }

    @Test
    fun toolChatLoopEnforcesStrictDeadlineWithoutAbandoningDeliverables() = runBlocking {
        val executed = ArrayList<String>()
        val backend = object : ToolBackend {
            override fun specs(): List<ToolSpec> = listOf(
                ToolSpec("read_file", "Read", listOf(ToolParam("path", required = true)), Risk.READ, "files"),
                ToolSpec("create_document", "Create", listOf(ToolParam("path", required = true)), Risk.WRITE, "documents")
            )

            override suspend fun execute(call: ToolCall): ToolResult {
                executed += call.name
                return if (call.name == "create_document") {
                    ToolResult.Ok("Created", listOf(ToolArtifact("report.pdf", "report.pdf", "application/pdf")))
                } else {
                    ToolResult.Ok("file text")
                }
            }
        }

        val loop = object : ToolChatLoop(backend) {
            var roundIdx = 0
            override fun newState(request: ChatRequest): Any = Any()
            override suspend fun round(request: ChatRequest, state: Any?, results: List<Pair<ToolCall, String>>): Round {
                roundIdx++
                return when (roundIdx) {
                    1 -> Round(
                        text = "",
                        calls = listOf(
                            ToolCall("c1", "read_file", JsonObject().apply { addProperty("path", "notes.txt") }, "test"),
                            ToolCall("c2", "create_document", JsonObject().apply { addProperty("path", "report.pdf") }, "test")
                        ),
                        state = state
                    )
                    else -> Round("Completed and delivered report.pdf on time.", emptyList(), state)
                }
            }
        }
        // Trigger already-elapsed deadline so read_file is short-circuited while create_document still delivers cleanly.
        loop.startedAtMs = System.currentTimeMillis() - 300_000L
        loop.budgetMinutes = 5
        loop.deadlineMs = System.currentTimeMillis() - 10L

        val provider = ResolvedProvider(
            profileId = "p1",
            name = "Test",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://example.com",
            auth = AuthSpec(AuthMethod.BEARER, "", ApiKeySecret("k".toCharArray())),
            modelId = "gpt-test",
            model = ModelInfo("gpt-test"),
            realtimeUrl = "",
            sttModelId = "",
            settings = emptyMap()
        )
        val res = loop.run(ChatRequest(provider, "sys", listOf(ChatMessage(ChatRole.USER, "build"))), "test")
        assertNull(res.stoppedEarly)
        assertTrue("read_file should be skipped once deadline elapsed", "read_file" !in executed)
        assertTrue("create_document should still finish & deliver", "create_document" in executed)
        assertEquals(1, res.artifacts.size)
    }

    @Test
    fun excelDesignerComputesCustomRowHeightsAndGenerousColumnWidths() {
        val gen = DocumentGenerator(DocumentExtractor())
        val longDesc = "Comprehensive quarterly cloud infrastructure provisioning, security auditing, multi-region failover validation, and latency optimization across clusters."
        val csv = buildString {
            appendLine("theme: emerald")
            appendLine("=== Q4 Budget")
            appendLine("Item Description With Clear Heading,Category Tag,Unit Cost USD,Units,Line Total,Target Date,StatusTag")
            appendLine("\"$longDesc\",Infrastructure,\$12500.50,4,=C2*D2,2026-12-05,Done")
            appendLine("Database migration and schema tuning,Engineering,\$8400.00,2,=C3*D3,2026-12-10,Pending")
            appendLine("Compliance audit and load testing report,Operations,\$4200.00,3,=C4*D4,2026-12-15,Overdue")
        }
        val bytes = gen.create("budget.xlsx", csv).bytes
        val entries = HashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (e.name.endsWith(".xml")) entries[e.name] = z.readBytes().toString(Charsets.UTF_8)
                e = z.nextEntry
            }
        }
        val sheetXml = entries["xl/worksheets/sheet1.xml"]!!
        // Row 1 (header) and wrapped longDesc row must specify customHeight="1" with tall calculated height
        assertTrue(sheetXml.contains("customHeight=\"1\""))
        val row2Match = Regex("""<row r="2" ht="([\d.]+)" customHeight="1">""").find(sheetXml)
        assertTrue("Expected custom row height on long wrapped row", row2Match != null)
        val row2Height = row2Match!!.groupValues[1].toDouble()
        assertTrue("Wrapped multi-line row height ($row2Height) must exceed single-line height", row2Height >= 45.0)

        // Column widths should auto-size cleanly up to cap without tiny overlap
        val col1Match = Regex("""<col min="1" max="1" width="(\d+)" customWidth="1"/>""").find(sheetXml)
        assertTrue(col1Match != null && col1Match.groupValues[1].toInt() >= 40)

        val stylesXml = entries["xl/styles.xml"]!!
        assertTrue(stylesXml.contains("horizontal=\"right\""))
        assertTrue(stylesXml.contains("wrapText=\"1\""))
    }

    @Test
    fun pptxExportsFiveSecondAutoAdvanceAndVariedAnimations() {
        val dir = Files.createTempDirectory("pptx-timing-test").toFile()
        try {
            val engine = PresentationAiEngine(File(dir, "drafts"))
            val deck = runBlocking { engine.generateDeck("Autonomous Space Telemetry", slideCount = 5, preset = DeckPreset.QUANTUM_NEON) }
            val pptx = File(dir, "space.pptx")
            PresentationPptxExporter.exportToFile(deck, pptx)

            val entries = HashMap<String, String>()
            ZipInputStream(pptx.inputStream()).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    if (e.name.startsWith("ppt/slides/slide") && e.name.endsWith(".xml")) {
                        entries[e.name] = z.readBytes().toString(Charsets.UTF_8)
                    }
                    e = z.nextEntry
                }
            }
            val slide1 = entries["ppt/slides/slide1.xml"]!!
            assertTrue("Expected 5-second advTm on transition", slide1.contains("advTm=\"5000\""))
            assertTrue("Expected timing animations", slide1.contains("<p:timing>"))

            val gen = DocumentGenerator(DocumentExtractor())
            val mdPptx = gen.create("deck.pptx", "# Mission Brief\nOverview\n---\n## Metrics\n- 99.9% | Uptime\n- 12ms | Latency").bytes
            ZipInputStream(ByteArrayInputStream(mdPptx)).use { z ->
                var e = z.nextEntry
                var foundAdv = false
                while (e != null) {
                    if (e.name == "ppt/slides/slide1.xml") {
                        foundAdv = z.readBytes().toString(Charsets.UTF_8).contains("advTm=\"5000\"")
                    }
                    e = z.nextEntry
                }
                assertTrue("Expected SlideDesigner PPTX to include advTm=\"5000\"", foundAdv)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun assetsEnforceFiveSecondPlayerAutoAdvanceAndGridWindowing() {
        val playerJs = File("src/main/assets/pptx_player/player.js").readText()
        assertTrue(playerJs.contains("DEFAULT_ADVANCE_GAP_MS = 5000"))
        assertTrue(playerJs.contains("setPlaying(true)"))
        assertTrue(playerJs.contains("ensureChoreography()"))

        val gridJs = File("src/main/assets/xlsx_grid/grid.js").readText()
        assertTrue(gridJs.contains("BUF_R"))
        assertTrue(gridJs.contains("translate3d("))
        assertTrue(gridJs.contains("cfStyles"))
    }
}
