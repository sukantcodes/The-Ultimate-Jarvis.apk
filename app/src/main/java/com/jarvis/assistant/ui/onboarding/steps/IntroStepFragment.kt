package com.jarvis.assistant.ui.onboarding.steps

import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import com.jarvis.assistant.onboarding.OnboardingStep
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.onboarding.Motion
import com.jarvis.assistant.ui.onboarding.Palette
import com.jarvis.assistant.ui.onboarding.StepFragment
import com.jarvis.assistant.ui.onboarding.StepScaffold
import com.jarvis.assistant.ui.onboarding.dp
import com.jarvis.assistant.ui.onboarding.dpf
import com.jarvis.assistant.ui.onboarding.glass
import com.jarvis.assistant.ui.onboarding.lp
import com.jarvis.assistant.ui.onboarding.pill
import com.jarvis.assistant.ui.onboarding.primaryButton
import com.jarvis.assistant.ui.onboarding.restyle
import com.jarvis.assistant.ui.onboarding.text
import com.jarvis.assistant.ui.onboarding.views.OrbView
import com.jarvis.assistant.ui.onboarding.withAlpha
import com.jarvis.assistant.util.JarvisFonts

/**
 * Stage 1: Interactive Futuristic Welcome.
 * Features the multi-touch holographic Reactor Orb, interactive core calibration pill,
 * tappable pillar cards, and preserves exact required title/creator strings.
 */
class IntroStepFragment : StepFragment() {

    override val step = OnboardingStep.INTRO

    private val pillars = listOf(
        Triple("NEURAL VOICE", "Always-ready offline wake word + ultra-low latency acoustic capture", Palette.CYAN),
        Triple("ON-DEVICE SHIELD", "Android Keystore API vault + local memory sandboxed per identity", Palette.MINT),
        Triple("VISION & BOARD", "Interactive holographic Study Whiteboard with step-by-step diagrams", Palette.VIOLET),
        Triple("SMART AUTOMATION", "Hands-free UI control across calls, messaging, maps, and media", Palette.AMBER)
    )

    override fun build(scaffold: StepScaffold) {
        val ctx = requireContext()
        scaffold.heading("", null)
        scaffold.body.gravity = Gravity.CENTER_HORIZONTAL

        val orb = OrbView(ctx)
        scaffold.body.addView(orb, lp(heightPx = ctx.dp(236), topDp = 6, context = ctx))

        val corePill = pill(ctx, "TAP OR DRAG HOLOGRAPHIC CORE TO CALIBRATE", Palette.CYAN).apply {
            gravity = Gravity.CENTER
        }
        scaffold.body.addView(corePill, lp(widthPx = ViewGroup.LayoutParams.WRAP_CONTENT, topDp = 6, context = ctx))

        var taps = 0
        orb.onPulseTap = {
            taps++
            orb.mode = when (taps % 3) {
                1 -> OrbView.Mode.LISTENING
                2 -> OrbView.Mode.SPEAKING
                else -> OrbView.Mode.IDLE
            }
            val msg = when (taps % 3) {
                1 -> "ACOUSTIC MATRIX ARMED · DRAG TO TILT"
                2 -> "SYNTHESIS ENGINE ACTIVE · CORE READY"
                else -> "HOLOGRAPHIC CORE NOMINAL · 100% READY"
            }
            restyle(corePill, msg, if (taps % 3 == 2) Palette.VIOLET else Palette.MINT)
            ViewSprings.pop(corePill, 0.94f, 1f)
        }

        val welcome = fitted(WELCOME, 29f, 18f, Palette.TEXT, bold = true, lines = 2).apply {
            typeface = JarvisFonts.displayBold
            letterSpacing = 0.08f
        }
        scaffold.body.addView(welcome, lp(topDp = 16, context = ctx))

        val creator = fitted(CREATOR, 12.5f, 9f, Palette.CYAN, bold = true, lines = 2).apply {
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.16f
        }
        scaffold.body.addView(creator, lp(topDp = 10, context = ctx))

        // Interactive Futuristic Capability Strip + Dynamic Detail Readout
        val pillarDetail = text(
            ctx,
            pillars.first().second,
            13f,
            Palette.TEXT_DIM,
            gravity = Gravity.CENTER
        )
        val detailBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = glass(ctx, 18, Palette.CYAN)
            setPadding(ctx.dp(14), ctx.dp(12), ctx.dp(14), ctx.dp(12))
        }

