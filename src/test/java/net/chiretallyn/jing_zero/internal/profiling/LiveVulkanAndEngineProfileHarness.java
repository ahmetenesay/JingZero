package net.chiretallyn.jing_zero.internal.profiling;

import net.chiretallyn.glfw.GLFW;
import net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.profiler.JzProfilerManager;
import net.chiretallyn.jing_zero.profiler.ProfilerDomain;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge;
import net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline;
import net.chiretallyn.jing_zero.vulkan.VulkanSecondaryIgpuCompute;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;
import net.chiretallyn.jing_zero.world.storage.SqliteWalChunkStorage;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Live hardware validation and profiling harness for JingZero.
 * <ul>
 *   <li>{@code --mode=vulkan}: Initializes a hidden GLFW window + full bare-metal {@link VulkanContext}
 *       (instance, surface, RTX dGPU device, VMA, swapchain, ShaderSystem, Meshlet/G-Buffer/Shadow pipelines,
 *       DrawBridge, Skia Ganesh, Secondary Xe iGPU compute), executes real frames, and destroys cleanly.
 *       Designed to run under Vulkan SDK Core+SyncVal validation and NVIDIA Nsight Systems.</li>
 *   <li>{@code --mode=cpu}: Exercises TbbArena, MklMath, Vector API packing, Embree 4 BVH, Meshlet building,
 *       and SQLite WAL + Zstd compression for Intel oneAPI VTune Hotspots and Advisor Survey.</li>
 * </ul>
 */
public final class LiveVulkanAndEngineProfileHarness {

    static void main(String[] args) throws Exception {
        String mode = "vulkan";
        int frames = 15;
        for (String a : args) {
            if (a.startsWith("--mode=")) {
                mode = a.substring("--mode=".length());
            } else if (a.startsWith("--frames=")) {
                frames = Math.max(1, Integer.parseInt(a.substring("--frames=".length())));
            }
        }

        JZMemoryEngine.init();
        if ("vulkan".equalsIgnoreCase(mode)) {
            runLiveVulkanValidation(frames);
        } else if ("modes".equalsIgnoreCase(mode)) {
            runLiveShaderModesValidation(frames);
        } else if ("cpu".equalsIgnoreCase(mode)) {
            runCpuProfileWorkload(frames);
        } else if ("all".equalsIgnoreCase(mode)) {
            runLiveVulkanValidation(frames);
            runCpuProfileWorkload(frames);
        } else {
            throw new IllegalArgumentException("Unknown mode: " + mode);
        }
    }

