package io.viewer360.renderer

import org.lwjgl.bgfx.BGFX.*
import org.lwjgl.bgfx.BGFXInit
import org.lwjgl.bgfx.BGFXPlatform.bgfx_render_frame
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.glfw.GLFWNativeWin32.glfwGetWin32Window
import org.lwjgl.glfw.GLFWNativeX11.glfwGetX11Display
import org.lwjgl.glfw.GLFWNativeX11.glfwGetX11Window
import org.lwjgl.system.JNI
import org.lwjgl.system.Platform
import org.lwjgl.system.macosx.ObjCRuntime.*

/** A small, non-presented swap chain. Only the separate readback target is shown in Compose. */
internal class PlatformSurface : AutoCloseable {
    val metal = Platform.get() == Platform.MACOSX
    private var layer = 0L
    private var pool = 0L
    private var window = 0L
    private var glfw = false
    private var started = false

    fun initialize(): String {
        bgfx_render_frame(0) // Single-threaded bgfx, all API calls on our dedicated worker.
        BGFXInit.calloc().use { init ->
            bgfx_init_ctor(init)
            val platform = init.platformData()
            if (metal) {
                pool = allocate("NSAutoreleasePool")
                layer = allocate("CAMetalLayer")
                platform.nwh(layer)
                init.type(BGFX_RENDERER_TYPE_METAL)
            } else {
                if (Platform.get() == Platform.LINUX) glfwInitHint(GLFW_PLATFORM, GLFW_PLATFORM_X11)
                glfw = glfwInit()
                check(glfw) { "Could not initialize GLFW." }
                glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
                glfwWindowHint(GLFW_CLIENT_API, GLFW_NO_API)
                window = glfwCreateWindow(16, 16, "360 bgfx", 0L, 0L)
                check(window != 0L)
                if (Platform.get() == Platform.WINDOWS) platform.nwh(glfwGetWin32Window(window))
                else platform.ndt(glfwGetX11Display()).nwh(glfwGetX11Window(window))
                init.type(BGFX_RENDERER_TYPE_OPENGL)
            }
            init.resolution().width(16).height(16)
            started = bgfx_init(init)
            check(started && bgfx_get_renderer_type() == init.type()) { "${bgfx_get_renderer_name(init.type())} is unavailable." }
            val flags = BGFX_CAPS_TEXTURE_BLIT or BGFX_CAPS_TEXTURE_READ_BACK
            check(bgfx_get_caps()!!.supported() and flags == flags) { "This GPU does not support frame readback." }
            return bgfx_get_renderer_name(init.type())!!
        }
    }

    private fun allocate(name: String): Long {
        val klass = objc_getClass(name)
        check(klass != 0L) { "$name is unavailable." }
        return JNI.invokePPP(klass, sel_registerName("new"), org.lwjgl.system.macosx.ObjCRuntime.getLibrary().getFunctionAddress("objc_msgSend"))
            .also { check(it != 0L) }
    }

    // This worker has no Cocoa run loop to release temporary Metal objects between frames.
    fun <T> frame(block: () -> T): T {
        if (!metal) return block()
        val localPool = allocate("NSAutoreleasePool")
        try {
            return block()
        } finally {
            release(localPool, "drain")
        }
    }

    private fun release(obj: Long, method: String) {
        JNI.invokePPV(obj, sel_registerName(method), org.lwjgl.system.macosx.ObjCRuntime.getLibrary().getFunctionAddress("objc_msgSend"))
    }

    override fun close() {
        if (started) bgfx_shutdown()
        if (window != 0L) glfwDestroyWindow(window)
        if (glfw) glfwTerminate()
        if (layer != 0L) release(layer, "release")
        if (pool != 0L) release(pool, "drain")
    }
}
