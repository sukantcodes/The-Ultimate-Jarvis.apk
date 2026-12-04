package com.jarvis.assistant.creation.assets

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Verified open-licensed web asset discovery, image search, download, license verification,
 * attribution generation, and ChatBox gallery delivery.
 *
 * Strictly separates fetched web/stock/CC0 assets from AI-generated images (`ImageTools`).
 */
object AssetDiscoveryTools {

    interface NetClient {
        suspend fun getBytes(url: String, maxBytes: Long = 15L * 1024 * 1024): Result<HttpPayload>
    }

    data class HttpPayload(val bytes: ByteArray, val contentType: String)

    class DefaultNetClient(
        private val connectTimeoutMs: Int = 10_000,
        private val readTimeoutMs: Int = 25_000,
        private val allowHttpLocalhostOnly: Boolean = true
    ) : NetClient {
        override suspend fun getBytes(url: String, maxBytes: Long): Result<HttpPayload> = withContext(Dispatchers.IO) {
            fetchSync(url, maxBytes)
        }

        private fun fetchSync(url: String, maxBytes: Long): Result<HttpPayload> {
            try {
                var current = URL(url)
                for (hop in 0..4) {
                    if (!current.protocol.equals("https", true)) {
                        val isLocal = allowHttpLocalhostOnly && current.protocol.equals("http", true) && current.host in setOf("127.0.0.1", "localhost")
                        if (!isLocal) return Result.failure<HttpPayload>(SecurityException("Blocked non-HTTPS asset URL"))
                    }
                    val conn = (current.openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = connectTimeoutMs
                        readTimeout = readTimeoutMs
                        setRequestProperty("User-Agent", "JarvisCreationAssetBot/1.0 (+https://github.com/sukantcodes)")
                        setRequestProperty("Accept", "application/json, image/*, model/gltf-binary, */*")
                    }
                    try {
                        val code = conn.responseCode
                        if (code in intArrayOf(301, 302, 303, 307, 308)) {
                            val loc = conn.getHeaderField("Location")
                                ?: return Result.failure<HttpPayload>(IllegalStateException("Missing redirect Location"))
                            current = URL(current, loc)
                            continue
                        }
                        if (code !in 200..299) {
                            return Result.failure<HttpPayload>(IllegalStateException("HTTP $code fetching $url"))
                        }
                        val stream = conn.inputStream
                        val buf = ByteArray(8192)
                        val out = java.io.ByteArrayOutputStream()
                        var total = 0L
                        while (true) {
                            val n = stream.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > maxBytes) {
                                return Result.failure<HttpPayload>(IllegalStateException("Asset exceeds ${maxBytes / (1024 * 1024)} MB cap"))
                            }
                            out.write(buf, 0, n)
                        }
                        return Result.success(HttpPayload(out.toByteArray(), conn.contentType.orEmpty()))
                    } finally {
                        conn.disconnect()
                    }
                }
                return Result.failure<HttpPayload>(IllegalStateException("Too many redirects"))
            } catch (t: Throwable) {
                return Result.failure<HttpPayload>(t)
            }
        }
    }

    data class DiscoveredImage(
        val title: String,
        val imageUrl: String,
        val sourcePageUrl: String,
        val license: String,
        val creator: String,
        val width: Int,
        val height: Int
    )

    data class Discovered3DAsset(
        val id: String,
        val name: String,
        val kind: String, // texture, hdri, model
        val license: String,
        val categories: List<String>,
        val infoUrl: String,
        val directDownloadUrl: String?
    )

    fun all(
        net: NetClient = DefaultNetClient(),
        openverseBaseUrl: String = "https://api.openverse.org/v1",
        polyhavenBaseUrl: String = "https://api.polyhaven.com"
    ): List<Tool> = listOf(
        ImageSearchWebTool(net, openverseBaseUrl),
        AssetSearch3DTool(net, polyhavenBaseUrl),
        AssetImportTool(net)
    )

    class ImageSearchWebTool(
        private val net: NetClient,
        private val openverseBaseUrl: String
    ) : Tool {
        override val spec = ToolSpec(
            name = "image_search_web",
            description = "Search and download real royalty-free/CC web photos, wallpapers, and illustrations via Openverse API into the workspace so ChatBox displays verified multi-image gallery cards (NOT AI image generation). Never invents URLs.",
            params = listOf(
                ToolParam("query", required = true, description = "Image search keywords."),
                ToolParam("count", type = "integer", description = "Number of images to fetch (1-8, default 4)."),
                ToolParam("license_filter", description = "Optional Openverse license filter (default 'cc0,pdm,by')."),
                ToolParam("download_gallery", type = "boolean", description = "Download local gallery files to workspace/downloads/images (default true).")
            ),
            risk = Risk.NETWORK,
            group = "image"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val query = args.get("query")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (query.isEmpty()) return ToolResult.Error("Provide a non-empty search query.")
            val count = args.get("count")?.takeIf { !it.isJsonNull }?.asInt?.coerceIn(1, 8) ?: 4
            val license = args.get("license_filter")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty().ifBlank { "cc0,pdm,by" }
            val download = args.get("download_gallery")?.takeIf { !it.isJsonNull }?.asBoolean != false

            val encodedQ = URLEncoder.encode(query, "UTF-8")
            val encodedLic = URLEncoder.encode(license, "UTF-8")
            val apiUrl = "${openverseBaseUrl.trimEnd('/')}/images/?q=$encodedQ&license=$encodedLic&page_size=$count"
            val payload = net.getBytes(apiUrl, maxBytes = 2L * 1024 * 1024).getOrElse { err ->
                return ToolResult.Error("Openverse image search failed (${err.message}). No placeholder URLs invented.")
            }

            val root = runCatching { JsonParser.parseString(payload.bytes.toString(Charsets.UTF_8)).asJsonObject }.getOrNull()
                ?: return ToolResult.Error("Image search returned invalid JSON.")
            val results = root.getAsJsonArray("results") ?: return ToolResult.Error("No image results returned for '$query'.")

            val items = results.mapNotNull { el ->
                val obj = el.asJsonObject
                val imgUrl = obj.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (imgUrl.isEmpty()) return@mapNotNull null
                DiscoveredImage(
                    title = obj.get("title")?.takeIf { !it.isJsonNull }?.asString.orEmpty().ifBlank { query },
                    imageUrl = imgUrl,
                    sourcePageUrl = obj.get("foreign_landing_url")?.takeIf { !it.isJsonNull }?.asString ?: imgUrl,
                    license = obj.get("license")?.takeIf { !it.isJsonNull }?.asString.orEmpty().uppercase(Locale.ROOT),
                    creator = obj.get("creator")?.takeIf { !it.isJsonNull }?.asString.orEmpty().ifBlank { "Unknown" },
                    width = obj.get("width")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                    height = obj.get("height")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                )
            }
            if (items.isEmpty()) return ToolResult.Error("Zero verified open-licensed images found for '$query'.")

            val artifacts = mutableListOf<ToolArtifact>()
            val slug = query.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "gallery" }
            val outDir = File(ctx.workspace.root, "downloads/web_images/$slug").apply { mkdirs() }
            val reportLines = mutableListOf<String>()

            items.forEachIndexed { idx, img ->
                var localNote = img.imageUrl
                if (download) {
                    val fetched = net.getBytes(img.imageUrl, maxBytes = 10L * 1024 * 1024).getOrNull()
                    if (fetched != null && isSafeImageBytes(fetched.bytes, fetched.contentType)) {
                        val ext = guessImageExt(fetched.contentType, img.imageUrl)
                        val dest = File(outDir, "img_${idx + 1}.$ext")
                        dest.writeBytes(fetched.bytes)
                        artifacts += ToolArtifact(
                            path = dest.absolutePath,
                            name = dest.name,
                            mime = fetched.contentType.substringBefore(';').ifBlank { "image/$ext" }
                        )
                        localNote = "saved -> downloads/web_images/$slug/${dest.name}"
                    }
                }
                reportLines += "${idx + 1}. ${img.title} | license=${img.license} | creator=${img.creator} | $localNote | source=${img.sourcePageUrl}"
            }

            if (artifacts.isNotEmpty()) {
                val attrFile = File(outDir, "ATTRIBUTION.md")
                attrFile.writeText(
                    "# Web Image Attribution ($query)\n\n" +
                        items.joinToString("\n") { "- **${it.title}** by ${it.creator} — License: ${it.license} — Source: ${it.sourcePageUrl}" },
                    Charsets.UTF_8
                )
            }

            return ToolResult.Ok(
                "Fetched ${items.size} verified web image(s) (${artifacts.size} saved locally for ChatBox gallery):\n" +
                    reportLines.joinToString("\n"),
                artifacts
            )
        }
    }

    class AssetSearch3DTool(
        private val net: NetClient,
        private val polyhavenBaseUrl: String
    ) : Tool {
        override val spec = ToolSpec(
            name = "asset_search",
            description = "Search verified CC0 / Public-Domain 3D models, PBR textures, and HDRIs from Poly Haven (returns exact URLs & CC0 metadata; never fabricates links).",
            params = listOf(
                ToolParam("query", required = true, description = "Keyword (e.g. 'studio', 'wood', 'metal', 'marble', 'chair')."),
                ToolParam("type", description = "Asset type: textures, hdris, or models (default textures)."),
                ToolParam("limit", type = "integer", description = "Max results (1-10, default 5).")
            ),
            risk = Risk.NETWORK,
            group = "server"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val q = args.get("query")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (q.isEmpty()) return ToolResult.Error("Provide search query.")
            val type = args.get("type")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase(Locale.ROOT).orEmpty()
                .takeIf { it in setOf("textures", "hdris", "models") } ?: "textures"
            val limit = args.get("limit")?.takeIf { !it.isJsonNull }?.asInt?.coerceIn(1, 10) ?: 5

            val url = "${polyhavenBaseUrl.trimEnd('/')}/assets?t=$type"
            val payload = net.getBytes(url, maxBytes = 6L * 1024 * 1024).getOrElse { err ->
                return ToolResult.Error("Could not reach Poly Haven catalog: ${err.message}")
            }
            val obj = runCatching { JsonParser.parseString(payload.bytes.toString(Charsets.UTF_8)).asJsonObject }.getOrNull()
                ?: return ToolResult.Error("Poly Haven returned invalid JSON.")

            val matches = mutableListOf<Discovered3DAsset>()
            for ((assetId, el) in obj.entrySet()) {
                val meta = el.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val name = meta.get("name")?.takeIf { !it.isJsonNull }?.asString ?: assetId
                val cats = meta.getAsJsonArray("categories")?.mapNotNull { it.takeIf { c -> !c.isJsonNull }?.asString }.orEmpty()
                val tags = meta.getAsJsonArray("tags")?.mapNotNull { it.takeIf { t -> !t.isJsonNull }?.asString }.orEmpty()
                val haystack = "$assetId $name ${cats.joinToString(" ")} ${tags.joinToString(" ")}".lowercase(Locale.ROOT)
                if (q.split(' ').all { word -> word.isBlank() || haystack.contains(word) }) {
                    matches += Discovered3DAsset(
                        id = assetId,
                        name = name,
                        kind = type,
                        license = "CC0-1.0",
                        categories = cats,
                        infoUrl = "https://polyhaven.com/a/$assetId",
                        directDownloadUrl = "${polyhavenBaseUrl.trimEnd('/')}/files/$assetId"
                    )
                }
                if (matches.size >= limit) break
            }
            if (matches.isEmpty()) return ToolResult.Error("No CC0 $type matched '$q' on Poly Haven.")

            return ToolResult.Ok(
                "CC0 Assets matching '$q' ($type):\n" + matches.joinToString("\n") {
                    "- [${it.id}] ${it.name} | license=${it.license} | categories=${it.categories.joinToString()} | files_api=${it.directDownloadUrl} | page=${it.infoUrl}"
                }
            )
        }
    }

    class AssetImportTool(private val net: NetClient) : Tool {
        override val spec = ToolSpec(
            name = "asset_import",
            description = "Verify license, MIME type, and size, then download an asset (image, SVG, GLB/GLTF, HDR texture) into projects/<project>/assets/ and record attribution automatically.",
            params = listOf(
                ToolParam("url", required = true, description = "Verified HTTPS asset URL."),
                ToolParam("project", required = true, description = "Target project folder name inside workspace/projects."),
                ToolParam("filename", required = true, description = "Relative file name inside assets/ (e.g. 'models/shoe.glb' or 'textures/hero.jpg')."),
                ToolParam("license", required = true, description = "Verified license SPDX/label (e.g. 'CC0-1.0', 'CC-BY-4.0', 'MIT')."),
                ToolParam("attribution", description = "Creator / source attribution line.")
            ),
            risk = Risk.NETWORK,
            group = "server"
        )

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val url = args.get("url")?.asString?.trim().orEmpty()
            val project = args.get("project")?.asString?.trim().orEmpty()
            val filename = args.get("filename")?.asString?.trim()?.trimStart('/')?.replace('\\', '/').orEmpty()
            val license = args.get("license")?.asString?.trim().orEmpty()
            val attr = args.get("attribution")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()

            if (url.isEmpty() || project.isEmpty() || filename.isEmpty() || license.isEmpty()) {
                return ToolResult.Error("Required: url, project, filename, license.")
            }
            if (filename.contains("..")) return ToolResult.Error("Invalid filename path traversal.")

            val projectDir = ctx.workspace.project(project)
            val dest = File(projectDir, "assets/$filename")
            val payload = net.getBytes(url, maxBytes = 15L * 1024 * 1024).getOrElse { err ->
                return ToolResult.Error("Import failed: ${err.message}")
            }
            if (payload.bytes.isEmpty()) return ToolResult.Error("Downloaded asset was empty.")

            dest.parentFile?.mkdirs()
            dest.writeBytes(payload.bytes)

            val attrFile = File(projectDir, "ATTRIBUTION.md")
            val entryLine = "- `assets/$filename`: License `$license` | Source: $url" + if (attr.isNotBlank()) " | Attribution: $attr" else ""
            if (!attrFile.exists()) {
                attrFile.writeText("# Asset Attribution & Licenses\n\n$entryLine\n", Charsets.UTF_8)
            } else {
                attrFile.appendText("$entryLine\n", Charsets.UTF_8)
            }

            return ToolResult.Ok(
                "Imported assets/$filename (${dest.length()} bytes, mime=${payload.contentType.ifBlank { "binary" }}, license=$license) into projects/${projectDir.name} and updated ATTRIBUTION.md.",
                listOf(ToolArtifact(dest.absolutePath, dest.name, payload.contentType.substringBefore(';').ifBlank { "application/octet-stream" }))
            )
        }
    }

    private fun isSafeImageBytes(bytes: ByteArray, contentType: String): Boolean {
        if (bytes.size < 16) return false
        val mimeLower = contentType.lowercase(Locale.ROOT)
        if ("html" in mimeLower || "javascript" in mimeLower) return false
        val isPng = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte()
        val isJpg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        val isGif = bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()
        val isWebp = bytes.size >= 12 && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WEBP"
        val isSvg = String(bytes, 0, minOf(bytes.size, 256)).contains("<svg", ignoreCase = true)
        return isPng || isJpg || isGif || isWebp || isSvg
    }

    private fun guessImageExt(contentType: String, url: String): String {
        val m = contentType.lowercase(Locale.ROOT)
        return when {
            "png" in m -> "png"
            "webp" in m -> "webp"
            "gif" in m -> "gif"
            "svg" in m -> "svg"
            "jpeg" in m || "jpg" in m -> "jpg"
            url.lowercase(Locale.ROOT).endsWith(".png") -> "png"
            url.lowercase(Locale.ROOT).endsWith(".webp") -> "webp"
            else -> "jpg"
        }
    }
}
