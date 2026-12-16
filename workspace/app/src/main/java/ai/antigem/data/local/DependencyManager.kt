package ai.antigem.data.local

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import ai.antigem.BuildConfig
import ai.antigem.data.adb.RootShell
import ai.antigem.data.adb.ShizukuShell
import ai.antigem.data.local.chroot.ChrootManager
import ai.antigem.data.netcap.NetcapManager
import ai.antigem.data.x11.X11DesktopManager
import ai.antigem.ui.components.PermissionUtils
import java.io.File
import java.security.MessageDigest

enum class DependencyImportance {
    REQUIRED,
    RECOMMENDED,
    OPTIONAL
}

enum class DependencyStatus {
    INSTALLED,
    MISSING,
    OPTIONAL_NOT_INSTALLED,
    INCOMPATIBLE,
    UNSUPPORTED
}

enum class DependencyAction {
    NONE,
    REPLAY_SETUP,
    OPEN_TERMUX_API_SETTINGS,
    OPEN_X11_SETTINGS,
    OPEN_NETCAP_SETTINGS,
    OPEN_ADB_SETTINGS,
    OPEN_UPDATES_SETTINGS,
    OPEN_STORAGE_SETTINGS,
    OPEN_NOTIFICATION_SETTINGS,
    OPEN_UNKNOWN_SOURCES_SETTINGS,
    OPEN_BATTERY_SETTINGS,
    OPEN_UPSTREAM_X11_RELEASES
}

data class DependencyItem(
    val id: String,
    val name: String,
    val description: String,
    val importance: DependencyImportance,
    val status: DependencyStatus,
    val installedVersion: String? = null,
    val details: String,
    val guidance: String,
    val action: DependencyAction = DependencyAction.NONE
)

data class DependencySummary(
    val requiredReady: Int,
    val requiredTotal: Int,
    val missingRequired: Int,
    val incompatibleCount: Int,
    val optionalInstalled: Int,
    val optionalTotal: Int
) {
    val allRequiredReady: Boolean get() = missingRequired == 0 && incompatibleCount == 0
}

/**
 * Inspects runtime binaries, Linux environment state, permissions, and companion applications
 * for JARVIS WorkSpace (`ai.jarrvis`). Never auto-downloads or auto-installs third-party APKs.
 */
object DependencyManager {

    data class InstalledAppInfo(
        val packageName: String,
        val versionName: String?,
        val versionCode: Long,
        val certSha256: Set<String>
    )

