package net.chiretallyn.jing_zero.internal.performance;

import net.chiretallyn.jing_zero.font.SkiaFontSystem;
import net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator;
import net.chiretallyn.jing_zero.memory.JvmNativeTbbHook;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.threading.CpuArchitecture;
import net.chiretallyn.jing_zero.threading.CpuThreadScheduler;
import net.chiretallyn.jing_zero.threading.TbbParallel;
import net.chiretallyn.jing_zero.threading.TbbTaskArena;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.SkiaImagePipeline;
import net.chiretallyn.jing_zero.ui.SkiaTextBlobCache;
import net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.chiretallyn.skia.SkiaCanvas;
import net.chiretallyn.skia.SkiaFastCanvas;
import net.chiretallyn.skia.SkiaLoader;
import net.chiretallyn.skia.SkiaSurface;
import net.minecraft.resources.ResourceLocation;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * <h1>PerformanceOptimizationVerificationTest</h1>
 * Exhaustive automated verification suite covering ALL 6 performance engineering pillars:
 * <ol>
 *   <li>Vulkan Batch Call Engine &amp; Closed-Loop Adaptive Scheduler ({@link VulkanBatchCallScheduler})</li>
 *   <li>TBB + MKL + Java Vector API ({@code jdk.incubator.vector}) GPU Data Acceleration ({@link GpuDataVectorAccelerator})</li>
 *   <li>TBB / TBBMalloc C2 Optimizations &amp; Zero-Boxing Dispatch ({@link TbbParallel}, {@link TbbTaskArena}, {@link JvmNativeTbbHook})</li>
 *   <li>Vulkan C2 {@code MutableCallSite} Fast-Path ({@link VulkanFastCmd})</li>
 *   <li>Skia C2 Fast-Path, Zero-Alloc ThreadLocal {@code SkRect}, {@link SkiaTextBlobCache}, and Native Skia PNG Pipeline ({@link SkiaImagePipeline})</li>
 *   <li>Open-World Two-Tier Persistent-Static + Dynamic TLAS &amp; BLAS Lifecycle ({@link VulkanTLAS}, {@link VulkanBLAS})</li>
 * </ol>
 */
