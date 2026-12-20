package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Outline
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.util.AttributeSet
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import com.jarvis.assistant.R
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/**
 * Jolly the pet, played from the original video animations in
 * `res/raw` (`jolly_*.mp4`, light set on white, `*_dark` set on black).
 *
 * One state machine ([State]) decides which clip plays. The clip set follows
 * the app theme ([ChatThemeColors.isLight]); every state has a white and a
 * black version (Taking Notes and Playing Music dark were keyed from the white
 * ones onto pure black and the desk darkened to match the originals).
 * Waking and Milestone play once and then return to Idle, everything else
 * loops. Changing state fades the old clip out and the new one in (about
 * 300 ms in total), a state that is already playing is never restarted, and
 * playback pauses while the view is hidden, off-screen or system animations
 * are off (a still first frame is shown then).
 *
 * The view is a circle: [TextureView] clipped to an oval outline, so the
 * square clip background never shows. Videos are muted and carry no audio.
 * Until the first frame is on screen (and whenever no player is available) the
 * circle shows a small still of the Idle pose, so it is never empty.
 *
 * Hardware decoders are a shared resource, so only [MAX_PLAYERS] views may
 * hold a player at once ([enable] returns false beyond that and the circle
 * keeps showing the still). A playback failure calls [onFailed] and leaves the
 * still in place.
 */
class JollyPetView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    enum class State {
        IDLE, WAKING, WORKING, MAKING, TAKING_NOTES, PLAYING_MUSIC, MILESTONE,
        /** Pet flips once (tap). */
        FLIP,
        /** Two pets working together (loops). */
        PAIR;

