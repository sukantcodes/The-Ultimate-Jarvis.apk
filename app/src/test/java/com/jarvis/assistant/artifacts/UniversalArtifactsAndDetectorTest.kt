package com.jarvis.assistant.artifacts

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.gmail.SkillHubStorage
import com.jarvis.assistant.provider.ApiKeySecret
import com.jarvis.assistant.provider.FakeTransport
import com.jarvis.assistant.provider.HttpResponse
import com.jarvis.assistant.provider.KeyVault
import com.jarvis.assistant.tools.web.ConfigurableSearchProvider
import com.jarvis.assistant.tools.web.DuckDuckGoHtmlSearch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UniversalArtifactsAndDetectorTest {

    private lateinit var wsRoot: File

    private class MemVault : KeyVault {
        private val map = HashMap<String, String>()
        override val available = true
        override val lastError: String? = null
        override fun load(profileId: String) = map[profileId]?.let { ApiKeySecret.of(it) }
        override fun store(profileId: String, key: String): Boolean { map[profileId] = key; return true }
        override fun delete(profileId: String) { map.remove(profileId) }
    }

    @Before
    fun setUp() {
        wsRoot = Files.createTempDirectory("jarvis-artifact-detector").toFile()
    }

    @After
    fun tearDown() {
        wsRoot.deleteRecursively()
    }

    @Test
    fun terminalArtifactDetectorCapturesNewDeliverablesAndExcludesSecretOrInternalFiles() {
        val before = TerminalArtifactDetector.snapshotRoots(listOf(wsRoot))

        val zipFile = File(wsRoot, "project_bundle.zip").apply { writeBytes(byteArrayOf(0x50, 0x4B, 3, 4)) }
        val htmlFile = File(wsRoot, "dist/report.html").apply { parentFile?.mkdirs(); writeText("<html><body>Report</body></html>") }
        File(wsRoot, ".env").apply { writeText("SECRET=123456") }
        File(wsRoot, "service_token.json").apply { writeText("{}") }
        File(wsRoot, ".jarvis/audit.jsonl").apply { parentFile?.mkdirs(); writeText("{}") }

        val detected = TerminalArtifactDetector.detectCreatedOrUpdatedFiles(
            beforeSnapshot = before,
            roots = listOf(wsRoot),
            commandOutputTexts = listOf("Packaged output into project_bundle.zip and dist/report.html; ignored /nonexistent/file.pdf")
        )

        val names = detected.map { it.name }.toSet()
        assertTrue(zipFile.name in names)
        assertTrue(htmlFile.name in names)
        assertFalse(".env" in names)
        assertFalse("service_token.json" in names)
        assertFalse("audit.jsonl" in names)
        assertFalse("file.pdf" in names)
    }

    @Test
    fun legacyChatTurnJsonWithoutArtifactsDeserializesSafely() {
        val legacyJson = """
            [
              {
                "id": "turn-1",
                "userTranscript": "Hello",
                "jarvisResponse": "Hi there!",
                "timestamp": 1700000000000
              }
            ]
        """.trimIndent()
        val type = object : TypeToken<List<ChatTurn>>() {}.type
        val loaded: List<ChatTurn> = Gson().fromJson(legacyJson, type)
        assertEquals(1, loaded.size)
        assertTrue(loaded[0].resolvedFileArtifacts.isEmpty())
        assertTrue(loaded[0].resolvedEmailActions.isEmpty())
    }

    @Test
    fun configurableSearchProviderUsesGoogleCustomSearchWhenEnabledElseDuckDuckGo() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val storage = SkillHubStorage(ctx, vault = MemVault())
        storage.saveCustomSearchConfig("AIzaCseKey1234567890", "engine_1", enabled = true)

        val fake = FakeTransport().apply {
            addRule({ it.url.contains("customsearch.googleapis.com") }) {
                HttpResponse(200, """{"items":[{"title":"Google Hit","link":"https://example.org/doc","snippet":"Verified hit"}]}""")
            }
            addRule({ it.url.contains("duckduckgo.com") }) {
                HttpResponse(200, """<html><a class="result__a" href="https://ddg.example/hit">DDG Hit</a><span class="result__snippet">Fallback hit</span></html>""")
            }
        }

        val provider = ConfigurableSearchProvider(ctx, fake, DuckDuckGoHtmlSearch(fake), storage = storage)
        val googleHits = provider.search("Jarvis report", 3)
        assertEquals(1, googleHits.size)
        assertEquals("Google Hit", googleHits.single().title)

        // Disable CSE -> falls back cleanly to DuckDuckGo
        storage.setCustomSearchEnabled(false)
        val ddgHits = provider.search("Jarvis report", 3)
        assertEquals(1, ddgHits.size)
        assertEquals("DDG Hit", ddgHits.single().title)
    }
}
