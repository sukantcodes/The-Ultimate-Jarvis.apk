package com.jarvis.assistant.video.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.jarvis.assistant.video.engine.VideoFrameContext
import com.jarvis.assistant.video.motion.Canvas3DTransform
import com.jarvis.assistant.video.motion.EasingCurve
import com.jarvis.assistant.video.motion.MotionColorMath
import com.jarvis.assistant.video.motion.MotionSpec
import com.jarvis.assistant.video.motion.Transform3DState
import java.io.File
import java.util.Locale
import kotlin.math.sin

/**
 * Reference 2 (`typography_4k`) inspired alternating Left/Right split-composition panel:
 * - One side renders a sleek editorial visual panel:
 *   - If Sukant supplied a portrait/image via Skill Library or attachment (`portraitPath`), displays
 *     it softly framed with parallax zoom & feathered scrim (never cheap distorted cropping).
 *   - Otherwise renders a crafted editorial graphic panel (oversized translucent phrase numeral,
 *     arched window line, and layered palette glow — zero cheap cartoon puppets!).
 * - Opposite side renders 3-tier emotional typography (italic serif connector + heavy ALL-CAPS
 *   punch word in palette accent + muted secondary tail words) using `SOFT_GHOST_SETTLE` synced
 *   strictly to each word's exact voice `startMs`.
 */
