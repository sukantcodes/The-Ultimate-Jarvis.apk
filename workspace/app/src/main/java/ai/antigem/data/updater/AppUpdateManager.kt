package ai.antigem.data.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import ai.antigem.BuildConfig
import ai.antigem.data.local.DependencyManager
import ai.antigem.data.local.StorageSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import ai.antigem.i18n.L

private const val TAG = "AppUpdateManager"
private const val REPO = "sukantcodes/The-Ultimate-Jarvis.apk"
private const val RELEASES_API_URL = "https://api.github.com/repos/$REPO/releases?per_page=25"
private const val WORKSPACE_TAG_PREFIX = "workspace-v"
private const val WORKSPACE_MANIFEST_ASSET = "workspace-manifest.json"
private const val EXPECTED_PACKAGE_ID = "ai.jarrvis"
private const val UPDATE_PREFS = "app_update_prefs"
private const val KEY_BETA_ON_AT = "beta_updates_on_at"
private const val KEY_BETA_OFF_NOTICE = "beta_updates_off_notice"
private const val KEY_BETA_UPDATES_OLD = "beta_updates"

/**
 * "Get beta updates" (Settings > Updates). It lasts until the next stable release: a beta build always gets betas
 * (the switch can't be turned off there), and a stable build only while it is still the version the switch was turned
 * on at.
 */
object BetaUpdates {
    private fun prefs(context: Context) = context.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        BuildConfig.IS_BETA || prefs(context).getInt(KEY_BETA_ON_AT, -1) == BuildConfig.VERSION_CODE ||
            ai.antigem.data.debug.DeveloperOptions.alwaysBeta(context)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().apply {
            if (enabled) putInt(KEY_BETA_ON_AT, BuildConfig.VERSION_CODE) else remove(KEY_BETA_ON_AT)
        }.apply()
    }

    fun turnedOffByStable(context: Context): Boolean {
        if (BuildConfig.IS_BETA || ai.antigem.data.debug.DeveloperOptions.alwaysBeta(context)) return false
        val prefs = prefs(context)
        return prefs.contains(KEY_BETA_ON_AT) && prefs.getInt(KEY_BETA_ON_AT, -1) != BuildConfig.VERSION_CODE
    }

    fun offNoticeDue(context: Context): Boolean {
        val prefs = prefs(context)
        prefs.edit().apply {
            if (prefs.contains(KEY_BETA_UPDATES_OLD)) {
                if (prefs.getBoolean(KEY_BETA_UPDATES_OLD, false) && !prefs.contains(KEY_BETA_ON_AT)) putInt(KEY_BETA_ON_AT, 0)
                remove(KEY_BETA_UPDATES_OLD)
            }
            if (BuildConfig.IS_BETA) putInt(KEY_BETA_ON_AT, BuildConfig.VERSION_CODE)
        }.apply()
        return turnedOffByStable(context) && prefs.getInt(KEY_BETA_OFF_NOTICE, -1) != BuildConfig.VERSION_CODE
    }

    fun offNoticeShown(context: Context) {
        prefs(context).edit().putInt(KEY_BETA_OFF_NOTICE, BuildConfig.VERSION_CODE).apply()
    }
}

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val currentVersionCode: Int,
    val currentVersionName: String,
    val downloadUrl: String,
    val changelog: List<String>,
    val isCritical: Boolean = false,
    val tagName: String = "$WORKSPACE_TAG_PREFIX$versionName",
    val expectedSha256: String? = null,
    val expectedSignerSha256: String? = null,
    val expectedSizeBytes: Long = -1L,
    val releasePageUrl: String = "https://github.com/$REPO/releases"
)

sealed class DownloadState {
    object Idle : DownloadState()
    data class Downloading(val progress: Float, val downloadedBytes: Long, val totalBytes: Long) : DownloadState()
    data class Verifying(val stage: String) : DownloadState()
    data class Completed(val file: File, val verificationSummary: String = "Verified") : DownloadState()
    data class Error(val message: String) : DownloadState()
}

/**
 * Pure release-manifest parser & APK verification policy for JARVIS WorkSpace (`ai.jarrvis`).
 */
object WorkSpaceUpdatePolicy {

    data class ReleaseAssetCandidate(
        val tagName: String,
        val versionName: String,
        val prerelease: Boolean,
        val manifestUrl: String?,
        val fallbackApkUrl: String?,
        val fallbackApkSize: Long,
        val releaseNotes: String,
        val htmlUrl: String
    )

