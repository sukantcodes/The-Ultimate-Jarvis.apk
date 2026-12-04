package com.jarvis.assistant.creation.web3d

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Real binary GLB / glTF 2.0 inspector matching threejs-model-inspect & threejs-asset-pipeline
 * workflows directly on Android/JVM without external Node tools required.
 */
object GlbAssetInspector {

    data class GlbReport(
        val ok: Boolean,
        val fileName: String,
        val format: String,
        val gltfVersion: String,
        val generator: String,
        val totalBytes: Long,
        val scenes: Int,
        val nodes: Int,
        val meshes: Int,
        val estimatedVertices: Long,
        val estimatedTriangles: Long,
        val materials: List<String>,
        val textures: Int,
        val animations: List<String>,
        val extensionsUsed: List<String>,
        val missingExternalRefs: List<String>,
        val optimizationHints: List<String>,
        val error: String? = null
    ) {
        fun format(): String {
            if (!ok) return "3D Asset inspection FAILED ($fileName): ${error ?: "Invalid asset"}"
            return buildString {
                appendLine("3D Model Inspection ($fileName — $format v$gltfVersion)")
                appendLine("Size: ${totalBytes / 1024} KB ($totalBytes bytes) | Generator: ${generator.ifBlank { "unknown" }}")
                appendLine("Graph: $scenes scene(s), $nodes node(s), $meshes mesh(es)")
                appendLine("Geometry: ~$estimatedVertices vertices, ~$estimatedTriangles triangles")
                appendLine("Textures: $textures | Materials (${materials.size}): ${materials.take(10).joinToString().ifBlank { "default" }}")
                appendLine("Animations (${animations.size}): ${animations.take(10).joinToString().ifBlank { "none" }}")
                if (extensionsUsed.isNotEmpty()) appendLine("Extensions: ${extensionsUsed.joinToString()}")
                if (missingExternalRefs.isNotEmpty()) appendLine("CRITICAL Missing External Refs: ${missingExternalRefs.joinToString()}")
                if (optimizationHints.isNotEmpty()) {
                    appendLine("Optimization Advice:")
                    optimizationHints.forEach { appendLine("  - $it") }
                }
            }.trimEnd()
        }
    }

