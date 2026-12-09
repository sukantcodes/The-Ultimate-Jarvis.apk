package com.jarvis.assistant.ui.studyboard.coding

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.jarvis.assistant.study.coding.CodeLesson
import com.jarvis.assistant.study.coding.ExplanationSynchronizer

/**
 * Drives an [ExplanationSynchronizer] from the Android main looper and forwards its events to the UI.
 *
 * All timing lives in the pure synchronizer; this class only supplies the clock, so playback stays
 * unit-testable on the JVM while the view layer stays dumb. The ticker runs at ~33 ms (30 fps), which
 * is smooth for character reveal while staying cheap on low-end devices, and it stops itself the
 * moment the lesson finishes so no handler is left running in the background.
 *
 * Pausing preserves the elapsed lesson time by shifting the time origin rather than resetting it, so
 * a student can pause mid-explanation, leave, and resume exactly where the pen stopped.
 */
class LiveCodingPlayer(
    lesson: CodeLesson,
    voiceEnabled: Boolean,
    initialSpeed: Float = 1f
) {

    interface Listener {
        /** Append/replace the revealed code. [fullVisibleCode] is the whole program written so far. */
        fun onCodeRevealed(segmentIndex: Int, fullVisibleCode: String)

        /** This segment's code is fully written; its explanation may now begin. */
        fun onExplain(segmentIndex: Int, text: String)

        /** The explanation for this segment finished (voice completed or reading time elapsed). */
        fun onSegmentCompleted(segmentIndex: Int)

        /** The whole lesson has been written and explained. */
        fun onLessonCompleted()
    }

    private val handler = Handler(Looper.getMainLooper())
    private val sync = ExplanationSynchronizer(lesson, initialSpeed, voiceEnabled)

    private var listener: Listener? = null
    private var running = false
    private var started = false

    /** Lesson-relative elapsed time, independent of wall clock so pause/resume is exact. */
    private var elapsedMs = 0L
    private var lastTickRealtime = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.elapsedRealtime()
            elapsedMs += (now - lastTickRealtime)
            lastTickRealtime = now
            sync.update(elapsedMs)
            if (sync.isFinished) {
                running = false
                return
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    init {
        sync.onEvent = { event ->
            when (event) {
                is ExplanationSynchronizer.Event.CodeRevealed ->
                    listener?.onCodeRevealed(event.index, event.fullVisibleCode)
                is ExplanationSynchronizer.Event.ExplanationStarted ->
                    listener?.onExplain(event.index, event.text)
                is ExplanationSynchronizer.Event.SegmentCompleted ->
                    listener?.onSegmentCompleted(event.index)
                is ExplanationSynchronizer.Event.LessonCompleted ->
                    listener?.onLessonCompleted()
                else -> Unit
            }
        }
    }

    fun setListener(l: Listener?) {
        listener = l
    }

    /** Playback speed multiplier, forwarded to the pure synchronizer. */
    var speed: Float
        get() = sync.speed
        set(value) {
            sync.speed = value
        }

    val isRunning: Boolean get() = running
    val isFinished: Boolean get() = sync.isFinished
    val currentSegment: Int get() = sync.currentIndex

    /** Start, or resume after a pause. */
    fun play() {
        if (running || sync.isFinished) return
        running = true
        lastTickRealtime = SystemClock.elapsedRealtime()
        if (!started) {
            started = true
            sync.start(elapsedMs)
        }
        handler.post(tick)
    }

    fun pause() {
        running = false
        handler.removeCallbacks(tick)
    }

    /**
     * Called by the voice layer when it has finished speaking the current explanation. This is what
     * keeps narration and typing in lockstep: the next segment cannot start writing until this fires.
     */
    fun onVoiceFinished() {
        sync.notifyExplanationFinished()
    }

    /** Stop permanently and release the handler callbacks (call from onDestroy). */
    fun release() {
        pause()
        listener = null
        sync.onEvent = null
    }

    private companion object {
        const val TICK_MS = 33L
    }
}
