package ai.antigem.ui.updater

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ai.antigem.data.updater.AppUpdateInfo
import ai.antigem.data.updater.AppUpdateManager
import ai.antigem.data.updater.DownloadState
import ai.antigem.data.updater.WorkSpaceUpdaterCoordinator
import ai.antigem.i18n.L
import ai.antigem.theme.AppColors
import ai.antigem.ui.components.LocalTalkBackOn
import ai.antigem.ui.components.a11yMinTouchTarget
import java.util.Locale

@Composable
fun AppUpdateDialog(
    updateInfo: AppUpdateInfo,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by WorkSpaceUpdaterCoordinator.uiState.collectAsState()
    val downloadState = uiState.downloadState
    val updateManager = remember(context) { AppUpdateManager(context) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                WorkSpaceUpdaterCoordinator.onPermissionReturned(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant
    val isBusy = downloadState is DownloadState.Downloading ||
        downloadState is DownloadState.Verifying ||
        downloadState is DownloadState.Installing

    Dialog(
        onDismissRequest = {
            if (!updateInfo.isCritical && !isBusy) {
                onDismiss()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = !updateInfo.isCritical && !isBusy,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = surfaceColor,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .border(
                    BorderStroke(1.dp, onSurfaceColor.copy(alpha = 0.12f)),
                    shape = RoundedCornerShape(20.dp)
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(primaryColor.copy(alpha = 0.15f))
                            .border(1.dp, primaryColor.copy(alpha = 0.3f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RocketLaunch,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = L.updater.appUpdate.newUpdateAvailable,
                            color = onSurfaceColor,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = if (updateInfo.isCritical) L.updater.appUpdate.criticalRelease
                            else "${L.updater.appUpdate.releaseUpdate} · ${updateInfo.channel.uppercase(Locale.US)}",
                            color = if (updateInfo.isCritical) AppColors.danger else primaryColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(surfaceVariantColor.copy(alpha = 0.5f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clearAndSetSemantics {
                            contentDescription = L.updater.appUpdate.fromVersionToVersion(updateInfo.currentVersionName, updateInfo.versionName)
                        }
                    ) {
                        Text(
                            text = "v${updateInfo.currentVersionName}",
                            color = onSurfaceVariantColor,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier
                                .padding(horizontal = 6.dp)
                                .size(13.dp)
                        )
                        Text(
                            text = "v${updateInfo.versionName}",
                            color = primaryColor,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (updateInfo.expectedSizeBytes > 0L) {
                        Text(
                            text = formatSize(updateInfo.expectedSizeBytes),
                            color = onSurfaceVariantColor,
                            fontSize = 11.5.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = L.updater.appUpdate.whatsNew,
                    color = onSurfaceVariantColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier.semantics { heading() }
                )

                Spacer(modifier = Modifier.height(6.dp))

                val changelogScroll = rememberScrollState()
                val changelogBg = surfaceVariantColor.copy(alpha = 0.35f)
                val changelogFade = changelogBg.compositeOver(surfaceColor)
                val thumbColor = onSurfaceColor.copy(alpha = 0.35f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 160.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(changelogBg)
                        .border(1.dp, onSurfaceColor.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                        .drawWithContent {
                            drawContent()
                            val max = changelogScroll.maxValue
                            if (max <= 0 || max == Int.MAX_VALUE) return@drawWithContent
                            val inset = 10.dp.toPx()
                            if (changelogScroll.canScrollForward) {
                                val fadeH = 28.dp.toPx()
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(changelogFade.copy(alpha = 0f), changelogFade),
                                        startY = size.height - fadeH,
                                        endY = size.height
                                    ),
                                    topLeft = Offset(0f, size.height - fadeH),
                                    size = Size(size.width, fadeH)
                                )
                            }
                            val viewport = size.height - 2 * inset
                            val track = size.height - 2 * 6.dp.toPx()
                            val thumbH = (track * viewport / (viewport + max)).coerceAtLeast(18.dp.toPx())
                            val thumbY = 6.dp.toPx() + (track - thumbH) * changelogScroll.value / max
                            val thumbW = 3.dp.toPx()
                            drawRoundRect(
                                color = thumbColor,
                                topLeft = Offset(size.width - thumbW - 4.dp.toPx(), thumbY),
                                size = Size(thumbW, thumbH),
                                cornerRadius = CornerRadius(thumbW / 2)
                            )
                        }
                        .padding(10.dp)
                ) {
                    val changelogItems = updateInfo.changelog.ifEmpty {
                        listOf(L.updater.appUpdate.performanceOptimizations, L.updater.appUpdate.stabilityAndUiImprovements)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(changelogScroll)
                            .padding(end = if (changelogScroll.maxValue > 0) 8.dp else 0.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        changelogItems.forEachIndexed { index, item ->
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "${index + 1}.",
                                    color = primaryColor,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.widthIn(min = 20.dp)
                                )
                                Text(
                                    text = item,
                                    color = onSurfaceColor,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                when (downloadState) {
                    is DownloadState.Downloading -> {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = L.updater.appUpdate.downloading,
                                    color = onSurfaceVariantColor,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = "${(downloadState.progress * 100).toInt()}%",
                                    color = primaryColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { downloadState.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape),
                                color = primaryColor,
                                trackColor = surfaceVariantColor
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            val speedLabel = formatSpeed(downloadState.bytesPerSecond)
                            Text(
                                text = buildString {
                                    append("${formatSize(downloadState.downloadedBytes)} / ${formatSize(downloadState.totalBytes)}")
                                    if (speedLabel.isNotEmpty()) append(" · $speedLabel")
                                },
                                color = onSurfaceVariantColor,
                                fontSize = 10.5.sp,
                                modifier = Modifier.align(Alignment.End)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    is DownloadState.Verifying -> {
                        StatusBanner(
                            color = primaryColor,
                            text = downloadState.stage,
                            showSpinner = true
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    is DownloadState.Installing -> {
                        StatusBanner(
                            color = primaryColor,
                            text = downloadState.stage,
                            showSpinner = true
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    is DownloadState.NeedsInstallPermission -> {
                        StatusBanner(
                            color = AppColors.warning,
                            text = "Allow JARVIS WorkSpace to install updates in Android settings, then tap Install.",
                            showSpinner = false
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    is DownloadState.Completed -> {
                        StatusBanner(
                            color = AppColors.success,
                            text = "${downloadState.verificationSummary} · ${L.updater.appUpdate.downloadedLaunchingInstaller}",
                            showSpinner = false
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    is DownloadState.Installed -> {
                        StatusBanner(
                            color = AppColors.success,
                            text = "JARVIS WorkSpace v${downloadState.versionName} installed.",
                            showSpinner = false
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    is DownloadState.Cancelled -> {
                        StatusBanner(
                            color = AppColors.warning,
                            text = downloadState.message,
                            showSpinner = false
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    is DownloadState.Error -> {
                        StatusBanner(
                            color = AppColors.danger,
                            text = L.updater.appUpdate.downloadFailedMessage(downloadState.message),
                            showSpinner = false,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    DownloadState.Idle -> Unit
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            val intent = Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse(updateInfo.releasePageUrl)
                            ).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { context.startActivity(intent) }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = primaryColor),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("GitHub", fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (downloadState is DownloadState.Downloading) {
                            TextButton(
                                onClick = { WorkSpaceUpdaterCoordinator.cancelDownload() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                colors = ButtonDefaults.textButtonColors(contentColor = onSurfaceVariantColor),
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text(L.common.cancel, fontSize = 13.sp)
                            }
                        } else if (!updateInfo.isCritical && !isBusy) {
                            TextButton(
                                onClick = onDismiss,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                colors = ButtonDefaults.textButtonColors(contentColor = onSurfaceVariantColor),
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text(L.common.later, fontSize = 13.sp)
                            }
                        }

                        Button(
                            onClick = {
                                when (downloadState) {
                                    is DownloadState.NeedsInstallPermission -> {
                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
                                            !context.packageManager.canRequestPackageInstalls()
                                        ) {
                                            runCatching { context.startActivity(updateManager.installPermissionIntent()) }
                                        } else {
                                            WorkSpaceUpdaterCoordinator.retryOrResumeInstall(context, updateInfo)
                                        }
                                    }
                                    is DownloadState.Completed -> {
                                        WorkSpaceUpdaterCoordinator.retryOrResumeInstall(context, updateInfo)
                                    }
                                    is DownloadState.Installed -> onDismiss()
                                    else -> WorkSpaceUpdaterCoordinator.startDownloadAndInstall(context, updateInfo)
                                }
                            },
                            enabled = !isBusy,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = primaryColor,
                                contentColor = onPrimaryColor
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).heightIn(min = 44.dp)
                        ) {
                            val btnText = when (downloadState) {
                                is DownloadState.Downloading -> L.updater.appUpdate.downloading
                                is DownloadState.NeedsInstallPermission -> "Allow Install"
                                is DownloadState.Completed -> L.common.install
                                is DownloadState.Installed -> L.common.ok
                                is DownloadState.Error, is DownloadState.Cancelled -> L.common.retry
                                else -> L.common.update
                            }
                            Icon(
                                imageVector = if (downloadState is DownloadState.Completed) Icons.Rounded.InstallMobile else Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = btnText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBanner(
    color: androidx.compose.ui.graphics.Color,
    text: String,
    showSpinner: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(10.dp)
    ) {
        if (showSpinner) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = color
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            color = color,
            fontSize = 12.sp,
            lineHeight = 16.sp
        )
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}

private fun formatSpeed(bps: Double): String {
    if (bps <= 0.0) return ""
    return if (bps >= 1_048_576.0) String.format(Locale.US, "%.1f MB/s", bps / 1_048_576.0)
    else String.format(Locale.US, "%.0f KB/s", bps / 1024.0)
}
