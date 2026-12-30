package io.viewer360.renderer

import org.joml.Matrix4f
import org.lwjgl.bgfx.BGFX.*
import org.lwjgl.bgfx.BGFXVertexLayout
import io.viewer360.model.CarScene
import java.nio.ByteOrder
import kotlin.math.*

/** Immutable stills. All meshes and camera planes are uploaded once per bgfx context. */
internal class SurroundRenderer(private val metal: Boolean, val calibration: CameraCalibration) : AutoCloseable {
    private val handles = Handles()
    private data class Batch(val shader: SurroundShader, val vertex: Short, val index: Short,
        val vertices: Int, val indices: Int, val textures: List<Short>, val limits: FloatArray?,
        val tone: List<Pair<Short, FloatArray>>)

    private fun program(shader: SurroundShader, balance: Boolean): Short {
        fun stage(vertex: Boolean) = handles.own(bgfx_create_shader(memory(shader.load(vertex, metal, balance))), ::bgfx_destroy_shader)
        return handles.own(bgfx_create_program(stage(true), stage(false), false), ::bgfx_destroy_program)
    }

    private fun planes(bytes: ByteArray): List<Short> {
        val width = TestRig.WIDTH
        val height = TestRig.HEIGHT
        val ySize = width * height
        val clamp = (BGFX_SAMPLER_U_CLAMP or BGFX_SAMPLER_V_CLAMP).toLong()
        val y = handles.texture(bgfx_create_texture_2d(width, height, false, 1, BGFX_TEXTURE_FORMAT_R8,
            clamp, memory(bytes.copyOf(ySize))))
        // Firmware reads chroma via .wx (alpha, red). Expand NV21 VU to
        // (V, 0, 0, U) to retain the original shader's swizzle on both APIs.
        val vu = ByteArray(ySize)
        for (i in 0 until ySize / 4) {
            vu[4*i] = bytes[ySize + 2*i]
            vu[4*i+3] = bytes[ySize + 2*i+1]
        }
        val chroma = handles.texture(bgfx_create_texture_2d(width / 2, height / 2, false, 1,
            BGFX_TEXTURE_FORMAT_RGBA8, clamp, memory(vu)))
        return listOf(y, chroma)
    }

    private fun upload(patch: BowlPatch, planes: Map<TestRig.Camera, List<Short>>): Batch {
        val vb = BGFXVertexLayout.calloc().use { layout ->
            bgfx_vertex_layout_begin(layout, bgfx_get_renderer_type())
            bgfx_vertex_layout_add(layout, BGFX_ATTRIB_POSITION, 3, BGFX_ATTRIB_TYPE_FLOAT, false, false)
            if (patch.shader == SurroundShader.SHADOW) {
                bgfx_vertex_layout_add(layout, BGFX_ATTRIB_COLOR0, 4, BGFX_ATTRIB_TYPE_FLOAT, false, false)
            } else {
                bgfx_vertex_layout_add(layout, BGFX_ATTRIB_TEXCOORD0, 3, BGFX_ATTRIB_TYPE_FLOAT, false, false)
                if (patch.second != null) bgfx_vertex_layout_add(layout, BGFX_ATTRIB_TEXCOORD1, 3, BGFX_ATTRIB_TYPE_FLOAT, false, false)
            }
            bgfx_vertex_layout_end(layout)
            check(layout.stride().toInt() == patch.stride * 4)
            val memory = bgfx_alloc(patch.vertices * patch.stride * 4)!!
            memory.data().order(ByteOrder.nativeOrder()).asFloatBuffer().put(patch.vertexData())
            handles.own(bgfx_create_vertex_buffer(memory, layout, BGFX_BUFFER_NONE), ::bgfx_destroy_vertex_buffer)
        }
        val memory = bgfx_alloc(patch.count * 2)!!
        memory.data().order(ByteOrder.nativeOrder()).asShortBuffer().put(patch.indexData())
        val ib = handles.own(bgfx_create_index_buffer(memory, BGFX_BUFFER_NONE), ::bgfx_destroy_index_buffer)
        val textures = listOfNotNull(patch.first, patch.second).flatMap { planes.getValue(it) }
        val limits = patch.angles?.let { floatArrayOf(it.fromSide, it.fromSide + it.overlap, 0f, 0f) }
        val first = gains[patch.first]
        val second = gains[patch.second]
        val values = when {
            first == null -> emptyList()
            second == null -> first
            else -> listOf(first[0], first[1], second[0], second[1], first[2], second[2])
        }
        val tone = patch.shader.toneNames.mapIndexed { i, name -> toneHandles.getValue(name) to values[i] }
        return Batch(patch.shader, vb, ib, patch.vertices, patch.count, textures, limits, tone)
    }

