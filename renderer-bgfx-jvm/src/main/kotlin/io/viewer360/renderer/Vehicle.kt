package io.viewer360.renderer

import io.viewer360.model.*
import java.io.File
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

class Vehicle(
    val scene: CarScene, val title: String,
    private val directory: File? = null,
    private val images: Map<String, ByteArray> = emptyMap(),
    val bin: Bin360Model? = null,
) {
    companion object {
        fun load(file: File) = fromBin(file.readBytes(), file.name, file.absoluteFile.parentFile)

        fun fromBin(bytes: ByteArray, title: String, directory: File? = null, images: Map<String, ByteArray> = emptyMap()): Vehicle {
            val model = Bin360Parser.parseModel(bytes)
            return Vehicle(model.toScene(), title, directory, images, model)
        }
    }

    val withoutTrunkEstimate: Vehicle? by lazy {
        scene.withoutTrunkEstimate?.let { Vehicle(it, title, directory, images, bin) }
    }

    internal fun image(texture: String): BufferedImage? = textureBytes(texture)?.let { ImageIO.read(it.inputStream()) }

    val packagedFiles: Set<String> get() = images.keys

    fun textureBytes(texture: String): ByteArray? {
        val name = texture.substringAfterLast('/').substringAfterLast('\\')
        val car = scene.name.substringAfterLast('/').substringAfterLast('\\')
        if (car in listOf(".", "..") || name in listOf(".", "..")) return null
        images[name]?.let { return it }
        if (directory != null) {
            val options = listOf(directory, directory.resolve(car), directory.resolve("models/$car"))
            options.map { it.resolve(name) }.firstOrNull { it.isFile && it.canonicalFile.toPath().startsWith(directory.canonicalFile.toPath()) }
                ?.let { return it.readBytes() }
        }
        val original = Catalog.root.resolve("models/$car/$name")
        return if (original.isFile) original.readBytes() else null
    }
}

data class View(
    val yaw: Float = -.93f,
    val elevation: Float = .36f,
    val zoom: Float = 1f,
    val poses: Map<PartRole, PartPose> = emptyMap(),
    val steering: Float = 0f,
    val roll: Float = 0f,
    val lights: Set<Lamp> = emptySet(),
    val paint: Vec3? = null,
    /** World-space eye for looking around the cabin. Null keeps the exterior orbit. */
    val eye: Vec3? = null,
    val surround: Boolean = false,
    val calibration: CameraCalibration? = null,
    val seamProfile: SeamProfile = SeamProfile.TEST_8296,
    val autoBalance: Boolean = true,
) {
    companion object {
        fun panorama() = View(yaw = -.83f, elevation = .76f, surround = true)
    }
}

// Extra room for the tip of a lifted hatch in rear three-quarter views.
fun View.clearance(scene: CarScene): Float {
    // Keep the framing stationary when a door is operated.
    val rear = (-kotlin.math.cos(yaw)).coerceAtLeast(0f)
    val pivot = scene.nodes.find { it.role == PartRole.TRUNK }?.pivot ?: return 1f
    val reach = (pivot.z - scene.min.z + .866f * (pivot.y - scene.min.y)) / scene.size
    return 1f + ((reach - .39f) * 2f).coerceIn(0f, .35f) * rear
}
