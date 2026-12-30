package io.viewer360.model

// 360 coordinates: +Y forward, +X passenger side (right), +Z up.
enum class Lamp { HEAD, BRAKE, LEFT, RIGHT }

data class Surface(
    val diffuse: Vec3,
    val specular: Vec3,
    val alpha: Float = 1f,
    val texture: String? = null,
    val paint: Boolean = false,
    val glass: Boolean = false,
    val lamp: Lamp? = null,
    val gloss: Float = 0.6f,
    val rearPosition: Boolean = false,
)

data class SceneMesh(
    val mesh: Model360Mesh,
    val role: PartRole,
    val surface: Surface,
    val name: String,
    /** Original component byte, retained on both sides of any preview seam. */
    val componentCode: Int? = null,
)

class CarScene(
    val name: String,
    val min: Vec3,
    val max: Vec3,
    val meshes: List<SceneMesh>,
    val nodes: List<ModelNode>,
    /** Unsplit BIN scene with the lid fixed, available only when preview motion was inferred. */
    val withoutTrunkEstimate: CarScene? = null,
) {
    val center = (max + min) * .5f
    val size = (max - min).let { maxOf(it.x, it.y, it.z) }
    val lamps = meshes.mapNotNull { it.surface.lamp }.toSet()
    val vertexCount = meshes.sumOf { it.mesh.vertices.size }
    val triangleCount = meshes.sumOf { it.mesh.indices.size / 3 }

    init {
        require(size.isFinite() && size > 0f && meshes.isNotEmpty()) { "The model is empty or has invalid dimensions." }
        for (part in meshes) {
            val m = part.mesh
            require(m.indices.size % 3 == 0 && m.indices.all { it in m.vertices.indices }) {
                "Invalid indices in mesh ${m.bindingIndex}"
            }
            require(m.vertices.all { it.position.finite() && it.normal.finite() && it.texCoord.finite() }) {
                "Invalid coordinates in mesh ${m.bindingIndex}"
            }
        }
    }
}

private fun Vec3.finite() = x.isFinite() && y.isFinite() && z.isFinite()

private val doors = listOf(PartRole.FRONT_RIGHT_DOOR, PartRole.FRONT_LEFT_DOOR,
    PartRole.REAR_RIGHT_DOOR, PartRole.REAR_LEFT_DOOR)
private val wheels = listOf(PartRole.FRONT_RIGHT_WHEEL, PartRole.FRONT_LEFT_WHEEL,
    PartRole.REAR_RIGHT_WHEEL, PartRole.REAR_LEFT_WHEEL)

// The low byte is a part code. The following byte indexes the material.
// The component lookup in AVM3D (0x5e95d0) maps multiple codes to the same transform.
internal fun roleFor(code: Int): PartRole = when (code) {
    9, 71, 73 -> doors[0]
    10, 72, 74 -> doors[1]
    in 51..70 -> doors[(code - 51) % 4]
    in 194..197 -> doors[code - 194]
    in 200..203 -> doors[code - 200]
    15, 104, 190, 192, 198 -> PartRole.HOOD
    16, in 93..103, 193, 199, 217 -> PartRole.TRUNK
    in 40..43 -> wheels[code - 40]
    in 45..48 -> wheels[code - 45]
    else -> PartRole.BODY
}

private fun Model360Material.surface(code: Int): Surface {
    val f = ByteCursor(numericBlock)
    fun color() = Vec3(f.f32LE(), f.f32LE(), f.f32LE())
    val diffuse = color()
    color() // ambient
    val specular = color()
    val shine = f.f32LE()
    f.f32LE()
    val opacity = f.f32LE()
    val label = name.lowercase()
    // AVM3D position light lenses and bulbs on the body (chimpb/bulbpb)
    // and hatch (dchimp/dbulbp) follow the headlight switch.
    val rearPosition = code == 214 || code == 216 || code == 95 || code == 217
    val lamp = when {
        code in listOf(19, 21, 31, 33, 71, 73, 93) -> Lamp.RIGHT
        code in listOf(20, 22, 32, 34, 72, 74, 94) -> Lamp.LEFT
        rearPosition || code == 23 || code == 25 || label.startsWith("bulbm") -> Lamp.HEAD
        code in listOf(24, 28, 100, 101) || (label.startsWith("bulb") && "red" in label) -> Lamp.BRAKE
        else -> null
    }
    return Surface(
        diffuse, specular, opacity.coerceIn(0f, 1f),
        textures.firstOrNull { it.type == 1 }?.fileName,
        paint = code in listOf(0, 15, 16, 55, 56, 57, 58) || "body_color" in label,
        glass = "glass" in label || "chimney" in label, lamp = lamp,
        gloss = (.48f + shine / 220f).coerceIn(.35f, .97f),
        rearPosition = rearPosition,
    )
}

