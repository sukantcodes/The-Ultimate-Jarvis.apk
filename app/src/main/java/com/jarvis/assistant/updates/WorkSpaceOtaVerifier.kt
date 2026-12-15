package com.jarvis.assistant.updates

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Verifies JARVIS WorkSpace (`ai.jarrvis`) packages cleanly and separately from `com.jarvis.assistant`.
 * Never accepts JARVIS APKs for WorkSpace or vice versa.
 */
object WorkSpaceOtaVerifier {

    @Suppress("DEPRECATION")
    fun inspectInstalled(context: Context): WorkSpaceInstalledInfo {
        val pm = context.packageManager
        return try {
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val info = pm.getPackageInfo(WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID, flags)
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            WorkSpaceInstalledInfo(
                installed = true,
                versionCode = code,
                versionName = info.versionName,
                certSha256 = certificateDigests(info),
                enabled = info.applicationInfo?.enabled ?: true
            )
        } catch (_: Exception) {
            WorkSpaceInstalledInfo(
                installed = false,
                versionCode = null,
                versionName = null,
                certSha256 = emptySet(),
                enabled = false
            )
        }
    }

    fun verifyFile(file: File, release: WorkSpaceRelease): String? {
        if (!file.isFile) return "The downloaded WorkSpace APK is missing."
        if (release.sizeBytes > 0L && file.length() != release.sizeBytes) {
            return "Download size mismatch (${file.length()} of ${release.sizeBytes} bytes)."
        }
        val actualSha = OtaVerifier.sha256Hex(file)
        if (!actualSha.equals(release.sha256, ignoreCase = true)) {
            return "Checksum verification failed for WorkSpace APK."
        }
        return null
    }

    @Suppress("DEPRECATION")
    fun verifyArchive(
        context: Context,
        file: File,
        release: WorkSpaceRelease,
        installed: WorkSpaceInstalledInfo = inspectInstalled(context)
    ): String? {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags)
            ?: return "Android could not parse the downloaded WorkSpace APK."
        val archiveCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        val archiveMinSdk = archive.applicationInfo?.minSdkVersion ?: release.minSdk
        return verifyArchiveFacts(
            archivePackageName = archive.packageName,
            archiveVersionCode = archiveCode,
            archiveMinSdk = archiveMinSdk,
            archiveSigners = certificateDigests(archive),
            deviceSdkInt = Build.VERSION.SDK_INT,
            release = release,
            installed = installed
        )
    }

    fun verifyArchiveFacts(
        archivePackageName: String?,
        archiveVersionCode: Long,
        archiveMinSdk: Int,
        archiveSigners: Set<String>,
        deviceSdkInt: Int,
        release: WorkSpaceRelease,
        installed: WorkSpaceInstalledInfo
    ): String? {
        if (archivePackageName != WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID) {
            return "Rejected APK: expected package ${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}, found ${archivePackageName ?: "unknown"}."
        }
        if (archiveVersionCode != release.versionCode) {
            return "APK version code ($archiveVersionCode) does not match manifest (${release.versionCode})."
        }
        if (deviceSdkInt < maxOf(release.minSdk, archiveMinSdk)) {
            return "WorkSpace v${release.versionName} requires Android API ${maxOf(release.minSdk, archiveMinSdk)}."
        }
        if (installed.installed) {
            val installedCode = installed.versionCode ?: 0L
            if (archiveVersionCode <= installedCode) {
                return "WorkSpace v${release.versionName} ($archiveVersionCode) is not newer than installed build $installedCode."
            }
            if (installed.certSha256.isEmpty() || archiveSigners.intersect(installed.certSha256).isEmpty()) {
                return "Signing certificate mismatch with installed JARVIS WorkSpace ($archivePackageName). Existing installation would block upgrade."
            }
        }
        if (archiveSigners.isEmpty()) {
            return "The WorkSpace APK has no signing certificates."
        }
        if (release.certSha256.isBlank()) {
            return "WorkSpace release metadata is missing a signing certificate fingerprint."
        }
        if (archiveSigners.none { it.equals(release.certSha256, ignoreCase = true) }) {
            return "APK signing certificate does not match the WorkSpace release manifest."
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun certificateDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            val s = info.signingInfo
            if (s?.hasMultipleSigners() == true) s.apkContentsSigners else s?.signingCertificateHistory
        } else {
            info.signatures
        }
        return signatures.orEmpty().map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
                .joinToString("") { "%02X".format(it) }.uppercase(Locale.US)
        }.toSet()
    }
}
