package com.jarvis.assistant.ui.chat

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.util.ThemeManager
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * Motion that belongs to the liquid-glass material of the ChatBox: a dual-harmonic prism light sweep that glides across
 * a glass surface, a lifecycle-safe breathing glow for live badges, and an interruptible height reveal that opens and
 * closes panels without snapping. Every effect cleanly no-ops when system animations are disabled.
 */
object GlassMotion {

    private val tagBreathe = "glass_breathe".hashCode()
    private val tagBreatheWanted = "glass_breathe_wanted".hashCode()
    private val tagBreatheAttach = "glass_breathe_attach".hashCode()
    private val tagReveal = "glass_reveal".hashCode()
    private val tagRevealTarget = "glass_reveal_target".hashCode()
    private val tagSheen = "glass_sheen".hashCode()
    private val tagSheenDelay = "glass_sheen_delay".hashCode()
    private val emphasized = PathInterpolator(0.2f, 0f, 0f, 1f)

    fun animationsOn(view: View): Boolean = try {
        Settings.Global.getFloat(view.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    } catch (_: Exception) { true }

    private fun sheenColors(): Pair<Int, Int> = try {
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        if (ThemeManager.isCurrentThemeLight()) {
            accent to secondary
        } else {
            ColorUtils.blendARGB(Color.WHITE, accent, 0.25f) to secondary
        }
    } catch (_: Throwable) {
        Color.WHITE to Color.WHITE
    }

    /**
     * A dual-tone specular prism band that travels diagonally across [host], clipped cleanly to its rounded outline.
     * Pre-computes rounded clip geometry in [Drawable.onBoundsChange] so frame updates never allocate paths or shaders.
     */
    class Sheen(private val host: View, private val radiusDp: Float, private val loop: Boolean = false) {
        private val density = host.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val clip = Path()
        private val rect = RectF()
        private val matrix = Matrix()
        private var gradient: LinearGradient? = null
        private var gradientKey = 0L
        private var bandW = 0f
        private var progress = 0f
        private var anim: ValueAnimator? = null
        private var preDrawListener: ViewTreeObserver.OnPreDrawListener? = null
        private var attachListener: View.OnAttachStateChangeListener? = null

        private val drawable = object : Drawable() {
            override fun onBoundsChange(bounds: Rect) {
                super.onBoundsChange(bounds)
                val w = bounds.width().toFloat()
                val h = bounds.height().toFloat()
                if (w <= 0f || h <= 0f) return
                rect.set(0f, 0f, w, h)
                clip.reset()
                val r = radiusDp * density
                clip.addRoundRect(rect, r, r, Path.Direction.CW)
            }

            override fun draw(canvas: Canvas) {
                val w = bounds.width().toFloat()
                val h = bounds.height().toFloat()
                if (w <= 0f || h <= 0f) return
                val p = if (loop) (progress / 0.62f) else progress
                if (p <= 0f || p >= 1f) return
                val (core, rim) = sheenColors()
                val bw = max(w * 0.46f, 64f * density)
                val key = (core.toLong() shl 32) xor (rim.toLong() and 0xFFFFFFFFL)
                if (gradient == null || gradientKey != key || bandW != bw) {
                    gradientKey = key
                    bandW = bw
                    val edgeNone = ColorUtils.setAlphaComponent(rim, 0)
                    val rimSoft = ColorUtils.setAlphaComponent(rim, 0x38)
                    val peakCore = ColorUtils.setAlphaComponent(core, 0x72)
                    gradient = LinearGradient(
                        0f, 0f, bw, 0f,
                        intArrayOf(edgeNone, rimSoft, peakCore, rimSoft, edgeNone),
                        floatArrayOf(0f, 0.25f, 0.50f, 0.75f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    paint.shader = gradient
                }
                val fade = sin(p * PI.toFloat()).coerceIn(0f, 1f)
                paint.alpha = (255 * (0.35f + 0.65f * fade) * fade.coerceAtLeast(0.22f)).toInt().coerceIn(0, 255)
                val e = emphasized.getInterpolation(p)
                val save = canvas.save()
                canvas.clipPath(clip)
                canvas.rotate(-16f, w / 2f, h / 2f)
                matrix.setTranslate(-bw + (w + bw * 2f) * e, 0f)
                gradient?.setLocalMatrix(matrix)
                canvas.drawRect(-w * 0.3f, -h * 0.6f, w * 1.3f, h * 1.6f, paint)
                canvas.restoreToCount(save)
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(colorFilter: ColorFilter?) {}
            @Deprecated("Required by Drawable") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }

        fun start() {
            if (com.jarvis.assistant.ui.glass.GlassMode.plain() || !animationsOn(host)) return
            stop()
            if (host.width <= 0 || host.height <= 0) {
                val listener = object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        if (preDrawListener === this) {
                            host.viewTreeObserver.removeOnPreDrawListener(this)
                            preDrawListener = null
                        }
                        if (host.isAttachedToWindow && host.width > 0 && host.height > 0) startNow()
                        return true
                    }
                }
                preDrawListener = listener
                host.viewTreeObserver.addOnPreDrawListener(listener)
                return
            }
            startNow()
        }

        private fun startNow() {
            if (!host.isAttachedToWindow || host.width <= 0 || host.height <= 0) return
            host.setTag(tagSheen, this)
            if (attachListener == null) {
                attachListener = object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}
                    override fun onViewDetachedFromWindow(v: View) { stop() }
                }.also { host.addOnAttachStateChangeListener(it) }
            }
            drawable.setBounds(0, 0, host.width, host.height)
            host.overlay.add(drawable)
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (loop) 2300L else 860L
                interpolator = LinearInterpolator()
                if (loop) { repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.RESTART }
                addUpdateListener {
                    if (!host.isAttachedToWindow || !host.isShown) { stop(); return@addUpdateListener }
                    progress = it.animatedValue as Float
                    if (drawable.bounds.width() != host.width || drawable.bounds.height() != host.height) {
                        drawable.setBounds(0, 0, host.width, host.height)
                    }
                    if (!loop || (progress / 0.62f) < 1f) drawable.invalidateSelf()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) { if (!loop) stop() }
                })
                start()
            }
        }

        fun stop() {
            preDrawListener?.let {
                try { host.viewTreeObserver.removeOnPreDrawListener(it) } catch (_: Exception) {}
            }
            preDrawListener = null
            attachListener?.let {
                try { host.removeOnAttachStateChangeListener(it) } catch (_: Exception) {}
            }
            attachListener = null
            anim?.removeAllListeners()
            anim?.cancel()
            anim = null
            if (host.getTag(tagSheen) === this) host.setTag(tagSheen, null)
            try { host.overlay.remove(drawable) } catch (_: Exception) { }
        }
    }

    /** One prism light sweep over [host], cancelling any in-flight or delayed sweep first so passes never stack. */
    fun sweep(host: View, radiusDp: Float, delayMs: Long = 0L) {
        (host.getTag(tagSheenDelay) as? Runnable)?.let {
            host.removeCallbacks(it)
            host.setTag(tagSheenDelay, null)
        }
        (host.getTag(tagSheen) as? Sheen)?.stop()
        if (delayMs <= 0L) {
            Sheen(host, radiusDp).start()
        } else {
            val r = Runnable {
                host.setTag(tagSheenDelay, null)
                if (host.isAttachedToWindow) Sheen(host, radiusDp).start()
            }
            host.setTag(tagSheenDelay, r)
            host.postDelayed(r, delayMs)
        }
    }

    /** A soft pulsing glow (alpha and a hint of scale) for a live badge, deferring cleanly until attached and stopping on detach. */
    fun breathe(v: View) {
        if (!animationsOn(v)) return
        v.setTag(tagBreatheWanted, true)
        if (v.getTag(tagBreatheAttach) == null) {
            val attachHandler = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    if (view.getTag(tagBreatheWanted) == true) startBreatheNow(view)
                }
                override fun onViewDetachedFromWindow(view: View) {
                    cancelBreatheAnimator(view)
                }
            }
            v.addOnAttachStateChangeListener(attachHandler)
            v.setTag(tagBreatheAttach, attachHandler)
        }
        if (v.isAttachedToWindow) startBreatheNow(v)
    }

    private fun startBreatheNow(v: View) {
        if (v.getTag(tagBreathe) != null || !animationsOn(v) || !v.isAttachedToWindow) return
        val a = ObjectAnimator.ofPropertyValuesHolder(
            v,
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.58f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.97f, 1.035f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.97f, 1.035f)
        ).apply {
            duration = 820L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
        v.setTag(tagBreathe, a)
    }

    private fun cancelBreatheAnimator(v: View) {
        (v.getTag(tagBreathe) as? Animator)?.cancel()
        v.setTag(tagBreathe, null)
        v.alpha = 1f; v.scaleX = 1f; v.scaleY = 1f
    }

    fun stopBreathe(v: View) {
        v.setTag(tagBreatheWanted, false)
        cancelBreatheAnimator(v)
    }

    /** Cancels any active breathe and settles in with the premium carbon spring (e.g. "Writing…" -> "Done"). */
    fun pop(v: View) {
        stopBreathe(v)
        if (!animationsOn(v)) return
        v.scaleX = 0.80f; v.scaleY = 0.80f
        v.animate().cancel()
        v.animate().withLayer().scaleX(1f).scaleY(1f).setDuration(380L).setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start()
    }

    /** Interruptible height reveal + fade transition without snapping on reversal or mis-measuring padded containers. */
    fun setExpanded(view: View, show: Boolean, animate: Boolean) {
        val running = view.getTag(tagReveal) as? Animator
        if (running != null) {
            if (view.getTag(tagRevealTarget) == show) return
            running.cancel()
        }
        val parentView = view.parent as? View
        val parentW = parentView?.width ?: 0
        val shown = view.visibility == View.VISIBLE
        if (!animate || parentW <= 0 || (shown == show && running == null) || !animationsOn(view) || !view.isAttachedToWindow) {
            view.visibility = if (show) View.VISIBLE else View.GONE
            view.layoutParams?.let { it.height = ViewGroup.LayoutParams.WRAP_CONTENT; view.layoutParams = it }
            view.alpha = 1f
            return
        }
        val lp = view.layoutParams ?: return
        val from: Int
        val to: Int
        if (show) {
            val hPad = (parentView?.paddingLeft ?: 0) + (parentView?.paddingRight ?: 0)
            val mlp = lp as? ViewGroup.MarginLayoutParams
            val hMargin = (mlp?.leftMargin ?: 0) + (mlp?.rightMargin ?: 0)
            val availableW = (parentW - hPad - hMargin).coerceAtLeast(1)
            val startHeight = if (shown && view.height > 0 && view.height < 10000) view.height else 0
            view.visibility = View.VISIBLE
            view.measure(
                View.MeasureSpec.makeMeasureSpec(availableW, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            from = startHeight
            to = view.measuredHeight
            if (from >= to && from > 0) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                view.layoutParams = lp
                view.alpha = 1f
                return
            }
        } else {
            from = if (view.height > 0) view.height else view.measuredHeight
            to = 0
        }
        val startAlpha = if (show) view.alpha.coerceIn(0f, 0.9f).let { if (!shown || running == null) 0f else it } else view.alpha
        lp.height = from
        view.layoutParams = lp
        view.alpha = startAlpha
        val a = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (show) 340L else 260L
            interpolator = emphasized
            addUpdateListener {
                val f = it.animatedValue as Float
                lp.height = (from + (to - from) * f).toInt()
                view.layoutParams = lp
                view.alpha = if (show) startAlpha + (1f - startAlpha) * f else startAlpha * (1f - f)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (view.getTag(tagReveal) === this@apply) {
                        view.setTag(tagReveal, null)
                        view.setTag(tagRevealTarget, null)
                    }
                    if (cancelled) return
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    view.layoutParams = lp
                    view.alpha = 1f
                    if (!show) view.visibility = View.GONE
                }
            })
        }
        view.setTag(tagReveal, a)
        view.setTag(tagRevealTarget, show)
        a.start()
    }
}
