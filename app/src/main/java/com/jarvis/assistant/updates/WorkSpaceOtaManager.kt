package com.jarvis.assistant.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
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
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Independent discovery, download, integrity/signer verification, and Android PackageInstaller orchestrator
 * for JARVIS WorkSpace (`ai.jarrvis`) inside JARVIS (`com.jarvis.assistant`).
 */
object WorkSpaceOtaManager {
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

    fun refreshInstalledStatus(context: Context): WorkSpaceInstalledInfo {
        val info = WorkSpaceOtaVerifier.inspectInstalled(context.applicationContext)
        _installed.value = info
        when (val cur = _state.value) {
            is WorkSpaceOtaState.UpToDate -> _state.value = cur.copy(installed = info)
            is WorkSpaceOtaState.NoReleasePublished -> _state.value = cur.copy(installed = info)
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

    suspend fun check(context: Context, includePrereleases: Boolean = false) {
        val app = context.applicationContext
        val info = WorkSpaceOtaVerifier.inspectInstalled(app)
        _installed.value = info
        if (activeDownloadJob?.isActive == true ||
            _state.value is WorkSpaceOtaState.Verifying ||
            _state.value is WorkSpaceOtaState.Installing
        ) return

        _state.value = WorkSpaceOtaState.Checking
        val suffix = if (Build.SUPPORTED_ABIS.any { it == "x86_64" } && Build.SUPPORTED_ABIS.none { it.startsWith("arm") }) "-x86_64" else ""

        val result = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(WorkSpaceOtaConfig.RELEASES_API_URL)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "JARVIS-DualOTA")
                    .build()
                val json = http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("GitHub returned HTTP ${resp.code}.")
                    resp.body?.string() ?: throw IOException("Empty GitHub Releases response.")
                }
                val candidate = WorkSpaceFeedParser.pickLatestCandidate(json, includePrereleases, suffix)
                    ?: return@runCatching null
                val manifestUrl = candidate.manifestUrl
                    ?: throw OtaFormatException("Release ${candidate.tag} has no verified workspace-manifest.json.")
                val mReq = Request.Builder()
                    .url(manifestUrl)
                    .header("User-Agent", "JARVIS-DualOTA")
                    .build()
                val manifestJson = http.newCall(mReq).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("Failed to fetch WorkSpace manifest (HTTP ${r.code}).")
                    r.body?.string() ?: throw IOException("Empty WorkSpace manifest.")
                }
                WorkSpaceFeedParser.parseManifest(candidate, manifestJson, suffix)
                    ?: throw OtaFormatException("No compatible WorkSpace variant found in ${candidate.tag}.")
            }
        }

        result.onSuccess { rel ->
            if (rel == null) {
                pendingRelease = null
                _state.value = WorkSpaceOtaState.NoReleasePublished(
                    installed = info,
                    message = if (info.installed) {
                        "JARVIS WorkSpace v${info.versionName ?: "?"} is installed. No signed WorkSpace GitHub release is published yet."
                    } else {
                        "No signed JARVIS WorkSpace release APK is published yet (workspace-v*)."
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
                message = err.message ?: "Could not check WorkSpace releases.",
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
        val info = WorkSpaceOtaVerifier.inspectInstalled(context.applicationContext)
        _installed.value = info
        val rel = pendingRelease
        _state.value = when {
            rel == null -> WorkSpaceOtaState.NoReleasePublished(info, "Cancelled.")
            !info.installed -> WorkSpaceOtaState.NotInstalledAvailable(rel)
            rel.versionCode > (info.versionCode ?: 0L) -> WorkSpaceOtaState.UpdateAvailable(info, rel)
            else -> WorkSpaceOtaState.UpToDate(info, "Cancelled.", rel)
        }
    }

    fun installDownloaded(context: Context) {
        val app = context.applicationContext
        val rel = pendingRelease ?: return
        val file = pendingApkFile ?: return
        scope.launch {
            commitInstall(app, file, rel)
        }
    }

    fun installPermissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private suspend fun downloadVerifyAndOffer(app: Context, release: WorkSpaceRelease) {
        val dir = File(app.cacheDir, "workspace_ota").apply { mkdirs() }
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
                            if (now - lastEmit >= 200L) {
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
                _state.value = WorkSpaceOtaState.Failed(fileError, release, canRetry = true)
                return
            }
            val archiveError = WorkSpaceOtaVerifier.verifyArchive(app, target, release, installedNow)
            if (archiveError != null) {
                target.delete()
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
            throw ce
        } catch (e: Exception) {
            target.delete()
            _state.value = WorkSpaceOtaState.Failed(e.message ?: "WorkSpace download failed.", release, canRetry = true)
        }
    }

    private suspend fun commitInstall(app: Context, file: File, release: WorkSpaceRelease) = lock.withLock {
        val installedNow = WorkSpaceOtaVerifier.inspectInstalled(app)
        val checkErr = WorkSpaceOtaVerifier.verifyFile(file, release)
            ?: WorkSpaceOtaVerifier.verifyArchive(app, file, release, installedNow)
        if (checkErr != null) {
            file.delete()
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

    fun onConfirmationNeeded(context: Context, confirmation: Intent) {
        val launch = Intent(confirmation).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(launch) }.onFailure {
            _state.value = WorkSpaceOtaState.Failed(
                "Android could not open the WorkSpace install prompt.",
                pendingRelease,
                canRetry = true
            )
        }
    }

    fun onInstallStatus(context: Context, status: Int, message: String?) {
        val rel = pendingRelease
        val info = refreshInstalledStatus(context)
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                pendingApkFile?.delete()
                pendingApkFile = null
                _state.value = WorkSpaceOtaState.UpToDate(
                    installed = info,
                    message = "JARVIS WorkSpace v${info.versionName ?: rel?.versionName ?: ""} installed cleanly.",
                    release = rel
                )
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                _state.value = WorkSpaceOtaState.Failed("Installation was cancelled by the user.", rel, canRetry = true)
            }
            else -> {
                val clean = message?.trim().takeUnless { it.isNullOrBlank() } ?: "Installation failed (status $status)."
                _state.value = WorkSpaceOtaState.Failed(clean, rel, canRetry = true)
            }
        }
    }
}
