package com.jarvis.assistant.creation.web3d

import com.google.gson.JsonParser
import com.jarvis.assistant.creation.assets.AssetDiscoveryTools
import com.jarvis.assistant.creation.skills.LicenseStatus
import com.jarvis.assistant.tools.AuditLog
import com.jarvis.assistant.tools.Decision
import com.jarvis.assistant.tools.MapSettings
import com.jarvis.assistant.tools.PermissionPolicy
import com.jarvis.assistant.tools.ScriptedConfirmer
import com.jarvis.assistant.tools.SecretRedactor
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.Workspace
import com.jarvis.assistant.tools.server.LocalServer
import com.jarvis.assistant.tools.server.ProjectBuilder
import com.jarvis.assistant.tools.server.ProjectScaffolder
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class Web3DEngineAndValidationTest {

    private val tmpRoot: File = Files.createTempDirectory("jarvis-web3d-test").toFile()
    private val ws = Workspace(tmpRoot)
    private val ctx = object : ToolContext { override val workspace: Workspace = ws }

    @After
    fun tearDown() {
        tmpRoot.deleteRecursively()
    }

    @Test
    fun registry_pins_all_12_3d_animation_libraries_with_accurate_licenses() {
        val libs = Web3DEngineRegistry.libraries
        assertEquals(12, libs.size)
        val three = Web3DEngineRegistry.find("three")!!
        assertEquals("0.187.0", three.pinnedVersion)
        assertEquals("MIT", three.licenseSpdx)

        val gsap = Web3DEngineRegistry.find("gsap")!!
        assertEquals(LicenseStatus.STANDARD_NON_COMMERCIAL_CAVEAT, gsap.licenseStatus)

        val p5 = Web3DEngineRegistry.find("p5")!!
        assertEquals(LicenseStatus.COPYLEFT_LGPL, p5.licenseStatus)

        val importMap = Web3DEngineRegistry.importMapJson(includeLenis = true, includeMotion = true)
        assertTrue(importMap.contains("three@0.187.0"))
        assertTrue(importMap.contains("lenis@1.3.30"))

        val pkgJson = Web3DEngineRegistry.generateViteR3fPackageJson(
            "Cyber Showroom", includePhysics = true, includePostprocessing = true
        )
        assertTrue(pkgJson.contains("@react-three/fiber"))
        assertTrue(pkgJson.contains("@react-three/drei"))
        assertTrue(pkgJson.contains("@react-three/rapier"))
        assertTrue(pkgJson.contains("@react-three/postprocessing"))
    }

    @Test
    fun showcase_3d_and_product_viewer_templates_pass_http_server_and_3d_validation() = runBlocking {
        val showcaseDir = ws.project("studio-3d")
        val files = ProjectScaffolder.create(showcaseDir, ProjectScaffolder.Template.SHOWCASE_3D, "Orbital Studio")
        assertTrue("Expected modular src/scene.js", "src/scene.js" in files)
        assertTrue("Expected modular src/main.js", "src/main.js" in files)

        val viewerDir = ws.project("configurator-3d")
        ProjectScaffolder.create(viewerDir, ProjectScaffolder.Template.PRODUCT_VIEWER_3D, "Acoustic Lens")

        val report1 = WebPreviewValidator.validate(showcaseDir, appContext = null, nodeAvailable = false)
        assertTrue(report1.format(), report1.ok)
        assertTrue(report1.httpChecks.all { it.ok && it.code == 200 })
        assertTrue(report1.web3dChecklist.any { it.contains("context-loss") })
        assertTrue(report1.web3dChecklist.any { it.contains("dispose()") })
        assertTrue(report1.web3dChecklist.any { it.contains("prefers-reduced-motion") })

        val report2 = WebPreviewValidator.validate(viewerDir, appContext = null, nodeAvailable = false)
        assertTrue(report2.format(), report2.ok)

        // Verify LocalServer 3D MIME mappings
        assertEquals("model/gltf-binary", LocalServer.mimeFor("hero.glb"))
        assertEquals("model/gltf+json", LocalServer.mimeFor("scene.gltf"))
        assertEquals("image/vnd.radiance", LocalServer.mimeFor("studio.hdr"))
        assertEquals("text/javascript; charset=utf-8", LocalServer.mimeFor("app.tsx"))
    }

    @Test
    fun builder_catches_unbuilt_tsx_projects_and_missing_local_imports() {
        val unbuiltDir = ws.project("vite-raw")
        File(unbuiltDir, "package.json").writeText("""{"name":"v","scripts":{"build":"vite build"}}""")
        File(unbuiltDir, "index.html").writeText("<!doctype html><html><body><div id='root'></div><script type='module' src='/src/main.tsx'></script></body></html>")
        assertTrue(ProjectBuilder.isUnbuiltSourceProject(unbuiltDir))
        val checkUnbuilt = ProjectBuilder.check(unbuiltDir, nodeAvailable = true)
        assertFalse(checkUnbuilt.ok)
        assertTrue(checkUnbuilt.problems.any { it.contains("unbuilt TypeScript/JSX") })

        // Once built into dist/index.html cleanly, isUnbuiltSourceProject flips false
        val distDir = File(unbuiltDir, "dist").apply { mkdirs() }
        File(distDir, "index.html").writeText("<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head><body>Built</body></html>")
        assertFalse(ProjectBuilder.isUnbuiltSourceProject(unbuiltDir))
    }

    @Test
    fun glb_inspector_parses_real_binary_glb_and_detects_corrupt_or_missing_assets() {
        val gltfJson = """
            {
              "asset": { "version": "2.0", "generator": "JarvisTest" },
              "scenes": [ { "nodes": [0] } ],
              "nodes": [ { "mesh": 0 } ],
              "meshes": [ { "primitives": [ { "attributes": { "POSITION": 0 }, "indices": 1 } ] } ],
              "accessors": [ { "count": 4200 }, { "count": 9000 } ],
              "materials": [ { "name": "BrushedTitanium" } ],
              "textures": [ {} ],
              "animations": [ { "name": "IdleFloat" } ],
              "extensionsUsed": [ "KHR_draco_mesh_compression" ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val paddedLen = ((gltfJson.size + 3) / 4) * 4
        val paddedJson = gltfJson + ByteArray(paddedLen - gltfJson.size) { 0x20 }
        val totalSize = 12 + 8 + paddedJson.size
        val glb = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x46546C67) // glTF
            putInt(2)          // v2
            putInt(totalSize)
            putInt(paddedJson.size)
            putInt(0x4E4F534A) // JSON
            put(paddedJson)
        }.array()

        val glbFile = File(tmpRoot, "model.glb").apply { writeBytes(glb) }
        val report = GlbAssetInspector.inspect(glbFile)
        assertTrue(report.ok)
        assertEquals(1, report.meshes)
        assertEquals(4200L, report.estimatedVertices)
        assertEquals(3000L, report.estimatedTriangles)
        assertEquals(listOf("BrushedTitanium"), report.materials)
        assertEquals(listOf("IdleFloat"), report.animations)
        assertTrue(report.optimizationHints.any { it.contains("DRACOLoader") })

        val badGlb = File(tmpRoot, "broken.glb").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        assertFalse(GlbAssetInspector.inspect(badGlb).ok)
    }

    @Test
    fun asset_discovery_and_web_image_search_verify_licenses_without_hallucinating_urls() = runBlocking {
        // Minimal valid 1x1 PNG bytes
        val validPng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
            0x08, 0x02, 0x00, 0x00, 0x00, 0x90.toByte(), 0x77, 0x53, 0xDE.toByte()
        )
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.startsWith("/openverse/images/") -> MockResponse().setResponseCode(200).setBody(
                        """{"results":[
                            {"title":"Neon Skyline","url":"${server.url("/img/1.png")}","foreign_landing_url":"https://commons.wikimedia.org/wiki/File:Neon.png","license":"cc0","creator":"Alice"},
                            {"title":"Cyber Alley","url":"${server.url("/img/2.png")}","foreign_landing_url":"https://openverse.org/image/2","license":"by","creator":"Bob"}
                        ]}"""
                    )
                    p.startsWith("/img/") -> MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "image/png")
                        .setBody(Buffer().write(validPng))
                    p.startsWith("/polyhaven/assets") -> MockResponse().setResponseCode(200).setBody(
                        """{"brushed_steel":{"name":"Brushed Steel","categories":["metal"],"tags":["pbr","steel"]}}"""
                    )
                    else -> MockResponse().setResponseCode(500)
                }
            }
        }
        server.start()
        try {
            val tools = AssetDiscoveryTools.all(
                net = AssetDiscoveryTools.DefaultNetClient(allowHttpLocalhostOnly = true),
                openverseBaseUrl = server.url("/openverse").toString(),
                polyhavenBaseUrl = server.url("/polyhaven").toString()
            ).associateBy { it.spec.name }

            val imgRes = tools.getValue("image_search_web").run(
                JsonParser.parseString("""{"query":"neon city","count":2}""").asJsonObject,
                ctx
            )
            assertTrue(imgRes.text, imgRes.isOk)
            val ok = imgRes as com.jarvis.assistant.tools.ToolResult.Ok
            assertEquals(2, ok.artifacts.size)
            assertTrue(File(ws.root, "downloads/web_images/neon-city/ATTRIBUTION.md").isFile)

            val assetRes = tools.getValue("asset_search").run(
                JsonParser.parseString("""{"query":"steel","type":"textures"}""").asJsonObject,
                ctx
            )
            assertTrue(assetRes.text, assetRes.isOk)
            assertTrue(assetRes.text.contains("CC0-1.0"))

            ProjectScaffolder.create(ws.project("steel-showcase"), ProjectScaffolder.Template.SHOWCASE_3D, "Steel")
            val impRes = tools.getValue("asset_import").run(
                JsonParser.parseString("""{"url":"${server.url("/img/1.png")}","project":"steel-showcase","filename":"textures/steel.png","license":"CC0-1.0","attribution":"Poly Haven"}""").asJsonObject,
                ctx
            )
            assertTrue(impRes.text, impRes.isOk)
            assertTrue(File(ws.project("steel-showcase"), "assets/textures/steel.png").isFile)
            assertTrue(File(ws.project("steel-showcase"), "ATTRIBUTION.md").readText().contains("CC0-1.0"))

            // Failing API endpoint must fail honestly, never inventing URLs
            val failTools = AssetDiscoveryTools.all(
                net = AssetDiscoveryTools.DefaultNetClient(allowHttpLocalhostOnly = true),
                openverseBaseUrl = server.url("/fail").toString()
            ).associateBy { it.spec.name }
            val failRes = failTools.getValue("image_search_web").run(
                JsonParser.parseString("""{"query":"fail"}""").asJsonObject,
                ctx
            )
            assertFalse(failRes.isOk)
            assertTrue(failRes.text.contains("No placeholder URLs invented"))
        } finally {
            server.shutdown()
        }
    }
}
