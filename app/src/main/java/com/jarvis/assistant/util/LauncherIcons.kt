package com.jarvis.assistant.util

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jarvis.assistant.R
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * The Jarvis icon on the phone's own home screen and app drawer.
 *
 * Android cannot swap a launcher icon directly, so each look is a manifest activity-alias with its own icon; exactly one
 * alias is enabled at a time. In "daily" mode the next look in [STYLES] is switched on once per calendar day.
 */
object LauncherIcons {

    data class Style(val id: String, val title: String, val mood: String, val alias: String, val artRes: Int, val bgColorRes: Int)

    private const val PKG = "com.jarvis.assistant.ui.home."

    val STYLES = listOf(
        Style("classic", "Classic", "Your original Jarvis icon", PKG + "IconClassic", R.mipmap.ic_launcher_foreground, R.color.ic_launcher_background),
        Style("glass", "Glass", "Clear glass JV emblem", PKG + "IconGlass", R.drawable.ic_launcher_fg_glass, R.color.ic_launcher_bg_glass),
        Style("colour", "Aurora", "Glowing blue-violet emblem", PKG + "IconColour", R.drawable.ic_launcher_fg_colour, R.color.ic_launcher_bg_colour),
        Style("chrome", "Chrome", "3D metal wordmark, by Sukant", PKG + "IconChrome", R.drawable.ic_launcher_fg_chrome, R.color.ic_launcher_bg_chrome),
        Style("ink", "Ink", "Clean J on white", PKG + "IconInk", R.drawable.ic_launcher_fg_ink, R.color.ic_launcher_bg_ink),
        Style("sculpture", "Balance", "The Jarvis sculpture", PKG + "IconSculpture", R.drawable.ic_launcher_fg_sculpture, R.color.ic_launcher_bg_sculpture)
    )

    private const val PREFS = "launcher_icons"
    private const val KEY_DAILY = "daily"
    private const val KEY_LAST_DAY = "last_day"
    private const val WORK_NAME = "jarvis_daily_launcher_icon"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun component(c: Context, s: Style) = ComponentName(c.applicationContext, s.alias)
    private fun today(): Long = System.currentTimeMillis().let { (it + java.util.TimeZone.getDefault().getOffset(it)) / 86_400_000L }

    fun isDaily(c: Context): Boolean = prefs(c).getBoolean(KEY_DAILY, false)

    fun setDaily(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean(KEY_DAILY, on).putLong(KEY_LAST_DAY, today()).apply()
        ensureScheduled(c)
    }

    /** The look that is switched on right now. */
    fun current(c: Context): Style {
        val pm = c.packageManager
        val enabled = STYLES.firstOrNull { pm.getComponentEnabledSetting(component(c, it)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED }
        return enabled ?: STYLES.first()
    }

    /** Switches [style] on first and the others off afterwards, so the phone is never left without a launcher icon. */
    fun apply(c: Context, style: Style) {
        val pm = c.applicationContext.packageManager
        if (current(c).id == style.id) return
        pm.setComponentEnabledSetting(component(c, style), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        STYLES.filter { it.id != style.id }.forEach {
            pm.setComponentEnabledSetting(component(c, it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }

    /** Daily mode: once per calendar day move on to the next look, one by one, then start again from the first. */
    fun rotateIfDue(c: Context) {
        val p = prefs(c)
        if (!p.getBoolean(KEY_DAILY, false)) return
        val day = today()
        if (p.getLong(KEY_LAST_DAY, -1L) == day) return
        val index = STYLES.indexOfFirst { it.id == current(c).id }.coerceAtLeast(0)
        p.edit().putLong(KEY_LAST_DAY, day).apply()
        runCatching { apply(c, STYLES[(index + 1) % STYLES.size]) }
    }

    /** Keeps one background job on a 24-hour cycle that starts just after midnight; cancelled when daily mode is off. */
    fun ensureScheduled(c: Context) {
        val app = c.applicationContext
        runCatching {
            val wm = WorkManager.getInstance(app)
            if (isDaily(app)) {
                val now = Calendar.getInstance()
                val next = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 5); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                    if (!after(now)) add(Calendar.DAY_OF_YEAR, 1)
                }
                val request = PeriodicWorkRequestBuilder<DailyLauncherIconWorker>(24, TimeUnit.HOURS)
                    .setInitialDelay(next.timeInMillis - now.timeInMillis, TimeUnit.MILLISECONDS)
                    .setConstraints(Constraints.NONE)
                    .build()
                wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
            } else {
                wm.cancelUniqueWork(WORK_NAME)
            }
        }
    }
}

class DailyLauncherIconWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { LauncherIcons.rotateIfDue(applicationContext) }
        return Result.success()
    }
}
