package io.viewer360.model

/**
 * Shared seam and hinge estimate for preview and BIN export.
 * All tolerances are relative to the width of the panel, in the BIN's own units.
 */
internal class LidProfile private constructor(points: List<Vec3>, private val width: Float) {
    val hinge = Vec3((points.minOf { it.x } + points.maxOf { it.x }) * .5f,
        points.maxOf { it.y }, points.maxOf { it.z })
    private val bottom = points.minOf { it.z }
    private val back = points.minOf { it.y }
    private val rear = points.filter { it.y <= back + width * .10f }
    private val frontEdge = Envelope(points) { it.y }
    private val backEdge = Envelope(points) { -it.y }
    private val left = Envelope(points) { -it.x }
    private val right = Envelope(points) { it.x }
    // A horizontal deck can be wider than the vertical panel around the lights.
    private val rearLeft = Envelope(rear) { -it.x }
    private val rearRight = Envelope(rear) { it.x }

    companion object {
        fun from(parts: List<SceneMesh>): LidProfile? {
            val panel = parts.filter { it.componentCode == 16 }
            val points = buildSet {
                for ((mesh) in panel) for (i in mesh.indices) add(mesh.vertices[i].position)
            }.sortedBy { it.z }
            if (points.isEmpty()) return null
            val width = points.maxOf { it.x } - points.minOf { it.x }
            if (width <= 0f) return null
            return LidProfile(points, width)
        }
    }

    fun attach(part: SceneMesh): List<SceneMesh> {
        val code = part.componentCode ?: return listOf(part)
        val lamp = when (code) {
            18, 21, 22, 24, 28, 33, 34, 35, 214, 216 -> true
            3, 5, 11, 12, 13, 14, 189, 191 -> false // windows, trim, plate, badges
            else -> return listOf(part)
        }
        val canCrossSeam = lamp || code in 11..13
        // On some hatches the painted panel ends below the upper corners of the lights.
        // Continue the shoulder through this short gap instead of narrowing to the centre.
        val shoulder = hinge.z - minOf(width * .08f, (hinge.z - bottom) * .4f)
        fun height(p: Vec3) = if (lamp) minOf(p.z, shoulder) else p.z
        val top = hinge.z + width * (if (lamp) .06f else .02f)
        fun nearPanel(p: Vec3): Boolean =
            p.z in (bottom - width * .02f)..top &&
                p.y >= -backEdge.at(p.z) - width * .05f &&
                p.y <= maxOf(frontEdge.at(p.z), frontEdge.at(height(p))) + width * .07f
        val mesh = part.mesh
        if (mesh.vertices.none { nearPanel(it.position) }) return listOf(part)
        fun edge(p: Vec3, side: Int): Float {
            val border = if (side > 0) right else left
            val face = if (side > 0) rearRight else rearLeft
            val z = height(p)
            val full = border.at(z)
            // A curved panel may have no vertices near the outer edge in the rear slice.
            val x = if (canCrossSeam && face.spans(z)) maxOf(face.at(z), full - width * .03f) else full
            return p.x * side - x
        }
        // Keep separate bulbs/reflectors intact even when they slightly overlap the seam.
        val roots = mesh.components()
        val min = FloatArray(roots.size) { Float.POSITIVE_INFINITY }
        val max = FloatArray(roots.size) { Float.NEGATIVE_INFINITY }
        val fixed = BooleanArray(roots.size)
        val tolerance = width * .02f
        val sides = IntArray(roots.size)
        for ((i, v) in mesh.vertices.withIndex()) {
            val root = roots[i]
            val p = v.position
            val rightDistance = edge(p, 1)
            val leftDistance = edge(p, -1)
            val d = maxOf(rightDistance, leftDistance)
            min[root] = minOf(min[root], d)
            max[root] = maxOf(max[root], d)
            if (!nearPanel(p)) {
                if (d <= tolerance) fixed[root] = true
            } else {
                if (rightDistance > tolerance) sides[root] = sides[root] or 1
                if (leftDistance > tolerance) sides[root] = sides[root] or 2
            }
        }
        return part.partition(::edge) { i ->
            val root = roots[i]
            when {
                fixed[root] -> Attachment.BODY
                min[root] <= 0f && max[root] <= tolerance -> Attachment.LID
                // A strip can span both wings with no vertex between the seams.
                canCrossSeam && (min[root] < -tolerance || sides[root] == 3) -> Attachment.CROSSING
                else -> Attachment.BODY
            }
        }.map {
            // Some red lenses share a glass material with the bumper reflectors.
            if (it.role == PartRole.TRUNK && code == 18 && it.name.contains("red", ignoreCase = true))
                it.copy(surface = it.surface.copy(lamp = Lamp.BRAKE))
            else it
        }
    }
}

/** Upper convex envelope of a projection, bridging the gaps cut out for lamps and glass. */
private class Envelope(points: List<Vec3>, coordinate: (Vec3) -> Float) {
    private data class Point(val z: Float, val value: Float)
    private val chain = mutableListOf<Point>()