    data class ParsedManifest(
        val packageName: String,
        val versionCode: Int,
        val versionName: String,
        val minSupportedVersionCode: Int,
        val minSdk: Int,
        val isCritical: Boolean,
        val changelog: List<String>,
        val apkUrl: String,
        val sha256: String?,
        val signingCertSha256: String?,
        val sizeBytes: Long
    )

    sealed class VerificationResult {
        data class Verified(val summary: String) : VerificationResult()
        data class Rejected(val reason: String) : VerificationResult()
    }

    fun selectCandidateRelease(
        releasesArrayJson: String,
        allowPrerelease: Boolean,
        apkSuffix: String
    ): ReleaseAssetCandidate? {
        val arr = JSONArray(releasesArrayJson)
        val candidates = mutableListOf<ReleaseAssetCandidate>()
        for (i in 0 until arr.length()) {
            val rel = arr.optJSONObject(i) ?: continue
            if (rel.optBoolean("draft", false)) continue
            val tag = rel.optString("tag_name", "")
            if (!tag.startsWith(WORKSPACE_TAG_PREFIX)) continue
            val prerelease = rel.optBoolean("prerelease", false)
            if (prerelease && !allowPrerelease) continue

            val versionName = tag.removePrefix(WORKSPACE_TAG_PREFIX)
            val assets = rel.optJSONArray("assets") ?: JSONArray()
            var manifestUrl: String? = null
            var fallbackApkUrl: String? = null
            var fallbackApkSize = -1L

            val preferredPrefix = "JARVIS-WorkSpace-v$versionName$apkSuffix.apk"
            val legacyPrefix = "AntiGem-v$versionName$apkSuffix.apk"
            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                val name = asset.optString("name", "")
                val url = asset.optString("browser_download_url", "")
                if (name == WORKSPACE_MANIFEST_ASSET && url.isNotBlank()) {
                    manifestUrl = url
                } else if (name == preferredPrefix || name == legacyPrefix ||
                    (fallbackApkUrl == null && name.endsWith(".apk") && matchesSuffix(name, apkSuffix))
                ) {
                    fallbackApkUrl = url
                    fallbackApkSize = asset.optLong("size", -1L)
                }
            }
            if (manifestUrl != null || fallbackApkUrl != null) {
                candidates += ReleaseAssetCandidate(
                    tagName = tag,
                    versionName = versionName,
                    prerelease = prerelease,
                    manifestUrl = manifestUrl,
                    fallbackApkUrl = fallbackApkUrl,
                    fallbackApkSize = fallbackApkSize,
                    releaseNotes = rel.optString("body", ""),
                    htmlUrl = rel.optString("html_url", "https://github.com/$REPO/releases/tag/$tag")
                )
            }
        }
        return candidates.maxWithOrNull { a, b -> compareSemver(a.versionName, b.versionName) }
    }

    private fun matchesSuffix(filename: String, suffix: String): Boolean = when (suffix) {
        "-chroot" -> filename.contains("-chroot")
        "-x86_64" -> filename.contains("-x86_64")
        else -> !filename.contains("-chroot") && !filename.contains("-x86_64")
    }

    fun parseWorkspaceManifest(rawJson: String, apkSuffix: String): ParsedManifest? {
        val obj = JSONObject(rawJson)
        val pkg = obj.optString("package_name", "")
        if (pkg != EXPECTED_PACKAGE_ID) return null
        val versionCode = obj.optInt("version_code", 0)
        val versionName = obj.optString("version_name", "")
        if (versionCode <= 0 || versionName.isBlank()) return null

        val changelogList = mutableListOf<String>()
        when (val cl = obj.opt("changelog")) {
            is JSONArray -> for (i in 0 until cl.length()) {
                cl.optString(i).takeIf { it.isNotBlank() }?.let(changelogList::add)
            }
            is String -> cl.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach(changelogList::add)
        }

        val assets = obj.optJSONArray("assets") ?: JSONArray()
        var chosen: JSONObject? = null
        var fallback: JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val sfx = a.optString("suffix", "")
            val assetPkg = a.optString("package_name", pkg)
            if (assetPkg != EXPECTED_PACKAGE_ID) continue
            if (sfx == apkSuffix) {
                chosen = a
                break
            } else if (sfx.isEmpty() && apkSuffix.isEmpty()) {
                fallback = a
            }
        }
        val asset = chosen ?: fallback ?: return null
        val url = asset.optString("url", "")
        if (url.isBlank()) return null

        return ParsedManifest(
            packageName = pkg,
            versionCode = asset.optInt("version_code", versionCode),
            versionName = versionName,
            minSupportedVersionCode = obj.optInt("min_supported_version_code", 0),
            minSdk = asset.optInt("min_sdk", obj.optInt("min_sdk", 24)),
            isCritical = obj.optBoolean("is_critical", false),
            changelog = changelogList,
            apkUrl = url,
            sha256 = asset.optString("sha256", "").takeIf { it.isNotBlank() }?.uppercase(Locale.US),
            signingCertSha256 = asset.optString("signing_cert_sha256", "").takeIf { it.isNotBlank() }
                ?.replace(":", "")?.uppercase(Locale.US),
            sizeBytes = asset.optLong("size", -1L)
        )
    }

    fun verifyApkCompatibility(
        expectedPackageName: String,
        currentVersionCode: Long,
        deviceSdkInt: Int,
        expectedFileSha256: String?,
        actualFileSha256: String,
        expectedSignerSha256: String?,
        installedSignersSha256: Set<String>,
        archivePackageName: String?,
        archiveVersionCode: Long,
        archiveMinSdk: Int,
        archiveSignersSha256: Set<String>
    ): VerificationResult {
        if (!expectedFileSha256.isNullOrBlank() &&
            !actualFileSha256.equals(expectedFileSha256, ignoreCase = true)
        ) {
            return VerificationResult.Rejected("Checksum verification failed (expected $expectedFileSha256, got $actualFileSha256).")
        }
        if (archivePackageName != expectedPackageName) {
            return VerificationResult.Rejected("Package ID mismatch: expected $expectedPackageName, got ${archivePackageName ?: "unknown"}.")
        }
        if (archiveVersionCode <= currentVersionCode) {
            return VerificationResult.Rejected("Refusing downgrade or duplicate install (archive code $archiveVersionCode <= current $currentVersionCode).")
        }
        if (archiveMinSdk > deviceSdkInt) {
            return VerificationResult.Rejected("Incompatible Android version (requires API $archiveMinSdk, device is API $deviceSdkInt).")
        }
        if (archiveSignersSha256.isEmpty()) {
            return VerificationResult.Rejected("Downloaded APK contains no readable signing certificates.")
        }
        val normalizedManifestSigner = expectedSignerSha256?.replace(":", "")?.uppercase(Locale.US)?.takeIf { it.isNotBlank() }
        if (normalizedManifestSigner != null && archiveSignersSha256.none { it.equals(normalizedManifestSigner, ignoreCase = true) }) {
            return VerificationResult.Rejected("Signing certificate does not match release manifest ($normalizedManifestSigner).")
        }
        if (installedSignersSha256.isNotEmpty() &&
            archiveSignersSha256.intersect(installedSignersSha256.map { it.uppercase(Locale.US) }.toSet()).isEmpty()
        ) {
            return VerificationResult.Rejected("Signing certificate is incompatible with the installed $expectedPackageName app.")
        }
        val signerShort = archiveSignersSha256.first().take(12)
        return VerificationResult.Verified("Verified $expectedPackageName (vCode $archiveVersionCode · SHA-256 & signer $signerShort…)")
    }

    internal fun compareSemver(a: String, b: String): Int {
        val (aCore, aPre) = splitVersion(a)
        val (bCore, bPre) = splitVersion(b)
        val maxLen = maxOf(aCore.size, bCore.size)
        for (i in 0 until maxLen) {
            val av = aCore.getOrElse(i) { 0 }
            val bv = bCore.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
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
        val pre = if ('-' in clean) {
            clean.substringAfterLast('.').toIntOrNull() ?: 0
        } else null
        return core to pre
    }
}

