package com.jarvis.assistant.updates

import com.jarvis.assistant.BuildConfig
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

object WorkSpaceOtaConfig {
    const val REPOSITORY = OtaConfig.REPOSITORY
    const val WORKSPACE_PACKAGE_ID = "ai.jarrvis"
    const val WORKSPACE_TAG_PREFIX = "workspace-v"
    const val WORKSPACE_MANIFEST_ASSET = "workspace-manifest.json"
    const val RELEASES_API_URL = "https://api.github.com/repos/$REPOSITORY/releases?per_page=25"
    const val RELEASES_WEB_URL = "https://github.com/$REPOSITORY/releases"
    const val TRUSTED_WORKSPACE_URL_PREFIX = "https://github.com/$REPOSITORY/releases/download/$WORKSPACE_TAG_PREFIX"
    const val MAX_APK_BYTES = OtaConfig.MAX_APK_BYTES

    val supabaseBaseUrl: String
        get() = BuildConfig.WORKSPACE_SUPABASE_URL.trim().trimEnd('/').removeSuffix("/rest/v1").trimEnd('/')

    val supabasePublishableKey: String
        get() = BuildConfig.WORKSPACE_SUPABASE_PUBLISHABLE_KEY.trim()

    fun feedUrl(channel: String = "stable", suffix: String = "", limit: Int = 10): String {
        val cleanChannel = if (channel.equals("beta", ignoreCase = true)) "beta" else "stable"
        val encSuffix = URLEncoder.encode(suffix, "UTF-8")
        return "$supabaseBaseUrl/functions/v1/workspace-ota-updates?channel=$cleanChannel&suffix=$encSuffix&limit=$limit"
    }
}

data class WorkSpaceRelease(
    val tag: String,
    val versionCode: Long,
    val versionName: String,
    val assetName: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val certSha256: String,
    val minSdk: Int,
    val releaseNotes: String,
    val publishedAt: String,
    val prerelease: Boolean,
    val htmlUrl: String,
    val channel: String = if (prerelease) "beta" else "stable",
    val minSupportedVersionCode: Long = 1L,
    val isMandatory: Boolean = false
)

data class WorkSpaceFeed(
    val channel: String,
    val latest: WorkSpaceRelease?,
    val history: List<WorkSpaceRelease>
)

data class WorkSpaceInstalledInfo(
    val installed: Boolean,
    val versionCode: Long?,
    val versionName: String?,
    val certSha256: Set<String>,
    val enabled: Boolean = true
)

sealed class WorkSpaceOtaState {
    data object Idle : WorkSpaceOtaState()
    data object Checking : WorkSpaceOtaState()
    data class NotInstalledAvailable(val release: WorkSpaceRelease) : WorkSpaceOtaState()
    data class UpdateAvailable(val installed: WorkSpaceInstalledInfo, val release: WorkSpaceRelease) : WorkSpaceOtaState()
    data class UpToDate(val installed: WorkSpaceInstalledInfo, val message: String, val release: WorkSpaceRelease? = null) : WorkSpaceOtaState()
    data class NoReleasePublished(val installed: WorkSpaceInstalledInfo, val message: String) : WorkSpaceOtaState()
    data class Downloading(val release: WorkSpaceRelease, val bytes: Long, val total: Long, val bytesPerSecond: Double) : WorkSpaceOtaState()
    data class Verifying(val release: WorkSpaceRelease) : WorkSpaceOtaState()
    data class Ready(val release: WorkSpaceRelease, val verificationSummary: String) : WorkSpaceOtaState()
    data class NeedsInstallPermission(val release: WorkSpaceRelease) : WorkSpaceOtaState()
    data class Installing(val release: WorkSpaceRelease) : WorkSpaceOtaState()
    data class InstalledReady(
        val installed: WorkSpaceInstalledInfo,
        val release: WorkSpaceRelease?,
        val autoLaunchAttempted: Boolean,
        val autoLaunchBlockedReason: String?
    ) : WorkSpaceOtaState()
    data class Failed(val message: String, val release: WorkSpaceRelease?, val canRetry: Boolean) : WorkSpaceOtaState()
}

