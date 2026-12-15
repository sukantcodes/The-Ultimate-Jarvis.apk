package ai.antigem.data.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AppUpdateManagerTest {

    private val validSha = "A1".repeat(32)
    private val validCert = "B2".repeat(32)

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

    private fun sampleSupabaseFeed(
        packageName: String = "ai.jarrvis",
        apkUrl: String = "https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/download/workspace-v2.0.10/JARVIS-WorkSpace-v2.0.10.apk",
        sha256: String = validSha,
        certSha256: String = validCert,
        versionCode: Int = 170
    ): String = """
        {
          "schema_version": 1,
          "package_name": "$packageName",
          "channel": "stable",
          "suffix": "",
          "latest": {
            "package_name": "$packageName",
            "channel": "stable",
            "version_code": $versionCode,
            "version_name": "2.0.10",
            "tag": "workspace-v2.0.10",
            "variant_suffix": "",
            "abi": "arm64",
            "has_chroot": false,
            "asset_name": "JARVIS-WorkSpace-v2.0.10.apk",
            "apk_url": "$apkUrl",
            "size_bytes": 75000000,
            "sha256": "$sha256",
            "cert_sha256": "$certSha256",
            "min_sdk": 24,
            "min_supported_version_code": 2,
            "is_mandatory": false,
            "release_notes": "1. Independent Supabase OTA\n2. Direct shortcut",
            "status": "published",
            "published_at": "2026-12-15T12:00:00Z",
            "assets": [
              {
                "suffix": "",
                "package_name": "$packageName",
                "version_code": $versionCode,
                "filename": "JARVIS-WorkSpace-v2.0.10.apk",
                "url": "$apkUrl",
                "size": 75000000,
                "sha256": "$sha256",
                "signing_cert_sha256": "$certSha256",
                "min_sdk": 24
              },
              {
                "suffix": "-chroot",
                "package_name": "$packageName",
                "version_code": $versionCode,
                "filename": "JARVIS-WorkSpace-v2.0.10-chroot.apk",
                "url": "https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/download/workspace-v2.0.10/JARVIS-WorkSpace-v2.0.10-chroot.apk",
                "size": 79000000,
                "sha256": "$sha256",
                "signing_cert_sha256": "$certSha256",
                "min_sdk": 24
              }
            ]
          },
          "history": [
            {
              "package_name": "$packageName",
              "channel": "stable",
              "version_code": $versionCode,
              "version_name": "2.0.10",
              "tag": "workspace-v2.0.10",
              "variant_suffix": "",
              "asset_name": "JARVIS-WorkSpace-v2.0.10.apk",
              "apk_url": "$apkUrl",
              "size_bytes": 75000000,
              "sha256": "$sha256",
              "cert_sha256": "$certSha256",
              "min_sdk": 24,
              "min_supported_version_code": 2,
              "is_mandatory": false,
              "release_notes": "1. Independent Supabase OTA",
              "status": "published",
              "published_at": "2026-12-15T12:00:00Z"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parsesSupabaseFeedAndSelectsVariant() {
        val parsed = WorkSpaceUpdatePolicy.parseSupabaseFeed(
            rawJson = sampleSupabaseFeed(),
            currentVersionCode = 168,
            currentVersionName = "2.0.9-beta.7",
            preferredSuffix = ""
        )
        assertEquals("stable", parsed.channel)
        assertNotNull(parsed.latestUpdate)
        assertEquals(170, parsed.latestUpdate!!.versionCode)
        assertEquals("2.0.10", parsed.latestUpdate!!.versionName)
        assertEquals(validSha, parsed.latestUpdate!!.expectedSha256)
        assertEquals(validCert, parsed.latestUpdate!!.expectedSignerSha256)
        assertEquals(1, parsed.history.size)

        val chroot = WorkSpaceUpdatePolicy.parseSupabaseFeed(
            rawJson = sampleSupabaseFeed(),
            currentVersionCode = 168,
            currentVersionName = "2.0.9-beta.7",
            preferredSuffix = "-chroot"
        )
        assertTrue(chroot.latestUpdate!!.downloadUrl.endsWith("-chroot.apk"))

        val upToDate = WorkSpaceUpdatePolicy.parseSupabaseFeed(
            rawJson = sampleSupabaseFeed(versionCode = 170),
            currentVersionCode = 170,
            currentVersionName = "2.0.10",
            preferredSuffix = ""
        )
        assertNull(upToDate.latestUpdate)
        assertNotNull(upToDate.latestOffered)
    }

    @Test
    fun rejectsForeignPackageOrUntrustedUrlInSupabaseFeed() {
        try {
            WorkSpaceUpdatePolicy.parseSupabaseFeed(
                rawJson = sampleSupabaseFeed(packageName = "com.jarvis.assistant"),
                currentVersionCode = 168,
                currentVersionName = "2.0.9",
                preferredSuffix = ""
            )
            fail("Expected foreign package feed to be rejected")
        } catch (_: SecurityException) {
            // expected
        }

        val badUrl = WorkSpaceUpdatePolicy.parseSupabaseFeed(
            rawJson = sampleSupabaseFeed(apkUrl = "https://evil.example/workspace.apk"),
            currentVersionCode = 168,
            currentVersionName = "2.0.9",
            preferredSuffix = ""
        )
        assertNull(badUrl.latestUpdate)

        // min_supported_version_code forces isCritical when running build is older than minimum supported
        val mandatory = WorkSpaceUpdatePolicy.parseSupabaseFeed(
            rawJson = sampleSupabaseFeed(versionCode = 170).replace("\"min_supported_version_code\": 2", "\"min_supported_version_code\": 169"),
            currentVersionCode = 168,
            currentVersionName = "2.0.9",
            preferredSuffix = ""
        )
        assertNotNull(mandatory.latestUpdate)
        assertTrue(mandatory.latestUpdate!!.isCritical)
    }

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
        assertNotNull(chrootMissing)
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
