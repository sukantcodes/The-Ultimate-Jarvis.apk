package com.jarvis.assistant.study.coding

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Saves and restores a [LiveCodingSession] as compact JSON, in the same spirit as StudyLessonCodec.
 * Only the small, restorable state is stored; the lesson and challenge are regenerated on load.
 */
object LiveCodingSessionCodec {

    const val VERSION = 1

    fun toJson(s: LiveCodingSession): String {
        val o = JsonObject()
        o.addProperty("v", VERSION)
        o.addProperty("id", s.sessionId)
        o.addProperty("request", s.originalRequest)
        o.addProperty("language", s.language)
        o.addProperty("concept", s.concept)
        o.addProperty("mode", s.mode.name)
        o.addProperty("phase", s.phase.name)
        o.addProperty("studentCode", s.studentCode)
        o.addProperty("completedSegments", s.completedSegments)
        o.addProperty("challengeSolved", s.challengeSolved)
        o.addProperty("challengeKey", s.challengeKey)
        return o.toString()
    }

    fun fromJson(json: String): LiveCodingSession? = try {
        val o = JsonParser.parseString(json).asJsonObject
        LiveCodingSession(
            sessionId = o.get("id").asString,
            originalRequest = o.get("request")?.asString ?: "",
            language = o.get("language")?.asString ?: "",
            concept = o.get("concept")?.asString ?: ""
        ).apply {
            mode = runCatching { LiveCodingMode.valueOf(o.get("mode").asString) }.getOrDefault(LiveCodingMode.GUIDED)
            phase = runCatching { LiveCodingPhase.valueOf(o.get("phase").asString) }.getOrDefault(LiveCodingPhase.TEACHING)
            studentCode = o.get("studentCode")?.asString ?: ""
            completedSegments = o.get("completedSegments")?.asInt ?: 0
            challengeSolved = o.get("challengeSolved")?.asBoolean ?: false
            challengeKey = o.get("challengeKey")?.asString ?: ""
        }
    } catch (_: Exception) {
        null
    }
}
