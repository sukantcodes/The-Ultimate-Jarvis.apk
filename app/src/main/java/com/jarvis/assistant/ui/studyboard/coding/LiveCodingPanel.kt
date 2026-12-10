package com.jarvis.assistant.ui.studyboard.coding

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.jarvis.assistant.R
import com.jarvis.assistant.study.coding.AdaptiveDifficultyEngine
import com.jarvis.assistant.study.coding.CodeExecutionSandbox
import com.jarvis.assistant.study.coding.CodeIssue
import com.jarvis.assistant.study.coding.CodeLesson
import com.jarvis.assistant.study.coding.CodeQualityEvaluator
import com.jarvis.assistant.study.coding.CodingChallenge
import com.jarvis.assistant.study.coding.Evaluation
import com.jarvis.assistant.study.coding.IssueDeduper
import com.jarvis.assistant.study.coding.LearningProgressStore
import com.jarvis.assistant.study.coding.LiveCodingMode
import com.jarvis.assistant.study.coding.LiveCodingPhase
import com.jarvis.assistant.study.coding.LiveCodingRouter
import com.jarvis.assistant.study.coding.LiveCodingSession
import com.jarvis.assistant.study.coding.LiveCodingSessionDisk
import com.jarvis.assistant.study.coding.LiveSyntaxAnalyzer
import com.jarvis.assistant.study.coding.RunReport
import com.jarvis.assistant.study.coding.SmartHintEngine
import com.jarvis.assistant.study.voice.StudyVoice
import com.jarvis.assistant.ui.studyboard.StudyTheme
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The Live Coding surface that opens inside the Study Board when a coding request is detected.
 * Teaching: the lesson is written progressively and each chunk is explained (and spoken) only after it is on screen.
 * Practice: the student edits code, gets live analysis and progressive hints, runs tests in the sandbox and submits.
 * The student's code is never replaced without an explicit tap (Reset).
 */
class LiveCodingPanel(context: Context, private val host: Host) : LinearLayout(context) {

    interface Host {
        /** The student left the session. [closeBoard] is true when it was opened straight from Chatbox. */
        fun onExit(closeBoard: Boolean)
    }

    private val pal = StudyTheme.palette(context)
    private val main = Handler(Looper.getMainLooper())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val progressStore = LearningProgressStore(context)

    private val liveEditor = LiveCodeEditorView(context)
    private val studentEditor = InteractiveCodeEditorView(context)
    private val titleView = StudyTheme.label(context, "", 15f, pal.textPrimary, bold = true)
    private val captionLabel = StudyTheme.label(context, "", 11f, pal.accent, bold = true, hud = true)
    private val captionText = StudyTheme.label(context, "", 13.5f, pal.textPrimary)
    private val promptView = StudyTheme.label(context, "", 13f, pal.textPrimary, bold = true)
    private val outputView = StudyTheme.label(context, "", 12.5f, pal.textSecondary).apply { typeface = android.graphics.Typeface.MONOSPACE }

    private lateinit var modeChip: TextView
    private lateinit var playChip: TextView
    private lateinit var skipChip: TextView
    private lateinit var runChip: TextView
    private lateinit var submitChip: TextView
    private lateinit var hintChip: TextView
    private lateinit var resetChip: TextView
    private lateinit var teachRow: LinearLayout
    private lateinit var practiceRow: LinearLayout
    private lateinit var outputScroll: ScrollView

    private var session: LiveCodingSession? = null
    private var lesson: CodeLesson? = null
    private var challenge: CodingChallenge? = null
    private var hints = SmartHintEngine(emptyList())
    private var hintsUsed = 0
    private var solutionOffered = false
    private var player: LiveCodingPlayer? = null
    private var voice: StudyVoice? = null
    private var speakToken = 0L
    private var speechGen = 0
    private var watchdog: Runnable? = null
    private var analysisGen = 0
    private var released = false
    private var paused = false
    private var challengeCode = ""
    private var freeCode = ""
    private var latestIssues: List<CodeIssue> = emptyList()
    private val deduper = IssueDeduper()
    private var fromChat = false

