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
                float alphaCutout;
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
            
            // 4-octave ridged multifractal noise for sharp branching lightning filaments
            float jzRidgedLightning(vec2 p) {
                float sum = 0.0;
                float amp = 0.55;
                mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
                for (int i = 0; i < 4; i++) {
                    float n = 1.0 - abs(jzGlintNoise(p) * 2.0 - 1.0);
                    sum += n * n * amp;
                    p = rot * p * 2.15 + vec2(1.7, 9.2);
                    amp *= 0.50;
                }
                return sum;
            }
            
            void main() {
                float t = push.timeSec;
                vec2 uv = fract(fragUV * 1.15);
                vec2 centered = uv - 0.5;
                float r = length(centered);
                float theta = atan(centered.y, centered.x);
            
                // Dual counter-rotating logarithmic storm-vortex funnels wrapping the surface
                float swirlA = theta * 3.0 + log(r + 0.085) * 6.4 - t * 2.6;
                float swirlB = -theta * 2.0 + log(r + 0.140) * 4.8 + t * 1.85;
                vec2 vortexUvA = vec2(cos(swirlA), sin(swirlA)) * (r * 3.8 + 0.45) + vec2(t * 0.42, -t * 0.31);
                vec2 vortexUvB = vec2(cos(swirlB), sin(swirlB)) * (r * 2.9 + 0.35) + vec2(-t * 0.37, t * 0.28);
            
                // Domain-warped storm cloud bands
                float stormSwirl = 0.5 + 0.5 * sin(swirlA + jzGlintNoise(vortexUvA * 2.4) * 3.2);
                float counterBand = 0.5 + 0.5 * cos(swirlB - jzGlintNoise(vortexUvB * 2.1) * 2.8);
                float funnelEnergy = smoothstep(0.18, 0.92, stormSwirl * 0.65 + counterBand * 0.55);
            
                // Razor-sharp branching electric lightning arcs racing along the storm funnel
                float ridgeA = jzRidgedLightning(vortexUvA * 2.2 + vec2(0.0, t * 1.6));
                float ridgeB = jzRidgedLightning(vortexUvB * 2.8 - vec2(t * 1.4, 0.0));
                float arcPrimary = pow(clamp(ridgeA, 0.0, 1.0), 6.5);
                float arcBranch  = pow(clamp(ridgeB, 0.0, 1.0), 8.0) * 0.85;
            
                // High-voltage traveling pulse & crackling micro-sparks
                float pulse = 0.72 + 0.28 * sin(t * 7.5 + r * 9.0 - theta * 2.0);
                float sparkField = pow(jzGlintNoise(vortexUvA * 11.0 + vec2(t * 4.5, -t * 3.8)), 10.0) * 2.4;
            
                vec3 userHex = max(push.colorModulator.rgb, vec3(0.04));
                float intensity = clamp(push.colorModulator.a, 0.0, 2.5);
            
                // 3-tier ionized plasma spectrum: deep vortex nebula -> bright electric tint -> white-hot arc core
                vec3 nebulaCol = userHex * 0.38 * funnelEnergy;
                vec3 arcGlow   = userHex * (arcPrimary * 1.9 + arcBranch * 1.4) * pulse;
                vec3 whiteCore = mix(userHex, vec3(1.0, 0.98, 1.0), 0.86)
                               * (pow(clamp(arcPrimary + arcBranch, 0.0, 1.0), 2.2) * 2.4 + sparkField);
            
                vec3 finalRgb = (nebulaCol + arcGlow + whiteCore) * intensity;
                float alpha = clamp((funnelEnergy * 0.32 + (arcPrimary + arcBranch) * 0.85 + sparkField * 0.5) * intensity, 0.0, 0.95);
                if (alpha < 0.02) {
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
