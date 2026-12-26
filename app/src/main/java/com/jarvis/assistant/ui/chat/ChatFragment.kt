package com.jarvis.assistant.ui.chat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.view.doOnPreDraw
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.automation.agent.AgentTaskEngine
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.databinding.FragmentChatBinding
import com.jarvis.assistant.provider.AttachmentRef
import com.jarvis.assistant.provider.ChatTokenLedger
import com.jarvis.assistant.provider.EngineState
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.provider.SendOutcome
import com.jarvis.assistant.provider.TokenEstimator
import com.jarvis.assistant.provider.currentActionLabel
import com.jarvis.assistant.provider.fileName
import com.jarvis.assistant.provider.filesTouched
import com.jarvis.assistant.provider.humanLabel
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.ui.home.MainViewModel
import com.jarvis.assistant.util.ThemeManager
import com.jarvis.assistant.voice.JarvisVoiceController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** Extra dp below the header bottom where the top dissolve finishes solid. Kept tiny: the blend
 * itself lives at the very top (behind the pet), not in a band below the header. */
private const val BLEND_FADE_DP = 6f

/** How long the circle stays lowered and enlarged on completion (the Milestone clip is about 5 s). */
private const val COMPLETION_LIFT_MS = 5_000L

class ChatFragment : Fragment() {

    private val stopTalkingRunnable = Runnable {
        if (_binding != null) binding.mascotHeader.setTalking(false)
    }

    private var _binding: FragmentChatBinding? = null
    private val binding get() = _binding!!

    private enum class ChatStatusTone { READY, ACTIVE, ERROR }

