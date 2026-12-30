package io.viewer360.renderer

import kotlin.math.*

internal class BowlPatch(
    private val calibration: CameraCalibration,
    val first: TestRig.Camera?, val second: TestRig.Camera?,
    val vertices: Int, val count: Int, val angles: FullEllipse.Angles? = null
) {
    val shader = when {
        first == null -> SurroundShader.SHADOW
        second == null -> SurroundShader.CAMERA
        else -> SurroundShader.SEAM
    }
    val stride = when (shader) {
        SurroundShader.CAMERA -> 6
        SurroundShader.SEAM -> 9
        SurroundShader.SHADOW -> 7
    }
    private val data = FloatArray(vertices * stride)
    private val indices = ShortArray(count)
    private var offset = 0
    private var index = 0
    fun vertexData() = data.also { check(offset == data.size) }
    fun indexData() = indices.also { check(index == count) }

    fun strip(xyz: FloatArray, rays: IntRange, reverse: Boolean) {
        for (i in rays) for (j in 0..43) {
            val p = (i * 44 + j) * 3
            val x = xyz[p]
            val y = xyz[p + 1]
            val z = xyz[p + 2]
            if (i != rays.last && j < 43) cell(offset / stride, 44, reverse)
            data[offset++] = x
            data[offset++] = y
            data[offset++] = z
            fun uv(camera: TestRig.Camera) {
                val coord = calibration.project(camera, x, y, z)
                data[offset++] = coord.u
                data[offset++] = coord.v
                data[offset++] = 0f
            }
            uv(checkNotNull(first))
            if (second != null) uv(second)
        }
    }

    private fun cell(a: Int, step: Int, reverse: Boolean) {
        val b = a + step
        indices[index++] = a.toShort()
        indices[index++] = (if (reverse) a + 1 else b).toShort()
        indices[index++] = (if (reverse) b else a + 1).toShort()
        indices[index++] = b.toShort()
        indices[index++] = (if (reverse) a + 1 else b + 1).toShort()
        indices[index++] = (if (reverse) b + 1 else a + 1).toShort()
    }

    companion object {
        // Separate viewer overlay. Cover the entire blind rectangle, including
        // the corners, then feather outwards without changing the camera mesh.
        fun shadow(bowl: FullEllipse, calibration: CameraCalibration) = BowlPatch(calibration, null, null, 65 * 129, 64 * 128 * 6).apply {
            for (j in 0..128) for (i in 0..64) {
                val x = (bowl.w + .54f) * (i / 32f - 1f)
                val y = (bowl.l + .6f) * (j / 64f - 1f)
                val distance = hypot(max(0f, abs(x) - bowl.w), max(0f, abs(y) - bowl.l))
                val t = ((.48f - distance) / .4f).coerceIn(0f, 1f)
                if (i < 64 && j < 128) cell(offset / stride, 65, false)
                data[offset++] = x
                data[offset++] = y
                data[offset++] = 0f
                data[offset++] = .066f
                data[offset++] = .074f
                data[offset++] = .086f
                data[offset++] = t * t * (3 - 2 * t)
            }
        }
    }
}

internal fun makeBowl(calibration: CameraCalibration = CameraCalibration.original,
                      profile: SeamProfile = SeamProfile.TEST_8296) =
    TestRig.bowl.patches(calibration, profile) + BowlPatch.shadow(TestRig.bowl, calibration)