/**
 * Strict parser for the dedicated "Jarvis WorkSpace OTA" Supabase feed (`workspace-ota-updates`)
 * and `workspace-manifest.json` metadata. Never confuses `ota-*` JARVIS assistant APKs with WorkSpace (`ai.jarrvis`) APKs.
 */
object WorkSpaceFeedParser {
    private val HEX64 = Regex("^[A-F0-9]{64}$")
    private val TAG_RE = Regex("^workspace-v[A-Za-z0-9._-]+$")
    private val URL_PREFIX = "https://github.com/" + WorkSpaceOtaConfig.REPOSITORY + "/releases/download/"

    data class ReleaseCandidate(
        val tag: String,
        val versionName: String,
        val manifestUrl: String?,
        val fallbackAssetName: String?,
        val fallbackApkUrl: String?,
        val fallbackSizeBytes: Long,
        val releaseNotes: String,
        val publishedAt: String,
        val prerelease: Boolean,
        val htmlUrl: String
    )

    fun parseSupabaseFeed(feedJson: String, preferredSuffix: String = ""): WorkSpaceFeed {
        val root = try {
            JSONObject(feedJson)
        } catch (_: JSONException) {
            throw OtaFormatException("WorkSpace OTA feed is not valid JSON.")
        }
        val pkg = root.optString("package_name", "")
        if (pkg != WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID) {
            throw OtaFormatException("WorkSpace OTA feed belongs to '$pkg', expected '${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}'.")
        }
        val channel = root.optString("channel", "stable").lowercase(Locale.US)
        val latest = root.optJSONObject("latest")?.let { parseSupabaseRelease(it, preferredSuffix) }
        val history = ArrayList<WorkSpaceRelease>()
        val histArr = root.optJSONArray("history") ?: JSONArray()
        for (i in 0 until histArr.length()) {
            val item = histArr.optJSONObject(i) ?: continue
            runCatching { parseSupabaseRelease(item, preferredSuffix) }.getOrNull()?.let(history::add)
        }
        return WorkSpaceFeed(channel = channel, latest = latest, history = history)
    }

