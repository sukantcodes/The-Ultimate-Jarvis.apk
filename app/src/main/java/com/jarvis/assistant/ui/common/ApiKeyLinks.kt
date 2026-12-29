package com.jarvis.assistant.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import com.jarvis.assistant.R
import com.jarvis.assistant.provider.FreeProviderCatalog
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.util.ThemeManager

/**
 * Shared direct-link registry & accessible link builder for every API-key, token,
 * and Termux download entry point in JARVIS.
 *
 * All links use a crisp, readable blue ink harmonized against the active theme surface
 * (so links stay legible in both light and dark themes) with an up-right arrow (`↗`)
 * and strict 48dp minimum touch targets.
 */
object ApiKeyLinks {
    const val GEMINI = "https://aistudio.google.com/apikey"
    const val GROQ = "https://console.groq.com/keys"
    const val ELEVENLABS = "https://elevenlabs.io/app/settings/api-keys"
    const val GITHUB_PAT = "https://github.com/settings/tokens/new?scopes=repo,workflow,read:org"
    const val CLOUDFLARE_TOKENS = "https://dash.cloudflare.com/profile/api-tokens"
    const val CLOUDFLARE_DASH = "https://dash.cloudflare.com/"
    const val GOOGLE_CSE_KEY = "https://console.cloud.google.com/apis/credentials"
    const val GOOGLE_CSE_CX = "https://programmablesearchengine.google.com/controlpanel/all"
    const val CLOUDFLARE_TURN = "https://developers.cloudflare.com/realtime/turn/"
    const val METERED_OPEN_RELAY = "https://www.metered.ca/tools/openrelay/"
    const val MCP_DOCS = "https://modelcontextprotocol.io/docs/learn/architecture"
    const val TERMUX_FDROID = "https://f-droid.org/en/packages/com.termux/"
    const val TERMUX_GITHUB = "https://github.com/termux/termux-app/releases/latest"
    const val TERMUX_BOOT_FDROID = "https://f-droid.org/en/packages/com.termux.boot/"

    /**
     * Resolves an official API-key / token page for any built-in provider ID, custom provider
     * URL/name, or MCP catalog connector key.
     */
    fun providerKeyUrl(providerId: String, name: String = "", baseUrl: String = ""): Pair<String, String>? {
        val hay = "$providerId $name $baseUrl".lowercase()
        when {
            providerId.equals("gemini", true) || "generativelanguage.googleapis.com" in hay || "gemini" in hay ->
                return "Get Gemini API key ↗" to GEMINI
            providerId.equals("groq", true) || "api.groq.com" in hay || "groq" in hay ->
                return "Get Groq API key ↗" to GROQ
            providerId.equals("elevenlabs", true) || "elevenlabs.io" in hay ->
                return "Get ElevenLabs API key ↗" to ELEVENLABS
            "openrouter.ai" in hay -> return "Get OpenRouter API key ↗" to "https://openrouter.ai/keys"
            "openai.com" in hay -> return "Get OpenAI API key ↗" to "https://platform.openai.com/api-keys"
            "anthropic.com" in hay -> return "Get Anthropic API key ↗" to "https://console.anthropic.com/settings/keys"
            "mistral.ai" in hay -> return "Get Mistral API key ↗" to "https://console.mistral.ai/api-keys"
            "deepseek.com" in hay -> return "Get DeepSeek API key ↗" to "https://platform.deepseek.com/api_keys"
            "nvidia.com" in hay -> return "Get NVIDIA API key ↗" to "https://build.nvidia.com/settings"
            "together.xyz" in hay || "together.ai" in hay -> return "Get Together API key ↗" to "https://api.together.xyz/settings/api-keys"
            "cohere" in hay -> return "Get Cohere API key ↗" to "https://dashboard.cohere.com/api-keys"
            "cerebras" in hay -> return "Get Cerebras API key ↗" to "https://cloud.cerebras.ai/"
            "huggingface" in hay -> return "Get Hugging Face token ↗" to "https://huggingface.co/settings/tokens"
            "github.com" in hay -> return "Get GitHub token ↗" to GITHUB_PAT
        }
        val preset = FreeProviderCatalog.all.firstOrNull {
            it.id.equals(providerId, true) ||
                (baseUrl.isNotBlank() && it.baseUrl.equals(baseUrl.trimEnd('/'), true)) ||
                (name.isNotBlank() && it.name.equals(name, true))
        }
        if (preset != null && preset.apiKeyUrl.startsWith("https://")) {
            return "Get ${preset.name} API key ↗" to preset.apiKeyUrl
        }
        return null
    }