    /**
     * Exercises REAL GPU command-buffer recording &amp; execution across Mode 1 (Compute PT + Hybrid G-Buffer +
     * Sun Shadow Map + Fluid NS + A-SVGF Denoiser + Composite), Mode 2 (Fast Meshlet Rasterization + Set 3 Sun Shadow),
     * runtime mode switching (1 -&gt; 2 -&gt; 1 -&gt; 0), and ShaderSystem resize under live Vulkan 1.4 Core + SyncVal.
     * Supports {@code -Djz.forceDisableHwRt=true} to validate the Non-RT GPU {@code initComputePtOnlySubsystem} path!
     */
    private static void runLiveShaderModesValidation(int frames) {
        boolean forceNonRt = Boolean.getBoolean("jz.forceDisableHwRt");
        System.out.println("[LiveHarness-Modes] Starting live Mode 1/2/switch/resize validation (frames=" + frames
                + ", forceNonRt=" + forceNonRt + ")...");
        boolean glfwInit = PanamaGlfwBridge.glfwInit();
        if (!glfwInit) {
            throw new IllegalStateException("glfwInit failed");
        }
        long win = 0L;
        try {
            PanamaGlfwBridge.glfwDefaultWindowHints();
            PanamaGlfwBridge.glfwWindowHint(GLFW.GLFW_CLIENT_API(), GLFW.GLFW_NO_API());
            PanamaGlfwBridge.glfwWindowHint(GLFW.GLFW_VISIBLE(), 0);
            win = PanamaGlfwBridge.glfwCreateWindow(1280, 720, "JingZero-ModesValidation", 0L, 0L);
            if (win == 0L) {
                throw new IllegalStateException("glfwCreateWindow failed");
            }

            VulkanContext ctx = VulkanContext.getInstance();
            ctx.init(win, 1280, 720);

            var ss = net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance();
            var gPipe = VulkanGraphicsPipeline.getInstance();
            System.out.println("[LiveHarness-Modes] GPU=" + ctx.getPhysicalDeviceInfo().name()
                    + " | HWRT=" + ctx.isHardwareRayTracingSupported()
                    + " | RayQuery=" + ctx.isRayQueryEnabled()
                    + " | rtReady=" + ss.isRtReady()
                    + " | computePtReady=" + ss.isComputePtReady()
                    + " | igpuHybridReady=" + ss.isIgpuHybridRayQueryReady()
                    + " | meshletReady=" + gPipe.isMeshletPipelineReady()
                    + " | hybridGbufReady=" + gPipe.isHybridMeshletGbufferPipelineReady());

            if (!ss.isComputePtReady()) {
                throw new IllegalStateException("Compute PT pipeline failed to initialize (forceNonRt=" + forceNonRt + ")");
            }
            if (!forceNonRt && ctx.isRayQueryEnabled() && !ss.isIgpuHybridRayQueryReady()) {
                throw new IllegalStateException("iGPU Hybrid RayQuery pipeline failed to initialize on RayQuery-capable GPU!");
            }

            // Build a real 3D synthetic terrain floor mesh (64 quads at y=-2, z=-14..-6)
            int quadCount = 64;
            int vertCount = quadCount * 4;
            int idxCount = quadCount * 6;
            float[] viewProj = {
                    1.0f, 0f, 0f, 0f,
                    0f, 1.7777f, 0f, 0f,
                    0f, 0f, -1.0001f, -1.0f,
                    0f, 0f, -0.1f, 0f
            };
            try (Arena meshArena = TbbArena.ofConfined()) {
                MemorySegment verts = meshArena.allocate((long) vertCount * 36L, 16L);
                MemorySegment idxs = meshArena.allocate((long) idxCount * 4L, 16L);
                for (int q = 0; q < quadCount; q++) {
                    float bx = (q & 7) - 4.0f;
                    float bz = -6.0f - (q >> 3);
                    float by = -2.0f;
                    float[][] corners = {
                            {bx, by, bz, 0f, 0f},
                            {bx + 1f, by, bz, 1f, 0f},
                            {bx + 1f, by, bz - 1f, 1f, 1f},
                            {bx, by, bz - 1f, 0f, 1f}
                    };
                    for (int v = 0; v < 4; v++) {
                        long o = (long) (q * 4 + v) * 36L;
                        verts.set(ValueLayout.JAVA_FLOAT, o, corners[v][0]);
                        verts.set(ValueLayout.JAVA_FLOAT, o + 4L, corners[v][1]);
                        verts.set(ValueLayout.JAVA_FLOAT, o + 8L, corners[v][2]);
                        verts.set(ValueLayout.JAVA_FLOAT, o + 12L, 0.45f);
                        verts.set(ValueLayout.JAVA_FLOAT, o + 16L, 0.78f);
                        verts.set(ValueLayout.JAVA_FLOAT, o + 20L, 0.35f);
                        verts.set(ValueLayout.JAVA_FLOAT, o + 24L, 1.0f);
                        verts.set(ValueLayout.JAVA_FLOAT, o + 28L, corners[v][3]);
                        verts.set(ValueLayout.JAVA_FLOAT, o + 32L, corners[v][4]);
                    }
                    long io = (long) q * 24L;
                    int b = q * 4;
                    idxs.set(ValueLayout.JAVA_INT, io, b);
                    idxs.set(ValueLayout.JAVA_INT, io + 4L, b + 1);
                    idxs.set(ValueLayout.JAVA_INT, io + 8L, b + 2);
                    idxs.set(ValueLayout.JAVA_INT, io + 12L, b + 2);
                    idxs.set(ValueLayout.JAVA_INT, io + 16L, b + 3);
                    idxs.set(ValueLayout.JAVA_INT, io + 20L, b);
                }

                // Phase A: Mode 1 (Compute Path Tracing) -> exercises Hybrid G-Buffer + Sun Shadow + Fluid NS + 01_compute_pathtrace + Denoiser + Composite
                ss.setShaderCategory(1);
                ctx.setUserRayTracingEnabled(false);
                int mode1Frames = 0;
                int mode1PtProduced = 0;
                for (int f = 0; f < Math.max(4, frames / 3); f++) {
                    int imgIdx = ctx.beginFrame();
                    if (imgIdx >= 0) {
                        gPipe.queueTerrainMeshlets(verts, vertCount, idxs, idxCount, viewProj, 0, 0f, 0f, 0f);
                        VulkanDrawBridge.getInstance().recordSkiaTexturedQuad(0, 10f, 10f, 200f, 100f, 1280, 720);
                        ctx.endFrame(imgIdx);
                        mode1Frames++;
                        if (gPipe.isHybridGbufferPopulatedThisFrame()) {
                            mode1PtProduced++;
                        }
                    }
                }
                System.out.println("[LiveHarness-Modes] Phase A (Mode 1 Compute PT): frames=" + mode1Frames
                        + ", gbufPopulated=" + mode1PtProduced);

                // Phase B: Mode 2 (Fast Meshlet Rasterization) -> exercises Sun Shadow Map + DrawBridge recordMeshletTerrainPass (09_terrain_meshlet_frag + Set 3)
                ss.setShaderCategory(2);
                ctx.setUserRayTracingEnabled(false);
                int mode2Frames = 0;
                for (int f = 0; f < Math.max(4, frames / 3); f++) {
                    int imgIdx = ctx.beginFrame();
                    if (imgIdx >= 0) {
                        gPipe.queueTerrainMeshlets(verts, vertCount, idxs, idxCount, viewProj, 0, 0f, 0f, 0f);
                        VulkanDrawBridge.getInstance().recordSkiaTexturedQuad(0, 10f, 10f, 200f, 100f, 1280, 720);
                        ctx.endFrame(imgIdx);
                        mode2Frames++;
                    }
                }
                System.out.println("[LiveHarness-Modes] Phase B (Mode 2 Fast Rasterization): frames=" + mode2Frames);

                // Phase C: Runtime Mode Switching (2 -> 1 -> 2 -> 1) + Resize (960x540 -> 1280x720)
                ss.onResize(960, 540);
                int[] switchSeq = {1, 2, 1, 2, 1};
                int switchFrames = 0;
                for (int cat : switchSeq) {
                    ss.setShaderCategory(cat);
                    int imgIdx = ctx.beginFrame();
                    if (imgIdx >= 0) {
                        gPipe.queueTerrainMeshlets(verts, vertCount, idxs, idxCount, viewProj, 0, 0f, 0f, 0f);
                        VulkanDrawBridge.getInstance().recordSkiaTexturedQuad(0, 10f, 10f, 200f, 100f, 1280, 720);
                        ctx.endFrame(imgIdx);
                        switchFrames++;
                    }
                }
                ss.onResize(1280, 720);
                ss.setShaderCategory(1);
                int finalIdx = ctx.beginFrame();
                if (finalIdx >= 0) {
                    gPipe.queueTerrainMeshlets(verts, vertCount, idxs, idxCount, viewProj, 0, 0f, 0f, 0f);
                    ctx.endFrame(finalIdx);
                    switchFrames++;
                }
                System.out.println("[LiveHarness-Modes] Phase C (Mode Switch + Resize): frames=" + switchFrames);
            }

            if (ctx.isDeviceLost()) {
                throw new IllegalStateException("GPU Device Lost during Mode 1/2 validation!");
            }
            ctx.destroy();
            System.out.println("[LiveHarness-Modes] Cleanly destroyed VulkanContext (forceNonRt=" + forceNonRt + ").");
        } finally {
            if (win != 0L) {
                PanamaGlfwBridge.glfwDestroyWindow(win);
            }
            PanamaGlfwBridge.glfwTerminate();
        }
    }