    fun inspect(file: File): GlbReport {
        if (!file.isFile) {
            return GlbReport(false, file.name, "unknown", "", "", 0, 0, 0, 0, 0, 0, emptyList(), 0, emptyList(), emptyList(), emptyList(), emptyList(), "File does not exist.")
        }
        val bytes = file.readBytes()
        if (file.extension.equals("gltf", ignoreCase = true)) {
            return parseGltfJson(file, bytes.toString(Charsets.UTF_8), "glTF-JSON", bytes.size.toLong())
        }
        if (bytes.size < 20) {
            return GlbReport(false, file.name, "GLB", "", "", bytes.size.toLong(), 0, 0, 0, 0, 0, emptyList(), 0, emptyList(), emptyList(), emptyList(), emptyList(), "Truncated GLB header (< 20 bytes).")
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.getInt(0)
        if (magic != 0x46546C67) { // "glTF"
            return GlbReport(false, file.name, "GLB", "", "", bytes.size.toLong(), 0, 0, 0, 0, 0, emptyList(), 0, emptyList(), emptyList(), emptyList(), emptyList(), "Not a valid GLB binary (bad glTF magic header).")
        }
        val version = buf.getInt(4)
        val declaredLen = buf.getInt(8).toLong() and 0xFFFFFFFFL
        if (declaredLen > bytes.size) {
            return GlbReport(false, file.name, "GLB", version.toString(), "", bytes.size.toLong(), 0, 0, 0, 0, 0, emptyList(), 0, emptyList(), emptyList(), emptyList(), emptyList(), "GLB truncated: declared $declaredLen bytes, actual ${bytes.size} bytes.")
        }
        val chunk0Len = buf.getInt(12)
        val chunk0Type = buf.getInt(16)
        if (chunk0Type != 0x4E4F534A || chunk0Len <= 0 || 20 + chunk0Len > bytes.size) { // "JSON"
            return GlbReport(false, file.name, "GLB", version.toString(), "", bytes.size.toLong(), 0, 0, 0, 0, 0, emptyList(), 0, emptyList(), emptyList(), emptyList(), emptyList(), "GLB Chunk 0 is not valid JSON.")
        }
        val jsonText = String(bytes, 20, chunk0Len, Charsets.UTF_8)
        return parseGltfJson(file, jsonText, "GLB-Binary", bytes.size.toLong())
    }

    private fun parseGltfJson(file: File, jsonText: String, formatLabel: String, totalBytes: Long): GlbReport {
        val root: JsonObject = try {
            JsonParser.parseString(jsonText).asJsonObject
        } catch (e: Exception) {
            return GlbReport(false, file.name, formatLabel, "", "", totalBytes, 0, 0, 0, 0, 0, emptyList(), 0, emptyList(), emptyList(), emptyList(), emptyList(), "Malformed glTF JSON: ${e.message}")
        }

        val asset = root.getAsJsonObject("asset")
        val version = asset?.get("version")?.asString ?: "2.0"
        val generator = asset?.get("generator")?.asString.orEmpty()
        val scenes = root.getAsJsonArray("scenes")?.size() ?: 0
        val nodes = root.getAsJsonArray("nodes")?.size() ?: 0
        val meshesArr = root.getAsJsonArray("meshes")
        val meshes = meshesArr?.size() ?: 0
        val accessors = root.getAsJsonArray("accessors")

        var estimatedVertices = 0L
        var estimatedIndices = 0L
        if (meshesArr != null && accessors != null) {
            for (meshEl in meshesArr) {
                val prims = meshEl.asJsonObject.getAsJsonArray("primitives") ?: continue
                for (pEl in prims) {
                    val pObj = pEl.asJsonObject
                    val attrs = pObj.getAsJsonObject("attributes")
                    val posIdx = attrs?.get("POSITION")?.asInt
                    if (posIdx != null && posIdx in 0 until accessors.size()) {
                        estimatedVertices += accessors.get(posIdx).asJsonObject.get("count")?.asLong ?: 0L
                    }
                    val idxAcc = pObj.get("indices")?.asInt
                    if (idxAcc != null && idxAcc in 0 until accessors.size()) {
                        estimatedIndices += accessors.get(idxAcc).asJsonObject.get("count")?.asLong ?: 0L
                    }
                }
            }
        }
        val estimatedTriangles = if (estimatedIndices > 0L) estimatedIndices / 3L else estimatedVertices / 3L

        val materials = root.getAsJsonArray("materials")?.mapIndexed { idx, el ->
            el.asJsonObject.get("name")?.takeIf { !it.isJsonNull }?.asString ?: "Material_$idx"
        }.orEmpty()
        val textures = root.getAsJsonArray("textures")?.size() ?: root.getAsJsonArray("images")?.size() ?: 0
        val animations = root.getAsJsonArray("animations")?.mapIndexed { idx, el ->
            el.asJsonObject.get("name")?.takeIf { !it.isJsonNull }?.asString ?: "Clip_$idx"
        }.orEmpty()
        val extensionsUsed = root.getAsJsonArray("extensionsUsed")?.mapNotNull {
            it.takeIf { e -> !e.isJsonNull }?.asString
        }.orEmpty()

        val missingExternalRefs = mutableListOf<String>()
        val parentDir = file.parentFile
        if (parentDir != null) {
            root.getAsJsonArray("buffers")?.forEach { bEl ->
                val uri = bEl.asJsonObject.get("uri")?.takeIf { !it.isJsonNull }?.asString
                if (!uri.isNullOrBlank() && !uri.startsWith("data:") && !File(parentDir, uri).exists()) {
                    missingExternalRefs += uri
                }
            }
            root.getAsJsonArray("images")?.forEach { iEl ->
                val uri = iEl.asJsonObject.get("uri")?.takeIf { !it.isJsonNull }?.asString
                if (!uri.isNullOrBlank() && !uri.startsWith("data:") && !File(parentDir, uri).exists()) {
                    missingExternalRefs += uri
                }
            }
        }

        val hints = mutableListOf<String>()
        if (totalBytes > 2_500_000 && "KHR_draco_mesh_compression" !in extensionsUsed && "EXT_meshopt_compression" !in extensionsUsed) {
            hints += "Asset exceeds 2.5 MB without Draco/Meshopt compression; consider compressing meshes for fast mobile loading."
        }
        if (estimatedTriangles > 150_000L) {
            hints += "High triangle count (~$estimatedTriangles); enable LOD or decimate for smooth 60 FPS on mid-range mobile GPUs."
        }
        if ("KHR_draco_mesh_compression" in extensionsUsed) {
            hints += "Uses KHR_draco_mesh_compression: configure THREE.DRACOLoader on GLTFLoader."
        }
        if ("EXT_meshopt_compression" in extensionsUsed) {
            hints += "Uses EXT_meshopt_compression: configure MeshoptDecoder on GLTFLoader."
        }
        if (animations.isNotEmpty()) {
            hints += "Contains ${animations.size} animation clip(s): drive via THREE.AnimationMixer(root) with clamped dt."
        }

        return GlbReport(
            ok = missingExternalRefs.isEmpty(),
            fileName = file.name,
            format = formatLabel,
            gltfVersion = version,
            generator = generator,
            totalBytes = totalBytes,
            scenes = scenes,
            nodes = nodes,
            meshes = meshes,
            estimatedVertices = estimatedVertices,
            estimatedTriangles = estimatedTriangles,
            materials = materials,
            textures = textures,
            animations = animations,
            extensionsUsed = extensionsUsed,
            missingExternalRefs = missingExternalRefs,
            optimizationHints = hints
        )
    }
}
