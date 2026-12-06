package com.jarvis.assistant.ui.onboarding.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import com.jarvis.assistant.ui.onboarding.Palette
import com.jarvis.assistant.ui.onboarding.dp
import com.jarvis.assistant.ui.onboarding.withAlpha
import com.jarvis.assistant.util.JarvisFonts

enum class Overlay { NONE, MENU, DIALOG, TOGGLE }

/**
 * One screen of the scripted walk-through drawn by [PhoneFlowView].
 * [target] is the row to tap (NONE, TOGGLE) or the menu item to tap (MENU). DIALOG taps its own button.
 */
data class DemoScene(
    val title: String,
    val rows: List<String>,
    val target: Int,
    val caption: String,
    val overlay: Overlay = Overlay.NONE,
    val menuItems: List<String> = emptyList(),
    val dialogTitle: String = "",
    val dialogBody: String = "",
    val dialogButton: String = ""
)

/**
 * Interactive crystal-chassis smartphone walkthrough canvas:
 * titanium outer frame with subtle ambient glow, dynamic-island speaker pill,
 * luminous UI action taps, and interactive left/right tap stepping across scenes.
 */
class PhoneFlowView(context: Context) : LoopingView(context, 12_000L) {

    private var scenes: List<DemoScene> = emptyList()
    private var pinned = -1
    private var lastReported = -1

