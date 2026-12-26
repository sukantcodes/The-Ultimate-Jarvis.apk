package com.jarvis.assistant.ui.call

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.call.lipsync.CallAnimationSpec
import com.jarvis.assistant.ui.call.lipsync.CallState
import com.jarvis.assistant.ui.call.lipsync.Viseme
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.GlassMotion
import com.jarvis.assistant.ui.chat.PetAnimationManager
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Flagship zero-lag Live Call companion stage.
 *
 * Replaces stacked H.264 MediaPlayer TextureViews + `getBitmap()` GPU stalls + drifting
 * mouth-patch ovals with ONE unified 60/120fps hardware-accelerated Canvas view:
 * - Renders the user's chosen transparent mouthless Jolly portrait (`Red`, `Powder Blue`,
 *   or `Beige`) inside a soft theme-synchronized liquid-glass circular medallion (zero harsh
 *   white/black slab, zero letterbox bars, zero color jump when changing pet colour).
 * - Draws live, razor-sharp, 1:1-locked eyes (natural random blinking with per-eye sampled
 *   feathered eyelids, happy crescent eyes, sleepy muted lids, subtle thinking glint shift)
 *   and expressive studio-quality mouth shapes (`SILENCE`, `AA`, `OO`, `EE`, `FV`/`SZ`, `MBP`,
 *   `TH`, `RL`) in the exact same transform matrix — 0.000px drift forever.
 * - Integrates concentric voice-reactive halo rings & soft localized aura right around the
 *   medallion in a single vsync pass (zero competing animation loops, zero full-screen alpha
 *   recomposite, zero per-frame allocations).
 * - Strictly dynamic theme tokens via [ChatThemeColors] (zero static hex colors).
 */
class CallPetStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    // Canonical coordinates shared identically by all 3 normalized 480x480 portrait WebPs.
    private companion object {
        const val LEFT_EYE_X = 0.371f
        const val LEFT_EYE_Y = 0.390f
        const val RIGHT_EYE_X = 0.629f
        const val RIGHT_EYE_Y = 0.390f
        const val EYE_RADIUS_NORM = 0.0272f
        const val EYE_DIST_NORM = 0.258f
        const val MOUTH_X = 0.503f
        const val MOUTH_Y = 0.451f

        const val PORTRAIT_PAD_FRACTION = 0.14f // Reserves generous halo ring space around medallion
        const val PET_CONTENT_SCALE = 0.94f // Breathing room above Jolly's fuzzy head
        const val PET_CONTENT_OFFSET_Y = 0.055f // Tuck shoulders smoothly into bottom arc
    }

    /** Optional hook invoked once per vsync while attached so lip-sync stays on ONE loop. */
    var onAnimationTick: ((nowMs: Long) -> Unit)? = null

    private val density = resources.displayMetrics.density

    // Reusable paints & geometry (zero allocations inside onDraw).
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val medallionFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val medallionRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val lidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val eyeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val blushPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val mouthFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val mouthStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val teethPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tonguePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val clipPath = Path()
    private val mouthPath = Path()
    private val eyeArcPath = Path()
    private val petDstRect = RectF()
    private val detailRect = RectF()

    // Cached shaders rebuilt only on size/theme change.
    private var cachedMedallionR = -1f
    private var cachedMedallionThemeSig = 0
    private var cachedAuraRadius = -1f
    private var cachedAuraColor = 0
    private var auraShader: RadialGradient? = null
    private var medallionShader: LinearGradient? = null
    private var leftLidShader: RadialGradient? = null
    private var rightLidShader: RadialGradient? = null
    private var blushShader: RadialGradient? = null
    private var cachedLidRadius = -1f
    private var cachedBlushRadius = -1f

    // Portrait bitmap & per-eye sampled tones (zero static hex).
    private var activeColour: PetAnimationManager.PetColour? = null
    private var portraitBitmap: Bitmap? = null
    private var leftLidColor = 0
    private var rightLidColor = 0
    private var faceInkColor = 0
    private var cavityColor = 0
    private var tongueColor = 0
    private var teethColor = 0
    private var blushColor = 0

    // Theme colours
    private var accentColor = 0
    private var secondaryColor = 0
    private var errorColor = 0
    private var warningColor = 0
    private var glassStartColor = 0
    private var glassEndColor = 0
    private var borderColor = 0
    private var isLight = false

    // Live state & lip-sync parameters
    private var callState: CallState = CallState.CONNECTING
    private var isMuted = false
    private var pipMode = false
    private var targetLevel = 0f
    private var smoothLevel = 0f

    private var mouthOpen = Viseme.SILENCE.open
    private var mouthWidth = Viseme.SILENCE.width
    private var mouthRound = Viseme.SILENCE.round
    private var mouthTeeth = 0f
    private var mouthTongue = 0f

    // Motion & gesture state
    private var running = false
    private var lastFrameMs = 0L
    private var animPhase = 0f
    private var curTilt = 0f
    private var targetTilt = 0f
    private var curScale = 1f
    private var targetScale = 1f
    private var curOffsetY = 0f
    private var targetOffsetY = 0f
    private var happyUntilMs = 0L
    private var waveUntilMs = 0L
    private var bounceUntilMs = 0L
    private var surprisedUntilMs = 0L
    private var currentRingColor = 0
    private var targetRingColor = 0
    private var ringColorReady = false

    // Natural independent blinking state
    private var nextBlinkMs = 0L
    private var blinkStartMs = -1L
    private var blinkAmount = 0f // 0 = open, 1 = closed

    private val colourListener: (PetAnimationManager.PetColour) -> Unit = { colour ->
        post { loadPortrait(colour) }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!running || !isAttachedToWindow || !isShown) {
                running = false
                return
            }
            val now = SystemClock.uptimeMillis()
            val dt = if (lastFrameMs > 0L) (now - lastFrameMs).coerceIn(4L, 50L) / 1000f else 0.016f
            lastFrameMs = now

            onAnimationTick?.invoke(now)
            stepMotion(now, dt)
            invalidate()
            postOnAnimation(this)
        }
    }

    init {
        refreshTheme()
        loadPortrait(PetAnimationManager.current(context))
        scheduleNextBlink(SystemClock.uptimeMillis())
    }

    fun refreshTheme() {
        accentColor = ChatThemeColors.accent(context)
        secondaryColor = ChatThemeColors.secondary(context)
        errorColor = ChatThemeColors.error(context)
        warningColor = ChatThemeColors.warning(context)
        glassStartColor = ChatThemeColors.attr(context, R.attr.themeCardGlassStart, ChatThemeColors.sheetCardFillColor(context))
        glassEndColor = ChatThemeColors.attr(context, R.attr.themeCardGlassEnd, ChatThemeColors.sheetSurfaceColor(context))
        borderColor = ChatThemeColors.cardBorder(context)
        isLight = ChatThemeColors.isLight(context)
        deriveFaceTones()
        ringColorReady = false
        cachedMedallionThemeSig = 0
        cachedAuraColor = 0
        cachedBlushRadius = -1f
        invalidate()
    }

    fun setPipMode(enabled: Boolean) {
        if (pipMode == enabled) return
        pipMode = enabled
        cachedMedallionR = -1f
        invalidate()
    }

    fun setCallState(state: CallState, muted: Boolean) {
        val changed = callState != state || isMuted != muted
        callState = state
        isMuted = muted
        if (!changed) return
        val now = SystemClock.uptimeMillis()
        when (state) {
            CallState.CONNECTING -> {
                targetTilt = 0f
                waveUntilMs = now + 1100L
            }
            CallState.LISTENING -> targetTilt = CallAnimationSpec.LISTENING_TILT_DEG * 0.85f
            CallState.THINKING -> targetTilt = CallAnimationSpec.THINKING_TILT_DEG
            CallState.SPEAKING -> targetTilt = 0f
            CallState.INTERRUPTED -> {
                targetTilt = CallAnimationSpec.LISTENING_TILT_DEG * 0.6f
                surprisedUntilMs = now + 380L
                blinkStartMs = now
            }
            CallState.MUTED -> targetTilt = -1.2f
            CallState.ERROR -> targetTilt = CallAnimationSpec.ERROR_DROOP_DEG
            CallState.ENDED -> {
                targetTilt = 0f
                waveUntilMs = now + 900L
            }
        }
        invalidate()
    }

    fun setVoiceLevel(rawLevel: Float) {
        targetLevel = if (isMuted) 0f else LiveCallController.ringAmplitude(rawLevel)
    }

    fun setMouth(open: Float, width: Float, round: Float, teeth: Float, tongue: Float) {
        mouthOpen = open.coerceIn(0f, 1f)
        mouthWidth = width.coerceIn(0f, 1f)
        mouthRound = round.coerceIn(0f, 1f)
        mouthTeeth = teeth.coerceIn(0f, 1f)
        mouthTongue = tongue.coerceIn(0f, 1f)
    }

    fun triggerHappyReaction(durationMs: Long = 1350L) {
        val now = SystemClock.uptimeMillis()
        happyUntilMs = now + durationMs
        bounceUntilMs = now + 650L
        ensureRunning()
    }

    fun triggerWave() {
        val now = SystemClock.uptimeMillis()
        waveUntilMs = now + 950L
        bounceUntilMs = now + 450L
        ensureRunning()
    }

    fun triggerTapBounce() {
        val now = SystemClock.uptimeMillis()
        bounceUntilMs = now + 520L
        happyUntilMs = maxOf(happyUntilMs, now + 560L)
        ensureRunning()
    }

    fun loadPortrait(colour: PetAnimationManager.PetColour) {
        if (colour == activeColour && portraitBitmap != null && portraitBitmap?.isRecycled == false) return
        activeColour = colour
        val resId = when (colour) {
            PetAnimationManager.PetColour.RED -> R.drawable.jolly_call_portrait_red
            PetAnimationManager.PetColour.POWDER_BLUE -> R.drawable.jolly_call_portrait_blue
            PetAnimationManager.PetColour.BEIGE -> R.drawable.jolly_call_portrait_beige
        }
        val decoded = runCatching {
            BitmapFactory.decodeResource(resources, resId, BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        }.getOrNull()
        val old = portraitBitmap
        portraitBitmap = decoded
        if (old != null && old !== decoded && !old.isRecycled) {
            old.recycle()
        }
        sampleEyelidColors(decoded)
        deriveFaceTones()
        cachedLidRadius = -1f
        invalidate()
    }

    private fun sampleEyelidColors(bmp: Bitmap?) {
        val fallback = if (isLight) {
            ColorUtils.blendARGB(ChatThemeColors.opaqueThemeBase(context), ChatThemeColors.textPrimary(context), 0.08f)
        } else {
            ColorUtils.blendARGB(ChatThemeColors.textPrimary(context), errorColor, 0.08f)
        }
        if (bmp == null || bmp.isRecycled || bmp.width < 32 || bmp.height < 32) {
            leftLidColor = fallback
            rightLidColor = fallback
            return
        }
        leftLidColor = samplePatchMedian(bmp, LEFT_EYE_X, LEFT_EYE_Y - EYE_RADIUS_NORM * 2.1f, fallback)
        rightLidColor = samplePatchMedian(bmp, RIGHT_EYE_X, RIGHT_EYE_Y - EYE_RADIUS_NORM * 2.1f, fallback)
        // Sample crisp dark tone straight from the pet's own eye pupil so smile line matches natively!
        val pupil = samplePatchMedian(bmp, LEFT_EYE_X, LEFT_EYE_Y, ChatThemeColors.textPrimary(context))
        faceInkColor = ColorUtils.blendARGB(pupil, errorColor, 0.08f)
    }

    private fun samplePatchMedian(bmp: Bitmap, normX: Float, normY: Float, fallback: Int): Int {
        val cx = (normX * bmp.width).toInt().coerceIn(2, bmp.width - 3)
        val cy = (normY * bmp.height).toInt().coerceIn(2, bmp.height - 3)
        var rSum = 0; var gSum = 0; var bSum = 0; var count = 0
        for (dy in -2..2) {
            for (dx in -2..2) {
                val c = bmp.getPixel(cx + dx, cy + dy)
                if (Color.alpha(c) < 200) continue
                rSum += Color.red(c)
                gSum += Color.green(c)
                bSum += Color.blue(c)
                count++
            }
        }
        return if (count > 0) Color.rgb(rSum / count, gSum / count, bSum / count) else fallback
    }

    private fun deriveFaceTones() {
        val baseInk = if (faceInkColor != 0) faceInkColor else ChatThemeColors.textPrimary(context)
        val baseBg = ChatThemeColors.opaqueThemeBase(context)
        val warmBase = if (isLight) baseInk else ColorUtils.blendARGB(baseBg, baseInk, 0.65f)
        cavityColor = ColorUtils.blendARGB(warmBase, errorColor, 0.24f)
        val brightHighlight = if (isLight) {
            ChatThemeColors.opaqueThemeBase(context)
        } else {
            ChatThemeColors.textPrimary(context)
        }
        teethColor = if (leftLidColor != 0) {
            ColorUtils.blendARGB(leftLidColor, brightHighlight, 0.72f)
        } else {
            brightHighlight
        }
        tongueColor = ColorUtils.blendARGB(errorColor, teethColor, 0.34f)
        blushColor = ColorUtils.blendARGB(errorColor, teethColor, 0.30f)
    }

    private fun scheduleNextBlink(nowMs: Long) {
        val delay = CallAnimationSpec.BLINK_MIN_MS +
            Random.nextLong(CallAnimationSpec.BLINK_MAX_MS - CallAnimationSpec.BLINK_MIN_MS)
        nextBlinkMs = nowMs + delay
    }

    private fun desiredRingColor(): Int = when {
        isMuted || callState == CallState.ERROR -> errorColor
        callState == CallState.INTERRUPTED -> warningColor
        else -> accentColor
    }

    private fun lerpColor(from: Int, to: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val a = (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * k).toInt()
        val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * k).toInt()
        val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * k).toInt()
        val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * k).toInt()
        return Color.argb(a, r, g, b)
    }

    private fun colorDistance(c1: Int, c2: Int): Int =
        abs(Color.red(c1) - Color.red(c2)) +
            abs(Color.green(c1) - Color.green(c2)) +
            abs(Color.blue(c1) - Color.blue(c2))

    private fun stepMotion(nowMs: Long, dt: Float) {
        val animate = GlassMotion.animationsOn(this)
        val levelGain = if (targetLevel > smoothLevel) 0.42f else 0.16f
        smoothLevel += (targetLevel - smoothLevel) * levelGain
        val wantedRing = desiredRingColor()
        targetRingColor = wantedRing
        if (!ringColorReady || currentRingColor == 0 || !animate) {
            currentRingColor = wantedRing
            ringColorReady = true
        } else if (currentRingColor != wantedRing) {
            currentRingColor = if (colorDistance(currentRingColor, wantedRing) <= 6) {
                wantedRing
            } else {
                lerpColor(currentRingColor, wantedRing, (dt * 7.5f).coerceIn(0f, 1f))
            }
        }
        if (!animate) {
            blinkAmount = 0f
            curTilt = 0f
            curScale = 1f
            curOffsetY = 0f
            return
        }

        val speaking = callState == CallState.SPEAKING && !isMuted
        animPhase += dt * if (speaking) 4.4f else 1.5f

        // Smooth natural blinking
        if (blinkStartMs < 0L && nowMs >= nextBlinkMs) {
            blinkStartMs = nowMs
        }
        if (blinkStartMs >= 0L) {
            val elapsed = nowMs - blinkStartMs
            val dur = CallAnimationSpec.BLINK_DURATION_MS.toFloat()
            if (elapsed >= dur) {
                blinkStartMs = -1L
                blinkAmount = 0f
                scheduleNextBlink(nowMs)
            } else {
                val p = elapsed / dur
                blinkAmount = sin(p * Math.PI).toFloat().coerceIn(0f, 1f)
            }
        } else {
            blinkAmount = 0f
        }

        // Compute organic composite tilt / bounce / breathing (single smooth spring path).
        val breath = sin((nowMs / 1550.0)).toFloat()
        var wantedTilt = targetTilt + breath * 1.1f
        var wantedScale = 1f + breath * 0.012f
        var wantedY = breath * 2.2f * density

        if (speaking) {
            wantedTilt += sin(animPhase * 1.35f) * (1.2f + smoothLevel * 2.8f)
            wantedY -= smoothLevel * 4.5f * density * (0.45f + 0.55f * sin(animPhase * 2.0f))
            wantedScale += smoothLevel * 0.022f
        } else if (callState == CallState.ERROR) {
            wantedY += 3.5f * density
            wantedScale *= 0.985f
        }

        if (nowMs < waveUntilMs) {
            val t = (waveUntilMs - nowMs) / 950f
            wantedTilt += sin(t * Math.PI * 3.0).toFloat() * 6.5f * t
        }
        if (nowMs < bounceUntilMs) {
            val t = (bounceUntilMs - nowMs) / 520f
            val env = sin(t * Math.PI).toFloat()
            wantedY -= env * 10f * density
            wantedScale += env * 0.045f
        }

        targetScale = wantedScale
        targetOffsetY = wantedY
        val k = (dt * 12f).coerceIn(0f, 1f)
        curTilt += (wantedTilt - curTilt) * k
        curScale += (targetScale - curScale) * k
        curOffsetY += (targetOffsetY - curOffsetY) * k
    }

    private fun ensureRunning() {
        if (running || !isAttachedToWindow || !isShown) return
        running = true
        lastFrameMs = 0L
        postOnAnimation(ticker)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        PetAnimationManager.addListener(colourListener)
        loadPortrait(PetAnimationManager.current(context))
        refreshTheme()
        ensureRunning()
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(ticker)
        PetAnimationManager.removeListener(colourListener)
        val bmp = portraitBitmap
        portraitBitmap = null
        if (bmp != null && !bmp.isRecycled) bmp.recycle()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) {
            ensureRunning()
        } else {
            running = false
            removeCallbacks(ticker)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val minSide = min(w, h)
        val padFrac = if (pipMode) 0.06f else PORTRAIT_PAD_FRACTION
        val medallionR = (minSide * 0.5f * (1f - padFrac)).coerceAtLeast(16f * density)
        val maxHaloR = minSide * 0.5f - 2f * density
        val now = SystemClock.uptimeMillis()
        val activeRingColor = if (ringColorReady && currentRingColor != 0) currentRingColor else desiredRingColor()
        val amp = if (isMuted) 0f else smoothLevel
        val breath = (0.5f + 0.5f * sin((now / 1450.0)).toFloat())

        // 1. Soft localized radial voice-reactive aura behind the medallion (zero full-screen alpha layer!).
        if (!pipMode) {
            val auraR = (medallionR * (1.28f + amp * 0.14f)).coerceAtMost(maxHaloR * 1.18f)
            val needAuraRebuild = auraShader == null ||
                abs(auraR - cachedAuraRadius) > 2f ||
                colorDistance(cachedAuraColor, activeRingColor) > 36 ||
                (activeRingColor == targetRingColor && cachedAuraColor != activeRingColor)
            if (needAuraRebuild) {
                cachedAuraRadius = auraR
                cachedAuraColor = activeRingColor
                auraShader = RadialGradient(
                    cx, cy, auraR,
                    intArrayOf(
                        ColorUtils.setAlphaComponent(activeRingColor, if (isLight) 70 else 96),
                        ColorUtils.setAlphaComponent(secondaryColor, if (isLight) 26 else 42),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.56f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            auraPaint.shader = auraShader
            auraPaint.alpha = (130 + amp * 125).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, auraR, auraPaint)

            // 2. Crisp concentric halo rings hugging the circular medallion.
            val ringGap = (maxHaloR - medallionR).coerceAtLeast(4f * density)
            val r1 = medallionR + (4f * density + amp * ringGap * 0.42f + breath * 2f * density).coerceAtMost(ringGap * 0.46f)
            val r2 = medallionR + (9f * density + amp * ringGap * 0.72f + breath * 3.5f * density).coerceAtMost(ringGap * 0.80f)
            val r3 = medallionR + (14f * density + amp * ringGap * 0.96f).coerceAtMost(ringGap)

            ringPaint.strokeWidth = (2.0f + amp * 1.4f) * density
            ringPaint.color = ColorUtils.setAlphaComponent(activeRingColor, (if (isMuted) 95 else (92 + amp * 125).toInt()).coerceIn(0, 255))
            canvas.drawCircle(cx, cy, r1, ringPaint)

            ringPaint.strokeWidth = 1.3f * density
            ringPaint.color = ColorUtils.setAlphaComponent(activeRingColor, (if (isMuted) 36 else (46 + amp * 82).toInt()).coerceIn(0, 255))
            canvas.drawCircle(cx, cy, r2, ringPaint)

            if (!isMuted && amp > 0.04f) {
                ringPaint.strokeWidth = 1.0f * density
                ringPaint.color = ColorUtils.setAlphaComponent(secondaryColor, (18 + amp * 64).toInt().coerceIn(0, 255))
                canvas.drawCircle(cx, cy, r3, ringPaint)
            }
        }

        // 3. Liquid-glass circular medallion background.
        val themeSig = glassStartColor xor (glassEndColor shl 3) xor (activeRingColor shl 5)
        if (medallionShader == null || abs(medallionR - cachedMedallionR) > 1f || cachedMedallionThemeSig != themeSig) {
            cachedMedallionR = medallionR
            cachedMedallionThemeSig = themeSig
            val topTint = ColorUtils.blendARGB(glassStartColor, accentColor, if (isLight) 0.14f else 0.20f)
            val botTint = ColorUtils.blendARGB(glassEndColor, secondaryColor, if (isLight) 0.09f else 0.16f)
            medallionShader = LinearGradient(
                cx, cy - medallionR, cx, cy + medallionR,
                intArrayOf(
                    ColorUtils.setAlphaComponent(topTint, if (isLight) 225 else 218),
                    ColorUtils.setAlphaComponent(botTint, if (isLight) 235 else 230)
                ),
                null,
                Shader.TileMode.CLAMP
            )
        }
        medallionFillPaint.shader = medallionShader
        canvas.drawCircle(cx, cy, medallionR, medallionFillPaint)

        // 4. Clipped pet + locked eyes + razor-sharp lip-sync mouth inside the medallion.
        clipPath.reset()
        val innerR = medallionR - (if (pipMode) 1.5f else 2.0f) * density
        clipPath.addCircle(cx, cy, innerR, Path.Direction.CW)

        val clipSave = canvas.save()
        canvas.clipPath(clipPath)

        val bmp = portraitBitmap
        val petSize = medallionR * 2f * PET_CONTENT_SCALE
        val baseLeft = cx - petSize * 0.5f
        val baseTop = cy - petSize * 0.5f + petSize * PET_CONTENT_OFFSET_Y + curOffsetY
        petDstRect.set(baseLeft, baseTop, baseLeft + petSize, baseTop + petSize)

        // Transform pivoted at the pet's shoulders so head sway/tilt feels weighty and alive.
        val pivotX = cx
        val pivotY = baseTop + petSize * 0.78f
        canvas.translate(pivotX, pivotY)
        canvas.rotate(curTilt)
        canvas.scale(curScale, curScale)
        canvas.translate(-pivotX, -pivotY)

        if (bmp != null && !bmp.isRecycled) {
            canvas.drawBitmap(bmp, null, petDstRect, bitmapPaint)
        }

        // Subtle warm blush pulse when speaking loudly or happy
        val happy = now < happyUntilMs
        val blushBoost = (if (happy) 0.42f else 0f) + (if (callState == CallState.SPEAKING) amp * 0.28f else 0f)
        if (blushBoost > 0.04f) {
            val br = petSize * 0.095f
            if (blushShader == null || abs(br - cachedBlushRadius) > 1f) {
                cachedBlushRadius = br
                blushShader = RadialGradient(
                    0f, 0f, br,
                    intArrayOf(ColorUtils.setAlphaComponent(blushColor, 150), Color.TRANSPARENT),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            blushPaint.shader = blushShader
            blushPaint.alpha = (blushBoost * 255f).toInt().coerceIn(0, 140)
            val lx = petDstRect.left + (LEFT_EYE_X - 0.055f) * petSize
            val rx = petDstRect.left + (RIGHT_EYE_X + 0.055f) * petSize
            val by = petDstRect.top + (MOUTH_Y - 0.008f) * petSize
            drawCenteredShader(canvas, lx, by, br, blushPaint)
            drawCenteredShader(canvas, rx, by, br, blushPaint)
        }

        // Live expressive eyes (blink, happy crescents, sleepy muted lids, thinking glint).
        drawEyes(canvas, petDstRect, petSize, now, happy)

        // Live 1:1-locked mouth (zero smudge patch, zero double-mouth, razor-sharp!).
        drawMouth(canvas, petDstRect, petSize, happy)

        canvas.restoreToCount(clipSave)

        // 5. Crisp theme-synchronized glass rim highlight around the medallion.
        medallionRimPaint.strokeWidth = (if (pipMode) 1.8f else 1.6f) * density
        val rimAlpha = when {
            pipMode -> 215
            callState == CallState.SPEAKING -> (155 + amp * 90).toInt().coerceIn(0, 255)
            isMuted -> 165
            else -> 130
        }
        val rimTint = if (pipMode || callState == CallState.SPEAKING || isMuted) {
            ColorUtils.blendARGB(borderColor, activeRingColor, if (isMuted) 0.7f else 0.55f)
        } else {
            ColorUtils.blendARGB(borderColor, activeRingColor, 0.25f)
        }
        medallionRimPaint.color = ColorUtils.setAlphaComponent(rimTint, rimAlpha)
        canvas.drawCircle(cx, cy, medallionR, medallionRimPaint)
    }

    private fun drawCenteredShader(canvas: Canvas, x: Float, y: Float, radius: Float, paint: Paint) {
        val s = canvas.save()
        canvas.translate(x, y)
        canvas.drawCircle(0f, 0f, radius, paint)
        canvas.restoreToCount(s)
    }

    private fun drawEyes(canvas: Canvas, rect: RectF, petSize: Float, nowMs: Long, happy: Boolean) {
        val lx = rect.left + LEFT_EYE_X * petSize
        val ly = rect.top + LEFT_EYE_Y * petSize
        val rx = rect.left + RIGHT_EYE_X * petSize
        val ry = rect.top + RIGHT_EYE_Y * petSize
        val er = EYE_RADIUS_NORM * petSize
        val lidR = er * 1.48f

        if (leftLidShader == null || rightLidShader == null || abs(lidR - cachedLidRadius) > 0.8f) {
            cachedLidRadius = lidR
            leftLidShader = RadialGradient(
                0f, 0f, lidR,
                intArrayOf(
                    ColorUtils.setAlphaComponent(leftLidColor, 255),
                    ColorUtils.setAlphaComponent(leftLidColor, 248),
                    ColorUtils.setAlphaComponent(leftLidColor, 0)
                ),
                floatArrayOf(0f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            rightLidShader = RadialGradient(
                0f, 0f, lidR,
                intArrayOf(
                    ColorUtils.setAlphaComponent(rightLidColor, 255),
                    ColorUtils.setAlphaComponent(rightLidColor, 248),
                    ColorUtils.setAlphaComponent(rightLidColor, 0)
                ),
                floatArrayOf(0f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        val ink = if (faceInkColor != 0) faceInkColor else ChatThemeColors.textPrimary(context)
        eyeStrokePaint.color = ink
        eyeStrokePaint.strokeWidth = (er * 0.34f).coerceIn(1.6f * density, 4.2f * density)

        when {
            happy -> {
                // Joyful smiling crescent eyes (^  ^)
                drawLidCover(canvas, lx, ly, lidR, leftLidShader!!, 1f)
                drawLidCover(canvas, rx, ry, lidR, rightLidShader!!, 1f)
                drawEyeArc(canvas, lx, ly + er * 0.15f, er * 1.05f, up = true)
                drawEyeArc(canvas, rx, ry + er * 0.15f, er * 1.05f, up = true)
            }
            callState == CallState.MUTED -> {
                // Calm resting closed smile-lids
                drawLidCover(canvas, lx, ly, lidR, leftLidShader!!, 0.96f)
                drawLidCover(canvas, rx, ry, lidR, rightLidShader!!, 0.96f)
                drawEyeArc(canvas, lx, ly + er * 0.08f, er * 0.95f, up = false)
                drawEyeArc(canvas, rx, ry + er * 0.08f, er * 0.95f, up = false)
            }
            blinkAmount > 0.04f -> {
                drawLidCover(canvas, lx, ly, lidR, leftLidShader!!, blinkAmount)
                drawLidCover(canvas, rx, ry, lidR, rightLidShader!!, blinkAmount)
                if (blinkAmount > 0.55f) {
                    eyeStrokePaint.alpha = (((blinkAmount - 0.55f) / 0.45f) * 240f).toInt().coerceIn(0, 240)
                    drawEyeArc(canvas, lx, ly + er * 0.06f, er * 0.95f, up = false)
                    drawEyeArc(canvas, rx, ry + er * 0.06f, er * 0.95f, up = false)
                    eyeStrokePaint.alpha = 255
                }
            }
            callState == CallState.THINKING -> {
                // Subtle alive thinking eye glint looking upward-right
                val dx = cos(nowMs / 900.0).toFloat() * er * 0.14f + er * 0.18f
                val dy = -er * 0.28f
                glintPaint.color = ColorUtils.setAlphaComponent(teethColor, 215)
                canvas.drawCircle(lx + dx, ly + dy, er * 0.24f, glintPaint)
                canvas.drawCircle(rx + dx, ry + dy, er * 0.24f, glintPaint)
            }
            nowMs < surprisedUntilMs -> {
                glintPaint.color = ColorUtils.setAlphaComponent(teethColor, 235)
                canvas.drawCircle(lx - er * 0.22f, ly - er * 0.26f, er * 0.30f, glintPaint)
                canvas.drawCircle(rx - er * 0.22f, ry - er * 0.26f, er * 0.30f, glintPaint)
            }
        }
    }

    private fun drawLidCover(canvas: Canvas, x: Float, y: Float, r: Float, shader: RadialGradient, amount: Float) {
        lidPaint.shader = shader
        lidPaint.alpha = (amount * 255f).toInt().coerceIn(0, 255)
        drawCenteredShader(canvas, x, y, r, lidPaint)
    }

    private fun drawEyeArc(canvas: Canvas, cx: Float, cy: Float, r: Float, up: Boolean) {
        eyeArcPath.reset()
        val drop = if (up) -r * 0.62f else r * 0.42f
        eyeArcPath.moveTo(cx - r, cy)
        eyeArcPath.quadTo(cx, cy + drop, cx + r, cy)
        canvas.drawPath(eyeArcPath, eyeStrokePaint)
    }

    private fun drawMouth(canvas: Canvas, rect: RectF, petSize: Float, happy: Boolean) {
        val mx = rect.left + MOUTH_X * petSize
        val my = rect.top + MOUTH_Y * petSize
        val eyeDistPx = EYE_DIST_NORM * petSize
        val baseW = eyeDistPx * 0.31f
        val baseH = eyeDistPx * 0.38f

        val ink = if (faceInkColor != 0) faceInkColor else ChatThemeColors.textPrimary(context)
        // The happy grin must never replace a mouth shape while Jarvis is talking.
        val grin = happy && callState != CallState.SPEAKING && mouthOpen < 0.25f
        val openVal = if (grin) 0.56f else mouthOpen
        val widthVal = if (grin) 0.85f else mouthWidth
        val roundVal = if (grin) 0.05f else mouthRound

        if (openVal < 0.085f) {
            // Crisp closed smile matching original Jolly illustration stroke cleanly.
            val smileW = baseW * (0.74f + 0.22f * widthVal)
            val curveDrop = baseH * (0.28f - 0.19f * roundVal).coerceAtLeast(0.05f)
            mouthPath.reset()
            mouthPath.moveTo(mx - smileW, my - curveDrop * 0.20f)
            mouthPath.quadTo(mx, my + curveDrop * 1.15f, mx + smileW, my - curveDrop * 0.20f)

            mouthStrokePaint.color = ink
            mouthStrokePaint.strokeWidth = (eyeDistPx * 0.044f).coerceIn(1.5f * density, 3.4f * density)
            mouthStrokePaint.alpha = 242
            canvas.drawPath(mouthPath, mouthStrokePaint)
            return
        }

        // Expressive organic D-shape (wide/open/EE/happy) smoothly morphing to round O (OO/U).
        val w = baseW * (0.50f + 0.56f * widthVal) * (1f - 0.38f * roundVal)
        val h = baseH * openVal
        val topCurve = h * (0.14f + 0.34f * roundVal)
        val bottomDrop = h * (1.06f - 0.12f * roundVal)

        mouthPath.reset()
        mouthPath.moveTo(mx - w, my - topCurve * 0.18f)
        mouthPath.quadTo(mx, my + bottomDrop, mx + w, my - topCurve * 0.18f)
        mouthPath.quadTo(mx, my - topCurve * 1.15f, mx - w, my - topCurve * 0.18f)
        mouthPath.close()

        mouthFillPaint.color = cavityColor
        mouthFillPaint.alpha = 248
        canvas.drawPath(mouthPath, mouthFillPaint)

        // Inner clipped tongue & crisp upper teeth row.
        val clipSave = canvas.save()
        canvas.clipPath(mouthPath)
        if (mouthTongue > 0.16f || openVal > 0.36f || happy) {
            val tStrength = maxOf(mouthTongue, if (happy) 0.72f else ((openVal - 0.34f) / 0.60f).coerceIn(0f, 0.88f))
            tonguePaint.color = tongueColor
            tonguePaint.alpha = (tStrength * 238f).toInt().coerceIn(0, 240)
            detailRect.set(mx - w * 0.72f, my + h * 0.10f, mx + w * 0.72f, my + bottomDrop * 1.18f)
            canvas.drawOval(detailRect, tonguePaint)
        }
        if (mouthTeeth > 0.20f || (happy && openVal > 0.35f)) {
            val tAlpha = if (happy && mouthTeeth < 0.2f) 0.55f else mouthTeeth
            teethPaint.color = teethColor
            teethPaint.alpha = (tAlpha * 240f).toInt().coerceIn(0, 245)
            detailRect.set(mx - w * 0.78f, my - topCurve * 1.1f, mx + w * 0.78f, my + h * 0.08f)
            canvas.drawRoundRect(detailRect, 2.2f * density, 2.2f * density, teethPaint)
        }
        canvas.restoreToCount(clipSave)

        mouthStrokePaint.color = ink
        mouthStrokePaint.strokeWidth = (eyeDistPx * 0.036f).coerceIn(1.2f * density, 2.6f * density)
        mouthStrokePaint.alpha = 232
        canvas.drawPath(mouthPath, mouthStrokePaint)
    }
}
