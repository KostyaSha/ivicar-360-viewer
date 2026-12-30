package io.viewer360.renderer

import org.lwjgl.bgfx.BGFX.*
import org.lwjgl.bgfx.BGFXMemory
import org.lwjgl.bgfx.BGFXVertexLayout
import org.lwjgl.system.MemoryUtil
import io.viewer360.model.*
import java.nio.ByteOrder

/** Owns handles in creation order, including partially uploaded models. */
internal class Handles : AutoCloseable {
    private val releases = ArrayDeque<() -> Unit>()
    fun own(id: Short, release: (Short) -> Unit): Short {
        check(id.toInt() != -1) { "bgfx could not allocate a GPU resource." }
        releases.addFirst { release(id) }
        return id
    }
    fun texture(id: Short) = own(id, ::bgfx_destroy_texture)
    override fun close() { while (releases.isNotEmpty()) releases.removeFirst()() }
}

internal fun memory(bytes: ByteArray): BGFXMemory =
    bgfx_alloc(bytes.size)!!.also { it.data().put(bytes) }

internal class Target(val width: Int, val height: Int) : AutoCloseable {
    private val handles = Handles()
    private val pixels = MemoryUtil.memAlloc(width * height * 4)
    private fun texture(format: Int, flags: Long) =
        handles.texture(bgfx_create_texture_2d(width, height, false, 1, format, flags, null))

    private val color: Short
    private val copy: Short
    private val framebuffer: Short

    init {
        try {
            color = texture(BGFX_TEXTURE_FORMAT_BGRA8, BGFX_TEXTURE_RT)
            val depth = texture(BGFX_TEXTURE_FORMAT_D32F, BGFX_TEXTURE_RT)
            copy = texture(BGFX_TEXTURE_FORMAT_BGRA8, BGFX_TEXTURE_BLIT_DST or BGFX_TEXTURE_READ_BACK)
            framebuffer = handles.own(bgfx_create_frame_buffer_from_handles(shortArrayOf(color, depth), false),
                ::bgfx_destroy_frame_buffer)
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    fun begin() {
        bgfx_set_view_frame_buffer(0, framebuffer)
        bgfx_set_view_rect(0, 0, 0, width, height)
        bgfx_set_view_mode(0, BGFX_VIEW_MODE_SEQUENTIAL)
        bgfx_set_view_clear(0, BGFX_CLEAR_COLOR or BGFX_CLEAR_DEPTH, 0, 1f, 0)
        bgfx_touch(0)
    }

    fun read(): ByteArray {
        bgfx_blit(1, copy, 0, 0, 0, 0, color, 0, 0, 0, 0, width, height, 1)
        val ready = bgfx_read_texture(copy, pixels, 0)
        while (bgfx_frame(false) - ready < 0) { /* advance the GPU queue before touching the buffer */ }
        val out = ByteArray(pixels.capacity())
        if (bgfx_get_caps()!!.originBottomLeft()) {
            val stride = width * 4
            repeat(height) { y -> pixels.get(y * stride, out, (height - 1 - y) * stride, stride) }
        } else pixels.get(0, out)
        return out
    }

    override fun close() {
        handles.close()
        MemoryUtil.memFree(pixels)
    }
}

internal data class DrawMesh(val part: SceneMesh, val vertex: Short, val index: Short, val texture: Short?)

internal class Upload(val vehicle: Vehicle, private val handles: Handles, layout: BGFXVertexLayout) {
    private val textures = mutableMapOf<String, Short?>()
    private fun texture(name: String): Short? {
        if (name in textures) return textures[name]
        val image = vehicle.image(name) ?: return null.also { textures[name] = null }
        val w = image.width
        val h = image.height
        require(w in 1..8192 && h in 1..8192)
        val pixels = image.getRGB(0, 0, w, h, null, 0, w)
        val mem = bgfx_alloc(w*h*4)!!
        mem.data().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(pixels)
        val id = handles.texture(bgfx_create_texture_2d(w, h, false, 1, BGFX_TEXTURE_FORMAT_BGRA8, 0, mem))
        textures[name] = id
        return id
    }

    val meshes = vehicle.scene.meshes.sortedByDescending { it.surface.alpha }.map { part ->
        val mesh = part.mesh
        val tex = part.surface.texture?.let { texture(it) }
        val vmem = bgfx_alloc(mesh.vertices.size * 36)!!
        val floats = vmem.data().order(ByteOrder.nativeOrder()).asFloatBuffer()
        fun put(v: Vec3) { floats.put(v.x).put(v.y).put(v.z) }
        for (v in mesh.vertices) {
            put(v.position)
            put(v.normal)
            put(v.texCoord)
        }
        val vb = handles.own(bgfx_create_vertex_buffer(vmem, layout, BGFX_BUFFER_NONE), ::bgfx_destroy_vertex_buffer)
        val large = mesh.vertices.size > 65535
        val imem = bgfx_alloc(mesh.indices.size * if (large) 4 else 2)!!
        val indices = imem.data().order(ByteOrder.nativeOrder())
        if (large) indices.asIntBuffer().put(mesh.indices) else mesh.indices.forEach { indices.putShort(it.toShort()) }
        val ib = handles.own(bgfx_create_index_buffer(imem, if (large) BGFX_BUFFER_INDEX32 else 0), ::bgfx_destroy_index_buffer)
        DrawMesh(part, vb, ib, tex)
    }
    val missingTextures get() = textures.filterValues { it == null }.keys
}
