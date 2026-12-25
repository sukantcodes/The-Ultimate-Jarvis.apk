package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.call.LiveCallController
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/**
 * Jolly the pet: one circle that plays the `res/raw` clips and behaves like a
 * small state machine (the "complete working guide").
 *
 * Rules implemented here:
 *  - Same state again = nothing happens (no restart).
 *  - Priority: Milestone > Flip > Waking > Making > Working > Notes/Music >
 *    Pair > Idle. A lower signal never cuts a one-shot; the latest loop state
 *    simply waits and plays when the one-shot ends.
 *  - Waking / Milestone / Flip play once, then the pet returns to the loop
 *    state it was in (Idle, or Working if work is still going on).
 *  - Going up to Working / Making is immediate (the user is waiting); going
 *    down (back to Idle) waits 400 ms so short jobs do not flicker, and a loop
 *    state plays at least 1.8 s.
 *  - Waking only on first open and after 30+ minutes away.
 *  - Switching clips is a 250 ms crossfade between two stacked texture views;
 *    the next clip is prepared in the back one first, so there is never a blank
 *    frame. Milestone and Flip add a soft 1.0 -> 1.06 -> 1.0 bounce.
 *  - The Idle poster is shown until the first frame is on screen.
 *  - A work state nobody refreshed for 5 minutes falls back to Idle.
 *  - Playback pauses when hidden / off-screen / animations off.
 *
 * Only [MAX_PLAYERS] views may hold a player at once (decoders are limited);
 * the others keep showing the poster.
 */
