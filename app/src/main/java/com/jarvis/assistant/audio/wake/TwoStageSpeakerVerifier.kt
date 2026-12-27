package com.jarvis.assistant.audio.wake

import android.content.Context
import com.jarvis.assistant.audio.OwnerVoiceManager
import com.jarvis.assistant.data.preferences.AppPreferences

/**
 * Two-stage owner speaker verification (Section E Phase 2).
 *
 * Stage 1 (Wake phrase, light check): lets the wake ack feel instant (<250ms).
 * Stage 2 (First 2-3s of command, strong confirm): unlocks tools & sensitive actions.
 * On stranger voice: complete silence (never reply or say "voice not recognised") and
 * increment the accept/reject telemetry counter in [WakeSettings].
 *
 * Honest limit: speaker verification is never 100%. Sensitive actions (money, delete,
 * sending messages, unlocking) require strict verification + extra confirmation.
 * Note: CAM++ embedding migration (VoxCeleb EER ~0.73%) requires re-enrollment and
 * is left as an explicit future opt-in requiring user approval.
 */
object TwoStageSpeakerVerifier {

    enum class Stage { WAKE_PHRASE, COMMAND_CONFIRM, ACTIVE_UTTERANCE, SENSITIVE_ACTION }

    data class Decision(
        val accepted: Boolean,
        val distance: Float,
        val threshold: Float,
        val similarityPercent: Int,
        val hasVector: Boolean,
        val stage: Stage
    )

    fun verify(
        context: Context,
        pcmAudio: ByteArray,
        prefs: AppPreferences,
        stage: Stage
    ): Decision {
        val wakeSettings = WakeSettings(context)
        if (!prefs.isOwnerVoiceEnabled || !prefs.hasOwnerVoiceProfile()) {
            return Decision(
                accepted = true,
                distance = 0f,
                threshold = prefs.ownerVoiceThreshold,
                similarityPercent = 100,
                hasVector = false,
                stage = stage
            )
        }

        val isActiveSession = stage == Stage.ACTIVE_UTTERANCE
        val raw = OwnerVoiceManager.verifySpeakerAudio(pcmAudio, prefs, isActiveSession = isActiveSession)
        val stageThreshold = thresholdForStage(prefs.ownerVoiceThreshold, stage)
        val accepted = if (!raw.hasExtractedVector) {
            // Active utterances may fail open on high-energy owner speech; wake/sensitive fail closed.
            isActiveSession && raw.isMatch
        } else {
            raw.distance <= stageThreshold
        }

        if (raw.hasExtractedVector) {
            if (accepted) wakeSettings.recordSpeakerAccept(raw.distance)
            else wakeSettings.recordSpeakerReject(raw.distance)
        } else if (!accepted) {
            wakeSettings.recordSpeakerReject(raw.distance)
        }

        return Decision(
            accepted = accepted,
            distance = raw.distance,
            threshold = stageThreshold,
            similarityPercent = raw.similarityPercent,
            hasVector = raw.hasExtractedVector,
            stage = stage
        )
    }

    /** Verifies a pre-extracted speaker embedding vector (e.g. Vosk `spk`) using stage-scaled thresholds. */
    fun verifyVector(
        context: Context,
        speakerVector: FloatArray,
        prefs: AppPreferences,
        stage: Stage
    ): Decision {
        val wakeSettings = WakeSettings(context)
        if (!prefs.isOwnerVoiceEnabled || !prefs.hasOwnerVoiceProfile()) {
            return Decision(
                accepted = true,
                distance = 0f,
                threshold = prefs.ownerVoiceThreshold,
                similarityPercent = 100,
                hasVector = true,
                stage = stage
            )
        }
        val raw = OwnerVoiceManager.verifySpeakerVector(speakerVector, prefs)
        val stageThreshold = thresholdForStage(prefs.ownerVoiceThreshold, stage)
        val accepted = raw.distance <= stageThreshold
        if (accepted) wakeSettings.recordSpeakerAccept(raw.distance)
        else wakeSettings.recordSpeakerReject(raw.distance)
        return Decision(
            accepted = accepted,
            distance = raw.distance,
            threshold = stageThreshold,
            similarityPercent = raw.similarityPercent,
            hasVector = true,
            stage = stage
        )
    }

    /** Pure-JVM threshold scaling per verification stage. */
    fun thresholdForStage(baseThreshold: Float, stage: Stage): Float = when (stage) {
        Stage.WAKE_PHRASE -> (baseThreshold + 0.04f).coerceAtMost(0.92f)
        Stage.COMMAND_CONFIRM -> baseThreshold
        Stage.ACTIVE_UTTERANCE -> (baseThreshold + 0.06f).coerceAtMost(0.94f)
        Stage.SENSITIVE_ACTION -> (baseThreshold - 0.06f).coerceAtLeast(0.60f)
    }
}
