package com.jarvis.assistant.tools.mcp

import androidx.annotation.DrawableRes
import com.jarvis.assistant.R

/** Apps offered in Connectors with their official remote MCP server. Sign-in support is checked live on tap. */
object McpCatalog {
    const val CAT_WORKSPACE = "Workspace & Docs"
    const val CAT_DEV = "Dev & Code"
    const val CAT_CLOUD = "Cloud & DB"
    const val CAT_DESIGN = "Design & Collab"
    const val CAT_AI = "AI & Search"
    const val CAT_CRM = "CRM & Ops"
    const val CAT_COMMERCE = "Commerce"

    val CATEGORIES = listOf(
        CAT_WORKSPACE,
        CAT_DEV,
        CAT_CLOUD,
        CAT_DESIGN,
        CAT_AI,
        CAT_CRM,
        CAT_COMMERCE
    )

    data class App(
        val key: String,
        val name: String,
        val url: String,
        val about: String,
        @DrawableRes val logo: Int,
        val category: String = "Apps"
    )

    /** Most used first; the Connectors screen keeps this order. */
    val APPS = listOf(
        // Workspace & Docs
        App("google_drive", "Google Drive", "https://drivemcp.googleapis.com/mcp/v1", "Drive files & folders", R.drawable.ic_brand_mcp, CAT_WORKSPACE),
        App("google_calendar", "Google Calendar", "https://calendarmcp.googleapis.com/mcp/v1", "Meetings & schedule", R.drawable.ic_brand_mcp, CAT_WORKSPACE),
        App("slack", "Slack", "https://mcp.slack.com/mcp", "Messages & channels", R.drawable.ic_brand_mcp, CAT_WORKSPACE),
        App("notion", "Notion", "https://mcp.notion.com/mcp", "Pages, wikis & databases", R.drawable.ic_conn_notion, CAT_WORKSPACE),
        App("atlassian", "Jira & Confluence", "https://mcp.atlassian.com/v2/mcp", "Issues, tickets & docs", R.drawable.ic_conn_atlassian, CAT_WORKSPACE),
        App("asana", "Asana", "https://mcp.asana.com/v2/mcp", "Projects, tasks & goals", R.drawable.ic_conn_asana, CAT_WORKSPACE),
        App("clickup", "ClickUp", "https://mcp.clickup.com/mcp", "Tasks, lists & workspace docs", R.drawable.ic_conn_clickup, CAT_WORKSPACE),
        App("box", "Box", "https://mcp.box.com", "Cloud files & sharing", R.drawable.ic_brand_mcp, CAT_WORKSPACE),
        App("zoom", "Zoom", "https://mcp.zoom.us/mcp/zoom/streamable", "Meetings & recordings", R.drawable.ic_brand_mcp, CAT_WORKSPACE),
        App("todoist", "Todoist", "https://ai.todoist.net/mcp", "Personal tasks & projects", R.drawable.ic_conn_todoist, CAT_WORKSPACE),
        App("monday", "monday.com", "https://mcp.monday.com/mcp", "Boards, timelines & tasks", R.drawable.ic_conn_monday, CAT_WORKSPACE),
        App("airtable", "Airtable", "https://mcp.airtable.com/mcp", "Bases, tables & records", R.drawable.ic_conn_airtable, CAT_WORKSPACE),
        App("granola", "Granola", "https://mcp.granola.ai/mcp", "Meeting notes", R.drawable.ic_brand_mcp, CAT_WORKSPACE),
        App("fireflies", "Fireflies", "https://api.fireflies.ai/mcp", "Meeting transcripts", R.drawable.ic_brand_mcp, CAT_WORKSPACE),
        App("read_ai", "Read AI", "https://api.read.ai/mcp", "Meeting summaries", R.drawable.ic_brand_mcp, CAT_WORKSPACE),
        App("sanity", "Sanity", "https://mcp.sanity.io/mcp", "Structured content studio", R.drawable.ic_conn_sanity, CAT_WORKSPACE),
        App("prismic", "Prismic", "https://mcp.prismic.io/mcp", "Website content slices", R.drawable.ic_conn_prismic, CAT_WORKSPACE),
        App("contentful", "Contentful", "https://mcp.contentful.com/mcp", "Headless CMS spaces & entries", R.drawable.ic_conn_contentful, CAT_WORKSPACE),

        // Dev & Code
        App("linear", "Linear", "https://mcp.linear.app/mcp", "Issues, cycles & roadmaps", R.drawable.ic_conn_linear, CAT_DEV),
        App("gitlab", "GitLab", "https://gitlab.com/api/v4/mcp", "Repos, merge requests & pipelines", R.drawable.ic_conn_gitlab, CAT_DEV),
        App("sentry", "Sentry", "https://mcp.sentry.dev/mcp", "App crashes, traces & errors", R.drawable.ic_conn_sentry, CAT_DEV),
        App("postman", "Postman", "https://mcp.postman.com/minimal", "APIs & collections", R.drawable.ic_brand_mcp, CAT_DEV),
        App("pagerduty", "PagerDuty", "https://mcp.pagerduty.com/mcp", "Incidents, alerts & on-call", R.drawable.ic_conn_pagerduty, CAT_DEV),
        App("posthog", "PostHog", "https://mcp.posthog.com/mcp", "Analytics, flags & session traces", R.drawable.ic_conn_posthog, CAT_DEV),
        App("launchdarkly", "LaunchDarkly", "https://mcp.launchdarkly.com/mcp", "Feature flags & rollouts", R.drawable.ic_conn_launchdarkly, CAT_DEV),
        App("clerk", "Clerk", "https://mcp.clerk.com/mcp", "Users, sessions & auth setup", R.drawable.ic_conn_clerk, CAT_DEV),
        App("workos", "WorkOS", "https://mcp.workos.com/mcp", "Enterprise SSO & directory sync", R.drawable.ic_conn_workos, CAT_DEV),
        App("resend", "Resend", "https://mcp.resend.com/mcp", "Transactional emails & domains", R.drawable.ic_conn_resend, CAT_DEV),

        // Cloud & DB
        App("vercel", "Vercel", "https://mcp.vercel.com", "Deployments, projects & build logs", R.drawable.ic_conn_vercel, CAT_CLOUD),
        App("supabase", "Supabase", "https://mcp.supabase.com/mcp", "Postgres, auth & edge functions", R.drawable.ic_conn_supabase, CAT_CLOUD),
        App("netlify", "Netlify", "https://mcp.netlify.com/mcp", "Sites, previews & edge deploys", R.drawable.ic_conn_netlify, CAT_CLOUD),
        App("render", "Render", "https://mcp.render.com/mcp", "Services, logs & databases", R.drawable.ic_conn_render, CAT_CLOUD),
        App("railway", "Railway", "https://mcp.railway.com", "Deployments, envs & services", R.drawable.ic_conn_railway, CAT_CLOUD),
        App("cloudflare_api", "Cloudflare API", "https://mcp.cloudflare.com/mcp", "Full Cloudflare account & API", R.drawable.ic_conn_cloudflare, CAT_CLOUD),
        App("cloudflare_dev", "Cloudflare Developer", "https://bindings.mcp.cloudflare.com/mcp", "Workers, KV, D1 & R2 bindings", R.drawable.ic_conn_cloudflare, CAT_CLOUD),
        App("neon", "Neon", "https://mcp.neon.tech/mcp", "Serverless Postgres branches", R.drawable.ic_conn_neon, CAT_CLOUD),
        App("prisma", "Prisma", "https://mcp.prisma.io/mcp", "Prisma Postgres & schemas", R.drawable.ic_conn_prisma, CAT_CLOUD),
        App("planetscale", "PlanetScale", "https://mcp.pscale.dev/mcp/planetscale", "Branches, schema & query insights", R.drawable.ic_conn_planetscale, CAT_CLOUD),
        App("turso", "Turso", "https://mcp.turso.ai/mcp", "Edge SQLite databases & SQL", R.drawable.ic_conn_turso, CAT_CLOUD),
        App("cockroach", "CockroachDB", "https://cockroachlabs.cloud/mcp", "Distributed SQL clusters", R.drawable.ic_conn_cockroach, CAT_CLOUD),
        App("appwrite", "Appwrite", "https://mcp.appwrite.io/mcp", "Backend APIs & projects", R.drawable.ic_conn_appwrite, CAT_CLOUD),
        App("upstash", "Upstash", "https://mcp.upstash.com/mcp", "Serverless Redis & queues", R.drawable.ic_conn_upstash, CAT_CLOUD),

        // Design & Collab
        App("canva", "Canva", "https://mcp.canva.com/mcp", "Designs, decks & brand assets", R.drawable.ic_conn_canva, CAT_DESIGN),
        App("figma", "Figma", "https://mcp.figma.com/mcp", "Design context, tokens & canvas", R.drawable.ic_conn_figma, CAT_DESIGN),
        App("miro", "Miro", "https://mcp.miro.com", "Boards, diagrams & planning", R.drawable.ic_conn_miro, CAT_DESIGN),
        App("webflow", "Webflow", "https://mcp.webflow.com/mcp", "Websites, pages & CMS", R.drawable.ic_conn_webflow, CAT_DESIGN),
        App("wix", "Wix", "https://mcp.wix.com/mcp", "Wix sites & content", R.drawable.ic_conn_wix, CAT_DESIGN),
        App("builder", "Builder.io", "https://mcp.builder.io/mcp/publish", "Visual CMS (Streamable HTTP)", R.drawable.ic_conn_builder, CAT_DESIGN),
        App("gamma", "Gamma", "https://mcp.gamma.app/mcp", "AI decks & presentations", R.drawable.ic_conn_gamma, CAT_DESIGN),

        // AI & Search
        App("openrouter", "OpenRouter", "https://mcp.openrouter.ai/mcp", "AI models & usage stats", R.drawable.ic_conn_openrouter, CAT_AI),
        App("huggingface", "Hugging Face", "https://huggingface.co/mcp", "Models, datasets & Spaces", R.drawable.ic_conn_huggingface, CAT_AI),
        App("context7", "Context7", "https://mcp.context7.com/mcp", "Up-to-date library docs", R.drawable.ic_conn_context7, CAT_AI),
        App("exa", "Exa", "https://mcp.exa.ai/mcp", "Neural web search & page fetch", R.drawable.ic_conn_exa, CAT_AI),
        App("firecrawl", "Firecrawl", "https://mcp.firecrawl.dev/v2/mcp", "Crawl, scrape & extract Markdown", R.drawable.ic_conn_firecrawl, CAT_AI),
        App("tavily", "Tavily", "https://mcp.tavily.com/mcp/", "AI web search & research", R.drawable.ic_conn_tavily, CAT_AI),
        App("deepwiki", "DeepWiki", "https://mcp.deepwiki.com/mcp", "GitHub repo docs, no login", R.drawable.ic_conn_deepwiki, CAT_AI),
        App("cloudflare_docs", "Cloudflare Docs", "https://docs.mcp.cloudflare.com/mcp", "Cloudflare reference, no login", R.drawable.ic_conn_cloudflare, CAT_AI),

        // CRM & Ops
        App("zapier", "Zapier", "https://mcp.zapier.com/api/v1/connect", "Automate 8,000+ app actions", R.drawable.ic_conn_zapier, CAT_CRM),
        App("hubspot", "HubSpot", "https://mcp.hubspot.com", "CRM contacts, deals & tickets", R.drawable.ic_conn_hubspot, CAT_CRM),
        App("pipedrive", "Pipedrive", "https://mcp.pipedrive.ai/mcp", "Sales CRM & deals", R.drawable.ic_brand_mcp, CAT_CRM),
        App("zoominfo", "ZoomInfo", "https://mcp.zoominfo.com/mcp", "B2B contact & company data", R.drawable.ic_brand_mcp, CAT_CRM),
        App("supermetrics", "Supermetrics", "https://mcp.supermetrics.com/mcp", "Marketing analytics", R.drawable.ic_brand_mcp, CAT_CRM),
        App("amplitude", "Amplitude", "https://mcp.amplitude.com/mcp", "Product analytics & cohorts", R.drawable.ic_conn_amplitude, CAT_CRM),
        App("intercom", "Intercom", "https://mcp.intercom.com/mcp", "Customer support chats", R.drawable.ic_conn_intercom, CAT_CRM),
        App("close", "Close CRM", "https://mcp.close.com/mcp", "Leads, calls & sales deals", R.drawable.ic_conn_close, CAT_CRM),
        App("attio", "Attio", "https://mcp.attio.com/mcp", "Flexible CRM records", R.drawable.ic_conn_attio, CAT_CRM),
        App("folk", "folk", "https://mcp.folk.app/mcp", "Contacts & relationship CRM", R.drawable.ic_conn_folk, CAT_CRM),
        App("twenty", "Twenty", "https://mcp.twenty.com/mcp", "Open-source CRM", R.drawable.ic_conn_twenty, CAT_CRM),
        App("workable", "Workable", "https://mcp.workable.com/mcp", "Hiring & candidate pipeline", R.drawable.ic_conn_workable, CAT_CRM),
        App("teamtailor", "Teamtailor", "https://mcp.teamtailor.com/mcp", "Recruiting & applicants", R.drawable.ic_conn_teamtailor, CAT_CRM),
        App("breezy", "Breezy HR", "https://mcp.breezy.hr/mcp", "Job candidates & interviews", R.drawable.ic_conn_breezy, CAT_CRM),

        // Commerce
        App("stripe", "Stripe", "https://mcp.stripe.com", "Payments, billing & customers", R.drawable.ic_conn_stripe, CAT_COMMERCE),
        App("shopify", "Shopify", "https://setup.shopify.com/mcp", "Online store & orders", R.drawable.ic_brand_mcp, CAT_COMMERCE),
        App("shop", "Shop", "https://mcp.shop.com/", "Shopping & orders", R.drawable.ic_brand_mcp, CAT_COMMERCE),
        App("paypal", "PayPal", "https://mcp.paypal.com/mcp", "Invoices & payments", R.drawable.ic_conn_paypal, CAT_COMMERCE),
        App("square", "Square", "https://mcp.squareup.com/mcp", "Orders, catalog & payments", R.drawable.ic_conn_square, CAT_COMMERCE),
        App("pinelabs", "Pine Labs", "https://mcp.pinelabs.com/mcp", "Payments data", R.drawable.ic_brand_mcp, CAT_COMMERCE),
        App("polar", "Polar Analytics", "https://api.polaranalytics.com/mcp", "Store analytics", R.drawable.ic_brand_mcp, CAT_COMMERCE),
        App("bigcommerce", "BigCommerce", "https://api.bigcommerce.com/mcp", "Online store & orders", R.drawable.ic_conn_bigcommerce, CAT_COMMERCE),
        App("digits", "Digits", "https://api.digits.com/mcp", "AI accounting & ledger", R.drawable.ic_conn_digits, CAT_COMMERCE),
        App("puzzle", "Puzzle", "https://mcp.puzzle.io/mcp", "Startup accounting & metrics", R.drawable.ic_conn_puzzle, CAT_COMMERCE)
    )
}
