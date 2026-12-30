package io.viewer360.model

import kotlin.math.max

/** Small value type kept in commonMain so the viewer can be reused on every target. */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun times(scale: Float) = Vec3(x * scale, y * scale, z * scale)
}

data class Model360Texture(
    val type: Int,
    val fileName: String,
)

data class Model360Material(
    val name: String,
    /** The native loader consumes this opaque 48-byte block as 12+12+12+4+4+4. */
    val numericBlock: ByteArray,
    val textures: List<Model360Texture>,
)

data class Bin360Header(
    val modelPath: String,
    val boundsMin: Vec3,
    val boundsMax: Vec3,
    val materials: List<Model360Material>,
    /** This is the first byte after the material table, before the node/mesh block. */
    val materialEndOffset: Int,
    val nodeOrMeshCount: Int?,
    val sourceLength: Int,
)

data class Model360NodeRecord(
    val marker: Int,
    val payload: Int,
    val boundsMin: Vec3,
    val boundsMax: Vec3,
)

data class Model360Binding(
    val first: Int,
    val second: Int,
    val weight: Float,
)

data class Model360Vertex(
    val position: Vec3,
    val normal: Vec3,
    /** 360 stores three texture-coordinate floats; the third is usually zero. */
    val texCoord: Vec3,
)

data class Model360Mesh(
    val bindingIndex: Int,
    val vertices: List<Model360Vertex>,
    val indices: IntArray,
)

data class Bin360Model(
    val header: Bin360Header,
    val nodes: List<Model360NodeRecord>,
    val bindings: List<Model360Binding>,
    val meshes: List<Model360Mesh>,
)

class Bin360FormatException(message: String) : IllegalArgumentException(message)

internal class ByteCursor(private val bytes: ByteArray) {
    var offset: Int = 0
        private set

    val remaining: Int get() = bytes.size - offset

    fun u8(): Int {
        requireAvailable(1)
        return bytes[offset++].toInt() and 0xff
    }

    fun u16LE(): Int {
        requireAvailable(2)
        val result = (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8)
        offset += 2
        return result
    }

    fun u32LE(): Int {
        requireAvailable(4)
        val result = (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)
        offset += 4
        return result
    }

    fun f32LE(): Float {
        requireAvailable(4)
        val bits = (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)
        offset += 4
        return Float.fromBits(bits)
    }

    fun bytes(count: Int): ByteArray {
        require(count >= 0) { "Negative byte count" }
        requireAvailable(count)
        return bytes.copyOfRange(offset, offset + count).also { offset += count }
    }

    fun string8(): String {
        val length = u8()
        val raw = bytes(length)
        return raw.decodeToString()
    }

    fun seek(position: Int) {
        require(position in 0..bytes.size) { "Invalid seek: $position" }
        offset = position
    }

    private fun requireAvailable(count: Int) {
        if (count > remaining) {
            throw Bin360FormatException("360 BIN truncated at 0x${offset.toString(16)}")
        }
    }
}

/**
 * Reads the part of the 360 binary format confirmed from libavm3dalgo-noui.so.
 * Geometry is intentionally left as a separate phase because its node records
 * are more complex than the header/material table.
 */
object Bin360Parser {
    fun inspect(bytes: ByteArray): Bin360Header {
        val cursor = ByteCursor(bytes)
        val modelPath = cursor.string8()
        val boundsMin = Vec3(cursor.f32LE(), cursor.f32LE(), cursor.f32LE())
        val boundsMax = Vec3(cursor.f32LE(), cursor.f32LE(), cursor.f32LE())
        val materialCount = cursor.u8()
        val materials = buildList(materialCount) {
            repeat(materialCount) {
                val name = cursor.string8()
                val numericBlock = cursor.bytes(48)
                val textureCount = cursor.u8()
                val textures = buildList(textureCount) {
                    repeat(textureCount) {
                        add(Model360Texture(type = cursor.u8(), fileName = cursor.string8()))
                    }
                }
                add(Model360Material(name, numericBlock, textures))
            }
        }
        val materialEndOffset = cursor.offset
        val nodeOrMeshCount = if (cursor.remaining > 0) cursor.u8() else null
        return Bin360Header(
            modelPath = modelPath,
            boundsMin = boundsMin,
            boundsMax = boundsMax,
            materials = materials,
            materialEndOffset = materialEndOffset,
            nodeOrMeshCount = nodeOrMeshCount,
            sourceLength = bytes.size,
        )
    }

