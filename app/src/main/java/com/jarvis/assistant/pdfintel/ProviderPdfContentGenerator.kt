package com.jarvis.assistant.pdfintel

import com.jarvis.assistant.provider.ChatClientFactory
import com.jarvis.assistant.provider.ChatEvent
import com.jarvis.assistant.provider.ChatMessage
import com.jarvis.assistant.provider.ChatRequest
import com.jarvis.assistant.provider.ChatResolution
import com.jarvis.assistant.provider.ChatRole
import com.jarvis.assistant.provider.HttpTransport
import com.jarvis.assistant.provider.ProviderException
import com.jarvis.assistant.provider.ProviderProtocol
import com.jarvis.assistant.provider.ProviderRuntime
import kotlinx.coroutines.flow.collect

/**
 * Content step on the app's existing provider architecture: whichever provider the chat resolves (built-in Gemini or a custom provider)
 * is used, with its own key handling, rotation and error classification. Nothing here is Gemini-specific.
 */
class ProviderPdfContentGenerator(
    private val resolve: () -> ChatResolution,
    private val transport: HttpTransport = ProviderRuntime.transport(),
) : PdfContentGenerator {

    override suspend fun generate(prompt: String): String {
        val provider = when (val r = resolve()) {
            is ChatResolution.Ready -> r.provider
            is ChatResolution.Blocked -> throw PdfGenerationException(r.reason, retryable = false)
            ChatResolution.NotActive -> throw PdfGenerationException("No AI provider is ready. Add an API key in Settings.", retryable = false)
        }
        val client = ChatClientFactory.create(provider.protocol, transport)
        val request = ChatRequest(
            provider = provider,
            system = "You are JARVIS's PDF content engine. Reply with the single JSON object described in the output contract and nothing else.",
            messages = listOf(ChatMessage(ChatRole.USER, prompt)),
            // Long documents must not be cut off by a small default limit; other protocols keep the provider's own setting.
            maxTokens = if (provider.protocol == ProviderProtocol.GEMINI) provider.maxTokens ?: 32_000 else null,
        )
        val text = StringBuilder()
        try {
            client.stream(request).collect { if (it is ChatEvent.Delta) text.append(it.text) }
        } catch (e: ProviderException) {
            throw PdfGenerationException(e.error.message, retryable = e.error.isTransient, cause = e)
        }
        if (text.isBlank()) throw PdfGenerationException("The AI model returned an empty answer.", retryable = true)
        return text.toString()
    }
}
