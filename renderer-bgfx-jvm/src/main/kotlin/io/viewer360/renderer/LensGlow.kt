package io.viewer360.renderer

import io.viewer360.model.Lamp
import io.viewer360.model.SceneMesh
import io.viewer360.model.Vec3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** Optical scatter for packages that opt in via the outer lens material.
 * The AVM shader writes a constant colour for visible untextured emitters.
 * Use that flat colour after depth testing so the glow follows the visible
 * area, including a moving third brake light, without a second GPU readback.
 */
internal enum class LensGlow(val lamp: Lamp, private val rgb: Int) {
    BEAM(Lamp.HEAD, 0xe5f7ff), STOP(Lamp.BRAKE, 0xff0803);

    val color = Vec3((rgb shr 16)/255f, (rgb shr 8 and 255)/255f, (rgb and 255)/255f)

    fun appliesTo(mesh: SceneMesh) = mesh.surface.lamp == lamp && !mesh.surface.rearPosition &&
        mesh.name.endsWith("_led")

    fun apply(data: ByteArray, width: Int, height: Int, zoom: Float) {
        val pixels = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        val source = rgb or (255 shl 24)
        // Accumulate on a coarse grid proportional to the projected car size.
        val step = (min(height.toFloat(), width / 1.6f) * zoom / 270f).roundToInt().coerceIn(2, 24)
        val cols = (width + step - 1) / step
        val rows = (height + step - 1) / step
        val mask = FloatArray(cols * rows)
        var any = false
        for (y in 0 until height) {
            val row = (y / step) * cols
            for (x in 0 until width) if (pixels[y*width+x] == source) {
                mask[row+x/step]++
                any = true
            }
        }
        if (!any) return
        val blur = FloatArray(mask.size)
        val radius = 7
        val kernel = FloatArray(2*radius+1) { exp(-.1f * (it-radius) * (it-radius)) }
        val scale = 136f / (step*step * kernel.sum().pow(2))
        for (i in mask.indices) {
            if (mask[i] == 0f) continue
            val x = i % cols
            val y = i / cols
            for (v in max(0,y-radius)..min(rows-1,y+radius)) {
                val value = mask[i] * scale * kernel[v-y+radius]
                for (u in max(0,x-radius)..min(cols-1,x+radius)) {
                    blur[v*cols+u] += value * kernel[u-x+radius]
                }
            }
        }
        // Bilinear reconstruction. Scatter on the car only, leaving the
        // transparent background, saturated lenses and turn signals intact.
        for (y in -1 until rows) for (x in -1 until cols) {
            val row = max(0,y)*cols
            val i = row + max(0,x)
            val j = row + min(x+1,cols-1)
            val dy = if (y in 0 until rows-1) cols else 0
            if (max(max(blur[i],blur[j]),max(blur[i+dy],blur[j+dy])) < .5f) continue
            val x0 = x*step + step/2
            val y0 = y*step + step/2
            for (v in max(0,y0) until min(y0+step,height)) {
                val t = (v-y0).toFloat()/step
                val a = blur[i]*(1-t) + blur[i+dy]*t
                val b = blur[j]*(1-t) + blur[j+dy]*t
                for (u in max(0,x0) until min(x0+step,width)) {
                    val p = v*width+u
                    val c = pixels[p]
                    if (c ushr 24 != 255 || c == source) continue
                    val r = c ushr 16 and 255
                    val g = c ushr 8 and 255
                    val blue = c and 255
                    if (r > 200 && blue < 60) continue
                    val add = (a + (b-a)*(u-x0)/step).roundToInt().coerceAtMost(62)
                    val red = min(255, r + add)
                    val green = min(255, g + if (this == BEAM) add else add/18)
                    val outBlue = min(255, blue + if (this == BEAM) add else add/25)
                    pixels.put(p, (255 shl 24) or (red shl 16) or (green shl 8) or outBlue)
                }
            }
        }
    }
}
