package com.jarvis.assistant.video

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.PermissionPolicy
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.video.engine.VideoSpec

/**
 * ChatBox, Agent Core, and Gemini Live tool (`make_video`) that renders premium animated
 * typography MP4 videos on device and delivers them directly into chat and device gallery.
 */
class MakeVideoTool(
    private val context: Context
) : Tool {

    override val timeoutMs: Long = 300_000L

    override val spec = ToolSpec(
        name = TOOL_NAME,
        description = "Create a premium 1080x1920 animated typography/story video (MP4) with word-by-word voice sync, " +
            "layered glow/grain/ambient motion, and reference-matched templates. CRITICAL: Pass the user's EXACT script " +
            "verbatim as raw data — NEVER summarize, rewrite, or discuss it (supports 2000+ chars). " +
            "Follows the Voice Rule: user recording wins if attached; otherwise uses Gemini TTS; uses Device TTS ONLY when user explicitly asks.",
        params = listOf(
            ToolParam(
                name = "script",
                type = "string",
                description = "Exact text script for narration & captions. Preserve user spelling verbatim. Optional only when user attached a voice file with no script."
            ),
            ToolParam(
                name = "template",
                type = "string",
                description = "Visual template style.",
                enumValues = listOf("marco_neon_glow", "clean_headline", "pill_stack", "editorial_paper", "split_emotional", "story_mood")
            ),
            ToolParam(
                name = "palette",
                type = "string",
                description = "Color palette (for Clean Headline / Pill Stack / fallback background).",
                enumValues = listOf("midnight_gold", "ocean_deep", "velvet_room", "fresh_paper")
            ),
            ToolParam(
                name = "fps",
                type = "integer",
                description = "Frame rate: 30 (default) or 60."
            ),
            ToolParam(
                name = "voice_path",
                type = "string",
                description = "Absolute path to user's voice recording audio file if attached."
            ),
            ToolParam(
                name = "background_path",
                type = "string",
                description = "Absolute path to background image or video file if attached."
            ),
            ToolParam(
                name = "use_device_tts",
                type = "boolean",
                description = "Set true ONLY when user explicitly requests device TTS ('make it with device tts')."
            ),
            ToolParam(
                name = "watermark",
                type = "string",
                description = "Optional small centered bottom watermark label (for Marco Neon Glow)."
            ),
            ToolParam(
                name = "headline",
                type = "string",
                description = "Optional opening headline for Clean Headline template."
            )
        ),
        risk = Risk.WRITE,
        group = PermissionPolicy.VIDEO_GROUP
    )

    override fun describe(args: JsonObject): String {
        val tmpl = args.str("template").ifBlank { "marco_neon_glow" }
        return "Render 1080x1920 typography video ($tmpl)"
    }

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val script = args.str("script").ifBlank { null }
        val template = args.str("template").ifBlank { null }
        val palette = args.str("palette").ifBlank { null }
        val fps = args.int("fps") ?: VideoSpec.DEFAULT_FPS
        val voicePath = args.str("voice_path").ifBlank { null }
        val backgroundPath = args.str("background_path").ifBlank { null }
        val explicitDeviceTts = args.bool("use_device_tts")
        val watermark = args.str("watermark").ifBlank { null }
        val headline = args.str("headline").ifBlank { null }

        val outcome = VideoRenderPipeline.execute(
            context = context,
            params = VideoRenderPipeline.Params(
                script = script,
                template = template,
                palette = palette,
                fps = fps,
                voicePath = voicePath,
                backgroundPath = backgroundPath,
                explicitDeviceTts = explicitDeviceTts,
                watermark = watermark,
                explicitHeadline = headline
            ),
            cancelCheck = { ctx.cancelled },
            onProgress = { _, message -> ctx.progress(message) }
        )

        return when (outcome) {
            is VideoRenderPipeline.Outcome.Failed -> {
                if (outcome.cancelled) ToolResult.Denied(outcome.userMessage)
                else ToolResult.Error(outcome.userMessage)
            }
            is VideoRenderPipeline.Outcome.Success -> {
                val durSec = String.format(java.util.Locale.US, "%.1fs", outcome.durationMs / 1000.0)
                val msg = buildString {
                    if (!outcome.voiceNotice.isNullOrBlank()) {
                        appendLine(outcome.voiceNotice)
                    }
                    append("Created ${outcome.templateId.displayName} video (${outcome.paletteName}, $durSec, ${outcome.voiceSource.name.lowercase().replace('_', ' ')}).")
                    if (outcome.galleryLocation != null) {
                        append(" Saved to Gallery (${outcome.galleryLocation}).")
                    } else if (outcome.galleryWarning != null) {
                        append(" Delivered in chat (${outcome.galleryWarning}).")
                    }
                }.trim()
                ToolResult.Ok(
                    output = msg,
                    artifacts = listOf(
                        ToolArtifact(
                            path = outcome.mp4File.absolutePath,
                            name = renderName(outcome),
                            mime = "video/mp4"
                        )
                    )
                )
            }
        }
    }

    private fun renderName(outcome: VideoRenderPipeline.Outcome.Success): String = outcome.mp4File.name

    private fun JsonObject.str(key: String): String =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim().orEmpty()

    private fun JsonObject.int(key: String): Int? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() }

    private fun JsonObject.bool(key: String): Boolean =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let { runCatching { it.asBoolean }.getOrNull() } ?: false

    companion object {
        const val TOOL_NAME = "make_video"
    }
}
