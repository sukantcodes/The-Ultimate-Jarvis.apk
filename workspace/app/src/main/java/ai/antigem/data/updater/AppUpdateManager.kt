package ai.antigem.data.updater

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import ai.antigem.BuildConfig
import ai.antigem.data.local.DependencyManager
import ai.antigem.data.local.StorageSpace
import ai.antigem.i18n.L
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

private const val TAG = "AppUpdateManager"
private const val REPO = "sukantcodes/The-Ultimate-Jarvis.apk"
private const val RELEASES_API_URL = "https://api.github.com/repos/$REPO/releases?per_page=25"
private const val TRUSTED_DOWNLOAD_PREFIX = "https://github.com/$REPO/releases/download/workspace-v"
private const val WORKSPACE_TAG_PREFIX = "workspace-v"
private const val WORKSPACE_MANIFEST_ASSET = "workspace-manifest.json"
private const val EXPECTED_PACKAGE_ID = "ai.jarrvis"
private const val MAX_APK_BYTES = 400_000_000L
private const val UPDATE_PREFS = "app_update_prefs"
private const val KEY_BETA_ON_AT = "beta_updates_on_at"
private const val KEY_BETA_OFF_NOTICE = "beta_updates_off_notice"
private const val KEY_BETA_UPDATES_OLD = "beta_updates"
private const val KEY_LAST_CHECK_AT = "last_check_at_ms"
private const val KEY_FEED_JSON = "cached_feed_json"
private const val KEY_FEED_ETAG = "cached_feed_etag"
private const val KEY_FEED_KEY = "cached_feed_key"
private const val UPDATE_CACHE_SUBDIR = "workspace_ota"

/**
 * Connection configuration for the isolated "Jarvis WorkSpace OTA" Supabase backend.
 * Contains only the public project URL and optional client publishable key — never PATs or service_role keys.
 */
object WorkSpaceSupabaseConfig {
    val baseUrl: String
        get() = BuildConfig.WORKSPACE_SUPABASE_URL.trim().trimEnd('/').removeSuffix("/rest/v1").trimEnd('/')

    val publishableKey: String
        get() = BuildConfig.WORKSPACE_SUPABASE_PUBLISHABLE_KEY.trim()

    fun feedUrl(channel: String, suffix: String, limit: Int = 12): String {
        val encSuffix = URLEncoder.encode(suffix, "UTF-8")
        return "$baseUrl/functions/v1/workspace-ota-updates?channel=$channel&suffix=$encSuffix&limit=$limit"
    }
}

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

    fun activeChannel(context: Context): String = if (isEnabled(context)) "beta" else "stable"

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

data class ReleaseHistoryEntry(
    val versionCode: Int,
    val versionName: String,
    val channel: String,
    val tag: String,
    val releaseNotes: String,
    val publishedAt: String,
    val sizeBytes: Long,
    val isCritical: Boolean,
    val status: String,
    val apkUrl: String
)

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
    val releasePageUrl: String = "https://github.com/$REPO/releases",
    val channel: String = "stable",
    val minSdk: Int = 24,
    val minSupportedVersionCode: Int = 1,
    val publishedAt: String = ""
)

data class WorkSpaceFeedResult(
    val channel: String,
    val latestUpdate: AppUpdateInfo?,
    val latestOffered: ReleaseHistoryEntry?,
    val history: List<ReleaseHistoryEntry>
)

sealed class DownloadState {
    object Idle : DownloadState()
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val bytesPerSecond: Double = 0.0
    ) : DownloadState()
    data class Verifying(val stage: String) : DownloadState()
    data class Completed(val file: File, val verificationSummary: String = "Verified") : DownloadState()
    data class NeedsInstallPermission(val file: File, val verificationSummary: String) : DownloadState()
    data class Installing(val stage: String) : DownloadState()
    data class Installed(val versionName: String) : DownloadState()
    data class Cancelled(val message: String = "Download cancelled.") : DownloadState()
    data class Error(val message: String) : DownloadState()
}

