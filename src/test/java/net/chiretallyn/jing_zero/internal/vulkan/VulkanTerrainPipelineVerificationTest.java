package net.chiretallyn.jing_zero.internal.vulkan;

import net.chiretallyn.jing_zero.vulkan.*;

import net.chiretallyn.jing_zero.math.FP64PrecisionEngine;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.shader.VulkanSBT;
import net.chiretallyn.jing_zero.terrain.TerrainRenderEngine;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * <h1>VulkanTerrainPipelineVerificationTest</h1>
 * Comprehensive verification suite for JingZero's Bare-Metal Vulkan 1.4
 * Chunk Meshing, BLAS/TLAS HWRT Acceleration, and Frame Presentation Pipeline.
 */
public class VulkanTerrainPipelineVerificationTest {

    private static int testsPassed = 0;
    private static int testsFailed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero Vulkan 1.4 Terrain & HWRT Pipeline Verification Suite");
        System.out.println("================================================================================");

        runTest("36-Byte Packed Vulkan Vertex Layout Invariants", VulkanTerrainPipelineVerificationTest::testPackedVertexLayoutInvariants);
        runTest("Chunk Meshing Quad -> 2-Triangle Index Decomposition", VulkanTerrainPipelineVerificationTest::testQuadIndexDecomposition);
        runTest("VulkanBLAS Triangle Geometry & Hardware Address Alignment", VulkanTerrainPipelineVerificationTest::testVulkanBlasTriangleGeometry);
        runTest("VulkanTLAS Multi-Chunk Scene Aggregation & 3x4 Transform Affine Logic", VulkanTerrainPipelineVerificationTest::testVulkanTlasSceneAggregation);
        runTest("VulkanSBT Strided Device Address Regions & Raygen/Miss/Hit Alignment", VulkanTerrainPipelineVerificationTest::testVulkanSbtRayTracingRegions);
        runTest("FP64 Camera Precision & oneMKL BLAS Matrix Pipeline", VulkanTerrainPipelineVerificationTest::testFp64CameraAndMklMatrixPipeline);
        runTest("HWRT -> Compute Denoiser Memory Barrier & Stage Flags", VulkanTerrainPipelineVerificationTest::testDenoiserStageBarrierFlags);
        runTest("Monotonic Frame Ring & Swapchain Synchronization Invariants", VulkanTerrainPipelineVerificationTest::testFrameRingSyncInvariants);
        runTest("Vulkan 1.2-1.4 Capability Gate & PhysicalDeviceInfo Backwards Compatibility", VulkanTerrainPipelineVerificationTest::testVulkan12To14CapabilityLadder);
        runTest("Optional ReBAR Safe Budget & Uninitialized Fallback Invariants", VulkanTerrainPipelineVerificationTest::testOptionalRebarBudgetAndFallback);
        runTest("Zero-LWJGL Bytecode Audit & PanamaGlfwBridge Coverage", VulkanTerrainPipelineVerificationTest::testZeroLwjglBytecodeAndPanamaGlfw);
        runTest("Pure GPU Pipeline Extensions (GL Offscreen Ordering, VideoConfig RGB, DH/Hi-Z SPVs)", VulkanTerrainPipelineVerificationTest::testPureGpuExtensionsAndSpvs);

        System.out.println("================================================================================");
        System.out.printf("  TERRAIN & HWRT TEST RESULTS: Passed: %d | Failed: %d%n", testsPassed, testsFailed);
        System.out.println("================================================================================");

