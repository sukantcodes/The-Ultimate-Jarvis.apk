package ai.antigem.ui.settings

import android.os.Build
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ai.antigem.BuildConfig
import ai.antigem.data.updater.AppUpdateManager
import ai.antigem.data.updater.BackgroundUpdateCheck
import ai.antigem.data.updater.BetaUpdates
import ai.antigem.data.updater.DownloadState
import ai.antigem.data.updater.WorkSpaceUpdaterCoordinator
import ai.antigem.i18n.L
import ai.antigem.theme.AppColors
import ai.antigem.ui.components.bouncyVerticalScroll
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.toggleRowSemantics
import ai.antigem.ui.settings.search.SearchableSetting
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Settings > Updates: Complete independent JARVIS WorkSpace (`ai.jarrvis`) Software Updates screen.
 * Displays installed version, latest offered version, active release channel, last check timestamp,
 * release notes, live download progress/cancellation/retry, SHA-256 & signing certificate verification,
 * Android PackageInstaller handoff, release history, beta channel opt-in, and automatic background checks.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun UpdateSettingsScreen(cardBg: Color, cardBorder: BorderStroke) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val updateManager = remember(context) { AppUpdateManager(context) }

    val uiState by WorkSpaceUpdaterCoordinator.uiState.collectAsState()

    var betaUpdates by remember { mutableStateOf(BetaUpdates.isEnabled(context)) }
    val alwaysBeta = remember { ai.antigem.data.debug.DeveloperOptions.alwaysBeta(context) }
    var betaTurnedOff by remember { mutableStateOf(BetaUpdates.turnedOffByStable(context)) }
    var showBetaConfirm by remember { mutableStateOf(false) }

    val saved = remember { BackgroundUpdateCheck.get(context) }
    var backgroundOn by remember { mutableStateOf(saved.enabled) }
    var everyText by remember { mutableStateOf(saved.every.toString()) }
    var unit by remember { mutableStateOf(saved.unit) }
    var every by remember { mutableStateOf(saved.every) }
    val everyValid = everyText.toIntOrNull()?.takeIf { it in 1..BackgroundUpdateCheck.MAX_EVERY } != null

    fun saveInterval() = BackgroundUpdateCheck.set(context, BackgroundUpdateCheck.Interval(backgroundOn, every, unit))

    LaunchedEffect(Unit) {
        WorkSpaceUpdaterCoordinator.syncFromPrefs(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                WorkSpaceUpdaterCoordinator.onPermissionReturned(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showBetaConfirm) {
        AlertDialog(
            onDismissRequest = { showBetaConfirm = false },
            title = { Text(L.settings.updateSettings.getBetaUpdates) },
            text = { Text(L.settings.updateSettings.betasAreEarlyVersionsForTesting2) },
            confirmButton = {
                Button(
                    onClick = {
                        BetaUpdates.setEnabled(context, true)
                        betaUpdates = true
                        betaTurnedOff = false
                        showBetaConfirm = false
                        scope.launch {
                            WorkSpaceUpdaterCoordinator.checkNow(context, forceCheck = true).onSuccess { info ->
                                if (info == null) {
                                    Toast.makeText(
                                        context,
                                        L.settings.updateSettings.betaUpdatesOnNothingNewerRight,
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text(L.settings.updateSettings.turnOn, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showBetaConfirm = false },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text(L.common.cancel)
                }
            }
        )
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val dlState = uiState.downloadState
    val isBusyDownload = dlState is DownloadState.Downloading ||
        dlState is DownloadState.Verifying ||
        dlState is DownloadState.Installing
    val offeredUpdate = uiState.latestUpdate
    val latestLabel = when {
        offeredUpdate != null -> "v${offeredUpdate.versionName} (${offeredUpdate.versionCode})"
        uiState.latestOffered != null -> "v${uiState.latestOffered!!.versionName} (${uiState.latestOffered!!.versionCode}) · Up to date"
        else -> "No published release found yet"
    }
    val channelDisplay = if (betaUpdates) "Beta (includes Stable)" else "Stable"
    val lastCheckText = if (uiState.lastCheckAtMs > 0L) {
        DateUtils.getRelativeTimeSpanString(
            uiState.lastCheckAtMs,
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS
        ).toString()
    } else {
        "Never checked"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .bouncyVerticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Software Updates Status & Download/Install Flow
        SearchableSetting(
            SettingsSection.UPDATES,
            L.settings.updateSettings.softwareUpdatesTitle,
            hint = L.settings.dialog.updates,
            keywords = "software update check version channel download install release notes"
        ) {
            UpdatesCard(cardBg, cardBorder) {
                CardTitle(Icons.Outlined.SystemUpdate, L.settings.updateSettings.softwareUpdatesTitle)

                MetaInfoRow("Package ID", BuildConfig.APPLICATION_ID)
                MetaInfoRow("Installed version", "v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
                MetaInfoRow("Latest available", latestLabel)
                MetaInfoRow("Release channel", channelDisplay)
                MetaInfoRow("Last checked", lastCheckText)

                uiState.checkError?.let { err ->
                    StatusBox(
                        color = AppColors.danger,
                        text = err
                    )
                }

                // Live Download / Verification / PackageInstaller state
                when (dlState) {
                    is DownloadState.Downloading -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(primaryColor.copy(alpha = 0.08f))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Downloading update…",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${(dlState.progress * 100).toInt()}%",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = primaryColor
                                )
                            }
                            LinearProgressIndicator(
                                progress = { dlState.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape),
                                color = primaryColor
                            )
                            Text(
                                text = buildString {
                                    append("${formatMb(dlState.downloadedBytes)} / ${formatMb(dlState.totalBytes)}")
                                    if (dlState.bytesPerSecond > 0.0) {
                                        append(" · ${formatRate(dlState.bytesPerSecond)}")
                                    }
                                },
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    is DownloadState.Verifying -> {
                        StatusBox(color = primaryColor, text = dlState.stage, spinner = true)
                    }
                    is DownloadState.Completed -> {
                        StatusBox(color = AppColors.success, text = dlState.verificationSummary)
                    }
                    is DownloadState.NeedsInstallPermission -> {
                        StatusBox(
                            color = AppColors.warning,
                            text = "${dlState.verificationSummary}\nAllow JARVIS WorkSpace to install app updates in Android settings, then tap Install."
                        )
                    }
                    is DownloadState.Installing -> {
                        StatusBox(color = primaryColor, text = dlState.stage, spinner = true)
                    }
                    is DownloadState.Installed -> {
                        StatusBox(color = AppColors.success, text = "JARVIS WorkSpace v${dlState.versionName} installed cleanly.")
                    }
                    is DownloadState.Cancelled -> {
                        StatusBox(color = AppColors.warning, text = dlState.message)
                    }
                    is DownloadState.Error -> {
                        StatusBox(color = AppColors.danger, text = dlState.message)
                    }
                    DownloadState.Idle -> {
                        if (offeredUpdate == null && uiState.latestOffered != null && uiState.checkError == null) {
                            StatusBox(
                                color = AppColors.success,
                                text = "You are on the latest JARVIS WorkSpace release for the $channelDisplay channel."
                            )
                        }
                    }
                }

                // Release notes for offered update (or latest published release)
                val notesRelease = offeredUpdate?.let {
                    it.versionName to it.changelog
                } ?: uiState.latestOffered?.let { rel ->
                    val parsedLines = rel.releaseNotes.lines()
                        .map { l -> l.trim().replace(Regex("^\\d+\\.\\s*"), "").trimStart('-', '*', '•', ' ') }
                        .filter { l -> l.isNotBlank() }
                    if (parsedLines.isEmpty()) null else rel.versionName to parsedLines
                }

                if (notesRelease != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Release notes · v${notesRelease.first}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        notesRelease.second.take(8).forEachIndexed { idx, line ->
                            Text(
                                text = "${idx + 1}. $line",
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Primary & secondary action buttons (responsive FlowRow for 320dp+ screens, >= 48dp touch targets)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        enabled = !uiState.isChecking && !isBusyDownload,
                        onClick = {
                            scope.launch {
                                WorkSpaceUpdaterCoordinator.checkNow(context, forceCheck = true)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = primaryColor,
                            contentColor = onPrimaryColor
                        ),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        if (uiState.isChecking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = onPrimaryColor
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = if (uiState.isChecking) L.settings.dialog.checkingGithub else L.settings.dialog.checkForUpdates,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (dlState is DownloadState.Downloading) {
                        OutlinedButton(
                            onClick = { WorkSpaceUpdaterCoordinator.cancelDownload() },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(L.common.cancel)
                        }
                    } else if (offeredUpdate != null) {
                        when (dlState) {
                            is DownloadState.NeedsInstallPermission -> {
                                Button(
                                    onClick = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                                            !context.packageManager.canRequestPackageInstalls()
                                        ) {
                                            runCatching { context.startActivity(updateManager.installPermissionIntent()) }
                                        } else {
                                            WorkSpaceUpdaterCoordinator.retryOrResumeInstall(context, offeredUpdate)
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = primaryColor,
                                        contentColor = onPrimaryColor
                                    ),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Allow Install Permission")
                                }
                            }
                            is DownloadState.Completed -> {
                                Button(
                                    onClick = { WorkSpaceUpdaterCoordinator.retryOrResumeInstall(context, offeredUpdate) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = primaryColor,
                                        contentColor = onPrimaryColor
                                    ),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Install v${offeredUpdate.versionName}")
                                }
                            }
                            is DownloadState.Error, is DownloadState.Cancelled -> {
                                Button(
                                    onClick = { WorkSpaceUpdaterCoordinator.startDownloadAndInstall(context, offeredUpdate) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = primaryColor,
                                        contentColor = onPrimaryColor
                                    ),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Retry Download")
                                }
                            }
                            is DownloadState.Idle -> {
                                Button(
                                    onClick = { WorkSpaceUpdaterCoordinator.startDownloadAndInstall(context, offeredUpdate) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = primaryColor,
                                        contentColor = onPrimaryColor
                                    ),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Download & Install v${offeredUpdate.versionName}")
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }

        // 2. Beta / Channel Selector
        UpdatesCard(cardBg, cardBorder) {
            CardTitle(Icons.Outlined.NewReleases, L.settings.updateSettings.betaUpdates)
            SearchableSetting(
                SettingsSection.UPDATES,
                L.settings.updateSettings.getBetaUpdates2,
                hint = L.settings.updateSettings.earlyVersionsWithNewFeaturesBefore,
                keywords = "preview testing early version channel beta stable"
            ) {
                SwitchRow(
                    title = L.settings.updateSettings.getBetaUpdates2,
                    subtitle = L.settings.updateSettings.earlyVersionsWithNewFeaturesBefore,
                    checked = betaUpdates,
                    enabled = !BuildConfig.IS_BETA && !alwaysBeta,
                    onCheckedChange = { on ->
                        if (on) {
                            showBetaConfirm = true
                        } else {
                            BetaUpdates.setEnabled(context, false)
                            betaUpdates = false
                            betaTurnedOff = false
                            scope.launch { WorkSpaceUpdaterCoordinator.checkNow(context, forceCheck = true) }
                        }
                    }
                )
            }
            Text(
                text = when {
                    alwaysBeta -> L.settings.updateSettings.keptOnByDeveloperOptions
                    BuildConfig.IS_BETA -> L.settings.updateSettings.youreOnABetaVVersionname(BuildConfig.VERSION_NAME)
                    betaUpdates -> L.settings.updateSettings.youGetEachNewBetaUntil
                    betaTurnedOff -> L.settings.updateSettings.betaUpdatesTurnedOffByThemselves(BuildConfig.VERSION_NAME)
                    else -> L.settings.updateSettings.youGetTheStableReleasesOnly
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 16.sp
            )
        }

        // 3. Automatic Update Checks
        UpdatesCard(cardBg, cardBorder) {
            CardTitle(Icons.Outlined.Schedule, L.settings.updateSettings.backgroundChecks)
            SearchableSetting(
                SettingsSection.UPDATES,
                L.settings.updateSettings.checkInTheBackground,
                hint = L.settings.updateSettings.notifiesYouWhenANewVersion,
                keywords = "automatic schedule interval notify"
            ) {
                SwitchRow(
                    title = L.settings.updateSettings.checkInTheBackground,
                    subtitle = L.settings.updateSettings.notifiesYouWhenANewVersion,
                    checked = backgroundOn,
                    onCheckedChange = { on ->
                        backgroundOn = on
                        saveInterval()
                    }
                )
            }
            if (backgroundOn) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(L.settings.updateSettings.every, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                    OutlinedTextField(
                        value = everyText,
                        onValueChange = { text ->
                            everyText = text.filter(Char::isDigit).take(3)
                            everyText.toIntOrNull()?.takeIf { it in 1..BackgroundUpdateCheck.MAX_EVERY }?.let {
                                every = it
                                saveInterval()
                            }
                        },
                        singleLine = true,
                        isError = !everyValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(84.dp)
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BackgroundUpdateCheck.IntervalUnit.entries.forEach { u ->
                        FilterChip(
                            selected = unit == u,
                            onClick = {
                                unit = u
                                saveInterval()
                            },
                            label = { Text(u.label) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
                if (!everyValid) {
                    Text(
                        text = L.settings.updateSettings.enterANumberFrom1To(BackgroundUpdateCheck.MAX_EVERY),
                        fontSize = 12.sp,
                        color = AppColors.danger
                    )
                }
            }
            Text(
                text = if (backgroundOn) L.settings.updateSettings.antigemChecksDescribeInTheBackground(describe(every, unit))
                else L.settings.updateSettings.noBackgroundChecksAntigemStillChecks,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 16.sp
            )
        }

        // 4. Verification & Security Summary
        UpdatesCard(cardBg, cardBorder) {
            CardTitle(Icons.Outlined.Security, "Security & Integrity Verification")
            Text(
                text = "Every WorkSpace update is retrieved from the dedicated Jarvis WorkSpace OTA backend and checked for package ID (${BuildConfig.APPLICATION_ID}), monotonic version code, SHA-256 digest, and signing certificate match before Android PackageInstaller runs.",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 5. Release History
        SearchableSetting(
            SettingsSection.UPDATES,
            L.settings.updateSettings.releaseHistoryTitle,
            keywords = "history changelog releases versions"
        ) {
            UpdatesCard(cardBg, cardBorder) {
                CardTitle(Icons.Outlined.History, L.settings.updateSettings.releaseHistoryTitle)
                if (uiState.history.isEmpty()) {
                    Text(
                        text = "No published WorkSpace releases recorded yet for this channel.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    uiState.history.take(8).forEachIndexed { idx, rel ->
                        if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "v${rel.versionName} (${rel.versionCode})",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = primaryColor.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = rel.channel.uppercase(Locale.US),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = primaryColor,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "${formatMb(rel.sizeBytes)} · ${rel.publishedAt.take(10).ifBlank { rel.tag }}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val firstNote = rel.releaseNotes.lines()
                                .map { it.trim() }
                                .firstOrNull { it.isNotBlank() }
                            if (!firstNote.isNullOrBlank()) {
                                Text(
                                    text = firstNote,
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetaInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

@Composable
private fun StatusBox(color: Color, text: String, spinner: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        if (spinner) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = color
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = color
        )
    }
}

private fun formatMb(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    return String.format(Locale.US, "%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
}

private fun formatRate(bps: Double): String {
    if (bps <= 0.0) return ""
    return if (bps >= 1_048_576.0) String.format(Locale.US, "%.1f MB/s", bps / 1_048_576.0)
    else String.format(Locale.US, "%.0f KB/s", bps / 1024.0)
}

/** "every hour", "every 12 hours", "every 2 weeks". */
private fun describe(every: Int, unit: BackgroundUpdateCheck.IntervalUnit): String {
    val name = unit.label.lowercase()
    return if (every == 1) "every ${name.removeSuffix("s")}" else "every $every $name"
}

@Composable
private fun UpdatesCard(cardBg: Color, cardBorder: BorderStroke, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        border = cardBorder
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            content()
        }
    }
}

@Composable
private fun CardTitle(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Text(text = title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp)
            .toggleRowSemantics(checked, onCheckedChange, enabled = enabled),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                lineHeight = 15.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = AppColors.success
            ),
            modifier = Modifier.mergedIntoRow().minimumInteractiveComponentSize()
        )
    }
}