data class WorkSpaceUpdaterUiState(
    val channel: String = "stable",
    val lastCheckAtMs: Long = 0L,
    val isChecking: Boolean = false,
    val checkError: String? = null,
    val latestUpdate: AppUpdateInfo? = null,
    val latestOffered: ReleaseHistoryEntry? = null,
    val history: List<ReleaseHistoryEntry> = emptyList(),
    val downloadState: DownloadState = DownloadState.Idle
)

/**
 * Pure release-feed parser & APK verification policy for JARVIS WorkSpace (`ai.jarrvis`).
 */
object WorkSpaceUpdatePolicy {

    private val HEX64 = Regex("^[A-F0-9]{64}$")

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

    /**
     * Parses the trusted metadata feed returned by `workspace-ota-updates` on the
     * "Jarvis WorkSpace OTA" Supabase backend. Rejects foreign package IDs, untrusted APK URLs,
     * malformed digests, or missing signing fingerprints.
     */
    fun parseSupabaseFeed(
        rawJson: String,
        currentVersionCode: Int,
        currentVersionName: String,
        preferredSuffix: String
    ): WorkSpaceFeedResult {
        val root = JSONObject(rawJson)
        val pkg = root.optString("package_name", "")
        if (pkg != EXPECTED_PACKAGE_ID) {
            throw SecurityException("Untrusted OTA feed package '$pkg', expected '$EXPECTED_PACKAGE_ID'.")
        }
        val channel = root.optString("channel", "stable").lowercase(Locale.US)
        val historyArr = root.optJSONArray("history") ?: JSONArray()
        val history = ArrayList<ReleaseHistoryEntry>()
        for (i in 0 until historyArr.length()) {
            val item = historyArr.optJSONObject(i) ?: continue
            parseSupabaseReleaseItem(item, preferredSuffix, currentVersionCode)?.let { (entry, _) ->
                history += entry
            }
        }
        val latestObj = root.optJSONObject("latest")
        val parsedLatest = if (latestObj != null) parseSupabaseReleaseItem(latestObj, preferredSuffix, currentVersionCode) else null
        val latestEntry = parsedLatest?.first ?: history.firstOrNull()
        val latestUpdate = parsedLatest?.second?.let { rel ->
            if (rel.versionCode > currentVersionCode) {
                rel.copy(
                    currentVersionCode = currentVersionCode,
                    currentVersionName = currentVersionName
                )
            } else {
                null
            }
        }
        return WorkSpaceFeedResult(
            channel = channel,
            latestUpdate = latestUpdate,
            latestOffered = latestEntry,
            history = history
        )
    }

