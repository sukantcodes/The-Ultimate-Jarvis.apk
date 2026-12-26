package com.jarvis.assistant.ui.premium

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * JARVIS premium popup.
 *
 * A floating 3D glass card with a rim light, a tilted entrance, an orbiting 3D orb badge,
 * gradient-filled display type, raised "keycap" buttons that press down, and tactile option rows.
 * Colours come from the active JARVIS theme accents so the popup always matches the app.
 *
 * Use the builder ([create]) for custom content, or the one-line helpers [confirm], [info],
 * [choice] and [input].
 */
internal class PremiumDialog private constructor(private val ctx: Context) {

    val palette = PremiumPalette.from(ctx)

    private var eyebrowText: String? = null
    private var titleText: CharSequence = ""
    private var messageText: CharSequence? = null
    private var danger = false
    private val bodyViews = ArrayList<View>()
    private var positiveLabel: String? = null
    private var positiveAction: (() -> Boolean)? = null
    private var negativeLabel: String? = null
    private var negativeAction: (() -> Unit)? = null
    private var focusView: View? = null
    private var dismissedAction: (() -> Unit)? = null

    private var dialog: Dialog? = null
    private var card: View? = null
    private var orb: View? = null
    private var eyebrowViewRef: TextView? = null
    private var titleViewRef: TextView? = null
    private var messageViewRef: TextView? = null
    private var bodyContainerRef: LinearLayout? = null
    private var buttonsRowRef: LinearLayout? = null
    private var closing = false
    private var dragToDismissEnabled = false
    private var dragDismissActive = false
    private var onDragDismissAction: (() -> Unit)? = null

    fun eyebrow(text: String) = apply { eyebrowText = text }
    fun title(text: CharSequence) = apply { titleText = text }
    fun message(text: CharSequence?) = apply { messageText = text }
    fun destructive(value: Boolean = true) = apply { danger = value }
    fun add(view: View) = apply { bodyViews.add(view) }
    fun focus(view: View) = apply { focusView = view }
    fun enableDragToDismiss(enabled: Boolean = true, onDragDismiss: (() -> Unit)? = null) = apply {
        dragToDismissEnabled = enabled
        dragDismissActive = enabled
        onDragDismissAction = onDragDismiss
    }
    fun setDragActive(active: Boolean) { dragDismissActive = active && dragToDismissEnabled }

    /** Called once when the popup is gone for any reason (button, tap outside, back). */
    fun onDismissed(action: () -> Unit) = apply { dismissedAction = action }

    /** [action] returns true to close the popup, false to keep it open (for example failed validation). */
    fun positive(label: String, action: () -> Boolean = { true }) = apply {
        positiveLabel = label
        positiveAction = action
    }

    fun negative(label: String = "Cancel", action: (() -> Unit)? = null) = apply {
        negativeLabel = label
        negativeAction = action
    }

    /** Fires a tactile confirmation or error haptic when supported on the device. */
    fun hapticConfirm() {
        val v = card ?: return
        if (Build.VERSION.SDK_INT >= 30) {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
        } else {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
        }
    }

