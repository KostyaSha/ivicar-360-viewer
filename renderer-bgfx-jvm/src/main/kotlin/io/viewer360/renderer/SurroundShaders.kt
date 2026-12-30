package io.viewer360.renderer

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Firmware bgfx v6 containers. Keep both linkage hashes and the uniform table intact. */
internal fun firmwareShader(name: String, metal: Boolean, translate: (String) -> String): ByteArray {
    val folder = if (metal) "essl" else "glsl"
    val raw = asset("shaders/$folder/$name.bin")
    if (!metal) return raw
    val src = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
    check(src.get(3).toInt() == 6) { "Unknown shader format for $name" }
    src.position(12)
    repeat(src.short.toInt()) {
        val n = src.get().toInt() and 255
        src.position(src.position() + n + 6)
    }
    val header = src.position()
    val size = src.int
    require(size in 1..src.remaining())
    val glsl = ByteArray(size).also { src.get(it) }.decodeToString()
    require("void main ()" in glsl)
    val body = glsl.substringAfter("void main ()").substringAfter('{').substringBeforeLast('}')
        .replace(Regex("(highp|mediump|lowp) "), "")
        .replace("vec3", "float3").replace("vec4", "float4")
    val code = translate(body).encodeToByteArray()
    return ByteBuffer.allocate(header + 4 + code.size + 1).order(ByteOrder.LITTLE_ENDIAN)
        .put(raw, 0, header).putInt(code.size).put(code).put(0).array()
}

/** Adapters for aw3603D.zip and the embedded IVICAR v2 tone shaders. The arithmetic,
 * including IVICAR's angle approximation and NV21 colour matrix, comes from the files. */
internal enum class SurroundShader(val vs: String, val fs: String, val planes: Int) {
    CAMERA("vs_positive_area", "fs_positive_area_nv21", 2),
    SEAM("vs_overlap_area", "fs_overlap_area_nv21", 4),
    SHADOW("vs_color_input", "fs_color_input", 0);

    // Same order as the v2 fragment programs and their bgfx uniform tables.
    val toneNames: List<String> get() = when (this) {
        CAMERA -> listOf("u_wbParamL", "u_wbParamR", "u_midParam")
        SEAM -> listOf("u_wbParam0L", "u_wbParam0R", "u_wbParam1L", "u_wbParam1R", "u_midParamL", "u_midParamR")
        SHADOW -> emptyList()
    }

    fun load(vertex: Boolean, metal: Boolean, balance: Boolean = false) =
        firmwareShader(if (vertex) vs else if (balance && this != SHADOW) fs + "_v2_tone" else fs, metal) { body ->
            val varyings = when (this) {
                CAMERA -> "float3 v_texcoord0;"
                SEAM -> "float3 v_texcoord0, v_texcoord1, v_angle_info;"
                SHADOW -> "float4 v_color0;"
            }
            val text = body.replace(Regex("""\bv_(texcoord[01]|angle_info|color0)\b"""), "io.$0")
            """
                #include <metal_stdlib>
                using namespace metal;
                struct Varyings { float4 position [[position]]; $varyings };
            """.trimIndent() + "\n" + if (vertex) vertexStage(text) else fragmentStage(text, balance)
        }

    private fun vertexStage(body: String): String {
        val more = when (this) {
            CAMERA -> "float3 a_texcoord0 [[attribute(1)]];"
            SEAM -> "float3 a_texcoord0 [[attribute(1)]]; float3 a_texcoord1 [[attribute(2)]];"
            SHADOW -> "float4 a_color0 [[attribute(1)]];"
        }
        val corner = if (this == SEAM) "float4 u_corner;" else ""
        val code = body.replace("gl_Position", "io.position")
            .replace(Regex("""\ba_(position|texcoord[01]|color0)\b"""), "v.$0")
            .replace(Regex("""\bu_(modelViewProj|corner)\b"""), "_mtl_u.$0")
        return """
            struct In { float3 a_position [[attribute(0)]]; $more };
            struct Uniforms { float4x4 u_modelViewProj; $corner };
            vertex Varyings xlatMtlMain(In v [[stage_in]], constant Uniforms& _mtl_u [[buffer(0)]]) {
                Varyings io;
                $code
                return io;
            }
        """
    }

    private fun fragmentStage(body: String, balance: Boolean): String {
        val names = buildList {
            if (this@SurroundShader == SEAM) add("u_lineArea")
            if (balance) addAll(toneNames)
        }
        val uniform = if (names.isEmpty()) "" else
            names.joinToString(" ", "struct Uniforms { ", " };") { "float4 $it;" }
        val args = buildList {
            add("Varyings io [[stage_in]]")
            if (names.isNotEmpty()) add("constant Uniforms& _mtl_u [[buffer(0)]]")
            for (i in 0 until planes) {
                add("texture2d<float> s_texColor$i [[texture($i)]]")
                add("sampler smp$i [[sampler($i)]]")
            }
        }
        val code = body.replace("gl_FragColor", "color")
            .replace(Regex("""\bu_\w+\b"""), "_mtl_u.$0")
            .replace(Regex("""texture2D\s*\(s_texColor(\d),"""), "s_texColor$1.sample(smp$1,")
            .replace(Regex("""mat3\(([^)]+)\)""")) { match ->
                val values = match.groupValues[1].split(',')
                require(values.size == 9)
                values.chunked(3).joinToString(", ", "float3x3(", ")") { "float3(${it.joinToString()})" }
            }
        return """
            $uniform
            fragment float4 xlatMtlMain(${args.joinToString()}) {
                float4 color;
                $code
                return color;
            }
        """
    }
}