    private static void runLiveVulkanValidation(int frames) {
        System.out.println("[LiveHarness] Starting live Vulkan 1.4 validation & frame loop (" + frames + " frames)...");
        boolean glfwInit = PanamaGlfwBridge.glfwInit();
        if (!glfwInit) {
            throw new IllegalStateException("glfwInit failed");
        }
        long win = 0L;
        try {
            PanamaGlfwBridge.glfwDefaultWindowHints();
            PanamaGlfwBridge.glfwWindowHint(GLFW.GLFW_CLIENT_API(), GLFW.GLFW_NO_API());
            PanamaGlfwBridge.glfwWindowHint(GLFW.GLFW_VISIBLE(), 0); // Hidden window for non-intrusive automated validation
            win = PanamaGlfwBridge.glfwCreateWindow(1280, 720, "JingZero-LiveValidation", 0L, 0L);
            if (win == 0L) {
                throw new IllegalStateException("glfwCreateWindow failed");
            }

            VulkanContext ctx = VulkanContext.getInstance();
            ctx.init(win, 1280, 720);

            // Exercise Intel Xe secondary iGPU compute offload if available
            VulkanSecondaryIgpuCompute igpu = VulkanSecondaryIgpuCompute.getInstance();
            boolean igpuReady = igpu.ensureInitialized(65536L, 4096L);
            System.out.println("[LiveHarness] Primary GPU: " + ctx.getPhysicalDeviceInfo().name()
                    + " | Secondary iGPU ready=" + igpuReady + " (" + igpu.getAdapterName() + ")");

            // Submit real Vulkan frames through beginFrame -> DrawBridge -> endFrame
            int presented = 0;
            var pm = JzProfilerManager.getInstance();
            for (int f = 0; f < frames; f++) {
                long tok = pm.begin(ProfilerDomain.JZ_VULKAN, "LiveHarness::Frame");
                int imgIdx = ctx.beginFrame();
                if (imgIdx >= 0) {
                    VulkanDrawBridge.getInstance().recordSkiaTexturedQuad(0, 10f, 10f, 200f, 100f, 1280, 720);
                    ctx.endFrame(imgIdx);
                    presented++;
                }
                pm.end(ProfilerDomain.JZ_VULKAN, tok, "LiveHarness::Frame");
            }
            System.out.println("[LiveHarness] Completed " + presented + "/" + frames
                    + " live Vulkan frames | lastGpuMs=" + ctx.getLastGpuFrameTimeMs());

            igpu.close();
            ctx.destroy();
            System.out.println("[LiveHarness] VulkanContext destroyed cleanly.");
        } finally {
            if (win != 0L) {
                PanamaGlfwBridge.glfwDestroyWindow(win);
            }
            PanamaGlfwBridge.glfwTerminate();
        }
    }

