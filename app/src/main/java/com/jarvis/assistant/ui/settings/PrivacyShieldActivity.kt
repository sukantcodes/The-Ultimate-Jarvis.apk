package com.jarvis.assistant.ui.settings

import android.animation.LayoutTransition
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.databinding.ActivityPrivacyShieldBinding
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager

class PrivacyShieldActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPrivacyShieldBinding
    private var pulseAnim: ObjectAnimator? = null

    private data class FeatureSpec(
        val title: String,
        val badge: String,
        val summary: String,
        val detail: String,
        val iconRes: Int
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityPrivacyShieldBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ThemeManager.applyDynamicBackground(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        attachSpring(binding.btnBack, 0.90f)

        listOf(
            binding.btnJoinOfficialTelegram to "https://t.me/sukantcodesbycreator",
            binding.btnJoinTelegram to "https://t.me/sukantcodesbycreator",
            binding.btnJoinInstagram to "https://www.instagram.com/___itz__sukanta__?vrfl=bzg3djZ5MDh3NmY2",
            binding.btnJoinYoutube to "https://www.youtube.com/@Sukant_Codes"
        ).forEach { (row, url) ->
            attachSpring(row, 0.97f)
            row.setOnClickListener { openUrl(url) }
        }

        populateCapabilitiesShowcase()
        startPulse()
        animateEntrance()
    }

    override fun onResume() {
        super.onResume()
        GlassBackdropView.refreshAll()
    }

    override fun onDestroy() {
        pulseAnim?.cancel()
        pulseAnim = null
        super.onDestroy()
    }

    private fun startPulse() {
        pulseAnim?.cancel()
        pulseAnim = ObjectAnimator.ofFloat(binding.dotShieldPulse, View.ALPHA, 1f, 0.25f).apply {
            duration = 950L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun animateEntrance() {
        val container = binding.privacyContent
        val d = resources.displayMetrics.density
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            child.alpha = 0f
            child.translationY = 18f * d
            child.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay((i * 42L).coerceAtMost(320L))
                .setDuration(360L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
    }

    private fun populateCapabilitiesShowcase() {
        val host = binding.capabilitiesContainer
        host.removeAllViews()
        host.layoutTransition = LayoutTransition()

        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val textPrimary = attrColor(R.attr.themeTextPrimary, accent)
        val textSecondary = attrColor(R.attr.themeTextSecondary, textPrimary)
        val textMuted = attrColor(R.attr.themeTextMuted, textSecondary)
        val borderColor = attrColor(R.attr.themeCardBorder, ColorUtils.setAlphaComponent(accent, 70))

        val features = listOf(
            FeatureSpec(
                title = "Neural Duplex Voice & Biometrics",
                badge = "ON-DEVICE",
                summary = "Low-latency Gemini Live & Groq voice with speaker isolation",
                detail = "Sub-second duplex speech streaming, adaptive noise cancellation, offline Vosk wake-word listening, and local-only Owner Voice verification.",
                iconRes = R.drawable.ic_mic_jarvis
            ),
            FeatureSpec(
                title = "Interactive AI Study Board",
                badge = "VECTOR CANVAS",
                summary = "Step-by-step whiteboard teacher with math verification",
                detail = "Draws live geometric diagrams and LaTeX equations on an interactive 1000-unit zoomable canvas, verifies arithmetic steps, narrates in your language, and builds instant checkup quizzes.",
                iconRes = R.drawable.ic_study_board
            ),
            FeatureSpec(
                title = "Universal Device Network (UDN)",
                badge = "ENCRYPTED MESH",
                summary = "Unified command & live status across phones, tablets and PCs",
                detail = "Links your devices under your verified account with per-device capability policies, live battery/network telemetry, encrypted cross-device messaging, and parent/circle controls.",
                iconRes = R.drawable.ic_settings_plug
            ),
            FeatureSpec(
                title = "Autonomous App Control & Automation",
                badge = "HANDS-FREE",
                summary = "Voice-driven workflows, Studio rules & built-in Terminal",
                detail = "Executes natural multi-step tasks across Android apps via Accessibility & direct intents, custom Automation Studio triggers, verified Skill Store modules, and Termux tooling.",
                iconRes = R.drawable.ic_settings_automation
            ),
            FeatureSpec(
                title = "Crystal Glass 120Hz & Keystore Vault",
                badge = "ZERO-TRUST",
                summary = "Real-time AGSL refraction UI backed by hardware encryption",
                detail = "Renders dynamic theme-synchronized refractive glass at up to 120Hz while keeping API keys in Android Keystore, neural memories locally on-device, and sensitive consoles gated by authentication.",
                iconRes = R.drawable.ic_settings_shield
            )
        )

        features.forEachIndexed { idx, feat ->
            val tone = if (idx % 2 == 0) accent else secondary
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                minimumHeight = dp(56)
                background = GradientDrawable().apply {
                    cornerRadius = dpf(16f)
                    setColor(ColorUtils.setAlphaComponent(tone, 20))
                    setStroke(dp(1), ColorUtils.setAlphaComponent(tone, 72))
                }
                layoutTransition = LayoutTransition()
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (idx > 0) topMargin = dp(10) }
            }

            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val iconBox = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dpf(12f)
                    setColor(ColorUtils.setAlphaComponent(tone, 36))
                    setStroke(dp(1), ColorUtils.setAlphaComponent(tone, 80))
                }
                addView(
                    ImageView(this@PrivacyShieldActivity).apply {
                        setImageResource(feat.iconRes)
                        setColorFilter(tone)
                        contentDescription = null
                    },
                    FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
                )
            }
            head.addView(iconBox, LinearLayout.LayoutParams(dp(40), dp(40)))

            val titles = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12)
                    marginEnd = dp(8)
                }
            }
            titles.addView(
                TextView(this).apply {
                    text = feat.title
                    setTextColor(textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    typeface = JarvisFonts.semibold
                }
            )
            titles.addView(
                TextView(this).apply {
                    text = feat.summary
                    setTextColor(textMuted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, dp(2), 0, 0)
                }
            )
            head.addView(titles)

            val badgeView = TextView(this).apply {
                text = feat.badge
                setTextColor(tone)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = JarvisFonts.hudBold
                letterSpacing = 0.08f
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = GradientDrawable().apply {
                    cornerRadius = dpf(10f)
                    setColor(ColorUtils.setAlphaComponent(tone, 28))
                    setStroke(dp(1), ColorUtils.setAlphaComponent(tone, 85))
                }
            }
            head.addView(badgeView)

            val detailView = TextView(this).apply {
                text = feat.detail
                setTextColor(textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setLineSpacing(dpf(2f), 1.05f)
                setPadding(0, dp(10), 0, dp(2))
                visibility = if (idx == 0) View.VISIBLE else View.GONE
            }

            item.addView(head)
            item.addView(detailView)

            item.setOnClickListener {
                val show = detailView.visibility != View.VISIBLE
                detailView.visibility = if (show) View.VISIBLE else View.GONE
                item.background = GradientDrawable().apply {
                    cornerRadius = dpf(16f)
                    setColor(ColorUtils.setAlphaComponent(tone, if (show) 34 else 20))
                    setStroke(dp(1), if (show) ColorUtils.setAlphaComponent(tone, 130) else borderColor)
                }
            }
            attachSpring(item, 0.97f)
            host.addView(item)
        }
    }

    private fun attachSpring(view: View, pressedScale: Float) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(pressedScale).scaleY(pressedScale).setDuration(80L).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> ViewSprings.pop(v, v.scaleX, 1f)
            }
            false
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
        }
    }

    private fun attrColor(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (theme.resolveAttribute(attr, tv, true) && tv.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) tv.data else fallback
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density
}
