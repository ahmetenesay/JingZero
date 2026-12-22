package net.chiretallyn.jing_zero.shader;

/**
 * <h1>EnchantmentGlintShader</h1>
 * Pure Java-string Vulkan 1.4 GLSL procedural shader replacing Minecraft's scrolling PNG
 * enchantment glint with a <b>counter-rotating storm-vortex cyclone &amp; crackling electric plasma arc</b>
 * surface aura whose hue and intensity are live-configurable from Video Settings via Hex color.
 */
public final class EnchantmentGlintShader {

    public static final String GLINT_VIRTUAL_PATH = "/shaders/vulkan/main/enchantment_glint.frag";

    /**
     * Standalone Vulkan 450 fragment shader string compiled on-demand via {@link ShadercCompiler}
     * (and mirrored as {@code push.shaderMode == 6} in {@code basic_ui_frag.glsl} for zero-pipeline-switch
     * VulkanDrawBridge batching).
     */
    public static final String ENCHANT_GLINT_FRAG_GLSL = """
            #version 450
            
            layout(location = 0) in vec4 fragColor;
            layout(location = 1) in vec2 fragUV;
            
            layout(push_constant) uniform PushConstants {
                mat4 mvp;
                vec4 colorModulator; // rgb = user Hex glint color (linear/sRGB), a = intensity (0.0..2.0)
                int hasTexture;
                int shaderMode;      // 6 = Storm-Vortex Electric Enchantment Glint
                float timeSec;
                float alphaCutout;   // target virtual glint resolution (512.0 .. 2048.0), independent of item texture size
            } push;
            
            layout(location = 0) out vec4 outColor;
            
            float jzGlintHash21(vec2 p) {
                p = fract(p * vec2(234.34, 435.345));
                p += dot(p, p + 34.23);
                return fract(p.x * p.y);
            }
            
            float jzGlintNoise(vec2 p) {
                vec2 i = floor(p);
                vec2 f = fract(p);
                vec2 u = f * f * (3.0 - 2.0 * f);
                float a = jzGlintHash21(i);
                float b = jzGlintHash21(i + vec2(1.0, 0.0));
                float c = jzGlintHash21(i + vec2(0.0, 1.0));
                float d = jzGlintHash21(i + vec2(1.0, 1.0));
                return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
            }
            
            // 5-octave ridged multifractal noise for sharp branching lightning filaments
            float jzRidgedLightning(vec2 p, int octaves) {
                float sum = 0.0;
                float amp = 0.56;
                float norm = 0.0;
                mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
                for (int i = 0; i < 5; i++) {
                    if (i >= octaves) break;
                    float n = 1.0 - abs(jzGlintNoise(p) * 2.0 - 1.0);
                    n = n * n;
                    sum += n * amp;
                    norm += amp;
                    p = rot * p * 2.18 + vec2(1.73, 9.21);
                    amp *= 0.52;
                }
                return sum / max(norm, 1e-4);
            }
            
            void main() {
                float t = push.timeSec;
                float glintRes = (push.alphaCutout >= 256.0) ? clamp(push.alphaCutout, 512.0, 2048.0) : 1024.0;
                float resNorm = clamp(glintRes / 512.0, 1.0, 4.0);
                int octaves = (glintRes >= 1536.0) ? 5 : 4;
            
                vec2 uvGrad = max(abs(dFdx(fragUV)), abs(dFdy(fragUV)));
                float maxGrad = max(uvGrad.x, uvGrad.y);
                vec2 rawUv = (maxGrad > 1e-5 && maxGrad < 0.0028)
                        ? fract(gl_FragCoord.xy * 0.022 + fragUV * 48.0)
                        : fract(fragUV);
                vec2 centered = rawUv - 0.5;
                float r = length(centered);
                float theta = atan(centered.y, centered.x);
            
                float w1 = sin(centered.x * 6.283 + t * 1.45) * cos(centered.y * 6.283 - t * 1.15) * 0.42;
                float swirlA = theta * 3.0 + r * 11.5 - t * 3.4 + w1;
                float swirlB = -theta * 2.0 + r * 8.5 + t * 2.35 - w1 * 0.85;
            
                float nSw = jzGlintNoise(centered * 4.5 + vec2(t * 0.6, -t * 0.4));
                float armA = smoothstep(0.18, 0.94, 0.5 + 0.5 * sin(swirlA + nSw * 2.4));
                float armB = smoothstep(0.22, 0.92, 0.5 + 0.5 * cos(swirlB - nSw * 2.1));
                float cycloneAura = clamp(armA * 0.65 + armB * 0.45, 0.0, 1.0);
            
                vec2 vortexUvA = vec2(cos(swirlA), sin(swirlA)) * (r * 3.2 + 0.45) + centered * 3.6 + vec2(0.0, t * 0.95);
                vec2 vortexUvB = vec2(cos(swirlB), sin(swirlB)) * (r * 2.7 + 0.38) - centered * 3.0 - vec2(t * 0.78, 0.0);
                float ridgeA = jzRidgedLightning(vortexUvA * (1.25 + resNorm * 0.12), octaves);
                float ridgeB = jzRidgedLightning(vortexUvB * (1.55 + resNorm * 0.15) + vec2(4.2, -3.1), octaves);
                float arcA = smoothstep(0.54, 0.93, ridgeA);
                float arcB = smoothstep(0.58, 0.94, ridgeB) * 0.88;
                float haloA = pow(clamp(ridgeA, 0.0, 1.0), 2.4);
                float pulse = 0.78 + 0.22 * sin(t * 6.5 + r * 9.0 - theta * 2.0);
            
                vec3 userHex = max(push.colorModulator.rgb, vec3(0.04));
                float intensity = clamp(push.colorModulator.a, 0.0, 2.5);
                vec3 plasmaBody = userHex * (cycloneAura * 0.85 + haloA * 1.45 + (arcA + arcB) * 2.20) * pulse;
                vec3 arcCore = mix(userHex, vec3(1.0, 0.99, 1.0), 0.45) * pow(clamp(max(arcA, arcB), 0.0, 1.0), 2.4) * 1.55;
            
                vec3 finalRgb = (plasmaBody + arcCore) * intensity;
                float alpha = clamp((cycloneAura * 0.26 + max(arcA, arcB) * 0.85) * intensity, 0.0, 0.94);
                if (alpha < 0.015) {
                    discard;
                }
                outColor = vec4(finalRgb, alpha);
            }
            """;

    private static volatile byte[] cachedGlintSpv = null;

    private EnchantmentGlintShader() {
    }

    /**
     * Compiles {@link #ENCHANT_GLINT_FRAG_GLSL} from Java string into SPIR-V via {@link ShadercCompiler}.
     */
    public static synchronized byte[] getOrCompileGlintSpv() {
        if (cachedGlintSpv != null && cachedGlintSpv.length >= 20) {
            return cachedGlintSpv;
        }
        byte[] spv = ShadercCompiler.compileGlslToSpv(
                "enchantment_glint.frag",
                ENCHANT_GLINT_FRAG_GLSL,
                net.chiretallyn.shaderc.Shaderc.shaderc_fragment_shader(),
                JingZeroShaderSources.buildActiveJitMacros()
        );
        if (spv != null && spv.length >= 20) {
            cachedGlintSpv = spv;
        }
        return cachedGlintSpv;
    }
}
