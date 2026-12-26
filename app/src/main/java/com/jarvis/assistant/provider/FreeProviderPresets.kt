package com.jarvis.assistant.provider

import java.util.Locale

/**
 * Metadata for a curated free-tier AI provider preset shown inside the Custom AI Provider editor.
 *
 * Pure Kotlin (no Android types) so every endpoint URL and invariant can be validated in unit tests.
 * No model IDs are stored here: JARVIS always discovers live models from the provider itself.
 */
data class FreeProviderPreset(
    val id: String,
    val name: String,
    val tagline: String,
    val tierBadge: String,
    val freeAllowance: String,
    val baseUrl: String,
    val protocol: ProviderProtocol = ProviderProtocol.OPENAI_COMPATIBLE,
    val authMethod: AuthMethod = AuthMethod.BEARER,
    val apiKeyUrl: String,
    val websiteUrl: String,
    val keyPrefixHint: String = "",
    val modelFilterHint: String = "",
    val featured: Boolean = false,
    val noCardRequired: Boolean = true,
    val requiresBaseUrlEdit: Boolean = false,
    val steps: List<String>,
    val tip: String = ""
)

/**
 * Verified catalog of free-tier endpoints compatible with JARVIS Custom AI Providers.
 * Free quotas and model lineups are set by each provider and can change over time.
 */
object FreeProviderCatalog {