        /** Played once, then the pet returns to [IDLE]. */
        val oneShot: Boolean get() = this == WAKING || this == MILESTONE || this == FLIP
    }

    /** Called after a one-shot state (Waking / Milestone) finished and Idle took over. */
    var onOneShotFinished: ((State) -> Unit)? = null

    /** Called when a clip cannot be played; the owner should stop using this view. */
    var onFailed: (() -> Unit)? = null

    var state: State = State.IDLE
        private set

    /** True while this view holds one of the [MAX_PLAYERS] player slots. */
    val isActive: Boolean get() = held

    private val texture = TextureView(context)
    private var surface: Surface? = null
    private var player: MediaPlayer? = null
    private var prepared = false
    private var generation = 0
    private var currentRes = 0
    private var held = false

    init {
        setWillNotDraw(true)
        clipChildren = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val d = min(view.width, view.height)
                val l = (view.width - d) / 2
                val t = (view.height - d) / 2
                outline.setOval(l, t, l + d, t + d)
            }
        }
        clipToOutline = true
        applyPlaceholderColor()
        texture.isOpaque = true
        texture.alpha = 0f
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                surface = Surface(st)
                startPlayback()
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                generation++
                releasePlayer()
                surface?.release()
                surface = null
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
        addView(texture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /**
     * Take a player slot and start playing [initial]. Returns false when all
     * slots are in use (or this view could not start); the view then stays idle
     * and the owner should keep showing its previous pet.
     */
    fun enable(initial: State): Boolean {
        if (held) {
            setState(initial)
            return true
        }
        if (!acquireSlot()) return false
        held = true
        state = initial
        startPlayback()
        return true
    }

    /** Give the slot back and stop all playback. Safe to call repeatedly. */
    fun disable() {
        if (!held) return
        held = false
        generation++
        releasePlayer()
        texture.animate().cancel()
        texture.alpha = 0f
        budget.decrementAndGet()
    }

    /**
     * Switch the animation. Does nothing when [next] is already playing, and a
     * request for Idle never cuts a running one-shot short (it returns to Idle
     * by itself).
     */
    fun setState(next: State) {
        if (next == state && player != null) return
        if (next == State.IDLE && state.oneShot && player != null) return
        state = next
        if (held) startPlayback()
    }

    /** Re-pick the clip when the light/dark theme changed. */
    fun onThemeChanged() {
        applyPlaceholderColor()
        if (held && resFor(state, isDark()) != currentRes) startPlayback()
    }

    // ------------------------------------------------------------------
    // Playback
    // ------------------------------------------------------------------

    private fun isDark(): Boolean = !ChatThemeColors.isLight(context)

    private var posterDark: Boolean? = null

    /** The still of the Idle pose for the current theme (also the "loading" picture). */
    private fun applyPlaceholderColor() {
        val dark = isDark()
        if (posterDark == dark) return
        posterDark = dark
        setBackgroundResource(if (dark) R.drawable.jolly_poster_dark else R.drawable.jolly_poster_light)
    }

    private fun startPlayback() {
        if (!held || !isAttachedToWindow || surface == null) return
        val res = resFor(state, isDark())
        val gen = ++generation
        currentRes = res
        val begin = { if (gen == generation) openPlayer(res, !state.oneShot, gen) }
        val animate = GlassMotion.animationsOn(this) && texture.alpha > 0.01f && player != null
        if (animate) {
            texture.animate().cancel()
            texture.animate().alpha(0f).setDuration(FADE_OUT_MS).withEndAction(begin).start()
        } else {
            texture.animate().cancel()
            texture.alpha = 0f
            begin()
        }
    }

    private fun openPlayer(res: Int, loop: Boolean, gen: Int) {
        val surf = surface ?: return
        releasePlayer()
        val mp = MediaPlayer()
        try {
            resources.openRawResourceFd(res).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.setSurface(surf)
            mp.isLooping = loop
            mp.setVolume(0f, 0f)
            mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
            mp.setOnPreparedListener { p ->
                if (gen != generation) return@setOnPreparedListener
                prepared = true
                p.start()
            }
            mp.setOnInfoListener { p, what, _ ->
                if (gen == generation && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    revealFrame(p)
                }
                true
            }
            mp.setOnCompletionListener {
                if (gen == generation && !loop) finishOneShot()
            }
            mp.setOnErrorListener { _, _, _ ->
                if (gen == generation) fail()
                true
            }
            player = mp
            prepared = false
            mp.prepareAsync()
        } catch (e: Exception) {
            runCatching { mp.release() }
            player = null
            prepared = false
            fail()
        }
    }

    /** First frame is on screen: fade it in, and hold still when it should not move. */
    private fun revealFrame(p: MediaPlayer) {
        if (!shouldPlay()) runCatching { p.pause() }
        if (GlassMotion.animationsOn(this)) {
            texture.animate().cancel()
            texture.animate().alpha(1f).setDuration(FADE_IN_MS).start()
        } else {
            texture.alpha = 1f
        }
    }

    private fun finishOneShot() {
        val done = state
        state = State.IDLE
        onOneShotFinished?.invoke(done)
        // The callback may already have chosen the next clip (and started it).
        if (state == State.IDLE) startPlayback()
    }

    private fun fail() {
        generation++
        releasePlayer()
        texture.alpha = 0f
        onFailed?.invoke()
    }

    private fun releasePlayer() {
        val mp = player ?: return
        player = null
        prepared = false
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
        val mp = player ?: return
        if (!prepared) return
        runCatching {
            if (shouldPlay()) {
                if (!mp.isPlaying) mp.start()
            } else if (mp.isPlaying) {
                mp.pause()
            }
        }
    }

    // ------------------------------------------------------------------
    // Layout & lifecycle
    // ------------------------------------------------------------------

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateOutline()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyPlaceholderColor()
        if (held && player == null) startPlayback()
    }

    override fun onDetachedFromWindow() {
        generation++
        releasePlayer()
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
        /** Hardware video decoders are limited: at most this many live players. */
        const val MAX_PLAYERS = 4

        private const val FADE_OUT_MS = 120L
        private const val FADE_IN_MS = 180L

        private val budget = AtomicInteger(0)

        private fun acquireSlot(): Boolean {
            while (true) {
                val current = budget.get()
                if (current >= MAX_PLAYERS) return false
                if (budget.compareAndSet(current, current + 1)) return true
            }
        }

        /** App situation (the pet's existing task) to the Jolly clip. */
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

        /** Raw clip for a state in the white or the black set. */
        internal fun resFor(state: State, dark: Boolean): Int = when (state) {
            State.IDLE -> if (dark) R.raw.jolly_idle_dark else R.raw.jolly_idle
            State.WAKING -> if (dark) R.raw.jolly_waking_dark else R.raw.jolly_waking
            State.WORKING -> if (dark) R.raw.jolly_working_dark else R.raw.jolly_working
            State.MAKING -> if (dark) R.raw.jolly_making_dark else R.raw.jolly_making
            State.TAKING_NOTES -> if (dark) R.raw.jolly_taking_notes_dark else R.raw.jolly_taking_notes
            State.PLAYING_MUSIC -> if (dark) R.raw.jolly_playing_music_dark else R.raw.jolly_playing_music
            State.MILESTONE -> if (dark) R.raw.jolly_milestone_dark else R.raw.jolly_milestone
            State.FLIP -> if (dark) R.raw.pet_flip_dark else R.raw.pet_flip_light
            State.PAIR -> if (dark) R.raw.pet_pair_dark else R.raw.pet_pair_light
        }
    }
}
