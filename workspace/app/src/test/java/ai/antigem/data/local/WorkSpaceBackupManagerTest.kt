package ai.antigem.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WorkSpaceBackupManagerTest {

    @Test
    fun excludesSecretsByDefaultAndAllowsExplicitOptIn() {
        val suites = mapOf(
            "agent_prefs" to mapOf(
                "model_default" to "claude-3.7",
                "api_key_anthropic" to "sk-ant-secret",
                "refresh_token" to "tok-123"
            ),
            "private_space" to mapOf(
                "master_key_hash" to "abc"
            )
        )

        val (safeObj, safeCount, skippedSafe) = WorkSpaceBackupManager.buildBundleJson(suites, includeSecrets = false)
        assertEquals(1, safeCount)
        assertEquals(3, skippedSafe)
        assertFalse(safeObj.has("private_space"))
        assertTrue(safeObj.getJSONObject("agent_prefs").has("model_default"))
        assertFalse(safeObj.getJSONObject("agent_prefs").has("api_key_anthropic"))

        val (fullObj, fullCount, skippedFull) = WorkSpaceBackupManager.buildBundleJson(suites, includeSecrets = true)
        assertEquals(4, fullCount)
        assertEquals(0, skippedFull)
        assertTrue(fullObj.has("private_space"))
    }

    @Test
    fun writesValidatesAndRejectsForeignPackageBackups() {
        val dir = java.nio.file.Files.createTempDirectory("ws-backup-test").toFile()
        try {
            val outZip = File(dir, "workspace_settings_test.zip")
            val res = WorkSpaceBackupManager.writeBackupZip(
                targetFile = outZip,
                packageId = "ai.jarrvis",
                versionName = "2.0.8",
                versionCode = 161,
                suites = mapOf("agent_prefs" to mapOf("theme" to "obsidian")),
                includeSecrets = false
            )
            assertEquals(1, res.suiteCount)
            assertEquals(1, res.keyCount)

            val preview = WorkSpaceBackupManager.inspectBackupZip(outZip, expectedPackageId = "ai.jarrvis").getOrThrow()
            assertEquals("ai.jarrvis", preview.packageId)
            assertEquals(1, preview.totalKeys)
            assertFalse(preview.includesSecrets)
            assertNull(preview.warning)

            val wrongPkg = WorkSpaceBackupManager.inspectBackupZip(outZip, expectedPackageId = "com.jarvis.assistant")
            assertTrue(wrongPkg.isFailure)
            assertNotNull(wrongPkg.exceptionOrNull())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun refusesWritingJarvisProductionPackageBackup() {
        val dir = java.nio.file.Files.createTempDirectory("ws-backup-refuse").toFile()
        try {
            var threw = false
            try {
                WorkSpaceBackupManager.writeBackupZip(
                    targetFile = File(dir, "bad.zip"),
                    packageId = "com.jarvis.assistant",
                    versionName = "1.8.8",
                    versionCode = 144,
                    suites = emptyMap(),
                    includeSecrets = false
                )
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue(threw)
        } finally {
            dir.deleteRecursively()
        }
    }
}
