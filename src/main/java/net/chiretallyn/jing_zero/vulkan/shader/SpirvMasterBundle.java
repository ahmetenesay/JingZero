package net.chiretallyn.jing_zero.vulkan.shader;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Unified Multi-Stage SPIR-V Bundle and Linker Manager.
 * <p>
 * Manages the single monolithic `jing_master.spv` module that contains all
 * Vulkan execution models (Vertex, Fragment, Compute, Mesh, Ray Tracing, etc.)
 * in one unified SPIR-V binary with multiple OpEntryPoint entries.
 */
public final class SpirvMasterBundle {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-SpirvBundle");
    private static final String MASTER_SPV_RESOURCE = "/shaders/vulkan/unified/jing_master.spv";
    private static final String UNIFIED_GLSL_RESOURCE = "/shaders/vulkan/unified/jing_master.glsl";
    private static final String WORLD_MASTER_SPV_RESOURCE = "/shaders/vulkan/world/jing_world_master.spv";
    private static final String ASSETS_UBER_SPV_RESOURCE = "/assets/jing_zero/shaders/jing_uber.spv";

    private static byte[] cachedMasterSpirv = null;
    private static byte[] cachedWorldMasterSpirv = null;
    private static byte[] cachedUberSpirv = null;

    private SpirvMasterBundle() {}

    /**
     * Loads the world enhancement master monolithic SPIR-V bundle.
     */
    public static synchronized byte[] getWorldMasterSpirv() {
        if (cachedWorldMasterSpirv != null) {
            return cachedWorldMasterSpirv;
        }

        File devFile = new File("src/main/resources" + WORLD_MASTER_SPV_RESOURCE);
        if (devFile.exists()) {
            try {
                cachedWorldMasterSpirv = Files.readAllBytes(devFile.toPath());
                LOGGER.info("[SpirvMasterBundle] Loaded world master SPIR-V bundle from workspace: {} bytes", cachedWorldMasterSpirv.length);
                return cachedWorldMasterSpirv;
            } catch (Throwable t) {
                LOGGER.error("[SpirvMasterBundle] Failed reading workspace world master SPV: {}", t.getMessage());
            }
        }

        try (InputStream in = SpirvMasterBundle.class.getResourceAsStream(WORLD_MASTER_SPV_RESOURCE)) {
            if (in != null) {
                cachedWorldMasterSpirv = in.readAllBytes();
                LOGGER.info("[SpirvMasterBundle] Loaded embedded world master SPIR-V bundle from JAR: {} bytes", cachedWorldMasterSpirv.length);
                return cachedWorldMasterSpirv;
            }
        } catch (Throwable t) {
            LOGGER.error("[SpirvMasterBundle] Failed loading embedded world master SPV: {}", t.getMessage());
        }

        LOGGER.warn("[SpirvMasterBundle] World master SPIR-V bundle not found at {}", WORLD_MASTER_SPV_RESOURCE);
        return null;
    }

    /**
     * Loads the monolithic über SPIR-V binary produced by Gradle automation
     * under `resources/assets/jing_zero/shaders/jing_uber.spv`.
     */
    public static synchronized byte[] getUberSpirv() {
        if (cachedUberSpirv != null) {
            return cachedUberSpirv;
        }

        File devFile = new File("src/main/resources" + ASSETS_UBER_SPV_RESOURCE);
        if (devFile.exists()) {
            try {
                cachedUberSpirv = Files.readAllBytes(devFile.toPath());
                LOGGER.info("[SpirvMasterBundle] Loaded über SPIR-V from workspace assets: {} bytes", cachedUberSpirv.length);
                return cachedUberSpirv;
            } catch (Throwable t) {
                LOGGER.error("[SpirvMasterBundle] Failed reading workspace über SPV: {}", t.getMessage());
            }
        }

        try (InputStream in = SpirvMasterBundle.class.getResourceAsStream(ASSETS_UBER_SPV_RESOURCE)) {
            if (in != null) {
                cachedUberSpirv = in.readAllBytes();
                LOGGER.info("[SpirvMasterBundle] Loaded embedded über SPIR-V from JAR assets: {} bytes", cachedUberSpirv.length);
                return cachedUberSpirv;
            }
        } catch (Throwable t) {
            LOGGER.error("[SpirvMasterBundle] Failed loading embedded über SPV: {}", t.getMessage());
        }

        // Fallback to getMasterSpirv
        return getMasterSpirv();
    }

