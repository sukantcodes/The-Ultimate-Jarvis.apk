package com.jarvis.assistant.study.coding

/**
 * The brain that keeps the typing editor and the spoken explanation in step for a [CodeLesson].
 *
 * It is a pure, clock-driven state machine with no Android dependency, mirroring the contract of the
 * existing StudyPlayback: a segment is only finished when BOTH its code has finished being written
 * AND its explanation has finished. That ordering is what makes the guarantees hold:
 *
 *  - a segment's explanation can never start before that segment's code is on screen, and
 *  - the next segment's code never starts before the current explanation has finished.
 *
 * The owner ticks [update] with elapsed time and reacts to the emitted [Event]s (append code to the
 * editor, speak the explanation, scroll). When voice is on, the voice engine calls
 * [notifyExplanationFinished] from its completion callback; when voice is off, the explanation is
 * given an estimated reading duration so the pacing still feels deliberate.
 */
class ExplanationSynchronizer(
    val lesson: CodeLesson,
    var speed: Float = 1f,
    private val voiceEnabled: Boolean = true,
    private val msPerWord: Int = 300
) {
    sealed interface Event {
        data class SegmentStarted(val index: Int, val segment: CodeSegment) : Event
        /** [visibleCode] is this segment's revealed prefix; [fullVisibleCode] is the whole program so far. */
        data class CodeRevealed(val index: Int, val visibleCode: String, val fullVisibleCode: String) : Event
        data class CodeCompleted(val index: Int) : Event
        data class ExplanationStarted(val index: Int, val text: String) : Event
        data class ExplanationCompleted(val index: Int) : Event
        data class SegmentCompleted(val index: Int) : Event
        object LessonCompleted : Event
    }

    private enum class Phase { IDLE, WRITING, EXPLAINING, FINISHED }

    private val engines = lesson.segments.map { StreamingCodeEngine(it.code) }
    private val priorCode = StringBuilder()
    private var index = -1
    private var phase = Phase.IDLE
    private var phaseStart = 0L
    private var lastVisibleCount = -1
    private var explanationStarted = false
    private var explanationFinished = false

    var onEvent: ((Event) -> Unit)? = null

    val currentIndex: Int get() = index
    val isFinished: Boolean get() = phase == Phase.FINISHED

    /** Begin the lesson. Safe to call once; a repeat call is ignored. */
    fun start(nowMs: Long) {
        if (phase != Phase.IDLE) return
        if (lesson.isEmpty) {
            phase = Phase.FINISHED
            emit(Event.LessonCompleted)
            return
        }
        index = 0
        beginSegment(nowMs)
    }

    private fun beginSegment(nowMs: Long) {
        phase = Phase.WRITING
        phaseStart = nowMs
        lastVisibleCount = -1
        explanationStarted = false
        explanationFinished = false
        emit(Event.SegmentStarted(index, lesson.segments[index]))
    }

    /** Voice callback: the explanation for the current segment has finished speaking. */
    fun notifyExplanationFinished() {
        explanationFinished = true
    }

    /** Advance the machine to absolute time [nowMs] and emit any events that became due. */
    fun update(nowMs: Long) {
        if (phase == Phase.IDLE || phase == Phase.FINISHED) return
        val seg = lesson.segments[index]
        when (phase) {
            Phase.WRITING -> {
                val engine = engines[index]
                val visible = engine.visibleCharsAt(nowMs - phaseStart, speed)
                if (visible != lastVisibleCount) {
                    lastVisibleCount = visible
                    val partial = seg.code.substring(0, visible)
                    emit(Event.CodeRevealed(index, partial, priorCode.toString() + partial))
                }
                if (visible >= seg.code.length) {
                    emit(Event.CodeCompleted(index))
                    phase = Phase.EXPLAINING
                    phaseStart = nowMs
                }
            }
            Phase.EXPLAINING -> {
                if (!explanationStarted) {
                    explanationStarted = true
                    emit(Event.ExplanationStarted(index, seg.explanation))
                }
                val done = if (voiceEnabled) explanationFinished
                else (nowMs - phaseStart) >= estimateMs(seg.explanation)
                if (done) {
                    emit(Event.ExplanationCompleted(index))
                    priorCode.append(seg.code)
                    emit(Event.SegmentCompleted(index))
                    if (index + 1 < lesson.segments.size) {
                        index++
                        beginSegment(nowMs)
                    } else {
                        phase = Phase.FINISHED
                        emit(Event.LessonCompleted)
                    }
                }
            }
            else -> {}
        }
    }

    private fun estimateMs(text: String): Long {
        val words = text.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        return words.coerceAtLeast(1).toLong() * msPerWord
    }

    private fun emit(e: Event) {
        onEvent?.invoke(e)
    }
}