    init {
        for (v in points) {
            val p = Point(v.z, coordinate(v))
            if (chain.lastOrNull()?.z == p.z) {
                if (chain.last().value >= p.value) continue
                chain.removeAt(chain.lastIndex)
            }
            while (chain.size > 1) {
                val a = chain[chain.lastIndex - 1]
                val b = chain.last()
                if ((b.value - a.value) * (p.z - b.z) > (p.value - b.value) * (b.z - a.z)) break
                chain.removeAt(chain.lastIndex)
            }
            chain.add(p)
        }
    }

    fun spans(z: Float) = chain.size > 1 && z in chain.first().z..chain.last().z

    fun at(z: Float): Float {
        val i = chain.binarySearchBy(z) { it.z }
        if (i >= 0) return chain[i].value
        val after = -i - 1
        if (after == 0) return chain.first().value
        if (after == chain.size) return chain.last().value
        val a = chain[after - 1]
        val b = chain[after]
        return a.value + (b.value - a.value) * ((z - a.z) / (b.z - a.z))
    }
}

private enum class Attachment { BODY, LID, CROSSING }

// UV/normal seams can duplicate a position. Weld only for connectivity, never for rendering.
private fun Model360Mesh.components(): IntArray {
    val ids = indices
    val parents = IntArray(vertices.size) { it }
    fun root(index: Int): Int {
        var i = index
        while (parents[i] != i) {
            parents[i] = parents[parents[i]]
            i = parents[i]
        }
        return i
    }
    val first = mutableMapOf<Vec3, Int>()
    for ((i, v) in vertices.withIndex()) parents[i] = first.getOrPut(v.position) { i }
    for (i in ids.indices step 3) {
        val a = root(ids[i])
        parents[root(ids[i + 1])] = a
        parents[root(ids[i + 2])] = a
    }
    return IntArray(parents.size, ::root)
}

private fun SceneMesh.submesh(source: List<Model360Vertex>, ids: List<Int>, moves: Boolean): SceneMesh {
    val remap = IntArray(source.size) { -1 }
    val vertices = mutableListOf<Model360Vertex>()
    val local = IntArray(ids.size) { i ->
        val id = ids[i]
        if (remap[id] < 0) {
            remap[id] = vertices.size
            vertices += source[id]
        }
        remap[id]
    }
    return copy(mesh = Model360Mesh(mesh.bindingIndex, vertices, local), role = if (moves) PartRole.TRUNK else role)
}

/** Interpolate all vertex attributes. Adjacent triangles share the same cut vertex. */
private fun SceneMesh.partition(edge: (Vec3, Int) -> Float, attachment: (Int) -> Attachment): List<SceneMesh> {
    val ids = mesh.indices
    if (ids.all { attachment(it) == Attachment.BODY }) return listOf(this)
    if (ids.all { attachment(it) == Attachment.LID }) return listOf(copy(role = PartRole.TRUNK))
    val vertices = mesh.vertices.toMutableList()
    val cuts = mutableMapOf<Pair<Int, Int>, Int>()
    val fixed = mutableListOf<Int>()
    val lid = mutableListOf<Int>()
    fun emit(polygon: List<Int>, target: MutableList<Int>) {
        for (i in 1 until polygon.lastIndex) {
            target += polygon[0]
            target += polygon[i]
            target += polygon[i + 1]
        }
    }
    fun distance(i: Int, side: Int): Float {
        val p = vertices[i].position
        return edge(p, side)
    }
    fun split(polygon: List<Int>, side: Int): List<Int> {
        if (polygon.isEmpty() || polygon.all { distance(it, side) <= 0f }) return polygon
        val inside = mutableListOf<Int>()
        val outside = mutableListOf<Int>()
        var prev = polygon.last()
        for (curr in polygon) {
            val a = distance(prev, side)
            val b = distance(curr, side)
            if (a * b < 0f) {
                val key = (minOf(prev, curr) + 1) * side to maxOf(prev, curr)
                val cut = cuts.getOrPut(key) {
                    val t = a / (a - b)
                    fun mix(v: Vec3, w: Vec3) = v + (w - v) * t
                    val u = vertices[prev]
                    val v = vertices[curr]
                    vertices += Model360Vertex(mix(u.position, v.position), mix(u.normal, v.normal), mix(u.texCoord, v.texCoord))
                    vertices.lastIndex
                }
                inside += cut
                outside += cut
            }
            if (b <= 0f) inside += curr
            if (b >= 0f) outside += curr
            prev = curr
        }
        emit(outside, fixed)
        return inside
    }
    for (i in ids.indices step 3) {
        val mode = attachment(ids[i])
        if (mode == Attachment.CROSSING) {
            val tri = listOf(ids[i], ids[i+1], ids[i+2])
            emit(split(split(tri, -1), 1), lid)
        } else {
            val target = if (mode == Attachment.LID) lid else fixed
            target += ids[i]
            target += ids[i+1]
            target += ids[i+2]
        }
    }
    if (lid.isEmpty()) return listOf(this)
    if (fixed.isEmpty()) return listOf(copy(role = PartRole.TRUNK))
    return listOf(submesh(vertices, lid, true), submesh(vertices, fixed, false))
}
