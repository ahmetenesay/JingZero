package net.chiretallyn.jing_zero.vulkan.shader;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * Pure GLSL to SPIR-V Binary Compiler and Embedded Asset Loader.
 * <p>
 * Supports:
 * <ul>
 *   <li>Compiling GLSL source code dynamically at runtime using the host Vulkan SDK `glslc` executable.</li>
 *   <li>Loading pre-compiled stripped .spv bytecode embedded directly inside the mod JAR resources.</li>
 *   <li>Targeting Vulkan 1.4 / 1.3 SPIR-V bytecodes with optimization flags (-O -g0).</li>
 * </ul>
 */
public final class SpirvCompiler {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Spirv");

    public enum ShaderStage {
        VERTEX("vert"),
        FRAGMENT("frag"),
        COMPUTE("comp"),
        RAYGEN("rgen"),
        CLOSEST_HIT("rchit"),
        ANY_HIT("rahit"),
        MISS("rmiss"),
        MESH("mesh"),
        TASK("task");

        private final String ext;

        ShaderStage(String ext) {
            this.ext = ext;
        }

        public String getExtension() {
            return ext;
        }
    }

    private SpirvCompiler() {}

    /**
     * Compiles raw GLSL source into SPIR-V bytecode using host `glslc`.
     *
     * @param glslSource GLSL shader string.
     * @param stage      Shader stage (vert, frag, comp, rgen, etc.).
     * @param entryPoint Entry point name (typically "main").
     * @return Binary SPIR-V byte array.
     */
    public static byte[] compileGlslToSpirv(String glslSource, ShaderStage stage, String entryPoint) {
        Path tempGlsl = null;
        Path tempSpv = null;
        try {
            tempGlsl = Files.createTempFile("jing_shader_", "." + stage.getExtension());
            tempSpv = Files.createTempFile("jing_shader_", ".spv");

            Files.writeString(tempGlsl, glslSource);

            String glslcCmd = resolveGlslcCommand();
            ProcessBuilder pb = new ProcessBuilder(
                    glslcCmd,
                    "-O",
                    "--target-env=vulkan1.3",
                    tempGlsl.toAbsolutePath().toString(),
                    "-o",
                    tempSpv.toAbsolutePath().toString()
            );

            pb.redirectErrorStream(true);
            Process process = pb.start();

            boolean finished = process.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new IllegalStateException("[SpirvCompiler] glslc compilation timed out!");
            }

            int exitCode = process.exitValue();
            if (exitCode != 0) {
                String error = new String(process.getInputStream().readAllBytes());
                throw new IllegalStateException("[SpirvCompiler] glslc compilation failed with code " + exitCode + ":\n" + error);
            }

            return Files.readAllBytes(tempSpv);
        } catch (Throwable t) {
            LOGGER.error("[SpirvCompiler] Failed compiling GLSL shader stage {}: {}", stage, t.getMessage());
            throw new RuntimeException("SPIR-V compilation failure", t);
        } finally {
            if (tempGlsl != null) try { Files.deleteIfExists(tempGlsl); } catch (Throwable ignored) {}
            if (tempSpv != null) try { Files.deleteIfExists(tempSpv); } catch (Throwable ignored) {}
        }
    }

    /**
     * Loads pre-compiled SPIR-V binary from classpath/JAR resources.
     */
    public static byte[] loadEmbeddedSpirv(String resourcePath) {
        try {
            File devFile = new File("src/main/resources" + resourcePath);
            if (devFile.exists()) {
                return Files.readAllBytes(devFile.toPath());
            }

            try (InputStream in = SpirvCompiler.class.getResourceAsStream(resourcePath)) {
                if (in != null) {
                    return in.readAllBytes();
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[SpirvCompiler] Failed loading embedded SPIR-V at {}: {}", resourcePath, t.getMessage());
        }
        return null;
    }

    private static String resolveGlslcCommand() {
        String sdkEnv = System.getenv("VULKAN_SDK");
        if (sdkEnv != null && !sdkEnv.isBlank()) {
            File glslcExe = new File(sdkEnv, "Bin/glslc.exe");
            if (glslcExe.exists()) {
                return glslcExe.getAbsolutePath();
            }
        }
        File standardSdk = new File("C:/VulkanSDK/1.4.357.0/Bin/glslc.exe");
        if (standardSdk.exists()) {
            return standardSdk.getAbsolutePath();
        }
        return "glslc";
    }
}
