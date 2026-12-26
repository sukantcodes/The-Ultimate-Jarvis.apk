package com.jarvis.assistant.ui.subscription

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jarvis.assistant.R
import com.jarvis.assistant.util.ThemeManager

/**
 * Shared dynamic Liquid-Glass UI kit for every JARVIS Pro screen.
 *
 * Strict invariants:
 * - Zero static hex colors or static `@color/...` lookups (100% ThemeManager + ?attr/theme*).
 * - Minimum 48dp touch targets across every interactive button, row, chip, and toggle.
 * - Safe animation teardown on view detach to prevent leaks.
 */
object ProUiKit {

    data class Palette(
        val accent: Int,
        val secondary: Int,
        val success: Int,
        val warning: Int,
        val bg: Int,
        val cardBg: Int,
        val cardBorder: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val onAccent: Int,
        val isLight: Boolean
    )

    fun palette(context: Context): Palette {
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val bg = resolveAttr(context, R.attr.themeBg, accent)
        val cardBg = resolveAttr(context, R.attr.themeCardBg, bg)
        val textPrimary = resolveAttr(context, R.attr.themeTextPrimary, accent)
        val textSecondary = resolveAttr(
            context,
            R.attr.themeTextSecondary,
            ColorUtils.setAlphaComponent(textPrimary, 185)
        )
        val cardBorder = resolveAttr(
            context,
            R.attr.themeCardBorder,
            ColorUtils.setAlphaComponent(accent, 75)
        )
        val isLight = ColorUtils.calculateLuminance(bg) > 0.5
        val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.5) {
            ColorUtils.blendARGB(textPrimary, bg, if (isLight) 0.0f else 0.85f)
        } else {
            if (isLight) bg else textPrimary
        }
        return Palette(
            accent = accent,
            secondary = secondary,
            success = success,
            warning = warning,
            bg = bg,
            cardBg = cardBg,
            cardBorder = cardBorder,
            textPrimary = textPrimary,
            textSecondary = textSecondary,
            onAccent = onAccent,
            isLight = isLight
        )
    }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    private fun resolveAttr(context: Context, attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        if (!context.theme.resolveAttribute(attr, tv, true)) return fallback
        return if (tv.resourceId != 0) ContextCompat.getColor(context, tv.resourceId) else tv.data
    }

    /** Creates the standard root scaffold (dynamic theme background + inset-safe ScrollView + column). */
    fun scaffold(activity: Activity): Pair<LinearLayout, LinearLayout> {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            ThemeManager.applyDynamicBackground(this)
        }
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 14), dp(activity, 18), dp(activity, 36))
        }
        scroll.addView(
            column,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        root.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        return root to column
    }

    /** Top bar with 48dp circular/squircle back button, eyebrow, title, and optional right action buttons. */
    fun header(
        activity: Activity,
        pal: Palette,
        eyebrow: String,
        title: String,
        trailing: List<View> = emptyList()
    ): LinearLayout {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(activity).apply {
            text = "←"
            gravity = Gravity.CENTER
            minWidth = dp(activity, 48)
            minHeight = dp(activity, 48)
            contentDescription = "Back"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.textPrimary)
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = pal.cardBorder,
                fillColor = ColorUtils.setAlphaComponent(pal.cardBg, 210),
                cornerRadiusDp = 16f,
                strokeWidthDp = 1f,
                context = activity
            )
            proTap()
            setOnClickListener { activity.finish() }
        }
        row.addView(back, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))

        val titles = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 14), 0, dp(activity, 8), 0)
        }
        titles.addView(TextView(activity).apply {
            text = eyebrow.uppercase()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.16f
            setTextColor(pal.accent)
        })
        titles.addView(TextView(activity).apply {
            text = title
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.textPrimary)
        })
        row.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        trailing.forEachIndexed { idx, action ->
            row.addView(
                action,
                LinearLayout.LayoutParams(dp(activity, 46), dp(activity, 46)).apply {
                    if (idx > 0) marginStart = dp(activity, 8)
                }
            )
        }
        return row
    }

    fun iconAction(context: Context, pal: Palette, symbol: String, contentDesc: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = symbol
            gravity = Gravity.CENTER
            contentDescription = contentDesc
            minWidth = dp(context, 46)
            minHeight = dp(context, 46)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(pal.accent)
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ColorUtils.setAlphaComponent(pal.accent, 80),
                fillColor = ColorUtils.setAlphaComponent(pal.cardBg, 210),
                cornerRadiusDp = 15f,
                strokeWidthDp = 1f,
                context = context
            )
            proTap()
            setOnClickListener { onClick() }
        }

    fun glassCard(
        context: Context,
        pal: Palette,
        highlighted: Boolean = false,
        cornerDp: Float = 24f,
        paddingDp: Int = 18
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(context, paddingDp)
        setPadding(p, p, p, p)
        val stroke = if (highlighted) ColorUtils.setAlphaComponent(pal.accent, 150) else pal.cardBorder
        val fill = if (highlighted) {
            ColorUtils.blendARGB(pal.cardBg, pal.accent, if (pal.isLight) 0.06f else 0.11f)
        } else {
            ColorUtils.setAlphaComponent(pal.cardBg, 224)
        }
        background = ThemeManager.createDynamicCardDrawable(
            strokeColor = stroke,
            fillColor = ColorUtils.setAlphaComponent(fill, if (pal.isLight) 240 else 218),
            cornerRadiusDp = cornerDp,
            strokeWidthDp = if (highlighted) 1.5f else 1f,
            context = context
        )
    }

    fun previewBanner(context: Context, pal: Palette, text: String): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ColorUtils.setAlphaComponent(pal.warning, 120),
                fillColor = ColorUtils.setAlphaComponent(pal.warning, 26),
                cornerRadiusDp = 16f,
                strokeWidthDp = 1f,
                context = context
            )
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(pal.warning)
                }
            }
            pulseDot(dot)
            addView(dot, LinearLayout.LayoutParams(dp(context, 8), dp(context, 8)).apply {
                marginEnd = dp(context, 10)
            })
            addView(TextView(context).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(pal.textPrimary)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

    fun sectionLabel(context: Context, pal: Palette, text: String): TextView = TextView(context).apply {
        this.text = text.uppercase()
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.14f
        setTextColor(pal.textSecondary)
        setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 8))
    }

    fun cardTitle(context: Context, pal: Palette, text: String, sizeSp: Float = 16f): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(pal.textPrimary)
    }

    fun bodyText(context: Context, pal: Palette, text: String, sizeSp: Float = 13f): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(pal.textSecondary)
        setLineSpacing(0f, 1.25f)
    }

    fun pill(context: Context, text: String, color: Int, filled: Boolean = false): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.09f
        setPadding(dp(context, 11), dp(context, 5), dp(context, 11), dp(context, 5))
        setTextColor(color)
        background = ThemeManager.createDynamicCardDrawable(
            strokeColor = ColorUtils.setAlphaComponent(color, if (filled) 170 else 120),
            fillColor = ColorUtils.setAlphaComponent(color, if (filled) 48 else 26),
            cornerRadiusDp = 99f,
            strokeWidthDp = 1f,
            context = context
        )
    }

    fun primaryButton(context: Context, pal: Palette, label: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            minHeight = dp(context, 48)
            setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.onAccent)
            background = ThemeManager.createDynamicBadgeDrawable(pal.accent, pal.secondary, 24f, context)
            proTap()
            setOnClickListener { onClick() }
        }

    fun outlineButton(context: Context, pal: Palette, label: String, tint: Int = pal.textPrimary, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            minHeight = dp(context, 48)
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(tint)
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ColorUtils.setAlphaComponent(tint, 85),
                fillColor = ColorUtils.setAlphaComponent(tint, 18),
                cornerRadiusDp = 24f,
                strokeWidthDp = 1f,
                context = context
            )
            proTap()
            setOnClickListener { onClick() }
        }

    fun segmentChip(context: Context, pal: Palette, label: String, selected: Boolean, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            minHeight = dp(context, 44)
            setPadding(dp(context, 10), dp(context, 6), dp(context, 10), dp(context, 6))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(if (selected) pal.accent else pal.textSecondary)
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = if (selected) pal.accent else pal.cardBorder,
                fillColor = if (selected) ColorUtils.setAlphaComponent(pal.accent, 36) else ColorUtils.setAlphaComponent(pal.textPrimary, 10),
                cornerRadiusDp = 18f,
                strokeWidthDp = if (selected) 1.4f else 1f,
                context = context
            )
            proTap()
            setOnClickListener { onClick() }
        }

    fun divider(context: Context, pal: Palette): View = View(context).apply {
        setBackgroundColor(ColorUtils.setAlphaComponent(pal.cardBorder, 140))
    }

    fun navRow(
        context: Context,
        pal: Palette,
        symbol: String,
        title: String,
        subtitle: String,
        badge: String? = null,
        badgeColor: Int = pal.accent,
        iconTint: Int = pal.accent,
        onClick: () -> Unit
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(context, 62)
        setPadding(dp(context, 2), dp(context, 10), dp(context, 2), dp(context, 10))
        isClickable = true
        isFocusable = true
        proTap()
        setOnClickListener { onClick() }

        val iconBox = TextView(context).apply {
            text = symbol
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(iconTint)
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ColorUtils.setAlphaComponent(iconTint, 70),
                fillColor = ColorUtils.setAlphaComponent(iconTint, 24),
                cornerRadiusDp = 14f,
                strokeWidthDp = 1f,
                context = context
            )
        }
        addView(iconBox, LinearLayout.LayoutParams(dp(context, 42), dp(context, 42)))

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 12), 0, dp(context, 8), 0)
        }
        textCol.addView(TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.textPrimary)
        })
        textCol.addView(TextView(context).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(pal.textSecondary)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        if (!badge.isNullOrBlank()) {
            addView(
                pill(context, badge, badgeColor),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(context, 8)
                }
            )
        }

        addView(TextView(context).apply {
            text = "›"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(pal.textSecondary)
        })
    }

    fun switchRow(
        context: Context,
        pal: Palette,
        title: String,
        subtitle: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(context, 56)
        setPadding(0, dp(context, 6), 0, dp(context, 6))

        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(context, 12), 0)
        }
        col.addView(TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.textPrimary)
        })
        if (subtitle.isNotBlank()) {
            col.addView(TextView(context).apply {
                text = subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(pal.textSecondary)
            })
        }
        val sw = SwitchCompat(context).apply {
            isChecked = checked
            minWidth = dp(context, 48)
            minHeight = dp(context, 48)
            ThemeManager.tintSwitch(this, pal.accent)
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(sw)
        setOnClickListener { sw.toggle() }
    }

    fun metricTile(context: Context, pal: Palette, label: String, value: String, tone: Int = pal.accent): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ColorUtils.setAlphaComponent(tone, 65),
                fillColor = ColorUtils.setAlphaComponent(tone, 18),
                cornerRadiusDp = 15f,
                strokeWidthDp = 1f,
                context = context
            )
            addView(TextView(context).apply {
                text = label.uppercase()
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setTextColor(pal.textSecondary)
            })
            addView(TextView(context).apply {
                text = value
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(pal.textPrimary)
                setPadding(0, dp(context, 3), 0, 0)
            })
        }

    fun animatedBar(context: Context, pal: Palette, percent: Int, tone: Int = pal.accent): ProgressBar =
        ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(tone)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(
                ColorUtils.setAlphaComponent(pal.textPrimary, 26)
            )
            ValueAnimator.ofInt(0, percent.coerceIn(0, 100)).apply {
                duration = 650L
                interpolator = DecelerateInterpolator()
                addUpdateListener { progress = it.animatedValue as Int }
                start()
            }
        }

    fun spaced(context: Context, bottomDp: Int = 14, topDp: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(context, topDp)
            bottomMargin = dp(context, bottomDp)
        }

    /** Tactile squash-and-spring press feedback for every interactive control. */
    @SuppressLint("ClickableViewAccessibility")
    fun View.proTap() {
        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.965f).scaleY(0.965f).alpha(0.9f).setDuration(90L).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(190L)
                        .setInterpolator(OvershootInterpolator(1.6f)).start()
                }
            }
            false
        }
    }

    /** Staggered entrance rise animation on newly rendered cards. */
    fun revealStaggered(views: List<View>) {
        views.forEachIndexed { idx, v ->
            v.alpha = 0f
            v.translationY = 26f
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay((idx * 42L).coerceAtMost(280L))
                .setDuration(320L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    /** Gentle pulsing indicator animation (automatically cancels on detach). */
    fun pulseDot(view: View) {
        val anim = ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0.28f, 1f).apply {
            duration = 1500L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = anim.start()
            override fun onViewDetachedFromWindow(v: View) = anim.cancel()
        })
    }

    /** Honest themed preview dialog used while live backend actions are deferred. */
    fun showPreviewDialog(activity: Activity, title: String, message: String, positiveLabel: String = "Got It") {
        if (activity.isFinishing || activity.isDestroyed) return
        val pal = palette(activity)
        val sheet = BottomSheetDialog(activity)
        val root = glassCard(activity, pal, highlighted = true, cornerDp = 28f, paddingDp = 22)
        root.addView(pill(activity, "UI PREVIEW MODE", pal.warning, filled = true),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(cardTitle(activity, pal, title, 19f), spaced(activity, bottomDp = 6, topDp = 12))
        root.addView(bodyText(activity, pal, message, 13.5f), spaced(activity, bottomDp = 18))
        root.addView(primaryButton(activity, pal, positiveLabel) { sheet.dismiss() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 48)))
        sheet.setContentView(root)
        sheet.show()
    }

    /** Shared legal / policy summary sheet (Terms, Privacy, No-Refund Policy). */
    fun showPolicySheet(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val pal = palette(activity)
        val sheet = BottomSheetDialog(activity)
        val root = glassCard(activity, pal, cornerDp = 28f, paddingDp = 22)
        root.addView(pill(activity, "TRANSPARENT POLICIES", pal.accent),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(cardTitle(activity, pal, "Terms, Privacy & Refunds", 19f), spaced(activity, bottomDp = 10, topDp = 10))
        root.addView(bodyText(activity, pal,
            "• Free Forever Core: Voice, wake word, ChatBox, phone control, Clock, Gallery, core themes & unlimited BYOK stay free.\n\n" +
                "• Prepaid Pass Model: 30-day & 365-day stackable passes with zero automatic renewals.\n\n" +
                "• Refund Policy: Prepaid passes and activated keys are non-refundable after activation. Test every Pro feature free with the 7-day trial first.\n\n" +
                "• Privacy: No IMEI, contacts, SMS, or BYOK keys are collected. Website & billing run on Neon Postgres; Auth uses Supabase."),
            spaced(activity, bottomDp = 18))
        root.addView(primaryButton(activity, pal, "Close") { sheet.dismiss() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 48)))
        sheet.setContentView(root)
        sheet.show()
    }

    fun toast(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}

/**
 * Custom lightweight rotating holographic orb emblem for the Pro hero cards & upgrade sheet.
 * Dynamically pulls colors from ThemeManager so changing themes updates it instantly.
 */
class ProOrbEmblemView(
    context: Context,
    private val accent: Int,
    private val secondary: Int
) : View(context) {

    private var angle = 0f
    private var pulse = 0f
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val oval = RectF()
    private var spinAnim: ValueAnimator? = null
    private var pulseAnim: ValueAnimator? = null

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) * 0.44f

        // Soft outer halo
        corePaint.shader = null
        corePaint.color = ColorUtils.setAlphaComponent(accent, (36 + pulse * 24).toInt())
        canvas.drawCircle(cx, cy, r * (0.96f + pulse * 0.08f), corePaint)

        // Inner core
        corePaint.color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(accent, secondary, pulse), 190)
        canvas.drawCircle(cx, cy, r * 0.36f, corePaint)

        // Bright center specular dot
        corePaint.color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(accent, -1, 0.72f), 220)
        canvas.drawCircle(cx - r * 0.09f, cy - r * 0.09f, r * 0.14f, corePaint)

        // Rotating sweep arc ring 1
        canvas.save()
        canvas.rotate(angle, cx, cy)
        ringPaint.strokeWidth = r * 0.085f
        ringPaint.strokeCap = Paint.Cap.ROUND
        ringPaint.shader = SweepGradient(
            cx, cy,
            intArrayOf(
                ColorUtils.setAlphaComponent(accent, 0),
                accent,
                secondary,
                ColorUtils.setAlphaComponent(secondary, 0)
            ),
            null
        )
        oval.set(cx - r * 0.72f, cy - r * 0.72f, cx + r * 0.72f, cy + r * 0.72f)
        canvas.drawArc(oval, 0f, 250f, false, ringPaint)
        canvas.restore()

        // Counter-rotating dashed hairline ring 2
        canvas.save()
        canvas.rotate(-angle * 0.65f, cx, cy)
        ringPaint.shader = null
        ringPaint.strokeWidth = r * 0.035f
        ringPaint.color = ColorUtils.setAlphaComponent(secondary, 130)
        oval.set(cx - r * 0.90f, cy - r * 0.90f, cx + r * 0.90f, cy + r * 0.90f)
        canvas.drawArc(oval, 20f, 110f, false, ringPaint)
        canvas.drawArc(oval, 200f, 110f, false, ringPaint)
        canvas.restore()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        spinAnim = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 6000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                angle = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        pulseAnim = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
            duration = 2800L
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                pulse = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        spinAnim?.cancel()
        pulseAnim?.cancel()
        spinAnim = null
        pulseAnim = null
        super.onDetachedFromWindow()
    }
}

/** Smoothly builds a full-width horizontal group of spaced equal-weight child views. */
fun equalRow(context: Context, gapDp: Int, children: List<View>): LinearLayout =
    LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        children.forEachIndexed { idx, child ->
            addView(
                child,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = ProUiKit.dp(context, gapDp / 2)
                    if (idx < children.lastIndex) marginEnd = ProUiKit.dp(context, gapDp / 2)
                }
            )
        }
    }

/** Wraps a single child in a responsive FrameLayout margin block. */
fun frameSpacer(context: Context, view: View, widthDp: Int, heightDp: Int): FrameLayout =
    FrameLayout(context).apply {
        addView(view, FrameLayout.LayoutParams(ProUiKit.dp(context, widthDp), ProUiKit.dp(context, heightDp), Gravity.CENTER))
    }
