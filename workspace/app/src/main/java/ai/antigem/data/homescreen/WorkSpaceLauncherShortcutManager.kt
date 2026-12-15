package ai.antigem.data.homescreen

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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
 * Pure state-transition policy for the first-launch WorkSpace shortcut prompt and confirmation state.
 * Kept separate from Android framework UI calls so all decision transitions can be unit tested directly.
 */
internal object WorkSpaceShortcutPromptPolicy {
    const val KEY_PROMPT_HANDLED = "first_launch_prompt_handled"
    const val KEY_PROMPT_ACCEPTED = "first_launch_prompt_accepted"
    const val KEY_PROMPT_DECLINED = "first_launch_prompt_declined"
    const val KEY_SHORTCUT_CONFIRMED = "shortcut_pin_confirmed"
    const val WORKSPACE_ENTRY_CLASS = "ai.antigem.MainActivity"

    fun isPromptHandled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_PROMPT_HANDLED, false)

    fun wasPromptDeclined(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_PROMPT_DECLINED, false)

    fun isShortcutConfirmed(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_SHORTCUT_CONFIRMED, false)

    fun shouldShowFirstLaunchPrompt(
        prefs: SharedPreferences,
        isAlreadyPinned: Boolean,
        isConfirmedBySystem: Boolean = isShortcutConfirmed(prefs)
    ): Boolean {
        if (isPromptHandled(prefs)) return false
        if (isAlreadyPinned || isConfirmedBySystem) {
            markShortcutConfirmed(prefs)
            return false
        }
        return true
    }

    fun markPromptDeclined(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_PROMPT_HANDLED, true)
            .putBoolean(KEY_PROMPT_DECLINED, true)
            .putBoolean(KEY_PROMPT_ACCEPTED, false)
            .putBoolean(KEY_SHORTCUT_CONFIRMED, false)
            .apply()
    }

    /**
     * Marks the one-time prompt as presented and awaiting OS pin confirmation.
     * Deliberately leaves [KEY_SHORTCUT_CONFIRMED] and [KEY_PROMPT_ACCEPTED] false until Android confirms.
     */
    fun markPromptAwaitingConfirmation(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_PROMPT_HANDLED, true)
            .putBoolean(KEY_PROMPT_DECLINED, false)
            .putBoolean(KEY_PROMPT_ACCEPTED, false)
            .putBoolean(KEY_SHORTCUT_CONFIRMED, false)
            .apply()
    }

    /**
     * Marks the prompt handled when the launcher does not support pinning or pinning failed.
     * Never records the shortcut as created.
     */
    fun markPromptUnsupportedOrFailed(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_PROMPT_HANDLED, true)
            .putBoolean(KEY_PROMPT_DECLINED, false)
            .putBoolean(KEY_PROMPT_ACCEPTED, false)
            .putBoolean(KEY_SHORTCUT_CONFIRMED, false)
            .apply()
    }

    fun markShortcutConfirmed(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_PROMPT_HANDLED, true)
            .putBoolean(KEY_PROMPT_DECLINED, false)
            .putBoolean(KEY_PROMPT_ACCEPTED, true)
            .putBoolean(KEY_SHORTCUT_CONFIRMED, true)
            .apply()
    }
}

/**
 * Manages the real Android Home Screen launcher shortcut for JARVIS WorkSpace (`ai.jarrvis`).
 *
 * WorkSpace omits `CATEGORY_LAUNCHER` from AndroidManifest so it stays hidden from the system
 * app drawer and is launched from Main JARVIS or from an optional pinned Home Screen shortcut.
 * This manager targets WorkSpace's explicit [MainActivity] entry point and only records shortcut
 * creation after Android confirms pinning.
 */
object WorkSpaceLauncherShortcutManager {
    private const val TAG = "WorkSpaceShortcut"
    private const val PREFS = "workspace_home_shortcut_prefs"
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

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun refreshPinnedState(context: Context): Boolean {
        val app = context.applicationContext
        val pinned = isAlreadyPinned(app)
        if (pinned && !WorkSpaceShortcutPromptPolicy.isShortcutConfirmed(prefs(app))) {
            WorkSpaceShortcutPromptPolicy.markShortcutConfirmed(prefs(app))
        }
        _pinnedState.value = pinned
        return pinned
    }

