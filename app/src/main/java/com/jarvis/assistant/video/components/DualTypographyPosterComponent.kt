package com.jarvis.assistant.video.components

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.Typeface
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.motion.Canvas3DTransform
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.MotionColorMath
import com.jarvis.assistant.video.motion.MotionSpec
import com.jarvis.assistant.video.motion.Transform3DState
import java.util.Locale

/**
 * Reference 1 (`typoalok`) inspired asymmetric dual-font editorial poster lockup:
 * - Optional italic editorial lead-in (lowercase Newsreader + slant, gentle soft fade)
 * - Massive ALL-CAPS anchor word (`>= 2.5x` caption size, tight tracking, palette accent color)
 * - Supporting ALL-CAPS lines revealed via soft **feathered left-to-right linear wipe mask**
 * - Growing accent underline anchored directly under the poster block
 * - Strictly synced to each word's exact voice `startMs` (ONE timing source, zero drift)
 */
class DualTypographyPosterComponent(
    override val id: String,
    private val words: List<TimedWord>,
    private val startMs: Long,
    private val endMs: Long,
    private val inkColor: Int,
    private val accentColor: Int,
    private val anchorY: Float,
    private val displayTypeface: Typeface,
    private val editorialItalicTypeface: Typeface,
    private val alignRight: Boolean = false
) : VideoComponent {

    private val transform = Canvas3DTransform()

    private val leadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = editorialItalicTypeface
        textSkewX = -0.22f
        textSize = 68f
        textAlign = Paint.Align.LEFT
    }

    private val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = displayTypeface
        textSize = 132f
        letterSpacing = -0.032f
        textAlign = Paint.Align.LEFT
    }

    private val supportPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = displayTypeface
        textSize = 52f
        letterSpacing = -0.015f
        textAlign = Paint.Align.LEFT
    }

    private val underlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    // Partition phrase cleanly: optional lead word (lowercase italic) + 1 massive anchor word + trailing supporting words
    private val heroWordIndex: Int = pickHeroIndex(words)
    private val leadWords: List<TimedWord> = if (heroWordIndex > 0) listOf(words[0]) else emptyList()
    private val preSupportWords: List<TimedWord> = if (heroWordIndex > 1) words.subList(1, heroWordIndex) else emptyList()
    private val heroWord: TimedWord? = words.getOrNull(heroWordIndex)
    private val postSupportWords: List<TimedWord> = if (heroWordIndex + 1 < words.size) words.subList(heroWordIndex + 1, words.size) else emptyList()

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        if (words.isEmpty()) return
        val t = frame.timeMs.toDouble()
        val env = TextLayoutHelper.fadeEnvelope(
            timeMs = t,
            startMs = startMs,
            endMs = endMs,
            enterFadeMs = 1L,
            exitFadeMs = MotionSpec.EXIT_FADE_DURATION_MS
        )
        if (env <= 0.001f) return

        var cursorY = anchorY
        var maxBlockW = 0f

        // 1. Expressive italic lead-in (lowercase)
        if (leadWords.isNotEmpty()) {
            val lw = leadWords.first()
            if (t >= lw.startMs.toDouble()) {
                val frac = ((t - lw.startMs) / 260.0).toFloat().coerceIn(0f, 1f)
                val eased = EasingCurve.EaseOut.sample(frac)
                val txt = lw.text.lowercase(Locale.getDefault())
                val w = leadPaint.measureText(txt)
                maxBlockW = maxOf(maxBlockW, w)
                val fm = leadPaint.fontMetrics
                val x = if (alignRight) frame.safeRight - w else frame.safeLeft + 10f
                val baseY = cursorY - fm.ascent
                leadPaint.color = MotionColorMath.withAlpha(inkColor, eased * env * 0.92f)
                transform.withTransform(
                    canvas = canvas,
                    anchorX = x + w * 0.5f,
                    anchorY = baseY + fm.ascent * 0.4f,
                    state = Transform3DState(y = 14f * (1f - eased), scaleX = 0.95f + 0.05f * eased, scaleY = 0.95f + 0.05f * eased, opacity = env),
                    cameraRigState = cameraState
                ) {
                    canvas.drawText(txt, x, baseY, leadPaint)
                }
                cursorY += 72f
            } else {
                cursorY += 72f
            }
        }

        // 2. Optional short pre-hero supporting words (feathered wipe)
        if (preSupportWords.isNotEmpty()) {
            val lineResult = drawFeatheredSupportGroup(canvas, frame, preSupportWords, cursorY, t, env, cameraState)
            cursorY = lineResult.first
            maxBlockW = maxOf(maxBlockW, lineResult.second)
        }

        // 3. Massive ALL-CAPS hero anchor word (`>= 2.5x` caption size)
        if (heroWord != null) {
            val heroText = heroWord.text.uppercase(Locale.getDefault())
            val heroSize = fitSize(heroText, heroPaint, 134f, 64f, frame.safeWidth)
            heroPaint.textSize = heroSize
            val hw = heroPaint.measureText(heroText)
            maxBlockW = maxOf(maxBlockW, hw)
            val fm = heroPaint.fontMetrics
            val x = if (alignRight) frame.safeRight - hw else frame.safeLeft
            val baseY = cursorY - fm.ascent

            if (t >= heroWord.startMs.toDouble()) {
                val frac = ((t - heroWord.startMs) / 200.0).toFloat().coerceIn(0f, 1f)
                val eased = EasingCurve.CubicBezier.AlightMotionOvershoot.sample(frac)
                val flash = (1f - EasingCurve.EaseOut.sample(frac)) * 0.35f
                val alpha = (EasingCurve.EaseOut.sample((frac * 1.6f).coerceIn(0f, 1f)) * env).coerceIn(0f, 1f)
                val scale = 0.88f + 0.12f * eased
                heroPaint.color = MotionColorMath.withAlpha(
                    MotionColorMath.transformColor(accentColor, brightnessBoost = flash),
                    alpha
                )
                transform.withTransform(
                    canvas = canvas,
                    anchorX = x + hw * 0.5f,
                    anchorY = baseY + fm.ascent * 0.38f,
                    state = Transform3DState(scaleX = scale, scaleY = scale, y = 18f * (1f - eased), opacity = alpha),
                    cameraRigState = cameraState
                ) {
                    canvas.drawText(heroText, x, baseY, heroPaint)
                }
            }
            cursorY += heroSize * 1.06f
        }

        // 4. Trailing supporting words (soft feathered gradient wipe, stacked tightly)
        if (postSupportWords.isNotEmpty()) {
            val lineResult = drawFeatheredSupportGroup(canvas, frame, postSupportWords, cursorY, t, env, cameraState)
            cursorY = lineResult.first
            maxBlockW = maxOf(maxBlockW, lineResult.second)
        }

        // 5. Growing accent underline below the poster block
        val ulStart = startMs + 100L
        if (t >= ulStart.toDouble() && maxBlockW > 0f) {
            val growFrac = ((t - ulStart) / MotionSpec.UNDERLINE_GROW_MS.toDouble()).toFloat().coerceIn(0f, 1f)
            val easedGrow = EasingCurve.CubicBezier.AlightMotionSnappy.sample(growFrac)
            val ulW = minOf(maxOf(maxBlockW * 0.56f, 180f), frame.safeWidth) * easedGrow
            val ulLeft = if (alignRight) frame.safeRight - ulW else frame.safeLeft
            val ulTop = cursorY + 24f
            underlinePaint.color = MotionColorMath.withAlpha(accentColor, env)
            transform.withTransform(
                canvas = canvas,
                anchorX = ulLeft,
                anchorY = ulTop,
                state = Transform3DState(opacity = env),
                cameraRigState = cameraState
            ) {
                canvas.drawRoundRect(ulLeft, ulTop, ulLeft + ulW, ulTop + 6f, 3f, 3f, underlinePaint)
            }
        }
    }

    private fun drawFeatheredSupportGroup(
        canvas: Canvas,
        frame: VideoFrameContext,
        group: List<TimedWord>,
        startY: Float,
        t: Double,
        env: Float,
        cameraState: Transform3DState?
    ): Pair<Float, Float> {
        val display = group.map { it.copy(text = it.text.uppercase(Locale.getDefault())) }
        val spaceW = supportPaint.measureText(" ")
        val lines = TextLayoutHelper.wrapWords(
            words = display,
            measureWidth = { supportPaint.measureText(it) },
            spaceWidth = spaceW,
            maxWidthPx = frame.safeWidth * 0.92f
        )
        val fm = supportPaint.fontMetrics
        val lineH = supportPaint.textSize * 1.18f
        var maxW = 0f

        for ((idx, line) in lines.withIndex()) {
            maxW = maxOf(maxW, line.totalWidthPx)
            val lineStartMs = line.words.first().word.startMs
            if (t < lineStartMs.toDouble()) continue
            val lineText = line.words.joinToString(" ") { it.word.text }
            val lineW = line.totalWidthPx
            val x = if (alignRight) frame.safeRight - lineW else frame.safeLeft
            val baseY = startY + idx * lineH - fm.ascent

            val frac = ((t - lineStartMs) / 310.0).toFloat().coerceIn(0f, 1f)
            val eased = EasingCurve.CubicBezier.AlightMotionSnappy.sample(frac)
            supportPaint.color = MotionColorMath.withAlpha(inkColor, env)

            if (eased >= 0.995f) {
                transform.withTransform(
                    canvas = canvas,
                    anchorX = x + lineW * 0.5f,
                    anchorY = baseY + fm.ascent * 0.4f,
                    state = Transform3DState(opacity = env),
                    cameraRigState = cameraState
                ) {
                    canvas.drawText(lineText, x, baseY, supportPaint)
                }
            } else {
                val pad = 16f
                val l = x - pad
                val r = x + lineW + pad
                val top = baseY + fm.ascent - pad
                val bot = baseY + fm.descent + pad
                val feather = maxOf(56f, lineW * 0.28f)
                val edge = l + (r - l + feather) * eased
                val save = canvas.saveLayer(l, top, r, bot, null)
                transform.withTransform(
                    canvas = canvas,
                    anchorX = x + lineW * 0.5f,
                    anchorY = baseY + fm.ascent * 0.4f,
                    state = Transform3DState(y = 6f * (1f - eased), opacity = env),
                    cameraRigState = cameraState
                ) {
                    canvas.drawText(lineText, x, baseY, supportPaint)
                }
                maskPaint.shader = LinearGradient(
                    edge - feather, 0f, edge, 0f,
                    Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP
                )
                canvas.drawRect(l, top, r, bot, maskPaint)
                maskPaint.shader = null
                canvas.restoreToCount(save)
            }
        }
        return (startY + lines.size * lineH + 10f) to maxW
    }

    private fun fitSize(text: String, paint: Paint, desired: Float, minSize: Float, maxW: Float): Float {
        var size = desired
        paint.textSize = size
        while (size > minSize && paint.measureText(text) > maxW) {
            size -= 4f
            paint.textSize = size
        }
        return size
    }

    companion object {
        private val STOPWORDS = setOf(
            "a", "an", "the", "is", "are", "was", "were", "be", "to", "of", "in", "on", "at",
            "for", "and", "or", "but", "it", "this", "that", "your", "you", "we", "i",
            "ka", "ki", "ke", "ko", "hai", "hain", "aur", "me", "mein", "se", "par", "ye", "ho", "toh"
        )

        private fun pickHeroIndex(words: List<TimedWord>): Int {
            if (words.size <= 1) return 0
            val explicit = words.indexOfFirst { it.isAccent || it.isHero }
            if (explicit >= 0) return explicit
            return words.indices.maxByOrNull { idx ->
                val clean = words[idx].text.trim { !it.isLetterOrDigit() }.lowercase(Locale.ROOT)
                val penalty = if (clean in STOPWORDS) -100 else 0
                val leadPenalty = if (idx == 0 && words.size >= 3) -2 else 0
                clean.length + penalty + leadPenalty
            } ?: 0
        }
    }
}