class JollyPetView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    enum class State(val priority: Int, val oneShot: Boolean) {
        IDLE(0, false),
        PAIR(1, false),
        PLAYING_MUSIC(2, false),
        TAKING_NOTES(2, false),
        WORKING(3, false),
        MAKING(4, false),
        WAKING(5, true),
        FLIP(6, true),
        MILESTONE(7, true),
        CALL_IDLE(8, false)
    }

    /** Called when a clip cannot be played; the poster stays on screen. */
    var onFailed: (() -> Unit)? = null

    /**
     * When true (Live Call full-body portrait hero), clips to a smooth rounded rectangle
     * instead of a circle, uses solid white/black backdrop matching the non-transparent
     * MP4 clips, and applies FIT_CENTER Matrix scaling so neither 448x768 CALL_IDLE nor
     * 480x480 WORKING/MAKING/FLIP clips are ever stretched or cropped.
     */
    var usePortraitCardOutline: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            slots.forEach { it.texture.isOpaque = !value }
            posterDark = null
            applyPoster()
            invalidateOutline()
            slots.forEach { applyVideoTransform(it) }
        }

    /** Corner radius (in dp) used when [usePortraitCardOutline] is enabled. */
    var cardCornerRadiusDp: Float = 28f
        set(value) {
            if (field == value) return
            field = value
            invalidateOutline()
        }

    /** The clip that is playing (or about to). */
    var state: State = State.IDLE
        private set

    val isActive: Boolean get() = held

    /**
     * Copies the currently displayed video frame (already aspect-ratio transformed via TextureView Matrix)
     * into [target] so [com.jarvis.assistant.ui.call.lipsync.PetFaceTracker] can lock the speaking mouth
     * 1:1 onto the pet's face with zero coordinate mismatch.
     */
    fun grabCurrentFrameInto(target: android.graphics.Bitmap): Boolean {
        val tex = slots[front].texture
        if (!held || !tex.isAvailable || tex.alpha <= 0.1f) return false
        return runCatching { tex.getBitmap(target) != null }.getOrDefault(false)
    }

    /** Returns the active clip's intrinsic width/height aspect ratio (0 if not yet prepared). */
    fun currentVideoAspect(): Float {
        val s = slots[front]
        return if (s.videoW > 0 && s.videoH > 0) s.videoW.toFloat() / s.videoH.toFloat() else 0f
    }

    private class Slot(val texture: TextureView) {
        var surface: Surface? = null
        var player: MediaPlayer? = null
        var prepared = false
        var videoW = 0
        var videoH = 0
    }

    private class Play(val res: String, val loop: Boolean)

    private val handler = Handler(Looper.getMainLooper())
    private val slots = arrayOf(Slot(TextureView(context)), Slot(TextureView(context)))
    private var front = 0
    private var held = false
    private var reenableOnAttach = false
    private var generation = 0
    private var want: Play? = null
    private var lastPlay: Play? = null

    /** The loop state the pet returns to after a one-shot. */
    private var base = State.IDLE
    private var pendingTarget: State? = null
    private var pendingRun: Runnable? = null
    private var stateStartedAt = 0L
    private var lastSignalAt = 0L
    private var posterDark: Boolean? = null
    private var playingDark = false
    private var playingColour: PetAnimationManager.PetColour? = null
    private val colourListener: (PetAnimationManager.PetColour) -> Unit = { newColour ->
        post {
            if (held && newColour != playingColour && !state.oneShot) {
                playingColour = newColour
                play(PetAnimationManager.resFor(state, isDark(), newColour), true)
            }
        }
    }

    private val ease = PathInterpolator(0.2f, 0f, 0f, 1f)

    private val watchdog = object : Runnable {
        override fun run() {
            if (!held) return
            val stale = SystemClock.elapsedRealtime() - lastSignalAt > STALE_MS
            if (stale && !state.oneShot && state.priority > State.IDLE.priority) {
                setState(State.IDLE, immediate = true)
            }
            handler.postDelayed(this, WATCHDOG_TICK_MS)
        }
    }

    init {
        setWillNotDraw(true)
        clipChildren = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (usePortraitCardOutline) {
                    val r = (cardCornerRadiusDp * resources.displayMetrics.density)
                        .coerceAtMost(min(view.width, view.height) / 2f)
                    outline.setRoundRect(0, 0, view.width, view.height, r)
                } else {
                    val d = min(view.width, view.height)
                    val l = (view.width - d) / 2
                    val t = (view.height - d) / 2
                    outline.setOval(l, t, l + d, t + d)
                }
            }
        }
        clipToOutline = true
        applyPoster()
        slots.forEach { slot ->
            slot.texture.isOpaque = !usePortraitCardOutline
            slot.texture.alpha = 0f
            slot.texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    slot.surface = Surface(st)
                    applyVideoTransform(slot)
                    if (!held) return
                    when {
                        want != null -> tryStart()
                        slot.player == null && !anyPlayer() -> lastPlay?.let { play(it.res, it.loop) }
                    }
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                    applyVideoTransform(slot)
                }

                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    release(slot)
                    slot.surface?.release()
                    slot.surface = null
                    return true
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
            }
            addView(slot.texture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /**
     * Take a player slot and start. Returns false when all slots are in use;
     * the view then keeps showing the poster.
     */
    fun enable(initial: State): Boolean {
        if (held) {
            setState(initial)
            return true
        }
        if (!acquireSlot()) return false
        held = true
        lastSignalAt = SystemClock.elapsedRealtime()
        if (!initial.oneShot) base = initial
        val wake = initial.oneShot && overlayAllowed(initial)
        state = base
        if (wake) playOverlay(initial) else startState(base)
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, WATCHDOG_TICK_MS)
        return true
    }

    /** Give the slot back and stop everything. Safe to call repeatedly. */
    fun disable() {
        if (!held) return
        held = false
        lastSeenAt = SystemClock.elapsedRealtime()
        generation++
        want = null
        cancelPending()
        handler.removeCallbacks(watchdog)
        slots.forEach { release(it); it.texture.animate().cancel(); it.texture.alpha = 0f }
        animate().cancel()
        scaleX = 1f
        scaleY = 1f
        budget.decrementAndGet()
    }

    /**
     * Ask for a state. One-shots (Waking, Flip, Milestone) play over whatever
     * is running and then return to the loop state; loop states follow the
     * debounce / priority rules in the class comment. [immediate] skips the
     * debounce (the user's own action).
     */
    fun setState(next: State, immediate: Boolean = false) {
        lastSignalAt = SystemClock.elapsedRealtime()
        if (next.oneShot) {
            if (held && overlayAllowed(next)) playOverlay(next)
            return
        }
        base = next
        if (!held) {
            state = next
            return
        }
        if (state.oneShot) {
            // Plays out; finishOneShot() continues with [base].
            cancelPending()
            return
        }
        if (next == state) {
            cancelPending()
            return
        }
        if (next == pendingTarget) return
        val escalate = next.priority > state.priority
        val wait = if (immediate || (escalate && next.priority >= State.WORKING.priority)) 0L else DEBOUNCE_MS
        schedule(next, wait)
    }

    /** Re-pick the clip when the light/dark theme or pet colour changed. */
    fun onThemeChanged() {
        applyPoster()
        if (!held) return
        val dark = isDark()
        val colour = PetAnimationManager.current(context)
        if ((dark == playingDark && colour == playingColour) || state.oneShot) return
        playingColour = colour
        play(PetAnimationManager.resFor(state, dark, colour), true)
    }

    // ------------------------------------------------------------------
    // State machine
    // ------------------------------------------------------------------

    private fun overlayAllowed(s: State): Boolean {
        if (s == State.WAKING && !wakeNeeded()) return false
        // Same or lower priority one-shot never cuts a running one-shot (and spam never restarts it).
        return !(state.oneShot && s.priority <= state.priority)
    }

    private fun playOverlay(s: State) {
        cancelPending()
        if (s == State.WAKING) hasWoken = true
        startState(s)
    }

    private fun schedule(next: State, wait: Long) {
        cancelPending()
        pendingTarget = next
        val run = Runnable { commit(next) }
        pendingRun = run
        handler.postDelayed(run, wait)
    }

    private fun cancelPending() {
        pendingRun?.let { handler.removeCallbacks(it) }
        pendingRun = null
        pendingTarget = null
    }

    private fun commit(next: State) {
        pendingRun = null
        pendingTarget = null
        if (!held || state.oneShot) return
        // A loop plays at least 1.8 s before something calmer replaces it.
        val played = SystemClock.elapsedRealtime() - stateStartedAt
        if (played < MIN_PLAY_MS && next.priority <= state.priority) {
            val run = Runnable { commit(next) }
            pendingRun = run
            pendingTarget = next
            handler.postDelayed(run, MIN_PLAY_MS - played)
            return
        }
        startState(next)
    }

    private fun startState(s: State) {
        state = s
        stateStartedAt = SystemClock.elapsedRealtime()
        if (s == State.FLIP || s == State.MILESTONE) bounce()
        val colour = PetAnimationManager.current(context)
        playingColour = colour
        play(PetAnimationManager.resFor(s, isDark(), colour), !s.oneShot)
    }

    private fun finishOneShot() {
        if (!held) return
        val back = base
        startState(back)
    }

    private fun bounce() {
        if (!GlassMotion.animationsOn(this)) return
        animate().cancel()
        animate().scaleX(1.06f).scaleY(1.06f).setDuration(140L).setInterpolator(ease)
            .withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(210L).setInterpolator(ease).start()
            }.start()
    }

    // ------------------------------------------------------------------
    // Playback (two stacked texture views = double buffer)
    // ------------------------------------------------------------------

    private fun isDark(): Boolean = !ChatThemeColors.isLight(context)

    private fun applyPoster() {
        val dark = isDark()
        if (posterDark == dark) return
        posterDark = dark
        if (usePortraitCardOutline) {
            // MP4 clips are opaque black (dark) or white (light); solid backdrop avoids
            // stretching square posters and hides FIT_CENTER bars seamlessly on clip switches.
            setBackgroundColor(if (dark) Color.BLACK else Color.WHITE)
        } else {
            setBackgroundResource(if (dark) R.drawable.jolly_poster_dark else R.drawable.jolly_poster_light)
        }
    }

    private fun applyVideoTransform(slot: Slot) {
        val vw = slot.texture.width.takeIf { it > 0 } ?: width
        val vh = slot.texture.height.takeIf { it > 0 } ?: height
        if (vw <= 0 || vh <= 0 || slot.videoW <= 0 || slot.videoH <= 0) return
        val scale = LiveCallController.computeVideoScale(
            viewW = vw,
            viewH = vh,
            videoW = slot.videoW,
            videoH = slot.videoH,
            fitCenter = usePortraitCardOutline
        )
        val matrix = Matrix()
        matrix.setScale(scale.scaleX, scale.scaleY, vw / 2f, vh / 2f)
        slot.texture.setTransform(matrix)
    }

    private fun anyPlayer(): Boolean = slots.any { it.player != null }

    private fun play(res: String, loop: Boolean) {
        if (!held) return
        generation++
        playingDark = isDark()
        val p = Play(res, loop)
        want = p
        lastPlay = p
        tryStart()
    }

    private fun tryStart() {
        val p = want ?: return
        if (!held || !isAttachedToWindow) return
        // The back view gets the next clip; the very first clip uses the front view.
        val target = if (slots[front].player == null) slots[front] else slots[1 - front]
        if (target.surface == null) return
        want = null
        openPlayer(target, p, generation)
    }

    private fun openPlayer(slot: Slot, p: Play, gen: Int) {
        val surf = slot.surface ?: return
        release(slot)
        val mp = MediaPlayer()
        try {
            PetClips.setSource(context, mp, p.res)
            mp.setSurface(surf)
            mp.isLooping = p.loop
            mp.setVolume(0f, 0f)
            // Keep scaling uniform across OEMs; applyVideoTransform() owns true aspect-ratio Matrix.
            mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            mp.setOnVideoSizeChangedListener { m, w, h ->
                if (gen == generation && slot.player === m && w > 0 && h > 0) {
                    slot.videoW = w
                    slot.videoH = h
                    handler.post {
                        if (gen == generation && slot.player === m) applyVideoTransform(slot)
                    }
                }
            }
            var shown = false
            val reveal = {
                if (!shown && gen == generation && slot.player === mp) {
                    shown = true
                    onFirstFrame(slot)
                }
            }
            mp.setOnPreparedListener { m ->
                if (gen != generation || slot.player !== m) return@setOnPreparedListener
                slot.prepared = true
                if (m.videoWidth > 0 && m.videoHeight > 0) {
                    slot.videoW = m.videoWidth
                    slot.videoH = m.videoHeight
                    applyVideoTransform(slot)
                }
                m.start()
                // Some devices never report the first frame: show it anyway.
                handler.postDelayed({ reveal() }, REVEAL_FALLBACK_MS)
            }
            mp.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) reveal()
                true
            }
            mp.setOnCompletionListener {
                if (gen == generation && slot.player === it && !p.loop) finishOneShot()
            }
            mp.setOnErrorListener { _, _, _ ->
                if (gen == generation) fail(slot)
                true
            }
            slot.player = mp
            slot.prepared = false
            mp.prepareAsync()
        } catch (e: Exception) {
            runCatching { mp.release() }
            slot.player = null
            fail(slot)
        }
    }

    /** The new clip has a frame: crossfade it over the old one (250 ms). */
    private fun onFirstFrame(slot: Slot) {
        slot.player?.let { mp ->
            if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                slot.videoW = mp.videoWidth
                slot.videoH = mp.videoHeight
            }
        }
        applyVideoTransform(slot)
        if (!shouldPlay()) runCatching { slot.player?.pause() }
        val old = slots[front]
        front = slots.indexOf(slot)
        val fade = GlassMotion.animationsOn(this)
        slot.texture.animate().cancel()
        slot.texture.bringToFront()
        if (fade) slot.texture.animate().alpha(1f).setDuration(FADE_MS).start() else slot.texture.alpha = 1f
        if (old !== slot) {
            old.texture.animate().cancel()
            val done = {
                if (slots[front] !== old) {
                    release(old)
                    old.texture.alpha = 0f
                }
            }
            val aspectChanged = usePortraitCardOutline &&
                (old.videoW != slot.videoW || old.videoH != slot.videoH)
            if (fade && old.texture.alpha > 0f) {
                old.texture.animate().alpha(0f)
                    .setDuration(if (aspectChanged) FADE_MS / 2 else FADE_MS)
                    .withEndAction(done)
                    .start()
            } else {
                done()
            }
        }
    }

    private fun fail(slot: Slot) {
        release(slot)
        if (slot === slots[front]) slot.texture.alpha = 0f
        onFailed?.invoke()
        // One-shot that cannot play: carry on with the loop state.
        if (state.oneShot) startState(base)
    }

    private fun release(slot: Slot) {
        val mp = slot.player ?: return
        slot.player = null
        slot.prepared = false
        slot.videoW = 0
        slot.videoH = 0
        runCatching { mp.setOnVideoSizeChangedListener(null) }
        runCatching { mp.setOnPreparedListener(null) }
        runCatching { mp.setOnInfoListener(null) }
        runCatching { mp.setOnCompletionListener(null) }
        runCatching { mp.setOnErrorListener(null) }
        runCatching { mp.reset() }
        runCatching { mp.release() }
    }

    private fun shouldPlay(): Boolean =
        held && isShown && windowVisibility == VISIBLE && GlassMotion.animationsOn(this)

    /** Pause while hidden, off-screen or with animations off; resume otherwise. */
    private fun syncPlayback() {
        slots.forEach { slot ->
            val mp = slot.player ?: return@forEach
            if (!slot.prepared) return@forEach
            runCatching {
                if (shouldPlay()) {
                    if (!mp.isPlaying) mp.start()
                } else if (mp.isPlaying) {
                    mp.pause()
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Layout & lifecycle
    // ------------------------------------------------------------------

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateOutline()
        slots.forEach { applyVideoTransform(it) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        PetAnimationManager.addListener(colourListener)
        applyPoster()
        if (reenableOnAttach && !held) {
            reenableOnAttach = false
            enable(state)
            return
        }
        if (held && !anyPlayer()) {
            val colour = PetAnimationManager.current(context)
            playingColour = colour
            want = lastPlay ?: Play(PetAnimationManager.resFor(state, isDark(), colour), !state.oneShot)
            tryStart()
        }
    }

    override fun onDetachedFromWindow() {
        PetAnimationManager.removeListener(colourListener)
        // D10: Stop watchdog, pending callbacks, players, and return the decoder slot on detach.
        val wasHeld = held
        reenableOnAttach = wasHeld
        disable()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncPlayback()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncPlayback()
    }

    companion object {
        /** Hardware video decoders are limited: at most this many views hold a player. */
        const val MAX_PLAYERS = 4

        private const val FADE_MS = 250L
        private const val DEBOUNCE_MS = 400L
        private const val MIN_PLAY_MS = 1_800L
        private const val REVEAL_FALLBACK_MS = 600L
        private const val STALE_MS = 5 * 60_000L
        private const val WATCHDOG_TICK_MS = 30_000L
        private const val WAKE_AFTER_AWAY_MS = 30 * 60_000L

        private val budget = AtomicInteger(0)

        /** Waking plays once per process start, and again after 30+ minutes away. */
        private var hasWoken = false
        private var lastSeenAt = 0L

        private fun wakeNeeded(): Boolean =
            !hasWoken || SystemClock.elapsedRealtime() - lastSeenAt > WAKE_AFTER_AWAY_MS

        private fun acquireSlot(): Boolean {
            while (true) {
                val current = budget.get()
                if (current >= MAX_PLAYERS) return false
                if (budget.compareAndSet(current, current + 1)) return true
            }
        }

        /** App situation (the pet's task) to the Jolly state. */
        fun stateFor(task: JarvisMascotView.PetTask): State = when (task) {
            JarvisMascotView.PetTask.WELCOME, JarvisMascotView.PetTask.WAVE -> State.WAKING
            JarvisMascotView.PetTask.ASK, JarvisMascotView.PetTask.DEBUG,
            JarvisMascotView.PetTask.SEARCH -> State.WORKING
            JarvisMascotView.PetTask.CODE, JarvisMascotView.PetTask.DEVELOP -> State.MAKING
            JarvisMascotView.PetTask.NOTES -> State.TAKING_NOTES
            JarvisMascotView.PetTask.MUSIC -> State.PLAYING_MUSIC
            JarvisMascotView.PetTask.HAPPY -> State.MILESTONE
            JarvisMascotView.PetTask.FLIP -> State.FLIP
            JarvisMascotView.PetTask.PAIR -> State.PAIR
            JarvisMascotView.PetTask.IDLE, JarvisMascotView.PetTask.SLEEPING,
            JarvisMascotView.PetTask.ERROR, JarvisMascotView.PetTask.TALKING,
            JarvisMascotView.PetTask.LISTENING -> State.IDLE
        }

        /** Raw clip for a state in the white or the black set (defaults to Beige for legacy callers). */
        internal fun resFor(state: State, dark: Boolean): String =
            PetAnimationManager.resFor(state, dark, PetAnimationManager.PetColour.BEIGE)
    }
}