    /** Maps MCP catalog connectors to their official token/API-key settings page. */
    fun mcpTokenUrl(key: String, label: String, url: String = ""): Pair<String, String> {
        val k = key.lowercase()
        val u = url.lowercase()
        return when {
            k == "notion" || "notion.com" in u -> "Get Notion integration token ↗" to "https://www.notion.so/profile/integrations"
            k == "linear" || "linear.app" in u -> "Get Linear API key ↗" to "https://linear.app/settings/api"
            k == "gitlab" || "gitlab.com" in u -> "Get GitLab token ↗" to "https://gitlab.com/-/user_settings/personal_access_tokens"
            k == "sentry" || "sentry.dev" in u -> "Get Sentry auth token ↗" to "https://sentry.io/settings/account/api/auth-tokens/"
            k == "github" || "github.com" in u -> "Get GitHub token ↗" to GITHUB_PAT
            k == "slack" || "slack.com" in u -> "Open Slack API apps ↗" to "https://api.slack.com/apps"
            k == "asana" || "asana.com" in u -> "Get Asana token ↗" to "https://app.asana.com/0/my-apps"
            k == "clickup" || "clickup.com" in u -> "Get ClickUp API token ↗" to "https://app.clickup.com/settings/apps"
            k == "todoist" || "todoist.net" in u -> "Get Todoist API token ↗" to "https://app.todoist.com/app/settings/integrations/developer"
            k == "airtable" || "airtable.com" in u -> "Get Airtable token ↗" to "https://airtable.com/create/tokens"
            k == "atlassian" || "atlassian.com" in u -> "Get Atlassian API token ↗" to "https://id.atlassian.com/manage-profile/security/api-tokens"
            k == "vercel" || "vercel.com" in u -> "Get Vercel token ↗" to "https://vercel.com/account/tokens"
            k == "supabase" || "supabase.com" in u -> "Get Supabase access token ↗" to "https://supabase.com/dashboard/account/tokens"
            k == "netlify" || "netlify.com" in u -> "Get Netlify token ↗" to "https://app.netlify.com/user/applications#personal-access-tokens"
            k == "render" || "render.com" in u -> "Get Render API key ↗" to "https://dashboard.render.com/u/settings#api-keys"
            k == "railway" || "railway.com" in u -> "Get Railway token ↗" to "https://railway.com/account/tokens"
            k.startsWith("cloudflare") || "cloudflare.com" in u -> "Get Cloudflare API token ↗" to CLOUDFLARE_TOKENS
            k == "neon" || "neon.tech" in u -> "Get Neon API key ↗" to "https://console.neon.tech/app/settings/api-keys"
            k == "upstash" || "upstash.com" in u -> "Open Upstash console ↗" to "https://console.upstash.com/"
            k == "turso" || "turso.ai" in u -> "Open Turso dashboard ↗" to "https://app.turso.tech/"
            k == "openrouter" || "openrouter.ai" in u -> "Get OpenRouter API key ↗" to "https://openrouter.ai/keys"
            k == "huggingface" || "huggingface.co" in u -> "Get Hugging Face token ↗" to "https://huggingface.co/settings/tokens"
            k == "exa" || "exa.ai" in u -> "Get Exa API key ↗" to "https://dashboard.exa.ai/api-keys"
            k == "firecrawl" || "firecrawl.dev" in u -> "Get Firecrawl API key ↗" to "https://www.firecrawl.dev/app/api-keys"
            k == "tavily" || "tavily.com" in u -> "Get Tavily API key ↗" to "https://app.tavily.com/home"
            k == "stripe" || "stripe.com" in u -> "Get Stripe API key ↗" to "https://dashboard.stripe.com/apikeys"
            k == "resend" || "resend.com" in u -> "Get Resend API key ↗" to "https://resend.com/api-keys"
            k == "figma" || "figma.com" in u -> "Get Figma token ↗" to "https://www.figma.com/developers/api#access-tokens"
            k == "zapier" || "zapier.com" in u -> "Open Zapier MCP portal ↗" to "https://mcp.zapier.com/"
            k == "posthog" || "posthog.com" in u -> "Get PostHog API key ↗" to "https://app.posthog.com/settings/user-api-keys"
            k == "pagerduty" || "pagerduty.com" in u -> "Get PagerDuty API key ↗" to "https://support.pagerduty.com/main/docs/api-access-keys"
            k == "clerk" || "clerk.com" in u -> "Open Clerk dashboard ↗" to "https://dashboard.clerk.com/"
            k == "hubspot" || "hubspot.com" in u -> "Open HubSpot integrations ↗" to "https://app.hubspot.com/"
            k == "webflow" || "webflow.com" in u -> "Open Webflow API tokens ↗" to "https://webflow.com/dashboard"
            k == "paypal" || "paypal.com" in u -> "Open PayPal Developer keys ↗" to "https://developer.paypal.com/dashboard/applications"
            k == "square" || "squareup.com" in u -> "Open Square Developer keys ↗" to "https://developer.squareup.com/apps"
            else -> "Open $label docs / settings ↗" to MCP_DOCS
        }
    }

    /** Readable blue link color derived via theme surface harmony (works on light & dark themes). */
    fun linkColor(context: Context): Int {
        val baseBlue = context.resources.getColor(R.color.set_accent_ai, context.theme)
        return ChatThemeColors.readableOnBase(context, baseBlue)
    }

    fun openUrl(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "No browser app found to open $url", Toast.LENGTH_LONG).show()
        }
    }

    /** Creates an accessible 48dp clickable blue link with `↗` arrow. */
    fun createLinkView(context: Context, label: String, url: String): TextView {
        val dp = { v: Int -> (v * context.resources.displayMetrics.density).toInt() }
        val tv = TypedValue()
        val rippleBg = if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) tv.resourceId else 0
        val arrowLabel = if (label.contains("↗")) label else "$label ↗"
        return TextView(context).apply {
            text = arrowLabel
            textSize = 13f
            typeface = Typeface.create(typeface, Typeface.BOLD)
            setTextColor(linkColor(context))
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(8), dp(4))
            isClickable = true
            isFocusable = true
            if (rippleBg != 0) setBackgroundResource(rippleBg)
            contentDescription = "$arrowLabel (opens in browser)"
            setOnClickListener { openUrl(context, url) }
        }
    }

    /** Ensures `ThemeManager` stays responsive when dialogs reuse existing link buttons. */
    fun accentLinkFallback(): Int = ThemeManager.getThemeAccentColor()
}
