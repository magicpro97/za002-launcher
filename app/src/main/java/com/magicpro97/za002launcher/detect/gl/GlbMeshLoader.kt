package com.magicpro97.za002launcher.detect.gl

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin, zero-dependency glTF 2.0 Binary (.glb) parser for ZA002 OpenGL ES 2.0.
 *
 * Extracts mesh primitives (positions, normals, optional TEXCOORD_0 UVs, triangle indices)
 * and basic PBR material colors (baseColorFactor, emissiveFactor) ready for direct VBO/IBO upload.
 *
 * No Sculta or heavy 3D engine is bundled at runtime; all .glb assets in `assets/3d/`
 * are pre-built at build-time via Sculta CLI (`tools/sculta/`).
 */
internal data class GlbMaterial(
    val name: String,
    val baseColor: FloatArray = floatArrayOf(0.8f, 0.8f, 0.8f, 1.0f),
    val emissive: FloatArray = floatArrayOf(0f, 0f, 0f),
)

internal data class GlbPrimitive(
    val name: String,
    val positions: FloatArray, // 3 floats per vertex (x, y, z)
    val normals: FloatArray,   // 3 floats per vertex (nx, ny, nz)
    val uvs: FloatArray,       // 2 floats per vertex (u, v); synthesized planar UV if absent
    val indices: ShortArray,   // unsigned 16-bit triangle indices (GL_UNSIGNED_SHORT)
    val material: GlbMaterial,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3
}

internal data class GlbScene(
    val primitives: List<GlbPrimitive>,
    val minBounds: FloatArray, // [minX, minY, minZ]
    val maxBounds: FloatArray, // [maxX, maxY, maxZ]
) {
    val totalVertices: Int get() = primitives.sumOf { it.vertexCount }
    val totalTriangles: Int get() = primitives.sumOf { it.triangleCount }
}

internal object GlbMeshLoader {
    private const val GLB_MAGIC = 0x46546C67 // "glTF"
    private const val GLB_VERSION = 2
    private const val CHUNK_JSON = 0x4E4F534A // "JSON"
    private const val CHUNK_BIN = 0x004E4942  // "BIN\0"

    private const val COMP_UNSIGNED_BYTE = 5121
    private const val COMP_UNSIGNED_SHORT = 5123
    private const val COMP_UNSIGNED_INT = 5125
    private const val COMP_FLOAT = 5126

    fun parse(stream: InputStream): GlbScene = parse(stream.readBytes())