    fun hapticReject() {
        val v = card ?: return
        if (Build.VERSION.SDK_INT >= 30) {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.REJECT)
        } else {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        }
    }

    /** Morphs content inside the existing dialog card (160ms fade) instead of stacking a new dialog. */
    fun morphContent(
        eyebrow: String? = eyebrowText,
        title: CharSequence = titleText,
        message: CharSequence? = null,
        body: View? = null,
        destructive: Boolean = false,
        negLabel: String? = null,
        negAction: (() -> Unit)? = null,
        posLabel: String? = null,
        posAction: (() -> Boolean)? = null
    ) {
        val c = card ?: return
        val animOn = com.jarvis.assistant.ui.chat.GlassMotion.animationsOn(c)
        val swapBlock = {
            eyebrowText = eyebrow
            titleText = title
            messageText = message
            danger = destructive
            val a1 = if (danger) PremiumPalette.DANGER_1 else palette.accent1
            val a2 = if (danger) PremiumPalette.DANGER_2 else palette.accent2
            eyebrowViewRef?.apply {
                text = eyebrow.orEmpty().uppercase()
                visibility = if (eyebrow.isNullOrBlank()) View.GONE else View.VISIBLE
                setTextColor(DialogInk.accent(ctx, a1, 0.25f))
            }
            titleViewRef?.apply {
                text = title
                gradientText(this, intArrayOf(DialogInk.primary(ctx), DialogInk.accent(ctx, a1, 0.55f), DialogInk.accent(ctx, a2, 0.45f)))
            }
            messageViewRef?.apply {
                text = message.orEmpty()
                visibility = if (message.isNullOrBlank()) View.GONE else View.VISIBLE
            }
            bodyContainerRef?.let { container ->
                container.removeAllViews()
                if (body != null) {
                    container.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    container.visibility = View.VISIBLE
                } else {
                    container.visibility = View.GONE
                }
            }
            buttonsRowRef?.let { row ->
                row.removeAllViews()
                populateButtons(row, negLabel, negAction, posLabel, posAction, a1, a2)
                row.visibility = if (row.childCount > 0) View.VISIBLE else View.GONE
            }
            if (destructive) shake(c)
            titleViewRef?.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED)
        }
        if (!animOn) {
            swapBlock()
            return
        }
        val targets = listOfNotNull<View>(bodyContainerRef, buttonsRowRef, messageViewRef, titleViewRef)
        targets.forEach { it.animate().alpha(0f).setDuration(110L).start() }
        c.postDelayed({
            if (closing || dialog?.isShowing != true) return@postDelayed
            swapBlock()
            targets.forEach { v ->
                v.alpha = 0f
                v.animate().alpha(1f).setDuration(160L).setInterpolator(DecelerateInterpolator()).start()
            }
        }, 110L)
    }

    fun dismiss() {
        val d = dialog ?: return
        val c = card
        if (closing || !d.isShowing) return
        closing = true
        if (c == null || !com.jarvis.assistant.ui.chat.GlassMotion.animationsOn(c)) {
            d.dismiss()
            return
        }
        orb?.animate()?.alpha(0f)?.scaleX(0.6f)?.scaleY(0.6f)?.setDuration(140L)?.start()
        c.animate()
            .alpha(0f).scaleX(0.96f).scaleY(0.96f)
            .translationY(ctx.dp(12f))
            .setDuration(180L)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction { if (d.isShowing) d.dismiss() }
            .start()
    }

    /** Back swipe on a dialog: it shrinks and fades with the finger, springs back if cancelled, closes when released. */
    @androidx.annotation.RequiresApi(34)
    private fun registerPredictiveBack(d: Dialog, target: View) {
        val ease = android.view.animation.PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
        val callback = object : android.window.OnBackAnimationCallback {
            override fun onBackStarted(backEvent: android.window.BackEvent) {
                target.animate().cancel()
                target.pivotX = target.width / 2f
                target.pivotY = target.height / 2f
            }

            override fun onBackProgressed(backEvent: android.window.BackEvent) {
                val p = ease.getInterpolation(backEvent.progress)
                target.scaleX = 1f - 0.10f * p
                target.scaleY = 1f - 0.10f * p
                target.alpha = 1f - 0.30f * p
            }

            override fun onBackCancelled() {
                target.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(320L).setInterpolator(ease).start()
            }

            override fun onBackInvoked() {
                dismiss()
            }
        }
        d.onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
    }

    private fun populateButtons(
        buttons: LinearLayout,
        negLabel: String?,
        negAction: (() -> Unit)?,
        posLabel: String?,
        posAction: (() -> Boolean)?,
        a1: Int,
        a2: Int
    ) {
        val stack = com.jarvis.assistant.updates.UpdatesLayoutRules.shouldStackPopupButtons(
            ctx.resources.configuration.screenWidthDp,
            ctx.resources.configuration.fontScale
        )
        buttons.orientation = if (stack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        buttons.gravity = Gravity.CENTER

        val makePos = { label: String ->
            keycapButton(ctx, label, primary = true, a1 = a1, a2 = a2).apply {
                setOnClickListener {
                    val close = posAction?.invoke() ?: true
                    if (close) dismiss() else if (!danger) Unit else card?.let(::shake)
                }
            }
        }
        val makeNeg = { label: String ->
            keycapButton(ctx, label, primary = false, a1 = a1, a2 = a2).apply {
                setOnClickListener {
                    negAction?.invoke()
                    dismiss()
                }
            }
        }
        if (stack) {
            posLabel?.let { text ->
                buttons.addView(makePos(text), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(52f).toInt()))
            }
            negLabel?.let { text ->
                buttons.addView(makeNeg(text), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(48f).toInt()).apply {
                    if (posLabel != null) topMargin = ctx.dp(8f).toInt()
                })
            }
        } else {
            negLabel?.let { text ->
                buttons.addView(makeNeg(text), LinearLayout.LayoutParams(0, ctx.dp(52f).toInt(), 1f).apply {
                    if (posLabel != null) marginEnd = ctx.dp(6f).toInt()
                })
            }
            posLabel?.let { text ->
                buttons.addView(makePos(text), LinearLayout.LayoutParams(0, ctx.dp(52f).toInt(), 1.25f).apply {
                    if (negLabel != null) marginStart = ctx.dp(6f).toInt()
                })
            }
        }
    }

    private fun attachDragToDismiss(cardView: View, orbView: View, d: Dialog) {
        var downY = 0f
        var downTime = 0L
        var dragging = false
        val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
        val density = ctx.resources.displayMetrics.density
        val dismissDistPx = com.jarvis.assistant.updates.UpdatesLayoutRules.DRAG_DISMISS_DISTANCE_DP * density
        cardView.setOnTouchListener { _, event ->
            if (!dragDismissActive || closing) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    downTime = event.eventTime
                    dragging = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    if (!dragging && dy > slop) dragging = true
                    if (dragging && dy >= 0f) {
                        cardView.translationY = dy
                        orbView.translationY = dy
                        val frac = (dy / (dismissDistPx * 2f)).coerceIn(0f, 1f)
                        d.window?.setDimAmount((0.48f - 0.30f * frac).coerceIn(0.12f, 0.48f))
                        true
                    } else false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragging) return@setOnTouchListener false
                    dragging = false
                    val dy = (event.rawY - downY).coerceAtLeast(0f)
                    val dtSec = ((event.eventTime - downTime).coerceAtLeast(16L)) / 1000f
                    val velDpPerSec = (dy / density) / dtSec
                    if (dy >= dismissDistPx || velDpPerSec >= com.jarvis.assistant.updates.UpdatesLayoutRules.DRAG_DISMISS_VELOCITY_DP_S) {
                        onDragDismissAction?.invoke()
                        dismiss()
                    } else {
                        cardView.animate().translationY(0f).setDuration(320L).setInterpolator(DecelerateInterpolator()).start()
                        orbView.animate().translationY(0f).setDuration(320L).setInterpolator(DecelerateInterpolator()).start()
                        d.window?.setDimAmount(0.48f)
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun show(): PremiumDialog {
        val a1 = if (danger) PremiumPalette.DANGER_1 else palette.accent1
        val a2 = if (danger) PremiumPalette.DANGER_2 else palette.accent2
        val screenHeightDp = ctx.resources.configuration.screenHeightDp
        val screenWidthDp = ctx.resources.configuration.screenWidthDp
        val isLandscape = screenHeightDp in 1..480

        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        d.setCanceledOnTouchOutside(true)
        dialog = d
        d.setOnDismissListener { dismissedAction?.invoke() }

        val badgeSize = ctx.dp(com.jarvis.assistant.updates.UpdatesLayoutRules.popupOrbSizeDp(screenHeightDp).toFloat()).toInt()
        val overhang = badgeSize / 2

        val root = FrameLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
        }

        val cardView = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ctx.dp(20f).toInt(), overhang + ctx.dp(8f).toInt(), ctx.dp(20f).toInt(), ctx.dp(20f).toInt())
            elevation = ctx.dp(18f)
            clipChildren = false
            cameraDistance = ctx.dp(9000f)
            if (Build.VERSION.SDK_INT >= 28) {
                outlineAmbientShadowColor = Color.argb(190, Color.red(a1), Color.green(a1), Color.blue(a1))
                outlineSpotShadowColor = Color.argb(190, Color.red(a2), Color.green(a2), Color.blue(a2))
            }
        }
        card = cardView
        com.jarvis.assistant.ui.glass.LiquidGlass.apply(cardView, 28f, a2, elevationDp = 8f)
        val glassBody = cardView.background
        val scrim = GradientDrawable().apply {
            setColor(DialogInk.scrim(ctx))
            cornerRadius = ctx.dp(28f)
        }
        cardView.background = LayerDrawable(arrayOf(scrim, glassBody))

        val cardW = ctx.dp(com.jarvis.assistant.updates.UpdatesLayoutRules.popupCardWidthDp(screenWidthDp).toFloat()).toInt()
        root.addView(
            cardView,
            FrameLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = overhang; bottomMargin = ctx.dp(8f).toInt() }
        )

        val orbView = PremiumOrbView(ctx, a1, a2, palette.accent3)
        orb = orbView
        root.addView(
            orbView,
            FrameLayout.LayoutParams(badgeSize, badgeSize, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        )

        val eyeView = label(ctx, eyebrowText.orEmpty().uppercase(), 11f, DialogInk.accent(ctx, a1, 0.25f), "sans-serif-medium", 0.14f).apply {
            visibility = if (eyebrowText.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        eyebrowViewRef = eyeView
        cardView.addView(eyeView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val titleView = label(
            ctx,
            titleText.toString(),
            com.jarvis.assistant.updates.UpdatesLayoutRules.popupTitleSp(screenHeightDp),
            DialogInk.primary(ctx),
            "sans-serif-black",
            0.01f
        ).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, ctx.dp(4f).toInt(), 0, 0)
        }
        titleViewRef = titleView
        gradientText(titleView, intArrayOf(DialogInk.primary(ctx), DialogInk.accent(ctx, a1, 0.55f), DialogInk.accent(ctx, a2, 0.45f)))
        cardView.addView(titleView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val msgView = TextView(ctx).apply {
            text = messageText.orEmpty()
            gravity = Gravity.CENTER
            setTextColor(DialogInk.muted(ctx))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = com.jarvis.assistant.util.JarvisFonts.regular
            setLineSpacing(ctx.dp(2f), 1.25f)
            setPadding(0, ctx.dp(8f).toInt(), 0, 0)
            visibility = if (messageText.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        messageViewRef = msgView
        cardView.addView(msgView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (bodyViews.isEmpty()) View.GONE else View.VISIBLE
        }
        for (v in bodyViews) {
            body.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        bodyContainerRef = body
        cardView.addView(
            scrollOf(ctx, body, if (isLandscape) 0.40f else 0.54f),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = ctx.dp(16f).toInt() }
        )

        val buttons = LinearLayout(ctx)
        buttonsRowRef = buttons
        populateButtons(buttons, negativeLabel, negativeAction, positiveLabel, positiveAction, a1, a2)
        if (buttons.childCount > 0) {
            cardView.addView(
                buttons,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = ctx.dp(20f).toInt() }
            )
        }

        if (dragToDismissEnabled) attachDragToDismiss(cardView, orbView, d)

        d.setContentView(root)
        if (Build.VERSION.SDK_INT >= 34) {
            d.setOnShowListener {
                registerPredictiveBack(d, cardView)
                titleView.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED)
            }
        }
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.CENTER)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.48f)
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            val isLowRam = runCatching {
                (ctx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
            }.getOrDefault(false)
            if (Build.VERSION.SDK_INT >= 31 && !isLowRam) {
                try {
                    w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    val attrs = w.attributes
                    attrs.blurBehindRadius = ctx.dp(22f).toInt()
                    w.attributes = attrs
                } catch (_: Throwable) {
                }
            }
        }

        val animateEntrance = ValueAnimator.areAnimatorsEnabled() && com.jarvis.assistant.ui.chat.GlassMotion.animationsOn(cardView)
        if (!animateEntrance) {
            d.show()
            return this
        }

        cardView.alpha = 0f
        cardView.scaleX = 0.92f
        cardView.scaleY = 0.92f
        cardView.rotationX = 8f
        cardView.translationY = ctx.dp(24f)
        orbView.alpha = 0f
        orbView.scaleX = 0f
        orbView.scaleY = 0f
        for (i in 0 until body.childCount) {
            body.getChildAt(i).apply { alpha = 0f; translationY = ctx.dp(12f) }
        }
        buttons.alpha = 0f
        buttons.translationY = ctx.dp(12f)

        d.show()
        cardView.post {
            val ease = android.view.animation.PathInterpolator(0.16f, 1f, 0.3f, 1f)
            cardView.animate()
                .alpha(1f).scaleX(1f).scaleY(1f).rotationX(0f).translationY(0f)
                .setDuration(380L).setInterpolator(ease).start()
            orbView.animate()
                .alpha(1f).scaleX(1f).scaleY(1f)
                .setStartDelay(120L).setDuration(440L).setInterpolator(OvershootInterpolator(1.4f)).start()
            for (i in 0 until body.childCount) {
                body.getChildAt(i).animate()
                    .alpha(1f).translationY(0f)
                    .setStartDelay(140L + 40L * i).setDuration(280L)
                    .setInterpolator(DecelerateInterpolator()).start()
            }
            buttons.animate()
                .alpha(1f).translationY(0f)
                .setStartDelay(180L + 40L * body.childCount).setDuration(280L)
                .setInterpolator(DecelerateInterpolator()).start()
        }

        focusView?.let { f ->
            f.requestFocus()
            d.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            )
        }
        return this
    }

    private fun shake(view: View) {
        view.animate().cancel()
        val amp = ctx.dp(9f)
        view.animate().translationX(amp).setDuration(55L).withEndAction {
            view.animate().translationX(-amp).setDuration(80L).withEndAction {
                view.animate().translationX(0f).setDuration(70L)
                    .setInterpolator(OvershootInterpolator(2f)).start()
            }.start()
        }.start()
    }

    companion object {
        fun create(ctx: Context) = PremiumDialog(ctx)

        /** Yes / no popup. Pass [destructive] for irreversible actions (red palette). */
        fun confirm(
            ctx: Context,
            eyebrow: String,
            title: String,
            message: String,
            confirmLabel: String,
            destructive: Boolean = false,
            onConfirm: () -> Unit
        ) {
            create(ctx).eyebrow(eyebrow).title(title).message(message).destructive(destructive)
                .negative("Cancel")
                .positive(confirmLabel) { onConfirm(); true }
                .show()
        }

        /** Read-only popup with one close button. */
        fun info(ctx: Context, eyebrow: String, title: String, message: CharSequence, closeLabel: String = "Close") {
            val d = create(ctx).eyebrow(eyebrow).title(title)
            val text = TextView(ctx).apply {
                this.text = message
                setTextColor(DialogInk.body)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = com.jarvis.assistant.util.JarvisFonts.regular
                setLineSpacing(ctx.dp(3f), 1f)
                setPadding(ctx.dp(14f).toInt(), ctx.dp(12f).toInt(), ctx.dp(14f).toInt(), ctx.dp(12f).toInt())
                background = fieldBackground(ctx, d.palette.accent1, focused = false)
            }
            d.add(text).positive(closeLabel).show()
        }

        /**
         * Single choice list. With [instant] a tap picks and closes at once; otherwise the user
         * confirms with [confirmLabel].
         */
        fun choice(
            ctx: Context,
            eyebrow: String,
            title: String,
            message: String? = null,
            items: List<CharSequence>,
            selected: Int,
            instant: Boolean,
            confirmLabel: String = "Save",
            onPick: (Int) -> Unit
        ) {
            val d = create(ctx).eyebrow(eyebrow).title(title).message(message)
            val list = PremiumOptionList(ctx, d.palette, items, selected) { index ->
                if (instant) {
                    onPick(index)
                    d.dismiss()
                }
            }
            d.add(list.view).negative("Cancel")
            if (!instant) d.positive(confirmLabel) { onPick(list.selectedIndex); true }
            d.show()
        }

        /**
         * Text entry with a live gradient preview of what is being typed, shown in a display
         * font like the name card.
         */
        fun input(
            ctx: Context,
            eyebrow: String,
            title: String,
            message: String?,
            initial: String,
            hint: String,
            onSave: (String) -> Unit
        ) {
            val d = create(ctx).eyebrow(eyebrow).title(title).message(message)
            val a1 = d.palette.accent1
            val a2 = d.palette.accent2

            val preview = TextView(ctx).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                typeface = Typeface.create("sans-serif-black", Typeface.ITALIC)
                letterSpacing = 0.02f
                setPadding(0, ctx.dp(4f).toInt(), 0, ctx.dp(12f).toInt())
            }
            val field = styledField(ctx, a1, hint, initial, password = false, capitalize = true)

            fun refresh() {
                val typed = field.text.toString().trim()
                val shown = if (typed.isEmpty()) hint.uppercase() else typed
                preview.text = shown
                preview.setTextSize(
                    TypedValue.COMPLEX_UNIT_SP,
                    when {
                        shown.length <= 10 -> 36f
                        shown.length <= 16 -> 30f
                        else -> 24f
                    }
                )
                preview.alpha = if (typed.isEmpty()) 0.4f else 1f
                val w = preview.paint.measureText(shown)
                val viewW = if (preview.width > 0) preview.width.toFloat()
                else (minOf(ctx.resources.displayMetrics.widthPixels - ctx.dp(36f), ctx.dp(420f)) - ctx.dp(44f))
                val startX = ((viewW - w) / 2f).coerceAtLeast(0f)
                preview.paint.shader = LinearGradient(
                    startX, 0f, startX + w, 0f,
                    intArrayOf(DialogInk.primary, DialogInk.accent(a1, 0.5f), DialogInk.accent(a2, 0.4f)),
                    null, Shader.TileMode.CLAMP
                )
                preview.invalidate()
            }
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = refresh()
            })
            var lastWidth = -1
            preview.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v.width != lastWidth) {
                    lastWidth = v.width
                    refresh()
                }
            }
            refresh()

            d.add(preview).add(field).focus(field).negative("Cancel")
                .positive("Save") {
                    val value = field.text.toString().trim()
                    if (value.isBlank()) false else { onSave(value); true }
                }
                .show()
            field.setSelection(field.text.length)
        }

        // ---- reusable pieces for custom popups --------------------------------------------------

        fun fieldLabel(ctx: Context, text: String, accent: Int): View =
            label(ctx, text.uppercase(), 10.5f, brighten(accent, 0.2f), "sans-serif-medium", 0.2f).apply {
                gravity = Gravity.START
                setPadding(ctx.dp(4f).toInt(), ctx.dp(14f).toInt(), 0, ctx.dp(6f).toInt())
            }

        fun styledField(ctx: Context, accent: Int, hint: String, initial: String, password: Boolean, capitalize: Boolean = false): EditText =
            EditText(ctx).apply {
                setText(initial)
                this.hint = hint
                setHintTextColor(DialogInk.hint)
                setTextColor(DialogInk.primary)
                highlightColor = Color.argb(110, Color.red(accent), Color.green(accent), Color.blue(accent))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                typeface = com.jarvis.assistant.util.JarvisFonts.medium
                letterSpacing = 0.03f
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setSingleLine()
                inputType = if (password) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                } else if (capitalize) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                } else {
                    InputType.TYPE_CLASS_TEXT
                }
                includeFontPadding = false
                setPadding(ctx.dp(18f).toInt(), ctx.dp(14f).toInt(), ctx.dp(18f).toInt(), ctx.dp(14f).toInt())
                minHeight = ctx.dp(56f).toInt()
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), fieldBackground(ctx, accent, focused = true))
                    addState(intArrayOf(), fieldBackground(ctx, accent, focused = false))
                }
            }

        fun checkRow(ctx: Context, palette: PremiumPalette, text: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
            var state = checked
            val box = View(ctx)
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dp(16f).toInt(), ctx.dp(12f).toInt(), ctx.dp(16f).toInt(), ctx.dp(15f).toInt())
                isClickable = true
                isFocusable = true
            }
            val label = TextView(ctx).apply {
                this.text = text
                setTextColor(DialogInk.body)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                typeface = com.jarvis.assistant.util.JarvisFonts.medium
                setPadding(ctx.dp(14f).toInt(), 0, 0, 0)
            }
            fun paint() {
                box.background = checkBoxDrawable(ctx, palette, state)
                row.background = rowDrawable(ctx, palette, selected = false)
            }
            row.addView(box, LinearLayout.LayoutParams(ctx.dp(24f).toInt(), ctx.dp(24f).toInt()))
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.setOnClickListener {
                state = !state
                paint()
                onChange(state)
            }
            pressable(row)
            paint()
            return row
        }

        fun spacer(ctx: Context, heightDp: Float): View =
            View(ctx).apply { minimumHeight = ctx.dp(heightDp).toInt() }

        fun scrollOf(ctx: Context, content: View, maxFraction: Float): View {
            val maxPx = (ctx.resources.displayMetrics.heightPixels * maxFraction).toInt()
            return MaxHeightScrollView(ctx, maxPx).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
    }
}