        val chipRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        var activeIdx = 0
        val chipViews = ArrayList<TextView>()

        fun selectPillar(idx: Int) {
            activeIdx = idx
            val (_, desc, tone) = pillars[idx]
            detailBox.background = glass(ctx, 18, tone)
            pillarDetail.text = desc
            chipViews.forEachIndexed { cIdx, tv ->
                val pTone = pillars[cIdx].third
                val sel = cIdx == idx
                tv.setTextColor(if (sel) Palette.TEXT else Palette.TEXT_DIM)
                tv.background = GradientDrawable().apply {
                    cornerRadius = ctx.dpf(18f)
                    setColor(if (sel) withAlpha(pTone, 54) else withAlpha(Palette.TEXT, 14))
                    setStroke(ctx.dp(1), if (sel) pTone else withAlpha(Palette.TEXT, 32))
                }
            }
        }

        pillars.forEachIndexed { idx, (label, _, _) ->
            val chip = TextView(ctx).apply {
                text = label
                gravity = Gravity.CENTER
                minHeight = ctx.dp(44)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = JarvisFonts.hudBold
                letterSpacing = 0.06f
                setPadding(ctx.dp(13), ctx.dp(8), ctx.dp(13), ctx.dp(8))
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                    marginEnd = if (idx < pillars.lastIndex) ctx.dp(8) else 0
                }
                setOnClickListener {
                    ViewSprings.pop(it, 0.94f, 1f)
                    selectPillar(idx)
                }
            }
            chipViews += chip
            chipRow.addView(chip)
        }
        val scroller = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(chipRow)
        }
        detailBox.addView(scroller, lp())
        detailBox.addView(pillarDetail, lp(topDp = 10, context = ctx))
        selectPillar(0)
        scaffold.body.addView(detailBox, lp(topDp = 16, context = ctx))

        val blurb = text(
            ctx,
            "Guided initialization: hardware privileges, identity profile, encrypted AI core, accessibility and live voice calibration.",
            13f,
            Palette.TEXT_DIM,
            gravity = Gravity.CENTER
        )
        scaffold.body.addView(blurb, lp(topDp = 14, context = ctx))

        standardFooter(primaryButton(ctx, "INITIALIZE SYSTEM →") { advance(true) })

        if (Motion.enabled(ctx)) {
            listOf(
                orb to 0L,
                corePill to 180L,
                welcome to 320L,
                creator to 480L,
                detailBox to 640L,
                blurb to 780L
            ).forEach { (view, delay) ->
                view.alpha = 0f
                view.translationY = ctx.dp(16).toFloat()
                view.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(delay)
                    .setDuration(580L)
                    .setInterpolator(DecelerateInterpolator(2f))
                    .start()
            }
            orb.scaleX = 0.65f
            orb.scaleY = 0.65f
            orb.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(900L)
                .setInterpolator(DecelerateInterpolator(2.2f))
                .start()
        }
    }

    private fun fitted(value: String, maxSp: Float, minSp: Float, color: Int, bold: Boolean, lines: Int): TextView =
        text(requireContext(), value, maxSp, color, bold, Gravity.CENTER).apply {
            maxLines = lines
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this,
                minSp.toInt(),
                maxSp.toInt(),
                1,
                TypedValue.COMPLEX_UNIT_SP
            )
        }

    override fun onDestroyView() {
        view?.let { clear(it) }
        super.onDestroyView()
    }

    private fun clear(v: View) {
        v.animate().cancel()
        if (v is ViewGroup) for (i in 0 until v.childCount) clear(v.getChildAt(i))
    }

    private companion object {
        const val WELCOME = "WELCOME TO THE ALL NEW JARVIS"
        const val CREATOR = "CREATED AND DESIGNED BY SUKANTA BHATTACHARYA"
    }
}
