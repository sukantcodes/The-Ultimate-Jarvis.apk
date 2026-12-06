package com.jarvis.assistant.ui.onboarding

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager

/**
 * Dynamic cosmic-HUD palette & crystal-glass primitive toolkit for the interactive onboarding sequence.
 * Harmonizes accents with [ThemeManager] while maintaining high-contrast readability against deep space canvas.
 */
object Palette {
    val BG: Int get() = Color.rgb(4, 7, 17)
    val BG_SOFT: Int get() = Color.rgb(10, 17, 36)

    val CYAN: Int get() = harmonizeHighLum(
        runCatching { ThemeManager.getThemeAccentColor() }.getOrElse { Color.rgb(53, 216, 255) },
        minLightness = 0.62f
    )
    val BLUE: Int get() = ColorUtils.blendARGB(CYAN, Color.rgb(61, 123, 255), 0.55f)
    val VIOLET: Int get() = harmonizeHighLum(
        runCatching { ThemeManager.getThemeSecondaryColor() }.getOrElse { Color.rgb(155, 107, 255) },
        minLightness = 0.64f
    )
    val MINT: Int get() = harmonizeHighLum(
        runCatching { ThemeManager.getThemeSuccessColor() }.getOrElse { Color.rgb(46, 230, 166) },
        minLightness = 0.62f
    )
    val AMBER: Int get() = harmonizeHighLum(
        runCatching { ThemeManager.getThemeWarningColor() }.getOrElse { Color.rgb(255, 181, 71) },
        minLightness = 0.64f
    )
    val ROSE: Int get() = Color.rgb(255, 92, 122)
    val TEXT: Int get() = Color.rgb(242, 246, 255)
    val TEXT_DIM: Int get() = Color.rgb(159, 176, 204)
    val GLASS: Int get() = ColorUtils.setAlphaComponent(CYAN, 20)
    val GLASS_STROKE: Int get() = ColorUtils.setAlphaComponent(TEXT, 40)

    private fun harmonizeHighLum(color: Int, minLightness: Float): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = hsl[1].coerceAtLeast(0.68f)
        hsl[2] = hsl[2].coerceIn(minLightness, 0.78f)
        return ColorUtils.HSLToColor(hsl)
    }
}

object Motion {
    fun enabled(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = ValueAnimator.areAnimatorsEnabled()
}

fun View.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(value: Float): Float = value * resources.displayMetrics.density

fun withAlpha(color: Int, alpha: Int): Int = ColorUtils.setAlphaComponent(color, alpha.coerceIn(0, 255))

/** Crystal glass panel surface with translucent depth, accent wash, hairline stroke, and top specular beam. */
fun glass(context: Context, cornerDp: Int = 20, accent: Int? = null): Drawable {
    val radius = context.dpf(cornerDp.toFloat())
    val border = accent?.let { withAlpha(it, 118) } ?: Palette.GLASS_STROKE
    val baseStart = withAlpha(accent ?: Palette.TEXT, 34)
    val baseEnd = withAlpha(Palette.BG_SOFT, 195)
    val layers = arrayListOf<Drawable>(
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(baseStart, baseEnd)).apply {
            cornerRadius = radius
            setStroke(context.dp(1), border)
        }
    )
    if (accent != null) {
        layers += GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(withAlpha(accent, 42), withAlpha(accent, 8))
        ).apply {
            cornerRadius = radius
        }
    }
    layers += GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(Color.TRANSPARENT, withAlpha(Palette.TEXT, 128), Color.TRANSPARENT)
    )
    return LayerDrawable(layers.toTypedArray()).apply {
        val topIdx = layers.size - 1
        setLayerInset(topIdx, context.dp(cornerDp), context.dp(1), context.dp(cornerDp), 0)
        setLayerHeight(topIdx, context.dp(1).coerceAtLeast(1))
        setLayerGravity(topIdx, Gravity.TOP)
    }
}