    init {
        orientation = VERTICAL
        setBackgroundColor(pal.baseBg)
        isClickable = true // swallow touches so the board underneath is not driven while coding
        val side = dp(10)
        setPadding(side, dp(28), side, dp(12))
        ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(side, b.top + dp(8), side, b.bottom + dp(8))
            insets
        }
        buildUi()
    }

    // ---------------------------------------------------------------------------------------------------------
    // UI
    // ---------------------------------------------------------------------------------------------------------
    private fun buildUi() {
        val header = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(titleView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        modeChip = StudyTheme.chip(context, "Guided", pal) { cycleMode() }
        header.addView(modeChip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        header.addView(StudyTheme.iconButton(context, R.drawable.ic_close, "Exit live coding", pal, sizeDp = 44, padDp = 12) { requestExit() })
        addView(header, LayoutParams(-1, -2))

        val editorFrame = FrameLayout(context).apply {
            background = StudyTheme.pillDrawable(context, 14f, pal.cardBg, pal.cardBorder)
            setPadding(dp(2), dp(2), dp(2), dp(2))
            clipToOutline = true
        }
        editorFrame.addView(liveEditor, FrameLayout.LayoutParams(-1, -1))
        editorFrame.addView(studentEditor, FrameLayout.LayoutParams(-1, -1))
        studentEditor.visibility = View.GONE
        addView(editorFrame, LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })

        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = StudyTheme.pillDrawable(context, 14f, pal.cardBg, pal.cardBorder)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        card.addView(captionLabel)
        card.addView(captionText, LayoutParams(-1, -2).apply { topMargin = dp(4) })
        card.addView(promptView, LayoutParams(-1, -2).apply { topMargin = dp(6) })
        addView(card, LayoutParams(-1, -2).apply { topMargin = dp(8) })
        promptView.visibility = View.GONE

        teachRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        playChip = StudyTheme.chip(context, "Pause", pal) { togglePause() }
        skipChip = StudyTheme.chip(context, "Skip to challenge", pal) { skipToChallenge() }
        teachRow.addView(playChip, LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        teachRow.addView(skipChip, LayoutParams(0, -2, 1.4f))
        addView(teachRow, LayoutParams(-1, -2).apply { topMargin = dp(8) })

        practiceRow = LinearLayout(context).apply { orientation = HORIZONTAL; visibility = View.GONE }
        runChip = StudyTheme.chip(context, "Run", pal) { runCode() }
        submitChip = StudyTheme.chip(context, "Submit", pal) { submitOrNext() }
        hintChip = StudyTheme.chip(context, "Hint", pal) { giveHint() }
        resetChip = StudyTheme.chip(context, "Reset", pal) { resetCode() }
        for (c in listOf(runChip, submitChip, hintChip, resetChip)) {
            practiceRow.addView(c, LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
        }
        addView(practiceRow, LayoutParams(-1, -2).apply { topMargin = dp(8) })

        outputScroll = ScrollView(context).apply {
            background = StudyTheme.pillDrawable(context, 12f, pal.surface, pal.cardBorder)
            visibility = View.GONE
        }
        outputView.setPadding(dp(10), dp(8), dp(10), dp(8))
        outputScroll.addView(outputView)
        addView(outputScroll, LayoutParams(-1, dp(130)).apply { topMargin = dp(8) })
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    // ---------------------------------------------------------------------------------------------------------
    // Session lifecycle
    // ---------------------------------------------------------------------------------------------------------
    fun start(s: LiveCodingSession, openedFromChat: Boolean) {
        fromChat = openedFromChat
        session = s
        lesson = LiveCodingRouter.lessonFor(s.language, s.concept)
        titleView.text = "Live coding - " + s.concept + " (" + s.language + ")"
        updateModeChip()
        when {
            s.mode == LiveCodingMode.FREE -> beginFree()
            s.phase == LiveCodingPhase.TEACHING -> beginTeaching()
            else -> beginChallenge(resume = true)
        }
    }

    private fun persist() { session?.let { LiveCodingSessionDisk.save(context, it) } }

    fun requestExit() {
        stopPlayback()
        persist()
        host.onExit(fromChat)
    }

    /** Releases timers, voice and the analysis thread. Safe to call more than once. */
    fun shutdown() {
        released = true
        stopPlayback()
        watchdog?.let { main.removeCallbacks(it) }
        voice?.let { runCatching { it.stop(); it.shutdown() } }
        voice = null
        worker.shutdownNow()
        persist()
    }

    private fun stopPlayback() {
        player?.release(); player = null
        liveEditor.stopCaret()
        speechGen++ // invalidates pending speech callbacks
        watchdog?.let { main.removeCallbacks(it) }
        runCatching { voice?.stop() }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Teaching
    // ---------------------------------------------------------------------------------------------------------
    private fun beginTeaching() {
        val l = lesson ?: return
        val s = session ?: return
        s.phase = LiveCodingPhase.TEACHING
        showTeachingUi()
        liveEditor.setLesson(l.language, l.fullCode)
        liveEditor.revealTo(0)
        liveEditor.startCaret()
        setCaption("Concept", l.intro)
        val p = LiveCodingPlayer(l, voiceEnabled = true)
        player = p
        p.setListener(object : LiveCodingPlayer.Listener {
            override fun onCodeRevealed(segmentIndex: Int, fullVisibleCode: String) { liveEditor.revealTo(fullVisibleCode.length) }
            override fun onExplain(segmentIndex: Int, text: String) {
                setCaption("Explanation " + (segmentIndex + 1) + " of " + l.segments.size, text)
                speak(text) { player?.onVoiceFinished() }
            }
            override fun onSegmentCompleted(segmentIndex: Int) { session?.completedSegments = segmentIndex + 1; persist() }
            override fun onLessonCompleted() { finishTeaching() }
        })
        persist()
        speak(l.intro) { player?.play() }
    }

    private fun finishTeaching() {
        val l = lesson ?: return
        val s = session ?: return
        liveEditor.revealAll()
        liveEditor.stopCaret()
        progressStore.update { it.withLesson(s.language, s.concept) }
        val wrap = StringBuilder()
        if (l.expectedOutput.isNotBlank()) wrap.append("Expected output: ").append(l.expectedOutput).append('\n')
        if (l.commonMistakes.isNotEmpty()) wrap.append("Common mistakes: ").append(l.commonMistakes.joinToString("; ")).append('\n')
        if (l.realWorld.isNotEmpty()) wrap.append("Real world: ").append(l.realWorld.joinToString("; "))
        showOutput(wrap.toString().trim())
        val spoken = "That's the lesson. " + (if (l.expectedOutput.isNotBlank()) "The expected output is " + l.expectedOutput + ". " else "") +
            (l.commonMistakes.firstOrNull()?.let { "A common mistake: $it. " } ?: "") +
            (l.realWorld.firstOrNull()?.let { "In the real world: $it. " } ?: "")
        setCaption("Wrap-up", spoken.trim())
        speak(spoken) { beginChallenge(resume = false) }
    }

    private fun skipToChallenge() {
        val s = session ?: return
        stopPlayback()
        liveEditor.revealAll()
        if (s.phase == LiveCodingPhase.TEACHING) progressStore.update { it.withLesson(s.language, s.concept) }
        beginChallenge(resume = false)
    }

    private fun togglePause() {
        paused = !paused
        if (paused) { player?.pause(); runCatching { voice?.pause() } } else { player?.play(); runCatching { voice?.resume() } }
        playChip.text = if (paused) "Resume" else "Pause"
    }

    // ---------------------------------------------------------------------------------------------------------
    // Challenge / practice
    // ---------------------------------------------------------------------------------------------------------
    private fun beginChallenge(resume: Boolean) {
        val s = session ?: return
        stopPlayback()
        s.phase = LiveCodingPhase.CHALLENGE
        val saved = if (resume && s.challengeKey.isNotBlank()) AdaptiveDifficultyEngine.byId(s.language, s.concept, s.challengeKey) else null
        val ch = saved ?: AdaptiveDifficultyEngine.pick(s.language, s.concept, progressStore.load()).first
        s.challengeKey = AdaptiveDifficultyEngine.challengeId(ch)
        if (saved == null) { s.studentCode = ""; s.challengeSolved = false; progressStore.update { it.withChallengeShown(s.challengeKey) } }
        challenge = ch
        hints = SmartHintEngine(ch.hints); hintsUsed = 0; solutionOffered = false
        deduper.reset(); latestIssues = emptyList()
        challengeCode = s.studentCode.ifBlank { ch.starterCode }
        showPracticeUi()
        studentEditor.setLanguage(ch.language)
        studentEditor.reset(challengeCode)
        studentEditor.onCodeSettled = { code -> onCodeSettled(code) }
        promptView.text = ch.title + ": " + ch.prompt
        promptView.visibility = View.VISIBLE
        setCaption("Your challenge", ch.prompt)
        applyMode()
        persist()
        if (!resume) speak("Your challenge. " + ch.prompt) { }
    }

    private fun beginFree() {
        val s = session ?: return
        stopPlayback()
        challenge = null
        showPracticeUi()
        studentEditor.setLanguage(s.language)
        studentEditor.reset(freeCode.ifBlank { s.studentCode })
        studentEditor.onCodeSettled = { code -> onCodeSettled(code) }
        promptView.visibility = View.GONE
        setCaption("Free practice", "Write any " + s.language + " code and press Run. Nothing is graded here.")
        applyMode()
    }

    private fun onCodeSettled(code: String) {
        val s = session ?: return
        if (s.mode == LiveCodingMode.FREE) freeCode = code else { challengeCode = code; s.studentCode = code }
        persist()
        if (s.mode != LiveCodingMode.GUIDED || challenge == null) return
        val ch = challenge ?: return
        val gen = ++analysisGen
        val lang = ch.language
        if (worker.isShutdown) return
        worker.execute {
            val issues = LiveSyntaxAnalyzer.analyze(lang, code, ch)
            main.post {
                if (released || gen != analysisGen) return@post
                latestIssues = issues
                studentEditor.setIssueLines(issues.map { it.line }.toSet())
                val fresh = deduper.fresh(issues)
                if (fresh.isNotEmpty()) {
                    val i = fresh.first()
                    showOutput("Line " + i.line + ": " + i.message + "\nHint: " + i.hint)
                }
            }
        }
    }

    private fun runCode() {
        val s = session ?: return
        val code = studentEditor.code
        showOutput("Running...")
        val ch = challenge
        val free = s.mode == LiveCodingMode.FREE || ch == null
        if (worker.isShutdown) return
        worker.execute {
            val report = if (free) CodeExecutionSandbox.runScript(s.language, code) else CodeExecutionSandbox.grade(ch!!, code)
            main.post { if (!released) showOutput(formatReport(report, free)) }
        }
    }

    private fun submitOrNext() {
        val s = session ?: return
        val ch = challenge ?: return
        if (s.challengeSolved) { beginChallenge(resume = false); return }
        val code = studentEditor.code
        showOutput("Checking your solution...")
        if (worker.isShutdown) return
        worker.execute {
            val report = CodeExecutionSandbox.grade(ch, code)
            val eval = CodeQualityEvaluator.evaluate(ch, code, report)
            main.post { if (!released) onSubmitted(ch, report, eval) }
        }
    }

    private fun onSubmitted(ch: CodingChallenge, report: RunReport, eval: Evaluation) {
        val s = session ?: return
        val sb = StringBuilder(formatReport(report, false))
        sb.append("\n\nScore ").append(eval.total).append("/100  (tests ").append(eval.correctness)
            .append(", readability ").append(eval.readability).append(", efficiency ").append(eval.efficiency)
            .append(", concept ").append(eval.conceptUse).append(")")
        eval.feedback.forEach { sb.append("\n- ").append(it) }
        if (!report.executable) {
            showOutput(sb.toString())
            return
        }
        val kinds = (if (report.passedCount < report.outcomes.size) listOf("failed-tests") else emptyList()) + latestIssues.map { it.kind }
        val updated = progressStore.update { it.withAttempt(s.concept, eval.passed, kinds) }
        if (eval.passed) {
            s.challengeSolved = true
            s.phase = LiveCodingPhase.REVIEW
            submitChip.text = "Next"
            val summary = AdaptiveDifficultyEngine.summary(updated, s.concept, true, hintsUsed)
            sb.append("\n\n").append(summary)
            setCaption("Solved", summary)
            speak("Well done. Your solution passes every test.") { }
        } else if (s.mode == LiveCodingMode.GUIDED) {
            latestIssues.firstOrNull()?.let { sb.append("\n\nHint: ").append(it.hint) }
        }
        persist()
        showOutput(sb.toString())
    }

    private fun giveHint() {
        val s = session ?: return
        val ch = challenge ?: return
        if (s.mode != LiveCodingMode.GUIDED) return
        val text = when {
            hints.hasMore -> { hintsUsed++; (latestIssues.firstOrNull()?.let { "About line " + it.line + ": " + it.hint + "\n\n" } ?: "") + (hints.next() ?: "") }
            !solutionOffered -> { solutionOffered = true; "That was the last hint. Tap Hint once more if you want to see a worked solution. Your own code will not be changed." }
            else -> "Worked solution (your code is untouched):\n" + ch.referenceSolution
        }
        showOutput(text)
    }

    private fun resetCode() {
        val ch = challenge
        if (session?.mode == LiveCodingMode.FREE || ch == null) { freeCode = ""; studentEditor.reset("") }
        else { studentEditor.reset(ch.starterCode); session?.studentCode = "" ; challengeCode = ch.starterCode }
        studentEditor.setIssueLines(emptySet())
        deduper.reset()
        showOutput("Code reset to the starting point.")
    }

    // ---------------------------------------------------------------------------------------------------------
    // Modes
    // ---------------------------------------------------------------------------------------------------------
    private fun cycleMode() {
        val s = session ?: return
        val old = s.mode
        s.mode = when (old) { LiveCodingMode.GUIDED -> LiveCodingMode.EXAM; LiveCodingMode.EXAM -> LiveCodingMode.FREE; LiveCodingMode.FREE -> LiveCodingMode.GUIDED }
        updateModeChip()
        when {
            s.mode == LiveCodingMode.FREE -> { if (old != LiveCodingMode.FREE) challengeCode = studentEditor.code.ifBlank { challengeCode }; beginFree() }
            old == LiveCodingMode.FREE -> { freeCode = studentEditor.code; beginChallenge(resume = s.challengeKey.isNotBlank()) }
            else -> { applyMode(); studentEditor.setIssueLines(emptySet()) }
        }
        persist()
    }

    private fun updateModeChip() {
        modeChip.text = when (session?.mode) { LiveCodingMode.EXAM -> "Exam"; LiveCodingMode.FREE -> "Free"; else -> "Guided" }
    }

    private fun applyMode() {
        val mode = session?.mode ?: LiveCodingMode.GUIDED
        runChip.visibility = if (mode == LiveCodingMode.EXAM) View.GONE else View.VISIBLE
        hintChip.visibility = if (mode == LiveCodingMode.GUIDED) View.VISIBLE else View.GONE
        submitChip.visibility = if (mode == LiveCodingMode.FREE) View.GONE else View.VISIBLE
        submitChip.text = if (session?.challengeSolved == true) "Next" else "Submit"
        if (mode == LiveCodingMode.EXAM) showOutput("Exam mode: no hints or live checking. Write your solution, then press Submit to be evaluated.")
        if (mode != LiveCodingMode.GUIDED) { studentEditor.setIssueLines(emptySet()); analysisGen++ }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------------------
    private fun showTeachingUi() {
        liveEditor.visibility = View.VISIBLE; studentEditor.visibility = View.GONE
        teachRow.visibility = View.VISIBLE; practiceRow.visibility = View.GONE
        promptView.visibility = View.GONE; outputScroll.visibility = View.GONE
        paused = false; playChip.text = "Pause"
    }

    private fun showPracticeUi() {
        liveEditor.visibility = View.GONE; studentEditor.visibility = View.VISIBLE
        teachRow.visibility = View.GONE; practiceRow.visibility = View.VISIBLE
    }

    private fun setCaption(label: String, text: String) { captionLabel.text = label.uppercase(Locale.ROOT); captionText.text = text }

    private fun showOutput(text: String) {
        outputScroll.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        outputView.text = text
        outputScroll.post { outputScroll.fullScroll(View.FOCUS_UP) }
    }

    private fun formatReport(r: RunReport, free: Boolean): String {
        if (!r.executable) return r.note
        val sb = StringBuilder()
        if (r.error != null) {
            sb.append(if (r.errorLine > 0) "Line ${r.errorLine}: " else "").append(r.error)
            if (r.limitHit) sb.append("\nYour code was stopped safely.")
        }
        if (r.stdout.isNotBlank()) { if (sb.isNotEmpty()) sb.append("\n\n"); sb.append(r.stdout.trimEnd()) }
        if (!free) {
            for (o in r.outcomes) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(if (o.passed) "PASS " else "FAIL ").append(o.test.name).append(" (").append(o.test.kind.name.lowercase(Locale.ROOT)).append(")")
                if (!o.passed) sb.append(": ").append(o.error ?: ("expected " + o.test.expected + ", got " + o.actual))
            }
            if (r.outcomes.isNotEmpty() && r.error == null) sb.append("\n\n").append(r.passedCount).append(" of ").append(r.outcomes.size).append(" tests passed")
        }
        return sb.toString().ifBlank { "Ran with no output." }
    }

    /** Speaks [text] with the Study Board voice, then calls [onDone] exactly once (voice finished, failed, or a reading-time watchdog). */
    private fun speak(text: String, onDone: () -> Unit) {
        if (released) return
        val gen = ++speechGen
        var done = false
        val finish = {
            if (!done && gen == speechGen && !released) { done = true; watchdog?.let { main.removeCallbacks(it) }; onDone() }
        }
        watchdog?.let { main.removeCallbacks(it) }
        val words = text.trim().split(' ').count { it.isNotBlank() }
        var voiceOk = true
        try {
            val v = voice ?: StudyVoice(context).also { voice = it }
            v.setCallback(object : StudyVoice.Callback {
                override fun onFinished(token: Long, ok: Boolean, reason: String) {
                    main.post { if (token == speakToken || !ok) finish() }
                }
            })
            speakToken = v.speak(text, Locale.ENGLISH)
        } catch (e: Exception) {
            voiceOk = false
        }
        val wait = if (voiceOk) words * 450L + 10_000L else words * 330L + 600L
        val wd = Runnable { finish() }
        watchdog = wd
        main.postDelayed(wd, wait)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (!released) { stopPlayback(); persist() }
    }
}