    fun inspectAll(context: Context): List<DependencyItem> {
        val appContext = context.applicationContext
        val unsupported32Bit = LocalEnvironmentManager.isUnsupported32BitDevice()
        val chrootActive = ChrootManager.isActiveNow()
        val termuxInstalled = LocalEnvironmentManager.isTermuxInstalled(appContext)
        val prefixDir = LocalEnvironmentManager.getPrefixDir(appContext)
        val ownSigners = installedAppInfo(appContext, appContext.packageName)?.certSha256.orEmpty()

        val items = mutableListOf<DependencyItem>()

        // 1. CPU ABI Support
        val abis = Build.SUPPORTED_ABIS.joinToString(", ").ifBlank { "unknown" }
        items += DependencyItem(
            id = "cpu_abi",
            name = "64-bit Architecture (${BuildConfig.TARGET_ABI})",
            description = "On-device Linux rootfs, IDE bridge, and CLI agents require 64-bit ABI support.",
            importance = DependencyImportance.REQUIRED,
            status = if (unsupported32Bit) DependencyStatus.UNSUPPORTED else DependencyStatus.INSTALLED,
            installedVersion = abis,
            details = if (unsupported32Bit) "32-bit device ($abis): local Linux execution is unsupported; remote Server/PC modes remain usable."
            else "Device ABIs: $abis (target ${BuildConfig.TARGET_ABI})",
            guidance = if (unsupported32Bit) "Switch to Remote Server or Connect to PC in Settings -> Where agents run."
            else "Hardware supports local Linux execution.",
            action = if (unsupported32Bit) DependencyAction.NONE else DependencyAction.NONE
        )

        // 2. Local Linux Environment
        val bashFile = File(prefixDir, "bin/bash")
        val envReady = termuxInstalled && bashFile.isFile
        val dpkgCount = File(prefixDir, "var/lib/dpkg/info").listFiles { f -> f.name.endsWith(".list") }?.size ?: 0
        items += DependencyItem(
            id = "linux_rootfs",
            name = if (chrootActive) "Ubuntu Chroot Environment" else "Local Linux Environment (rootfs)",
            description = "Isolated shell, package manager, and workspace runtime under ${appContext.filesDir.absolutePath}.",
            importance = DependencyImportance.REQUIRED,
            status = when {
                unsupported32Bit -> DependencyStatus.UNSUPPORTED
                chrootActive || envReady -> DependencyStatus.INSTALLED
                else -> DependencyStatus.MISSING
            },
            installedVersion = when {
                chrootActive -> "Ubuntu chroot active"
                envReady -> "$dpkgCount dpkg packages"
                else -> null
            },
            details = when {
                chrootActive -> "Using rooted Ubuntu chroot in ${ChrootManager.BASE_DIR}."
                envReady -> "Prefix ready at ${prefixDir.absolutePath} ($dpkgCount packages installed)."
                else -> "Local Linux bootstrap has not been installed yet."
            },
            guidance = "Run the Setup & Repair Wizard to download or restore rootfs without losing settings.",
            action = if (envReady || chrootActive) DependencyAction.NONE else DependencyAction.REPLAY_SETUP
        )

        // 3. AGY IDE Bridge & Termux am.apk IPC
        val bridgeBin = File(prefixDir, "bin/agy_ide_bridge")
        val amApk = File(prefixDir, "libexec/termux-am/am.apk")
        val relocHook = File(prefixDir, "etc/apt/apt.conf.d/99antigem-relocate")
        items += DependencyItem(
            id = "ide_bridge",
            name = "WorkSpace IDE Bridge Binary",
            description = "Local Go agent supervisor, PTY manager, and fast .deb relocation helper.",
            importance = DependencyImportance.REQUIRED,
            status = when {
                bridgeBin.isFile -> DependencyStatus.INSTALLED
                !envReady && !chrootActive -> DependencyStatus.MISSING
                else -> DependencyStatus.INSTALLED
            },
            installedVersion = "v${BuildConfig.VERSION_NAME} (port ${BuildConfig.BRIDGE_PORT})",
            details = if (bridgeBin.isFile) "Unpacked at ${bridgeBin.absolutePath}" else "Bundled in APK assets; unpacked on bridge start.",
            guidance = if (bridgeBin.isFile) "Bridge binary matches this WorkSpace build." else "Open Terminal or replay Setup to unpack runtime binaries.",
            action = if (bridgeBin.isFile) DependencyAction.NONE else DependencyAction.REPLAY_SETUP
        )

        items += DependencyItem(
            id = "termux_am_ipc",
            name = "Termux IPC & .deb Relocator",
            description = "Relocates com.termux packages byte-for-byte to ${appContext.packageName} and provides am.apk.",
            importance = DependencyImportance.REQUIRED,
            status = when {
                chrootActive -> DependencyStatus.INSTALLED
                !envReady -> DependencyStatus.MISSING
                amApk.isFile && relocHook.isFile -> DependencyStatus.INSTALLED
                else -> DependencyStatus.MISSING
            },
            installedVersion = if (amApk.isFile && relocHook.isFile) "Hooked (${appContext.packageName})" else null,
            details = "am.apk: ${if (amApk.isFile) "present" else "missing"} · apt hook: ${if (relocHook.isFile) "active" else "inactive"}",
            guidance = "Open a WorkSpace terminal session or replay Setup to regenerate package hooks.",
            action = if (amApk.isFile && relocHook.isFile) DependencyAction.NONE else DependencyAction.REPLAY_SETUP
        )

        // 4. Core CLI Tools inside prefix
        val cliTools = listOf("bash", "git", "curl", "rg", "python3", "node", "gh")
        val foundTools = cliTools.filter { File(prefixDir, "bin/$it").exists() }
        val missingCore = listOf("bash", "git", "curl", "rg").filterNot { it in foundTools }
        items += DependencyItem(
            id = "core_cli",
            name = "Developer CLI Toolchain",
            description = "Core command-line tools inside WorkSpace shell: bash, git, curl, rg, python3, node, gh.",
            importance = DependencyImportance.RECOMMENDED,
            status = when {
                chrootActive -> DependencyStatus.INSTALLED
                !envReady -> DependencyStatus.MISSING
                missingCore.isEmpty() -> DependencyStatus.INSTALLED
                else -> DependencyStatus.MISSING
            },
            installedVersion = "${foundTools.size}/${cliTools.size} present",
            details = "Available: ${foundTools.joinToString(", ").ifEmpty { "none" }}",
            guidance = if (missingCore.isEmpty()) "All core CLI tools are installed."
            else "Missing recommended tools (${missingCore.joinToString(", ")}). Run: pkg install ${missingCore.joinToString(" ")}",
            action = if (!envReady) DependencyAction.REPLAY_SETUP else DependencyAction.NONE
        )

        // 5. Termux:API (Built-in vs Optional Companion APK)
        val apiPkgInstalled = LocalEnvironmentManager.isTermuxApiPackageInstalled(appContext)
        val externalMode = LocalEnvironmentManager.getTermuxApiProvider(appContext) == LocalEnvironmentManager.TERMUX_API_PROVIDER_EXTERNAL
        val ownApiApp = installedAppInfo(appContext, "${appContext.packageName}.api")
        val legacyApiApp = installedAppInfo(appContext, "ai.antigem.api") ?: installedAppInfo(appContext, "com.termux.api")
        val apiCompat = classifyCompanionCompatibility(
            expectedPackage = "${appContext.packageName}.api",
            installedMatching = ownApiApp,
            otherVariant = legacyApiApp,
            hostSigners = ownSigners
        )
        items += DependencyItem(
            id = "termux_api",
            name = "Termux:API Integration",
            description = "Clipboard, toast, notifications & battery built-in; optional companion unlocks sensors/camera/SMS.",
            importance = if (externalMode) DependencyImportance.RECOMMENDED else DependencyImportance.OPTIONAL,
            status = when {
                !externalMode && apiPkgInstalled -> DependencyStatus.INSTALLED
                externalMode && apiCompat == CompanionCompat.COMPATIBLE -> DependencyStatus.INSTALLED
                apiCompat == CompanionCompat.WRONG_PACKAGE_OR_SIGNER -> DependencyStatus.INCOMPATIBLE
                !externalMode -> DependencyStatus.INSTALLED // Built-in dispatcher works even before external APK
                else -> DependencyStatus.OPTIONAL_NOT_INSTALLED
            },
            installedVersion = buildString {
                append(if (externalMode) "External" else "Built-in")
                ownApiApp?.versionName?.let { append(" · companion v$it") }
            },
            details = when {
                apiCompat == CompanionCompat.WRONG_PACKAGE_OR_SIGNER && legacyApiApp != null ->
                    "Found ${legacyApiApp.packageName}, which does not share ${appContext.packageName}'s package/signature."
                ownApiApp != null -> "Compatible companion ${ownApiApp.packageName} (v${ownApiApp.versionName ?: "?"}) installed."
                else -> "Built-in Termux:API works immediately with zero companion APK; termux-api CLI package: ${if (apiPkgInstalled) "installed" else "pending"}."
            },
            guidance = "Configure Built-in vs External mode under Settings -> Termux Support -> Termux:API.",
            action = DependencyAction.OPEN_TERMUX_API_SETTINGS
        )

        // 6. Termux:X11 Companion (Optional)
        val ownX11 = installedAppInfo(appContext, X11DesktopManager.X11_PACKAGE)
        val otherX11 = installedAppInfo(appContext, "ai.antigem.x11") ?: installedAppInfo(appContext, "com.termux.x11")
        val x11Compat = classifyCompanionCompatibility(
            expectedPackage = X11DesktopManager.X11_PACKAGE,
            installedMatching = ownX11,
            otherVariant = otherX11,
            hostSigners = ownSigners
        )
        items += DependencyItem(
            id = "termux_x11",
            name = "Termux:X11 Graphical Desktop",
            description = "Optional graphical display server for XFCE / VS Code / desktop browsers from WorkSpace.",
            importance = DependencyImportance.OPTIONAL,
            status = when (x11Compat) {
                CompanionCompat.COMPATIBLE -> DependencyStatus.INSTALLED
                CompanionCompat.WRONG_PACKAGE_OR_SIGNER -> DependencyStatus.INCOMPATIBLE
                CompanionCompat.NOT_INSTALLED -> DependencyStatus.OPTIONAL_NOT_INSTALLED
            },
            installedVersion = (ownX11 ?: otherX11)?.versionName?.let { "v$it" },
            details = when (x11Compat) {
                CompanionCompat.COMPATIBLE -> "Compatible ${X11DesktopManager.X11_PACKAGE} installed and sharing UID."
                CompanionCompat.WRONG_PACKAGE_OR_SIGNER -> "Installed ${(ownX11 ?: otherX11)?.packageName} cannot share ${appContext.packageName}'s UID or signature."
                CompanionCompat.NOT_INSTALLED -> "Not installed (only needed if you launch GUI Linux desktop apps)."
            },
            guidance = "Open X11 Desktop settings or review official Termux:X11 companion instructions.",
            action = DependencyAction.OPEN_X11_SETTINGS
        )

        // 7. Network Interceptor Engine (Optional)
        val netcapReady = NetcapManager.engineInstalled(appContext)
        items += DependencyItem(
            id = "netcap",
            name = "Network Interceptor Engine (netcap)",
            description = "Optional HTTPS traffic capture & MCP inspection engine (${BuildConfig.NETCAP_VERSION}).",
            importance = DependencyImportance.OPTIONAL,
            status = if (netcapReady) DependencyStatus.INSTALLED else DependencyStatus.OPTIONAL_NOT_INSTALLED,
            installedVersion = if (netcapReady) "v${BuildConfig.NETCAP_VERSION}" else null,
            details = if (netcapReady) "Verified binary ready locally." else "Downloaded on-demand only if Network Interceptor is enabled.",
            guidance = "Manage in Settings -> Network Interceptor.",
            action = DependencyAction.OPEN_NETCAP_SETTINGS
        )

        // 8. Shizuku & Root Companion (Optional)
        ShizukuShell.init(appContext)
        RootShell.init(appContext)
        val shizuku = ShizukuShell.status.value
        val root = RootShell.state.value
        val elevInstalled = shizuku.ready || root.check == RootShell.Check.GRANTED || shizuku.installed
        items += DependencyItem(
            id = "device_bridge",
            name = "ADB / Shizuku / Root Access",
            description = "Optional elevated shell for Virtual Screen helpers, wireless ADB pairing, or Ubuntu chroot.",
            importance = DependencyImportance.OPTIONAL,
            status = when {
                shizuku.ready || root.check == RootShell.Check.GRANTED -> DependencyStatus.INSTALLED
                shizuku.installed -> DependencyStatus.OPTIONAL_NOT_INSTALLED
                else -> DependencyStatus.OPTIONAL_NOT_INSTALLED
            },
            installedVersion = when {
                root.check == RootShell.Check.GRANTED -> "Root granted"
                shizuku.ready -> "Shizuku ready (${shizuku.userLabel})"
                shizuku.installed -> "Shizuku installed"
                else -> null
            },
            details = "Shizuku installed: ${shizuku.installed} (ready: ${shizuku.ready}) · Root check: ${root.check.name}",
            guidance = "Configure wireless ADB, Shizuku, or root access in Settings -> ADB Connect.",
            action = DependencyAction.OPEN_ADB_SETTINGS
        )

        // 9. Android Permissions (Notifications + Unknown App Installs + Battery Optimization)
        val notifOk = PermissionUtils.hasNotificationPermission(appContext)
        items += DependencyItem(
            id = "perm_notifications",
            name = "Notifications Permission",
            description = "Keeps the foreground terminal/agent execution service alive and notifies when builds finish.",
            importance = DependencyImportance.REQUIRED,
            status = if (notifOk) DependencyStatus.INSTALLED else DependencyStatus.MISSING,
            installedVersion = if (notifOk) "Granted" else null,
            details = if (notifOk) "Notifications enabled." else "Android may terminate background terminal/agent sessions without foreground notification permission.",
            guidance = "Allow notifications for JARVIS WorkSpace in Android App Settings.",
            action = if (notifOk) DependencyAction.NONE else DependencyAction.OPEN_NOTIFICATION_SETTINGS
        )

        val storageOk = PermissionUtils.hasStoragePermission(appContext)
        items += DependencyItem(
            id = "perm_storage",
            name = "Shared Storage Access",
            description = "Allows reading/writing backups in Download/JARVIS-WorkSpace and opening phone project folders.",
            importance = DependencyImportance.RECOMMENDED,
            status = if (storageOk) DependencyStatus.INSTALLED else DependencyStatus.MISSING,
            installedVersion = if (storageOk) "Granted" else null,
            details = if (storageOk) "Full file access granted." else "Required for full file explorer coverage and easy backup exports.",
            guidance = "Grant storage access in Android Settings.",
            action = if (storageOk) DependencyAction.NONE else DependencyAction.OPEN_STORAGE_SETTINGS
        )

        val canInstall = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else true
        items += DependencyItem(
            id = "perm_install",
            name = "Install Unknown Apps (Self-OTA)",
            description = "Allows JARVIS WorkSpace to hand verified OTA APK updates to Android's package installer.",
            importance = DependencyImportance.RECOMMENDED,
            status = if (canInstall) DependencyStatus.INSTALLED else DependencyStatus.OPTIONAL_NOT_INSTALLED,
            installedVersion = if (canInstall) "Allowed" else null,
            details = if (canInstall) "Permitted to launch Android PackageInstaller." else "Android will prompt when installing a WorkSpace OTA update.",
            guidance = "Enable 'Allow from this source' in Android App Info if preparing for in-app updates.",
            action = if (canInstall) DependencyAction.NONE else DependencyAction.OPEN_UNKNOWN_SOURCES_SETTINGS
        )

        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(appContext.packageName) ?: true
        items += DependencyItem(
            id = "perm_battery",
            name = "Unrestricted Battery Usage",
            description = "Prevents Doze from suspending long-running builds or agent streams.",
            importance = DependencyImportance.RECOMMENDED,
            status = if (batteryUnrestricted) DependencyStatus.INSTALLED else DependencyStatus.OPTIONAL_NOT_INSTALLED,
            installedVersion = if (batteryUnrestricted) "Unrestricted" else "Optimized",
            details = if (batteryUnrestricted) "Battery optimizations disabled for WorkSpace." else "Battery optimization active; background tasks may sleep.",
            guidance = "Set Battery usage to Unrestricted in Android Settings for reliable agent runs.",
            action = if (batteryUnrestricted) DependencyAction.NONE else DependencyAction.OPEN_BATTERY_SETTINGS
        )

        return items
    }