// The native reader tests the first byte of the 28-byte record, not the whole u32.
internal fun List<Model360NodeRecord>.active(id: Char) =
    firstOrNull { it.marker == id.code && (it.payload and 0xff) != 0 }

fun Bin360Model.toScene(estimateTrunk: Boolean = true): CarScene {
    val parts = meshes.mapNotNull { mesh ->
        val binding = bindings.getOrNull(mesh.bindingIndex) ?: error("Missing binding for mesh ${mesh.bindingIndex}")
        val code = binding.first and 255
        if (code in 75..86 || mesh.indices.size < 3) return@mapNotNull null
        val material = header.materials.getOrNull(binding.first ushr 8) ?: error("Missing material for mesh ${mesh.bindingIndex}")
        // A triangle list ignores a trailing one or two indices. Keep the original BIN intact.
        val count = mesh.indices.size / 3 * 3
        val geometry = if (count == mesh.indices.size) mesh else mesh.copy(indices = mesh.indices.copyOf(count))
        SceneMesh(geometry, roleFor(code), material.surface(code), material.name, code)
    }
    fun scene(group: List<SceneMesh>, original: CarScene? = null, hinge: Vec3? = null) =
        assembleScene(header.modelPath, header.boundsMin, header.boundsMax, group, nodes, original, hinge)

    // AVM3D 0x5d4940: without an active V no matrix is assigned to group 26.
    if (nodes.active('V') != null || parts.none { it.role == PartRole.TRUNK }) return scene(parts)
    val original = scene(parts.map { if (it.role == PartRole.TRUNK) it.copy(role = PartRole.BODY) else it })
    if (!estimateTrunk) return original
    val lid = LidProfile.from(parts) ?: return original
    val preview = parts.flatMap(lid::attach)
    return scene(preview, original, lid.hinge)
}

fun assembleScene(name: String, min: Vec3, max: Vec3, meshes: List<SceneMesh>,
                  markers: List<Model360NodeRecord> = emptyList(),
                  withoutTrunkEstimate: CarScene? = null, estimatedHinge: Vec3? = null): CarScene {
    val nodes = meshes.groupBy { it.role }.map { (role, group) ->
        val id = role.name.lowercase()
        if (!role.canOpen && !role.isWheel) return@map ModelNode(id, id, role = role)
        val door = doors.indexOf(role)
        val wheel = wheels.indexOf(role)
        val line = when {
            door >= 0 -> markers.active('K' + door)
            wheel >= 0 -> markers.active('O' + wheel)
            role == PartRole.HOOD -> markers.active('U')
            else -> markers.active('V')
        }
        // S/T may store opposite endpoint orders. Both doors slide backwards and out.
        val slide = if (door in 2..3) markers.active('S' + (door - 2)) else null
        val travel = slide?.let {
            val delta = it.boundsMax - it.boundsMin
            if (delta.y > 0f) delta * -1f else delta
        }
        val pivot = if (line != null) {
            if (role == PartRole.TRUNK || role == PartRole.HOOD) line.boundsMin
            else (line.boundsMax + line.boundsMin) * .5f
        } else if (role == PartRole.TRUNK && estimatedHinge != null) {
            estimatedHinge
        } else {
            val verts = group.asSequence().flatMap { part -> part.mesh.indices.asSequence().map { part.mesh.vertices[it].position } }
            val lo = Vec3(verts.minOf { it.x }, verts.minOf { it.y }, verts.minOf { it.z })
            val hi = Vec3(verts.maxOf { it.x }, verts.maxOf { it.y }, verts.maxOf { it.z })
            when (role) {
                PartRole.HOOD -> Vec3(0f, lo.y, hi.z)
                PartRole.TRUNK -> Vec3(0f, hi.y, hi.z)
                else -> if (role.isDoor) Vec3((lo.x + hi.x) * .5f, hi.y, 0f) else (lo + hi) * .5f
            }
        }
        ModelNode(id, id, role = role, pivot = pivot, travel = travel)
    }
    return CarScene(name, min, max, meshes, nodes, withoutTrunkEstimate)
}
