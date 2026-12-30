package io.viewer360.renderer

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.test.*

class FullEllipseTest {
    @BeforeTest fun requireCameraPack() {
        org.junit.Assume.assumeTrue(CameraCalibration.available)
    }

    // Restore the base indices
    // of the four draws in each group and compare every bit, including -0.0.
    private fun compare(bowl: FullEllipse, single: String, overlap: String) {
        val patches = bowl.patches()
        assertEquals(listOf(2024, 2024, 2288, 2288, 572, 572, 572, 572), patches.map { it.vertices })
        assertEquals(listOf(11352, 11352, 12900, 12900, 3096, 3096, 3096, 3096), patches.map { it.count })
        for ((group, parts) in patches.chunked(4).withIndex()) {
            val bytes = ByteBuffer.allocate(parts.sumOf { it.vertices * 12 + it.count * 2 })
                .order(ByteOrder.LITTLE_ENDIAN)
            for (p in parts) {
                val data = p.vertexData()
                for (i in data.indices step p.stride) {
                    for (axis in 0..2) bytes.putFloat(data[i + axis])
                }
            }
            var base = 0
            for (p in parts) {
                for (index in p.indexData()) bytes.putShort((base + index).toShort())
                base += p.vertices
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes.array())
            assertEquals(if (group == 0) single else overlap, digest.joinToString("") { "%02x".format(it) })
        }
    }

    @Test fun seamEdges() {
        val patches = TestRig.bowl.patches()
        val singles = patches.take(4).associateBy { it.first }
        for (seam in patches.drop(4)) {
            val left = seam.second == TestRig.Camera.LEFT
            val rear = seam.first == TestRig.Camera.REAR
            val angles = assertNotNull(seam.angles)
            assertEquals(if (rear) 5.0 else 30.0, Math.toDegrees(angles.fromSide.toDouble()), 1e-4)
            assertEquals(if (rear) 30.0 else 45.0, Math.toDegrees(angles.overlap.toDouble()), 1e-4)
            fun match(camera: TestRig.Camera?, ray: Int, seamRay: Int, uv: Int) {
                val single = singles.getValue(camera)
                for (j in 0..43) {
                    val a = (ray * 44 + j) * single.stride
                    val b = (seamRay * 44 + j) * seam.stride
                    for (axis in 0..2) {
                        assertEquals(single.vertexData()[a + axis], seam.vertexData()[b + axis])
                        assertEquals(single.vertexData()[a + 3 + axis], seam.vertexData()[b + uv + axis])
                    }
                }
            }
            match(seam.second, if (rear) 26 else 0, 12, 6)
            match(seam.first, if (left) 22 else 45, 0, 3)
        }
    }

    @Test fun defaultDimensions() = compare(TestRig.bowl,
        "227c8b1bf26b2f9b3dd8363060dffdc29322c06a3e5843d132d0aa168c65cb6b",
        "7eb7909ee92caaa15de5fa3f417b5429bb07503541d6f620f2ad7675fe83a11d")

    @Test fun resized() = compare(FullEllipse(width = 2.07f, length = 4.62f),
        "f5852b88505b8ba16e400422a59c753b8451f1b17c5ebbee86442b5b2508007a",
        "47ea32f8a5bb28cf250de071f71f1991b37e8c3feba92f9b1bcfe0027750e9f9")

    @Test fun lowerWall() = compare(FullEllipse(heightOffset = -20),
        "9f94f2ba46d60a0aa686e3690eff05be96e168b95fb0b771dd7dae60efb651cc",
        "c4fde3989e59084d6bd921c866b4845eab65dbc0dbd2d1ec80224b352d61b3ca")
}
