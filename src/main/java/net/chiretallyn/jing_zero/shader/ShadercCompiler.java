package net.chiretallyn.jing_zero.shader;

import net.chiretallyn.jing_zero.core.annotations.CoreSubsystem;
import net.chiretallyn.shaderc.Shaderc;
import net.chiretallyn.shaderc.annotations.ShaderOptimization;
import net.chiretallyn.shaderc.annotations.SpirvVersion;
import net.chiretallyn.shaderc.annotations.VulkanShader;
import net.chiretallyn.shaderc.exceptions.ShaderCompileException;
import net.chiretallyn.shaderc.callbacks.shaderc_include_resolve_fn;
import net.chiretallyn.shaderc.types.shaderc_include_result;
import net.chiretallyn.shaderc.callbacks.shaderc_include_result_release_fn;
import net.chiretallyn.vulkan.VulkanLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bare-Metal Panama FFM GLSL -> SPIR-V Runtime JIT Compiler backed by {@link Shaderc}.
 * <p>
 * Drives {@code shaderc_shared.dll} / {@code libshaderc.so.1} / {@code libshaderc_shared.1.dylib}
 * across all 6 platforms with classpath {@code #include} resolution (e.g. {@code common.glsl})
 * targeting Vulkan 1.4 / SPIR-V optimization.
 */
@CoreSubsystem("shaderc-jit-compiler")
@VulkanShader(targetEnv = "vulkan1.4")
@SpirvVersion("1.6")
@ShaderOptimization(level = "PERFORMANCE")
public final class ShadercCompiler {

    /** Validates a native {@code shaderc_compilation_result_t} via {@link ShaderCompileException}. */
    public static void checkCompilationResult(MemorySegment result, String shaderName) {
        ShaderCompileException.checkResult(result, shaderName);
    }

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Shaderc");
    private static final Object COMPILER_LOCK = new Object();

    private static volatile MemorySegment compilerHandle = MemorySegment.NULL;
    private static volatile boolean initAttempted = false;

    private static final Map<Long, Arena> ACTIVE_INCLUDE_ARENAS = new ConcurrentHashMap<>();

    private ShadercCompiler() {}

    /**
     * Ensures {@code shaderc_shared} is loaded (via {@link VulkanLoader}) and initializes
     * a native {@code shaderc_compiler_t} handle if available.
     */
    public static boolean isAvailable() {
        return ensureCompiler() != null && !compilerHandle.equals(MemorySegment.NULL);
    }

    private static MemorySegment ensureCompiler() {
        if (initAttempted) {
            return compilerHandle;
        }
        synchronized (COMPILER_LOCK) {
            if (initAttempted) {
                return compilerHandle;
            }
            initAttempted = true;
            try {
                VulkanLoader.ensureLoaded();
                MemorySegment c = Shaderc.shaderc_compiler_initialize();
                if (c != null && !c.equals(MemorySegment.NULL)) {
                    compilerHandle = c;
                    LOGGER.info("[ShadercCompiler] Native libshaderc JIT compiler initialized cleanly (Vulkan 1.4 target).");
                }
            } catch (Throwable t) {
                LOGGER.warn("[ShadercCompiler] libshaderc runtime unavailable ({}); falling back to precompiled .spv.", t.getMessage());
                compilerHandle = MemorySegment.NULL;
            }
            return compilerHandle;
        }
    }

    /**
     * Loads a SPIR-V shader binary from classpath, or JIT-compiles its corresponding Java in-memory GLSL
     * source with active feature macros ({@link JingZeroShaderSources#buildActiveJitMacros()}) via
     * {@link Shaderc} when {@code preferJit} is enabled or when the {@code .spv} file is absent.
     */
    public static byte[] loadOrCompileSpv(String spvResourcePath, boolean preferJit) {
        String glslPath = resolveGlslSourceForSpv(spvResourcePath);
        if (preferJit && glslPath != null) {
            Map<String, String> macros = JingZeroShaderSources.buildActiveJitMacros();
            byte[] jitBytes = compileResourceToSpv(glslPath, inferShaderKind(glslPath), macros);
            if (jitBytes != null && jitBytes.length >= 20) {
                LOGGER.info("[ShadercCompiler] JIT compiled Java GLSL '{}' (macros={}) -> {} bytes SPIR-V.",
                        glslPath, macros, jitBytes.length);
                return jitBytes;
            }
        }

        if (!preferJit && glslPath != null) {
            byte[] syncedSpv = tryRefreshDevWorkspaceSpvIfNewer(spvResourcePath, glslPath);
            if (syncedSpv != null && syncedSpv.length >= 20) {
                return syncedSpv;
            }
        }

        byte[] precompiled = readClasspathBytes(spvResourcePath);
        if (precompiled != null && precompiled.length >= 20) {
            return precompiled;
        }

        if (glslPath != null) {
            Map<String, String> macros = JingZeroShaderSources.buildActiveJitMacros();
            byte[] fallbackJit = compileResourceToSpv(glslPath, inferShaderKind(glslPath), macros);
            if (fallbackJit != null && fallbackJit.length >= 20) {
                LOGGER.info("[ShadercCompiler] Compiled '{}' on demand (no precompiled .spv present).", glslPath);
                return fallbackJit;
            }
        }

        throw new IllegalArgumentException("Neither precompiled SPIR-V nor compilable GLSL found for: " + spvResourcePath);
    }

    private static byte[] tryRefreshDevWorkspaceSpvIfNewer(String spvResourcePath, String glslResourcePath) {
        try {
            String relSpv = spvResourcePath.startsWith("/") ? spvResourcePath.substring(1) : spvResourcePath;
            String relGlsl = glslResourcePath.startsWith("/") ? glslResourcePath.substring(1) : glslResourcePath;
            java.nio.file.Path[] roots = {
                    java.nio.file.Path.of("..", "src", "main", "resources"),
                    java.nio.file.Path.of("src", "main", "resources")
            };
            for (java.nio.file.Path root : roots) {
                java.nio.file.Path glslFile = root.resolve(relGlsl);
                java.nio.file.Path spvFile = root.resolve(relSpv);
                if (!java.nio.file.Files.isRegularFile(glslFile)) continue;
                long glslMtime = java.nio.file.Files.getLastModifiedTime(glslFile).toMillis();
                java.nio.file.Path commonFile = root.resolve("shaders/vulkan/dgpu/hwrt/common.glsl");
                if (java.nio.file.Files.isRegularFile(commonFile)) {
                    glslMtime = Math.max(glslMtime, java.nio.file.Files.getLastModifiedTime(commonFile).toMillis());
                }
                java.nio.file.Path raygenImpl = root.resolve("shaders/vulkan/dgpu/hwrt/primary_raygen_impl.glsl");
                if (java.nio.file.Files.isRegularFile(raygenImpl)) {
                    glslMtime = Math.max(glslMtime, java.nio.file.Files.getLastModifiedTime(raygenImpl).toMillis());
                }
                java.nio.file.Path modulesDir = root.resolve("shaders/vulkan/dgpu/hwrt/modules");
                if (java.nio.file.Files.isDirectory(modulesDir)) {
                    try (var stream = java.nio.file.Files.list(modulesDir)) {
                        for (java.nio.file.Path mod : stream.toList()) {
                            if (mod.toString().endsWith(".glsl") && java.nio.file.Files.isRegularFile(mod)) {
                                glslMtime = Math.max(glslMtime, java.nio.file.Files.getLastModifiedTime(mod).toMillis());
                            }
                        }
                    }
                }
                java.nio.file.Path igpuDir = root.resolve("shaders/vulkan/igpu");
                if (java.nio.file.Files.isDirectory(igpuDir)) {
                    try (var stream = java.nio.file.Files.list(igpuDir)) {
                        for (java.nio.file.Path inc : stream.toList()) {
                            if (inc.toString().endsWith(".glsl") && java.nio.file.Files.isRegularFile(inc)) {
                                glslMtime = Math.max(glslMtime, java.nio.file.Files.getLastModifiedTime(inc).toMillis());
                            }
                        }
                    }
                }
                long spvMtime = java.nio.file.Files.isRegularFile(spvFile)
                        ? java.nio.file.Files.getLastModifiedTime(spvFile).toMillis()
                        : 0L;
                if (glslMtime > spvMtime) {
                    byte[] freshSpv = compileResourceToSpv(glslResourcePath, inferShaderKind(glslResourcePath), null);
                    if (freshSpv != null && freshSpv.length >= 20) {
                        if (spvFile.getParent() != null) {
                            java.nio.file.Files.createDirectories(spvFile.getParent());
                        }
                        java.nio.file.Files.write(spvFile, freshSpv);
                        LOGGER.info("[ShadercCompiler] Refreshed precompiled '{}' from updated GLSL '{}' ({} bytes).",
                                spvFile.getFileName(), glslFile.getFileName(), freshSpv.length);
                        return freshSpv;
                    }
                }
                break;
            }
        } catch (Throwable t) {
            LOGGER.warn("[ShadercCompiler] Dev workspace SPV refresh skipped for {}: {}", spvResourcePath, t.getMessage());
        }
        return null;
    }

    /**
     * Reads a resource from dev workspace directories when the runtime classpath hasn't synced yet.
     */
    public static byte[] readDevWorkspaceFileBytes(String resourcePath) {
        if (resourcePath == null || resourcePath.isEmpty()) return null;
        String rel = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
        java.nio.file.Path[] roots = {
                java.nio.file.Path.of("..", "src", "main", "resources"),
                java.nio.file.Path.of("src", "main", "resources"),
                java.nio.file.Path.of("..", "build", "resources", "main"),
                java.nio.file.Path.of("build", "resources", "main")
        };
        for (java.nio.file.Path root : roots) {
            try {
                java.nio.file.Path p = root.resolve(rel);
                if (java.nio.file.Files.isRegularFile(p)) {
                    byte[] data = java.nio.file.Files.readAllBytes(p);
                    if (data.length > 0) {
                        return data;
                    }
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    /**
     * Compiles a Java in-memory / classpath GLSL source into SPIR-V bytecode with preprocessor macros.
     */
    public static byte[] compileResourceToSpv(String glslResourcePath, int shaderKind, Map<String, String> macros) {
        String srcText = JingZeroShaderSources.getJavaGlslSource(glslResourcePath);
        if (srcText == null || srcText.isEmpty()) {
            byte[] srcBytes = readClasspathBytes(glslResourcePath);
            if (srcBytes == null || srcBytes.length == 0) {
                return null;
            }
            srcText = new String(srcBytes, StandardCharsets.UTF_8);
        }
        return compileGlslToSpv(glslResourcePath, srcText, shaderKind, macros);
    }

    /**
     * Compiles in-memory GLSL source text into SPIR-V bytecode targeting Vulkan 1.4.
     */
    public static byte[] compileGlslToSpv(String sourceName, String glslSource, int shaderKind, Map<String, String> macros) {
        if (glslSource == null || glslSource.isEmpty()) {
            return null;
        }
        MemorySegment compiler = ensureCompiler();
        if (compiler == null || compiler.equals(MemorySegment.NULL)) {
            return null;
        }

        byte[] sourceBytes = glslSource.getBytes(StandardCharsets.UTF_8);
        synchronized (COMPILER_LOCK) {
            MemorySegment options = MemorySegment.NULL;
            MemorySegment result = MemorySegment.NULL;
            try (Arena callArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                options = Shaderc.shaderc_compile_options_initialize();
                if (options == null || options.equals(MemorySegment.NULL)) {
                    return null;
                }

                Shaderc.shaderc_compile_options_set_target_env(
                        options,
                        Shaderc.shaderc_target_env_vulkan(),
                        Shaderc.shaderc_env_version_vulkan_1_4()
                );
                Shaderc.shaderc_compile_options_set_optimization_level(
                        options,
                        Shaderc.shaderc_optimization_level_performance()
                );

                if (macros != null && !macros.isEmpty()) {
                    for (Map.Entry<String, String> e : macros.entrySet()) {
                        String key = e.getKey();
                        if (key == null || key.isEmpty()) continue;
                        byte[] kBytes = key.getBytes(StandardCharsets.UTF_8);
                        MemorySegment kSeg = callArena.allocateFrom(key, StandardCharsets.UTF_8);
                        String val = e.getValue();
                        if (val != null) {
                            byte[] vBytes = val.getBytes(StandardCharsets.UTF_8);
                            MemorySegment vSeg = callArena.allocateFrom(val, StandardCharsets.UTF_8);
                            Shaderc.shaderc_compile_options_add_macro_definition(
                                    options, kSeg, kBytes.length, vSeg, vBytes.length);
                        } else {
                            Shaderc.shaderc_compile_options_add_macro_definition(
                                    options, kSeg, kBytes.length, MemorySegment.NULL, 0L);
                        }
                    }
                }

                MemorySegment resolverStub = shaderc_include_resolve_fn.allocate(
                        ShadercCompiler::resolveIncludeCallback, callArena);
                MemorySegment releaserStub = shaderc_include_result_release_fn.allocate(
                        ShadercCompiler::releaseIncludeCallback, callArena);
                Shaderc.shaderc_compile_options_set_include_callbacks(
                        options, resolverStub, releaserStub, MemorySegment.NULL);

                MemorySegment srcSeg = callArena.allocate(Math.max(1, sourceBytes.length));
                MemorySegment.copy(MemorySegment.ofArray(sourceBytes), 0L, srcSeg, 0L, sourceBytes.length);
                MemorySegment fileSeg = callArena.allocateFrom(sourceName != null ? sourceName : "shader.glsl", StandardCharsets.UTF_8);
                MemorySegment entrySeg = callArena.allocateFrom("main", StandardCharsets.UTF_8);

                result = Shaderc.shaderc_compile_into_spv(
                        compiler, srcSeg, sourceBytes.length, shaderKind, fileSeg, entrySeg, options);
                if (result == null || result.equals(MemorySegment.NULL)) {
                    LOGGER.error("[ShadercCompiler] shaderc_compile_into_spv returned NULL for {}", sourceName);
                    return null;
                }

                int status = Shaderc.shaderc_result_get_compilation_status(result);
                if (status != Shaderc.shaderc_compilation_status_success()) {
                    MemorySegment errPtr = Shaderc.shaderc_result_get_error_message(result);
                    String errMsg = (errPtr != null && !errPtr.equals(MemorySegment.NULL))
                            ? errPtr.reinterpret(4096).getString(0)
                            : ("status=" + status);
                    LOGGER.error("[ShadercCompiler] Compilation failed for {}:\n{}", sourceName, errMsg);
                    return null;
                }

                long len = Shaderc.shaderc_result_get_length(result);
                MemorySegment spvPtr = Shaderc.shaderc_result_get_bytes(result);
                if (len <= 0L || spvPtr == null || spvPtr.equals(MemorySegment.NULL)) {
                    LOGGER.error("[ShadercCompiler] Empty SPIR-V output for {}", sourceName);
                    return null;
                }

                byte[] out = new byte[(int) len];
                MemorySegment.copy(spvPtr.reinterpret(len), 0L, MemorySegment.ofArray(out), 0L, len);
                return out;
            } catch (Throwable t) {
                LOGGER.error("[ShadercCompiler] Unexpected JIT compile error for {}: {}", sourceName, t.getMessage());
                return null;
            } finally {
                if (result != null && !result.equals(MemorySegment.NULL)) {
                    try { Shaderc.shaderc_result_release(result); } catch (Throwable ignored) {}
                }
                if (options != null && !options.equals(MemorySegment.NULL)) {
                    try { Shaderc.shaderc_compile_options_release(options); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private static MemorySegment resolveIncludeCallback(
            MemorySegment userData,
            MemorySegment requestedSource,
            int type,
            MemorySegment requestingSource,
            long includeDepth) {
        String req = (requestedSource != null && !requestedSource.equals(MemorySegment.NULL))
                ? requestedSource.reinterpret(1024).getString(0) : "";
        String parent = (requestingSource != null && !requestingSource.equals(MemorySegment.NULL))
                ? requestingSource.reinterpret(1024).getString(0) : "";

        String resolved = resolveIncludePath(parent, req);
        String javaInclude = JingZeroShaderSources.getJavaGlslSource(resolved);
        byte[] contentBytes = (javaInclude != null) ? javaInclude.getBytes(StandardCharsets.UTF_8) : readClasspathBytes(resolved);
        if (contentBytes == null) {
            contentBytes = readDevWorkspaceFileBytes(resolved);
        }
        if (contentBytes == null && !req.startsWith("/")) {
            String fallback = "/shaders/vulkan/dgpu/hwrt/" + req;
            String javaFallback = JingZeroShaderSources.getJavaGlslSource(fallback);
            contentBytes = (javaFallback != null) ? javaFallback.getBytes(StandardCharsets.UTF_8) : readClasspathBytes(fallback);
            if (contentBytes == null) {
                contentBytes = readDevWorkspaceFileBytes(fallback);
            }
            if (contentBytes != null) {
                resolved = fallback;
            }
        }

        Arena incArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined();
        MemorySegment res = shaderc_include_result.allocate(incArena);
        shaderc_include_result.user_data(res, MemorySegment.NULL);

        if (contentBytes != null) {
            byte[] nameBytes = resolved.getBytes(StandardCharsets.UTF_8);
            MemorySegment nameSeg = incArena.allocateFrom(resolved, StandardCharsets.UTF_8);
            MemorySegment contentSeg = incArena.allocate(Math.max(1, contentBytes.length));
            if (contentBytes.length > 0) {
                MemorySegment.copy(MemorySegment.ofArray(contentBytes), 0L, contentSeg, 0L, contentBytes.length);
            }
            shaderc_include_result.source_name(res, nameSeg);
            shaderc_include_result.source_name_length(res, nameBytes.length);
            shaderc_include_result.content(res, contentSeg);
            shaderc_include_result.content_length(res, contentBytes.length);
        } else {
            String err = "Classpath shader include not found: " + resolved;
            byte[] errBytes = err.getBytes(StandardCharsets.UTF_8);
            shaderc_include_result.source_name(res, incArena.allocateFrom("", StandardCharsets.UTF_8));
            shaderc_include_result.source_name_length(res, 0L);
            shaderc_include_result.content(res, incArena.allocateFrom(err, StandardCharsets.UTF_8));
            shaderc_include_result.content_length(res, errBytes.length);
        }

        ACTIVE_INCLUDE_ARENAS.put(res.address(), incArena);
        return res;
    }

    private static void releaseIncludeCallback(MemorySegment userData, MemorySegment includeResult) {
        if (includeResult != null && !includeResult.equals(MemorySegment.NULL)) {
            Arena a = ACTIVE_INCLUDE_ARENAS.remove(includeResult.address());
            if (a != null) {
                a.close();
            }
        }
    }

    private static String resolveIncludePath(String parentPath, String requested) {
        if (requested.startsWith("/")) {
            return normalizePath(requested);
        }
        String baseDir = "/";
        if (parentPath != null) {
            int slash = parentPath.lastIndexOf('/');
            if (slash >= 0) {
                baseDir = parentPath.substring(0, slash + 1);
            }
        }
        return normalizePath(baseDir + requested);
    }

    private static String normalizePath(String path) {
        List<String> parts = new ArrayList<>();
        for (String seg : path.replace('\\', '/').split("/")) {
            if (seg.isEmpty() || ".".equals(seg)) continue;
            if ("..".equals(seg)) {
                if (!parts.isEmpty()) parts.remove(parts.size() - 1);
            } else {
                parts.add(seg);
            }
        }
        return "/" + String.join("/", parts);
    }

    private static String resolveGlslSourceForSpv(String spvPath) {
        if (spvPath == null) return null;
        if (!spvPath.endsWith(".spv")) return spvPath;
        String base = spvPath.substring(0, spvPath.length() - 4);
        List<String> baseCandidates = new ArrayList<>(3);
        baseCandidates.add(base);
        String[] subDirs = {
                "dgpu/hwrt/",
                "dgpu/hwrt/ser/",
                "dgpu/hwrt/fluid/",
                "dgpu/hwrt/post/",
                "dgpu/swpt/",
                "dgpu/raster/",
                "dgpu/raster/meshlet/",
                "dgpu/raster/meshlet_gbuf/",
                "dgpu/raster/meshlet_shadow/",
                "dgpu/raster/hiz/",
                "dgpu/raster/terrain/",
                "dgpu/raster/video/",
                "igpu/"
        };
        if (base.contains("/shaders/vulkan/compiled/")) {
            for (String sub : subDirs) {
                baseCandidates.add(base.replace("/shaders/vulkan/compiled/", "/shaders/vulkan/" + sub));
            }
        } else if (base.startsWith("shaders/vulkan/compiled/")) {
            String tail = base.substring("shaders/vulkan/compiled/".length());
            for (String sub : subDirs) {
                baseCandidates.add("shaders/vulkan/" + sub + tail);
            }
        }
        String[] exts = {".rgen", ".rmiss", ".rchit", ".rahit", ".task", ".mesh", ".comp", ".vert", ".frag", ".glsl"};
        for (String baseCand : baseCandidates) {
            for (String ext : exts) {
                String candidate = baseCand + ext;
                try (InputStream in = ShadercCompiler.class.getResourceAsStream(candidate)) {
                    if (in != null) {
                        return candidate;
                    }
                } catch (Exception ignored) {
                }
                if (readDevWorkspaceFileBytes(candidate) != null) {
                    return candidate;
                }
            }
        }
        return null;
    }

    public static int inferShaderKind(String resourcePath) {
        String p = resourcePath.toLowerCase(Locale.ROOT);
        if (p.endsWith(".rgen")) return Shaderc.shaderc_raygen_shader();
        if (p.endsWith(".rmiss")) return Shaderc.shaderc_miss_shader();
        if (p.endsWith(".rchit")) return Shaderc.shaderc_closesthit_shader();
        if (p.endsWith(".rahit")) return Shaderc.shaderc_anyhit_shader();
        if (p.endsWith(".task")) return Shaderc.shaderc_task_shader();
        if (p.endsWith(".mesh")) return Shaderc.shaderc_mesh_shader();
        if (p.endsWith(".comp")) return Shaderc.shaderc_compute_shader();
        if (p.endsWith(".vert") || p.contains("vert")) return Shaderc.shaderc_vertex_shader();
        if (p.endsWith(".frag") || p.contains("frag")) return Shaderc.shaderc_fragment_shader();
        return Shaderc.shaderc_glsl_infer_from_source();
    }

    private static byte[] readClasspathBytes(String resourcePath) {
        if (resourcePath == null || resourcePath.isEmpty()) return null;
        try (InputStream in = ShadercCompiler.class.getResourceAsStream(resourcePath)) {
            if (in != null) {
                return in.readAllBytes();
            }
        } catch (Exception ignored) {}
        String noLeadingSlash = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
        ClassLoader tccl = Thread.currentThread().getContextClassLoader();
        if (tccl != null) {
            try (InputStream in = tccl.getResourceAsStream(noLeadingSlash)) {
                if (in != null) {
                    return in.readAllBytes();
                }
            } catch (Exception ignored) {}
        }
        return readDevWorkspaceFileBytes(resourcePath);
    }

    public static void shutdown() {
        synchronized (COMPILER_LOCK) {
            if (compilerHandle != null && !compilerHandle.equals(MemorySegment.NULL)) {
                try {
                    Shaderc.shaderc_compiler_release(compilerHandle);
                } catch (Throwable ignored) {}
                compilerHandle = MemorySegment.NULL;
            }
            initAttempted = false;
        }
    }
}
