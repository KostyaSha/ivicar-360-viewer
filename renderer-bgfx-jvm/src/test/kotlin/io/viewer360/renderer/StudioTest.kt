package io.viewer360.renderer

import io.viewer360.model.*
import kotlin.test.*
import org.junit.Assume.assumeTrue

class StudioTest {
    @Test fun shaderStagesMatch() {
        for (metal in listOf(false, true)) {
            val vs = CarShaders.load(true, metal)
            val fs = CarShaders.load(false, metal)
            assertContentEquals(vs.copyOfRange(8, 12), fs.copyOfRange(4, 8))
            assertEquals(0, vs.last().toInt())
            assertEquals(0, fs.last().toInt())
        }
    }

    @Test fun renderGeneratedTriangle() {
        assumeTrue(java.lang.Boolean.getBoolean("viewer360.gpu"))
        val points = listOf(Vec3(-1f, 0f, -1f), Vec3(1f, 0f, -1f), Vec3(0f, 0f, 1f))
        val normal = Vec3(0f, 1f, 0f)
        val vertices = points.map { Model360Vertex(it, normal, Vec3(0f, 0f, 0f)) }
        val mesh = Model360Mesh(0, vertices, intArrayOf(0, 1, 2))
        val surface = Surface(Vec3(.8f, .05f, .03f), normal, paint = true)
        val part = SceneMesh(mesh, PartRole.BODY, surface, "triangle")
        val scene = assembleScene("triangle", points.first(), Vec3(1f, 0f, 1f), listOf(part))
        CarRenderer().use { renderer ->
            renderer.initialize()
            val vehicle = Vehicle(scene, "triangle")
            fun center(color: Vec3?): List<Int> {
                val frame = renderer.render(vehicle, View(yaw = 0f, elevation = 0f, paint = color), 128, 128)
                val p = (64 * 128 + 64) * 4
                return (0..3).map { frame[p + it].toInt() and 255 }
            }
            val red = center(null)
            val blue = center(Vec3(0f, 0f, 1f))
            assertEquals(255, red.last())
            assertTrue(red[2] > red[0] && blue[0] > blue[2], "BGRA $red $blue")
        }
    }
}