    private fun parseSupabaseRelease(obj: JSONObject, preferredSuffix: String): WorkSpaceRelease {
        val pkg = obj.optString("package_name", "")
        if (pkg != WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID) {
            throw OtaFormatException("WorkSpace release targets '$pkg', expected '${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}'.")
        }
        val status = obj.optString("status", "published")
        if (status != "published") {
            throw OtaFormatException("WorkSpace release is not published (status=$status).")
        }
        val tag = obj.optString("tag", "")
        if (!TAG_RE.matches(tag)) {
            throw OtaFormatException("WorkSpace release has invalid tag '$tag'.")
        }
        val versionCode = obj.optLong("version_code", 0L)
        val versionName = obj.optString("version_name", "")
        if (versionCode <= 0L || versionName.isBlank()) {
            throw OtaFormatException("WorkSpace release is missing valid version metadata.")
        }

        val assets = obj.optJSONArray("assets")
        var chosenAsset: JSONObject? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                if (a.optString("package_name", pkg) != WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID) continue
                val sfx = a.optString("suffix", "")
                if (sfx == preferredSuffix) {
                    chosenAsset = a
                    break
                }
                if (preferredSuffix.isEmpty() && sfx.isEmpty() && chosenAsset == null) {
                    chosenAsset = a
                }
            }
        }
        // The feed serves one asset per release (chosen for this device's suffix). Use the per-asset entry when
        // present; otherwise trust the release's top-level fields, which the feed already selected for us.
        val assetName = chosenAsset?.optString("filename", "")?.takeIf { it.isNotBlank() }
            ?: obj.optString("asset_name", "")
        val apkUrl = chosenAsset?.optString("url", "")?.takeIf { it.isNotBlank() }
            ?: obj.optString("apk_url", "")

        if (!assetName.endsWith(".apk") || !apkUrl.startsWith(WorkSpaceOtaConfig.TRUSTED_WORKSPACE_URL_PREFIX) || !apkUrl.endsWith(".apk")) {
            throw OtaFormatException("WorkSpace release references an untrusted APK URL.")
        }

        val sizeBytes = chosenAsset?.optLong("size", -1L)?.takeIf { it > 0L } ?: obj.optLong("size_bytes", -1L)
        if (sizeBytes !in 1L..WorkSpaceOtaConfig.MAX_APK_BYTES) {
            throw OtaFormatException("WorkSpace release reports an invalid APK size ($sizeBytes bytes).")
        }
        val sha256 = (chosenAsset?.optString("sha256", "")?.takeIf { it.isNotBlank() }
            ?: obj.optString("sha256", "")).trim().uppercase(Locale.US)
        if (!HEX64.matches(sha256)) {
            throw OtaFormatException("WorkSpace release is missing a valid SHA-256 checksum.")
        }
        val certSha = (chosenAsset?.optString("signing_cert_sha256", "")?.takeIf { it.isNotBlank() }
            ?: obj.optString("cert_sha256", "")).replace(":", "").trim().uppercase(Locale.US)
        if (!HEX64.matches(certSha)) {
            throw OtaFormatException("WorkSpace release is missing a valid signing certificate fingerprint.")
        }
        val relChannel = obj.optString("channel", "stable").lowercase(Locale.US)
        return WorkSpaceRelease(
            tag = tag,
            versionCode = chosenAsset?.optLong("version_code", versionCode) ?: versionCode,
            versionName = versionName,
            assetName = assetName,
            apkUrl = apkUrl,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            certSha256 = certSha,
            minSdk = chosenAsset?.optInt("min_sdk", obj.optInt("min_sdk", 24)) ?: obj.optInt("min_sdk", 24),
            releaseNotes = obj.optString("release_notes", ""),
            publishedAt = obj.optString("published_at", ""),
            prerelease = relChannel == "beta",
            htmlUrl = "https://github.com/${WorkSpaceOtaConfig.REPOSITORY}/releases/tag/$tag",
            channel = relChannel,
            minSupportedVersionCode = obj.optLong("min_supported_version_code", 1L),
            isMandatory = obj.optBoolean("is_mandatory", false)
        )
    }

    fun pickLatestCandidate(
        releasesArrayJson: String,
        includePrereleases: Boolean,
        preferredSuffix: String
    ): ReleaseCandidate? {
        val array = try {
            JSONArray(releasesArrayJson)
        } catch (_: JSONException) {
            throw OtaFormatException("WorkSpace releases feed is not valid JSON.")
        }
        val candidates = ArrayList<ReleaseCandidate>()
        for (i in 0 until array.length()) {
            val rel = array.optJSONObject(i) ?: continue
            if (rel.optBoolean("draft", false)) continue
            val tag = rel.optString("tag_name", "")
            if (!TAG_RE.matches(tag)) continue
            val prerelease = rel.optBoolean("prerelease", false)
            if (prerelease && !includePrereleases) continue

            val versionName = tag.removePrefix(WorkSpaceOtaConfig.WORKSPACE_TAG_PREFIX)
            val assets = rel.optJSONArray("assets") ?: JSONArray()
            var manifestUrl: String? = null
            var fallbackName: String? = null
            var fallbackUrl: String? = null
            var fallbackSize = -1L

            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                val name = asset.optString("name", "")
                val url = asset.optString("browser_download_url", "")
                if (name == WorkSpaceOtaConfig.WORKSPACE_MANIFEST_ASSET && url.startsWith(URL_PREFIX)) {
                    manifestUrl = url
                } else if (name.endsWith(".apk") && url.startsWith(URL_PREFIX) && matchesSuffix(name, preferredSuffix)) {
                    if (fallbackUrl == null || name.startsWith("JARVIS-WorkSpace-v")) {
                        fallbackName = name
                        fallbackUrl = url
                        fallbackSize = asset.optLong("size", -1L)
                    }
                }
            }
            if (manifestUrl != null || fallbackUrl != null) {
                candidates += ReleaseCandidate(
                    tag = tag,
                    versionName = versionName,
                    manifestUrl = manifestUrl,
                    fallbackAssetName = fallbackName,
                    fallbackApkUrl = fallbackUrl,
                    fallbackSizeBytes = fallbackSize,
                    releaseNotes = rel.optString("body", ""),
                    publishedAt = rel.optString("published_at", ""),
                    prerelease = prerelease,
                    htmlUrl = rel.optString("html_url", WorkSpaceOtaConfig.RELEASES_WEB_URL)
                )
            }
        }
        return candidates.maxWithOrNull { a, b -> compareSemver(a.versionName, b.versionName) }
    }

    fun parseManifest(
        candidate: ReleaseCandidate,
        manifestJson: String,
        preferredSuffix: String
    ): WorkSpaceRelease? {
        val obj = try {
            JSONObject(manifestJson)
        } catch (_: JSONException) {
            throw OtaFormatException("WorkSpace manifest is not valid JSON.")
        }
        val pkg = obj.optString("package_name", "")
        if (pkg != WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID) {
            throw OtaFormatException("Manifest belongs to '$pkg', expected '${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}'.")
        }
        val versionCode = obj.optLong("version_code", 0L)
        val versionName = obj.optString("version_name", candidate.versionName)
        if (versionCode <= 0L || versionName.isBlank()) {
            throw OtaFormatException("Manifest is missing valid version metadata.")
        }
        val assets = obj.optJSONArray("assets") ?: JSONArray()
        var chosen: JSONObject? = null
        var defaultArm64: JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val sfx = a.optString("suffix", "")
            val assetPkg = a.optString("package_name", pkg)
            if (assetPkg != WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID) continue
            if (sfx == preferredSuffix) {
                chosen = a
                break
            }
            if (sfx.isEmpty()) defaultArm64 = a
        }
        val asset = chosen ?: (if (preferredSuffix.isEmpty()) defaultArm64 else null) ?: return null
        val filename = asset.optString("filename", "")
        val url = asset.optString("url", "")
        if (!filename.endsWith(".apk") || !url.startsWith(URL_PREFIX)) {
            throw OtaFormatException("Manifest references an untrusted WorkSpace APK URL.")
        }
        val sha256 = asset.optString("sha256", "").uppercase(Locale.US)
        if (!HEX64.matches(sha256)) {
            throw OtaFormatException("Manifest is missing a valid SHA-256 checksum for $filename.")
        }
        val certSha = asset.optString("signing_cert_sha256", "").replace(":", "").uppercase(Locale.US)
        if (certSha.isNotBlank() && !HEX64.matches(certSha)) {
            throw OtaFormatException("Manifest contains a malformed signing certificate fingerprint.")
        }
        val sizeBytes = asset.optLong("size", -1L)
        if (sizeBytes !in 1L..WorkSpaceOtaConfig.MAX_APK_BYTES) {
            throw OtaFormatException("Manifest reports an invalid APK size ($sizeBytes bytes).")
        }
        val notes = when (val cl = obj.opt("changelog")) {
            is JSONArray -> (0 until cl.length()).mapNotNull { cl.optString(it).takeIf { s -> s.isNotBlank() } }
                .joinToString("\n") { "• $it" }
            is String -> cl
            else -> candidate.releaseNotes
        }
        return WorkSpaceRelease(
            tag = candidate.tag,
            versionCode = asset.optLong("version_code", versionCode),
            versionName = versionName,
            assetName = filename,
            apkUrl = url,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            certSha256 = certSha,
            minSdk = asset.optInt("min_sdk", obj.optInt("min_sdk", 24)),
            releaseNotes = notes.ifBlank { candidate.releaseNotes },
            publishedAt = obj.optString("published_at", candidate.publishedAt),
            prerelease = candidate.prerelease,
            htmlUrl = candidate.htmlUrl
        )
    }

    private fun matchesSuffix(filename: String, suffix: String): Boolean = when (suffix) {
        "-x86_64" -> filename.contains("-x86_64")
        "-chroot" -> filename.contains("-chroot")
        else -> !filename.contains("-x86_64") && !filename.contains("-chroot")
    }

    private fun compareSemver(a: String, b: String): Int {
        val (aCore, aPre) = splitVersion(a)
        val (bCore, bPre) = splitVersion(b)
        for (i in 0 until maxOf(aCore.size, bCore.size)) {
            val diff = aCore.getOrElse(i) { 0 }.compareTo(bCore.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return when {
            aPre == null && bPre == null -> 0
            aPre == null -> 1
            bPre == null -> -1
            else -> aPre.compareTo(bPre)
        }
    }

    private fun splitVersion(v: String): Pair<List<Int>, Int?> {
        val clean = v.trimStart('v')
        val core = clean.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val pre = if ('-' in clean) clean.substringAfterLast('.').toIntOrNull() ?: 0 else null
        return core to pre
    }
}