fun text(
    context: Context,
    value: CharSequence,
    sizeSp: Float = 15f,
    color: Int = Palette.TEXT,
    bold: Boolean = false,
    gravity: Int = Gravity.START
): TextView = TextView(context).apply {
    text = value
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    setTextColor(color)
    typeface = if (bold) JarvisFonts.bold else JarvisFonts.regular
    this.gravity = gravity
    setLineSpacing(context.dpf(3f), 1.04f)
}

fun pill(context: Context, label: String, color: Int): TextView = TextView(context).apply {
    restyle(this, label, color)
}

fun restyle(pill: TextView, label: String, color: Int) {
    val ctx = pill.context
    pill.text = label
    pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
    pill.typeface = JarvisFonts.hudBold
    pill.letterSpacing = 0.08f
    pill.setTextColor(color)
    val padH = maxOf(pill.paddingLeft, ctx.dp(12))
    val padV = maxOf(pill.paddingTop, ctx.dp(5))
    pill.setPadding(padH, padV, padH, padV)
    pill.background = GradientDrawable().apply {
        cornerRadius = ctx.dpf(100f)
        setColor(withAlpha(color, 36))
        setStroke(ctx.dp(1), withAlpha(color, 130))
    }
}

fun primaryButton(context: Context, label: String, onClick: () -> Unit): Button = Button(context).apply {
    text = label
    isAllCaps = false
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
    typeface = JarvisFonts.bold
    letterSpacing = 0.04f
    val cStart = Palette.CYAN
    val cEnd = Palette.VIOLET
    val blended = ColorUtils.blendARGB(cStart, cEnd, 0.45f)
    setTextColor(if (ThemeManager.isLight(blended)) Color.rgb(11, 16, 32) else Color.WHITE)
    minHeight = context.dp(54)
    setPadding(context.dp(24), context.dp(14), context.dp(24), context.dp(14))
    stateListAnimator = null
    elevation = context.dpf(4f)
    val shape = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(cStart, Palette.BLUE, cEnd)
    ).apply {
        cornerRadius = context.dpf(26f)
        setStroke(context.dp(1), withAlpha(Palette.TEXT, 96))
    }
    background = RippleDrawable(ColorStateList.valueOf(withAlpha(Palette.TEXT, 84)), shape, null)
    setOnClickListener {
        ViewSprings.pop(it, 0.94f, 1f)
        onClick()
    }
}

fun secondaryButton(
    context: Context,
    label: String,
    accent: Int = Palette.CYAN,
    onClick: () -> Unit
): Button = Button(context).apply {
    text = label
    isAllCaps = false
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
    typeface = JarvisFonts.semibold
    setTextColor(accent)
    minHeight = context.dp(48)
    setPadding(context.dp(20), context.dp(11), context.dp(20), context.dp(11))
    stateListAnimator = null
    val shape = glass(context, 24, accent)
    background = RippleDrawable(ColorStateList.valueOf(withAlpha(accent, 68)), shape, null)
    setOnClickListener {
        ViewSprings.pop(it, 0.94f, 1f)
        onClick()
    }
}

fun textButton(context: Context, label: String, color: Int = Palette.TEXT_DIM, onClick: () -> Unit): Button = Button(context).apply {
    text = label
    isAllCaps = false
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
    typeface = JarvisFonts.semibold
    setTextColor(color)
    minHeight = context.dp(48)
    setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
    stateListAnimator = null
    val mask = GradientDrawable().apply {
        cornerRadius = context.dpf(18f)
        setColor(Palette.TEXT)
    }
    background = RippleDrawable(ColorStateList.valueOf(withAlpha(Palette.CYAN, 48)), null, mask)
    setOnClickListener {
        ViewSprings.pop(it, 0.94f, 1f)
        onClick()
    }
}

fun verticalLayout(context: Context): LinearLayout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

fun spacer(context: Context, heightDp: Int): View = View(context).apply {
    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(heightDp))
}

fun lp(
    widthPx: Int = ViewGroup.LayoutParams.MATCH_PARENT,
    heightPx: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
    topDp: Int = 0,
    context: Context? = null
): LinearLayout.LayoutParams = LinearLayout.LayoutParams(widthPx, heightPx).apply {
    if (topDp != 0 && context != null) topMargin = context.dp(topDp)
}