    var onSceneChanged: ((Int) -> Unit)? = null

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = JarvisFonts.medium }
    private val fingerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val phoneRect = RectF()
    private val screenRect = RectF()

    init {
        isClickable = true
    }

    fun setScenes(list: List<DemoScene>) {
        scenes = list
        pinned = -1
        lastReported = -1
        setLoopPeriod(maxOf(1, list.size) * SCENE_MS)
        invalidate()
        if (!isLooping && list.isNotEmpty()) notifyScene(0)
    }

    fun pinScene(index: Int) {
        pinned = if (index in scenes.indices) index else -1
        if (pinned >= 0) notifyScene(pinned)
        invalidate()
    }

    private fun notifyScene(index: Int) {
        if (index != lastReported) {
            lastReported = index
            onSceneChanged?.invoke(index)
        }
    }

    private fun seg(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)
    private fun ease(t: Float): Float = 1f - (1f - t) * (1f - t) * (1f - t)

    override fun onPhase(phase: Float) {
        if (scenes.isEmpty() || pinned >= 0) return
        val index = (phase * scenes.size).toInt().coerceIn(0, scenes.size - 1)
        notifyScene(index)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (scenes.size > 1 && event.actionMasked == MotionEvent.ACTION_UP) {
            val active = if (pinned >= 0) pinned else lastReported.coerceAtLeast(0)
            val next = if (event.x >= width * 0.5f) {
                (active + 1) % scenes.size
            } else {
                (active - 1 + scenes.size) % scenes.size
            }
            pinScene(next)
            performClick()
            return true
        }
        return event.actionMasked == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize(dp(230), widthMeasureSpec)
        val h = resolveSize(dp(306), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        if (scenes.isEmpty()) return
        val index: Int
        val t: Float
        if (!isLooping) {
            index = if (pinned >= 0) pinned else 0
            t = 0.85f
        } else if (pinned >= 0) {
            index = pinned
            t = (phase * scenes.size) % 1f
        } else {
            val scaled = phase * scenes.size
            index = scaled.toInt().coerceIn(0, scenes.size - 1)
            t = scaled - index
        }
        val scene = scenes[index]

        val ph = minOf(height * 0.90f, width * 1.85f)
        val pw = ph / 2f
        val topY = (height - ph) * 0.42f
        phoneRect.set((width - pw) / 2f, topY, (width + pw) / 2f, topY + ph)
        val corner = pw * 0.12f

        // Titanium crystal chassis
        bodyPaint.color = Palette.BG_SOFT
        canvas.drawRoundRect(phoneRect, corner, corner, bodyPaint)
        strokePaint.strokeWidth = dp(2).toFloat()
        strokePaint.shader = LinearGradient(
            phoneRect.left, phoneRect.top, phoneRect.right, phoneRect.bottom,
            Palette.CYAN, Palette.VIOLET,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(phoneRect, corner, corner, strokePaint)
        strokePaint.shader = null

        val inset = pw * 0.045f
        screenRect.set(phoneRect.left + inset, phoneRect.top + inset * 2.2f, phoneRect.right - inset, phoneRect.bottom - inset * 1.6f)
        bodyPaint.color = Palette.BG
        canvas.drawRoundRect(screenRect, corner * 0.72f, corner * 0.72f, bodyPaint)

        // Dynamic island speaker pill
        bodyPaint.color = withAlpha(Palette.TEXT, 48)
        rect.set(phoneRect.centerX() - pw * 0.14f, phoneRect.top + inset * 0.85f, phoneRect.centerX() + pw * 0.14f, phoneRect.top + inset * 1.45f)
        canvas.drawRoundRect(rect, pw * 0.03f, pw * 0.03f, bodyPaint)

        val sw = screenRect.width()
        val sh = screenRect.height()
        val appBarH = sh * 0.095f
        val appBarBottom = screenRect.top + appBarH
        val enter = ease(seg(t, 0f, 0.1f))

        textPaint.color = withAlpha(Palette.TEXT, (255 * enter).toInt())
        textPaint.textSize = pw * 0.068f
        textPaint.isFakeBoldText = true
        val title = TextUtils.ellipsize(scene.title, textPaint, sw * 0.62f, TextUtils.TruncateAt.END)
        canvas.drawText(title, 0, title.length, screenRect.left + sw * 0.06f, screenRect.top + appBarH * 0.66f, textPaint)
        textPaint.isFakeBoldText = false

        val dotsX = screenRect.right - sw * 0.08f
        if (scene.overlay == Overlay.MENU) {
            bodyPaint.color = withAlpha(Palette.TEXT, (210 * enter).toInt())
            for (k in -1..1) canvas.drawCircle(dotsX, screenRect.top + appBarH * 0.5f + k * pw * 0.025f, pw * 0.009f, bodyPaint)
        }

        val rowH = sh * 0.082f
        val rowGap = sh * 0.014f
        val firstRowTop = appBarBottom + rowGap
        val highlightRow = if (scene.overlay != Overlay.MENU && scene.overlay != Overlay.DIALOG) scene.target else -1
        val tapDone = when (scene.overlay) {
            Overlay.TOGGLE -> t > 0.55f
            Overlay.NONE -> t > 0.6f
            else -> false
        }

        for (i in scene.rows.indices) {
            val top = firstRowTop + i * (rowH + rowGap)
            if (top > screenRect.bottom - rowH * 0.3f) break
            rect.set(screenRect.left + sw * 0.04f, top, screenRect.right - sw * 0.04f, top + rowH)
            val isTarget = i == highlightRow
            bodyPaint.color = if (isTarget && tapDone) withAlpha(Palette.CYAN, 64) else withAlpha(Palette.TEXT, 22)
            canvas.drawRoundRect(rect, pw * 0.03f, pw * 0.03f, bodyPaint)

            textPaint.color = if (isTarget) Palette.CYAN else Palette.TEXT_DIM
            textPaint.textSize = pw * 0.052f
            val maxText = rect.width() * (if (scene.overlay == Overlay.TOGGLE && i == scene.target) 0.62f else 0.88f)
            val label = TextUtils.ellipsize(scene.rows[i], textPaint, maxText, TextUtils.TruncateAt.END)
            canvas.drawText(label, 0, label.length, rect.left + rect.width() * 0.05f, rect.centerY() + pw * 0.018f, textPaint)

            if (scene.overlay == Overlay.TOGGLE && i == scene.target) {
                drawToggle(canvas, rect, pw, if (tapDone) ease(seg(t, 0.55f, 0.7f)) else 0f)
            }
        }

        var targetX = screenRect.centerX()
        var targetY = screenRect.centerY()
        var tapAt = 0.6f
        var fingerFrom = 0.12f
        var fingerTo = 0.55f

        when (scene.overlay) {
            Overlay.NONE, Overlay.TOGGLE -> {
                val r = scene.target.coerceAtLeast(0)
                targetX = screenRect.right - sw * 0.25f
                targetY = firstRowTop + r * (rowH + rowGap) + rowH * 0.5f
            }
            Overlay.MENU -> {
                val menuMidX = dotsX
                val menuMidY = screenRect.top + appBarH * 0.5f
                val pick = drawMenuAndPickTarget(canvas, scene, t, dotsX, appBarH, pw, sh)
                if (t < 0.45f) {
                    targetX = menuMidX; targetY = menuMidY; tapAt = 0.35f; fingerFrom = 0.1f; fingerTo = 0.3f
                } else {
                    targetX = pick.first; targetY = pick.second; tapAt = 0.72f; fingerFrom = 0.48f; fingerTo = 0.68f
                }
            }
            Overlay.DIALOG -> {
                val p = drawDialog(canvas, scene, t, pw)
                targetX = p.first; targetY = p.second; tapAt = 0.7f; fingerFrom = 0.25f; fingerTo = 0.65f
            }
        }

        drawFinger(canvas, targetX, targetY, t, pw, fingerFrom, fingerTo, tapAt)

        // Bottom interactive pagination dots
        if (scenes.size > 1) {
            val dotY = phoneRect.bottom + dp(14)
            val gap = dp(10).toFloat()
            val startX = width / 2f - ((scenes.size - 1) * gap) / 2f
            for (i in scenes.indices) {
                val sel = i == index
                bodyPaint.color = if (sel) Palette.CYAN else withAlpha(Palette.TEXT, 65)
                canvas.drawCircle(startX + i * gap, dotY, dp(if (sel) 4 else 3).toFloat(), bodyPaint)
            }
        }
    }

    private fun drawToggle(canvas: Canvas, row: RectF, pw: Float, progress: Float) {
        val tw = pw * 0.17f
        val th = row.height() * 0.55f
        val tx = row.right - tw - pw * 0.03f
        val ty = row.centerY() - th / 2f
        val trackRect = RectF(tx, ty, tx + tw, ty + th)
        bodyPaint.color = blend(withAlpha(Palette.TEXT, 50), withAlpha(Palette.MINT, 195), progress)
        canvas.drawRoundRect(trackRect, th / 2f, th / 2f, bodyPaint)
        val thumbR = th * 0.40f
        val kx = tx + th * 0.5f + (tw - th) * progress
        bodyPaint.color = Color.WHITE
        canvas.drawCircle(kx, row.centerY(), thumbR, bodyPaint)
    }

    private fun drawFinger(canvas: Canvas, tx: Float, ty: Float, t: Float, pw: Float, from: Float, to: Float, tapAt: Float) {
        val approach = ease(seg(t, from, to))
        val fx = tx + pw * 0.18f * (1f - approach)
        val fy = ty + pw * 0.25f * (1f - approach)
        val alpha = (255 * seg(t, from - 0.05f, from + 0.08f) * (1f - seg(t, tapAt + 0.2f, tapAt + 0.3f))).toInt().coerceIn(0, 255)
        if (alpha <= 0) return

        val ripple = seg(t, tapAt, tapAt + 0.22f)
        if (ripple > 0f && ripple < 1f) {
            strokePaint.strokeWidth = dp(2).toFloat()
            strokePaint.color = withAlpha(Palette.CYAN, ((1f - ripple) * 235).toInt())
            canvas.drawCircle(tx, ty, pw * (0.04f + 0.12f * ripple), strokePaint)
        }
        val press = if (t > tapAt && t < tapAt + 0.08f) 0.85f else 1f
        fingerPaint.color = withAlpha(Palette.CYAN, alpha)
        canvas.drawCircle(fx, fy, pw * 0.055f * press, fingerPaint)
        fingerPaint.color = withAlpha(Color.WHITE, alpha)
        canvas.drawCircle(fx, fy, pw * 0.024f * press, fingerPaint)
    }

    private fun drawMenuAndPickTarget(canvas: Canvas, scene: DemoScene, t: Float, dotsX: Float, appBarH: Float, pw: Float, sh: Float): Pair<Float, Float> {
        val items = scene.menuItems
        val itemH = sh * 0.075f
        val menuW = pw * 0.62f
        val menuLeft = screenRect.right - menuW - pw * 0.03f
        val menuTop = screenRect.top + appBarH * 0.9f
        val menuH = itemH * items.size
        val open = ease(seg(t, 0.4f, 0.5f))
        val pickIndex = scene.target.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        if (open > 0f && items.isNotEmpty()) {
            rect.set(menuLeft, menuTop, menuLeft + menuW, menuTop + menuH * open)
            bodyPaint.color = Palette.BG_SOFT
            canvas.drawRoundRect(rect, pw * 0.03f, pw * 0.03f, bodyPaint)
            strokePaint.strokeWidth = dp(1).toFloat()
            strokePaint.color = withAlpha(Palette.CYAN, 130)
            canvas.drawRoundRect(rect, pw * 0.03f, pw * 0.03f, strokePaint)
            textPaint.textSize = pw * 0.052f
            for (i in items.indices) {
                val y = menuTop + itemH * i
                if (y + itemH > menuTop + menuH * open + 1f) break
                val picked = i == pickIndex && t > 0.78f
                if (picked) {
                    rect.set(menuLeft + pw * 0.01f, y + itemH * 0.06f, menuLeft + menuW - pw * 0.01f, y + itemH * 0.94f)
                    bodyPaint.color = withAlpha(Palette.CYAN, 66)
                    canvas.drawRoundRect(rect, pw * 0.02f, pw * 0.02f, bodyPaint)
                }
                textPaint.color = if (picked) Palette.CYAN else Palette.TEXT
                val label = TextUtils.ellipsize(items[i], textPaint, menuW * 0.9f, TextUtils.TruncateAt.END)
                canvas.drawText(label, 0, label.length, menuLeft + menuW * 0.06f, y + itemH * 0.62f, textPaint)
            }
        }
        return Pair(menuLeft + menuW * 0.5f, menuTop + itemH * pickIndex + itemH * 0.5f)
    }

    private fun drawDialog(canvas: Canvas, scene: DemoScene, t: Float, pw: Float): Pair<Float, Float> {
        val show = ease(seg(t, 0.1f, 0.25f))
        val w = screenRect.width() * 0.86f
        val h = screenRect.height() * 0.40f
        val left = screenRect.centerX() - w / 2f
        val top = screenRect.centerY() - h / 2f
        bodyPaint.color = withAlpha(Color.BLACK, (145 * show).toInt())
        canvas.drawRect(screenRect, bodyPaint)
        rect.set(left, top, left + w, top + h)
        bodyPaint.color = withAlpha(Palette.BG_SOFT, (255 * show).toInt())
        canvas.drawRoundRect(rect, pw * 0.05f, pw * 0.05f, bodyPaint)

        textPaint.color = withAlpha(Palette.TEXT, (255 * show).toInt())
        textPaint.textSize = pw * 0.06f
        textPaint.isFakeBoldText = true
        val titleText = TextUtils.ellipsize(scene.dialogTitle, textPaint, w * 0.88f, TextUtils.TruncateAt.END)
        canvas.drawText(titleText, 0, titleText.length, left + w * 0.06f, top + h * 0.22f, textPaint)
        textPaint.isFakeBoldText = false
        textPaint.textSize = pw * 0.046f
        textPaint.color = withAlpha(Palette.TEXT_DIM, (255 * show).toInt())
        val layout = StaticLayout.Builder
            .obtain(scene.dialogBody, 0, scene.dialogBody.length, textPaint, (w * 0.88f).toInt())
            .setMaxLines(3)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        canvas.save()
        canvas.translate(left + w * 0.06f, top + h * 0.30f)
        layout.draw(canvas)
        canvas.restore()

        val btnW = w * 0.5f
        val btnH = h * 0.22f
        val btnLeft = left + w - btnW - w * 0.05f
        val btnTop = top + h - btnH - h * 0.08f
        rect.set(btnLeft, btnTop, btnLeft + btnW, btnTop + btnH)
        val pressed = t > 0.75f
        bodyPaint.color = if (pressed) withAlpha(Palette.CYAN, (235 * show).toInt()) else withAlpha(Palette.CYAN, (72 * show).toInt())
        canvas.drawRoundRect(rect, btnH / 2f, btnH / 2f, bodyPaint)
        textPaint.color = if (pressed) Palette.BG else withAlpha(Palette.CYAN, (255 * show).toInt())
        textPaint.textSize = pw * 0.05f
        textPaint.isFakeBoldText = true
        val btn = TextUtils.ellipsize(scene.dialogButton, textPaint, btnW * 0.9f, TextUtils.TruncateAt.END)
        canvas.drawText(btn, 0, btn.length, rect.centerX() - textPaint.measureText(btn, 0, btn.length) / 2f, rect.centerY() + pw * 0.018f, textPaint)
        textPaint.isFakeBoldText = false
        return Pair(rect.centerX(), rect.centerY())
    }

    private fun blend(from: Int, to: Int, amount: Float): Int {
        fun mix(a: Int, b: Int) = (a + (b - a) * amount).toInt().coerceIn(0, 255)
        return Color.argb(
            mix(Color.alpha(from), Color.alpha(to)),
            mix(Color.red(from), Color.red(to)),
            mix(Color.green(from), Color.green(to)),
            mix(Color.blue(from), Color.blue(to))
        )
    }

    private companion object {
        const val SCENE_MS = 3_800L
    }
}
