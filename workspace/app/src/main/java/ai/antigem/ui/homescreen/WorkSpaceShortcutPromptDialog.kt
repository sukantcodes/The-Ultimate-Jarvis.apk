package ai.antigem.ui.homescreen

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import ai.antigem.R
import ai.antigem.data.homescreen.WorkSpaceLauncherShortcutManager
import ai.antigem.i18n.L

/**
 * One-time first-launch prompt asking whether to add the real JARVIS WorkSpace launcher
 * shortcut to the Android Home Screen.
 */
@Composable
fun WorkSpaceShortcutPromptDialog(
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val appIconBitmap = remember(context) {
        runCatching {
            ContextCompat.getDrawable(context, R.mipmap.ic_launcher)?.toBitmap(144, 144)?.asImageBitmap()
        }.getOrNull()
    }

    fun decline() {
        WorkSpaceLauncherShortcutManager.markPromptHandled(context, accepted = false)
        onFinished()
    }

    fun accept() {
        WorkSpaceLauncherShortcutManager.markPromptHandled(context, accepted = true)
        when (val result = WorkSpaceLauncherShortcutManager.requestPin(context)) {
            WorkSpaceLauncherShortcutManager.PinResult.Requested -> Unit
            WorkSpaceLauncherShortcutManager.PinResult.AlreadyPinnedUpdated -> {
                Toast.makeText(context, "JARVIS WorkSpace shortcut is already on your Home Screen.", Toast.LENGTH_SHORT).show()
            }
            WorkSpaceLauncherShortcutManager.PinResult.UnsupportedLauncher -> {
                Toast.makeText(context, L.homescreen.settings.launcherDoesNotSupportPinning, Toast.LENGTH_LONG).show()
            }
            is WorkSpaceLauncherShortcutManager.PinResult.Failed -> {
                Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
            }
        }
        onFinished()
    }

    AlertDialog(
        onDismissRequest = { decline() },
        properties = DialogProperties(dismissOnClickOutside = false),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (appIconBitmap != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    ) {
                        Image(
                            bitmap = appIconBitmap,
                            contentDescription = WorkSpaceLauncherShortcutManager.SHORTCUT_LABEL,
                            modifier = Modifier.size(44.dp).padding(2.dp)
                        )
                    }
                }
                Text(
                    text = L.homescreen.settings.addJarvisWorkspaceToYourHome,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = L.homescreen.settings.addDirectWorkspaceShortcutDesc,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Shortcut name: ${WorkSpaceLauncherShortcutManager.SHORTCUT_LABEL}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { accept() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(L.homescreen.settings.addToHomeScreen, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = { decline() },
                modifier = Modifier.minimumInteractiveComponentSize().heightIn(min = 48.dp)
            ) {
                Text("Not Now")
            }
        }
    )
}
