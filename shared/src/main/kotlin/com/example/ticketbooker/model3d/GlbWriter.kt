package com.example.ticketbooker.model3d

import com.example.ticketbooker.geometry.Vec3
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * Minimal glTF 2.0 binary (.glb) writer: named nodes, one mesh per node, one primitive per
 * material, flat-shaded triangles with positions and normals, and PBR metallic-roughness materials
 * (plus the emissive-strength and unlit extensions). Enough for generated architecture; no textures.
 */
class Material(
    val name: String,
    /** sRGB color, 0xRRGGBB. */
    val color: Long,
    val alpha: Float = 1f,
    val metallic: Float = 0f,
    val roughness: Float = 0.85f,
    /** sRGB emissive color, 0xRRGGBB. */
    val emissive: Long? = null,
    val emissiveStrength: Float = 1f,
    val unlit: Boolean = false,
)

class FloatList(capacity: Int = 1024) {
    var data = FloatArray(capacity); private set
    var size = 0; private set
    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(maxOf(16, size * 2))
        data[size++] = v
    }
}

class IntList(capacity: Int = 1024) {
    var data = IntArray(capacity); private set
    var size = 0; private set
    fun add(v: Int) {
        if (size == data.size) data = data.copyOf(maxOf(16, size * 2))
        data[size++] = v
    }
}

/**
 * Triangles for one material within one node. Flat shading: every face has its own vertices.
 *
 * Optional per-vertex colour: set [paint] before adding faces and they carry that colour, which
 * multiplies the material's. Lets many colours share one material, so one draw call.
 */
class Geometry {
    val positions = FloatList()
    val normals = FloatList()
    val colors = FloatList(0)
    val indices = IntList()
    val vertexCount get() = positions.size / 3
    val hasColors get() = colors.size > 0

    /** sRGB 0xRRGGBB for the faces added next; null = white. */
    var paint: Long? = null
        set(value) {
            field = value
            paintLinear = value?.let(::linearRgb)
            if (value != null && !hasColors) repeat(vertexCount) { colors.add(1f); colors.add(1f); colors.add(1f) }
        }
    private var paintLinear: Triple<Float, Float, Float>? = null

    private fun vertex(p: Vec3, n: Vec3): Int {
        positions.add(p.x); positions.add(p.y); positions.add(p.z)
        normals.add(n.x); normals.add(n.y); normals.add(n.z)
        if (hasColors || paintLinear != null) {
            val (r, g, b) = paintLinear ?: Triple(1f, 1f, 1f)
            colors.add(r); colors.add(g); colors.add(b)
        }
        return vertexCount - 1
    }

    /** Planar polygon (3 or 4 corners, any winding). The normal faces [towards]; triangles wind counter-clockwise around it. */
    fun face(corners: List<Vec3>, towards: Vec3) {
        val (a, b, c) = corners
        val raw = (b - a) cross (c - a)
        if (raw.length() < 1e-9f) return
        var n = raw.normalized()
        val ccw = (n dot towards) >= 0f
        if (!ccw) n = n * -1f
        val first = vertexCount
        corners.forEach { vertex(it, n) }
        for (i in 1 until corners.size - 1) {
            if (ccw) { indices.add(first); indices.add(first + i); indices.add(first + i + 1) }
            else { indices.add(first); indices.add(first + i + 1); indices.add(first + i) }
        }
    }

