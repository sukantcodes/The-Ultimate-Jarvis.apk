package com.jarvis.assistant.identity.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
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
        views.forEachIndexed { idx, v ->
            v.alpha = 0f
            v.translationY = offsetY
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(baseDelayMs + idx * stepMs)
                .setDuration(420L)
                .setInterpolator(DecelerateInterpolator(1.9f))
                .start()
        }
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
