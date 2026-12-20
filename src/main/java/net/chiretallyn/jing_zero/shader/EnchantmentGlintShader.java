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
                float resNorm = glintRes / 512.0;
                int octaves = (glintRes >= 1536.0) ? 5 : 4;
            
                // Item-resolution-independent virtual UV grid snapped cleanly to glintRes x glintRes
                vec2 rawUv = fract(fragUV);
                vec2 uv = (floor(rawUv * glintRes) + 0.5) / glintRes;
                vec2 centered = uv - 0.5;
                float r = length(centered);
                float theta = atan(centered.y, centered.x);
            
                // Dual counter-rotating storm-vortex cyclone funnels wrapping the surface
                float swirlA = theta * 3.0 + log(r + 0.055) * 7.2 - t * 2.8;
                float swirlB = -theta * 2.0 + log(r + 0.095) * 5.4 + t * 2.05;
                float warp = jzGlintNoise(centered * 4.5 + vec2(t * 0.55, -t * 0.42)) - 0.5;
                vec2 vortexUvA = vec2(cos(swirlA + warp * 1.1), sin(swirlA + warp * 1.1)) * (r * 4.2 + 0.35) + vec2(t * 0.45, -t * 0.34);
                vec2 vortexUvB = vec2(cos(swirlB - warp * 0.9), sin(swirlB - warp * 0.9)) * (r * 3.4 + 0.28) + vec2(-t * 0.38, t * 0.31);
            
                float stormBandA = 0.5 + 0.5 * sin(swirlA + jzGlintNoise(vortexUvA * 2.6) * 3.6);
                float stormBandB = 0.5 + 0.5 * cos(swirlB - jzGlintNoise(vortexUvB * 2.3) * 3.1);
                float eyeFade = smoothstep(0.02, 0.14, r);
                float funnelEnergy = smoothstep(0.28, 0.92, stormBandA * 0.62 + stormBandB * 0.52) * (0.65 + 0.35 * eyeFade);
            
                // Sharpness tightens at higher glint resolution (512x -> 2048x)
                float boltPower = mix(6.5, 11.5, clamp((resNorm - 1.0) / 3.0, 0.0, 1.0));
                float branchPower = boltPower + 2.0;
                float ridgeA = jzRidgedLightning(vortexUvA * (2.6 + resNorm * 0.25) + vec2(0.0, t * 1.9), octaves);
                float ridgeB = jzRidgedLightning(vortexUvB * (3.3 + resNorm * 0.30) - vec2(t * 1.6, 0.0), octaves);
                float arcPrimary = pow(clamp(ridgeA, 0.0, 1.0), boltPower);
                float arcBranch  = pow(clamp(ridgeB, 0.0, 1.0), branchPower) * 0.92;
            
                // High-voltage traveling pulse & crackling resolution-scaled micro-sparks
                float pulse = 0.72 + 0.28 * sin(t * 8.2 + r * 11.0 - theta * 3.0);
                float sparkFreq = 10.0 + resNorm * 4.5;
                float sparkField = pow(jzGlintNoise(vortexUvA * sparkFreq + vec2(t * 5.2, -t * 4.1)), 11.0) * 2.6;
            
                vec3 userHex = max(push.colorModulator.rgb, vec3(0.04));
                float intensity = clamp(push.colorModulator.a, 0.0, 2.5);
            
                // 3-tier ionized plasma spectrum: subtle cyclone mist -> electric filaments -> white-hot lightning core
                vec3 nebulaCol = userHex * 0.26 * funnelEnergy;
                vec3 arcGlow   = userHex * (arcPrimary * 2.4 + arcBranch * 1.8) * pulse;
                vec3 whiteCore = mix(userHex, vec3(1.0, 0.99, 1.0), 0.90)
                               * (pow(clamp(arcPrimary + arcBranch, 0.0, 1.0), 1.8) * 2.8 + sparkField);
            
                vec3 finalRgb = (nebulaCol + arcGlow + whiteCore) * intensity;
                float alpha = clamp((funnelEnergy * 0.24 + (arcPrimary + arcBranch) * 0.95 + sparkField * 0.55) * intensity, 0.0, 0.96);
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