// =================================================================================================
// Option list
// =================================================================================================

/** Tactile single-choice list: raised rows, the chosen one glows in the accent gradient. */
internal class PremiumOptionList(
    private val ctx: Context,
    private val palette: PremiumPalette,
    private val labels: List<CharSequence>,
    selected: Int,
    private val onChange: (Int) -> Unit
) {
    var selectedIndex: Int = selected.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
        private set

    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val rows = ArrayList<LinearLayout>()
    private val dots = ArrayList<View>()
    private val texts = ArrayList<TextView>()

    val view: View

    init {
        for ((i, text) in labels.withIndex()) {
            val dot = View(ctx)
            val tv = TextView(ctx).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setPadding(ctx.dp(14f).toInt(), 0, 0, 0)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dp(16f).toInt(), 0, ctx.dp(16f).toInt(), ctx.dp(3f).toInt())
                isClickable = true
                isFocusable = true
                setOnClickListener { select(i, fromUser = true) }
            }
            row.addView(dot, LinearLayout.LayoutParams(ctx.dp(22f).toInt(), ctx.dp(22f).toInt()))
            row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            pressable(row)
            column.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(54f).toInt())
                    .apply { if (i > 0) topMargin = ctx.dp(8f).toInt() }
            )
            rows.add(row)
            dots.add(dot)
            texts.add(tv)
        }
        paintAll()
        view = column
    }

    fun select(index: Int, fromUser: Boolean = false) {
        if (index !in labels.indices) return
        selectedIndex = index
        paintAll()
        if (fromUser) onChange(index)
    }

    private fun paintAll() {
        for (i in rows.indices) {
            val on = i == selectedIndex
            rows[i].background = rowDrawable(ctx, palette, on)
            dots[i].background = radioDrawable(ctx, on)
            texts[i].setTextColor(if (on) DialogInk.primary else DialogInk.option)
            texts[i].typeface = if (on) com.jarvis.assistant.util.JarvisFonts.bold else com.jarvis.assistant.util.JarvisFonts.medium
        }
    }
}

