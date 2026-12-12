package com.jarvis.assistant.mindfresh.play.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.Manifest
import android.content.pm.PackageManager
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.jarvis.assistant.study.voice.StudyVoiceInput
import com.jarvis.assistant.mindfresh.play.MindFreshLanguage
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.mindfresh.play.ChessPiece
import com.jarvis.assistant.mindfresh.play.ChessMove
import com.jarvis.assistant.mindfresh.play.Difficulty
import com.jarvis.assistant.mindfresh.play.L3
import com.jarvis.assistant.mindfresh.play.MindFreshGame
import com.jarvis.assistant.mindfresh.play.MindFreshGames
import com.jarvis.assistant.mindfresh.play.SnakeDirection
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

/**
 * The MindFresh launcher, game board and coach screens. Built in code with the app's theme colours (no fixed colours),
 * driven entirely by [PlayViewModel]; rotation rebuilds the views while the game itself carries on.
 */
class MindFreshPlayActivity : AppCompatActivity() {
    private val vm: PlayViewModel by viewModels()
    private lateinit var palette: PlayPalette
    private lateinit var root: FrameLayout
    private val density by lazy { resources.displayMetrics.density }

    // Widgets of the screen currently shown; rebuilt whenever [buildKey] changes.
    private var buildKey = ""
    private var board: BoardView? = null
    private var statusView: TextView? = null
    private var scoreView: TextView? = null
    private var bubbleView: TextView? = null
    private var hintButton: Button? = null
    private var whyButton: Button? = null
    private var pauseButton: Button? = null
    private var rollButton: Button? = null
    private var padRow: View? = null
    private var overRow: View? = null
    private var playRow: View? = null
    private var showMeButton: Button? = null
    private var nextButton: Button? = null
    private var promotionDialog: AlertDialog? = null
    private var chatView: TextView? = null
    private var chatScroll: ScrollView? = null
    private var chatPanel: View? = null
    private var chatInput: EditText? = null
    private var micButton: Button? = null
    private var voiceInput: StudyVoiceInput? = null
    private var listeningNow = false
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { if (vm.startLive() != null || !vm.liveActive()) startListening() } else Toast.makeText(this, t(PlayText.micDenied), Toast.LENGTH_LONG).show()
    }

    private val lang get() = vm.language
    private fun t(text: L3) = text.get(lang)
    private fun dp(v: Int) = (v * density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager.applyTheme(this)
        palette = PlayPalette(this)
        root = FrameLayout(this).apply { setBackgroundColor(palette.bg) }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (vm.screen == PlayScreen.LAUNCHER) finish() else vm.openLauncher()
            }
        })
        if (savedInstanceState == null) handleIntent(intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { vm.revision.collect { render() } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.onForeground()
    }

    override fun onStop() {
        vm.onBackground()
        runCatching { voiceInput?.cancel() }
        listeningNow = false
        super.onStop()
    }

    override fun onDestroy() {
        promotionDialog?.dismiss()
        runCatching { voiceInput?.cancel() }
        super.onDestroy()
    }

    private fun handleIntent(i: Intent?) {
        val gameId = i?.getStringExtra(EXTRA_GAME_ID)
        when (i?.getStringExtra(EXTRA_ACTION)) {
            ACTION_PLAY -> if (gameId != null) vm.startGame(gameId, true, 2, vm.store.difficulty)
            ACTION_RESUME -> if (gameId != null && !vm.resumeGame(gameId)) vm.openLauncher()
            else -> if (vm.session == null) vm.openLauncher()
        }
    }

    // ---- rendering ----------------------------------------------------------------------------------------------

    private fun render() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val key = "${vm.screen}|${vm.session?.hashCode()}|${vm.drill?.drillId}|${vm.drillFinished}|$landscape|${vm.language}"
        if (key != buildKey) {
            buildKey = key
            root.removeAllViews()
            when (vm.screen) {
                PlayScreen.LAUNCHER -> root.addView(buildLauncher(landscape))
                PlayScreen.GAME, PlayScreen.COACH -> root.addView(buildGameScreen(landscape))
            }
        }
        if (vm.screen != PlayScreen.LAUNCHER) updateGame()
        showPromotionIfNeeded()
    }

    private fun updateGame() {
        val s = vm.session
        val coaching = vm.screen == PlayScreen.COACH
        board?.apply {
            palette = this@MindFreshPlayActivity.palette
            show(s, vm.overlay)
            contentDescription = t(PlayText.boardDescription) + ". " + vm.boardDescription()
            alpha = if (s?.paused == true) 0.45f else 1f
            requestLayout()
        }
        statusView?.text = vm.statusLine()
        val scores = vm.scoreboard()
        scoreView?.apply {
            visibility = if (scores.isEmpty()) View.GONE else View.VISIBLE
            text = scores.joinToString("   ·   ") { "${it.first}: ${it.second}" }
        }
        bubbleView?.apply {
            text = vm.bubble
            visibility = if (vm.bubble.isBlank()) View.GONE else View.VISIBLE
        }
        chatPanel?.visibility = if (s == null || s.game.realtime) View.GONE else View.VISIBLE
        micButton?.text = when (vm.liveStatus) {
            PlayViewModel.LiveStatus.CONNECTING -> "…"
            PlayViewModel.LiveStatus.LIVE -> "■"
            PlayViewModel.LiveStatus.OFF -> if (listeningNow) "■" else "🎤"
        }
        ensureLiveMic()
        chatView?.apply {
            text = vm.chat.takeLast(6).joinToString("\n\n") { (if (it.fromUser) "› " else "JARVIS: ") + it.text }
            (parent as? View)?.visibility = if (vm.chat.isEmpty()) View.GONE else View.VISIBLE
            chatScroll?.post { chatScroll?.fullScroll(View.FOCUS_DOWN) }
        }
        val finished = s?.isFinished == true
        if (coaching) {
            showMeButton?.visibility = if (vm.drill != null && !vm.drillSolved) View.VISIBLE else View.GONE
            nextButton?.visibility = if (vm.drillSolved) View.VISIBLE else View.GONE
            return
        }
        overRow?.visibility = if (finished) View.VISIBLE else View.GONE
        playRow?.visibility = if (finished) View.GONE else View.VISIBLE
        val realtime = s?.game?.realtime == true
        padRow?.visibility = if (realtime && !finished) View.VISIBLE else View.GONE
        rollButton?.visibility = if (s?.game?.id == "ludo" && !finished) View.VISIBLE else View.GONE
        rollButton?.isEnabled = vm.canRoll
        hintButton?.visibility = if (realtime) View.GONE else View.VISIBLE
        whyButton?.visibility = if (realtime) View.GONE else View.VISIBLE
        pauseButton?.text = t(if (s?.paused == true) PlayText.resume else PlayText.pause)
    }

    private fun showPromotionIfNeeded() {
        val choices = vm.pendingPromotion
        if (choices == null) { promotionDialog?.dismiss(); promotionDialog = null; return }
        if (promotionDialog?.isShowing == true) return
        val names = choices.map { m ->
            when ((m as? ChessMove)?.promotion?.let { kotlin.math.abs(it) }) {
                ChessPiece.ROOK -> t(PlayText.rook)
                ChessPiece.BISHOP -> t(PlayText.bishop)
                ChessPiece.KNIGHT -> t(PlayText.knight)
                else -> t(PlayText.queen)
            }
        }.toTypedArray()
        promotionDialog = AlertDialog.Builder(this)
            .setTitle(t(PlayText.choosePromotion))
            .setItems(names) { _, which -> if (vm.screen == PlayScreen.COACH) vm.chooseDrillPromotion(which) else vm.choosePromotion(which) }
            .setOnCancelListener { vm.cancelPromotion() }
            .show()
    }

    // ---- shared widgets -----------------------------------------------------------------------------------------

    private fun surface(fill: Int, stroke: Int, radiusDp: Int = 16): GradientDrawable = GradientDrawable().apply {
        setColor(fill); cornerRadius = radiusDp * density; setStroke(dp(1), stroke)
    }

    private fun label(text: String, sp: Float, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
        this.text = text; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(text: String, primary: Boolean = false, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        minHeight = dp(48); minimumHeight = dp(48); minWidth = dp(56); minimumWidth = dp(56)
        setPadding(dp(14), 0, dp(14), 0)
        setTextColor(if (!primary) palette.text else if (androidx.core.graphics.ColorUtils.calculateLuminance(palette.accent) > 0.5) Color.BLACK else Color.WHITE)
        background = surface(if (primary) palette.accent else palette.card, if (primary) palette.accent else palette.border, 24)
        stateListAnimator = null
        setOnClickListener { onClick() }
    }

    private fun weighted(v: View, weight: Float = 1f, margin: Int = 4): View = v.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply { setMargins(dp(margin), dp(margin), dp(margin), dp(margin)) }
    }

    // ---- launcher -----------------------------------------------------------------------------------------------

    private fun buildLauncher(landscape: Boolean): View {
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        scroll.addView(column)

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(button("‹") { finish() }.apply { contentDescription = t(PlayText.back) })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        titles.addView(label(t(PlayText.title), 26f, palette.text, true))
        titles.addView(label(t(PlayText.subtitle), 13f, palette.textSecondary))
        header.addView(titles)
        column.addView(header)

        vm.store.lastSavedGameId()?.let { saved ->
            MindFreshGames.byId(saved)?.let { game ->
                val card = label("▶  ${t(PlayText.resume)}: ${game.title}", 16f, palette.text, true).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = dp(56)
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                    background = surface(palette.blend(palette.card, palette.accent, 0.35f), palette.accent)
                    setOnClickListener { if (!vm.resumeGame(saved)) vm.openLauncher() }
                    contentDescription = "${t(PlayText.resume)} ${game.title}"
                }
                column.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
            }
        }

        val widthDp = resources.displayMetrics.widthPixels / density
        val columns = when { widthDp >= 840 -> 4; widthDp >= 560 || landscape -> 3; else -> 2 }
        var row: LinearLayout? = null
        MindFreshGames.all.forEachIndexed { i, game ->
            if (i % columns == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                column.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
            }
            row!!.addView(gameCard(game), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        // Pad the last row so cards keep an equal width.
        val remainder = MindFreshGames.all.size % columns
        if (remainder != 0) repeat(columns - remainder) { row?.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(4), 0, dp(4), 0) }) }

        column.addView(CheckBox(this).apply {
            text = t(PlayText.coachAssist); setTextColor(palette.text); minHeight = dp(48)
            isChecked = vm.store.coachAssist
            setOnCheckedChangeListener { _, on -> vm.toggleCoachAssist(on) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
        column.addView(CheckBox(this).apply {
            text = t(PlayText.voice); setTextColor(palette.text); minHeight = dp(48)
            isChecked = vm.store.voiceCommentary
            setOnCheckedChangeListener { _, on -> vm.toggleVoice(on) }
        })
        return scroll
    }

    private fun gameCard(game: MindFreshGame<*, *>): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            minimumHeight = dp(132)
            setPadding(dp(10), dp(14), dp(10), dp(12))
            background = surface(palette.card, palette.border)
            isClickable = true; isFocusable = true
            contentDescription = "${game.title}. ${game.tagline}"
            setOnClickListener { showSetup(game) }
        }
        card.addView(GameIconView(this, game.iconKey, palette), LinearLayout.LayoutParams(dp(48), dp(48)))
        card.addView(label(game.title, 15f, palette.text, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) })
        card.addView(label(game.tagline, 12f, palette.textSecondary).apply { gravity = Gravity.CENTER })
        if (vm.store.hasSavedSession(game.id)) card.addView(label("● ${t(PlayText.resumeBadge)}", 11f, palette.accent, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) })
        return card
    }

    private fun showSetup(game: MindFreshGame<*, *>) {
        val single = game.engine.maximumPlayers == 1
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        var versus = true
        var count = 2
        var difficulty = vm.store.difficulty

        fun radios(options: List<String>, selected: Int, onPick: (Int) -> Unit): RadioGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            options.forEachIndexed { i, text ->
                addView(RadioButton(context).apply { this.text = text; id = View.generateViewId(); setTextColor(palette.text); minHeight = dp(48); isChecked = i == selected })
            }
            setOnCheckedChangeListener { group, checked -> onPick(group.indexOfChild(group.findViewById(checked))) }
        }

        if (!single) {
            form.addView(radios(listOf(t(PlayText.vsJarvis), t(PlayText.localPlay)), 0) { versus = it == 0 })
            if (game.engine.maximumPlayers > 2) {
                form.addView(label(PlayText.players.fill(lang, "").trim(), 13f, palette.textSecondary))
                val options = (game.engine.minimumPlayers..game.engine.maximumPlayers).toList()
                form.addView(radios(options.map { it.toString() }, 0) { count = options[it] })
            }
        }
        form.addView(label(t(PlayText.difficulty), 13f, palette.textSecondary).apply { setPadding(0, dp(8), 0, 0) })
        val levels = listOf(Difficulty.EASY, Difficulty.MEDIUM, Difficulty.HARD)
        form.addView(radios(listOf(t(PlayText.easy), t(PlayText.medium), t(PlayText.hard)), levels.indexOf(difficulty)) { difficulty = levels[it] })

        val builder = AlertDialog.Builder(this)
            .setTitle(PlayText.setupTitle.fill(lang, game.title))
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton(t(PlayText.start)) { _, _ -> vm.startGame(game.id, versus, count, difficulty) }
            .setNegativeButton(t(PlayText.cancel), null)
        if (game.coachable) builder.setNeutralButton(t(PlayText.coach)) { _, _ -> vm.openCoach(game.id) }
        builder.show()
    }

    // ---- game and coach screen ----------------------------------------------------------------------------------

    private fun buildGameScreen(landscape: Boolean): View {
        val coaching = vm.screen == PlayScreen.COACH
        val s = vm.session

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(button("‹") { vm.openLauncher() }.apply { contentDescription = t(PlayText.back) })
        val title = if (coaching) vm.drill?.title?.let { PlayText.drillTitle.fill(lang, it) } ?: t(PlayText.coach) else s?.game?.title.orEmpty()
        top.addView(label(title, 18f, palette.text, true).apply { setPadding(dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val status = label("", 16f, palette.text, true).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(6), 0, dp(2)) }
        val score = label("", 13f, palette.textSecondary).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val bubble = label("", 14f, palette.text).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = surface(palette.blend(palette.card, palette.accent, 0.18f), palette.border)
        }
        statusView = status; scoreView = score; bubbleView = bubble
        val boardView = BoardView(this).apply {
            palette = this@MindFreshPlayActivity.palette
            onTap = { vm.onTap(it) }
            onSwipe = { vm.steer(it) }
        }
        board = boardView

        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (coaching) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val showMe = button(t(PlayText.showMe)) { vm.drillDemo() }
            val next = button(t(PlayText.nextLesson), primary = true) { vm.nextDrill() }
            showMeButton = showMe; nextButton = next
            row.addView(weighted(showMe))
            row.addView(weighted(button(t(PlayText.tryAgain)) { vm.retryDrill() }))
            row.addView(weighted(next))
            actions.addView(row)
        } else {
            val play = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val hintBtn = button(t(PlayText.hint)) { vm.hint() }
            val whyBtn = button(t(PlayText.why)) { vm.why() }
            val pauseBtn = button(t(PlayText.pause)) { vm.togglePause() }
            hintButton = hintBtn; whyButton = whyBtn; pauseButton = pauseBtn
            play.addView(weighted(hintBtn)); play.addView(weighted(whyBtn))
            if (s != null && s.game.coachable) play.addView(weighted(button(t(PlayText.coach)) { vm.openCoach(s.game.id) }))
            play.addView(weighted(pauseBtn))
            playRow = play
            val rollBtn = button(t(PlayText.roll), primary = true) { vm.roll() }
            val pad = buildPad()
            rollButton = rollBtn; padRow = pad
            val over = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            over.addView(weighted(button(t(PlayText.restart), primary = true) { vm.restart() }))
            over.addView(weighted(button(t(PlayText.exit)) { vm.exitGame() }))
            overRow = over
            actions.addView(rollBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            actions.addView(pad); actions.addView(play); actions.addView(over)
        }

        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(status); heading.addView(score)

        val infoColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        infoColumn.addView(bubble, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8); bottomMargin = dp(8) })
        infoColumn.addView(buildChatPanel(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        infoColumn.addView(actions)

        val outer = LinearLayout(this).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        if (landscape) {
            outer.addView(boardView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.1f))
            val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
            side.addView(top)
            side.addView(heading)
            side.addView(ScrollView(this).apply { addView(infoColumn) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            outer.addView(side, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        } else {
            outer.addView(top)
            outer.addView(heading)
            outer.addView(boardView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            outer.addView(infoColumn)
        }
        return outer
    }

    private fun buildChatPanel(): View {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val transcript = label("", 13f, palette.text).apply { setPadding(dp(12), dp(8), dp(12), dp(8)) }
        chatView = transcript
        val scroll = ScrollView(this).apply {
            addView(transcript)
            background = surface(palette.card, palette.border, 12)
            visibility = View.GONE
        }
        chatScroll = scroll
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120)).apply { bottomMargin = dp(6) })

        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            PlayText.chipBest to "best move?", PlayText.chipSafe to "am i safe?", PlayText.chipWinning to "who is winning?",
            PlayText.chipRules to "rules", PlayText.chipJoke to "tell me a joke"
        ).forEach { (text, question) ->
            chips.addView(button(t(text)) { vm.ask(question) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        panel.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })

        val input = EditText(this).apply {
            hint = t(PlayText.askHint)
            setTextColor(palette.text); setHintTextColor(palette.textSecondary)
            textSize = 14f
            minHeight = dp(48)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            maxLines = 3
            background = surface(palette.card, palette.border, 12)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnEditorActionListener { _, action, _ -> if (action == EditorInfo.IME_ACTION_SEND) { submitChat(); true } else false }
        }
        chatInput = input
        val mic = button("🎤") { toggleListening() }.apply { contentDescription = t(PlayText.mic) }
        micButton = mic
        val send = button(t(PlayText.send), primary = true) { submitChat() }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(mic, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(4) })
        row.addView(send, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(4) })
        panel.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        chatPanel = panel
        return panel
    }

    private fun submitChat() {
        val text = chatInput?.text?.toString().orEmpty().trim()
        if (text.isBlank()) return
        chatInput?.setText("")
        vm.ask(text)
    }

    /** The mic button: puts the real, live JARVIS on the line (or hangs up); falls back to one-shot dictation when live is unavailable. */
    private fun toggleListening() {
        if (vm.liveActive()) { vm.stopLive(); return }
        if (listeningNow) { runCatching { voiceInput?.stopAndUse() }; return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val err = vm.startLive()
        if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show()
        if (!vm.liveActive()) startListening()
    }

    private var askedMicForLive = false

    /** The first time a game with JARVIS opens, ask for the microphone so he can hear the person live. */
    private fun ensureLiveMic() {
        if (askedMicForLive || !vm.liveWanted || vm.screen != PlayScreen.GAME || vm.liveActive()) return
        val s = vm.session ?: return
        if (s.game.realtime || s.players.none { it.kind == com.jarvis.assistant.mindfresh.core.PlayerKind.JARVIS }) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return
        askedMicForLive = true
        micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun startListening() {
        val input = voiceInput ?: StudyVoiceInput(this).also { voiceInput = it }
        val tag = if (lang == MindFreshLanguage.ENGLISH) "en-IN" else "hi-IN"
        listeningNow = true
        micButton?.text = "■"
        chatInput?.hint = t(PlayText.listening)
        input.start(tag, object : StudyVoiceInput.Listener {
            override fun onListening() {}
            override fun onPartial(text: String) { runOnUiThread { chatInput?.setText(text) } }
            override fun onFinal(text: String) {
                runOnUiThread {
                    listeningNow = false; micButton?.text = "🎤"; chatInput?.hint = t(PlayText.askHint)
                    chatInput?.setText("")
                    if (text.isNotBlank()) vm.ask(text)
                }
            }
            override fun onError(message: String) {
                runOnUiThread {
                    listeningNow = false; micButton?.text = "🎤"; chatInput?.hint = t(PlayText.askHint)
                    Toast.makeText(this@MindFreshPlayActivity, message, Toast.LENGTH_SHORT).show()
                }
            }
            override fun onFallbackPrompt(intent: Intent) {
                runOnUiThread { listeningNow = false; micButton?.text = "🎤"; chatInput?.hint = t(PlayText.askHint) }
            }
        })
    }

    private fun buildPad(): View {
        fun arrow(text: String, description: L3, d: SnakeDirection) = button(text) { vm.steer(d) }.apply { contentDescription = t(description) }
        val pad = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        pad.addView(weighted(arrow("◀", PlayText.left, SnakeDirection.LEFT)))
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mid.addView(arrow("▲", PlayText.up, SnakeDirection.UP), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        mid.addView(arrow("▼", PlayText.down, SnakeDirection.DOWN), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        pad.addView(weighted(mid))
        pad.addView(weighted(arrow("▶", PlayText.right, SnakeDirection.RIGHT)))
        return pad
    }

    companion object {
        const val EXTRA_GAME_ID = "mindfresh_game_id"
        const val EXTRA_ACTION = "mindfresh_action"
        private const val ACTION_PLAY = "play"
        private const val ACTION_RESUME = "resume"
        private const val ACTION_LAUNCHER = "launcher"

        fun intentForLauncher(context: Context): Intent =
            Intent(context, MindFreshPlayActivity::class.java).putExtra(EXTRA_ACTION, ACTION_LAUNCHER)

        fun intentForGame(context: Context, gameId: String): Intent =
            Intent(context, MindFreshPlayActivity::class.java).putExtra(EXTRA_ACTION, ACTION_PLAY).putExtra(EXTRA_GAME_ID, gameId)

        fun intentForResume(context: Context, gameId: String): Intent =
            Intent(context, MindFreshPlayActivity::class.java).putExtra(EXTRA_ACTION, ACTION_RESUME).putExtra(EXTRA_GAME_ID, gameId)
    }
}