    private fun parseSupabaseReleaseItem(
        obj: JSONObject,
        preferredSuffix: String,
        currentVersionCode: Int
    ): Pair<ReleaseHistoryEntry, AppUpdateInfo>? {
        val pkg = obj.optString("package_name", "")
        if (pkg != EXPECTED_PACKAGE_ID) return null
        val status = obj.optString("status", "published")
        if (status != "published") return null

        val versionCode = obj.optInt("version_code", 0)
        val versionName = obj.optString("version_name", "").trim()
        val tag = obj.optString("tag", "").trim()
        if (versionCode <= 0 || versionName.isBlank() || !tag.startsWith(WORKSPACE_TAG_PREFIX)) return null

        // Select matching variant asset from `assets` if present, otherwise use top-level selected asset fields.
        val assets = obj.optJSONArray("assets")
        var selectedAsset: JSONObject? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                if (a.optString("package_name", pkg) != EXPECTED_PACKAGE_ID) continue
                val sfx = a.optString("suffix", "")
                if (sfx == preferredSuffix) {
                    selectedAsset = a
                    break
                }
                if (preferredSuffix.isEmpty() && sfx.isEmpty() && selectedAsset == null) {
                    selectedAsset = a
                }
            }
        }
        val topSuffix = obj.optString("variant_suffix", "")
        val apkUrl = selectedAsset?.optString("url", "")?.takeIf { it.isNotBlank() }
            ?: if (topSuffix == preferredSuffix || preferredSuffix.isEmpty()) obj.optString("apk_url", "") else ""
        if (!isTrustedApkUrl(apkUrl)) return null

        val sizeBytes = selectedAsset?.optLong("size", -1L)?.takeIf { it > 0L } ?: obj.optLong("size_bytes", -1L)
        if (sizeBytes !in 1L..MAX_APK_BYTES) return null

        val sha256 = (selectedAsset?.optString("sha256", "")?.takeIf { it.isNotBlank() }
            ?: obj.optString("sha256", "")).trim().uppercase(Locale.US)
        val certSha = (selectedAsset?.optString("signing_cert_sha256", "")?.takeIf { it.isNotBlank() }
            ?: obj.optString("cert_sha256", "")).replace(":", "").trim().uppercase(Locale.US)
        if (!HEX64.matches(sha256) || !HEX64.matches(certSha)) return null

        val minSdk = selectedAsset?.optInt("min_sdk", obj.optInt("min_sdk", 24)) ?: obj.optInt("min_sdk", 24)
        val minSupported = obj.optInt("min_supported_version_code", 1)
        val isCritical = obj.optBoolean("is_mandatory", obj.optBoolean("is_critical", false))
        val notesRaw = obj.optString("release_notes", "")
        val notesList = notesRaw.lines()
            .map { it.trim().replace(Regex("^\\d+\\.\\s*"), "").trimStart('-', '*', '•', ' ') }
            .filter { it.isNotBlank() }
            .ifEmpty { listOf(L.updater.appUpdateManager.generalImprovementsAndBugFixes) }
        val channel = obj.optString("channel", "stable").lowercase(Locale.US)
        val publishedAt = obj.optString("published_at", "")

        val entry = ReleaseHistoryEntry(
            versionCode = versionCode,
            versionName = versionName,
            channel = channel,
            tag = tag,
            releaseNotes = notesRaw,
            publishedAt = publishedAt,
            sizeBytes = sizeBytes,
            isCritical = isCritical,
            status = status,
            apkUrl = apkUrl
        )
        val info = AppUpdateInfo(
            versionCode = versionCode,
            versionName = versionName,
            currentVersionCode = 0,
            currentVersionName = "",
            downloadUrl = apkUrl,
            changelog = notesList,
            isCritical = isCritical || (currentVersionCode > 0 && currentVersionCode < minSupported),
            tagName = tag,
            expectedSha256 = sha256,
            expectedSignerSha256 = certSha,
            expectedSizeBytes = sizeBytes,
            releasePageUrl = "https://github.com/$REPO/releases/tag/$tag",
            channel = channel,
            minSdk = minSdk,
            minSupportedVersionCode = minSupported,
            publishedAt = publishedAt
        )
        return entry to info
    }

    fun isTrustedApkUrl(url: String): Boolean =
        url.startsWith(TRUSTED_DOWNLOAD_PREFIX) && url.endsWith(".apk")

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
            return VerificationResult.Rejected("Signing certificate does not match release metadata ($normalizedManifestSigner).")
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

/**
 * Shared coordinator synchronizing WorkSpace OTA state across [UpdateSettingsScreen], [AppUpdateDialog],
 * and [WorkSpaceSelfInstallReceiver].
 */
object WorkSpaceUpdaterCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _uiState = MutableStateFlow(WorkSpaceUpdaterUiState())
    val uiState: StateFlow<WorkSpaceUpdaterUiState> = _uiState.asStateFlow()

    @Volatile
    private var activeJob: Job? = null
    @Volatile
    private var activeApkFile: File? = null
    @Volatile
    private var activeUpdateInfo: AppUpdateInfo? = null

    fun syncFromPrefs(context: Context) {
        val app = context.applicationContext
        val mgr = AppUpdateManager(app)
        val cached = mgr.readCachedFeed()
        _uiState.value = _uiState.value.copy(
            channel = BetaUpdates.activeChannel(app),
            lastCheckAtMs = mgr.lastCheckAtMs(),
            latestUpdate = cached?.latestUpdate ?: _uiState.value.latestUpdate,
            latestOffered = cached?.latestOffered ?: _uiState.value.latestOffered,
            history = cached?.history ?: _uiState.value.history
        )
    }

    suspend fun checkNow(context: Context, forceCheck: Boolean = true): Result<AppUpdateInfo?> {
        val app = context.applicationContext
        val channel = BetaUpdates.activeChannel(app)
        _uiState.value = _uiState.value.copy(channel = channel, isChecking = true, checkError = null)
        val mgr = AppUpdateManager(app)
        val res = mgr.checkForUpdatesFeed(forceCheck = forceCheck)
        res.onSuccess { feed ->
            _uiState.value = _uiState.value.copy(
                channel = feed.channel,
                lastCheckAtMs = mgr.lastCheckAtMs(),
                isChecking = false,
                checkError = null,
                latestUpdate = feed.latestUpdate,
                latestOffered = feed.latestOffered,
                history = feed.history
            )
        }.onFailure { err ->
            _uiState.value = _uiState.value.copy(
                channel = channel,
                lastCheckAtMs = mgr.lastCheckAtMs(),
                isChecking = false,
                checkError = err.message ?: "Could not check WorkSpace updates."
            )
        }
        return res.map { it.latestUpdate }
    }

    fun startDownloadAndInstall(context: Context, info: AppUpdateInfo) {
        val app = context.applicationContext
        if (activeJob?.isActive == true) return
        activeUpdateInfo = info
        activeJob = scope.launch {
            val mgr = AppUpdateManager(app)
            updateDownloadState(DownloadState.Downloading(0f, 0L, info.expectedSizeBytes.coerceAtLeast(0L), 0.0))
            val dl = mgr.downloadApkWithSpeed(info.downloadUrl, info.expectedSizeBytes) { progress, bytes, total, bps ->
                updateDownloadState(DownloadState.Downloading(progress, bytes, total, bps))
            }
            val file = dl.getOrElse { err ->
                if (err is CancellationException) {
                    updateDownloadState(DownloadState.Cancelled("Download cancelled."))
                } else {
                    updateDownloadState(DownloadState.Error(err.message ?: "Download failed."))
                }
                return@launch
            }
            activeApkFile = file
            updateDownloadState(DownloadState.Verifying("Verifying SHA-256, package ${BuildConfig.APPLICATION_ID}, and signing certificate…"))
            val verify = mgr.verifyDownloadedApk(file, info)
            verify.onSuccess { summary ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !app.packageManager.canRequestPackageInstalls()) {
                    updateDownloadState(DownloadState.NeedsInstallPermission(file, summary))
                    return@onSuccess
                }
                updateDownloadState(DownloadState.Completed(file, summary))
                commitInstallerSession(app, file, info, summary)
            }.onFailure { err ->
                file.delete()
                activeApkFile = null
                updateDownloadState(DownloadState.Error(err.message ?: "APK verification failed."))
            }
        }
    }

    fun cancelDownload() {
        activeJob?.cancel()
        activeJob = null
        activeApkFile?.delete()
        activeApkFile = null
        updateDownloadState(DownloadState.Cancelled("Download cancelled."))
    }

    fun retryOrResumeInstall(context: Context, info: AppUpdateInfo) {
        val app = context.applicationContext
        val current = _uiState.value.downloadState
        val existingFile = when (current) {
            is DownloadState.NeedsInstallPermission -> current.file
            is DownloadState.Completed -> current.file
            else -> activeApkFile
        }
        if (existingFile != null && existingFile.isFile) {
            val mgr = AppUpdateManager(app)
            scope.launch {
                val summary = mgr.verifyDownloadedApk(existingFile, info).getOrElse {
                    existingFile.delete()
                    activeApkFile = null
                    startDownloadAndInstall(app, info)
                    return@launch
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !app.packageManager.canRequestPackageInstalls()) {
                    updateDownloadState(DownloadState.NeedsInstallPermission(existingFile, summary))
                } else {
                    commitInstallerSession(app, existingFile, info, summary)
                }
            }
            return
        }
        startDownloadAndInstall(app, info)
    }

    fun onPermissionReturned(context: Context) {
        val app = context.applicationContext
        val state = _uiState.value.downloadState
        val info = activeUpdateInfo ?: _uiState.value.latestUpdate
        if (state is DownloadState.NeedsInstallPermission && info != null &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || app.packageManager.canRequestPackageInstalls())
        ) {
            scope.launch {
                commitInstallerSession(app, state.file, info, state.verificationSummary)
            }
        }
    }

    private fun commitInstallerSession(context: Context, file: File, info: AppUpdateInfo, summary: String) {
        updateDownloadState(DownloadState.Installing("Handing verified APK to Android PackageInstaller…"))
        when (val res = AppUpdateManager(context).commitPackageInstaller(file, info.versionCode)) {
            AppUpdateManager.InstallerCommitResult.Committed -> {
                updateDownloadState(DownloadState.Installing("Waiting for Android installation confirmation…"))
            }
            is AppUpdateManager.InstallerCommitResult.NeedsPermission -> {
                updateDownloadState(DownloadState.NeedsInstallPermission(file, summary))
            }
            is AppUpdateManager.InstallerCommitResult.Failed -> {
                updateDownloadState(DownloadState.Error(res.message))
            }
        }
    }

    fun onConfirmationNeeded(context: Context, confirmation: Intent) {
        val launch = Intent(confirmation).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(launch) }.onFailure {
            updateDownloadState(DownloadState.Error("Android could not open the package installer confirmation dialog."))
        }
    }

    fun onInstallResult(context: Context, status: Int, message: String?) {
        val versionName = activeUpdateInfo?.versionName ?: _uiState.value.latestUpdate?.versionName ?: BuildConfig.VERSION_NAME
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                activeApkFile?.delete()
                activeApkFile = null
                AppUpdateManager.cleanupCacheDir(context)
                updateDownloadState(DownloadState.Installed(versionName))
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                updateDownloadState(DownloadState.Error("Installation was cancelled by the user."))
            }
            else -> {
                val clean = message?.trim().takeUnless { it.isNullOrBlank() } ?: "Android installer failed (status $status)."
                updateDownloadState(DownloadState.Error(clean))
            }
        }
    }

    fun onPackageReplaced(context: Context) {
        activeApkFile = null
        AppUpdateManager.cleanupCacheDir(context)
        updateDownloadState(DownloadState.Installed(BuildConfig.VERSION_NAME))
    }

    fun resetDownloadState() {
        if (activeJob?.isActive == true) activeJob?.cancel()
        activeJob = null
        updateDownloadState(DownloadState.Idle)
    }

    private fun updateDownloadState(state: DownloadState) {
        _uiState.value = _uiState.value.copy(downloadState = state)
    }
}