// =================================================================================================
// Palette
// =================================================================================================

internal class PremiumPalette private constructor(val accent1: Int, val accent2: Int, val accent3: Int) {
    companion object {
        val DANGER_1: Int = Color.rgb(255, 99, 120)
        val DANGER_2: Int = Color.rgb(222, 48, 104)

        fun from(ctx: Context): PremiumPalette = PremiumPalette(
            readable(themeColor(ctx, R.attr.themeAccent1, Color.rgb(64, 190, 255))),
            readable(themeColor(ctx, R.attr.themeAccent2, Color.rgb(150, 112, 255))),
            readable(themeColor(ctx, R.attr.themeAccent3, Color.rgb(36, 214, 196)))
        )

        /** Accents that are too dark vanish on the dark glass, so lift them. */
        private fun readable(color: Int): Int =
            if (ColorUtils.calculateLuminance(color) < 0.22) blend(color, Color.WHITE, 0.42f) else color
    }
}

// =================================================================================================
// Orbiting 3D badge
// =================================================================================================

/** A glossy sphere with a tilted orbit ring and a travelling spark; floats above the card. */
private class PremiumOrbView(ctx: Context, private val c1: Int, private val c2: Int, private val c3: Int) : View(ctx) {
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sphere = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spec = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringRect = RectF()
    private val specRect = RectF()
    private var phase = 0f
    private var animator: ValueAnimator? = null
    private var cx = 0f
    private var cy = 0f
    private var r = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cx = w / 2f
        cy = h / 2f
        r = min(w, h) * 0.27f
        glow.shader = RadialGradient(
            cx, cy, r * 2.3f,
            intArrayOf(Color.argb(150, Color.red(c1), Color.green(c1), Color.blue(c1)), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        sphere.shader = RadialGradient(
            cx - r * 0.38f, cy - r * 0.45f, r * 1.7f,
            intArrayOf(Color.WHITE, blend(c1, Color.WHITE, 0.25f), c1, c2, blend(c2, Color.BLACK, 0.7f)),
            floatArrayOf(0f, 0.16f, 0.45f, 0.78f, 1f), Shader.TileMode.CLAMP
        )
        spec.color = Color.argb(185, 255, 255, 255)
        ring.strokeWidth = ctxDp(1.6f)
        specRect.set(cx - r * 0.62f, cy - r * 0.74f, cx - r * 0.02f, cy - r * 0.34f)
        ringRect.set(cx - r * 1.75f, cy - r * 0.55f, cx + r * 1.75f, cy + r * 0.55f)
    }

    private fun ctxDp(v: Float) = v * resources.displayMetrics.density

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 5200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (r <= 0f) return
        val bob = sin(phase * 6.28318f) * ctxDp(2.2f)
        canvas.save()
        canvas.translate(0f, bob)
        canvas.drawCircle(cx, cy, r * 2.3f, glow)

        canvas.save()
        canvas.rotate(-22f, cx, cy)
        // Back half of the ring passes behind the sphere, front half in front: this is what reads as 3D.
        ring.color = Color.argb(70, Color.red(c3), Color.green(c3), Color.blue(c3))
        canvas.drawArc(ringRect, 180f, 180f, false, ring)
        canvas.restore()

        canvas.drawCircle(cx, cy, r, sphere)
        canvas.drawOval(specRect, spec)

        canvas.save()
        canvas.rotate(-22f, cx, cy)
        ring.color = Color.argb(215, Color.red(c3), Color.green(c3), Color.blue(c3))
        canvas.drawArc(ringRect, 0f, 180f, false, ring)
        val a = phase * 6.28318f
        val dx = cx + ringRect.width() / 2f * cos(a)
        val dy = cy + ringRect.height() / 2f * sin(a)
        val front = sin(a) > 0f
        dotPaint.color = Color.argb(if (front) 255 else 110, 255, 255, 255)
        canvas.drawCircle(dx, dy, ctxDp(if (front) 3.2f else 2.2f), dotPaint)
        canvas.restore()
        canvas.restore()
    }
}

