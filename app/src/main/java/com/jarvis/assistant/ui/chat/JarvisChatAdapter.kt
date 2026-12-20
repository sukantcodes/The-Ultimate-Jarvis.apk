package com.jarvis.assistant.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.R
import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.databinding.ItemNairaChatMessageBinding
import com.jarvis.assistant.databinding.LayoutCodeArtifactCardBinding
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.chat.dynamic.spokenText
import com.jarvis.assistant.provider.currentActionLabel

class JarvisChatAdapter(
    private val onEditUserMessage: ((String) -> Unit)? = null,
    private val onSaveAssistantMessage: ((String) -> Unit)? = null,
    private val onOpenAttachment: ((String, String, String) -> Unit)? = null,
    var onSpeakingStateChanged: ((Boolean) -> Unit)? = null,
    /** Called with the picture's file path when the person taps Edit under a picture Jarvis made. */
    private val onEditImage: ((String) -> Unit)? = null,
    private val onRegenerateImage: ((ChatImageRef) -> Unit)? = null,
    private val onRegeneratePromptSpec: ((com.jarvis.assistant.provider.EngineeredPromptSpec) -> Unit)? = null,
    private val onExecutePromptSpec: ((com.jarvis.assistant.provider.EngineeredPromptSpec, String) -> Unit)? = null,
    /** Dynamic-response retry hook: re-asks [ChatTurn] in place; returns false when it could not start. Null = unsupported. */
    var onRetryDynamic: ((ChatTurn) -> Boolean)? = null,
    /** Fired whenever any visible turn is thinking or streaming; drives the aurora bloom. */
    var onAnsweringStateChanged: ((Boolean) -> Unit)? = null,
    /** Tap on the big reply-side pet circle: travel to centre and say hi. */
    var onPetAvatarClick: ((android.view.View) -> Unit)? = null,
    /** Reply-side pet's holder was recycled: any travel clone using it must end. */
    var onPetAvatarRecycled: ((android.view.View) -> Unit)? = null
) : ListAdapter<ChatTurn, JarvisChatAdapter.MessageViewHolder>(DiffCallback) {

    private var speechEngine: TextToSpeech? = null
    private var speechReady = false
    @Volatile private var speaking = false
    private var speakingTurnId: String? = null
    private var pendingSpeech = ""
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastThemeSignature: String = ChatThemeColors.signature()

    fun release() {
        stopSpeaking()
        speechEngine?.shutdown()
        speechEngine = null
        speechReady = false
        pendingSpeech = ""
        mainHandler.removeCallbacksAndMessages(null)
    }

    /** Re-binds visible rows when the theme or Liquid Glass strength changes without an activity restart. */
    fun refreshTheme() {
        val sig = ChatThemeColors.signature()
        if (sig != lastThemeSignature) {
            lastThemeSignature = sig
            for (i in 0 until itemCount) {
                notifyItemChanged(i, PAYLOAD_THEME_REFRESH)
            }
        }
    }

    fun isSpeaking(): Boolean = speaking

    fun stopSpeaking() {
        val prevTurnId = speakingTurnId
        speakingTurnId = null
        if (speaking) {
            speechEngine?.stop()
            speaking = false
            onSpeakingStateChanged?.invoke(false)
        }
        if (prevTurnId != null) notifySpeakButtonUpdate(prevTurnId)
    }

    private fun notifySpeakButtonUpdate(turnId: String) {
        mainHandler.post {
            val pos = currentList.indexOfFirst { it.id == turnId }
            if (pos >= 0) notifyItemChanged(pos, PAYLOAD_SPEAK_STATE)
        }
    }

    fun speakResponse(context: Context, rawText: String, autoTriggered: Boolean = false) {
        speakResponseForTurn(context, null, rawText, autoTriggered)
    }

    private fun speakResponseForTurn(context: Context, turnId: String?, rawText: String, autoTriggered: Boolean = false) {
        val text = ChatImageRefs.forSpeech(rawText)
        val cleanedText = if (autoTriggered) {
            val stripped = text
                .replace(Regex("```[\\s\\S]*?```"), " I have written the code in the artifact window. ")
                .replace(Regex("`+([^`]+)`+"), "$1")
                .replace(Regex("[#*_~>]+"), "")
                .trim()
            if (stripped.isBlank()) "I have completed your task and prepared the files." else stripped
        } else {
            text
        }

        if (speaking) {
            val sameTurn = turnId != null && turnId == speakingTurnId
            stopSpeaking()
            if (sameTurn || turnId == null) return
        }

        val prevTurnId = speakingTurnId
        speakingTurnId = turnId
        if (prevTurnId != null && prevTurnId != turnId) notifySpeakButtonUpdate(prevTurnId)

        if (speechEngine == null) {
            pendingSpeech = cleanedText
            speechEngine = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    speechReady = true
                    val engine = speechEngine
                    if (engine != null) {
                        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                speaking = true
                                onSpeakingStateChanged?.invoke(true)
                                speakingTurnId?.let { notifySpeakButtonUpdate(it) }
                            }
                            override fun onDone(utteranceId: String?) {
                                val doneId = speakingTurnId
                                speaking = false
                                speakingTurnId = null
                                onSpeakingStateChanged?.invoke(false)
                                if (doneId != null) notifySpeakButtonUpdate(doneId)
                            }
                            override fun onError(utteranceId: String?) {
                                val errId = speakingTurnId
                                speaking = false
                                speakingTurnId = null
                                onSpeakingStateChanged?.invoke(false)
                                if (errId != null) notifySpeakButtonUpdate(errId)
                            }
                        })
                        val languageResult = engine.setLanguage(Locale.getDefault())
                        if (languageResult == TextToSpeech.LANG_MISSING_DATA || languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                            engine.setLanguage(Locale.US)
                        }
                        val queued = pendingSpeech
                        pendingSpeech = ""
                        if (queued.isNotBlank()) speakNow(queued)
                    }
                } else {
                    speakingTurnId = null
                    Toast.makeText(context, "Text-to-speech is unavailable on this device.", Toast.LENGTH_SHORT).show()
                }
            }
        } else if (speechReady) {
            speakNow(cleanedText)
        } else {
            pendingSpeech = cleanedText
        }
    }

    private fun speak(context: Context, turnId: String, text: String) {
        speakResponseForTurn(context, turnId, text, autoTriggered = false)
    }

    private fun speakNow(text: String) {
        speechEngine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-chat-response")
        speaking = true
        onSpeakingStateChanged?.invoke(true)
        speakingTurnId?.let { notifySpeakButtonUpdate(it) }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<ChatTurn>() {
        const val PAYLOAD_RESPONSE_UPDATE = "PAYLOAD_RESPONSE_UPDATE"
        const val PAYLOAD_ACTIVITY = "PAYLOAD_ACTIVITY"
        const val PAYLOAD_SPEAK_STATE = "PAYLOAD_SPEAK_STATE"
        const val PAYLOAD_STREAM_FINISHED = "PAYLOAD_STREAM_FINISHED"
        const val PAYLOAD_THEME_REFRESH = "PAYLOAD_THEME_REFRESH"
        const val PAYLOAD_WINDOW_SIZING = "PAYLOAD_WINDOW_SIZING"

        override fun areItemsTheSame(oldItem: ChatTurn, newItem: ChatTurn): Boolean = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: ChatTurn, newItem: ChatTurn): Boolean = oldItem == newItem

        override fun getChangePayload(oldItem: ChatTurn, newItem: ChatTurn): Any? {
            if (oldItem.id == newItem.id &&
                oldItem.userTranscript == newItem.userTranscript &&
                oldItem.attachmentPath == newItem.attachmentPath &&
                (oldItem.jarvisResponse != newItem.jarvisResponse ||
                    oldItem.fileArtifacts != newItem.fileArtifacts ||
                    oldItem.emailActions != newItem.emailActions)) {
                return PAYLOAD_RESPONSE_UPDATE
            }
            return null
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val binding = ItemNairaChatMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return MessageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onViewRecycled(holder: MessageViewHolder) {
        holder.recycle()
        super.onViewRecycled(holder)
    }

    /** Looks up what Jarvis did for a turn (set by the ChatBox from the chat engine). */
    var activityLookup: ((String) -> com.jarvis.assistant.provider.TurnActivity?)? = null

    /** Returns true while [turnId] is actively streaming tokens or still pending completion. */
    var isTurnStreaming: ((String) -> Boolean)? = null

    /** The theme accent used to colour the activity block. */
    var activityAccent: () -> Int = { 0 }

    /**
     * First-send welcome travel in flight: the newest reply-side pet
     * stays invisible until the travelling clone lands exactly on it,
     * so the clone and its landing pet are never both on screen
     * (the duplicate Sukant rejected). Set by ChatFragment before
     * the turn is created, cleared when the clone is removed.
     */
    var hideReplyPetForTravel: Boolean = false

    /** Reports whether the soft keyboard is currently open so output windows adapt dynamically. */
    var isImeOpen: () -> Boolean = { false }

    /** Re-sizes viewport-aware output windows smoothly when IME visibility or display bounds change. */
    fun refreshWindowSizing() {
        for (i in 0 until itemCount) {
            notifyItemChanged(i, PAYLOAD_WINDOW_SIZING)
        }
    }

    /** Redraws only the activity block of one turn: no full rebind, no text flicker. */
    fun refreshActivity(turnId: String) {
        val pos = currentList.indexOfFirst { it.id == turnId }
        if (pos >= 0) notifyItemChanged(pos, PAYLOAD_ACTIVITY)
    }

    /** Finalizes streaming visuals for [turnId] immediately once generation finishes. */
    fun finishStreaming(turnId: String) {
        val pos = currentList.indexOfFirst { it.id == turnId }
        if (pos >= 0) notifyItemChanged(pos, PAYLOAD_STREAM_FINISHED)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads)
            return
        }
        val turn = getItem(position)
        // Flatten: payloads may be plain strings OR Bundles (from getChangePayload)
        var doActivity = false
        var doResponseUpdate = false
        var doStreamFinished = false
        var doSpeakState = false
        var doThemeRefresh = false
        var doWindowSizing = false
        for (payload in payloads) {
            when (payload) {
                is android.os.Bundle -> {
                    if (payload.containsKey(PAYLOAD_RESPONSE_UPDATE)) doResponseUpdate = true
                    if (payload.containsKey(PAYLOAD_STREAM_FINISHED)) doStreamFinished = true
                }
                PAYLOAD_ACTIVITY -> doActivity = true
                PAYLOAD_RESPONSE_UPDATE -> doResponseUpdate = true
                PAYLOAD_STREAM_FINISHED -> doStreamFinished = true
                PAYLOAD_SPEAK_STATE -> doSpeakState = true
                PAYLOAD_THEME_REFRESH -> doThemeRefresh = true
                PAYLOAD_WINDOW_SIZING -> doWindowSizing = true
            }
        }
        if (doThemeRefresh) holder.applyMessageTheme()
        if (doWindowSizing) holder.applyResponsiveWindowSizing()
        if (doActivity || (doThemeRefresh && activityLookup?.invoke(turn.id) != null)) {
            holder.bindActivity(turn)
        }
        if (doStreamFinished) {
            holder.applyStreamFinished(turn)
        } else if (doResponseUpdate) {
            holder.bindResponseUpdate(turn)
        } else if (doThemeRefresh) {
            holder.refreshRenderedTheme(turn)
        }
        if (doSpeakState || doThemeRefresh) holder.bindSpeakButton(turn)
        // If nothing matched, fall back to full bind
        if (!doActivity && !doResponseUpdate && !doStreamFinished && !doSpeakState && !doThemeRefresh && !doWindowSizing) {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    /** Turns whose reaction already popped in, so it only animates once per message. */
    private val reactedTurnIds = HashSet<String>()

    inner class MessageViewHolder(
        private val binding: ItemNairaChatMessageBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            MarkdownRenderer.attachLinkTouch(binding.tvAssistantMessage)
            binding.tvAssistantMessage.setTextIsSelectable(true)
            binding.tvUserMessage.setTextIsSelectable(true)
            LiquidMotion.pressFeel(binding.tvUserAttachment)
            applyResponsiveWindowSizing()
            val pods = com.jarvis.assistant.ui.glass.DockPods
            listOf(binding.btnUserEdit, binding.btnUserCopy, binding.btnAssistantCopy, binding.btnAssistantPlay, binding.btnAssistantSave)
                .forEach { pods.install(it, heightDp = 36f, circle = true, group = "message") }
        }

        fun applyResponsiveWindowSizing() {
            val ctx = binding.root.context
            val res = ctx.resources
            val d = res.displayMetrics.density
            val screenWidthDp = (res.displayMetrics.widthPixels / d).toInt()
            val metrics = ChatOutputWindowSizer.resolve(ctx, isImeOpen())
            val maxColPx = runCatching { res.getDimensionPixelSize(R.dimen.chat_content_max_width) }
                .getOrDefault(res.displayMetrics.widthPixels)
            val effectiveW = minOf(res.displayMetrics.widthPixels, maxColPx)
            val userSidePx = (ChatOutputWindowSizer.userOppositeMarginDp(screenWidthDp) * d).toInt()
            // Answers are borderless/full-width: no opposite margin, no pane padding.
            // Only the user prompt keeps its boxed inset (layoutUserContainer marginStart).
            val userMaxPx = (effectiveW * metrics.userBubbleMaxWidthFraction).toInt().coerceAtLeast(180)
            binding.tvUserMessage.maxWidth = userMaxPx
            binding.tvUserAttachment.maxWidth = userMaxPx
            (binding.layoutUserContainer.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                if (lp.marginStart != userSidePx) {
                    lp.marginStart = userSidePx
                    binding.layoutUserContainer.layoutParams = lp
                }
            }
            binding.layoutAssistantGlass.setPadding(0, 0, 0, 0)
            binding.layoutAssistantGlass.clipChildren = true
            binding.layoutAssistantGlass.clipToPadding = true
            binding.root.clipChildren = true
            binding.inlineActivity.applyWindowSizing(isImeOpen())
        }

        private val markdown = IncrementalMarkdown()
        private var boundTurn: ChatTurn? = null
        private var streamingNow = false
        private val pendingActionReveals = ArrayList<Runnable>()

        private fun stopWritingGlint() {
            // Borderless answers have no pane glint to stop.
        }

        private fun cancelPendingActionReveals() {
            for (r in pendingActionReveals) binding.root.removeCallbacks(r)
            pendingActionReveals.clear()
        }

        fun recycle() {
            // A Hi/welcome clone must never land on / return to a
            // recycled holder now showing a different turn.
            onPetAvatarRecycled?.invoke(binding.orbAssistant)
            binding.orbAssistant.setTag(R.id.orbAssistant, null)
            binding.orbAssistant.animate().cancel()
            binding.orbAssistant.alpha = 1f
            binding.orbAssistant.settlePop()
            binding.root.removeCallbacks(onQuiet)
            cancelPendingActionReveals()
            stopWritingGlint()
            StreamFade.finish(binding.tvAssistantMessage)
            binding.layoutAssistantContainer.animate().cancel()
            streamingNow = false
            boundTurn = null
            actionsHiddenFor = null
            binding.inlineActivity.release()
            val artifacts = binding.layoutAssistantArtifacts
            for (i in 0 until artifacts.childCount) {
                runCatching { CodeArtifactCardBinder.release(LayoutCodeArtifactCardBinding.bind(artifacts.getChildAt(i))) }
            }
        }

        private val onQuiet = Runnable {
            val turn = boundTurn
            if (turn != null && isTurnStreaming?.invoke(turn.id) != true) {
                applyStreamFinished(turn)
            } else {
                streamingNow = false
                stopWritingGlint()
            }
        }

        private fun syncGlass() {
            val activityShown = binding.inlineActivity.visibility == View.VISIBLE
            val thinking = binding.layoutThinking.visibility == View.VISIBLE
            val text = binding.layoutAssistantContainer.visibility == View.VISIBLE
            binding.layoutAssistantGlass.visibility = if (activityShown || thinking || text) View.VISIBLE else View.GONE
            val anyActive = thinking || streamingNow || currentList.any { isTurnStreaming?.invoke(it.id) == true }
            onAnsweringStateChanged?.invoke(anyActive)
            val lp = binding.layoutAssistantContainer.layoutParams as? ViewGroup.MarginLayoutParams ?: return
            val top = if (activityShown || thinking) (8 * binding.root.resources.displayMetrics.density).toInt() else 0
            if (lp.topMargin != top) {
                lp.topMargin = top
                binding.layoutAssistantContainer.layoutParams = lp
            }
        }

        private var actionsHiddenFor: String? = null

        private fun assistantActions() = listOf(binding.btnAssistantCopy, binding.btnAssistantPlay, binding.btnAssistantSave)

        private fun hideActionsWhileWriting(turn: ChatTurn) {
            if (!GlassMotion.animationsOn(binding.root) || actionsHiddenFor == turn.id) return
            actionsHiddenFor = turn.id
            cancelPendingActionReveals()
            for (v in assistantActions()) {
                v.animate().cancel()
                com.jarvis.assistant.ui.glass.ViewSprings.cancel(v)
                v.alpha = 0f
                v.scaleX = 0.6f
                v.scaleY = 0.6f
            }
        }

        private fun settleActions(turn: ChatTurn) {
            val reveal = actionsHiddenFor == turn.id
            actionsHiddenFor = null
            cancelPendingActionReveals()
            assistantActions().forEachIndexed { i, v ->
                v.animate().cancel()
                if (reveal) {
                    val r = Runnable {
                        if (!v.isAttachedToWindow) return@Runnable
                        v.animate().alpha(1f).setDuration(220L).start()
                        com.jarvis.assistant.ui.glass.ViewSprings.pop(v, 0.6f, 1f, 480f, 0.5f)
                    }
                    pendingActionReveals.add(r)
                    binding.root.postDelayed(r, 70L * i)
                } else if (v.alpha != 1f || v.scaleX != 1f) {
                    com.jarvis.assistant.ui.glass.ViewSprings.cancel(v)
                    v.alpha = 1f; v.scaleX = 1f; v.scaleY = 1f
                }
            }
        }

        fun bindSpeakButton(turn: ChatTurn) {
            val ctx = binding.root.context
            val isThisTurnSpeaking = speaking && speakingTurnId == turn.id
            val tint = if (isThisTurnSpeaking) ChatThemeColors.accent(ctx) else ChatThemeColors.textMuted(ctx)
            // Reply-side pet talks while this turn is read aloud.
            if (isThisTurnSpeaking) {
                binding.orbAssistant.setTask(JarvisMascotView.PetTask.TALKING)
            } else if (binding.orbAssistant.task == JarvisMascotView.PetTask.TALKING) {
                binding.orbAssistant.setTask(JarvisMascotView.PetTask.IDLE)
            }
            binding.btnAssistantPlay.setImageResource(if (isThisTurnSpeaking) R.drawable.ic_cc_stop else R.drawable.ic_cc_volume)
            binding.btnAssistantPlay.imageTintList = ColorStateList.valueOf(tint)
            com.jarvis.assistant.ui.glass.DockPods.setGlow(binding.btnAssistantPlay, isThisTurnSpeaking)
        }

        fun applyMessageTheme() {
            val ctx = binding.root.context
            binding.layoutAssistantGlass.background = null
            binding.layoutAssistantGlass.setPadding(0, 0, 0, 0)
            binding.thinkingIndicator.refreshColors()
            // Flat deck surfaces: the user slab and JARVIS spine are drawn in the layout, not the glass engine.
            binding.tvUserMessage.background =
                com.jarvis.assistant.ui.chat.ChatThemeColors.cardDrawable(
                    ctx,
                    androidx.core.graphics.ColorUtils.blendARGB(
                        com.jarvis.assistant.ui.chat.ChatThemeColors.accent(ctx),
                        if (com.jarvis.assistant.ui.chat.ChatThemeColors.isLight(ctx))
                            android.graphics.Color.WHITE
                        else com.jarvis.assistant.ui.chat.ChatThemeColors.opaqueThemeBase(ctx),
                        0.85f
                    ),
                    android.graphics.Color.TRANSPARENT,
                    26f,
                    1f
                )
            binding.tvUserAttachment.background = binding.tvUserMessage.background
            binding.tvUserReaction.background = com.jarvis.assistant.ui.chat.ChatThemeColors.circleDrawable(
                ctx,
                com.jarvis.assistant.ui.chat.ChatThemeColors.opaqueThemeBase(ctx),
                com.jarvis.assistant.ui.chat.ChatThemeColors.cardBorder(ctx),
                1f
            )
            // JARVIS reply: a soft rounded card behind the text only; pictures, files and code
            // cards below it keep their own surfaces.
            binding.tvAssistantMessage.background =
                com.jarvis.assistant.ui.chat.ChatThemeColors.cardDrawable(
                    ctx,
                    ChatThemeColors.attr(ctx, R.attr.themeCardBg),
                    android.graphics.Color.TRANSPARENT,
                    28f,
                    1f
                )

            binding.tvUserMessage.setTextColor(com.jarvis.assistant.ui.chat.ChatThemeColors.textPrimary(ctx))
            binding.tvUserMessage.setLinkTextColor(com.jarvis.assistant.ui.chat.ChatThemeColors.accent(ctx))
            binding.tvUserAttachment.setTextColor(com.jarvis.assistant.ui.chat.ChatThemeColors.textPrimary(ctx))


            binding.tvAssistantName.setTextColor(ChatThemeColors.textSecondary(ctx))
            binding.tvAssistantTime.setTextColor(ChatThemeColors.textMuted(ctx))
            binding.tvTurnStamp.setTextColor(ChatThemeColors.textMuted(ctx))
            binding.tvAssistantMessage.setTextColor(ChatThemeColors.textPrimary(ctx))

            val mutedTint = ColorStateList.valueOf(ChatThemeColors.textMuted(ctx))
            binding.btnUserEdit.imageTintList = mutedTint
            binding.btnUserCopy.imageTintList = mutedTint
            binding.btnAssistantCopy.imageTintList = mutedTint
            binding.btnAssistantSave.imageTintList = mutedTint
        }

        fun refreshRenderedTheme(turn: ChatTurn) {
            boundTurn = turn
            val hasCards = turn.resolvedFileArtifacts.isNotEmpty() || turn.resolvedEmailActions.isNotEmpty()
            if (!streamingNow && (turn.jarvisResponse.isNotBlank() || hasCards)) {
                renderAssistantContent(turn, isStreaming = false)
                syncGlass()
            }
        }

        fun applyStreamFinished(turn: ChatTurn) {
            boundTurn = turn
            binding.tvTurnStamp.text = ChatAdapter.chatStamp(turn.timestamp)
            binding.root.removeCallbacks(onQuiet)
            val wasStreaming = streamingNow
            streamingNow = false
            stopWritingGlint()
            binding.layoutThinking.visibility = View.GONE
            // Explicit state: setExcited(false) only reset ASK and
            // left CODE/TALKING/etc. running on a finished reply.
            binding.orbAssistant.setTask(
                if (speaking && speakingTurnId == turn.id)
                    JarvisMascotView.PetTask.TALKING
                else JarvisMascotView.PetTask.IDLE
            )
            StreamFade.finish(binding.tvAssistantMessage)
            renderAssistantContent(turn, isStreaming = false)
            settleActions(turn)
            syncGlass()
            // Answers are borderless now — no pane glint; the finish cue is the content settle itself.
        }

        fun bindResponseUpdate(turn: ChatTurn) {
            boundTurn = turn
            binding.tvTurnStamp.text = ChatAdapter.chatStamp(turn.timestamp)
            val hasStructuredContent = turn.jarvisResponse.isNotBlank() ||
                turn.resolvedFileArtifacts.isNotEmpty() ||
                turn.resolvedEmailActions.isNotEmpty()
            if (isTurnStreaming?.invoke(turn.id) == false && hasStructuredContent) {
                applyStreamFinished(turn)
                return
            }
            try { hideActionsWhileWriting(turn) } catch (_: Throwable) { }
            val firstText = binding.layoutAssistantContainer.visibility != View.VISIBLE
            binding.layoutThinking.visibility = View.GONE
            streamingNow = true
            binding.orbAssistant.setTask(JarvisMascotView.PetTask.TALKING)
            binding.root.removeCallbacks(onQuiet)
            binding.root.postDelayed(onQuiet, 1800L)
            renderAssistantContent(turn, isStreaming = true)
            syncGlass()
            if (binding.layoutAssistantContainer.visibility == View.VISIBLE && GlassMotion.animationsOn(binding.root)) {
                if (firstText) LiquidMotion.focusIn(binding.layoutAssistantContainer)
            }
        }

        fun bindActivity(turn: ChatTurn): Boolean {
            val activity = activityLookup?.invoke(turn.id)
            if (activity == null) {
                binding.inlineActivity.visibility = View.GONE
                syncGlass()
                return false
            }
            binding.inlineActivity.applyWindowSizing(isImeOpen())
            binding.inlineActivity.bind(activity, activityAccent())
            // Side pet mirrors the top pet's work animation.
            if (activity.running) {
                binding.orbAssistant.setTask(
                    JarvisMascotView.taskFor(activity.mode, activity.currentActionLabel())
                )
            }
            if (binding.inlineActivity.visibility == View.VISIBLE) binding.layoutThinking.visibility = View.GONE
            syncGlass()
            return binding.inlineActivity.visibility == View.VISIBLE
        }

        private fun fade(rendered: CharSequence, streaming: Boolean): CharSequence = try {
            StreamFade.apply(binding.tvAssistantMessage, rendered, streaming)
        } catch (_: Throwable) {
            try { StreamFade.finish(binding.tvAssistantMessage) } catch (_: Throwable) { }
            rendered
        }

        private fun setAnswerText(rendered: CharSequence, streaming: Boolean) {
            val tv = binding.tvAssistantMessage
            if (!streaming && tv.hasSelection() && tv.text.toString() == rendered.toString()) return
            tv.text = fade(rendered, streaming)
        }

        private fun renderAssistantContent(turn: ChatTurn, isStreaming: Boolean) {
            val context = binding.root.context
            val fileArtifacts = turn.resolvedFileArtifacts
            val emailActions = turn.resolvedEmailActions
            val hasStructuredCards = fileArtifacts.isNotEmpty() || emailActions.isNotEmpty()

            if (turn.jarvisResponse.isBlank() && !hasStructuredCards) {
                binding.layoutAssistantContainer.visibility = View.GONE
                binding.layoutDynamicResponse.visibility = View.GONE
                binding.layoutAssistantImages.visibility = View.GONE
                binding.layoutAssistantEmailActions.visibility = View.GONE
                binding.layoutAssistantFileArtifacts.visibility = View.GONE
                binding.layoutPromptEngineerCard.visibility = View.GONE
                return
            }
            binding.layoutAssistantContainer.visibility = View.VISIBLE
            binding.tvAssistantMessage.setLineSpacing(0f, 1.16f)

            val (withoutSpecs, promptSpec) = com.jarvis.assistant.provider.EngineeredPromptSpec.extract(turn.jarvisResponse)
            try {
                PromptSpecCardBinder.bind(
                    binding.layoutPromptEngineerCard,
                    promptSpec,
                    onRegenerate = { spec -> onRegeneratePromptSpec?.invoke(spec) },
                    onExecute = { spec, approvedPrompt -> onExecutePromptSpec?.invoke(spec, approvedPrompt) }
                )
            } catch (_: Throwable) { binding.layoutPromptEngineerCard.visibility = View.GONE }

            val (rawResponse, pictures) = ChatImageRefs.extract(withoutSpecs)
            val palette = AnswerPalette.forKey(turn.id, context)
            // Dynamic Response UI Engine: one validated extract drives the native cards and the markdown remainder.
            val extracted = try { com.jarvis.assistant.ui.chat.dynamic.DynamicResponseParser.extract(rawResponse) }
                catch (_: Throwable) { com.jarvis.assistant.ui.chat.dynamic.DynamicResponseParser.Extracted(null, rawResponse, false) }
            val hasDynamic = extracted.response != null || extracted.partial
            if (hasDynamic) {
                try {
                    com.jarvis.assistant.ui.chat.dynamic.DynamicResponseBinder.bind(
                        binding.layoutDynamicResponse, extracted.response, isStreaming, palette
                    ) { kind, payload ->
                        when (kind) {
                            "retry" -> if (onRetryDynamic?.invoke(turn) != true) Toast.makeText(context, "Couldn't retry that right now", Toast.LENGTH_SHORT).show()
                            "poll_vote" -> Toast.makeText(context, "Vote recorded locally: " + payload.toString().take(80), Toast.LENGTH_SHORT).show()
                            else -> Toast.makeText(context, payload.toString().take(80), Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (_: Throwable) { binding.layoutDynamicResponse.visibility = View.GONE }
            } else {
                binding.layoutDynamicResponse.visibility = View.GONE
                binding.layoutDynamicResponse.removeAllViews()
            }
            val effectiveResponse = if (hasDynamic) extracted.remainder else rawResponse
            // Readable words for copy/save/play when the answer itself is cards: never raw JSON or code.
            val plainDynamicText = extracted.response?.spokenText()?.takeIf { it.isNotBlank() }
            try {
                ImageCardBinder.bind(
                    binding.layoutAssistantImages, pictures,
                    onOpen = { ref -> onOpenAttachment?.invoke(ref.path, java.io.File(ref.path).name, com.jarvis.assistant.tools.image.ImageGenProtocol.mimeFor(ref.path)) },
                    onEdit = { ref -> onEditImage?.invoke(ref.path) },
                    onRegenerate = onRegenerateImage
                )
            } catch (_: Throwable) { binding.layoutAssistantImages.visibility = View.GONE }
            try {
                EmailReplyPreviewCardBinder.bind(binding.layoutAssistantEmailActions, emailActions)
            } catch (_: Throwable) { binding.layoutAssistantEmailActions.visibility = View.GONE }
            try {
                ArtifactCardBinder.bind(binding.layoutAssistantFileArtifacts, turn.id, fileArtifacts)
            } catch (_: Throwable) { binding.layoutAssistantFileArtifacts.visibility = View.GONE }

            if (effectiveResponse.isBlank()) {
                binding.tvAssistantMessage.visibility = View.GONE
                binding.layoutAssistantArtifacts.visibility = View.GONE
                val fallbackText = plainDynamicText ?: pictures.joinToString("\n") { it.caption }
                binding.btnAssistantCopy.setOnClickListener { copyToClipboard(context, "Jarvis response", fallbackText) }
                binding.btnAssistantPlay.setOnClickListener {
                    if (fallbackText.isNotBlank()) try { speak(context, turn.id, fallbackText) } catch (_: Exception) {
                        Toast.makeText(context, "Couldn't read this aloud", Toast.LENGTH_SHORT).show()
                    }
                }
                binding.btnAssistantSave.setOnClickListener { if (fallbackText.isNotBlank()) onSaveAssistantMessage?.invoke(fallbackText) }
                if (plainDynamicText != null) bindSpeakButton(turn)
                return
            }
            if (effectiveResponse.contains("```")) {
                val parsed = CodeBlockParser.parse(effectiveResponse, isActivelyStreaming = isStreaming)
                val textBuilder = StringBuilder()
                val codeBlocks = ArrayList<ParsedContent.Code>()

                for (segment in parsed) {
                    when (segment) {
                        is ParsedContent.Text -> textBuilder.append(segment.text)
                        is ParsedContent.Code -> codeBlocks.add(segment)
                    }
                }

                val rendered: CharSequence = try {
                    val text = textBuilder.toString().trim()
                    if (text.isNotEmpty()) markdown.render(text, context.resources.displayMetrics.density, palette, isStreaming) else ""
                } catch (_: Throwable) {
                    textBuilder.toString()
                }

                // Show the rendered text whenever there is any prose at all — a span-only or
                // whitespace-padded render must never hide the body behind the code cards.
                if (rendered.isNotEmpty()) {
                    setAnswerText(rendered, isStreaming)
                    binding.tvAssistantMessage.visibility = View.VISIBLE
                } else {
                    binding.tvAssistantMessage.visibility = View.GONE
                }

                binding.layoutAssistantArtifacts.visibility = View.VISIBLE
                val container = binding.layoutAssistantArtifacts
                while (container.childCount > codeBlocks.size) {
                    val removed = container.getChildAt(container.childCount - 1)
                    runCatching { CodeArtifactCardBinder.release(LayoutCodeArtifactCardBinding.bind(removed)) }
                    container.removeViewAt(container.childCount - 1)
                }
                for (i in codeBlocks.indices) {
                    val block = codeBlocks[i]
                    val cardBinding = if (i < container.childCount) {
                        LayoutCodeArtifactCardBinding.bind(container.getChildAt(i))
                    } else {
                        val card = LayoutCodeArtifactCardBinding.inflate(LayoutInflater.from(context), container, false)
                        container.addView(card.root)
                        if (isStreaming && GlassMotion.animationsOn(card.root)) {
                            card.root.alpha = 0f
                            card.root.translationY = 12f * context.resources.displayMetrics.density
                            card.root.animate().alpha(1f).translationY(0f).setDuration(380L)
                                .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start()
                        }
                        card
                    }
                    if (!isStreaming) {
                        cardBinding.root.animate().cancel(); cardBinding.root.alpha = 1f; cardBinding.root.translationY = 0f
                    }
                    CodeArtifactCardBinder.bind(cardBinding, block.language, block.code, block.isWriting)
                }
            } else {
                binding.layoutAssistantArtifacts.visibility = View.GONE
                val container = binding.layoutAssistantArtifacts
                for (i in 0 until container.childCount) {
                    runCatching { CodeArtifactCardBinder.release(LayoutCodeArtifactCardBinding.bind(container.getChildAt(i))) }
                }
                container.removeAllViews()
                binding.tvAssistantMessage.visibility = View.VISIBLE
                val rendered: CharSequence = try {
                    markdown.render(effectiveResponse, context.resources.displayMetrics.density, palette, isStreaming)
                } catch (_: Throwable) {
                    rawResponse
                }
                setAnswerText(rendered, isStreaming)
            }

            val actionText = listOf(effectiveResponse, plainDynamicText.orEmpty()).filter { it.isNotBlank() }.joinToString("\n\n")
            binding.btnAssistantCopy.setOnClickListener { copyToClipboard(context, "Jarvis response", actionText) }
            binding.btnAssistantPlay.setOnClickListener {
                // Never hand a jarvis-ui envelope to TTS: speak the prose remainder plus the cards' readable words.
                try { speak(context, turn.id, actionText) } catch (_: Exception) {
                    Toast.makeText(context, "Couldn't read this aloud", Toast.LENGTH_SHORT).show()
                }
            }
            binding.btnAssistantSave.setOnClickListener { onSaveAssistantMessage?.invoke(actionText) }
            bindSpeakButton(turn)
        }

        /**
         * Jarvis's emoji reaction on your message (a wave for a hello, a heart for thanks, ...).
         * It appears once Jarvis has started answering and pops in a single time per message.
         */
        private fun bindReaction(turn: ChatTurn, pending: Boolean) {
            val badge = binding.tvUserReaction
            val emoji = MessageReactions.pick(turn.userTranscript)
            val show = emoji != null && (pending || turn.jarvisResponse.isNotBlank())
            badge.animate().cancel()
            if (!show) {
                badge.visibility = View.GONE
                badge.scaleX = 1f
                badge.scaleY = 1f
                return
            }
            badge.text = emoji
            badge.contentDescription = "Jarvis reacted with " + emoji
            badge.visibility = View.VISIBLE
            val firstTime = reactedTurnIds.add(turn.id)
            if (firstTime && GlassMotion.animationsOn(badge)) {
                badge.scaleX = 0f
                badge.scaleY = 0f
                badge.animate().scaleX(1f).scaleY(1f).setDuration(340L)
                    .setInterpolator(android.view.animation.OvershootInterpolator(2.4f)).start()
            } else {
                badge.scaleX = 1f
                badge.scaleY = 1f
            }
        }

        fun bind(turn: ChatTurn) {
            boundTurn = turn
            val context = binding.root.context
            applyMessageTheme()
            applyResponsiveWindowSizing()
            binding.tvTurnStamp.text = ChatAdapter.chatStamp(turn.timestamp)
            binding.orbAssistant.isClickable = true
            binding.orbAssistant.isFocusable = true
            binding.orbAssistant.setOnClickListener { onPetAvatarClick?.invoke(it) }
            val isLast = bindingAdapterPosition == itemCount - 1
            val pending = turn.jarvisResponse.isBlank() && turn.userTranscript.isNotBlank() &&
                isLast && System.currentTimeMillis() - turn.timestamp < 180_000L
            // Never duplicate a travelling clone: stay invisible
            // while tagged hidden by ChatFragment (Hi source /
            // welcome landing pet), and while the first-send
            // welcome clone is still travelling to this newest pet.
            val hiddenForClone = binding.orbAssistant.getTag(R.id.orbAssistant) == true ||
                (hideReplyPetForTravel && isLast)
            binding.orbAssistant.animate().cancel()
            binding.orbAssistant.alpha = if (hiddenForClone) 0f else 1f
            val activityShown = bindActivity(turn)
            val hasActivity = activityLookup?.invoke(turn.id) != null
            binding.layoutThinking.visibility = if (pending && !hasActivity) View.VISIBLE else View.GONE
            if (pending) {
                val act = activityLookup?.invoke(turn.id)
                binding.orbAssistant.setTask(
                    JarvisMascotView.taskFor(act?.mode, act?.currentActionLabel())
                )
            } else if (speaking && speakingTurnId == turn.id) {
                binding.orbAssistant.setTask(JarvisMascotView.PetTask.TALKING)
            } else {
                binding.orbAssistant.setTask(JarvisMascotView.PetTask.IDLE)
            }
            if (pending && !hasActivity) {
                binding.thinkingIndicator.startTimeMs = turn.timestamp
            }
            if (activityShown) binding.layoutThinking.visibility = View.GONE
            val attachmentPath = turn.attachmentPath
            val attachmentName = turn.attachmentName.orEmpty()
            val attachmentMime = turn.attachmentMimeType.orEmpty()
            binding.tvUserAttachment.visibility = if (!attachmentPath.isNullOrBlank() && java.io.File(attachmentPath).isFile) View.VISIBLE else View.GONE
            binding.tvUserAttachment.text = "▣  " + attachmentName.ifBlank { "Open attachment" } + "   ·   Preview"
            binding.tvUserAttachment.setOnClickListener {
                if (!attachmentPath.isNullOrBlank()) onOpenAttachment?.invoke(attachmentPath, attachmentName, attachmentMime)
            }

            if (turn.userTranscript.isNotBlank()) {
                binding.layoutUserContainer.visibility = View.VISIBLE
                if (binding.tvUserMessage.text.toString() != turn.userTranscript) binding.tvUserMessage.text = turn.userTranscript
                binding.btnUserCopy.setOnClickListener { copyToClipboard(context, "User message", turn.userTranscript) }
                binding.btnUserEdit.setOnClickListener { onEditUserMessage?.invoke(turn.userTranscript) }
            } else {
                binding.layoutUserContainer.visibility = View.GONE
            }
            bindReaction(turn, pending)

            renderAssistantContent(turn, isStreaming = false)
            try { settleActions(turn) } catch (_: Throwable) { }
            binding.root.removeCallbacks(onQuiet)
            streamingNow = false
            stopWritingGlint()
            binding.layoutAssistantContainer.animate().cancel()
            binding.layoutAssistantContainer.alpha = 1f
            binding.layoutAssistantContainer.translationY = 0f
            syncGlass()
        }

        private fun copyToClipboard(context: Context, label: String, text: String) {
            try {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
                Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(context, "Couldn't copy this message", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