    fun quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, towards: Vec3) = face(listOf(a, b, c, d), towards)

    /**
     * Axis-aligned box in a local frame, mapped to world space by [map] (which must be a rotation
     * plus translation). Faces point away from the box centre. The bottom face is skipped unless asked for.
     */
    fun box(
        map: (x: Float, y: Float, z: Float) -> Vec3,
        x0: Float, x1: Float, y0: Float, y1: Float, z0: Float, z1: Float,
        bottom: Boolean = false,
    ) {
        val c = map((x0 + x1) / 2, (y0 + y1) / 2, (z0 + z1) / 2)
        fun f(vararg p: Vec3) {
            val list = p.toList()
            val fc = list.reduce(Vec3::plus) * (1f / list.size)
            face(list, fc - c)
        }
        val p000 = map(x0, y0, z0); val p100 = map(x1, y0, z0); val p010 = map(x0, y1, z0); val p110 = map(x1, y1, z0)
        val p001 = map(x0, y0, z1); val p101 = map(x1, y0, z1); val p011 = map(x0, y1, z1); val p111 = map(x1, y1, z1)
        f(p010, p110, p111, p011) // top
        if (bottom) f(p000, p100, p101, p001)
        f(p000, p100, p110, p010) // z0
        f(p001, p101, p111, p011) // z1
        f(p000, p001, p011, p010) // x0
        f(p100, p101, p111, p110) // x1
    }

    /** Square-section beam from [p] to [q], [width] metres across. */
    fun beam(p: Vec3, q: Vec3, width: Float) {
        val d = (q - p).normalized()
        var u = d cross Vec3.UP
        if (u.length() < 1e-4f) u = d cross Vec3(1f, 0f, 0f)
        u = u.normalized() * (width / 2)
        val v = (u cross d).normalized() * (width / 2)
        val len = (q - p).length()
        box({ x, y, z -> p + u * x + v * y + d * z }, -1f, 1f, -1f, 1f, 0f, len, bottom = true)
    }
}

class ModelBuilder {
    private val materials = ArrayList<Material>()
    private val materialIndex = HashMap<String, Int>()
    private val nodes = LinkedHashMap<String, LinkedHashMap<Int, Geometry>>()

    fun material(m: Material): Int = materialIndex.getOrPut(m.name) { materials += m; materials.lastIndex }

    /** Geometry of [node] drawn with [material]. */
    fun geo(node: String, material: Material): Geometry =
        nodes.getOrPut(node) { LinkedHashMap() }.getOrPut(material(material)) { Geometry() }

    val vertexCount get() = nodes.values.sumOf { m -> m.values.sumOf { it.vertexCount } }