// =================================================================================================
// Layout helper
// =================================================================================================

private class MaxHeightScrollView(ctx: Context, private val maxHeightPx: Int) : ScrollView(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(maxHeightPx, View.MeasureSpec.AT_MOST))
    }
}

// =================================================================================================
// Drawables and small helpers
// =================================================================================================

internal fun Context.dp(value: Float): Float = value * resources.displayMetrics.density

internal fun blend(from: Int, to: Int, amount: Float): Int = ColorUtils.blendARGB(from, to, amount.coerceIn(0f, 1f))

internal fun brighten(color: Int, amount: Float): Int = blend(color, Color.WHITE, amount)

private fun themeColor(ctx: Context, attr: Int, fallback: Int): Int {
    val value = TypedValue()
    if (!ctx.theme.resolveAttribute(attr, value, true)) return fallback
    return if (value.resourceId != 0) {
        try { ctx.getColor(value.resourceId) } catch (_: Exception) { fallback }
    } else value.data
}

private fun withAlpha(color: Int, alpha: Int): Int = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

private fun label(ctx: Context, text: String, sizeSp: Float, color: Int, family: String, tracking: Float): TextView =
    TextView(ctx).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        typeface = when {
            family.contains("black") || family.contains("bold") -> com.jarvis.assistant.util.JarvisFonts.bold
            family.contains("medium") -> com.jarvis.assistant.util.JarvisFonts.semibold
            else -> com.jarvis.assistant.util.JarvisFonts.regular
        }
        letterSpacing = tracking
        includeFontPadding = false
    }

