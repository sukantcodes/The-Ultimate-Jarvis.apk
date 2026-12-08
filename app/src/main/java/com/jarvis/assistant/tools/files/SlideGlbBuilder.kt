package com.jarvis.assistant.tools.files

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class Slide3DKind(val id: String, val label: String) {
    GLOBE("globe", "3D Rotating Globe"),
    CUBES("cubes", "3D Floating Cubes"),
    RINGS("rings", "3D Orbital Rings"),
    SPHERES("spheres", "3D Glass Spheres"),
    RIBBONS("ribbons", "3D Flowing Ribbons"),
    PARTICLES("particles", "3D Particle Cloud"),
    PODIUMS("podiums", "3D Tiered Podiums"),
    TOPIC_TECH("topic_tech", "3D Neural Lattice"),
    TOPIC_FINANCE("topic_finance", "3D Prism Columns"),
    TOPIC_ECO("topic_eco", "3D Solar Sphere"),
    TOPIC_HERITAGE("topic_heritage", "3D Mandala Lotus")
}

/**
 * Generates compact, self-contained procedural glTF 2.0 (.glb) 3D binaries and pure-JVM PNG fallbacks
 * with zero third-party binary assets or license restrictions.
 */
internal object SlideGlbBuilder {

    private data class MeshData(
        val positions: FloatArray,
        val normals: FloatArray,
        val indices: ShortArray,
        val min: Triple<Float, Float, Float>,
        val max: Triple<Float, Float, Float>
    )

    fun buildGlb(kind: Slide3DKind, primaryHex: String, accentHex: String): ByteArray {
        val mesh = when (kind) {
            Slide3DKind.CUBES, Slide3DKind.PODIUMS, Slide3DKind.TOPIC_FINANCE -> buildBoxClusterMesh(kind)
            Slide3DKind.RINGS, Slide3DKind.RIBBONS -> buildTorusMesh(16, 10, 0.72f, 0.20f)
            else -> buildSphereMesh(14, 10, 0.82f)
        }
        val (r, g, b) = SlideColors.rgb(if (kind == Slide3DKind.CUBES) primaryHex else accentHex)
        val rf = r / 255.0f
        val gf = g / 255.0f
        val bf = b / 255.0f

        val posBytes = mesh.positions.size * 4
        val normBytes = mesh.normals.size * 4
        val idxBytes = mesh.indices.size * 2
        val idxPad = (4 - (idxBytes % 4)) % 4
        // Animation keyframes: 4 timestamps (4*4=16B) + 4 quaternions spinning around Y (4*4*4=64B)
        val timeBytes = 16
        val quatBytes = 64
        val totalBin = posBytes + normBytes + idxBytes + idxPad + timeBytes + quatBytes

        val bin = ByteBuffer.allocate(totalBin).order(ByteOrder.LITTLE_ENDIAN)
        for (v in mesh.positions) bin.putFloat(v)
        for (v in mesh.normals) bin.putFloat(v)
        for (idx in mesh.indices) bin.putShort(idx)
        repeat(idxPad) { bin.put(0) }
        val times = floatArrayOf(0f, 2f, 4f, 6f)
        for (t in times) bin.putFloat(t)
        // Quaternions around Y for 0, 120, 240, 360 deg
        val angles = doubleArrayOf(0.0, 2.0 * PI / 3.0, 4.0 * PI / 3.0, 2.0 * PI)
        for (a in angles) {
            val half = a * 0.5
            bin.putFloat(0f)
            bin.putFloat(sin(half).toFloat())
            bin.putFloat(0f)
            bin.putFloat(cos(half).toFloat())
        }
        val binArr = bin.array()

        val posOffset = 0
        val normOffset = posBytes
        val idxOffset = normOffset + normBytes
        val timeOffset = idxOffset + idxBytes + idxPad
        val quatOffset = timeOffset + timeBytes
        val vCount = mesh.positions.size / 3
        val iCount = mesh.indices.size

        val json = """
            {
              "asset":{"version":"2.0","generator":"Jarvis SlideGlbBuilder"},
              "scene":0,
              "scenes":[{"nodes":[0]}],
              "nodes":[{"mesh":0,"rotation":[0,0,0,1]}],
              "meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":1},"indices":2,"material":0}]}],
              "materials":[{"pbrMetallicRoughness":{"baseColorFactor":[$rf,$gf,$bf,1.0],"metallicFactor":0.35,"roughnessFactor":0.32}}],
              "animations":[{"samplers":[{"input":3,"interpolation":"LINEAR","output":4}],"channels":[{"sampler":0,"target":{"node":0,"path":"rotation"}}]}],
              "buffers":[{"byteLength":$totalBin}],
              "bufferViews":[
                {"buffer":0,"byteOffset":$posOffset,"byteLength":$posBytes,"target":34962},
                {"buffer":0,"byteOffset":$normOffset,"byteLength":$normBytes,"target":34962},
                {"buffer":0,"byteOffset":$idxOffset,"byteLength":$idxBytes,"target":34963},
                {"buffer":0,"byteOffset":$timeOffset,"byteLength":$timeBytes},
                {"buffer":0,"byteOffset":$quatOffset,"byteLength":$quatBytes}
              ],
              "accessors":[
                {"bufferView":0,"componentType":5126,"count":$vCount,"type":"VEC3","min":[${mesh.min.first},${mesh.min.second},${mesh.min.third}],"max":[${mesh.max.first},${mesh.max.second},${mesh.max.third}]},
                {"bufferView":1,"componentType":5126,"count":$vCount,"type":"VEC3"},
                {"bufferView":2,"componentType":5123,"count":$iCount,"type":"SCALAR"},
                {"bufferView":3,"componentType":5126,"count":4,"type":"SCALAR","min":[0.0],"max":[6.0]},
                {"bufferView":4,"componentType":5126,"count":4,"type":"VEC4"}
              ]
            }
        """.trimIndent().replace(Regex("\\s+"), " ")

        val rawJson = json.toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - (rawJson.size % 4)) % 4
        val jsonChunkLen = rawJson.size + jsonPad
        val totalLen = 12 + 8 + jsonChunkLen + 8 + binArr.size