class AppUpdateManager(private val context: Context) {

    sealed class InstallerCommitResult {
        data object Committed : InstallerCommitResult()
        data object NeedsPermission : InstallerCommitResult()
        data class Failed(val message: String) : InstallerCommitResult()
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun prefs() = context.applicationContext.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE)

    fun lastCheckAtMs(): Long = prefs().getLong(KEY_LAST_CHECK_AT, 0L)

    fun readCachedFeed(): WorkSpaceFeedResult? {
        val channel = BetaUpdates.activeChannel(context)
        val cacheKey = "$channel:${BuildConfig.APK_SUFFIX}"
        val p = prefs()
        if (p.getString(KEY_FEED_KEY, null) != cacheKey) return null
        val json = p.getString(KEY_FEED_JSON, null) ?: return null
        return runCatching {
            WorkSpaceUpdatePolicy.parseSupabaseFeed(
                rawJson = json,
                currentVersionCode = BuildConfig.VERSION_CODE,
                currentVersionName = BuildConfig.VERSION_NAME,
                preferredSuffix = BuildConfig.APK_SUFFIX
            )
        }.getOrNull()
    }

    /**
     * Checks the dedicated "Jarvis WorkSpace OTA" Supabase backend (`workspace-ota-updates`)
     * for compatible `ai.jarrvis` updates and release history.
     */
    suspend fun checkForUpdatesFeed(forceCheck: Boolean = false): Result<WorkSpaceFeedResult> = withContext(Dispatchers.IO) {
        try {
            val channel = BetaUpdates.activeChannel(context)
            val suffix = BuildConfig.APK_SUFFIX
            val cacheKey = "$channel:$suffix"
            val p = prefs()
            val cachedJson = if (p.getString(KEY_FEED_KEY, null) == cacheKey) p.getString(KEY_FEED_JSON, null) else null
            val cachedEtag = if (!forceCheck && cachedJson != null) p.getString(KEY_FEED_ETAG, null) else null

            val endpoint = WorkSpaceSupabaseConfig.feedUrl(channel = channel, suffix = suffix)
            val req = Request.Builder()
                .url(endpoint)
                .header("Accept", "application/json")
                .header("User-Agent", "JARVIS-WorkSpace-Updater/${BuildConfig.VERSION_NAME}")
                .apply {
                    val key = WorkSpaceSupabaseConfig.publishableKey
                    if (key.isNotBlank()) header("apikey", key)
                    if (!cachedEtag.isNullOrBlank()) header("If-None-Match", cachedEtag)
                    if (forceCheck) header("Cache-Control", "no-cache")
                }
                .build()

            val (bodyJson, newEtag) = httpClient.newCall(req).execute().use { response ->
                when {
                    response.code == 304 && cachedJson != null -> cachedJson to (response.header("ETag") ?: cachedEtag)
                    response.isSuccessful -> {
                        val body = response.body?.string()
                            ?: return@withContext Result.failure(Exception("Empty response from WorkSpace update server."))
                        body to response.header("ETag")
                    }
                    response.code == 401 || response.code == 403 -> {
                        return@withContext Result.failure(Exception("WorkSpace update feed rejected credentials (HTTP ${response.code})."))
                    }
                    else -> {
                        return@withContext Result.failure(Exception("Failed to check WorkSpace updates: HTTP ${response.code}"))
                    }
                }
            }

            val parsed = try {
                WorkSpaceUpdatePolicy.parseSupabaseFeed(
                    rawJson = bodyJson,
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    currentVersionName = BuildConfig.VERSION_NAME,
                    preferredSuffix = suffix
                )
            } catch (err: Exception) {
                p.edit().remove(KEY_FEED_ETAG).apply()
                throw err
            }
            p.edit()
                .putLong(KEY_LAST_CHECK_AT, System.currentTimeMillis())
                .putString(KEY_FEED_KEY, cacheKey)
                .putString(KEY_FEED_JSON, bodyJson)
                .apply {
                    if (newEtag != null) putString(KEY_FEED_ETAG, newEtag) else remove(KEY_FEED_ETAG)
                }
                .apply()

            Result.success(parsed)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Failed to check WorkSpace updates: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun checkForUpdates(
        releasesUrl: String = RELEASES_API_URL,
        forceCheck: Boolean = false
    ): Result<AppUpdateInfo?> {
        if (releasesUrl != RELEASES_API_URL) {
            return checkLegacyGitHubReleases(releasesUrl, forceCheck)
        }
        return checkForUpdatesFeed(forceCheck = forceCheck).map { it.latestUpdate }
    }

    private suspend fun checkLegacyGitHubReleases(
        releasesUrl: String,
        forceCheck: Boolean
    ): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(releasesUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "JARVIS-WorkSpace-Updater/${BuildConfig.VERSION_NAME}")
                .apply { if (forceCheck) header("Cache-Control", "no-cache") }
                .build()

            val bodyJson = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Failed to check releases: HTTP ${response.code}"))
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
                    val mReq = Request.Builder().url(url).header("User-Agent", "JARVIS-WorkSpace-Updater/${BuildConfig.VERSION_NAME}").build()
                    httpClient.newCall(mReq).execute().use { r ->
                        if (r.isSuccessful) r.body?.string()?.let { WorkSpaceUpdatePolicy.parseWorkspaceManifest(it, BuildConfig.APK_SUFFIX) } else null
                    }
                }.getOrNull()
            }
            val remoteCode = manifest?.versionCode ?: -1
            val remoteName = manifest?.versionName ?: candidate.versionName
            val isNewer = if (manifest != null) remoteCode > BuildConfig.VERSION_CODE
            else WorkSpaceUpdatePolicy.compareSemver(remoteName, BuildConfig.VERSION_NAME) > 0
            if (!isNewer) return@withContext Result.success(null)
            val downloadUrl = manifest?.apkUrl ?: candidate.fallbackApkUrl ?: return@withContext Result.success(null)
            Result.success(
                AppUpdateInfo(
                    versionCode = if (remoteCode > 0) remoteCode else BuildConfig.VERSION_CODE + 1,
                    versionName = remoteName,
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    currentVersionName = BuildConfig.VERSION_NAME,
                    downloadUrl = downloadUrl,
                    changelog = manifest?.changelog.orEmpty(),
                    isCritical = manifest?.isCritical ?: false,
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
            val channel = BetaUpdates.activeChannel(context)
            val endpoint = WorkSpaceSupabaseConfig.feedUrl(channel = channel, suffix = "-chroot", limit = 5)
            val req = Request.Builder()
                .url(endpoint)
                .header("Accept", "application/json")
                .header("User-Agent", "JARVIS-WorkSpace-Updater/${BuildConfig.VERSION_NAME}")
                .apply {
                    val key = WorkSpaceSupabaseConfig.publishableKey
                    if (key.isNotBlank()) header("apikey", key)
                }
                .build()
            val body = httpClient.newCall(req).execute().use { r ->
                if (r.isSuccessful) r.body?.string().orEmpty() else ""
            }
            if (body.isNotBlank()) {
                val parsed = runCatching {
                    WorkSpaceUpdatePolicy.parseSupabaseFeed(
                        rawJson = body,
                        currentVersionCode = 0,
                        currentVersionName = "0.0.0",
                        preferredSuffix = "-chroot"
                    )
                }.getOrNull()
                val url = parsed?.latestOffered?.apkUrl
                if (url != null && isPublished(url)) return@withContext Result.success(url)
            }

            val ghReq = Request.Builder()
                .url(RELEASES_API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "JARVIS-WorkSpace-Updater/${BuildConfig.VERSION_NAME}")
                .build()
            val ghJson = httpClient.newCall(ghReq).execute().use { r ->
                if (r.isSuccessful) r.body?.string().orEmpty() else ""
            }
            if (ghJson.isNotBlank()) {
                val candidate = WorkSpaceUpdatePolicy.selectCandidateRelease(
                    ghJson, allowPrerelease = BetaUpdates.isEnabled(context), apkSuffix = "-chroot"
                )
                val url = candidate?.fallbackApkUrl
                if (url != null && isPublished(url)) return@withContext Result.success(url)
            }
            Result.failure(Exception("No signed WorkSpace -chroot release APK is published yet."))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadApk(
        downloadUrl: String,
        onProgress: (Float, Long, Long) -> Unit
    ): Result<File> = downloadApkWithSpeed(downloadUrl, -1L) { progress, down, total, _ ->
        onProgress(progress, down, total)
    }

    suspend fun downloadApkWithSpeed(
        downloadUrl: String,
        expectedSizeBytes: Long = -1L,
        onProgress: (Float, Long, Long, Double) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        var targetFile: File? = null
        try {
            if (!WorkSpaceUpdatePolicy.isTrustedApkUrl(downloadUrl)) {
                return@withContext Result.failure(SecurityException("Refusing untrusted WorkSpace APK download URL."))
            }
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
            val totalBytes = if (body.contentLength() > 0L) body.contentLength() else expectedSizeBytes
            val targetDir = File(context.cacheDir, UPDATE_CACHE_SUBDIR).apply { mkdirs() }
            if (totalBytes > 0) {
                StorageSpace.shortage(targetDir, totalBytes * 2 + StorageSpace.MARGIN_BYTES, L.updater.appUpdateManager.theUpdate)?.let {
                    response.close()
                    return@withContext Result.failure(Exception(it))
                }
            }
            cleanupCacheDir(context)
            val apkFile = File(targetDir, "workspace_update_${System.currentTimeMillis()}.apk")
            targetFile = apkFile

            body.byteStream().use { input ->
                apkFile.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var bytesRead: Int
                    var downloadedBytes = 0L
                    val startedAt = SystemClock.elapsedRealtime()
                    var lastEmit = 0L
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        coroutineContext.ensureActive()
                        output.write(buffer, 0, bytesRead)
                        downloadedBytes += bytesRead
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastEmit >= 180L || (totalBytes > 0L && downloadedBytes >= totalBytes)) {
                            lastEmit = now
                            val progress = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                            val elapsedSec = ((now - startedAt).coerceAtLeast(1L)) / 1000.0
                            val bps = downloadedBytes / elapsedSec
                            withContext(Dispatchers.Main) {
                                onProgress(progress, downloadedBytes, totalBytes, bps)
                            }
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
            if (info.expectedSizeBytes > 0L && apkFile.length() != info.expectedSizeBytes) {
                throw SecurityException("APK size mismatch (${apkFile.length()} of ${info.expectedSizeBytes} bytes).")
            }
            val expectedSha = info.expectedSha256?.trim().takeIf { !it.isNullOrBlank() }
                ?: throw SecurityException("Release metadata is missing the required APK SHA-256 checksum.")
            val expectedSigner = info.expectedSignerSha256?.replace(":", "")?.trim().takeIf { !it.isNullOrBlank() }
                ?: throw SecurityException("Release metadata is missing the required signing certificate fingerprint.")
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
            val archiveMinSdk = archiveInfo.applicationInfo?.minSdkVersion ?: info.minSdk
            val archiveSigners = extractSignerDigests(archiveInfo)
            val installedSigners = DependencyManager.installedAppInfo(context, context.packageName)?.certSha256.orEmpty()

            when (val res = WorkSpaceUpdatePolicy.verifyApkCompatibility(
                expectedPackageName = context.packageName,
                currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
                deviceSdkInt = Build.VERSION.SDK_INT,
                expectedFileSha256 = expectedSha,
                actualFileSha256 = actualSha256,
                expectedSignerSha256 = expectedSigner,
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

    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun commitPackageInstaller(apkFile: File, targetVersionCode: Int): InstallerCommitResult {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !app.packageManager.canRequestPackageInstalls()) {
            return InstallerCommitResult.NeedsPermission
        }
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apkFile.length())
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
        }
        var sessionId = -1
        return try {
            sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                FileInputStream(apkFile).use { input ->
                    session.openWrite("workspace-$targetVersionCode.apk", 0L, apkFile.length()).use { output ->
                        input.copyTo(output, 256 * 1024)
                        session.fsync(output)
                    }
                }
                val statusIntent = Intent(app, WorkSpaceSelfInstallReceiver::class.java)
                    .setAction(WorkSpaceSelfInstallReceiver.ACTION_INSTALL_STATUS)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val pending = PendingIntent.getBroadcast(app, sessionId, statusIntent, flags)
                session.commit(pending.intentSender)
            }
            InstallerCommitResult.Committed
        } catch (e: Exception) {
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            Log.e(TAG, "PackageInstaller commit failed: ${e.message}", e)
            InstallerCommitResult.Failed(e.message?.take(180) ?: "Android could not start the package installer.")
        }
    }

    fun installApk(apkFile: File): Boolean {
        return when (commitPackageInstaller(apkFile, BuildConfig.VERSION_CODE + 1)) {
            InstallerCommitResult.Committed -> true
            InstallerCommitResult.NeedsPermission -> {
                runCatching { context.startActivity(installPermissionIntent()) }
                false
            }
            is InstallerCommitResult.Failed -> false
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

    companion object {
        fun cleanupCacheDir(context: Context) {
            runCatching {
                File(context.applicationContext.cacheDir, UPDATE_CACHE_SUBDIR).listFiles()?.forEach { it.delete() }
                context.applicationContext.cacheDir.listFiles { f ->
                    f.name.startsWith("workspace_update_") && f.name.endsWith(".apk")
                }?.forEach { it.delete() }
            }
        }
    }
}
