package net.chiretallyn.jing_zero.internal.boost;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import net.chiretallyn.advisor.AdvisorLoader;
import net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig;
import net.chiretallyn.jing_zero.entity.Item2DMeshExtractor;
import net.chiretallyn.jing_zero.profiler.AdvisorProfilerBackend;
import net.chiretallyn.jing_zero.profiler.JzProfilerCommand;
import net.chiretallyn.jing_zero.profiler.JzProfilerManager;
import net.chiretallyn.jing_zero.profiler.NvtxProfilerBackend;
import net.chiretallyn.jing_zero.profiler.ProfilerDomain;
import net.chiretallyn.jing_zero.profiler.ProfilerTool;
import net.chiretallyn.jing_zero.profiler.TraceTimelineRecorder;
import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.server.tick.SynchronizedLongLinkedOpenHashSet;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickDag;
import net.chiretallyn.jing_zero.shader.ShaderSystem;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanDlssUpscaler;
import net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline;
import net.chiretallyn.nvtx.NvtxLoader;
import net.chiretallyn.vtune.VtuneLoader;
import net.minecraft.client.renderer.block.model.BlockElement;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Direction;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Comprehensive headless verification suite covering all 4 Boost-Combo workstreams:
 * <ol>
 *   <li>Hybrid RT/Rasterization settings, resolution-adaptive RT cutoff, DH meshlet builder, compiled SPIR-V</li>
 *   <li>TBB parallel tick DAG concurrency stress, worker exception resilience, deferred mutation queue</li>
 *   <li>Mip-scaled watertight 2D item mesh extraction (synthetic manifold invariants + real KTX2 mips 0..6)</li>
 *   <li>Unified Intel VTune / Intel Advisor / NVIDIA NVTX profiler + Brigadier /jz command + subprocess JVM flags</li>
 * </ol>
 */
