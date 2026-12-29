package com.jarvis.assistant.comm

import com.jarvis.assistant.comm.whatsapp.WhatsAppRuntimeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * Guarantees there is ONE canonical WhatsApp MCP installer & patch across `cloud-worker/` and
 * Android `assets/`, with persistent build caching and zero false-success `doctor || true`.
 */
class WhatsAppTermuxInstallerParityTest {

    private fun repoRoot(): File {
        var cur: File? = File(System.getProperty("user.dir") ?: ".")
        while (cur != null) {
            if (File(cur, "cloud-worker/edouard-whatsapp-mcp/install-termux.sh").isFile) return cur
            cur = cur.parentFile
        }
        error("Could not locate repository root from user.dir=${System.getProperty("user.dir")}")
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }

    @Test
    fun assetInstallerAndPatchMatchCanonicalFilesByteForByte() {
        val root = repoRoot()
        val canonInstaller = File(root, "cloud-worker/edouard-whatsapp-mcp/install-termux.sh")
        val assetInstaller = File(root, "app/src/main/assets/whatsapp_mcp/install-termux.sh")
        assertTrue("asset install-termux.sh must exist", assetInstaller.isFile)
        assertEquals("install-termux.sh diverged from canonical copy", sha256(canonInstaller), sha256(assetInstaller))

        val canonPatch = File(root, "cloud-worker/edouard-whatsapp-mcp/patches/0001-jarvis-qr-output.patch")
        val assetPatch = File(root, "app/src/main/assets/whatsapp_mcp/0001-jarvis-qr-output.patch")
        assertTrue("asset patch must exist", assetPatch.isFile)
        assertEquals("QR patch diverged from canonical copy", sha256(canonPatch), sha256(assetPatch))
    }

    @Test
    fun canonicalInstallerEnforcesStrictDoctorAndPersistentCaching() {
        val root = repoRoot()
        val script = File(root, "cloud-worker/edouard-whatsapp-mcp/install-termux.sh").readText()
        assertFalse("Must never mask doctor failures with || true", script.contains("doctor || true"))
        assertFalse("Must never run cargo clean during normal install/repair", script.contains("cargo clean"))
        assertTrue("Must persist GOMODCACHE", script.contains("export GOMODCACHE="))
        assertTrue("Must persist GOCACHE", script.contains("export GOCACHE="))
        assertTrue("Must persist CARGO_HOME", script.contains("export CARGO_HOME="))
        assertTrue("Must persist CARGO_TARGET_DIR", script.contains("export CARGO_TARGET_DIR="))
        assertTrue("Must emit bridge fingerprint caching", script.contains("JARVIS_CACHE:bridge=hit"))
        assertTrue("Must emit mcp fingerprint caching", script.contains("JARVIS_CACHE:mcp=hit"))
    }

    @Test
    fun parseInstallMetaExtractsCacheAndTimings() {
        val out = "ok\nJARVIS_META:bridge_cache=hit mcp_cache=miss bridge_ms=0 mcp_ms=48210 doctor=ok arch=aarch64\nJARVIS_INSTALL:ok"
        val meta = WhatsAppRuntimeParser.parseInstallMeta(out)
        assertNotNull(meta)
        assertEquals("hit", meta!!.bridgeCache)
        assertEquals("miss", meta.mcpCache)
        assertEquals(0L, meta.bridgeMs)
        assertEquals(48210L, meta.mcpMs)
        assertTrue(meta.doctorOk)
        assertEquals("aarch64", meta.arch)
    }

    @Test
    fun canonicalInstallerUsesPrebuiltAndroidBinariesWithChecksumAndCappedFallback() {
        val root = repoRoot()
        val script = File(root, "cloud-worker/edouard-whatsapp-mcp/install-termux.sh").readText()
        assertTrue("Must download prebuilt release binaries first", script.contains("JARVIS_STAGE:downloading_prebuilt"))
        assertTrue("Must verify SHA256SUMS strictly", script.contains("SHA256SUMS") && script.contains("prebuilt_sha256_mismatch"))
        assertTrue("Must cap Go parallelism in fallback build", script.contains("GOMAXPROCS="))
        assertTrue("Must cap Cargo parallelism in fallback build", script.contains("CARGO_BUILD_JOBS="))
        assertTrue("Must install clang/make/pkg-config in fallback build", script.contains("\"clang\"") && script.contains("\"make\"") && script.contains("\"pkg-config\""))

        val out = "JARVIS_META:bridge_cache=prebuilt mcp_cache=prebuilt_hit bridge_ms=3200 mcp_ms=0 doctor=ok arch=aarch64\nJARVIS_INSTALL:ok"
        val meta = WhatsAppRuntimeParser.parseInstallMeta(out)
        assertNotNull(meta)
        assertEquals("prebuilt", meta!!.bridgeCache)
        assertEquals("prebuilt_hit", meta.mcpCache)
        assertEquals(3200L, meta.bridgeMs)
        assertTrue(meta.doctorOk)
    }
}
