package com.jarvis.assistant.mindfresh.play.ui

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.provider.ChatClientFactory
import com.jarvis.assistant.provider.ChatMessage
import com.jarvis.assistant.provider.ChatRequest
import com.jarvis.assistant.provider.ChatResolution
import com.jarvis.assistant.provider.ChatRole
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.provider.WorkCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * The live brain behind JARVIS's in-game chat: the AI the person already uses (their custom provider, else Gemini with the
 * built-in key). It needs internet; every failure returns null so the caller can fall back to the offline tutor.
 */
object GameChatClient {
    private val http = OkHttpClient.Builder().addInterceptor(com.jarvis.assistant.network.NetworkGuard.shared).callTimeout(18, java.util.concurrent.TimeUnit.SECONDS)
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .build()

    suspend fun reply(context: Context, system: String, user: String, maxTokens: Int = 400, timeoutMs: Long = 14_000L): String? =
        try {
            withTimeout(timeoutMs) { ask(context.applicationContext, system, user, maxTokens) }
        } catch (_: TimeoutCancellationException) {
            null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }

    private suspend fun ask(app: Context, system: String, user: String, maxTokens: Int): String? = withContext(Dispatchers.IO) {
        try {
            val res = ProviderRuntime.manager(app).resolveChat(WorkCategory.CHAT)
            if (res is ChatResolution.Ready) {
                val client = ChatClientFactory.create(res.provider.protocol, ProviderRuntime.transport())
                val out = client.complete(ChatRequest(res.provider, system, listOf(ChatMessage(ChatRole.USER, user)), maxTokens = maxTokens))
                if (out.text.isNotBlank()) return@withContext out.text.trim()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) { }
        val key = try { JarvisApp.instance.preferences.apiKey } catch (_: Throwable) { "" }
        if (key.isBlank()) return@withContext null
        gemini(key, system, user, maxTokens)
    }

    private fun gemini(key: String, system: String, user: String, maxTokens: Int): String? {
        val body = JsonObject().apply {
            add("systemInstruction", JsonObject().apply {
                add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", system) }) })
            })
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("role", "user")
                    add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", user) }) })
                })
            })
        }
        val primaryModel = com.jarvis.assistant.study.ai.GeminiModels.DEFAULT_FLASH_MODEL
        val fallbackModel = com.jarvis.assistant.study.ai.GeminiModels.FALLBACK_FLASH_MODEL
        fun buildReq(model: String): Request {
            val reqBody = JsonObject().apply {
                add("systemInstruction", body.get("systemInstruction"))
                add("contents", body.get("contents"))
                add("generationConfig", JsonObject().apply {
                    if (!com.jarvis.assistant.study.ai.GeminiModels.usesDeprecatedSamplingParams(model)) {
                        addProperty("temperature", 0.9)
                    }
                    addProperty("maxOutputTokens", maxTokens)
                    if (com.jarvis.assistant.study.ai.GeminiModels.supportsMinimalThinkingLevel(model)) {
                        add("thinkingConfig", JsonObject().apply { addProperty("thinkingLevel", "minimal") })
                    } else if (model.startsWith("gemini-2.5") && !model.contains("pro", ignoreCase = true)) {
                        add("thinkingConfig", JsonObject().apply { addProperty("thinkingBudget", 0) })
                    }
                })
            }
            return Request.Builder()
                .url(com.jarvis.assistant.study.ai.GeminiModels.generateContentUrl(model = model))
                .header("x-goog-api-key", key)
                .post(reqBody.toString().toRequestBody("application/json".toMediaType()))
                .build()
        }
        var resp = http.newCall(buildReq(primaryModel)).execute()
        if (resp.code == 404 && primaryModel != fallbackModel) {
            resp.close()
            resp = http.newCall(buildReq(fallbackModel)).execute()
        }
        resp.use { response ->
            if (!response.isSuccessful) return null
            val root = JsonParser.parseString(response.body?.string().orEmpty()).asJsonObject
            val parts = root.getAsJsonArray("candidates")?.get(0)?.asJsonObject
                ?.getAsJsonObject("content")?.getAsJsonArray("parts") ?: return null
            val sb = StringBuilder()
            for (p in parts) p.asJsonObject.get("text")?.let { sb.append(it.asString) }
            return sb.toString().trim().ifBlank { null }
        }
    }
}
