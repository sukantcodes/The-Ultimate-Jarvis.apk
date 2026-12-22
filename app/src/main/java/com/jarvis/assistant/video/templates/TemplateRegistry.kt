package com.jarvis.assistant.video.templates

import android.content.Context
import com.jarvis.assistant.video.components.TimedWord
import com.jarvis.assistant.video.engine.VideoBackground
import com.jarvis.assistant.video.engine.VideoRenderRequest
import com.jarvis.assistant.video.engine.VideoSceneRenderer
import com.jarvis.assistant.video.engine.AudioInputSource
import java.io.File

/**
 * Central template builder wiring the 3 visual templates cleanly to [VideoSceneRenderer]
 * and [VideoRenderRequest], with strict palette and exact-script validation.
 */
object TemplateRegistry {

    fun resolveBackground(input: VideoScriptInput): VideoBackground {
        return input.background ?: VideoBackground.SolidColor(input.palette.backgroundColor)
    }

    fun buildScene(input: VideoScriptInput, context: Context? = null): VideoSceneRenderer {
        val check = TemplateQualityGate.validate(input)
        require(check.ok) { check.issues.joinToString(" ") }

        return when (input.templateId) {
            VideoTemplateId.MARCO_NEON_GLOW -> MarcoNeonGlowTemplate(input)
            VideoTemplateId.CLEAN_HEADLINE -> CleanHeadlineTemplate(input, context)
            VideoTemplateId.PILL_STACK -> PillStackTemplate(input, context)
        }
    }

    fun buildRenderRequest(
        input: VideoScriptInput,
        outputFile: File,
        audio: AudioInputSource = AudioInputSource.None,
        context: Context? = null,
        cancelCheck: () -> Boolean = { false },
        onProgress: (percent: Int, stage: String) -> Unit = { _, _ -> }
    ): VideoRenderRequest {
        val scene = buildScene(input, context)
        return VideoRenderRequest(
            outputFile = outputFile,
            durationMs = input.durationMs,
            fps = input.fps,
            background = resolveBackground(input),
            audio = audio,
            scene = scene,
            cancelCheck = cancelCheck,
            onProgress = onProgress
        )
    }

    /** Generates proportional even word timings when testing or rendering silent text-only previews. */
    fun buildProportionalTimings(script: String, totalDurationMs: Long): List<TimedWord> {
        val words = script.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty() || totalDurationMs <= 0L) return emptyList()
        val weights = words.map { it.length.coerceAtLeast(3).toDouble() }
        val totalWeight = weights.sum().coerceAtLeast(1.0)
        var cursor = 0.0
        return words.mapIndexed { idx, w ->
            val start = ((cursor / totalWeight) * totalDurationMs).toLong()
            cursor += weights[idx]
            val end = if (idx == words.lastIndex) totalDurationMs
            else ((cursor / totalWeight) * totalDurationMs).toLong().coerceAtLeast(start + 120L)
            TimedWord(text = w, startMs = start, endMs = end)
        }
    }
}
