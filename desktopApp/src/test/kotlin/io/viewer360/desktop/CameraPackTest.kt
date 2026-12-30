package io.viewer360.desktop

import io.viewer360.renderer.CameraCalibration
import io.viewer360.renderer.CarRenderer
import io.viewer360.renderer.Catalog
import io.viewer360.renderer.Vehicle
import io.viewer360.renderer.View
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

class CameraPackTest {
    @Test fun renderExternalVehicleAndCameras() {
        assumeTrue(java.lang.Boolean.getBoolean("viewer360.gpu") && CameraCalibration.available)
        val file = Catalog.available().firstOrNull { !it.isObj }?.file
        assumeTrue(file != null)
        val vehicle = Vehicle.load(requireNotNull(file))
        val output = File(System.getProperty("viewer360.views")).apply { mkdirs() }
        CarRenderer().use { renderer ->
            renderer.initialize()
            for ((name, view) in listOf("studio" to View(), "surround" to View.panorama())) {
                val w = 900
                val h = 600
                val frame = renderer.render(vehicle, view, w, h)
                val pixels = IntArray(w * h)
                ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(pixels)
                assertTrue(pixels.count { it != 0 } > w * h / 20)
                val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE)
                image.raster.setDataElements(0, 0, w, h, pixels)
                ImageIO.write(image, "png", output.resolve("$name.png"))
            }
        }
    }
}
