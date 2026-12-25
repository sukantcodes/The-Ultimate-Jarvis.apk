package com.jarvis.assistant.tools.mcp

import androidx.annotation.DrawableRes
import com.jarvis.assistant.R

/** Apps offered in Connectors with their official remote MCP server. Sign-in support is checked live on tap. */
object McpCatalog {
    data class App(val key: String, val name: String, val url: String, val about: String, @DrawableRes val logo: Int)

    /** Most used first; the Connectors screen keeps this order. */
    val APPS = listOf(
        App("google_drive", "Google Drive", "https://drivemcp.googleapis.com/mcp/v1", "Drive files", R.drawable.ic_brand_mcp),
        App("google_calendar", "Google Calendar", "https://calendarmcp.googleapis.com/mcp/v1", "Meetings aur schedule", R.drawable.ic_brand_mcp),
        App("slack", "Slack", "https://mcp.slack.com/mcp", "Messages aur channels", R.drawable.ic_brand_mcp),
        App("notion", "Notion", "https://mcp.notion.com/mcp", "Pages aur databases", R.drawable.ic_conn_notion),
        App("canva", "Canva", "https://mcp.canva.com/mcp", "Designs", R.drawable.ic_brand_mcp),
        App("figma", "Figma", "https://mcp.figma.com/mcp", "Design files", R.drawable.ic_brand_mcp),
        App("linear", "Linear", "https://mcp.linear.app/mcp", "Issues aur projects", R.drawable.ic_conn_linear),
        App("atlassian", "Jira & Confluence", "https://mcp.atlassian.com/v2/mcp", "Atlassian tickets aur docs", R.drawable.ic_conn_atlassian),
        App("asana", "Asana", "https://mcp.asana.com/v2/mcp", "Tasks aur projects", R.drawable.ic_brand_mcp),
        App("zapier", "Zapier", "https://mcp.zapier.com/api/v1/connect", "Automations", R.drawable.ic_brand_mcp),
        App("vercel", "Vercel", "https://mcp.vercel.com/", "Deployments", R.drawable.ic_brand_mcp),
        App("supabase", "Supabase", "https://mcp.supabase.com/mcp", "Database aur projects", R.drawable.ic_conn_supabase),
        App("clickup", "ClickUp", "https://mcp.clickup.com/mcp", "Tasks aur docs", R.drawable.ic_brand_mcp),
        App("stripe", "Stripe", "https://mcp.stripe.com", "Payments aur customers", R.drawable.ic_conn_stripe),
        App("box", "Box", "https://mcp.box.com", "Files", R.drawable.ic_brand_mcp),
        App("miro", "Miro", "https://mcp.miro.com/", "Whiteboards", R.drawable.ic_brand_mcp),
        App("zoom", "Zoom", "https://mcp.zoom.us/mcp/zoom/streamable", "Meetings aur recordings", R.drawable.ic_brand_mcp),
        App("monday", "monday.com", "https://mcp.monday.com/mcp", "Boards aur tasks", R.drawable.ic_conn_monday),
        App("airtable", "Airtable", "https://mcp.airtable.com/mcp", "Bases aur records", R.drawable.ic_conn_airtable),
        App("sentry", "Sentry", "https://mcp.sentry.dev/mcp", "App crashes aur errors", R.drawable.ic_conn_sentry),
        App("neon", "Neon", "https://mcp.neon.tech/mcp", "Postgres database", R.drawable.ic_conn_neon),
        App("paypal", "PayPal", "https://mcp.paypal.com/mcp", "Invoices aur payments", R.drawable.ic_conn_paypal),
        App("webflow", "Webflow", "https://mcp.webflow.com/mcp", "Websites aur CMS", R.drawable.ic_conn_webflow),
        App("wix", "Wix", "https://mcp.wix.com/mcp", "Wix sites", R.drawable.ic_conn_wix),
        App("sanity", "Sanity", "https://mcp.sanity.io/mcp", "Content management", R.drawable.ic_conn_sanity),
        App("prismic", "Prismic", "https://mcp.prismic.io/mcp", "Website content", R.drawable.ic_conn_prismic),
        App("intercom", "Intercom", "https://mcp.intercom.com/mcp", "Customer chats", R.drawable.ic_conn_intercom),
        App("close", "Close CRM", "https://mcp.close.com/mcp", "Leads aur deals", R.drawable.ic_conn_close),
        App("cloudflare_dev", "Cloudflare Developer", "https://bindings.mcp.cloudflare.com/mcp", "Workers, KV aur R2", R.drawable.ic_conn_cloudflare),
        App("openrouter", "OpenRouter", "https://mcp.openrouter.ai/mcp", "AI models aur usage", R.drawable.ic_conn_openrouter),
        App("huggingface", "Hugging Face", "https://huggingface.co/mcp", "Models, datasets aur Spaces", R.drawable.ic_conn_huggingface),
        App("appwrite", "Appwrite", "https://mcp.appwrite.io/mcp", "Backend projects", R.drawable.ic_conn_appwrite),
        App("upstash", "Upstash", "https://mcp.upstash.com/mcp", "Redis aur queues", R.drawable.ic_conn_upstash),
        App("builder", "Builder.io", "https://mcp.builder.io/mcp/sse", "Visual CMS", R.drawable.ic_conn_builder),
        App("workos", "WorkOS", "https://mcp.workos.com/mcp", "Login aur SSO", R.drawable.ic_conn_workos),
        App("turso", "Turso", "https://api.turso.tech/mcp", "SQLite databases", R.drawable.ic_brand_mcp),
        App("cockroach", "CockroachDB", "https://cockroachlabs.cloud/mcp", "Distributed database", R.drawable.ic_brand_mcp),
        App("bigcommerce", "BigCommerce", "https://api.bigcommerce.com/mcp", "Online store", R.drawable.ic_brand_mcp),
        App("attio", "Attio", "https://mcp.attio.com/mcp", "CRM records", R.drawable.ic_brand_mcp),
        App("folk", "folk", "https://mcp.folk.app/mcp", "Contacts CRM", R.drawable.ic_brand_mcp),
        App("twenty", "Twenty", "https://mcp.twenty.com/mcp", "Open-source CRM", R.drawable.ic_brand_mcp),
        App("workable", "Workable", "https://mcp.workable.com/mcp", "Hiring", R.drawable.ic_brand_mcp),
        App("teamtailor", "Teamtailor", "https://mcp.teamtailor.com/mcp", "Recruiting", R.drawable.ic_brand_mcp),
        App("breezy", "Breezy HR", "https://mcp.breezy.hr/mcp", "Job candidates", R.drawable.ic_brand_mcp),
        App("digits", "Digits", "https://api.digits.com/mcp", "Accounting", R.drawable.ic_brand_mcp),
        App("puzzle", "Puzzle", "https://mcp.puzzle.io/mcp", "Accounting", R.drawable.ic_brand_mcp),
        App("gamma", "Gamma", "https://mcp.gamma.app/mcp", "AI presentations", R.drawable.ic_brand_mcp),
        App("deepwiki", "DeepWiki", "https://mcp.deepwiki.com/mcp", "GitHub repos ke docs, bina login", R.drawable.ic_brand_mcp),
        App("netlify", "Netlify", "https://mcp.netlify.com/mcp", "Websites deploy", R.drawable.ic_brand_mcp),
        App("postman", "Postman", "https://mcp.postman.com/minimal", "APIs", R.drawable.ic_brand_mcp),
        App("shopify", "Shopify", "https://setup.shopify.com/mcp", "Online store", R.drawable.ic_brand_mcp),
        App("shop", "Shop", "https://mcp.shop.com/", "Shopping", R.drawable.ic_brand_mcp),
        App("granola", "Granola", "https://mcp.granola.ai/mcp", "Meeting notes", R.drawable.ic_brand_mcp),
        App("fireflies", "Fireflies", "https://api.fireflies.ai/mcp", "Meeting transcripts", R.drawable.ic_brand_mcp),
        App("read_ai", "Read AI", "https://api.read.ai/mcp", "Meeting summaries", R.drawable.ic_brand_mcp),
        App("pipedrive", "Pipedrive", "https://mcp.pipedrive.ai/mcp", "Sales CRM", R.drawable.ic_brand_mcp),
        App("zoominfo", "ZoomInfo", "https://mcp.zoominfo.com/mcp", "B2B data", R.drawable.ic_brand_mcp),
        App("supermetrics", "Supermetrics", "https://mcp.supermetrics.com/mcp", "Marketing analytics", R.drawable.ic_brand_mcp),
        App("polar", "Polar Analytics", "https://api.polaranalytics.com/mcp", "Store analytics", R.drawable.ic_brand_mcp),
        App("pinelabs", "Pine Labs", "https://mcp.pinelabs.com/mcp", "Payments data", R.drawable.ic_brand_mcp)
    )
}
