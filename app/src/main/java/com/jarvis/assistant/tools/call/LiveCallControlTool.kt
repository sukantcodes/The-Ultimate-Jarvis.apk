package com.jarvis.assistant.tools.call

import com.jarvis.assistant.background.JarvisConversationService.LiveCallUiCommand
import android.content.Context
import android.content.Intent
import com.google.gson.JsonObject
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.audio.HeadsetAudioRouter
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIVoiceManager
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.ui.call.LiveCallController
import com.jarvis.assistant.ui.call.LiveVoiceCallActivity
import com.jarvis.assistant.ui.chat.PetNamePrefs
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.voice.VoiceCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale

private fun JsonObject.str(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.bool(name: String): Boolean? =
    get(name)?.takeIf { it.isJsonPrimitive }?.let { el ->
        runCatching { el.asBoolean }.getOrNull()
    }

/**
 * Full self-control tool allowing Jarvis (from ChatBox, Gemini Live, or Groq Live) to operate
 * its own live voice/video call screen, camera, mic, audio route, captions, screen share,
 * voice selection, transcript saving, and status reporting.
 */
class LiveCallControlTool(private val appContext: Context) : Tool {

    private val app: Context = appContext.applicationContext

    override val spec: ToolSpec = ToolSpec(
        name = TOOL_NAME,
        description = "Control Jarvis's live voice and video call: start/open/end call, start/stop/flip/select camera video, mute/unmute mic, switch audio output route, toggle captions, swap PiP, start/stop screen share, interrupt speech, switch among all 30 studio voices, save call transcript to ChatBox, or inspect live call status.",
        params = listOf(
            ToolParam(
                name = "action",
                type = "string",
                description = "Live call action to perform.",
                required = true,
                enumValues = SUPPORTED_ACTIONS
            ),
            ToolParam(
                name = "voice_name",
                type = "string",
                description = "Required for set_voice. One of the 30 VoiceCatalog voice names (e.g. Charon, Puck, Aoede, Kore, Sulafat).",
                required = false
            ),
            ToolParam(
                name = "audio_route",
                type = "string",
                description = "Required for set_audio_route.",
                required = false,
                enumValues = listOf("auto", "speaker", "earpiece", "headset")
            ),
            ToolParam(
                name = "camera_facing",
                type = "string",
                description = "Optional for start_video ('front' or 'back').",
                required = false,
                enumValues = listOf("front", "back")
            ),
            ToolParam(
                name = "confirm_goodbye",
                type = "boolean",
                description = "Optional for end_call. When true and Jarvis is currently speaking, briefly waits for the goodbye line (up to 4s) before hanging up.",
                required = false
            )
        ),
        risk = Risk.WRITE,
        group = GROUP
    )

    override fun describe(args: JsonObject): String {
        val action = args.str("action")?.lowercase(Locale.ROOT) ?: "control"
        return when (action) {
            "set_voice" -> "Switch live call voice to ${args.str("voice_name") ?: "(unspecified)"}"
            "set_audio_route" -> "Set live call audio route to ${args.str("audio_route") ?: "(unspecified)"}"
            "start_video" -> "Open live call and start ${args.str("camera_facing") ?: "camera"} video"
            else -> "Live call control: $action"
        }
    }

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val action = args.str("action")?.lowercase(Locale.ROOT)
            ?: return ToolResult.Error("Missing required parameter 'action'. Allowed: ${SUPPORTED_ACTIONS.joinToString(", ")}")

        return try {
            when (action) {
                "start_call" -> handleStartCall()
                "open_call_ui" -> handleOpenCallUi()
                "end_call" -> handleEndCall(args.bool("confirm_goodbye") == true)
                "start_video" -> handleStartVideo(args.str("camera_facing"))
                "stop_video" -> {
                    JarvisConversationService.setCameraVideoActive(false)
                    JarvisConversationService.emitCallUiCommand(JarvisConversationService.LiveCallUiCommand.StopVideo)
                    ToolResult.Ok("Stopped live camera video.")
                }
                "flip_camera" -> {
                    val emitted = JarvisConversationService.emitCallUiCommand(JarvisConversationService.LiveCallUiCommand.FlipCamera)
                    if (emitted) ToolResult.Ok("Flipped live call camera.")
                    else ToolResult.Error("Could not dispatch camera flip command.")
                }
                "set_camera_front" -> {
                    JarvisConversationService.emitCallUiCommand(JarvisConversationService.LiveCallUiCommand.SetCameraFacing(useFront = true))
                    ToolResult.Ok("Switched live call camera to front.")
                }
                "set_camera_back" -> {
                    JarvisConversationService.emitCallUiCommand(JarvisConversationService.LiveCallUiCommand.SetCameraFacing(useFront = false))
                    ToolResult.Ok("Switched live call camera to back.")
                }
                "mute" -> {
                    JarvisConversationService.setMicMuted(true)
                    ToolResult.Ok("Microphone muted.")
                }
                "unmute" -> {
                    JarvisConversationService.setMicMuted(false)
                    ToolResult.Ok("Microphone unmuted.")
                }
                "set_audio_route" -> handleSetAudioRoute(args.str("audio_route"))
                "captions_on" -> {
                    JarvisConversationService.emitCallUiCommand(JarvisConversationService.LiveCallUiCommand.SetCaptions(true))
                    ToolResult.Ok("Live call captions turned ON.")
                }
                "captions_off" -> {
                    JarvisConversationService.emitCallUiCommand(JarvisConversationService.LiveCallUiCommand.SetCaptions(false))
                    ToolResult.Ok("Live call captions turned OFF.")
                }
                "swap_pip" -> {
                    JarvisConversationService.emitCallUiCommand(JarvisConversationService.LiveCallUiCommand.SwapPip)
                    ToolResult.Ok("Swapped live call camera / companion PiP view.")
                }
                "start_screen_share" -> handleStartScreenShare()
                "stop_screen_share" -> {
                    JarvisConversationService.stopScreenCapture()
                    ToolResult.Ok("Stopped screen sharing.")
                }
                "interrupt" -> {
                    JarvisConversationService.interruptPlayback()
                    ToolResult.Ok("Interrupted current voice playback.")
                }
                "set_voice" -> handleSetVoice(args.str("voice_name"))
                "save_transcript" -> handleSaveTranscript()
                "status" -> handleStatus()
                else -> ToolResult.Error("Unknown action '$action'. Allowed: ${SUPPORTED_ACTIONS.joinToString(", ")}")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            ToolResult.Error("Live call action '$action' failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun handleStartCall(): ToolResult {
        if (!PermissionHelper.hasRecordAudioPermission(app)) {
            launchCallActivity(autoStartVideo = false, useFrontCamera = null)
            return ToolResult.Ok("Opened live call screen so the user can grant Microphone permission.")
        }
        if (JarvisConversationService.isSessionOn.value && JarvisConversationService.textOnlySession) {
            JarvisConversationService.enableVoiceCapture()
        } else if (!JarvisConversationService.isSessionOn.value) {
            val intent = Intent(app, JarvisConversationService::class.java)
                .setAction(JarvisConversationService.ACTION_START_CONVERSATION)
            runCatching { androidx.core.content.ContextCompat.startForegroundService(app, intent) }
        }
        launchCallActivity(autoStartVideo = false, useFrontCamera = null)
        return ToolResult.Ok("Live voice call started and call screen opened.")
    }

    private fun handleOpenCallUi(): ToolResult {
        launchCallActivity(autoStartVideo = false, useFrontCamera = null)
        return ToolResult.Ok("Opened the Live Voice Call screen.")
    }

    private suspend fun handleEndCall(confirmGoodbye: Boolean): ToolResult {
        if (confirmGoodbye && JarvisConversationService.isSessionOn.value) {
            val deadlineMs = System.currentTimeMillis() + 4_000L
            while (System.currentTimeMillis() < deadlineMs &&
                JarvisConversationService.isSessionOn.value &&
                JarvisConversationService.conversationState.value == ConversationState.SPEAKING
            ) {
                delay(150L)
            }
        }
        JarvisConversationService.emitCallUiCommand(JarvisConversationService.LiveCallUiCommand.CloseCallUi)
        JarvisConversationService.endLiveCall(app)
        return ToolResult.Ok("Live call ended cleanly.")
    }

    private fun handleStartVideo(facingRaw: String?): ToolResult {
        val useFront = when (facingRaw?.lowercase(Locale.ROOT)) {
            "front" -> true
            "back", "rear" -> false
            null -> null
            else -> return ToolResult.Error("Invalid camera_facing '$facingRaw'. Use 'front' or 'back'.")
        }
        if (JarvisConversationService.isSessionOn.value && !JarvisConversationService.supportsRealtimeVision()) {
            return ToolResult.Error("Live camera video requires Gemini Live. The active voice engine is audio-only.")
        }
        launchCallActivity(autoStartVideo = true, useFrontCamera = useFront)
        JarvisConversationService.emitCallUiCommand(JarvisConversationService.LiveCallUiCommand.StartVideo(useFront))
        val facingText = when (useFront) {
            true -> "front camera"
            false -> "back camera"
            null -> "camera"
        }
        return if (PermissionHelper.hasCameraPermission(app)) {
            ToolResult.Ok("Opening live call and starting $facingText video automatically once LIVE.")
        } else {
            ToolResult.Ok("Opening live call; user will be prompted for Camera permission to start $facingText video.")
        }
    }

    private fun handleSetAudioRoute(rawRoute: String?): ToolResult {
        val route = when (rawRoute?.lowercase(Locale.ROOT)) {
            "auto" -> HeadsetAudioRouter.AudioRoute.AUTO
            "speaker", "loudspeaker" -> HeadsetAudioRouter.AudioRoute.SPEAKER
            "earpiece", "phone" -> HeadsetAudioRouter.AudioRoute.EARPIECE
            "headset", "bluetooth", "wired" -> HeadsetAudioRouter.AudioRoute.HEADSET
            else -> return ToolResult.Error("Invalid audio_route '$rawRoute'. Use one of: auto, speaker, earpiece, headset.")
        }
        JarvisConversationService.setAudioRoute(route)
        return ToolResult.Ok("Audio route switched to ${route.name.lowercase(Locale.ROOT)}.")
    }

    private fun handleStartScreenShare(): ToolResult {
        if (!JarvisConversationService.isSessionOn.value ||
            !JarvisConversationService.connectionStatus.value.equals("LIVE", ignoreCase = true)
        ) {
            return ToolResult.Error("Start the live call and wait until status is LIVE before sharing the screen.")
        }
        if (!JarvisConversationService.supportsRealtimeVision()) {
            return ToolResult.Error("Screen share requires Gemini Live. The active voice engine is audio-only.")
        }
        launchCallActivity(autoStartVideo = false, useFrontCamera = null)
        JarvisConversationService.emitCallUiCommand(JarvisConversationService.LiveCallUiCommand.RequestScreenShare)
        return ToolResult.Ok("Opened live call screen to request screen share permission from Android.")
    }

    private fun handleSetVoice(rawVoice: String?): ToolResult {
        val canonical = AIVoiceManager.findCatalogVoiceName(rawVoice)
        if (canonical == null) {
            val femaleNames = VoiceCatalog.female.joinToString(", ") { it.name }
            val maleNames = VoiceCatalog.male.joinToString(", ") { it.name }
            return ToolResult.Error(
                "Unknown voice '${rawVoice.orEmpty()}'. " +
                    "Female (${VoiceCatalog.female.size}): $femaleNames. " +
                    "Male (${VoiceCatalog.male.size}): $maleNames."
            )
        }
        val ok = JarvisConversationService.switchVoiceLive(app, canonical)
        if (!ok) {
            return ToolResult.Error("Failed to switch voice to '$canonical'.")
        }
        val note = when {
            !JarvisConversationService.isSessionOn.value -> "saved for the next call"
            JarvisConversationService.supportsRealtimeVision() -> "reconnecting Gemini Live smoothly with the new voice"
            else -> "active immediately for the next reply"
        }
        val identity = AIIdentityManager.currentId(app).displayName
        return ToolResult.Ok("Voice for $identity set to $canonical ($note).")
    }

    private fun handleSaveTranscript(): ToolResult {
        val transcript = LiveCallController.activeTranscript
        val startedAt = JarvisConversationService.callStartedAtMs.value
        val dur = if (startedAt != null) {
            LiveCallController.formatDuration(System.currentTimeMillis() - startedAt)
        } else {
            "session"
        }
        val companion = runCatching { PetNamePrefs.displayName(app) }.getOrDefault("Jarvis")
        val body = transcript.formatPlain(dur, companion)
        if (body.isBlank()) {
            return ToolResult.Error("Live call transcript is currently empty; nothing to save.")
        }
        val repo = (app as? JarvisApp)?.chatRepository
            ?: return ToolResult.Error("Chat repository is unavailable right now.")
        repo.addCompletedTurn(userText = "Live Call ($dur)", jarvisText = body)
        return ToolResult.Ok("Saved live call transcript ($dur) to ChatBox.")
    }

    private fun handleStatus(): ToolResult {
        val identity = AIIdentityManager.currentId(app)
        val activeVoice = AIVoiceManager.resolveGeminiVoiceName(app, identity)
        val startedAt = JarvisConversationService.callStartedAtMs.value
        val dur = if (startedAt != null) LiveCallController.formatDuration(System.currentTimeMillis() - startedAt) else "00:00"
        val json = JsonObject().apply {
            addProperty("session_on", JarvisConversationService.isSessionOn.value)
            addProperty("connection_status", JarvisConversationService.connectionStatus.value)
            addProperty("conversation_state", JarvisConversationService.conversationState.value.name)
            addProperty("mic_muted", JarvisConversationService.isMicMuted.value)
            addProperty("camera_video_active", JarvisConversationService.isCameraVideoActive.value)
            addProperty("screen_sharing", JarvisConversationService.isScreenSharing.value)
            addProperty("audio_route", JarvisConversationService.audioRoute.value.name.lowercase(Locale.ROOT))
            addProperty("headset_connected", JarvisConversationService.isHeadsetConnected())
            addProperty("active_identity", identity.displayName)
            addProperty("active_voice", activeVoice)
            addProperty("supports_realtime_vision", JarvisConversationService.supportsRealtimeVision())
            addProperty("call_duration", dur)
            addProperty("transcript_entries", LiveCallController.activeTranscript.snapshot().size)
        }
        return ToolResult.Ok(json.toString())
    }

    private fun launchCallActivity(autoStartVideo: Boolean, useFrontCamera: Boolean?) {
        val intent = Intent(app, LiveVoiceCallActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (autoStartVideo) {
                putExtra(LiveVoiceCallActivity.EXTRA_AUTO_START_VIDEO, true)
                if (useFrontCamera != null) {
                    putExtra(LiveVoiceCallActivity.EXTRA_CAMERA_FACING_FRONT, useFrontCamera)
                }
            }
        }
        app.startActivity(intent)
    }

    companion object {
        const val GROUP = "live_call"
        const val TOOL_NAME = "live_call_control"

        val SUPPORTED_ACTIONS: List<String> = listOf(
            "start_call",
            "open_call_ui",
            "end_call",
            "start_video",
            "stop_video",
            "flip_camera",
            "set_camera_front",
            "set_camera_back",
            "mute",
            "unmute",
            "set_audio_route",
            "captions_on",
            "captions_off",
            "swap_pip",
            "start_screen_share",
            "stop_screen_share",
            "interrupt",
            "set_voice",
            "save_transcript",
            "status"
        )
    }
}
