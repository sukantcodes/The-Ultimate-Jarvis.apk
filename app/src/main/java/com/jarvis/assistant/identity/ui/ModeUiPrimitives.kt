package com.jarvis.assistant.identity.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityRegistry
import com.jarvis.assistant.identity.AIIdentityState
import com.jarvis.assistant.identity.AIVoiceManager
import com.jarvis.assistant.identity.hud.HudMath
import com.jarvis.assistant.identity.hud.IdentityHudView
import com.jarvis.assistant.persona.PersonaMode
import com.jarvis.assistant.tts.model.VoiceEngineType
import com.jarvis.assistant.ui.ultron.PersonaSwitchAnimator
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlin.math.roundToInt

/**
 * Shared production UI primitives & bespoke vector card frames for the 8 custom Mode Activities.
 * Keeps every mode screen completely distinct in geometry and chrome while keeping zero code duplication
 * for isolated voice synthesis, haptics, spring physics, and staggered entrance choreography.
 */
object ModeUiPrimitives {

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).roundToInt()
    fun dpf(ctx: Context, v: Float): Float = v * ctx.resources.displayMetrics.density

    fun roundedCard(ctx: Context, fill: Int, stroke: Int, radiusDp: Float, strokeDp: Float = 1f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(ctx, radiusDp)
            setColor(fill)
            if (strokeDp > 0f) setStroke(dpf(ctx, strokeDp).toInt().coerceAtLeast(1), stroke)
        }

    /** Chamfered octagonal/angled tactical frame drawable (for ARES / VISION / EDITH). */
    class ChamferCardDrawable(
        private val fill: Int,
        private val stroke: Int,
        private val chamferPx: Float,
        private val strokePx: Float,
        private val cornerBracketsOnly: Boolean = false
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = fill }
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = strokePx; color = stroke }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val c = chamferPx.coerceAtMost(minOf(w, h) * 0.25f)
            val pad = strokePx * 0.5f
            path.reset()
            path.moveTo(pad + c, pad)
            path.lineTo(w - pad - c, pad)
            path.lineTo(w - pad, pad + c)
            path.lineTo(w - pad, h - pad - c)
            path.lineTo(w - pad - c, h - pad)
            path.lineTo(pad + c, h - pad)
            path.lineTo(pad, h - pad - c)
            path.lineTo(pad, pad + c)
            path.close()
            canvas.drawPath(path, fillPaint)
            if (cornerBracketsOnly) {
                val brk = c * 1.9f
                // Four crisp radar lock brackets
                canvas.drawLine(pad, pad, pad + brk, pad, edgePaint)
                canvas.drawLine(pad, pad, pad, pad + brk, edgePaint)
                canvas.drawLine(w - pad, pad, w - pad - brk, pad, edgePaint)
                canvas.drawLine(w - pad, pad, w - pad, pad + brk, edgePaint)
                canvas.drawLine(pad, h - pad, pad + brk, h - pad, edgePaint)
                canvas.drawLine(pad, h - pad, pad, h - pad - brk, edgePaint)
                canvas.drawLine(w - pad, h - pad, w - pad - brk, h - pad, edgePaint)
                canvas.drawLine(w - pad, h - pad, w - pad, h - pad - brk, edgePaint)
            } else {
                canvas.drawPath(path, edgePaint)
            }
        }
        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; edgePaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { fillPaint.colorFilter = cf; edgePaint.colorFilter = cf }
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** Industrial riveted bulkhead plate card drawable with 4 machined corner bolts (for K2). */
    class RivetCardDrawable(
        private val fill: Int,
        private val stroke: Int,
        private val boltColor: Int,
        private val radiusPx: Float,
        private val strokePx: Float,
        private val insetPx: Float
    ) : Drawable() {
        private val rect = RectF()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = fill }
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = strokePx; color = stroke }
        private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = boltColor }

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            rect.set(strokePx * 0.5f, strokePx * 0.5f, w - strokePx * 0.5f, h - strokePx * 0.5f)
            canvas.drawRoundRect(rect, radiusPx, radiusPx, fillPaint)
            canvas.drawRoundRect(rect, radiusPx, radiusPx, edgePaint)
            val br = strokePx * 1.9f
            canvas.drawCircle(insetPx, insetPx, br, boltPaint)
            canvas.drawCircle(w - insetPx, insetPx, br, boltPaint)
            canvas.drawCircle(insetPx, h - insetPx, br, boltPaint)
            canvas.drawCircle(w - insetPx, h - insetPx, br, boltPaint)
        }
        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; edgePaint.alpha = alpha; boltPaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { fillPaint.colorFilter = cf; edgePaint.colorFilter = cf; boltPaint.colorFilter = cf }
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    fun addRipple(ctx: Context, v: View, tint: Int, radiusDp: Float) {
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dpf(ctx, radiusDp) }
        v.foreground = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(tint, 56)), null, mask)
        v.isClickable = true
        v.isFocusable = true
    }

    fun springPress(v: View, scale: Float = 0.962f) {
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    view.animate().scaleX(scale).scaleY(scale).setDuration(80).setInterpolator(null).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(OvershootInterpolator(2.2f)).start()
            }
            false
        }
    }

    fun lift(ctx: Context, v: View, elevDp: Float, glowColor: Int) {
        v.elevation = dpf(ctx, elevDp)
        if (Build.VERSION.SDK_INT >= 28) {
            v.outlineSpotShadowColor = glowColor
            v.outlineAmbientShadowColor = glowColor
        }
    }

    fun staggerIn(views: List<View>, baseDelayMs: Long = 35L, stepMs: Long = 45L, offsetY: Float = 26f) {
        staggerIn3D(views, baseDelayMs, stepMs, offsetY, tiltDeg = 16f)
    }

    /**
     * Holographic 3D card-unfold entrance choreography: swings cards forward on the X axis
     * with real perspective cameraDistance and settles cleanly with spring-like deceleration.
     */
    fun staggerIn3D(
        views: List<View>,
        baseDelayMs: Long = 30L,
        stepMs: Long = 42L,
        offsetY: Float = 38f,
        tiltDeg: Float = 18f
    ) {
        views.forEachIndexed { idx, v ->
            val d = v.resources.displayMetrics.density
            v.cameraDistance = 16f * d * d
            v.alpha = 0f
            v.translationY = offsetY
            v.rotationX = tiltDeg
            v.scaleX = 0.92f
            v.scaleY = 0.92f
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .rotationX(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(baseDelayMs + idx * stepMs)
                .setDuration(480L)
                .setInterpolator(DecelerateInterpolator(2.1f))
                .start()
        }
    }

    /**
     * Shared lifecycle-safe hardware tilt sensor bus (prefers TYPE_GRAVITY, falls back to
     * low-pass filtered TYPE_ACCELEROMETER). Automatically stops sampling when zero listeners
     * remain registered -> zero background battery drain.
     */
    object SensorTiltBus {
        fun interface Listener {
            /** Normalized phone tilt in roughly -1..1 (x = left/right roll, y = forward/back pitch). */
            fun onTilt(tiltX: Float, tiltY: Float)
        }

        private val listeners = LinkedHashSet<Listener>()
        private var sensorManager: SensorManager? = null
        private var sensor: Sensor? = null
        private var registered = false
        private var smoothX = 0f
        private var smoothY = 0f

        private val eventListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rawX = (-event.values[0] / 9.81f).coerceIn(-1f, 1f)
                // Subtract neutral phone-held angle (~32 deg = ~0.53g) so straight reading is calm
                val rawY = ((event.values[1] / 9.81f) - 0.52f).coerceIn(-1f, 1f)
                smoothX += (rawX - smoothX) * 0.16f
                smoothY += (rawY - smoothY) * 0.16f
                val snapshot = listeners.toList()
                for (l in snapshot) l.onTilt(smoothX, smoothY)
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        fun register(context: Context, listener: Listener) {
            listeners.add(listener)
            if (registered) return
            val sm = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
            val s = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                ?: return
            sensorManager = sm
            sensor = s
            registered = runCatching {
                sm.registerListener(eventListener, s, SensorManager.SENSOR_DELAY_GAME)
            }.getOrDefault(false)
        }

        fun unregister(listener: Listener) {
            listeners.remove(listener)
            if (listeners.isEmpty() && registered) {
                runCatching { sensorManager?.unregisterListener(eventListener) }
                registered = false
            }
        }
    }

    /** Dynamic diagonal specular sheen that tracks 3D card tilt & fingertip coordinates. */
    class SpecularGlareDrawable(
        private val tint: Int,
        private val radiusPx: Float
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var normX = 0.5f
        private var normY = 0.5f
        private var strength = 0f
        private var cachedShader: LinearGradient? = null
        private var cachedW = 0f

        fun updateGlare(nx: Float, ny: Float, s: Float) {
            normX = nx.coerceIn(0f, 1f)
            normY = ny.coerceIn(0f, 1f)
            strength = s.coerceIn(0f, 1f)
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            if (strength <= 0.01f) return
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            if (cachedShader == null || kotlin.math.abs(w - cachedW) > 1f) {
                cachedW = w
                cachedShader = LinearGradient(
                    -w * 0.45f, -h * 0.35f, w * 0.45f, h * 0.35f,
                    intArrayOf(0, ColorUtils.setAlphaComponent(tint, 86), 0),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            rect.set(0f, 0f, w, h)
            canvas.save()
            canvas.translate((normX - 0.5f) * w * 0.9f, (normY - 0.5f) * h * 0.9f)
            paint.shader = cachedShader
            paint.alpha = (strength * 255f).toInt()
            canvas.drawRoundRect(
                -w * 0.6f, -h * 0.6f, w * 1.6f, h * 1.6f,
                radiusPx, radiusPx, paint
            )
            paint.shader = null
            paint.alpha = 255
            canvas.restore()
        }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * Attaches real 3D perspective tilt + dynamic specular glass glare + AndroidX SpringAnimation
     * snap-back onto any interactive card or CTA. Preserves scrolling, click, and long-click listeners!
     */
    fun attach3DTilt(
        ctx: Context,
        view: View,
        glareTint: Int,
        radiusDp: Float = 20f,
        maxTiltDeg: Float = 9.0f,
        liftDp: Float = 12f,
        applyRipple: Boolean = false
    ) {
        val d = ctx.resources.displayMetrics.density
        view.cameraDistance = 16f * d * d
        val glare = SpecularGlareDrawable(glareTint, dpf(ctx, radiusDp))
        if (applyRipple) {
            val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dpf(ctx, radiusDp) }
            val ripple = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(glareTint, 52)), null, mask)
            view.foreground = LayerDrawable(arrayOf(ripple, glare))
            view.isClickable = true
            view.isFocusable = true
        } else {
            view.foreground = glare
        }

        val rotXSpring = SpringAnimation(view, DynamicAnimation.ROTATION_X, 0f).apply {
            spring = SpringForce(0f).setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY)
        }
        val rotYSpring = SpringAnimation(view, DynamicAnimation.ROTATION_Y, 0f).apply {
            spring = SpringForce(0f).setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY)
        }
        val scaleXSpring = SpringAnimation(view, DynamicAnimation.SCALE_X, 1f).apply {
            spring = SpringForce(1f).setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY)
        }
        val scaleYSpring = SpringAnimation(view, DynamicAnimation.SCALE_Y, 1f).apply {
            spring = SpringForce(1f).setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY)
        }
        val zSpring = SpringAnimation(view, DynamicAnimation.TRANSLATION_Z, 0f).apply {
            spring = SpringForce(0f).setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(SpringForce.DAMPING_RATIO_NO_BOUNCY)
        }
        val liftPx = dpf(ctx, liftDp)
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop

        var downX = 0f
        var downY = 0f

        view.setOnTouchListener { v, ev ->
            val w = v.width.coerceAtLeast(1).toFloat()
            val h = v.height.coerceAtLeast(1).toFloat()
            val nx = (ev.x / w).coerceIn(0f, 1f)
            val ny = (ev.y / h).coerceIn(0f, 1f)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x; downY = ev.y
                    rotXSpring.cancel(); rotYSpring.cancel(); scaleXSpring.cancel(); scaleYSpring.cancel(); zSpring.cancel()
                    v.pivotX = w * 0.5f
                    v.pivotY = h * 0.5f
                    val tx = (0.5f - ny) * 2f * maxTiltDeg
                    val ty = (nx - 0.5f) * 2f * maxTiltDeg
                    v.rotationX = tx
                    v.rotationY = ty
                    v.scaleX = 0.968f
                    v.scaleY = 0.968f
                    v.translationZ = liftPx
                    glare.updateGlare(nx, ny, 0.72f)
                }
                MotionEvent.ACTION_MOVE -> {
                    val tx = (0.5f - ny) * 2f * maxTiltDeg
                    val ty = (nx - 0.5f) * 2f * maxTiltDeg
                    v.rotationX = v.rotationX + (tx - v.rotationX) * 0.45f
                    v.rotationY = v.rotationY + (ty - v.rotationY) * 0.45f
                    glare.updateGlare(nx, ny, 0.85f)
                    val dx = kotlin.math.abs(ev.x - downX)
                    val dy = kotlin.math.abs(ev.y - downY)
                    // Keep vertical ScrollView scrolling seamless while allowing crisp horizontal/local tilt
                    if (dy > slop * 1.4f && dy > dx * 1.25f) {
                        glare.updateGlare(nx, ny, 0f)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    glare.updateGlare(nx, ny, 0f)
                    rotXSpring.animateToFinalPosition(0f)
                    rotYSpring.animateToFinalPosition(0f)
                    scaleXSpring.animateToFinalPosition(1f)
                    scaleYSpring.animateToFinalPosition(1f)
                    zSpring.animateToFinalPosition(0f)
                }
            }
            false
        }
    }

    /** Wraps a Mode Activity's ScrollView over a slightly overscaled parallax backdrop View driven by [SensorTiltBus]. */
    fun wrapParallaxBackdrop(
        activity: Activity,
        id: AIIdentityId,
        content: View,
        maxShiftDp: Float = 20f
    ): Pair<FrameLayout, SensorTiltBus.Listener> {
        val root = FrameLayout(activity)
        val shiftPx = dpf(activity, maxShiftDp)
        val backdrop = View(activity).apply {
            background = ModeBackdrops.forIdentity(id)
            scaleX = 1.12f
            scaleY = 1.12f
        }
        root.addView(backdrop, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val listener = SensorTiltBus.Listener { tx, ty ->
            backdrop.translationX = -tx * shiftPx
            backdrop.translationY = -ty * shiftPx
        }
        return root to listener
    }

    fun text(ctx: Context, value: String, sizeSp: Float, color: Int, face: Typeface, spacing: Float = 0f): TextView =
        TextView(ctx).apply {
            text = value
            textSize = sizeSp
            setTextColor(color)
            typeface = face
            letterSpacing = spacing
            includeFontPadding = false
        }

    fun backButton(activity: Activity, pal: AIIdentityPalette, radiusDp: Float = 24f): ImageView =
        ImageView(activity).apply {
            setImageResource(R.drawable.ic_kyraa_back)
            scaleType = ImageView.ScaleType.CENTER
            background = roundedCard(activity, pal.surface, pal.border, radiusDp, 1f)
            imageTintList = ColorStateList.valueOf(pal.primary)
            contentDescription = activity.getString(R.string.kyraa_back)
            setOnClickListener { activity.finish() }
            addRipple(activity, this, pal.primary, radiusDp)
            springPress(this, 0.92f)
        }

    fun activateIdentity(activity: Activity, target: AIIdentityId) {
        val prev = AIIdentityManager.currentId(activity)
        JarvisConversationService.requestPersonaSwitch(activity, PersonaMode.Persona.fromIdentityId(target))
        if (prev != target) {
            PersonaSwitchAnimator.showByIdentity(activity, prev, target)
        }
    }

    /** Compact horizontal state-choreography preview chip strip wired to any mode's live IdentityHudView. */
    fun buildStatePreviewBar(
        ctx: Context,
        pal: AIIdentityPalette,
        hud: IdentityHudView,
        chipRadiusDp: Float = 12f,
        onStateChanged: (AIIdentityState) -> Unit = {}
    ): View {
        val scroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 2), dp(ctx, 10), dp(ctx, 2), dp(ctx, 4))
        }
        val items = listOf(
            AIIdentityState.ACTIVATING to "BOOT",
            AIIdentityState.IDLE to "IDLE",
            AIIdentityState.LISTENING to "LISTEN",
            AIIdentityState.THINKING to "THINK",
            AIIdentityState.SPEAKING to "SPEAK",
            AIIdentityState.INTERRUPTED to "RECOIL",
            AIIdentityState.DEACTIVATING to "DISSOLVE",
            AIIdentityState.ERROR to "ERROR"
        )
        val chips = LinkedHashMap<AIIdentityState, TextView>()
        var current = AIIdentityState.IDLE

        fun renderChips() {
            chips.forEach { (st, tv) ->
                val active = st == current
                tv.background = roundedCard(
                    ctx,
                    fill = if (active) pal.primary else pal.surface,
                    stroke = if (active) pal.primary else pal.border,
                    radiusDp = chipRadiusDp
                )
                tv.setTextColor(
                    if (active) (if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary) else pal.textSecondary
                )
            }
        }

        items.forEach { (st, lbl) ->
            val tv = text(ctx, lbl, 10f, pal.textSecondary, JarvisFonts.monoBold, 0.08f).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(ctx, 44)
                setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    current = st
                    if (st == AIIdentityState.ACTIVATING) hud.replayActivation() else hud.setIdentityState(st)
                    renderChips()
                    onStateChanged(st)
                }
            }
            springPress(tv, 0.94f)
            chips[st] = tv
            row.addView(tv, LinearLayout.LayoutParams(-2, dp(ctx, 44)).apply { marginEnd = dp(ctx, 6) })
        }
        renderChips()
        scroll.addView(row)
        return scroll
    }

    /**
     * Reusable isolated-voice control rack embedded inside each bespoke Mode Activity's unique container.
     * Supports provider availability honesty, voice/engine/language pickers, unique ElevenLabs ID,
     * speed & volume sliders, real cloud PCM preview, and per-identity reset.
     */
    class VoiceControlController(
        private val activity: Activity,
        private val identityId: AIIdentityId,
        private val pal: AIIdentityPalette,
        private val heroHud: IdentityHudView
    ) {
        private var previewPlaying = false
        private var suppress = false

        private lateinit var badge: TextView
        private lateinit var detail: TextView
        private lateinit var enabledSwitch: SwitchCompat
        private lateinit var tvVoice: TextView
        private lateinit var tvEngine: TextView
        private lateinit var tvLang: TextView
        private lateinit var tvLangNote: TextView
        private lateinit var tvSpeed: TextView
        private lateinit var seekSpeed: SeekBar
        private lateinit var tvVol: TextView
        private lateinit var seekVol: SeekBar
        private lateinit var tvError: TextView
        private lateinit var btnPreview: TextView
        private lateinit var btnReset: TextView

        fun build(containerRadiusDp: Float = 18f, rowRadiusDp: Float = 12f): LinearLayout {
            val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

            badge = text(activity, "", 10.5f, pal.background, JarvisFonts.monoBold, 0.12f).apply {
                setPadding(dp(activity, 10), dp(activity, 6), dp(activity, 10), dp(activity, 6))
            }
            detail = text(activity, "", 12f, pal.textSecondary, JarvisFonts.roundRegular).apply {
                setPadding(0, dp(activity, 6), 0, dp(activity, 10))
            }
            root.addView(badge, LinearLayout.LayoutParams(-2, -2))
            root.addView(detail, LinearLayout.LayoutParams(-1, -2))

            enabledSwitch = SwitchCompat(activity).apply {
                text = "Voice Output Enabled"
                textSize = 14f
                typeface = JarvisFonts.roundSemibold
                minimumHeight = dp(activity, 48)
                setOnCheckedChangeListener { _, checked ->
                    if (!suppress) {
                        val cur = AIIdentityManager.voiceSettings(activity, identityId)
                        AIIdentityManager.updateVoiceSettings(activity, identityId, cur.copy(enabled = checked))
                        refresh()
                    }
                }
            }
            root.addView(enabledSwitch, LinearLayout.LayoutParams(-1, dp(activity, 48)))

            val (vr, vv) = pickerRow("Synthetic Voice", rowRadiusDp) { showVoicePicker() }
            tvVoice = vv; root.addView(vr, LinearLayout.LayoutParams(-1, dp(activity, 48)).apply { topMargin = dp(activity, 6) })

            val (er, ev) = pickerRow("Synthesis Provider", rowRadiusDp) { showEnginePicker() }
            tvEngine = ev; root.addView(er, LinearLayout.LayoutParams(-1, dp(activity, 48)).apply { topMargin = dp(activity, 6) })

            val (lr, lv) = pickerRow("Voice Language", rowRadiusDp) { showLanguagePicker() }
            tvLang = lv; root.addView(lr, LinearLayout.LayoutParams(-1, dp(activity, 48)).apply { topMargin = dp(activity, 6) })

            tvLangNote = text(activity, "", 11f, pal.muted, JarvisFonts.roundRegular).apply {
                setPadding(dp(activity, 4), dp(activity, 4), dp(activity, 4), dp(activity, 10))
            }
            root.addView(tvLangNote)

            tvSpeed = text(activity, "", 12.5f, pal.textPrimary, JarvisFonts.monoBold)
            seekSpeed = SeekBar(activity).apply {
                max = 85
                minimumHeight = dp(activity, 48)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                        val speed = 0.65f + progress / 100f
                        tvSpeed.text = String.format("SPEED  %.2fx", speed)
                        if (fromUser && !suppress) {
                            val cur = AIIdentityManager.voiceSettings(activity, identityId)
                            AIIdentityManager.updateVoiceSettings(activity, identityId, cur.copy(speed = speed))
                        }
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar?) = Unit
                })
            }
            root.addView(tvSpeed)
            root.addView(seekSpeed, LinearLayout.LayoutParams(-1, dp(activity, 48)))

            tvVol = text(activity, "", 12.5f, pal.textPrimary, JarvisFonts.monoBold)
            seekVol = SeekBar(activity).apply {
                max = 100
                minimumHeight = dp(activity, 48)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                        tvVol.text = "VOLUME  $progress%"
                        if (fromUser && !suppress) {
                            val cur = AIIdentityManager.voiceSettings(activity, identityId)
                            AIIdentityManager.updateVoiceSettings(activity, identityId, cur.copy(volume = progress / 100f))
                        }
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar?) = Unit
                })
            }
            root.addView(tvVol)
            root.addView(seekVol, LinearLayout.LayoutParams(-1, dp(activity, 48)))

            tvError = text(activity, "", 12f, pal.accent, JarvisFonts.roundMedium).apply {
                visibility = View.GONE
                setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 8))
                background = roundedCard(activity, pal.surface, pal.accent, rowRadiusDp)
            }
            root.addView(tvError, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(activity, 6) })

            val actions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            btnPreview = text(activity, "PREVIEW VOICE", 12f, pal.background, JarvisFonts.monoBold, 0.08f).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(activity, 48)
                background = roundedCard(activity, pal.primary, pal.primary, containerRadiusDp)
                setOnClickListener { togglePreview() }
            }
            btnReset = text(activity, "RESET", 12f, pal.textSecondary, JarvisFonts.monoBold, 0.08f).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(activity, 48)
                background = roundedCard(activity, pal.surface, pal.border, containerRadiusDp)
                setOnClickListener {
                    stopPreview()
                    AIIdentityManager.resetVoiceSettings(activity, identityId)
                    refresh()
                    Toast.makeText(activity, "${identityId.displayName} voice reset", Toast.LENGTH_SHORT).show()
                }
            }
            addRipple(activity, btnPreview, pal.textPrimary, containerRadiusDp)
            addRipple(activity, btnReset, pal.primary, containerRadiusDp)
            springPress(btnPreview)
            springPress(btnReset)
            actions.addView(btnPreview, LinearLayout.LayoutParams(0, dp(activity, 48), 1.4f).apply { marginEnd = dp(activity, 10) })
            actions.addView(btnReset, LinearLayout.LayoutParams(0, dp(activity, 48), 0.75f))
            root.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(activity, 12) })

            refresh()
            return root
        }

        private fun pickerRow(title: String, radiusDp: Float, onClick: () -> Unit): Pair<LinearLayout, TextView> {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(activity, 48)
                setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
                background = roundedCard(activity, pal.surface, pal.border, radiusDp)
                setOnClickListener { onClick() }
            }
            addRipple(activity, row, pal.primary, radiusDp)
            val lbl = text(activity, title, 13f, pal.textPrimary, JarvisFonts.roundMedium)
            val value = text(activity, "", 12.5f, pal.primary, JarvisFonts.monoBold).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            row.addView(lbl, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(value)
            return row to value
        }

        fun refresh() {
            val settings = AIIdentityManager.voiceSettings(activity, identityId)
            val avail = AIVoiceManager.checkAvailability(activity, identityId)
            val engine = VoiceEngineType.fromId(settings.preferredEngine)
            val profile = AIIdentityRegistry.get(identityId)

            badge.text = avail.statusLabel.uppercase()
            badge.setTextColor(
                if (avail.isAvailable && ThemeManager.isLight(pal.primary)) pal.background
                else if (avail.isAvailable) pal.textPrimary else pal.textPrimary
            )
            badge.background = roundedCard(
                activity,
                fill = if (avail.isAvailable) pal.primary else pal.surface,
                stroke = if (avail.isAvailable) pal.primary else pal.accent,
                radiusDp = 10f
            )
            detail.text = avail.detail

            suppress = true
            enabledSwitch.isChecked = settings.enabled
            enabledSwitch.setTextColor(pal.textPrimary)
            ThemeManager.tintSwitch(enabledSwitch, pal.primary)

            tvVoice.text = if (engine == VoiceEngineType.CLOUD_ELEVENLABS) {
                settings.customElevenLabsVoiceId?.takeIf { it.isNotBlank() }?.take(14) ?: "Set unique ID"
            } else {
                AIVoiceManager.resolveGeminiVoiceName(activity, identityId)
            }
            tvEngine.text = if (engine == VoiceEngineType.CLOUD_ELEVENLABS) "ElevenLabs" else "Gemini Cloud"
            val langObj = profile.supportedLanguages.firstOrNull { it.code.equals(settings.language, true) }
                ?: profile.supportedLanguages.first()
            tvLang.text = langObj.label
            tvLangNote.text = if (engine == VoiceEngineType.CLOUD_ELEVENLABS && !langObj.elevenLabsSupported) {
                "Not guaranteed on ElevenLabs; Gemini Cloud recommended for ${langObj.label}."
            } else langObj.note

            seekSpeed.progress = ((settings.speed - 0.65f) * 100f).roundToInt().coerceIn(0, 85)
            tvSpeed.text = String.format("SPEED  %.2fx", settings.speed)
            seekVol.progress = (settings.volume * 100f).roundToInt().coerceIn(0, 100)
            tvVol.text = "VOLUME  ${seekVol.progress}%"
            seekSpeed.progressTintList = ColorStateList.valueOf(pal.primary)
            seekSpeed.thumbTintList = ColorStateList.valueOf(pal.secondary)
            seekVol.progressTintList = ColorStateList.valueOf(pal.primary)
            seekVol.thumbTintList = ColorStateList.valueOf(pal.secondary)
            btnPreview.setTextColor(if (ThemeManager.isLight(pal.primary)) pal.background else pal.textPrimary)
            suppress = false
        }

        private fun togglePreview() {
            if (previewPlaying) {
                stopPreview()
                return
            }
            tvError.visibility = View.GONE
            previewPlaying = true
            btnPreview.text = "STOP PREVIEW"
            heroHud.setIdentityState(AIIdentityState.SPEAKING)
            AIVoiceManager.previewIdentityVoice(
                context = activity,
                identityId = identityId,
                onError = { err ->
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        previewPlaying = false
                        btnPreview.text = "PREVIEW VOICE"
                        heroHud.setIdentityState(AIIdentityState.ERROR)
                        tvError.text = "${err.message}: ${err.actionableHint}"
                        tvError.visibility = View.VISIBLE
                    }
                },
                onComplete = {
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        previewPlaying = false
                        btnPreview.text = "PREVIEW VOICE"
                        heroHud.setIdentityState(AIIdentityState.IDLE)
                    }
                }
            )
        }

        fun stopPreview() {
            if (previewPlaying) {
                AIVoiceManager.stopAll(activity)
                previewPlaying = false
                if (::btnPreview.isInitialized) btnPreview.text = "PREVIEW VOICE"
                heroHud.setIdentityState(AIIdentityState.IDLE)
            }
        }

        private fun showVoicePicker() {
            val vp = AIIdentityRegistry.voiceProfile(identityId)
            val cur = AIIdentityManager.voiceSettings(activity, identityId)
            if (VoiceEngineType.fromId(cur.preferredEngine) == VoiceEngineType.CLOUD_ELEVENLABS) {
                val input = EditText(activity).apply {
                    hint = "Unique ElevenLabs Voice ID"
                    setText(cur.customElevenLabsVoiceId.orEmpty())
                    setSingleLine()
                }
                MaterialAlertDialogBuilder(activity)
                    .setTitle("${identityId.displayName} · ElevenLabs Voice ID")
                    .setMessage("Enter a unique ElevenLabs voice ID dedicated to ${identityId.displayName}.")
                    .setView(input)
                    .setPositiveButton("Save") { _, _ ->
                        AIIdentityManager.updateVoiceSettings(activity, identityId, cur.copy(customElevenLabsVoiceId = input.text?.toString()?.trim()))
                        refresh()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
                return
            }
            val voices = vp.allowedGeminiVoices
            val idx = voices.indexOf(cur.selectedGeminiVoice ?: vp.defaultGeminiVoice).coerceAtLeast(0)
            MaterialAlertDialogBuilder(activity)
                .setTitle("${identityId.displayName} · Voice Profile")
                .setSingleChoiceItems(voices.toTypedArray(), idx) { dlg, which ->
                    AIIdentityManager.updateVoiceSettings(activity, identityId, cur.copy(selectedGeminiVoice = voices[which]))
                    refresh()
                    dlg.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        private fun showEnginePicker() {
            val options = arrayOf(VoiceEngineType.CLOUD_GEMINI, VoiceEngineType.CLOUD_ELEVENLABS)
            val labels = arrayOf("Gemini Cloud Voice", "ElevenLabs (Unique Voice ID required)")
            val cur = AIIdentityManager.voiceSettings(activity, identityId)
            val idx = options.indexOf(VoiceEngineType.fromId(cur.preferredEngine)).coerceAtLeast(0)
            MaterialAlertDialogBuilder(activity)
                .setTitle("Synthesis Provider")
                .setSingleChoiceItems(labels, idx) { dlg, which ->
                    AIIdentityManager.updateVoiceSettings(activity, identityId, cur.copy(preferredEngine = options[which].id))
                    refresh()
                    dlg.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        private fun showLanguagePicker() {
            val langs = AIIdentityRegistry.get(identityId).supportedLanguages
            val labels = langs.map { it.label }.toTypedArray()
            val cur = AIIdentityManager.voiceSettings(activity, identityId)
            val idx = langs.indexOfFirst { it.code.equals(cur.language, true) }.coerceAtLeast(0)
            MaterialAlertDialogBuilder(activity)
                .setTitle("${identityId.displayName} · Voice Language")
                .setSingleChoiceItems(labels, idx) { dlg, which ->
                    AIIdentityManager.updateVoiceSettings(activity, identityId, cur.copy(language = langs[which].code))
                    refresh()
                    dlg.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }
}
