package com.jarvis.assistant.ui.clay

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.textfield.TextInputLayout
import com.jarvis.assistant.ui.glass.LiquidTouch
import com.jarvis.assistant.util.JarvisAtmosphericScreen
import com.jarvis.assistant.util.JarvisOwnsTheme
import kotlin.math.abs
import kotlin.math.max

/**
 * Applies [ClayDrawable] everywhere while a clay theme (Clean Dark, Clean White, Venom Black) is selected.
 *
 * It does for clay what the glass layer does for liquid glass: it is installed once for the whole app, and every screen,
 * fragment, dialog and bottom sheet is styled when it opens and again whenever it adds views (list rows, chat messages,
 * sheets). A view is only touched when its background changes, so scrolling and streaming cost nothing extra.
 *
 * What becomes clay:
 *  - big cards and panels become tall raised clay; cards nested in cards become soft clay,
 *  - buttons, chips, badges, icon pods and rows become small puffy clay,
 *  - coloured fills (primary buttons, the user's chat bubble, status badges) become coloured clay pillows,
 *  - text fields become pressed-in wells,
 *  - dialogs and bottom sheets become one large piece of raised clay.
 * Flat text buttons, dividers, scrims, images and full-screen backgrounds stay as they are.
 */
object ClayPolish {

    private const val DONE = 0x4A434C59 // "JCLY": holds the background the view had when it was last handled
    private const val ATTACHED = 0x4A434C5A // "JCLZ": marks a window that is already watched
    private const val BACKDROP = 0x4A434C5B // "JCL[": marks a card that already has its clay backdrop
    private const val RAISED_TAG = 0x4A434C5C // marks tall raised clay, so what sits inside it is drawn as soft clay
    private val NO_BACKGROUND = Any() // stored in place of "no background" so a bare view is told apart from an unseen one

    private var installed = false

    fun install(app: Application) {
        if (installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                (activity as? FragmentActivity)?.supportFragmentManager?.registerFragmentLifecycleCallbacks(
                    object : FragmentManager.FragmentLifecycleCallbacks() {
                        override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?) {
                            if (ClayMode.active()) v.post { polishTreeSafely(v) }
                        }
                        override fun onFragmentStarted(fm: FragmentManager, f: Fragment) {
                            if (!ClayMode.active()) return
                            val dialog = (f as? DialogFragment)?.dialog ?: return
                            styleDialog(dialog)
                        }
                    }, true
                )
            }
            override fun onActivityStarted(activity: Activity) {
                if (!ClayMode.active() || ownsItsLook(activity)) return
                attachWindow(activity.window)
            }
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    private fun ownsItsLook(activity: Activity): Boolean =
        activity is JarvisOwnsTheme || activity is JarvisAtmosphericScreen ||
            activity is com.jarvis.assistant.ui.studyboard.StudyBoardActivity

    /**
     * Watches [window] (an activity, a dialog or a sheet) and styles its views. The first pass runs right after the first
     * layout; later passes follow changes to the screen, paced by what a pass costs so a long chat is never slowed down.
     */
    fun attachWindow(window: Window) {
        if (!ClayMode.active()) return
        val decor = window.decorView as? ViewGroup ?: return
        if (decor.getTag(ATTACHED) != null) return
        decor.setTag(ATTACHED, true)
        var scheduled = false
        var delay = 80L
        val scan = object : Runnable {
            override fun run() {
                scheduled = false
                if (!ClayMode.active()) return
                val started = System.nanoTime()
                polishTreeSafely(decor)
                val costMs = (System.nanoTime() - started) / 1_000_000L
                delay = (costMs * 8L).coerceIn(80L, 1200L)
            }
        }
        decor.viewTreeObserver.addOnGlobalLayoutListener {
            if (!scheduled) { scheduled = true; decor.postDelayed(scan, delay) }
        }
        scheduled = true
        decor.postDelayed(scan, delay)
    }

    private fun polishTreeSafely(root: View) {
        try { polishTree(root) } catch (_: Throwable) { /* visual polish only: never break a screen */ }
    }

