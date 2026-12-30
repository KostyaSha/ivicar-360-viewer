package io.viewer360.renderer

import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.math.tan
import io.viewer360.renderer.TestRig.Camera

/** Only the two left overlaps differ between the layouts. */
enum class SeamProfile { DEFAULT_360, TEST_8296 }

/**
 * IVICAR v2, four-camera FullEllipse, model type 0.
 * Keep Float operation order, repeated corner vertices and separate half grids.
 * Coordinates are metres. The calibration used for UVs is independent of XYZ.
 */
internal class FullEllipse(val width: Float = 1.8f, val length: Float = 4.8f, heightOffset: Int = 0) {
    val w = width * .5f
    val l = length * .5f
    private val floorRadius = width * 5f * .5f
    private val ratio = (width * 5f) / (length * 3.5f)
    private val cornerB = (w / ratio).toDouble().let { x -> sqrt((x * x + l * l).toFloat()) }
    private val cornerA = ratio * cornerB

    // SlopeTable (0x643be0). Only .01 is a double. Accumulate in double.
    private fun polynomial(t: Float): Float {
        val x = t.toDouble()
        val cube = StrictMath.pow(x, 3.0).toFloat()
        val fourth = StrictMath.pow(x, 4.0).toFloat()
        return (.01 * (t * t) + .05f * cube + .02f * fourth).toFloat()
    }

    private val radius = FloatArray(44)
    private val height = FloatArray(44)

    init {
        // Eight intervals from the blind rectangle to its circumscribed
        // ellipse, twenty to the bottom edge and fifteen up the wall.
        for (i in 1..8) radius[i] = w + (cornerA - w) * i / 8
        for (i in 1..20) radius[i + 8] = cornerA + (floorRadius - cornerA) * i / 20
        val scale = polynomial(3.3f) / 5.28f
        // AdjustBowlHeight: the 1.6 m vehicle permits -47..0 steps of 0.1 m.
        val target = (5.28f + .1f * heightOffset.coerceIn(-47, 0)) * scale
        var end = 0f
        do { end += 1f } while (polynomial(end) < target)
        do { end -= .1f } while (polynomial(end) > target)
        for (i in 1..15) {
            val t = (end / 15) * i
            radius[i + 28] = floorRadius + t / scale
            height[i + 28] = polynomial(t) / scale
        }
    }

    val rimHeight get() = height.last()
    val rimWidthRadius get() = radius.last()
    val rimLengthRadius get() = radius.last() / ratio

    internal class Angles(val fromEnd: Float, val overlap: Float, val fromSide: Float = HALF_PI - fromEnd - overlap) {
        fun slope(i: Int): Float {
            val angle = when {
                i < 10 -> fromEnd * i / 10
                i < 22 -> fromEnd + overlap * (i - 10) / 12
                i < 32 -> fromEnd + overlap + fromSide * (i - 22) / 10
                else -> HALF_PI
            }
            return tan(HALF_PI - angle)
        }
    }

    private companion object {
        const val HALF_PI = (PI / 2).toFloat()
        val front = Angles(0.2617994f, 0.7853982f)
        val rear = Angles(0.9599311f, 0.5235988f)

        // SetOverlapAngle (0x63c084) converts degrees to radians in float32.
        // Keep the setter’s subtraction order, which differs from the defaults.
        private fun adjusted(widthDegrees: Float, endDegrees: Float): Angles {
            val overlap = widthDegrees / 180f * PI.toFloat()
            val fromEnd = endDegrees / 180f * PI.toFloat()
            return Angles(fromEnd, overlap, HALF_PI - overlap - fromEnd)
        }

        // In the 8296 stills keep the white sedan in FRONT and the SUV in REAR.
        val frontLeft8296 = adjusted(11f, 74f) // 5..16 degrees from the side
        val rearLeft8296 = adjusted(2f, 79f)   // 9..11 degrees from the side
    }