        val out = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67) // "glTF"
        out.putInt(2)          // version 2
        out.putInt(totalLen)
        out.putInt(jsonChunkLen)
        out.putInt(0x4E4F534A) // "JSON"
        out.put(rawJson)
        repeat(jsonPad) { out.put(0x20.toByte()) }
        out.putInt(binArr.size)
        out.putInt(0x004E4942) // "BIN\0"
        out.put(binArr)
        return out.array()
    }

    private fun buildSphereMesh(segLon: Int, segLat: Int, radius: Float): MeshData {
        val pos = ArrayList<Float>()
        val norm = ArrayList<Float>()
        val idx = ArrayList<Short>()
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE

        for (y in 0..segLat) {
            val v = y.toDouble() / segLat
            val phi = v * PI
            for (x in 0..segLon) {
                val u = x.toDouble() / segLon
                val theta = u * 2.0 * PI
                val nx = (-cos(theta) * sin(phi)).toFloat()
                val ny = cos(phi).toFloat()
                val nz = (sin(theta) * sin(phi)).toFloat()
                val px = nx * radius; val py = ny * radius; val pz = nz * radius
                pos += px; pos += py; pos += pz
                norm += nx; norm += ny; norm += nz
                minX = min(minX, px); minY = min(minY, py); minZ = min(minZ, pz)
                maxX = max(maxX, px); maxY = max(maxY, py); maxZ = max(maxZ, pz)
            }
        }
        val stride = segLon + 1
        for (y in 0 until segLat) {
            for (x in 0 until segLon) {
                val a = y * stride + x
                val b = a + stride
                idx += a.toShort(); idx += b.toShort(); idx += (a + 1).toShort()
                idx += (a + 1).toShort(); idx += b.toShort(); idx += (b + 1).toShort()
            }
        }
        return MeshData(pos.toFloatArray(), norm.toFloatArray(), idx.toShortArray(), Triple(minX, minY, minZ), Triple(maxX, maxY, maxZ))
    }

    private fun buildTorusMesh(radSeg: Int, tubSeg: Int, majorR: Float, minorR: Float): MeshData {
        val pos = ArrayList<Float>()
        val norm = ArrayList<Float>()
        val idx = ArrayList<Short>()
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE

        for (j in 0..tubSeg) {
            val v = j.toDouble() / tubSeg * 2.0 * PI
            val cv = cos(v); val sv = sin(v)
            for (i in 0..radSeg) {
                val u = i.toDouble() / radSeg * 2.0 * PI
                val cu = cos(u); val su = sin(u)
                val r = majorR + minorR * cv
                val px = (r * cu).toFloat(); val py = (minorR * sv).toFloat(); val pz = (r * su).toFloat()
                val nx = (cv * cu).toFloat(); val ny = sv.toFloat(); val nz = (cv * su).toFloat()
                pos += px; pos += py; pos += pz
                norm += nx; norm += ny; norm += nz
                minX = min(minX, px); minY = min(minY, py); minZ = min(minZ, pz)
                maxX = max(maxX, px); maxY = max(maxY, py); maxZ = max(maxZ, pz)
            }
        }
        val stride = radSeg + 1
        for (j in 0 until tubSeg) {
            for (i in 0 until radSeg) {
                val a = j * stride + i
                val b = a + stride
                idx += a.toShort(); idx += b.toShort(); idx += (a + 1).toShort()
                idx += (a + 1).toShort(); idx += b.toShort(); idx += (b + 1).toShort()
            }
        }
        return MeshData(pos.toFloatArray(), norm.toFloatArray(), idx.toShortArray(), Triple(minX, minY, minZ), Triple(maxX, maxY, maxZ))
    }

    private fun buildBoxClusterMesh(kind: Slide3DKind): MeshData {
        val sx = 0.65f
        val sy = if (kind == Slide3DKind.PODIUMS) 0.36f else if (kind == Slide3DKind.TOPIC_FINANCE) 0.92f else 0.65f
        val sz = 0.65f
        val faces = arrayOf(
            floatArrayOf(0f, 0f, 1f) to arrayOf(floatArrayOf(-sx,-sy,sz), floatArrayOf(sx,-sy,sz), floatArrayOf(sx,sy,sz), floatArrayOf(-sx,sy,sz)),
            floatArrayOf(0f, 0f, -1f) to arrayOf(floatArrayOf(sx,-sy,-sz), floatArrayOf(-sx,-sy,-sz), floatArrayOf(-sx,sy,-sz), floatArrayOf(sx,sy,-sz)),
            floatArrayOf(1f, 0f, 0f) to arrayOf(floatArrayOf(sx,-sy,sz), floatArrayOf(sx,-sy,-sz), floatArrayOf(sx,sy,-sz), floatArrayOf(sx,sy,sz)),
            floatArrayOf(-1f, 0f, 0f) to arrayOf(floatArrayOf(-sx,-sy,-sz), floatArrayOf(-sx,-sy,sz), floatArrayOf(-sx,sy,sz), floatArrayOf(-sx,sy,-sz)),
            floatArrayOf(0f, 1f, 0f) to arrayOf(floatArrayOf(-sx,sy,sz), floatArrayOf(sx,sy,sz), floatArrayOf(sx,sy,-sz), floatArrayOf(-sx,sy,-sz)),
            floatArrayOf(0f, -1f, 0f) to arrayOf(floatArrayOf(-sx,-sy,-sz), floatArrayOf(sx,-sy,-sz), floatArrayOf(sx,-sy,sz), floatArrayOf(-sx,-sy,sz))
        )
        val pos = ArrayList<Float>()
        val norm = ArrayList<Float>()
        val idx = ArrayList<Short>()
        var vBase = 0
        for ((n, corners) in faces) {
            for (c in corners) {
                pos += c[0]; pos += c[1]; pos += c[2]
                norm += n[0]; norm += n[1]; norm += n[2]
            }
            idx += vBase.toShort(); idx += (vBase + 1).toShort(); idx += (vBase + 2).toShort()
            idx += vBase.toShort(); idx += (vBase + 2).toShort(); idx += (vBase + 3).toShort()
            vBase += 4
        }
        return MeshData(pos.toFloatArray(), norm.toFloatArray(), idx.toShortArray(), Triple(-sx, -sy, -sz), Triple(sx, sy, sz))
    }

    /** Encodes a compact 64x64 RGBA shaded 3D fallback PNG purely in Kotlin without Android Bitmap dependencies. */
    fun buildFallbackPng(kind: Slide3DKind, primaryHex: String, accentHex: String): ByteArray {
        val w = 64
        val h = 64
        val (pr, pg, pb) = SlideColors.rgb(primaryHex)
        val (ar, ag, ab) = SlideColors.rgb(accentHex)
        val raw = ByteArray(h * (1 + w * 4))
        var p = 0
        val cx = w / 2.0
        val cy = h / 2.0
        for (y in 0 until h) {
            raw[p++] = 0 // filter none
            for (x in 0 until w) {
                val nx = (x - cx) / (w * 0.42)
                val ny = (y - cy) / (h * 0.42)
                val dist = sqrt(nx * nx + ny * ny)
                val inside = when (kind) {
                    Slide3DKind.CUBES, Slide3DKind.PODIUMS, Slide3DKind.TOPIC_FINANCE ->
                        kotlin.math.abs(nx) < 0.84 && kotlin.math.abs(ny) < 0.84
                    Slide3DKind.RINGS, Slide3DKind.RIBBONS -> dist in 0.42..0.94
                    else -> dist < 0.92
                }
                if (!inside) {
                    raw[p++] = 0; raw[p++] = 0; raw[p++] = 0; raw[p++] = 0
                } else {
                    val light = (0.65 - 0.35 * (nx * 0.6 + ny * 0.7)).coerceIn(0.2, 1.0)
                    val mix = ((x + y).toDouble() / (w + h)).coerceIn(0.0, 1.0)
                    val rr = ((pr * (1 - mix) + ar * mix) * light).toInt().coerceIn(0, 255)
                    val gg = ((pg * (1 - mix) + ag * mix) * light).toInt().coerceIn(0, 255)
                    val bb = ((pb * (1 - mix) + ab * mix) * light).toInt().coerceIn(0, 255)
                    val edgeAlpha = if (dist > 0.86 && kind != Slide3DKind.CUBES) 180 else 245
                    raw[p++] = rr.toByte(); raw[p++] = gg.toByte(); raw[p++] = bb.toByte(); raw[p++] = edgeAlpha.toByte()
                }
            }
        }
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
        deflater.setInput(raw)
        deflater.finish()
        val idatBuf = ByteArrayOutputStream()
        val tmp = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(tmp)
            idatBuf.write(tmp, 0, n)
        }
        deflater.end()

        val png = ByteArrayOutputStream()
        png.write(byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10))
        fun chunk(type: String, data: ByteArray) {
            val len = data.size
            val hdr = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(len).array()
            val tb = type.toByteArray(Charsets.US_ASCII)
            png.write(hdr)
            png.write(tb)
            png.write(data)
            val crc = CRC32().apply { update(tb); update(data) }.value.toInt()
            png.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(crc).array())
        }
        val ihdr = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN)
            .putInt(w).putInt(h).put(8).put(6).put(0).put(0).put(0).array()
        chunk("IHDR", ihdr)
        chunk("IDAT", idatBuf.toByteArray())
        chunk("IEND", ByteArray(0))
        return png.toByteArray()
    }
}