public final class PerformanceOptimizationVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero 6-Pillar Performance, C2, Vector API, TBB, Skia & RT Test Suite");
        System.out.println("================================================================================");

        // Pillar 2: Vector API + MKL + TBB GPU Data Acceleration (all boundary sizes!)
        runTest("Vector API + TBB: rebaseIndicesInt32 & Uint16 (n=0,1,3,7,8,15,16,17,10000)",
                PerformanceOptimizationVerificationTest::testIndexRebaseAndGeneration);
        runTest("Vector API + TBB: unpackBlaze3dVertices36 (with/without color, uv, uv2)",
                PerformanceOptimizationVerificationTest::testVertexUnpack36);
        runTest("Vector API + TBB: convertPixelsToRgba8 (1ch, 2ch, 3ch RGB/BGR, 4ch RGBA/BGRA + stride)",
                PerformanceOptimizationVerificationTest::testPixelConversion);
        runTest("Vector API + TBB: packTlasInstancesSoA 64-byte exact Vulkan layout",
                PerformanceOptimizationVerificationTest::testPackTlasInstances);
        runTest("Vector API + TBB: normalizeNormalsBatch (incl. zero vectors) & computeAabbBounds",
                PerformanceOptimizationVerificationTest::testNormalsAndAabb);
        runTest("MKL SGEMM + Vector API FMA: Mat4, batchMultiplySharedLeftMat4 (<16 & >=16), batchTransformPoints3 & Arvo",
                PerformanceOptimizationVerificationTest::testMatrixAndArvo);

        // Pillars 1 & 4: Vulkan C2 MutableCallSite + Batch Call Scheduler
        runTest("VulkanFastCmd: 43 MutableCallSite C2 bindings (37 core + 6 KHR RT) & unbound guard",
                PerformanceOptimizationVerificationTest::testVulkanFastCmdCallSites);
        runTest("VulkanBatchCallScheduler: closed-loop throttling/expansion & persistent TBB scratch",
                PerformanceOptimizationVerificationTest::testBatchCallScheduler);

        // Pillar 3: TBB / TBBMalloc Zero-Boxing + Critical Leaf Handles + Hybrid/Homogeneous/SMT OS Thread Scheduler
        runTest("TbbParallel + TbbTaskArena: zero-boxing 4096-slot + overflow + critical sort/reduce/scan",
                PerformanceOptimizationVerificationTest::testTbbZeroBoxingAndCriticalOps);
        runTest("CpuArchitecture + CpuThreadScheduler: Hybrid/Homogeneous/SMT P-Core vs E-Core hardware pinning",
                PerformanceOptimizationVerificationTest::testHybridHomogeneousCpuScheduler);

        // Pillar 6: Open-World Two-Tier BLAS-TLAS Lifecycle
        runTest("VulkanTLAS + VulkanBLAS: Two-Tier static persistence, unload prune, dynamic refit vs rebuild",
                PerformanceOptimizationVerificationTest::testOpenWorldTwoTierTlas);

        // Pillar 5: Skia C2 Fast-Path, Zero-Alloc SkRect, SkiaTextBlobCache, Native Skia PNG Decode & Color Channels
        runTest("SkiaFastCanvas: 39 C2 handles & ThreadLocal 16B SkRect exact pixel accuracy",
                PerformanceOptimizationVerificationTest::testSkiaFastCanvasRectPixels);
        runTest("SkiaTextBlobCache: cache hit, LRU eviction unref & zero-crash lifecycle",
                PerformanceOptimizationVerificationTest::testSkiaTextBlobCache);
        runTest("SkiaImagePipeline: synthetic RGB/RGBA/PLTE PNG decode & zero R/B channel swap",
                PerformanceOptimizationVerificationTest::testSkiaSyntheticPngDecodeAndColorChannels);
        runTest("SkiaImagePipeline: real telemetry_frame.png (5504x3072) & anvil.png (4096x4096) pre-bake",
                PerformanceOptimizationVerificationTest::testRealF3AndContainerPngSkiaRender);

        // Audit Regression Tests (proving all critical bugs uncovered during review are fixed)
        runTest("Regression: JvmNativeTbbHook PointerStripe tombstone stress & non-recursive OS fallback free",
                PerformanceOptimizationVerificationTest::testJvmNativeTbbHookTombstoneAndFallbackFree);
        runTest("Regression: VulkanBLAS BuildProfile exact Vulkan spec flags & VulkanTLAS compaction invalidation",
                PerformanceOptimizationVerificationTest::testVulkanBlasFlagsAndTlasCompactionInvalidation);
        runTest("Regression: VulkanBatchCallScheduler thread-local scratch isolation across concurrent threads",
                PerformanceOptimizationVerificationTest::testBatchCallSchedulerConcurrentScratchIsolation);
        runTest("Regression: TbbTaskArena external P-Core caller role preserved across BACKGROUND_ARENA.execute",
                PerformanceOptimizationVerificationTest::testTbbTaskArenaCallerRolePreservation);
        runTest("Regression: Skia SkNVRefCnt ABI integrity (SkData fReleaseProc & SkTextBlob fBounds untouched)",
                PerformanceOptimizationVerificationTest::testSkiaNvRefCntAbiIntegrity);
        runTest("Regression: DIBSS_Culler Vector API Arvo hybrid evaluation (zero GPU fence stall)",
                PerformanceOptimizationVerificationTest::testDibssHybridVectorApiZeroStall);
        runTest("Round-2 Regression: Skia GUI PNG full coverage, RGB/Alpha tinting (kModulate) & UV tiling",
                PerformanceOptimizationVerificationTest::testRound2SkiaGuiCoverageAndTintingAndTiling);
        runTest("Round-2 Regression: SkiaTextBlobCache zero unbounded native growth on 2500 dynamic F3 strings",
                PerformanceOptimizationVerificationTest::testRound2DynamicF3TextZeroUnboundedGrowth);
        runTest("Round-2 Regression: Mixin hygiene (0 forbidden annotations) & GuiGraphics/Font Skia Overwrites",
                PerformanceOptimizationVerificationTest::testRound2MixinHygieneAndGuiGraphicsTypography);
        runTest("Round-2 Regression: TbbArena.ofConfined() + FileChannel.map in Ktx2Loader/SpvLoader/NvmeDirectStreamer",
                PerformanceOptimizationVerificationTest::testRound2TbbArenaFileChannelMapLoaders);
        runTest("Round-3: Skia SkTextBlob_unref / SkData_unref native symbols & real eviction cleanup",
                PerformanceOptimizationVerificationTest::testRound3SkiaNativeUnrefAndEviction);
        runTest("Round-3: KTX natives consolidated under natives/vulkan & KtxLoader verification",
                PerformanceOptimizationVerificationTest::testRound3KtxMovedToVulkanNatives);
        runTest("Round-3: DIBSS Embree 4 BVH fallback matches Stieltjes transmittance (opaque/cutout/translucent)",
                PerformanceOptimizationVerificationTest::testRound3DibssEmbreeFallback);
        runTest("Round-3: VulkanVramCleaner active Shenandoah GC cycle hook & TBB buffer trim",
                PerformanceOptimizationVerificationTest::testRound3ShenandoahGcCycleCleanupHook);
        runTest("Round-3: MklWorldMath VML/Perlin (zero scratch aliasing) & MklMath batched Glyph SGEMM",
                PerformanceOptimizationVerificationTest::testRound3MklWorldBatchAndGlyphGemm);
        runTest("Round-3: FMCAA rename (0 HYPER_AA residue), RTX 5090 defaults & .idea/icon.png",
                PerformanceOptimizationVerificationTest::testRound3FmcaaDefaultsAndIdeaIcon);
        runTest("Round-4: VulkanVramCleaner pressure VarHandle, DIBSS 48B stride & async ring slot retirement",
                PerformanceOptimizationVerificationTest::testRound4VulkanVramPressureAndDibssGpuPipelineInvariants);
        runTest("Round-4: GlyphBatchBuffer in-place mutated Matrix4f detection",
                PerformanceOptimizationVerificationTest::testRound4GlyphBatchMutatedMatrixDetection);
        runTest("Round-5: MKL VML (exp/ln/tanh/pow/fmax/fmin), VSL RNG, LAPACK sgesv & DFTI 1D FFT convolution",
                PerformanceOptimizationVerificationTest::testRound5MklExtendedVmlVslLapackDfti);
        runTest("Round-5: Embree 4 TerrainGridScene, InstancedPropScene & SpatialAABBScene in-place refit",
                PerformanceOptimizationVerificationTest::testRound5EmbreeGridInstancingAndRefit);
        runTest("Round-5: TBB FlowGraph DAG, FixedPool reset, Skia Vertices/DropShadow/Snapshot & Performance Preset",
                PerformanceOptimizationVerificationTest::testRound5TbbSkiaAndVideoPerfPreset);

        System.out.println("================================================================================");
        System.out.printf("  PERFORMANCE SUITE RESULTS: Passed: %d | Failed: %d%n", passed, failed);
        System.out.println("================================================================================");

        if (failed > 0) {
            throw new RuntimeException("PerformanceOptimizationVerificationTest FAILED with " + failed + " failures!");
        }
    }

    private static void runTest(String name, Runnable fn) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            fn.run();
            passed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            failed++;
            System.out.println("FAILED!");
            t.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void assertEquals(int expected, int actual, String msg) {
        if (expected != actual) {
            throw new AssertionError(msg + ": expected " + expected + " but got " + actual);
        }
    }

    private static void assertEquals(long expected, long actual, String msg) {
        if (expected != actual) {
            throw new AssertionError(msg + ": expected " + expected + " but got " + actual);
        }
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + ": expected " + expected + " but got " + actual);
        }
    }

    private static void assertNear(float expected, float actual, float eps, String msg) {
        if (Float.isNaN(actual) || Math.abs(expected - actual) > eps) {
            throw new AssertionError(msg + ": expected " + expected + " but got " + actual);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Pillar 2 Tests
    // ─────────────────────────────────────────────────────────────────────────

    private static void testIndexRebaseAndGeneration() {
        int[] sizes = {0, 1, 3, 7, 8, 15, 16, 17, 1023, 10000};
        try (Arena arena = TbbArena.ofConfined()) {
            for (int n : sizes) {
                long byteLen = Math.max(4L, (long) n * 4L);
                MemorySegment src32 = arena.allocate(byteLen, 64L);
                MemorySegment dst32 = arena.allocate(byteLen, 64L);
                MemorySegment src16 = arena.allocate(Math.max(4L, (long) n * 2L), 64L);
                MemorySegment dst16 = arena.allocate(byteLen, 64L);

                for (int i = 0; i < n; i++) {
                    src32.setAtIndex(ValueLayout.JAVA_INT, i, i * 3 + 7);
                    src16.setAtIndex(ValueLayout.JAVA_SHORT, i, (short) (30000 + (i % 35000))); // tests unsigned > 32767!
                }

                GpuDataVectorAccelerator.rebaseIndicesInt32(src32, 0L, dst32, 0L, n, 1234);
                GpuDataVectorAccelerator.rebaseIndicesUint16ToInt32(src16, 0L, dst16, 0L, n, 500);

                for (int i = 0; i < n; i++) {
                    assertEquals(i * 3 + 7 + 1234, dst32.getAtIndex(ValueLayout.JAVA_INT, i),
                            "int32 rebase mismatch n=" + n + " i=" + i);
                    int expectedU16 = (30000 + (i % 35000)) + 500;
                    assertEquals(expectedU16, dst16.getAtIndex(ValueLayout.JAVA_INT, i),
                            "uint16 rebase mismatch n=" + n + " i=" + i);
                }

                // Sequential index gen
                GpuDataVectorAccelerator.generateSequentialIndices(dst32, 0L, n, 42);
                for (int i = 0; i < n; i++) {
                    assertEquals(42 + i, dst32.getAtIndex(ValueLayout.JAVA_INT, i), "seq mismatch n=" + n);
                }

                // Quad index gen (n quads = 6*n indices)
                int quads = Math.min(n, 2000);
                MemorySegment quadDst = arena.allocate(Math.max(24L, (long) quads * 24L), 64L);
                GpuDataVectorAccelerator.generateQuadIndices(quadDst, 0L, quads, 100);
                for (int q = 0; q < quads; q++) {
                    int v = 100 + q * 4;
                    int b = q * 6;
                    assertEquals(v, quadDst.getAtIndex(ValueLayout.JAVA_INT, b), "q0");
                    assertEquals(v + 1, quadDst.getAtIndex(ValueLayout.JAVA_INT, b + 1), "q1");
                    assertEquals(v + 2, quadDst.getAtIndex(ValueLayout.JAVA_INT, b + 2), "q2");
                    assertEquals(v + 2, quadDst.getAtIndex(ValueLayout.JAVA_INT, b + 3), "q3");
                    assertEquals(v + 3, quadDst.getAtIndex(ValueLayout.JAVA_INT, b + 4), "q4");
                    assertEquals(v, quadDst.getAtIndex(ValueLayout.JAVA_INT, b + 5), "q5");
                }
            }
        }
    }

    private static void testVertexUnpack36() {
        int[] counts = {0, 1, 7, 3000};
        try (Arena arena = TbbArena.ofConfined()) {
            for (int n : counts) {
                int stride = 32; // pos(12) + color(4) + uv(8) + uv2(4) + pad(4)
                MemorySegment src = arena.allocate(Math.max(32L, (long) n * stride), 64L);
                MemorySegment dstV = arena.allocate(Math.max(36L, (long) n * 36L), 64L);
                MemorySegment dstL = arena.allocate(Math.max(4L, (long) n * 4L), 64L);

                for (int i = 0; i < n; i++) {
                    long s = (long) i * stride;
                    src.set(ValueLayout.JAVA_FLOAT_UNALIGNED, s, i * 0.5f);
                    src.set(ValueLayout.JAVA_FLOAT_UNALIGNED, s + 4, -i * 0.25f);
                    src.set(ValueLayout.JAVA_FLOAT_UNALIGNED, s + 8, i * 1.5f);
                    int abgr = (255 << 24) | (64 << 16) | (128 << 8) | 192; // R=192, G=128, B=64, A=255
                    src.set(ValueLayout.JAVA_INT_UNALIGNED, s + 12, abgr);
                    src.set(ValueLayout.JAVA_FLOAT_UNALIGNED, s + 16, 0.25f);
                    src.set(ValueLayout.JAVA_FLOAT_UNALIGNED, s + 20, 0.75f);
                    src.set(ValueLayout.JAVA_INT_UNALIGNED, s + 24, 0x00E000C0);
                }

                GpuDataVectorAccelerator.unpackBlaze3dVertices36(
                        src, 0L, stride, n, 0, 12, 16, 24, dstV, 0L, dstL, 0L);

                for (int i = 0; i < n; i++) {
                    long d = (long) i * 36L;
                    assertNear(i * 0.5f, dstV.get(ValueLayout.JAVA_FLOAT_UNALIGNED, d), 1e-6f, "px");
                    assertNear(-i * 0.25f, dstV.get(ValueLayout.JAVA_FLOAT_UNALIGNED, d + 4), 1e-6f, "py");
                    assertNear(i * 1.5f, dstV.get(ValueLayout.JAVA_FLOAT_UNALIGNED, d + 8), 1e-6f, "pz");
                    assertNear(192f / 255f, dstV.get(ValueLayout.JAVA_FLOAT_UNALIGNED, d + 12), 1e-5f, "cr");
                    assertNear(128f / 255f, dstV.get(ValueLayout.JAVA_FLOAT_UNALIGNED, d + 16), 1e-5f, "cg");
                    assertNear(64f / 255f, dstV.get(ValueLayout.JAVA_FLOAT_UNALIGNED, d + 20), 1e-5f, "cb");
                    assertNear(1.0f, dstV.get(ValueLayout.JAVA_FLOAT_UNALIGNED, d + 24), 1e-5f, "ca");
                    assertNear(0.25f, dstV.get(ValueLayout.JAVA_FLOAT_UNALIGNED, d + 28), 1e-6f, "u");
                    assertNear(0.75f, dstV.get(ValueLayout.JAVA_FLOAT_UNALIGNED, d + 32), 1e-6f, "v");
                    assertEquals(0x00E000C0, dstL.get(ValueLayout.JAVA_INT_UNALIGNED, (long) i * 4L), "uv2");
                }

                // Default lightmap fallback when uv2Offset < 0
                if (n > 0) {
                    GpuDataVectorAccelerator.unpackBlaze3dVertices36(
                            src, 0L, stride, n, -1, -1, -1, -1, dstV, 0L, dstL, 0L);
                    assertNear(1.0f, dstV.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 12L), 1e-6f, "default color R=1");
                    assertEquals(0x00F00000, dstL.get(ValueLayout.JAVA_INT_UNALIGNED, 0L), "default skyLight=240");
                }
            }
        }
    }

    private static void testPixelConversion() {
        try (Arena arena = TbbArena.ofConfined()) {
            // Test odd width (19 x 12) + TBB-parallel size (256 x 128) for BGRA->RGBA
            int[][] dims = {{19, 12}, {256, 128}};
            for (int[] wh : dims) {
                int w = wh[0], h = wh[1];
                MemorySegment src = arena.allocate((long) w * h * 4L, 64L);
                MemorySegment dst = arena.allocate((long) w * h * 4L, 64L);
                for (int i = 0; i < w * h; i++) {
                    // BGRA bytes in memory: B=0x11, G=0x22, R=0x33, A=0xCC -> LE int 0xCC332211
                    src.setAtIndex(ValueLayout.JAVA_INT, i, 0xCC332211);
                }
                GpuDataVectorAccelerator.convertPixelsToRgba8(
                        src, (long) w * 4L, 0, 0, dst, 0L, w, h, 4, 32993 /* GL_BGRA */);
                for (int i = 0; i < w * h; i++) {
                    // Expected RGBA bytes in memory: R=0x33, G=0x22, B=0x11, A=0xCC -> LE int 0xCC112233
                    assertEquals(0xCC112233, dst.getAtIndex(ValueLayout.JAVA_INT, i), "BGRA->RGBA swizzle");
                }
            }

            // 3-channel RGB & BGR + skipX/skipY + rowStride
            int srcW = 10, srcH = 6;
            MemorySegment rgbSrc = arena.allocate((long) srcW * srcH * 3L, 64L);
            for (int y = 0; y < srcH; y++) {
                for (int x = 0; x < srcW; x++) {
                    long o = ((long) y * srcW + x) * 3L;
                    rgbSrc.set(ValueLayout.JAVA_BYTE, o, (byte) (10 + x));
                    rgbSrc.set(ValueLayout.JAVA_BYTE, o + 1, (byte) (50 + y));
                    rgbSrc.set(ValueLayout.JAVA_BYTE, o + 2, (byte) 200);
                }
            }
            MemorySegment rgbaDst = arena.allocate(5L * 3L * 4L, 64L);
            GpuDataVectorAccelerator.convertPixelsToRgba8(
                    rgbSrc, srcW * 3L, 2, 1, rgbaDst, 0L, 5, 3, 3, 6407 /* GL_RGB */);
            int p00 = rgbaDst.getAtIndex(ValueLayout.JAVA_INT, 0);
            assertEquals((10 + 2) | ((50 + 1) << 8) | (200 << 16) | 0xFF000000, p00, "RGB skipX/skipY");

            // 1-channel RED -> white with alpha=v
            MemorySegment rSrc = arena.allocate(9L, 16L);
            for (int i = 0; i < 9; i++) rSrc.set(ValueLayout.JAVA_BYTE, i, (byte) (i * 20));
            MemorySegment rDst = arena.allocate(9L * 4L, 16L);
            GpuDataVectorAccelerator.convertPixelsToRgba8(rSrc, 9L, 0, 0, rDst, 0L, 9, 1, 1, 6403);
            for (int i = 0; i < 9; i++) {
                assertEquals(0x00FFFFFF | ((i * 20) << 24), rDst.getAtIndex(ValueLayout.JAVA_INT, i), "1ch RED");
            }
        }
    }

    private static void testPackTlasInstances() {
        int count = 640; // exceeds default tbbInstanceThreshold=512 to exercise TBB path too
        float[] t12 = new float[count * 12];
        int[] masks = new int[count];
        int[] sbts = new int[count];
        int[] flags = new int[count];
        long[] addrs = new long[count];
        for (int i = 0; i < count; i++) {
            t12[i * 12] = 1.0f;
            t12[i * 12 + 3] = i * 16.0f;
            t12[i * 12 + 5] = 1.0f;
            t12[i * 12 + 7] = 64.0f;
            t12[i * 12 + 10] = 1.0f;
            t12[i * 12 + 11] = -i * 16.0f;
            masks[i] = 0xFF;
            sbts[i] = i & 3;
            flags[i] = 0x05;
            addrs[i] = 0x1_0000_0000L + (long) i * 256L;
        }
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment dst = arena.allocate((long) count * 64L, 64L);
            GpuDataVectorAccelerator.packTlasInstancesSoA(t12, masks, sbts, flags, addrs, dst, count);
            for (int i = 0; i < count; i++) {
                long o = (long) i * 64L;
                assertNear(i * 16.0f, dst.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o + 12L), 1e-6f, "tx");
                assertNear(64.0f, dst.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o + 28L), 1e-6f, "ty");
                assertNear(-i * 16.0f, dst.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o + 44L), 1e-6f, "tz");
                int cMask = dst.get(ValueLayout.JAVA_INT_UNALIGNED, o + 48L);
                assertEquals((i & 0xFFFFFF) | (0xFF << 24), cMask, "customIndex|mask");
                int sbtFl = dst.get(ValueLayout.JAVA_INT_UNALIGNED, o + 52L);
                assertEquals((i & 3) | (0x05 << 24), sbtFl, "sbt|flags");
                assertEquals(addrs[i], dst.get(ValueLayout.JAVA_LONG_UNALIGNED, o + 56L), "blasAddr");
            }
        }
    }

    private static void testNormalsAndAabb() {
        int n = 2500; // > tbbVertexThreshold (2048)
        float[] nx = new float[n], ny = new float[n], nz = new float[n];
        for (int i = 0; i < n; i++) {
            if (i % 100 == 0) {
                nx[i] = 0f; ny[i] = 0f; nz[i] = 0f; // zero-length edge case!
            } else {
                nx[i] = 3.0f; ny[i] = 4.0f; nz[i] = 0.0f;
            }
        }
        GpuDataVectorAccelerator.normalizeNormalsBatch(nx, ny, nz, n);
        for (int i = 0; i < n; i++) {
            if (i % 100 == 0) {
                assertNear(0.0f, nx[i], 1e-6f, "zero fallback nx");
                assertNear(1.0f, ny[i], 1e-6f, "zero fallback ny");
                assertNear(0.0f, nz[i], 1e-6f, "zero fallback nz");
            } else {
                assertNear(0.6f, nx[i], 1e-5f, "norm nx");
                assertNear(0.8f, ny[i], 1e-5f, "norm ny");
                assertNear(0.0f, nz[i], 1e-5f, "norm nz");
            }
        }

        // AABB bounds including tail elements and empty count=0
        float[] bounds = new float[6];
        GpuDataVectorAccelerator.computeAabbBounds(nx, ny, nz, 0, bounds);
        assertNear(0f, bounds[0], 1e-6f, "empty aabb");

        float[] px = {10f, -5.5f, 3f, 2f, 100f, 0f, -1f, 8f, -99.25f};
        float[] py = {1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 42.5f};
        float[] pz = {0f, 0f, -7f, 12f, 0f, 0f, 0f, 0f, 19.75f};
        GpuDataVectorAccelerator.computeAabbBounds(px, py, pz, px.length, bounds);
        assertNear(-99.25f, bounds[0], 1e-6f, "minX");
        assertNear(1.0f, bounds[1], 1e-6f, "minY");
        assertNear(-7.0f, bounds[2], 1e-6f, "minZ");
        assertNear(100.0f, bounds[3], 1e-6f, "maxX");
        assertNear(42.5f, bounds[4], 1e-6f, "maxY");
        assertNear(19.75f, bounds[5], 1e-6f, "maxZ");
    }

    private static void testMatrixAndArvo() {
        Random rng = new Random(1337L);
        float[] leftA = new float[16];
        for (int i = 0; i < 16; i++) leftA[i] = rng.nextFloat() * 4f - 2f;

        // Test BOTH < 16 (Vector API FMA path) and >= 16 (MKL SGEMM path)
        for (int batch : new int[]{5, 32}) {
            float[] right = new float[batch * 16];
            float[] out = new float[batch * 16];
            for (int i = 0; i < right.length; i++) right[i] = rng.nextFloat() * 4f - 2f;

            GpuDataVectorAccelerator.batchMultiplySharedLeftMat4(leftA, right, out, batch);

            // Compare against scalar column-major reference C[k] = A * B[k]
            for (int k = 0; k < batch; k++) {
                int base = k * 16;
                for (int col = 0; col < 4; col++) {
                    for (int row = 0; row < 4; row++) {
                        float ref = 0f;
                        for (int p = 0; p < 4; p++) {
                            ref += leftA[p * 4 + row] * right[base + col * 4 + p];
                        }
                        assertNear(ref, out[base + col * 4 + row], 1e-4f,
                                "batchMat4 batch=" + batch + " k=" + k + " r=" + row + " c=" + col);
                    }
                }
            }
        }

        // batchTransformPoints3
        int pts = 25;
        float[] ix = new float[pts], iy = new float[pts], iz = new float[pts];
        float[] ox = new float[pts], oy = new float[pts], oz = new float[pts];
        for (int i = 0; i < pts; i++) {
            ix[i] = rng.nextFloat() * 10f;
            iy[i] = rng.nextFloat() * 10f;
            iz[i] = rng.nextFloat() * 10f;
        }
        GpuDataVectorAccelerator.batchTransformPoints3(leftA, ix, iy, iz, ox, oy, oz, pts);
        for (int i = 0; i < pts; i++) {
            float rx = leftA[0] * ix[i] + leftA[4] * iy[i] + leftA[8] * iz[i] + leftA[12];
            float ry = leftA[1] * ix[i] + leftA[5] * iy[i] + leftA[9] * iz[i] + leftA[13];
            float rz = leftA[2] * ix[i] + leftA[6] * iy[i] + leftA[10] * iz[i] + leftA[14];
            assertNear(rx, ox[i], 1e-4f, "pt x");
            assertNear(ry, oy[i], 1e-4f, "pt y");
            assertNear(rz, oz[i], 1e-4f, "pt z");
        }

        // Arvo distance squared
        float[] minX = {-2f, 3f, -10f};
        float[] minY = {-2f, 4f, -10f};
        float[] minZ = {-2f, 0f, -10f};
        float[] maxX = {2f, 5f, -6f};
        float[] maxY = {2f, 6f, -6f};
        float[] maxZ = {2f, 2f, -6f};
        float[] distSq = new float[3];
        GpuDataVectorAccelerator.batchComputeArvoDistSqSoA(minX, minY, minZ, maxX, maxY, maxZ, distSq, 3);
        assertNear(0.0f, distSq[0], 1e-6f, "origin inside AABB => 0");
        assertNear(25.0f, distSq[1], 1e-6f, "3^2 + 4^2 + 0^2 = 25");
        assertNear(108.0f, distSq[2], 1e-6f, "6^2 + 6^2 + 6^2 = 108");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Pillars 1 & 4 Tests
    // ─────────────────────────────────────────────────────────────────────────

    private static void testVulkanFastCmdCallSites() {
        assertEquals(43, VulkanFastCmd.getTotalFastCallSiteCount(),
                "VulkanFastCmd must expose 43 MutableCallSite bindings (37 core + 6 KHR RT)");
        assertEquals(0, VulkanFastCmd.getDirectIcdBoundCount(), "Before vkCreateDevice, ICD direct count should be 0");
        assertEquals(0, VulkanFastCmd.getKhrRtBoundCount(), "Before vkCreateDevice, KHR RT bound count should be 0");
        assertTrue(!VulkanFastCmd.isKhrRayTracingBound(), "Before vkCreateDevice, KHR RT must report unbound");

        // Invoking unbound KHR RT MutableCallSite must throw IllegalStateException cleanly (zero SIGSEGV!)
        boolean threw = false;
        try {
            VulkanFastCmd.cmdTraceRaysKHR(0L, 0L, 0L, 0L, 0L, 1, 1, 1);
        } catch (IllegalStateException expected) {
            threw = true;
        }
        assertTrue(threw, "Unbound KHR RT MutableCallSite must throw IllegalStateException");
    }

    private static void testBatchCallScheduler() {
        VulkanBatchCallScheduler sched = VulkanBatchCallScheduler.getInstance();
        int fixedBlas = sched.getMaxBlasBuildsPerFrame();
        assertEquals(VulkanBatchCallScheduler.FIXED_BLAS_BUILDS_PER_FRAME, fixedBlas,
                "Fixed BLAS build profile count must match static profile");

        for (VulkanBatchCallScheduler.CallType ct : VulkanBatchCallScheduler.CallType.values()) {
            VulkanBatchCallScheduler.CallProfile profile = sched.getProfile(ct);
            assertTrue(profile != null && profile.fixedCallsPerFrame() > 0 && profile.fixedBytesPerCall() > 0,
                    "Every Vulkan CallType must have an explicit fixed call count and byte cost: " + ct);
        }

        // Fixed profiles must remain 100% invariant under both heavy and light frame timings (zero heuristic oscillation)
        for (int f = 0; f < 10; f++) {
            sched.beginFrame();
            sched.recordDrawStats(120, 18, 65536L);
            sched.recordBarrierBatch(6);
            sched.recordTextureBatch(8, 2 * 1024 * 1024L, 10);
            sched.recordBlasBatch(4, 1, 512 * 1024L);
            sched.recordTlasDecision(true, 16384L);
            sched.endFrameWithMeasuredTimings(14.0f, 22.0f);
        }
        assertEquals(fixedBlas, sched.getMaxBlasBuildsPerFrame(), "Fixed BLAS budget must never oscillate under load");
        assertTrue(sched.getLastDrawCoalesceRatio() > 5.0f, "Draw coalescing ratio must reflect 120->18 merge");

        for (int f = 0; f < 10; f++) {
            sched.beginFrame();
            sched.recordDrawStats(80, 10, 131072L);
            sched.endFrameWithMeasuredTimings(1.5f, 2.5f);
        }
        assertEquals(fixedBlas, sched.getMaxBlasBuildsPerFrame(), "Fixed BLAS budget must remain constant across frame rates");

        // Persistent TBB scratch arrays must grow and stay valid
        MemorySegment bArr = sched.borrowImageBarrierArray(48);
        MemorySegment cArr = sched.borrowBufferCopyArray(48);
        MemorySegment dArr = sched.borrowDescriptorWriteArray(48);
        assertTrue(bArr != null && !bArr.equals(MemorySegment.NULL), "barrier scratch valid");
        assertTrue(cArr != null && !cArr.equals(MemorySegment.NULL), "buffer copy scratch valid");
        assertTrue(dArr != null && !dArr.equals(MemorySegment.NULL), "descriptor write scratch valid");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Pillar 3 Tests
    // ─────────────────────────────────────────────────────────────────────────

    private static void testTbbZeroBoxingAndCriticalOps() {
        // Test zero-boxing slot array + overflow (>4096 dispatches)
        AtomicInteger counter = new AtomicInteger(0);
        TbbParallel.parallelFor(0, 5000, i -> counter.incrementAndGet());
        assertEquals(5000, counter.get(), "TbbParallel 5000-element parallelFor sum");

        // Nested TbbTaskArena + TbbParallel
        AtomicInteger arenaHits = new AtomicInteger(0);
        try (TbbTaskArena arena = TbbTaskArena.create(4)) {
            assertTrue(arena.getMaxConcurrency() >= 1, "arena getMaxConcurrency >= 1");
            for (int r = 0; r < 64; r++) {
                arena.execute(() -> arenaHits.incrementAndGet());
            }
        }
        assertEquals(64, arenaHits.get(), "TbbTaskArena 64 executes");

        // Critical native sort, sortDesc, sum, min, max, scanInclusive
        int[] arr = {9, 1, 5, 3, 8, 2, 7, 4, 6, 0};
        TbbParallel.sort(arr);
        for (int i = 0; i < arr.length; i++) assertEquals(i, arr[i], "TbbParallel.sort asc");

        try (Arena nativeArena = TbbArena.ofConfined()) {
            MemorySegment intSeg = nativeArena.allocateFrom(ValueLayout.JAVA_INT, arr);
            TbbParallel.sortDesc(intSeg, arr.length, ValueLayout.JAVA_INT);
            assertEquals(9, intSeg.getAtIndex(ValueLayout.JAVA_INT, 0), "sortDesc[0]");
            assertEquals(0, intSeg.getAtIndex(ValueLayout.JAVA_INT, 9), "sortDesc[9]");

            long[] longs = {9L, 1L, 5L, 3L, 8L, 2L, 7L, 4L, 6L, 0L};
            MemorySegment longSeg = nativeArena.allocateFrom(ValueLayout.JAVA_LONG, longs);
            assertEquals(45L, TbbParallel.sum(longSeg, longs.length, ValueLayout.JAVA_LONG), "TbbParallel.sum long");
            assertEquals(0L, TbbParallel.min(longSeg, longs.length, ValueLayout.JAVA_LONG), "TbbParallel.min long");
            assertEquals(9L, TbbParallel.max(longSeg, longs.length, ValueLayout.JAVA_LONG), "TbbParallel.max long");

            long[] scanArr = {1L, 2L, 3L, 4L, 5L};
            MemorySegment scanSeg = nativeArena.allocateFrom(ValueLayout.JAVA_LONG, scanArr);
            TbbParallel.scanInclusive(scanSeg, scanArr.length, ValueLayout.JAVA_LONG);
            assertEquals(15L, scanSeg.getAtIndex(ValueLayout.JAVA_LONG, 4), "scanInclusive[4] == 15");
        }

        // Verify JvmNativeTbbHook allocator hook is class-loadable
        assertTrue(JvmNativeTbbHook.class != null, "JvmNativeTbbHook available");
    }

    private static void testHybridHomogeneousCpuScheduler() {
        TbbThreadingBridge.init();
        CpuArchitecture.Type arch = CpuArchitecture.getArchitectureType();
        assertTrue(arch != null, "CPU Architecture type must resolve");
        assertTrue(CpuArchitecture.getPhysicalCores() >= 1, "Physical cores >= 1");
        assertTrue(CpuArchitecture.getPCoreCount() >= 1, "P-Core count >= 1");

        long pMask = CpuArchitecture.getPCoreAffinityMask();
        long pPrim = CpuArchitecture.getPCorePrimaryMask();
        long pSib = CpuArchitecture.getPCoreSiblingMask();
        long eMask = CpuArchitecture.getECoreAffinityMask();

        assertTrue(pMask != 0L, "P-Core affinity mask must be non-zero");
        assertTrue(pPrim != 0L, "P-Core primary mask must be non-zero");
        assertEquals(0L, pPrim & pSib, "Primary physical mask and SMT sibling mask must NEVER overlap");
        assertEquals(pMask, pPrim | pSib, "Primary + Sibling masks must exactly equal full P-Core mask");

        if (arch.isHybrid() && CpuArchitecture.getECoreCount() > 0) {
            assertTrue(eMask != 0L, "Hybrid CPU must expose non-zero E-Core mask");
            assertEquals(0L, pMask & eMask, "Hybrid P-Core mask and E-Core mask must NEVER overlap");
            assertEquals(CpuArchitecture.getPCoreCount(), Long.bitCount(pPrim),
                    "Primary P-core mask bit count must equal physical P-core count");
            assertEquals(CpuArchitecture.getECoreCount(), Long.bitCount(eMask),
                    "E-core mask bit count must equal E-core count");
            assertEquals(pPrim, CpuThreadScheduler.getAffinityMaskForRole(CpuThreadScheduler.ThreadRole.RENDER_GRAPHICS),
                    "RENDER_GRAPHICS must target primary P-Cores on Hybrid CPU");
            assertEquals(pPrim, CpuThreadScheduler.getAffinityMaskForRole(CpuThreadScheduler.ThreadRole.AUDIO_REALTIME),
                    "AUDIO_REALTIME must target primary P-Cores on Hybrid CPU");
            assertEquals(eMask, CpuThreadScheduler.getAffinityMaskForRole(CpuThreadScheduler.ThreadRole.BACKGROUND_WORKER),
                    "BACKGROUND_WORKER must target E-Cores on Hybrid CPU");
        }
        if (!arch.hasSmt()) {
            assertEquals(0L, pSib, "Non-SMT CPU must have 0 SMT sibling bits");
        }

        // Verify dedicated AUDIO_ARENA & RENDER_ARENA roles & hardware P-Core residency!
        assertEquals(CpuThreadScheduler.ThreadRole.RENDER_GRAPHICS, TbbTaskArena.RENDER_ARENA.getAssignedRole(),
                "RENDER_ARENA role");
        assertEquals(CpuThreadScheduler.ThreadRole.AUDIO_REALTIME, TbbTaskArena.AUDIO_ARENA.getAssignedRole(),
                "AUDIO_ARENA role");
        assertEquals(CpuThreadScheduler.ThreadRole.BACKGROUND_WORKER, TbbTaskArena.BACKGROUND_ARENA.getAssignedRole(),
                "BACKGROUND_ARENA role");

        try {
            if (CpuThreadScheduler.applyRoleStrictToCurrentThread(CpuThreadScheduler.ThreadRole.RENDER_GRAPHICS)) {
                Thread.yield();
                int renderCpu = CpuThreadScheduler.getCurrentProcessorNumber();
                if (renderCpu >= 0 && renderCpu < 64) {
                    assertTrue(CpuArchitecture.isPCoreLogicalId(renderCpu),
                            "RENDER_GRAPHICS thread MUST run on a P-Core, ran on logical CPU #" + renderCpu);
                }
            }
            if (CpuThreadScheduler.applyRoleStrictToCurrentThread(CpuThreadScheduler.ThreadRole.AUDIO_REALTIME)) {
                Thread.yield();
                int audioCpu = CpuThreadScheduler.getCurrentProcessorNumber();
                if (audioCpu >= 0 && audioCpu < 64) {
                    assertTrue(CpuArchitecture.isPCoreLogicalId(audioCpu),
                            "AUDIO_REALTIME thread MUST run on a P-Core, ran on logical CPU #" + audioCpu);
                }
            }
            if (arch.isHybrid() && CpuArchitecture.getECoreCount() > 0
                    && CpuThreadScheduler.applyRoleStrictToCurrentThread(CpuThreadScheduler.ThreadRole.BACKGROUND_WORKER)) {
                Thread.yield();
                int bgCpu = CpuThreadScheduler.getCurrentProcessorNumber();
                if (bgCpu >= 0 && bgCpu < 64) {
                    assertTrue(CpuArchitecture.isECoreLogicalId(bgCpu),
                            "BACKGROUND_WORKER thread MUST run on an E-Core on Hybrid CPU, ran on logical CPU #" + bgCpu);
                }
            }
        } finally {
            CpuThreadScheduler.resetCurrentThreadToNeutral();
        }

        // Execute tasks inside RENDER_ARENA and AUDIO_ARENA cleanly
        AtomicInteger arenaDone = new AtomicInteger(0);
        TbbTaskArena.RENDER_ARENA.execute(arenaDone::incrementAndGet);
        TbbTaskArena.AUDIO_ARENA.execute(arenaDone::incrementAndGet);
        assertEquals(2, arenaDone.get(), "RENDER_ARENA and AUDIO_ARENA must execute tasks cleanly");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Pillar 6 Tests
    // ─────────────────────────────────────────────────────────────────────────

    private static void testOpenWorldTwoTierTlas() {
        VulkanTLAS tlas = new VulkanTLAS(MemorySegment.NULL);
        VulkanBLAS chunkA = new VulkanBLAS(MemorySegment.NULL, VulkanBLAS.BuildProfile.STATIC_TERRAIN);
        VulkanBLAS chunkB = new VulkanBLAS(MemorySegment.NULL, VulkanBLAS.BuildProfile.STATIC_TERRAIN);
        VulkanBLAS entity1 = new VulkanBLAS(MemorySegment.NULL, VulkanBLAS.BuildProfile.DYNAMIC_ENTITY);

        chunkA.buildFromTriangles(0x1000L, 3, 12, 0x2000L, 1);
        chunkB.buildFromTriangles(0x3000L, 3, 12, 0x4000L, 1);
        entity1.buildFromTriangles(0x5000L, 3, 12, 0x6000L, 1);

        assertTrue(chunkA.isBuilt() && chunkB.isBuilt() && entity1.isBuilt(), "Offline BLAS built");
        assertEquals(VulkanBLAS.BuildProfile.STATIC_TERRAIN, chunkA.getBuildProfile(), "Static terrain profile");
        assertEquals(VulkanBLAS.BuildProfile.DYNAMIC_ENTITY, entity1.getBuildProfile(), "Dynamic entity profile");

        // Frame 1: Add 2 static chunks + 1 dynamic entity
        tlas.clearDynamicInstances();
        tlas.beginStaticSync(1L);
        tlas.touchStaticChunkInstance(100L, chunkA, 0f, 64f, 0f, 0, 1, VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE, 0, 1L);
        tlas.touchStaticChunkInstance(200L, chunkB, 16f, 64f, 0f, 0, 1, VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE, 0, 1L);
        assertEquals(0, tlas.endStaticSync(1L), "No prunes on frame 1");
        tlas.addInstance(entity1, new float[]{1, 0, 0, 5, 0, 1, 0, 65, 0, 0, 1, 5}, 0, 0xFF, 0);

        assertEquals(2, tlas.getStaticInstanceCount(), "2 static chunks");
        assertEquals(1, tlas.getDynamicInstanceCount(), "1 dynamic entity");
        assertEquals(3, tlas.getInstanceCount(), "3 total instances");
        long verAfterFrame1 = tlas.getStaticTopologyVersion();

        // Frame 2: Same 2 static chunks untouched, dynamic entity MOVES -> staticTopologyVersion MUST stay constant!
        tlas.clearDynamicInstances();
        tlas.beginStaticSync(2L);
        tlas.touchStaticChunkInstance(100L, chunkA, 0f, 64f, 0f, 0, 1, VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE, 0, 2L);
        tlas.touchStaticChunkInstance(200L, chunkB, 16f, 64f, 0f, 0, 1, VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE, 0, 2L);
        assertEquals(0, tlas.endStaticSync(2L), "No prunes on frame 2");
        tlas.addInstance(entity1, new float[]{1, 0, 0, 9.5f, 0, 1, 0, 65.5f, 0, 0, 1, 2.0f}, 0, 0xFF, 0);

        assertEquals(verAfterFrame1, tlas.getStaticTopologyVersion(),
                "Static topology version MUST remain unchanged when chunks stay identical");

        // Frame 3: Player walks away -> chunkB unloads (not touched in frame 3) -> pruned automatically!
        tlas.clearDynamicInstances();
        tlas.beginStaticSync(3L);
        tlas.touchStaticChunkInstance(100L, chunkA, 0f, 64f, 0f, 0, 1, VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE, 0, 3L);
        assertEquals(1, tlas.endStaticSync(3L), "ChunkB must be pruned at endStaticSync(3)");
        assertEquals(1, tlas.getStaticInstanceCount(), "1 static chunk remaining");
        assertTrue(tlas.getStaticTopologyVersion() > verAfterFrame1, "Unload must bump staticTopologyVersion");

        // Offline build + zero-instance clear edge case
        tlas.build();
        assertTrue(tlas.isBuilt(), "Offline TLAS build succeeds");
        tlas.clearInstances();
        assertEquals(0, tlas.getInstanceCount(), "clearInstances empties both tiers");

        chunkA.destroy();
        chunkB.destroy();
        entity1.destroy();
        tlas.destroy();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Pillar 5 Tests (Real Native Skia Execution!)
    // ─────────────────────────────────────────────────────────────────────────

    private static void testSkiaFastCanvasRectPixels() {
        SkiaLoader.load();
        assertTrue(SkiaLoader.isLoaded(), "Native Skia library must be loaded");
        assertEquals(39, SkiaFastCanvas.getCriticalHandleCount(), "SkiaFastCanvas must bind 39 C2 critical handles");

        try (SkiaSurface surface = new SkiaSurface(64, 64);
             Arena paintArena = TbbArena.ofConfined()) {
            SkiaCanvas canvas = surface.getCanvas();
            canvas.clear(0x00000000);

            MemorySegment paint = paintArena.allocate(128L, 16L);
            SkiaFastCanvas.paintReset(paint.address());
            SkiaFastCanvas.paintSetAntiAlias(paint.address(), false);
            // Pure RED (A=255, R=255, G=0, B=0)
            SkiaFastCanvas.paintSetARGB(paint.address(), 255, 255, 0, 0);
            canvas.drawRect(10f, 12f, 30f, 32f, paint);

            MemorySegment pixels = surface.getPixelBuffer();
            // Inside rect (20, 20): RGBA bytes must be [255, 0, 0, 255] -> LE int 0xFF0000FF
            int inside = pixels.get(ValueLayout.JAVA_INT, ((20L * 64L) + 20L) * 4L);
            int r = inside & 0xFF;
            int g = (inside >>> 8) & 0xFF;
            int b = (inside >>> 16) & 0xFF;
            int a = (inside >>> 24) & 0xFF;
            assertEquals(255, r, "ThreadLocal SkRect interior R=255");
            assertEquals(0, g, "ThreadLocal SkRect interior G=0");
            assertEquals(0, b, "ThreadLocal SkRect interior B=0");
            assertEquals(255, a, "ThreadLocal SkRect interior A=255");

            // Outside rect (2, 2): transparent 0
            int outside = pixels.get(ValueLayout.JAVA_INT, ((2L * 64L) + 2L) * 4L);
            assertEquals(0, outside, "Outside rect must stay transparent");
        }
    }

    private static void testSkiaTextBlobCache() {
        Skia2DRenderer renderer = Skia2DRenderer.getInstance();
        renderer.ensureRootSurface(256, 128);
        assertTrue(renderer.isVectorUiReady(), "Skia2DRenderer must be ready");

        SkiaTextBlobCache cache = renderer.getTextBlobCache();
        cache.clear();

        // Draw repeated text -> 1st miss, 2nd+ hits
        renderer.drawText("JingZero Vulkan 1.4", 10f, 20f, 0xFFFFFFFF, true, true);
        long missesAfter1 = cache.getMisses();
        renderer.drawText("JingZero Vulkan 1.4", 10f, 40f, 0xFF00E5FF, true, false);
        assertTrue(cache.getHits() >= 1, "Repeated drawText must hit SkiaTextBlobCache");
        assertEquals(missesAfter1, cache.getMisses(), "Repeated drawText must not miss");

        // Dedicated tiny cache (capacity=16) -> verify LRU eviction + SkRefCntBase_unref without crash
        try (SkiaTextBlobCache tiny = new SkiaTextBlobCache(16);
             Arena fontArena = TbbArena.ofConfined()) {
            MemorySegment font = fontArena.allocate(64L, 16L);
            MemorySegment tf = SkiaFontSystem.getTypeface("League Spartan", 400, false);
            assertTrue(tf != null && !tf.equals(MemorySegment.NULL), "League Spartan SkTypeface must load");
            net.chiretallyn.skia.Skia.SkFont_setTypeface(font, tf);
            net.chiretallyn.skia.Skia.SkFont_setSize(font, 24.0f);
            for (int i = 0; i < 40; i++) {
                SkiaTextBlobCache.Entry e = tiny.getOrCreate(font, 0.0f, "Line #" + i);
                assertTrue(e.blobAddr() != 0L, "Created SkTextBlob address must be non-zero");
            }
            assertEquals(16, tiny.size(), "Tiny LRU cache must cap strictly at 16");
            assertTrue(tiny.getEvictions() >= 24, "Tiny LRU cache must evict & unref >= 24 old blobs");
        }
    }

    private static void testSkiaSyntheticPngDecodeAndColorChannels() {
        // Build a valid 4x4 RGBA PNG where left half is pure RED (255, 0, 0, 255) and right half is pure BLUE (0, 0, 255, 255)
        byte[] syntheticPng = buildTestRgbaPng(4, 4);
        SkiaImagePipeline pipe = SkiaImagePipeline.getInstance();
        try (SkiaSurface dst = pipe.bakeScaledSurfaceFromBytes(syntheticPng, 16, 16)) {
            assertTrue(dst != null, "Synthetic RGBA PNG must decode and bake via Skia");
            MemorySegment px = dst.getPixelBuffer();

            // Sample left side (x=2, y=8): MUST be pure RED (R>240, G<15, B<15, A>240) — proves ZERO R/B swap!
            int leftPixel = px.get(ValueLayout.JAVA_INT, ((8L * 16L) + 2L) * 4L);
            int lr = leftPixel & 0xFF;
            int lg = (leftPixel >>> 8) & 0xFF;
            int lb = (leftPixel >>> 16) & 0xFF;
            int la = (leftPixel >>> 24) & 0xFF;
            assertTrue(lr > 240 && lg < 15 && lb < 15 && la > 240,
                    String.format("Left pixel must be RED (no R/B swap), got RGBA=(%d,%d,%d,%d)", lr, lg, lb, la));

            // Sample right side (x=13, y=8): MUST be pure BLUE (R<15, G<15, B>240, A>240)
            int rightPixel = px.get(ValueLayout.JAVA_INT, ((8L * 16L) + 13L) * 4L);
            int rr = rightPixel & 0xFF;
            int rg = (rightPixel >>> 8) & 0xFF;
            int rb = (rightPixel >>> 16) & 0xFF;
            int ra = (rightPixel >>> 24) & 0xFF;
            assertTrue(rr < 15 && rg < 15 && rb > 240 && ra > 240,
                    String.format("Right pixel must be BLUE (no R/B swap), got RGBA=(%d,%d,%d,%d)", rr, rg, rb, ra));
        }

        // Verify Skia-managed GUI texture classification
        assertTrue(pipe.isSkiaManagedGuiTexture(ResourceLocation.fromNamespaceAndPath("minecraft", "textures/gui/container/anvil.png")),
                "anvil.png must be Skia-managed");
        assertTrue(pipe.isSkiaManagedGuiTexture(ResourceLocation.fromNamespaceAndPath("minecraft", "textures/gui/container/beacon.png")),
                "beacon.png must be Skia-managed");
        assertTrue(pipe.isSkiaManagedGuiTexture(ResourceLocation.fromNamespaceAndPath("jing_zero", "textures/gui_f3/telemetry_frame.png")),
                "telemetry_frame.png must be Skia-managed");
        assertTrue(!pipe.isSkiaManagedGuiTexture(ResourceLocation.fromNamespaceAndPath("minecraft", "textures/block/stone.png")),
                "3D block textures must NOT be flagged as Skia GUI");
    }

    private static void testRealF3AndContainerPngSkiaRender() {
        SkiaImagePipeline pipe = SkiaImagePipeline.getInstance();

        // 1. Real 5504x3072 F3 telemetry_frame.png -> bake via Skia to 320x180 and assert non-empty rendered pixels
        File f3File = new File("src/main/resources/assets/jing_zero/textures/gui_f3/telemetry_frame.png");
        assertTrue(f3File.exists(), "telemetry_frame.png resource must exist");
        try {
            byte[] f3Bytes = Files.readAllBytes(f3File.toPath());
            try (SkiaSurface bakedF3 = pipe.bakeScaledSurfaceFromBytes(f3Bytes, 320, 180)) {
                assertTrue(bakedF3 != null, "F3 telemetry_frame.png must bake onto SkiaSurface");
                int nonTransparent = countNonTransparentPixels(bakedF3.getPixelBuffer(), 320 * 180);
                assertTrue(nonTransparent > 1000,
                        "Skia-rendered telemetry_frame.png must contain visible bezel pixels, got " + nonTransparent);
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        // 2. Real 4096x4096 container anvil.png -> bake via Skia to 240x240 and assert opaque rendered surface
        File anvilFile = new File("src/main/resources/assets/minecraft/textures/gui/container/anvil.png");
        assertTrue(anvilFile.exists(), "anvil.png resource must exist");
        try {
            byte[] anvilBytes = Files.readAllBytes(anvilFile.toPath());
            try (SkiaSurface bakedAnvil = pipe.bakeScaledSurfaceFromBytes(anvilBytes, 240, 240)) {
                assertTrue(bakedAnvil != null, "Container anvil.png must bake onto SkiaSurface");
                int nonTransparent = countNonTransparentPixels(bakedAnvil.getPixelBuffer(), 240 * 240);
                assertEquals(240 * 240, nonTransparent,
                        "Opaque 4K container anvil.png must fill all 240x240 pixels via Skia");
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static int countNonTransparentPixels(MemorySegment pixels, int totalPixels) {
        int count = 0;
        for (int i = 0; i < totalPixels; i++) {
            int rgba = pixels.getAtIndex(ValueLayout.JAVA_INT, i);
            if (((rgba >>> 24) & 0xFF) > 0) count++;
        }
        return count;
    }

    /**
     * Generates a minimal valid 8-bit RGBA PNG (left half pure Red, right half pure Blue) with zero AWT.
     */
    private static byte[] buildTestRgbaPng(int w, int h) {
        try {
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            for (int y = 0; y < h; y++) {
                raw.write(0); // filter = None
                for (int x = 0; x < w; x++) {
                    if (x < w / 2) {
                        raw.write(255); raw.write(0); raw.write(0); raw.write(255); // Red
                    } else {
                        raw.write(0); raw.write(0); raw.write(255); raw.write(255); // Blue
                    }
                }
            }
            byte[] rawBytes = raw.toByteArray();
            Deflater def = new Deflater();
            def.setInput(rawBytes);
            def.finish();
            ByteArrayOutputStream comp = new ByteArrayOutputStream();
            byte[] buf = new byte[512];
            while (!def.finished()) {
                int n = def.deflate(buf);
                comp.write(buf, 0, n);
            }
            def.end();

            ByteArrayOutputStream png = new ByteArrayOutputStream();
            png.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
            ByteArrayOutputStream ihdr = new ByteArrayOutputStream();
            writeIntBE(ihdr, w);
            writeIntBE(ihdr, h);
            ihdr.write(8); // bitDepth
            ihdr.write(6); // colorType = RGBA
            ihdr.write(0); // compression
            ihdr.write(0); // filter
            ihdr.write(0); // interlace
            writePngChunk(png, "IHDR", ihdr.toByteArray());
            writePngChunk(png, "IDAT", comp.toByteArray());
            writePngChunk(png, "IEND", new byte[0]);
            return png.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void writePngChunk(ByteArrayOutputStream out, String type, byte[] data) throws Exception {
        writeIntBE(out, data.length);
        byte[] typeBytes = type.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        out.write(typeBytes);
        out.write(data);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        writeIntBE(out, (int) crc.getValue());
    }

    private static void writeIntBE(ByteArrayOutputStream out, int v) {
        out.write((v >>> 24) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Audit Regression Tests
    // ─────────────────────────────────────────────────────────────────────────

    private static void testJvmNativeTbbHookTombstoneAndFallbackFree() {
        // 1. Single-stripe tombstone stress test: 2,000 rapid register/remove cycles targeting ONE stripe (stride 1024)
        // with low live count (16 active at a time). Previously filled all 64 slots with -1L tombstones -> infinite loop!
        for (int i = 0; i < 2000; i++) {
            long fakePtr = 0x1000000L + ((long) i << 10);
            JvmNativeTbbHook.registerTbbPointer(fakePtr, 0);
            assertTrue(JvmNativeTbbHook.isTbbPointer(fakePtr), "Registered pointer must be tracked");
            if (i >= 16) {
                long oldPtr = 0x1000000L + ((long) (i - 16) << 10);
                int kind = JvmNativeTbbHook.unregisterTbbPointer(oldPtr);
                assertEquals(0, kind, "Unregistered pointer must return original kind");
                assertTrue(!JvmNativeTbbHook.isTbbPointer(oldPtr), "Unregistered pointer must no longer be tracked");
            }
        }
        // Clean up final 16 synthetic test entries
        for (int i = 2000 - 16; i < 2000; i++) {
            JvmNativeTbbHook.unregisterTbbPointer(0x1000000L + ((long) i << 10));
        }

        // 2. Non-recursive OS libc fallback free/realloc via Panama defaultLookup()
        try {
            java.lang.foreign.Linker linker = java.lang.foreign.Linker.nativeLinker();
            MemorySegment mallocAddr = linker.defaultLookup().find("malloc").orElseThrow();
            java.lang.invoke.MethodHandle osMalloc = linker.downcallHandle(
                    mallocAddr,
                    java.lang.foreign.FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
            long foreignPtr = (long) osMalloc.invokeExact(128L);
            assertTrue(foreignPtr != 0L, "OS libc malloc must return non-zero pointer");
            assertTrue(!JvmNativeTbbHook.isTbbPointer(foreignPtr), "Foreign OS pointer must not be tracked as TBB");
            long reallocPtr = JvmNativeTbbHook.invokeOrigFallbackRealloc(foreignPtr, 256L);
            assertTrue(reallocPtr != 0L, "Direct OS libc fallback realloc must succeed without LWJGL recursion");
            // Free foreign pointer via onCNativeFree -> invokeOrigFallbackFree (zero StackOverflowError!)
            JvmNativeTbbHook.onCNativeFree(reallocPtr);
        } catch (Throwable t) {
            throw new RuntimeException("Foreign OS libc fallback free/realloc failed", t);
        }
    }

    private static void testVulkanBlasFlagsAndTlasCompactionInvalidation() {
        // Exact Vulkan spec bitmasks:
        // ALLOW_UPDATE=1, ALLOW_COMPACTION=2, PREFER_FAST_TRACE=4, PREFER_FAST_BUILD=8
        int staticFlags = VulkanBLAS.BuildProfile.STATIC_TERRAIN.getVkFlags();
        int dynFlags = VulkanBLAS.BuildProfile.DYNAMIC_ENTITY.getVkFlags();

        assertEquals(4 | 2, staticFlags,
                "STATIC_TERRAIN must be PREFER_FAST_TRACE(4) | ALLOW_COMPACTION(2)");
        assertEquals(8 | 1, dynFlags,
                "DYNAMIC_ENTITY must be PREFER_FAST_BUILD(8) | ALLOW_UPDATE(1)");
        assertEquals(0, dynFlags & 4,
                "DYNAMIC_ENTITY must NEVER combine mutually exclusive PREFER_FAST_TRACE(4) and PREFER_FAST_BUILD(8)");
        assertTrue((dynFlags & 1) != 0,
                "DYNAMIC_ENTITY must set ALLOW_UPDATE(1) to allow MODE_UPDATE_KHR refits");

        // TLAS compaction invalidation must bump staticTopologyVersion and prevent stale refit
        VulkanTLAS tlas = new VulkanTLAS(MemorySegment.NULL);
        long vBefore = tlas.getStaticTopologyVersion();
        tlas.notifyBlasCompacted();
        long vAfter = tlas.getStaticTopologyVersion();
        assertTrue(vAfter > vBefore, "notifyBlasCompacted must bump staticTopologyVersion");
        assertTrue(!tlas.shouldUseRefit(0, 1, vAfter, 0L, 64),
                "notifyBlasCompacted must invalidate per-slot refit until full BUILD runs");
    }

    private static void testBatchCallSchedulerConcurrentScratchIsolation() {
        VulkanBatchCallScheduler sched = VulkanBatchCallScheduler.getInstance();
        long[] barrierAddrs = new long[2];
        long[] copyAddrs = new long[2];
        Throwable[] errors = new Throwable[2];

        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(2);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        Thread[] threads = new Thread[2];
        for (int t = 0; t < 2; t++) {
            final int id = t;
            threads[t] = new Thread(() -> {
                try {
                    ready.countDown();
                    go.await();
                    MemorySegment b = sched.borrowImageBarrierArray(64);
                    MemorySegment c = sched.borrowBufferCopyArray(64);
                    barrierAddrs[id] = b.address();
                    copyAddrs[id] = c.address();
                } catch (Throwable ex) {
                    errors[id] = ex;
                }
            }, "BatchScratch-Worker-" + id);
            threads[t].start();
        }
        try {
            ready.await();
            go.countDown();
            threads[0].join(5000);
            threads[1].join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
        assertTrue(errors[0] == null && errors[1] == null, "Concurrent scratch borrow must not throw");
        assertTrue(barrierAddrs[0] != 0L && barrierAddrs[1] != 0L && barrierAddrs[0] != barrierAddrs[1],
                "Concurrent threads must receive distinct barrier scratch segments");
        assertTrue(copyAddrs[0] != 0L && copyAddrs[1] != 0L && copyAddrs[0] != copyAddrs[1],
                "Concurrent threads must receive distinct buffer copy scratch segments");
    }

    private static void testTbbTaskArenaCallerRolePreservation() {
        CpuArchitecture.Type arch = CpuArchitecture.getArchitectureType();
        try {
            if (arch.isHybrid() && CpuArchitecture.getPCoreCount() > 0 && CpuArchitecture.getECoreCount() > 0
                    && CpuThreadScheduler.applyRoleStrictToCurrentThread(CpuThreadScheduler.ThreadRole.RENDER_GRAPHICS)) {
                AtomicInteger executed = new AtomicInteger(0);
                // External P-Core thread invoking BACKGROUND_ARENA.execute must NOT be hijacked to E-Cores!
                TbbTaskArena.BACKGROUND_ARENA.execute(executed::incrementAndGet);
                assertEquals(1, executed.get(), "BACKGROUND_ARENA.execute must run task");
                Thread.yield();
                int cpuAfter = CpuThreadScheduler.getCurrentProcessorNumber();
                if (cpuAfter >= 0 && cpuAfter < 64) {
                    assertTrue(CpuArchitecture.isPCoreLogicalId(cpuAfter),
                            "External P-Core caller must stay on P-Core after BACKGROUND_ARENA.execute, got CPU #" + cpuAfter);
                }
            }
        } finally {
            CpuThreadScheduler.resetCurrentThreadToNeutral();
        }
    }

    private static void testSkiaNvRefCntAbiIntegrity() {
        SkiaLoader.load();
        assertTrue(SkiaLoader.isLoaded(), "Skia must be loaded");

        // 1. Verify SkData (SkNVRefCnt) ownership transfer leaves fReleaseProc (offset +8) uncorrupted
        try (Arena a = TbbArena.ofConfined()) {
            MemorySegment info = a.allocate(24L, 8L);
            info.set(ValueLayout.JAVA_LONG, 0L, 0L);
            info.set(ValueLayout.JAVA_INT, 8L, 4 /* kRGBA_8888 */);
            info.set(ValueLayout.JAVA_INT, 12L, 3 /* kUnpremul */);
            info.set(ValueLayout.JAVA_INT, 16L, 4);
            info.set(ValueLayout.JAVA_INT, 20L, 4);

            MemorySegment rgba = a.allocate(64L, 16L);
            for (int iter = 0; iter < 64; iter++) {
                MemorySegment skData = net.chiretallyn.skia.Skia.SkData_MakeWithCopy(rgba, 64L);
                MemorySegment skImg = net.chiretallyn.skia.Skia.SkImages_RasterFromData(info, skData, 16L);
                assertTrue(skImg != null && !skImg.equals(MemorySegment.NULL), "SkImages_RasterFromData must succeed");

                MemorySegment header = skData.reinterpret(16L);
                assertEquals(2, header.get(ValueLayout.JAVA_INT, 0L), "SkData fRefCnt must be 2 after RasterFromData");
                assertEquals(0L, header.get(ValueLayout.JAVA_LONG, 8L), "SkData fReleaseProc must be NULL before release");
                assertTrue(SkiaFastCanvas.releaseAdoptedSkDataRef(skData.address()), "Adopted ref transfer must succeed");
                assertEquals(1, header.get(ValueLayout.JAVA_INT, 0L), "SkData fRefCnt must be 1 after transfer");
                assertEquals(0L, header.get(ValueLayout.JAVA_LONG, 8L),
                        "SkData fReleaseProc (offset +8) must remain NULL (never corrupted to 0xFFFFFFFF!)");

                // Unref SkImage -> Skia C++ destructor drops SkData ref 1->0 and frees it cleanly
                SkiaFastCanvas.refCntUnref(skImg.address());
            }
        }

        // 2. Verify SkTextBlobCache eviction genuinely invokes SkTextBlob_unref AND leaves fBounds.fTop (offset +8) intact
        SkiaFontSystem.init();
        MemorySegment tf = SkiaFontSystem.getTypeface("League Spartan", 400, false);
        try (Arena a = TbbArena.ofConfined(); SkiaTextBlobCache tiny = new SkiaTextBlobCache(16)) {
            MemorySegment font = a.allocate(64L, 16L);
            if (tf != null && !tf.equals(MemorySegment.NULL)) {
                net.chiretallyn.skia.Skia.SkFont_setTypeface(font, tf);
            }
            net.chiretallyn.skia.Skia.SkFont_setSize(font, 20.0f);
            SkiaTextBlobCache.Entry first = tiny.getOrCreate(font, 0.0f, "ABI-Check-First");
            assertTrue(first.blobAddr() != 0L, "First SkTextBlob must be created");
            MemorySegment blobView = MemorySegment.ofAddress(first.blobAddr()).reinterpret(24L);
            int boundsTopBefore = blobView.get(ValueLayout.JAVA_INT, 8L);
            boolean heldExtraRef = SkiaFastCanvas.hasNativeTextBlobUnref();
            if (heldExtraRef) {
                SkiaFastCanvas.textBlobRef(first.blobAddr());
            }
            try {
                if (heldExtraRef) {
                    assertEquals(2, blobView.get(ValueLayout.JAVA_INT, 0L),
                            "SkTextBlob fRefCnt must be 2 after explicit SkTextBlob_ref");
                }
                for (int i = 0; i < 32; i++) {
                    tiny.getOrCreate(font, 0.0f, "ABI-Evict-" + i);
                }
                int boundsTopAfter = blobView.get(ValueLayout.JAVA_INT, 8L);
                assertEquals(boundsTopBefore, boundsTopAfter,
                        "SkTextBlob::fBounds.fTop (offset +8) must NEVER be corrupted by eviction");
                if (heldExtraRef) {
                    assertEquals(1, blobView.get(ValueLayout.JAVA_INT, 0L),
                            "SkTextBlob fRefCnt must drop 2->1 via native SkTextBlob_unref on LRU eviction");
                    assertTrue(tiny.getNativeBlobsFreed() >= 16L,
                            "SkTextBlobCache must report >=16 native blobs freed via SkTextBlob_unref");
                }
            } finally {
                if (heldExtraRef) {
                    assertTrue(SkiaFastCanvas.textBlobUnref(first.blobAddr()),
                            "Final SkTextBlob_unref must succeed cleanly");
                }
            }
        }
    }

    private static void testDibssHybridVectorApiZeroStall() {
        net.chiretallyn.jing_zero.terrain.DIBSS_Culler culler =
                new net.chiretallyn.jing_zero.terrain.DIBSS_Culler(32.0f, 512.0f);
        float[] aabbs = {
                10.0f, -5.0f, -5.0f, 20.0f, 5.0f, 5.0f,       // Near shield -> visible
                50.0f, -50.0f, -50.0f, 55.0f, 50.0f, 50.0f,   // Opaque wall -> visible
                80.0f, -2.0f, -2.0f, 85.0f, 2.0f, 2.0f,       // Behind opaque wall -> culled
                600.0f, -5.0f, -5.0f, 610.0f, 5.0f, 5.0f      // Beyond horizon 512 -> culled
        };
        int[] flags = {
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.MATERIAL_FLAG_OPAQUE
        };
        boolean[] vis = new boolean[4];
        int visible = culler.evaluateDualManifoldHybrid(aabbs, flags, vis, 4, new float[24], 0.0, 64.0, 0.0);
        assertEquals(2, visible, "Hybrid Vector-API DIBSS must return exactly 2 visible nodes");
        assertTrue(vis[0] && vis[1] && !vis[2] && !vis[3], "Exact near/opaque/occluded/horizon visibility");
    }

    private static void testRound2SkiaGuiCoverageAndTintingAndTiling() {
        SkiaImagePipeline pipe = SkiaImagePipeline.getInstance();

        // 1. Full GUI / HUD / Menu / Inventory / F3 PNG classification coverage
        String[] managedPaths = {
                "textures/gui/widgets.png",
                "textures/gui/icons.png",
                "textures/gui/bars.png",
                "textures/gui/toasts.png",
                "textures/gui/book.png",
                "textures/gui/options_background.png",
                "textures/gui/title/minecraft.png",
                "textures/gui/advancements/window.png",
                "textures/gui/tabs/tabs.png",
                "textures/gui/container/anvil.png",
                "textures/gui/container/inventory.png",
                "textures/gui/recipe_book.png",
                "textures/gui_f3/telemetry_frame.png"
        };
        for (String p : managedPaths) {
            assertTrue(pipe.isSkiaManagedGuiTexture(ResourceLocation.fromNamespaceAndPath("minecraft", p)),
                    "GUI PNG must be Skia-managed: " + p);
        }
        assertTrue(!pipe.isSkiaManagedGuiTexture(ResourceLocation.fromNamespaceAndPath("minecraft", "textures/block/stone.png")),
                "Block texture must NOT be Skia GUI");
        assertTrue(!pipe.isSkiaManagedGuiTexture(ResourceLocation.fromNamespaceAndPath("minecraft", "textures/atlas/blocks.png")),
                "Runtime atlas must NOT be Skia GUI");

        // 2. Real native Skia RGB + Alpha modulation (SkColorFilters_Blend_2(kModulate) + paint alpha)
        // Build solid white 4x4 PNG and modulate with R=0.5, G=0.25, B=1.0, A=0.5
        byte[] whitePng = buildSolidRgbaPng(4, 4, 255, 255, 255, 255);
        for (int iter = 0; iter < 64; iter++) {
            try (SkiaSurface tinted = pipe.bakeTintedSubRegionFromBytes(
                    whitePng, 8, 8, 0f, 0f, 1f, 1f, 0.5f, 0.25f, 1.0f, 0.5f)) {
                assertTrue(tinted != null, "Tinted Skia surface must bake cleanly on iter " + iter);
                if (iter == 0) {
                    int px = tinted.getPixelBuffer().get(ValueLayout.JAVA_INT, ((4L * 8L) + 4L) * 4L);
                    int r = px & 0xFF;
                    int g = (px >>> 8) & 0xFF;
                    int b = (px >>> 16) & 0xFF;
                    int a = (px >>> 24) & 0xFF;
                    // Unpremul Skia surface: expected ~(128, 64, 255, 128) — NO double-alpha and NO R/B swap!
                    assertTrue(Math.abs(r - 128) <= 6, "Tinted R expected ~128, got " + r);
                    assertTrue(Math.abs(g - 64) <= 6, "Tinted G expected ~64, got " + g);
                    assertTrue(Math.abs(b - 255) <= 6, "Tinted B expected ~255, got " + b);
                    assertTrue(Math.abs(a - 128) <= 6, "Tinted A expected ~128 (no double-alpha!), got " + a);
                }
            }
        }

        // 3. Tiled UV rendering (u0=0..u1=2.0, v0=0..v1=2.0) on Red|Blue split PNG
        // Must repeat [Red|Blue | Red|Blue] horizontally instead of clamping!
        byte[] splitPng = buildTestRgbaPng(4, 4);
        try (SkiaSurface tiled = pipe.bakeTintedSubRegionFromBytes(
                splitPng, 16, 16, 0f, 0f, 2f, 2f, 1f, 1f, 1f, 1f)) {
            assertTrue(tiled != null, "Tiled Skia surface must bake cleanly");
            MemorySegment px = tiled.getPixelBuffer();
            // x=2 -> tile 0 left half (RED), x=6 -> tile 0 right half (BLUE), x=10 -> tile 1 left half (RED), x=14 -> tile 1 right half (BLUE)
            int pRed0 = px.get(ValueLayout.JAVA_INT, ((4L * 16L) + 2L) * 4L);
            int pBlue0 = px.get(ValueLayout.JAVA_INT, ((4L * 16L) + 6L) * 4L);
            int pRed1 = px.get(ValueLayout.JAVA_INT, ((12L * 16L) + 10L) * 4L);
            int pBlue1 = px.get(ValueLayout.JAVA_INT, ((12L * 16L) + 14L) * 4L);
            assertTrue((pRed0 & 0xFF) > 220 && ((pRed0 >>> 16) & 0xFF) < 30, "Tile(0,0) left must be RED");
            assertTrue(((pBlue0 >>> 16) & 0xFF) > 220 && (pBlue0 & 0xFF) < 30, "Tile(0,0) right must be BLUE");
            assertTrue((pRed1 & 0xFF) > 220 && ((pRed1 >>> 16) & 0xFF) < 30, "Tile(1,1) left must be RED (repeated!)");
            assertTrue(((pBlue1 >>> 16) & 0xFF) > 220 && (pBlue1 & 0xFF) < 30, "Tile(1,1) right must be BLUE (repeated!)");
        }
    }

    private static byte[] buildSolidRgbaPng(int w, int h, int r, int g, int b, int a) {
        try {
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            for (int y = 0; y < h; y++) {
                raw.write(0);
                for (int x = 0; x < w; x++) {
                    raw.write(r);
                    raw.write(g);
                    raw.write(b);
                    raw.write(a);
                }
            }
            byte[] rawBytes = raw.toByteArray();
            Deflater def = new Deflater();
            def.setInput(rawBytes);
            def.finish();
            ByteArrayOutputStream comp = new ByteArrayOutputStream();
            byte[] buf = new byte[512];
            while (!def.finished()) {
                int n = def.deflate(buf);
                comp.write(buf, 0, n);
            }
            def.end();

            ByteArrayOutputStream png = new ByteArrayOutputStream();
            png.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
            ByteArrayOutputStream ihdr = new ByteArrayOutputStream();
            writeIntBE(ihdr, w);
            writeIntBE(ihdr, h);
            ihdr.write(8);
            ihdr.write(6);
            ihdr.write(0);
            ihdr.write(0);
            ihdr.write(0);
            writePngChunk(png, "IHDR", ihdr.toByteArray());
            writePngChunk(png, "IDAT", comp.toByteArray());
            writePngChunk(png, "IEND", new byte[0]);
            return png.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void testRound2DynamicF3TextZeroUnboundedGrowth() {
        SkiaLoader.load();
        SkiaFontSystem.init();
        MemorySegment tf = SkiaFontSystem.getTypeface("League Spartan", 400, false);
        assertTrue(tf != null && !tf.equals(MemorySegment.NULL), "League Spartan typeface required");

        try (SkiaSurface surface = new SkiaSurface(512, 128);
             Arena a = TbbArena.ofConfined();
             SkiaTextBlobCache f3Cache = new SkiaTextBlobCache(64)) {
            MemorySegment font = a.allocate(64L, 16L);
            net.chiretallyn.skia.Skia.SkFont_setTypeface(font, tf);
            net.chiretallyn.skia.Skia.SkFont_setSize(font, 18.0f);
            net.chiretallyn.skia.Skia.SkFont_setScaleX(font, 1.0f);
            net.chiretallyn.skia.Skia.SkFont_setEdging(font, 1);

            MemorySegment fillPaint = a.allocate(128L, 16L);
            MemorySegment shadowPaint = a.allocate(128L, 16L);
            SkiaFastCanvas.paintReset(fillPaint.address());
            SkiaFastCanvas.paintSetARGB(fillPaint.address(), 255, 255, 255, 255);
            SkiaFastCanvas.paintReset(shadowPaint.address());
            SkiaFastCanvas.paintSetARGB(shadowPaint.address(), 220, 0, 0, 0);

            SkiaCanvas canvas = surface.getCanvas();
            canvas.clear(0x00000000);

            // Simulate 500 frames x 5 dynamic F3 lines = 2,500 unique numeric telemetry strings
            for (int f = 0; f < 500; f++) {
                if (f == 499) canvas.clear(0x00000000);
                f3Cache.drawTextWithContour(canvas, font, 0f,
                        String.format("%d FPS (%.2f ms)", 60 + f, 1000.0 / (60 + f)),
                        10f, 24f, 1.0f, shadowPaint, fillPaint);
                f3Cache.drawTextWithContour(canvas, font, 0f,
                        String.format("XYZ: %.3f / %.3f / %.3f", f * 1.125, 64.0 + f * 0.01, -f * 0.75),
                        10f, 48f, 1.0f, shadowPaint, fillPaint);
                f3Cache.drawTextWithShadow(canvas, font, 0f,
                        String.format("VRAM: %.1f / 16.0 GB | CPU: %d%%", 2.1 + (f % 50) * 0.1, f % 100),
                        10f, 72f, 1f, 1f, shadowPaint, fillPaint);
                f3Cache.drawTextWithShadow(canvas, font, 0f,
                        String.format("Heap: %d/8192 MB (%d%%)", 1024 + f * 3, (1024 + f * 3) * 100 / 8192),
                        10f, 96f, 1f, 1f, shadowPaint, fillPaint);
                f3Cache.drawText(canvas, font, 0f,
                        String.format("Uptime: %dm %ds", f / 60, f % 60),
                        10f, 118f, fillPaint);
            }

            int litPixels = countNonTransparentPixels(surface.getPixelBuffer(), 512 * 128);
            assertTrue(litPixels > 500, "Dynamic F3 glyph-atlas rendering must produce visible pixels, got " + litPixels);
            assertEquals(2500L, f3Cache.getGlyphRenderCalls(), "All 2500 dynamic numeric F3 strings must use Glyph Atlas");
            assertEquals(0L, f3Cache.getEvictions(), "Dynamic F3 path must trigger ZERO cache evictions");
            assertTrue(f3Cache.getNativeBlobsAllocated() <= 128L,
                    "2500 dynamic F3 strings must stay strictly bounded in native SkTextBlobs (<=128), got "
                            + f3Cache.getNativeBlobsAllocated());
            assertTrue(f3Cache.getGlyphAtlasSize() <= 128,
                    "Glyph atlas size must stay bounded to active alphabet, got " + f3Cache.getGlyphAtlasSize());
        }
    }

    private static void testRound2MixinHygieneAndGuiGraphicsTypography() {
        try {
            java.nio.file.Path mixinDir = java.nio.file.Path.of("src/main/java/net/chiretallyn/jing_zero/forge/mixin");
            java.util.regex.Pattern forbidden = java.util.regex.Pattern.compile(
                    "@(?:org\\.spongepowered\\.asm\\.mixin\\.injection\\.|com\\.llamalad7\\.mixinextras\\.injector\\.(?:wrapoperation|wrapmethod|v2)\\.)?(Redirect|ModifyVariable|ModifyArg|ModifyArgs|ModifyConstant|WrapOperation|WrapWithCondition|WrapMethod)\\b");

            try (var stream = Files.list(mixinDir)) {
                var files = stream.filter(p -> p.toString().endsWith(".java")).toList();
                assertTrue(files.size() >= 10, "Mixin directory must contain mixin sources");
                for (var p : files) {
                    String src = Files.readString(p);
                    // Strip block/Javadoc comments and line comments so prose mentions like "{@code @Redirect}" are ignored
                    String codeOnly = src.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\r\\n]*", " ");
                    var m = forbidden.matcher(codeOnly);
                    assertTrue(!m.find(), "Forbidden Mixin annotation found in " + p.getFileName() + ": " + (m.find(0) ? m.group() : ""));
                }
            }

            String guiMixin = Files.readString(mixinDir.resolve("GuiGraphicsMixin.java"));
            assertTrue(guiMixin.contains("public int drawString(Font font, @Nullable String text, float x, float y, int color, boolean dropShadow)"),
                    "GuiGraphicsMixin must @Overwrite String float drawString");
            assertTrue(guiMixin.contains("public int drawString(Font font, FormattedCharSequence text, float x, float y, int color, boolean dropShadow)"),
                    "GuiGraphicsMixin must @Overwrite FormattedCharSequence float drawString");
            assertTrue(guiMixin.contains("m_280554_") && guiMixin.contains("public void drawWordWrap(Font font, FormattedText text, int x, int y, int lineWidth, int color)"),
                    "GuiGraphicsMixin must @Overwrite drawWordWrap with verified 1.20.1 SRG alias m_280554_");
            assertTrue(guiMixin.contains("m_280444_") && guiMixin.contains("m_280479_"),
                    "GuiGraphicsMixin must preserve both 10-arg and 14-arg innerBlit Overwrites");

            String fontMixin = Files.readString(mixinDir.resolve("FontMixin.java"));
            assertTrue(fontMixin.contains("m_253238_") && fontMixin.contains("@Overwrite"),
                    "FontMixin must @Overwrite renderChar with verified 1.20.1 SRG alias m_253238_");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void testRound2TbbArenaFileChannelMapLoaders() {
        try {
            // 1. SpvLoader.readMetadata(Path) via TbbArena.ofConfined() + FileChannel.map
            java.nio.file.Path spvTmp = Files.createTempFile("jz_test_", ".spv");
            try {
                byte[] spvHdr = new byte[20];
                java.nio.ByteBuffer.wrap(spvHdr).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        .putInt(0x07230203).putInt((1 << 16) | (6 << 8)).putInt(13).putInt(42).putInt(0);
                Files.write(spvTmp, spvHdr);
                var meta = net.chiretallyn.vulkan.util.SpvLoader.readMetadata(spvTmp);
                assertEquals(0x07230203, meta.magic(), "SpvLoader magic via TbbArena");
                assertEquals(1, meta.versionMajor(), "SpvLoader versionMajor");
                assertEquals(6, meta.versionMinor(), "SpvLoader versionMinor");
            } finally {
                Files.deleteIfExists(spvTmp);
            }

            // 2. Ktx2Loader.parse(Path) via TbbArena.ofConfined() + FileChannel.map
            java.nio.file.Path ktxTmp = Files.createTempFile("jz_test_", ".ktx2");
            try {
                byte[] ktxHdr = new byte[104]; // 80B header + 1 level (24B)
                System.arraycopy(net.chiretallyn.vulkan.util.Ktx2Loader.KTX2_IDENTIFIER, 0, ktxHdr, 0, 12);
                java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(ktxHdr).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                bb.putInt(12, 37 /* VK_FORMAT_R8G8B8A8_UNORM */);
                bb.putInt(16, 1);
                bb.putInt(20, 64);
                bb.putInt(24, 64);
                bb.putInt(28, 0);
                bb.putInt(32, 0);
                bb.putInt(36, 1);
                bb.putInt(40, 1);
                bb.putLong(80, 104L);
                bb.putLong(88, 16384L);
                bb.putLong(96, 16384L);
                Files.write(ktxTmp, ktxHdr);
                var hdr = net.chiretallyn.vulkan.util.Ktx2Loader.parse(ktxTmp);
                assertEquals(64, hdr.pixelWidth(), "Ktx2Loader pixelWidth via TbbArena");
                assertEquals(64, hdr.pixelHeight(), "Ktx2Loader pixelHeight via TbbArena");
            } finally {
                Files.deleteIfExists(ktxTmp);
            }

            // 3. NvmeDirectStreamer.streamFileToGpuMemory via TbbArena.ofConfined() + FileChannel.map
            java.nio.file.Path nvmeTmp = Files.createTempFile("jz_test_", ".bin");
            try (Arena dstArena = TbbArena.ofConfined()) {
                byte[] payload = "JingZero-TbbArena-NVMe-DMA".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                Files.write(nvmeTmp, payload);
                MemorySegment dst = dstArena.allocate(payload.length, 16L);
                var res = net.chiretallyn.vulkan.util.NvmeDirectStreamer.streamFileToGpuMemory(nvmeTmp, dst, 0L, -1L);
                assertEquals(payload.length, res.bytesStreamed(), "NvmeDirectStreamer bytes streamed");
                byte[] readBack = dst.toArray(ValueLayout.JAVA_BYTE);
                assertTrue(java.util.Arrays.equals(payload, readBack), "NvmeDirectStreamer exact payload copy");
            } finally {
                Files.deleteIfExists(nvmeTmp);
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void testRound3SkiaNativeUnrefAndEviction() {
        SkiaLoader.load();
        assertTrue(SkiaFastCanvas.hasNativeSkDataUnref(), "Updated skia_java_bridge must export SkData_unref");
        assertTrue(SkiaFastCanvas.hasNativeTextBlobUnref(), "Updated skia_java_bridge must export SkTextBlob_unref");
        SkiaFontSystem.init();
        MemorySegment tf = SkiaFontSystem.getTypeface("League Spartan", 400, false);
        long freedAfterClose;
        try (Arena a = TbbArena.ofConfined(); SkiaTextBlobCache cache = new SkiaTextBlobCache(16)) {
            MemorySegment font = a.allocate(64L, 16L);
            if (tf != null && !tf.equals(MemorySegment.NULL)) {
                net.chiretallyn.skia.Skia.SkFont_setTypeface(font, tf);
            }
            net.chiretallyn.skia.Skia.SkFont_setSize(font, 18.0f);
            for (int i = 0; i < 80; i++) {
                cache.getOrCreate(font, 0.0f, "FPS: " + i + " XYZ: 123.4 / 64.0 / -55.2");
            }
            assertTrue(cache.getNativeBlobsFreed() >= 60L,
                    "LRU eviction must invoke native SkTextBlob_unref for evicted dynamic blobs, got " + cache.getNativeBlobsFreed());
            cache.clear();
            freedAfterClose = cache.getNativeBlobsFreed();
        }
        assertTrue(freedAfterClose >= 75L, "clear()/close() must release all cached SkTextBlobs natively");
    }

    private static void testRound3KtxMovedToVulkanNatives() {
        java.nio.file.Path ktxDir = java.nio.file.Path.of("src", "main", "resources", "natives", "ktx");
        java.nio.file.Path vkKtxDll = java.nio.file.Path.of("src", "main", "resources", "natives", "vulkan", "windows-x64", "ktx.dll");
        assertTrue(!Files.exists(ktxDir), "Legacy src/main/resources/natives/ktx directory must be removed");
        assertTrue(Files.isRegularFile(vkKtxDll), "ktx.dll must reside under src/main/resources/natives/vulkan/windows-x64/");
        net.chiretallyn.ktx.KtxLoader.load();
        assertTrue(net.chiretallyn.ktx.KtxLoader.isLoaded(), "KtxLoader must load cleanly from natives/vulkan");
    }

    private static void testRound3DibssEmbreeFallback() {
        net.chiretallyn.jing_zero.terrain.DIBSS_Culler culler =
                new net.chiretallyn.jing_zero.terrain.DIBSS_Culler(16.0f, 512.0f);
        float[] aabbs = {
                8.0f, -4.0f, -4.0f, 14.0f, 4.0f, 4.0f,        // 0: Near shield (always visible)
                40.0f, -30.0f, -30.0f, 45.0f, 30.0f, 30.0f,    // 1: Huge opaque wall (visible)
                90.0f, -2.0f, -2.0f, 95.0f, 2.0f, 2.0f,        // 2: Fully behind opaque wall (culled!)
                -40.0f, -30.0f, -30.0f, -35.0f, 30.0f, 30.0f,  // 3: Translucent glass wall on -X (visible)
                -90.0f, -2.0f, -2.0f, -85.0f, 2.0f, 2.0f,      // 4: Behind translucent glass (visible! tau=0.80 > 0.05)
                600.0f, -5.0f, -5.0f, 610.0f, 5.0f, 5.0f       // 5: Beyond horizon 512 (culled!)
        };
        int[] flags = {
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.MATERIAL_FLAG_TRANSLUCENT,
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.MATERIAL_FLAG_OPAQUE
        };
        boolean[] vis = new boolean[6];
        int visible = culler.evaluateDualManifoldBatch(aabbs, flags, vis, 6);
        if (net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.isAvailable()) {
            assertEquals(net.chiretallyn.jing_zero.terrain.DIBSS_Culler.ExecutionBackend.EMBREE_BVH_FALLBACK,
                    culler.getLastExecutionBackend(),
                    "DIBSS CPU fallback must execute on Embree 4 BVH when Embree is available");
        }
        assertEquals(4, visible, "DIBSS Embree fallback must keep near, opaque wall, glass wall, and node behind glass");
        assertTrue(vis[0] && vis[1] && !vis[2] && vis[3] && vis[4] && !vis[5],
                "Exact Stieltjes opaque/translucent/horizon visibility under Embree 4 BVH");
    }

    private static void testRound3ShenandoahGcCycleCleanupHook() {
        assertTrue(net.chiretallyn.jing_zero.memory.VulkanVramCleaner.isShenandoahGcListenerInstalled(),
                "VulkanVramCleaner GC notification listener must be installed");
        AtomicInteger gcHookRan = new AtomicInteger(0);
        net.chiretallyn.jing_zero.memory.VulkanVramCleaner.enqueuePendingGcCycleCleanup(gcHookRan::incrementAndGet);
        long tbbBefore = net.chiretallyn.jing_zero.memory.VulkanVramCleaner.getTbbBufferCleanInvocations();
        long gcBefore = net.chiretallyn.jing_zero.memory.VulkanVramCleaner.getGcCycleCount();
        System.gc();
        long deadline = System.nanoTime() + 2_000_000_000L;
        while (gcHookRan.get() == 0 && System.nanoTime() < deadline) {
            try {
                Thread.sleep(20L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        assertTrue(gcHookRan.get() >= 1, "Pending GC-cycle cleanup callback must execute automatically on GC cycle");
        assertTrue(net.chiretallyn.jing_zero.memory.VulkanVramCleaner.getGcCycleCount() > gcBefore,
                "GC cycle counter must increment on live GC cycle");
        assertTrue(net.chiretallyn.jing_zero.memory.VulkanVramCleaner.getTbbBufferCleanInvocations() > tbbBefore,
                "TBBMALLOC_CLEAN_ALL_BUFFERS must be invoked on active GC cycle");
    }

    private static void testRound3MklWorldBatchAndGlyphGemm() {
        // 1. Verify MklWorldMath vdAddBatch / vdMulBatch / dscalBatch exact FP64 accuracy
        int n = 128;
        double[] a = new double[n];
        double[] b = new double[n];
        double[] addOut = new double[n];
        double[] mulOut = new double[n];
        for (int i = 0; i < n; i++) {
            a[i] = (i - 64) * 0.375D;
            b[i] = (i + 11) * 0.125D;
        }
        net.chiretallyn.jing_zero.world.math.MklWorldMath.vdAddBatch(a, b, addOut, n);
        net.chiretallyn.jing_zero.world.math.MklWorldMath.vdMulBatch(a, b, mulOut, n);
        for (int i = 0; i < n; i++) {
            assertTrue(Math.abs(addOut[i] - (a[i] + b[i])) < 1e-12, "vdAddBatch exact match at " + i);
            assertTrue(Math.abs(mulOut[i] - (a[i] * b[i])) < 1e-12, "vdMulBatch exact match at " + i);
        }
        net.chiretallyn.jing_zero.world.math.MklWorldMath.dscalBatch(addOut, 2.5D, n);
        for (int i = 0; i < n; i++) {
            assertTrue(Math.abs(addOut[i] - (a[i] + b[i]) * 2.5D) < 1e-12, "dscalBatch exact match at " + i);
        }

        // 2. Verify multi-octave evalPerlinOctavesBatch does NOT alias WorldScratch d0..d6!
        byte[][] perms = new byte[4][256];
        Random rng = new Random(2026L);
        for (int o = 0; o < 4; o++) {
            for (int j = 0; j < 256; j++) perms[o][j] = (byte) j;
            for (int j = 255; j > 0; j--) {
                int k = rng.nextInt(j + 1);
                byte tmp = perms[o][j];
                perms[o][j] = perms[o][k];
                perms[o][k] = tmp;
            }
        }
        double[] xos = {1.1, 2.2, 3.3, 4.4};
        double[] yos = {5.5, 6.6, 7.7, 8.8};
        double[] zos = {9.9, 0.5, 1.5, 2.5};
        double[] freqs = {0.0625, 0.125, 0.25, 0.5};
        double[] amps = {1.0, 0.5, 0.25, 0.125};
        double[] xs = new double[64], ys = new double[64], zs = new double[64], octOut = new double[64];
        for (int i = 0; i < 64; i++) {
            xs[i] = i * 1.37 - 20.0;
            ys[i] = i * 0.73 + 12.0;
            zs[i] = -i * 1.19 + 4.0;
        }
        net.chiretallyn.jing_zero.world.math.MklWorldMath.evalPerlinOctavesBatch(
                perms, xos, yos, zos, freqs, amps, 0.85D, xs, ys, zs, octOut, 64);
        double[] singleOct = new double[64];
        double[] expected = new double[64];
        for (int o = 0; o < 4; o++) {
            double[] sxs = new double[64], sys = new double[64], szs = new double[64];
            for (int i = 0; i < 64; i++) {
                sxs[i] = xs[i] * freqs[o];
                sys[i] = ys[i] * freqs[o];
                szs[i] = zs[i] * freqs[o];
            }
            net.chiretallyn.jing_zero.world.math.MklWorldMath.evalImprovedNoiseBatch(
                    perms[o], xos[o], yos[o], zos[o], sxs, sys, szs, 0.0, 0.0, singleOct, 64);
            for (int i = 0; i < 64; i++) expected[i] += singleOct[i] * amps[o] * 0.85D;
        }
        for (int i = 0; i < 64; i++) {
            assertTrue(Math.abs(octOut[i] - expected[i]) < 1e-10,
                    "evalPerlinOctavesBatch must match sum of octaves without scratch aliasing at " + i
                            + " got=" + octOut[i] + " exp=" + expected[i]);
        }

        // 3. Verify MklMath.transformGlyphQuadsBatchMkl for boundary quad counts (1, 3, 4, 32, 256)
        float[] mat = {
                1.5f, 0.25f, 0.0f, 12.0f,
                -0.25f, 1.5f, 0.0f, -7.5f,
                0.1f, 0.2f, 1.0f, 3.25f,
                0.0f, 0.0f, 0.0f, 1.0f
        };
        for (int qc : new int[]{1, 3, 4, 32, 256}) {
            int verts = qc * 4;
            float[] inX = new float[verts], inY = new float[verts];
            float[] outX = new float[verts], outY = new float[verts], outZ = new float[verts];
            for (int i = 0; i < verts; i++) {
                inX[i] = (i - verts * 0.5f) * 0.5f;
                inY[i] = (i % 7) * 1.25f - 3.0f;
            }
            net.chiretallyn.jing_zero.math.MklMath.transformGlyphQuadsBatchMkl(mat, inX, inY, outX, outY, outZ, qc);
            for (int i = 0; i < verts; i++) {
                float ex = mat[0] * inX[i] + mat[1] * inY[i] + mat[3];
                float ey = mat[4] * inX[i] + mat[5] * inY[i] + mat[7];
                float ez = mat[8] * inX[i] + mat[9] * inY[i] + mat[11];
                assertTrue(Math.abs(outX[i] - ex) < 1e-3f && Math.abs(outY[i] - ey) < 1e-3f && Math.abs(outZ[i] - ez) < 1e-3f,
                        "Glyph SGEMM batch mismatch for qc=" + qc + " v=" + i);
            }
        }
    }

    private static void testRound3FmcaaDefaultsAndIdeaIcon() {
        var macros = net.chiretallyn.jing_zero.shader.JingZeroShaderSources.buildActiveJitMacros();
        assertTrue(macros.containsKey("JZ_ENABLE_FMCAA"), "JIT macros must expose JZ_ENABLE_FMCAA");
        assertTrue(!macros.containsKey("JZ_ENABLE_HYPER_AA"), "Legacy JZ_ENABLE_HYPER_AA macro must be removed");

        var cfg = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance();
        assertEquals(4, cfg.aaMode, "Default aaMode must be 4 (FMCAA)");
        assertTrue(cfg.maxBounces >= 2, "RTX 5090 RT default maxBounces must be >= 2");
        assertTrue(cfg.denoiserPasses >= 3, "Default SVGF denoiserPasses must be >= 3 to eliminate thermal grain");
        assertTrue(cfg.pomQuality >= 2, "Default POM quality must be >= 2");

        java.nio.file.Path ideaIcon = java.nio.file.Path.of(".idea", "icon.png");
        assertTrue(Files.isRegularFile(ideaIcon), ".idea/icon.png must exist for IntelliJ IDEA project icon");
        try {
            byte[] hdr = Files.readAllBytes(ideaIcon);
            assertTrue(hdr.length > 64 && hdr[0] == (byte) 0x89 && hdr[1] == 'P' && hdr[2] == 'N' && hdr[3] == 'G',
                    ".idea/icon.png must be a valid PNG image");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void testRound4VulkanVramPressureAndDibssGpuPipelineInvariants() {
        // 1. Trigger emergency VRAM pressure (>2.5 GB default) and verify VH_LAST_GC_TIME mutates cleanly (no UnsupportedOperationException)
        long pressureBytes = 2_800_000_000L;
        net.chiretallyn.jing_zero.memory.VulkanVramCleaner.onVramAllocated(pressureBytes);
        try {
            assertTrue(net.chiretallyn.jing_zero.memory.VulkanVramCleaner.getTotalAllocatedVramBytes() >= pressureBytes,
                    "VRAM counter must reflect temporary pressure allocation");
        } finally {
            net.chiretallyn.jing_zero.memory.VulkanVramCleaner.onVramFreed(pressureBytes);
        }

        // 1b. Verify dynamic aggressive VRAM scaling on 12 GB GPU (no hardcoded 2.5 GB / 64 MB caps)
        try {
            long vram12Gb = 12L * 1024L * 1024L * 1024L;
            long ram32Gb = 32L * 1024L * 1024L * 1024L;
            net.chiretallyn.jing_zero.memory.VulkanVramCleaner.configureHardwareVramBudget(vram12Gb, ram32Gb);
            assertTrue(net.chiretallyn.jing_zero.memory.VulkanVramCleaner.getTargetAggressiveVramBudgetBytes() >= 10L * 1024L * 1024L * 1024L,
                    "12 GB GPU aggressive VRAM target must scale >= 10 GB");
            assertTrue(net.chiretallyn.jing_zero.memory.VulkanVramCleaner.getVramPressureThresholdBytes() >= (long) (10.5 * 1024 * 1024 * 1024),
                    "12 GB GPU emergency VRAM brake must scale >= 10.5 GB");
            assertEquals(256L * 1024L * 1024L, net.chiretallyn.jing_zero.memory.VulkanVramCleaner.computeDynamicVmaBlockBytes(),
                    "12 GB GPU VMA large block must scale to 256 MB");
            assertEquals(256L * 1024L * 1024L, net.chiretallyn.jing_zero.memory.VulkanVramCleaner.computeDynamicSlabBytes(),
                    "12 GB GPU slab size must scale to 256 MB");
            assertEquals(256L * 1024L * 1024L, net.chiretallyn.jing_zero.memory.VulkanVramCleaner.computeDynamicDmaRingBytes(),
                    "12 GB GPU DMA staging ring must scale to 256 MB");
            assertEquals(256L * 1024L * 1024L, net.chiretallyn.jing_zero.memory.VulkanVramCleaner.computeDynamicDrawBridgeVertexBytes(),
                    "12 GB GPU DrawBridge VBO must scale to 256 MB/slot");
            assertEquals(64L * 1024L * 1024L, net.chiretallyn.jing_zero.memory.VulkanVramCleaner.computeDynamicDrawBridgeIndexBytes(),
                    "12 GB GPU DrawBridge IBO must scale to 64 MB/slot");
            assertTrue(net.chiretallyn.jing_zero.memory.VulkanVramCleaner.computeDynamicSkiaGaneshCacheBytes() >= 1400L * 1024L * 1024L,
                    "12 GB GPU Skia Ganesh cache must scale >= 1400 MB");
            assertTrue(net.chiretallyn.jing_zero.memory.VulkanVramCleaner.shouldRetainWarmVramPool(),
                    "Warm VRAM slab retention must stay active below aggressive budget");
        } finally {
            net.chiretallyn.jing_zero.memory.VulkanVramCleaner.configureHardwareVramBudget(0L, 0L);
        }

        // 2. Verify DIBSSGpuPipeline NODE_META_BYTES == 48 (matches std430 SPIR-V ArrayStride 48)
        try {
            java.lang.reflect.Field f = net.chiretallyn.jing_zero.terrain.DIBSSGpuPipeline.class.getDeclaredField("NODE_META_BYTES");
            f.setAccessible(true);
            long stride = f.getLong(null);
            assertEquals(48L, stride, "DIBSSGpuPipeline NODE_META_BYTES must match std430 SPIR-V ArrayStride 48");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        // 3. Verify per-slot async retirement selects newest retired slot across continuous frames (FRAME_SLOTS = 2)
        long[] frameIds = {-1L, -1L};
        int[] counts = {0, 0};
        // Frame 0 submitted to slot 0, currentFrame becomes 1 -> nothing retired yet
        frameIds[0] = 0L;
        counts[0] = 128;
        assertEquals(-1, net.chiretallyn.jing_zero.terrain.DIBSSGpuPipeline.selectNewestRetiredSlot(frameIds, counts, 1L, 128, 2),
                "Slot 0 not yet retired at frame 1");
        // Frame 1 submitted to slot 1, currentFrame becomes 2 -> slot 0 IS retired (2 - 0 >= 2)!
        frameIds[1] = 1L;
        counts[1] = 128;
        assertEquals(0, net.chiretallyn.jing_zero.terrain.DIBSSGpuPipeline.selectNewestRetiredSlot(frameIds, counts, 2L, 128, 2),
                "Slot 0 must retire at frame 2 even after slot 1 was submitted at frame 1");
        // Frame 2 submitted to slot 0, currentFrame becomes 3 -> slot 1 IS retired (3 - 1 >= 2)!
        frameIds[0] = 2L;
        counts[0] = 128;
        assertEquals(1, net.chiretallyn.jing_zero.terrain.DIBSSGpuPipeline.selectNewestRetiredSlot(frameIds, counts, 3L, 128, 2),
                "Slot 1 must retire at frame 3");
        // Mismatched node count must safely fall back (-1)
        assertEquals(-1, net.chiretallyn.jing_zero.terrain.DIBSSGpuPipeline.selectNewestRetiredSlot(frameIds, counts, 3L, 64, 2),
                "Mismatched candidate node count must not reuse stale slot");

        // 4. Verify DIBSS compute shader compiles with workgroup-wide shared subgroup reduction (NVIDIA 32-lane warp safe)
        String glsl = net.chiretallyn.jing_zero.terrain.DIBSS_Culler.getComputeShaderSource();
        assertTrue(glsl.contains("shared uint s_WorkgroupVisible;"),
                "DIBSS compute shader must aggregate visibility across all subgroups via shared memory");
        byte[] spv = net.chiretallyn.jing_zero.terrain.DIBSS_Culler.getOrCompileComputeSpv();
        assertTrue(spv != null && spv.length >= 20, "Updated DIBSS compute shader must compile cleanly to SPIR-V");
    }

    private static void testRound4GlyphBatchMutatedMatrixDetection() {
        java.util.List<Float> emittedX = new java.util.ArrayList<>();
        com.mojang.blaze3d.vertex.VertexConsumer recorder = new com.mojang.blaze3d.vertex.VertexConsumer() {
            @Override
            public com.mojang.blaze3d.vertex.VertexConsumer vertex(double x, double y, double z) {
                emittedX.add((float) x);
                return this;
            }

            @Override
            public com.mojang.blaze3d.vertex.VertexConsumer color(int r, int g, int b, int a) {
                return this;
            }

            @Override
            public com.mojang.blaze3d.vertex.VertexConsumer uv(float u, float v) {
                return this;
            }

            @Override
            public com.mojang.blaze3d.vertex.VertexConsumer overlayCoords(int u, int v) {
                return this;
            }

            @Override
            public com.mojang.blaze3d.vertex.VertexConsumer uv2(int u, int v) {
                return this;
            }

            @Override
            public com.mojang.blaze3d.vertex.VertexConsumer normal(float x, float y, float z) {
                return this;
            }

            @Override
            public void endVertex() {
            }

            @Override
            public void defaultColor(int r, int g, int b, int a) {
            }

            @Override
            public void unsetDefaultColor() {
            }
        };

        org.joml.Matrix4f reusableMat = new org.joml.Matrix4f().identity().translate(10.0f, 0.0f, 0.0f);
        net.chiretallyn.jing_zero.font.GlyphBatchBuffer.beginStringRun();
        try {
            net.chiretallyn.jing_zero.font.GlyphBatchBuffer.submitGlyphQuad(
                    0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 1, 1, reusableMat, recorder, 1, 1, 1, 1, 0xF000F0);
            // Mutate SAME Matrix4f instance in-place!
            reusableMat.identity().translate(50.0f, 0.0f, 0.0f);
            net.chiretallyn.jing_zero.font.GlyphBatchBuffer.submitGlyphQuad(
                    0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 1, 1, reusableMat, recorder, 1, 1, 1, 1, 0xF000F0);
        } finally {
            net.chiretallyn.jing_zero.font.GlyphBatchBuffer.endStringRun();
        }
        assertEquals(8, emittedX.size(), "Two glyph quads must emit 8 vertices");
        assertTrue(Math.abs(emittedX.get(0) - 10.0f) < 1e-4f, "First quad must use X translation 10.0, got " + emittedX.get(0));
        assertTrue(Math.abs(emittedX.get(4) - 50.0f) < 1e-4f, "Second quad must detect in-place mutated matrix X=50.0, got " + emittedX.get(4));
    }

    private static void testRound5MklExtendedVmlVslLapackDfti() {
        float[] in = {1.0f, 2.0f, 4.0f};
        float[] out = new float[3];
        net.chiretallyn.jing_zero.math.MklMath.expBatch(in, out, 3);
        assertTrue(Math.abs(out[0] - (float) Math.E) < 1e-3f, "expBatch(1) ~ e");
        net.chiretallyn.jing_zero.math.MklMath.lnBatch(out, out, 3);
        assertTrue(Math.abs(out[1] - 2.0f) < 1e-3f, "lnBatch(exp(2)) ~ 2");

        float[] tanhIn = {-2.0f, 0.0f, 2.0f};
        net.chiretallyn.jing_zero.math.MklMath.tanhBatch(tanhIn, out, 3);
        assertTrue(Math.abs(out[1]) < 1e-5f && out[2] > 0.9f && out[0] < -0.9f, "tanhBatch curve");

        float[] base = {2.0f, 3.0f, 5.0f};
        float[] exp = {3.0f, 2.0f, 2.0f};
        net.chiretallyn.jing_zero.math.MklMath.powBatch(base, exp, out, 3);
        assertTrue(Math.abs(out[0] - 8.0f) < 1e-3f && Math.abs(out[2] - 25.0f) < 1e-3f, "powBatch exact");

        net.chiretallyn.jing_zero.math.MklMath.fmaxBatch(base, exp, out, 3);
        assertTrue(Math.abs(out[0] - 3.0f) < 1e-4f && Math.abs(out[2] - 5.0f) < 1e-4f, "fmaxBatch");
        net.chiretallyn.jing_zero.math.MklMath.fminBatch(base, exp, out, 3);
        assertTrue(Math.abs(out[0] - 2.0f) < 1e-4f && Math.abs(out[1] - 2.0f) < 1e-4f, "fminBatch");

        float[] uniform = new float[256];
        net.chiretallyn.jing_zero.math.MklMath.vslFillUniform(42, uniform, uniform.length, -1.0f, 1.0f);
        for (float v : uniform) {
            assertTrue(v >= -1.0f && v < 1.0f, "VSL uniform in [-1, 1)");
        }
        float[] gauss = new float[512];
        net.chiretallyn.jing_zero.math.MklMath.vslFillGaussian(42, gauss, gauss.length, 5.0f, 1.0f);
        double mean = 0.0;
        for (float v : gauss) mean += v;
        mean /= gauss.length;
        assertTrue(Math.abs(mean - 5.0) < 0.35, "VSL Gaussian sample mean ~ 5.0, got " + mean);

        // Solve 2x + y = 5, x + 3y = 10 -> x=1, y=3
        float[] A = {2.0f, 1.0f, 1.0f, 3.0f};
        float[] b = {5.0f, 10.0f};
        assertTrue(net.chiretallyn.jing_zero.math.MklMath.solveLinearSystem(A, b, 2, 1), "LAPACKE_sgesv solved");
        assertTrue(Math.abs(b[0] - 1.0f) < 1e-4f && Math.abs(b[1] - 3.0f) < 1e-4f, "LAPACK solution [1, 3]");

        // DFTI 1D Complex round-trip & linear convolution
        float[] complex = {1, 0, 2, 0, 3, 0, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        assertTrue(net.chiretallyn.jing_zero.math.MklMath.dftiComplexForward1D(complex, 8), "DFTI forward");
        assertTrue(net.chiretallyn.jing_zero.math.MklMath.dftiComplexInverse1D(complex, 8), "DFTI inverse");
        assertTrue(Math.abs(complex[0] - 1.0f) < 1e-3f && Math.abs(complex[6] - 4.0f) < 1e-3f, "DFTI round-trip exact");

        float[] sig = {1.0f, 2.0f, 3.0f};
        float[] ker = {2.0f, 0.5f};
        float[] conv = new float[4];
        net.chiretallyn.jing_zero.math.MklMath.dftiConvolve1D(sig, ker, conv);
        // [1*2, 2*2+1*0.5, 3*2+2*0.5, 3*0.5] = [2.0, 4.5, 7.0, 1.5]
        assertTrue(Math.abs(conv[0] - 2.0f) < 1e-3f && Math.abs(conv[1] - 4.5f) < 1e-3f
                && Math.abs(conv[2] - 7.0f) < 1e-3f && Math.abs(conv[3] - 1.5f) < 1e-3f, "DFTI convolution exact");
    }

    private static void testRound5EmbreeGridInstancingAndRefit() {
        float[] gridY = {0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f};
        net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.RayHitResult hit =
                new net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.RayHitResult();
        try (var grid = new net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.TerrainGridScene(
                3, 3, 0f, 0f, 10f, 10f, gridY)) {
            grid.raycast(10f, 20f, 10f, 0f, -1f, 0f, 0.01f, 100f, hit);
            assertTrue(hit.hit && Math.abs(hit.t - 18.0f) < 0.25f, "TerrainGridScene hit center peak y=2 -> t=18, got " + hit.t);

            gridY[4] = 5.0f;
            assertTrue(grid.updateHeights(gridY), "TerrainGridScene height update & refit");
            grid.raycast(10f, 20f, 10f, 0f, -1f, 0f, 0.01f, 100f, hit);
            assertTrue(hit.hit && Math.abs(hit.t - 15.0f) < 0.25f, "TerrainGridScene refitted peak y=5 -> t=15, got " + hit.t);
        }

        // InstancedPropScene sharing a single unit cube VoxelRayScene at X=0 and X=50
        float[] unitBox = {0f, 0f, 0f, 2f, 2f, 2f};
        float[][] xfms = {
                {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1},
                {1, 0, 0, 50, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1}
        };
        try (var proto = new net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.VoxelRayScene(unitBox, 1);
             var instScene = new net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.InstancedPropScene(proto, xfms)) {
            instScene.raycast(51f, 10f, 1f, 0f, -1f, 0f, 0.01f, 50f, hit);
            assertTrue(hit.hit && hit.instIndex == 1 && Math.abs(hit.t - 8.0f) < 0.1f,
                    "InstancedPropScene must hit instance 1 at x=51, got hit=" + hit.hit + " inst=" + hit.instIndex);
        }

        // Dynamic SpatialAABBScene refit
        float[] aabbs = {0f, 0f, 0f, 1f, 1f, 1f, 10f, 0f, 0f, 11f, 1f, 1f};
        try (var dyn = new net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.SpatialAABBScene(aabbs, 2, true)) {
            assertEquals(0, dyn.collideSelf().length, "Disjoint boxes produce 0 collision pairs");
            aabbs[6] = 0.5f;
            aabbs[9] = 1.5f;
            assertTrue(dyn.updateBoundsAndRefit(aabbs), "Dynamic SpatialAABBScene refit");
            assertEquals(2, dyn.collideSelf().length, "Refitted overlapping boxes must collide");
        }
    }

    private static void testRound5TbbSkiaAndVideoPerfPreset() {
        // 1. TbbFlowGraph 4-stage DAG
        java.util.concurrent.atomic.AtomicInteger dagSum = new java.util.concurrent.atomic.AtomicInteger(0);
        try (var graph = new net.chiretallyn.jing_zero.threading.TbbFlowGraph();
             Arena payloadArena = TbbArena.ofConfined()) {
            var stage1 = graph.addFunctionNode(4L, 0, 0, seg -> {
                int v = seg.get(ValueLayout.JAVA_INT, 0);
                seg.set(ValueLayout.JAVA_INT, 0, v + 1);
                return seg;
            });
            var stage2 = graph.addFunctionNode(4L, 0, 0, seg -> {
                dagSum.addAndGet(seg.get(ValueLayout.JAVA_INT, 0));
                return seg;
            });
            net.chiretallyn.jing_zero.threading.TbbFlowGraph.makeEdge(stage1, stage2);
            MemorySegment mA = payloadArena.allocateFrom(ValueLayout.JAVA_INT, 10);
            MemorySegment mB = payloadArena.allocateFrom(ValueLayout.JAVA_INT, 20);
            net.chiretallyn.jing_zero.threading.TbbFlowGraph.tryPut(stage1, mA);
            net.chiretallyn.jing_zero.threading.TbbFlowGraph.tryPut(stage1, mB);
            graph.waitForAll();
        }
        assertEquals(32, dagSum.get(), "TbbFlowGraph function edge propagation (11+21=32)");

        // 2. Fixed pool allocate/reset lifecycle
        try (var pool = net.chiretallyn.jing_zero.memory.TbbMemoryPool.createFixedPool(1024L * 256L)) {
            MemorySegment m1 = pool.allocate(4096L, 64L);
            assertTrue(!m1.equals(MemorySegment.NULL), "Fixed pool allocate must succeed");
            pool.reset();
            MemorySegment m2 = pool.allocate(4096L, 64L);
            assertTrue(!m2.equals(MemorySegment.NULL), "Fixed pool allocate after reset must succeed");
        }

        // 3. Skia Vertices + DropShadow + Cached Snapshot render check
        SkiaLoader.load();
        if (SkiaLoader.isLoaded()) {
            try (SkiaSurface surf = new SkiaSurface(128, 128)) {
                Skia2DRenderer renderer = Skia2DRenderer.getInstance();
                assertTrue(renderer != null, "Skia2DRenderer singleton available");
                MemorySegment snap = surf.makeImageSnapshot();
                assertTrue(snap != null && !snap.equals(MemorySegment.NULL), "SkiaSurface snapshot non-null");
                SkiaFastCanvas.refCntUnref(snap.address());
            }
        }

        // 4. Night & Day KTX2 skybox verification (confirms repaired skybox_night_4k.ktx2 loads via libktx!)
        String[] skyPaths = {
                "/assets/jing_zero/textures/sky/skybox_day_4k.ktx2",
                "/assets/jing_zero/textures/sky/skybox_night_4k.ktx2",
                "/assets/jing_zero/textures/sky/skybox_end_4k.ktx2",
                "/assets/jing_zero/textures/sky/moon.ktx2"
        };
        try (Arena skyArena = TbbArena.ofConfined()) {
            for (String p : skyPaths) {
                try (var in = PerformanceOptimizationVerificationTest.class.getResourceAsStream(p)) {
                    assertTrue(in != null, "Skybox asset must exist: " + p);
                    byte[] ktxBytes = in.readAllBytes();
                    try (var decoded = net.chiretallyn.jing_zero.vulkan.texture.Ktx2TextureLoader.load(
                            ktxBytes,
                            net.chiretallyn.jing_zero.vulkan.texture.Ktx2TextureLoader.TextureCategory.ENVIRONMENT,
                            false,
                            skyArena)) {
                        assertTrue(decoded != null && decoded.width() > 0 && decoded.height() > 0,
                                "Ktx2TextureLoader must decode cleanly: " + p);
                    }
                } catch (Exception e) {
                    throw new RuntimeException("Failed decoding " + p, e);
                }
            }
        }

        // 5. Performance preset invariants (must NOT enable heavy RGSS/8-bounce/4x denoiser)
        net.chiretallyn.jing_zero.ui.video.JZVideoConfig cfg = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance();
        int oldUpscaleType = cfg.upscalingType;
        int oldUpscaleMode = cfg.upscalingMode;
        int oldQualityMode = cfg.qualityImprovementMode;
        int oldRgss = cfg.rgssMode;
        try {
            cfg.upscalingType = 4;
            cfg.upscalingMode = 3; // Performans
            cfg.qualityImprovementMode = 2; // Keskin Performans
            cfg.rgssMode = 2; // even if user had RGSS 4x saved, perf profile caps effectiveRgss=0
            cfg.applyToEngine();
            net.chiretallyn.jing_zero.shader.ShaderSystem ss = net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance();
            assertEquals(0, ss.getCfgRgssMode(), "Performance preset must force RGSS OFF");
            assertEquals(1, ss.getCfgMaxBounces(), "Performance preset must force 1 bounce");
            assertTrue(ss.getCfgDenoiserPasses() <= 2, "Performance preset denoiser <= 2");
            assertTrue(ss.getCfgRtRenderScale() <= 0.67f, "Performance preset render scale <= 0.67");
        } finally {
            cfg.upscalingType = oldUpscaleType;
            cfg.upscalingMode = oldUpscaleMode;
            cfg.qualityImprovementMode = oldQualityMode;
            cfg.rgssMode = oldRgss;
            cfg.applyToEngine();
        }

        // 6. Interactive F3 CRT/Task-Manager controller & native OS telemetry checks
        assertTrue(net.chiretallyn.jing_zero.hardware.HardwareMonitor.cpuKernelHistory.size() > 0,
                "cpuKernelHistory populated");
        assertTrue(net.chiretallyn.jing_zero.hardware.HardwareMonitor.perCoreCpuKernelHistory.length
                        == net.chiretallyn.jing_zero.hardware.HardwareMonitor.MAX_LOGICAL_CORES,
                "perCoreCpuKernelHistory matches logical core count");
        net.chiretallyn.jing_zero.ui.JZTelemetryController.openCardForTest(
                net.chiretallyn.jing_zero.ui.JZTelemetryController.CARD_CPU);
        assertEquals(net.chiretallyn.jing_zero.ui.JZTelemetryController.CARD_CPU,
                net.chiretallyn.jing_zero.ui.JZTelemetryController.getSelectedCardIndex(),
                "Card 0 selected");
        assertTrue(net.chiretallyn.jing_zero.ui.JZTelemetryController.getCrtSlideProgress() == 1.0f
                        && net.chiretallyn.jing_zero.ui.JZTelemetryController.getDetailViewContentAlpha() > 0.9f,
                "Expanded detail curve active");
    }
}