    fun toGlb(): ByteArray {
        val parts = nodes.mapValues { (_, byMat) -> byMat.filterValues { it.vertexCount > 0 } }.filterValues { it.isNotEmpty() }
        val binSize = parts.values.sumOf { m -> m.values.sumOf { it.vertexCount * (if (it.hasColors) 36 else 24) + it.indices.size * 4 } }
        val bin = ByteBuffer.allocate(binSize).order(ByteOrder.LITTLE_ENDIAN)

        val bufferViews = buildJsonArray {}.toMutableList()
        val accessors = buildJsonArray {}.toMutableList()
        val meshes = ArrayList<JsonObject>()
        val gltfNodes = ArrayList<JsonObject>()

        fun view(offset: Int, length: Int, target: Int): Int {
            bufferViews += buildJsonObject {
                put("buffer", 0); put("byteOffset", offset); put("byteLength", length); put("target", target)
            }
            return bufferViews.lastIndex
        }

        for ((nodeName, byMat) in parts) {
            val primitives = buildJsonArray {
                for ((mat, g) in byMat) {
                    val vc = g.vertexCount
                    // Positions, with bounds (required by the spec).
                    val posOffset = bin.position()
                    val min = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
                    val max = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
                    for (i in 0 until vc * 3) {
                        val v = g.positions.data[i]
                        bin.putFloat(v)
                        val k = i % 3
                        if (v < min[k]) min[k] = v
                        if (v > max[k]) max[k] = v
                    }
                    val posView = view(posOffset, vc * 12, 34962)
                    accessors += buildJsonObject {
                        put("bufferView", posView); put("componentType", 5126); put("count", vc); put("type", "VEC3")
                        putJsonArray("min") { min.forEach { add(it) } }
                        putJsonArray("max") { max.forEach { add(it) } }
                    }
                    val posAccessor = accessors.lastIndex

                    val nrmOffset = bin.position()
                    for (i in 0 until vc * 3) bin.putFloat(g.normals.data[i])
                    val nrmView = view(nrmOffset, vc * 12, 34962)
                    accessors += buildJsonObject {
                        put("bufferView", nrmView); put("componentType", 5126); put("count", vc); put("type", "VEC3")
                    }
                    val nrmAccessor = accessors.lastIndex

                    var colAccessor = -1
                    if (g.hasColors) {
                        val colOffset = bin.position()
                        for (i in 0 until vc * 3) bin.putFloat(g.colors.data[i])
                        val colView = view(colOffset, vc * 12, 34962)
                        accessors += buildJsonObject {
                            put("bufferView", colView); put("componentType", 5126); put("count", vc); put("type", "VEC3")
                        }
                        colAccessor = accessors.lastIndex
                    }

                    val idxOffset = bin.position()
                    for (i in 0 until g.indices.size) bin.putInt(g.indices.data[i])
                    val idxView = view(idxOffset, g.indices.size * 4, 34963)
                    accessors += buildJsonObject {
                        put("bufferView", idxView); put("componentType", 5125); put("count", g.indices.size); put("type", "SCALAR")
                    }
                    val idxAccessor = accessors.lastIndex

                    add(buildJsonObject {
                        putJsonObject("attributes") {
                            put("POSITION", posAccessor); put("NORMAL", nrmAccessor)
                            if (colAccessor >= 0) put("COLOR_0", colAccessor)
                        }
                        put("indices", idxAccessor)
                        put("material", mat)
                        put("mode", 4)
                    })
                }
            }
            meshes += buildJsonObject { put("name", nodeName); put("primitives", primitives) }
            gltfNodes += buildJsonObject { put("name", nodeName); put("mesh", meshes.lastIndex) }
        }

        val usesEmissiveStrength = materials.any { it.emissive != null && it.emissiveStrength != 1f }
        val usesUnlit = materials.any { it.unlit }
        val json = buildJsonObject {
            putJsonObject("asset") { put("version", "2.0"); put("generator", "TicketBooker StadiumModelBuilder") }
            if (usesEmissiveStrength || usesUnlit) putJsonArray("extensionsUsed") {
                if (usesEmissiveStrength) add("KHR_materials_emissive_strength")
                if (usesUnlit) add("KHR_materials_unlit")
            }
            put("scene", 0)
            putJsonArray("scenes") { add(buildJsonObject { putJsonArray("nodes") { gltfNodes.indices.forEach { add(it) } } }) }
            put("nodes", kotlinx.serialization.json.JsonArray(gltfNodes))
            put("meshes", kotlinx.serialization.json.JsonArray(meshes))
            putJsonArray("materials") { materials.forEach { add(materialJson(it)) } }
            put("accessors", kotlinx.serialization.json.JsonArray(accessors))
            put("bufferViews", kotlinx.serialization.json.JsonArray(bufferViews))
            putJsonArray("buffers") { add(buildJsonObject { put("byteLength", binSize) }) }
        }

        val jsonBytes = json.toString().toByteArray(Charsets.UTF_8).let { b ->
            val padded = (b.size + 3) / 4 * 4
            ByteArray(padded) { i -> if (i < b.size) b[i] else 0x20 }
        }
        val total = 12 + 8 + jsonBytes.size + 8 + binSize
        return ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x46546C67) // "glTF"
            putInt(2)
            putInt(total)
            putInt(jsonBytes.size); putInt(0x4E4F534A) // JSON chunk
            put(jsonBytes)
            putInt(binSize); putInt(0x004E4942) // BIN chunk
            put(bin.array())
        }.array()
    }

    private fun materialJson(m: Material) = buildJsonObject {
        put("name", m.name)
        putJsonObject("pbrMetallicRoughness") {
            val (r, g, b) = linear(m.color)
            putJsonArray("baseColorFactor") { add(r); add(g); add(b); add(m.alpha) }
            put("metallicFactor", m.metallic)
            put("roughnessFactor", m.roughness)
        }
        put("doubleSided", true)
        if (m.alpha < 1f) put("alphaMode", "BLEND")
        m.emissive?.let { e ->
            val (r, g, b) = linear(e)
            putJsonArray("emissiveFactor") { add(r); add(g); add(b) }
        }
        val strength = m.emissive != null && m.emissiveStrength != 1f
        if (strength || m.unlit) putJsonObject("extensions") {
            if (strength) putJsonObject("KHR_materials_emissive_strength") { put("emissiveStrength", m.emissiveStrength) }
            if (m.unlit) putJsonObject("KHR_materials_unlit") {}
        }
    }

    private fun linear(rgb: Long) = linearRgb(rgb)
}

/** sRGB 0xRRGGBB to linear RGB (glTF colours are linear). */
fun linearRgb(rgb: Long): Triple<Float, Float, Float> {
    fun ch(shift: Int): Float {
        val c = ((rgb shr shift) and 0xFF) / 255f
        return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }
    return Triple(ch(16), ch(8), ch(0))
}