/** Fills text with a horizontal gradient that follows the centred text, not the whole view width. */
private fun gradientText(tv: TextView, colors: IntArray) {
    fun paintGradient() {
        val w = tv.width.toFloat()
        if (w <= 0f) return
        val textW = tv.paint.measureText(tv.text.toString()).coerceAtMost(w)
        val start = (w - textW) / 2f
        tv.paint.shader = LinearGradient(start, 0f, start + textW, 0f, colors, null, Shader.TileMode.CLAMP)
        tv.invalidate()
    }
    tv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> paintGradient() }
}

/** Presses a view down like a physical key (scale 0.97 + 1.5dp + haptic) and springs back. */
private fun pressable(view: View) {
    val ctx = view.context
    val spring = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
    view.setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                if (com.jarvis.assistant.ui.chat.GlassMotion.animationsOn(v)) {
                    v.animate().translationY(ctx.dp(1.5f)).scaleX(0.97f).scaleY(0.97f)
                        .setDuration(80L).setInterpolator(DecelerateInterpolator()).start()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (com.jarvis.assistant.ui.chat.GlassMotion.animationsOn(v)) {
                    v.animate().translationY(0f).scaleX(1f).scaleY(1f)
                        .setDuration(260L).setInterpolator(spring).start()
                } else {
                    v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f
                }
            }
        }
        false
    }
}