    fun polishTree(root: View) {
        if (!ClayMode.active()) return
        walk(root, false)
    }

    // ---- dialogs and sheets ---------------------------------------------------------------------------------------------

    /** A dialog becomes one big piece of raised clay floating over a softly dimmed screen. */
    fun styleDialog(dialog: android.app.Dialog, radiusDp: Float = 28f) {
        val window = dialog.window ?: return
        if (!ClayMode.active()) return
        val palette = ClayMode.palette() ?: return
        if (dialog is com.google.android.material.bottomsheet.BottomSheetDialog) {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { styleSheet(it, dialog.context) }
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(if (palette.isLight) 0.22f else 0.55f)
            attachWindow(window)
            return
        }
        val clay = ClayDrawable.of(dialog.context, ClayDrawable.Role.RAISED, radiusDp) ?: return
        val margin = (6 * dialog.context.resources.displayMetrics.density).toInt()
        window.setBackgroundDrawable(InsetDrawable(clay, margin))
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(if (palette.isLight) 0.22f else 0.55f)
        attachWindow(window)
    }

    /** A bottom sheet becomes clay that rises from the bottom edge: only its top corners show. */
    fun styleSheet(sheet: View, context: Context, radiusDp: Float = 30f) {
        if (!ClayMode.active()) return
        val clay = ClayDrawable.of(context, ClayDrawable.Role.RAISED, radiusDp, bleedBottom = true) ?: return
        sheet.background = clay
        sheet.elevation = 0f
        sheet.setTag(DONE, clay)
    }

    // ---- the walk ---------------------------------------------------------------------------------------------------------

