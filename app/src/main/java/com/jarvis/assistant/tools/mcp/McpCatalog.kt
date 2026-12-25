package com.jarvis.assistant.tools.mcp

import androidx.annotation.DrawableRes
import com.jarvis.assistant.R

/** Apps offered in Connectors with their official remote MCP server. Sign-in support is checked live on tap. */
object McpCatalog {
    data class App(val key: String, val name: String, val url: String, val about: String, @DrawableRes val logo: Int)

    val APPS = listOf(
        App("notion", "Notion", "https://mcp.notion.com/mcp", "Pages aur databases", R.drawable.ic_conn_notion),
        App("linear", "Linear", "https://mcp.linear.app/mcp", "Issues aur projects", R.drawable.ic_conn_linear),
        App("atlassian", "Jira & Confluence", "https://mcp.atlassian.com/v2/mcp", "Atlassian tickets aur docs", R.drawable.ic_conn_atlassian),
        App("sentry", "Sentry", "https://mcp.sentry.dev/mcp", "App crashes aur errors", R.drawable.ic_conn_sentry),
        App("supabase", "Supabase", "https://mcp.supabase.com/mcp", "Database aur projects", R.drawable.ic_conn_supabase),
        App("neon", "Neon", "https://mcp.neon.tech/mcp", "Postgres database", R.drawable.ic_conn_neon),
        App("stripe", "Stripe", "https://mcp.stripe.com", "Payments aur customers", R.drawable.ic_conn_stripe),
        App("paypal", "PayPal", "https://mcp.paypal.com/mcp", "Invoices aur payments", R.drawable.ic_conn_paypal),
        App("webflow", "Webflow", "https://mcp.webflow.com/mcp", "Websites aur CMS", R.drawable.ic_conn_webflow),
        App("wix", "Wix", "https://mcp.wix.com/mcp", "Wix sites", R.drawable.ic_conn_wix),
        App("sanity", "Sanity", "https://mcp.sanity.io/mcp", "Content management", R.drawable.ic_conn_sanity),
        App("prismic", "Prismic", "https://mcp.prismic.io/mcp", "Website content", R.drawable.ic_conn_prismic),
        App("airtable", "Airtable", "https://mcp.airtable.com/mcp", "Bases aur records", R.drawable.ic_conn_airtable),
        App("monday", "monday.com", "https://mcp.monday.com/mcp", "Boards aur tasks", R.drawable.ic_conn_monday),
        App("intercom", "Intercom", "https://mcp.intercom.com/mcp", "Customer chats", R.drawable.ic_conn_intercom),
        App("close", "Close CRM", "https://mcp.close.com/mcp", "Leads aur deals", R.drawable.ic_conn_close),
        App("cloudflare_dev", "Cloudflare Developer", "https://bindings.mcp.cloudflare.com/mcp", "Workers, KV aur R2", R.drawable.ic_conn_cloudflare),
        App("openrouter", "OpenRouter", "https://mcp.openrouter.ai/mcp", "AI models aur usage", R.drawable.ic_conn_openrouter),
        App("huggingface", "Hugging Face", "https://huggingface.co/mcp", "Models, datasets aur Spaces", R.drawable.ic_conn_huggingface),
        App("deepwiki", "DeepWiki", "https://mcp.deepwiki.com/mcp", "GitHub repos ke docs, bina login", R.drawable.ic_brand_mcp)
    )
}
