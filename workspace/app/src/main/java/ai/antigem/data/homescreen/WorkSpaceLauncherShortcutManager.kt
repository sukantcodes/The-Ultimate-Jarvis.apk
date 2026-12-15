package ai.antigem.data.homescreen

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import ai.antigem.MainActivity
import ai.antigem.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages the real Android Home Screen launcher shortcut for JARVIS WorkSpace (`ai.jarrvis`).
 *
 * The shortcut directly opens WorkSpace's own launcher activity ([MainActivity]) using the
 * WorkSpace application icon (`R.mipmap.ic_launcher`) and operates 100% independently of JARVIS.
 */
object WorkSpaceLauncherShortcutManager {
    private const val TAG = "WorkSpaceShortcut"
    private const val PREFS = "workspace_home_shortcut_prefs"
    private const val KEY_PROMPT_HANDLED = "first_launch_prompt_handled"
    private const val KEY_PROMPT_ACCEPTED = "first_launch_prompt_accepted"
    private const val KEY_LEGACY_PIN_SENT = "legacy_pin_sent"

    const val SHORTCUT_ID = "jarvis_workspace_launcher"
    const val SHORTCUT_LABEL = "JARVIS WorkSpace"

    sealed class PinResult {
        data object Requested : PinResult()
        data object AlreadyPinnedUpdated : PinResult()
        data object UnsupportedLauncher : PinResult()
        data class Failed(val message: String) : PinResult()
    }

    private val _pinnedState = MutableStateFlow(false)
    val pinnedState: StateFlow<Boolean> = _pinnedState.asStateFlow()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun refreshPinnedState(context: Context): Boolean {
        val pinned = isAlreadyPinned(context)
        _pinnedState.value = pinned
        return pinned
    }

    fun isPromptHandled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PROMPT_HANDLED, false)

    fun wasPromptDeclined(context: Context): Boolean =
        isPromptHandled(context) && !prefs(context).getBoolean(KEY_PROMPT_ACCEPTED, false)

    fun shouldShowFirstLaunchPrompt(context: Context): Boolean {
        val app = context.applicationContext
        if (isPromptHandled(app)) return false
        if (isAlreadyPinned(app)) {
            markPromptHandled(app, accepted = true)
            return false
        }
        return true
    }

    fun markPromptHandled(context: Context, accepted: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_PROMPT_HANDLED, true)
            .putBoolean(KEY_PROMPT_ACCEPTED, accepted)
            .apply()
    }

    fun canPinShortcut(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ShortcutManagerCompat.isRequestPinShortcutSupported(context.applicationContext)
        } else {
            val action = "com.android.launcher.action.INSTALL_SHORTCUT"
            context.packageManager.queryBroadcastReceivers(Intent(action), 0)
                .mapNotNull { it.activityInfo?.packageName }
                .any { HomeLaunchers.isTrusted(context, it) && it != context.packageName }
        }
    }.getOrDefault(false)

    fun isAlreadyPinned(context: Context): Boolean {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            val matched = runCatching {
                ShortcutManagerCompat.getShortcuts(app, ShortcutManagerCompat.FLAG_MATCH_PINNED)
                    .any { it.id == SHORTCUT_ID && it.isEnabled }
            }.getOrDefault(false)
            if (matched) return true
        }
        return false
    }

    /** Direct Android launcher intent for JARVIS WorkSpace (`ai.jarrvis`). Never opens a browser or JARVIS. */
    fun createLaunchIntent(context: Context): Intent =
        Intent(context.applicationContext, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }

    fun buildShortcutInfo(context: Context): ShortcutInfoCompat {
        val app = context.applicationContext
        return ShortcutInfoCompat.Builder(app, SHORTCUT_ID)
            .setShortLabel(SHORTCUT_LABEL)
            .setLongLabel(SHORTCUT_LABEL)
            .setIcon(IconCompat.createWithResource(app, R.mipmap.ic_launcher))
            .setIntent(createLaunchIntent(app))
            .build()
    }

    fun requestPin(context: Context): PinResult {
        val app = context.applicationContext
        val info = buildShortcutInfo(app)

        if (isAlreadyPinned(app)) {
            runCatching { ShortcutManagerCompat.updateShortcuts(app, listOf(info)) }
            _pinnedState.value = true
            return PinResult.AlreadyPinnedUpdated
        }

        if (!canPinShortcut(app)) {
            return PinResult.UnsupportedLauncher
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return runCatching {
                val callbackIntent = Intent(app, WorkSpaceShortcutPinReceiver::class.java)
                    .setAction(WorkSpaceShortcutPinReceiver.ACTION_PIN_CONFIRMED)
                val callbackPending = PendingIntent.getBroadcast(
                    app,
                    10042,
                    callbackIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val acceptedByLauncher = ShortcutManagerCompat.requestPinShortcut(
                    app,
                    info,
                    callbackPending.intentSender
                )
                if (acceptedByLauncher) PinResult.Requested else PinResult.UnsupportedLauncher
            }.getOrElse { err ->
                Log.w(TAG, "requestPinShortcut failed: ${err.message}")
                PinResult.Failed(err.message ?: "Could not request Home Screen shortcut.")
            }
        }

        return pinLegacyAndroid7(app, info)
    }

    private fun pinLegacyAndroid7(context: Context, info: ShortcutInfoCompat): PinResult {
        return runCatching {
            val action = "com.android.launcher.action.INSTALL_SHORTCUT"
            val targets = context.packageManager.queryBroadcastReceivers(Intent(action), 0)
                .mapNotNull { it.activityInfo?.packageName }
                .distinct()
                .filter { HomeLaunchers.isTrusted(context, it) && it != context.packageName }
            if (targets.isEmpty()) return PinResult.UnsupportedLauncher
            if (prefs(context).getBoolean(KEY_LEGACY_PIN_SENT, false)) {
                return PinResult.AlreadyPinnedUpdated
            }
            val base = ShortcutManagerCompat.createShortcutResultIntent(context, info).apply {
                this.action = action
                putExtra("duplicate", false)
            }
            targets.forEach { pkg -> context.sendBroadcast(Intent(base).setPackage(pkg)) }
            prefs(context).edit().putBoolean(KEY_LEGACY_PIN_SENT, true).apply()
            _pinnedState.value = true
            PinResult.Requested
        }.getOrElse { err ->
            Log.w(TAG, "pinLegacy failed: ${err.message}")
            PinResult.Failed(err.message ?: "Could not add legacy shortcut.")
        }
    }

    internal fun onPinConfirmedBySystem(context: Context) {
        markPromptHandled(context, accepted = true)
        _pinnedState.value = true
    }
}

class WorkSpaceShortcutPinReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == ACTION_PIN_CONFIRMED) {
            WorkSpaceLauncherShortcutManager.onPinConfirmedBySystem(context.applicationContext)
        }
    }

    companion object {
        const val ACTION_PIN_CONFIRMED = "ai.jarrvis.action.WORKSPACE_SHORTCUT_PINNED"
    }
}
