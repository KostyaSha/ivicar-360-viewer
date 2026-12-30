package io.viewer360.renderer

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Self-contained studio lighting. The shader sources are compiled by the active graphics driver. */
internal object CarShaders {
    const val sampler = "tex_diffuse"
    private val vertexParams = listOf("u_model", "u_modelViewProj", "observer_pos")
    private val fragmentParams = listOf("diffuse_color", "specular_color", "mixed_values", "states", "mate_info")

    // A matching linkage ID connects the stages in bgfx's source shader container.
    private const val LINK = 360
    fun load(vertex: Boolean, metal: Boolean): ByteArray {
        val params = if (vertex) vertexParams else listOf(sampler) + fragmentParams
        val code = (if (metal) metalSource(vertex) else glSource(vertex)).encodeToByteArray()
        val out = ByteBuffer.allocate(19 + params.sumOf { it.length + 7 } + code.size).order(ByteOrder.LITTLE_ENDIAN)
        out.put((if (vertex) "VSH" else "FSH").encodeToByteArray()).put(6)
        out.putInt(if (vertex) 0 else LINK).putInt(if (vertex) LINK else 0)
        out.putShort(params.size.toShort())
        for (name in params) {
            val type = when {
                name == sampler -> 0 // sampler
                name.startsWith("u_model") -> 4 // mat4
                else -> 2 // vec4
            }
            out.put(name.length.toByte()).put(name.encodeToByteArray())
            out.put(type.toByte()).put(1).putShort(0).putShort(1)
        }
        return out.putInt(code.size).put(code).put(0).array()
    }

    private const val lighting = """
        vec3 n = normalize(normal);
        vec3 v = normalize(eye);
        float facing = abs(dot(n, v));
        vec3 ray = reflect(-v, n);
        vec3 key = normalize(vec3(-0.4, 0.5, 0.85));
        vec3 fill = normalize(vec3(0.9, -0.6, 0.4));
        float a = 0.28 + 0.29 * max(n.z, 0.0) + 0.54 * max(dot(n, key), 0.0) + 0.22 * max(dot(n, fill), 0.0);
        float gloss = mate_info.y;
        float edge = pow(max(1.0 - facing, 0.0), 4.0);
        float softbox = 1.0 - smoothstep(0.03, 0.40 - 0.26 * gloss, abs(ray.z - 0.48 + 0.18 * ray.y));
        float spot = pow(max(dot(ray, key), 0.0), 12.0 + 100.0 * gloss);
        float sky = smoothstep(-0.12, 0.25, ray.z);
        vec3 reflection = mix(vec3(0.08, 0.09, 0.11), vec3(0.54, 0.66, 0.80), sky);
        reflection += softbox * vec3(0.94, 0.97, 1.0) + spot * specular_color.rgb;
        vec3 base = diffuse_color.rgb * mix(vec3(1.0), texel.rgb * texel.rgb, states.x);
        vec3 lit = mix(base * a, reflection, mate_info.x * (0.25 + 0.65 * gloss) + edge * 0.24);
        vec3 rgb = mix(sqrt(max(lit, vec3(0.0))), diffuse_color.rgb, mixed_values.y);
        float alpha = mixed_values.x * mix(1.0, texel.a, states.x);
    """

    private fun glSource(vertex: Boolean): String {
        val varyings = "varying vec3 normal; varying vec3 eye; varying vec2 uv;"
        return if (vertex) """
            $varyings
            attribute vec3 a_position, a_normal, a_texcoord0;
            uniform mat4 u_model[1], u_modelViewProj;
            uniform vec4 observer_pos;
            void main() {
                vec4 pos = vec4(a_position, 1.0);
                gl_Position = u_modelViewProj * pos;
                normal = (u_model[0] * vec4(a_normal, 0.0)).xyz;
                eye = observer_pos.xyz - (u_model[0] * pos).xyz;
                uv = a_texcoord0.xy;
            }
        """ else """
            $varyings
            uniform sampler2D tex_diffuse;
            uniform vec4 ${fragmentParams.joinToString()};
            void main() {
                vec4 texel = texture2D(tex_diffuse, uv);
                $lighting
                gl_FragColor = vec4(rgb, alpha);
            }
        """
    }

    private fun metalSource(vertex: Boolean): String {
        val prelude = """
            #include <metal_stdlib>
            using namespace metal;
            struct Varyings { float4 position [[position]]; float3 normal; float3 eye; float2 uv; };
        """
        return if (vertex) prelude + """
            struct In {
                float3 a_position [[attribute(0)]];
                float3 a_normal [[attribute(1)]];
                float3 a_texcoord0 [[attribute(2)]];
            };
            struct Uniforms { float4x4 u_model, u_modelViewProj; float4 observer_pos; };
            vertex Varyings xlatMtlMain(In v [[stage_in]], constant Uniforms& _mtl_u [[buffer(0)]]) {
                Varyings out;
                float4 pos = float4(v.a_position, 1.0);
                out.position = _mtl_u.u_modelViewProj * pos;
                out.normal = (_mtl_u.u_model * float4(v.a_normal, 0.0)).xyz;
                out.eye = _mtl_u.observer_pos.xyz - (_mtl_u.u_model * pos).xyz;
                out.uv = v.a_texcoord0.xy;
                return out;
            }
        """ else prelude + """
            struct Uniforms { float4 ${fragmentParams.joinToString()}; };
            fragment float4 xlatMtlMain(Varyings input [[stage_in]], constant Uniforms& _mtl_u [[buffer(0)]],
                    texture2d<float> tex_diffuse [[texture(0)]], sampler smp [[sampler(0)]]) {
                float3 normal = input.normal, eye = input.eye;
                float4 texel = tex_diffuse.sample(smp, input.uv);
                ${fragmentParams.joinToString("\n") { "float4 $it = _mtl_u.$it;" }}
                ${lighting.replace("vec3", "float3")}
                return float4(rgb, alpha);
            }
        """
    }
}
