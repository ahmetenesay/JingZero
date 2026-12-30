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
        } else if ("cpu".equalsIgnoreCase(mode)) {
            runCpuProfileWorkload(frames);
        } else if ("all".equalsIgnoreCase(mode)) {
            runLiveVulkanValidation(frames);
            runCpuProfileWorkload(frames);
        } else {
            throw new IllegalArgumentException("Unknown mode: " + mode);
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