    /**
     * Loads the master monolithic SPIR-V bundle containing all linked stages.
     */
    public static synchronized byte[] getMasterSpirv() {
        if (cachedMasterSpirv != null) {
            return cachedMasterSpirv;
        }

        // 1. Check development directory
        File devFile = new File("src/main/resources" + MASTER_SPV_RESOURCE);
        if (devFile.exists()) {
            try {
                cachedMasterSpirv = Files.readAllBytes(devFile.toPath());
                LOGGER.info("[SpirvMasterBundle] Loaded master SPIR-V bundle from workspace: {} bytes", cachedMasterSpirv.length);
                return cachedMasterSpirv;
            } catch (Throwable t) {
                LOGGER.error("[SpirvMasterBundle] Failed reading workspace master SPV: {}", t.getMessage());
            }
        }

        // 2. Check JAR resources
        try (InputStream in = SpirvMasterBundle.class.getResourceAsStream(MASTER_SPV_RESOURCE)) {
            if (in != null) {
                cachedMasterSpirv = in.readAllBytes();
                LOGGER.info("[SpirvMasterBundle] Loaded embedded master SPIR-V bundle from JAR: {} bytes", cachedMasterSpirv.length);
                return cachedMasterSpirv;
            }
        } catch (Throwable t) {
            LOGGER.error("[SpirvMasterBundle] Failed loading embedded master SPV: {}", t.getMessage());
        }

        LOGGER.warn("[SpirvMasterBundle] Master SPIR-V bundle not found at {}", MASTER_SPV_RESOURCE);
        return null;
    }

    private static final String ARSENAL_SPV_RESOURCE_DIR = "/shaders/vulkan/arsenal/";

    /**
     * Loads the compiled SPIR-V binary for a given Arsenal shader file (e.g. "01_filtering_convolution.comp.spv").
     */
    public static byte[] getArsenalShaderSpirv(String shaderFileName) {
        if (!shaderFileName.endsWith(".spv")) {
            shaderFileName += ".spv";
        }
        String path = ARSENAL_SPV_RESOURCE_DIR + shaderFileName;
        File devFile = new File("src/main/resources" + path);
        if (devFile.exists()) {
            try {
                return Files.readAllBytes(devFile.toPath());
            } catch (Throwable t) {
                LOGGER.error("[SpirvMasterBundle] Failed reading workspace arsenal SPV {}: {}", shaderFileName, t.getMessage());
            }
        }
        try (InputStream in = SpirvMasterBundle.class.getResourceAsStream(path)) {
            if (in != null) {
                return in.readAllBytes();
            }
        } catch (Throwable t) {
            LOGGER.error("[SpirvMasterBundle] Failed reading embedded arsenal SPV {}: {}", shaderFileName, t.getMessage());
        }
        LOGGER.warn("[SpirvMasterBundle] Arsenal SPIR-V not found: {}", path);
        return null;
    }

    /**
     * Invokes host `spirv-link` to combine multiple SPIR-V files into a single unified binary.
     *
     * @param inputSpvFiles List of input SPIR-V files with unique execution models / entry points.
     * @param outputSpvFile Destination path for the merged monolithic SPIR-V binary.
     * @return true if linking succeeded, false otherwise.
     */
    public static boolean linkSpirvModules(List<Path> inputSpvFiles, Path outputSpvFile) {
        try {
            String sdkEnv = System.getenv("VULKAN_SDK");
            File linkerExe = (sdkEnv != null) ? new File(sdkEnv, "Bin/spirv-link.exe") : new File("C:/VulkanSDK/1.4.357.0/Bin/spirv-link.exe");
            String exePath = linkerExe.exists() ? linkerExe.getAbsolutePath() : "spirv-link";

            java.util.ArrayList<String> cmd = new java.util.ArrayList<>();
            cmd.add(exePath);
            cmd.add("--target-env");
            cmd.add("vulkan1.3");
            cmd.add("-o");
            cmd.add(outputSpvFile.toAbsolutePath().toString());
            for (Path p : inputSpvFiles) {
                cmd.add(p.toAbsolutePath().toString());
            }

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            int exitCode = proc.waitFor();

            if (exitCode != 0) {
                String error = new String(proc.getInputStream().readAllBytes());
                LOGGER.error("[SpirvMasterBundle] spirv-link failed (exit {}): {}", exitCode, error);
                return false;
            }

            LOGGER.info("[SpirvMasterBundle] Successfully linked {} SPIR-V modules into {}", inputSpvFiles.size(), outputSpvFile.getFileName());
            return true;
        } catch (Throwable t) {
            LOGGER.error("[SpirvMasterBundle] Linker execution failed: {}", t.getMessage(), t);
            return false;
        }
    }
}
