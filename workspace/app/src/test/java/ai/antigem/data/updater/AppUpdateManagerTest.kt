package ai.antigem.data.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    private val sampleReleases = """
        [
          {
            "tag_name": "ota-Antigravity-144",
            "draft": false,
            "prerelease": false,
            "body": "JARVIS assistant release",
            "html_url": "https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/tag/ota-Antigravity-144",
            "assets": [
              { "name": "jarvis-Antigravity-144.apk", "browser_download_url": "https://example.com/jarvis.apk", "size": 5000 }
            ]
          },
          {
            "tag_name": "workspace-v2.1.0-beta.1",
            "draft": false,
            "prerelease": true,
            "body": "- Beta workspace update",
            "html_url": "https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/tag/workspace-v2.1.0-beta.1",
            "assets": [
              { "name": "workspace-manifest.json", "browser_download_url": "https://example.com/ws-beta-manifest.json", "size": 900 },
              { "name": "JARVIS-WorkSpace-v2.1.0-beta.1.apk", "browser_download_url": "https://example.com/ws-beta.apk", "size": 12000 }
            ]
          },
          {
            "tag_name": "workspace-v2.0.9",
            "draft": false,
            "prerelease": false,
            "body": "- Stable workspace update",
            "html_url": "https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/tag/workspace-v2.0.9",
            "assets": [
              { "name": "workspace-manifest.json", "browser_download_url": "https://example.com/ws-manifest.json", "size": 900 },
              { "name": "JARVIS-WorkSpace-v2.0.9.apk", "browser_download_url": "https://example.com/ws.apk", "size": 11000 }
            ]
          }
        ]
    """.trimIndent()

    @Test
    fun selectsWorkspaceTagAndRespectsChannel() {
        val stableOnly = WorkSpaceUpdatePolicy.selectCandidateRelease(sampleReleases, allowPrerelease = false, apkSuffix = "")
        assertNotNull(stableOnly)
        assertEquals("workspace-v2.0.9", stableOnly?.tagName)
        assertEquals("2.0.9", stableOnly?.versionName)

        val betaAllowed = WorkSpaceUpdatePolicy.selectCandidateRelease(sampleReleases, allowPrerelease = true, apkSuffix = "")
        assertNotNull(betaAllowed)
        assertEquals("workspace-v2.1.0-beta.1", betaAllowed?.tagName)

        val chrootMissing = WorkSpaceUpdatePolicy.selectCandidateRelease(sampleReleases, allowPrerelease = false, apkSuffix = "-chroot")
        assertNotNull(chrootMissing) // manifest present so manifest can route variant assets cleanly
    }

    @Test
    fun parsesManifestAndRejectsForeignPackage() {
        val manifest = """
            {
              "schema_version": 1,
              "package_name": "ai.jarrvis",
              "version_code": 169,
              "version_name": "2.0.9",
              "min_sdk": 24,
              "is_critical": false,
              "changelog": ["Independent OTA added"],
              "assets": [
                {
                  "suffix": "",
                  "url": "https://example.com/JARVIS-WorkSpace-v2.0.9.apk",
                  "sha256": "ABCDEF0123",
                  "signing_cert_sha256": "AA11BB22",
                  "size": 10000
                }
              ]
            }
        """.trimIndent()
        val parsed = WorkSpaceUpdatePolicy.parseWorkspaceManifest(manifest, apkSuffix = "")
        assertNotNull(parsed)
        assertEquals("ai.jarrvis", parsed?.packageName)
        assertEquals(169, parsed?.versionCode)
        assertEquals("AA11BB22", parsed?.signingCertSha256)

        val foreignManifest = manifest.replace("\"ai.jarrvis\"", "\"com.jarvis.assistant\"")
        assertNull(WorkSpaceUpdatePolicy.parseWorkspaceManifest(foreignManifest, apkSuffix = ""))
    }

    @Test
    fun verifyApkRejectsChecksumPkgDowngradeAndSignerMismatch() {
        val ok = WorkSpaceUpdatePolicy.verifyApkCompatibility(
            expectedPackageName = "ai.jarrvis",
            currentVersionCode = 161,
            deviceSdkInt = 34,
            expectedFileSha256 = "DEAD",
            actualFileSha256 = "dead",
            expectedSignerSha256 = "AA:11",
            installedSignersSha256 = setOf("AA11"),
            archivePackageName = "ai.jarrvis",
            archiveVersionCode = 169,
            archiveMinSdk = 24,
            archiveSignersSha256 = setOf("AA11")
        )
        assertTrue(ok is WorkSpaceUpdatePolicy.VerificationResult.Verified)

        val badSha = WorkSpaceUpdatePolicy.verifyApkCompatibility(
            "ai.jarrvis", 161, 34, "DEAD", "BEEF", null, emptySet(), "ai.jarrvis", 169, 24, setOf("AA11")
        )
        assertTrue(badSha is WorkSpaceUpdatePolicy.VerificationResult.Rejected)

        val badPkg = WorkSpaceUpdatePolicy.verifyApkCompatibility(
            "ai.jarrvis", 161, 34, null, "BEEF", null, emptySet(), "com.jarvis.assistant", 999, 24, setOf("AA11")
        )
        assertTrue(badPkg is WorkSpaceUpdatePolicy.VerificationResult.Rejected)

        val downgrade = WorkSpaceUpdatePolicy.verifyApkCompatibility(
            "ai.jarrvis", 169, 34, null, "BEEF", null, emptySet(), "ai.jarrvis", 169, 24, setOf("AA11")
        )
        assertTrue(downgrade is WorkSpaceUpdatePolicy.VerificationResult.Rejected)

        val badSigner = WorkSpaceUpdatePolicy.verifyApkCompatibility(
            "ai.jarrvis", 161, 34, null, "BEEF", null, setOf("AA11"), "ai.jarrvis", 169, 24, setOf("9999")
        )
        assertTrue(badSigner is WorkSpaceUpdatePolicy.VerificationResult.Rejected)
    }
}
