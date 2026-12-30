package io.viewer360.renderer

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import io.viewer360.renderer.TestRig.Camera
import io.viewer360.renderer.TestRig.HEIGHT
import io.viewer360.renderer.TestRig.WIDTH

/** IVICAR v2 method 3, four separate NV21 buffers, pattern 1. */
internal class CameraBalance(calibration: CameraCalibration, frame: (Camera) -> ByteArray) {
    private class Region(val edge: FloatArray, val middle: FloatArray)
    private val samples = Camera.entries.associateWith { camera ->
        val bytes = frame(camera)
        require(bytes.size == WIDTH * HEIGHT * 3 / 2)
        calibration.targets[camera.ordinal].chunked(4).mapIndexed { side, points ->
            region(bytes, points, side)
        }
    }
    private val gains = Array(4) { FloatArray(9) { 1f } } // left RGB, right RGB, mid RGB
    private val filters = Array(4) { Array(2) { Filter() } }
    private var skip = 40
    private val valid = samples.values.all { pair -> pair.all { it != null } }
    private val dark = samples.values.any { pair -> pair.all { it != null && it.edge.all { c -> c < 17f } } }

    // 0x65a1b4. The two middle boxes are displaced towards the horizontal image centre.
    private fun region(bytes: ByteArray, points: List<TargetPixel>, side: Int): Region? {
        val x = points.minOf { it.x }
        val right = points.maxOf { it.x }
        val y = points.minOf { it.y }
        val w = right - x
        val h = points.maxOf { it.y } - y
        val stride = (sqrt((w*h).toFloat()) / sqrt(3000f)).roundToInt()
        if (stride == 0) return null
        val mid = if (side == 0) (WIDTH/2 + x)/2 else (WIDTH/2 + right)/2 - w
        return Region(mean(bytes, x, y, w, h, stride), mean(bytes, mid, y, w, h, stride))
    }

    // 0x65a6d8. Convert each sampled NV21 pixel using the integer LUTs, then
    // accumulate the tone values. Taking a square root after averaging differs.
    private fun mean(bytes: ByteArray, x: Int, y: Int, w: Int, h: Int, stride: Int): FloatArray {
        val start = if (x < 0 || x + w >= WIDTH) 0 else x
        var r = 0
        var g = 0
        var b = 0
        var count = 0
        for (row in y until y+h step stride) for (col in start until start+w step stride) {
            val luma = bytes[row*WIDTH + col].toInt() and 255
            val chroma = WIDTH*HEIGHT + (row/2)*WIDTH + (col and -2)
            val v = bytes[chroma].toInt() and 255
            val u = bytes[chroma+1].toInt() and 255
            r += tone[(luma + red[v]).coerceIn(0, 255)]
            g += tone[(luma - greenU[u] - greenV[v]).coerceIn(0, 255)]
            b += tone[(luma + blue[u]).coerceIn(0, 255)]
            count++
        }
        return floatArrayOf(r.toFloat()/count, g.toFloat()/count, b.toFloat()/count)
    }

    // 0x65ab24. The largest RGB delta sets the speed of all three channels.
    private class Filter {
        private var sign = 7
        private var repeats = 0

        fun apply(gain: FloatArray, offset: Int, target: FloatArray, limit: Float) {
            var mask = 0
            var peak = limit
            for (i in 0..2) {
                val delta = target[i] - gain[offset+i]
                if (delta >= 0f) mask = mask or (1 shl i)
                peak = maxOf(peak, abs(delta))
            }
            // Mixed signs require five consecutive updates before moving.
            val mixed = mask != 0 && mask != 7
            repeats = if (mixed && mask == sign) repeats + 1 else 1
            sign = mask
            if (mixed && repeats < 5) return
            if (mixed) repeats = 0
            val scale = limit / peak
            for (i in 0..2) gain[offset+i] += (target[i] - gain[offset+i]) * scale
        }
    }

    // 0x65ac28 and 0x65bd84. Preserve highlight protection and the v2
    // rejection of implausible gains and excessively different channels.
    private fun update(camera: Camera, side: Int, reference: FloatArray) {
        val index = camera.ordinal
        val region = samples.getValue(camera)[side] ?: return
        val gain = gains[index]
        val offset = side*3
        val target = FloatArray(3) { i ->
            (reference[i] / region.edge[i]).let { if (it.isNaN()) 1f else it }
        }
        fun weighted(rgb: FloatArray, weights: FloatArray, start: Int) =
            rgb[0]*weights[start] + rgb[1]*weights[start+1] + rgb[2]*weights[start+2]
        var limit = .01f
        val middle = region.middle.sum()
        val edge = region.edge.sum()
        val ref = reference.sum()
        val predicted = weighted(region.middle, target, 0)
        if (weighted(region.edge, target, 0) >= 660f || edge >= 660f || middle >= 660f || predicted >= 660f) {
            if (target.any { it > 1f }) {
                target.fill(1f)
                limit *= 5
            }
        } else if (ref >= 660f && edge < 555f) {
            target.fill(1f)
            limit *= 2
        } else if (ref >= 450f && edge <= 255f && target.any { abs(it) !in .6f..1.8f }) {
            val over = weighted(region.middle, gain, offset) >= 660f
            for (i in 0..2) {
                val current = gain[offset+i]
                val half = (current - 1f)*.5f + 1f
                target[i] = if (!over && current > half) current else half
            }
        }
        if (target.any { abs(it) !in .6f..1.8f } ||
            (0..2).any { abs(target[it] - target[(it+1)%3]) > .125f }) target.fill(1f)
        filters[index][side].apply(gain, offset, target, limit)
    }

    /** One call of 0x65b218 on the same four frames. Camera order is F, B, L, R. */
    fun step() {
        if (skip > 0) { skip--; return }
        if (!valid || dark) return
        // Each side camera shares a target with the opposite edge of an end camera.
        val front = samples.getValue(Camera.FRONT)
        val rear = samples.getValue(Camera.REAR)
        update(Camera.LEFT, 0, rear[1]!!.edge)
        update(Camera.LEFT, 1, front[0]!!.edge)
        update(Camera.RIGHT, 0, front[1]!!.edge)
        update(Camera.RIGHT, 1, rear[0]!!.edge)
        for (camera in listOf(Camera.LEFT, Camera.RIGHT)) {
            val g = gains[camera.ordinal]
            val center = ((g[0]+g[1]+g[2]) + (g[3]+g[4]+g[5])) / 6f
            g.fill(center, 6)
        }
    }

    fun values(camera: Camera): FloatArray = gains[camera.ordinal].copyOf()

    companion object {
        // Exact reconstruction of all 256 entries of each table at 0x3553b4..0x3567b3.
        private fun table(scale: Double) = IntArray(256) { ((it-128) * scale).toInt() }
        private val red = table(1.402)
        private val greenU = table(.34414)
        private val greenV = table(.71414)
        private val blue = table(1.1772)
        private val tone = IntArray(256) { sqrt(255.0 * it).roundToInt() }
    }
}
