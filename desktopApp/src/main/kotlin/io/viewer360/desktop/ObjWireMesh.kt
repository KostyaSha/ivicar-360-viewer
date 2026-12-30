package io.viewer360.desktop

import io.viewer360.model.*
import java.io.File
import kotlin.math.max
import kotlin.math.min

data class ObjMeshPart(
    val name: String,
    val role: PartRole,
    val faces: List<IntArray>,
)

data class ObjWireMesh(
    val vertices: List<Vec3>,
    val parts: List<ObjMeshPart>,
    val boundsMin: Vec3,
    val boundsMax: Vec3,
) {
    companion object {
        fun load(file: File): ObjWireMesh {
            val vertices = mutableListOf<Vec3>()
            val partFaces = linkedMapOf<String, MutableList<IntArray>>()
            var currentName = "body"
            partFaces.getOrPut(currentName) { mutableListOf() }

            file.forEachLine { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith('#')) return@forEachLine
                val tokens = line.split(Regex("\\s+"))
                when (tokens.firstOrNull()) {
                    "v" -> if (tokens.size >= 4) {
                        vertices += Vec3(tokens[1].toFloat(), tokens[2].toFloat(), tokens[3].toFloat())
                    }
                    "o", "g" -> {
                        currentName = tokens.getOrNull(1)?.ifBlank { currentName } ?: currentName
                        partFaces.getOrPut(currentName) { mutableListOf() }
                    }
                    "f" -> {
                        val face = tokens.drop(1).mapNotNull { token ->
                            val rawIndex = token.substringBefore('/').toIntOrNull() ?: return@mapNotNull null
                            val index = if (rawIndex < 0) vertices.size + rawIndex else rawIndex - 1
                            index.takeIf { it in vertices.indices }
                        }.toIntArray()
                        if (face.size >= 2) partFaces.getValue(currentName) += face
                    }
                }
            }
            require(vertices.isNotEmpty()) { "The OBJ file contains no vertices." }
            val parts = partFaces.map { (name, faces) -> ObjMeshPart(name, PartRole.fromNodeName(name), faces) }
                .filter { it.faces.isNotEmpty() }
            require(parts.isNotEmpty()) { "The OBJ file contains no polygons." }
            var minX = vertices.first().x
            var minY = vertices.first().y
            var minZ = vertices.first().z
            var maxX = minX
            var maxY = minY
            var maxZ = minZ
            vertices.drop(1).forEach { vertex ->
                minX = min(minX, vertex.x); minY = min(minY, vertex.y); minZ = min(minZ, vertex.z)
                maxX = max(maxX, vertex.x); maxY = max(maxY, vertex.y); maxZ = max(maxZ, vertex.z)
            }
            return ObjWireMesh(vertices, parts, Vec3(minX, minY, minZ), Vec3(maxX, maxY, maxZ))
        }
    }
}

// Convert the Y-up OBJ preview to the 360 frame. Keep the existing group names.
fun ObjWireMesh.toScene(title: String): CarScene {
    fun point(v: Vec3) = Vec3(v.x, -v.z, v.y)
    val groups = parts.mapIndexedNotNull { index, part ->
        val vertices = mutableListOf<Model360Vertex>()
        val indices = mutableListOf<Int>()
        for (face in part.faces) for (i in 1 until face.lastIndex) {
            val a = point(this.vertices[face[0]])
            val b = point(this.vertices[face[i]])
            val c = point(this.vertices[face[i + 1]])
            val u = b - a
            val v = c - a
            val n = Vec3(u.y * v.z - u.z * v.y, u.z * v.x - u.x * v.z, u.x * v.y - u.y * v.x)
            val length = kotlin.math.sqrt(n.x*n.x + n.y*n.y + n.z*n.z)
            if (length <= 0f) continue
            val normal = n * (1f / length)
            for (p in listOf(a, b, c)) {
                indices.add(vertices.size)
                vertices.add(Model360Vertex(p, normal, Vec3(0f, 0f, 0f)))
            }
        }
        if (indices.isEmpty()) return@mapIndexedNotNull null
        val surface = Surface(Vec3(.18f, .29f, .46f), Vec3(.8f, .8f, .8f), paint = true)
        SceneMesh(Model360Mesh(index, vertices, indices.toIntArray()), part.role, surface, part.name)
    }
    val min = Vec3(boundsMin.x, -boundsMax.z, boundsMin.y)
    val max = Vec3(boundsMax.x, -boundsMin.z, boundsMax.y)
    return assembleScene(title, min, max, groups)
}