    enum class CompanionCompat { COMPATIBLE, WRONG_PACKAGE_OR_SIGNER, NOT_INSTALLED }

    internal fun classifyCompanionCompatibility(
        expectedPackage: String,
        installedMatching: InstalledAppInfo?,
        otherVariant: InstalledAppInfo?,
        hostSigners: Set<String>
    ): CompanionCompat {
        if (installedMatching != null) {
            return if (hostSigners.isEmpty() || installedMatching.certSha256.intersect(hostSigners).isNotEmpty()) {
                CompanionCompat.COMPATIBLE
            } else {
                CompanionCompat.WRONG_PACKAGE_OR_SIGNER
            }
        }
        if (otherVariant != null && otherVariant.packageName != expectedPackage) {
            return CompanionCompat.WRONG_PACKAGE_OR_SIGNER
        }
        return CompanionCompat.NOT_INSTALLED
    }

    fun summarize(items: List<DependencyItem>): DependencySummary {
        val req = items.filter { it.importance == DependencyImportance.REQUIRED }
        val opt = items.filter { it.importance == DependencyImportance.OPTIONAL }
        return DependencySummary(
            requiredReady = req.count { it.status == DependencyStatus.INSTALLED },
            requiredTotal = req.size,
            missingRequired = req.count { it.status == DependencyStatus.MISSING || it.status == DependencyStatus.UNSUPPORTED },
            incompatibleCount = items.count { it.status == DependencyStatus.INCOMPATIBLE },
            optionalInstalled = opt.count { it.status == DependencyStatus.INSTALLED },
            optionalTotal = opt.size
        )
    }

    @Suppress("DEPRECATION")
    fun installedAppInfo(context: Context, packageName: String): InstalledAppInfo? = try {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val info: PackageInfo = pm.getPackageInfo(packageName, flags)
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        val sigBytes: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val sInfo = info.signingInfo
            val arr = if (sInfo?.hasMultipleSigners() == true) sInfo.apkContentsSigners else sInfo?.signingCertificateHistory
            arr?.map { it.toByteArray() }.orEmpty()
        } else {
            info.signatures?.map { it.toByteArray() }.orEmpty()
        }
        InstalledAppInfo(
            packageName = packageName,
            versionName = info.versionName,
            versionCode = versionCode,
            certSha256 = sigBytes.map(::sha256Hex).toSet()
        )
    } catch (_: Exception) {
        null
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it) }
}