    fun parse(bytes: ByteArray): GlbScene {
        require(bytes.size >= 12) { "GLB too small (${bytes.size} bytes)" }
        val header = ByteBuffer.wrap(bytes, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
        val magic = header.int
        val version = header.int
        val totalLength = header.int
        require(magic == GLB_MAGIC) { "Invalid GLB magic: 0x${magic.toString(16)}" }
        require(version == GLB_VERSION) { "Unsupported GLB version: $version" }
        require(totalLength <= bytes.size) { "Truncated GLB: header=$totalLength, actual=${bytes.size}" }

        var jsonText: String? = null
        var binOffset = -1
        var binLength = 0

        var cursor = 12
        while (cursor + 8 <= totalLength) {
            val chunkHdr = ByteBuffer.wrap(bytes, cursor, 8).order(ByteOrder.LITTLE_ENDIAN)
            val chunkLen = chunkHdr.int
            val chunkType = chunkHdr.int
            val dataStart = cursor + 8
            require(dataStart + chunkLen <= totalLength) { "Truncated GLB chunk at $cursor" }
            when (chunkType) {
                CHUNK_JSON -> jsonText = String(bytes, dataStart, chunkLen, Charsets.UTF_8).trimEnd('\u0000', ' ')
                CHUNK_BIN -> {
                    binOffset = dataStart
                    binLength = chunkLen
                }
            }
            cursor = dataStart + chunkLen
        }

        val root = JSONObject(requireNotNull(jsonText) { "Missing JSON chunk in GLB" })
        val binBuf = if (binOffset >= 0) {
            ByteBuffer.wrap(bytes, binOffset, binLength).slice().order(ByteOrder.LITTLE_ENDIAN)
        } else {
            ByteBuffer.allocate(0).order(ByteOrder.LITTLE_ENDIAN)
        }

        val materials = parseMaterials(root.optJSONArray("materials"))
        val bufferViews = root.optJSONArray("bufferViews") ?: JSONArray()
        val accessors = root.optJSONArray("accessors") ?: JSONArray()
        val meshes = root.optJSONArray("meshes") ?: JSONArray()

        val primitives = ArrayList<GlbPrimitive>()
        val minB = floatArrayOf(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
        val maxB = floatArrayOf(Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY)

        for (mIdx in 0 until meshes.length()) {
            val mesh = meshes.getJSONObject(mIdx)
            val meshName = mesh.optString("name", "mesh_$mIdx")
            val prims = mesh.optJSONArray("primitives") ?: continue
            for (pIdx in 0 until prims.length()) {
                val prim = prims.getJSONObject(pIdx)
                val attrs = prim.optJSONObject("attributes") ?: continue
                if (!attrs.has("POSITION")) continue

                val positions = readFloatAccessor(attrs.getInt("POSITION"), 3, accessors, bufferViews, binBuf)
                val vertexCount = positions.size / 3
                val normals = if (attrs.has("NORMAL")) {
                    readFloatAccessor(attrs.getInt("NORMAL"), 3, accessors, bufferViews, binBuf)
                } else {
                    FloatArray(vertexCount * 3) { i -> if (i % 3 == 1) 1f else 0f }
                }
                val uvs = if (attrs.has("TEXCOORD_0")) {
                    readFloatAccessor(attrs.getInt("TEXCOORD_0"), 2, accessors, bufferViews, binBuf)
                } else {
                    synthesizePlanarUvs(positions)
                }

                val indices = if (prim.has("indices")) {
                    readIndexAccessor(prim.getInt("indices"), accessors, bufferViews, binBuf)
                } else {
                    ShortArray(vertexCount) { it.toShort() }
                }

                for (v in 0 until vertexCount) {
                    val x = positions[v * 3]
                    val y = positions[v * 3 + 1]
                    val z = positions[v * 3 + 2]
                    if (x < minB[0]) minB[0] = x
                    if (y < minB[1]) minB[1] = y
                    if (z < minB[2]) minB[2] = z
                    if (x > maxB[0]) maxB[0] = x
                    if (y > maxB[1]) maxB[1] = y
                    if (z > maxB[2]) maxB[2] = z
                }

                val matIdx = prim.optInt("material", -1)
                val material = materials.getOrNull(matIdx) ?: GlbMaterial("default")
                primitives += GlbPrimitive(
                    name = if (prims.length() == 1) meshName else "${meshName}_$pIdx",
                    positions = positions,
                    normals = normals,
                    uvs = uvs,
                    indices = indices,
                    material = material,
                )
            }
        }

        if (primitives.isEmpty()) {
            minB.fill(0f)
            maxB.fill(0f)
        }
        return GlbScene(primitives, minB, maxB)
    }

    private fun parseMaterials(arr: JSONArray?): List<GlbMaterial> {
        if (arr == null) return emptyList()
        return List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            val name = obj.optString("name", "mat_$i")
            val pbr = obj.optJSONObject("pbrMetallicRoughness")
            val baseColor = readColor4(pbr?.optJSONArray("baseColorFactor"), floatArrayOf(0.8f, 0.8f, 0.8f, 1.0f))
            val emissive = readColor3(obj.optJSONArray("emissiveFactor"), floatArrayOf(0f, 0f, 0f))
            GlbMaterial(name, baseColor, emissive)
        }
    }

    private fun readColor4(arr: JSONArray?, fallback: FloatArray): FloatArray {
        if (arr == null || arr.length() < 4) return fallback
        return floatArrayOf(
            arr.getDouble(0).toFloat(),
            arr.getDouble(1).toFloat(),
            arr.getDouble(2).toFloat(),
            arr.getDouble(3).toFloat(),
        )
    }

    private fun readColor3(arr: JSONArray?, fallback: FloatArray): FloatArray {
        if (arr == null || arr.length() < 3) return fallback
        return floatArrayOf(
            arr.getDouble(0).toFloat(),
            arr.getDouble(1).toFloat(),
            arr.getDouble(2).toFloat(),
        )
    }

    private fun readFloatAccessor(
        accessorIdx: Int,
        components: Int,
        accessors: JSONArray,
        bufferViews: JSONArray,
        bin: ByteBuffer,
    ): FloatArray {
        val acc = accessors.getJSONObject(accessorIdx)
        val count = acc.getInt("count")
        val compType = acc.getInt("componentType")
        require(compType == COMP_FLOAT) { "Expected FLOAT accessor, got $compType" }
        val bv = bufferViews.getJSONObject(acc.getInt("bufferView"))
        val baseOffset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
        val stride = bv.optInt("byteStride", 0).let { if (it > 0) it else components * 4 }
        val out = FloatArray(count * components)
        for (i in 0 until count) {
            val pos = baseOffset + i * stride
            for (c in 0 until components) {
                out[i * components + c] = bin.getFloat(pos + c * 4)
            }
        }
        return out
    }

    private fun readIndexAccessor(
        accessorIdx: Int,
        accessors: JSONArray,
        bufferViews: JSONArray,
        bin: ByteBuffer,
    ): ShortArray {
        val acc = accessors.getJSONObject(accessorIdx)
        val count = acc.getInt("count")
        val compType = acc.getInt("componentType")
        val bv = bufferViews.getJSONObject(acc.getInt("bufferView"))
        val baseOffset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
        val out = ShortArray(count)
        when (compType) {
            COMP_UNSIGNED_BYTE -> {
                for (i in 0 until count) out[i] = (bin.get(baseOffset + i).toInt() and 0xFF).toShort()
            }
            COMP_UNSIGNED_SHORT -> {
                for (i in 0 until count) out[i] = bin.getShort(baseOffset + i * 2)
            }
            COMP_UNSIGNED_INT -> {
                for (i in 0 until count) {
                    val v = bin.getInt(baseOffset + i * 4)
                    require(v in 0..65535) { "Index $v exceeds GL_UNSIGNED_SHORT limit" }
                    out[i] = v.toShort()
                }
            }
            else -> error("Unsupported index componentType: $compType")
        }
        return out
    }

    private fun synthesizePlanarUvs(positions: FloatArray): FloatArray {
        val count = positions.size / 3
        val uvs = FloatArray(count * 2)
        for (i in 0 until count) {
            val x = positions[i * 3]
            val z = positions[i * 3 + 2]
            uvs[i * 2] = (x / 10.64f) + 0.5f
            uvs[i * 2 + 1] = (z / 10.64f) + 0.5f
        }
        return uvs
    }
}