    private lateinit var programs: Map<SurroundShader, Short>
    private lateinit var balancedPrograms: Map<SurroundShader, Short>
    private lateinit var toneHandles: Map<String, Short>
    private lateinit var gains: Map<TestRig.Camera, List<FloatArray>>
    private lateinit var cameraPlanes: Map<TestRig.Camera, List<Short>>
    private val batches = mutableMapOf<SeamProfile, List<Batch>>()
    private lateinit var samplers: List<Short>
    private var corner: Short = -1
    private var lineArea: Short = -1

    fun initialize(): SurroundRenderer {
        try {
            fun uniform(name: String, type: Int) = handles.own(bgfx_create_uniform(name, type, 1), ::bgfx_destroy_uniform)
            corner = uniform("u_corner", BGFX_UNIFORM_TYPE_VEC4)
            lineArea = uniform("u_lineArea", BGFX_UNIFORM_TYPE_VEC4)
            samplers = List(4) { uniform("s_texColor$it", BGFX_UNIFORM_TYPE_SAMPLER) }
            toneHandles = SurroundShader.entries.flatMap { it.toneNames }.associateWith {
                uniform(it, BGFX_UNIFORM_TYPE_VEC4)
            }
            programs = SurroundShader.entries.associateWith { program(it, false) }
            balancedPrograms = SurroundShader.entries.associateWith {
                if (it == SurroundShader.SHADOW) programs.getValue(it) else program(it, true)
            }
            val frames = TestRig.Camera.entries.associateWith { CameraCalibration.frame(it.ordinal) }
            cameraPlanes = frames.mapValues { planes(it.value) }
            // Stills have no frame clock. Complete the native warm-up once per calibration.
            val balance = CameraBalance(calibration, frames::getValue)
            repeat(160) { balance.step() }
            gains = frames.keys.associateWith { camera ->
                val rgb = balance.values(camera)
                List(3) { i -> floatArrayOf(rgb[3*i], rgb[3*i+1], rgb[3*i+2], 0f) }
            }
            return this
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    fun maxUpperTangent(scene: CarScene, distance: Float, elevation: Float, aspect: Float): Float {
        val mesh = TestRig.bowl
        val scale = scene.size / mesh.length
        val h = mesh.rimHeight * scale - (scene.center.z - scene.min.z)
        val s = sin(elevation)
        val c = cos(elevation)
        val above = distance * s - h
        if (above <= 0f) {
            // The farthest rim point has the smallest projected elevation.
            val far = mesh.rimLengthRadius * scale
            return .995f * (h * c + far * s) / (distance + far * c)
        }
        // Above the rim, keep all four frustum rays inside its inscribed
        // circle where they cross the rim plane. Allow for polygon chords.
        val room = .99f * mesh.rimWidthRadius * scale - h * c / s
        return room * s / (room * c + above * hypot(1f, aspect * s) / s)
    }

    fun draw(scene: CarScene, profile: SeamProfile, balance: Boolean) {
        val selected = if (balance) balancedPrograms else programs
        val draws = batches.getOrPut(profile) {
            makeBowl(calibration, profile).map { upload(it, cameraPlanes) }
        }
        val scale = scene.size / TestRig.bowl.length
        // Native calibration uses +X to the left, the viewer uses +X to the right.
        val world = Matrix4f().translation(scene.center.x, scene.center.y, scene.min.z)
            .scale(-scale, scale, scale).get(FloatArray(16))
        val corners = floatArrayOf(TestRig.bowl.w, TestRig.bowl.l, 0f, 0f)
        for (batch in draws) {
            bgfx_set_transform(world)
            if (batch.limits != null) {
                bgfx_set_uniform(corner, corners, 1)
                bgfx_set_uniform(lineArea, batch.limits, 1)
            }
            if (balance) for ((handle, value) in batch.tone) bgfx_set_uniform(handle, value, 1)
            batch.textures.forEachIndexed { i, texture -> bgfx_set_texture(i, samplers[i], texture, -1) }
            bgfx_set_vertex_buffer(0, batch.vertex, 0, batch.vertices)
            bgfx_set_index_buffer(batch.index, 0, batch.indices)
            val state = if (batch.shader == SurroundShader.SHADOW)
                BGFX_STATE_BLEND_FUNC_SEPARATE(BGFX_STATE_BLEND_SRC_ALPHA, BGFX_STATE_BLEND_INV_SRC_ALPHA,
                    BGFX_STATE_BLEND_ONE, BGFX_STATE_BLEND_INV_SRC_ALPHA) else 0L
            // Sequential view: background, shadow and finally the depth-tested car.
            bgfx_set_state(BGFX_STATE_WRITE_RGB or BGFX_STATE_WRITE_A or state, 0)
            bgfx_submit(0, selected.getValue(batch.shader), 0, BGFX_DISCARD_ALL.toInt())
        }
    }

    override fun close() = handles.close()
}
