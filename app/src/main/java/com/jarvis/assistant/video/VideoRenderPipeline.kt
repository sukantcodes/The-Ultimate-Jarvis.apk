package com.jarvis.assistant.video

import android.content.Context
import com.jarvis.assistant.offline.NetworkStateMonitor
import com.jarvis.assistant.video.engine.Mp4VideoRenderer
import com.jarvis.assistant.video.engine.VideoBackground
import com.jarvis.assistant.video.engine.VideoRenderResult
import com.jarvis.assistant.video.engine.VideoSpec
import com.jarvis.assistant.video.templates.TemplateRegistry
import com.jarvis.assistant.video.templates.VideoPalettes
import com.jarvis.assistant.video.templates.VideoScriptInput
import com.jarvis.assistant.video.templates.VideoTemplateId
import com.jarvis.assistant.video.voice.VideoVoiceRouter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * End-to-end typography video creation orchestrator:
 * Voice/Alignment -> Template Blueprint -> 1080x1920 MP4 Render -> Gallery Export.
 */
object VideoRenderPipeline {

    data class Params(
        val script: String? = null,
        val template: String? = null,
        val palette: String? = null,
        val fps: Int = VideoSpec.DEFAULT_FPS,
        val voicePath: String? = null,
        val backgroundPath: String? = null,
        val explicitDeviceTts: Boolean = false,
        val watermark: String? = null,
        val explicitHeadline: String? = null,
        val skillDirective: String? = null
    )

    sealed interface Outcome {
        data class Success(
            val mp4File: File,
            val durationMs: Long,
            val templateId: VideoTemplateId,
            val paletteName: String,
            val voiceSource: VideoVoiceRouter.VoiceSource,
            val voiceNotice: String?,
            val galleryLocation: String?,
            val galleryWarning: String?,
            val exactScript: String
        ) : Outcome

        data class Failed(val userMessage: String, val cancelled: Boolean = false) : Outcome
    }

    fun execute(
        context: Context,
        params: Params,
        cancelCheck: () -> Boolean = { false },
        onProgress: (percent: Int, message: String) -> Unit = { _, _ -> }
    ): Outcome {
        val app = context.applicationContext
        onProgress(3, "Creating video... 3%")
        if (cancelCheck()) {
            return Outcome.Failed("Video creation cancelled.", cancelled = true)
        }

        val skillBundle = com.jarvis.assistant.skills.library.SkillLibraryStore.get(app)
            .buildPromptContextForTask(params.script ?: "video", params.skillDirective)

        val effectiveVoicePath = params.voicePath?.trim()?.takeIf { it.isNotEmpty() }
            ?: VideoMediaSession.lastAttachedVoicePath
        val effectiveBgPath = params.backgroundPath?.trim()?.takeIf { it.isNotEmpty() }
            ?: VideoMediaSession.lastAttachedBackgroundPath
            ?: skillBundle.preferredReferenceMediaPath

        val voiceRouter = VideoVoiceRouter(
            context = app,
            networkAvailable = {
                runCatching { NetworkStateMonitor.isInternetAvailable(app) }.getOrDefault(false)
            }
        )

        onProgress(8, "Creating video... 8%")
        val voiceResolution = voiceRouter.resolve(
            VideoVoiceRouter.VoiceRequest(
                script = params.script,
                userVoicePath = effectiveVoicePath,
                explicitDeviceTts = params.explicitDeviceTts
            )
        )

        val resolvedVoice = when (voiceResolution) {
            is VideoVoiceRouter.Resolution.Error -> return Outcome.Failed(voiceResolution.userMessage)
            is VideoVoiceRouter.Resolution.Ready -> voiceResolution
        }

        if (cancelCheck()) {
            return Outcome.Failed("Video creation cancelled.", cancelled = true)
        }

        val templateId = VideoTemplateId.resolve(params.template ?: skillBundle.preferredTemplateId)
        val palette = if (!params.palette.isNullOrBlank()) {
            VideoPalettes.resolve(params.palette)
        } else {
            TemplateRegistry.defaultPaletteFor(templateId)
        }
        val background = resolveBackground(effectiveBgPath, templateId, palette.backgroundColor)

        val scriptInput = VideoScriptInput(
            rawScript = resolvedVoice.exactScript,
            timedWords = resolvedVoice.timedWords,
            durationMs = resolvedVoice.durationMs,
            fps = if (params.fps >= 55) VideoSpec.HIGH_FPS else VideoSpec.DEFAULT_FPS,
            templateId = templateId,
            palette = palette,
            explicitHeadline = params.explicitHeadline,
            watermark = params.watermark,
            background = background
        )

        val videoDir = File(app.filesDir, "artifacts/videos").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(videoDir, "jarvis_${templateId.key}_$stamp.mp4")

        val renderRequest = try {
            TemplateRegistry.buildRenderRequest(
                input = scriptInput,
                outputFile = outFile,
                audio = resolvedVoice.audioSource,
                context = app,
                cancelCheck = cancelCheck,
                onProgress = { pct, _ ->
                    val scaled = (12 + (pct * 0.83f).toInt()).coerceIn(12, 95)
                    onProgress(scaled, "Creating video... $scaled%")
                }
            )
        } catch (t: Throwable) {
            return Outcome.Failed("Template setup failed: ${t.message ?: t.javaClass.simpleName}")
        }

        val renderRes = Mp4VideoRenderer().render(renderRequest)
        return when (renderRes) {
            is VideoRenderResult.Failure -> {
                if (outFile.exists()) runCatching { outFile.delete() }
                Outcome.Failed(renderRes.reason, cancelled = renderRes.cancelled)
            }
            is VideoRenderResult.Success -> {
                onProgress(98, "Saving video to gallery...")
                val pub = GalleryVideoPublisher.publishToGallery(app, renderRes.outputFile, renderRes.outputFile.name)
                val (galleryLoc, galleryWarn) = when (pub) {
                    is GalleryVideoPublisher.PublishOutcome.Saved -> pub.displayLocation to null
                    is GalleryVideoPublisher.PublishOutcome.Failed -> null to pub.reason
                }
                onProgress(100, "Video created!")
                Outcome.Success(
                    mp4File = renderRes.outputFile,
                    durationMs = renderRes.durationMs,
                    templateId = templateId,
                    paletteName = palette.displayName,
                    voiceSource = resolvedVoice.voiceSource,
                    voiceNotice = resolvedVoice.noticeInChat,
                    galleryLocation = galleryLoc,
                    galleryWarning = galleryWarn,
                    exactScript = resolvedVoice.exactScript
                )
            }
        }
    }

    internal fun resolveBackground(
        bgPath: String?,
        templateId: VideoTemplateId,
        paletteBgColor: Int
    ): VideoBackground {
        val clean = bgPath?.trim().orEmpty()
        if (clean.isEmpty()) return VideoBackground.SolidColor(paletteBgColor)
        val f = File(clean)
        if (!f.isFile || !f.canRead() || f.length() <= 0L) {
            return VideoBackground.SolidColor(paletteBgColor)
        }
        val ext = f.extension.lowercase(Locale.ROOT)
        val darken = if (templateId == VideoTemplateId.MARCO_NEON_GLOW) 0.35f else 0.42f
        return if (ext in setOf("mp4", "m4v", "mov", "webm", "3gp")) {
            VideoBackground.VideoFile(f.absolutePath, darkenFraction = darken, loop = true)
        } else {
            VideoBackground.ImageFile(f.absolutePath, darkenFraction = darken)
        }
    }
}
