package net.chiretallyn.jing_zero.internal.ffm;

import net.chiretallyn.jing_zero.ffm.FfmCallBatchRegistry;
import net.chiretallyn.jing_zero.ffm.FfmFastHandleBinder;
import net.chiretallyn.jing_zero.ffm.FfmLibraryId;
import net.chiretallyn.jing_zero.ffm.FfmSafetyTier;
import net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickDag;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.chiretallyn.jing_zero.ui.JZTelemetryController;
import net.chiretallyn.jing_zero.ui.TelemetryOverlay;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * End-to-end verification suite for:
 * 1. Universal 15-Level FFM Safety Tier Matrix & Linker.Option enforcement
 * 2. Fixed Per-Call-Type Batch Policy Registry across all 20 native libraries
 * 3. Native C2-critical Zstd & VulkanFastCmd Meshlet/DynamicRendering call-sites
 * 4. Deadlock-free Cooperative TBB Server Tick Dispatch (reproducing & proving fix for Overworld hang)
 * 5. Non-blocking F3 TelemetryOverlay init & fast-path graph rendering
 */
public final class FfmBatchAndColdspotVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero FFM Tier 1-15, GPU Coldspot, Overworld Deadlock & F3 Verification");
        System.out.println("================================================================================");

        runTest("15-Level FFM Safety Tier Invariants & Linker Options", FfmBatchAndColdspotVerificationTest::testSafetyTiers);
        runTest("All 20 Native Libraries Registered in FfmCallBatchRegistry", FfmBatchAndColdspotVerificationTest::testAll20Libraries);
        runTest("FfmFastHandleBinder DynamicProcSite & VulkanFastCmd Meshlet/DynRender", FfmBatchAndColdspotVerificationTest::testVulkanFastCmdMeshletSites);
        runTest("UniversalNativeFastBridge Tier 1/6 Native Zstd Roundtrip", FfmBatchAndColdspotVerificationTest::testZstdFastRoundtrip);
        runTest("Overworld Deadlock Simulation (Cooperative TBB Pump)", FfmBatchAndColdspotVerificationTest::testCooperativeTickNoDeadlock);
        runTest("Non-Blocking F3 TelemetryOverlay Init & Render", FfmBatchAndColdspotVerificationTest::testNonBlockingF3Overlay);

        System.out.println("================================================================================");
        System.out.printf("  TEST RESULTS: Passed: %d | Failed: %d%n", passed, failed);
        System.out.println("================================================================================");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void runTest(String name, Runnable body) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            body.run();
            System.out.println("PASSED");
            passed++;
        } catch (Throwable t) {
            System.out.println("FAILED: " + t);
            t.printStackTrace(System.out);
            failed++;
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void testSafetyTiers() {
        FfmSafetyTier[] tiers = FfmSafetyTier.values();
        assertTrue(tiers.length == 15, "Expected 15 safety tiers, found " + tiers.length);
        for (int i = 0; i < 15; i++) {
            FfmSafetyTier t = tiers[i];
            assertTrue(t.level() == i + 1, "Tier order mismatch at " + t);
            assertTrue(FfmSafetyTier.fromLevel(i + 1) == t, "fromLevel mismatch for " + (i + 1));
            if (t.level() <= 6) {
                assertTrue(t.isCriticalEligible(), "Tier " + t.level() + " must be critical-eligible");
                assertTrue(!t.isUpcallPermitted(), "Critical tier " + t.level() + " must forbid upcalls");
                assertTrue(t.linkerOptions().length == 1, "Critical tier " + t.level() + " must return 1 Linker.Option");
                assertTrue(t.isHeapAccessAllowed() == (t.level() == 2), "Only Tier 2 may permit heap access");
            } else {
                assertTrue(!t.isCriticalEligible(), "Tier " + t.level() + " must NOT be critical");
                assertTrue(t.isSafepointEnabled(), "Tier " + t.level() + " must enable JVM safepoints");
                assertTrue(t.linkerOptions().length == 0, "Non-critical tier must return empty Linker.Option[]");
            }
        }
    }

    private static void testAll20Libraries() {
        FfmCallBatchRegistry reg = FfmCallBatchRegistry.getInstance();
        assertTrue(FfmLibraryId.values().length == 20, "Expected 20 FfmLibraryId entries");
        assertTrue(reg.getRegisteredLibraryCount() == 20,
                "Expected all 20 libraries registered, got " + reg.getRegisteredLibraryCount());
        for (FfmCallBatchRegistry.CallKind kind : FfmCallBatchRegistry.CallKind.values()) {
            FfmCallBatchRegistry.BatchProfile p = reg.getProfile(kind);
            assertTrue(p != null, "Missing profile for " + kind);
            assertTrue(p.minItemsToBatch() >= 1 && p.minItemsToBatch() <= p.maxItemsPerFfmCall(),
                    "Invalid item bounds for " + kind);
            assertTrue(p.targetBytesPerFfmCall() > 0 && p.targetBytesPerFfmCall() <= p.maxBytesPerBatch(),
                    "Invalid byte bounds for " + kind);
            int chunk = p.computeOptimalChunkItems(100_000, 64);
            assertTrue(chunk >= 1 && chunk <= p.maxItemsPerFfmCall(), "Invalid chunk computation for " + kind);
        }
    }

    private static void testVulkanFastCmdMeshletSites() {
        // Verify MutableCallSite dynamic proc creation & reset works without touching Vulkan ICD
        var site = FfmFastHandleBinder.createDynamicSite(
                "vkTestSynthetic",
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG),
                FfmSafetyTier.TIER_03_CMD_RECORD_ICD);
        assertTrue(!site.isBound(), "Fresh DynamicProcSite must start unbound");
        assertTrue(site.tier() == FfmSafetyTier.TIER_03_CMD_RECORD_ICD, "Tier mismatch");

        // Verify VulkanFastCmd includes the 5 new Meshlet + DynamicRendering ICD call sites (total >= 50)
        int totalSites = VulkanFastCmd.getTotalFastCallSiteCount();
        assertTrue(totalSites >= 50, "Expected >= 50 VulkanFastCmd call sites (including Meshlet/DynRender), got " + totalSites);
        assertTrue(!VulkanFastCmd.isMeshTasksBound(), "MeshTasks should be unbound before device init");
        assertTrue(!VulkanFastCmd.isDynamicRenderingBound(), "DynamicRendering should be unbound before device init");
    }

    private static void testZstdFastRoundtrip() {
        if (!UniversalNativeFastBridge.isZstdFastAvailable()) {
            System.out.print("(zstd native unavailable in headless env, skipped) ");
            return;
        }
        byte[] payload = "JingZero Tier-6 Critical Zstd Chunk Payload! ".repeat(64).getBytes(StandardCharsets.UTF_8);
        long bound = UniversalNativeFastBridge.zstdCompressBound(payload.length);
        assertTrue(bound >= payload.length, "compressBound too small");

        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment src = arena.allocate(payload.length, 64L);
            MemorySegment dst = arena.allocate(bound, 64L);
            MemorySegment out = arena.allocate(payload.length, 64L);
            MemorySegment.copy(payload, 0, src, ValueLayout.JAVA_BYTE, 0, payload.length);

            long cSize = UniversalNativeFastBridge.zstdCompressOffHeap(
                    dst.address(), bound, src.address(), payload.length, 3);
            assertTrue(!UniversalNativeFastBridge.zstdIsError(cSize) && cSize > 0 && cSize < payload.length,
                    "Zstd compress failed: cSize=" + cSize);

            long dSize = UniversalNativeFastBridge.zstdDecompressOffHeap(
                    out.address(), payload.length, dst.address(), cSize);
            assertTrue(!UniversalNativeFastBridge.zstdIsError(dSize) && dSize == payload.length,
                    "Zstd decompress failed: dSize=" + dSize);

            byte[] roundtrip = out.toArray(ValueLayout.JAVA_BYTE);
            for (int i = 0; i < payload.length; i++) {
                assertTrue(roundtrip[i] == payload[i], "Zstd byte mismatch at " + i);
            }
        }
        assertTrue(FfmCallBatchRegistry.getInstance().getTelemetry(FfmLibraryId.ZSTD).ffmCalls() >= 2L,
                "Expected ZSTD FFM telemetry to record compress+decompress calls");
    }

    private static void testCooperativeTickNoDeadlock() {
        TbbThreadingBridge.init();
        final Thread simulatedServerThread = Thread.currentThread();
        final ConcurrentLinkedQueue<Runnable> mainThreadProcessor = new ConcurrentLinkedQueue<>();
        final AtomicInteger completed = new AtomicInteger(0);

        List<Integer> regions = new ArrayList<>(64);
        for (int i = 0; i < 64; i++) regions.add(i);

        long t0 = System.nanoTime();
        // Every TBB worker simulates Minecraft's ServerChunkCache.getChunk():
        // if not on server thread, submit to mainThreadProcessor and block on .join()!
        TbbServerTickDag.parallelForEachCooperative(regions, 1, regionIdx -> {
            if (Thread.currentThread() != simulatedServerThread) {
                CompletableFuture<Integer> mainThreadLookup = new CompletableFuture<>();
                mainThreadProcessor.add(() -> mainThreadLookup.complete(regionIdx * 2));
                int val = mainThreadLookup.join();
                if (val != regionIdx * 2) {
                    throw new AssertionError("Corrupt cooperative lookup result");
                }
            }
            completed.incrementAndGet();
        }, () -> {
            Runnable task = mainThreadProcessor.poll();
            if (task != null) {
                task.run();
                return true;
            }
            return false;
        });

        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue(completed.get() == 64, "Expected all 64 cooperative regions completed, got " + completed.get());
        assertTrue(elapsedMs < 5_000L, "Cooperative tick took too long (" + elapsedMs + "ms)");
    }

    private static void testNonBlockingF3Overlay() {
        long t0 = System.nanoTime();
        try (TelemetryOverlay overlay = new TelemetryOverlay(640, 360)) {
            long ctorMs = (System.nanoTime() - t0) / 1_000_000L;
            assertTrue(ctorMs < 1500L, "TelemetryOverlay constructor stalled (" + ctorMs + "ms)");

            TelemetryOverlay.TelemetryData data = new TelemetryOverlay.TelemetryData();
            data.screenWidth = 640;
            data.screenHeight = 360;
            data.physicalWidth = 640;
            data.physicalHeight = 360;
            data.fps = 120;
            data.gameInfo.add("Minecraft 1.20.1 (JingZero Vulkan 1.4)");
            data.systemInfo.add("CPU: Intel Core Ultra 5 245K");

            JZTelemetryController.tick(true);
            overlay.renderOverlay(data);
            MemorySegment px = overlay.getPixelBuffer();
            assertTrue(px != null && !px.equals(MemorySegment.NULL) && px.byteSize() == 640L * 360L * 4L,
                    "Invalid F3 Skia pixel buffer");
            JZTelemetryController.tick(false);
        }
    }
}
