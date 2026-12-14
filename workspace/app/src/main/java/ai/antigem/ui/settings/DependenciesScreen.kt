package ai.antigem.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.agent.AgentPreferences
import ai.antigem.data.local.DependencyAction
import ai.antigem.data.local.DependencyImportance
import ai.antigem.data.local.DependencyItem
import ai.antigem.data.local.DependencyManager
import ai.antigem.data.local.DependencyStatus
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.preferences.TerminalLauncherManager
import ai.antigem.data.x11.X11DesktopManager
import ai.antigem.i18n.L
import ai.antigem.theme.AppColors
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.theme.QuotaGreen
import ai.antigem.ui.components.bouncyVerticalScroll
import ai.antigem.ui.onboarding.FirstSetup
import ai.antigem.ui.settings.search.searchableSetting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class DepFilter { ALL, ATTENTION, OPTIONAL }

/**
 * Settings -> Dependencies & Companion Apps: checks required runtime binaries, permissions,
 * optional Termux companion compatibility, and allows revisiting the Setup & Repair Wizard.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DependenciesScreen(
    cardBg: Color,
    cardBorder: BorderStroke,
    onNavigate: (SettingsSection) -> Unit,
    onCloseSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshKey by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<DependencyItem>>(emptyList()) }
    var filter by remember { mutableStateOf(DepFilter.ALL) }

    LaunchedEffect(refreshKey) {
        items = withContext(Dispatchers.IO) { DependencyManager.inspectAll(context) }
    }

    val summary = remember(items) { DependencyManager.summarize(items) }
    val filtered = remember(items, filter) {
        when (filter) {
            DepFilter.ALL -> items
            DepFilter.ATTENTION -> items.filter {
                it.status == DependencyStatus.MISSING ||
                    it.status == DependencyStatus.INCOMPATIBLE ||
                    it.status == DependencyStatus.UNSUPPORTED
            }
            DepFilter.OPTIONAL -> items.filter { it.importance == DependencyImportance.OPTIONAL }
        }
    }

    fun launchAction(action: DependencyAction) {
        when (action) {
            DependencyAction.REPLAY_SETUP -> {
                scope.launch {
                    val app = context.applicationContext
                    val agents = AgentPreferences.enabledSync(app)
                    val gemmy = AuthPreferences(app).isGemmyEnabled.first()
                    FirstSetup.replay(
                        agents,
                        gemmy,
                        TerminalLauncherManager.isLauncherEnabled(app),
                        TerminalLauncherManager.getLauncherStyle(app)
                    )
                    onCloseSettings()
                }
            }
            DependencyAction.OPEN_TERMUX_API_SETTINGS -> onNavigate(SettingsSection.TERMUX_API)
            DependencyAction.OPEN_X11_SETTINGS -> onNavigate(SettingsSection.X11_DESKTOP)
            DependencyAction.OPEN_NETCAP_SETTINGS -> onNavigate(SettingsSection.NETWORK_INTERCEPTOR)
            DependencyAction.OPEN_ADB_SETTINGS -> onNavigate(SettingsSection.ADB_CONNECT)
            DependencyAction.OPEN_UPDATES_SETTINGS -> onNavigate(SettingsSection.UPDATES)
            DependencyAction.OPEN_STORAGE_SETTINGS -> {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                }
                runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            DependencyAction.OPEN_NOTIFICATION_SETTINGS -> {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }
            }
            DependencyAction.OPEN_UNKNOWN_SOURCES_SETTINGS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(intent) }
                }
            }
            DependencyAction.OPEN_BATTERY_SETTINGS -> {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
            }
            DependencyAction.OPEN_UPSTREAM_X11_RELEASES -> {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(X11DesktopManager.FORK_RELEASES_PAGE))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
            DependencyAction.NONE -> {}
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .bouncyVerticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Overview & Setup Wizard replay
        Card(
            modifier = Modifier
                .searchableSetting(
                    SettingsSection.DEPENDENCIES,
                    L.settings.dialog.dependencies,
                    hint = L.settings.dialog.dependenciesSubtitle,
                    keywords = "dependencies termux api x11 bridge netcap setup repair wizard permissions"
                )
                .fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = cardBorder
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (summary.allRequiredReady) "All core dependencies ready" else "${summary.missingRequired + summary.incompatibleCount} item(s) need attention",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (summary.allRequiredReady) QuotaGreen else AppColors.warning
                        )
                        Text(
                            text = "Core: ${summary.requiredReady}/${summary.requiredTotal} · Optional companions: ${summary.optionalInstalled}/${summary.optionalTotal}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = { refreshKey++ },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Recheck", fontSize = 12.sp)
                    }
                }

                Button(
                    onClick = { launchAction(DependencyAction.REPLAY_SETUP) },
                    modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ClaudeTerracotta, contentColor = Color.White)
                ) {
                    Icon(Icons.Outlined.RocketLaunch, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open Setup & Repair Wizard", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }
        }

        // Filter row (wraps cleanly across compact 320dp displays)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = filter == DepFilter.ALL,
                onClick = { filter = DepFilter.ALL },
                label = { Text("All (${items.size})") }
            )
            FilterChip(
                selected = filter == DepFilter.ATTENTION,
                onClick = { filter = DepFilter.ATTENTION },
                label = { Text("Attention") }
            )
            FilterChip(
                selected = filter == DepFilter.OPTIONAL,
                onClick = { filter = DepFilter.OPTIONAL },
                label = { Text("Optional") }
            )
        }

        filtered.forEach { dep ->
            DependencyCard(dep = dep, cardBg = cardBg, cardBorder = cardBorder, onAction = ::launchAction)
        }
    }
}

@Composable
private fun DependencyCard(
    dep: DependencyItem,
    cardBg: Color,
    cardBorder: BorderStroke,
    onAction: (DependencyAction) -> Unit
) {
    val (statusLabel, statusColor, statusIcon) = when (dep.status) {
        DependencyStatus.INSTALLED -> Triple("INSTALLED", QuotaGreen, Icons.Outlined.CheckCircle)
        DependencyStatus.MISSING -> Triple("MISSING", AppColors.danger, Icons.Outlined.ErrorOutline)
        DependencyStatus.INCOMPATIBLE -> Triple("INCOMPATIBLE", AppColors.warning, Icons.Outlined.WarningAmber)
        DependencyStatus.UNSUPPORTED -> Triple("UNSUPPORTED", AppColors.danger, Icons.Outlined.WarningAmber)
        DependencyStatus.OPTIONAL_NOT_INSTALLED -> Triple("OPTIONAL", MaterialTheme.colorScheme.onSurfaceVariant, Icons.Outlined.Info)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        border = cardBorder
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(statusIcon, contentDescription = null, tint = statusColor, modifier = Modifier.size(18.dp))
                    Text(
                        text = dep.name,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = statusColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = statusLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = dep.description,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            dep.installedVersion?.let { ver ->
                Text(
                    text = "Detected: $ver",
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                )
            }

            Text(
                text = dep.details,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
            )

            Text(
                text = dep.guidance,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = ClaudeTerracotta
            )

            if (dep.action != DependencyAction.NONE) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = { onAction(dep.action) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(actionLabel(dep.action), fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

private fun actionLabel(action: DependencyAction): String = when (action) {
    DependencyAction.REPLAY_SETUP -> "Run Setup / Repair"
    DependencyAction.OPEN_TERMUX_API_SETTINGS -> "Configure Termux:API"
    DependencyAction.OPEN_X11_SETTINGS -> "Configure X11"
    DependencyAction.OPEN_NETCAP_SETTINGS -> "Open Network Interceptor"
    DependencyAction.OPEN_ADB_SETTINGS -> "Configure ADB / Shizuku"
    DependencyAction.OPEN_UPDATES_SETTINGS -> "Open Updates"
    DependencyAction.OPEN_STORAGE_SETTINGS -> "Allow Storage Access"
    DependencyAction.OPEN_NOTIFICATION_SETTINGS -> "Allow Notifications"
    DependencyAction.OPEN_UNKNOWN_SOURCES_SETTINGS -> "Allow App Installs"
    DependencyAction.OPEN_BATTERY_SETTINGS -> "Disable Optimization"
    DependencyAction.OPEN_UPSTREAM_X11_RELEASES -> "View Official X11 Info"
    DependencyAction.NONE -> ""
}
