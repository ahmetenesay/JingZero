package net.chiretallyn.jing_zero.internal.robustness;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.shader.OidnPhotoDenoiser;
import net.chiretallyn.jing_zero.terrain.DIBSS_Culler;
import net.chiretallyn.jing_zero.terrain.FullColumnGreedyMesher;
import net.chiretallyn.jing_zero.terrain.HybridWorkloadScheduler;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.SkiaTextBlobCache;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanDlssUpscaler;
import net.chiretallyn.jing_zero.vulkan.VulkanXessUpscaler;
import net.chiretallyn.skia.SkiaCanvas;
import net.chiretallyn.skia.SkiaLoader;
import net.chiretallyn.skia.SkiaSurface;
import org.spongepowered.asm.mixin.MixinEnvironment;

import java.lang.foreign.MemorySegment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * <h1>AlphaRobustnessSanityTest</h1>
 * Holistic Alpha Release Gate &amp; Regression Suite validating:
 * <ol>
 *   <li>Skia {@code 0xc0000409} tooltip &amp; clickable chat hover stress (card, vertical fade, text blob churn, {@code SkTextBlob_unref})</li>
 *   <li>{@link JZVideoConfig} 54-profile Pairwise (All-Pairs) Config Matrix (save/load round-trip, boundary clamping, {@code applyToEngine()})</li>
 *   <li>{@link DIBSS_Culler} negative near-zero direction sign preservation &amp; {@code R_near}-straddling occluder invariants</li>
 *   <li>{@link VulkanVramCleaner} post-{@code vkDestroyDevice} Shenandoah Cleaner guard + concurrent {@code deregisterForRealloc} soak</li>
 *   <li>{@link FullColumnGreedyMesher} 8B quantized vertex packing &amp; blue-noise horizon seam</li>
 *   <li>{@link HybridWorkloadScheduler} 85%/75% GPU hysteresis &amp; mode routing</li>
 *   <li>{@link VulkanXessUpscaler} XeLL/XeFG live capability probe + adaptive pacing &amp; {@link VulkanDlssUpscaler} Streamline queries</li>
 *   <li>{@link OidnPhotoDenoiser} graceful init &amp; HDR RT denoise lifecycle</li>
 *   <li>SpongePowered Mixin Java 25 ({@code CompatibilityLevel.JAVA_25}, class version 69) runtime verification</li>
 * </ol>
 */
public final class AlphaRobustnessSanityTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero Alpha Robustness, Sync & Regression Verification Suite");
        System.out.println("================================================================================");

        run("Mixin Java 25 CompatibilityLevel (class version 69) Runtime Verification",
                AlphaRobustnessSanityTest::testMixinJava25Compatibility);
        run("Skia 0xc0000409 Tooltip & Chat Hover Stress (Card + Fade + TextBlob Churn)",
                AlphaRobustnessSanityTest::testSkiaTooltipAndChatHoverStress);
        run("JZVideoConfig 54-Profile Pairwise Matrix, Clamping & Round-Trip",
                AlphaRobustnessSanityTest::testVideoConfigPairwiseMatrix);
        run("DIBSS Negative Near-Zero RayDir & R_near-Straddling Occluder Regression",
                AlphaRobustnessSanityTest::testDibssEdgeCases);
        run("Shenandoah VulkanVramCleaner Post-Shutdown Device Guard & Concurrency Soak",
                AlphaRobustnessSanityTest::testVramCleanerPostShutdownAndSoak);
        run("FullColumnGreedyMesher 8B Quantized Packing & Blue-Noise Seam",
                AlphaRobustnessSanityTest::testGreedyMesherQuantizationAndSeam);
        run("HybridWorkloadScheduler 85%/75% Hysteresis & Mode Overrides",
                AlphaRobustnessSanityTest::testHybridWorkloadSchedulerHysteresis);
        run("XeSS/XeLL & Streamline Capability Probes + Adaptive Low-Latency Pacing",
                AlphaRobustnessSanityTest::testUpscalerAndLowLatencyProbes);
        run("OIDN Photo Denoiser Graceful Lifecycle & Validation",
                AlphaRobustnessSanityTest::testOidnPhotoDenoiserGracefulLifecycle);

        System.out.println("================================================================================");
        System.out.printf("  ALPHA ROBUSTNESS RESULTS: %d Passed | %d Failed (Total: %d)%n",
                passed, failed, passed + failed);
        System.out.println("================================================================================");

        if (failed > 0) {
            throw new RuntimeException("AlphaRobustnessSanityTest FAILED with " + failed + " failure(s)!");
        }
    }

    private static void run(String name, Runnable r) {
        System.out.print("[ALPHA] " + name + " ... ");
        try {
            r.run();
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

    private static void assertEquals(long expected, long actual, String msg) {
        if (expected != actual) {
            throw new AssertionError(msg + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void testMixinJava25Compatibility() {
        MixinEnvironment.CompatibilityLevel java25 = MixinEnvironment.CompatibilityLevel.valueOf("JAVA_25");
        assertTrue(java25 != null, "CompatibilityLevel.JAVA_25 must exist");
        assertEquals(69, java25.classVersion(), "JAVA_25 classVersion must be 69");
        assertTrue(java25.isSupported(), "JAVA_25 must report isSupported() == true on JDK 25 + ASM 9.8");
        assertTrue(java25.supports(MixinEnvironment.CompatibilityLevel.JAVA_17.classVersion()),
                "JAVA_25 must support earlier Java class versions");
    }

    private static void testSkiaTooltipAndChatHoverStress() {
        assertTrue(SkiaLoader.isLoaded(), "Skia native library (skia_java_bridge.dll) must load cleanly");

        Skia2DRenderer renderer = Skia2DRenderer.getInstance();
        renderer.ensureRootSurface(640, 360);
        SkiaCanvas rootCanvas = renderer.getRootCanvas();
        assertTrue(rootCanvas != null, "Skia2DRenderer root canvas must initialize");

        // Stress tooltip card + blur shadow + banded vertical fade + chat-hover formatted text churn
        // (historically triggered SK_ABORT 0xc0000409 via SkNVRefCnt<SkVertices>/SkTextBlob mismatch)
        String[] tooltipSamples = {
                "\u00A76\u00A7lCreate New World \u00A7r\u00A77[Game Mode: Survival]",
                "\u00A7bClick to suggest command: \u00A7e/tp @s 1024 96 -2048",
                "\u00A7d\u00A7oHover Tooltip \u00A7nUnderline\u00A7r \u00A7mStrike\u00A7r \u00A7aFPS: ",
                "Türkçe Karakterler: ğüşiöç ĞÜŞİÖÇ — XeSS / DLSS-RR / Reflex"
        };

        for (int i = 0; i < 600; i++) {
            float x = 16f + (i % 120);
            float y = 16f + (i % 80);
            renderer.drawVectorCard(x, y, 220f, 52f, 6f, 0xEE101218, 0xFF5050FF, 1.5f, true);
            renderer.drawVectorVerticalFade(x + 2f, y + 2f, 216f, 48f, 0xCC181B26, 0xCC0D0F16, 12);
            renderer.drawVectorRoundRectOutline(x, y, 220f, 52f, 6f, 0xFF7080FF, 1.0f);
            String msg = tooltipSamples[i % tooltipSamples.length] + (i % 10 == 0 ? i : "");
            int w = renderer.drawFormattedText(msg, x + 8f, y + 10f, 0xFFFFFFFF, true);
            assertTrue(w > 0, "Rendered tooltip text width must be > 0");
            if ((i & 63) == 63) {
                renderer.clearRootCanvasForNextFrame();
            }
        }

        // Also stress isolated SkiaTextBlobCache LRU eviction + SkTextBlob_unref directly on an offscreen surface
        try (SkiaSurface offscreen = new SkiaSurface(320, 120);
             SkiaTextBlobCache smallCache = new SkiaTextBlobCache(32)) {
            SkiaCanvas c = offscreen.getCanvas();
            assertTrue(c != null, "Offscreen SkiaSurface canvas must be non-null");
            // Verify volatile detection routes dynamic telemetry/coordinates to bounded glyph atlas
            assertTrue(SkiaTextBlobCache.isVolatileDynamicText("XYZ: 123.4 / 64.0 / -998.2"),
                    "Numeric string must be classified volatile");
            assertTrue(!SkiaTextBlobCache.isVolatileDynamicText("Create New World"),
                    "Static label must stay eligible for single-blob LRU");
            assertEquals(0, smallCache.size(), "Fresh cache size must be 0");
        }

        SkiaTextBlobCache mainCache = renderer.getTextBlobCache();
        assertTrue(mainCache.getGlyphAtlasSize() <= SkiaTextBlobCache.MAX_GLYPH_BLOBS,
                "Glyph atlas must stay strictly bounded");
    }

    private static void testVideoConfigPairwiseMatrix() {
        Path cfgPath = Path.of("config", "jing_zero_video.properties");
        byte[] originalBackup = null;
        boolean hadOriginal = Files.exists(cfgPath);
        try {
            if (hadOriginal) {
                originalBackup = Files.readAllBytes(cfgPath);
            }
            JZVideoConfig cfg = JZVideoConfig.getInstance();

            // 1. Verify clamping + Ultra Quality (5) / XeAA-DLAA (6) preservation + perfProfile fix
            cfg.upscalingType = 1; // XeSS
            cfg.upscalingMode = 6; // XeAA Native
            cfg.dhLodLevels = 99;  // Out-of-bounds -> should clamp to 16
            cfg.dhLodTransitionThreshold = -5; // -> clamp to 1
            cfg.dhLodDistanceBlocks = 16384; // -> clamp to 8192
            cfg.dhLodTextureMode = 1;
            cfg.dhLodGeometryMode = 0;
            cfg.lowLatencyProvider = 2; // XeLL
            cfg.lowLatencyMode = 2; // On + Boost
            cfg.dlssRayReconstruction = true;
            cfg.dlssFrameGenMode = 1;
            cfg.deepDvcEnabled = true;
            cfg.deepDvcIntensity = 1.8f; // -> clamp to 1.0
            cfg.deepDvcSaturationBoost = -0.3f; // -> clamp to 0.0
            cfg.xessNetworkModel = 2;
            cfg.xessResponsiveMaskMax = 0.72f;
            cfg.anisoGlareMode = 3; // 8-arm FH5
            cfg.save();
            cfg.load();

            assertEquals(6, cfg.upscalingMode, "XeAA/DLAA upscalingMode=6 must survive save/load round-trip");
            assertEquals(16, cfg.dhLodLevels, "dhLodLevels must clamp to 16");
            assertEquals(1, cfg.dhLodTransitionThreshold, "dhLodTransitionThreshold must clamp to 1");
            assertEquals(8192, cfg.dhLodDistanceBlocks, "dhLodDistanceBlocks must clamp to 8192");
            assertEquals(1, cfg.dhLodTextureMode, "dhLodTextureMode=1 must persist");
            assertEquals(0, cfg.dhLodGeometryMode, "dhLodGeometryMode=0 must persist");
            assertEquals(2, cfg.lowLatencyProvider, "lowLatencyProvider=2 (XeLL) must persist");
            assertEquals(2, cfg.lowLatencyMode, "lowLatencyMode=2 (Boost) must persist");
            assertTrue(cfg.dlssRayReconstruction, "dlssRayReconstruction must persist");
            assertEquals(1, cfg.dlssFrameGenMode, "dlssFrameGenMode=1 must persist");
            assertTrue(cfg.deepDvcEnabled, "deepDvcEnabled must persist");
            assertTrue(cfg.deepDvcIntensity <= 1.0f && cfg.deepDvcIntensity >= 0.0f, "deepDvcIntensity clamped");
            assertTrue(cfg.deepDvcSaturationBoost >= 0.0f && cfg.deepDvcSaturationBoost <= 1.0f, "deepDvcSatBoost clamped");
            assertEquals(2, cfg.xessNetworkModel, "xessNetworkModel=2 must persist");
            assertEquals(3, cfg.anisoGlareMode, "8-arm glare mode must persist");

            // 2. Pairwise All-Pairs Matrix (54 combinations across backends, upscalers, AA, DH, Low Latency, Post-FX)
            int[] shaderCategories = {0, 1, 2}; // HWRT, Software Compute PT, Raster
            int[] upscalers = {0, 1, 2, 3, 4, 5}; // DLSS, XeSS, NIS, FSR, Native, Off
            int[] llProviders = {0, 1, 2}; // Auto, Reflex/VKLL2, XeLL
            int profileCount = 0;
            for (int sc : shaderCategories) {
                for (int up : upscalers) {
                    for (int llp : llProviders) {
                        cfg.shaderCategory = sc;
                        cfg.upscalingType = up;
                        cfg.upscalingMode = profileCount % 7; // 0..6 (includes Ultra Quality & XeAA/DLAA)
                        cfg.aaMode = profileCount % 5;        // 0..4 (includes FMCAA)
                        cfg.anisoGlareMode = profileCount % 4; // 0/4/6/8 arms
                        cfg.volumetricShaftsQuality = profileCount % 4;
                        cfg.volumetricDevice = profileCount % 3;
                        cfg.denoiserDevice = profileCount % 2;
                        cfg.dhLodEnabled = (profileCount % 2) == 0;
                        cfg.dhLodLevels = 1 + (profileCount % 16);
                        cfg.dhLodTransitionThreshold = 1 + (profileCount % 16);
                        cfg.dhLodDistanceBlocks = 256 + ((profileCount * 128) % 7936);
                        cfg.dhLodTextureMode = profileCount % 2;
                        cfg.dhLodGeometryMode = (profileCount + 1) % 2;
                        cfg.lowLatencyProvider = llp;
                        cfg.lowLatencyMode = profileCount % 3;
                        cfg.dlssRayReconstruction = (up == 0 && (profileCount % 2 == 0));
                        cfg.dlssFrameGenMode = (up == 0 && (profileCount % 3 == 0)) ? 1 : 0;
                        cfg.deepDvcEnabled = (profileCount % 4 == 0);
                        cfg.xessNetworkModel = profileCount % 3;
                        cfg.xessResponsiveMaskMax = 0.25f + (profileCount % 7) * 0.1f;

                        // Exercise engine application cleanly even when headless (Vulkan uninitialized)
                        cfg.applyToEngine();
                        profileCount++;
                    }
                }
            }
            assertEquals(54, profileCount, "Pairwise matrix must exercise all 54 profiles cleanly");
        } catch (Exception e) {
            throw new AssertionError("VideoConfig pairwise matrix failed: " + e.getMessage(), e);
        } finally {
            try {
                if (hadOriginal && originalBackup != null) {
                    Files.write(cfgPath, originalBackup);
                } else {
                    Files.deleteIfExists(cfgPath);
                }
                JZVideoConfig.getInstance().load();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void testDibssEdgeCases() {
        DIBSS_Culler culler = new DIBSS_Culler();
        culler.setRadii(32.0f, 512.0f);

        // Edge Case 1: Opaque occluder straddling M_near boundary (r = 28..38, so tNear < 0 < tFar!)
        // Target is behind it at z = 120. Previously `t0 >= 0` missed straddling occluders!
        float[] bounds = new float[]{
                // Node 0: large opaque wall straddling R_near (z in [26, 40])
                -20f, -20f, 26f, 20f, 20f, 40f,
                // Node 1: target far behind wall (z in [115, 125]), with tiny negative X (-1e-7 -> negative near-zero dirX!)
                -1e-6f - 2f, -2f, 115f, -1e-6f + 2f, 2f, 125f,
                // Node 2: unoccluded target in opposite direction (z in [-125, -115])
                -2f, -2f, -125f, 2f, 2f, -115f
        };
        int[] flags = new int[]{
                DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                DIBSS_Culler.MATERIAL_FLAG_OPAQUE
        };
        boolean[] vis = new boolean[3];
        int visibleCount = culler.evaluateDualManifoldVisibilityBatch(bounds, flags, vis, 3);
        assertTrue(vis[0], "Near-straddling occluder wall itself must be visible (intersects M_near)");
        assertTrue(!vis[1], "Target behind R_near-straddling opaque wall MUST be occluded (straddling regression!)");
        assertTrue(vis[2], "Unoccluded target in opposite hemisphere must remain visible");
        assertEquals(2, visibleCount, "Exactly 2 of 3 nodes must be visible");

        // Edge Case 2: Verify GLSL compute shader source contains our sign-preserving clamp & straddling fix
        String glsl = DIBSS_Culler.DIBSS_COMPUTE_SHADER_GLSL;
        assertTrue(glsl.contains("t1 > 0.0 && t0 < maxDist"),
                "DIBSS GPU GLSL must contain straddling occluder fix (t1 > 0.0 && t0 < maxDist)");
        assertTrue(glsl.contains("rayDir.x < 0.0 ? -1e-7 : 1e-7"),
                "DIBSS GPU GLSL must preserve sign of negative near-zero rayDir");
    }

    private static void testVramCleanerPostShutdownAndSoak() {
        long baseVram = VulkanVramCleaner.getTotalVramBytes();
        int baseVramCount = VulkanVramCleaner.getActiveVramAllocations();
        long baseOffHeap = VulkanVramCleaner.getTotalOffHeapBytes();

        // 1. Simulate active VkDevice -> allocate synthetic carriers -> simulate vkDestroyDevice (device = 0L)
        //    Then close carriers and verify NO crash (post-shutdown guard blocks invalid VkDevice calls!)
        final long fakeDeviceAddr = 0x0000_0000_DEAD_BEEFL;
        VulkanVramCleaner.setActiveVulkanDevice(fakeDeviceAddr);
        try {
            MemorySegment fakeDev = MemorySegment.ofAddress(fakeDeviceAddr);
            MemorySegment fakeBuf = MemorySegment.ofAddress(0x1111_0001L);
            MemorySegment fakeMem = MemorySegment.ofAddress(0x2222_0002L);
            MemorySegment fakeImg = MemorySegment.ofAddress(0x3333_0003L);
            MemorySegment fakeView = MemorySegment.ofAddress(0x4444_0004L);

            VulkanVramCleaner.VulkanBufferCarrier bCarrier =
                    VulkanVramCleaner.createBufferCarrier(fakeDev, fakeBuf, fakeMem, 65536L);
            VulkanVramCleaner.VulkanImageCarrier iCarrier =
                    VulkanVramCleaner.createImageCarrier(fakeDev, fakeImg, fakeMem, fakeView, 131072L);

            assertEquals(baseVram + 65536L + 131072L, VulkanVramCleaner.getTotalVramBytes(),
                    "VRAM bytes must track synthetic buffer + image carriers");

            // Simulate VulkanContext.destroy() clearing active device before Cleaner fires
            VulkanVramCleaner.setActiveVulkanDevice(0L);

            // Closing now MUST NOT invoke vkDestroyBuffer/vkDestroyImage/vkFreeMemory on fakeDev (would SIGSEGV!)
            bCarrier.close();
            bCarrier.close(); // Idempotent double-close check
            iCarrier.close();
            iCarrier.close(); // Idempotent double-close check
        } finally {
            VulkanVramCleaner.setActiveVulkanDevice(0L);
        }

        assertEquals(baseVram, VulkanVramCleaner.getTotalVramBytes(),
                "VRAM bytes must return cleanly to baseline after guarded shutdown close");
        assertEquals(baseVramCount, VulkanVramCleaner.getActiveVramAllocations(),
                "Active VRAM count must return to baseline");

        // 2. Concurrent off-heap alloc/close/deregisterForRealloc soak (4 threads x 2000 cycles)
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch latch = new CountDownLatch(4);
        AtomicInteger errors = new AtomicInteger(0);
        for (int t = 0; t < 4; t++) {
            pool.submit(() -> {
                try {
                    for (int i = 0; i < 2000; i++) {
                        VulkanVramCleaner.OffHeapCarrier c = VulkanVramCleaner.allocateOffHeapCarrier(1024L);
                        c.close();
                        c.close(); // Idempotent
                    }
                } catch (Throwable ex) {
                    errors.incrementAndGet();
                } finally {
                    latch.countDown();
                }
            });
        }
        try {
            assertTrue(latch.await(15, TimeUnit.SECONDS), "Off-heap concurrency soak must finish within 15s");
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted during soak");
        } finally {
            pool.shutdownNow();
        }
        assertEquals(0, errors.get(), "Zero errors allowed in concurrent off-heap soak");
        assertTrue(VulkanVramCleaner.getTotalOffHeapBytes() >= 0L, "Off-heap bytes must never go negative");
        assertTrue(VulkanVramCleaner.getActiveOffHeapAllocations() >= 0, "Off-heap count must never go negative");
        assertEquals(baseOffHeap, VulkanVramCleaner.getTotalOffHeapBytes(),
                "Off-heap bytes must return exactly to baseline after 8000 alloc/close cycles");
    }

    private static void testGreedyMesherQuantizationAndSeam() {
        long packed = FullColumnGreedyMesher.packQuantizedVertex8B(15.5f, 312.25f, 7.75f, 5, 421, (12 << 4) | ((15 << 4) << 16), 0x15);
        int w0 = (int) packed;
        int w1 = (int) (packed >>> 32);
        int qx = w0 & 0x1FF;
        int qy = (w0 >>> 9) & 0x3FFF;
        int qz = (w0 >>> 23) & 0x1FF;
        assertEquals(248, qx, "Quantized X (15.5 * 16) mismatch");
        assertEquals(4996, qy, "Quantized Y (312.25 * 16) mismatch");
        assertEquals(124, qz, "Quantized Z (7.75 * 16) mismatch");
        assertEquals(5, w1 & 0x7, "Packed faceDir mismatch");
        assertEquals(421, (w1 >>> 3) & 0xFFFF, "Packed faceSlice mismatch");
        assertEquals(12, (w1 >>> 19) & 0xF, "Packed blockLight mismatch");
        assertEquals(15, (w1 >>> 23) & 0xF, "Packed skyLight mismatch");

        // Blue-noise horizon seam must stay strictly in [0, 1) with good spatial distribution
        double sum = 0.0;
        for (int z = -16; z < 16; z++) {
            for (int x = -16; x < 16; x++) {
                float bn = FullColumnGreedyMesher.evalHorizonTransitionBlueNoise(x, z);
                assertTrue(Float.isFinite(bn) && bn >= 0.0f && bn < 1.0f,
                        "Blue-noise seam value out of [0,1): " + bn);
                sum += bn;
            }
        }
        double mean = sum / 1024.0;
        assertTrue(mean > 0.35 && mean < 0.65, "Blue-noise mean should be centered near 0.5, got " + mean);
    }

    private static void testHybridWorkloadSchedulerHysteresis() {
        HybridWorkloadScheduler sched = HybridWorkloadScheduler.getInstance();
        sched.resetTelemetry();
        sched.setComputeMathMode(HybridWorkloadScheduler.MODE_AUTO_HYBRID);

        // Ramp above 85% -> must latch GPU pressure ON
        for (int i = 0; i < 30; i++) {
            sched.updateTelemetryValues(92.0f, 17.0f);
        }
        assertTrue(sched.isGpuPressureLatched(), "GPU pressure must latch ON above 85%");
        assertEquals(6, sched.getRecommendedOpenVklUpdateIntervalFrames(), "High pressure OpenVKL interval");
        assertEquals(2, sched.getRecommendedMacroBlasBudgetPerFrame(), "High pressure macro BLAS budget");

        // Drop into hysteresis deadband (80%, 13ms) -> must STAY latched ON (zero oscillation!)
        for (int i = 0; i < 15; i++) {
            sched.updateTelemetryValues(80.0f, 13.0f);
        }
        assertTrue(sched.isGpuPressureLatched(), "Hysteresis deadband (75..85%) must keep latch ON");

        // Drop cleanly below 75% & 11.5ms -> must unlatch OFF
        for (int i = 0; i < 40; i++) {
            sched.updateTelemetryValues(55.0f, 7.0f);
        }
        assertTrue(!sched.isGpuPressureLatched(), "GPU pressure must unlatch OFF below 75% / 11.5ms");

        // Verify explicit CPU/GPU overrides
        sched.setComputeMathMode(HybridWorkloadScheduler.MODE_CPU_HEAVY);
        assertEquals(4, sched.getRecommendedOpenVklUpdateIntervalFrames(), "CPU-heavy OpenVKL interval");
        sched.setComputeMathMode(HybridWorkloadScheduler.MODE_GPU_HEAVY);
        assertEquals(16, sched.getRecommendedOpenVklUpdateIntervalFrames(), "GPU-heavy OpenVKL interval");
        sched.setComputeMathMode(HybridWorkloadScheduler.MODE_AUTO_HYBRID);
        sched.resetTelemetry();
    }

    private static void testUpscalerAndLowLatencyProbes() {
        VulkanXessUpscaler xess = VulkanXessUpscaler.getInstance();
        xess.probeXellAndXefgCapabilities();
        xess.configureAdvanced(0, 0.85f, 1.0f);
        String xellStatus = xess.getXellStatusLabel();
        assertTrue(xellStatus != null && !xellStatus.isEmpty(), "XeLL status label must be non-empty");
        System.out.print("[XeLL=" + xellStatus + "] ");
        // Exercise adaptive Vulkan low-latency pacing in On and Boost modes without throwing
        xess.applyXellLowLatencyPacing(1, 5.0f);
        xess.applyXellLowLatencyPacing(2, 4.0f);

        VulkanDlssUpscaler dlss = VulkanDlssUpscaler.getInstance();
        dlss.configureStreamlineExtras(true, 1, true, 0.5f, 0.25f, 0.35f);
        dlss.configureReflex(true, true);
        // Verify headless queries never throw
        boolean anyCrash = false;
        try {
            dlss.isDlssSupported();
            dlss.isDlssRrSupported();
            dlss.isDlssGSupported();
            dlss.isNisSupported();
            dlss.isReflexSupported();
            dlss.isDeepDvcSupported();
            dlss.isDlssNrSupported();
        } catch (Throwable t) {
            anyCrash = true;
        }
        assertTrue(!anyCrash, "Streamline feature queries must be safe when headless");
    }

    private static void testOidnPhotoDenoiserGracefulLifecycle() {
        OidnPhotoDenoiser oidn = OidnPhotoDenoiser.getInstance();
        oidn.setPhotoModeEnabled(true);
        assertTrue(oidn.isPhotoModeEnabled(), "OIDN photo mode toggle must reflect true");

        // Reject invalid / null / undersized arrays cleanly without native crash
        assertTrue(!oidn.denoiseHdrRgb32(null, new float[12], 2, 2), "Null input must return false");
        assertTrue(!oidn.denoiseHdrRgb32(new float[3], new float[12], 2, 2), "Undersized input must return false");

        // Exercise tiny 16x16 HDR buffer if OIDN DLL is available on this host
        float[] in = new float[16 * 16 * 3];
        float[] out = new float[16 * 16 * 3];
        for (int i = 0; i < in.length; i++) {
            in[i] = 0.25f + (i % 7) * 0.05f;
        }
        boolean ran = oidn.denoiseHdrRgb32(in, out, 16, 16);
        if (ran) {
            System.out.print("[OIDN-RT-OK] ");
            boolean finite = true;
            for (float v : out) {
                if (!Float.isFinite(v)) {
                    finite = false;
                    break;
                }
            }
            assertTrue(finite, "OIDN output pixels must all be finite");
        } else {
            System.out.print("[OIDN-Fallback] ");
        }
        oidn.setPhotoModeEnabled(false);
        oidn.destroy();
    }
}
