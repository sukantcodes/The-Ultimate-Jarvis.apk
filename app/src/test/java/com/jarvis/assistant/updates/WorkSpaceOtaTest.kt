package com.jarvis.assistant.updates

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkSpaceOtaTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val validSha = "12".repeat(32)
    private val validCert = "AB".repeat(32)
    private val otherCert = "CD".repeat(32)

    private fun githubRelease(
        tag: String,
        prerelease: Boolean = false,
        manifestAssetName: String = WorkSpaceOtaConfig.WORKSPACE_MANIFEST_ASSET,
        apkName: String = "JARVIS-WorkSpace-${tag.removePrefix("workspace-")}.apk"
    ): JSONObject {
        val assets = JSONArray()
            .put(
                JSONObject()
                    .put("name", manifestAssetName)
                    .put("size", 512)
                    .put("browser_download_url", "https://github.com/${WorkSpaceOtaConfig.REPOSITORY}/releases/download/$tag/$manifestAssetName")
            )
            .put(
                JSONObject()
                    .put("name", apkName)
                    .put("size", 25_000_000)
                    .put("browser_download_url", "https://github.com/${WorkSpaceOtaConfig.REPOSITORY}/releases/download/$tag/$apkName")
            )
        return JSONObject()
            .put("tag_name", tag)
            .put("draft", false)
            .put("prerelease", prerelease)
            .put("body", "- Initial release")
            .put("published_at", "2026-12-14T12:00:00Z")
            .put("html_url", "https://github.com/${WorkSpaceOtaConfig.REPOSITORY}/releases/tag/$tag")
            .put("assets", assets)
    }

    private fun manifestJson(
        packageName: String = WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID,
        versionCode: Long = 20009,
        versionName: String = "2.0.9",
        apkUrl: String = "https://github.com/${WorkSpaceOtaConfig.REPOSITORY}/releases/download/workspace-v2.0.9/JARVIS-WorkSpace-v2.0.9.apk",
        sha: String = validSha,
        cert: String = validCert,
        size: Long = 25_000_000L
    ): String {
        val assets = JSONArray()
            .put(
                JSONObject()
                    .put("suffix", "")
                    .put("package_name", packageName)
                    .put("version_code", versionCode)
                    .put("filename", "JARVIS-WorkSpace-v$versionName.apk")
                    .put("url", apkUrl)
                    .put("size", size)
                    .put("sha256", sha)
                    .put("signing_cert_sha256", cert)
                    .put("min_sdk", 24)
            )
            .put(
                JSONObject()
                    .put("suffix", "-x86_64")
                    .put("package_name", packageName)
                    .put("version_code", versionCode)
                    .put("filename", "JARVIS-WorkSpace-v$versionName-x86_64.apk")
                    .put("url", apkUrl.replace(".apk", "-x86_64.apk"))
                    .put("size", size + 1000)
                    .put("sha256", sha)
                    .put("signing_cert_sha256", cert)
                    .put("min_sdk", 24)
            )
        return JSONObject()
            .put("package_name", packageName)
            .put("version_code", versionCode)
            .put("version_name", versionName)
            .put("min_sdk", 24)
            .put("changelog", JSONArray().put("Workspace terminal").put("Dual OTA verification"))
            .put("assets", assets)
            .toString()
    }

    @Test
    fun ignoresJarvisOtaReleasesAndSelectsNewestWorkSpaceRelease() {
        val feed = JSONArray()
            .put(githubRelease(tag = "ota-antigravity-1800", apkName = "jarvis-antigravity-1800.apk"))
            .put(githubRelease(tag = "workspace-v2.0.8"))
            .put(githubRelease(tag = "workspace-v2.0.10"))
            .toString()

        val chosen = WorkSpaceFeedParser.pickLatestCandidate(feed, includePrereleases = false, preferredSuffix = "")
        assertNotNull(chosen)
        assertEquals("workspace-v2.0.10", chosen!!.tag)
        assertEquals("2.0.10", chosen.versionName)
    }

    @Test
    fun prereleasesRespectOptInToggle() {
        val feed = JSONArray()
            .put(githubRelease(tag = "workspace-v2.0.9", prerelease = false))
            .put(githubRelease(tag = "workspace-v2.1.0-beta.1", prerelease = true))
            .toString()

        val stableOnly = WorkSpaceFeedParser.pickLatestCandidate(feed, includePrereleases = false, preferredSuffix = "")
        assertEquals("workspace-v2.0.9", stableOnly!!.tag)

        val withBeta = WorkSpaceFeedParser.pickLatestCandidate(feed, includePrereleases = true, preferredSuffix = "")
        assertEquals("workspace-v2.1.0-beta.1", withBeta!!.tag)
    }

    @Test
    fun rejectsManifestTargetedAtMainJarvisApp() {
        val candidate = WorkSpaceFeedParser.ReleaseCandidate(
            tag = "workspace-v2.0.9",
            versionName = "2.0.9",
            manifestUrl = "https://github.com/${WorkSpaceOtaConfig.REPOSITORY}/releases/download/workspace-v2.0.9/${WorkSpaceOtaConfig.WORKSPACE_MANIFEST_ASSET}",
            fallbackAssetName = null,
            fallbackApkUrl = null,
            fallbackSizeBytes = -1L,
            releaseNotes = "",
            publishedAt = "",
            prerelease = false,
            htmlUrl = WorkSpaceOtaConfig.RELEASES_WEB_URL
        )
        try {
            WorkSpaceFeedParser.parseManifest(
                candidate,
                manifestJson(packageName = "com.jarvis.assistant"),
                preferredSuffix = ""
            )
            fail("Expected manifest with com.jarvis.assistant package_name to be rejected")
        } catch (expected: OtaFormatException) {
            assertTrue(expected.message!!.contains("ai.jarrvis"))
        }
    }

    @Test
    fun rejectsUntrustedApkHostInManifest() {
        val candidate = WorkSpaceFeedParser.ReleaseCandidate(
            tag = "workspace-v2.0.9",
            versionName = "2.0.9",
            manifestUrl = "https://github.com/${WorkSpaceOtaConfig.REPOSITORY}/releases/download/workspace-v2.0.9/${WorkSpaceOtaConfig.WORKSPACE_MANIFEST_ASSET}",
            fallbackAssetName = null,
            fallbackApkUrl = null,
            fallbackSizeBytes = -1L,
            releaseNotes = "",
            publishedAt = "",
            prerelease = false,
            htmlUrl = WorkSpaceOtaConfig.RELEASES_WEB_URL
        )
        try {
            WorkSpaceFeedParser.parseManifest(
                candidate,
                manifestJson(apkUrl = "https://evil.example/workspace.apk"),
                preferredSuffix = ""
            )
            fail("Expected untrusted download URL to be rejected")
        } catch (_: OtaFormatException) {
            // expected
        }
    }

    @Test
    fun verifiesFileChecksumAndRejectsCorruption() {
        val apk = temp.newFile("workspace.apk")
        apk.writeBytes(ByteArray(4096) { (it % 251).toByte() })
        val digest = OtaVerifier.sha256Hex(apk)
        val rel = WorkSpaceRelease(
            tag = "workspace-v2.0.9",
            versionCode = 20009L,
            versionName = "2.0.9",
            assetName = "JARVIS-WorkSpace-v2.0.9.apk",
            apkUrl = "https://github.com/${WorkSpaceOtaConfig.REPOSITORY}/releases/download/workspace-v2.0.9/JARVIS-WorkSpace-v2.0.9.apk",
            sizeBytes = apk.length(),
            sha256 = digest,
            certSha256 = validCert,
            minSdk = 24,
            releaseNotes = "",
            publishedAt = "",
            prerelease = false,
            htmlUrl = WorkSpaceOtaConfig.RELEASES_WEB_URL
        )

        assertNull(WorkSpaceOtaVerifier.verifyFile(apk, rel))
        assertNotNull(WorkSpaceOtaVerifier.verifyFile(apk, rel.copy(sha256 = "FF".repeat(32))))
        assertNotNull(WorkSpaceOtaVerifier.verifyFile(apk, rel.copy(sizeBytes = apk.length() + 1)))
    }

    @Test
    fun enforcesPackageIdentityUpgradeMonotonicityAndSignerCompatibility() {
        val rel = WorkSpaceRelease(
            tag = "workspace-v2.0.10",
            versionCode = 20010L,
            versionName = "2.0.10",
            assetName = "JARVIS-WorkSpace-v2.0.10.apk",
            apkUrl = "https://github.com/${WorkSpaceOtaConfig.REPOSITORY}/releases/download/workspace-v2.0.10/JARVIS-WorkSpace-v2.0.10.apk",
            sizeBytes = 1000L,
            sha256 = validSha,
            certSha256 = validCert,
            minSdk = 24,
            releaseNotes = "",
            publishedAt = "",
            prerelease = false,
            htmlUrl = WorkSpaceOtaConfig.RELEASES_WEB_URL
        )
        val notInstalled = WorkSpaceInstalledInfo(false, null, null, emptySet())
        val installedOld = WorkSpaceInstalledInfo(true, 20009L, "2.0.9", setOf(validCert))
        val installedSame = WorkSpaceInstalledInfo(true, 20010L, "2.0.10", setOf(validCert))

        // Fresh install succeeds
        assertNull(
            WorkSpaceOtaVerifier.verifyArchiveFacts(
                archivePackageName = WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID,
                archiveVersionCode = 20010L,
                archiveMinSdk = 24,
                archiveSigners = setOf(validCert),
                deviceSdkInt = 34,
                release = rel,
                installed = notInstalled
            )
        )

        // Upgrade with matching signer succeeds
        assertNull(
            WorkSpaceOtaVerifier.verifyArchiveFacts(
                archivePackageName = WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID,
                archiveVersionCode = 20010L,
                archiveMinSdk = 24,
                archiveSigners = setOf(validCert),
                deviceSdkInt = 34,
                release = rel,
                installed = installedOld
            )
        )

        // Cross-app JARVIS package rejected
        val crossApp = WorkSpaceOtaVerifier.verifyArchiveFacts(
            archivePackageName = "com.jarvis.assistant",
            archiveVersionCode = 20010L,
            archiveMinSdk = 24,
            archiveSigners = setOf(validCert),
            deviceSdkInt = 34,
            release = rel,
            installed = notInstalled
        )
        assertTrue(crossApp!!.contains("ai.jarrvis"))

        // Downgrade/same version rejected
        val downgrade = WorkSpaceOtaVerifier.verifyArchiveFacts(
            archivePackageName = WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID,
            archiveVersionCode = 20010L,
            archiveMinSdk = 24,
            archiveSigners = setOf(validCert),
            deviceSdkInt = 34,
            release = rel,
            installed = installedSame
        )
        assertTrue(downgrade!!.contains("not newer"))

        // Signer mismatch with installed WorkSpace rejected
        val wrongInstalledSigner = WorkSpaceOtaVerifier.verifyArchiveFacts(
            archivePackageName = WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID,
            archiveVersionCode = 20010L,
            archiveMinSdk = 24,
            archiveSigners = setOf(otherCert),
            deviceSdkInt = 34,
            release = rel.copy(certSha256 = ""),
            installed = installedOld
        )
        assertTrue(wrongInstalledSigner!!.contains("Signing certificate mismatch"))

        // Signer mismatch with manifest rejected
        val wrongManifestSigner = WorkSpaceOtaVerifier.verifyArchiveFacts(
            archivePackageName = WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID,
            archiveVersionCode = 20010L,
            archiveMinSdk = 24,
            archiveSigners = setOf(otherCert),
            deviceSdkInt = 34,
            release = rel,
            installed = notInstalled
        )
        assertTrue(wrongManifestSigner!!.contains("release manifest"))

        // Missing cert fingerprint in metadata rejected
        val missingCert = WorkSpaceOtaVerifier.verifyArchiveFacts(
            archivePackageName = WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID,
            archiveVersionCode = 20010L,
            archiveMinSdk = 24,
            archiveSigners = setOf(validCert),
            deviceSdkInt = 34,
            release = rel.copy(certSha256 = ""),
            installed = notInstalled
        )
        assertTrue(missingCert!!.contains("signing certificate fingerprint"))
    }

    @Test
    fun parsesSupabaseFeedStrictlyAndRejectsInvalidCertOrForeignPackage() {
        val feedJson = JSONObject()
            .put("schema_version", 1)
            .put("package_name", WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID)
            .put("channel", "stable")
            .put(
                "latest",
                JSONObject()
                    .put("package_name", WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID)
                    .put("channel", "stable")
                    .put("version_code", 20011L)
                    .put("version_name", "2.0.11")
                    .put("tag", "workspace-v2.0.11")
                    .put("variant_suffix", "")
                    .put("asset_name", "JARVIS-WorkSpace-v2.0.11.apk")
                    .put("apk_url", "https://github.com/${WorkSpaceOtaConfig.REPOSITORY}/releases/download/workspace-v2.0.11/JARVIS-WorkSpace-v2.0.11.apk")
                    .put("size_bytes", 32_000_000L)
                    .put("sha256", validSha)
                    .put("cert_sha256", validCert)
                    .put("min_sdk", 24)
                    .put("min_supported_version_code", 2)
                    .put("is_mandatory", false)
                    .put("release_notes", "1. Verified Supabase OTA")
                    .put("status", "published")
                    .put("published_at", "2026-12-15T12:00:00Z")
            )
            .put("history", JSONArray())
            .toString()

        val parsed = WorkSpaceFeedParser.parseSupabaseFeed(feedJson, preferredSuffix = "")
        assertEquals("stable", parsed.channel)
        assertNotNull(parsed.latest)
        assertEquals(20011L, parsed.latest!!.versionCode)
        assertEquals(validCert, parsed.latest!!.certSha256)

        try {
            WorkSpaceFeedParser.parseSupabaseFeed(feedJson.replace("\"ai.jarrvis\"", "\"com.jarvis.assistant\""))
            fail("Expected foreign package feed to be rejected")
        } catch (_: OtaFormatException) {
            // expected
        }

        try {
            WorkSpaceFeedParser.parseSupabaseFeed(feedJson.replace(validCert, ""))
            fail("Expected missing cert_sha256 to be rejected")
        } catch (_: OtaFormatException) {
            // expected
        }

        try {
            WorkSpaceFeedParser.parseSupabaseFeed(feedJson.replace("\"published\"", "\"revoked\""))
            fail("Expected non-published release to be rejected")
        } catch (_: OtaFormatException) {
            // expected
        }
    }
}
