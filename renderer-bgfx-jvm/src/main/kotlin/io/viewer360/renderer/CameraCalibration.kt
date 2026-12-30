package io.viewer360.renderer

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

internal object TestRig {
    const val WIDTH = 1280
    const val HEIGHT = 720
    const val DIRECTORY = "textures/nv21/8296_1017"
    const val LENS = "param/8296_225_720p.brp"
    val bowl = FullEllipse()
    enum class Camera { FRONT, REAR, LEFT, RIGHT }
}

data class TargetPixel(val x: Int, val y: Int) {
    init { require(x in 0 until TestRig.WIDTH && y in 0 until TestRig.HEIGHT) }
}

internal data class UV(val u: Float, val v: Float)

/** v2 FisheyeSphere, 0xa74ee4. This particular SphereTable has no tangential terms. */
private class SphereTable(bytes: ByteArray) {
    private val fx: Double
    private val fy: Double
    private val xi: Double
    private val k1: Double
    private val k2: Double

    init {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val name = ByteArray(12).also { b.get(it) }
        require(bytes.size == 72 && name.decodeToString() == "SphereTable\u0000" && b.int == 240325)
        fx = b.double
        fy = b.double
        xi = b.double
        k1 = b.double
        k2 = b.double
        require(b.double == 0.0 && b.double == 0.0)
    }

    fun project(x: Double, y: Double, z: Double, center: TargetPixel): UV {
        val inv = 1.0 / sqrt(x*x + y*y + z*z)
        val denom = inv*z + xi
        val a = inv*x / denom
        val b = inv*y / denom
        val r2 = a*a + b*b
        val scale = 1.0 + k1*r2 + k2*(r2*r2)
        // The native routine rounds the pixel position to float *before* normalizing.
        val u = (fx * (a*scale) + center.x).toFloat() / TestRig.WIDTH
        val v = (fy * (b*scale) + center.y).toFloat() / TestRig.HEIGHT
        return UV(u, v)
    }
}

/** Automatic or manual four-camera solution. VP is column-major, K and R are row-major. */
class CameraCalibration private constructor(private val cameras: List<Solution>) {
    private class Solution(val marks: List<TargetPixel>, val center: TargetPixel, val loss: Float,
                           val vp: FloatArray, val k: FloatArray, val r: FloatArray, val t: FloatArray)

    val targets = cameras.map { it.marks }
    val centers = cameras.map { it.center }
    val scores = cameras.map { it.loss }

    fun validateProjection() {
        require(SeamProfile.entries.all { mode ->
            TestRig.bowl.patches(this, mode).all { it.vertexData().all { v -> v.isFinite() } }
        }) {
            "Could not calculate the projection. Check the target points."
        }
    }

    // 0x602538, decomposed homography path. Keep the native float operation order.
    internal fun project(camera: TestRig.Camera, x: Float, y: Float, z: Float): UV {
        val c = cameras[camera.ordinal]
        val m = c.vp
        fun clip(i: Int) = m[i]*x + m[i+4]*y + m[i+8]*z + m[i+12]
        val w = clip(3)
        val px = clip(0) / w
        val py = clip(1) / w
        fun rotate(j: Int) = c.r[3*j]*px + c.r[3*j+1]*py + c.r[3*j+2]*0f + c.t[j]
        val a = rotate(0)
        val b = rotate(1)
        val d = rotate(2)
        fun intrinsic(i: Int) = (c.k[i]*a + c.k[i+1]*b + c.k[i+2]*d).toDouble()
        return lens.project(intrinsic(0), intrinsic(3), intrinsic(6), c.center)
    }

    companion object {
        val available by lazy {
            val folder = if (org.lwjgl.system.Platform.get() == org.lwjgl.system.Platform.MACOSX) "essl" else "glsl"
            val shaders = SurroundShader.entries.flatMap { shader ->
                buildList {
                    add(shader.vs)
                    add(shader.fs)
                    if (shader != SurroundShader.SHADOW) add(shader.fs + "_v2_tone")
                }
            }
            lensFile.isFile && (0..3).all { frameDirectory.resolve("frame0_$it.nv21").length() == 1382400L } &&
                shaders.all { Catalog.root.resolve("shaders/$folder/$it.bin").isFile } &&
                runCatching { original.validateProjection() }.isSuccess
        }
        val frameDirectory get() = Catalog.root.resolve(TestRig.DIRECTORY)
        val lensFile get() = Catalog.root.resolve(TestRig.LENS)
        fun frame(index: Int): ByteArray {
            require(index in 0..3)
            return asset("${TestRig.DIRECTORY}/frame0_$index.nv21").also {
                require(it.size == TestRig.WIDTH * TestRig.HEIGHT * 3 / 2)
            }
        }

        private val lens by lazy { SphereTable(asset(TestRig.LENS)) }
        val original by lazy { parse(Catalog.root.parentFile.resolve("calibration/8296-v2.txt").readText()) }

        fun parse(text: String): CameraCalibration {
            val lines = text.trim().lines().iterator()
            require(lines.next() == "IVICAR-v2 8296_1017 1")
            fun row(size: Int) = lines.next().trim().split(' ').also { require(it.size == size) }
            fun matrix(size: Int) = row(size).map { it.toFloat().also { f -> require(f.isFinite()) } }.toFloatArray()
            val cameras = List(4) {
                val fields = row(19)
                fun pixel(i: Int) = TargetPixel(fields[2*i].toInt(), fields[2*i+1].toInt())
                val marks = List(8, ::pixel)
                val center = pixel(8)
                val loss = fields.last().toFloat()
                require(loss in 0f..30f && marks.distinct().size == 8)
                val vp = matrix(16)
                val h = matrix(21)
                Solution(marks, center, loss, vp, h.copyOfRange(0, 9), h.copyOfRange(9, 18), h.copyOfRange(18, 21))
            }
            require(!lines.hasNext())
            return CameraCalibration(cameras)
        }
    }
}