    fun parseModel(bytes: ByteArray): Bin360Model {
        val header = inspect(bytes)
        val cursor = ByteCursor(bytes)
        cursor.seek(header.materialEndOffset)

        val nodeCount = if (cursor.remaining > 0) cursor.u8() else 0
        if (header.nodeOrMeshCount != nodeCount) {
            throw Bin360FormatException("Node count changed between header passes")
        }
        val nodes = buildList(nodeCount) {
            repeat(nodeCount) {
                val marker = cursor.u8()
                val payload = cursor.u32LE()
                val boundsMin = Vec3(cursor.f32LE(), cursor.f32LE(), cursor.f32LE())
                val boundsMax = Vec3(cursor.f32LE(), cursor.f32LE(), cursor.f32LE())
                add(Model360NodeRecord(marker, payload, boundsMin, boundsMax))
            }
        }

        cursor.seek(header.materialEndOffset + 1 + nodes.size * 29)
        val actualBindingCount = if (cursor.remaining > 0) cursor.u8() else 0
        val parsedBindings = buildList(actualBindingCount) {
            repeat(actualBindingCount) {
                add(Model360Binding(cursor.u16LE(), cursor.u16LE(), cursor.f32LE()))
            }
        }
        val meshCount = if (cursor.remaining > 0) cursor.u8() else 0
        val meshes = buildList(meshCount) {
            repeat(meshCount) { meshIndex ->
                val vertexCount = cursor.u16LE()
                val indexCount = cursor.u16LE()
                val vertices = buildList(vertexCount) {
                    repeat(vertexCount) {
                        add(
                            Model360Vertex(
                                position = Vec3(cursor.f32LE(), cursor.f32LE(), cursor.f32LE()),
                                normal = Vec3(cursor.f32LE(), cursor.f32LE(), cursor.f32LE()),
                                texCoord = Vec3(cursor.f32LE(), cursor.f32LE(), cursor.f32LE()),
                            ),
                        )
                    }
                }
                val indices = IntArray(indexCount) { cursor.u16LE() }
                add(Model360Mesh(meshIndex, vertices, indices))
            }
        }
        if (cursor.offset != bytes.size) {
            throw Bin360FormatException(
                "360 BIN has ${bytes.size - cursor.offset} trailing bytes at 0x${cursor.offset.toString(16)}",
            )
        }
        return Bin360Model(header, nodes, parsedBindings, meshes)
    }
}

private class ByteWriter(initialCapacity: Int = 4096) {
    private var bytes = ByteArray(initialCapacity)
    private var size = 0

    fun u8(value: Int) {
        require(value in 0..0xff) { "u8 out of range: $value" }
        ensure(1)
        bytes[size++] = value.toByte()
    }

    fun u16LE(value: Int) {
        require(value in 0..0xffff) { "u16 out of range: $value" }
        ensure(2)
        bytes[size++] = value.toByte()
        bytes[size++] = (value ushr 8).toByte()
    }

    fun u32LE(value: Int) {
        ensure(4)
        bytes[size++] = value.toByte()
        bytes[size++] = (value ushr 8).toByte()
        bytes[size++] = (value ushr 16).toByte()
        bytes[size++] = (value ushr 24).toByte()
    }

    fun f32LE(value: Float) = u32LE(value.toRawBits())

    fun string8(value: String) {
        val encoded = value.encodeToByteArray()
        u8(encoded.size)
        write(encoded)
    }

    fun write(value: ByteArray) {
        ensure(value.size)
        value.copyInto(bytes, destinationOffset = size)
        size += value.size
    }

    fun result(): ByteArray = bytes.copyOf(size)

    private fun ensure(count: Int) {
        val required = size + count
        if (required > bytes.size) bytes = bytes.copyOf(maxOf(required, bytes.size * 2))
    }
}

/** Writer for the verified 360 binary layout. It also enables byte-for-byte round trips. */
object Bin360Writer {
    fun write(model: Bin360Model): ByteArray {
        require(model.header.materials.size <= 0xff)
        require(model.nodes.size <= 0xff)
        require(model.bindings.size <= 0xff)
        require(model.meshes.size <= 0xff)
        val writer = ByteWriter()
        writer.string8(model.header.modelPath)
        writeVec3(writer, model.header.boundsMin)
        writeVec3(writer, model.header.boundsMax)
        writer.u8(model.header.materials.size)
        model.header.materials.forEach { material ->
            writer.string8(material.name)
            require(material.numericBlock.size == 48) { "360 material block must be 48 bytes" }
            writer.write(material.numericBlock)
            require(material.textures.size <= 0xff)
            writer.u8(material.textures.size)
            material.textures.forEach { texture ->
                writer.u8(texture.type)
                writer.string8(texture.fileName)
            }
        }
        writer.u8(model.nodes.size)
        model.nodes.forEach { node ->
            writer.u8(node.marker)
            writer.u32LE(node.payload)
            writeVec3(writer, node.boundsMin)
            writeVec3(writer, node.boundsMax)
        }
        writer.u8(model.bindings.size)
        model.bindings.forEach { binding ->
            writer.u16LE(binding.first)
            writer.u16LE(binding.second)
            writer.f32LE(binding.weight)
        }
        writer.u8(model.meshes.size)
        model.meshes.forEach { mesh ->
            require(mesh.vertices.size <= 0xffff)
            require(mesh.indices.size <= 0xffff)
            writer.u16LE(mesh.vertices.size)
            writer.u16LE(mesh.indices.size)
            mesh.vertices.forEach { vertex ->
                writeVec3(writer, vertex.position)
                writeVec3(writer, vertex.normal)
                writeVec3(writer, vertex.texCoord)
            }
            mesh.indices.forEach { index -> writer.u16LE(index) }
        }
        return writer.result()
    }