private fun keycapButton(ctx: Context, text: String, primary: Boolean, a1: Int, a2: Int): TextView =
    TextView(ctx).apply {
        this.text = text.uppercase()
        gravity = Gravity.CENTER
        setTextColor(if (primary) com.jarvis.assistant.ui.chat.ChatThemeColors.onAccent(ctx, a1) else DialogInk.option(ctx))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        letterSpacing = 0.08f
        includeFontPadding = false
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setPadding(ctx.dp(12f).toInt(), ctx.dp(4f).toInt(), ctx.dp(12f).toInt(), ctx.dp(4f).toInt())
        isClickable = true
        isFocusable = true
        background = if (primary) {
            keycap(ctx, blend(a1, Color.BLACK, 0.10f), blend(a2, Color.BLACK, 0.30f), blend(a2, Color.BLACK, 0.68f), ctx.dp(16f), glossAlpha = 95)
        } else {
            keycap(ctx, ColorUtils.setAlphaComponent(DialogInk.primary(ctx), 26), ColorUtils.setAlphaComponent(DialogInk.primary(ctx), 10), ColorUtils.setAlphaComponent(Color.BLACK, 90), ctx.dp(16f), glossAlpha = 30)
        }
        pressable(this)
    }

/** A raised key: darker edge visible under a gradient face with a gloss highlight on top. */
private fun keycap(ctx: Context, top: Int, bottom: Int, edge: Int, radius: Float, glossAlpha: Int): Drawable {
    val edgeShape = GradientDrawable().apply { setColor(edge); cornerRadius = radius }
    val face = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply {
        cornerRadius = radius
        setStroke(ctx.dp(1f).toInt(), Color.argb(60, 255, 255, 255))
    }
    val gloss = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.argb(glossAlpha, 255, 255, 255), Color.TRANSPARENT)
    ).apply { cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f) }
    val layers = LayerDrawable(arrayOf(edgeShape, face, gloss))
    val lift = ctx.dp(4f).toInt()
    layers.setLayerInset(1, 0, 0, 0, lift)
    layers.setLayerInset(2, ctx.dp(1f).toInt(), ctx.dp(1f).toInt(), ctx.dp(1f).toInt(), lift)
    layers.setLayerGravity(2, Gravity.TOP)
    layers.setLayerHeight(2, ctx.dp(22f).toInt())
    return layers
}

