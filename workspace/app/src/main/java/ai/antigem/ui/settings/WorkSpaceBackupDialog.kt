package ai.antigem.ui.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.local.StoragePaths
import ai.antigem.data.local.WorkSpaceBackupManager
import ai.antigem.i18n.L
import ai.antigem.theme.AppColors
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.theme.QuotaGreen
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.rememberFilePickerLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun WorkSpaceSettingsExportDialog(
    initialDir: String,
    onDismiss: () -> Unit,
    onRequestPermission: ((() -> Unit) -> Unit)
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportDir by remember { mutableStateOf(initialDir) }
    var dirError by remember { mutableStateOf<String?>(null) }
    var includeSecrets by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var resultText by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    val dirPicker = rememberFilePickerLauncher(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberFilePickerLauncher
        val path = StoragePaths.treeUriToPath(uri)
        if (path == null) {
            dirError = L.settings.dialog.pickAFolderOnThisPhones
        } else {
            dirError = null
            exportDir = path
        }
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        icon = { Icon(Icons.Outlined.Tune, contentDescription = null, tint = ClaudeTerracotta) },
        title = { Text(L.settings.dialog.workspaceBundleTitle, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Exports WorkSpace preferences, agent presets, layout choices, and theme state for ai.jarrvis only.",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                        .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(L.settings.dialog.saveTo, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            StoragePaths.shortPath(exportDir),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(enabled = !working, onClick = { dirPicker.launch(StoragePaths.initialUri(exportDir)) }) {
                        Text(L.common.change, color = ClaudeTerracotta)
                    }
                }
                dirError?.let { Text(it, fontSize = 12.sp, color = AppColors.danger) }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !working) { includeSecrets = !includeSecrets }
                        .semantics { role = Role.Checkbox; toggleableState = ToggleableState(includeSecrets) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = includeSecrets,
                        onCheckedChange = { if (!working) includeSecrets = it },
                        modifier = Modifier.mergedIntoRow()
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Include credentials & sensitive keys",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            "Excluded by default for safety. Includes token/key entries and pairing configs.",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (includeSecrets) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(AppColors.warning.copy(alpha = 0.14f))
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = AppColors.warning, modifier = Modifier.size(18.dp))
                        Text(
                            "Warning: this archive will contain sensitive credentials. Keep it private and never share it.",
                            fontSize = 11.5.sp,
                            color = AppColors.warning
                        )
                    }
                }

                if (working) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }

                resultText?.let { msg ->
                    Text(
                        msg,
                        fontSize = 12.sp,
                        color = if (isError) AppColors.danger else QuotaGreen
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !working,
                onClick = {
                    onRequestPermission {
                        working = true
                        isError = false
                        resultText = null
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                WorkSpaceBackupManager.exportWorkspaceSettings(
                                    context = context,
                                    outputDir = File(exportDir),
                                    includeSecrets = includeSecrets,
                                    onProgress = { progress = it }
                                )
                            }
                            working = false
                            res.onSuccess { out ->
                                isError = false
                                resultText = "Saved ${out.file.name} (${out.suiteCount} sections, ${out.keyCount} keys, skipped ${out.skippedSecretKeys} sensitive keys)."
                                Toast.makeText(context, "WorkSpace settings backup saved", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                isError = true
                                resultText = err.message ?: "Backup failed"
                            }
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = ClaudeTerracotta, contentColor = Color.White)
            ) {
                Text(if (working) "Exporting..." else L.settings.dialog.startBackup)
            }
        },
        dismissButton = {
            TextButton(enabled = !working, onClick = onDismiss) {
                Text(if (resultText != null && !isError) L.common.done else L.common.cancel)
            }
        }
    )
}

@Composable
internal fun WorkSpaceSettingsRestoreDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pickedPath by remember { mutableStateOf<String?>(null) }
    var tempCopy by remember { mutableStateOf<File?>(null) }
    var preview by remember { mutableStateOf<WorkSpaceBackupManager.RestorePreview?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var restoreSecretsToo by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var doneMsg by remember { mutableStateOf<String?>(null) }

    val filePicker = rememberFilePickerLauncher(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberFilePickerLauncher
        scope.launch {
            working = true
            errorMsg = null
            doneMsg = null
            preview = null
            val directPath = StoragePaths.documentUriToPath(uri)
            val fileToInspect = withContext(Dispatchers.IO) {
                val f = directPath?.let(::File)?.takeIf { it.isFile && it.canRead() }
                if (f != null) f else {
                    val tmp = File(context.cacheDir, "ws_restore_preview.zip")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    }
                    tempCopy = tmp
                    tmp
                }
            }
            pickedPath = fileToInspect.name
            val res = withContext(Dispatchers.IO) {
                WorkSpaceBackupManager.inspectBackupZip(fileToInspect, expectedPackageId = context.packageName)
            }
            working = false
            res.onSuccess { p ->
                preview = p
                restoreSecretsToo = false
            }.onFailure { err ->
                errorMsg = err.message ?: "Invalid backup archive"
            }
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!working) {
                tempCopy?.delete()
                onDismiss()
            }
        },
        icon = { Icon(Icons.Outlined.SettingsBackupRestore, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Restore WorkSpace Settings", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Pick a workspace_settings_*.zip archive to validate its manifest and preview settings before restoring.",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
                )

                OutlinedButton(
                    enabled = !working,
                    onClick = { filePicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(pickedPath ?: "Select backup .zip file")
                }

                preview?.let { p ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("Restore Preview (Validated)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = QuotaGreen)
                        Text("Package: ${p.packageId} · App v${p.versionName} (${p.versionCode})", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                        Text("Created: ${p.createdAtIso}", fontSize = 11.5.sp)
                        Text("Includes: ${p.suiteCount} config sections · ${p.totalKeys} keys", fontSize = 11.5.sp)
                        if (p.suiteNames.isNotEmpty()) {
                            Text("Sections: ${p.suiteNames.joinToString(", ")}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    if (p.includesSecrets) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { restoreSecretsToo = !restoreSecretsToo }
                                .padding(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = restoreSecretsToo, onCheckedChange = { restoreSecretsToo = it })
                            Text(
                                "Also restore sensitive credentials contained in this archive",
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                errorMsg?.let { err ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.Info, contentDescription = null, tint = AppColors.danger, modifier = Modifier.size(16.dp))
                        Text(err, fontSize = 12.sp, color = AppColors.danger)
                    }
                }

                doneMsg?.let { msg ->
                    Text(msg, fontSize = 12.sp, color = QuotaGreen)
                }
            }
        },
        confirmButton = {
            if (preview != null && doneMsg == null) {
                Button(
                    enabled = !working,
                    onClick = {
                        val p = preview ?: return@Button
                        working = true
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                WorkSpaceBackupManager.restoreWorkspaceSettings(
                                    context = context,
                                    backupFile = p.file,
                                    allowSecretKeys = restoreSecretsToo
                                )
                            }
                            working = false
                            res.onSuccess { r ->
                                doneMsg = "Restored ${r.restoredKeys} settings across ${r.restoredSuites} sections (skipped ${r.skippedForeignOrSecret} protected entries)."
                                Toast.makeText(context, "WorkSpace settings restored", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                errorMsg = err.message ?: "Restore failed"
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ClaudeTerracotta, contentColor = Color.White)
                ) {
                    Text("Confirm Restore")
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !working,
                onClick = {
                    tempCopy?.delete()
                    onDismiss()
                }
            ) {
                Text(if (doneMsg != null) L.common.done else L.common.cancel)
            }
        }
    )
}