class AppUpdateManager(private val context: Context) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /**
     * Checks GitHub Releases (`workspace-v*`) on `sukantcodes/The-Ultimate-Jarvis.apk` for compatible WorkSpace updates.
     */
    suspend fun checkForUpdates(
        releasesUrl: String = RELEASES_API_URL,
        forceCheck: Boolean = false
    ): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        if (BuildConfig.DEBUG && !forceCheck) return@withContext Result.success(null)
        try {
            val request = Request.Builder()
                .url(releasesUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "JARVIS-WorkSpace-Updater/${BuildConfig.VERSION_NAME}")
                .apply { if (forceCheck) header("Cache-Control", "no-cache") }
                .build()

            val bodyJson = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val errorMsg = when (response.code) {
                        404 -> L.updater.appUpdateManager.versionJsonNotFoundOnGithub
                        403 -> L.updater.appUpdateManager.githubRateLimitExceededOrAccess
                        else -> "Failed to check WorkSpace releases: HTTP ${response.code} (${response.message})"
                    }
                    return@withContext Result.failure(Exception(errorMsg))
                }
                response.body?.string() ?: return@withContext Result.failure(Exception("Empty releases response"))
            }

            val allowBeta = BetaUpdates.isEnabled(context)
            val candidate = WorkSpaceUpdatePolicy.selectCandidateRelease(
                releasesArrayJson = bodyJson,
                allowPrerelease = allowBeta,
                apkSuffix = BuildConfig.APK_SUFFIX
            ) ?: return@withContext Result.success(null)

            val manifest = candidate.manifestUrl?.let { url ->
                runCatching {
                    val mReq = Request.Builder()
                        .url(url)
                        .header("User-Agent", "JARVIS-WorkSpace-Updater/${BuildConfig.VERSION_NAME}")
                        .build()
                    httpClient.newCall(mReq).execute().use { r ->
                        if (r.isSuccessful) {
                            r.body?.string()?.let { WorkSpaceUpdatePolicy.parseWorkspaceManifest(it, BuildConfig.APK_SUFFIX) }
                        } else null
                    }
                }.getOrNull()
            }

            val remoteCode = manifest?.versionCode ?: -1
            val remoteName = manifest?.versionName ?: candidate.versionName
            val isNewer = if (manifest != null) {
                remoteCode > BuildConfig.VERSION_CODE
            } else {
                WorkSpaceUpdatePolicy.compareSemver(remoteName, BuildConfig.VERSION_NAME) > 0
            }
            if (!isNewer) return@withContext Result.success(null)

            val downloadUrl = manifest?.apkUrl ?: candidate.fallbackApkUrl ?: return@withContext Result.success(null)
            if (!isPublished(downloadUrl)) return@withContext Result.success(null)

            val changelog = manifest?.changelog?.takeIf { it.isNotEmpty() }
                ?: candidate.releaseNotes.lines().map { it.trim().trimStart('-', '*', '•', ' ') }.filter { it.isNotEmpty() }
                    .ifEmpty { listOf(L.updater.appUpdateManager.generalImprovementsAndBugFixes) }

            val isCritical = manifest?.let { it.isCritical || BuildConfig.VERSION_CODE < it.minSupportedVersionCode } ?: false

            Result.success(
                AppUpdateInfo(
                    versionCode = if (remoteCode > 0) remoteCode else BuildConfig.VERSION_CODE + 1,
                    versionName = remoteName,
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    currentVersionName = BuildConfig.VERSION_NAME,
                    downloadUrl = downloadUrl,
                    changelog = changelog,
                    isCritical = isCritical,
                    tagName = candidate.tagName,
                    expectedSha256 = manifest?.sha256,
                    expectedSignerSha256 = manifest?.signingCertSha256,
                    expectedSizeBytes = manifest?.sizeBytes ?: candidate.fallbackApkSize,
                    releasePageUrl = candidate.htmlUrl
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Failed to check WorkSpace updates: ${e.message}", e)
            Result.failure(e)
        }
    }

    private fun isPublished(url: String): Boolean = try {
        val probe = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", "JARVIS-WorkSpace-Updater/${BuildConfig.VERSION_NAME}")
            .build()
        httpClient.newCall(probe).execute().use { it.isSuccessful || it.isRedirect }
    } catch (_: Exception) {
        false
    }

    suspend fun findChrootBuild(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(RELEASES_API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "JARVIS-WorkSpace-Updater/${BuildConfig.VERSION_NAME}")
                .build()
            val bodyJson = httpClient.newCall(request).execute().use { r ->
                if (!r.isSuccessful) "" else r.body?.string().orEmpty()
            }
            if (bodyJson.isNotBlank()) {
                val candidate = WorkSpaceUpdatePolicy.selectCandidateRelease(
                    bodyJson, allowPrerelease = BetaUpdates.isEnabled(context), apkSuffix = "-chroot"
                )
                val url = candidate?.fallbackApkUrl
                if (url != null && isPublished(url)) return@withContext Result.success(url)
            }
            Result.failure(Exception("No signed WorkSpace -chroot release APK is published on GitHub yet."))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadApk(
        downloadUrl: String,
        onProgress: (Float, Long, Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        var targetFile: File? = null
        try {
            val request = Request.Builder()
                .url(downloadUrl)
                .header("User-Agent", "JARVIS-WorkSpace-Updater/${BuildConfig.VERSION_NAME}")
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                response.close()
                return@withContext Result.failure(Exception("Download failed: HTTP ${response.code}"))
            }

            val body = response.body ?: return@withContext Result.failure(Exception("Empty download body"))
            val totalBytes = body.contentLength()
            val targetDir = context.cacheDir
            if (totalBytes > 0) {
                StorageSpace.shortage(targetDir, totalBytes * 2 + StorageSpace.MARGIN_BYTES, L.updater.appUpdateManager.theUpdate)?.let {
                    response.close()
                    return@withContext Result.failure(Exception(it))
                }
            }
            val apkFile = File(targetDir, "workspace_update_${System.currentTimeMillis()}.apk")
            targetFile = apkFile

            body.byteStream().use { input ->
                apkFile.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var bytesRead: Int
                    var downloadedBytes = 0L
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        coroutineContext.ensureActive()
                        output.write(buffer, 0, bytesRead)
                        downloadedBytes += bytesRead
                        val progress = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                        withContext(Dispatchers.Main) {
                            onProgress(progress, downloadedBytes, totalBytes)
                        }
                    }
                    output.flush()
                }
            }
            Result.success(apkFile)
        } catch (ce: CancellationException) {
            targetFile?.delete()
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Download APK error: ${e.message}", e)
            targetFile?.delete()
            if (StorageSpace.isOutOfSpace(e)) {
                return@withContext Result.failure(Exception(StorageSpace.outOfSpaceMessage(L.updater.appUpdateManager.theUpdate)))
            }
            Result.failure(e)
        }
    }

    @Suppress("DEPRECATION")
    suspend fun verifyDownloadedApk(apkFile: File, info: AppUpdateInfo): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(apkFile.isFile && apkFile.length() > 0L) { "Downloaded APK is missing or empty." }
            val actualSha256 = sha256File(apkFile)
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val archiveInfo: PackageInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
                ?: throw IllegalArgumentException("Invalid or corrupted APK archive.")
            val archiveVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                archiveInfo.longVersionCode
            } else {
                archiveInfo.versionCode.toLong()
            }
            val archiveMinSdk = archiveInfo.applicationInfo?.minSdkVersion ?: 24
            val archiveSigners = extractSignerDigests(archiveInfo)
            val installedSigners = DependencyManager.installedAppInfo(context, context.packageName)?.certSha256.orEmpty()

            when (val res = WorkSpaceUpdatePolicy.verifyApkCompatibility(
                expectedPackageName = context.packageName,
                currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
                deviceSdkInt = Build.VERSION.SDK_INT,
                expectedFileSha256 = info.expectedSha256,
                actualFileSha256 = actualSha256,
                expectedSignerSha256 = info.expectedSignerSha256,
                installedSignersSha256 = installedSigners,
                archivePackageName = archiveInfo.packageName,
                archiveVersionCode = archiveVersionCode,
                archiveMinSdk = archiveMinSdk,
                archiveSignersSha256 = archiveSigners
            )) {
                is WorkSpaceUpdatePolicy.VerificationResult.Verified -> res.summary
                is WorkSpaceUpdatePolicy.VerificationResult.Rejected -> {
                    apkFile.delete()
                    throw SecurityException(res.reason)
                }
            }
        }
    }

    fun installApk(apkFile: File): Boolean {
        return try {
            val authority = "${context.packageName}.fileprovider"
            val apkUri = FileProvider.getUriForFile(context, authority, apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                val manageIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(manageIntent)
                return false
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch package installer: ${e.message}", e)
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSignerDigests(info: PackageInfo): Set<String> {
        val sigBytes: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val s = info.signingInfo
            val arr = if (s?.hasMultipleSigners() == true) s.apkContentsSigners else s?.signingCertificateHistory
            arr?.map { it.toByteArray() }.orEmpty()
        } else {
            info.signatures?.map { it.toByteArray() }.orEmpty()
        }
        val md = MessageDigest.getInstance("SHA-256")
        return sigBytes.map { bytes -> md.digest(bytes).joinToString("") { "%02X".format(it) } }.toSet()
    }

    private fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            var n: Int
            while (input.read(buf).also { n = it } != -1) {
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02X".format(it) }
    }
}