    private static void runCpuProfileWorkload(int iterations) throws Exception {
        System.out.println("[LiveHarness] Starting CPU hotspot & Advisor workload (iterations=" + iterations + ")...");
        int iters = Math.max(20, iterations * 8);

        // 1. TbbArena churn + Vector API TLAS instance packing + MKL 4x4 matrix multiply
        int instCount = 2048;
        float[] transforms = new float[instCount * 12];
        int[] masks = new int[instCount];
        int[] sbts = new int[instCount];
        int[] flags = new int[instCount];
        long[] addrs = new long[instCount];
        for (int i = 0; i < instCount; i++) {
            transforms[i * 12] = 1f;
            transforms[i * 12 + 5] = 1f;
            transforms[i * 12 + 10] = 1f;
            transforms[i * 12 + 3] = i * 16f;
            masks[i] = 0xFF;
            flags[i] = 0x5;
            addrs[i] = 0x100000L + i * 256L;
        }
        float[] matA = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 10, 20, 30, 1};
        float[] matB = {0.9f, 0.1f, 0, 0, -0.1f, 0.9f, 0, 0, 0, 0, 1, 0, 1, 2, 3, 1};
        float[] matOut = new float[16];
        double checksum = 0.0;

        for (int it = 0; it < iters; it++) {
            try (Arena a = TbbArena.ofConfined()) {
                MemorySegment dst = a.allocate((long) instCount * 64L, 64L);
                GpuDataVectorAccelerator.packTlasInstancesSoA(transforms, masks, sbts, flags, addrs, dst, instCount);
                checksum += dst.get(ValueLayout.JAVA_FLOAT, 12L);
            }
            for (int m = 0; m < 1000; m++) {
                MklMath.multiply4x4(matA, matB, matOut);
                checksum += matOut[12];
            }
        }