    fun isPromptHandled(context: Context): Boolean =
        WorkSpaceShortcutPromptPolicy.isPromptHandled(prefs(context))

    fun wasPromptDeclined(context: Context): Boolean =
        WorkSpaceShortcutPromptPolicy.wasPromptDeclined(prefs(context))

    fun isShortcutConfirmed(context: Context): Boolean {
        val app = context.applicationContext
        return isAlreadyPinned(app) || WorkSpaceShortcutPromptPolicy.isShortcutConfirmed(prefs(app))
    }

    fun shouldShowFirstLaunchPrompt(context: Context): Boolean {
        val app = context.applicationContext
        return WorkSpaceShortcutPromptPolicy.shouldShowFirstLaunchPrompt(
            prefs = prefs(app),
            isAlreadyPinned = isAlreadyPinned(app)
        )
    }

    fun markPromptDeclined(context: Context) {
        WorkSpaceShortcutPromptPolicy.markPromptDeclined(prefs(context))
    }

    fun markPromptAwaitingConfirmation(context: Context) {
        WorkSpaceShortcutPromptPolicy.markPromptAwaitingConfirmation(prefs(context))
    }

    fun markPromptUnsupportedOrFailed(context: Context) {
        WorkSpaceShortcutPromptPolicy.markPromptUnsupportedOrFailed(prefs(context))
    }

    fun markShortcutConfirmed(context: Context) {
        WorkSpaceShortcutPromptPolicy.markShortcutConfirmed(prefs(context))
        _pinnedState.value = true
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

    fun createMainComponent(context: Context): ComponentName =
        ComponentName(context.applicationContext.packageName, MainActivity::class.java.name)

    /**
     * Explicit launcher-independent intent to open or restart WorkSpace's own [MainActivity].
     * Required because WorkSpace intentionally omits `CATEGORY_LAUNCHER`, so
     * `PackageManager.getLaunchIntentForPackage` returns null.
     */
    fun createAppLaunchIntent(
        context: Context,
        flags: Int = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    ): Intent {
        val component = createMainComponent(context)
        return Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            setComponent(component)
            if (flags != 0) addFlags(flags)
        }
    }

    /** Direct Android Home Screen shortcut intent for JARVIS WorkSpace (`ai.jarrvis`). Never opens Main JARVIS. */
    fun createLaunchIntent(context: Context): Intent =
        createAppLaunchIntent(
            context = context,
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        )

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
            markShortcutConfirmed(app)
            return PinResult.AlreadyPinnedUpdated
        }

        if (!canPinShortcut(app)) {
            markPromptUnsupportedOrFailed(app)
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
                if (acceptedByLauncher) {
                    markPromptAwaitingConfirmation(app)
                    PinResult.Requested
                } else {
                    markPromptUnsupportedOrFailed(app)
                    PinResult.UnsupportedLauncher
                }
            }.getOrElse { err ->
                Log.w(TAG, "requestPinShortcut failed: ${err.message}")
                markPromptUnsupportedOrFailed(app)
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
                markShortcutConfirmed(context)
                return PinResult.AlreadyPinnedUpdated
            }
            val base = ShortcutManagerCompat.createShortcutResultIntent(context, info).apply {
                this.action = action
                putExtra("duplicate", false)
            }
            targets.forEach { pkg -> context.sendBroadcast(Intent(base).setPackage(pkg)) }
            prefs(context).edit().putBoolean(KEY_LEGACY_PIN_SENT, true).apply()
            markShortcutConfirmed(context)
            PinResult.Requested
        }.getOrElse { err ->
            Log.w(TAG, "pinLegacy failed: ${err.message}")
            PinResult.Failed(err.message ?: "Could not add legacy shortcut.")
        }
    }

    internal fun onPinConfirmedBySystem(context: Context) {
        markShortcutConfirmed(context)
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
