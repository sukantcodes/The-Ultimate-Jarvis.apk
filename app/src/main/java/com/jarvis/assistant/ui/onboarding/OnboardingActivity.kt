package com.jarvis.assistant.ui.onboarding

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.R
import com.jarvis.assistant.onboarding.OnboardingProgress
import com.jarvis.assistant.onboarding.OnboardingStep
import com.jarvis.assistant.onboarding.OnboardingStore
import com.jarvis.assistant.ui.onboarding.steps.AccessibilityStepFragment
import com.jarvis.assistant.ui.onboarding.steps.AiStepFragment
import com.jarvis.assistant.ui.onboarding.steps.AppControlStepFragment
import com.jarvis.assistant.ui.onboarding.steps.FinalStepFragment
import com.jarvis.assistant.ui.onboarding.steps.IntroStepFragment
import com.jarvis.assistant.ui.onboarding.steps.PermissionsStepFragment
import com.jarvis.assistant.ui.onboarding.steps.ProfileStepFragment
import com.jarvis.assistant.ui.onboarding.steps.VoiceStepFragment
import com.jarvis.assistant.ui.onboarding.views.AmbientBackgroundView
import com.jarvis.assistant.ui.onboarding.views.StepRailView
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisHandlesInsets
import com.jarvis.assistant.util.PredictiveBack
import kotlinx.coroutines.launch

/**
 * Interactive holographic setup host for JARVIS onboarding.
 * Coordinates ambient synaptic nebula canvas, telemetry step rail, crystal transitions, and persistence.
 */
class OnboardingActivity : AppCompatActivity(), JarvisHandlesInsets {

    private lateinit var vm: OnboardingViewModel
    private lateinit var ambientBg: AmbientBackgroundView
    private lateinit var rail: StepRailView
    private lateinit var stepLabel: android.widget.TextView
    private lateinit var skipAll: android.widget.Button
    private var shownStep: OnboardingStep? = null
    private var closing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_REPLAY, false)) {
            OnboardingStore(this).beginReplay()
        }
        vm = ViewModelProvider(this)[OnboardingViewModel::class.java]

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView)?.apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        setContentView(buildFrame())

        onBackPressedDispatcher.addCallback(
            this,
            object : PredictiveBack.MotionCallback(
                this,
                shouldAnimate = { vm.progress.value.current == OnboardingStep.INTRO }
            ) {
                override fun handleOnBackPressed() {
                    if (vm.progress.value.current != OnboardingStep.INTRO) vm.back() else finish()
                }
            }
        )

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.progress.collect { render(it) }
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::ambientBg.isInitialized && ev.actionMasked == MotionEvent.ACTION_DOWN) {
            ambientBg.emitSonarPulse(ev.rawX, ev.rawY)
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun buildFrame(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        ambientBg = AmbientBackgroundView(this)
        root.addView(
            ambientBg,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(12), dp(6))
        }
        rail = StepRailView(this)
        header.addView(
            rail,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
        )
        val labelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        stepLabel = text(this, "", 11.5f, Palette.CYAN, bold = true).apply {
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.12f
        }
        labelRow.addView(stepLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        skipAll = textButton(this, "Skip tutorial", Palette.TEXT_DIM) { confirmSkipAll() }
        labelRow.addView(
            skipAll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        header.addView(
            labelRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        column.addView(
            header,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val container = FragmentContainerView(this).apply { id = R.id.onboarding_container }
        column.addView(container, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(
            column,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }
        return root
    }

    private fun render(progress: OnboardingProgress) {
        val steps = OnboardingStep.values()
        rail.update(steps.map { progress.stateOf(it) }, progress.current.ordinal)
        stepLabel.text = "CALIBRATION · ${progress.current.ordinal + 1} / ${steps.size} · ${progress.current.title.uppercase()}"
        skipAll.visibility = if (progress.current == OnboardingStep.FINAL) View.INVISIBLE else View.VISIBLE
        showStep(progress.current)
    }

    private fun showStep(step: OnboardingStep) {
        val fm = supportFragmentManager
        val existing = fm.findFragmentByTag(step.id)
        if (shownStep == step && existing != null && existing.isAdded) return
        val forward = (shownStep?.ordinal ?: -1) < step.ordinal
        val tx = fm.beginTransaction()
        if (shownStep != null && Motion.enabled(this)) {
            if (forward) tx.setCustomAnimations(R.anim.onb_enter, R.anim.onb_exit)
            else tx.setCustomAnimations(R.anim.onb_pop_enter, R.anim.onb_pop_exit)
        }
        tx.replace(R.id.onboarding_container, existing ?: fragmentFor(step), step.id)
        tx.commit()
        shownStep = step
    }

    private fun fragmentFor(step: OnboardingStep): Fragment = when (step) {
        OnboardingStep.INTRO -> IntroStepFragment()
        OnboardingStep.PERMISSIONS -> PermissionsStepFragment()
        OnboardingStep.PROFILE -> ProfileStepFragment()
        OnboardingStep.AI -> AiStepFragment()
        OnboardingStep.ACCESSIBILITY -> AccessibilityStepFragment()
        OnboardingStep.APP_CONTROL -> AppControlStepFragment()
        OnboardingStep.VOICE -> VoiceStepFragment()
        OnboardingStep.FINAL -> FinalStepFragment()
    }

    private fun confirmSkipAll() {
        PremiumDialog.confirm(
            ctx = this,
            eyebrow = "CALIBRATION SEQUENCE",
            title = "Skip the tutorial?",
            message = "Nothing is enabled automatically without your consent. You can replay this guided sequence anytime from Settings.",
            confirmLabel = "Skip for now"
        ) {
            finishTutorialAndClose()
        }
    }

    fun finishTutorialAndClose() {
        if (closing) return
        closing = true
        vm.finishTutorial()
        com.jarvis.assistant.JarvisApp.instance.preferences.hasCompletedSetupTutorial = true
        setResult(RESULT_OK)
        finish()
    }

    companion object {
        const val EXTRA_REPLAY = "com.jarvis.assistant.onboarding.REPLAY"

        fun intent(context: Context, replay: Boolean = false): Intent =
            Intent(context, OnboardingActivity::class.java).putExtra(EXTRA_REPLAY, replay)
    }
}