    private fun writeVec3(writer: ByteWriter, value: Vec3) {
        writer.f32LE(value.x)
        writer.f32LE(value.y)
        writer.f32LE(value.z)
    }
}

enum class PartRole {
    BODY,
    FRONT_LEFT_DOOR,
    FRONT_RIGHT_DOOR,
    REAR_LEFT_DOOR,
    REAR_RIGHT_DOOR,
    HOOD,
    TRUNK,
    FRONT_RIGHT_WHEEL, FRONT_LEFT_WHEEL, REAR_RIGHT_WHEEL, REAR_LEFT_WHEEL,
    UNKNOWN;

    val isDoor get() = name.endsWith("_DOOR")
    val isWheel get() = name.endsWith("_WHEEL")
    val canOpen get() = isDoor || this == HOOD || this == TRUNK

    companion object {
        fun fromNodeName(name: String): PartRole {
            val n = name.lowercase().replace('-', '_').replace(' ', '_')
            if (n.contains("hood") || n.contains("bonnet") || n.contains("kapot")) return HOOD
            if (n.contains("trunk") || n.contains("boot") || n.contains("tailgate") || n.contains("bagazh")) return TRUNK
            if (!n.contains("door") && !n.contains("dver") && !n.contains("door_")) return UNKNOWN
            val left = n.contains("left") || n.contains("_l") || n.endsWith("l")
            val rear = n.contains("rear") || n.contains("back") || n.contains("zad")
            return when {
                rear && left -> REAR_LEFT_DOOR
                rear -> REAR_RIGHT_DOOR
                left -> FRONT_LEFT_DOOR
                else -> FRONT_RIGHT_DOOR
            }
        }
    }
}

data class ModelNode(
    val id: String,
    val name: String,
    val parentId: String? = null,
    val role: PartRole = PartRole.fromNodeName(name),
    val pivot: Vec3 = Vec3(0f, 0f, 0f),
    val travel: Vec3? = null,
)

data class PartPose(
    val openAmount: Float,
    val angleDegrees: Float,
    val hingeAxis: Vec3,
    val translation: Vec3 = Vec3(0f, 0f, 0f),
)

/** Shared viewer state. The renderer only consumes these poses. */
class ModelController(nodes: List<ModelNode>) {
    val nodes: List<ModelNode> = nodes
    private val openAmounts = nodes.associate { it.id to 0f }.toMutableMap()
    private val manualAngles = mutableMapOf<String, Float>()

    fun setOpen(role: PartRole, open: Boolean) {
        nodes.filter { it.role == role }.forEach { openAmounts[it.id] = if (open) 1f else 0f }
    }

    fun setAllDoors(open: Boolean) {
        nodes.filter { it.role.isDoor }.forEach { openAmounts[it.id] = if (open) 1f else 0f }
    }

    fun setAngle(nodeId: String, degrees: Float) {
        if (openAmounts.containsKey(nodeId)) manualAngles[nodeId] = degrees
    }

    fun setOpenAmount(nodeId: String, amount: Float) {
        if (openAmounts.containsKey(nodeId)) openAmounts[nodeId] = amount.coerceIn(0f, 1f)
    }

    fun pose(node: ModelNode): PartPose {
        val amount = openAmounts[node.id] ?: 0f
        val defaultAngle = when (node.role) {
            PartRole.FRONT_LEFT_DOOR, PartRole.REAR_LEFT_DOOR -> -62f
            PartRole.FRONT_RIGHT_DOOR, PartRole.REAR_RIGHT_DOOR -> 62f
            PartRole.HOOD -> 48f
            PartRole.TRUNK -> -60f
            else -> 0f
        }
        val axis = when (node.role) {
            PartRole.HOOD, PartRole.TRUNK -> Vec3(1f, 0f, 0f)
            else -> Vec3(0f, 0f, 1f)
        }
        node.travel?.let { return PartPose(amount, 0f, axis, it * amount) }
        return PartPose(amount, manualAngles[node.id] ?: defaultAngle * amount, axis)
    }

    fun openAmount(nodeId: String): Float = openAmounts[nodeId] ?: 0f
}

fun manifestJson(nodes: List<ModelNode>): String {
    fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
    return buildString {
        append("{\n  \"nodes\": [\n")
        nodes.forEachIndexed { index, node ->
            append("    {\"id\":\"").append(escape(node.id))
                .append("\",\"name\":\"").append(escape(node.name))
                .append("\",\"parentId\":")
                .append(node.parentId?.let { "\"${escape(it)}\"" } ?: "null")
                .append(",\"role\":\"").append(node.role.name).append("\"}")
            if (index != nodes.lastIndex) append(',')
            append('\n')
        }
        append("  ]\n}\n")
    }
}

fun Bin360Header.summaryLine(): String {
    val extent = boundsMax - boundsMin
    val largest = max(extent.x, max(extent.y, extent.z))
    return "${modelPath} | materials=${materials.size}, nodes=$nodeOrMeshCount, " +
        "size=$largest, headerEnd=0x${materialEndOffset.toString(16)}"
}
