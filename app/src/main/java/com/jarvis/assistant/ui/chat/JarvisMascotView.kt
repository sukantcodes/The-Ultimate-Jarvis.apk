package com.jarvis.assistant.ui.chat

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import com.jarvis.assistant.R
import kotlin.math.min

/**
 * The Jarvis pet. It is a thin shell around one [JollyPetView] (the Jolly
 * video animations in `res/raw`), keeping the API every screen already calls
 * ([task], [setTask], [waveOnce], [happyOnce] ...) so nothing else had to change.
 *
 * The app situation ([PetTask]) is mapped to a Jolly clip by
 * [JollyPetView.stateFor]: thinking/searching = Working, writing code or files =
 * Making, notes/summaries = Taking Notes, audio = Playing Music, success =
 * Milestone, everything calm = Idle. Waking plays at first open (welcome).
 *
 * A player slot is held only while the view is attached and shown, so lists
 * and hidden heroes never use up the few hardware decoders. A view that did not
 * get a slot simply shows the still picture of Jolly.
 */
class JarvisMascotView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    /** Kept for layouts/callers; Jolly's own clips carry all of the motion. */
    enum class MotionMode { FLOW, FACE_ONLY, SUBTLE }

    var motionMode: MotionMode = MotionMode.FLOW

    /** Kept for callers: the view is always the circle, there is no separate hero framing. */
    var fullBleed: Boolean = false

    /** Kept for callers: Jolly is always shown inside the circle. */
    var circleCard: Boolean = true

    /** Welcome surface: play the waking greeting. */
    var useAnimatedScene: Boolean = false
        set(value) {
            field = value
            if (value) setTask(PetTask.WELCOME)
        }

    /** Circle diameter as a fraction of the view's smaller side. */
    var discFraction: Float = 1f
        set(value) {
            field = value.coerceIn(0.5f, 1f)
            requestLayout()
        }

    /** What the pet is doing; every task has its own Jolly clip (see [JollyPetView.stateFor]). */
    enum class PetTask {
        IDLE, WELCOME, ASK, DEBUG, CODE, DEVELOP, SEARCH,
        TALKING, LISTENING, HAPPY, ERROR, SLEEPING, WAVE,
        NOTES, MUSIC, FLIP, PAIR
    }

    var task: PetTask = PetTask.IDLE
        private set

    private val jolly = JollyPetView(context)
    private var excited = false
    private var talking = false

    init {
        // D87: Keep clickable mascot discoverable by TalkBack when it carries a contentDescription.
        importantForAccessibility = if (contentDescription.isNullOrBlank()) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_YES
        setWillNotDraw(true)
        clipChildren = true
        background = null
        if (attrs != null) {
            val a = context.obtainStyledAttributes(attrs, R.styleable.JarvisMascotView)
            motionMode = when (a.getInt(R.styleable.JarvisMascotView_motionMode, 0)) {
                1 -> MotionMode.FACE_ONLY
                2 -> MotionMode.SUBTLE
                else -> MotionMode.FLOW
            }
            a.recycle()
        }
        addView(jolly, LayoutParams(0, 0))
    }

    // ------------------------------------------------------------------
    // Public state API
    // ------------------------------------------------------------------

    /**
     * Switch the animation. Jolly crossfades between clips itself and never
     * restarts the clip that is already playing, so [immediateTransition] has
     * nothing extra to skip.
     */
    @Suppress("UNUSED_PARAMETER")
    fun setTask(next: PetTask, immediateTransition: Boolean = false) {
        task = next
        jolly.setState(JollyPetView.stateFor(next), immediateTransition)
    }

    /** Play one specific Jolly clip (the owner decides when to go back). */
    fun setJollyState(state: JollyPetView.State) = jolly.setState(state)

    /** Thinking/working. */
    fun setExcited(value: Boolean) {
        if (value) {
            if (!excited) setTask(PetTask.DEVELOP)
        } else if (excited) setTask(PetTask.IDLE)
        excited = value
        if (value) talking = false
    }

    /** Talking. */
    fun setTalking(value: Boolean) {
        if (value) setTask(PetTask.TALKING)
        else if (talking) setTask(PetTask.IDLE)
        talking = value
        if (value) excited = false
    }

    /** Jolly's clips are pre-rendered, so there is no gaze to steer; kept for callers. */
    @Suppress("UNUSED_PARAMETER")
    fun setGaze(x: Float, y: Float) = Unit

    /** A friendly tap reaction (Flip), then back to whatever the pet was doing. */
    fun waveOnce() = flipOnce()

    /** One happy moment (Milestone), then back to whatever the pet was doing. */
    fun happyOnce() = jolly.setState(JollyPetView.State.MILESTONE)

    /** One flip (Flip clip), then back to whatever the pet was doing. */
    fun flipOnce() = jolly.setState(JollyPetView.State.FLIP)

    /** Re-pick the white/black clip set after a theme change. */
    fun refreshTheme() = jolly.onThemeChanged()

    // ------------------------------------------------------------------
    // Layout & lifecycle
    // ------------------------------------------------------------------

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val w = right - left
        val h = bottom - top
        val d = (min(w, h) * discFraction).toInt()
        val l = (w - d) / 2
        val t = (h - d) / 2
        jolly.measure(
            MeasureSpec.makeMeasureSpec(d, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(d, MeasureSpec.EXACTLY)
        )
        jolly.layout(l, t, l + d, t + d)
    }

    /** Hold a player slot only while on screen. */
    private fun syncSlot() {
        // View's constructor can report visibility before our fields exist.
        @Suppress("SENSELESS_COMPARISON")
        if (jolly == null) return
        if (isAttachedToWindow && isShown && windowVisibility == VISIBLE) {
            jolly.enable(JollyPetView.stateFor(task))
        } else {
            jolly.disable()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncSlot()
    }

    override fun onDetachedFromWindow() {
        jolly.disable()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncSlot()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncSlot()
    }

    companion object {
        /**
         * Pick the pet animation for a work mode + what Jarvis is doing right
         * now (the live step label, e.g. "Searching the web", "Writing index.html",
         * "Saving to memory", "Writing your answer..."):
         * searching / reading / answering = Working, writing code or files =
         * Making, notes or memory = Taking Notes, audio = Playing Music,
         * several agents = Pair, otherwise the mode's own animation.
         */
        fun taskFor(modeKey: String?, activityLabel: String?): PetTask {
            val label = activityLabel?.lowercase().orEmpty()
            fun has(vararg words: String) = words.any { it in label }
            val byMode = when (modeKey) {
                "ask" -> PetTask.ASK
                "debug" -> PetTask.DEBUG
                "code" -> PetTask.CODE
                else -> PetTask.DEVELOP
            }
            return when {
                // Streaming the reply itself is answering, not building something.
                has("your answer") -> byMode
                has("memory") && has("sav", "remember", "stor") -> PetTask.NOTES
                has("search", "research", "brows", "look up", "lookup", "fetch", "the web", "online") ->
                    PetTask.SEARCH
                has("collab", "teamwork", "parallel", "subagent", "sub-agent", "multi-agent", "two agents") ->
                    PetTask.PAIR
                has("music", "song", "audio", "playlist", "podcast") -> PetTask.MUSIC
                // Reading a file or page is working through it, whatever its name says.
                label.startsWith("read") -> if (modeKey == "debug") PetTask.DEBUG else PetTask.ASK
                has("note", "summar", "memo", "minutes", "journal") -> PetTask.NOTES
                has("writ", "creat", "edit", "code", "build", "compil", "file", "generat", "draft", "design") ->
                    if (modeKey == "code") PetTask.CODE else PetTask.DEVELOP
                else -> byMode
            }
        }
    }
}