private fun rowDrawable(ctx: Context, palette: PremiumPalette, selected: Boolean): Drawable {
    val radius = ctx.dp(16f)
    val lift = ctx.dp(3f).toInt()
    return if (selected) {
        val edge = GradientDrawable().apply { setColor(blend(palette.accent2, Color.BLACK, 0.62f)); cornerRadius = radius }
        val face = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(blend(palette.accent1, Color.BLACK, 0.12f), blend(palette.accent2, Color.BLACK, 0.26f))
        ).apply {
            cornerRadius = radius
            setStroke(ctx.dp(1.2f).toInt(), Color.argb(150, 255, 255, 255))
        }
        val gloss = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(80, 255, 255, 255), Color.TRANSPARENT)
        ).apply { cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f) }
        LayerDrawable(arrayOf(edge, face, gloss)).apply {
            setLayerInset(1, 0, 0, 0, lift)
            setLayerInset(2, ctx.dp(1f).toInt(), ctx.dp(1f).toInt(), ctx.dp(1f).toInt(), lift)
            setLayerGravity(2, Gravity.TOP)
            setLayerHeight(2, ctx.dp(20f).toInt())
        }
    } else {
        val edge = GradientDrawable().apply { setColor(Color.argb(110, 0, 0, 0)); cornerRadius = radius }
        val face = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(30, 255, 255, 255), Color.argb(10, 255, 255, 255))
        ).apply {
            cornerRadius = radius
            setStroke(ctx.dp(1f).toInt(), Color.argb(38, 255, 255, 255))
        }
        LayerDrawable(arrayOf(edge, face)).apply { setLayerInset(1, 0, 0, 0, lift) }
    }
}

private fun radioDrawable(ctx: Context, on: Boolean): Drawable {
    val ink = DialogInk.primary(ctx)
    val outer = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.TRANSPARENT)
        setStroke(ctx.dp(2f).toInt(), if (on) ink else ColorUtils.setAlphaComponent(ink, 110))
    }
    if (!on) return outer
    val inner = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(ink)
    }
    return LayerDrawable(arrayOf(outer, inner)).apply {
        val i = ctx.dp(5f).toInt()
        setLayerInset(1, i, i, i, i)
    }
}

private fun checkBoxDrawable(ctx: Context, palette: PremiumPalette, on: Boolean): Drawable {
    val ink = DialogInk.primary(ctx)
    val box = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        if (on) intArrayOf(palette.accent1, palette.accent2) else intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT)
    ).apply {
        cornerRadius = ctx.dp(8f)
        setStroke(ctx.dp(2f).toInt(), if (on) ink else ColorUtils.setAlphaComponent(ink, 110))
    }
    if (!on) return box
    val tick = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = ctx.dp(2f)
        setColor(com.jarvis.assistant.ui.chat.ChatThemeColors.onAccent(ctx, palette.accent1))
    }
    return LayerDrawable(arrayOf(box, tick)).apply {
        val i = ctx.dp(7f).toInt()
        setLayerInset(1, i, i, i, i)
    }
}

private fun fieldBackground(ctx: Context, accent: Int, focused: Boolean): Drawable =
    GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(
            ColorUtils.setAlphaComponent(DialogInk.primary(ctx), if (focused) 28 else 16),
            ColorUtils.setAlphaComponent(DialogInk.primary(ctx), if (focused) 12 else 6)
        )
    ).apply {
        cornerRadius = ctx.dp(16f)
        setStroke(
            ctx.dp(if (focused) 2f else 1f).toInt(),
            if (focused) withAlpha(brighten(accent, 0.1f), 235) else ColorUtils.setAlphaComponent(DialogInk.primary(ctx), 42)
        )
    }

/** Theme-backed ink tokens for glass dialogs (zero static RGB/hex colors). */
internal object DialogInk {
    private fun fallbackCtx(): Context = com.jarvis.assistant.JarvisApp.instance

    fun primary(ctx: Context): Int = com.jarvis.assistant.ui.chat.ChatThemeColors.textPrimary(ctx)
    fun body(ctx: Context): Int = com.jarvis.assistant.ui.chat.ChatThemeColors.textSecondary(ctx)
    fun muted(ctx: Context): Int = com.jarvis.assistant.ui.chat.ChatThemeColors.textMuted(ctx)
    fun option(ctx: Context): Int = com.jarvis.assistant.ui.chat.ChatThemeColors.textSecondary(ctx)
    fun hint(ctx: Context): Int = ColorUtils.setAlphaComponent(com.jarvis.assistant.ui.chat.ChatThemeColors.textMuted(ctx), 160)
    fun accent(ctx: Context, color: Int, amount: Float): Int =
        if (com.jarvis.assistant.ui.chat.ChatThemeColors.isLight(ctx)) blend(color, Color.BLACK, 0.35f) else brighten(color, amount)
    fun scrim(ctx: Context): Int =
        ColorUtils.setAlphaComponent(com.jarvis.assistant.ui.chat.ChatThemeColors.sheetCardFillColor(ctx), if (com.jarvis.assistant.ui.chat.ChatThemeColors.isLight(ctx)) 230 else 210)

    val primary: Int get() = primary(fallbackCtx())
    val body: Int get() = body(fallbackCtx())
    val muted: Int get() = muted(fallbackCtx())
    val option: Int get() = option(fallbackCtx())
    val hint: Int get() = hint(fallbackCtx())
    fun accent(color: Int, amount: Float): Int = accent(fallbackCtx(), color, amount)
    fun scrim(): Int = scrim(fallbackCtx())
}