class SplitEditorialSceneComponent(
    override val id: String,
    private val phraseIndex: Int,
    private val words: List<TimedWord>,
    private val startMs: Long,
    private val endMs: Long,
    private val textColor: Int,
    private val accentColor: Int,
    private val backgroundColor: Int,
    private val displayTypeface: Typeface,
    private val editorialItalicTypeface: Typeface,
    private val portraitPath: String? = null
) : VideoComponent {

    private val transform = Canvas3DTransform()
    private val textOnLeft: Boolean = (phraseIndex % 2 == 0)

    private val archFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val archStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val numeralPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = displayTypeface
        textSize = 230f
        textAlign = Paint.Align.CENTER
        letterSpacing = -0.04f
    }
    private val scriptPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = editorialItalicTypeface
        textSkewX = -0.22f
        textSize = 54f
        textAlign = Paint.Align.LEFT
    }
    private val punchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = displayTypeface
        textSize = 104f
        letterSpacing = -0.03f
        textAlign = Paint.Align.LEFT
    }
    private val tailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = displayTypeface
        textSize = 42f
        letterSpacing = 0.04f
        textAlign = Paint.Align.LEFT
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val clipPath = Path()
    private val panelRect = RectF()

    @Volatile
    private var cachedPortrait: Bitmap? = null
    private var attemptedLoad = false

    override fun draw(canvas: Canvas, frame: VideoFrameContext, cameraState: Transform3DState?) {
        if (words.isEmpty()) return
        val t = frame.timeMs.toDouble()
        val env = TextLayoutHelper.fadeEnvelope(
            timeMs = t,
            startMs = startMs,
            endMs = endMs,
            enterFadeMs = 160L,
            exitFadeMs = MotionSpec.EXIT_FADE_DURATION_MS
        )
        if (env <= 0.001f) return

        val sec = frame.timeMs / 1000.0
        val centerSplitX = frame.width * 0.5f
        val topArea = frame.height * 0.18f
        val bottomArea = frame.height * 0.72f
        val visualW = (frame.safeWidth * 0.44f)
        val visualLeft = if (textOnLeft) frame.safeRight - visualW else frame.safeLeft
        val visualRight = visualLeft + visualW
        val textLeft = if (textOnLeft) frame.safeLeft else centerSplitX + 20f
        val textMaxW = (frame.safeWidth * 0.49f).coerceAtLeast(320f)

        // 1. Visual Half (Portrait cutout from Skill Library OR luxury editorial arch + numeral)
        panelRect.set(visualLeft, topArea + 40f, visualRight, bottomArea - 30f)
        val cornerR = visualW * 0.5f
        val enterFrac = ((t - startMs) / 380.0).toFloat().coerceIn(0f, 1f)
        val spring = EasingCurve.Spring.Gentle.sample(enterFrac)
        val driftX = (if (textOnLeft) 1f else -1f) * 28f * (1f - spring)
        val breathe = 1.0f + 0.02f * sin(sec * 1.1).toFloat()

        transform.withTransform(
            canvas = canvas,
            anchorX = panelRect.centerX(),
            anchorY = panelRect.centerY(),
            state = Transform3DState(x = driftX, scaleX = 0.96f + 0.04f * spring, scaleY = 0.96f + 0.04f * spring, opacity = env),
            cameraRigState = cameraState
        ) {
            clipPath.reset()
            clipPath.addRoundRect(
                panelRect,
                floatArrayOf(cornerR, cornerR, cornerR, cornerR, 36f, 36f, 36f, 36f),
                Path.Direction.CW
            )

            archFillPaint.shader = LinearGradient(
                panelRect.left, panelRect.top, panelRect.right, panelRect.bottom,
                MotionColorMath.withAlpha(accentColor, 0.22f * env),
                MotionColorMath.withAlpha(backgroundColor, 0.55f * env),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(clipPath, archFillPaint)
            archFillPaint.shader = null

            val bmp = loadPortraitIfPresent()
            if (bmp != null && !bmp.isRecycled) {
                val save = canvas.save()
                canvas.clipPath(clipPath)
                val scale = maxOf(panelRect.width() / bmp.width, panelRect.height() / bmp.height) * breathe
                val dw = bmp.width * scale
                val dh = bmp.height * scale
                val dl = panelRect.centerX() - dw * 0.5f
                val dt = panelRect.centerY() - dh * 0.5f
                val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (env * 245f).toInt().coerceIn(0, 255)
                }
                canvas.drawBitmap(bmp, null, RectF(dl, dt, dl + dw, dt + dh), imgPaint)
                canvas.restoreToCount(save)
            } else {
                // Editorial giant numeral + delicate architectural lines (no cheap cartoon faces)
                val num = String.format(Locale.US, "%02d", (phraseIndex + 1) % 100)
                numeralPaint.color = MotionColorMath.withAlpha(accentColor, env * 0.26f)
                val nFm = numeralPaint.fontMetrics
                canvas.drawText(num, panelRect.centerX(), panelRect.centerY() - (nFm.ascent + nFm.descent) * 0.5f, numeralPaint)

                // Subtle accent horizon tick inside arch
                linePaint.color = MotionColorMath.withAlpha(textColor, env * 0.24f)
                val barW = panelRect.width() * 0.42f
                canvas.drawRoundRect(
                    panelRect.centerX() - barW * 0.5f,
                    panelRect.centerY() + 140f,
                    panelRect.centerX() + barW * 0.5f,
                    panelRect.centerY() + 144f,
                    2f, 2f, linePaint
                )
            }

            archStrokePaint.color = MotionColorMath.withAlpha(accentColor, env * 0.45f)
            canvas.drawPath(clipPath, archStrokePaint)
        }

        // 2. 3-tier emotional typography stack on the opposite half (synced word-by-word)
        val punchIdx = pickPunchIndex(words)
        val leadGroup = if (punchIdx > 0) words.subList(0, punchIdx) else emptyList()
        val punchWord = words[punchIdx]
        val tailGroup = if (punchIdx + 1 < words.size) words.subList(punchIdx + 1, words.size) else emptyList()

        var cursorY = topArea + 120f

        // Tier 1: Soft italic connector words (crisp text color)
        if (leadGroup.isNotEmpty()) {
            val fm = scriptPaint.fontMetrics
            val lineH = 62f
            val wrapped = TextLayoutHelper.wrapWords(leadGroup, { scriptPaint.measureText(it) }, scriptPaint.measureText(" "), textMaxW)
            for ((li, line) in wrapped.withIndex()) {
                for (pw in line.words) {
                    if (t < pw.word.startMs.toDouble()) continue
                    val f = EasingCurve.EaseOut.sample(((t - pw.word.startMs) / 260.0).toFloat().coerceIn(0f, 1f))
                    scriptPaint.color = MotionColorMath.withAlpha(textColor, f * env * 0.94f)
                    val wx = textLeft + pw.xOffsetFromLineStart
                    val by = cursorY + li * lineH - fm.ascent
                    canvas.drawText(pw.word.text, wx, by + 10f * (1f - f), scriptPaint)
                }
            }
            cursorY += wrapped.size * lineH + 14f
        }

        // Tier 2: Bold ALL-CAPS emotional punch word (accent color, >= 2.5x tail/caption size)
        val punchText = punchWord.text.uppercase(Locale.getDefault())
        val punchSize = fitWidth(punchText, punchPaint, 108f, 54f, textMaxW)
        punchPaint.textSize = punchSize
        val pFm = punchPaint.fontMetrics
        if (t >= punchWord.startMs.toDouble()) {
            val f = EasingCurve.EaseOut.sample(((t - punchWord.startMs) / 220.0).toFloat().coerceIn(0f, 1f))
            val by = cursorY - pFm.ascent
            val pw = punchPaint.measureText(punchText)
            punchPaint.color = MotionColorMath.withAlpha(accentColor, f * env)
            transform.withTransform(
                canvas = canvas,
                anchorX = textLeft + pw * 0.5f,
                anchorY = by + pFm.ascent * 0.4f,
                state = Transform3DState(scaleX = 0.92f + 0.08f * f, scaleY = 0.92f + 0.08f * f, y = 12f * (1f - f), opacity = env),
                cameraRigState = cameraState
            ) {
                canvas.drawText(punchText, textLeft, by, punchPaint)
            }
        }
        cursorY += punchSize * 1.12f

        // Growing accent underline tucked directly under the punch word
        val ulStart = startMs + 110L
        if (t >= ulStart.toDouble()) {
            val uf = EasingCurve.CubicBezier.AlightMotionSnappy.sample(((t - ulStart) / MotionSpec.UNDERLINE_GROW_MS.toDouble()).toFloat().coerceIn(0f, 1f))
            val uw = (textMaxW * 0.62f) * uf
            linePaint.color = MotionColorMath.withAlpha(accentColor, env)
            canvas.drawRoundRect(textLeft, cursorY, textLeft + uw, cursorY + 5f, 2.5f, 2.5f, linePaint)
        }
        cursorY += 28f

        // Tier 3: Subdued secondary trailing words (cool soft tint)
        if (tailGroup.isNotEmpty()) {
            val tFm = tailPaint.fontMetrics
            val lineH = 52f
            val tailDisplay = tailGroup.map { it.copy(text = it.text.uppercase(Locale.getDefault())) }
            val wrapped = TextLayoutHelper.wrapWords(tailDisplay, { tailPaint.measureText(it) }, tailPaint.measureText(" "), textMaxW)
            for ((li, line) in wrapped.withIndex()) {
                for (pw in line.words) {
                    if (t < pw.word.startMs.toDouble()) continue
                    val f = EasingCurve.EaseOut.sample(((t - pw.word.startMs) / 260.0).toFloat().coerceIn(0f, 1f))
                    tailPaint.color = MotionColorMath.withAlpha(textColor, f * env * 0.64f)
                    canvas.drawText(pw.word.text, textLeft + pw.xOffsetFromLineStart, cursorY + li * lineH - tFm.ascent + 8f * (1f - f), tailPaint)
                }
            }
        }
    }

    private fun loadPortraitIfPresent(): Bitmap? {
        if (attemptedLoad) return cachedPortrait
        attemptedLoad = true
        val p = portraitPath?.trim().orEmpty()
        if (p.isEmpty()) return null
        val f = File(p)
        if (!f.isFile || !f.canRead() || f.extension.lowercase(Locale.ROOT) !in setOf("png", "jpg", "jpeg", "webp")) {
            return null
        }
        cachedPortrait = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 720 && bounds.outHeight / (sample * 2) >= 960) sample *= 2
            BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
        return cachedPortrait
    }

    fun release() {
        runCatching { cachedPortrait?.let { if (!it.isRecycled) it.recycle() } }
        cachedPortrait = null
    }

    private fun fitWidth(text: String, paint: Paint, desired: Float, minSize: Float, maxW: Float): Float {
        var s = desired
        paint.textSize = s
        while (s > minSize && paint.measureText(text) > maxW) {
            s -= 4f
            paint.textSize = s
        }
        return s
    }

    companion object {
        private val STOPWORDS = setOf(
            "a", "an", "the", "is", "are", "was", "were", "to", "of", "in", "on", "at", "for",
            "and", "or", "but", "it", "this", "that", "ka", "ki", "ke", "ko", "hai", "aur", "me", "mein", "se"
        )

        private fun pickPunchIndex(words: List<TimedWord>): Int {
            if (words.size <= 1) return 0
            val explicit = words.indexOfFirst { it.isAccent || it.isHero }
            if (explicit >= 0) return explicit
            return words.indices.maxByOrNull { i ->
                val clean = words[i].text.trim { !it.isLetterOrDigit() }.lowercase(Locale.ROOT)
                (if (clean in STOPWORDS) -100 else 0) + clean.length
            } ?: 0
        }
    }
}
