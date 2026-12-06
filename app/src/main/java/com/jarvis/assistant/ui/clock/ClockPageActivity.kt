package com.jarvis.assistant.ui.clock

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.jarvis.assistant.R
import com.jarvis.assistant.clock.AlarmNotifications
import com.jarvis.assistant.clock.ClockEngine
import com.jarvis.assistant.clock.ClockError
import com.jarvis.assistant.clock.ClockFormat
import com.jarvis.assistant.clock.ClockMessages
import com.jarvis.assistant.clock.ClockResult
import com.jarvis.assistant.clock.ClockServices
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.LiquidGlass
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.theme.ChatThemeColors
import com.jarvis.assistant.util.ImmersiveStatusBar
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisHandlesInsets
import com.jarvis.assistant.util.ThemeManager

/**
 * Shared crystal-glass scaffold for all Clock Suite screens:
 * edge-to-edge GlassBackdropView, responsive scroll container, >=48dp controls,
 * theme-synchronized surfaces, and PremiumDialog modals.
 */
abstract class ClockPageActivity : AppCompatActivity(), JarvisHandlesInsets {

    protected val engine: ClockEngine by lazy { ClockServices.engine(applicationContext) }
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private val changeListener: () -> Unit = {
        if (::content.isInitialized) content.post { if (!isFinishing && !isDestroyed) render() }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) openAppNotificationSettings()
        if (::content.isInitialized) render()
    }

    @get:androidx.annotation.StringRes
    protected abstract val titleRes: Int

    @get:androidx.annotation.StringRes
    protected open val subtitleRes: Int = 0

    protected abstract fun buildContent(container: LinearLayout)

    protected open fun onClockRenderComplete() {}

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        AlarmNotifications.ensureChannels(this)

        val root = FrameLayout(this).apply {
            setBackgroundColor(themeColor(R.attr.themeBg, ThemeManager.getThemeBgColor(this@ClockPageActivity)))
        }
        root.addView(
            GlassBackdropView(this),
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(36))
        }
        scroll.addView(
            content,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        root.addView(scroll)

        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.updatePadding(top = sys.top, bottom = sys.bottom)
            insets
        }

        setContentView(root)
        ImmersiveStatusBar.apply(this, !ThemeManager.isCurrentThemeLight(this))
        GlassBackdropView.refreshAll()
        render()
    }

    override fun onStart() {
        super.onStart()
        GlassBackdropView.refreshAll()
        engine.addChangeListener(changeListener)
        render()
    }

    override fun onStop() {
        engine.removeChangeListener(changeListener)
        super.onStop()
    }

    protected fun render() {
        content.removeAllViews()
        val accent = ThemeManager.getThemeAccentColor(this)
        val primaryInk = themeColor(R.attr.themeTextPrimary, accent)

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(14))
        }
        val back = FrameLayout(this).apply {
            background = ThemeManager.createDynamicCardDrawable(this@ClockPageActivity, radiusDp = 16f, strokeWidthDp = 1f)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) }
            contentDescription = getString(R.string.clock_back)
            isClickable = true
            isFocusable = true
            addView(ImageView(this@ClockPageActivity).apply {
                setImageResource(R.drawable.ic_back)
                setColorFilter(primaryInk)
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            })
            setOnClickListener {
                ViewSprings.pop(it)
                finish()
            }
        }
        top.addView(back)
        top.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@ClockPageActivity).apply {
                text = "CHRONOMETER ENGINE"
                setTextColor(accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = JarvisFonts.hudBold
                letterSpacing = 0.12f
            })
            addView(text(getString(titleRes), 23f, primary = true, bold = true).apply {
                typeface = JarvisFonts.displayBold
            })
            if (subtitleRes != 0) {
                addView(text(getString(subtitleRes), 12f, primary = false).apply { setPadding(0, dp(2), 0, 0) })
            }
        })
        content.addView(top)
        buildContent(content)
        onClockRenderComplete()
    }

    // ---- Android permission notices ------------------------------------------------------------

    protected fun addNotices(container: LinearLayout) {
        val notices = ArrayList<Triple<String, String, () -> Unit>>()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            notices += Triple(getString(R.string.clock_perm_notifications), getString(R.string.clock_perm_allow)) {
                if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else openAppNotificationSettings()
            }
        } else if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(AlarmNotifications.CHANNEL_RING)?.importance == NotificationManager.IMPORTANCE_NONE) {
            notices += Triple(getString(R.string.clock_perm_channel), getString(R.string.clock_perm_open_settings)) {
                startSafely(
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, AlarmNotifications.CHANNEL_RING)
                )
            }
        }
        if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) {
            notices += Triple(getString(R.string.clock_perm_fullscreen), getString(R.string.clock_perm_open_settings)) {
                startSafely(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
            }
        }
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0) {
            notices += Triple(getString(R.string.clock_perm_alarm_volume), getString(R.string.clock_perm_open_settings)) {
                startSafely(Intent(Settings.ACTION_SOUND_SETTINGS))
            }
        }
        if (notices.isEmpty()) return

        val warning = ThemeManager.getThemeWarningColor(this)
        val c = card(accentTone = warning)
        c.addView(text(getString(R.string.clock_perm_title), 15.5f, primary = true, bold = true).apply {
            setTextColor(warning)
        })
        notices.forEachIndexed { index, (message, action, onClick) ->
            if (index > 0) c.addView(divider())
            c.addView(text(message, 13f, primary = false).apply { setPadding(0, dp(8), 0, dp(8)) })
            c.addView(button(action, onClick).apply {
                (layoutParams as LinearLayout.LayoutParams).marginStart = 0
            })
        }
        container.addView(c)
    }

    private fun openAppNotificationSettings() {
        startSafely(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    protected fun startSafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.clock_cannot_open_settings, Toast.LENGTH_SHORT).show()
        }
    }

    // ---- Crystal Dialogs & Feedback ------------------------------------------------------------

    protected fun showFailure(failure: ClockResult.Failed) {
        val msg = ClockMessages.forFailure(this, failure)
        if (failure.error == ClockError.EXACT_ALARM_DENIED && Build.VERSION.SDK_INT >= 31) {
            PremiumDialog.create(this)
                .eyebrow("ALARM PERMISSION")
                .title(getString(R.string.clock_could_not_title))
                .message(msg)
                .negative(getString(R.string.clock_perm_open_settings)) {
                    startSafely(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                }
                .positive(getString(R.string.clock_ok))
                .show()
        } else {
            PremiumDialog.info(
                this,
                "CLOCK STATUS",
                getString(R.string.clock_could_not_title),
                msg,
                closeLabel = getString(R.string.clock_ok)
            )
        }
    }

    protected fun toastScheduled(nextRingMillis: Long?) {
        val label = if (nextRingMillis != null) {
            getString(R.string.clock_alarm_set_for, ClockFormat.whenText(this, nextRingMillis, engine.settings()))
        } else {
            getString(R.string.clock_alarm_saved_off)
        }
        Toast.makeText(this, label, Toast.LENGTH_LONG).show()
    }

    protected fun chooseOne(titleRes: Int, labels: List<String>, current: Int, onPick: (Int) -> Unit) {
        PremiumDialog.choice(
            ctx = this,
            eyebrow = "CLOCK CONFIGURATION",
            title = getString(titleRes),
            options = labels,
            selectedIndex = current.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
        ) { which ->
            onPick(which)
        }
    }

    // ---- Theme-Synchronized View Builders ------------------------------------------------------

    protected fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    protected fun themeColor(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (theme.resolveAttribute(attr, tv, true)) tv.data else fallback
    }

    protected fun primaryInk(): Int =
        themeColor(R.attr.themeTextPrimary, ChatThemeColors.onColor(ThemeManager.getThemeBgColor(this)))

    protected fun secondaryInk(): Int =
        themeColor(R.attr.themeTextSecondary, ColorUtils.setAlphaComponent(primaryInk(), 180))

    protected fun text(value: String, sizeSp: Float, primary: Boolean, bold: Boolean = false) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(if (primary) primaryInk() else secondaryInk())
        typeface = if (bold) JarvisFonts.bold else JarvisFonts.regular
    }

    protected fun card(accentTone: Int? = null) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = ThemeManager.createDynamicCardDrawable(
            this@ClockPageActivity,
            radiusDp = 22f,
            strokeWidthDp = 1.15f,
            accentColor = accentTone?.let { ColorUtils.setAlphaComponent(it, 145) }
        )
        LiquidGlass.applySoft(this, radiusDp = 22f)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    protected fun divider() = View(this).apply {
        val accent = ThemeManager.getThemeAccentColor(this@ClockPageActivity)
        setBackgroundColor(themeColor(R.attr.themeCardBorder, ColorUtils.setAlphaComponent(accent, 42)))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(6) }
    }

    protected fun button(label: String, filled: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        val accent = ThemeManager.getThemeAccentColor(this@ClockPageActivity)
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = JarvisFonts.bold
        setPadding(dp(16), dp(10), dp(16), dp(10))
        minimumHeight = dp(48)
        if (filled) {
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(ColorUtils.setAlphaComponent(accent, 238))
            }
            setTextColor(ChatThemeColors.onColor(accent))
        } else {
            background = ThemeManager.createDynamicCardDrawable(
                this@ClockPageActivity,
                radiusDp = 16f,
                strokeWidthDp = 1f,
                accentColor = ColorUtils.setAlphaComponent(accent, 110)
            )
            setTextColor(primaryInk())
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(8) }
        isClickable = true
        isFocusable = true
        setOnClickListener {
            ViewSprings.pop(it)
            onClick()
        }
    }

    protected fun actionRow(title: String, subtitle: String?, onClick: () -> Unit): View {
        val accent = ThemeManager.getThemeAccentColor(this)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                ViewSprings.pop(it)
                onClick()
            }
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(text(title, 15.5f, primary = true, bold = true))
        if (!subtitle.isNullOrBlank()) {
            info.addView(text(subtitle, 12.5f, primary = false).apply { setPadding(0, dp(2), dp(8), 0) })
        }
        row.addView(info)
        row.addView(text("›", 22f, primary = false).apply { setTextColor(accent) })
        return row
    }

    protected fun switchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val accent = ThemeManager.getThemeAccentColor(this)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(0, dp(8), 0, dp(8))
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(text(title, 15.5f, primary = true, bold = true))
        if (!subtitle.isNullOrBlank()) {
            info.addView(text(subtitle, 12.5f, primary = false).apply { setPadding(0, dp(2), dp(8), 0) })
        }
        row.addView(info)
        val toggle = SwitchCompat(this).apply {
            isChecked = checked
            contentDescription = title
            ThemeManager.tintSwitch(this, accent)
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        row.addView(toggle)
        row.setOnClickListener { toggle.toggle() }
        return row
    }

    protected fun sectionTitle(value: String, subtitle: String? = null): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(text(value, 17f, primary = true, bold = true))
        if (!subtitle.isNullOrBlank()) {
            addView(text(subtitle, 12f, primary = false).apply { setPadding(0, dp(2), 0, dp(8)) })
        }
    }
}
