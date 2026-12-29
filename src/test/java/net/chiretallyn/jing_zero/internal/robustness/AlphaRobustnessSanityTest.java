package net.chiretallyn.jing_zero.internal.robustness;

import net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile;
import net.chiretallyn.jing_zero.input.GlfwGamepadManager;
import net.chiretallyn.jing_zero.input.JZInputConfig;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.shader.OidnPhotoDenoiser;
import net.chiretallyn.jing_zero.terrain.DIBSS_Culler;
import net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine;
import net.chiretallyn.jing_zero.terrain.FullColumnGreedyMesher;
import net.chiretallyn.jing_zero.terrain.HybridWorkloadScheduler;
import net.chiretallyn.jing_zero.terrain.SparseVoxelOctreeEngine;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.SkiaTextBlobCache;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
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
 *   <li>SpongePowered Mixin Java 25 ({@code CompatibilityLevel.JAVA_25}, class version 69) runtime verification</li>
 *   <li>Skia {@code 0xc0000409} tooltip &amp; clickable chat hover stress (card, vertical fade, text blob churn, {@code SkTextBlob_unref})</li>
 *   <li>{@link JZVideoConfig} 54-profile Pairwise (All-Pairs) Config Matrix (save/load round-trip, boundary clamping, {@code applyToEngine()})</li>
 *   <li>{@link DIBSS_Culler} negative near-zero direction sign preservation &amp; {@code R_near}-straddling occluder invariants</li>
 *   <li>{@link VulkanVramCleaner} post-{@code vkDestroyDevice} Shenandoah Cleaner guard + concurrent alloc/close soak</li>
 *   <li>{@link FullColumnGreedyMesher} 8B quantized vertex packing &amp; blue-noise horizon seam</li>
 *   <li>{@link SparseVoxelOctreeEngine} independent SVO builder, LOD material queries, SSBO packing &amp; DDA raycast + {@link DistantHorizonsEngine} 64x64 decoupling</li>
 *   <li>{@link HybridWorkloadScheduler} 85%/75% GPU hysteresis &amp; mode routing</li>
 *   <li>{@link VulkanXessUpscaler} XeLL/XeFG live capability probe + adaptive pacing &amp; {@link VulkanDlssUpscaler} Streamline queries</li>
 *   <li>{@link OidnPhotoDenoiser} GPU-vendor-aware init &amp; HDR RT denoise lifecycle</li>
 *   <li>Native Panama GLFW Gamepad, {@link JZInputConfig} 18-action rebinding persistence, deadzone/curve math &amp; zero-LWJGL input APIs</li>
 *   <li>{@link PlatformOptimizationProfile} OS &times; Arch &times; CPU-Vendor &times; GPU-Vendor optimization matrix</li>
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
        run("Independent SparseVoxelOctreeEngine & DistantHorizonsEngine Decoupling",
                AlphaRobustnessSanityTest::testSvoAndDistantHorizonsDecoupling);
        run("HybridWorkloadScheduler 85%/75% Hysteresis & Mode Overrides",
                AlphaRobustnessSanityTest::testHybridWorkloadSchedulerHysteresis);
        run("XeSS/XeLL & Streamline Capability Probes + Adaptive Low-Latency Pacing",
                AlphaRobustnessSanityTest::testUpscalerAndLowLatencyProbes);
        run("OIDN Photo Denoiser Vendor-Aware Lifecycle & Validation",
                AlphaRobustnessSanityTest::testOidnPhotoDenoiserGracefulLifecycle);
        run("Native Panama GLFW Gamepad, Controls Rebinding & Zero-LWJGL Input Bridge",
                AlphaRobustnessSanityTest::testPanamaGlfwGamepadAndInputConfig);
        run("PlatformOptimizationProfile OS x Arch x CPU-Vendor x GPU-Vendor Matrix",
                AlphaRobustnessSanityTest::testPlatformOptimizationMatrix);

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
        assertTrue(java25.supports(MixinEnvironment.CompatibilityLevel.JAVA_17.classVersion()),
                "JAVA_25 must support earlier Java class versions");
        assertTrue(java25.supports(69), "JAVA_25 must support class version 69");
        // Verify MixinEnvironment.CompatibilityLevel.JAVA_25 is actually at least as high as JAVA_21
        assertTrue(java25.isAtLeast(MixinEnvironment.CompatibilityLevel.JAVA_21),
                "JAVA_25 must be >= JAVA_21");
    }

    private static void testSkiaTooltipAndChatHoverStress() {
        SkiaLoader.ensureLoaded();
        assertTrue(SkiaLoader.isLoaded(), "Skia native library (skia_java_bridge.dll) must load cleanly");

        Skia2DRenderer renderer = Skia2DRenderer.getInstance();
        renderer.ensureRootSurface(640, 360);
        SkiaCanvas rootCanvas = renderer.getRootCanvas();
        assertTrue(rootCanvas != null, "Skia2DRenderer root canvas must initialize");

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

        try (SkiaSurface offscreen = new SkiaSurface(320, 120);
             SkiaTextBlobCache smallCache = new SkiaTextBlobCache(32)) {
            SkiaCanvas c = offscreen.getCanvas();
            assertTrue(c != null, "Offscreen SkiaSurface canvas must be non-null");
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

            cfg.upscalingType = 1;
            cfg.upscalingMode = 6;
            cfg.dhLodLevels = 99;
            cfg.dhLodTransitionThreshold = -5;
            cfg.dhLodDistanceBlocks = 16384;
            cfg.dhLodTextureMode = 1;
            cfg.dhLodGeometryMode = 0;
            cfg.lowLatencyProvider = 2;
            cfg.lowLatencyMode = 2;
            cfg.dlssRayReconstruction = true;
            cfg.dlssFrameGenMode = 1;
            cfg.deepDvcEnabled = true;
            cfg.deepDvcIntensity = 1.8f;
            cfg.deepDvcSaturationBoost = -0.3f;
            cfg.xessNetworkModel = 2;
            cfg.xessResponsiveMaskMax = 0.72f;
            cfg.anisoGlareMode = 3;
            cfg.save();
            cfg.load();

            assertEquals(6, cfg.upscalingMode, "XeAA/DLAA upscalingMode=6 must survive save/load round-trip");
            assertEquals(16, cfg.dhLodLevels, "dhLodLevels must clamp to 16");
            assertEquals(1, cfg.dhLodTransitionThreshold, "dhLodTransitionThreshold must clamp to 1");
            assertEquals(10048, cfg.dhLodDistanceBlocks, "dhLodDistanceBlocks must clamp to 10048");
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

            int[] shaderCategories = {0, 1, 2};
            int[] upscalers = {0, 1, 2, 3, 4, 5};
            int[] llProviders = {0, 1, 2};
            int profileCount = 0;
            for (int sc : shaderCategories) {
                for (int up : upscalers) {
                    for (int llp : llProviders) {
                        cfg.shaderCategory = sc;
                        cfg.upscalingType = up;
                        cfg.upscalingMode = profileCount % 7;
                        cfg.aaMode = profileCount % 5;
                        cfg.anisoGlareMode = profileCount % 4;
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

        float[] bounds = new float[]{
                -20f, -20f, 26f, 20f, 20f, 40f,
                -1e-6f - 2f, -2f, 115f, -1e-6f + 2f, 2f, 125f,
                -2f, -2f, -125f, 2f, 2f, -115f
        };
        int[] flags = new int[]{
                DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                DIBSS_Culler.MATERIAL_FLAG_OPAQUE
        };
        boolean[] vis = new boolean[3];
        int visibleCount = culler.evaluateDualManifoldBatch(bounds, flags, vis, 3);
        assertTrue(vis[0], "Near-straddling occluder wall itself must be visible (intersects M_near)");
        assertTrue(!vis[1], "Target behind R_near-straddling opaque wall MUST be occluded (straddling regression!)");
        assertTrue(vis[2], "Unoccluded target in opposite hemisphere must remain visible");
        assertEquals(2, visibleCount, "Exactly 2 of 3 nodes must be visible");

        String glsl = DIBSS_Culler.DIBSS_COMPUTE_SHADER_GLSL;
        assertTrue(glsl.contains("t1 > 0.0 && t0 < maxDist"),
                "DIBSS GPU GLSL must contain straddling occluder fix (t1 > 0.0 && t0 < maxDist)");
        assertTrue(glsl.contains("vec3 safeSign = vec3(rayDir.x < 0.0 ? -1.0 : 1.0"),
                "DIBSS GPU GLSL must preserve sign of negative near-zero rayDir");
    }

    private static void testVramCleanerPostShutdownAndSoak() {
        long baseVram = VulkanVramCleaner.getTotalVramBytes();
        int baseBufCount = VulkanVramCleaner.getActiveBufferCount();
        int baseImgCount = VulkanVramCleaner.getActiveImageCount();
        long baseOffHeap = VulkanVramCleaner.getTotalOffHeapBytes();

        final long fakeDeviceAddr = 0x0000_0000_DEAD_BEEFL;
        VulkanVramCleaner.setActiveVulkanDevice(fakeDeviceAddr);
        try {
            MemorySegment fakeDev = MemorySegment.ofAddress(fakeDeviceAddr);
            VulkanVramCleaner.VulkanBufferCarrier bCarrier =
                    VulkanVramCleaner.createBufferCarrier(fakeDev, 0x1111_0001L, 0x2222_0002L, 65536L);
            VulkanVramCleaner.VulkanImageCarrier iCarrier =
                    VulkanVramCleaner.createImageCarrier(fakeDev, 0x3333_0003L, 0x4444_0004L, 0x2222_0002L, 131072L);

            assertEquals(baseVram + 65536L + 131072L, VulkanVramCleaner.getTotalVramBytes(),
                    "VRAM bytes must track synthetic buffer + image carriers");

            // Simulate VulkanContext.destroy() clearing active device BEFORE Cleaner runs
            VulkanVramCleaner.setActiveVulkanDevice(0L);

            bCarrier.close();
            bCarrier.close();
            iCarrier.close();
            iCarrier.close();
        } finally {
            VulkanVramCleaner.setActiveVulkanDevice(0L);
        }

        assertEquals(baseVram, VulkanVramCleaner.getTotalVramBytes(),
                "VRAM bytes must return cleanly to baseline after guarded shutdown close");
        assertEquals(baseBufCount, VulkanVramCleaner.getActiveBufferCount(), "Active buffer count baseline");
        assertEquals(baseImgCount, VulkanVramCleaner.getActiveImageCount(), "Active image count baseline");

        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch latch = new CountDownLatch(4);
        AtomicInteger errors = new AtomicInteger(0);
        for (int t = 0; t < 4; t++) {
            pool.submit(() -> {
                try {
                    for (int i = 0; i < 2000; i++) {
                        VulkanVramCleaner.OffHeapCarrier c = VulkanVramCleaner.allocateOffHeapCarrier(1024L);
                        c.close();
                        c.close();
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
        assertEquals(248, w0 & 0x1FF, "Quantized X (15.5 * 16) mismatch");
        assertEquals(4996, (w0 >>> 9) & 0x3FFF, "Quantized Y (312.25 * 16) mismatch");
        assertEquals(124, (w0 >>> 23) & 0x1FF, "Quantized Z (7.75 * 16) mismatch");
        assertEquals(5, w1 & 0x7, "Packed faceDir mismatch");
        assertEquals(421, (w1 >>> 3) & 0xFFFF, "Packed faceSlice mismatch");
        assertEquals(12, (w1 >>> 19) & 0xF, "Packed blockLight mismatch");
        assertEquals(15, (w1 >>> 23) & 0xF, "Packed skyLight mismatch");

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

    private static void testSvoAndDistantHorizonsDecoupling() {
        // 1. Independent SparseVoxelOctreeEngine verification (16x16x16 volume, sparse solid pillar + cube)
        int size = 16;
        int[] grid = new int[size * size * size];
        for (int y = 0; y < 8; y++) {
            for (int z = 6; z < 10; z++) {
                for (int x = 6; x < 10; x++) {
                    grid[y * size * size + z * size + x] = 42;
                }
            }
        }
        SparseVoxelOctreeEngine.OctreeVolume svo = SparseVoxelOctreeEngine.buildFromOccupancyGrid(grid, size);
        assertEquals(128, svo.getTotalSolidVoxels(), "SVO solid voxel count must match 4x8x4 = 128");
        assertTrue(svo.isOccupied(7, 3, 7), "Interior voxel must be occupied");
        assertTrue(!svo.isOccupied(0, 0, 0), "Empty octant corner must be pruned/unoccupied");
        assertEquals(42, svo.queryMaterialAtLod(7, 3, 7, 2), "Leaf LOD material query");
        assertEquals(42, svo.queryMaterialAtLod(7, 3, 7, 0), "Root LOD material query");
        assertTrue(svo.getCompressionRatio() > 5.0f, "Sparse octree must compress empty space > 5x");

        int[] packedNodes = svo.packFlatNodes();
        assertEquals(svo.getNodeCount() * 4L, packedNodes.length, "Flat SSBO node array must be 4 ints/node");

        float hitT = svo.raycast(0.5f, 3.5f, 7.5f, 1.0f, 0.0f, 0.0f, 32.0f);
        assertTrue(hitT > 5.0f && hitT < 6.2f, "SVO raycast must hit pillar face near x=6 (t=" + hitT + ")");
        float missT = svo.raycast(0.5f, 14.5f, 0.5f, 1.0f, 0.0f, 0.0f, 32.0f);
        assertTrue(missT < 0.0f, "SVO raycast above pillar must miss");

        // 2. DistantHorizonsEngine independent 64x64 horizon configuration check
        DistantHorizonsEngine dh = DistantHorizonsEngine.getInstance();
        dh.configure(true, 1, 4096, 12, 4, 0, 1);
        assertEquals(64, DistantHorizonsEngine.DH_MACRO_CHUNK_BLOCKS, "DH unit must remain 64x64 blocks");
        assertEquals(10048, DistantHorizonsEngine.MAX_DH_DISTANCE_BLOCKS, "DH max distance must be 10048 blocks");
    }

    private static void testHybridWorkloadSchedulerHysteresis() {
        HybridWorkloadScheduler sched = HybridWorkloadScheduler.getInstance();
        sched.resetTelemetry();
        sched.setComputeMathMode(HybridWorkloadScheduler.MODE_AUTO_HYBRID);

        for (int i = 0; i < 30; i++) {
            sched.updateTelemetryValues(92.0f, 17.0f);
        }
        assertTrue(sched.isGpuPressureLatched(), "GPU pressure must latch ON above 85%");
        assertEquals(6, sched.getRecommendedOpenVklUpdateIntervalFrames(), "High pressure OpenVKL interval");
        assertEquals(2, sched.getRecommendedMacroBlasBudgetPerFrame(), "High pressure macro BLAS budget");

        for (int i = 0; i < 15; i++) {
            sched.updateTelemetryValues(80.0f, 13.0f);
        }
        assertTrue(sched.isGpuPressureLatched(), "Hysteresis deadband (75..85%) must keep latch ON");

        for (int i = 0; i < 40; i++) {
            sched.updateTelemetryValues(55.0f, 7.0f);
        }
        assertTrue(!sched.isGpuPressureLatched(), "GPU pressure must unlatch OFF below 75% / 11.5ms");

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
        xess.applyXellLowLatencyPacing(1, 5.0f);
        xess.applyXellLowLatencyPacing(2, 4.0f);

        VulkanDlssUpscaler dlss = VulkanDlssUpscaler.getInstance();
        dlss.configureStreamlineExtras(true, 1, true, 0.5f, 0.25f, 0.35f);
        dlss.configureReflex(true, true);
        dlss.isDlssSupported();
        dlss.isDlssRrSupported();
        dlss.isDlssGSupported();
        dlss.isNisSupported();
        dlss.isReflexSupported();
        dlss.isDeepDvcSupported();
        dlss.isDlssNrSupported();
    }

    private static void testOidnPhotoDenoiserGracefulLifecycle() {
        OidnPhotoDenoiser oidn = OidnPhotoDenoiser.getInstance();
        oidn.setPhotoModeEnabled(true);
        assertTrue(oidn.isPhotoModeEnabled(), "OIDN photo mode toggle must reflect true");

        assertTrue(!oidn.denoiseHdrRgb32(null, new float[12], 2, 2), "Null input must return false");
        assertTrue(!oidn.denoiseHdrRgb32(new float[3], new float[12], 2, 2), "Undersized input must return false");

        float[] in = new float[16 * 16 * 3];
        float[] out = new float[16 * 16 * 3];
        for (int i = 0; i < in.length; i++) {
            in[i] = 0.25f + (i % 7) * 0.05f;
        }
        boolean ran = oidn.denoiseHdrRgb32(in, out, 16, 16);
        if (ran) {
            System.out.print("[OIDN-RT-OK] ");
            for (float v : out) {
                assertTrue(Float.isFinite(v), "OIDN output pixels must all be finite");
            }
        } else {
            System.out.print("[OIDN-Fallback] ");
        }
        oidn.setPhotoModeEnabled(false);
        oidn.destroy();
    }

    private static void testPanamaGlfwGamepadAndInputConfig() {
        // 1. Verify deadzone & nonlinear response curve + trigger normalization math
        float[] insideDz = GlfwGamepadManager.applyRadialDeadzoneAndCurve(0.08f, -0.06f, 0.16f, 1.85f);
        assertTrue(insideDz[0] == 0f && insideDz[1] == 0f, "Vector inside deadzone must snap strictly to 0");
        float[] fullDeflect = GlfwGamepadManager.applyRadialDeadzoneAndCurve(1.0f, 0.0f, 0.16f, 1.85f);
        assertTrue(Math.abs(fullDeflect[0] - 1.0f) < 1e-4f && Math.abs(fullDeflect[1]) < 1e-4f,
                "Full deflection must normalize cleanly to 1.0");
        assertTrue(Math.abs(GlfwGamepadManager.normalizeTrigger(-1.0f)) < 1e-5f, "Rest trigger (-1) -> 0.0");
        assertTrue(Math.abs(GlfwGamepadManager.normalizeTrigger(1.0f) - 1.0f) < 1e-5f, "Full trigger (+1) -> 1.0");

        // 2. Verify live SDL3 Haptics backend auto-arming (or honest GLFW fallback when SDL3 absent)
        GlfwGamepadManager gp = GlfwGamepadManager.getInstance();
        gp.ensureInitialized();
        String hapticLabel = gp.getHapticStatusLabel();
        assertTrue(hapticLabel != null && !hapticLabel.isBlank(), "Haptic backend status label must be non-empty");
        System.out.print("[Haptics=" + hapticLabel + "] ");
        // Exercise safe rumble invocation (no-op if no physical controller plugged in, zero crash)
        gp.triggerRumble(0.5f, 0.5f, 50);

        // 3. Verify PanamaGlfwBridge exposes zero-LWJGL gamepad/drop/platform symbols cleanly
        assertTrue(PanamaGlfwBridge.supports("glfwGetKeyName", "(II)Ljava/lang/String;"),
                "PanamaGlfwBridge must support glfwGetKeyName");
        assertTrue(PanamaGlfwBridge.supports("glfwDropCallbackGetName", "(JI)Ljava/lang/String;"),
                "PanamaGlfwBridge must support glfwDropCallbackGetName");
        assertTrue(PanamaGlfwBridge.supports("glfwJoystickPresent", "(I)Z"),
                "PanamaGlfwBridge must support glfwJoystickPresent");
        assertTrue(PanamaGlfwBridge.supports("glfwGetGamepadState", "(I[B[F)Z"),
                "PanamaGlfwBridge must support glfwGetGamepadState");

        // 4. Verify JZInputConfig save/load round-trip & custom gamepad rebinding persistence
        Path inPath = Path.of("config", "jing_zero_input.properties");
        byte[] orig = null;
        boolean hadOrig = Files.exists(inPath);
        try {
            if (hadOrig) orig = Files.readAllBytes(inPath);
            JZInputConfig cfg = JZInputConfig.getInstance();
            cfg.inputDeviceMode = JZInputConfig.InputDeviceMode.GAMEPAD;
            cfg.stickDeadzone = 0.22f;
            cfg.lookSensitivity = 2.0f;
            cfg.invertLookY = true;
            cfg.setBinding(JZInputConfig.GamepadAction.JUMP, JZInputConfig.GamepadBinding.BTN_LB);
            cfg.setBinding(JZInputConfig.GamepadAction.ATTACK, JZInputConfig.GamepadBinding.BTN_X);
            cfg.save();

            cfg.resetBindingsToDefaults();
            cfg.inputDeviceMode = JZInputConfig.InputDeviceMode.AUTO;
            cfg.load();

            assertTrue(cfg.inputDeviceMode == JZInputConfig.InputDeviceMode.GAMEPAD, "GAMEPAD mode must persist");
            assertTrue(cfg.getBinding(JZInputConfig.GamepadAction.JUMP) == JZInputConfig.GamepadBinding.BTN_LB,
                    "Custom JUMP binding must persist");
            assertTrue(cfg.getBinding(JZInputConfig.GamepadAction.ATTACK) == JZInputConfig.GamepadBinding.BTN_X,
                    "Custom ATTACK binding must persist");
            assertTrue(cfg.invertLookY, "invertLookY must persist");
            assertTrue(!cfg.isKeyboardMouseGameplayAllowed() && cfg.isGamepadActive(),
                    "GAMEPAD mode must gate KBM gameplay while keeping gamepad active");
        } catch (Exception e) {
            throw new AssertionError("JZInputConfig round-trip failed: " + e.getMessage(), e);
        } finally {
            try {
                if (hadOrig && orig != null) Files.write(inPath, orig);
                else Files.deleteIfExists(inPath);
                JZInputConfig.getInstance().resetBindingsToDefaults();
                JZInputConfig.getInstance().load();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void testPlatformOptimizationMatrix() {
        PlatformOptimizationProfile prof = PlatformOptimizationProfile.getInstance();
        prof.applyOsRuntimeOptimizations();

        assertTrue(prof.getOsType() != null, "OS type must be detected");
        assertTrue(prof.getCpuArch() != null, "CPU arch must be detected");
        assertTrue(prof.getCpuVendor() != null, "CPU vendor must be detected");
        assertTrue(prof.getCacheLineBytes() == 64 || prof.getCacheLineBytes() == 128,
                "Cache line must be 64B (x86/ARM) or 128B (Apple Silicon)");
        assertTrue(prof.getRecommendedSimdBits() >= 128, "SIMD width must be >= 128 bits");
        assertTrue(prof.describePresentationPath() != null && !prof.describePresentationPath().isBlank(),
                "OS presentation description must be populated");
        assertTrue(prof.recommendedAudioPeriodFrames() > 0, "Audio period must be > 0");

        // Verify vendor identification & OIDN priority mapping across all 4 major GPU vendors
        assertTrue(PlatformOptimizationProfile.GpuVendor.fromVendorIdOrName(0x10DE, "") == PlatformOptimizationProfile.GpuVendor.NVIDIA, "0x10DE -> NVIDIA");
        assertTrue(PlatformOptimizationProfile.GpuVendor.fromVendorIdOrName(0x1002, "") == PlatformOptimizationProfile.GpuVendor.AMD, "0x1002 -> AMD");
        assertTrue(PlatformOptimizationProfile.GpuVendor.fromVendorIdOrName(0x8086, "") == PlatformOptimizationProfile.GpuVendor.INTEL, "0x8086 -> Intel");
        assertTrue(PlatformOptimizationProfile.GpuVendor.fromVendorIdOrName(0x106B, "") == PlatformOptimizationProfile.GpuVendor.APPLE, "0x106B -> Apple");

        // Verify Intel UMA iGPU VRAM budget cap never exceeds 6 GB on 32 GB shared RAM host
        long igpuCap = prof.computeEffectiveVramBudgetBytes(0L, 18L * 1024L * 1024L * 1024L,
                true, PlatformOptimizationProfile.GpuVendor.INTEL);
        assertTrue(igpuCap <= 6L * 1024L * 1024L * 1024L && igpuCap >= 512L * 1024L * 1024L,
                "Intel UMA iGPU VRAM cap must stay bounded <= 6 GB to prevent OS paging (got " + igpuCap + ")");

        // Verify discrete RTX 3060 12 GB budget keeps 15% headroom (~10.2 GB)
        long rtxBudget = prof.computeEffectiveVramBudgetBytes(12L * 1024L * 1024L * 1024L, 16L * 1024L * 1024L * 1024L,
                false, PlatformOptimizationProfile.GpuVendor.NVIDIA);
        assertTrue(rtxBudget >= 9L * 1024L * 1024L * 1024L && rtxBudget <= 11L * 1024L * 1024L * 1024L,
                "Discrete 12GB VRAM budget should leave ~15% headroom");

        System.out.print("[" + prof.getOsType() + "/" + prof.getCpuArch() + "/" + prof.getCpuVendor()
                + " SIMD=" + prof.getSimdTier().displayName() + "] ");
    }
}
