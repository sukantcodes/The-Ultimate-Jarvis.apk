package com.jarvis.assistant.provider

import com.google.gson.JsonParser
import com.jarvis.assistant.artifacts.TerminalArtifactDetector
import com.jarvis.assistant.tools.AuditLog
import com.jarvis.assistant.tools.Decision
import com.jarvis.assistant.tools.ExecutorBackend
import com.jarvis.assistant.tools.MapSettings
import com.jarvis.assistant.tools.PermissionPolicy
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.ScriptedConfirmer
import com.jarvis.assistant.tools.SecretRedactor
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolExecutor
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolRegistry
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.tools.Workspace
import com.jarvis.assistant.tools.builtin.FileTools
import com.jarvis.assistant.tools.files.DocumentTools
import com.jarvis.assistant.tools.image.ImageIntent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ModelIndependenceAndChatFixesTest {

    private val tmpRoot: File = Files.createTempDirectory("jarvis-model-ind-test").toFile()
    private val ws = Workspace(tmpRoot)
    private val redactor = SecretRedactor()
    private val store = MemoryStore()
    private val vault = MemoryVault()
    private val transport = FakeTransport()
    private val repo = ProviderRepository(store, vault)
    private val manager = ProviderConfigManager(repo, transport, clock = { 1000L })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private class MemoryChatStore : ChatTurnStore {
        data class Row(val id: String, val user: String, var assistant: String, var state: String = "pending")
        val rows = ArrayList<Row>()
        private var seq = 0
        @Synchronized override fun completedTurns(excludingId: String?) =
            rows.filter { it.state == "done" && it.id != excludingId }.map { StoredTurn(it.id, it.user, it.assistant) }
        @Synchronized override fun begin(displayText: String, attachment: AttachmentRef?): String {
            val r = Row("t${++seq}", displayText, ""); rows += r; return r.id
        }
        @Synchronized override fun updatePartial(id: String, text: String) { rows.first { it.id == id }.assistant = text }
        @Synchronized override fun finish(id: String, text: String) { rows.first { it.id == id }.apply { assistant = text; state = "done" } }
        @Synchronized override fun fail(id: String, partial: String, errorText: String) {
            rows.first { it.id == id }.apply { assistant = if (partial.isBlank()) errorText else "$partial\n\n$errorText"; state = "failed" }
        }
        @Synchronized override fun resetForRetry(id: String): Boolean { rows.firstOrNull { it.id == id }?.apply { assistant = ""; state = "pending" } ?: return false; return true }
        @Synchronized override fun userText(id: String) = rows.firstOrNull { it.id == id }?.user
    }

    @After
    fun tearDown() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        tmpRoot.deleteRecursively()
    }

    @Test
    fun tool_profile_selector_narrows_noisy_tools_without_changing_develop_mode_contract() {
        assertNull(ChatWorkMode.DEVELOP.allowedTools)

        val specs = listOf(
            ToolSpec("write_file", "Write file", listOf(ToolParam("path", required = true)), Risk.WRITE, "files"),
            ToolSpec("delete_path", "Delete path", listOf(ToolParam("path", required = true)), Risk.DESTRUCTIVE, "files"),
            ToolSpec("project_create", "Create project", listOf(ToolParam("name", required = true)), Risk.WRITE, "server"),
            ToolSpec("create_document", "Create doc", listOf(ToolParam("path", required = true)), Risk.WRITE, "documents"),
            ToolSpec("maps_find_nearby", "Find places", emptyList(), Risk.NETWORK, "maps"),
            ToolSpec("study_board_list", "List study board", emptyList(), Risk.READ, "study"),
            ToolSpec("self_improve_inspect", "Self inspect", emptyList(), Risk.READ, "self_improve"),
            ToolSpec("device_set_brightness", "Set brightness", emptyList(), Risk.EXECUTE, "appcontrol")
        )

        val profile = ToolProfileSelector.select(ChatWorkMode.DEVELOP, "Build a 3D Three.js product website", specs)
        val allowed = profile.allowedToolNames!!
        assertTrue("write_file" in allowed)
        assertTrue("delete_path" in allowed)
        assertTrue("project_create" in allowed)
        assertTrue("create_document" in allowed)
        assertFalse("maps_find_nearby" in allowed)
        assertFalse("study_board_list" in allowed)
        assertFalse("self_improve_inspect" in allowed)
        assertFalse("device_set_brightness" in allowed)

        val mapsProfile = ToolProfileSelector.select(ChatWorkMode.DEVELOP, "Find nearby coffee shops on maps", specs)
        assertTrue("maps_find_nearby" in mapsProfile.allowedToolNames!!)
    }

    @Test
    fun structured_fallback_executes_selected_no_tools_model_without_switching_models() = runBlocking {
        val registry = ToolRegistry().apply {
            FileTools.all().forEach(::register)
            DocumentTools.all().forEach(::register)
        }
        val exec = ToolExecutor(
            registry,
            PermissionPolicy(MapSettings()),
            AuditLog(File(tmpRoot, ".a/audit.jsonl"), redactor),
            { ScriptedConfirmer(Decision.ALLOW_ONCE) },
            redactor,
            ws
        )
        val backend = ExecutorBackend(registry, exec)

        val noToolsModel = ModelInfo(
            id = "custom-local-7b",
            capabilities = mapOf(
                Capability.TEXT to CapabilityResult(Support.YES, Evidence.PROBE),
                Capability.TOOLS to CapabilityResult(Support.NO, Evidence.PROBE, "Model has no native tool calling"),
                Capability.IMAGE_INPUT to CapabilityResult(Support.NO, Evidence.PROBE)
            )
        )
        val capProfile = CapabilityPolicy.executionProfile(noToolsModel)
        assertTrue(capProfile.needsStructuredActionFallback)

        val profile = Fixtures.profile(id = "local", model = "custom-local-7b", models = listOf(noToolsModel))
        assertNull(manager.save(profile, Fixtures.KEY))
        transport.onUrl("/models", 200, Fixtures.openAiModels("custom-local-7b"))
        manager.activate("local")

        val modelReply = """
            Creating your site files via JARVIS actions:
            <jarvis_action>{"tool":"write_file","args":{"path":"projects/demo3d/index.html","content":"<!doctype html><html><body><h1>Demo</h1></body></html>"}}</jarvis_action>
            All done.
        """.trimIndent()
        transport.stream(FakeTransport.StreamRule({ true }, Fixtures.sse(modelReply)))

        val chatStore = MemoryChatStore()
        val engine = ProviderChatEngine(
            manager, transport, chatStore, scope, { "SYS" },
            uiThrottleMs = 0,
            toolBackend = { backend },
            workdirProvider = { tmpRoot.absolutePath }
        )
        engine.send("Build a website at projects/demo3d/index.html", mode = ChatWorkMode.DEVELOP)
        withTimeout(5_000) { engine.state.first { it is EngineState.Idle || it is EngineState.Failed } }

        // Model stayed pinned to user's selection AND JARVIS executed its structured write_file action on disk
        val sentBody = JsonParser.parseString(transport.bodyOf(transport.requests.last { it.url.endsWith("/chat/completions") })).asJsonObject
        assertEquals("custom-local-7b", sentBody["model"].asString)
        val created = File(tmpRoot, "projects/demo3d/index.html")
        assertTrue("Structured fallback must create real file on disk", created.isFile)
        assertTrue(created.readText().contains("<h1>Demo</h1>"))
        assertTrue(chatStore.rows[0].assistant.contains("Executed actions (1/1)"))
    }

    @Test
    fun probe_detects_structured_output_without_breaking_legacy_probe_contract() = runBlocking {
        transport.onUrl("/models", 200, Fixtures.openAiModels("m1"))
        transport.addRule({ it.url.endsWith("/chat/completions") }) { req ->
            val body = transport.bodyOf(req)
            if (body.contains("Return strictly valid JSON")) {
                HttpResponse(200, Fixtures.completion("""{"ok":true}"""))
            } else {
                HttpResponse(200, Fixtures.completion("OK"))
            }
        }
        val prober = CapabilityProber(transport)
        val resolved = Fixtures.resolved()
        val legacy = prober.probe(resolved, ModelInfo("m1"))
        assertEquals(Support.YES, legacy.model.support(Capability.TOOLS))
        assertEquals(Support.UNKNOWN, legacy.model.support(Capability.STRUCTURED_OUTPUT))

        val rich = prober.probe(resolved, ModelInfo("m1"), verifyStructuredOutput = true)
        assertEquals(Support.YES, rich.model.support(Capability.STRUCTURED_OUTPUT))
    }

    @Test
    fun image_intent_separates_real_web_image_search_from_ai_image_generation() {
        assertEquals(ImageIntent.Kind.NONE, ImageIntent.classify("search real photos of neon Tokyo streets", false))
        assertEquals(ImageIntent.Kind.NONE, ImageIntent.classify("find multiple stock wallpapers of mountains", false))
        assertEquals(ImageIntent.Kind.NONE, ImageIntent.classify("fetch CC0 pictures of marble textures", false))
        assertEquals(ImageIntent.Kind.GENERATE, ImageIntent.classify("generate an image of a cyberpunk car", false))
    }

    @Test
    fun terminal_artifact_detector_recognizes_odf_and_3d_formats_and_skips_secrets() {
        val odtFile = File(tmpRoot, "brief.odt").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val glbFile = File(tmpRoot, "hero.glb").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val secretFile = File(tmpRoot, "server.pem").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val found = TerminalArtifactDetector.detectCreatedOrUpdatedFiles(
            beforeSnapshot = null,
            roots = listOf(tmpRoot),
            commandOutputTexts = listOf("Saved ${odtFile.name} and ${glbFile.name} alongside ${secretFile.name}")
        )
        val names = found.map { it.name }.toSet()
        assertTrue("brief.odt" in names)
        assertTrue("hero.glb" in names)
        assertFalse("server.pem" in names)
    }

    @Test
    fun local_task_intelligence_resolves_single_vs_modular_conflict_for_3d_requests() {
        val simpleWeb = LocalTaskIntelligence.classify("Build a sleek Three.js 3D product viewer landing site", ChatWorkMode.DEVELOP)
        assertFalse(simpleWeb.directive.contains("no npm/build chain needed.\n- NEVER split"))
        assertTrue(simpleWeb.directive.contains("project_validate_browser"))
        assertTrue(simpleWeb.directive.contains("three@0.187.0"))
    }
}
