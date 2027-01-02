package net.chiretallyn.jing_zero.shader;

import net.chiretallyn.jing_zero.terrain.DIBSS_Culler;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-Memory Java GLSL Shader Source Registry & Compile-Time JIT Macro Specializer.
 * <p>
 * When {@link JZVideoConfig#shaderCompileType} is set to {@code 0} (SPV), the engine loads
 * precompiled {@code .spv} binaries directly. When set to {@code 1} (JIT), {@link ShadercCompiler}
 * compiles in-memory Java GLSL strings (including {@link DIBSS_Culler#DIBSS_COMPUTE_SHADER_GLSL},
 * 3D HWRT shaders, and UI composite shaders) with compile-time {@code #define} macros for
 * AF (Anisotropic Filtering), SS (RGSS Super-Sampling), AA (TAA / FXAA / Futuristic Multi-Complex AA (FMCAA)), POM, and DIBSS.
 */
public final class JingZeroShaderSources {

    public static final String DIBSS_COMPUTE_VIRTUAL_PATH = "/shaders/vulkan/main/dibss_cull.comp";

    public static final String BASIC_UI_VERT_GLSL = """
            #version 450

            layout(location = 0) in vec3 inPosition;
            layout(location = 1) in vec4 inColor;
            layout(location = 2) in vec2 inUV;

            layout(push_constant) uniform PushConstants {
                mat4 mvp;
                vec4 colorModulator;
                int hasTexture;
                int shaderMode;
                float timeSec;
                float alphaCutout;
            } push;

            layout(location = 0) out vec4 fragColor;
            layout(location = 1) out vec2 fragUV;

            void main() {
                gl_Position = push.mvp * vec4(inPosition, 1.0);
                fragColor = inColor * push.colorModulator;
                fragUV = inUV;
            }
            """;

    private static final Map<String, String> IN_MEMORY_GLSL_CACHE = new ConcurrentHashMap<>();

    static {
        IN_MEMORY_GLSL_CACHE.put(DIBSS_COMPUTE_VIRTUAL_PATH, DIBSS_Culler.DIBSS_COMPUTE_SHADER_GLSL);
        IN_MEMORY_GLSL_CACHE.put(EnchantmentGlintShader.GLINT_VIRTUAL_PATH, EnchantmentGlintShader.ENCHANT_GLINT_FRAG_GLSL);
        IN_MEMORY_GLSL_CACHE.put("/shaders/vulkan/dgpu/raster/basic_ui_vert.glsl", BASIC_UI_VERT_GLSL);
        IN_MEMORY_GLSL_CACHE.put("/shaders/vulkan/main/basic_ui_vert.glsl", BASIC_UI_VERT_GLSL);
    }

    private JingZeroShaderSources() {}

    /**
     * Resolves an in-memory Java GLSL source string for JIT compilation, caching external
     * GLSL shader files into Java heap string constants on first access while keeping external
     * files intact on disk/resources.
     */
    public static String getJavaGlslSource(String glslResourcePath) {
        if (glslResourcePath == null || glslResourcePath.isEmpty()) {
            return null;
        }
        String normalized = glslResourcePath.startsWith("/") ? glslResourcePath : "/" + glslResourcePath;
        String cached = IN_MEMORY_GLSL_CACHE.get(normalized);
        if (cached != null) {
            return cached;
        }
        try (InputStream in = JingZeroShaderSources.class.getResourceAsStream(normalized)) {
            if (in != null) {
                String loaded = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                IN_MEMORY_GLSL_CACHE.put(normalized, loaded);
                return loaded;
            }
        } catch (Throwable ignored) {}
        byte[] devBytes = ShadercCompiler.readDevWorkspaceFileBytes(normalized);
        if (devBytes != null && devBytes.length > 0) {
            String loaded = new String(devBytes, StandardCharsets.UTF_8);
            IN_MEMORY_GLSL_CACHE.put(normalized, loaded);
            return loaded;
        }
        return null;
    }

    /**
     * Builds the active compile-time preprocessor macro map from {@link JZVideoConfig}
     * for {@link ShadercCompiler} JIT specialization (AF / SS / AA / POM / DIBSS).
     */
    public static Map<String, String> buildActiveJitMacros() {
        JZVideoConfig cfg = JZVideoConfig.getInstance();
        Map<String, String> macros = new LinkedHashMap<>();

        boolean afEnabled = cfg.anisotropyIndex > 0;
        int anisoTaps = cfg.getAnisotropyMultiplier();
        boolean taaEnabled = (cfg.aaMode == 1 || cfg.aaMode == 3 || cfg.aaMode == 4);
        boolean fxaaEnabled = (cfg.aaMode == 2 || cfg.aaMode == 3);
        boolean fmcaaEnabled = (cfg.aaMode == 4);
        boolean postAaEnabled = (cfg.aaMode >= 2);
        int rgssMode = Math.max(0, Math.min(2, cfg.rgssMode));
        boolean pomEnabled = cfg.pomEnabled;
        boolean dibssVolumetric = cfg.fogMultiplier > 0.001f;

        macros.put("JZ_JIT_COMPILED", "1");
        macros.put("JZ_ENABLE_AF", afEnabled ? "1" : "0");
        macros.put("JZ_AF_ANISO_TAPS", Integer.toString(anisoTaps));
        macros.put("JZ_ENABLE_TAA", taaEnabled ? "1" : "0");
        macros.put("JZ_ENABLE_FXAA", fxaaEnabled ? "1" : "0");
        macros.put("JZ_ENABLE_FMCAA", fmcaaEnabled ? "1" : "0");
        macros.put("JZ_ENABLE_POST_AA", postAaEnabled ? "1" : "0");
        macros.put("JZ_RGSS_MODE", Integer.toString(rgssMode));
        macros.put("JZ_ENABLE_POM", pomEnabled ? "1" : "0");
        macros.put("JZ_ENABLE_DIBSS_ALPHA_CUTOUT", "1");
        macros.put("JZ_ENABLE_DIBSS_VOLUMETRIC", dibssVolumetric ? "1" : "0");
        return macros;
    }

    /**
     * Compact signature string for change detection when deciding whether JIT shaders need
     * recompilation after Video Settings changes.
     */
    public static String getActiveMacroSignature() {
        return buildActiveJitMacros().toString();
    }
}
