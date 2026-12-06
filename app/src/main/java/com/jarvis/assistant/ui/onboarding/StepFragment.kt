package com.jarvis.assistant.ui.onboarding

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.onboarding.LiveStatus
import com.jarvis.assistant.onboarding.OnboardingStep
import com.jarvis.assistant.util.JarvisFonts
import kotlinx.coroutines.launch

/** Caps width on large screens/tablets so cards remain sleek and centered. */
private class MaxWidthLinearLayout(context: Context, private val maxWidthPx: Int) : LinearLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val size = MeasureSpec.getSize(widthMeasureSpec)
        val capped = if (mode != MeasureSpec.UNSPECIFIED && size > maxWidthPx) {
            MeasureSpec.makeMeasureSpec(maxWidthPx, MeasureSpec.EXACTLY)
        } else {
            widthMeasureSpec
        }
        super.onMeasure(capped, heightMeasureSpec)
    }
}

/**
 * Futuristic holographic scaffold for each onboarding stage:
 * staggered rise-in entrance choreography, luminous accent bar under headings,
 * responsive scroll content area, and pinned crystal action footer.
 */
class StepScaffold(context: Context) : LinearLayout(context) {

    val body: LinearLayout
    val footer: LinearLayout
    private val titleView: TextView
    private val accentRule: View
    private val subtitleView: TextView
    private var bodyStaggerCount = 0

    init {
        orientation = VERTICAL
        val maxWidth = context.dp(560)
        val gutter = context.dp(20)

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val bodyHolder = FrameLayout(context)
        body = MaxWidthLinearLayout(context, maxWidth).apply {
            orientation = VERTICAL
            setPadding(gutter, context.dp(8), gutter, context.dp(18))
        }
        bodyHolder.addView(
            body,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL
            )
        )
        scroll.addView(
            bodyHolder,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        titleView = text(context, "", 26f, Palette.TEXT, bold = true).apply {
            typeface = JarvisFonts.displayBold
        }
        accentRule = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Palette.CYAN, Palette.VIOLET, withAlpha(Palette.VIOLET, 0))
            ).apply {
                cornerRadius = context.dpf(2f)
            }
            visibility = View.GONE
        }
        subtitleView = text(context, "", 14.5f, Palette.TEXT_DIM)

        body.addView(titleView, lp())
        body.addView(accentRule, lp(widthPx = context.dp(72), heightPx = context.dp(3), topDp = 8, context = context))
        body.addView(subtitleView, lp(topDp = 10, context = context))

        val footerHolder = FrameLayout(context)
        footer = MaxWidthLinearLayout(context, maxWidth).apply {
            orientation = VERTICAL
            setPadding(gutter, context.dp(10), gutter, context.dp(12))
        }
        footerHolder.addView(
            footer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL
            )
        )
        addView(footerHolder, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun heading(title: CharSequence, subtitle: CharSequence?) {
        val hasTitle = title.isNotEmpty()
        titleView.text = title
        titleView.visibility = if (hasTitle) View.VISIBLE else View.GONE
        accentRule.visibility = if (hasTitle) View.VISIBLE else View.GONE

        subtitleView.text = subtitle ?: ""
        subtitleView.visibility = if (subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE

        if (hasTitle && Motion.enabled(context)) {
            listOf(titleView, accentRule, subtitleView).forEachIndexed { idx, v ->
                if (v.visibility == View.VISIBLE) {
                    v.alpha = 0f
                    v.translationY = context.dp(10).toFloat()
                    v.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setStartDelay(idx * 55L)
                        .setDuration(320L)
                        .setInterpolator(DecelerateInterpolator(2f))
                        .start()
                }
            }
        }
    }

    fun addBody(view: View, topDp: Int = 16) {
        if (Motion.enabled(context)) {
            val idx = bodyStaggerCount++
            view.alpha = 0f
            view.translationY = context.dp(16).toFloat()
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay((90L + idx * 55L).coerceAtMost(360L))
                .setDuration(360L)
                .setInterpolator(DecelerateInterpolator(2f))
                .start()
        }
        body.addView(view, lp(topDp = topDp, context = context))
    }

    fun addFooter(view: View, topDp: Int = 8) {
        footer.addView(view, lp(topDp = topDp, context = context))
    }
}

abstract class StepFragment : Fragment() {

    abstract val step: OnboardingStep

    protected val vm: OnboardingViewModel by lazy {
        ViewModelProvider(requireActivity())[OnboardingViewModel::class.java]
    }

    protected lateinit var scaffold: StepScaffold
        private set

    protected abstract fun build(scaffold: StepScaffold)

    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: android.os.Bundle?
    ): View {
        scaffold = StepScaffold(requireContext())
        build(scaffold)
        return scaffold
    }

    override fun onResume() {
        super.onResume()
        vm.refresh()
    }

    protected fun advance(satisfied: Boolean) = vm.settle(step, satisfied)

    protected fun skipStep() = vm.skip(step)

    protected fun onLive(block: (LiveStatus) -> Unit) {
        val owner = viewLifecycleOwner
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.live.collect { block(it) } }
        }
    }

    protected fun standardFooter(primary: android.widget.Button, skipLabel: String? = null) {
        val ctx = requireContext()
        scaffold.addFooter(primary, 0)
        if (skipLabel != null && step.skippable) {
            scaffold.addFooter(textButton(ctx, skipLabel) { skipStep() }, 4)
        }
        if (step != OnboardingStep.INTRO) {
            scaffold.addFooter(textButton(ctx, "Back") { vm.back() }, 0)
        }
    }

    protected fun openAppSettings() {
        val intent = android.content.Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", requireContext().packageName, null)
        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (_: Exception) {
            android.widget.Toast.makeText(
                requireContext(),
                "Couldn't open Settings on this device.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }
}
