package com.jarvis.assistant.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies the shipped Ultron 3D orb HTML asset keeps its offline Three.js bundle,
 * Android WebView JS bridge contract, Adreno-safe GLSL shader rules, and true 3D PBR pipeline.
 */
class UltronOrbAssetTest {

    private fun assetFile(name: String): File = listOf(
        File("src/main/assets/$name"),
        File("app/src/main/assets/$name")
    ).firstOrNull { it.isFile }
        ?: error("Asset $name not found from ${File(".").absolutePath}")

    @Test
    fun offlineAssetsExistAndRequireNoExternalCdn() {
        val ultron = assetFile("ultron_orb.html")
        val threeJs = assetFile("three.min.js")
        assertTrue(threeJs.length() > 100_000L)

        val html = ultron.readText(Charsets.UTF_8)
        assertTrue("Must load bundled offline three.min.js", html.contains("<script src=\"three.min.js\"></script>"))
        assertTrue("Must contain <head> for OrbPerformanceGovernor injection", Regex("<head[^>]*>", RegexOption.IGNORE_CASE).containsMatchIn(html))
        assertFalse("Must not depend on external CDNs", html.contains("https://cdn") || html.contains("https://unpkg") || html.contains("https://esm.sh"))
    }

    @Test
    fun exposesCompleteJarvisOrbBridgeApi() {
        val html = assetFile("ultron_orb.html").readText(Charsets.UTF_8)
        val requiredMethods = listOf(
            "setState",
            "setWorking",
            "setAppTheme",
            "setTheme",
            "setColors",
            "setGlow",
            "setSpeed",
            "setScale",
            "setHue",
            "setExternalAudio",
            "setAudioLevel",
            "setAudioBands",
            "pulse",
            "react",
            "setZoom",
            "resetZoom",
            "setTransparent",
            "setUI",
            "setBackground",
            "setStyle"
        )
        assertTrue("Must define window.JarvisOrb", html.contains("window.JarvisOrb"))
        for (method in requiredMethods) {
            assertTrue("Missing JarvisOrb.$method bridge method", html.contains("$method:"))
        }
    }

    @Test
    fun usesTrue3dPbrAndAdrenoSafeShaders() {
        val html = assetFile("ultron_orb.html").readText(Charsets.UTF_8)
        // True 3D PBR + sculptural geometry checks
        for (token in listOf("PMREMGenerator", "MeshPhysicalMaterial", "ACESFilmicToneMapping", "InstancedMesh", "ExtrudeGeometry", "TubeGeometry")) {
            assertTrue("Missing 3D feature $token", html.contains(token))
        }
        // Adreno/Mali WebGL1 safety: verify actual GLSL shader strings (not comments) avoid precision/derivatives
        val script = html.substringAfter("<script>").substringBefore("</script>")
        val shaderStrings = Regex("const\\s+\\w*(Vertex|Fragment)Shader\\s*=\\s*`([\\s\\S]*?)`")
            .findAll(script)
            .map { it.groupValues[2] }
            .toList()
        assertTrue("Expected custom GLSL shaders", shaderStrings.size >= 10)
        for (shader in shaderStrings) {
            assertFalse("Shaders must not use dFdx/dFdy derivatives", Regex("\\b(dFdx|dFdy|fwidth)\\b").containsMatchIn(shader))
            assertFalse("Shaders must not inject duplicate precision headers", Regex("\\bprecision\\s+(lowp|mediump|highp)\\b").containsMatchIn(shader))
        }
        assertFalse("Materials must avoid bumpMap derivatives on instanced meshes", script.contains("bumpMap"))
    }
}