    val all: List<FreeProviderPreset> = listOf(
        FreeProviderPreset(
            id = "token_harbor",
            name = "Token Harbor",
            tagline = "Unified gateway · Free frontier & flash routes",
            tierBadge = "FREE · ROLLING 7D",
            freeAllowance = "Free \$0 plan with a rolling 7-day usage allowance (~60 RPM / 1,800 req/hr). No credit card or phone verification needed for rotating :free models (e.g., DeepSeek, MiMo, TH-Rudder).",
            baseUrl = "https://tokenharbor.ai/v1",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://tokenharbor.ai/dashboard/api-keys",
            websiteUrl = "https://tokenharbor.ai/",
            keyPrefixHint = "thk_live_…",
            modelFilterHint = ":free",
            featured = true,
            noCardRequired = true,
            steps = listOf(
                "Open Token Harbor and sign up for a free account (no credit card needed).",
                "Verify your email address from the confirmation email (avoids 403 email_verification_required errors).",
                "In the Dashboard, enable the free models you want to use.",
                "Go to Dashboard → API Keys, generate a Universal Key (thk_live_…), and copy it.",
                "Paste the key in the API key field below, tap \"Fetch / refresh models\", and select a model ending in :free."
            ),
            tip = "Free routes must be opted into in the Token Harbor dashboard and may retain prompts for diagnostics and model improvement."
        ),
        FreeProviderPreset(
            id = "nvidia_nim",
            name = "NVIDIA NIM",
            tagline = "build.nvidia.com · DeepSeek, Llama, Kimi & GLM",
            tierBadge = "FREE · ~40 RPM",
            freeAllowance = "Free serverless developer tier with no credit card required (~40 requests/minute across 30–80+ hosted open-weight models including DeepSeek, Llama, Kimi, and GLM).",
            baseUrl = "https://integrate.api.nvidia.com/v1",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://build.nvidia.com/settings",
            websiteUrl = "https://build.nvidia.com/",
            keyPrefixHint = "nvapi-…",
            featured = true,
            noCardRequired = true,
            steps = listOf(
                "Open NVIDIA Build (build.nvidia.com) and sign in or create a free NVIDIA Developer account.",
                "Open Settings → API Keys (or open any model page and tap \"Get API Key\").",
                "Generate a new API key (starts with nvapi-…) and copy it right away.",
                "Paste the key below, tap \"Fetch / refresh models\", and pick a model."
            ),
            tip = "No billing card is attached on the free developer tier, so hitting the limit returns HTTP 429 instead of charging you. Live model slugs rotate periodically."
        ),
        FreeProviderPreset(
            id = "google_ai_studio_openai",
            name = "Google AI Studio (OpenAI)",
            tagline = "Gemini Flash & Gemma via OpenAI endpoint",
            tierBadge = "FREE · HIGH USAGE",
            freeAllowance = "Broad ongoing free tier with no credit card required. Great reasoning, long context windows, and Gemini Flash + Gemma models.",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://aistudio.google.com/apikey",
            websiteUrl = "https://aistudio.google.com/",
            keyPrefixHint = "AIza…",
            featured = true,
            noCardRequired = true,
            steps = listOf(
                "Open Google AI Studio and sign in with your Google account.",
                "Tap \"Create API key\" and pick or create a Google Cloud project.",
                "Copy the generated AIza… API key.",
                "Paste the key below, tap \"Fetch / refresh models\", and select a Gemini Flash or Gemma model."
            ),
            tip = "Free-tier prompts may be used by Google to improve its products. Want real-time Live WebSocket voice? Pick the \"Google AI Studio (Live Voice)\" preset instead."
        ),
        FreeProviderPreset(
            id = "google_ai_studio_gemini",
            name = "Google AI Studio (Live Voice)",
            tagline = "Native Gemini protocol + Live WebSocket",
            tierBadge = "FREE · LIVE VOICE",
            freeAllowance = "Same generous Google AI Studio free tier, configured with the native Gemini protocol and x-goog-api-key header for Live WebSocket voice sessions.",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            protocol = ProviderProtocol.GEMINI,
            authMethod = AuthMethod.X_GOOG_API_KEY,
            apiKeyUrl = "https://aistudio.google.com/apikey",
            websiteUrl = "https://aistudio.google.com/",
            keyPrefixHint = "AIza…",
            featured = false,
            noCardRequired = true,
            steps = listOf(
                "Open Google AI Studio and sign in with your Google account.",
                "Tap \"Create API key\" and copy your AIza… key.",
                "Paste it below (protocol is pre-set to Gemini-compatible with x-goog-api-key).",
                "Tap \"Fetch / refresh models\" and choose a Gemini model."
            ),
            tip = "Best choice if you want real-time two-way audio voice sessions over Gemini Live WebSocket."
        ),
        FreeProviderPreset(
            id = "groq",
            name = "Groq",
            tagline = "Ultra-fast LPU inference + Whisper STT",
            tierBadge = "FREE · ULTRA FAST",
            freeAllowance = "Free tier with no credit card required and near-instant token speed. Typical free limits are ~10–30 RPM, 100–1,000 RPD, ~8K TPM, and ~200K TPD depending on the model.",
            baseUrl = "https://api.groq.com/openai/v1",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://console.groq.com/keys",
            websiteUrl = "https://console.groq.com/",
            keyPrefixHint = "gsk_…",
            featured = true,
            noCardRequired = true,
            steps = listOf(
                "Open Groq Console and sign in with Google, GitHub, or email.",
                "Open API Keys and tap \"Create API Key\".",
                "Give the key a name (for example \"Jarvis\") and copy the gsk_… value immediately.",
                "Paste it below, tap \"Fetch / refresh models\", and select an available model."
            ),
            tip = "Check Settings → Limits in Groq Console for exact per-model quotas. You can also enter a Whisper model ID under Advanced settings for turn-based voice."
        ),
        FreeProviderPreset(
            id = "cerebras",
            name = "Cerebras Inference",
            tagline = "Wafer-scale high-speed open-weight models",
            tierBadge = "FREE · ~1M TOK/DAY",
            freeAllowance = "Free developer tier / trial with wafer-scale throughput (up to ~1M tokens/day and ~30 RPM on select open-weight models; context window caps may apply on free access).",
            baseUrl = "https://api.cerebras.ai/v1",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://cloud.cerebras.ai/",
            websiteUrl = "https://cloud.cerebras.ai/",
            featured = true,
            noCardRequired = true,
            steps = listOf(
                "Open Cerebras Cloud (cloud.cerebras.ai) and sign up for a developer account.",
                "Open the API Keys section from the dashboard sidebar.",
                "Create a new API key and copy it.",
                "Paste the key below, tap \"Fetch / refresh models\", and choose a model."
            ),
            tip = "Cerebras updates its free tier vs. trial terms periodically — check your dashboard plan status and rate limits after signing in."
        ),
        FreeProviderPreset(
            id = "openrouter",
            name = "OpenRouter",
            tagline = "Multi-model router · Dozens of :free models",
            tierBadge = "FREE · 50 REQ/DAY",
            freeAllowance = "No credit card required. Free :free models allow 50 requests/day & 20 RPM (permanently rises to 1,000 requests/day after \$10 in lifetime credits).",
            baseUrl = "https://openrouter.ai/api/v1",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://openrouter.ai/keys",
            websiteUrl = "https://openrouter.ai/",
            keyPrefixHint = "sk-or-v1-…",
            modelFilterHint = ":free",
            featured = true,
            noCardRequired = true,
            steps = listOf(
                "Open OpenRouter and sign up with Google, GitHub, or email.",
                "Visit Keys (openrouter.ai/keys) and tap \"Create Key\".",
                "Copy the sk-or-v1-… API key.",
                "Paste it below, tap \"Fetch / refresh models\", filter by \":free\", and pick a model."
            ),
            tip = "You can also enter \"openrouter/free\" manually to auto-route across currently available free models. Failed calls count toward the daily cap (resets 00:00 UTC)."
        ),
        FreeProviderPreset(
            id = "mistral",
            name = "Mistral AI",
            tagline = "La Plateforme · Mistral Small, Nemo & Codestral",
            tierBadge = "FREE MODE",
            freeAllowance = "New accounts start automatically in Free mode (no credit card required) with monthly included usage limits and prototype RPM/TPM caps.",
            baseUrl = "https://api.mistral.ai/v1",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://console.mistral.ai/api-keys",
            websiteUrl = "https://console.mistral.ai/",
            featured = true,
            noCardRequired = true,
            steps = listOf(
                "Open Mistral Console (console.mistral.ai) and create an account.",
                "Select the Free plan / workspace (no card required).",
                "Go to API Keys → \"Create new key\" and copy it.",
                "Paste it below, tap \"Fetch / refresh models\", and select a Mistral or Codestral model."
            ),
            tip = "Execution pauses cleanly once the monthly Free allowance is reached unless you explicitly opt into pay-as-you-go billing."
        ),
        FreeProviderPreset(
            id = "sambanova",
            name = "SambaNova Cloud",
            tagline = "DeepSeek, Llama 3.3 70B & GPT-OSS on RDU",
            tierBadge = "FREE · 200K TOK/DAY",
            freeAllowance = "Free tier with no credit card required (~20 RPM, 20 RPD, and 200K tokens/day per model) — useful as a fast secondary backup for large open-weight models.",
            baseUrl = "https://api.sambanova.ai/v1",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://cloud.sambanova.ai/apis",
            websiteUrl = "https://cloud.sambanova.ai/",
            featured = false,
            noCardRequired = true,
            steps = listOf(
                "Open SambaNova Cloud (cloud.sambanova.ai/apis) and create a free account.",
                "In the APIs tab, tap \"Create new API key\".",
                "Copy the key and paste it below.",
                "Tap \"Fetch / refresh models\" and pick an available model."
            ),
            tip = "Because free limits are 20 requests/day per model, SambaNova works best for targeted high-intelligence queries or as a Work Routing backup."
        ),
        FreeProviderPreset(
            id = "cohere",
            name = "Cohere (OpenAI Mode)",
            tagline = "Trial key · Command model series",
            tierBadge = "FREE · ~1K CALLS/MO",
            freeAllowance = "Free Trial key with no credit card required (~1,000 API calls/month for non-commercial prototyping and testing) via Cohere's OpenAI compatibility layer.",
            baseUrl = "https://api.cohere.ai/compatibility/v1",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://dashboard.cohere.com/api-keys",
            websiteUrl = "https://dashboard.cohere.com/",
            featured = false,
            noCardRequired = true,
            steps = listOf(
                "Open Cohere Dashboard (dashboard.cohere.com) and sign up for free.",
                "Go to API Keys and copy your Trial key (or create a new one).",
                "Paste it below — the OpenAI compatibility endpoint is pre-filled.",
                "Tap \"Fetch / refresh models\" and choose a Command model."
            ),
            tip = "Trial keys are intended for personal evaluation and prototyping, not commercial production traffic."
        ),
        FreeProviderPreset(
            id = "siliconflow",
            name = "SiliconFlow (Global)",
            tagline = "DeepSeek, Qwen & GLM open-weight hosting",
            tierBadge = "FREE MODELS",
            freeAllowance = "OpenAI-compatible cloud hosting select zero-cost open-source models (Qwen, DeepSeek, GLM) after account verification with no upfront card.",
            baseUrl = "https://api.siliconflow.com/v1",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://cloud.siliconflow.com/",
            websiteUrl = "https://cloud.siliconflow.com/",
            featured = false,
            noCardRequired = true,
            steps = listOf(
                "Open SiliconFlow Cloud (cloud.siliconflow.com) and register (account verification may be requested).",
                "Navigate to API Keys in the dashboard and create a new key.",
                "Copy the key and paste it below.",
                "Tap \"Fetch / refresh models\" and pick a model marked Free on your SiliconFlow dashboard."
            ),
            tip = "Free model availability and throughput vary with server load; check the SiliconFlow pricing page for which models are currently \$0."
        ),
        FreeProviderPreset(
            id = "cloudflare_workers_ai",
            name = "Cloudflare Workers AI",
            tagline = "Edge serverless AI · Replace Account ID",
            tierBadge = "FREE · 10K NEURONS/D",
            freeAllowance = "Permanent free allocation of 10,000 Neurons/day (resets 00:00 UTC) with no credit card required — ideal for lightweight daily assistant tasks.",
            baseUrl = "https://api.cloudflare.com/client/v4/accounts/YOUR_ACCOUNT_ID/ai/v1",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://dash.cloudflare.com/",
            websiteUrl = "https://developers.cloudflare.com/workers-ai/",
            featured = false,
            noCardRequired = true,
            requiresBaseUrlEdit = true,
            steps = listOf(
                "Open Cloudflare Dashboard (dash.cloudflare.com) and sign in or create a free account.",
                "Copy your Account ID from the dashboard URL or Workers & Pages sidebar.",
                "Replace YOUR_ACCOUNT_ID in the Base URL field below with your real Account ID.",
                "Go to My Profile → API Tokens → Create Token (grant Workers AI Read/Edit) and copy it.",
                "Paste the token below, tap \"Fetch / refresh models\", and select a free-eligible model."
            ),
            tip = "Hard stop when 10,000 daily Neurons are exhausted, so there are no surprise charges on the Free plan."
        ),
        FreeProviderPreset(
            id = "pollinations",
            name = "Pollinations.ai",
            tagline = "Simple OpenAI-compatible free gateway",
            tierBadge = "FREE · NO CARD",
            freeAllowance = "Free developer gateway with optional sk_… API keys for expanded model catalogs and higher throughput. No credit card required.",
            baseUrl = "https://gen.pollinations.ai/v1",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = AuthMethod.BEARER,
            apiKeyUrl = "https://enter.pollinations.ai/",
            websiteUrl = "https://pollinations.ai/",
            keyPrefixHint = "sk_…",
            featured = false,
            noCardRequired = true,
            steps = listOf(
                "Open enter.pollinations.ai and sign in to generate a free sk_… API key.",
                "Copy the API key and paste it below (or switch Authentication to \"No authentication\" if testing public access).",
                "Tap \"Fetch / refresh models\" and choose an available model."
            ),
            tip = "Best suited for casual experiments and quick prototyping — avoid sending private or sensitive data."
        )
    )

    fun featured(): List<FreeProviderPreset> = all.filter { it.featured }

    fun byId(id: String?): FreeProviderPreset? =
        id?.takeIf { it.isNotBlank() }?.let { key -> all.firstOrNull { it.id == key } }

    fun byBaseUrl(rawUrl: String?): FreeProviderPreset? {
        if (rawUrl.isNullOrBlank()) return null
        val normalized = (ProviderUrl.validateBase(rawUrl) as? ProviderUrl.Check.Ok)?.url ?: return null
        return all.firstOrNull { !it.requiresBaseUrlEdit && it.baseUrl.equals(normalized, ignoreCase = true) }
    }

    fun search(query: String): List<FreeProviderPreset> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return all
        return all.filter { preset ->
            preset.name.lowercase(Locale.ROOT).contains(q) ||
                preset.tagline.lowercase(Locale.ROOT).contains(q) ||
                preset.tierBadge.lowercase(Locale.ROOT).contains(q) ||
                preset.freeAllowance.lowercase(Locale.ROOT).contains(q) ||
                preset.baseUrl.lowercase(Locale.ROOT).contains(q)
        }
    }
}
