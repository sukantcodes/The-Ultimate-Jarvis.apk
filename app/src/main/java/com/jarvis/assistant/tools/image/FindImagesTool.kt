package com.jarvis.assistant.tools.image

import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec

/** Lets a model put real pictures from the web into the chat in one call. */
class FindImagesTool(private val search: WebImageSearch) : Tool {
    override val spec = ToolSpec(
        "find_images",
        "Find real pictures of a topic on the web and show them in the chat with download buttons. Use this (never a browser, open_url or web_search) whenever the person asks to find or show images or photos. " +
            "To put pictures inside a pdf, docx or pptx you do not need this tool: write ![caption](image: search words) in create_document.",
        listOf(ToolParam("query", required = true, description = "Precise search words, in English."), ToolParam("count", "integer", "How many pictures (default 6, at most 30).")),
        Risk.NETWORK, "image"
    )

    override fun describe(args: JsonObject) = "Find pictures: " + args.get("query")?.asString.orEmpty().take(120)

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val query = args.get("query")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (query.isEmpty()) return ToolResult.Error("query is required")
        val count = args.get("count")?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull() ?: 6
        ctx.progress("Finding pictures of $query…")
        val found = search.find(query, count)
        if (found.isEmpty()) return ToolResult.Error("No pictures could be downloaded. Check the internet connection or try other words.")
        return ToolResult.Ok(
            "Found ${found.size} picture(s). They are shown in the chat automatically with download buttons; do not print paths or links. " +
                "Files:\n" + found.joinToString("\n") { it.file.absolutePath },
            found.map { ToolArtifact(it.file.absolutePath, it.file.name, ImageGenProtocol.mimeFor(it.file.name)) }
        )
    }
}
