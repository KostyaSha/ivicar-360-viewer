package io.viewer360.desktop

import io.viewer360.model.CarScene
import io.viewer360.model.Vec3
import io.viewer360.renderer.View
import kotlin.math.PI

/** Estimate inspection views from each vehicle's extents in its own coordinate system. */
internal class Viewpoints(private val scene: CarScene) {
    private val size = scene.max - scene.min
    private fun eye(x: Float, y: Float, z: Float) = Vec3(
        scene.center.x + size.x * x, scene.center.y + size.y * y, scene.min.z + size.z * z)

    val engineBay = View(yaw = 0f, elevation = .68f, eye = eye(0f, .57f, .94f))
    val cabin = listOf(
        Language::overview to View(yaw = PI.toFloat(), elevation = .26f, eye = eye(0f, -.10f, .72f)),
        Language::steeringWheel to View(yaw = PI.toFloat(), elevation = .36f, eye = eye(-.2f, -.04f, .70f)),
        Language::console to View(yaw = PI.toFloat(), elevation = .42f, eye = eye(0f, .01f, .66f)),
    )
}
