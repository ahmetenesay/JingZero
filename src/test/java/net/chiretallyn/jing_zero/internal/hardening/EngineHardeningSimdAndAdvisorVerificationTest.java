package net.chiretallyn.jing_zero.internal.hardening;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.jing_zero.core.jvm.JvmTopologyArgAdvisor;
import net.chiretallyn.jing_zero.math.AdaptiveVectorLaneSelector;
import net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator;
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.chiretallyn.jing_zero.server.tick.AdaptiveTickPriorityGovernor;
import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.threading.CpuThreadScheduler;
import net.chiretallyn.jing_zero.threading.HybridCoreFocusPolicy;
import net.chiretallyn.jing_zero.threading.TbbTaskArena;
import net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget;
import net.chiretallyn.jing_zero.ui.video.JZRichTooltipRenderer;
import net.chiretallyn.jing_zero.ui.video.JZUiAnimator;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Comprehensive headless verification suite covering:
 * <ol>
 *   <li>NaNForbidEngine subnormal / -0.0 / non-unit 1e20f quaternion renormalization &amp; extreme NBT scrubbing</li>
 *   <li>HybridCoreFocusPolicy soft core-focus hinting + TbbTaskArena work-stealing + AdaptiveTickPriorityGovernor</li>
 *   <li>DeferredServerMutationQueue 32-pass Redstone cascade &amp; zero-drift concurrent pendingCount</li>
 *   <li>0.3s snug fading tooltips &amp; smooth dropdown open/close animations</li>
 *   <li>JvmTopologyArgAdvisor CPU-topology tuning, cache persistence, and mandatory launch compliance audit</li>
 *   <li>AdaptiveVectorLaneSelector smart SIMD bit-width policy &amp; SIMD math numerical parity</li>
 * </ol>
 */
public final class EngineHardeningSimdAndAdvisorVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("=========================================================================");
        System.out.println("  JingZero Engine Hardening, Soft Hybrid Focus, UI, Advisor & SIMD Suite");
        System.out.println("=========================================================================");

        runTest("1. NaNForbidEngine: Subnormals, -0.0, 1e20f Quat Renormalize & Extreme NBT",
                EngineHardeningSimdAndAdvisorVerificationTest::testNanForbidEdgeCases);
        runTest("2. Soft Hybrid Core-Focus Policy, Priority Mapping & Adaptive Tick Governor",
                EngineHardeningSimdAndAdvisorVerificationTest::testHybridFocusAndAdaptiveGovernor);
        runTest("3. DeferredServerMutationQueue: 32-Pass Redstone Cascade & Zero-Drift PendingCount",
                EngineHardeningSimdAndAdvisorVerificationTest::testDeferredQueueCascadeAndConcurrency);
        runTest("4. UI Polish: 0.3s Dwell, 0.3s Fade-In/Out, 4px Snug Tooltip & Smooth Dropdown",
                EngineHardeningSimdAndAdvisorVerificationTest::testTooltipAndDropdownAnimations);
        runTest("5. JvmTopologyArgAdvisor: 245K/Low-End/ARM64 Synthesis, Cache & Launch Audit",
                EngineHardeningSimdAndAdvisorVerificationTest::testJvmTopologyAdvisorAndAudit);
        runTest("6. AdaptiveVectorLaneSelector: Smart Bit-Width Selection (Zero 512-bit Waste)",
                EngineHardeningSimdAndAdvisorVerificationTest::testAdaptiveSimdLaneSelection);
        runTest("7. SIMD Numerical Parity: Adaptive GPU Accelerator & Exact 65536 ARGB32 Multiply",
                EngineHardeningSimdAndAdvisorVerificationTest::testSimdNumericalParity);

        System.out.println("=========================================================================");
        System.out.printf("  RESULT: %d PASSED, %d FAILED%n", passed, failed);
        System.out.println("=========================================================================");
        if (failed > 0) {
            throw new RuntimeException("EngineHardeningSimdAndAdvisorVerificationTest FAILED (" + failed + " failures)");
        }
    }

    private static void runTest(String name, Runnable fn) {
        try {
            fn.run();
            passed++;
            System.out.println("  [PASS] " + name);
        } catch (Throwable t) {
            failed++;
            System.err.println("  [FAIL] " + name + " -> " + t);
            t.printStackTrace(System.err);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " | expected=" + expected + ", actual=" + actual);
        }
    }

    private static void testNanForbidEdgeCases() {
        // -0.0 and IEEE-754 subnormals must flush to exact positive zero (+0.0)
        float cleanNegZeroF = NaNForbidEngine.flushSubnormalAndNegZero(-0.0f);
        assertEquals(0, Float.floatToRawIntBits(cleanNegZeroF), "-0.0f must flush to +0.0f raw bits");

        float cleanSubF = NaNForbidEngine.flushSubnormalAndNegZero(Float.MIN_VALUE * 5.0f);
        assertEquals(0, Float.floatToRawIntBits(cleanSubF), "Subnormal float must flush to +0.0f");

        double cleanNegZeroD = NaNForbidEngine.flushSubnormalAndNegZero(-0.0d);
        assertEquals(0L, Double.doubleToRawLongBits(cleanNegZeroD), "-0.0d must flush to +0.0d raw bits");

        double cleanSubD = NaNForbidEngine.flushSubnormalAndNegZero(Double.MIN_VALUE * 3.0);
        assertEquals(0L, Double.doubleToRawLongBits(cleanSubD), "Subnormal double must flush to +0.0d");

        // Huge non-Inf quaternion (lenSq = 1e20f -> overflows FP32 norm if not computed in FP64!)
        float[] hugeQ = {1.0e10f, 0.0f, 0.0f, 0.0f};
        NaNForbidEngine.sanitizeQuaternion4(hugeQ);
        double normHuge = Math.sqrt((double) hugeQ[0] * hugeQ[0] + hugeQ[1] * hugeQ[1] + hugeQ[2] * hugeQ[2] + hugeQ[3] * hugeQ[3]);
        assertTrue(Math.abs(normHuge - 1.0) < 1e-5, "Renormalized huge quaternion must have unit norm, got " + normHuge);

        // Off-unit quaternion [0, 3, 4, 0] -> [0, 0.6, 0.8, 0]
        float[] scaledQ = {0.0f, 3.0f, 4.0f, 0.0f};
        NaNForbidEngine.sanitizeQuaternion4(scaledQ);
        assertTrue(Math.abs(scaledQ[1] - 0.6f) < 1e-5f && Math.abs(scaledQ[2] - 0.8f) < 1e-5f,
                "Renormalized [0,3,4,0] must equal [0,0.6,0.8,0]");

        // CompoundTag extreme doubles/floats + genuine IEEE-754 subnormals
        CompoundTag root = new CompoundTag();
        root.put("ExtremeDouble", DoubleTag.valueOf(1.0e305));
        root.put("SubnormalDouble", DoubleTag.valueOf(-Double.MIN_VALUE * 7.0));
        root.put("SubnormalFloat", FloatTag.valueOf(Float.MIN_VALUE * 2.0f));
        root.put("ExtremeFloat", FloatTag.valueOf(-1.0e38f));
        ListTag customList = new ListTag();
        customList.add(DoubleTag.valueOf(5.0e306));
        customList.add(DoubleTag.valueOf(Double.MIN_VALUE * 4.0));
        root.put("CustomDoubles", customList);

        int fixes = NaNForbidEngine.sanitizeCompoundTag(root);
        assertTrue(fixes >= 6, "Expected >= 6 NBT hardening fixes, got " + fixes);
        assertEquals(NaNForbidEngine.MAX_SAFE_NBT_DOUBLE, root.getDouble("ExtremeDouble"), "Extreme double clamped");
        assertEquals(0L, Double.doubleToRawLongBits(root.getDouble("SubnormalDouble")), "Subnormal DoubleTag scrubbed to +0.0");
        assertEquals(0, Float.floatToRawIntBits(root.getFloat("SubnormalFloat")), "Subnormal FloatTag scrubbed to +0.0");
        assertEquals(-NaNForbidEngine.MAX_SAFE_NBT_FLOAT, root.getFloat("ExtremeFloat"), "Extreme float clamped");
    }

    private static void testHybridFocusAndAdaptiveGovernor() {
        assertTrue(TbbTaskArena.isSoftCoreFocusHintingEnabled(), "Soft core-focus hinting must be active on Windows 11");
        assertEquals(-1, TbbTaskArena.RENDER_ARENA.getConfiguredCoreType(),
                "Render arena uses unconstrained coreType=-1 when soft OS hinting is active");
        assertEquals(-1, TbbTaskArena.selectCoreTypeForHint(true, true, 1),
                "Primary soft OS hinting leaves tbbbind coreType=-1 for work-stealing");
        assertEquals(1, TbbTaskArena.selectCoreTypeForHint(false, true, 1),
                "Missing soft OS hinting falls back to tbbbind_2_5 coreType=1");
        assertEquals(0, TbbTaskArena.selectCoreTypeForHint(false, true, 0),
                "Missing soft OS hinting falls back to tbbbind_2_5 coreType=0");
        assertEquals(-1, TbbTaskArena.selectCoreTypeForHint(false, false, 1),
                "Inactive tbbbind_2_5 stays -1");
        assertTrue(HybridCoreFocusPolicy.WorkloadKind.values().length >= 16, "All 16 engine workloads must be mapped");
        for (HybridCoreFocusPolicy.WorkloadKind kind : HybridCoreFocusPolicy.WorkloadKind.values()) {
            assertTrue(HybridCoreFocusPolicy.specOf(kind) != null, "FocusSpec missing for " + kind);
            assertTrue(HybridCoreFocusPolicy.arenaFor(kind) != null, "TbbTaskArena missing for " + kind);
        }

        // Java 1..10 -> safe Windows relative priority [-2 .. +2] (never TIME_CRITICAL +15)
        for (int jp = Thread.MIN_PRIORITY; jp <= Thread.MAX_PRIORITY; jp++) {
            int wp = CpuThreadScheduler.mapJavaPriorityToWindowsRelative(jp);
            assertTrue(wp >= CpuThreadScheduler.WIN_PRIO_LOWEST && wp <= CpuThreadScheduler.WIN_PRIO_HIGHEST,
                    "Mapped Windows prio out of safe bounds for Java prio " + jp + ": " + wp);
        }

        AdaptiveTickPriorityGovernor gov = AdaptiveTickPriorityGovernor.getInstance();
        gov.resetForTesting();
        assertEquals(AdaptiveTickPriorityGovernor.PriorityTier.NORMAL, gov.getCurrentTier(), "Starts NORMAL");

        // Active healthy client (8ms frame = 125 FPS) + elevated server MSPT (42ms) -> ELEVATED (+1)
        gov.recordClientFrameNanos(8_000_000L);
        for (int i = 0; i < 10; i++) {
            gov.recordClientFrameNanos(8_000_000L);
            gov.recordServerTickNanos(42_000_000L);
        }
        assertEquals(AdaptiveTickPriorityGovernor.PriorityTier.ELEVATED, gov.getCurrentTier(),
                "Sustained 42ms MSPT with healthy client must reach ELEVATED");
        assertEquals(CpuThreadScheduler.WIN_PRIO_ABOVE_NORMAL, gov.getCurrentServerWindowsPriority(),
                "ELEVATED server win prio must be ABOVE_NORMAL (+1)");

        // Severe server MSPT (56ms) with healthy client -> BURST_RECOVERY, capped at +1 so client Render is never starved
        for (int i = 0; i < 14; i++) {
            gov.recordClientFrameNanos(8_000_000L);
            gov.recordServerTickNanos(56_000_000L);
        }
        assertEquals(AdaptiveTickPriorityGovernor.PriorityTier.BURST_RECOVERY, gov.getCurrentTier(),
                "Sustained 56ms MSPT must enter BURST_RECOVERY");
        assertEquals(CpuThreadScheduler.WIN_PRIO_ABOVE_NORMAL, gov.getCurrentServerWindowsPriority(),
                "Integrated client BURST_RECOVERY must remain capped at ABOVE_NORMAL (+1)");

        // Client drops under heavy frame time (24ms = 41 FPS) -> immediate yield to NORMAL!
        for (int i = 0; i < 12; i++) {
            gov.recordClientFrameNanos(24_000_000L);
        }
        gov.recordServerTickNanos(56_000_000L);
        assertEquals(AdaptiveTickPriorityGovernor.PriorityTier.NORMAL, gov.getCurrentTier(),
                "Stressed client (>18.5ms frame) must immediately yield server boost to NORMAL");
        assertTrue(gov.getTotalClientYields() >= 1L, "Client yield counter must increment");

        // Headless/dedicated server (no active client) -> allows HIGHEST (+2) in BURST_RECOVERY + hysteresis cooldown
        gov.resetForTesting();
        for (int i = 0; i < 16; i++) {
            gov.recordServerTickNanos(55_000_000L);
        }
        assertEquals(AdaptiveTickPriorityGovernor.PriorityTier.BURST_RECOVERY, gov.getCurrentTier(),
                "Headless server must reach BURST_RECOVERY");
        assertEquals(CpuThreadScheduler.WIN_PRIO_HIGHEST, gov.getCurrentServerWindowsPriority(),
                "Headless server BURST_RECOVERY may use HIGHEST (+2)");

        // Cool-down with hysteresis (15ms ticks -> BURST -> ELEVATED -> NORMAL)
        for (int i = 0; i < 100; i++) {
            gov.recordServerTickNanos(15_000_000L);
        }
        assertEquals(AdaptiveTickPriorityGovernor.PriorityTier.NORMAL, gov.getCurrentTier(),
                "Governor must step back to NORMAL after sustained cool-down");
        gov.resetForTesting();
    }

    private static void testDeferredQueueCascadeAndConcurrency() {
        assertEquals(32, DeferredServerMutationQueue.MAX_DRAIN_PASSES, "MAX_DRAIN_PASSES must be 32");

        // 1. 18-layer deep Redstone cascade completes inside ONE single drainOnServerThread()
        DeferredServerMutationQueue q = new DeferredServerMutationQueue();
        AtomicInteger layersExecuted = new AtomicInteger(0);
        Runnable[] chain = new Runnable[18];
        for (int i = 17; i >= 0; i--) {
            final int idx = i;
            chain[idx] = () -> {
                layersExecuted.incrementAndGet();
                if (idx + 1 < chain.length) {
                    q.defer(chain[idx + 1]);
                }
            };
        }
        q.defer(chain[0]);
        int drained = q.drainOnServerThread();
        assertEquals(18, drained, "All 18 cascading Redstone layers must drain in a single tick");
        assertEquals(18, layersExecuted.get(), "All 18 layers executed");
        assertEquals(0, q.getPendingCount(), "Pending count must be exact 0");
        assertEquals(0L, q.getCascadeLimitWarnings(), "18-layer cascade must not trigger 32-pass warning");

        // 2. 36-layer deep overflow triggers warning at pass 32 and finishes cleanly on next drain
        DeferredServerMutationQueue qOver = new DeferredServerMutationQueue();
        Runnable[] longChain = new Runnable[36];
        for (int i = 35; i >= 0; i--) {
            final int idx = i;
            longChain[idx] = () -> {
                if (idx + 1 < longChain.length) {
                    qOver.defer(longChain[idx + 1]);
                }
            };
        }
        qOver.defer(longChain[0]);
        int first = qOver.drainOnServerThread();
        assertEquals(32, first, "First drain stops cleanly at pass 32");
        assertEquals(1L, qOver.getCascadeLimitWarnings(), "Overflow cascade must record warning");
        int second = qOver.drainOnServerThread();
        assertEquals(4, second, "Second drain flushes remaining 4");
        assertEquals(0, qOver.getPendingCount(), "Pending count exact 0 after overflow drain");

        // 3. Multi-threaded region-scope concurrency test (zero pendingCount drift)
        DeferredServerMutationQueue qConc = new DeferredServerMutationQueue();
        AtomicInteger concRuns = new AtomicInteger(0);
        int threads = 8;
        int perThread = 500;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);
        try {
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                pool.execute(() -> {
                    try {
                        DeferredServerMutationQueue.WorkerScope scope =
                                qConc.enterRegionScope("minecraft:overworld", tid & 3, tid, tid);
                        try {
                            for (int k = 0; k < perThread; k++) {
                                qConc.defer(concRuns::incrementAndGet);
                            }
                        } finally {
                            qConc.exitRegionScope(scope);
                        }
                    } finally {
                        latch.countDown();
                    }
                });
            }
            latch.await();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(ie);
        } finally {
            pool.shutdownNow();
        }
        int totalConc = qConc.drainOnServerThread();
        assertEquals(threads * perThread, totalConc, "All 4000 concurrent deferred mutations drained");
        assertEquals(threads * perThread, concRuns.get(), "All 4000 concurrent deferred runnables ran");
        assertEquals(0, qConc.getPendingCount(), "Zero pendingCount drift after concurrent drain");
    }

    private static void testTooltipAndDropdownAnimations() {
        // 1. Snug 4px placement directly next to cursor
        float[] openPos = JZRichTooltipRenderer.chooseFreeSidePosition(100, 100, 180, 90, 960, 540);
        assertEquals(104.0f, openPos[0], "Tooltip X must sit 4px beside cursor");
        assertEquals(104.0f, openPos[1], "Tooltip Y must sit 4px beside cursor");

        // 2. 0.3s hover dwell + 0.3s smooth fade-in + 0.3s smooth fade-out
        JZRichTooltipRenderer.HoverTracker tracker = new JZRichTooltipRenderer.HoverTracker();
        long t0 = System.nanoTime();
        tracker.update("opt", "Detaylı açıklama", 120, 140);
        tracker.tickAnimation(t0);
        assertTrue(!tracker.isReadyToShowAt(t0 + 200_000_000L), "Must not trigger at 0.2s");
        assertTrue(tracker.isReadyToShowAt(t0 + 310_000_000L), "Must trigger after 0.3s");

        // Simulate 10 frames (16.6ms each) after 0.3s -> mid fade-in (~55%)
        long simNow = t0 + 310_000_000L;
        tracker.tickAnimation(simNow);
        for (int f = 0; f < 10; f++) {
            simNow += 16_666_667L;
            tracker.tickAnimation(simNow);
        }
        float midInAlpha = tracker.getVisualAlpha();
        assertTrue(midInAlpha > 0.25f && midInAlpha < 0.95f, "Tooltip must fade in smoothly, got alpha=" + midInAlpha);
        assertEquals("Detaylı açıklama", tracker.getRenderedContent(), "Rendered content active during fade-in");

        // Advance another 0.3s -> full opacity 1.0
        for (int f = 0; f < 20; f++) {
            simNow += 16_666_667L;
            tracker.tickAnimation(simNow);
        }
        assertTrue(tracker.getVisualAlpha() >= 0.99f, "Tooltip must reach full opacity after 0.3s fade-in");

        // Clear hover -> must NOT vanish instantaneously; fades smoothly over 0.3s!
        tracker.clear();
        for (int f = 0; f < 8; f++) {
            simNow += 16_666_667L;
            tracker.tickAnimation(simNow);
        }
        float midOutAlpha = tracker.getVisualAlpha();
        assertTrue(midOutAlpha > 0.05f && midOutAlpha < 0.90f, "Tooltip must fade out smoothly, got alpha=" + midOutAlpha);
        assertEquals("Detaylı açıklama", tracker.getRenderedContent(), "Rendered content retained during fade-out");

        for (int f = 0; f < 20; f++) {
            simNow += 16_666_667L;
            tracker.tickAnimation(simNow);
        }
        assertTrue(tracker.getVisualAlpha() <= 0.001f, "Tooltip must reach 0 alpha after 0.3s fade-out");
        assertEquals(null, tracker.getRenderedContent(), "Rendered content cleared once fade-out completes");

        // 3. Smooth CyberDropdownWidget open/close animation
        CyberDropdownWidget drop = new CyberDropdownWidget(0, 0, 200, 20, "Test", List.of("A", "B", "C"), 0, i -> {
        });
        drop.setOpen(true);
        drop.advanceAnimation(0.05f, true);
        float midOpen = drop.getOpenAnimationProgress();
        assertTrue(midOpen > 0.1f && midOpen < 0.99f, "Dropdown opens smoothly, got " + midOpen);
        for (int i = 0; i < 15; i++) drop.advanceAnimation(0.02f, true);
        assertTrue(drop.getOpenAnimationProgress() >= 0.99f, "Dropdown finishes open animation");
        drop.setOpen(false);
        drop.advanceAnimation(0.05f, false);
        assertTrue(drop.isAnimatingPopup(), "Dropdown stays animating smoothly while closing");
        for (int i = 0; i < 15; i++) drop.advanceAnimation(0.02f, false);
        assertTrue(!drop.isAnimatingPopup(), "Dropdown finishes closing cleanly");

        // 4. JZUiAnimator lerp sanity
        int midColor = JZUiAnimator.lerpArgb(0xFF000000, 0xFFFFFFFF, 0.5f);
        int midR = (midColor >>> 16) & 0xFF;
        assertTrue(midR >= 127 && midR <= 128, "lerpArgb midpoint must be ~128, got " + midR);
    }

    private static void testJvmTopologyAdvisorAndAudit() {
        // 1. Intel Core Ultra 5 245K exact profile check (6P + 8E = 14 cores, L2=26MB, L3=24MB, 64B line, 32GB RAM)
        JvmTopologyArgAdvisor.TopologySnapshot topo245k = new JvmTopologyArgAdvisor.TopologySnapshot(
                "Intel(R) Core(TM) Ultra 5 245K",
                "HYBRID_NON_SMT",
                "6P + 8E Hibrit",
                "AVX2",
                14, 14, 6, 8, 0, 14,
                1433_600L, 26L * 1024L * 1024L, 24L * 1024L * 1024L, 64, 32
        );
        JvmTopologyArgAdvisor.ComputedProfile prof245k = JvmTopologyArgAdvisor.synthesizeProfile(topo245k);
        String line245k = prof245k.singleLineArgs();
        assertTrue(line245k.contains("-Xms4G") && line245k.contains("-Xmx8G"), "245K 32GB heap must be 4G/8G");
        assertTrue(line245k.contains("-XX:CICompilerCount=8"), "245K CICompilerCount must be 8");
        assertTrue(line245k.contains("-XX:ParallelGCThreads=10"), "245K ParallelGCThreads must be 10");
        assertTrue(line245k.contains("-XX:ConcGCThreads=4"), "245K ConcGCThreads must be 4");
        assertTrue(line245k.contains("-XX:TLABSize=256k"), "245K TLABSize must be 256k");
        assertTrue(line245k.contains("-XX:AllocatePrefetchLines=4"), "245K PrefetchLines must be 4");
        assertTrue(line245k.contains("-XX:AllocatePrefetchDistance=256"), "245K PrefetchDistance must be 256");
        assertTrue(line245k.contains("-XX:ContendedPaddingWidth=64"), "245K ContendedPaddingWidth must be 64");

        // 2. Low-end 4-core 8GB machine scales down appropriately
        JvmTopologyArgAdvisor.TopologySnapshot topoLow = new JvmTopologyArgAdvisor.TopologySnapshot(
                "Generic 4-Core CPU", "HOMOGENEOUS_NON_SMT", "4 Fiziksel Çekirdek", "SSE4.2",
                4, 4, 4, 0, 0, 4,
                256_000L, 2L * 1024L * 1024L, 8L * 1024L * 1024L, 64, 8
        );
        JvmTopologyArgAdvisor.ComputedProfile profLow = JvmTopologyArgAdvisor.synthesizeProfile(topoLow);
        assertTrue(profLow.singleLineArgs().contains("-Xms2G") && profLow.singleLineArgs().contains("-Xmx4G"),
                "8GB system must scale heap to 2G/4G");
        assertTrue(profLow.singleLineArgs().contains("-XX:TLABSize=128k"), "Small L2 system must use TLABSize=128k");

        // 3. ARM64 128-byte cache line
        JvmTopologyArgAdvisor.TopologySnapshot topoArm = new JvmTopologyArgAdvisor.TopologySnapshot(
                "Apple M4 Max", "HYBRID_NON_SMT", "12P + 4E Hibrit", "ARM_NEON",
                16, 16, 12, 4, 0, 16,
                2L * 1024L * 1024L, 32L * 1024L * 1024L, 48L * 1024L * 1024L, 128, 64
        );
        JvmTopologyArgAdvisor.ComputedProfile profArm = JvmTopologyArgAdvisor.synthesizeProfile(topoArm);
        assertTrue(profArm.singleLineArgs().contains("-XX:ContendedPaddingWidth=128"), "ARM64 128B cache line padding");
        assertTrue(profArm.singleLineArgs().contains("-XX:AllocatePrefetchStepSize=128"), "ARM64 128B prefetch step");

        // 4. Cache write + roundtrip + audit compliance check
        try {
            Path tmpDir = Files.createTempDirectory("jz_jvm_advisor_test");
            Path cacheFile = JvmTopologyArgAdvisor.persistCache(tmpDir, prof245k);
            assertTrue(Files.isRegularFile(cacheFile), "Cache file must be created");
            String text = Files.readString(cacheFile, StandardCharsets.UTF_8);
            assertTrue(text.contains("topologyFingerprint=" + prof245k.fingerprint()), "Cache contains fingerprint");
            assertTrue(text.contains("recommendedArgs=" + prof245k.singleLineArgs()), "Cache contains full args");

            // Full recommended args pass compliance audit cleanly
            JvmTopologyArgAdvisor.AuditResult okAudit = JvmTopologyArgAdvisor.auditArguments(
                    prof245k.argumentTokens(), prof245k, cacheFile);
            assertTrue(okAudit.compliant(), "Full recommended args must pass audit: missing=" + okAudit.missingMandatoryArgs());

            // Stripped args (missing Shenandoah / Vector / topology args) MUST fail audit!
            JvmTopologyArgAdvisor.AuditResult badAudit = JvmTopologyArgAdvisor.auditArguments(
                    List.of("-Xmx4G"), prof245k, cacheFile);
            assertTrue(!badAudit.compliant(), "Missing mandatory flags must fail compliance audit");
            assertTrue(badAudit.missingMandatoryArgs().size() >= 10,
                    "Expected >=10 missing flags reported, got " + badAudit.missingMandatoryArgs().size());

            Files.deleteIfExists(cacheFile);
            Files.deleteIfExists(tmpDir);
        } catch (Exception e) {
            throw new RuntimeException("Cache persistence test failed", e);
        }
    }

    private static void testAdaptiveSimdLaneSelection() {
        // Simulate an AVX-512 / AVX10-512 CPU (maxHardwareBits = 512) to prove we NEVER waste 512-bit on small jobs!
        assertEquals(64, AdaptiveVectorLaneSelector.selectOptimalBitWidth(1, 4, 512), "Scalar 1 float -> 64b");
        assertEquals(128, AdaptiveVectorLaneSelector.selectOptimalBitWidth(4, 4, 512), "4 floats (16B) -> strictly 128b (100% occupancy)");
        assertEquals(128, AdaptiveVectorLaneSelector.selectOptimalBitWidth(4, 4, 256), "4 ints ARGB -> strictly 128b");
        assertEquals(256, AdaptiveVectorLaneSelector.selectOptimalBitWidth(3, 8, 512), "Vec3 (3 doubles) -> 256b (NEVER 512b!)");
        assertEquals(256, AdaptiveVectorLaneSelector.selectOptimalBitWidth(6, 4, 512), "Frustum (6 planes) -> 256b (NEVER 512b!)");
        assertEquals(256, AdaptiveVectorLaneSelector.selectOptimalBitWidth(16, 4, 512), "16 floats (64B) -> 256b (NEVER 512b!)");
        assertEquals(512, AdaptiveVectorLaneSelector.selectOptimalBitWidth(64, 4, 512), "64 floats (256B bulk) -> 512b on AVX-512");
        assertEquals(512, AdaptiveVectorLaneSelector.selectOptimalBitWidth(2048, 1, 512), "DataLayer 2048B -> 512b on AVX-512");

        // On AVX2 (256-bit max, e.g. Core Ultra 5 245K) and SSE4.2 (128-bit max)
        assertEquals(256, AdaptiveVectorLaneSelector.selectOptimalBitWidth(2048, 1, 256), "DataLayer 2048B -> 256b on AVX2");
        assertEquals(128, AdaptiveVectorLaneSelector.selectOptimalBitWidth(2048, 1, 128), "DataLayer 2048B -> 128b on SSE4.2");

        // Pre-resolved static species check
        assertEquals(128, AdaptiveVectorLaneSelector.INT_SPECIES_4.vectorBitSize(), "ARGB32 species strictly 128-bit");
        assertEquals(128, AdaptiveVectorLaneSelector.FLOAT_SPECIES_4.vectorBitSize(), "Mat4 col species strictly 128-bit");
        assertTrue(AdaptiveVectorLaneSelector.DOUBLE_SPECIES_VEC3.vectorBitSize() <= 256, "Vec3 species never >256-bit");
        assertTrue(AdaptiveVectorLaneSelector.FLOAT_SPECIES_FRUSTUM6.vectorBitSize() <= 256, "Frustum6 species never >256-bit");
        assertEquals(1.0, AdaptiveVectorLaneSelector.computeLaneUtilization(4, IntVector.SPECIES_128), "4 ints on 128b = 100% occupancy");
        assertEquals(1.0, AdaptiveVectorLaneSelector.computeLaneUtilization(2048, AdaptiveVectorLaneSelector.BYTE_SPECIES_BULK2048),
                "2048B DataLayer = 100% occupancy");
    }

    private static void testSimdNumericalParity() {
        // 1. Exhaustive proof across ALL 65,536 (a,b) in [0..255]^2 for division-free 128-bit FastColor.ARGB32 multiply!
        for (int a = 0; a <= 255; a++) {
            for (int b = 0; b <= 255; b++) {
                int expected = (a * b) / 255;
                int fast = ((a * b) * 32897) >>> 23;
                if (expected != fast) {
                    throw new AssertionError("ARGB32 fast div255 mismatch at a=" + a + ", b=" + b + ": exp=" + expected + ", got=" + fast);
                }
            }
        }

        // 2. Adaptive GpuDataVectorAccelerator small (N=4 -> 128b) AND bulk (N=512 -> 256/512b) parity
        for (int n : new int[]{4, 13, 512}) {
            float[] nx = new float[n], ny = new float[n], nz = new float[n];
            float[] rx = new float[n], ry = new float[n], rz = new float[n];
            for (int i = 0; i < n; i++) {
                nx[i] = rx[i] = (i % 7) - 3.0f;
                ny[i] = ry[i] = ((i * 3) % 5) + 1.0f;
                nz[i] = rz[i] = ((i * 5) % 9) - 4.0f;
            }
            GpuDataVectorAccelerator.normalizeNormalsBatch(nx, ny, nz, n);
            for (int i = 0; i < n; i++) {
                float len = (float) Math.sqrt(rx[i] * rx[i] + ry[i] * ry[i] + rz[i] * rz[i]);
                assertTrue(Math.abs(nx[i] - rx[i] / len) < 1e-5f
                                && Math.abs(ny[i] - ry[i] / len) < 1e-5f
                                && Math.abs(nz[i] - rz[i] / len) < 1e-5f,
                        "Adaptive normalizeNormalsBatch mismatch at n=" + n + ", i=" + i);
            }

            try (Arena arena = Arena.ofConfined()) {
                MemorySegment src = arena.allocate((long) n * 4L, 16L);
                MemorySegment dst = arena.allocate((long) n * 4L, 16L);
                for (int i = 0; i < n; i++) {
                    src.set(ValueLayout.JAVA_INT, (long) i * 4L, i * 3);
                }
                GpuDataVectorAccelerator.rebaseIndicesInt32(src, 0L, dst, 0L, n, 100);
                for (int i = 0; i < n; i++) {
                    int got = dst.get(ValueLayout.JAVA_INT, (long) i * 4L);
                    assertEquals(i * 3 + 100, got, "Adaptive rebaseIndicesInt32 mismatch at n=" + n + ", i=" + i);
                }
            }
        }

        // 3. Column-major 4x4 Vulkan Z-remap multiply (128-bit FMA, zero JOML)
        float[] zRemap = {
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 0.5f, 0f,
                0f, 0f, 0.5f, 1f
        };
        float[] ident = {
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, 0f, 0f, 1f
        };
        float[] out = new float[16];
        GpuDataVectorAccelerator.multiplyMat4ColumnMajor(zRemap, 0, ident, 0, out, 0);
        assertEquals(0.5f, out[10], "Z-remap scale Z");
        assertEquals(0.5f, out[14], "Z-remap translate Z");
    }
}