    private fun walk(v: View, insideRaised: Boolean) {
        if (v is ClayBackdropView) return
        var nested = insideRaised
        if (v.getTag(LiquidTouch.SKIP_TAG_KEY) != true && v.visibility == View.VISIBLE && v.width > 0 && v.height > 0) {
            val bg = v.background
            val unchanged = v.getTag(DONE) === (bg ?: NO_BACKGROUND) || (v is CardView && v.getTag(BACKDROP) != null)
            if (!unchanged) {
                try {
                    val role = polish(v, insideRaised)
                    if (role == ClayDrawable.Role.RAISED) v.setTag(RAISED_TAG, true)
                } catch (_: Throwable) { /* leave this view as it was */ }
                v.setTag(DONE, v.background ?: NO_BACKGROUND)
            }
            if (v.getTag(RAISED_TAG) == true) nested = true
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), nested)
    }

    private class Shape(val color: Int, val alpha: Int, val oval: Boolean, val radius: Float)

    /** Reads the colour, alpha and corner radius of a shape background (also through ripples, layers and insets). */
    private fun inspect(d: Drawable?, depth: Int = 0): Shape? {
        if (d == null || depth > 4) return null
        return when (d) {
            is ClayDrawable -> null
            is GradientDrawable -> {
                val fill = d.color?.defaultColor ?: d.colors?.firstOrNull() ?: return null
                val radii = d.cornerRadii
                val r = if (radii != null && radii.isNotEmpty()) (radii.maxOrNull() ?: d.cornerRadius) else d.cornerRadius
                Shape(fill or 0xFF000000.toInt(), Color.alpha(fill), d.shape == GradientDrawable.OVAL, r)
            }
            is RippleDrawable -> {
                for (i in 0 until d.numberOfLayers) {
                    if (d.getId(i) == android.R.id.mask) continue
                    inspect(d.getDrawable(i), depth + 1)?.let { return it }
                }
                null
            }
            is LayerDrawable -> {
                var found: Shape? = null
                for (i in 0 until d.numberOfLayers) {
                    val s = inspect(d.getDrawable(i), depth + 1) ?: continue
                    if (s.alpha >= 0x40) { found = s; break }
                    if (found == null) found = s
                }
                found
            }
            is InsetDrawable -> inspect(d.drawable, depth + 1)
            is StateListDrawable -> inspect(d.current, depth + 1)
            else -> null
        }
    }

    private fun polish(v: View, nested: Boolean): ClayDrawable.Role? {
        val palette = ClayMode.palette() ?: return null
        if (v.id == com.google.android.material.R.id.design_bottom_sheet) {
            // The sheet's own behaviour paints a flat shape over what was set earlier, so the clay is put back.
            if (v.background !is ClayDrawable) styleSheet(v, v.context)
            return ClayDrawable.Role.RAISED
        }
        return when (v) {
            is TextInputLayout -> { field(v); ClayDrawable.Role.INSET }
            is CardView -> card(v, palette, nested)
            is Chip -> { chip(v, palette); ClayDrawable.Role.BUTTON }
            is MaterialButton -> button(v, palette)
            else -> generic(v, palette, nested)
        }
    }

    private fun density(v: View) = v.resources.displayMetrics.density

    /** Does [color] stand out from the neutral clay body (a coloured or bright fill that should stay coloured)? */
    private fun isTinted(color: Int, alpha: Int, palette: ClayMode.Palette): Boolean {
        if (alpha < 0xA0) return false
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        val colourful = hsl[1] > 0.28f && hsl[2] in 0.10f..0.92f
        val far = abs(ColorUtils.calculateLuminance(color) - ColorUtils.calculateLuminance(palette.bodyTop)) > 0.42
        return colourful || far
    }

    private fun generic(v: View, palette: ClayMode.Palette, nested: Boolean): ClayDrawable.Role? {
        val shape = inspect(v.background) ?: return null
        val d = density(v)
        val wDp = v.width / d
        val hDp = v.height / d
        val dm = v.resources.displayMetrics
        val small = wDp <= 76f && hDp <= 76f
        if (wDp < 20f || hDp < 20f) return null
        // Full-screen and nearly full-screen panels are backgrounds, not surfaces.
        if (v.width >= dm.widthPixels * 0.95f && v.height >= dm.heightPixels * 0.55f) return null
        if (v.height > dm.heightPixels * 0.8f) return null
        // A faint fill on something large is a scrim or overlay; on a small pod it is just a soft badge.
        if (shape.alpha < 0x30 && !small) return null
        if (shape.alpha == 0) return null
        if (!shape.oval && shape.radius <= 0f) return null

        val tinted = isTinted(shape.color, shape.alpha, palette)
        val isInput = v is EditText
        val role = when {
            isInput -> ClayDrawable.Role.INSET
            tinted -> ClayDrawable.Role.ACCENT
            small -> ClayDrawable.Role.BUTTON
            v is TextView -> if (hDp <= 72f) ClayDrawable.Role.BUTTON else ClayDrawable.Role.SOFT
            v.isClickable -> if (wDp >= 160f && hDp >= 52f) ClayDrawable.Role.SOFT else ClayDrawable.Role.BUTTON
            wDp >= 140f && hDp >= 72f -> if (nested) ClayDrawable.Role.SOFT else ClayDrawable.Role.RAISED
            else -> ClayDrawable.Role.SOFT
        }
        val radiusDp = when {
            shape.oval -> hDp / 2f
            else -> (shape.radius / d).coerceIn(10f, 30f).coerceAtMost(hDp / 2f)
        }
        val clay = ClayDrawable.of(v.context, role, radiusDp, if (tinted && !isInput) shape.color else 0) ?: return null
        v.background = clay
        flatten(v)
        return role
    }

    private fun flatten(v: View) {
        // Clay paints its own shadow: a system elevation shadow on top of it would double it.
        if (v.elevation > 0f) v.elevation = 0f
        v.stateListAnimator = null
        v.clipToOutline = false
    }

    // ---- cards ------------------------------------------------------------------------------------------------------------

    /** A card keeps its own clipping and content; a clay backdrop is slipped in behind its first child. */
    private fun card(c: CardView, palette: ClayMode.Palette, nested: Boolean): ClayDrawable.Role? {
        if (c.getTag(BACKDROP) != null) return null
        val fill = c.cardBackgroundColor?.defaultColor ?: Color.TRANSPARENT
        if (Color.alpha(fill) < 0x30) return null
        val d = density(c)
        val wDp = c.width / d
        val hDp = c.height / d
        val tinted = isTinted(fill or 0xFF000000.toInt(), Color.alpha(fill), palette)
        val role = when {
            tinted -> ClayDrawable.Role.ACCENT
            wDp <= 76f && hDp <= 76f -> ClayDrawable.Role.BUTTON
            nested || hDp < 72f -> ClayDrawable.Role.SOFT
            else -> ClayDrawable.Role.RAISED
        }
        val radiusDp = (c.radius / d).coerceIn(10f, 30f).coerceAtMost(hDp / 2f)
        val clay = ClayDrawable.of(c.context, role, radiusDp, if (tinted) fill or 0xFF000000.toInt() else 0) ?: return null
        c.setCardBackgroundColor(Color.TRANSPARENT)
        c.cardElevation = 0f
        c.maxCardElevation = 0f
        if (c is MaterialCardView) c.strokeWidth = 0
        val backdrop = ClayBackdropView(c.context)
        backdrop.background = clay
        c.setTag(BACKDROP, true)
        backdrop.setTag(BACKDROP, true)
        backdrop.setTag(LiquidTouch.SKIP_TAG_KEY, true)
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        // A card's content padding shrinks what "match parent" means; the backdrop reaches back out to the card's edges.
        lp.setMargins(-c.paddingLeft, -c.paddingTop, -c.paddingRight, -c.paddingBottom)
        c.addView(backdrop, 0, lp)
        return role
    }

    /** The clay behind a card's content. It never takes touches, focus or accessibility attention. */
    private class ClayBackdropView(context: Context) : View(context) {
        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    // ---- buttons, chips and fields ------------------------------------------------------------------------------------------

    private fun button(b: MaterialButton, palette: ClayMode.Palette): ClayDrawable.Role? {
        val tint = b.backgroundTintList
        val fill = tint?.defaultColor ?: Color.TRANSPARENT
        val outlined = b.strokeWidth > 0
        val filled = Color.alpha(fill) >= 0x80
        // Flat text buttons (dialog actions, "Cancel") stay flat; filled and outlined buttons become clay.
        if (!filled && !outlined) return null
        val d = density(b)
        val hDp = b.height / d
        val tinted = filled && isTinted(fill or 0xFF000000.toInt(), Color.alpha(fill), palette)
        val role = if (tinted) ClayDrawable.Role.ACCENT else ClayDrawable.Role.BUTTON
        val cornerDp = if (b.cornerRadius > 0) b.cornerRadius / d else hDp / 2f
        val clay = ClayDrawable.of(b.context, role, cornerDp.coerceIn(12f, hDp / 2f + 12f).coerceAtMost(hDp / 2f), if (tinted) fill or 0xFF000000.toInt() else 0) ?: return null
        // MaterialButton keeps its vertical insets inside its own background, so the clay keeps them too.
        b.background = InsetDrawable(clay, 0, b.insetTop, 0, b.insetBottom)
        b.stateListAnimator = null
        b.elevation = 0f
        return role
    }

    private fun chip(c: Chip, palette: ClayMode.Palette) {
        // A Chip owns its background, so its colours and edge are tuned to match the clay body instead.
        c.chipBackgroundColor = ColorStateList.valueOf(ColorUtils.blendARGB(palette.bodyTop, palette.bodyBottom, 0.5f))
        c.chipStrokeColor = ColorStateList.valueOf(palette.rim)
        c.chipStrokeWidth = c.resources.displayMetrics.density * 0.8f
        c.chipElevation = c.resources.displayMetrics.density * 3f
    }

    private fun field(t: TextInputLayout) {
        val et = t.editText ?: return
        val d = density(t)
        // The text field's own outline is replaced by one pressed-in clay well.
        t.boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_NONE
        val clay = ClayDrawable.of(t.context, ClayDrawable.Role.INSET, 16f) ?: return
        et.background = clay
        val padH = max(et.paddingStart, (14 * d).toInt())
        val padV = max(et.paddingTop, (14 * d).toInt())
        et.setPaddingRelative(padH, padV, max(et.paddingEnd, (14 * d).toInt()), max(et.paddingBottom, (14 * d).toInt()))
    }
}
