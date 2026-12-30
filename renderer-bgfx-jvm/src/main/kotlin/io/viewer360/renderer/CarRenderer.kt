package io.viewer360.renderer

import org.joml.Matrix4f
import org.lwjgl.bgfx.BGFX.*
import org.lwjgl.bgfx.BGFXVertexLayout
import io.viewer360.model.*
import kotlin.math.*

/** Call initialize, render and close from the same thread. No redraws are needed while idle. */
class CarRenderer : AutoCloseable {
    private val platform = PlatformSurface()
    private val resources = Handles()
    private var meshHandles = Handles()
    private var uploaded: Upload? = null
    private var target: Target? = null
    private var surround: SurroundRenderer? = null
    private lateinit var layout: BGFXVertexLayout
    private var sampler: Short = -1
    private var white: Short = -1
    private val uniforms = mutableMapOf<String, Short>()
    private var program: Short = -1
    val missingTextures get() = uploaded?.missingTextures.orEmpty()

    fun initialize(): String {
        val backend = platform.initialize()
        layout = BGFXVertexLayout.calloc()
        bgfx_vertex_layout_begin(layout, bgfx_get_renderer_type())
        for (attr in listOf(BGFX_ATTRIB_POSITION, BGFX_ATTRIB_NORMAL, BGFX_ATTRIB_TEXCOORD0))
            bgfx_vertex_layout_add(layout, attr, 3, BGFX_ATTRIB_TYPE_FLOAT, false, false)
        bgfx_vertex_layout_end(layout)
        check(layout.stride().toInt() == 36)

        fun uniform(name: String, type: Int) = resources.own(bgfx_create_uniform(name, type, 1), ::bgfx_destroy_uniform)
        sampler = uniform(CarShaders.sampler, BGFX_UNIFORM_TYPE_SAMPLER)
        for (name in listOf("observer_pos", "diffuse_color", "specular_color", "mixed_values", "states", "mate_info"))
            uniforms[name] = uniform(name, BGFX_UNIFORM_TYPE_VEC4)
        fun shader(vertex: Boolean) = resources.own(
            bgfx_create_shader(memory(CarShaders.load(vertex, platform.metal))), ::bgfx_destroy_shader)
        program = resources.own(bgfx_create_program(shader(true), shader(false), false), ::bgfx_destroy_program)

        white = resources.texture(bgfx_create_texture_2d(1, 1, false, 1, BGFX_TEXTURE_FORMAT_BGRA8, 0,
            memory(ByteArray(4) { -1 })))
        bgfx_frame(false)
        return backend
    }

    private fun upload(vehicle: Vehicle): Upload {
        uploaded?.let { if (it.vehicle === vehicle) return it }
        val next = Handles()
        val model = try { Upload(vehicle, next, layout) } catch (e: Throwable) {
            next.close()
            throw e
        }
        meshHandles.close()
        meshHandles = next
        uploaded = model
        return model
    }

