package com.jarvis.assistant.ui.clock

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.jarvis.assistant.R
import com.jarvis.assistant.clock.AlarmRingService
import com.jarvis.assistant.clock.ClockFormat
import com.jarvis.assistant.clock.ClockServices
import com.jarvis.assistant.clock.RingState
import com.jarvis.assistant.clock.VolumeKeyAction
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.ImmersiveStatusBar
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisHandlesInsets
import com.jarvis.assistant.util.ThemeManager
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Full-screen wake-up alarm ring interface: dynamically theme-synchronized crystal glass
 * surface, animated orbital pulse halo, giant HUD time readout, and spring SNOOZE / DISMISS controls.
 */
class AlarmRingActivity : AppCompatActivity(), JarvisHandlesInsets {

    private val engine by lazy { ClockServices.engine(applicationContext) }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var timeView: TextView
    private lateinit var labelView: TextView
    private lateinit var dateView: TextView
    private lateinit var noticeView: TextView
    private val onRingChanged: () -> Unit = { handler.post { refresh() } }
    private var startedAt = 0L
    private val haloAnimators = mutableListOf<ObjectAnimator>()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        startedAt = System.currentTimeMillis()
        buildUi()
        ImmersiveStatusBar.apply(window)
        GlassBackdropView.refreshAll()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = Unit
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        refresh()
    }

    override fun onStart() {
        super.onStart()
        GlassBackdropView.refreshAll()
        RingState.addListener(onRingChanged)
        refresh()
    }

    override fun onStop() {
        RingState.removeListener(onRingChanged)
        super.onStop()
    }

    override fun onDestroy() {
        haloAnimators.forEach { it.cancel() }
        haloAnimators.clear()
        super.onDestroy()
    }

    private fun onColorInk(bg: Int): Int =
        if (ThemeManager.isLight(bg)) Color.rgb(11, 16, 32) else Color.WHITE

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            (getSystemService(KEYGUARD_SERVICE) as? KeyguardManager)?.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
    }

    private fun refresh() {
        if (isFinishing) return
        if (!RingState.isRinging) {
            if (System.currentTimeMillis() - startedAt < 2_500L) {
                handler.postDelayed({ refresh() }, 600L)
            } else {
                finish()
            }
            return
        }
        val alarm = engine.alarm(RingState.ringingId)
        if (alarm == null) {
            finish()
            return
        }
        val settings = engine.settings()
        timeView.text = ClockFormat.time(this, alarm.hour, alarm.minute, settings)
        labelView.text = ClockFormat.title(this, alarm)
        dateView.visibility = if (settings.showRingScreenDate) View.VISIBLE else View.GONE
        dateView.text = LocalDate.now().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))
        val notice = RingState.notice
        noticeView.text = notice ?: ""
        noticeView.visibility = if (notice.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun send(action: String) {
        AlarmRingService.send(this, action, RingState.ringingId)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            when (engine.settings().volumeKeyAction) {
                VolumeKeyAction.SNOOZE -> {
                    if (event.repeatCount == 0) send(AlarmRingService.ACTION_SNOOZE)
                    return true
                }
                VolumeKeyAction.DISMISS -> {
                    if (event.repeatCount == 0) send(AlarmRingService.ACTION_STOP)
                    return true
                }
                VolumeKeyAction.NOTHING -> return super.onKeyDown(keyCode, event)
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun buildUi() {
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val warning = ThemeManager.getThemeWarningColor()
        val bg = themeColorOr(
            R.attr.themeBg,
            if (ThemeManager.isCurrentThemeLight()) Color.WHITE else Color.rgb(8, 12, 24)
        )
        val primaryInk = themeColorOr(R.attr.themeTextPrimary, onColorInk(bg))
        val mutedInk = themeColorOr(R.attr.themeTextSecondary, ColorUtils.setAlphaComponent(primaryInk, 185))
        val errorTone = themeColorOr(R.attr.themeError, warning)

        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        root.addView(
            GlassBackdropView(this),
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(42), dp(24), dp(36))
        }

        val haloBox = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(180), dp(180)).apply { bottomMargin = dp(18) }
        }
        listOf(180 to 500L, 134 to 250L).forEachIndexed { idx, (sz, delay) ->
            val ring = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(if (idx == 0) secondary else accent, 24))
                    setStroke(dp(2), ColorUtils.setAlphaComponent(if (idx == 0) secondary else accent, 140))
                }
            }
            haloBox.addView(ring, FrameLayout.LayoutParams(dp(sz), dp(sz), Gravity.CENTER))
            haloAnimators += ObjectAnimator.ofFloat(ring, View.SCALE_X, 0.92f, 1.08f).apply {
                duration = 1400L
                startDelay = delay
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = DecelerateInterpolator()
                start()
            }
            haloAnimators += ObjectAnimator.ofFloat(ring, View.SCALE_Y, 0.92f, 1.08f).apply {
                duration = 1400L
                startDelay = delay
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = DecelerateInterpolator()
                start()
            }
        }
        val eyebrow = TextView(this).apply {
            text = "ALARM"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.24f
            gravity = Gravity.CENTER
        }
        haloBox.addView(
            eyebrow,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )
        col.addView(haloBox)

        dateView = label(15f, mutedInk)
        timeView = label(66f, primaryInk, hud = true).apply { setPadding(0, dp(6), 0, 0) }
        labelView = label(20f, primaryInk, bold = true).apply { setPadding(0, dp(8), 0, 0) }
        noticeView = label(13.5f, warning).apply {
            setPadding(0, dp(14), 0, 0)
            visibility = View.GONE
        }

        col.addView(dateView)
        col.addView(timeView)
        col.addView(labelView)
        col.addView(noticeView)
        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        val snooze = bigButton(getString(R.string.clock_snooze), filledColor = accent) {
            send(AlarmRingService.ACTION_SNOOZE)
        }
        val stop = bigButton(getString(R.string.clock_stop), filledColor = errorTone) {
            send(AlarmRingService.ACTION_STOP)
        }
        col.addView(snooze)
        col.addView(stop)

        ViewCompat.setOnApplyWindowInsetsListener(col) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = sys.top + dp(24), bottom = sys.bottom + dp(24))
            insets
        }
        root.addView(col)
        setContentView(root)
    }

    private fun label(sizeSp: Float, color: Int, bold: Boolean = false, hud: Boolean = false) = TextView(this).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = when {
            hud -> JarvisFonts.hudBold
            bold -> JarvisFonts.bold
            else -> JarvisFonts.regular
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun bigButton(label: String, filledColor: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        typeface = JarvisFonts.hudBold
        letterSpacing = 0.08f
        setTextColor(onColorInk(filledColor))
        background = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            setColor(ColorUtils.setAlphaComponent(filledColor, 240))
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(64)
        ).apply { topMargin = dp(14) }
        isClickable = true
        isFocusable = true
        setOnClickListener {
            ViewSprings.pop(it, 0.94f, 1f)
            onClick()
        }
    }

    private fun themeColorOr(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (theme.resolveAttribute(attr, tv, true)) tv.data else fallback
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
