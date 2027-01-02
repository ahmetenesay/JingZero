package net.chiretallyn.jing_zero.internal.threading;

import net.chiretallyn.jing_zero.shader.ShaderSystem;
import net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine;
import net.chiretallyn.jing_zero.threading.CpuThreadScheduler;
import net.chiretallyn.jing_zero.threading.CpuThreadScheduler.ThreadRole;
import net.chiretallyn.jing_zero.threading.TbbExecutor;
import net.chiretallyn.jing_zero.threading.TbbTaskArena;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Verification suite for:
 * <ul>
 *   <li>Distant Horizons max distance = 65,535 blocks &amp; ray far-plane coverage</li>
 *   <li>DH quality level 16 = 8x previous polygon budget (32,768 polys @ 1x, 128x128 subdivision)
 *       with linear auto-scaling across levels 1..15</li>
 *   <li>Cross-platform OS-level Thread Priority / QoS ladder (Windows, Linux, macOS)
 *       and TBB arena observer integration</li>
 * </ul>
 */
public final class DhAndThreadQosVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero DH 65535 / 8x Quality & Cross-Platform Thread QoS Verification");
        System.out.println("================================================================================");

        runTest("DH max distance 65535 & clamp/rounding boundaries", DhAndThreadQosVerificationTest::testDhMaxDistance);
        runTest("DH quality level 16 (8x = 32768 polys / 128x128) & 1..15 scaling", DhAndThreadQosVerificationTest::testDhQuality8xScaling);
        runTest("DH ray far plane covers 65535m diagonal", DhAndThreadQosVerificationTest::testShaderFarPlane);
        runTest("DH quadtree leaves at 65535 blocks & subN=128 geometry", DhAndThreadQosVerificationTest::testQuadtreeAt65535AndSub128);
        runTest("Cross-platform priority/QoS constants & strict tier ordering", DhAndThreadQosVerificationTest::testCrossPlatformQosOrdering);
        runTest("Active arena role guard & live TBB PHYSICS/DH/RENDER arenas", DhAndThreadQosVerificationTest::testLiveOsQosAndTbbArenas);

        System.out.println("================================================================================");
        System.out.printf("  RESULT: Passed=%d | Failed=%d%n", passed, failed);
        System.out.println("================================================================================");
        if (failed > 0) {
            throw new AssertionError("DhAndThreadQosVerificationTest failed with " + failed + " failure(s).");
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

    private static void testDhMaxDistance() {
        assertEquals(65535, DistantHorizonsEngine.MAX_DH_DISTANCE_BLOCKS, "MAX_DH_DISTANCE_BLOCKS");
        assertEquals(128, DistantHorizonsEngine.MAX_DH_SUBDIVISION, "MAX_DH_SUBDIVISION");
        assertEquals(4096, DistantHorizonsEngine.MAX_DH_REAL_TERRAIN_POLYS_PER_CHUNK, "MAX_DH_REAL_TERRAIN_POLYS_PER_CHUNK");

        DistantHorizonsEngine dh = DistantHorizonsEngine.getInstance();
        int prevDist = dh.getDistanceBlocks();
        try {
            dh.configure(true, 1, 65535, 16, 4, 0, 1, 1, true, 1, 0);
            assertEquals(65535, dh.getDistanceBlocks(), "Max 65535 must not clamp lower");

            dh.configure(true, 1, 90000, 16, 4, 0, 1, 1, true, 1, 0);
            assertEquals(65535, dh.getDistanceBlocks(), "Over-max distance must clamp to 65535");

            dh.configure(true, 1, 65472, 16, 4, 0, 1, 1, true, 1, 0);
            assertEquals(65472, dh.getDistanceBlocks(), "Exact multiple of 64 (65472) preserved");

            dh.configure(true, 1, 100, 16, 4, 0, 1, 1, true, 1, 0);
            assertEquals(DistantHorizonsEngine.MIN_DH_DISTANCE_BLOCKS, dh.getDistanceBlocks(), "Below-min clamps to 256");
        } finally {
            dh.configure(true, 1, prevDist, 8, 4, 0, 1, 1, true, 1, 0);
        }
    }

    private static void testDhQuality8xScaling() {
        // Level 16 @ 1x = 8 * 4096 = 32,768 polys per 64x64 macro-chunk
        assertEquals(32768, DistantHorizonsEngine.resolveMaxPolysPerDhMacroChunk(16, 1), "Q16 @ 1x polys");
        assertEquals(2048, DistantHorizonsEngine.resolveMaxPolysPerDhMacroChunk(1, 1), "Q1 @ 1x polys");
        assertEquals(16384, DistantHorizonsEngine.resolveMaxPolysPerDhMacroChunk(8, 1), "Q8 @ 1x polys");
        assertEquals(262144, DistantHorizonsEngine.resolveMaxPolysPerDhMacroChunk(16, 8), "Q16 @ 8x polys (no int overflow)");

        int prev = 0;
        for (int q = 1; q <= 16; q++) {
            int p = DistantHorizonsEngine.resolveMaxPolysPerDhMacroChunk(q, 1);
            assertTrue(p > prev, "Polys must increase monotonically at q=" + q);
            assertEquals(q * 2048, p, "Linear scaling at q=" + q);
            prev = p;
        }

        // Ring 0 @ Q16/1x -> full 32,768; outer ring decreases monotonically toward minPolys (128)
        assertEquals(32768, DistantHorizonsEngine.resolveRingPolysPerDhMacroChunk(16, 0, 16, 1), "Ring 0 Q16");
        assertTrue(DistantHorizonsEngine.resolveRingPolysPerDhMacroChunk(16, 15, 16, 1) >= 128, "Outer ring >= minPolys");
        assertTrue(DistantHorizonsEngine.resolveRingPolysPerDhMacroChunk(16, 8, 16, 1)
                < DistantHorizonsEngine.resolveRingPolysPerDhMacroChunk(16, 2, 16, 1), "Ring polys decrease with distance");

        // Subdivisions: Q16 @ 1x on 64x64 leaf reaches 128x128 (= 16,384 quads = 32,768 tris)
        assertEquals(128, DistantHorizonsEngine.resolveSubdivisionsForLeaf(64, 32768, false, 1), "Q16 64x64 leaf subN");
        assertEquals(128, DistantHorizonsEngine.resolveSubdivisionsForLeaf(64, 32768, true, 1), "Q16 64x64 border snap");
        assertEquals(32, DistantHorizonsEngine.resolveSubdivisionsForLeaf(64, 2048, false, 1), "Q1 64x64 leaf subN");
        assertEquals(128, DistantHorizonsEngine.resolveCellSubdivisionsForRealTerrain(64, 32768), "Real terrain cell subN Q16");
        assertEquals(128, DistantHorizonsEngine.resolveCellSubdivisionsForRealTerrain(64, 262144), "Real terrain cell subN clamped <= 128");
    }

    private static void testShaderFarPlane() {
        ShaderSystem ss = ShaderSystem.getInstance();
        ss.applyDhHorizonConfig(true, 65535, 1, true, true);
        float far = ss.getEffectiveRayFarPlane();
        double diagonal = 65535.0 * Math.sqrt(2.0);
        assertTrue(far >= diagonal, "Effective ray far plane (" + far + ") must cover 65535m diagonal (" + diagonal + ")");
        assertTrue(far <= 98304.0f, "Effective ray far plane must stay bounded <= 98304m");

        ss.applyDhHorizonConfig(false, 65535, 1, true, true);
        assertTrue(ss.getEffectiveRayFarPlane() == 512.0f, "Disabled DH falls back to 512m");
        ss.applyDhHorizonConfig(true, 2048, 1, true, true);
    }

    private static void testQuadtreeAt65535AndSub128() {
        try {
            var m = DistantHorizonsEngine.class.getDeclaredMethod(
                    "buildQuadtreeLeaves",
                    int.class, int.class, int.class, int.class, int.class,
                    int.class, int.class, int[].class, int.class);
            m.setAccessible(true);
            int[] emptyMask = new int[128 * 128 / 32];
            @SuppressWarnings("unchecked")
            java.util.List<?> leaves = (java.util.List<?>) m.invoke(
                    null, 0, 0, 65535, 16, 4, -64, -64, emptyMask, 1);
            assertTrue(leaves != null && !leaves.isEmpty(), "65535 quadtree must produce leaves");
            assertTrue(leaves.size() < 20_000, "65535 quadtree leaf count must stay bounded, got " + leaves.size());

            Class<?> leafCls = leaves.get(0).getClass();
            var xAcc = leafCls.getDeclaredMethod("x");
            xAcc.setAccessible(true);
            var zAcc = leafCls.getDeclaredMethod("z");
            zAcc.setAccessible(true);
            var sAcc = leafCls.getDeclaredMethod("size");
            sAcc.setAccessible(true);
            var subAcc = leafCls.getDeclaredMethod("subN");
            subAcc.setAccessible(true);

            int maxReach = 0;
            int maxSub = 0;
            for (Object leaf : leaves) {
                int x = (int) xAcc.invoke(leaf);
                int z = (int) zAcc.invoke(leaf);
                int size = (int) sAcc.invoke(leaf);
                int subN = (int) subAcc.invoke(leaf);
                assertTrue(size >= 64, "Leaf size >= 64, got " + size);
                assertTrue(subN >= 4 && subN <= 128, "Leaf subN in [4..128], got " + subN);
                int reach = Math.max(Math.max(Math.abs(x), Math.abs(x + size)), Math.max(Math.abs(z), Math.abs(z + size)));
                if (reach > maxReach) maxReach = reach;
                if (subN > maxSub) maxSub = subN;
            }
            assertTrue(maxReach >= 65535, "Leaves must cover full 65535m radius, got maxReach=" + maxReach);
            assertEquals(128, maxSub, "Inner Q16 64x64 leaves must reach subN=128");
            System.out.print("(leaves=" + leaves.size() + ", maxReach=" + maxReach + "m, maxSub=" + maxSub + ") ");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Failed to reflect buildQuadtreeLeaves", e);
        }
    }

    private static void testCrossPlatformQosOrdering() {
        // Invalid Win32 numbers (like 14, 13, 12, 5) MUST be rejected by validator
        assertTrue(!CpuThreadScheduler.isValidWindowsThreadPriority(14), "14 invalid on Win32");
        assertTrue(!CpuThreadScheduler.isValidWindowsThreadPriority(13), "13 invalid on Win32");
        assertTrue(!CpuThreadScheduler.isValidWindowsThreadPriority(12), "12 invalid on Win32");
        assertTrue(!CpuThreadScheduler.isValidWindowsThreadPriority(5), "5 invalid on Win32");
        assertTrue(CpuThreadScheduler.isValidWindowsThreadPriority(CpuThreadScheduler.WIN_PRIO_IDLE), "-15 valid");
        assertTrue(CpuThreadScheduler.isValidWindowsThreadPriority(CpuThreadScheduler.WIN_PRIO_TIME_CRITICAL), "+15 valid");

        // All active roles MUST use safe valid Win32 constants (never IDLE=-15 or TIME_CRITICAL=+15)
        ThreadRole[] ordered = {
                ThreadRole.RENDER_GRAPHICS,
                ThreadRole.AUDIO_REALTIME,
                ThreadRole.SERVER_TICK_ADAPTIVE,
                ThreadRole.PHYSICS_SIMULATION,
                ThreadRole.COMPUTE_PARALLEL,
                ThreadRole.DISTANT_HORIZONS,
                ThreadRole.BACKGROUND_WORKER,
                ThreadRole.IO_LOW_POWER
        };
        int prevWin = Integer.MAX_VALUE;
        int prevNice = Integer.MIN_VALUE;
        long prevMacKey = Long.MAX_VALUE;
        for (ThreadRole role : ordered) {
            int win = CpuThreadScheduler.getRecommendedWinPriorityForRole(role);
            assertTrue(CpuThreadScheduler.isValidWindowsThreadPriority(win), "Valid Win32 prio for " + role);
            assertTrue(win != CpuThreadScheduler.WIN_PRIO_TIME_CRITICAL, role + " must never be TIME_CRITICAL (+15)");
            assertTrue(win != CpuThreadScheduler.WIN_PRIO_IDLE, role + " must never be IDLE (-15)");
            assertTrue(win <= prevWin, "Windows prio non-increasing at " + role + ": " + win + " > " + prevWin);
            prevWin = win;

            int nice = CpuThreadScheduler.getRecommendedLinuxNiceForRole(role);
            assertTrue(nice >= -20 && nice <= 19, "Linux nice in [-20..19] for " + role);
            assertTrue(nice > prevNice, "Linux nice strictly increasing at " + role + ": " + nice + " <= " + prevNice);
            prevNice = nice;

            int qos = CpuThreadScheduler.getRecommendedMacOsQosClass(role);
            int rel = CpuThreadScheduler.getRecommendedMacOsRelPrio(role);
            long macKey = ((long) qos << 16) + (rel + 100);
            assertTrue(macKey < prevMacKey, "macOS (qos, relPrio) strictly decreasing at " + role);
            prevMacKey = macKey;
        }
    }

    private static void testLiveOsQosAndTbbArenas() {
        TbbThreadingBridge.init();
        assertTrue(TbbThreadingBridge.getPhysicsExecutor() == TbbExecutor.PHYSICS, "Physics executor wired");
        assertTrue(TbbThreadingBridge.getDistantHorizonsExecutor() == TbbExecutor.DISTANT_HORIZONS, "DH executor wired");
        assertTrue(TbbTaskArena.PHYSICS_ARENA.getAssignedRole() == ThreadRole.PHYSICS_SIMULATION, "PHYSICS_ARENA role");
        assertTrue(TbbTaskArena.DISTANT_HORIZONS_ARENA.getAssignedRole() == ThreadRole.DISTANT_HORIZONS, "DH_ARENA role");

        // Verify explicit arena role guard prevents global observer clobbering
        assertTrue(!CpuThreadScheduler.hasActiveArenaRole(), "No active arena role initially");
        CpuThreadScheduler.enterArenaRole(ThreadRole.PHYSICS_SIMULATION, true);
        assertTrue(CpuThreadScheduler.hasActiveArenaRole(), "Active arena role must be set after enter");
        CpuThreadScheduler.exitArenaRole(true);
        assertTrue(!CpuThreadScheduler.hasActiveArenaRole(), "Active arena role must clear after exit");

        AtomicInteger counter = new AtomicInteger(0);
        TbbTaskArena.PHYSICS_ARENA.execute(() ->
                net.chiretallyn.jing_zero.threading.TbbParallel.parallelFor(0, 16, i -> counter.incrementAndGet()));
        TbbTaskArena.DISTANT_HORIZONS_ARENA.execute(() ->
                net.chiretallyn.jing_zero.threading.TbbParallel.parallelFor(0, 16, i -> counter.incrementAndGet()));
        assertEquals(32, counter.get(), "Both PHYSICS_ARENA and DISTANT_HORIZONS_ARENA execute parallelFor tasks");

        // Exercise live OS priority/QoS transitions (including pooled-worker guard & adaptive cross-platform helper)
        try {
            CpuThreadScheduler.pinCurrentThreadForRender();
            CpuThreadScheduler.pinCurrentThreadForAudio();
            CpuThreadScheduler.applyRoleToCurrentThread(ThreadRole.AUDIO_REALTIME, true);
            CpuThreadScheduler.pinCurrentThreadForPhysics();
            CpuThreadScheduler.applyDynamicOsPriority(ThreadRole.SERVER_TICK_ADAPTIVE, CpuThreadScheduler.WIN_PRIO_ABOVE_NORMAL, true);
            CpuThreadScheduler.applyDynamicOsPriority(ThreadRole.SERVER_TICK_ADAPTIVE, CpuThreadScheduler.WIN_PRIO_NORMAL, true);
            CpuThreadScheduler.pinCurrentThreadForDistantHorizons();
            CpuThreadScheduler.pinCurrentThreadForBackground();
            CpuThreadScheduler.pinCurrentThreadForIo();
        } finally {
            CpuThreadScheduler.resetCurrentThreadToNeutral();
        }
    }
}