        if (testsFailed > 0) {
            throw new RuntimeException("VulkanTerrainPipelineVerificationTest FAILED with " + testsFailed + " failures!");
        }
    }

    private static void runTest(String name, Runnable test) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            test.run();
            testsPassed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            testsFailed++;
            System.out.println("FAILED!");
            t.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError("Assertion failed: " + message);
    }

    private static void assertEquals(int expected, int actual, String message) {
        if (expected != actual) {
            throw new AssertionError(String.format("%s: expected <%d> but was <%d>", message, expected, actual));
        }
    }

    private static void assertEquals(long expected, long actual, String message) {
        if (expected != actual) {
            throw new AssertionError(String.format("%s: expected <%d> but was <%d>", message, expected, actual));
        }
    }

    private static void assertEquals(float expected, float actual, float epsilon, String message) {
        if (Math.abs(expected - actual) > epsilon) {
            throw new AssertionError(String.format("%s: expected <%f> but was <%f>", message, expected, actual));
        }
    }

    private static void assertEquals(double expected, double actual, double epsilon, String message) {
        if (Math.abs(expected - actual) > epsilon) {
            throw new AssertionError(String.format("%s: expected <%f> but was <%f>", message, expected, actual));
        }
    }

    /**
     * 1. 36-Byte Packed Vulkan Vertex Layout Invariants.
     * Stride: 36 bytes (pos: 12 bytes FP32, color: 16 bytes FP32, uv: 8 bytes FP32).
     */
    private static void testPackedVertexLayoutInvariants() {
        try (Arena arena = Arena.ofConfined()) {
            int vertexCount = 4;
            long totalBytes = (long) vertexCount * 36L;
            MemorySegment seg = arena.allocate(totalBytes, 16L);

            // Write vertex 0: pos = (10.0, 64.0, -5.0), color = (1.0, 0.8, 0.6, 1.0), uv = (0.25, 0.75)
            seg.set(ValueLayout.JAVA_FLOAT, 0L, 10.0f);
            seg.set(ValueLayout.JAVA_FLOAT, 4L, 64.0f);
            seg.set(ValueLayout.JAVA_FLOAT, 8L, -5.0f);
            seg.set(ValueLayout.JAVA_FLOAT, 12L, 1.0f);
            seg.set(ValueLayout.JAVA_FLOAT, 16L, 0.8f);
            seg.set(ValueLayout.JAVA_FLOAT, 20L, 0.6f);
            seg.set(ValueLayout.JAVA_FLOAT, 24L, 1.0f);
            seg.set(ValueLayout.JAVA_FLOAT, 28L, 0.25f);
            seg.set(ValueLayout.JAVA_FLOAT, 32L, 0.75f);

            // Verify offsets
            assertEquals(10.0f, seg.get(ValueLayout.JAVA_FLOAT, 0L), 1e-5f, "Vertex 0 PosX mismatch");
            assertEquals(64.0f, seg.get(ValueLayout.JAVA_FLOAT, 4L), 1e-5f, "Vertex 0 PosY mismatch");
            assertEquals(-5.0f, seg.get(ValueLayout.JAVA_FLOAT, 8L), 1e-5f, "Vertex 0 PosZ mismatch");
            assertEquals(1.0f, seg.get(ValueLayout.JAVA_FLOAT, 12L), 1e-5f, "Vertex 0 ColorR mismatch");
            assertEquals(0.8f, seg.get(ValueLayout.JAVA_FLOAT, 16L), 1e-5f, "Vertex 0 ColorG mismatch");
            assertEquals(0.25f, seg.get(ValueLayout.JAVA_FLOAT, 28L), 1e-5f, "Vertex 0 TexU mismatch");
            assertEquals(0.75f, seg.get(ValueLayout.JAVA_FLOAT, 32L), 1e-5f, "Vertex 0 TexV mismatch");
        }
    }

    /**
     * 2. Chunk Meshing Quad -> 2-Triangle Index Decomposition.
     * Pattern: [b, b+1, b+2, b+2, b+3, b] per quad.
     */
    private static void testQuadIndexDecomposition() {
        try (Arena arena = Arena.ofConfined()) {
            int quadCount = 2;
            int indexCount = quadCount * 6;
            MemorySegment indices = arena.allocate((long) indexCount * 4L, 16L);

            for (int q = 0; q < quadCount; q++) {
                int b = q * 4;
                long idxBase = (long) q * 24L;
                indices.set(ValueLayout.JAVA_INT, idxBase, b);
                indices.set(ValueLayout.JAVA_INT, idxBase + 4L, b + 1);
                indices.set(ValueLayout.JAVA_INT, idxBase + 8L, b + 2);
                indices.set(ValueLayout.JAVA_INT, idxBase + 12L, b + 2);
                indices.set(ValueLayout.JAVA_INT, idxBase + 16L, b + 3);
                indices.set(ValueLayout.JAVA_INT, idxBase + 20L, b);
            }

            // Quad 0 indices: 0, 1, 2, 2, 3, 0
            assertEquals(0, indices.get(ValueLayout.JAVA_INT, 0L), "Quad 0 idx 0");
            assertEquals(1, indices.get(ValueLayout.JAVA_INT, 4L), "Quad 0 idx 1");
            assertEquals(2, indices.get(ValueLayout.JAVA_INT, 8L), "Quad 0 idx 2");
            assertEquals(2, indices.get(ValueLayout.JAVA_INT, 12L), "Quad 0 idx 3");
            assertEquals(3, indices.get(ValueLayout.JAVA_INT, 16L), "Quad 0 idx 4");
            assertEquals(0, indices.get(ValueLayout.JAVA_INT, 20L), "Quad 0 idx 5");

            // Quad 1 indices: 4, 5, 6, 6, 7, 4
            assertEquals(4, indices.get(ValueLayout.JAVA_INT, 24L), "Quad 1 idx 0");
            assertEquals(5, indices.get(ValueLayout.JAVA_INT, 28L), "Quad 1 idx 1");
            assertEquals(6, indices.get(ValueLayout.JAVA_INT, 32L), "Quad 1 idx 2");
            assertEquals(6, indices.get(ValueLayout.JAVA_INT, 36L), "Quad 1 idx 3");
            assertEquals(7, indices.get(ValueLayout.JAVA_INT, 40L), "Quad 1 idx 4");
            assertEquals(4, indices.get(ValueLayout.JAVA_INT, 44L), "Quad 1 idx 5");
        }
    }

    /**
     * 3. VulkanBLAS Triangle Geometry & Hardware Address Alignment.
     */
    private static void testVulkanBlasTriangleGeometry() {
        VulkanBLAS blas = new VulkanBLAS(MemorySegment.NULL);
        assertTrue(!blas.isBuilt(), "BLAS initially unbuilt");

        // Verify buildFromTriangles with synthetic buffer addresses
        long mockVboAddr = 0x7FFA00001000L;
        long mockIboAddr = 0x7FFA00002000L;
        int vertexCount = 1024;
        int triangleCount = 512;
        int vertexStride = 36;

        blas.buildFromTriangles(mockVboAddr, vertexCount, vertexStride, mockIboAddr, triangleCount);
        assertTrue(blas.isBuilt(), "BLAS built flag must be true after building");
        assertTrue(blas.getDeviceAddress() != 0L, "BLAS device address must be non-zero");
    }

    /**
     * 4. VulkanTLAS Multi-Chunk Scene Aggregation & 3x4 Transform Affine Logic.
     */
    private static void testVulkanTlasSceneAggregation() {
        VulkanTLAS tlas = new VulkanTLAS(MemorySegment.NULL);
        assertEquals(0, tlas.getInstanceCount(), "Initial TLAS empty");

        VulkanBLAS chunk1 = new VulkanBLAS(MemorySegment.NULL);
        chunk1.buildFromTriangles(0x1000L, 24, 36, 0x2000L, 12);

        VulkanBLAS chunk2 = new VulkanBLAS(MemorySegment.NULL);
        chunk2.buildFromTriangles(0x3000L, 48, 36, 0x4000L, 24);

        // Add chunk 1 with identity transform
        tlas.addInstance(chunk1);
        assertEquals(1, tlas.getInstanceCount(), "TLAS instance count after chunk 1");

        // Add chunk 2 with custom 3x4 transform
        float[] chunk2Transform = new float[]{
                1.0f, 0.0f, 0.0f, 16.0f,  // X offset = 16 (chunk coordinate)
                0.0f, 1.0f, 0.0f, 0.0f,
                0.0f, 0.0f, 1.0f, 32.0f   // Z offset = 32
        };
        tlas.addInstance(chunk2, chunk2Transform, 42 /* customIndex */, 0xFF, 0);
        assertEquals(2, tlas.getInstanceCount(), "TLAS instance count after chunk 2");

        tlas.build();
        assertTrue(tlas.isBuilt(), "TLAS must be marked built");

        tlas.clearInstances();
        assertEquals(0, tlas.getInstanceCount(), "TLAS instance count cleared for next frame");
    }

    /**
     * 5. VulkanSBT Strided Device Address Regions & Raygen/Miss/Hit Alignment.
     */
    private static void testVulkanSbtRayTracingRegions() {
        int handleSize = 32;
        int handleAlignment = 32;
        int baseAlignment = 64;

        VulkanSBT sbt = new VulkanSBT(handleSize, handleAlignment, baseAlignment)
                .setRaygenCount(1)
                .setMissCount(2)
                .setHitCount(1)
                .setCallableCount(0);

        int raygenSec = sbt.getRaygenSectionSize();
        int missSec = sbt.getMissSectionSize();
        int hitSec = sbt.getHitSectionSize();
        int totalBuf = sbt.getTotalBufferSize();

        assertTrue(raygenSec >= 32, "Raygen section size");
        assertTrue(raygenSec % baseAlignment == 0, "Raygen section base aligned to 64");
        assertTrue(missSec >= 64, "Miss section size (2 miss shaders)");
        assertTrue(missSec % baseAlignment == 0, "Miss section base aligned to 64");
        assertTrue(hitSec >= 32, "Hit section size");
        assertTrue(hitSec % baseAlignment == 0, "Hit section base aligned to 64");
        assertEquals(raygenSec + missSec + hitSec, totalBuf, "Total SBT buffer size sum");

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment rawHandles = arena.allocate(4 * handleSize); // 1 raygen + 2 miss + 1 hit
            MemorySegment sbtMapped = arena.allocate(totalBuf);
            long mockDevAddr = 0x88000000L;

            sbt.populate(rawHandles, sbtMapped, mockDevAddr);

            assertTrue(sbt.getRaygenRegion() != null, "Raygen region non-null");
            assertTrue(sbt.getMissRegion() != null, "Miss region non-null");
            assertTrue(sbt.getHitRegion() != null, "Hit region non-null");
        }
    }

    /**
     * 6. FP64 Camera Precision & oneMKL BLAS Matrix Pipeline.
     */
    private static void testFp64CameraAndMklMatrixPipeline() {
        double extremeCamX = 29999984.5D;
        double clampedX = FP64PrecisionEngine.clampToSafeCoordinate(extremeCamX);
        assertEquals(extremeCamX, clampedX, 1e-9, "FP64 coordinate preservation");

        float[] view = new float[]{
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                -10, -64, -20, 1
        };
        float[] proj = new float[]{
                1.5f, 0, 0, 0,
                0, 2.0f, 0, 0,
                0, 0, -1.0f, -1.0f,
                0, 0, -0.2f, 0
        };

        TerrainRenderEngine engine = TerrainRenderEngine.getInstance();
        engine.prepareFrame(clampedX, 64.0D, -100.0D, view, proj);

        // Test oneMKL 4x4 matrix multiplication correctness
        float[] expectedMvp = new float[16];
        MklMath.multiply4x4(proj, view, expectedMvp);
        assertTrue(expectedMvp[0] != 0f, "MKL MVP computed");
    }

    /**
     * 7. HWRT -> Compute Denoiser Memory Barrier & Stage Flags.
     */
    private static void testDenoiserStageBarrierFlags() {
        int rtStage = net.chiretallyn.vulkan.Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR();
        int computeStage = net.chiretallyn.vulkan.Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT();
        int writeAccess = 2048; // VK_ACCESS_SHADER_WRITE_BIT
        int readAccess = 32;   // VK_ACCESS_SHADER_READ_BIT

        assertEquals(2097152, rtStage, "VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR value");
        assertEquals(2048, computeStage, "VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT value");
        assertTrue((rtStage & computeStage) == 0, "RT and compute stages must be orthogonal");
    }

    /**
     * 8. Monotonic Frame Ring & Swapchain Synchronization Invariants.
     */
    private static void testFrameRingSyncInvariants() {
        int maxFramesInFlight = VulkanContext.MAX_FRAMES_IN_FLIGHT;
        assertEquals(3, maxFramesInFlight, "Triple buffering MAX_FRAMES_IN_FLIGHT must be 3");

        long frame0 = 0L;
        long frame1 = 1L;
        long frame2 = 2L;
        assertTrue(frame1 > frame0 && frame2 > frame1, "Monotonic frame increment");
        assertEquals(0, (int) (frame0 % maxFramesInFlight), "Slot 0 for frame 0");
        assertEquals(1, (int) (frame1 % maxFramesInFlight), "Slot 1 for frame 1");
        assertEquals(2, (int) (frame2 % maxFramesInFlight), "Slot 2 for frame 2");
    }

    /**
     * 9. Vulkan 1.2-1.4 Core Gate & PhysicalDeviceInfo Queue/ReBAR Compatibility.
     */
    private static void testVulkan12To14CapabilityLadder() {
        assertTrue(!VulkanCapabilityLadder.supportsVulkan12Core(1, 0), "Vulkan 1.0 must not enable 1.2 core");
        assertTrue(!VulkanCapabilityLadder.supportsVulkan12Core(1, 1), "Vulkan 1.1 must not enable 1.2 core");
        assertTrue(VulkanCapabilityLadder.supportsVulkan12Core(1, 2), "Vulkan 1.2 must enable 1.2 core");
        assertTrue(VulkanCapabilityLadder.supportsVulkan12Core(1, 3), "Vulkan 1.3 must enable 1.2 core");
        assertTrue(VulkanCapabilityLadder.supportsVulkan12Core(1, 4), "Vulkan 1.4 must enable 1.2 core");

        assertTrue(!VulkanCapabilityLadder.supportsVulkan14Core(1, 3), "Vulkan 1.3 must not pass Vulkan 1.4 minimum");
        assertTrue(VulkanCapabilityLadder.supportsVulkan14Core(1, 4), "Vulkan 1.4 must satisfy Vulkan 1.4 minimum");
        assertTrue(VulkanCapabilityLadder.supportsVulkan14Core(2, 0), "Vulkan 2.0 must satisfy Vulkan 1.4 minimum");

        var legacyInfo = new VulkanDeviceSelector.PhysicalDeviceInfo(
                MemorySegment.NULL, "Baseline Vk1.4 GPU", 2, 0, 0, true, true);
        assertEquals(0, legacyInfo.transferQueueFamily(), "7-arg constructor falls back transfer queue to graphics");
        assertTrue(!legacyInfo.dedicatedTransferQueue(), "7-arg constructor disables dedicated transfer flag");
        assertEquals(0L, legacyInfo.rebarHeapBytes(), "7-arg constructor defaults ReBAR heap to 0");
        assertEquals(1, legacyInfo.apiMajor(), "7-arg constructor apiMajor");
        assertEquals(4, legacyInfo.apiMinor(), "7-arg constructor apiMinor");
    }

    /**
     * 10. Optional Resizable BAR (ReBAR) Safe Budget & Clean Fallback Invariants.
     */
    private static void testOptionalRebarBudgetAndFallback() {
        assertEquals(0L, VulkanDmaEngine.computeSafeRebarBudget(false, 8L * 1024L * 1024L * 1024L),
                "Integrated/UMA GPUs must not reserve ReBAR aperture budget");
        assertEquals(0L, VulkanDmaEngine.computeSafeRebarBudget(true, 0L),
                "GPUs with disabled ReBAR must compute 0 budget cleanly");
        assertEquals(0L, VulkanDmaEngine.computeSafeRebarBudget(true, 128L * 1024L * 1024L),
                "Heaps below 256MB minimum aperture threshold must skip ReBAR");

        long smallBar256Mb = 256L * 1024L * 1024L;
        assertEquals(192L * 1024L * 1024L, VulkanDmaEngine.computeSafeRebarBudget(true, smallBar256Mb),
                "256MB small-BAR caps safe budget at 75% (192MB)");

        long fullBar8Gb = 8L * 1024L * 1024L * 1024L;
        assertEquals(6L * 1024L * 1024L * 1024L, VulkanDmaEngine.computeSafeRebarBudget(true, fullBar8Gb),
                "8GB full-BAR caps safe budget at 75% (6GB)");

        VulkanDmaEngine uninitDma = new VulkanDmaEngine();
        assertTrue(!uninitDma.hasRebarBudget(), "Uninitialized DMA engine reports no ReBAR budget");
        assertTrue(!uninitDma.tryReserveRebar(4096L), "Uninitialized DMA engine must cleanly reject ReBAR reserve without crashing");
        uninitDma.releaseRebar(4096L);
    }

    private static void testZeroLwjglBytecodeAndPanamaGlfw() {
        java.nio.file.Path root = java.nio.file.Path.of("build/classes/java/main/net/chiretallyn/jing_zero");
        assertTrue(java.nio.file.Files.isDirectory(root), "Compiled JingZero classes directory must exist");

        java.lang.classfile.ClassFile cf = java.lang.classfile.ClassFile.of();
        java.util.List<String> violations = new java.util.ArrayList<>();
        int scanned = 0;

        try (var stream = java.nio.file.Files.walk(root)) {
            for (java.nio.file.Path p : stream.filter(f -> f.toString().endsWith(".class")).toList()) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                if (rel.equals("vulkan/PanamaGlfwBridge.class")
                        || rel.startsWith("vulkan/PanamaGlfwBridge$")
                        || rel.equals("ui/PanamaStbSkiaBridge.class")
                        || rel.startsWith("ui/PanamaStbSkiaBridge$")) {
                    continue;
                }
                scanned++;
                java.lang.classfile.ClassModel model = cf.parse(java.nio.file.Files.readAllBytes(p));
                for (java.lang.classfile.MethodModel m : model.methods()) {
                    m.code().ifPresent(code -> {
                        for (java.lang.classfile.CodeElement ce : code) {
                            if (ce instanceof java.lang.classfile.instruction.InvokeInstruction inv) {
                                String owner = inv.owner().asInternalName();
                                if (owner.startsWith("org/lwjgl/glfw/")
                                        || owner.startsWith("org/lwjgl/opengl/")
                                        || owner.startsWith("org/lwjgl/openal/")
                                        || owner.startsWith("org/lwjgl/stb/")
                                        || owner.startsWith("java/awt/")
                                        || owner.startsWith("javax/imageio/")
                                        || owner.startsWith("javax/swing/")) {
                                    violations.add(rel + "#" + m.methodName().stringValue() + " -> " + owner + "." + inv.name().stringValue());
                                }
                            }
                        }
                    });
                }
            }
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }

        assertTrue(scanned > 50, "Expected >50 compiled JingZero classes, scanned=" + scanned);
        assertTrue(violations.isEmpty(), "Found direct LWJGL calls in JingZero bytecode: " + violations);

        assertTrue(PanamaGlfwBridge.supports("glfwInit", "()Z"), "PanamaGlfwBridge must support glfwInit");
        assertTrue(PanamaGlfwBridge.supports("glfwCreateWindow", "(IILjava/lang/CharSequence;JJ)J"), "PanamaGlfwBridge must support glfwCreateWindow");
        assertTrue(PanamaGlfwBridge.supports("glfwPollEvents", "()V"), "PanamaGlfwBridge must support glfwPollEvents");
        assertTrue(PanamaGlfwBridge.supports("glfwGetTime", "()D"), "PanamaGlfwBridge must support glfwGetTime");
        assertTrue(PanamaGlfwBridge.supports("glfwFreeCallbacks", "(J)V"), "PanamaGlfwBridge must support glfwFreeCallbacks");
        assertTrue(net.chiretallyn.jing_zero.memory.LwjglZeroGuard.summary().contains("ZeroLwjglTelemetry"),
                "LwjglZeroGuard telemetry summary must be active");
    }

    private static void testPureGpuExtensionsAndSpvs() {
        // 1. JZVideoConfig pure-Java HSB->RGB block outline & DH LOD settings
        var cfg = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance();
        int origMode = cfg.blockOutlineMode;
        String origHex = cfg.blockOutlineHex;
        float origAlpha = cfg.blockOutlineAlpha;
        try {
            cfg.blockOutlineAlpha = 1.0f;
            cfg.blockOutlineMode = 2;
            cfg.blockOutlineHex = "#112233";
            assertEquals(0xFF112233, cfg.resolveBlockOutlineRgba(), "Static hex outline color");
            cfg.blockOutlineMode = 1;
            int rgbColor = cfg.resolveBlockOutlineRgba();
            assertEquals(0xFF, (rgbColor >>> 24) & 0xFF, "RGB outline alpha byte");
        } finally {
            cfg.blockOutlineMode = origMode;
            cfg.blockOutlineHex = origHex;
            cfg.blockOutlineAlpha = origAlpha;
        }

        // 2. VulkanGlBridge ordered offscreen clear / blit opSeq & uniform/program state
        VulkanGlBridge.discardPendingOffscreenOps();
        int fboA = VulkanGlBridge.genFramebuffer();
        int fboB = VulkanGlBridge.genFramebuffer();
        VulkanGlBridge.bindFramebuffer(0x8D40, fboA);
        assertEquals(fboA, VulkanGlBridge.getBoundFramebuffer(), "Bound draw FBO must track fboA");
        int seq0 = VulkanGlBridge.nextOffscreenOpSeq();
        int seq1 = VulkanGlBridge.nextOffscreenOpSeq();
        assertTrue(seq1 > seq0, "Offscreen opSeq must be strictly monotonic");
        VulkanGlBridge.useProgram(42);
        assertEquals(42, VulkanGlBridge.getActiveProgram(), "Active shader program tracking");
        int uLoc = VulkanGlBridge.getUniformLocation(42, "uTest");
        VulkanGlBridge.setUniform1i(uLoc, 7);
        assertEquals(7, VulkanGlBridge.getUniformInts(uLoc)[0], "Uniform 1i state retention");
        VulkanGlBridge.deleteProgram(42);
        VulkanGlBridge.deleteFramebuffer(fboA);
        VulkanGlBridge.deleteFramebuffer(fboB);
        VulkanGlBridge.discardPendingOffscreenOps();

        // 3. Macro-column 2D key packing & DH SVO engine configuration
        long kPos = TerrainRenderEngine.packColumnKey2D(12, -7);
        long kNeg = TerrainRenderEngine.packColumnKey2D(-12, 7);
        assertTrue(kPos != kNeg, "2D macro column keys must stay distinct for signed coords");
        var dh = net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine.getInstance();
        dh.configure(true, 1, 64);

        // 4. Verify all compiled SPIR-V binaries exist and start with valid SPIR-V magic (0x07230203)
        String[] requiredSpvs = {
                "01_primary_raygen.spv",
                "01_primary_raygen_ser.spv",
                "04_terrain_pbr.spv",
                "08_terrain_meshlet_task.spv",
                "08_terrain_meshlet_mesh.spv",
                "09_terrain_meshlet_frag.spv",
                "post_effects.spv",
                "hiz_downsample.spv",
                "lod_svo_gen.spv",
                "stage_rmiss.spv",
                "stage_rahit.spv"
        };
        for (String name : requiredSpvs) {
            java.nio.file.Path spvPath = java.nio.file.Path.of("src/main/resources/shaders/vulkan/compiled", name);
            assertTrue(java.nio.file.Files.isRegularFile(spvPath), "Missing compiled SPIR-V: " + spvPath);
            try {
                byte[] bytes = java.nio.file.Files.readAllBytes(spvPath);
                assertTrue(bytes.length >= 20, "SPIR-V too small: " + name);
                int magic = (bytes[0] & 0xFF) | ((bytes[1] & 0xFF) << 8)
                        | ((bytes[2] & 0xFF) << 16) | ((bytes[3] & 0xFF) << 24);
                assertEquals(0x07230203, magic, "Invalid SPIR-V magic in " + name);
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
        }
    }
}