    /** Premultiplied BGRA, top row first. */
    fun render(vehicle: Vehicle, view: View, width: Int, height: Int): ByteArray = platform.frame {
        require(width in 1..4096 && height in 1..4096)
        val model = upload(vehicle)
        val scene = vehicle.scene
        val frame = target?.takeIf { it.width == width && it.height == height }
            ?: Target(width, height).also { target?.close(); target = it }
        val bowl = if (view.surround && view.eye == null) {
            val calibration = view.calibration ?: CameraCalibration.original
            surround?.takeIf { it.calibration === calibration } ?:
                SurroundRenderer(platform.metal, calibration).initialize().also {
                    surround?.close()
                    surround = it
                }
        } else null
        frame.begin()
        val aspect = width.toFloat() / height
        val distance = scene.size * if (bowl != null) 1.24f else 2.25f
        val direction = Vec3(
            sin(view.yaw) * cos(view.elevation), cos(view.yaw) * cos(view.elevation), sin(view.elevation)
        )
        val eye = view.eye ?: (scene.center + direction * distance)
        val targetPoint = if (view.eye == null) scene.center else eye - direction * scene.size
        val camera = Matrix4f().lookAt(eye.x, eye.y, eye.z, targetPoint.x, targetPoint.y, targetPoint.z, 0f, 0f, 1f)
        val requested = if (bowl != null) {
            max(.63f, .78f / aspect) / view.zoom
        } else if (view.eye == null) {
            scene.size * max(.425f, .685f / aspect) / view.zoom * view.clearance(scene) / distance
        } else max(.6f, .94f / aspect) / view.zoom
        // Keep the finite native rim out of view. At low angles use an
        // off-centre frustum to retain the horizontal field of view.
        val upper = if (bowl == null) requested else min(requested,
            bowl.maxUpperTangent(scene, distance, view.elevation, aspect))
        val tangent = min(requested, upper / .68f)
        val near = scene.size * if (view.eye == null) .05f else .002f
        val projection = Matrix4f().perspective(2f * atan(tangent), aspect,
            near, distance * (if (bowl != null) 6f else 2f), !bgfx_get_caps()!!.homogeneousDepth())
        if (upper < tangent) projection.m21(upper / tangent - 1f)
        bgfx_set_view_transform(0, camera.get(FloatArray(16)), projection.get(FloatArray(16)))
        bowl?.draw(scene, view.seamProfile, view.autoBalance)
        val transforms = scene.nodes.associate { node ->
            val t = Matrix4f()
            val p = node.pivot
            val pose = view.poses[node.role]
            val radians = (PI / 180).toFloat()
            if (node.role.isWheel) {
                t.translate(p.x, p.y, p.z)
                if (node.role == PartRole.FRONT_LEFT_WHEEL || node.role == PartRole.FRONT_RIGHT_WHEEL)
                    t.rotateZ(-view.steering * radians)
                t.rotateX(-view.roll * radians).translate(-p.x, -p.y, -p.z)
            } else if (pose != null && (pose.angleDegrees != 0f || pose.openAmount != 0f)) {
                val a = pose.hingeAxis
                val delta = pose.translation
                t.translate(p.x + delta.x, p.y + delta.y, p.z + delta.z)
                    .rotate(pose.angleDegrees * radians, a.x, a.y, a.z).translate(-p.x, -p.y, -p.z)
            }
            node.role to t.get(FloatArray(16))
        }
        for (mesh in model.meshes) {
            bgfx_set_transform(transforms.getValue(mesh.part.role))
            set("observer_pos", eye.x, eye.y, eye.z, 1f)
            material(mesh, view)
            bgfx_set_vertex_buffer(0, mesh.vertex, 0, mesh.part.mesh.vertices.size)
            bgfx_set_index_buffer(mesh.index, 0, mesh.part.mesh.indices.size)
            bgfx_submit(0, program, 0, BGFX_DISCARD_ALL.toInt())
        }
        val pixels = frame.read()
        for (led in LensGlow.entries) {
            if (led.lamp in view.lights && model.meshes.any { led.appliesTo(it.part) }) {
                led.apply(pixels, width, height, view.zoom)
            }
        }
        pixels
    }

    private fun set(name: String, x: Float, y: Float, z: Float, w: Float) =
        bgfx_set_uniform(uniforms.getValue(name), floatArrayOf(x, y, z, w), 1)

    private fun material(draw: DrawMesh, view: View) {
        val m = draw.part.surface
        val lit = m.lamp != null && m.lamp in view.lights
        val color = when {
            lit -> when (m.lamp) {
                Lamp.HEAD -> when {
                    m.rearPosition -> Vec3(.84f, .02f, .01f)
                    LensGlow.BEAM.appliesTo(draw.part) -> LensGlow.BEAM.color
                    else -> Vec3(.9f, .97f, 1f)
                }
                Lamp.BRAKE -> if (LensGlow.STOP.appliesTo(draw.part)) LensGlow.STOP.color else Vec3(1f, .03f, .01f)
                else -> Vec3(1f, .55f, .01f)
            }
            m.paint && view.paint != null -> view.paint
            else -> m.diffuse
        }
        set("diffuse_color", color.x, color.y, color.z, 1f)
        set("specular_color", m.specular.x, m.specular.y, m.specular.z, 1f)
        set("mixed_values", if (lit) 1f else m.alpha, if (lit) 1f else 0f, 0f, 1f)
        set("states", if (draw.texture != null) 1f else 0f, 0f, 1f, 0f)
        // The BIN stores material values, but not the runtime presets selected by AVM.
        val reflectivity = when { m.glass -> .26f; m.paint -> .17f; else -> .08f }
        set("mate_info", reflectivity, if (m.paint) .92f else m.gloss, 1f, if (m.glass || m.paint) 0f else 1f)
        bgfx_set_texture(0, sampler, draw.texture ?: white, -1)
        val blend = if (m.alpha >= .999f || lit) BGFX_STATE_WRITE_Z else BGFX_STATE_BLEND_FUNC_SEPARATE(
            BGFX_STATE_BLEND_SRC_ALPHA, BGFX_STATE_BLEND_INV_SRC_ALPHA, BGFX_STATE_BLEND_ONE, BGFX_STATE_BLEND_INV_SRC_ALPHA)
        bgfx_set_state(BGFX_STATE_WRITE_RGB or BGFX_STATE_WRITE_A or BGFX_STATE_DEPTH_TEST_LESS or blend, 0)
    }

    override fun close() {
        target?.close()
        surround?.close()
        meshHandles.close()
        resources.close()
        if (::layout.isInitialized) layout.free()
        platform.close()
    }
}