public final class BoostComboVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        if (args.length > 0 && "--profiler-probe".equals(args[0])) {
            runProfilerSubprocessProbe();
            return;
        }
        if (args.length > 0 && "--dlss-probe".equals(args[0])) {
            runDlssSubprocessProbe();
            return;
        }

        System.out.println("================================================================================");
        System.out.println("  JingZero Boost-Combo Full Verification Suite (4 Workstreams + Edge Cases)");
        System.out.println("================================================================================");

        // Workstream A
        test("A1. Video Config Hybrid RT/Raster Defaults & XML Round-Trip", BoostComboVerificationTest::testVideoConfigHybridDefaults);
        test("A2. Resolution & FOV Adaptive RT-to-Raster Cutoff Math + Edge Cases", BoostComboVerificationTest::testAdaptiveRtCutoffMath);
        test("A3. Distant Horizons Raster Meshlet Builder + Edge Cases", BoostComboVerificationTest::testDhMeshletBuilder);
        test("A4. Compiled SPIR-V Shaders Magic & Non-Empty Integrity", BoostComboVerificationTest::testCompiledSpirvIntegrity);
        test("A5. DH Meshlet Builder Zero Truncation on 200 Unshared Quads (400 Tris)", BoostComboVerificationTest::testDhMeshletZeroTruncation);
        test("A6. NVIDIA Streamline Host SDK Version Live slInit == 0 Probe", BoostComboVerificationTest::testStreamlineLiveSlInit);

        // Workstream B
        test("B1. TBB Cooperative Parallel DAG 2000-Item Stress & Pump", BoostComboVerificationTest::testTbbCooperativeDagStress);
        test("B2. TBB Cooperative DAG Worker Exception Resilience (No Deadlock)", BoostComboVerificationTest::testTbbDagExceptionResilience);
        test("B3. DeferredServerMutationQueue 8-Thread Concurrency & Deterministic Drain", BoostComboVerificationTest::testDeferredMutationQueueConcurrency);
        test("B4. SynchronizedLongLinkedOpenHashSet 8-Thread Concurrency Stress", BoostComboVerificationTest::testSynchronizedLongLinkedSetStress);

        // Workstream C
        test("C1. Watertight 2D Item Manifold Invariants (Donut, Checker, Single, Empty)", BoostComboVerificationTest::testWatertightItemSyntheticInvariants);
        test("C2. Watertight BlockElement Generation & UV [0..16] Bounds", BoostComboVerificationTest::testWatertightBlockElements);
        test("C3. Real KTX2 Mip-Scaled Extraction (diamond_sword Mips 0..6 -> 1024px..16px)", BoostComboVerificationTest::testRealKtx2MipScaledExtraction);
        test("C4. Exact Half-Texel FP16 UV Invariant Across All 7 Mips + Atlas Sub-Rect", BoostComboVerificationTest::testHalfTexelFp16UvAndAtlasSubRect);

        // Workstream D
        test("D1. Profiler Default-Disabled Zero-Overhead Contract", BoostComboVerificationTest::testProfilerDefaultDisabled);
        test("D2. Windows CLI Auto-Discovery (VTune, Advisor, Nsight Systems, Nsight Compute)", BoostComboVerificationTest::testProfilerCliDiscovery);
        test("D3. TraceTimelineRecorder Multi-Thread Perfetto JSON + Summary Output", BoostComboVerificationTest::testTraceTimelineRecorder);
        test("D4. Brigadier /jz profiler Command Tree Parsing & Validation", BoostComboVerificationTest::testBrigadierCommandTree);
        test("D5. Subprocess Real Profiling Flags (-Djz.profile=true + FramePointer + DebugNonSafepoints)", BoostComboVerificationTest::testProfilerSubprocessActive);
        test("D6. Nvtx Windows 5-Col nsys Parser & Advisor Active Result Dir Discovery", BoostComboVerificationTest::testProfilerCliParsers);

        // Workstream E (Review Regression Guards)
        test("E1. RenderTypeTextureExtractor Live Forge RenderType Reflection (Java 25)", BoostComboVerificationTest::testRenderTypeTextureExtractorLive);
        test("E2. GpuEntityModelCompiler Wrapped Consumers & Coplanar Overlay Inflation", BoostComboVerificationTest::testEntityWrapperAndOverlayInflation);
        test("E3. Water Fallback Tint Non-White & Zero Missing Thunder Sound Entries", BoostComboVerificationTest::testWaterFallbackTintAndSoundsJson);
        test("E4. Vulkan Sampler Constants & Texture ShaderMode Bounds", BoostComboVerificationTest::testVulkanSamplerEnumsAndShaderMode);

        System.out.println("================================================================================");
        System.out.printf("  BOOST-COMBO RESULTS: Passed: %d | Failed: %d%n", passed, failed);
        System.out.println("================================================================================");

        if (failed > 0) {
            throw new RuntimeException("BoostComboVerificationTest failed with " + failed + " failure(s)!");
        }
    }

    // =========================================================================
    // WORKSTREAM A
    // =========================================================================

    private static void testVideoConfigHybridDefaults() throws Exception {
        Path tmpDir = Files.createTempDirectory("jz-boost-xml-");
        Path prevCfg = JZUnifiedXmlConfig.getConfigPath();
        try {
            Path xmlFile = tmpDir.resolve("jing_zero.xml");
            JZUnifiedXmlConfig.overrideConfigPathForTest(xmlFile);

            JZVideoConfig cfg = JZVideoConfig.getInstance();
            cfg.dhRasterShadingOnly = true;
            cfg.adaptiveDistanceRasterShading = true;
            cfg.save();

            // Flip both flags to false, persist, and reload from isolated XML
            cfg.dhRasterShadingOnly = false;
            cfg.adaptiveDistanceRasterShading = false;
            cfg.save();

            // Reset fields in memory then reload from disk
            cfg.dhRasterShadingOnly = true;
            cfg.adaptiveDistanceRasterShading = true;
            JZUnifiedXmlConfig.reload();
            cfg.load();
            assertFalse(cfg.dhRasterShadingOnly, "JZVideoConfig XML round-trip dhRasterShadingOnly=false");
            assertFalse(cfg.adaptiveDistanceRasterShading, "JZVideoConfig XML round-trip adaptiveDistanceRasterShading=false");

            // Restore defaults
            cfg.dhRasterShadingOnly = true;
            cfg.adaptiveDistanceRasterShading = true;
            cfg.save();
        } finally {
            JZUnifiedXmlConfig.overrideConfigPathForTest(prevCfg);
            deleteRecursive(tmpDir);
        }
    }

    private static void testAdaptiveRtCutoffMath() {
        float fov70 = (float) Math.tan(Math.toRadians(35.0)); // ~0.7002
        float renderDist = 256.0f;

        float cut720 = ShaderSystem.computeAdaptiveRtCutoffBlocks(720, fov70, renderDist);
        float cut1080 = ShaderSystem.computeAdaptiveRtCutoffBlocks(1080, fov70, renderDist);
        float cut1440 = ShaderSystem.computeAdaptiveRtCutoffBlocks(1440, fov70, renderDist);
        float cut2160 = ShaderSystem.computeAdaptiveRtCutoffBlocks(2160, fov70, renderDist);

        assertTrue(cut720 >= 32.0f && cut720 < cut1080, "720p cutoff < 1080p cutoff: " + cut720 + " vs " + cut1080);
        assertTrue(cut1080 < cut1440, "1080p cutoff < 1440p cutoff: " + cut1080 + " vs " + cut1440);
        assertTrue(cut1440 < cut2160, "1440p cutoff < 4K cutoff: " + cut1440 + " vs " + cut2160);
        assertTrue(cut2160 <= renderDist, "4K cutoff must not exceed renderDistBlocks");

        // Zooming in (smaller tanHalfFovY) increases pixel density -> cutoff distance must increase!
        float fovZoom = (float) Math.tan(Math.toRadians(15.0));
        float cut1080Zoom = ShaderSystem.computeAdaptiveRtCutoffBlocks(1080, fovZoom, renderDist);
        assertTrue(cut1080Zoom > cut1080, "Zoomed FOV must push RT cutoff further: " + cut1080Zoom + " vs " + cut1080);

        // Edge / degenerate inputs must never return NaN/Inf or negative
        float deg1 = ShaderSystem.computeAdaptiveRtCutoffBlocks(0, 0.0f, 16.0f);
        float deg2 = ShaderSystem.computeAdaptiveRtCutoffBlocks(-100, Float.NaN, 128.0f);
        assertTrue(Float.isFinite(deg1) && deg1 >= 32.0f, "Degenerate zero input must be finite >= 32m: " + deg1);
        assertTrue(Float.isFinite(deg2) && deg2 >= 32.0f, "Degenerate NaN input must be finite >= 32m: " + deg2);
    }

    private static void testDhMeshletBuilder() {
        // Edge cases: null / empty / <3 indices must safely return null
        assertTrue(VulkanGraphicsPipeline.buildCachedDhMeshlets(null, null, null, null, null, null, null, null, null, 0, 0) == null,
                "null inputs must return null");
        assertTrue(VulkanGraphicsPipeline.buildCachedDhMeshlets(new float[9], new float[9], new float[6], new int[3],
                null, null, null, null, new int[]{0, 1}, 3, 2) == null, "<3 indices must return null");

        // Build a 2-triangle quad for a Distant Horizons LOD cell
        float[] pos3 = {
                0f, 64f, 0f,
                16f, 64f, 0f,
                16f, 64f, 16f,
                0f, 64f, 16f
        };
        float[] norm3 = {
                0f, 1f, 0f,
                0f, 1f, 0f,
                0f, 1f, 0f,
                0f, 1f, 0f
        };
        float[] uv2 = {0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f};
        int[] rgba = {0xFF55AA44, 0xFF55AA44, 0xFF55AA44, 0xFF55AA44};
        int[] indices = {0, 1, 2, 0, 2, 3};

        VulkanGraphicsPipeline.CachedChunkMeshlets dh = VulkanGraphicsPipeline.buildCachedDhMeshlets(
                pos3, norm3, uv2, rgba, null, null, null, null, indices, 4, 6);
        assertTrue(dh != null, "Valid DH quad must produce CachedChunkMeshlets");
        try {
            assertTrue(dh.meshletCount == 1, "Single quad must produce 1 meshlet, got " + dh.meshletCount);
            assertTrue(dh.vertCount == 4, "Expected 4 deduplicated vertices, got " + dh.vertCount);
            assertTrue(dh.primCount == 2, "Expected 2 primitives, got " + dh.primCount);

            // Verify every packed vertex carries PBR_FLAG_DH_RASTER_SHADED at offset 52
            for (int v = 0; v < dh.vertCount; v++) {
                int fl = dh.vertSeg.get(java.lang.foreign.ValueLayout.JAVA_INT, v * 64L + 52L);
                assertTrue((fl & VulkanGraphicsPipeline.PBR_FLAG_DH_RASTER_SHADED) != 0,
                        "Vertex " + v + " missing PBR_FLAG_DH_RASTER_SHADED flag");
            }
        } finally {
            dh.close();
        }
    }

    private static void testCompiledSpirvIntegrity() throws Exception {
        Path spvDir = Path.of("src/main/resources/shaders/vulkan/compiled");
        assertTrue(Files.isDirectory(spvDir), "Compiled SPIR-V directory must exist: " + spvDir.toAbsolutePath());
        String[] critical = {
                "01_primary_raygen.spv",
                "01_primary_raygen_ser.spv",
                "04_terrain_pbr.spv",
                "stage_rahit.spv",
                "stage_rmiss.spv",
                "08_terrain_meshlet_task.spv",
                "09_terrain_meshlet_gbuf.spv",
                "basic_ui_frag.spv"
        };
        for (String name : critical) {
            Path p = spvDir.resolve(name);
            assertTrue(Files.isRegularFile(p), "Missing compiled SPV: " + name);
            byte[] bytes = Files.readAllBytes(p);
            assertTrue(bytes.length >= 20 && (bytes.length % 4) == 0, "Invalid SPV byte length: " + name);
            int magic = ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            assertTrue(magic == 0x07230203, "Invalid SPIR-V magic in " + name + ": 0x" + Integer.toHexString(magic));
        }
    }

    // =========================================================================
    // WORKSTREAM B
    // =========================================================================

    private static void testTbbCooperativeDagStress() {
        net.chiretallyn.tbb.TbbLoader.load();
        net.chiretallyn.jing_zero.threading.TbbThreadingBridge.init();
        assertTrue(net.chiretallyn.jing_zero.threading.TbbThreadingBridge.isInitialized(),
                "TbbThreadingBridge must initialize for multi-threaded DAG stress");

        final int n = 2000;
        List<Integer> items = new ArrayList<>(n);
        for (int i = 0; i < n; i++) items.add(i);

        AtomicInteger[] visited = new AtomicInteger[n];
        for (int i = 0; i < n; i++) visited[i] = new AtomicInteger(0);
        AtomicInteger pumpCalls = new AtomicInteger(0);
        java.util.Set<Long> workerThreads = java.util.concurrent.ConcurrentHashMap.newKeySet();

        long t0 = System.nanoTime();
        TbbServerTickDag.parallelForEachCooperative(items, 8, idx -> {
            workerThreads.add(Thread.currentThread().threadId());
            visited[idx].incrementAndGet();
            // Simulate tiny CPU tick work
            long x = idx * 2654435761L;
            if ((x & 0x7FFF) == 0) Thread.yield();
        }, () -> {
            pumpCalls.incrementAndGet();
            return false;
        });
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;

        assertTrue(elapsedMs < 10_000L, "Cooperative DAG stress took too long (" + elapsedMs + "ms)");
        assertTrue(workerThreads.size() >= 2, "Expected real multi-threaded TBB execution across >=2 threads, saw " + workerThreads.size());
        for (int i = 0; i < n; i++) {
            int c = visited[i].get();
            if (c != 1) {
                throw new AssertionError("Item " + i + " executed " + c + " times instead of 1");
            }
        }
    }

    private static void testTbbDagExceptionResilience() {
        List<Integer> items = List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16);
        AtomicInteger okCount = new AtomicInteger(0);

        // Even when multiple items throw RuntimeException, cooperative barrier must NEVER deadlock!
        TbbServerTickDag.parallelForEachCooperative(items, 1, idx -> {
            if (idx % 4 == 0) {
                throw new IllegalStateException("Synthetic worker fault on item " + idx);
            }
            okCount.incrementAndGet();
        }, () -> false);

        assertTrue(okCount.get() == 12, "Expected 12 non-throwing items to complete, got " + okCount.get());
    }

    private static void testDeferredMutationQueueConcurrency() throws Exception {
        DeferredServerMutationQueue queue = new DeferredServerMutationQueue();
        int threads = 8;
        int perThread = 1000;
        AtomicInteger executed = new AtomicInteger(0);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        try {
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                pool.execute(() -> {
                    try {
                        start.await();
                        DeferredServerMutationQueue.WorkerScope scope =
                                queue.enterRegionScope("minecraft:overworld", tid & 3, tid, 0);
                        try {
                            assertTrue(DeferredServerMutationQueue.isOnParallelTickWorker(),
                                    "Worker thread must be flagged as parallel tick worker");
                            for (int i = 0; i < perThread; i++) {
                                queue.defer(executed::incrementAndGet);
                            }
                        } finally {
                            queue.exitRegionScope(scope);
                        }
                        assertFalse(DeferredServerMutationQueue.isOnParallelTickWorker(),
                                "Worker thread must clear parallel flag on exit");
                    } catch (Throwable ignored) {
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(15, TimeUnit.SECONDS), "Mutation queue worker threads timed out");
        } finally {
            pool.shutdownNow();
        }

        int drained = queue.drainOnServerThread();
        assertTrue(drained == threads * perThread,
                "Expected " + (threads * perThread) + " drained mutations, got " + drained);
        assertTrue(executed.get() == threads * perThread,
                "Expected " + (threads * perThread) + " executed mutations, got " + executed.get());
    }

    // =========================================================================
    // WORKSTREAM C
    // =========================================================================

    private static void testWatertightItemSyntheticInvariants() {
        // 1. Empty / all-transparent mask must return null safely
        boolean[] empty = new boolean[16 * 16];
        assertTrue(Item2DMeshExtractor.buildWatertightRawMesh(empty, 16, 16) == null,
                "All-transparent mask must produce null mesh");

        // 2. Single-pixel mask (1x1 solid inside 16x16): 1 front rect, 1 back rect, 4 side spans -> 6 quads = 24 verts, 36 indices
        boolean[] single = new boolean[16 * 16];
        single[5 * 16 + 7] = true;
        Item2DMeshExtractor.RawItemMesh mSingle = Item2DMeshExtractor.buildWatertightRawMesh(single, 16, 16);
        assertTrue(mSingle != null, "Single pixel mask must build mesh");
        assertTrue(mSingle.frontBackRectCount() == 1, "Single pixel must yield 1 front/back rect");
        assertTrue(mSingle.sideSpanCount() == 4, "Single pixel must yield 4 side walls, got " + mSingle.sideSpanCount());
        assertTrue(mSingle.vertexCount() == 24 && mSingle.indexCount() == 36, "Single pixel must yield 6 quads (24v/36i)");

        // 3. Hollow 8x8 donut (outer 8x8 minus inner 4x4 = 48 solid pixels, exposed perimeter = 32 outer + 16 inner = 48 edges)
        boolean[] donut = new boolean[16 * 16];
        int solidCount = 0;
        for (int y = 4; y < 12; y++) {
            for (int x = 4; x < 12; x++) {
                boolean hole = (x >= 6 && x < 10 && y >= 6 && y < 10);
                if (!hole) {
                    donut[y * 16 + x] = true;
                    solidCount++;
                }
            }
        }
        List<int[]> rects = Item2DMeshExtractor.computeGreedySolidRects(donut, 16, 16);
        int coveredArea = 0;
        for (int[] r : rects) {
            coveredArea += (r[2] - r[0]) * (r[3] - r[1]);
        }
        assertTrue(coveredArea == solidCount, "Greedy rects must exactly cover all " + solidCount + " solid cells, got " + coveredArea);
        assertTrue(rects.size() < solidCount, "Greedy meshing must coalesce cells (" + rects.size() + " < " + solidCount + ")");

        Item2DMeshExtractor.RawItemMesh mDonut = Item2DMeshExtractor.buildWatertightRawMesh(donut, 16, 16);
        assertTrue(mDonut != null && mDonut.sideSpanCount() == 8,
                "Hollow donut must yield exactly 8 merged side walls (4 outer + 4 inner), got "
                        + (mDonut == null ? -1 : mDonut.sideSpanCount()));
        verifyMeshGeometryInvariants(mDonut, "donut");

        // 4. 16x16 checkerboard (worst-case topology: 128 solid cells)
        boolean[] checker = new boolean[16 * 16];
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                checker[y * 16 + x] = ((x + y) & 1) == 0;
            }
        }
        Item2DMeshExtractor.RawItemMesh mCheck = Item2DMeshExtractor.buildWatertightRawMesh(checker, 16, 16);
        assertTrue(mCheck != null && mCheck.frontBackRectCount() == 128, "Checkerboard must cover all 128 pixels");
        verifyMeshGeometryInvariants(mCheck, "checkerboard");
    }

    private static void testWatertightBlockElements() {
        boolean[] swordLike = new boolean[32 * 32];
        for (int i = 2; i < 30; i++) {
            swordLike[i * 32 + i] = true;
            if (i + 1 < 32) swordLike[i * 32 + (i + 1)] = true;
        }
        List<BlockElement> elems = Item2DMeshExtractor.buildWatertightBlockElements(0, "layer0", swordLike, 32, 32);
        assertTrue(!elems.isEmpty(), "BlockElement list must not be empty");
        boolean sawNorth = false, sawSouth = false, sawSide = false;
        for (BlockElement el : elems) {
            assertTrue(el.from.x >= 0f && el.to.x <= 16.001f && el.from.y >= 0f && el.to.y <= 16.001f,
                    "BlockElement coordinates out of [0, 16]");
            for (var entry : el.faces.entrySet()) {
                Direction dir = entry.getKey();
                if (dir == Direction.NORTH) sawNorth = true;
                else if (dir == Direction.SOUTH) sawSouth = true;
                else sawSide = true;
                float[] uvs = entry.getValue().uv.uvs;
                assertTrue(uvs != null && uvs.length == 4, "Face UV must have 4 floats");
                for (float uvVal : uvs) {
                    assertTrue(Float.isFinite(uvVal) && uvVal >= 0f && uvVal <= 16.001f,
                            "Face UV out of [0, 16]: " + uvVal);
                }
            }
        }
        assertTrue(sawNorth && sawSouth && sawSide, "Watertight BlockElements must emit NORTH, SOUTH, and side wall faces");
    }

    private static void testRealKtx2MipScaledExtraction() {
        // Verify all 7 mip levels (0=1024px down to 6=16px) decode from real diamond_sword KTX2 resource!
        int prevWidth = Integer.MAX_VALUE;
        for (int mip = 0; mip <= 6; mip++) {
            int expectedDim = 1024 >> mip;
            Item2DMeshExtractor.RawItemMesh mesh = Item2DMeshExtractor.tryBuildWatertightItemMesh("diamond_sword", mip);
            assertTrue(mesh != null, "diamond_sword KTX2 must decode at mip " + mip);
            assertTrue(mesh.gridWidth() == expectedDim && mesh.gridHeight() == expectedDim,
                    "Mip " + mip + " expected " + expectedDim + "x" + expectedDim
                            + ", got " + mesh.gridWidth() + "x" + mesh.gridHeight());
            assertTrue(mesh.gridWidth() < prevWidth, "Grid resolution must strictly scale down with mip");
            prevWidth = mesh.gridWidth();
            assertTrue(mesh.frontBackRectCount() > 0 && mesh.sideSpanCount() > 0,
                    "Mip " + mip + " must emit front/back rects and side walls");
            verifyMeshGeometryInvariants(mesh, "diamond_sword@mip" + mip);
            System.out.printf("    [KTX2 Mip %d] %4dx%-4d -> frontBackRects=%d, sideWalls=%d, verts=%d, tris=%d%n",
                    mip, mesh.gridWidth(), mesh.gridHeight(),
                    mesh.frontBackRectCount(), mesh.sideSpanCount(),
                    mesh.vertexCount(), mesh.indexCount() / 3);
        }
    }

    private static void verifyMeshGeometryInvariants(Item2DMeshExtractor.RawItemMesh mesh, String tag) {
        assertTrue(mesh.vertexCount() > 0 && (mesh.vertexCount() % 4) == 0, tag + ": vertexCount multiple of 4");
        assertTrue(mesh.indexCount() == (mesh.vertexCount() / 4) * 6, tag + ": indexCount == quads * 6");
        for (int i = 0; i < mesh.vertexCount(); i++) {
            float u = mesh.u()[i];
            float v = mesh.v()[i];
            assertTrue(Float.isFinite(u) && u >= 0.0f && u <= 1.0f, tag + ": U out of [0,1]: " + u);
            assertTrue(Float.isFinite(v) && v >= 0.0f && v <= 1.0f, tag + ": V out of [0,1]: " + v);
            float nLen = (float) Math.sqrt(
                    mesh.normX()[i] * mesh.normX()[i]
                            + mesh.normY()[i] * mesh.normY()[i]
                            + mesh.normZ()[i] * mesh.normZ()[i]);
            assertTrue(Math.abs(nLen - 1.0f) < 1e-4f, tag + ": normal not unit length: " + nLen);
        }
        for (int i = 0; i < mesh.indexCount(); i++) {
            int idx = mesh.indices()[i];
            assertTrue(idx >= 0 && idx < mesh.vertexCount(), tag + ": index out of range: " + idx);
        }
    }

    // =========================================================================
    // WORKSTREAM D
    // =========================================================================

    private static void testProfilerDefaultDisabled() {
        assertFalse(VtuneLoader.isEnabled(), "VtuneLoader disabled in default test JVM");
        assertFalse(AdvisorLoader.isEnabled(), "AdvisorLoader disabled in default test JVM");
        assertFalse(NvtxLoader.isEnabled(), "NvtxLoader disabled in default test JVM");

        JzProfilerManager pm = JzProfilerManager.getInstance();
        pm.init();
        assertFalse(pm.isAnyNativeReady(), "No native profiler backend should activate without -Djz.profile");
        // Must safely no-op at zero cost
        long t0 = pm.begin(ProfilerDomain.JZ_VULKAN, "NoOpSpan");
        pm.end(ProfilerDomain.JZ_VULKAN, t0, "NoOpSpan");
        pm.beginSite("NoOpSite");
        pm.endSite();
        pm.mark(ProfilerDomain.MC_CLIENT, "NoOpMark");
        pm.setCounter(ProfilerDomain.JZ_VULKAN, "NoOpCounter", 60.0);
    }

    private static void testProfilerCliDiscovery() {
        Optional<Path> vtune = ProfilerTool.resolveVtuneCli();
        Optional<Path> advisor = ProfilerTool.resolveAdvisorCli();
        Optional<Path> nsys = ProfilerTool.resolveNsysCli();
        Optional<Path> ncu = ProfilerTool.resolveNcuCli();

        System.out.println("    [CLI] VTune   : " + vtune.map(Path::toString).orElse("NOT_FOUND"));
        System.out.println("    [CLI] Advisor : " + advisor.map(Path::toString).orElse("NOT_FOUND"));
        System.out.println("    [CLI] Nsys    : " + nsys.map(Path::toString).orElse("NOT_FOUND"));
        System.out.println("    [CLI] Ncu     : " + ncu.map(Path::toString).orElse("NOT_FOUND"));

        assertTrue(vtune.isPresent() && Files.isRegularFile(vtune.get()), "Intel VTune CLI must be discovered");
        assertTrue(advisor.isPresent() && Files.isRegularFile(advisor.get()), "Intel Advisor CLI must be discovered");
        assertTrue(nsys.isPresent() && Files.isRegularFile(nsys.get()), "NVIDIA Nsight Systems CLI must be discovered");
        assertTrue(ncu.isPresent() && Files.isRegularFile(ncu.get()), "NVIDIA Nsight Compute CLI must be discovered");

        assertTrue(ProfilerTool.fromCliName("vtune") == ProfilerTool.VTUNE, "fromCliName vtune");
        assertTrue(ProfilerTool.fromCliName("ADVISOR") == ProfilerTool.ADVISOR, "fromCliName advisor");
        assertTrue(ProfilerTool.fromCliName("nvtx") == ProfilerTool.NVTX, "fromCliName nvtx");
        assertTrue(ProfilerTool.fromCliName("invalid") == null, "fromCliName invalid -> null");
    }

    private static void testTraceTimelineRecorder() throws Exception {
        Path tmpDir = Files.createTempDirectory("jz-profiler-trace-");
        try {
            TraceTimelineRecorder rec = new TraceTimelineRecorder();
            assertTrue(rec.start(), "Recorder must start cleanly");
            assertFalse(rec.start(), "Double start must return false");

            rec.registerThreadName(Thread.currentThread().threadId(), "Test-Main-Thread");
            long t0 = System.nanoTime();
            Thread.sleep(5);
            rec.recordSpan(ProfilerDomain.JZ_VULKAN, "VulkanContext::endFrame", t0, System.nanoTime());
            rec.recordSpan(ProfilerDomain.MC_SERVER_TICK, "MinecraftServer::tickChildren", t0, System.nanoTime());
            rec.recordMark(ProfilerDomain.JZ_CAPTURE, "TestMarker");
            rec.recordCounter(ProfilerDomain.JZ_VULKAN, "InstantFPS", 120.0);

            Path jsonOut = tmpDir.resolve("nvtx_test_timeline.json");
            Path sumOut = tmpDir.resolve("nvtx_test_summary.txt");
            TraceTimelineRecorder.FlushResult res = rec.stopAndFlush(jsonOut, sumOut);

            assertTrue(res.recordedEvents() == 4, "Expected 4 recorded events, got " + res.recordedEvents());
            assertTrue(Files.isRegularFile(jsonOut) && Files.size(jsonOut) > 100, "Timeline JSON must exist & be non-empty");
            assertTrue(Files.isRegularFile(sumOut) && Files.size(sumOut) > 100, "Summary TXT must exist & be non-empty");

            String jsonText = Files.readString(jsonOut);
            assertTrue(jsonText.startsWith("{\"displayTimeUnit\":\"ms\",\"traceEvents\":["), "Valid Chrome Trace header");
            assertTrue(jsonText.contains("VulkanContext::endFrame"), "JSON must contain Vulkan span");
            assertTrue(jsonText.contains("MinecraftServer::tickChildren"), "JSON must contain MC tick span");
            assertTrue(jsonText.contains("Test-Main-Thread"), "JSON must contain thread_name metadata");

            String sumText = Files.readString(sumOut);
            assertTrue(sumText.contains("JingZero::Vulkan") && sumText.contains("Minecraft::ServerTick"),
                    "Summary table must contain domain aggregates");
        } finally {
            deleteRecursive(tmpDir);
        }
    }

    private static void testBrigadierCommandTree() throws Exception {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        JzProfilerCommand.register(dispatcher, false);

        // Verify every required command path parses without error
        String[] validCommands = {
                "jz profiler vtune start",
                "jz profiler vtune stop",
                "jz profiler advisor start",
                "jz profiler advisor stop",
                "jz profiler nvtx start",
                "jz profiler nvtx stop",
                "jz profiler status"
        };
        for (String cmd : validCommands) {
            ParseResults<CommandSourceStack> parsed = dispatcher.parse(cmd, null);
            assertTrue(parsed.getExceptions().isEmpty() && !parsed.getReader().canRead(),
                    "Command must parse cleanly: /" + cmd + " -> " + parsed.getExceptions());
        }

        // Verify invalid tool/action is rejected
        ParseResults<CommandSourceStack> badTool = dispatcher.parse("jz profiler unknown start", null);
        assertTrue(!badTool.getExceptions().isEmpty() || badTool.getReader().canRead(),
                "Invalid profiler tool must fail parsing");
        ParseResults<CommandSourceStack> badAction = dispatcher.parse("jz profiler vtune pause", null);
        assertTrue(!badAction.getExceptions().isEmpty() || badAction.getReader().canRead(),
                "Invalid profiler action must fail parsing");

        // Execute live NVTX session start -> instrumented spans -> stop into isolated temp output dir!
        Path tmpOut = Files.createTempDirectory("jz-cmd-nvtx-");
        String prevOut = System.getProperty("jz.profiler.out");
        try {
            System.setProperty("jz.profiler.out", tmpOut.toString());
            List<String> msgs = new CopyOnWriteArrayList<>();
            JzProfilerManager pm = JzProfilerManager.getInstance();
            assertTrue(pm.startSession(ProfilerTool.NVTX, msgs::add), "NVTX session must start");
            long t0 = pm.begin(ProfilerDomain.JZ_RAYTRACING, "ShaderSystem::cmdTraceRaysKHR");
            Thread.sleep(5);
            pm.end(ProfilerDomain.JZ_RAYTRACING, t0, "ShaderSystem::cmdTraceRaysKHR");
            assertTrue(pm.stopSession(ProfilerTool.NVTX, msgs::add), "NVTX session must stop");

            // Wait up to 5s for async stopper thread to flush companion timeline JSON
            long deadline = System.currentTimeMillis() + 5000L;
            boolean foundJson = false;
            while (System.currentTimeMillis() < deadline) {
                try (Stream<Path> files = Files.list(tmpOut)) {
                    if (files.anyMatch(p -> p.getFileName().toString().endsWith("_timeline.json"))) {
                        foundJson = true;
                        break;
                    }
                }
                Thread.sleep(50);
            }
            assertTrue(foundJson, "NVTX stop must flush *_timeline.json into " + tmpOut);
        } finally {
            if (prevOut == null) System.clearProperty("jz.profiler.out");
            else System.setProperty("jz.profiler.out", prevOut);
            deleteRecursive(tmpOut);
        }
    }

    private static void testProfilerSubprocessActive() throws Exception {
        String javaExe = ProcessHandle.current().info().command()
                .orElse("C:\\Program Files\\Java\\jdk-25\\bin\\java.exe");
        String cp = System.getProperty("java.class.path");

        List<String> cmd = List.of(
                javaExe,
                "--enable-preview",
                "--enable-native-access=ALL-UNNAMED",
                "--add-modules", "jdk.incubator.vector",
                "-XX:+UnlockDiagnosticVMOptions",
                "-XX:+PreserveFramePointer",
                "-XX:+DebugNonSafepoints",
                "-XX:-PerfDisableSharedMem",
                "-Djz.profile=true",
                "-cp", cp,
                BoostComboVerificationTest.class.getName(),
                "--profiler-probe"
        );
        Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output = new String(proc.getInputStream().readAllBytes()).trim();
        int exit = proc.waitFor();
        if (exit != 0) {
            throw new AssertionError("Profiler subprocess exited with " + exit + ":\n" + output);
        }
        String probeLine = null;
        for (String line : output.split("\\R")) {
            if (line.startsWith("JZ_PROF_PROBE:")) {
                probeLine = line.trim();
                break;
            }
        }
        assertTrue("JZ_PROF_PROBE:vtune=true:advisor=true:nvtx=true:any=true".equals(probeLine),
                "Expected all 3 profiler backends active in subprocess, got: " + probeLine + "\nFull output:\n" + output);
    }

    private static void runProfilerSubprocessProbe() {
        JzProfilerManager pm = JzProfilerManager.getInstance();
        pm.init();
        pm.nameCurrentThread("JZ-Probe-Main");
        pm.beginFrame(ProfilerDomain.JZ_VULKAN);
        long t0 = pm.begin(ProfilerDomain.JZ_RAYTRACING, "Probe::RayTrace");
        pm.beginSite("Probe::ParallelSite");
        pm.beginModelTask("Probe::Task");
        pm.mark(ProfilerDomain.MC_RENDER, "Probe::Mark");
        pm.setCounter(ProfilerDomain.JZ_VULKAN, "ProbeFPS", 144.0);
        pm.endModelTask();
        pm.endSite();
        pm.end(ProfilerDomain.JZ_RAYTRACING, t0, "Probe::RayTrace");
        pm.endFrame(ProfilerDomain.JZ_VULKAN);

        System.out.println("JZ_PROF_PROBE:vtune=" + pm.vtune().isNativeReady()
                + ":advisor=" + pm.advisor().isNativeReady()
                + ":nvtx=" + pm.nvtx().isNativeReady()
                + ":any=" + pm.isAnyNativeReady());
    }

    private static void testDhMeshletZeroTruncation() {
        // 200 disconnected quads = 800 unique vertices = 400 triangles.
        // Each 64-vertex meshlet holds 16 quads (32 tris) -> needs 13 meshlets (previously estMaxMeshlets=(400+63)/64+16=23,
        // so scale to 4000 disconnected quads = 8000 tris -> needs 250 meshlets; old formula capped at 141 and dropped 44%!).
        final int quadCount = 4000;
        final int vCount = quadCount * 4;
        final int iCount = quadCount * 6;
        float[] pos3 = new float[vCount * 3];
        float[] norm3 = new float[vCount * 3];
        float[] uv2 = new float[vCount * 2];
        int[] rgba = new int[vCount];
        int[] idx = new int[iCount];
        for (int q = 0; q < quadCount; q++) {
            float ox = (q % 64) * 16.0f;
            float oz = (q / 64) * 16.0f;
            int vb = q * 4;
            float[][] pts = {{ox, 64f, oz}, {ox + 16f, 64f, oz}, {ox + 16f, 64f, oz + 16f}, {ox, 64f, oz + 16f}};
            for (int k = 0; k < 4; k++) {
                int v = vb + k;
                pos3[v * 3] = pts[k][0];
                pos3[v * 3 + 1] = pts[k][1];
                pos3[v * 3 + 2] = pts[k][2];
                norm3[v * 3 + 1] = 1.0f;
                uv2[v * 2] = (k == 1 || k == 2) ? 1.0f : 0.0f;
                uv2[v * 2 + 1] = (k >= 2) ? 1.0f : 0.0f;
                rgba[v] = 0xFF66AA44;
            }
            int ib = q * 6;
            idx[ib] = vb;
            idx[ib + 1] = vb + 1;
            idx[ib + 2] = vb + 2;
            idx[ib + 3] = vb;
            idx[ib + 4] = vb + 2;
            idx[ib + 5] = vb + 3;
        }
        VulkanGraphicsPipeline.CachedChunkMeshlets dh = VulkanGraphicsPipeline.buildCachedDhMeshlets(
                pos3, norm3, uv2, rgba, null, null, null, null, idx, vCount, iCount);
        assertTrue(dh != null, "4000-quad DH mesh must build");
        try {
            assertTrue(dh.primCount == quadCount * 2,
                    "Zero DH triangles may be truncated! Expected " + (quadCount * 2) + ", got " + dh.primCount);
            assertTrue(dh.meshletCount == 250, "Expected 250 meshlets (16 quads each), got " + dh.meshletCount);
        } finally {
            dh.close();
        }
    }

    private static void testStreamlineLiveSlInit() throws Exception {
        long sdkVer = VulkanDlssUpscaler.getStreamlineSdkVersion();
        assertTrue((sdkVer & 0xFFFFL) == 0xFEDCL, "SL_SDK_VERSION must carry Streamline 0xFEDC magic");
        assertTrue((sdkVer >>> 48) == 2L, "SL_SDK_VERSION major must be 2");

        if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")) {
            return;
        }
        String javaExe = ProcessHandle.current().info().command()
                .orElse("C:\\Program Files\\Java\\jdk-25\\bin\\java.exe");
        String cp = System.getProperty("java.class.path");
        Process proc = new ProcessBuilder(
                javaExe, "--enable-preview", "--enable-native-access=ALL-UNNAMED",
                "--add-modules", "jdk.incubator.vector", "-cp", cp,
                BoostComboVerificationTest.class.getName(), "--dlss-probe"
        ).redirectErrorStream(true).start();
        String output = new String(proc.getInputStream().readAllBytes()).trim();
        int exit = proc.waitFor();
        assertTrue(exit == 0, "DLSS probe subprocess exited " + exit + ":\n" + output);
        String probeLine = null;
        for (String line : output.split("\\R")) {
            if (line.startsWith("JZ_DLSS_PROBE:")) {
                probeLine = line.trim();
                break;
            }
        }
        assertTrue(probeLine != null && probeLine.startsWith("JZ_DLSS_PROBE:slInit=0:"),
                "Expected slInit=0 (SL_RESULT_OK), got: " + probeLine + "\nFull output:\n" + output);
        System.out.println("    [Streamline Live] " + probeLine);
    }

    private static void runDlssSubprocessProbe() {
        if (!net.chiretallyn.dlss.DlssLoader.isAvailable()) {
            System.out.println("JZ_DLSS_PROBE:slInit=-1:unavailable");
            return;
        }
        try (java.lang.foreign.Arena arena = java.lang.foreign.Arena.ofConfined()) {
            var loadedPath = net.chiretallyn.dlss.DlssLoader.getLoadedPath();
            String pluginDir = (loadedPath != null && loadedPath.getParent() != null)
                    ? loadedPath.getParent().toAbsolutePath().toString()
                    : null;
            var pref = net.chiretallyn.dlss.options.sl_Preferences.allocate(arena);
            pref.fill((byte) 0);
            var base = net.chiretallyn.dlss.options.sl_Preferences.base(pref);
            var st = net.chiretallyn.dlss.types.sl_BaseStructure.structType(base);
            net.chiretallyn.dlss.types.sl_StructType.data1(st, 0x1ca10965);
            net.chiretallyn.dlss.types.sl_StructType.data2(st, (short) 0xbf8e);
            net.chiretallyn.dlss.types.sl_StructType.data3(st, (short) 0x432b);
            byte[] tail = {(byte) 0x8d, (byte) 0xa1, (byte) 0x67, (byte) 0x16, (byte) 0xd8, (byte) 0x79, (byte) 0xfb, (byte) 0x14};
            for (int i = 0; i < 8; i++) st.set(java.lang.foreign.ValueLayout.JAVA_BYTE, 8L + i, tail[i]);
            net.chiretallyn.dlss.types.sl_BaseStructure.structVersion(base, 1L);
            net.chiretallyn.dlss.options.sl_Preferences.showConsole(pref, false);
            net.chiretallyn.dlss.options.sl_Preferences.logLevel(pref, net.chiretallyn.dlss.DLSS.sl_LogLevel_eOff());
            if (pluginDir != null) {
                byte[] u16 = (pluginDir + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
                var wDir = arena.allocate(u16.length, 2L);
                java.lang.foreign.MemorySegment.copy(java.lang.foreign.MemorySegment.ofArray(u16), 0L, wDir, 0L, u16.length);
                net.chiretallyn.dlss.options.sl_Preferences.pathsToPlugins(pref, arena.allocateFrom(java.lang.foreign.ValueLayout.JAVA_LONG, wDir.address()));
                net.chiretallyn.dlss.options.sl_Preferences.numPathsToPlugins(pref, 1);
            }
            net.chiretallyn.dlss.options.sl_Preferences.flags(pref,
                    (long) net.chiretallyn.dlss.DLSS.sl_PreferenceFlags_eUseManualHooking()
                            | (long) net.chiretallyn.dlss.DLSS.sl_PreferenceFlags_eDisableDebugText());
            var feats = arena.allocateFrom(java.lang.foreign.ValueLayout.JAVA_INT,
                    net.chiretallyn.dlss.DLSS.SL_FEATURE_DLSS(),
                    net.chiretallyn.dlss.DLSS.SL_FEATURE_NIS(),
                    net.chiretallyn.dlss.DLSS.SL_FEATURE_REFLEX());
            net.chiretallyn.dlss.options.sl_Preferences.featuresToLoad(pref, feats);
            net.chiretallyn.dlss.options.sl_Preferences.numFeaturesToLoad(pref, 3);
            net.chiretallyn.dlss.options.sl_Preferences.applicationId(pref, 0x4A5A5230);
            net.chiretallyn.dlss.options.sl_Preferences.engine(pref, net.chiretallyn.dlss.DLSS.sl_EngineType_eCustom());
            net.chiretallyn.dlss.options.sl_Preferences.renderAPI(pref, net.chiretallyn.dlss.DLSS.sl_RenderAPI_eVulkan());

            int rc = net.chiretallyn.dlss.DLSS.slInit(pref, VulkanDlssUpscaler.getStreamlineSdkVersion());
            int dlss = -1, nis = -1, reflex = -1;
            if (rc == 0) {
                var ai = net.chiretallyn.dlss.types.sl_AdapterInfo.allocate(arena);
                ai.fill((byte) 0);
                var ab = net.chiretallyn.dlss.types.sl_AdapterInfo.base(ai);
                var ast = net.chiretallyn.dlss.types.sl_BaseStructure.structType(ab);
                net.chiretallyn.dlss.types.sl_StructType.data1(ast, 0x0677315f);
                net.chiretallyn.dlss.types.sl_StructType.data2(ast, (short) 0xa746);
                net.chiretallyn.dlss.types.sl_StructType.data3(ast, (short) 0x4492);
                byte[] aTail = {(byte) 0x9f, (byte) 0x42, (byte) 0xcb, (byte) 0x61, (byte) 0x42, (byte) 0xc9, (byte) 0xc3, (byte) 0xd4};
                for (int i = 0; i < 8; i++) ast.set(java.lang.foreign.ValueLayout.JAVA_BYTE, 8L + i, aTail[i]);
                net.chiretallyn.dlss.types.sl_BaseStructure.structVersion(ab, 1L);
                dlss = net.chiretallyn.dlss.DLSS.slIsFeatureSupported(net.chiretallyn.dlss.DLSS.SL_FEATURE_DLSS(), ai);
                nis = net.chiretallyn.dlss.DLSS.slIsFeatureSupported(net.chiretallyn.dlss.DLSS.SL_FEATURE_NIS(), ai);
                reflex = net.chiretallyn.dlss.DLSS.slIsFeatureSupported(net.chiretallyn.dlss.DLSS.SL_FEATURE_REFLEX(), ai);
                net.chiretallyn.dlss.DLSS.slShutdown();
            }
            System.out.println("JZ_DLSS_PROBE:slInit=" + rc + ":dlss=" + dlss + ":nis=" + nis + ":reflex=" + reflex);
        }
    }

    private static void testSynchronizedLongLinkedSetStress() throws Exception {
        SynchronizedLongLinkedOpenHashSet set = new SynchronizedLongLinkedOpenHashSet();
        int threads = 8;
        int perThread = 500;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<Throwable> errors = new CopyOnWriteArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                pool.execute(() -> {
                    try {
                        start.await();
                        for (int i = 0; i < perThread; i++) {
                            long k = ((long) tid << 20) | i;
                            set.add(k);
                            if ((i & 7) == 0) {
                                set.contains(k);
                                set.firstLong();
                            }
                            if ((i & 3) == 1) {
                                set.remove(k);
                            }
                        }
                    } catch (Throwable err) {
                        errors.add(err);
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(15, TimeUnit.SECONDS), "SynchronizedLongLinkedOpenHashSet stress timed out");
        } finally {
            pool.shutdownNow();
        }
        assertTrue(errors.isEmpty(), "Expected 0 concurrency errors, saw " + errors);
        int expectedSize = threads * (perThread - (perThread / 4));
        assertTrue(set.size() == expectedSize, "Expected size=" + expectedSize + ", got " + set.size());
    }

    private static void testHalfTexelFp16UvAndAtlasSubRect() {
        // Verify exact FP16 UV safety at Mip 0 (1024px) through Mip 6 (16px):
        // Every FP16-quantized vertex UV must map strictly inside a SOLID pixel of the binary mask!
        for (int mip = 0; mip <= 6; mip++) {
            var grid = Item2DMeshExtractor.loadKtx2ItemMaskAtMip("diamond_sword", mip);
            assertTrue(grid != null, "diamond_sword mask must load at mip " + mip);
            boolean[] cleaned = Item2DMeshExtractor.cleanMask(grid.solid(), grid.width(), grid.height());
            var mesh = Item2DMeshExtractor.buildWatertightRawMesh(grid.solid(), grid.width(), grid.height());
            assertTrue(mesh != null, "mesh must build at mip " + mip);
            int gw = grid.width();
            int gh = grid.height();
            for (int i = 0; i < mesh.vertexCount(); i++) {
                float uFp16 = Float.float16ToFloat(Float.floatToFloat16(mesh.u()[i]));
                float vFp16 = Float.float16ToFloat(Float.floatToFloat16(mesh.v()[i]));
                assertTrue(Math.abs(uFp16 - mesh.u()[i]) == 0.0f && Math.abs(vFp16 - mesh.v()[i]) == 0.0f,
                        "Half-texel center UV must be 100% bit-exact in FP16 at mip " + mip
                                + " (u=" + mesh.u()[i] + "->" + uFp16 + ", v=" + mesh.v()[i] + "->" + vFp16 + ")");
                int px = Math.min(gw - 1, Math.max(0, (int) Math.floor(uFp16 * gw)));
                int py = Math.min(gh - 1, Math.max(0, (int) Math.floor(vFp16 * gh)));
                assertTrue(cleaned[py * gw + px],
                        "FP16 UV landed on TRANSPARENT pixel (" + px + "," + py + ") at mip " + mip);
            }
        }

        // Verify non-KTX2 sprite downsampling & atlas sub-rect mapping
        int[] pixels = new int[64 * 64];
        for (int y = 8; y < 56; y++) {
            for (int x = 8; x < 56; x++) {
                pixels[y * 64 + x] = 0xFFFFFFFF;
            }
        }
        var m6 = Item2DMeshExtractor.buildSpriteMaskAtMip(pixels, 64, 64, 6, 128);
        assertTrue(m6 != null && m6.width() == 16 && m6.height() == 16, "64px sprite at mip 6 must scale to 16x16");
        var subMesh = Item2DMeshExtractor.buildWatertightRawMeshInAtlasRect(
                m6.solid(), m6.width(), m6.height(), 0.25f, 0.50f, 0.50f, 0.75f);
        assertTrue(subMesh != null && subMesh.vertexCount() > 0, "Atlas sub-rect watertight mesh must build");
        for (int i = 0; i < subMesh.vertexCount(); i++) {
            assertTrue(subMesh.u()[i] >= 0.25f && subMesh.u()[i] <= 0.50f, "Sub-rect U out of [0.25, 0.50]");
            assertTrue(subMesh.v()[i] >= 0.50f && subMesh.v()[i] <= 0.75f, "Sub-rect V out of [0.50, 0.75]");
        }
    }

    private static void testProfilerCliParsers() throws Exception {
        // Real Windows Nsight Systems 2025.5.2 5-column output where NAME is column 5 (not column 2 TIME!)
        String winNsysTable = String.join("\n",
                "    ID      TIME   STATE  LAUNCH       NAME",
                "======  ========  ======  ======  =========",
                "   1    00:02     Active  Manual  jingzero "
        );
        String parsed = NvtxProfilerBackend.parseActiveNsysSessionOutput(winNsysTable);
        assertTrue("jingzero".equals(parsed), "Expected nsys session 'jingzero', got: " + parsed);

        String inactiveTable = String.join("\n",
                "    ID      TIME   STATE  LAUNCH       NAME",
                "======  ========  ======  ======  =========",
                "   1    00:00     Exited  Manual  old_sess "
        );
        assertTrue(NvtxProfilerBackend.parseActiveNsysSessionOutput(inactiveTable) == null,
                "Inactive nsys session must return null");

        // Verify AdvisorProfilerBackend discovers e000/hs000 active result directory
        Path tmpAdv = Files.createTempDirectory("jz-adv-res-");
        try {
            Path hsDir = tmpAdv.resolve("e000").resolve("hs000");
            Files.createDirectories(hsDir);
            Files.writeString(hsDir.resolve("MasterCollectionFlag.dflgadvixe"), "active");
            Path resolved = AdvisorProfilerBackend.resolveActiveResultDir(tmpAdv);
            assertTrue(hsDir.equals(resolved), "Expected Advisor result dir " + hsDir + ", got " + resolved);
        } finally {
            deleteRecursive(tmpAdv);
        }
    }

    // =========================================================================
    // WORKSTREAM E (REVIEW REGRESSION GUARDS)
    // =========================================================================

    private static void testRenderTypeTextureExtractorLive() {
        // Must succeed WITHOUT triggering RenderType.<clinit> (previously 1-arg Class.forName crashed with
        // ExceptionInInitializerError if BufferSourceMixin loaded before Bootstrap, permanently breaking entity KTX2!)
        assertTrue(net.chiretallyn.jing_zero.entity.RenderTypeTextureExtractor.isReflectionReady(),
                "RenderTypeTextureExtractor reflection must succeed without initializing RenderType");
        net.minecraft.resources.ResourceLocation witherLoc =
                net.minecraft.resources.ResourceLocation.tryBuild("minecraft", "textures/entity/wither/wither.png");
        net.minecraft.resources.ResourceLocation wardenGlowLoc =
                net.minecraft.resources.ResourceLocation.tryBuild("minecraft", "textures/entity/warden/warden_bioluminescent_overlay.png");

        // Build real Minecraft CompositeState instances (avoids Forge ModLauncher Bootstrap while exercising exact live fields!)
        var witherState = net.minecraft.client.renderer.RenderType.CompositeState.builder()
                .setTextureState(new net.minecraft.client.renderer.RenderStateShard.TextureStateShard(witherLoc, false, false))
                .createCompositeState(false);
        var wardenState = net.minecraft.client.renderer.RenderType.CompositeState.builder()
                .setTextureState(new net.minecraft.client.renderer.RenderStateShard.TextureStateShard(wardenGlowLoc, false, false))
                .createCompositeState(false);
        var multiShard = net.minecraft.client.renderer.RenderStateShard.MultiTextureStateShard.builder()
                .add(witherLoc, false, false)
                .add(wardenGlowLoc, false, false)
                .build();
        var multiState = net.minecraft.client.renderer.RenderType.CompositeState.builder()
                .setTextureState(multiShard)
                .createCompositeState(false);

        assertTrue(witherLoc.equals(net.chiretallyn.jing_zero.entity.RenderTypeTextureExtractor
                        .extractTextureFromCompositeState(witherState).orElse(null)),
                "TextureStateShard must extract exact wither texture");
        assertTrue(wardenGlowLoc.equals(net.chiretallyn.jing_zero.entity.RenderTypeTextureExtractor
                        .extractTextureFromCompositeState(wardenState).orElse(null)),
                "TextureStateShard must extract exact warden bioluminescence texture");
        assertTrue(witherLoc.equals(net.chiretallyn.jing_zero.entity.RenderTypeTextureExtractor
                        .extractTextureFromCompositeState(multiState).orElse(null)),
                "MultiTextureStateShard must extract primary cutout texture");
    }

    private static void testEntityWrapperAndOverlayInflation() {
        var compiler = net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.getInstance();
        com.mojang.blaze3d.vertex.BufferBuilder glintBuf = new com.mojang.blaze3d.vertex.BufferBuilder(64);
        com.mojang.blaze3d.vertex.BufferBuilder baseBuf = new com.mojang.blaze3d.vertex.BufferBuilder(64);
        var fakeBinding = new net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PbrMaterialBinding(
                "entity/warden_bioluminescent_overlay", 285,
                net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PBR_FLAGS_FULL_5CH, 0.5f, 0.0f);
        try {
            compiler.bindConsumerPbr(baseBuf, fakeBinding);
            compiler.bindConsumerTexture(baseBuf, 777);

            com.mojang.blaze3d.vertex.VertexConsumer wrappedDouble =
                    com.mojang.blaze3d.vertex.VertexMultiConsumer.create(glintBuf, baseBuf);
            com.mojang.blaze3d.vertex.VertexConsumer wrappedMulti =
                    com.mojang.blaze3d.vertex.VertexMultiConsumer.create(new com.mojang.blaze3d.vertex.VertexConsumer[]{glintBuf, baseBuf});

            assertTrue(fakeBinding.equals(compiler.resolveConsumerPbr(wrappedDouble)),
                    "VertexMultiConsumer.Double must unwrap to base consumer's 5-channel PBR binding");
            assertTrue(fakeBinding.equals(compiler.resolveConsumerPbr(wrappedMulti)),
                    "VertexMultiConsumer.Multiple must unwrap to base consumer's 5-channel PBR binding");
            assertTrue(compiler.resolveConsumerTexture(wrappedDouble) == 777,
                    "VertexMultiConsumer.Double must unwrap to base consumer's texture ID");

            // Verify overlay scale inflation strictly scales bone halfExtent without shifting bone world center
            float[] px = {0f, 1f, 1f, 0f}, py = {0f, 0f, 1f, 1f}, pz = {0f, 0f, 0f, 0f};
            float[] nx = {0f, 0f, 0f, 0f}, ny = {0f, 0f, 0f, 0f}, nz = {1f, 1f, 1f, 1f};
            float[] u = {0f, 1f, 1f, 0f}, v = {0f, 0f, 1f, 1f};
            int[] idx = {0, 1, 2, 0, 2, 3};
            var baked = compiler.bakeRawGeometryToFp16(px, py, pz, nx, ny, nz, u, v, idx, 4, 6);
            assertTrue(baked != null, "Synthetic bone bake must succeed");
            float[] id4 = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 10, 20, 30, 1};
            float[] baseT = net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.buildBoneTlasTransform3x4(baked, id4);
            float[] infT = net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.buildBoneTlasTransform3x4Inflated(baked, id4, 1.006f);
            assertTrue(infT[0] > baseT[0] * 1.005f && infT[5] > baseT[5] * 1.005f && infT[10] > baseT[10] * 1.005f,
                    "Inflated overlay transform must scale outward uniformly");
            assertTrue(Math.abs(infT[3] - baseT[3]) < 1e-5f && Math.abs(infT[7] - baseT[7]) < 1e-5f && Math.abs(infT[11] - baseT[11]) < 1e-5f,
                    "Inflated overlay transform must preserve exact bone center translation");
        } finally {
            compiler.clearConsumerPbr(baseBuf);
            compiler.endFrame();
        }
    }

    private static void testWaterFallbackTintAndSoundsJson() throws Exception {
        int waterAbgr = net.chiretallyn.jing_zero.terrain.FullColumnGreedyMesher.resolveFallbackTintForFlags(true, false);
        int wr = waterAbgr & 0xFF;
        int wg = (waterAbgr >>> 8) & 0xFF;
        int wb = (waterAbgr >>> 16) & 0xFF;
        assertTrue(wb > wr * 1.5f && wg > wr * 1.2f,
                "Fallback water tint must be ocean blue so hasWaterTint never turns false (got r=" + wr + ",g=" + wg + ",b=" + wb + ")");

        Path mcSounds = Path.of("src/main/resources/assets/minecraft/sounds.json");
        assertTrue(Files.isRegularFile(mcSounds), "assets/minecraft/sounds.json must exist");
        String mcJson = Files.readString(mcSounds);
        assertFalse(mcJson.contains("thunder_1"), "assets/minecraft/sounds.json must not reference missing .ogg thunder_1..11");
    }

    private static void testVulkanSamplerEnumsAndShaderMode() {
        assertTrue(net.chiretallyn.vulkan.Vulkan.VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE() == 4,
                "VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE must be 4 (not 2 which is OPAQUE_BLACK)");
        assertTrue(net.chiretallyn.vulkan.Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE() == 2,
                "VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE must be 2 (not 3 which is CLAMP_TO_BORDER)");
        assertTrue(net.chiretallyn.vulkan.Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER() == 3,
                "VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER must be 3");

        var tm = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
        assertTrue(tm.resolveShaderMode(net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.KTX2_SLICE_TEX_BASE_ID + 1) == 4,
                "KTX2 slice texture ID must resolve to shaderMode 4");
        assertTrue(tm.resolveShaderMode(net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.SKIA_IMAGE_TEX_BASE_ID + 1) == 0,
                "Skia image texture ID must NOT resolve to KTX2 shaderMode 4");
    }

    // =========================================================================
    // HARNESS HELPERS
    // =========================================================================

    private static void test(String name, ThrowingRunnable r) {
        try {
            r.run();
            System.out.println("  [PASS] " + name);
            passed++;
        } catch (Throwable t) {
            System.err.println("  [FAIL] " + name + " -> " + t);
            t.printStackTrace(System.err);
            failed++;
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("Expected true: " + msg);
    }

    private static void assertFalse(boolean cond, String msg) {
        if (cond) throw new AssertionError("Expected false: " + msg);
    }

    private static void deleteRecursive(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