    private fun ellipse(t: Float) = sqrt(1f - t * t)

    // Intersect y = l + slope * (x - w) with the ellipse (a, a / ratio).
    // The expanded quadratic matches the ARM64 evaluation at 0x63a738.
    private fun intersection(a: Float, slope: Float): Float {
        val b = a / ratio
        val offset = w * slope
        val intercept2 = l + l - (offset + offset)
        val ak = a * slope
        val aa = b * b + ak * ak
        val bb = a * a * slope * intercept2
        val cc = (a * intercept2) * (a * intercept2) * .25f - (a * b) * (a * b)
        return (sqrt(bb * bb + aa * -4f * cc) - bb) / (aa + aa)
    }

    // One quadrant has 60 rays. Rays 22 and 34 are shared with the seam.
    private fun quadrant(sx: Float, sy: Float, angles: Angles): FloatArray {
        val xyz = FloatArray(60 * 44 * 3)
        var at = 0
        fun put(x: Float, y: Float, j: Int) {
            xyz[at++] = x * sx
            xyz[at++] = y * sy
            xyz[at++] = height[j]
        }
        for (i in 0..12) {
            val x = w * i / 12
            val span = cornerB * ellipse(x / cornerA) - l
            for (j in 0..8) put(x, l + span * j / 8, j)
            for (j in 9..43) {
                val a = radius[j]
                put(x, (a / ratio) * ellipse(x / a), j)
            }
        }
        for (i in 1..32) {
            val k = angles.slope(i)
            for (j in 0..8) put(w, l, j)
            for (j in 9..43) {
                val x = intersection(radius[j], k)
                put(x, l + k * x - w * k, j)
            }
        }
        for (i in 1..15) {
            val y = l - l * i / 15
            val span = cornerA * ellipse(y / cornerB) - w
            put(w, y, 0)
            for (j in 1..8) put(w + span * j / 8, y, j)
            for (j in 9..43) {
                val a = radius[j]
                put(a * ellipse(y / (a / ratio)), y, j)
            }
        }
        check(at == xyz.size)
        return xyz
    }

    fun patches(calibration: CameraCalibration = CameraCalibration.original,
                profile: SeamProfile = SeamProfile.DEFAULT_360): List<BowlPatch> {
        val frontLeft = if (profile == SeamProfile.TEST_8296) frontLeft8296 else front
        val rearLeft = if (profile == SeamProfile.TEST_8296) rearLeft8296 else rear
        val fl = quadrant(1f, 1f, frontLeft)
        val fr = quadrant(-1f, 1f, front)
        val rl = quadrant(1f, -1f, rearLeft)
        val rr = quadrant(-1f, -1f, rear)
        fun single(camera: Camera, rays: IntRange, first: FloatArray, second: FloatArray, reverse: Boolean) =
            BowlPatch(calibration, camera, null, 2 * rays.count() * 44, 2 * (rays.count() - 1) * 43 * 6).apply {
                strip(first, rays, reverse)
                strip(second, rays, !reverse)
            }
        fun overlap(side: Camera, end: Camera, xyz: FloatArray, reverse: Boolean, angles: Angles) =
            BowlPatch(calibration, end, side, 13 * 44, 12 * 43 * 6, angles).apply { strip(xyz, 22..34, reverse) }
        return listOf(
            single(Camera.FRONT, 0..22, fl, fr, false),
            single(Camera.REAR, 0..22, rl, rr, true),
            single(Camera.LEFT, 34..59, fl, rl, false),
            single(Camera.RIGHT, 34..59, fr, rr, true),
            overlap(Camera.LEFT, Camera.FRONT, fl, false, frontLeft),
            overlap(Camera.RIGHT, Camera.FRONT, fr, true, front),
            overlap(Camera.LEFT, Camera.REAR, rl, true, rearLeft),
            overlap(Camera.RIGHT, Camera.REAR, rr, false, rear)
        )
    }
}