        // 2. Meshlet building stress (36-byte packed chunk vertices -> 64-vert meshlets)
        int quadCount = 2048;
        int vertCount = quadCount * 4;
        int idxCount = quadCount * 6;
        try (Arena a = TbbArena.ofConfined()) {
            MemorySegment verts = a.allocate((long) vertCount * 36L, 16L);
            MemorySegment idxs = a.allocate((long) idxCount * 4L, 16L);
            for (int q = 0; q < quadCount; q++) {
                int bx = q & 15;
                int bz = (q >> 4) & 15;
                int by = q >> 8;
                for (int v = 0; v < 4; v++) {
                    long o = (long) (q * 4 + v) * 36L;
                    verts.set(ValueLayout.JAVA_FLOAT, o, bx + ((v == 1 || v == 2) ? 1f : 0f));
                    verts.set(ValueLayout.JAVA_FLOAT, o + 4L, by + ((v >= 2) ? 1f : 0f));
                    verts.set(ValueLayout.JAVA_FLOAT, o + 8L, bz);
                    verts.set(ValueLayout.JAVA_FLOAT, o + 12L, 1f);
                    verts.set(ValueLayout.JAVA_FLOAT, o + 16L, 1f);
                    verts.set(ValueLayout.JAVA_FLOAT, o + 20L, 1f);
                    verts.set(ValueLayout.JAVA_FLOAT, o + 24L, 1f);
                    verts.set(ValueLayout.JAVA_FLOAT, o + 28L, 0.05f);
                    verts.set(ValueLayout.JAVA_FLOAT, o + 32L, 0.05f);
                }
                long io = (long) q * 24L;
                int b = q * 4;
                idxs.set(ValueLayout.JAVA_INT, io, b);
                idxs.set(ValueLayout.JAVA_INT, io + 4L, b + 1);
                idxs.set(ValueLayout.JAVA_INT, io + 8L, b + 2);
                idxs.set(ValueLayout.JAVA_INT, io + 12L, b + 2);
                idxs.set(ValueLayout.JAVA_INT, io + 16L, b + 3);
                idxs.set(ValueLayout.JAVA_INT, io + 20L, b);
            }
            for (int it = 0; it < Math.max(10, iterations); it++) {
                var cached = VulkanGraphicsPipeline.buildCachedChunkMeshlets(verts, vertCount, idxs, idxCount);
                if (cached != null) {
                    checksum += cached.meshletCount;
                    cached.close();
                }
            }
        }

        // 3. Embree 4 SpatialAABBScene BVH build + queries
        int boxCount = 1024;
        float[] boxes = new float[boxCount * 6];
        for (int i = 0; i < boxCount; i++) {
            int o = i * 6;
            float x = (i & 31) * 4f;
            float z = (i >> 5) * 4f;
            boxes[o] = x;
            boxes[o + 1] = 0f;
            boxes[o + 2] = z;
            boxes[o + 3] = x + 1.5f;
            boxes[o + 4] = 2f;
            boxes[o + 5] = z + 1.5f;
        }
        try (var scene = new EmbreeWorldAccelerator.SpatialAABBScene(boxes, boxCount)) {
            for (int q = 0; q < 2000; q++) {
                int[] hits = scene.queryAABB(10f, 0f, 10f, 30f, 3f, 30f);
                checksum += hits.length;
            }
        }

        // 4. SQLite WAL + Zstd roundtrip
        Path tmpDir = Files.createTempDirectory("jz_prof_wal_");
        try {
            byte[] payload = new byte[16384];
            for (int i = 0; i < payload.length; i++) {
                payload[i] = (byte) ((i * 31) ^ (i >>> 4));
            }
            try (SqliteWalChunkStorage wal = new SqliteWalChunkStorage(tmpDir, false)) {
                for (int c = 0; c < 64; c++) {
                    wal.writeRawChunk(c, 0, payload, 3);
                }
                for (int c = 0; c < 64; c++) {
                    byte[] rd = wal.readRawChunk(c, 0);
                    checksum += (rd != null ? rd.length : 0);
                }
                wal.closeAndFinalPack(9);
            }
        } finally {
            try (var s = Files.walk(tmpDir)) {
                s.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                    }
                });
            }
        }

        System.out.println("[LiveHarness] CPU workload complete, checksum=" + checksum);
    }
}
