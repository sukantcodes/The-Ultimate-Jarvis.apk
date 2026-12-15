package com.jarvis.assistant.updates

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Independent discovery, download, integrity/signer verification, Android PackageInstaller orchestrator,
 * and post-install auto-launch handler for JARVIS WorkSpace (`ai.jarrvis`) inside JARVIS (`com.jarvis.assistant`).
 *
 * Uses the dedicated "Jarvis WorkSpace OTA" Supabase backend (never JARVIS's production Supabase).
 */
object WorkSpaceOtaManager {
    private const val PREFS = "jarvis_workspace_ota"
    private const val KEY_CHANNEL = "ws_channel"
    private const val KEY_LAST_CHECK = "ws_last_check_at"
    private const val KEY_FEED_KEY = "ws_feed_key"
    private const val KEY_FEED_BODY = "ws_feed_body"
    private const val KEY_FEED_ETAG = "ws_feed_etag"
    private const val SPACE_MARGIN_BYTES = 48L * 1024L * 1024L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val _state = MutableStateFlow<WorkSpaceOtaState>(WorkSpaceOtaState.Idle)
    val state: StateFlow<WorkSpaceOtaState> = _state.asStateFlow()

    private val _installed = MutableStateFlow(
        WorkSpaceInstalledInfo(installed = false, versionCode = null, versionName = null, certSha256 = emptySet())
    )
    val installed: StateFlow<WorkSpaceInstalledInfo> = _installed.asStateFlow()

    @Volatile
    private var activeDownloadJob: Job? = null
    @Volatile
    private var pendingRelease: WorkSpaceRelease? = null
    @Volatile
    private var pendingApkFile: File? = null
    @Volatile
    private var uiVisible: Boolean = false
    @Volatile
    private var uiResumed: Boolean = false
    @Volatile
    private var pendingAutoLaunchOnResume: Boolean = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun setUiVisible(visible: Boolean) {
        uiVisible = visible
        if (!visible) uiResumed = false
    }

    fun setUiResumed(resumed: Boolean) {
        uiResumed = resumed
        if (resumed) uiVisible = true
    }

    fun selectedChannel(context: Context): String {
        val raw = prefs(context).getString(KEY_CHANNEL, "stable") ?: "stable"
        return if (raw.equals("beta", ignoreCase = true)) "beta" else "stable"
    }

    fun setChannel(context: Context, channel: String) {
        val clean = if (channel.equals("beta", ignoreCase = true)) "beta" else "stable"
        prefs(context).edit().putString(KEY_CHANNEL, clean).apply()
    }

    fun lastCheckAt(context: Context): Long = prefs(context).getLong(KEY_LAST_CHECK, 0L)

    fun refreshInstalledStatus(context: Context): WorkSpaceInstalledInfo {
        val info = WorkSpaceOtaVerifier.inspectInstalled(context.applicationContext)
        _installed.value = info
        when (val cur = _state.value) {
            is WorkSpaceOtaState.UpToDate -> _state.value = cur.copy(installed = info)
            is WorkSpaceOtaState.NoReleasePublished -> _state.value = cur.copy(installed = info)
            is WorkSpaceOtaState.InstalledReady -> _state.value = cur.copy(installed = info)
            is WorkSpaceOtaState.NotInstalledAvailable -> if (info.installed) {
                val rel = cur.release
                _state.value = if ((info.versionCode ?: 0L) >= rel.versionCode) {
                    WorkSpaceOtaState.UpToDate(info, "JARVIS WorkSpace v${info.versionName ?: rel.versionName} is installed and up to date.", rel)
                } else {
                    WorkSpaceOtaState.UpdateAvailable(info, rel)
                }
            }
            is WorkSpaceOtaState.UpdateAvailable -> {
                if (!info.installed) {
                    _state.value = WorkSpaceOtaState.NotInstalledAvailable(cur.release)
                } else if ((info.versionCode ?: 0L) >= cur.release.versionCode) {
                    _state.value = WorkSpaceOtaState.UpToDate(info, "JARVIS WorkSpace v${info.versionName ?: cur.release.versionName} is installed and up to date.", cur.release)
                }
            }
            else -> Unit
        }
        return info
    }

    suspend fun check(context: Context, includePrereleases: Boolean = false, manual: Boolean = false) {
        val app = context.applicationContext
        val info = WorkSpaceOtaVerifier.inspectInstalled(app)
        _installed.value = info
        if (activeDownloadJob?.isActive == true ||
            _state.value is WorkSpaceOtaState.Verifying ||
            _state.value is WorkSpaceOtaState.Installing
        ) return

        _state.value = WorkSpaceOtaState.Checking
        val suffix = preferredSuffix()
        val channel = if (includePrereleases) "beta" else selectedChannel(app)
        val cacheKey = "$channel:$suffix"
        val p = prefs(app)
        val cachedBody = if (p.getString(KEY_FEED_KEY, null) == cacheKey) p.getString(KEY_FEED_BODY, null) else null
        val cachedEtag = if (!manual && cachedBody != null) p.getString(KEY_FEED_ETAG, null) else null

        val result = withContext(Dispatchers.IO) {
            runCatching {
                val feedUrl = WorkSpaceOtaConfig.feedUrl(channel = channel, suffix = suffix, limit = 10)
                val req = Request.Builder()
                    .url(feedUrl)
                    .header("Accept", "application/json")
                    .header("User-Agent", "JARVIS-DualOTA")
                    .apply {
                        val key = WorkSpaceOtaConfig.supabasePublishableKey
                        if (key.isNotBlank()) header("apikey", key)
                        if (!cachedEtag.isNullOrBlank()) header("If-None-Match", cachedEtag)
                        if (manual) header("Cache-Control", "no-cache")
                    }
                    .build()

                val (json, etag) = http.newCall(req).execute().use { resp ->
                    when {
                        resp.code == 304 && cachedBody != null -> cachedBody to (resp.header("ETag") ?: cachedEtag)
                        resp.isSuccessful -> {
                            val body = resp.body?.string() ?: throw IOException("Empty WorkSpace OTA feed response.")
                            body to resp.header("ETag")
                        }
                        else -> throw IOException("WorkSpace OTA server returned HTTP ${resp.code}.")
                    }
                }
                val parsed = try {
                    WorkSpaceFeedParser.parseSupabaseFeed(json, suffix)
                } catch (err: Exception) {
                    p.edit().remove(KEY_FEED_ETAG).apply()
                    throw err
                }
                p.edit()
                    .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                    .putString(KEY_FEED_KEY, cacheKey)
                    .putString(KEY_FEED_BODY, json)
                    .apply {
                        if (etag != null) putString(KEY_FEED_ETAG, etag) else remove(KEY_FEED_ETAG)
                    }
                    .apply()
                parsed.latest
            }
        }

        result.onSuccess { rel ->
            if (rel == null) {
                pendingRelease = null
                _state.value = WorkSpaceOtaState.NoReleasePublished(
                    installed = info,
                    message = if (info.installed) {
                        "JARVIS WorkSpace v${info.versionName ?: "?"} is installed. No signed WorkSpace release is published on the $channel channel yet."
                    } else {
                        "No signed JARVIS WorkSpace release is published on the $channel channel yet."
                    }
                )
            } else {
                pendingRelease = rel
                _state.value = when {
                    !info.installed -> WorkSpaceOtaState.NotInstalledAvailable(rel)
                    rel.versionCode > (info.versionCode ?: 0L) -> WorkSpaceOtaState.UpdateAvailable(info, rel)
                    else -> WorkSpaceOtaState.UpToDate(
                        installed = info,
                        message = "JARVIS WorkSpace v${info.versionName ?: rel.versionName} is installed and up to date.",
                        release = rel
                    )
                }
            }
        }.onFailure { err ->
            _state.value = WorkSpaceOtaState.Failed(
                message = friendlyError(err),
                release = pendingRelease,
                canRetry = true
            )
        }
    }

    fun startDownload(context: Context) {
        val app = context.applicationContext
        val release = pendingRelease ?: return
        if (activeDownloadJob?.isActive == true) return
        activeDownloadJob = scope.launch {
            downloadVerifyAndOffer(app, release)
        }
    }

    fun cancelDownload(context: Context) {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        pendingApkFile?.delete()
        pendingApkFile = null
        cleanupCacheDir(context)
        val info = WorkSpaceOtaVerifier.inspectInstalled(context.applicationContext)
        _installed.value = info
        val rel = pendingRelease
        _state.value = when {
            rel == null -> WorkSpaceOtaState.NoReleasePublished(info, "Download cancelled.")
            !info.installed -> WorkSpaceOtaState.NotInstalledAvailable(rel)
            rel.versionCode > (info.versionCode ?: 0L) -> WorkSpaceOtaState.UpdateAvailable(info, rel)
            else -> WorkSpaceOtaState.UpToDate(info, "Download cancelled.", rel)
        }
    }

    fun installDownloaded(context: Context) {
        val app = context.applicationContext
        val rel = pendingRelease ?: return
        val file = pendingApkFile ?: run {
            startDownload(app)
            return
        }
        scope.launch {
            commitInstall(app, file, rel)
        }
    }

    fun installPermissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun preferredSuffix(): String =
        if (Build.SUPPORTED_ABIS.any { it == "x86_64" } && Build.SUPPORTED_ABIS.none { it.startsWith("arm") }) "-x86_64" else ""

    private suspend fun downloadVerifyAndOffer(app: Context, release: WorkSpaceRelease) {
        val dir = File(app.cacheDir, "workspace_ota").apply { mkdirs() }
        cleanupCacheDir(app)
        val freeBytes = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        val needed = release.sizeBytes + SPACE_MARGIN_BYTES
        if (freeBytes < needed) {
            _state.value = WorkSpaceOtaState.Failed(
                message = "Not enough free storage. JARVIS needs at least ${OtaFormat.bytes(needed)} free to download WorkSpace.",
                release = release,
                canRetry = true
            )
            return
        }

        val target = File(dir, "workspace-${release.versionCode}.apk")
        pendingApkFile = target

        try {
            _state.value = WorkSpaceOtaState.Downloading(release, 0L, release.sizeBytes, 0.0)
            val req = Request.Builder()
                .url(release.apkUrl)
                .header("User-Agent", "JARVIS-DualOTA")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Download failed: HTTP ${resp.code}")
                val body = resp.body ?: throw IOException("Empty download stream")
                val total = if (body.contentLength() > 0L) body.contentLength() else release.sizeBytes
                val buf = ByteArray(64 * 1024)
                var downloaded = 0L
                val startedAt = SystemClock.elapsedRealtime()
                var lastEmit = 0L

                body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastEmit >= 200L || downloaded >= total) {
                                lastEmit = now
                                val elapsedSec = ((now - startedAt).coerceAtLeast(1L)) / 1000.0
                                _state.value = WorkSpaceOtaState.Downloading(
                                    release = release,
                                    bytes = downloaded,
                                    total = total,
                                    bytesPerSecond = downloaded / elapsedSec
                                )
                            }
                        }
                        output.flush()
                    }
                }
            }

            _state.value = WorkSpaceOtaState.Verifying(release)
            val installedNow = WorkSpaceOtaVerifier.inspectInstalled(app)
            _installed.value = installedNow

            val fileError = WorkSpaceOtaVerifier.verifyFile(target, release)
            if (fileError != null) {
                target.delete()
                pendingApkFile = null
                _state.value = WorkSpaceOtaState.Failed(fileError, release, canRetry = true)
                return
            }
            val archiveError = WorkSpaceOtaVerifier.verifyArchive(app, target, release, installedNow)
            if (archiveError != null) {
                target.delete()
                pendingApkFile = null
                _state.value = WorkSpaceOtaState.Failed(archiveError, release, canRetry = false)
                return
            }

            _state.value = WorkSpaceOtaState.Ready(
                release = release,
                verificationSummary = "Verified ${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID} SHA-256 & signing compatibility."
            )
            commitInstall(app, target, release)
        } catch (ce: CancellationException) {
            target.delete()
            pendingApkFile = null
            throw ce
        } catch (e: Exception) {
            target.delete()
            pendingApkFile = null
            _state.value = WorkSpaceOtaState.Failed(friendlyError(e), release, canRetry = true)
        }
    }

    private suspend fun commitInstall(app: Context, file: File, release: WorkSpaceRelease) = lock.withLock {
        val installedNow = WorkSpaceOtaVerifier.inspectInstalled(app)
        val checkErr = WorkSpaceOtaVerifier.verifyFile(file, release)
            ?: WorkSpaceOtaVerifier.verifyArchive(app, file, release, installedNow)
        if (checkErr != null) {
            file.delete()
            pendingApkFile = null
            _state.value = WorkSpaceOtaState.Failed(checkErr, release, canRetry = false)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !app.packageManager.canRequestPackageInstalls()) {
            _state.value = WorkSpaceOtaState.NeedsInstallPermission(release)
            return
        }
        _state.value = WorkSpaceOtaState.Installing(release)
        when (val outcome = WorkSpaceOtaInstaller.commit(app, file, release)) {
            is WorkSpaceOtaInstaller.Outcome.Committed -> Unit
            is WorkSpaceOtaInstaller.Outcome.Failed -> {
                _state.value = WorkSpaceOtaState.Failed(outcome.message, release, canRetry = true)
            }
        }
    }

    fun onPermissionReturned(context: Context) {
        val app = context.applicationContext
        val rel = pendingRelease ?: return
        val file = pendingApkFile ?: return
        if (_state.value is WorkSpaceOtaState.NeedsInstallPermission &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || app.packageManager.canRequestPackageInstalls())
        ) {
            scope.launch {
                commitInstall(app, file, rel)
            }
        }
    }

    fun onConfirmationNeeded(context: Context, confirmation: Intent) {
        val launch = Intent(confirmation).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(launch) }.onFailure {
            OtaNotifier.workSpaceConfirmInstall(context, launch)
            _state.value = WorkSpaceOtaState.Failed(
                "Android prevented opening the WorkSpace installer prompt automatically. Tap Retry or open the notification.",
                pendingRelease,
                canRetry = true
            )
        }
    }

    fun onInstallStatus(
        context: Context,
        status: Int,
        message: String?,
        onFinished: (() -> Unit)? = null
    ) {
        val app = context.applicationContext
        scope.launch {
            try {
                val rel = pendingRelease
                val info = refreshInstalledStatus(app)
                when (status) {
                    PackageInstaller.STATUS_SUCCESS -> {
                        pendingApkFile?.delete()
                        pendingApkFile = null
                        cleanupCacheDir(app)

                        if (!info.installed) {
                            _state.value = WorkSpaceOtaState.Failed(
                                "Android returned success, but ${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID} is not visible to PackageManager.",
                                rel,
                                canRetry = true
                            )
                            return@launch
                        }

                        val launchIntent = WorkSpaceLauncher.buildLaunchIntent(app)
                        val canLaunchDirectlyFromHere = uiResumed || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                        if (canLaunchDirectlyFromHere && launchIntent != null) {
                            val launchErr = WorkSpaceLauncher.launchInstalled(app)
                            if (launchErr == null) {
                                pendingAutoLaunchOnResume = false
                                OtaNotifier.clearWorkSpaceInstalled(app)
                                _state.value = WorkSpaceOtaState.InstalledReady(
                                    installed = info,
                                    release = rel,
                                    autoLaunchAttempted = true,
                                    autoLaunchBlockedReason = null
                                )
                            } else {
                                pendingAutoLaunchOnResume = false
                                OtaNotifier.workSpaceInstalled(app, info.versionName ?: rel?.versionName ?: "", launchIntent)
                                _state.value = WorkSpaceOtaState.InstalledReady(
                                    installed = info,
                                    release = rel,
                                    autoLaunchAttempted = true,
                                    autoLaunchBlockedReason = "Android prevented automatic launch ($launchErr). Tap Open WorkSpace below."
                                )
                            }
                        } else {
                            // JARVIS is paused/backgrounded behind PackageInstaller on Android 10+:
                            // queue immediate launch when SoftwareUpdatesActivity resumes AND post direct launch notification.
                            pendingAutoLaunchOnResume = true
                            OtaNotifier.workSpaceInstalled(app, info.versionName ?: rel?.versionName ?: "", launchIntent)
                            _state.value = WorkSpaceOtaState.InstalledReady(
                                installed = info,
                                release = rel,
                                autoLaunchAttempted = false,
                                autoLaunchBlockedReason = if (launchIntent == null) {
                                    "JARVIS WorkSpace installed, but its launcher activity could not be resolved automatically."
                                } else {
                                    "JARVIS WorkSpace installed! Opening automatically, or tap Open WorkSpace below."
                                }
                            )
                        }
                    }
                    PackageInstaller.STATUS_FAILURE_ABORTED -> {
                        pendingAutoLaunchOnResume = false
                        _state.value = WorkSpaceOtaState.Failed("Installation was cancelled by the user.", rel, canRetry = true)
                    }
                    else -> {
                        pendingAutoLaunchOnResume = false
                        val clean = message?.trim().takeUnless { it.isNullOrBlank() } ?: "Installation failed (status $status)."
                        _state.value = WorkSpaceOtaState.Failed(clean, rel, canRetry = true)
                    }
                }
            } finally {
                onFinished?.invoke()
            }
        }
    }

    /**
     * Called when [SoftwareUpdatesActivity] resumes. If Android confirmed installation while
     * PackageInstaller was covering JARVIS, launches WorkSpace immediately from the foreground.
     */
    fun onHostResumed(activity: Activity) {
        val app = activity.applicationContext
        val info = refreshInstalledStatus(app)
        if (!pendingAutoLaunchOnResume) return
        pendingAutoLaunchOnResume = false
        if (!info.installed) return

        val err = WorkSpaceLauncher.launchInstalled(activity)
        if (err == null) {
            OtaNotifier.clearWorkSpaceInstalled(app)
        }
        val cur = _state.value
        val rel = (cur as? WorkSpaceOtaState.InstalledReady)?.release ?: pendingRelease
        _state.value = WorkSpaceOtaState.InstalledReady(
            installed = info,
            release = rel,
            autoLaunchAttempted = true,
            autoLaunchBlockedReason = err?.let { "Android prevented automatic launch ($it). Tap Open WorkSpace below." }
        )
    }

    private fun friendlyError(err: Throwable): String = when (err) {
        is OtaFormatException -> err.message ?: "WorkSpace update metadata was invalid."
        is UnknownHostException, is SocketTimeoutException, is ConnectException ->
            "Could not reach the WorkSpace OTA server. Check your internet connection and tap Retry."
        else -> {
            val msg = err.message ?: "WorkSpace operation failed."
            if (msg.contains("ENOSPC", ignoreCase = true) || msg.contains("No space", ignoreCase = true)) {
                "Not enough storage space to download JARVIS WorkSpace."
            } else {
                msg
            }
        }
    }

    private fun cleanupCacheDir(context: Context) {
        runCatching {
            File(context.applicationContext.cacheDir, "workspace_ota").listFiles()?.forEach { it.delete() }
        }
    }
}