    /**
     * Runs a chat control only while the screen exists, and turns an unexpected error into a toast with the
     * reason instead of crashing the whole app.
     */
    private fun View.onSafeClick(action: () -> Unit) {
        setOnClickListener {
            if (_binding == null || !isAdded) return@setOnClickListener
            try {
                action()
            } catch (e: Exception) {
                android.util.Log.e("ChatFragment", "Chat action failed", e)
                val ctx = context ?: return@setOnClickListener
                Toast.makeText(ctx, "Something went wrong: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val viewModel: MainViewModel get() = (requireActivity() as MainActivity).viewModel
    private var selectedDocument: DocumentAnalysisClient.SelectedDocument? = null
    private var pendingExportText: String = ""
    private var fileAnalysisJob: Job? = null
    private val providerManager by lazy { ProviderRuntime.manager(requireContext()) }
    private val providerEngine by lazy { ProviderRuntime.chatEngine(requireContext()) }
    private var retrySnackbar: com.google.android.material.snackbar.Snackbar? = null
    private var autoResumeJob: kotlinx.coroutines.Job? = null
    private var autoResumeCount = 0
    private var lastHandledResumeSerial: Long = -1L
    private var lastShownTimeChoiceKey: String? = null
    private var resumeSnackbar: com.google.android.material.snackbar.Snackbar? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var isVoiceListening: Boolean = false
    private var totalUsedTokens: Int = 0
    private var lastMessageOriginatedFromVoice: Boolean = false
    private var lastAutoSpokenTurnId: String = ""
    /** True while the chat should follow the newest words; a drag upwards turns it off, reaching the bottom turns it on. */
    private var stickToBottom = true

    /** Id of the last turn before a send ("" when the chat was empty); null when no send is waiting to animate. */
    private var riseAfterId: String? = null
    private var riseAskedAt = 0L
    private var risingUntil = 0L
    private var autoVoiceReplyEnabled: Boolean = false
    private var currentStatusTone = ChatStatusTone.READY
    private var composerBarColor: Int = 0
    private var imeCurrentlyVisible = false
    private var chatDockTucked = true
    private var chatOptionsExpanded = false

    /** Back closes the options card first (enabled only while it is open). */
    private val optionsBackCallback = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            setChatOptionsExpanded(false)
        }
    }
    /** Pet header steps: which turn/agent task they currently narrate, and the pending graceful collapse. */
    private var petStepsSourceId: String? = null
    private var agentDock: AgentDockView? = null
    private var petStepsFinishingId: String? = null
    private var petStepsCollapseJob: Job? = null
    /**
     * Pet travellers. The travelling view is ALWAYS a plain FrameLayout
     * wrapper, never the PetCircleView itself: PetCircleView owns its
     * own scaleX/scaleY (its pop spring rewrites them every frame), so
     * scaling it directly is silently overwritten and the traveller
     * stays small and off-centre. The wrapper is laid out at the
     * traveller's FINAL size and scaled down to the source, so the pet
     * video surface is full-size and stays sharp while it grows.
     */
    private var petTravelClone: android.widget.FrameLayout? = null
    private var petTravelPet: PetCircleView? = null
    private var petTravelBackdrop: View? = null
    private var petTravelAnimator: android.animation.ValueAnimator? = null
    private var petTravelAvatar: View? = null
    private var petTravelRunning = false
    private var petTravelRetries = 0
    private var petTravelRetryScheduled = false
    /** Tap-a-pet greeting: clone travels to centre, says hi, returns. */
    private var petHiClone: android.widget.FrameLayout? = null
    private var petHiPet: PetCircleView? = null
    private var petHiBackdrop: View? = null
    private var petHiLabel: android.widget.TextView? = null
    private var petHiSource: View? = null
    private var petHiTargetSize = 0f
    private var petHiAnimator: android.animation.ValueAnimator? = null
    private var petHiReturn: Runnable? = null
    private var petHiHappy: Runnable? = null
    private var petHiReturning = false
    /** Welcome hero showing: top pet hides so he is never duplicated. */
    private var welcomeShowing = true

    private val speakingListener: (Boolean) -> Unit = { speaking ->
        activity?.runOnUiThread { updateSpeakerButtonVisual(speaking) }
    }

    private val voicePermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startVoiceRecognition()
        } else {
            Toast.makeText(requireContext(), "Allow Microphone for Jarvis to use voice typing.", Toast.LENGTH_LONG).show()
            // After "Don't allow" twice Android stops asking, so take the person to the switch.
            if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", requireContext().packageName, null)))
                }
            }
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            takePhotoLauncher.launch(null)
        } else {
            Toast.makeText(requireContext(), "Photo lene ke liye Camera permission zaroori hai.", Toast.LENGTH_LONG).show()
            if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", requireContext().packageName, null)))
                }
            }
        }
    }

    private val recordVideoVoicePermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            openVideoVoiceRecorder()
        } else {
            Toast.makeText(requireContext(), "Microphone permission is required to record your voice.", Toast.LENGTH_SHORT).show()
        }
    }

    private val mediaAttachmentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null || _binding == null) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val picked = DocumentAnalysisClient.describe(requireContext(), uri)
                Toast.makeText(requireContext(), "Saving ${picked.name} to this chat…", Toast.LENGTH_SHORT).show()
                selectedDocument = DocumentAnalysisClient.persistForChat(requireContext(), picked)
                com.jarvis.assistant.video.VideoMediaSession.noteAttachment(selectedDocument?.savedPath, selectedDocument?.mimeType)
                if (_binding != null) {
                    binding.etMessageInput.hint = "Write your video script or instruction…"
                    updateAttachmentPreview()
                    Toast.makeText(requireContext(), "Media attached: ${selectedDocument?.name}", Toast.LENGTH_SHORT).show()
                }
            } catch (error: Exception) {
                selectedDocument = null
                if (_binding != null) {
                    Toast.makeText(requireContext(), "Couldn't load media: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private val takePhotoLauncher = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap: Bitmap? ->
        if (bitmap == null || _binding == null) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val tempFile = File(requireContext().cacheDir, "camera_snap_${System.currentTimeMillis()}.jpg")
                withContext(Dispatchers.IO) {
                    FileOutputStream(tempFile).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                    }
                }
                val uri = Uri.fromFile(tempFile)
                val picked = DocumentAnalysisClient.SelectedDocument(uri, tempFile.name, "image/jpeg", tempFile.absolutePath)
                selectedDocument = DocumentAnalysisClient.persistForChat(requireContext(), picked)
                com.jarvis.assistant.video.VideoMediaSession.noteAttachment(selectedDocument?.savedPath, selectedDocument?.mimeType)
                if (_binding != null) {
                    binding.etMessageInput.hint = "Ask about this photo…"
                    updateAttachmentPreview()
                    Toast.makeText(requireContext(), "Camera photo captured & attached for analysis!", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "Could not save photo: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val imagePickerLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null || _binding == null) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val picked = DocumentAnalysisClient.describe(requireContext(), uri)
                selectedDocument = DocumentAnalysisClient.persistForChat(requireContext(), picked)
                com.jarvis.assistant.video.VideoMediaSession.noteAttachment(selectedDocument?.savedPath, selectedDocument?.mimeType)
                if (_binding != null) {
                    binding.etMessageInput.hint = "Ask about ${selectedDocument?.name}…"
                    updateAttachmentPreview()
                    Toast.makeText(requireContext(), "Image attached: ${selectedDocument?.name}", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "Could not load image: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private var pendingExportMarkdown: String = ""
    private val exportMdLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri: Uri? ->
        val text = pendingExportMarkdown
        if (uri == null || text.isBlank()) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireContext().contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                    } ?: error("Couldn't open target location.")
                }
                Toast.makeText(requireContext(), "Saved conversation as Markdown (.md).", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "Export failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val exportPdfLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val turns = chatAdapter.currentList
        if (turns.isEmpty()) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireContext().contentResolver.openOutputStream(uri)?.use { out ->
                        ChatExporter.generatePdf(requireContext(), turns, out)
                    } ?: error("Couldn't open PDF destination.")
                }
                Toast.makeText(requireContext(), "Saved conversation as PDF (.pdf).", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "PDF export failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val documentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null || _binding == null) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val picked = DocumentAnalysisClient.describe(requireContext(), uri)
                Toast.makeText(requireContext(), "Saving ${picked.name} to this chat…", Toast.LENGTH_SHORT).show()
                selectedDocument = DocumentAnalysisClient.persistForChat(requireContext(), picked)
                com.jarvis.assistant.video.VideoMediaSession.noteAttachment(selectedDocument?.savedPath, selectedDocument?.mimeType)
                if (_binding != null) {
                    binding.etMessageInput.hint = "Ask about ${selectedDocument?.name}"
                    updateAttachmentPreview()
                    Toast.makeText(requireContext(), "Attached and saved: ${selectedDocument?.name}. Type a question or tap Send.", Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                selectedDocument = null
                if (_binding != null) Toast.makeText(requireContext(), "Couldn't save this attachment locally. Please check device storage and try again.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        val text = pendingExportText
        if (uri == null || text.isBlank()) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireContext().contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(text.toByteArray(Charsets.UTF_8))
                    } ?: error("Couldn't open the selected save location.")
                }
                Toast.makeText(requireContext(), "Response saved as a text file.", Toast.LENGTH_LONG).show()
            } catch (error: Exception) {
                Toast.makeText(requireContext(), error.message ?: "Couldn't save response.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val chatAdapter = JarvisChatAdapter(
        onEditUserMessage = { text ->
            binding.etMessageInput.setText(text)
            binding.etMessageInput.setSelection(text.length)
            binding.etMessageInput.requestFocus()
        },
        onSaveAssistantMessage = { text ->
            pendingExportText = text
            exportLauncher.launch("Jarvis-Edited-File.txt")
        },
        onOpenAttachment = { path, name, mime ->
            startActivity(Intent(requireContext(), ChatAttachmentPreviewActivity::class.java).apply {
                putExtra(ChatAttachmentPreviewActivity.EXTRA_PATH, path)
                putExtra(ChatAttachmentPreviewActivity.EXTRA_NAME, name)
                putExtra(ChatAttachmentPreviewActivity.EXTRA_MIME, mime)
            })
        },
        onEditImage = { path -> attachPictureForEdit(path) },
        onRegenerateImage = { ref ->
            val prompt = ref.caption.trim().ifBlank { "Regenerate variation of this picture" }
            runImageGenerationFlow(displayText = "↻ Regenerate: $prompt", promptText = prompt, editSource = null, seed = (System.currentTimeMillis() and 0xFFFFFFL).toInt())
        },
        onRegeneratePromptSpec = { spec ->
            if (!providerEngine.isBusy && fileAnalysisJob == null) {
                providerEngine.launchPromptEngineer(spec.originalRequest, spec.domain == com.jarvis.assistant.provider.PromptDomainKind.IMAGE_FLUX)
            }
        },
        onExecutePromptSpec = { spec, approvedPrompt ->
            executeApprovedPromptSpec(spec, approvedPrompt)
        }
    ).apply {
        onAnsweringStateChanged = { active ->
            _binding?.composerAuraRing?.setAnswering(active)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentChatBinding.inflate(inflater, container, false)
        return binding.root
    }

    /** Shows the public links (port forwarding) above the composer, live, with Copy, Share and Stop. */
    private fun bindPortForwardStrip() {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val manager = withContext(Dispatchers.Default) {
                runCatching { com.jarvis.assistant.tools.ToolRuntime.get(appContext).tunnels }.getOrNull()
            } ?: return@launch
            if (_binding == null) return@launch
            binding.portForwardStrip.onStop = { id -> manager.stopById(id) }
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                manager.tunnels.collect { list -> _binding?.portForwardStrip?.render(list) }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        ThemeManager.applyChatCanvasBackground(binding.root)
        bindPortForwardStrip()

        binding.rvChatMessages.layoutManager = LinearLayoutManager(requireContext()).apply {
            stackFromEnd = true
            // Build the next rows a little ahead of the scroll so fast flings never wait for a bind.
            initialPrefetchItemCount = 6
        }
        // Keep more already-bound rows alive off screen: scrolling back over them costs nothing.
        binding.rvChatMessages.setItemViewCacheSize(12)
        binding.rvChatMessages.recycledViewPool.setMaxRecycledViews(0, 12)
        binding.rvChatMessages.itemAnimator = ChatItemAnimator()
        binding.rvChatMessages.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: androidx.recyclerview.widget.RecyclerView, newState: Int) {
                if (newState == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_DRAGGING) { stickToBottom = false; returnPetHiTravel() }
                else if (newState == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE) stickToBottom = !rv.canScrollVertically(1)
                updateJumpButton()
            }
            override fun onScrolled(rv: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && !rv.canScrollVertically(1)) stickToBottom = true
                updateJumpButton()
            }
        })
        styleJumpButton()
        binding.btnJumpToLatest.setOnClickListener {
            stickToBottom = true
            glideToBottom()
            updateJumpButton()
        }
        binding.rvChatMessages.adapter = chatAdapter
        // Dynamic error/retry cards re-ask the same question in place; anything else keeps its local-only behaviour.
        chatAdapter.onRetryDynamic = { turn ->
            when (val outcome = providerEngine.retryCompleted(turn.id)) {
                true -> { setSendEnabled(false); true }
                false -> false
            }
        }
        LiquidMotion.headerIn(binding.layoutChatHeader)
        chatAdapter.onChatCardAction = { message -> sendCardReply(message) }
        binding.layoutChatHeader.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom != oldBottom || top != oldTop) syncListTopToHeader()
        }
        setupInlineActivity()
        setupResponsiveLayout()

        refreshProviderLabel()
        updateAutoApproveHeaderStatus()
        updateAskPill()
        binding.btnSendMessage.onSafeClick { sendMessage() }
        com.jarvis.assistant.ui.chat.liquid.LiquidMotion.pressFeel(binding.tvComposerModeLabel)
        binding.tvComposerModeLabel.onSafeClick {
            fun exportBaseName(): String {
                val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
                val first = chatAdapter.currentList.firstOrNull { it.userTranscript.isNotBlank() }?.userTranscript
                    ?.replace(Regex("[^A-Za-z0-9\\s]+"), " ")?.trim()
                    ?.split(Regex("\\s+"))?.take(4)?.joinToString("-")?.take(32)
                    ?.takeIf { it.isNotBlank() } ?: "chat"
                return "Jarvis-$first-$date"
            }
            ChatboxTools.show(
                context = requireContext(),
                input = binding.etMessageInput,
                turns = chatAdapter.currentList,
                onExportFormat = { format, content ->
                    when (format) {
                        ChatboxTools.ExportFormat.MARKDOWN -> {
                            pendingExportMarkdown = content
                            exportMdLauncher.launch("${exportBaseName()}.md")
                        }
                        ChatboxTools.ExportFormat.PDF -> {
                            exportPdfLauncher.launch("${exportBaseName()}.pdf")
                        }
                        ChatboxTools.ExportFormat.TXT -> {
                            pendingExportText = content
                            exportLauncher.launch("${exportBaseName()}.txt")
                        }
                    }
                },
                onExport = { content ->
                    pendingExportText = content
                    exportLauncher.launch("${exportBaseName()}.txt")
                }
            )
        }
        // Tapping into the composer tucks the dock away (keyboard will follow).
        binding.etMessageInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                if (_binding == null) return
                refreshComposerRing()
                // #2: Auto-save draft silently so app switch / rotate / kill never loses a long prompt.
                context?.getSharedPreferences("jarvis_chat_draft", Context.MODE_PRIVATE)
                    ?.edit()?.putString("active_draft", s?.toString().orEmpty())?.apply()
            }
        })
        binding.etMessageInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) (activity as? MainActivity)?.hideDockForComposerInput()
            applyMuseComposerSurface(force = true)
        }
        // #4: Enter inserts a newline in multi-line prompts; only explicit IME_ACTION_SEND or Send button sends.
        binding.etMessageInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { sendMessage(); true } else false
        }
        // #2: Restore auto-saved composer draft on open.
        runCatching {
            val draftPrefs = requireContext().getSharedPreferences("jarvis_chat_draft", Context.MODE_PRIVATE)
            val savedDraft = draftPrefs.getString("active_draft", "").orEmpty()
            if (savedDraft.isNotBlank() && binding.etMessageInput.text.isNullOrBlank()) {
                binding.etMessageInput.setText(savedDraft)
                binding.etMessageInput.setSelection(savedDraft.length)
            }
        }
        binding.chipSuggestionExplain.onSafeClick { setPrompt("Explain a difficult topic to me in simple language, step by step, with examples.") }
        binding.chipSuggestionWrite.onSafeClick { setPrompt("Help me write something. Ask me what I want to create.") }
        binding.chipSuggestionAnalyze.onSafeClick { documentPicker.launch(arrayOf("*/*")) }
        listOf(binding.chipSuggestionExplain, binding.chipSuggestionWrite, binding.chipSuggestionAnalyze)
            .forEach { LiquidMotion.pressFeel(it) }
        styleWelcomeStarterIcons()
        binding.tvComposerModelPill.onSafeClick {
            showModelSheet()
        }
        LiquidMotion.pressFeel(binding.tvComposerModelPill)
        binding.composerPillRow.post {
            val pill = _binding?.tvComposerModelPill ?: return@post
            val row = _binding?.composerPillRow ?: return@post
            val r = android.graphics.Rect()
            pill.getHitRect(r)
            val pad = ((44f * resources.displayMetrics.density).toInt() - r.height()).coerceAtLeast(0) / 2 +
                (4f * resources.displayMetrics.density).toInt()
            r.top -= pad
            r.bottom += pad
            row.touchDelegate = android.view.TouchDelegate(r, pill)
        }
        // Flat welcome surfaces: keep the starter menu and emblem out of the global glass-card scanner.
        keepFlat(binding.welcomeStarterMenu)
        keepFlat(binding.orbWelcome)
        // Welcome pet: Jolly's waking clip in a circle (the old full-bleed /
        // motion settings are kept as harmless no-ops on the shell view).
        binding.orbWelcome.fullBleed = true
        binding.orbWelcome.motionMode =
            JarvisMascotView.MotionMode.FACE_ONLY
        binding.orbWelcome.useAnimatedScene = true
        binding.orbWelcome.isClickable = true
        binding.orbWelcome.setOnClickListener { onPetTap(it) }
        binding.btnRemoveAttachment.onSafeClick {
            selectedDocument?.savedPath?.let { path -> runCatching { File(path).delete() } }
            selectedDocument = null
            updateAttachmentPreview()
            binding.etMessageInput.hint = workModeHint()
        }

        setupWorkModes()
        setupHeaderGlass()
        setupComposerPods()
        applyPlainLookIfGlassOff()
        styleComposerActionButtons()
        setChatStatus("● READY", ChatStatusTone.READY)

        binding.btnStopChat.onSafeClick {
            com.jarvis.assistant.background.ChatboxHandoffTracker.noteUserStop()
            // D6: Stop MUST cancel any pending auto-resume job/offer so stopped work never restarts itself.
            autoResumeJob?.cancel()
            autoResumeJob = null
            autoResumeCount = 0
            resumeSnackbar?.dismiss()
            providerEngine.clearResumeOffer()
            fileAnalysisJob?.cancel()
            fileAnalysisJob = null
            providerEngine.cancel()
            setStopButtonVisible(false)
            setChatStatus("● READY", ChatStatusTone.READY)
            setSendEnabled(true)
            JarvisConversationService.stopCurrentResponseImmediately()
            Toast.makeText(requireContext(), R.string.chat_response_stopped, Toast.LENGTH_SHORT).show()
        }

        binding.btnChatAgents.onSafeClick {
            com.jarvis.assistant.agents.ui.AgentsActivity.open(requireContext())
        }

        // Chatbox-only Live Voice Call screen launcher + reactive minimized call return pill (zero idle polling).
        binding.btnChatLiveCall.onSafeClick {
            com.jarvis.assistant.ui.call.LiveVoiceCallActivity.launch(requireContext())
        }
        binding.pillActiveCall.onSafeClick {
            com.jarvis.assistant.ui.call.LiveVoiceCallActivity.launch(requireContext())
        }
        // Prevent header overlap on ultra-narrow 320dp phones by gently sizing the pet medallion down.
        binding.layoutChatHeaderRow.post {
            val b = _binding ?: return@post
            val rowW = b.layoutChatHeaderRow.width
            val density = resources.displayMetrics.density
            if (rowW > 0 && rowW < (325f * density).toInt()) {
                val target = (78f * density).toInt()
                b.mascotHeader.layoutParams = b.mascotHeader.layoutParams.apply {
                    width = target
                    height = target
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                kotlinx.coroutines.flow.combine(
                    JarvisConversationService.isSessionOn,
                    JarvisConversationService.callStartedAtMs
                ) { isOn, startedMs -> isOn to startedMs }
                    .collectLatest { (isOn, startedMs) ->
                        val b = _binding ?: return@collectLatest
                        val liveCall = isOn && !JarvisConversationService.textOnlySession
                        if (!liveCall) {
                            b.pillActiveCall.visibility = View.GONE
                            return@collectLatest
                        }
                        b.pillActiveCall.visibility = View.VISIBLE
                        val baseStart = startedMs ?: System.currentTimeMillis()
                        while (JarvisConversationService.isSessionOn.value && !JarvisConversationService.textOnlySession) {
                            val dur = com.jarvis.assistant.ui.call.LiveCallController.formatDuration(System.currentTimeMillis() - baseStart)
                            _binding?.pillActiveCall?.text = "● LIVE $dur · Call par wapas jao"
                            kotlinx.coroutines.delay(1_000L)
                        }
                        _binding?.pillActiveCall?.visibility = View.GONE
                    }
            }
        }
        // Section F #1: One-tap Options Widget (ask_user tool) mounted inside composer stack.
        val askUserOverlay = AskUserChipOverlay(requireContext()) { choice ->
            val b = _binding ?: return@AskUserChipOverlay
            b.etMessageInput.setText(choice)
            sendMessage()
        }
        binding.composerContent.addView(askUserOverlay.view(), 0)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                com.jarvis.assistant.tools.interaction.AskUserPromptBus.activePrompt.collectLatest { prompt ->
                    askUserOverlay.render(prompt)
                }
            }
        }

        binding.btnChatNew.onSafeClick {
            MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_Jarvis_MaterialDialog)
                .setTitle(R.string.chat_new_title)
                .setMessage(R.string.chat_new_message)
                .setPositiveButton("New Chat") { _, _ ->
                    if (_binding == null) return@setPositiveButton
                    // D6/D50: Stop pending auto-resumes & clear engine state before clearing history.
                    autoResumeJob?.cancel()
                    autoResumeJob = null
                    autoResumeCount = 0
                    resumeSnackbar?.dismiss()
                    fileAnalysisJob?.cancel()
                    fileAnalysisJob = null
                    providerEngine.clearConversationState()
                    retrySnackbar?.dismiss()
                    JarvisConversationService.stopCurrentResponseImmediately()
                    selectedDocument?.savedPath?.let { path -> runCatching { File(path).delete() } }
                    val archived = JarvisApp.instance.chatRepository.archiveAndClearHistory(clearAttachmentsOnDisk = false)
                    context?.getSharedPreferences("jarvis_chat_draft", Context.MODE_PRIVATE)?.edit()?.remove("active_draft")?.apply()
                    ChatTokenLedger.reset()
                    selectedDocument = null
                    totalUsedTokens = 0
                    binding.tvChatTokens.text = "0 tokens"
                    updateAttachmentPreview()
                    binding.etMessageInput.hint = workModeHint()
                    setChatStatus("● READY", ChatStatusTone.READY)
                    setSendEnabled(true)
                    // #6: Offer Snackbar Undo so accidental New Chat never permanently wipes conversation.
                    if (archived.isNotEmpty()) {
                        com.google.android.material.snackbar.Snackbar
                            .make(binding.root, "Purani chat clear ho gayi (${archived.size} messages)", 10_000)
                            .setAction("Undo") {
                                JarvisApp.instance.chatRepository.restoreArchivedHistory(archived)
                            }.show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnChatMenu.onSafeClick {
            (activity as? MainActivity)?.openNavigationDrawer()
        }

        binding.btnChatOptionsToggle.onSafeClick {
            setChatOptionsExpanded(!chatOptionsExpanded)
        }

        // Header removed: long-press the pet for model/status options,
        // tap is handled inside PetCircleView (wave/happy reaction).
        binding.mascotHeader.setOnClickListener { onPetTap(it) }
        // Steps emerge: pet swells a barely-there 2.5% in sync,
        // settling back as the card lands (0 at rest both ends).
        binding.petSteps.onPetSync = { swell ->
            _binding?.mascotHeader?.setSwell(1f + 0.025f * swell)
        }
        refreshComposerRing()
        binding.mascotHeader.setOnLongClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            setChatOptionsExpanded(!chatOptionsExpanded)
            true
        }
        binding.tvPetName.setOnClickListener { showPetNameSheet(firstTime = false) }
        startPetNameTagSync()
        renderPetTag()
        binding.viewChatOptionsScrim.setOnClickListener { setChatOptionsExpanded(false) }
        binding.btnChatOptionsClose.setOnClickListener { setChatOptionsExpanded(false) }
        androidx.core.view.ViewCompat.setAccessibilityPaneTitle(binding.layoutChatOptionsPanel, "Chat options")
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, optionsBackCallback)
        listOf(binding.btnAttach, binding.btnVoiceInput, binding.btnSendMessage, binding.btnStopChat, binding.btnCamera)
            .forEach { it.premiumTap() }

        binding.headerAskPill.onSafeClick { openCapabilityHub() }

        binding.tvChatTokens.onSafeClick {
            TokenSettingsBottomSheet.show(requireContext(), totalUsedTokens) { _ ->
                updateTokenUsage(chatAdapter.currentList)
                updateAutoApproveHeaderStatus()
            }
        }

        binding.tvHardwareTelemetry.onSafeClick {
            com.jarvis.assistant.ui.telemetry.HardwareTelemetryBottomSheet.show(parentFragmentManager)
        }

        autoVoiceReplyEnabled = requireContext().getSharedPreferences("jarvis_voice_prefs", Context.MODE_PRIVATE)
            .getBoolean("key_auto_voice_reply", false)

        updateSpeakerButtonVisual()
        JarvisVoiceController.prewarm(requireContext())
        JarvisVoiceController.addSpeakingStateListener(speakingListener)

        binding.btnVoiceSpeaker.onSafeClick {
            if (JarvisVoiceController.isSpeaking()) {
                JarvisVoiceController.stopSpeaking()
                updateSpeakerButtonVisual(false)
                Toast.makeText(requireContext(), "Voice reading stopped", Toast.LENGTH_SHORT).show()
            } else {
                autoVoiceReplyEnabled = !autoVoiceReplyEnabled
                requireContext().getSharedPreferences("jarvis_voice_prefs", Context.MODE_PRIVATE)
                    .edit().putBoolean("key_auto_voice_reply", autoVoiceReplyEnabled).apply()
                updateSpeakerButtonVisual(false)
                val msg = if (autoVoiceReplyEnabled) "⚡ Auto Voice Reply: Enabled (Jarvis speaks answers)" else "Auto Voice Reply: Muted"
                Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnCamera.onSafeClick {
            val cameraPermission = ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA)
            if (cameraPermission == PackageManager.PERMISSION_GRANTED) {
                takePhotoLauncher.launch(null)
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }

        binding.btnAttach.onSafeClick { openPlusSheet() }

        binding.btnVoiceInput.onSafeClick {
            if (isVoiceListening) {
                stopVoiceRecognitionAndSend()
            } else {
                checkVoicePermissionAndStart()
            }
        }
        binding.btnVoiceStopAndSend.onSafeClick {
            stopVoiceRecognitionAndSend()
        }
        binding.btnVoiceCancel.onSafeClick {
            cancelVoiceRecognition()
        }
        observeChatTurns()
        observeProviderEngine()
    }

    private fun openCapabilityHub() {
        com.jarvis.assistant.ui.chat.capability.CapabilityHub.show(
            requireContext(),
            binding.etMessageInput,
            chatAdapter.currentList,
            onAgentChanged = { updateAskPill() },
            onExportFormat = { format, content ->
                when (format) {
                    ChatboxTools.ExportFormat.MARKDOWN -> {
                        pendingExportMarkdown = content
                        exportMdLauncher.launch("Jarvis-Chat-${System.currentTimeMillis() / 1000}.md")
                    }
                    ChatboxTools.ExportFormat.PDF -> {
                        exportPdfLauncher.launch("Jarvis-Chat-${System.currentTimeMillis() / 1000}.pdf")
                    }
                    ChatboxTools.ExportFormat.TXT -> {
                        pendingExportText = content
                        exportLauncher.launch("Jarvis-Chat-${System.currentTimeMillis() / 1000}.txt")
                    }
                }
            }
        )
    }

    private fun openPlusSheet() {
        val ctx = context ?: return
        rotatePlusKey(45f)
        ComposerPlusSheet.show(
            ctx,
            ComposerPlusSheet.Actions(
                camera = {
                    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        takePhotoLauncher.launch(null)
                    } else {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                },
                photos = { imagePickerLauncher.launch("image/*") },
                files = { documentPicker.launch(arrayOf("*/*")) },
                recordVoice = { openVideoVoiceRecorder() },
                media = { mediaAttachmentPicker.launch(arrayOf("audio/*", "video/*", "image/*")) },
                capabilities = { openCapabilityHub() },
                connectors = { startActivity(android.content.Intent(ctx, com.jarvis.assistant.ui.connectors.ConnectorsActivity::class.java)) },
                scheduledTasks = { startActivity(android.content.Intent(ctx, com.jarvis.assistant.ui.scheduled.ScheduledTasksActivity::class.java)) },
                starter = { prompt -> if (_binding != null) setPrompt(prompt) },
                speakReplies = autoVoiceReplyEnabled,
                onSpeakReplies = { enabled ->
                    autoVoiceReplyEnabled = enabled
                    ctx.getSharedPreferences("jarvis_voice_prefs", Context.MODE_PRIVATE)
                        .edit().putBoolean("key_auto_voice_reply", enabled).apply()
                    updateSpeakerButtonVisual()
                },
                onDismiss = { rotatePlusKey(0f) }
            )
        )
    }

    private fun rotatePlusKey(degrees: Float) {
        val key = _binding?.btnAttach ?: return
        key.animate().rotation(degrees).setDuration(if (GlassMotion.animationsOn(key)) 260L else 0L).start()
    }

    private fun setSendEnabled(enabled: Boolean) {
        val b = _binding ?: return
        b.btnSendMessage.isEnabled = enabled
        b.btnSendMessage.alpha = if (enabled) 1f else 0.42f
    }

    /**
     * MainActivity owns the dock views; this only mirrors state so the composer
     * clearance can stay tight (no dead gap) while tucked and grow while shown.
     * Animated via applyResponsiveSizing's margin change (no layout jumps: the
     * RecyclerView is constrained above the composer, so it simply gains height).
     */
    fun setChatDockTucked(tucked: Boolean) {
        chatDockTucked = tucked
        applyResponsiveSizing(imeCurrentlyVisible)
    }

    private fun setStopButtonVisible(visible: Boolean) {
        _binding?.composerAuraRing?.setAnswering(visible)
        val b = _binding ?: return
        // #5: Busy shows ONLY Stop; idle restores mic + always-visible Send.
        if (visible) {
            val canSteer = providerEngine.canSteer && !b.etMessageInput.text.isNullOrBlank() && selectedDocument == null
            b.btnSendMessage.visibility = if (canSteer) View.VISIBLE else View.GONE
            b.btnVoiceInput.visibility = View.GONE
        } else {
            val hasContent = !b.etMessageInput.text.isNullOrBlank() || selectedDocument != null
            b.btnVoiceInput.visibility = View.VISIBLE
            b.btnSendMessage.visibility = View.VISIBLE
            b.btnSendMessage.alpha = if (hasContent) 1f else 0.45f
            b.btnSendMessage.isEnabled = hasContent
        }
        val btn = b.btnStopChat
        val wasVisible = btn.visibility == View.VISIBLE
        if (visible == wasVisible) return
        btn.animate().cancel()
        if (!GlassMotion.animationsOn(btn) || !btn.isAttachedToWindow) {
            btn.alpha = 1f
            btn.scaleX = 1f
            btn.scaleY = 1f
            btn.visibility = if (visible) View.VISIBLE else View.GONE
            return
        }
        if (visible) {
            btn.visibility = View.VISIBLE
            btn.alpha = 0f
            btn.scaleX = 0.72f
            btn.scaleY = 0.72f
            btn.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(280L)
                .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f))
                .start()
        } else {
            btn.animate().alpha(0f).scaleX(0.75f).scaleY(0.75f)
                .setDuration(150L)
                .withEndAction {
                    if (_binding != null) {
                        btn.visibility = View.GONE
                        btn.alpha = 1f
                        btn.scaleX = 1f
                        btn.scaleY = 1f
                    }
                }
                .start()
        }
    }

    /**
     * Dynamically adapts composer clearance and welcome/output sizing to IME visibility and display dimensions
     * so every corner of the screen is used efficiently with zero dead gap above the keyboard.
     */
    private fun setupResponsiveLayout() {
        val root = binding.root
        // The header (pet row + steps) is in normal layout flow
        // above the message list, so its height is reserved
        // structurally: steps growing pushes the list down in
        // the layout itself, content never scrolls under the
        // pet. No padding compensation needed here.
        applyResponsiveSizing(imeVisible = false)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())
            val imeOpen = insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) || ime.bottom > bars.bottom
            applyResponsiveSizing(imeOpen)
            applyTopSafeSpacing(bars.top)
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(root)
    }

    /**
     * Keeps the pet header clear of the status bar / camera cut-out and the
     * first message below the pet. MainActivity's own status strip already
     * consumes that band above the fragment, so the residual inset is usually
     * zero; measured from the root's on-screen position, this adds exactly
     * whatever top inset is still uncovered (full inset if ever hosted
     * without the strip) and shifts the list/welcome top padding by the same
     * amount so nothing starts underneath the pet.
     */
    private fun applyTopSafeSpacing(topInsetPx: Int) {
        val b = _binding ?: return
        b.root.post {
            val binding = _binding ?: return@post
            val location = IntArray(2)
            binding.root.getLocationOnScreen(location)
            val residualPx = (topInsetPx - location[1]).coerceAtLeast(0)
            val d = resources.displayMetrics.density
            val header = binding.layoutChatHeader
            val headerTopPx = (2f * d).toInt() + residualPx
            if (header.paddingTop != headerTopPx) {
                header.setPadding(header.paddingLeft, headerTopPx, header.paddingRight, header.paddingBottom)
            }
            // @dimen/chat_list_pad_top clears the top pet row;
            // clipToPadding=false lets content scroll up under it
            // and dissolve. On welcome there is no top pet (the big
            // hero is the only pet), so the hero starts just below
            // the nav/plus row instead of under a second pet.
            // Structural reserve: the header sits in layout flow
            // above the list (fragment_chat.xml), so the list
            // needs only a small breathing pad and a short fade
            // at its own top boundary — content can never reach
            // the pet/steps zone at all.
            syncListTopToHeader()
            val welcomeFade = binding.scrollChatWelcome
            if (kotlin.math.abs(welcomeFade.topFadeHeightDp - 24f) > 1f) {
                welcomeFade.topFadeHeightDp = 24f
            }
            val welcomeTopPx = (4f * d).toInt()
            val welcome = binding.layoutChatWelcome
            if (welcome.paddingTop != welcomeTopPx) {
                welcome.setPadding(welcome.paddingLeft, welcomeTopPx, welcome.paddingRight, welcome.paddingBottom)
            }
        }
    }

    /**
     * The message list fills the whole screen and scrolls behind the pet header, so the chat
     * blends with the pet instead of stopping below the circle. The first message starts just
     * under the header (top padding follows the header's height, also when steps or the options
     * panel expand), and the dissolve starts above the pet card: invisible at the status edge,
     * fading behind the upper pet and solid by the pet's lower edge / steps — Muse-style,
     * never a faint band that only starts blending below the header.
     */
    private fun syncListTopToHeader() {
        val b = _binding ?: return
        val d = resources.displayMetrics.density
        // Anchored to the PET ROW only. The steps card grows frame by frame while it emerges;
        // following it made the whole message list re-pad and re-layout on every frame, which
        // is what made the pet and steps stutter during work. The (opaque) steps card now
        // floats over the list like the options card does.
        val reservePx = b.layoutChatHeader.top + b.layoutChatHeaderRow.bottom
        if (reservePx <= 0) return
        val rv = b.rvChatMessages
        val listTopPx = reservePx + (8f * d).toInt()
        if (rv.paddingTop != listTopPx) {
            rv.setPadding(rv.paddingLeft, listTopPx, rv.paddingRight, rv.paddingBottom)
        }
        // Blend is anchored to the PET ROW only, never the whole
        // header: the header grows when steps emerge, and basing
        // the fade on it stretched the gradient during the steps
        // animation and made idle blend solid far higher than
        // working blend (preview mismatch). Pet-row bottom is
        // fixed, so idle and working dissolve identically,
        // starting above the pet card and solid by its lower
        // edge / the steps, exactly like the approved preview.
        val petZoneDp = (b.layoutChatHeader.top + b.layoutChatHeaderRow.bottom) / d
        if (kotlin.math.abs(rv.topHoldDp - petZoneDp) > 1f) rv.topHoldDp = petZoneDp
        val fadeDp = petZoneDp + BLEND_FADE_DP
        if (kotlin.math.abs(rv.topFadeHeightDp - fadeDp) > 1f) rv.topFadeHeightDp = fadeDp
    }

    private fun applyResponsiveSizing(imeVisible: Boolean) {
        val b = _binding ?: return
        val ctx = context ?: return
        val d = resources.displayMetrics.density
        val metrics = ChatOutputWindowSizer.resolve(ctx, imeVisible)

        val composerLp = b.cardInputContainer.layoutParams as? ViewGroup.MarginLayoutParams
        // Single source of truth: ChatOutputWindowSizer.dockClearanceDp controls composer clearance.
        val targetBottomDp = if (imeVisible) metrics.outerPadBottomDp else if (chatDockTucked) metrics.outerPadBottomDp else metrics.dockClearanceDp
        val targetBottomPx = (targetBottomDp * d).toInt()
        if (composerLp != null && composerLp.bottomMargin != targetBottomPx) {
            composerMarginAnimator?.cancel()
            val from = composerLp.bottomMargin
            if (GlassMotion.animationsOn(b.cardInputContainer)) {
                val captured = b.cardInputContainer
                composerMarginAnimator = android.animation.ValueAnimator.ofInt(from, targetBottomPx).apply {
                    duration = 220L
                    interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
                    addUpdateListener { anim ->
                        if (_binding?.cardInputContainer !== captured) return@addUpdateListener
                        val lp = captured.layoutParams as? ViewGroup.MarginLayoutParams ?: return@addUpdateListener
                        lp.bottomMargin = anim.animatedValue as Int
                        captured.layoutParams = lp
                    }
                    start()
                }
            } else {
                composerLp.bottomMargin = targetBottomPx
                b.cardInputContainer.layoutParams = composerLp
            }
        }

        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val screenWDp = screenW / d
        // Compact 320dp phones: hide secondary Agents header button to prevent button/pet overlap (available in menu).
        val targetAgentsVis = if (screenWDp < 360f) View.GONE else View.VISIBLE
        if (b.btnChatAgents.visibility != targetAgentsVis) {
            b.btnChatAgents.visibility = targetAgentsVis
        }
        val orbLp = b.orbWelcome.layoutParams
        val capDp = when {
            metrics.compactWelcome -> 150f
            screenWDp >= 600f -> 260f
            else -> 200f
        }
        val orbSize = minOf(
            (screenW * if (metrics.compactWelcome) 0.86f else 0.98f).toInt(),
            (screenH * if (metrics.compactWelcome) 0.40f else 0.54f).toInt(),
            (capDp * d).toInt()
        ).coerceAtLeast(1)
        if (orbLp != null && (orbLp.width != orbSize || orbLp.height != orbSize)) {
            orbLp.width = orbSize
            orbLp.height = orbSize
            b.orbWelcome.layoutParams = orbLp
        }

        if (imeCurrentlyVisible != imeVisible) {
            imeCurrentlyVisible = imeVisible
            chatAdapter.refreshWindowSizing()
        }
    }

    private var composerMarginAnimator: android.animation.ValueAnimator? = null
    private var petNameAnimator: android.animation.ValueAnimator? = null
    private var lastPetNameTargetVisible: Boolean = true

    /**
     * Long-press the pet: a floating options card (status, tokens, HUD, model) eases in under
     * the pet over a soft scrim, and eases out again. It overlays the chat, so nothing behind it
     * moves; Back, the X and a tap outside all close it.
     */
    private fun setChatOptionsExpanded(expanded: Boolean) {
        val b = _binding ?: return
        chatOptionsExpanded = expanded
        optionsBackCallback.isEnabled = expanded
        val panel = b.layoutChatOptionsPanel
        val scrim = b.viewChatOptionsScrim
        val arrow = b.btnChatOptionsToggle
        arrow.contentDescription = if (expanded) "Hide chat status, tokens, telemetry and AI model options" else "Show chat status, tokens, telemetry and AI model options"
        runCatching {
            val tint = if (expanded) ChatThemeColors.textPrimary(arrow.context) else ChatThemeColors.textSecondary(arrow.context)
            arrow.imageTintList = ColorStateList.valueOf(tint)
        }
        arrow.rotation = if (expanded) 180f else 0f
        arrow.alpha = if (expanded) 1f else 0.72f
        styleOptionsCard()
        if (expanded) buildModelChips()
        panel.animate().cancel()
        scrim.animate().cancel()
        val d = resources.displayMetrics.density
        val animate = GlassMotion.animationsOn(panel) && panel.isAttachedToWindow
        val spring = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
        if (expanded) {
            panel.visibility = View.VISIBLE
            scrim.visibility = View.VISIBLE
            if (!animate) {
                panel.alpha = 1f; panel.translationY = 0f; panel.scaleX = 1f; panel.scaleY = 1f
                scrim.alpha = 1f
                return
            }
            // Grows out of the pet: pivot at the top centre, just under the circle.
            panel.pivotX = resources.displayMetrics.widthPixels / 2f
            panel.pivotY = 0f
            panel.alpha = 0f
            panel.translationY = -14f * d
            panel.scaleX = 0.94f
            panel.scaleY = 0.94f
            scrim.alpha = 0f
            panel.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(300L).setInterpolator(spring).start()
            scrim.animate().alpha(1f).setDuration(240L).start()
        } else {
            val finish = {
                if (_binding != null && !chatOptionsExpanded) {
                    panel.visibility = View.GONE
                    scrim.visibility = View.GONE
                    panel.alpha = 1f; panel.translationY = 0f; panel.scaleX = 1f; panel.scaleY = 1f
                    scrim.alpha = 1f
                }
            }
            if (!animate) {
                finish()
                return
            }
            panel.animate().alpha(0f).translationY(-10f * d).scaleX(0.96f).scaleY(0.96f)
                .setDuration(190L).setInterpolator(spring).withEndAction { finish() }.start()
            scrim.animate().alpha(0f).setDuration(170L).start()
        }
    }

    /** Premium card skin: solid theme sheet, soft rim, themed scrim; refreshed with the theme. */
    private fun styleOptionsCard() {
        val b = _binding ?: return
        val ctx = context ?: return
        val fill = ColorUtils.setAlphaComponent(ChatThemeColors.sheetCardFillColor(ctx), 255)
        listOf(b.tvChatTokens, b.tvHardwareTelemetry).forEach {
            it.background = ChatThemeColors.cardDrawable(
                context = ctx,
                fillColor = ChatThemeColors.chipBg(ctx),
                strokeColor = android.graphics.Color.TRANSPARENT,
                cornerRadiusDp = 22f,
                strokeWidthDp = 0f
            )
        }
        listOf(b.tvChatOptionsStatusLabel, b.tvChatModelLabel)
            .forEach { it.setTextColor(ChatThemeColors.textSecondary(ctx)) }
        b.tvChatOptionsTitle.setTextColor(ChatThemeColors.textPrimary(ctx))
        b.layoutChatOptionsPanel.background = ChatThemeColors.cardDrawable(
            context = ctx,
            fillColor = fill,
            strokeColor = ChatThemeColors.cardBorder(ctx),
            cornerRadiusDp = 30f,
            strokeWidthDp = 1f
        )
        val scrimBase = if (ChatThemeColors.isLight(ctx)) {
            ChatThemeColors.textPrimary(ctx)
        } else {
            ChatThemeColors.opaqueThemeBase(ctx)
        }
        b.viewChatOptionsScrim.setBackgroundColor(
            ColorUtils.setAlphaComponent(scrimBase, if (ChatThemeColors.isLight(ctx)) 54 else 112)
        )
        b.tvChatOptionsTitle.setTextColor(ChatThemeColors.textPrimary(ctx))
        b.tvChatOptionsStatusLabel.setTextColor(ChatThemeColors.textMuted(ctx))
        b.tvChatModelLabel.setTextColor(ChatThemeColors.textMuted(ctx))
        b.btnChatOptionsClose.imageTintList = ColorStateList.valueOf(ChatThemeColors.textMuted(ctx))
    }

    /** Every model the chat can use now, and the one in use. */
    private fun chatModelChoices(ctx: Context): Pair<List<String>, String> {
        val route = ProviderRuntime.routing(ctx).get(com.jarvis.assistant.provider.WorkCategory.CHAT)
        val active = providerManager.activeProfile()
        val customIds = active?.models?.map { it.id } ?: emptyList()
        val geminiIds = com.jarvis.assistant.study.ai.GeminiModels.FALLBACK
        val allIds = (customIds + geminiIds).map { it.trim().removePrefix("models/") }.filter { it.isNotBlank() }.distinct()
        val currentId = when {
            route != null && route.isCustom && route.modelId.isNotBlank() -> route.modelId
            route != null && route.isGemini && route.modelId.isNotBlank() -> route.modelId
            active != null -> active.chatModel?.id ?: active.selectedModelId
            else -> (JarvisApp.instance.preferences.aiModel).removePrefix("models/")
        }.trim().removePrefix("models/")
        return allIds to currentId
    }

    private fun modelSheetTitle(): String =
        providerManager.activeProfile()?.let { "Model · ${it.displayName}" } ?: "Model · Gemini"

    private fun showModelSheet() {
        val ctx = context ?: return
        setChatOptionsExpanded(false)
        androidx.core.view.ViewCompat.getWindowInsetsController(binding.etMessageInput)
            ?.hide(androidx.core.view.WindowInsetsCompat.Type.ime())
        val (models, current) = chatModelChoices(ctx)
        ComposerModelSheet.show(ctx, modelSheetTitle(), models, current) { selectChatModel(it) }
    }

    /** The options card shows only the model in use; the full list opens in its own sheet, so the card stays small. */
    private fun buildModelChips() {
        val b = _binding ?: return
        val ctx = context ?: return
        val d = resources.displayMetrics.density
        val current = chatModelChoices(ctx).second
        b.layoutChatModelChips.removeAllViews()
        b.layoutChatModelChips.addView(android.widget.TextView(ctx).apply {
            text = "$current   \u203A"
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            textSize = 13.5f
            typeface = com.jarvis.assistant.util.JarvisFonts.semibold
            minHeight = (46f * d).toInt()
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((16f * d).toInt(), (9f * d).toInt(), (16f * d).toInt(), (9f * d).toInt())
            isClickable = true
            isFocusable = true
            contentDescription = "AI model $current. Tap to change."
            setTextColor(ChatThemeColors.textPrimary(ctx))
            background = ChatThemeColors.cardDrawable(
                context = ctx,
                fillColor = ChatThemeColors.chipBg(ctx),
                strokeColor = ChatThemeColors.cardBorder(ctx),
                cornerRadiusDp = 14f,
                strokeWidthDp = 0.75f
            )
            setOnClickListener { showModelSheet() }
        }, android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        b.tvChatModelLabel.setTextColor(ChatThemeColors.textMuted(ctx))
        b.tvChatModelLabel.text = modelSheetTitle()
    }

    /** Switches the ChatBox AI model from the header panel chips, then refreshes the label. */
    private fun selectChatModel(modelId: String) {
        val ctx = context ?: return
        val clean = modelId.trim().removePrefix("models/")
        if (clean.isBlank()) return
        val store = ProviderRuntime.routing(ctx)
        val active = providerManager.activeProfile()
        val isCustomModel = active?.models?.any { it.id.equals(clean, ignoreCase = true) } == true ||
            active?.chatModel?.id.equals(clean, ignoreCase = true) == true
        if (isCustomModel && active != null) {
            store.set(
                com.jarvis.assistant.provider.WorkCategory.CHAT,
                com.jarvis.assistant.provider.Route(providerId = active.id, modelId = clean)
            )
            val error = providerManager.save(
                active.copy(
                    chatModelId = clean,
                    models = if (active.models.any { it.id.equals(clean, ignoreCase = true) }) active.models
                    else active.models + com.jarvis.assistant.provider.ModelInfo(id = clean, displayName = clean, manual = true)
                ), null
            )
            if (error != null) Toast.makeText(ctx, error, Toast.LENGTH_LONG).show()
        } else {
            store.set(
                com.jarvis.assistant.provider.WorkCategory.CHAT,
                com.jarvis.assistant.provider.Route(providerId = com.jarvis.assistant.provider.Route.GEMINI, modelId = clean)
            )
            runCatching { JarvisApp.instance.preferences.aiModel = clean }
        }
        refreshProviderLabel()
        buildModelChips()
        Toast.makeText(ctx, "AI model: $clean", Toast.LENGTH_SHORT).show()
    }

    /** Brief accent ignition on the composer ring when a message is sent or a task starts executing. */
    private fun pulseAuroraOnSend() {
        val b = _binding ?: return
        b.composerAuraRing.setAnswering(true)
        b.composerAuraRing.animate().cancel()
    }

    private fun setChatStatus(label: String, tone: ChatStatusTone) {
        val b = _binding ?: return
        val ctx = context ?: return
        currentStatusTone = tone
        // "● READY" / "✦ ANALYZING PROMPT…" -> "●  Ready" / "●  Analyzing prompt…"
        val words = label.trimStart { !it.isLetterOrDigit() }.lowercase()
            .replaceFirstChar { it.uppercase() }
        b.tvChatStatus.text = "●  $words"
        val color = when (tone) {
            ChatStatusTone.READY -> ChatThemeColors.success(ctx)
            ChatStatusTone.ACTIVE -> ChatThemeColors.accent(ctx)
            ChatStatusTone.ERROR -> ChatThemeColors.error(ctx)
        }
        // Status text sits on the chip fill, so keep its ink readable in light themes too.
        b.tvChatStatus.setTextColor(ChatThemeColors.readableOnBase(ctx, color))
        // One flat capsule: the chip fill with a hairline rim in the live status tone.
        b.tvChatStatus.background = ChatThemeColors.cardDrawable(
            context = ctx,
            fillColor = ChatThemeColors.chipBg(ctx),
            strokeColor = ColorUtils.setAlphaComponent(color, 150),
            cornerRadiusDp = 20f,
            strokeWidthDp = 1f
        )
    }

    private fun updateSpeakerButtonVisual(isSpeaking: Boolean = JarvisVoiceController.isSpeaking()) {
        val b = _binding ?: return
        val ctx = context ?: return
        val accent = ChatThemeColors.accent(ctx)
        val warning = ChatThemeColors.warning(ctx)
        val muted = ChatThemeColors.textMuted(ctx)
        when {
            isSpeaking -> {
                b.btnVoiceSpeaker.setImageResource(R.drawable.ic_cc_stop)
                b.btnVoiceSpeaker.imageTintList = ColorStateList.valueOf(warning)
                b.btnVoiceSpeaker.background = ChatThemeColors.circleDrawable(
                    ctx,
                    ColorUtils.setAlphaComponent(warning, 32),
                    ColorUtils.setAlphaComponent(warning, 140),
                    1f
                )
            }
            autoVoiceReplyEnabled -> {
                b.btnVoiceSpeaker.setImageResource(R.drawable.ic_cc_volume)
                b.btnVoiceSpeaker.imageTintList = ColorStateList.valueOf(accent)
                b.btnVoiceSpeaker.background = ChatThemeColors.circleDrawable(
                    ctx,
                    ColorUtils.setAlphaComponent(accent, 32),
                    ColorUtils.setAlphaComponent(accent, 140),
                    1f
                )
            }
            else -> {
                b.btnVoiceSpeaker.setImageResource(R.drawable.ic_cc_volume)
                b.btnVoiceSpeaker.imageTintList = ColorStateList.valueOf(muted)
                b.btnVoiceSpeaker.background = rippledBorderless(ctx)
            }
        }
    }

    /** The theme's borderless ripple, for buttons that drop a drawn background back to plain. */
    private fun rippledBorderless(ctx: android.content.Context): android.graphics.drawable.Drawable? {
        val tv = android.util.TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        return if (tv.resourceId != 0) ContextCompat.getDrawable(ctx, tv.resourceId) else null
    }

    private fun styleWelcomeStarterIcons() {
        val b = _binding ?: return
        val ctx = context ?: return
        val d = resources.displayMetrics.density
        val startSize = (18f * d).toInt()
        val endSize = (16f * d).toInt()
        val accent = ChatThemeColors.accent(ctx)
        val muted = ChatThemeColors.textMuted(ctx)
        val rows = listOf(
            Triple(b.chipSuggestionExplain, R.drawable.ic_sparkle, R.drawable.ic_chat_chevron_right),
            Triple(b.chipSuggestionWrite, R.drawable.ic_dyn_pen, R.drawable.ic_chat_chevron_right),
            Triple(b.chipSuggestionAnalyze, R.drawable.ic_dyn_file, R.drawable.ic_chat_chevron_right)
        )
        for ((tv, startRes, endRes) in rows) {
            val startDrawable = ContextCompat.getDrawable(ctx, startRes)?.mutate()?.apply {
                setTint(accent)
                setBounds(0, 0, startSize, startSize)
            }
            val endDrawable = ContextCompat.getDrawable(ctx, endRes)?.mutate()?.apply {
                setTint(muted)
                setBounds(0, 0, endSize, endSize)
            }
            tv.setCompoundDrawablesRelative(startDrawable, null, endDrawable, null)
        }
    }

    /** Shows which provider and model ChatBox will use, so the user is never unsure which brain is active. */
    private fun refreshProviderLabel() {
        val b = _binding ?: return
        val ctx = context ?: return
        val view = b.tvProviderModel
        val active = providerManager.activeProfile()
        val route = ProviderRuntime.routing(ctx).get(com.jarvis.assistant.provider.WorkCategory.CHAT)
        val shortModel: String
        view.text = when {
            route != null && route.isCustom -> {
                val routedProfile = providerManager.profile(route.providerId)
                if (routedProfile != null) {
                    val model = route.modelId.ifBlank { routedProfile.chatModel?.id ?: "no model selected" }
                    shortModel = model.removePrefix("models/")
                    "${routedProfile.displayName} · $model"
                } else {
                    shortModel = "Select model"
                    "Selected provider deleted"
                }
            }
            active != null && route?.isGemini != true -> {
                val model = route?.modelId?.ifBlank { null } ?: active.chatModel?.id ?: "no model selected"
                shortModel = model.removePrefix("models/")
                "${active.displayName} · $model"
            }
            else -> {
                val prefs = JarvisApp.instance.preferences
                val hubModel = runCatching { com.jarvis.assistant.gmail.SkillHubStorage(ctx).selectedIntelligenceModel }.getOrDefault("")
                val candidate = route?.modelId?.ifBlank { null } ?: hubModel.ifBlank { prefs.aiModel }
                val clean = candidate.trim().removePrefix("models/")
                val model = clean.takeIf { com.jarvis.assistant.study.ai.GeminiModels.isTextModel(it) }
                    ?: com.jarvis.assistant.study.ai.GeminiModels.DEFAULT_FLASH_MODEL
                shortModel = model
                "Gemini · $model"
            }
        }
        view.setTextColor(ChatThemeColors.accent(ctx))
        view.visibility = if (chatOptionsExpanded) View.VISIBLE else View.GONE

        // Update inline Google Antigravity composer model selector pill cleanly
        b.tvComposerModelPill.text = shortModel
        b.tvComposerModelPill.setTextColor(ChatThemeColors.textSecondary(ctx))
        b.tvComposerModelPill.background = ChatThemeColors.cardDrawable(
            context = ctx,
            fillColor = ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(ctx), if (ChatThemeColors.isLight(ctx)) 12 else 18),
            strokeColor = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(ctx), if (ChatThemeColors.isLight(ctx)) 130 else 110),
            cornerRadiusDp = 16f,
            strokeWidthDp = 0.75f
        )
    }

    // ---- Ask / Debug / Code / Develop ---------------------------------------------------------------------------

    private var workModeNoticeShown = false

    private fun currentWorkMode(): com.jarvis.assistant.provider.ChatWorkMode =
        com.jarvis.assistant.provider.ChatWorkModeStore.get(requireContext())

    private fun workModeHint(): String {
        if (selectedDocument != null) return "Is file ke baare me puchho…" // #26: clean generic Hinglish hint
        return when (currentWorkMode()) {
            com.jarvis.assistant.provider.ChatWorkMode.ASK -> "Koi bhi sawaal puchho…"
            com.jarvis.assistant.provider.ChatWorkMode.DEBUG -> "Error ya bug paste karo…"
            com.jarvis.assistant.provider.ChatWorkMode.CODE -> "Kaunsa code likhna/badalna hai?"
            com.jarvis.assistant.provider.ChatWorkMode.DEVELOP -> "Project idea ya task likho…"
        }
    }

    // ---------------- Companion name (Muse-style: the person chooses it) ----------------

    /** The chosen name in the pill. (While Jarvis works the pill is hidden: the steps card shows the work.) */
    private fun renderPetTag() {
        val b = _binding ?: return
        val ctx = context ?: return
        b.tvPetName.text = PetNamePrefs.displayName(ctx)
    }

    private fun showPetNameSheet(firstTime: Boolean) {
        val ctx = context ?: return
        PetNameSheet.show(ctx, firstTime) {
            renderPetTag()
            _binding?.tvPetName?.let { tag ->
                tag.animate().cancel()
                tag.scaleX = 0.85f
                tag.scaleY = 0.85f
                tag.animate().scaleX(1f).scaleY(1f).setDuration(320L)
                    .setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start()
            }
        }
    }

    /** First time the chat is on screen without a chosen name: ask for it once. */
    private fun maybeAskPetName() {
        val ctx = context ?: return
        if (PetNamePrefs.saved(ctx) != null || PetNamePrefs.wasAsked(ctx)) return
        view?.postDelayed({
            val c = context
            if (_binding != null && c != null && isResumed && isVisible &&
                PetNamePrefs.saved(c) == null && !PetNamePrefs.wasAsked(c)
            ) {
                showPetNameSheet(firstTime = true)
            }
        }, 700L)
    }

    private var petNameSync: android.view.ViewTreeObserver.OnPreDrawListener? = null
    private var petNameSyncObserver: android.view.ViewTreeObserver? = null

    /**
     * Event-driven Muse-style name pill transition (180ms fade + 4dp slide) replacing the old
     * per-frame global ViewTreeObserver.OnPreDrawListener.
     */
    private fun startPetNameTagSync() {
        stopPetNameTagSync()
        val b = _binding ?: return
        val stepsUp = b.petSteps.visibility == View.VISIBLE
        lastPetNameTargetVisible = !stepsUp
        b.tvPetName.alpha = if (stepsUp) 0f else b.mascotHeader.alpha
        b.tvPetName.translationY = if (stepsUp) 4f * resources.displayMetrics.density else 0f
        b.tvPetName.visibility = if (stepsUp || b.mascotHeader.visibility != View.VISIBLE) View.INVISIBLE else View.VISIBLE
    }

    private fun animatePetNameForSteps(stepsVisible: Boolean) {
        val b = _binding ?: return
        val tag = b.tvPetName
        val showName = !stepsVisible && b.mascotHeader.visibility == View.VISIBLE
        if (lastPetNameTargetVisible == showName && petNameAnimator?.isRunning != true) return
        lastPetNameTargetVisible = showName
        petNameAnimator?.cancel()
        val slidePx = 4f * resources.displayMetrics.density
        val targetAlpha = if (showName) b.mascotHeader.alpha.coerceIn(0f, 1f) else 0f
        val targetY = if (showName) 0f else slidePx
        if (!GlassMotion.animationsOn(tag)) {
            tag.alpha = targetAlpha
            tag.translationY = targetY
            tag.visibility = if (showName && targetAlpha > 0.02f) View.VISIBLE else View.INVISIBLE
            return
        }
        if (showName) tag.visibility = View.VISIBLE
        petNameAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180L
            interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
            val startA = tag.alpha
            val startY = tag.translationY
            addUpdateListener { anim ->
                if (_binding == null) return@addUpdateListener
                val t = anim.animatedValue as Float
                tag.alpha = startA + (targetAlpha - startA) * t
                tag.translationY = startY + (targetY - startY) * t
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (_binding == null) return
                    if (!showName) tag.visibility = View.INVISIBLE
                }
            })
            start()
        }
    }

    private fun stopPetNameTagSync() {
        petNameAnimator?.cancel()
        petNameAnimator = null
        val listener = petNameSync ?: return
        val observer = petNameSyncObserver
        if (observer != null && observer.isAlive) {
            observer.removeOnPreDrawListener(listener)
        } else {
            _binding?.mascotHeader?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
        }
        petNameSync = null
        petNameSyncObserver = null
    }

    /** The masthead is flat in every mode now, so its inks are set once here, glass or not. */
    private fun applyPlainLookIfGlassOff() {
        val b = _binding ?: return
        val ctx = context ?: return
        b.tvPetName.setTextColor(ChatThemeColors.textPrimary(ctx))
        // Muse-style translucent full pill: alpha ~92%, zero stroke, zero elevation.
        b.tvPetName.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = 999f * resources.displayMetrics.density
            setColor(ColorUtils.setAlphaComponent(ChatThemeColors.sheetCardFillColor(ctx), 235))
        }
        b.tvPetName.elevation = 0f
        renderPetTag()
        b.layoutChatHeader.background = null
        b.btnChatMenu.imageTintList = ColorStateList.valueOf(ChatThemeColors.textSecondary(ctx))
        b.btnChatAgents.imageTintList = ColorStateList.valueOf(ChatThemeColors.accent(ctx))
        b.btnChatNew.setTextColor(ChatThemeColors.textPrimary(ctx))
        b.tvChatTitle.setTextColor(ChatThemeColors.textPrimary(ctx))
        b.tvChatSubtitle.setTextColor(ChatThemeColors.textMuted(ctx))
        b.tvChatTokens.setTextColor(ChatThemeColors.accent(ctx))
        b.tvHardwareTelemetry.setTextColor(ChatThemeColors.accent(ctx))
    }

    private fun styleComposerActionButtons() {
        val b = _binding ?: return
        val ctx = context ?: return
        val accent = ChatThemeColors.accent(ctx)
        val heroMid = ColorUtils.blendARGB(
            ChatThemeColors.attr(ctx, R.attr.themeAccent1, accent),
            ChatThemeColors.attr(ctx, R.attr.themeAccent2, accent),
            0.5f
        )
        val onSendBg = ChatThemeColors.onColor(heroMid)
        val secondaryInk = ChatThemeColors.textSecondary(ctx)
        val err = ChatThemeColors.error(ctx)
        val onErr = ChatThemeColors.onColor(err)

        val d = resources.displayMetrics.density
        b.btnCamera.imageTintList = ColorStateList.valueOf(secondaryInk)
        b.btnAttach.imageTintList = ColorStateList.valueOf(ChatThemeColors.textPrimary(ctx))
        b.btnAttach.background = android.graphics.drawable.InsetDrawable(
            ChatThemeColors.circleDrawable(
                context = ctx,
                fillColor = ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(ctx), if (ChatThemeColors.isLight(ctx)) 14 else 22),
                strokeColor = android.graphics.Color.TRANSPARENT,
                strokeWidthDp = 0f
            ),
            (4f * d).toInt()
        )
        if (!isVoiceListening) {
            b.btnVoiceInput.imageTintList = ColorStateList.valueOf(secondaryInk)
        }
        b.btnRemoveAttachment.imageTintList = ColorStateList.valueOf(secondaryInk)
        b.btnVoiceCancel.imageTintList = ColorStateList.valueOf(secondaryInk)

        b.btnSendMessage.imageTintList = ColorStateList.valueOf(onSendBg)
        b.btnVoiceStopAndSend.imageTintList = ColorStateList.valueOf(onSendBg)
        b.btnSendMessage.background = android.graphics.drawable.InsetDrawable(
            ChatThemeColors.circleDrawable(
                context = ctx,
                fillColor = heroMid,
                strokeColor = android.graphics.Color.TRANSPARENT,
                strokeWidthDp = 0f
            ),
            (4f * d).toInt()
        )
        val stopInset = (4f * d).toInt()
        // Crisp stop disc matching Antigravity composer action slot.
        val stopCircle = ChatThemeColors.circleDrawable(
            context = ctx,
            fillColor = ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(ctx), if (ChatThemeColors.isLight(ctx)) 26 else 36),
            strokeColor = android.graphics.Color.TRANSPARENT,
            strokeWidthDp = 0f
        )
        b.btnStopChat.background = android.graphics.drawable.InsetDrawable(stopCircle, stopInset)
        b.btnStopChat.imageTintList = ColorStateList.valueOf(ChatThemeColors.textPrimary(ctx))
        b.btnSendMessage.alpha = if (b.btnSendMessage.isEnabled) 1f else 0.38f
        b.btnChatLiveCall.imageTintList = ColorStateList.valueOf(accent)
    }

    /** Tactile feedback only: the command deck uses flat keys, not glass bubbles. */
    private fun setupComposerPods() {
        listOf(binding.btnCamera, binding.btnAttach, binding.btnVoiceInput, binding.btnStopChat, binding.btnSendMessage)
            .forEach { LiquidMotion.pressFeel(it); keepFlat(it) }
        keepFlat(binding.btnRemoveAttachment)
        keepFlat(binding.btnVoiceStopAndSend)
        keepFlat(binding.btnVoiceCancel)
        keepFlat(binding.cardInputContainer)
        keepFlat(binding.tvComposerModelPill)
        keepFlat(binding.layoutAttachmentPreview)
        keepFlat(binding.layoutVoiceListening)
        listOf(binding.headerAskPill, binding.tvChatStatus, binding.tvChatTokens, binding.tvHardwareTelemetry, binding.btnJumpToLatest)
            .forEach { keepFlat(it) }
    }

    /** Tactile feedback only: the masthead uses flat icon keys, not glass pods. */
    private fun setupHeaderGlass() {
        listOf(binding.btnChatMenu, binding.btnChatAgents, binding.btnChatLiveCall, binding.btnChatNew, binding.btnVoiceSpeaker, binding.btnChatOptionsToggle)
            .forEach { LiquidMotion.pressFeel(it); keepFlat(it) }
    }

    /** Opts [v] out of the app-wide liquid sheen scanner so the redesigned chrome keeps its flat surface. */
    private fun keepFlat(v: View) {
        v.setTag(com.jarvis.assistant.ui.glass.LiquidTouch.SKIP_TAG_KEY, true)
    }

    private fun setupWorkModes() {
        val start = currentWorkMode()
        binding.workModeSwitcher.setMode(start, animate = false)
        applyWorkMode(start, animate = false)
        binding.workModeSwitcher.onModeSelected = { mode ->
            com.jarvis.assistant.provider.ChatWorkModeStore.set(requireContext(), mode)
            applyWorkMode(mode, animate = true)
        }
    }

    /** Smoothly moves the composer to a mode: the accent bar takes the mode's colour and the hint cross-fades. */
    private fun applyWorkMode(mode: com.jarvis.assistant.provider.ChatWorkMode, animate: Boolean) {
        val ctx = context ?: return
        val color = when (mode) {
            com.jarvis.assistant.provider.ChatWorkMode.ASK -> ChatThemeColors.success(ctx)
            com.jarvis.assistant.provider.ChatWorkMode.DEBUG -> ChatThemeColors.warning(ctx)
            com.jarvis.assistant.provider.ChatWorkMode.CODE -> ChatThemeColors.secondary(ctx)
            com.jarvis.assistant.provider.ChatWorkMode.DEVELOP -> ChatThemeColors.accent(ctx)
        }
        val bar = binding.composerAccentBar
        val input = binding.etMessageInput
        val d = resources.displayMetrics.density
        val pill = (bar.background as? GradientDrawable) ?: GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 2f * d
            bar.background = this
        }
        binding.tvComposerModeLabel.setTextColor(
            ColorUtils.blendARGB(ChatThemeColors.textPrimary(ctx), color, 0.55f)
        )
        val insetV = (8f * d).toInt()
        val toolsPill = ChatThemeColors.cardDrawable(
            context = ctx,
            fillColor = ColorUtils.setAlphaComponent(color, if (ChatThemeColors.isLight(ctx)) 24 else 22),
            strokeColor = ColorUtils.setAlphaComponent(color, 85),
            cornerRadiusDp = 14f,
            strokeWidthDp = 1f
        )
        binding.tvComposerModeLabel.background = android.graphics.drawable.InsetDrawable(toolsPill, 0, insetV, 0, insetV)
        if (!animate) {
            composerBarColor = color
            pill.setColor(color)
            bar.alpha = 0.72f
            input.hint = workModeHint()
            return
        }
        GlassMotion.sweep(binding.cardInputContainer, 24f)
        val from = if (composerBarColor != 0) composerBarColor else color
        composerBarColor = color
        android.animation.ValueAnimator.ofObject(android.animation.ArgbEvaluator(), from, color).apply {
            duration = 380
            addUpdateListener {
                if (_binding != null) {
                    val c = it.animatedValue as Int
                    pill.setColor(c)
                }
            }
            start()
        }
        bar.animate().cancel()
        bar.alpha = 0.72f
        bar.animate().alpha(1f).setDuration(160).withEndAction {
            if (_binding != null) bar.animate().alpha(0.72f).setDuration(420).start()
        }.start()
        input.animate().cancel()
        input.animate().alpha(0f).setDuration(110).withEndAction {
            if (_binding == null) return@withEndAction
            input.hint = workModeHint()
            input.animate().alpha(1f).setDuration(220).start()
        }.start()
    }

    private fun customProviderActive(): Boolean = true

    private var sendingInFlight: Boolean = false

    private fun sendViaProvider(text: String) {
        riseAfterId = chatAdapter.currentList.lastOrNull()?.id.orEmpty()
        riseAskedAt = android.os.SystemClock.uptimeMillis()
        val document = selectedDocument
        if (document == null && text.isBlank()) return
        if (sendingInFlight) return // D45: prevent double-send during attachment prepare
        if (providerEngine.isBusy) {
            if (document == null && providerEngine.steer(text)) {
                binding.etMessageInput.setText("")
                val root = binding.root
                com.google.android.material.snackbar.Snackbar.make(
                    root,
                    "Noted — guiding current work with your update.",
                    com.google.android.material.snackbar.Snackbar.LENGTH_LONG
                ).setAction("Stop & run now") {
                    providerEngine.interruptAndSend(text, text)
                }.show()
            } else if (document != null) {
                Toast.makeText(requireContext(), "Finish the current task or tap Stop before attaching a file.", Toast.LENGTH_SHORT).show()
            }
            return
        }
        sendingInFlight = true
        setSendEnabled(false)
        val sentSnapshot = text
        viewLifecycleOwner.lifecycleScope.launch {
            try {
            var display = text
            var sendText = text
            var attachments = emptyList<com.jarvis.assistant.provider.ChatAttachment>()
            var ref: AttachmentRef? = null
            if (document != null) {
                val prompt = text.ifBlank { "Analyze this file and explain what it contains. Highlight key points and any issues." }
                val payload = try {
                    DocumentAnalysisClient.prepareForProvider(requireContext(), document)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (_binding != null) {
                        setSendEnabled(true)
                        Toast.makeText(requireContext(), e.message ?: "Couldn't read this file.", Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }
                if (payload.unsupportedReason != null) {
                    if (_binding != null) {
                        setSendEnabled(true)
                        Toast.makeText(requireContext(), payload.unsupportedReason, Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }
                // A custom model that can't take PDFs: the Gemini key reads the PDF and its text goes to the model instead.
                var pdfText: String? = null
                if (payload.attachments.any { it is com.jarvis.assistant.provider.ChatAttachment.Pdf } && !providerEngine.activeModelSupportsPdf()) {
                    val geminiKey = JarvisApp.instance.preferences.apiKey.trim()
                    if (geminiKey.isNotEmpty()) {
                        if (_binding != null) Toast.makeText(requireContext(), "Reading the PDF with your Gemini key…", Toast.LENGTH_SHORT).show()
                        pdfText = try {
                            DocumentAnalysisClient.analyze(
                                requireContext(), document,
                                "Read this PDF completely. Return all of its text faithfully, including tables and any text inside images, organised by page. Add no commentary.",
                                geminiKey
                            )
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                        if (pdfText.isNullOrBlank() && _binding != null) {
                            Toast.makeText(requireContext(), "Gemini couldn't read this PDF, so it can't be sent to the current model.", Toast.LENGTH_LONG).show()
                            setSendEnabled(true)
                            return@launch
                        }
                    }
                }
                val savedPath = document.savedPath?.trim().orEmpty()
                if (savedPath.isNotEmpty()) {
                    com.jarvis.assistant.video.VideoMediaSession.noteAttachment(savedPath, document.mimeType)
                }
                val isVideoRequest = prompt.contains("video", ignoreCase = true) ||
                    prompt.contains("reel", ignoreCase = true) ||
                    prompt.contains("typography", ignoreCase = true)
                display = "📎 ${document.name}\n$prompt"
                sendText = buildString {
                    append("File name: ").append(document.name).append('\n').append(prompt)
                    if (pdfText != null) append("\n\nPDF CONTENT (read by Gemini) BEGIN\n").append(pdfText).append("\nPDF CONTENT END")
                    else if (payload.inlineText.isNotEmpty()) append("\n\n").append(payload.inlineText)
                    if (savedPath.isNotEmpty() && !payload.inlineText.contains("MEDIA ATTACHMENT SAVED ON DEVICE")) {
                        append("\n\n[MEDIA ATTACHMENT SAVED ON DEVICE: path=\"").append(savedPath)
                            .append("\", name=\"").append(document.name)
                            .append("\", mime=\"").append(document.mimeType).append("\"]")
                    }
                }
                val rawAttachments = if (pdfText != null) emptyList() else payload.attachments
                attachments = if (isVideoRequest &&
                    rawAttachments.any { it is com.jarvis.assistant.provider.ChatAttachment.Image } &&
                    !providerEngine.activeModelSupportsImage()
                ) {
                    emptyList()
                } else {
                    rawAttachments
                }
                ref = savedPath.takeIf { it.isNotEmpty() }?.let { AttachmentRef(it, document.name, document.mimeType) }
            }
            if (_binding == null) return@launch
            retrySnackbar?.dismiss()
            // BUG 3 FIX: Route explicit video render requests (including 1000-2000+ char scripts and audio attachments)
            // directly to `make_video` pipeline BOTH online AND offline so the chat model never summarizes or goes off-topic.
            val hasAudioDoc = document?.let {
                com.jarvis.assistant.video.VideoMediaSession.isAudioAttachment(it.savedPath, it.mimeType)
            } == true
            val isOffline = !com.jarvis.assistant.offline.NetworkStateMonitor.isInternetAvailable(requireContext())
            val handleVideoDirectly = com.jarvis.assistant.video.VideoCommandParser.shouldHandleDirectly(text, hasAudioDoc) ||
                (isOffline && (text.contains("video", ignoreCase = true) || text.contains("reel", ignoreCase = true) || hasAudioDoc))
            if (handleVideoDirectly && tryHandleOfflineVideoRequest(text, document, display)) {
                if (_binding != null) {
                    // #3: Clear ONLY the text that was sent; preserve anything typed during prepare.
                    val cur = binding.etMessageInput.text?.toString().orEmpty()
                    if (cur.trim() == sentSnapshot.trim()) {
                        binding.etMessageInput.text?.clear()
                        context?.getSharedPreferences("jarvis_chat_draft", Context.MODE_PRIVATE)?.edit()?.remove("active_draft")?.apply()
                    }
                    if (document != null) {
                        selectedDocument = null
                        updateAttachmentPreview()
                        binding.etMessageInput.hint = workModeHint()
                    }
                    setSendEnabled(true)
                    setChatStatus("● READY", ChatStatusTone.READY)
                }
                return@launch
            }
            // A create request first analyzes & elaborates the prompt, then shows time cards with recommended marked.
            if (providerEngine.shouldAskTime(display)) {
                setChatStatus("✦ ANALYZING PROMPT…", ChatStatusTone.ACTIVE)
                try {
                    providerEngine.prepareTimeChoice(display, sendText, attachments, ref)
                } finally {
                    if (_binding != null) {
                        setSendEnabled(true)
                        setChatStatus("● READY", ChatStatusTone.READY)
                    }
                }
                return@launch
            }
            val outcome = try { providerEngine.send(display, sendText, attachments, ref) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                if (_binding != null) {
                    setSendEnabled(true)
                    Toast.makeText(requireContext(), "Couldn't send: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                }
                return@launch
            }
            when (outcome) {
                is SendOutcome.Started -> {
                    // #3: Clear ONLY the exact text that was sent; preserve anything typed during prepare.
                    val cur = binding.etMessageInput.text?.toString().orEmpty()
                    if (cur.trim() == sentSnapshot.trim()) {
                        binding.etMessageInput.text?.clear()
                        context?.getSharedPreferences("jarvis_chat_draft", Context.MODE_PRIVATE)?.edit()?.remove("active_draft")?.apply()
                    }
                    if (document != null) {
                        selectedDocument = null
                        updateAttachmentPreview()
                        binding.etMessageInput.hint = workModeHint()
                    }
                }
                SendOutcome.NotActive -> {
                    setSendEnabled(true)
                    refreshProviderLabel()
                    Toast.makeText(requireContext(), "No AI provider or API key is configured. Add one in Settings.", Toast.LENGTH_LONG).show()
                }
                is SendOutcome.Blocked -> {
                    setSendEnabled(true)
                    showBlocked(outcome.reason)
                }
                SendOutcome.Busy -> setSendEnabled(false)
            }
            } finally {
                sendingInFlight = false
            }
        }
    }

    private fun showBlocked(reason: String) {
        val active = providerManager.activeProfile()
        val unverifiedCapability = active != null && reason.contains("hasn't been verified", ignoreCase = true)
        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("This provider can't answer")
            .setMessage(reason + "\n\nJARVIS will not silently switch to another provider. Update your provider/model or API key in Settings.")
            .setPositiveButton("OK", null)
            .setNeutralButton("Open settings") { _, _ ->
                startActivity(Intent(requireContext(), com.jarvis.assistant.ui.settings.ApiConnectionActivity::class.java))
            }
        if (unverifiedCapability && active != null) {
            builder.setNegativeButton("Verify model") { _, _ ->
                val modelId = active.chatModel?.id ?: active.selectedModelId
                if (modelId.isBlank()) return@setNegativeButton
                Toast.makeText(requireContext(), "Checking compatibility for $modelId…", Toast.LENGTH_SHORT).show()
                viewLifecycleOwner.lifecycleScope.launch {
                    val report = providerManager.checkCompatibility(active, null, modelId, force = true)
                    if (_binding == null || !isAdded) return@launch
                    if (report.abort != null) {
                        Toast.makeText(requireContext(), report.abort.message, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    val updatedModels = if (active.models.any { it.id == report.model.id }) {
                        active.models.map { if (it.id == report.model.id) report.model else it }
                    } else {
                        active.models + report.model.copy(manual = true)
                    }
                    providerManager.save(active.copy(models = updatedModels), null)
                    Toast.makeText(requireContext(), "Verified $modelId. Tap Send to try again.", Toast.LENGTH_LONG).show()
                }
            }
        }
        builder.show()
    }

    private fun observeProviderEngine() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    providerManager.state.collect { refreshProviderLabel() }
                }
                launch {
                    providerEngine.keyNotices.collect { notice ->
                        if (_binding != null) com.google.android.material.snackbar.Snackbar.make(binding.root, notice, com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show()
                    }
                }
                launch { observeInlineActivity() }
                launch { observeAgentPetSteps() }
                launch {
                    providerEngine.workProgress.collect { progress ->
                        val b = _binding ?: return@collect
                        val ctx = context ?: return@collect
                        if (progress.isWorking) {
                            b.layoutWorkProgress.visibility = View.VISIBLE
                            if (progress.percent > 0) {
                                // Real measured progress (e.g. video frames).
                                b.pbWorkProgress.isIndeterminate = false
                                b.pbWorkProgress.progress = progress.percent
                                b.tvWorkProgressPercent.text = "${progress.percent}%"
                                val color = when {
                                    progress.percent <= 35 -> ChatThemeColors.accent(ctx)
                                    progress.percent <= 75 -> ChatThemeColors.secondary(ctx)
                                    else -> ChatThemeColors.success(ctx)
                                }
                                b.pbWorkProgress.progressTintList = ColorStateList.valueOf(color)
                                b.tvWorkProgressPercent.setTextColor(color)
                            } else {
                                // #10: Honest indeterminate progress + step/elapsed label (no fake formula %).
                                b.pbWorkProgress.isIndeterminate = true
                                b.tvWorkProgressPercent.text = progress.actionText.ifBlank { "Working…" }.take(28)
                                val activeColor = ChatThemeColors.accent(ctx)
                                b.pbWorkProgress.indeterminateTintList = ColorStateList.valueOf(activeColor)
                                b.tvWorkProgressPercent.setTextColor(activeColor)
                            }
                        } else if (progress.percent == 100) {
                            b.layoutWorkProgress.visibility = View.VISIBLE
                            b.pbWorkProgress.isIndeterminate = false
                            b.pbWorkProgress.progress = 100
                            b.tvWorkProgressPercent.text = "Done"
                            val doneColor = ChatThemeColors.success(ctx)
                            b.pbWorkProgress.progressTintList = ColorStateList.valueOf(doneColor)
                            b.tvWorkProgressPercent.setTextColor(doneColor)
                            launch {
                                kotlinx.coroutines.delay(2500)
                                if (_binding != null && !providerEngine.workProgress.value.isWorking) {
                                    binding.layoutWorkProgress.visibility = View.GONE
                                }
                            }
                        } else if (progress.failed || progress.actionText.equals("Paused", true) || progress.actionText.equals("Stopped", true)) {
                            // #74: Keep status bar visible with honest Paused/Stopped/Failed state instead of vanishing.
                            b.layoutWorkProgress.visibility = View.VISIBLE
                            b.pbWorkProgress.isIndeterminate = false
                            b.tvWorkProgressPercent.text = if (progress.failed) "Failed" else progress.actionText
                            val stateColor = if (progress.failed) ChatThemeColors.error(ctx) else ChatThemeColors.textSecondary(ctx)
                            b.pbWorkProgress.progressTintList = ColorStateList.valueOf(stateColor)
                            b.tvWorkProgressPercent.setTextColor(stateColor)
                        } else {
                            b.layoutWorkProgress.visibility = View.GONE
                        }
                    }
                }
                launch {
                    providerEngine.timeChoice.collect { choice ->
                        if (_binding == null || choice == null) {
                            if (choice == null) lastShownTimeChoiceKey = null
                            return@collect
                        }
                        // D42: Guard against repeatOnLifecycle replay re-opening the same TimeCardSheet.
                        val key = "${choice.display}|${choice.sendText.hashCode()}"
                        if (lastShownTimeChoiceKey == key) return@collect
                        lastShownTimeChoiceKey = key
                        TimeCardSheet.show(requireContext(), choice.display, choice.analysis, onPick = { minutes ->
                            when (val o = providerEngine.sendWithTime(choice, minutes)) {
                                is SendOutcome.Started -> {
                                    if (_binding != null) {
                                        binding.etMessageInput.text?.clear()
                                        context?.getSharedPreferences("jarvis_chat_draft", Context.MODE_PRIVATE)?.edit()?.remove("active_draft")?.apply()
                                        selectedDocument = null
                                        updateAttachmentPreview()
                                        binding.etMessageInput.hint = workModeHint()
                                    }
                                }
                                is SendOutcome.Blocked -> showBlocked(o.reason)
                                SendOutcome.NotActive -> Toast.makeText(requireContext(), "No AI provider or API key is configured. Add one in Settings.", Toast.LENGTH_LONG).show()
                                SendOutcome.Busy -> Toast.makeText(requireContext(), "Jarvis is still working on the previous task.", Toast.LENGTH_SHORT).show()
                            }
                        }, onCancel = { providerEngine.cancelTimeChoice() })
                    }
                }
                launch {
                    providerEngine.resumeOffer.collect { offer ->
                        if (_binding == null) return@collect
                        resumeSnackbar?.dismiss()
                        autoResumeJob?.cancel()
                        if (offer == null) return@collect
                        // D42: Never re-increment autoResumeCount on repeatOnLifecycle replay of the same offer.
                        if (lastHandledResumeSerial == offer.serial) return@collect
                        lastHandledResumeSerial = offer.serial
                        fun resumeNow() {
                            autoResumeJob?.cancel()
                            resumeSnackbar?.dismiss()
                            providerEngine.clearResumeOffer()
                            when (val o = providerEngine.send("Continue", "Continue", emptyList(), null)) {
                                is SendOutcome.Blocked -> showBlocked(o.reason)
                                SendOutcome.NotActive -> Toast.makeText(requireContext(), "No AI provider or API key is configured. Add one in Settings.", Toast.LENGTH_LONG).show()
                                else -> Unit
                            }
                        }
                        val autoSec = (offer.waitMs.coerceAtLeast(3_000L) / 1000L)
                        resumeSnackbar = com.google.android.material.snackbar.Snackbar
                            .make(binding.root, "${offer.reason} (${autoSec}s me continue)", com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                            .setAction("Continue") { resumeNow() }
                        resumeSnackbar?.show()
                        if (autoResumeCount < MAX_AUTO_RESUMES) {
                            autoResumeCount++
                            autoResumeJob = viewLifecycleOwner.lifecycleScope.launch {
                                kotlinx.coroutines.delay(offer.waitMs.coerceAtLeast(3_000L))
                                if (_binding != null && providerEngine.resumeOffer.value?.serial == offer.serial) resumeNow()
                            }
                        }
                    }
                }
                providerEngine.state.collect { state ->
                    if (_binding == null) return@collect
                    when (state) {
                        is EngineState.Streaming -> {
                            setStopButtonVisible(true)
                            setSendEnabled(false)
                            setChatStatus("● ANSWERING", ChatStatusTone.ACTIVE)
                        }
                        is EngineState.Failed -> {
                            setStopButtonVisible(false)
                            setSendEnabled(true)
                            setChatStatus("● ERROR", ChatStatusTone.ERROR)
                            // #84: Auto-retry capped at 5 attempts with visible wait message (never silent 1-hour loop).
                            if (state.error.isTransient && autoResumeCount < MAX_AUTO_RESUMES) {
                                autoResumeCount++
                                val waitMs = (state.error.retryAfterMs ?: 8_000L).coerceIn(2_000L, 60_000L)
                                autoResumeJob?.cancel()
                                autoResumeJob = viewLifecycleOwner.lifecycleScope.launch {
                                    kotlinx.coroutines.delay(waitMs)
                                    if (_binding != null && providerEngine.state.value === state) providerEngine.retry(state.turnId)
                                }
                            }
                            // #82/#83: Short dismissible Snackbar with Retry (doesn't stay stuck forever over composer).
                            val msg = if (state.error.isTransient && autoResumeCount <= MAX_AUTO_RESUMES) {
                                "Jawab ruk gaya — Retry dabao ya ruko."
                            } else {
                                state.error.message.take(110)
                            }
                            retrySnackbar = com.google.android.material.snackbar.Snackbar
                                .make(binding.root, msg, 9_000)
                                .setAction("Retry") {
                                    autoResumeJob?.cancel()
                                    when (val o = providerEngine.retry(state.turnId)) {
                                        is SendOutcome.Blocked -> showBlocked(o.reason)
                                        SendOutcome.NotActive -> Toast.makeText(requireContext(), "No AI provider or Gemini key is configured in Settings.", Toast.LENGTH_LONG).show()
                                        else -> Unit
                                    }
                                }
                            retrySnackbar?.show()
                        }
                        EngineState.Idle -> {
                            if (fileAnalysisJob == null) {
                                if (providerEngine.resumeOffer.value == null) autoResumeCount = 0
                                setStopButtonVisible(false)
                                setSendEnabled(true)
                                setChatStatus("● READY", ChatStatusTone.READY)
                            }
                        }
                    }
                }
            }
        }
    }

    /** Puts a picture Jarvis made into the message box as the attachment to change, and asks what to change. */
    private fun attachPictureForEdit(path: String) {
        val file = File(path)
        if (_binding == null || !file.isFile) return
        // D57: Delete replaced orphan saved attachment if different.
        selectedDocument?.savedPath?.takeIf { it != file.absolutePath }?.let { old -> runCatching { File(old).delete() } }
        selectedDocument = DocumentAnalysisClient.SelectedDocument(Uri.fromFile(file), file.name, com.jarvis.assistant.tools.image.ImageGenProtocol.mimeFor(file.name), file.absolutePath)
        updateAttachmentPreview()
        binding.etMessageInput.hint = "Tell JARVIS what to change in this picture…"
        binding.etMessageInput.requestFocus()
        val keyboard = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        keyboard.showSoftInput(binding.etMessageInput, InputMethodManager.SHOW_IMPLICIT)
    }

    /** "Find me 8 pictures of …", "download them" and "give me that file here" are done at once, without a model. */
    private fun tryFindShortcut(text: String): Boolean {
        if (selectedDocument != null || providerEngine.isBusy || fileAnalysisJob != null) return false
        val app = requireContext().applicationContext
        val search = com.jarvis.assistant.tools.image.ImageSearchIntent
        if (search.isDownloadPrevious(text) && com.jarvis.assistant.tools.image.ImageSearchRunner.downloadLast(app, text)) {
            binding.etMessageInput.text?.clear()
            return true
        }
        val request = search.parse(text)
        if (request != null) {
            binding.etMessageInput.text?.clear()
            com.jarvis.assistant.tools.image.ImageSearchRunner.start(app, text, request)
            return true
        }
        val recall = com.jarvis.assistant.artifacts.FileRecall.parse(text) ?: return false
        binding.etMessageInput.text?.clear()
        com.jarvis.assistant.artifacts.FileRecallRunner.start(app, text, recall)
        return true
    }

    private fun executeApprovedPromptSpec(spec: com.jarvis.assistant.provider.EngineeredPromptSpec, approvedPrompt: String) {
        if (providerEngine.isBusy || fileAnalysisJob != null) {
            Toast.makeText(requireContext(), "JARVIS is still busy. Wait for the current task to finish.", Toast.LENGTH_SHORT).show()
            return
        }
        when (spec.domain) {
            com.jarvis.assistant.provider.PromptDomainKind.IMAGE_FLUX -> {
                runImageGenerationFlow(
                    displayText = spec.originalRequest,
                    promptText = approvedPrompt,
                    editSource = null,
                    skipEnhancement = true
                )
            }
            com.jarvis.assistant.provider.PromptDomainKind.PRESENTATION -> {
                val targetMode = com.jarvis.assistant.provider.ChatWorkMode.DEVELOP
                if (providerEngine.shouldAskTime(spec.originalRequest, targetMode)) {
                    val analysis = com.jarvis.assistant.provider.TaskTimeEstimator.analyze(spec.originalRequest, targetMode)
                        .copy(promptWasElaborated = true)
                    providerEngine.askTime(spec.originalRequest, approvedPrompt, emptyList(), null, mode = targetMode, analysis = analysis)
                } else {
                    providerEngine.send(spec.originalRequest, approvedPrompt, emptyList(), null, mode = targetMode)
                }
            }
            else -> {
                val targetMode = if (spec.domain == com.jarvis.assistant.provider.PromptDomainKind.AUTOMATION) null else com.jarvis.assistant.provider.ChatWorkMode.DEVELOP
                if (providerEngine.shouldAskTime(spec.originalRequest, targetMode)) {
                    val analysis = com.jarvis.assistant.provider.TaskTimeEstimator.analyze(spec.originalRequest, targetMode ?: com.jarvis.assistant.provider.ChatWorkMode.DEVELOP)
                        .copy(promptWasElaborated = true)
                    providerEngine.askTime(spec.originalRequest, approvedPrompt, emptyList(), null, mode = targetMode, analysis = analysis)
                } else {
                    providerEngine.send(spec.originalRequest, approvedPrompt, emptyList(), null, mode = targetMode)
                }
            }
        }
    }

    private fun tryImageShortcut(text: String): Boolean {
        val document = selectedDocument
        val isImage = document != null && (document.mimeType.startsWith("image/") ||
            document.name.substringAfterLast('.', "").lowercase() in com.jarvis.assistant.tools.image.ImageSession.IMAGE_EXTENSIONS)
        val kind = com.jarvis.assistant.tools.image.ImageIntent.classify(text, isImage)
        if (kind == com.jarvis.assistant.tools.image.ImageIntent.Kind.NONE) return false
        val app = requireContext().applicationContext
        if (providerEngine.isBusy || fileAnalysisJob != null) {
            Toast.makeText(app, "JARVIS is still working. Stop it first or wait for it to finish.", Toast.LENGTH_SHORT).show()
            return true
        }
        val fluxReady = com.jarvis.assistant.tools.image.CloudflareFluxStore(app).snapshot().isConfigured
        val geminiReady = JarvisApp.instance.preferences.apiKey.isNotBlank() ||
            runCatching { com.jarvis.assistant.gmail.SkillHubStorage(app).getGeminiApiKey().isNotBlank() }.getOrDefault(false)
        if (!fluxReady && !geminiReady) {
            if (providerManager.activeProfile() != null) return false
            Toast.makeText(app, "Configure Cloudflare FLUX (Settings → AI & Models) or a Gemini API key to generate images.", Toast.LENGTH_LONG).show()
            return true
        }
        val edit = kind == com.jarvis.assistant.tools.image.ImageIntent.Kind.EDIT
        val source = if (edit) document else null
        binding.etMessageInput.text?.clear()
        runImageGenerationFlow(
            displayText = if (source != null) "📎 ${source.name}\n$text" else text,
            promptText = text,
            editSource = source
        )
        return true
    }

    private fun runImageGenerationFlow(
        displayText: String,
        promptText: String,
        editSource: DocumentAnalysisClient.SelectedDocument?,
        seed: Int? = null,
        skipEnhancement: Boolean = false
    ) {
        val app = requireContext().applicationContext
        val edit = editSource != null
        val chat = JarvisApp.instance.chatRepository
        setSendEnabled(false)
        setStopButtonVisible(true)
        setChatStatus(if (edit) "● EDITING PICTURE" else "● FLUX GENERATING", ChatStatusTone.ACTIVE)
        val turnId = chat.beginPending(displayText, editSource?.savedPath, editSource?.name, editSource?.mimeType)
        fileAnalysisJob = com.jarvis.assistant.tools.image.ImageRuntime.scope.launch {
            var finished = false
            try {
                val inputs = if (editSource != null) {
                    val encoded = withContext(Dispatchers.IO) { editSource.savedPath?.let { com.jarvis.assistant.tools.image.ImageTools.encode(File(it)) } }
                    if (encoded == null) {
                        chat.finishPending(turnId, "⚠ I couldn't read that picture. Please attach it again.")
                        finished = true
                        return@launch
                    }
                    listOf(encoded)
                } else emptyList()
                val effectivePrompt = if (editSource != null) {
                    com.jarvis.assistant.tools.image.ImageTools.editPrompt(promptText)
                } else if (skipEnhancement) {
                    promptText
                } else {
                    chat.updatePending(turnId, "✦ Enhancing image prompt…")
                    val engineered = com.jarvis.assistant.provider.PromptEngineer.engineer(promptText, isImageIntent = true)
                    engineered.enhancedPrompt
                }
                val imageJobStartedMs = System.currentTimeMillis()
                com.jarvis.assistant.notifications.JarvisNotificationHub.onImageJobEvent(
                    context = app,
                    title = if (edit) "Editing image" else "Generating image",
                    body = promptText.take(64),
                    isProgress = true,
                    percent = 18,
                    elapsedMs = 0L
                )
                val aspectHint = Regex("""\b(16:9|9:16|4:3|3:4|21:9|1:1)\b""").find(effectivePrompt)?.groupValues?.get(1)
                when (val outcome = com.jarvis.assistant.tools.image.ImageRuntime.service(app).run(
                    prompt = effectivePrompt,
                    inputs = inputs,
                    aspectRatio = aspectHint,
                    size = null,
                    seed = seed,
                    onStage = { stage ->
                        chat.updatePending(turnId, "✦ $stage")
                        com.jarvis.assistant.notifications.JarvisNotificationHub.onImageJobEvent(
                            context = app,
                            title = if (edit) "Editing image" else "Generating image",
                            body = stage,
                            isProgress = true,
                            percent = 65,
                            elapsedMs = System.currentTimeMillis() - imageJobStartedMs
                        )
                    }
                )) {
                    is com.jarvis.assistant.tools.image.ImageOutcome.Done -> {
                        val firstFile = outcome.files.first()
                        com.jarvis.assistant.tools.image.ImageSession.lastGenerated = firstFile.absolutePath
                        val engineNote = "Generated with **${outcome.engine}** (`${outcome.model.substringAfterLast('/')}`)"
                        val words = outcome.note.take(360).ifBlank { if (edit) "Here's your edited picture.\n$engineNote" else engineNote }
                        chat.finishPending(turnId, words + "\n\n" + outcome.files.joinToString("\n") { ChatImageRefs.line(it.absolutePath, promptText) })
                        finished = true
                        if (edit) selectedDocument = null
                        com.jarvis.assistant.notifications.JarvisNotificationHub.onImageJobEvent(
                            context = app,
                            title = promptText.take(60).ifBlank { "Image ready" },
                            body = "Rendered with ${outcome.engine}.",
                            isProgress = false,
                            failed = false,
                            elapsedMs = System.currentTimeMillis() - imageJobStartedMs,
                            previewIntent = Intent(app, ChatAttachmentPreviewActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                putExtra(ChatAttachmentPreviewActivity.EXTRA_PATH, firstFile.absolutePath)
                                putExtra(ChatAttachmentPreviewActivity.EXTRA_NAME, firstFile.name)
                                putExtra(ChatAttachmentPreviewActivity.EXTRA_MIME, com.jarvis.assistant.tools.image.ImageGenProtocol.mimeFor(firstFile.name))
                            }
                        )
                    }
                    is com.jarvis.assistant.tools.image.ImageOutcome.Failed -> {
                        chat.finishPending(turnId, "⚠ ${outcome.message}")
                        finished = true
                        com.jarvis.assistant.notifications.JarvisNotificationHub.onImageJobEvent(
                            context = app,
                            title = "Image generation stopped",
                            body = outcome.message,
                            isProgress = false,
                            failed = true,
                            elapsedMs = System.currentTimeMillis() - imageJobStartedMs
                        )
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                com.jarvis.assistant.notifications.JarvisNotificationHub.cancelBuildProgress(app)
                withContext(kotlinx.coroutines.NonCancellable) { chat.finishPending(turnId, "Stopped.") }
                finished = true
                throw e
            } catch (e: Exception) {
                com.jarvis.assistant.notifications.JarvisNotificationHub.cancelBuildProgress(app)
                chat.finishPending(turnId, "⚠ The picture could not be made: ${e.message ?: "unknown problem"}")
                finished = true
            } finally {
                if (!finished) chat.finishPending(turnId, "⚠ The picture could not be made.")
                fileAnalysisJob = null
                if (_binding != null) {
                    updateAttachmentPreview()
                    if (selectedDocument == null) binding.etMessageInput.hint = workModeHint()
                    setSendEnabled(true)
                    setStopButtonVisible(false)
                    setChatStatus("● READY", ChatStatusTone.READY)
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Pet travel (first-send glide + tap-to-say-hi). Shared helpers first.
    // ------------------------------------------------------------------

    /** [view]'s bounds in petTravelLayer coordinates: left, top, width, height. */
    private fun petLayerBounds(view: View): FloatArray {
        val b = _binding
        val layerLoc = IntArray(2)
        (b?.petTravelLayer ?: view).getLocationOnScreen(layerLoc)
        val loc = IntArray(2); view.getLocationOnScreen(loc)
        return floatArrayOf(
            (loc[0] - layerLoc[0]).toFloat(), (loc[1] - layerLoc[1]).toFloat(),
            view.width.toFloat(), view.height.toFloat()
        )
    }

    /**
     * Tag + hide a pet that a travelling clone currently replaces.
     * The adapter reads the tag on every bind, so a rebind can
     * never resurrect the original under its clone (duplicate).
     */
    private fun setPetHiddenForClone(view: View, hidden: Boolean) {
        view.setTag(R.id.pet_hidden_for_clone, if (hidden) true else null)
        view.animate().cancel()
        view.alpha = if (hidden) 0f else 1f
    }

    /** Landing target for the welcome traveller: the top pet circle
     *  (side pet removed 2026-12-20 at Sukant's request). */
    private fun findWelcomeTravelTarget(): View? {
        val avatar = _binding?.mascotHeader ?: return null
        if (avatar.width <= 0 || avatar.height <= 0) return null
        return avatar
    }

    /**
     * Soft dim vignette behind a traveller: theme-derived, darkest at
     * the edges, so the rest of the screen (welcome pet, header pet,
     * messages) melts back and only the travelling pet is in focus.
     * Fades in/out via its alpha; the gradient carries the dim level.
     */
    private fun makePetBackdrop(clickable: Boolean, onClick: () -> Unit): View {
        val ctx = requireContext()
        val light = ChatThemeColors.isLight(ctx)
        val dim = if (light) ChatThemeColors.textPrimary(ctx)
            else ChatThemeColors.opaqueThemeBase(ctx)
        val span = maxOf(_binding?.root?.width ?: 0, _binding?.root?.height ?: 0).toFloat()
        val vignette = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                ColorUtils.setAlphaComponent(dim, if (light) 225 else 244),
                ColorUtils.setAlphaComponent(dim, if (light) 238 else 250)
            )
        ).apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = maxOf(span * 0.78f, 1f)
            setGradientCenter(0.5f, 0.5f)
        }
        return View(ctx).apply {
            background = vignette
            alpha = 0f
            isClickable = clickable
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
            if (clickable) setOnClickListener { onClick() }
        }
    }

    /**
     * A travelling pet: plain wrapper (scaled/translated by us) around
     * a PetCircleView laid out at [sizePx], the traveller's final size.
     * Pivot is the top-left corner, so with scale s the visual bounds
     * are exactly (x, y, sizePx*s, sizePx*s) — landing maths stays exact.
     */
    private fun makePetTraveller(
        sizePx: Int, task: JarvisMascotView.PetTask
    ): Pair<android.widget.FrameLayout, PetCircleView> {
        val pet = PetCircleView(requireContext()).apply {
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
            setTask(task)
        }
        val wrapper = android.widget.FrameLayout(requireContext()).apply {
            clipChildren = false
            clipToPadding = false
            pivotX = 0f; pivotY = 0f
            elevation = 28f * resources.displayMetrics.density
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            layoutParams = android.widget.FrameLayout.LayoutParams(sizePx, sizePx)
            addView(pet)
        }
        return wrapper to pet
    }

    /**
     * First send from welcome: a clone exactly over the
     * full-screen welcome pet (same centre, same diameter maths,
     * same wave/full-body framing — single-frame swap, never
     * both visible), the screen dims behind him, then he glides
     * to the big reply-side pet and lands exactly on it with a
     * sequential fade (clone out, then landing pet in).
     */
    private fun beginWelcomePetTravel() {
        val b = _binding ?: return
        // One clone at a time, ever: a second send / tap while a
        // traveller exists must not spawn a duplicate pet.
        if (petTravelClone != null || petHiClone != null) return
        if (b.scrollChatWelcome.visibility != View.VISIBLE) return
        if (!GlassMotion.animationsOn(b.orbWelcome)) return
        val welcome = b.orbWelcome
        if (welcome.width <= 0 || welcome.height <= 0) return
        val bounds = petLayerBounds(welcome)
        val centreX = bounds[0] + bounds[2] / 2f
        val centreY = bounds[1] + bounds[3] / 2f
        // Clone matches the welcome circle diameter EXACTLY
        // (view = circle in every placement, no inner fraction),
        // so the crossfade has no shrink/grow step.
        val cloneSize = minOf(welcome.width, welcome.height).coerceAtLeast(1)
        val (clone, pet) = makePetTraveller(cloneSize, welcome.task)
        pet.isClickable = false
        pet.isFocusable = false
        val backdrop = makePetBackdrop(clickable = false) {}
        clone.alpha = 0f
        clone.x = centreX - cloneSize / 2f
        clone.y = centreY - cloneSize / 2f
        b.petTravelLayer.addView(backdrop)
        b.petTravelLayer.addView(clone)
        // Re-assert after attach: x/y are translations over a 0,0 layout.
        clone.x = centreX - cloneSize / 2f
        clone.y = centreY - cloneSize / 2f
        petTravelClone = clone
        petTravelPet = pet
        petTravelBackdrop = backdrop
        petTravelAvatar = null
        petTravelRunning = false
        // The reply-side pet this clone will land on must not
        // appear beside the clone when its turn binds.
        petTravelRetries = 0
        petTravelRetryScheduled = false
        // Aligned single-frame swap (identical task/framing/size):
        // clone and welcome pet are never visible together.
        // Backdrop dims in smoothly behind him.
        backdrop.animate().alpha(1f).setDuration(300L).start()
        clone.alpha = 1f
        welcome.animate().cancel()
        welcome.alpha = 0f
        // Top pet stays hidden while the traveller flies to the
        // reply-side pet; it melts in only after landing (see
        // removePetTravelClone), never flashing in as a duplicate
        // beside the clone.
        b.mascotHeader.animate().cancel()
        b.mascotHeader.alpha = 0f
        // Safety: if no reply avatar ever appears, melt back to welcome
        // (or simply away, if the conversation already replaced it).
        clone.postDelayed({
            if (petTravelClone === clone && !petTravelRunning) {
                if (_binding?.scrollChatWelcome?.visibility == View.VISIBLE) {
                    _binding?.orbWelcome?.animate()?.alpha(1f)?.setDuration(300L)?.start()
                }
                backdrop.animate().alpha(0f).setDuration(300L).start()
                clone.animate().alpha(0f).setDuration(300L)
                    .withEndAction { removePetTravelClone() }.start()
            }
        }, 4000L)
    }

    private fun tryPetTravelToAvatar() {
        val b = _binding ?: return
        val clone = petTravelClone ?: return
        if (petTravelRunning) return
        // Welcome pet glides to the big REPLY-SIDE pet of the new
        // turn and lands exactly on it (original spec). The top
        // pet appears afterwards, without a duplicate flash.
        val avatar = findWelcomeTravelTarget()
        // The reply pet lives inside the assistant container, which
        // is GONE until thinking/activity/text shows: only travel
        // to a shown, laid-out, on-screen pet, retrying until then.
        if (avatar == null || clone.width <= 0) {
            // Only the scheduled chain burns the retry budget; the
            // collector also calls this on every list emission.
            if (petTravelRetries < 80 && !petTravelRetryScheduled) {
                petTravelRetries++
                petTravelRetryScheduled = true
                b.rvChatMessages.postDelayed({
                    petTravelRetryScheduled = false
                    tryPetTravelToAvatar()
                }, 50L)
            }
            return
        }
        petTravelRunning = true
        petTravelAvatar = avatar
        // Landing pet hidden under the clone until the final
        // crossfade; tagged so a rebind cannot resurrect it.
        setPetHiddenForClone(avatar, true)
        val startX = clone.x; val startY = clone.y
        val startScaleX = clone.scaleX; val startScaleY = clone.scaleY
        val lift = 24f * resources.displayMetrics.density
        val backdrop = petTravelBackdrop
        val backdropStartAlpha = backdrop?.alpha ?: 0f
        val cloneStartAlpha = clone.alpha
        clone.animate().cancel()
        backdrop?.animate()?.cancel()
        // Glide to the working task while travelling, like he
        // hurries over: immediate fade-through (full body, synced
        // to the task) instead of waiting out the wave loop.
        petTravelPet?.setTask(
            JarvisMascotView.taskFor(currentWorkMode().key, null),
            immediateTransition = true
        )
        petTravelAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900L
            interpolator = android.view.animation.PathInterpolator(0.22f, 0.9f, 0.28f, 1f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                // Recompute the landing bounds every frame: the
                // list can shift while he flies (thinking deck,
                // steps, keyboard), and the landing must still be
                // EXACTLY on the reply-side pet, centre and size.
                val bounds = petLayerBounds(avatar)
                val endScaleX = avatar.width.toFloat() / clone.width.toFloat()
                val endScaleY = avatar.height.toFloat() / clone.height.toFloat()
                val endX = bounds[0] + (avatar.width - clone.width * endScaleX) / 2f
                val endY = bounds[1] + (avatar.height - clone.height * endScaleY) / 2f
                clone.x = startX + (endX - startX) * t
                clone.y = startY + (endY - startY) * t -
                    (kotlin.math.sin(t * Math.PI).toFloat() * lift)
                clone.scaleX = startScaleX + (endScaleX - startScaleX) * t
                clone.scaleY = startScaleY + (endScaleY - startScaleY) * t
                backdrop?.alpha = backdropStartAlpha * (1f - t)
                // Sequential landing fade, never both pets at
                // once: clone fully out (0.82-0.91), only then
                // the reply pet fully in (0.91-1.0). The old
                // overlapping crossfade ghosted two characters.
                clone.alpha = when {
                    t < 0.25f -> cloneStartAlpha + (1f - cloneStartAlpha) * (t / 0.25f)
                    t > 0.82f -> 1f - ((t - 0.82f) / 0.09f).coerceIn(0f, 1f)
                    else -> 1f
                }
                avatar.alpha = if (t > 0.91f) {
                    ((t - 0.91f) / 0.09f).coerceIn(0f, 1f)
                } else 0f
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (petTravelClone === clone) removePetTravelClone()
                }
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    if (petTravelClone === clone) removePetTravelClone()
                }
            })
            start()
        }
    }

    private fun removePetTravelClone() {
        val clone = petTravelClone
        val backdrop = petTravelBackdrop
        val avatar = petTravelAvatar
        // Null the fields first: cancelling the animator re-enters here
        // through its listener, and must find nothing left to do.
        petTravelClone = null
        petTravelPet = null
        petTravelBackdrop = null
        petTravelAvatar = null
        petTravelRunning = false
        petTravelRetries = 0
        petTravelRetryScheduled = false
        petTravelAnimator?.cancel()
        petTravelAnimator = null
        clone?.animate()?.cancel()
        backdrop?.animate()?.cancel()
        (clone?.parent as? ViewGroup)?.removeView(clone)
        (backdrop?.parent as? ViewGroup)?.removeView(backdrop)
        // Landing pet fully takes over from the clone (it already
        // crossfaded in over the final stretch). If travel aborted
        // before capturing it, restore whichever reply pet the
        // hide-flag kept invisible.
        avatar?.let { setPetHiddenForClone(it, false) }
        if (avatar == null) findWelcomeTravelTarget()?.let { setPetHiddenForClone(it, false) }
        // Top pet melts in only now that the clone is gone: no
        // instant pop beside a still-visible traveller.
        _binding?.mascotHeader?.apply {
            if (!welcomeShowing && visibility == View.VISIBLE && alpha < 1f) {
                animate().cancel()
                animate().alpha(1f).setDuration(350L).start()
            }
        }
        _binding?.orbWelcome?.apply { animate().cancel(); alpha = 1f }
    }

    private fun resetWelcomePetTravel() {
        removePetTravelClone()
    }

    /**
     * Tap either pet circle (top, big reply-side, or welcome): a
     * clone travels very smoothly to the EXACT centre of the
     * window at a VERY BIG size — min(92% of width, 72% of
     * height), at least 340dp where that fits — over a dim
     * backdrop, waves "Hi!" immediately and for five seconds at
     * the centre, then glides back to its exact place. The source
     * pet is hidden (tagged, so rebinds keep it hidden) for the
     * whole trip — no duplicate — and the backdrop hides every
     * other pet meanwhile. Scrolling,
     * tapping the traveller or the backdrop sends him home early;
     * sending a message or leaving the screen cancels cleanly.
     */
    private fun startPetHiTravel(source: View) {
        val b = _binding ?: return
        if (petHiClone != null || petTravelClone != null) return
        if (source.width <= 0 || source.height <= 0 || !source.isAttachedToWindow) return
        if (!GlassMotion.animationsOn(source)) {
            (source as? JarvisMascotView)?.waveOnce()
            (source as? PetCircleView)?.waveOnce()
            return
        }
        val layer = b.petTravelLayer
        val layerWidth = if (layer.width > 0) layer.width else b.root.width
        val layerHeight = if (layer.height > 0) layer.height else b.root.height
        if (layerWidth <= 0 || layerHeight <= 0) return
        val density = resources.displayMetrics.density
        val bounds = petLayerBounds(source)
        val startSize = maxOf(source.width, source.height).toFloat()
        // VERY BIG: min(92% width, 72% height), at least
        // 340dp where that physically fits (94% width / 76% height
        // hard caps, so the "Hi!" pill below him always stays
        // inside the viewport too). The full-screen welcome pet
        // may already be bigger than that: he then simply moves
        // to the exact centre at (capped) size, never forced
        // past the caps by a grow factor.
        val desired = maxOf(
            minOf(layerWidth * 0.92f, layerHeight * 0.72f),
            340f * density
        )
        val targetPx = minOf(
            maxOf(desired, startSize),
            layerWidth * 0.94f, layerHeight * 0.76f
        ).toInt().coerceAtLeast(1)
        // Centre maths uses the exact laid-out size, not the
        // pre-rounding float, so he is dead-centre to the pixel.
        val targetSize = targetPx.toFloat()
        // Exact centre of the WINDOW (visible display frame), mapped
        // into travel-layer coordinates — not an assumed layer centre,
        // so status/nav insets can never push him off-centre.
        val frame = android.graphics.Rect()
        b.root.getWindowVisibleDisplayFrame(frame)
        val layerLoc = IntArray(2)
        layer.getLocationOnScreen(layerLoc)
        val centreX = if (frame.width() > 0) frame.centerX() - layerLoc[0].toFloat()
            else layerWidth / 2f
        val centreY = if (frame.height() > 0) frame.centerY() - layerLoc[1].toFloat()
            else layerHeight / 2f
        // Clone starts in the SOURCE pet's exact task/framing
        // (idle half-body bust, working full body, welcome wave)
        // so the aligned swap is invisible; he then fade-throughs
        // to the full-body wave while travelling to the centre.
        val sourceTask = (source as? PetCircleView)?.task
            ?: (source as? JarvisMascotView)?.task
            ?: JarvisMascotView.PetTask.WAVE
        val (clone, pet) = makePetTraveller(targetPx, sourceTask)
        pet.setOnClickListener { returnPetHiTravel() }
        val backdrop = makePetBackdrop(clickable = true) { returnPetHiTravel() }
        val label = makePetHiLabel(layerHeight, centreY, targetSize)
        // Start exactly over the tapped pet: wrapper laid out at final
        // size, scaled down so its visual bounds match the source.
        val startScale = startSize / targetSize
        clone.scaleX = startScale; clone.scaleY = startScale
        clone.alpha = 0f
        clone.x = bounds[0] + (source.width - startSize) / 2f
        clone.y = bounds[1] + (source.height - startSize) / 2f
        layer.addView(backdrop)
        layer.addView(clone)
        layer.addView(label)
        clone.x = bounds[0] + (source.width - startSize) / 2f
        clone.y = bounds[1] + (source.height - startSize) / 2f
        petHiClone = clone
        petHiPet = pet
        petHiBackdrop = backdrop
        petHiLabel = label
        petHiSource = source
        petHiTargetSize = targetSize
        petHiReturning = false
        // No duplicate: source hidden under the identical clone
        // over the same bounds, backdrop dimming everything else
        // (including the other pet). settlePop first: the tap's
        // pop spring must not resize the hidden source, or an
        // early return would crossfade to a mismatched size.
        (source as? PetCircleView)?.settlePop()
        setPetHiddenForClone(source, true)
        clone.alpha = 1f
        backdrop.animate().alpha(1f).setDuration(320L).start()
        // Now greet: smooth fade-through + framing zoom from the
        // source pose to the full-body wave, during the travel.
        pet.setTask(
            JarvisMascotView.PetTask.WAVE, immediateTransition = true
        )
        // "Hi!" shows immediately on tap, not only after arrival.
        label.animate().alpha(1f).setDuration(160L).start()
        // Exact centre of the window, computed above.
        val endX = centreX - targetSize / 2f
        val endY = centreY - targetSize / 2f
        animatePetHi(clone, endX, endY, 1f, 820L) {
            if (petHiClone !== clone || petHiReturning) return@animatePetHi
            // Say HI in the middle: wave, then happy, for five seconds.
            pet.setTask(
                JarvisMascotView.PetTask.WAVE, immediateTransition = true
            )
            label.animate().alpha(1f).setDuration(280L).start()
            val happy = Runnable {
                if (petHiClone === clone && !petHiReturning)
                    pet.setTask(
                        JarvisMascotView.PetTask.HAPPY,
                        immediateTransition = true
                    )
            }
            petHiHappy = happy
            clone.postDelayed(happy, 2600L)
            val back = Runnable { returnPetHiTravel() }
            petHiReturn = back
            clone.postDelayed(back, 5000L)
        }
    }

    /** The "Hi!" pill under the centred greeting pet. */
    private fun makePetHiLabel(
        layerHeight: Int, centreY: Float, targetSize: Float
    ): android.widget.TextView {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val accent = ChatThemeColors.accent(ctx)
        val pill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(accent)
        }
        return android.widget.TextView(ctx).apply {
            text = "Hi!"
            textSize = 22f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(ChatThemeColors.onAccent(ctx, accent))
            background = pill
            gravity = android.view.Gravity.CENTER
            setPadding(
                (22f * density).toInt(), (8f * density).toInt(),
                (22f * density).toInt(), (10f * density).toInt()
            )
            alpha = 0f
            elevation = 29f * density
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
            ).apply {
                // Pill overlapping the circle's lower rim, always on screen.
                topMargin = (centreY + targetSize / 2f - 18f * density).toInt()
                    .coerceIn(0, (layerHeight - 60f * density).toInt().coerceAtLeast(0))
            }
        }
    }

    private fun animatePetHi(
        clone: android.widget.FrameLayout, endX: Float, endY: Float,
        endScale: Float, durationMs: Long,
        onUpdate: (Float) -> Unit = {},
        // Live landing target (x, y, scale), recomputed per frame
        // on the return trip so he lands exactly home even if the
        // list moved while he was at the centre.
        targetProvider: (() -> Triple<Float, Float, Float>)? = null,
        onDone: () -> Unit
    ) {
        petHiAnimator?.cancel()
        val startX = clone.x; val startY = clone.y; val startScale = clone.scaleX
        val lift = 22f * resources.displayMetrics.density
        petHiAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = android.view.animation.PathInterpolator(0.22f, 0.9f, 0.28f, 1f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val (tx, ty, ts) = targetProvider?.invoke()
                    ?: Triple(endX, endY, endScale)
                clone.x = startX + (tx - startX) * t
                clone.y = startY + (ty - startY) * t -
                    (kotlin.math.sin(t * Math.PI).toFloat() * lift)
                val s = startScale + (ts - startScale) * t
                clone.scaleX = s; clone.scaleY = s
                onUpdate(t)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!cancelled) onDone()
                }
            })
            start()
        }
    }

    /** Glide the greeting pet back to its exact place and melt in. */
    private fun returnPetHiTravel() {
        val clone = petHiClone ?: return
        if (petHiReturning) return
        petHiReturning = true
        petHiReturn?.let { clone.removeCallbacks(it) }
        petHiReturn = null
        petHiHappy?.let { clone.removeCallbacks(it) }
        petHiHappy = null
        petHiLabel?.animate()?.alpha(0f)?.setDuration(240L)?.start()
        petHiBackdrop?.animate()?.alpha(0f)?.setDuration(640L)?.start()
        clone.animate().cancel()
        clone.alpha = 1f
        val source = petHiSource
        if (source == null || !source.isAttachedToWindow || source.width <= 0) {
            clone.animate().alpha(0f).setDuration(320L)
                .withEndAction { cleanupPetHi() }.start()
            return
        }
        // Exact home bounds, recomputed every frame (the list may
        // still be moving); source stays hidden until the final
        // sequential fade, then takes over at exactly its bounds.
        (source as? PetCircleView)?.settlePop()
        // Melt back into the source pet's current task/framing
        // (e.g. idle half-body bust) during the return glide, so
        // the landing swap matches size, pose family and framing.
        val homeTask = (source as? PetCircleView)?.task
            ?: (source as? JarvisMascotView)?.task
        if (homeTask != null) {
            petHiPet?.setTask(homeTask, immediateTransition = true)
        }
        fun home(): Triple<Float, Float, Float> {
            val bounds = petLayerBounds(source)
            val size = maxOf(source.width, source.height).toFloat()
            return Triple(
                bounds[0] + (source.width - size) / 2f,
                bounds[1] + (source.height - size) / 2f,
                size / petHiTargetSize.coerceAtLeast(1f)
            )
        }
        val (endX, endY, endScale) = home()
        animatePetHi(clone, endX, endY, endScale, 720L, onUpdate = { t ->
            // Sequential, never both visible: clone out first,
            // then the source pet in (old overlapping crossfade
            // ghosted a second character at landing).
            clone.alpha = if (t > 0.80f) {
                1f - ((t - 0.80f) / 0.10f).coerceIn(0f, 1f)
            } else 1f
            source.alpha = if (t > 0.90f) {
                ((t - 0.90f) / 0.10f).coerceIn(0f, 1f)
            } else 0f
        }, targetProvider = { home() }) {
            cleanupPetHi()
        }
    }

    private fun cleanupPetHi() {
        val clone = petHiClone
        val backdrop = petHiBackdrop
        val label = petHiLabel
        val source = petHiSource
        // Null the fields first so animator-cancel callbacks find the
        // greeting already gone and cannot re-enter or reschedule it.
        petHiClone = null
        petHiPet = null
        petHiBackdrop = null
        petHiLabel = null
        petHiSource = null
        petHiReturn = null
        petHiHappy = null
        petHiReturning = false
        petHiAnimator?.cancel()
        petHiAnimator = null
        clone?.let {
            it.animate().cancel()
            (it.parent as? ViewGroup)?.removeView(it)
        }
        backdrop?.animate()?.cancel()
        (backdrop?.parent as? ViewGroup)?.removeView(backdrop)
        label?.animate()?.cancel()
        (label?.parent as? ViewGroup)?.removeView(label)
        source?.let { setPetHiddenForClone(it, false) }
    }

    private fun cancelPetHiTravel() {
        if (petHiClone == null) return
        cleanupPetHi()
    }

    /** A card answer (option, approval, "credentials saved") goes out as a normal message; the typed draft is kept. */
    private fun sendCardReply(message: String): Boolean {
        val b = _binding ?: return false
        if (providerEngine.isBusy) {
            Toast.makeText(requireContext(), "Jarvis is still answering. Tap again in a moment.", Toast.LENGTH_SHORT).show()
            return false
        }
        val draft = b.etMessageInput.text?.toString().orEmpty()
        b.etMessageInput.setText(message)
        sendMessage()
        if (draft.isNotBlank() && b.etMessageInput.text.isNullOrBlank()) {
            b.etMessageInput.setText(draft)
            b.etMessageInput.setSelection(draft.length)
        }
        return true
    }

    private fun sendMessage() {
        val text = binding.etMessageInput.text?.toString()?.trim().orEmpty()
        // Deterministic local chatbox call intent (Section I): never sent to phone dialer or LLM mood.
        if (selectedDocument == null && text.isNotBlank()) {
            val callActive = com.jarvis.assistant.audio.wake.MicOwnershipCoordinator.isChatboxCallActive()
            when (com.jarvis.assistant.ui.call.ChatCallIntent.parse(text, isCallCurrentlyActive = callActive)) {
                com.jarvis.assistant.ui.call.ChatCallIntent.Action.START_AUDIO_CALL -> {
                    binding.etMessageInput.text?.clear()
                    com.jarvis.assistant.ui.call.LiveVoiceCallActivity.launch(requireContext())
                    return
                }
                com.jarvis.assistant.ui.call.ChatCallIntent.Action.START_VIDEO_CALL -> {
                    binding.etMessageInput.text?.clear()
                    com.jarvis.assistant.ui.call.LiveVoiceCallActivity.launchVideo(requireContext())
                    return
                }
                com.jarvis.assistant.ui.call.ChatCallIntent.Action.END_CALL -> {
                    binding.etMessageInput.text?.clear()
                    JarvisConversationService.endLiveCall(requireContext())
                    return
                }
                com.jarvis.assistant.ui.call.ChatCallIntent.Action.NONE -> Unit
            }
        }
        // A message typed mid-task steers that task instead of starting a new turn.
        if (selectedDocument == null && !text.startsWith("/") && providerEngine.steer(text)) {
            binding.etMessageInput.text?.clear()
            context?.getSharedPreferences("jarvis_chat_draft", Context.MODE_PRIVATE)?.edit()?.remove("active_draft")?.apply()
            agentDock?.addSteer(text)
            refreshComposerRing()
            return
        }
        // Instant local pet-colour command (no LLM wait); syncs with Settings.
        if (selectedDocument == null) {
            val petReply = PetAnimationManager.tryHandleCommand(requireContext(), text)
            if (petReply != null) {
                binding.etMessageInput.text?.clear()
                context?.getSharedPreferences("jarvis_chat_draft", Context.MODE_PRIVATE)?.edit()?.remove("active_draft")?.apply()
                JarvisApp.instance.chatRepository.addCompletedTurn(userText = text, jarvisText = petReply)
                binding.mascotHeader.refreshTheme()
                binding.orbWelcome.refreshTheme()
                Toast.makeText(requireContext(), petReply, Toast.LENGTH_SHORT).show()
                return
            }
        }
        if (selectedDocument == null && DancePlayerDialog.isDanceRequest(text) && !PetAnimationManager.shouldBlockCelebration(text)) {
            binding.etMessageInput.text?.clear()
            DancePlayerDialog.show(requireContext(), text)
            return
        }
        stickToBottom = true
        val willSendToProvider = text.isNotBlank() || selectedDocument != null
        if (willSendToProvider) cancelPetHiTravel()
        if (willSendToProvider) {
            pulseAuroraOnSend()
            beginWelcomePetTravel()
        }
        if (tryFindShortcut(text)) return
        if (tryImageShortcut(text)) return
        if (selectedDocument == null && text.isNotBlank() &&
            com.jarvis.assistant.provider.PromptEngineer.isExplicitRequest(text)
        ) {
            if (!providerEngine.isBusy && fileAnalysisJob == null) {
                val out = providerEngine.launchPromptEngineer(text, isImageIntent = false)
                if (out is SendOutcome.Started) {
                    binding.etMessageInput.text?.clear()
                    return
                }
            }
        }
        if (text.isNotBlank() && PUBLIC_LINK_ASK.containsMatchIn(text)) {
            val appCtx = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try { com.jarvis.assistant.tools.ToolRuntime.get(appCtx).tunnels?.prepareLikely() } catch (_: Throwable) { }
            }
        }
        if (text.isNotBlank()) {
            // MindFresh decides on-device whether this is about games; anything else falls through untouched.
            val gameReply = com.jarvis.assistant.mindfresh.play.ui.MindFreshChatBridge.handle(requireContext(), text)
            if (gameReply != null) {
                binding.etMessageInput.text?.clear()
                JarvisApp.instance.chatRepository.addCompletedTurn(text, gameReply)
                return
            }
        }
        if (text.isNotBlank() && com.jarvis.assistant.udn.UdnVoiceRouter.matches(requireContext().applicationContext, text)) {
            binding.etMessageInput.text?.clear()
            val appCtx = requireContext().applicationContext
            kotlinx.coroutines.GlobalScope.launch {
                val reply = try {
                    com.jarvis.assistant.udn.UdnVoiceRouter.handle(appCtx, text)
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    "I couldn't complete that device command."
                }
                JarvisApp.instance.chatRepository.addTurn(text, reply)
            }
            return
        }
        if (text.isNotBlank() && JarvisApp.instance.chatRepository.latestPendingEmailAction() != null) {
            val confirm = com.jarvis.assistant.gmail.EmailActionCoordinator.isVoiceConfirmationUtterance(text)
            val draft = com.jarvis.assistant.gmail.EmailActionCoordinator.isVoiceDraftUtterance(text)
            val cancel = com.jarvis.assistant.gmail.EmailActionCoordinator.isVoiceCancelEmailUtterance(text)
            if (confirm || draft || cancel) {
                binding.etMessageInput.text?.clear()
                val appCtx = requireContext().applicationContext
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val coord = com.jarvis.assistant.gmail.EmailActionCoordinator(appCtx)
                    val res = when {
                        confirm -> coord.confirmLatestPendingByVoice()
                        draft -> coord.saveLatestPendingAsDraftByVoice()
                        else -> coord.cancelLatestPendingByVoice()
                    }
                    val msg = when (res) {
                        is com.jarvis.assistant.gmail.EmailActionCoordinator.CardActionResult.Success ->
                            res.message + res.action.threadUrl.takeIf { it.isNotBlank() }?.let { "\n[Open Thread]($it)" }.orEmpty()
                        is com.jarvis.assistant.gmail.EmailActionCoordinator.CardActionResult.Failed ->
                            res.message
                    }
                    JarvisApp.instance.chatRepository.addCompletedTurn(text, msg)
                }
                return
            }
        }
        if (selectedDocument == null && text.isNotBlank() && openCodingOnStudyBoard(text)) return
        sendViaProvider(text)
    }

    /**
     * A coding request is taught on the Study Board whiteboard: code is written step by step, explained aloud in the student's
     * language, then followed by lesson-specific questions. The original request stays in the chat history. Asking for a
     * text-only answer (or any non-coding request) keeps the normal Chatbox behaviour.
     */
    private fun openCodingOnStudyBoard(text: String): Boolean {
        if (!com.jarvis.assistant.study.coding.CodingIntentDetector.isLiveCoding(text)) return false
        binding.etMessageInput.text?.clear()
        val reply = "Opening the Study Board to teach this step by step. Say \"text only\" in a request if you would rather get a written answer."
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            JarvisApp.instance.chatRepository.addCompletedTurn(text, reply)
        }
        startActivity(
            android.content.Intent(requireContext(), com.jarvis.assistant.ui.studyboard.StudyBoardActivity::class.java)
                .putExtra(com.jarvis.assistant.ui.studyboard.StudyBoardActivity.EXTRA_QUESTION, text)
                .putExtra(com.jarvis.assistant.ui.studyboard.StudyBoardActivity.EXTRA_MODE, "new")
        )
        return true
    }

    private var pendingScrollTurnId: String? = null

    fun scrollToTurnId(turnId: String) {
        val clean = turnId.trim()
        if (clean.isEmpty()) return
        pendingScrollTurnId = clean
        val rv = _binding?.rvChatMessages ?: return
        rv.post {
            val list = chatAdapter.currentList
            val idx = list.indexOfFirst { it.id == clean }
            if (idx >= 0) {
                stickToBottom = idx == list.lastIndex
                rv.scrollToPosition(idx)
                pendingScrollTurnId = null
            }
        }
    }

    private fun setPrompt(prompt: String) {
        val current = binding.etMessageInput.text?.toString().orEmpty()
        if (current.isNotBlank() && current.trim() != prompt.trim()) {
            // #12: Never silently overwrite an existing draft!
            MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_Jarvis_MaterialDialog)
                .setTitle(R.string.chat_draft_title)
                .setMessage(R.string.chat_draft_message)
                .setPositiveButton(R.string.chat_draft_append) { _, _ ->
                    if (_binding == null) return@setPositiveButton
                    val merged = "$current\n\n$prompt"
                    binding.etMessageInput.setText(merged)
                    binding.etMessageInput.setSelection(merged.length)
                    binding.etMessageInput.requestFocus()
                }
                .setNeutralButton(R.string.chat_draft_replace) { _, _ ->
                    if (_binding == null) return@setNeutralButton
                    binding.etMessageInput.setText(prompt)
                    binding.etMessageInput.setSelection(prompt.length)
                    binding.etMessageInput.requestFocus()
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        binding.etMessageInput.setText(prompt)
        binding.etMessageInput.setSelection(prompt.length)
        binding.etMessageInput.requestFocus()
        val keyboard = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        keyboard.showSoftInput(binding.etMessageInput, InputMethodManager.SHOW_IMPLICIT)
    }

    /** Premium composer ring: bright while typing or a document is attached. */
    private fun refreshComposerRing() {
        val b = _binding ?: return
        val hasContent = !b.etMessageInput.text.isNullOrBlank() || selectedDocument != null
        val busy = providerEngine.isBusy
        // #5: Busy me sirf Stop dikhe. #11: Idle me Send hamesha dikhe (khaali par dim, zero layout shift).
        if (busy) {
            popIn(b.btnStopChat)
            b.btnStopChat.visibility = View.VISIBLE
            val canSendSteer = hasContent && selectedDocument == null && !b.etMessageInput.text.isNullOrBlank()
            b.btnSendMessage.visibility = if (canSendSteer) View.VISIBLE else View.GONE
            b.btnSendMessage.alpha = 1f
            b.btnSendMessage.isEnabled = canSendSteer
            b.btnVoiceInput.visibility = View.GONE
        } else {
            b.btnStopChat.visibility = View.GONE
            b.btnVoiceInput.visibility = View.VISIBLE
            popIn(b.btnSendMessage)
            b.btnSendMessage.visibility = View.VISIBLE
            b.btnSendMessage.alpha = if (hasContent) 1f else 0.45f
            b.btnSendMessage.isEnabled = hasContent
        }
        applyMuseComposerSurface()
    }

    /** Google Antigravity composer card: crisp 24dp rounded surface with hairline rim that glows subtly on focus or active text. */
    private fun applyMuseComposerSurface(force: Boolean = false) {
        val b = _binding ?: return
        val ctx = context ?: return
        val active = b.etMessageInput.hasFocus() || !b.etMessageInput.text.isNullOrBlank() || selectedDocument != null
        val signature = "${ChatThemeColors.signature()}|$active"
        if (!force && b.cardInputContainer.getTag(R.id.cardInputContainer) == signature) return
        b.cardInputContainer.setTag(R.id.cardInputContainer, signature)
        val isLight = ChatThemeColors.isLight(ctx)
        val fill = ColorUtils.blendARGB(
            ChatThemeColors.textPrimary(ctx),
            ChatThemeColors.opaqueThemeBase(ctx),
            if (isLight) 0.96f else 0.91f
        )
        val border = if (active) {
            ColorUtils.setAlphaComponent(ChatThemeColors.accent(ctx), if (isLight) 168 else 185)
        } else {
            ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(ctx), if (isLight) 155 else 135)
        }
        b.cardInputContainer.background = ChatThemeColors.cardDrawable(
            ctx,
            fill,
            border,
            24f,
            if (active) 1.35f else 1f
        )
        b.cardInputContainer.elevation = (if (active) 6f else 2f) * resources.displayMetrics.density
    }

    private fun updateAttachmentPreview() {
        val b = _binding ?: return
        refreshComposerRing()
        val document = selectedDocument
        if (document == null) {
            b.layoutAttachmentPreview.visibility = View.GONE
            b.tvAttachmentName.text = ""
        } else {
            b.layoutAttachmentPreview.visibility = View.VISIBLE
            b.tvAttachmentName.text = document.name
            b.layoutAttachmentPreview.setBackgroundResource(R.drawable.deck_attachment_row)
            b.tvAttachmentName.setTextColor(ChatThemeColors.textPrimary(b.root.context))
        }
    }

    private fun openVideoVoiceRecorder() {
        val ctx = context ?: return
        ChatVoiceAttachmentRecorder.show(
            context = ctx,
            onNeedMicPermission = { recordVideoVoicePermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
            onRecorded = { picked ->
                selectedDocument = picked
                com.jarvis.assistant.video.VideoMediaSession.noteAttachment(picked.savedPath, picked.mimeType)
                if (_binding != null) {
                    binding.etMessageInput.hint = "Write your video script (or leave empty to auto-transcribe)…"
                    updateAttachmentPreview()
                    Toast.makeText(ctx, "Voice attached: ${picked.name}", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    private suspend fun tryHandleOfflineVideoRequest(
        rawPrompt: String,
        document: DocumentAnalysisClient.SelectedDocument?,
        displayLabel: String
    ): Boolean {
        val lower = rawPrompt.lowercase(java.util.Locale.ROOT)
        val hasAudioAttachment = document?.let {
            com.jarvis.assistant.video.VideoMediaSession.isAudioAttachment(it.savedPath, it.mimeType)
        } == true
        val looksLikeVideo = com.jarvis.assistant.video.VideoCommandParser.isVideoCommand(rawPrompt) ||
            lower.contains("video") || lower.contains("reel") || lower.contains("typography")
        if (!looksLikeVideo && !hasAudioAttachment) return false

        val params = com.jarvis.assistant.video.VideoCommandParser.parse(rawPrompt, document?.savedPath, document?.mimeType)
        setChatStatus("✦ Creating video... 5%", ChatStatusTone.ACTIVE)
        val outcome = withContext(Dispatchers.IO) {
            com.jarvis.assistant.video.VideoRenderPipeline.execute(
                context = requireContext().applicationContext,
                params = params,
                onProgress = { _, message ->
                    activity?.runOnUiThread {
                        if (_binding != null) setChatStatus("✦ $message", ChatStatusTone.ACTIVE)
                    }
                }
            )
        }
        val appCtx = requireContext().applicationContext
        when (outcome) {
            is com.jarvis.assistant.video.VideoRenderPipeline.Outcome.Success -> {
                com.jarvis.assistant.gmail.EmailActionCoordinator.stageFileForCurrentTurn(outcome.mp4File)
                val replyText = buildString {
                    if (!outcome.voiceNotice.isNullOrBlank()) appendLine(outcome.voiceNotice)
                    append("Created **${outcome.templateId.displayName}** video (${outcome.paletteName}).")
                    if (outcome.galleryLocation != null) append(" Saved to Gallery (${outcome.galleryLocation}).")
                    else if (outcome.galleryWarning != null) append(" ${outcome.galleryWarning}")
                }.trim()
                withContext(Dispatchers.IO) {
                    com.jarvis.assistant.gmail.EmailActionCoordinator(appCtx).flushStagedToChatTurn(
                        turnId = null,
                        fallbackUserLabel = displayLabel.ifBlank { "Offline video request" },
                        fallbackResponseText = replyText
                    )
                }
            }
            is com.jarvis.assistant.video.VideoRenderPipeline.Outcome.Failed -> {
                JarvisApp.instance.chatRepository.addTurn(
                    displayLabel.ifBlank { "Offline video request" },
                    outcome.userMessage
                )
            }
        }
        return true
    }

    /**
     * On welcome the full-screen hero pet is the only pet, so the top
     * medallion hides and its row shrinks to just the nav/plus
     * keys at the very top. Once a conversation exists BOTH pets
     * are present: the big top pet centred with the written steps
     * below him, and the big reply-side pet beside the answer.
     * On first send the welcome pet travels to the reply-side
     * pet and lands exactly on it; the top pet stays hidden
     * during that travel and melts in only after landing, so no
     * clone ever duplicates a pet already on screen.
     */
    private fun setWelcomeHeader(showWelcome: Boolean) {
        if (welcomeShowing == showWelcome && _binding?.mascotHeader?.visibility ==
            (if (showWelcome) View.INVISIBLE else View.VISIBLE)
        ) return
        welcomeShowing = showWelcome
        val b = _binding ?: return
        val d = resources.displayMetrics.density
        val row = b.layoutChatHeaderRow
        val targetRowPx = if (showWelcome) (68f * d).toInt()
            else resources.getDimensionPixelSize(R.dimen.pet_header_row)
        val lp = row.layoutParams
        if (lp != null && lp.height != targetRowPx) {
            lp.height = targetRowPx
            row.layoutParams = lp
        }
        b.mascotHeader.animate().cancel()
        if (showWelcome) {
            b.mascotHeader.visibility = View.INVISIBLE
            b.mascotHeader.alpha = 0f
        } else {
            b.mascotHeader.visibility = View.VISIBLE
            if (petTravelClone != null) {
                b.mascotHeader.alpha = 0f
            } else {
                b.mascotHeader.alpha = 0f
                b.mascotHeader.animate().alpha(1f).setDuration(420L).start()
            }
        }
    }

    private fun observeChatTurns() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                ChatTokenLedger.state.sample(150L).collect {
                    if (_binding != null) updateTokenUsage(chatAdapter.currentList)
                }
            }
        }
        // MCP servers connect in the background; refresh the Ask pill the moment one answers or fails.
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                com.jarvis.assistant.tools.mcp.McpState.flow.collect {
                    if (_binding != null) updateAskPill()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var lastPendingTurnId: String? = null
                viewModel.chatTurns.sample(50L).collect { turns ->
                    var finishedTurnId: String? = null
                    if (_binding != null) {
                        updateTokenUsage(turns)
                        val showWelcome = turns.isEmpty()
                        binding.scrollChatWelcome.visibility = if (showWelcome) View.VISIBLE else View.GONE
                        binding.layoutChatWelcome.visibility = if (showWelcome) View.VISIBLE else View.GONE
                        setWelcomeHeader(showWelcome)
                        // Never kill a first-send traveller that is still waiting for
                        // its reply avatar: empty-turn emissions race the send.
                        if (showWelcome && petTravelClone == null) resetWelcomePetTravel()
                        val pending = providerEngine.isBusy || (turns.isNotEmpty() && turns.last().jarvisResponse.isBlank())
                        if (!pending) {
                            refreshComposerRing()
                            binding.auroraFog.setWorking(false)
                            binding.mascotHeader.setExcited(false)
                        }
                        if (!pending && fileAnalysisJob == null && selectedDocument == null) {
                            setStopButtonVisible(false)
                            setSendEnabled(true)
                            setChatStatus("● READY", ChatStatusTone.READY)

                            val latestTurn = turns.lastOrNull()
                            if (lastPendingTurnId != null) {
                                finishedTurnId = lastPendingTurnId
                                lastPendingTurnId = null
                                // Genuine reply landed: fog calms, fox talks.
                                binding.auroraFog.setWorking(false)
                                binding.mascotHeader.setExcited(false)
                                if (latestTurn != null && latestTurn.jarvisResponse.isNotBlank()) {
                                    binding.mascotHeader.setTalking(true)
                                    binding.mascotHeader.removeCallbacks(stopTalkingRunnable)
                                    binding.mascotHeader.postDelayed(stopTalkingRunnable, 2800)
                                }
                            }
                            if (latestTurn != null && latestTurn.id != lastAutoSpokenTurnId && latestTurn.jarvisResponse.isNotBlank()) {
                                if (lastMessageOriginatedFromVoice || autoVoiceReplyEnabled) {
                                    lastAutoSpokenTurnId = latestTurn.id
                                    lastMessageOriginatedFromVoice = false
                                    JarvisVoiceController.speakTurnResponse(
                                        requireContext(),
                                        latestTurn.id,
                                        latestTurn.userTranscript,
                                        latestTurn.jarvisResponse
                                    )
                                }
                            }
                        } else if (pending) {
                            lastPendingTurnId = turns.lastOrNull()?.id
                            binding.auroraFog.setWorking(true)
                            refreshComposerRing()
                            binding.mascotHeader.setTask(
                                JarvisMascotView.taskFor(currentWorkMode().key, null)
                            )
                            setStopButtonVisible(true)
                            setSendEnabled(false)
                            setChatStatus("● THINKING", ChatStatusTone.ACTIVE)
                        }
                    }
                    val workTurns = turns.filter { turn ->
                        turn.userTranscript != "(Audio query)" && turn.jarvisResponse != "(Audio response)"
                    }
                    val settleId = finishedTurnId
                    chatAdapter.submitList(workTurns) {
                        if (_binding != null && settleId != null) {
                            chatAdapter.finishStreaming(settleId)
                        }
                        if (workTurns.isNotEmpty() && _binding != null) {
                            val scrollTarget = pendingScrollTurnId
                            val targetIdx = if (!scrollTarget.isNullOrBlank()) {
                                workTurns.indexOfFirst { it.id == scrollTarget }
                            } else -1
                            if (targetIdx >= 0) {
                                pendingScrollTurnId = null
                                stickToBottom = targetIdx == workTurns.lastIndex
                                binding.rvChatMessages.scrollToPosition(targetIdx)
                            } else if (!riseSentTurn(workTurns.last().id) && android.os.SystemClock.uptimeMillis() >= risingUntil) {
                                val lm = binding.rvChatMessages.layoutManager as? LinearLayoutManager
                                if (lm != null) {
                                    val lastVisible = lm.findLastVisibleItemPosition()
                                    if (stickToBottom || lastVisible < 0) {
                                        binding.rvChatMessages.scrollToPosition(workTurns.size - 1)
                                    }
                                }
                            }
                            binding.rvChatMessages.post { updateJumpButton(); tryPetTravelToAvatar() }
                        }
                    }
                }
            }
        }
    }

    private fun refreshThemeAppearance() {
        val b = _binding ?: return
        val ctx = context ?: return
        ThemeManager.applyChatCanvasBackground(b.root)
        b.composerAuraRing.refreshTheme()
        b.layoutChatHeader.background = null
        // No painted fade strip: FadingTopRecyclerView / FadingTopNestedScrollView
        // dissolve the scrolling content's own alpha at the top, so the fog and
        // theme background show through with no band in either theme.
        b.auroraFog.refreshColors()
        val starterColor = ChatThemeColors.textPrimary(ctx)
        b.chipSuggestionExplain.setTextColor(starterColor)
        b.chipSuggestionWrite.setTextColor(starterColor)
        b.chipSuggestionAnalyze.setTextColor(starterColor)
        styleWelcomeStarterIcons()
        b.workModeSwitcher.refreshTheme()
        applyWorkMode(currentWorkMode(), animate = false)
        applyPlainLookIfGlassOff()
        styleComposerActionButtons()
        applyMuseComposerSurface(force = true)
        styleJumpButton()
        updateSpeakerButtonVisual()
        refreshProviderLabel()
        updateAutoApproveHeaderStatus()
        updateTokenUsage(chatAdapter.currentList)
        updateAttachmentPreview()
        setChatStatus(b.tvChatStatus.text.toString(), currentStatusTone)
        b.btnChatOptionsToggle.imageTintList = ColorStateList.valueOf(
            if (chatOptionsExpanded) ChatThemeColors.textPrimary(ctx) else ChatThemeColors.textSecondary(ctx)
        )
        b.btnChatOptionsToggle.rotation = if (chatOptionsExpanded) 180f else 0f
        b.btnChatOptionsToggle.alpha = if (chatOptionsExpanded) 1f else 0.72f
        b.layoutChatOptionsPanel.visibility = if (chatOptionsExpanded) View.VISIBLE else View.GONE
        b.viewChatOptionsScrim.visibility = if (chatOptionsExpanded) View.VISIBLE else View.GONE
        b.layoutChatOptionsPanel.alpha = 1f
        b.layoutChatOptionsPanel.translationY = 0f
        b.layoutChatOptionsPanel.scaleX = 1f
        b.layoutChatOptionsPanel.scaleY = 1f
        b.viewChatOptionsScrim.alpha = 1f
        styleOptionsCard()
        if (chatOptionsExpanded) buildModelChips()
        updateAskPill()
        chatAdapter.refreshTheme()
    }

    /** Keeps the Ask pill honest: the agent it shows is the one actually selected, and the stat line is what is really callable. */
    private fun updateAskPill() {
        val b = _binding ?: return
        val ctx = context ?: return
        com.jarvis.assistant.ui.chat.capability.CapabilityCatalog.remember(ctx)
        val snap = com.jarvis.assistant.ui.chat.capability.CapabilityCatalog.snapshot(ctx)
        val active = snap.agents.firstOrNull { it.id == snap.activeAgentId } ?: snap.agents.firstOrNull()
        b.tvAskPillAgent.text = active?.label ?: "JARVIS Core"
        b.tvAskPillStat.text = com.jarvis.assistant.ui.chat.capability.CapabilityCatalog.summary(ctx)
        b.tvAskPillDot.setTextColor(ChatThemeColors.accent(ctx))
    }

    override fun onResume() {
        super.onResume()
        context?.applicationContext?.let {
            com.jarvis.assistant.notifications.JarvisNotificationHub.onChatVisibleChanged(it, !isHidden)
        }
        refreshThemeAppearance()
        maybeAskPetName()
    }

    override fun onPause() {
        context?.applicationContext?.let {
            com.jarvis.assistant.notifications.JarvisNotificationHub.onChatVisibleChanged(it, false)
        }
        super.onPause()
    }

    private fun updateAutoApproveHeaderStatus() {
        val b = _binding ?: return
        val ctx = context ?: return
        val auto = com.jarvis.assistant.tools.PermissionPreferences.isAutoApproveAll(ctx)
        if (auto) {
            b.tvChatSubtitle.text = "Autonomous Workspace · ⚡ Auto-Approve Active"
            b.tvChatSubtitle.setTextColor(ChatThemeColors.accent(ctx))
        } else {
            b.tvChatSubtitle.text = "Your intelligent workspace · Ready"
            b.tvChatSubtitle.setTextColor(ChatThemeColors.textSecondary(ctx))
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        context?.applicationContext?.let {
            com.jarvis.assistant.notifications.JarvisNotificationHub.onChatVisibleChanged(it, !hidden && isResumed)
        }
        if (!hidden && _binding != null) {
            binding.root.visibility = View.VISIBLE
            // Restyling is heavy: let the tab and dock finish moving first.
            binding.root.postDelayed({ if (_binding != null && !isHidden) refreshThemeAppearance() }, 430L)
        } else if (hidden && _binding != null) {
            binding.root.visibility = View.GONE
        }
    }

    private fun updateTokenUsage(turns: List<com.jarvis.assistant.data.model.ChatTurn>) {
        val b = _binding ?: return
        val ctx = context ?: return
        ChatTokenLedger.refresh()
        val snapshot = ChatTokenLedger.state.value
        var totalTokens = snapshot.total
        var approximate = snapshot.approximate
        if (totalTokens == 0) {
            var estimated = 0
            for (turn in turns) {
                estimated += TokenEstimator.estimate(turn.userTranscript)
                estimated += TokenEstimator.estimate(turn.jarvisResponse)
            }
            if (estimated > 0) {
                totalTokens = estimated
                approximate = true
            }
        }
        totalUsedTokens = totalTokens
        // D119: Respect device/user default locale for token counts instead of forcing US format.
        val locale = java.util.Locale.getDefault()
        val number = if (totalTokens < 10_000_000) {
            java.text.NumberFormat.getIntegerInstance(locale).format(totalTokens.toLong())
        } else {
            "${"%.1f".format(locale, totalTokens / 1_000_000.0)}M"
        }
        val display = "${if (approximate) "≈" else ""}$number tokens"
        b.tvChatTokens.text = display
        val accent = ChatThemeColors.accent(ctx)
        b.tvChatTokens.setTextColor(accent)
        b.tvHardwareTelemetry.setTextColor(accent)
    }

    private fun checkVoicePermissionAndStart() {
        val granted = ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startVoiceRecognition()
        } else {
            voicePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private val MAX_AUTO_RESUMES = 5
    /**
     * Tap = the pet says Hi (both themes). A quick second tap = Flip, a third = a dance with sound.
     */
    private fun onPetTap(source: View) {
        val now = android.os.SystemClock.uptimeMillis()
        petTapCount = if (now - lastPetTapAt <= 1500L) petTapCount + 1 else 1
        lastPetTapAt = now
        when {
            petTapCount >= 3 -> {
                petTapCount = 0
                DancePlayerDialog.show(requireContext(), null)
            }
            // Quick second tap: Flip (white clip in light theme, black clip in dark theme).
            petTapCount == 2 -> {
                (source as? PetCircleView)?.flipOnce()
                (source as? JarvisMascotView)?.flipOnce()
            }
            else -> startPetHiTravel(source)
        }
    }

    private var petTapCount = 0
    private var lastPetTapAt = 0L

    private val PUBLIC_LINK_ASK = Regex("(?i)(\\b(public|shareable|sharable)\\b.{0,40}\\b(link|url)\\b)|(\\b(port.?forward|tunnel|expose)\\b)|(\\b(link|url)\\b.{0,30}\\b(share|anyone|public)\\b)")
    private var wakePausedForMic = false
    private var lastPartialText = ""
    private var voiceFinishing = false
    private var voicePolishing = false
    private var voiceEmptyRounds = 0
    private var voiceFailures = 0
    private var voiceRecognizerAttempt = 0
    private var voiceFinalizeRunnable: Runnable? = null
    private val voiceHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun startVoiceRecognition() {
        if (_binding == null || voicePolishing) return
        val system = com.jarvis.assistant.util.SpeechRecognizerFactory.available(requireContext())
        if (!system && !com.jarvis.assistant.audio.InAppDictation.canTranscribe(requireContext())) {
            Toast.makeText(requireContext(), "Voice typing needs a Gemini or Groq key, the offline voice model, or the Google app.", Toast.LENGTH_LONG).show()
            return
        }
        val app = requireContext().applicationContext
        com.jarvis.assistant.util.MicTrail.clear(app)
        com.jarvis.assistant.util.MicTrail.mark(app, "mic-tapped")
        resetVoiceState()
        showVoiceListeningUi()
        com.jarvis.assistant.util.MicTrail.mark(app, "taking-mic")
        // Always-on listening holds the microphone; without this the recogniser only hears silence.
        val tookMic = JarvisConversationService.setChatDictationActive(true)
        if (tookMic) {
            binding.root.postDelayed({ if (_binding != null && isVoiceListening) beginDictation() }, 450L)
        } else {
            beginDictation()
        }
    }

    private var inAppDictation: com.jarvis.assistant.audio.InAppDictation? = null

    /** Jarvis's own microphone first; the phone's speech service only when we cannot write the words ourselves. */
    private fun beginDictation() {
        if (_binding == null || !isVoiceListening || inAppDictation != null) return
        val ctx = requireContext()
        if (!com.jarvis.assistant.audio.InAppDictation.canTranscribe(ctx)) {
            beginRecognizer()
            return
        }
        val hasLivePartial = com.jarvis.assistant.audio.InAppDictation.hasOfflinePartial(ctx)
        if (!hasLivePartial) {
            binding.tvVoiceTranscript.text = "Recording… keep speaking, I will write it when you stop"
        }
        val session = com.jarvis.assistant.audio.InAppDictation(ctx.applicationContext,
            object : com.jarvis.assistant.audio.InAppDictation.Listener {
                override fun onLevel(db: Float) {
                    _binding?.voiceAurora?.updateRms(db)
                }

                override fun onPartial(text: String) {
                    if (voicePolishing) return
                    lastPartialText = text
                    showVoiceText(text)
                }

                override fun onEndOfSpeech() {
                    if (isVoiceListening) finishDictation()
                }

                override fun onFailed(message: String) {
                    if (_binding == null) return
                    Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
                    cancelVoiceRecognition()
                }
            })
        inAppDictation = session
        session.start()
    }

    private fun finishInAppDictation(session: com.jarvis.assistant.audio.InAppDictation, tappedSend: Boolean) {
        voicePolishing = true
        binding.tvVoiceTranscript.text = "Writing what you said…"
        binding.voiceAurora.setPolishing()
        val app = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val heard = kotlinx.coroutines.withContext(Dispatchers.IO) { session.finish(tappedSend) }
            // Cancelled, or replaced, while we were writing.
            if (inAppDictation !== session) return@launch
            releaseDictationMic()
            // Put down exactly what was said: a rewrite pass could change words or translate them.
            val polished = heard.trim()
            if (inAppDictation !== session) return@launch
            inAppDictation = null
            voicePolishing = false
            if (_binding == null) return@launch
            hideVoiceListening()
            resetVoiceState()
            if (polished.isBlank()) {
                val why = session.lastError
                Toast.makeText(
                    app,
                    if (why != null) "Couldn't write it: $why" else "I couldn't catch that. Tap the mic and try again.",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                // #1 & #34: Put dictated text into the composer (append to existing draft!) — NEVER auto-send without user review.
                val existing = binding.etMessageInput.text?.toString().orEmpty()
                val merged = if (existing.isBlank()) polished else "${existing.trimEnd()} $polished"
                binding.etMessageInput.setText(merged)
                binding.etMessageInput.setSelection(merged.length)
                binding.etMessageInput.requestFocus()
                refreshComposerRing()
                Toast.makeText(app, "Text ready hai — edit karke Send dabao.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun resetVoiceState() {
        voiceCommitted.setLength(0)
        lastPartialText = ""
        voiceFinishing = false
        voiceEmptyRounds = 0
        voiceFailures = 0
        voiceRecognizerAttempt = 0
    }

    private val voiceCommitted = StringBuilder()

    private fun cancelVoiceFinalize() {
        voiceFinalizeRunnable?.let { voiceHandler.removeCallbacks(it) }
        voiceFinalizeRunnable = null
    }

    private fun scheduleVoiceFinalize(delayMs: Long) {
        cancelVoiceFinalize()
        val r = Runnable { if (_binding != null && isVoiceListening) finishDictation() }
        voiceFinalizeRunnable = r
        voiceHandler.postDelayed(r, delayMs)
    }

    private fun restartRecognizer(delayMs: Long) {
        voiceHandler.postDelayed({
            if (_binding != null && isVoiceListening && !voiceFinishing && !voicePolishing) beginRecognizer()
        }, delayMs)
    }

    private fun showVoiceText(partial: String = "") {
        if (_binding == null) return
        val shown = (voiceCommitted.toString() + " " + partial).trim()
        binding.tvVoiceTranscript.text = if (shown.isBlank()) "Listening… speak now" else shown
    }

    private fun commitVoiceText(text: String) {
        if (text.isBlank()) return
        if (voiceCommitted.isNotEmpty()) voiceCommitted.append(' ')
        voiceCommitted.append(text.trim())
    }

    private fun showVoiceListeningUi() {
        val ctx = context ?: return
        isVoiceListening = true
        val bar = binding.layoutVoiceListening
        binding.tvVoiceTranscript.setTextColor(ChatThemeColors.textPrimary(ctx))
        binding.tvVoiceTranscript.text = "Listening… speak now"
        // The listening stage takes over the typing row, so there is one clear place to stop or cancel.
        binding.composerPillRow.visibility = View.GONE
        bar.animate().cancel()
        bar.visibility = View.VISIBLE
        bar.alpha = 1f; bar.translationY = 0f
        if (GlassMotion.animationsOn(bar)) {
            bar.alpha = 0f
            bar.translationY = 14f * resources.displayMetrics.density
            bar.animate().alpha(1f).translationY(0f).setDuration(320L)
                .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start()
        }
        binding.voiceAurora.start()
        binding.mascotHeader.setListening(true)
    }

    private fun beginRecognizer() {
        if (_binding == null || !isVoiceListening || voiceFinishing || voicePolishing) return
        try {
            speechRecognizer?.destroy()
            val recognizer = com.jarvis.assistant.util.SpeechRecognizerFactory.create(requireContext(), voiceRecognizerAttempt)
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (_binding == null) return
                    showVoiceText(lastPartialText)
                }

                override fun onBeginningOfSpeech() {
                    cancelVoiceFinalize()
                }

                override fun onRmsChanged(rmsdB: Float) {
                    if (_binding == null) return
                    binding.voiceAurora.updateRms(rmsdB)
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onError(error: Int) {
                    if (_binding == null || !isAdded) return
                    if (voiceFinishing) { finishDictation(); return }
                    if (!isVoiceListening || voicePolishing) return
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                            commitVoiceText(lastPartialText)
                            lastPartialText = ""
                            if (voiceCommitted.isNotBlank()) {
                                finishDictation()
                            } else {
                                voiceEmptyRounds++
                                if (voiceEmptyRounds >= 3) {
                                    Toast.makeText(requireContext(), "I didn't hear anything. Tap the mic and try again.", Toast.LENGTH_SHORT).show()
                                    cancelVoiceRecognition()
                                } else {
                                    restartRecognizer(150L)
                                }
                            }
                        }
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> {
                            voiceFailures++
                            if (voiceFailures > 1) voiceRecognizerAttempt++
                            val limit = com.jarvis.assistant.util.SpeechRecognizerFactory.candidates(requireContext()).size.coerceAtLeast(1) + 1
                            if (voiceFailures <= limit) {
                                restartRecognizer(600L)
                            } else if (voiceCommitted.isNotBlank() || lastPartialText.isNotBlank()) {
                                finishDictation()
                            } else {
                                Toast.makeText(requireContext(), "Voice typing could not start. Make sure the Google app is installed and enabled.", Toast.LENGTH_LONG).show()
                                cancelVoiceRecognition()
                            }
                        }
                        else -> {
                            if (voiceCommitted.isNotBlank() || lastPartialText.isNotBlank()) {
                                finishDictation()
                            } else {
                                val msg = when (error) {
                                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network issue with voice recognition."
                                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "This language is not available for voice typing."
                                    else -> "Could not recognize speech ($error)."
                                }
                                Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
                                cancelVoiceRecognition()
                            }
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (_binding == null || !isAdded) return
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                        .ifBlank { lastPartialText }
                    lastPartialText = ""
                    if (text.isNotBlank()) { commitVoiceText(text); voiceEmptyRounds = 0 }
                    if (voiceFinishing) { finishDictation(); return }
                    if (!isVoiceListening || voicePolishing) return
                    showVoiceText()
                    if (voiceCommitted.isBlank()) {
                        restartRecognizer(150L)
                    } else {
                        scheduleVoiceFinalize(1600L)
                        restartRecognizer(120L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (_binding == null) return
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                    if (!partial.isNullOrBlank()) {
                        if (partial != lastPartialText) binding.voiceAurora.kick()
                        lastPartialText = partial
                        cancelVoiceFinalize()
                        showVoiceText(partial)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, requireContext().packageName)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2500L)
                putExtra("android.speech.extra.ENABLE_FORMATTING", "quality")
                putExtra("android.speech.extra.ENABLE_PUNCTUATION", true)
            }

            recognizer.startListening(intent)
            speechRecognizer = recognizer
        } catch (e: Exception) {
            hideVoiceListening()
            Toast.makeText(requireContext(), "Could not start voice: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopVoiceRecognitionAndSend() {
        if (!isVoiceListening || voicePolishing) return
        inAppDictation?.let {
            finishInAppDictation(it, tappedSend = true)
            return
        }
        voiceFinishing = true
        cancelVoiceFinalize()
        try {
            speechRecognizer?.stopListening()
        } catch (_: Exception) {
            finishDictation()
            return
        }
        scheduleVoiceFinalize(1500L)
    }

    private fun finishDictation() {
        if (_binding == null || voicePolishing) return
        cancelVoiceFinalize()
        inAppDictation?.let {
            finishInAppDictation(it, tappedSend = false)
            return
        }
        val heard = (voiceCommitted.toString() + " " + lastPartialText).trim()
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {}
        speechRecognizer = null
        releaseDictationMic()
        if (heard.isBlank()) {
            hideVoiceListening()
            resetVoiceState()
            return
        }
        voicePolishing = true
        binding.tvVoiceTranscript.text = "✨ Polishing…"
        binding.voiceAurora.setPolishing()
        val app = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val polished = try {
                com.jarvis.assistant.util.VoiceTextPolisher.polish(app, heard)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                com.jarvis.assistant.util.VoiceTextPolisher.local(heard)
            }
            voicePolishing = false
            if (_binding == null) return@launch
            hideVoiceListening()
            resetVoiceState()
            if (polished.isNotBlank()) {
                // #1 & #34: Put dictated text into the composer (append to existing draft!) — NEVER auto-send without user review.
                val existing = binding.etMessageInput.text?.toString().orEmpty()
                val merged = if (existing.isBlank()) polished else "${existing.trimEnd()} $polished"
                binding.etMessageInput.setText(merged)
                binding.etMessageInput.setSelection(merged.length)
                binding.etMessageInput.requestFocus()
                refreshComposerRing()
                Toast.makeText(app, "Text ready hai — edit karke Send dabao.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun cancelVoiceRecognition() {
        cancelVoiceFinalize()
        voicePolishing = false
        inAppDictation?.cancel()
        inAppDictation = null
        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {}
        hideVoiceListening()
        resetVoiceState()
    }

    private fun resumeWakeWordIfPaused() {
        if (!wakePausedForMic) return
        wakePausedForMic = false
        val app = context?.applicationContext ?: return
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try { JarvisConversationService.startWakeWordMonitoring(app) } catch (_: Throwable) {}
        }, 900L)
    }

    private fun hideVoiceListening() {
        isVoiceListening = false
        _binding?.mascotHeader?.setListening(false)
        releaseDictationMic()
        resumeWakeWordIfPaused()
        val b = _binding ?: return
        b.voiceAurora.stop()
        b.layoutVoiceListening.animate().cancel()
        b.layoutVoiceListening.visibility = View.GONE
        b.composerPillRow.visibility = View.VISIBLE
    }

    private fun releaseDictationMic() {
        JarvisConversationService.setChatDictationActive(false)
        // The mic session ended normally: nothing to report next launch.
        context?.applicationContext?.let { com.jarvis.assistant.util.MicTrail.clear(it) }
    }

    /** The sent message lifts off the composer and glides to the top, leaving the screen below for the reply. */
    private fun riseSentTurn(lastId: String): Boolean {
        val after = riseAfterId ?: return false
        if (lastId == after) return false
        riseAfterId = null
        val now = android.os.SystemClock.uptimeMillis()
        if (now - riseAskedAt > 3_000L) return false
        val rv = _binding?.rvChatMessages ?: return false
        val lm = rv.layoutManager as? LinearLayoutManager ?: return false
        val position = chatAdapter.itemCount - 1
        val room = rv.height - rv.paddingTop - rv.paddingBottom
        if (position < 0 || room <= 0) return false
        risingUntil = now + 520L
        chatAdapter.anchorId = lastId
        chatAdapter.anchorHeight = room
        rv.stopScroll()
        rv.scrollToPosition(position)
        rv.doOnPreDraw {
            val view = rv.findViewHolderForAdapterPosition(position)?.itemView ?: return@doOnPreDraw
            val natural = view.height
            view.minimumHeight = room
            lm.scrollToPositionWithOffset(position, 0)
            rv.doOnPreDraw draw@{
                if (!GlassMotion.animationsOn(rv)) return@draw
                val distance = (room - natural).coerceAtLeast(0)
                val start = view.top
                rv.scrollBy(0, -distance)
                val moved = view.top - start
                val ease = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
                // What older messages could not scroll (a new chat) is covered by moving the row itself.
                view.translationY = (distance - moved).toFloat()
                view.alpha = 0.4f
                view.animate().translationY(0f).alpha(1f).setDuration(420L).setInterpolator(ease).start()
                if (moved > 0) rv.smoothScrollBy(0, moved, ease, 420)
            }
        }
        return true
    }

    /** Stop grows into the place Send just left. */
    private fun popIn(view: View) {
        if (view.visibility == View.VISIBLE || !GlassMotion.animationsOn(view)) return
        view.scaleX = 0.6f
        view.scaleY = 0.6f
        view.animate().scaleX(1f).scaleY(1f).setDuration(220L)
            .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start()
    }

    private fun glideToBottom() {
        val b = _binding ?: return
        val rv = b.rvChatMessages
        val last = chatAdapter.itemCount - 1
        if (last < 0) return
        rv.stopScroll()
        if (!GlassMotion.animationsOn(rv)) { rv.scrollToPosition(last); return }
        val lm = rv.layoutManager as? LinearLayoutManager
        if (lm != null && lm.findLastVisibleItemPosition() < last - 1) rv.scrollToPosition(last - 1)
        rv.post {
            val v = _binding?.rvChatMessages ?: return@post
            val remaining = v.computeVerticalScrollRange() - v.computeVerticalScrollOffset() - v.computeVerticalScrollExtent()
            if (remaining <= 0) return@post
            val ms = (180 + remaining / 6).coerceIn(220, 520)
            v.smoothScrollBy(0, remaining, android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f), ms)
        }
    }

    private var jumpShown = false

    private fun updateJumpButton() {
        val b = _binding ?: return
        val btn = b.btnJumpToLatest
        val show = !stickToBottom && b.rvChatMessages.canScrollVertically(1)
        if (show == jumpShown) return
        jumpShown = show
        btn.animate().cancel()
        val animate = GlassMotion.animationsOn(btn)
        if (show) {
            btn.visibility = View.VISIBLE
            if (!animate) { btn.alpha = 1f; btn.scaleX = 1f; btn.scaleY = 1f; btn.translationY = 0f; return }
            btn.scaleX = 0.7f; btn.scaleY = 0.7f; btn.translationY = 14f * resources.displayMetrics.density
            btn.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(320L)
                .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start()
        } else {
            if (!animate) { btn.alpha = 0f; btn.visibility = View.GONE; return }
            btn.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(180L)
                .setInterpolator(android.view.animation.PathInterpolator(0.42f, 0f, 0.58f, 1f))
                .withEndAction { if (!jumpShown) _binding?.btnJumpToLatest?.visibility = View.GONE }.start()
        }
    }

    private fun styleJumpButton() {
        val btn = _binding?.btnJumpToLatest ?: return
        val ctx = context ?: return
        val accent = activityAccent()
        val fill = ColorUtils.setAlphaComponent(ChatThemeColors.sheetCardFillColor(ctx), 244)
        btn.background = ChatThemeColors.circleDrawable(
            context = ctx,
            fillColor = fill,
            strokeColor = ColorUtils.setAlphaComponent(accent, 165),
            strokeWidthDp = 1.2f
        )
        btn.imageTintList = ColorStateList.valueOf(accent)
    }

    private fun activityAccent(): Int = context?.let { ChatThemeColors.accent(it) }
        ?: try { ThemeManager.getThemeAccentColor() } catch (_: Exception) { 0xFF2F6BFF.toInt() }

    private fun setupInlineActivity() {
        val dock = AgentDockView(requireContext()).also { agentDock = it }
        binding.composerContent.addView(dock, 0)
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val agents = withContext(Dispatchers.IO) { com.jarvis.assistant.tools.ToolRuntime.get(appContext).agents }
            agents.changes.collect { dock.showAgents(agents) }
        }
        chatAdapter.activityLookup = { turnId -> providerEngine.turnWork.get(turnId) }
        chatAdapter.activityAccent = { activityAccent() }
        chatAdapter.isImeOpen = { imeCurrentlyVisible }
        chatAdapter.isTurnStreaming = { turnId ->
            JarvisApp.instance.chatRepository.isPending(turnId) ||
                (providerEngine.state.value as? EngineState.Streaming)?.turnId == turnId
        }
    }

    private suspend fun observeInlineActivity() {
        var previous: Map<String, com.jarvis.assistant.provider.TurnActivity> = emptyMap()
        providerEngine.turnWork.all.collect { now ->
            if (_binding == null) return@collect
            val rv = binding.rvChatMessages
            val atBottom = stickToBottom
            var touchedLast = false
            val lastId = chatAdapter.currentList.lastOrNull()?.id
            for ((id, activity) in now) {
                if (previous[id] != activity) {
                    chatAdapter.refreshActivity(id)
                    if (id == lastId) touchedLast = true
                }
            }
            previous = now
            agentDock?.showTurns(now)
            // Written steps under the pet narrate the same live work.
            updatePetSteps(now)
            // Task execution ignites the aurora bloom just like thinking/streaming does.
            val anyRunning = now.values.any { it.running }
            if (anyRunning) pulseAuroraOnSend()
            if (touchedLast && atBottom && chatAdapter.itemCount > 0) {
                rv.post { if (_binding != null && android.os.SystemClock.uptimeMillis() >= risingUntil) rv.scrollToPosition(chatAdapter.itemCount - 1) }
            }
        }
    }

    // ---------------------------------------------------- pet header steps

    /** Agent-task fallback: when no chat turn is running, the pet steps narrate the agent task instead. */
    private suspend fun observeAgentPetSteps() {
        AgentTaskEngine.taskState.collect {
            if (_binding == null) return@collect
            updatePetSteps(providerEngine.turnWork.all.value)
        }
    }

    /**
     * Picks what the written steps under the pet say: the latest running turn,
     * else a running agent task, else the just-finished work briefly
     * ("Done" tick / soft failure / paused) before collapsing away.
     */
    private fun updatePetSteps(now: Map<String, com.jarvis.assistant.provider.TurnActivity>) {
        val b = _binding ?: return
        val running = now.values.filter { it.running }.maxByOrNull { it.startedAt }
        if (running != null) {
            petStepsCollapseJob?.cancel()
            petStepsFinishingId = null
            petStepsSourceId = running.turnId
            b.mascotHeader.endCompletionLift()
            b.petSteps.render(petStepsModel(running))
            animatePetNameForSteps(true)
            b.mascotHeader.setTask(
                JarvisMascotView.taskFor(running.mode, running.currentActionLabel())
            )
            return
        }

        val agent = AgentTaskEngine.taskState.value
        val agentTerminal = agent == null ||
            agent.currentStatus in setOf("IDLE", "COMPLETED", "FAILED", "CANCELLED")
        if (agent != null && !agentTerminal) {
            petStepsCollapseJob?.cancel()
            petStepsFinishingId = null
            petStepsSourceId = agent.taskId
            b.mascotHeader.endCompletionLift()
            b.petSteps.render(petStepsModel(agent))
            animatePetNameForSteps(true)
            val agentStep = agent.steps.firstOrNull { it.stepId == agent.currentStepId }?.title
            b.mascotHeader.setTask(JarvisMascotView.taskFor("develop", agentStep))
            return
        }

        // Nothing running: show the finish of whatever the steps were narrating, then collapse.
        val finishedTurn = now.values
            .filter { !it.running && it.turnId == petStepsSourceId }
            .maxByOrNull { it.endedAt }
        when {
            finishedTurn != null -> finishPetSteps(finishedTurn.turnId, petStepsModel(finishedTurn))
            agent != null && agent.taskId == petStepsSourceId && agent.currentStatus != "IDLE" ->
                finishPetSteps(agent.taskId, petStepsModel(agent))
            petStepsFinishingId == null -> {
                b.petSteps.collapse()
                animatePetNameForSteps(false)
            }
        }
    }

    private fun finishPetSteps(sourceId: String, model: PetStepsView.Model) {
        val b = _binding ?: return
        b.petSteps.render(model)
        animatePetNameForSteps(true)
        b.mascotHeader.setTask(
            if (model.status == PetStepsView.Status.FAILED) JarvisMascotView.PetTask.ERROR
            else JarvisMascotView.PetTask.HAPPY
        )
        if (petStepsFinishingId == sourceId) return
        petStepsFinishingId = sourceId
        // Task complete: while the Milestone plays, the circle eases down and grows a little.
        if (model.status == PetStepsView.Status.DONE) {
            b.mascotHeader.playCompletionLift(COMPLETION_LIFT_MS)
        }
        petStepsCollapseJob?.cancel()
        petStepsCollapseJob = viewLifecycleOwner.lifecycleScope.launch {
            // Linger on the final tick briefly, then collapse gracefully.
            kotlinx.coroutines.delay(1_200L)
            if (_binding != null && petStepsFinishingId == sourceId) {
                _binding?.petSteps?.collapse()
                _binding?.mascotHeader?.setTask(JarvisMascotView.PetTask.IDLE)
                petStepsSourceId = null
                petStepsFinishingId = null
            }
        }
    }

    private fun petStepsModel(activity: com.jarvis.assistant.provider.TurnActivity): PetStepsView.Model {
        val completed = activity.steps
            .filter { it.state == com.jarvis.assistant.provider.StepState.DONE }
            .map { stepLabel(it) }
            .fold(mutableListOf<String>()) { acc, label ->
                if (acc.lastOrNull() != label) acc.add(label)
                acc
            }
            .ifEmpty {
                // Writes can land before a step settles; touched files still tick in.
                activity.filesTouched().filter { it.isNotBlank() }.map { "Wrote $it" }
            }
        val runningStep = activity.steps.lastOrNull {
            it.state == com.jarvis.assistant.provider.StepState.RUNNING
        }
        val failedStep = activity.steps.lastOrNull {
            it.state == com.jarvis.assistant.provider.StepState.FAILED
        }
        val status = when {
            activity.running -> PetStepsView.Status.RUNNING
            activity.interrupted -> PetStepsView.Status.INTERRUPTED
            activity.failed -> PetStepsView.Status.FAILED
            else -> PetStepsView.Status.DONE
        }
        val current = when (status) {
            PetStepsView.Status.RUNNING -> runningStep?.let { stepLabel(it) }
                ?: activity.currentActionLabel().ifBlank { activity.phase }
                    .ifBlank { activity.goal }
                    .ifBlank { "Thinking" }
            PetStepsView.Status.DONE -> "Done"
            PetStepsView.Status.INTERRUPTED -> "Paused — can continue"
            PetStepsView.Status.FAILED -> failedStep?.let { "Couldn't finish — ${stepLabel(it)}" }
                ?: "Something went wrong"
        }
        return PetStepsView.Model(
            completed = completed,
            current = current,
            percent = if (activity.running) activity.percent else -1,
            status = status
        )
    }

    private fun stepLabel(step: com.jarvis.assistant.provider.ActivityStep): String {
        val label = step.humanLabel().trim()
        val file = step.fileName()?.trim().orEmpty()
        return when {
            label.isEmpty() -> file.ifEmpty { "Working" }
            file.isEmpty() || label.contains(file, ignoreCase = true) -> label
            else -> "$label · $file"
        }
    }

    private fun petStepsModel(
        agent: com.jarvis.assistant.automation.agent.AgentTaskSnapshot
    ): PetStepsView.Model {
        val status = when (agent.currentStatus) {
            "COMPLETED" -> PetStepsView.Status.DONE
            "FAILED" -> PetStepsView.Status.FAILED
            "CANCELLED", "PAUSED", "BLOCKED" -> PetStepsView.Status.INTERRUPTED
            else -> PetStepsView.Status.RUNNING
        }
        val currentStep = agent.steps.firstOrNull {
            it.status == com.jarvis.assistant.automation.agent.TaskStepStatus.RUNNING ||
                it.status == com.jarvis.assistant.automation.agent.TaskStepStatus.VERIFYING ||
                it.status == com.jarvis.assistant.automation.agent.TaskStepStatus.WAITING_FOR_UI
        } ?: agent.steps.firstOrNull {
            it.status == com.jarvis.assistant.automation.agent.TaskStepStatus.PENDING ||
                it.status == com.jarvis.assistant.automation.agent.TaskStepStatus.READY
        }
        val current = when (status) {
            PetStepsView.Status.RUNNING -> currentStep?.title?.takeIf { it.isNotBlank() }
                ?: agent.currentObservation?.takeIf { it.isNotBlank() }
                ?: "Working on it"
            PetStepsView.Status.DONE -> "Done"
            PetStepsView.Status.INTERRUPTED -> "Paused — can continue"
            PetStepsView.Status.FAILED -> agent.failureReason?.takeIf { it.isNotBlank() }
                ?: "Something went wrong"
        }
        return PetStepsView.Model(
            completed = agent.completedSteps.filter { it.isNotBlank() },
            current = current,
            percent = if (status == PetStepsView.Status.RUNNING) agent.progressPercentage else -1,
            status = status
        )
    }

    override fun onStop() {
        // Leaving the screen must give the microphone back to always-on listening.
        if (isVoiceListening && !voicePolishing) cancelVoiceRecognition()
        super.onStop()
    }

    override fun onDestroyView() {
        inAppDictation?.cancel()
        inAppDictation = null
        stopPetNameTagSync()
        petStepsCollapseJob?.cancel()
        petStepsCollapseJob = null
        removePetTravelClone()
        cancelPetHiTravel()
        jumpShown = false
        cancelVoiceFinalize()
        isVoiceListening = false
        releaseDictationMic()
        voiceHandler.removeCallbacksAndMessages(null)
        voicePolishing = false
        JarvisVoiceController.removeSpeakingStateListener(speakingListener)
        resumeWakeWordIfPaused()
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {}
        speechRecognizer = null
        isVoiceListening = false
        _binding?.mascotHeader?.setListening(false)
        retrySnackbar?.dismiss()
        JarvisVoiceController.stopSpeaking()
        chatAdapter.release()
        super.onDestroyView()
        _binding = null
    }
}
