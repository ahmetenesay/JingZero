package net.caffeinemc.lithium;

import net.caffeinemc.lithium.common.ai.WeightedListIterable;
import net.caffeinemc.lithium.common.shapes.VoxelShapeCubeMatcher;
import net.caffeinemc.lithium.common.util.ArrayConstants;
import net.caffeinemc.lithium.common.util.DirectionConstants;
import net.caffeinemc.lithium.common.util.collections.Object2BooleanCacheTable;
import net.caffeinemc.lithium.common.world.BiomeTemperatureCache;
import net.caffeinemc.lithium.common.world.scheduler.OrderedTickQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.ticks.TickPriority;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Comprehensive Verification Suite for JingZero's CaffeineMC Lithium (LGPLv3) 1.20.1 Forge port
 * under {@code net.caffeinemc.lithium}.
 */
public final class LithiumOptimizationVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero Lithium (LGPLv3) net.caffeinemc.lithium Verification Suite");
        System.out.println("================================================================================");

        runTest("License, Notice & Mixin Config Integrity", LithiumOptimizationVerificationTest::testLicenseAndNotice);
        runTest("DirectionConstants & ArrayConstants Zero-Alloc Contracts", LithiumOptimizationVerificationTest::testConstants);
        runTest("Object2BooleanCacheTable Determinism & Caching", LithiumOptimizationVerificationTest::testCacheTable);
        runTest("BiomeTemperatureCache Hit/Miss/Collision Safety", LithiumOptimizationVerificationTest::testBiomeTempCache);
        runTest("VoxelShapeCubeMatcher Epsilon-Exact Cuboid Operations", LithiumOptimizationVerificationTest::testVoxelShapeMatcher);
        runTest("OrderedTickQueue Ordering, Lazy Sort & RemoveIf", LithiumOptimizationVerificationTest::testOrderedTickQueue);
        runTest("WeightedListIterable Zero-Stream Adapter", LithiumOptimizationVerificationTest::testWeightedListIterable);

        System.out.println("================================================================================");
        System.out.printf("  LITHIUM TEST RESULTS: Passed: %d | Failed: %d%n", passed, failed);
        System.out.println("================================================================================");
        if (failed > 0) {
            throw new RuntimeException("LithiumOptimizationVerificationTest FAILED with " + failed + " failures!");
        }
    }

    private static void runTest(String name, Runnable r) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            r.run();
            passed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            failed++;
            System.out.println("FAILED: " + t.getMessage());
            t.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void testLicenseAndNotice() {
        Path license = Path.of("src", "main", "java", "net", "caffeinemc", "lithium", "LICENSE_LITHIUM.txt");
        Path notice = Path.of("src", "main", "java", "net", "caffeinemc", "lithium", "NOTICE_LITHIUM.txt");
        Path mixinJson = Path.of("src", "main", "resources", "lithium.mixins.json");
        assertTrue(Files.isRegularFile(license), "LICENSE_LITHIUM.txt must exist under net/caffeinemc/lithium");
        assertTrue(Files.isRegularFile(notice), "NOTICE_LITHIUM.txt must exist under net/caffeinemc/lithium");
        assertTrue(Files.isRegularFile(mixinJson), "lithium.mixins.json must exist in resources");
        try {
            String licText = Files.readString(license);
            String notText = Files.readString(notice);
            String jsonText = Files.readString(mixinJson);
            assertTrue(licText.contains("GNU LESSER GENERAL PUBLIC LICENSE"), "LICENSE_LITHIUM.txt must be LGPLv3");
            assertTrue(notText.contains("CaffeineMC") && notText.contains("LGPLv3"), "NOTICE_LITHIUM.txt must attribute CaffeineMC & LGPLv3");
            assertTrue(jsonText.contains("\"net.caffeinemc.lithium.mixin\""), "lithium.mixins.json must declare net.caffeinemc.lithium.mixin package");
        } catch (Exception e) {
            throw new AssertionError("Failed reading license/notice/mixin files", e);
        }
    }

    private static void testConstants() {
        assertTrue(DirectionConstants.ALL.length == 6, "ALL must have 6 directions");
        assertTrue(DirectionConstants.VERTICAL.length == 2, "VERTICAL must have 2 directions");
        assertTrue(DirectionConstants.HORIZONTAL.length == 4, "HORIZONTAL must have 4 directions");
        assertTrue(DirectionConstants.HORIZONTAL_OPPOSITE_INDICES.length == 4, "HORIZONTAL_OPPOSITE_INDICES must have 4 entries");
        assertTrue(ArrayConstants.EMPTY.length == 0, "EMPTY int array must be length 0");
        assertTrue(ArrayConstants.EMPTY_AABBS.length == 0, "EMPTY_AABBS must be length 0");
        assertTrue(ArrayConstants.ZERO.length == 1 && ArrayConstants.ZERO[0] == 0, "ZERO must be {0}");
    }

    private static void testCacheTable() {
        AtomicInteger evals = new AtomicInteger(0);
        Object2BooleanCacheTable<String> table = new Object2BooleanCacheTable<>(64, s -> {
            evals.incrementAndGet();
            return s.startsWith("solid:");
        });
        assertTrue(table.get("solid:stone"), "stone should match");
        assertTrue(table.get("solid:stone"), "cached stone should match");
        assertTrue(!table.get("fluid:water"), "water should not match");
        assertTrue(!table.get("fluid:water"), "cached water should not match");
        assertTrue(evals.get() == 2, "Expected exactly 2 evaluations, got " + evals.get());
    }

    private static void testBiomeTempCache() {
        BiomeTemperatureCache cache = new BiomeTemperatureCache();
        int b1 = 101, b2 = 202;
        long p1 = 0x001234L;
        assertTrue(Float.isNaN(cache.getOrNaN(b1, p1)), "cold cache must miss");
        cache.put(b1, p1, 0.8f);
        cache.put(b2, p1, -0.3f);
        assertTrue(Math.abs(cache.getOrNaN(b1, p1) - 0.8f) < 1e-6f, "b1 hit mismatch");
        assertTrue(Math.abs(cache.getOrNaN(b2, p1) - (-0.3f)) < 1e-6f, "b2 hit mismatch");
        cache.clear();
        assertTrue(Float.isNaN(cache.getOrNaN(b1, p1)), "cleared cache must miss");
    }

    private static void testVoxelShapeMatcher() {
        assertTrue(VoxelShapeCubeMatcher.cuboidBoundsMatch(
                0, 0, 0, 1, 1, 1,
                0.5, 0, 0, 1.5, 1, 1,
                true, false, false) == 1, "overlapping cubes must intersect");
        assertTrue(VoxelShapeCubeMatcher.cuboidBoundsMatch(
                0, 0, 0, 1, 1, 1,
                1.0, 0, 0, 2.0, 1, 1,
                true, false, false) == 0, "touching cubes must not intersect");
        assertTrue(VoxelShapeCubeMatcher.cuboidBoundsMatch(
                0, 0, 0, 1, 1, 1,
                0.2, 0.2, 0.2, 0.8, 0.8, 0.8,
                false, true, false) == 1, "outer cube exceeds inner");
        assertTrue(VoxelShapeCubeMatcher.cuboidBoundsMatch(
                0, 0, 0, 1, 1, 1,
                0.2, 0.2, 0.2, 0.8, 0.8, 0.8,
                false, false, true) == 0, "inner cube does not exceed outer");
        assertTrue(VoxelShapeCubeMatcher.cuboidBoundsMatch(
                0, 0, 0, 1e-7, 1, 1,
                0, 0, 0, 1, 1, 1,
                true, false, false) == -1, "tiny shape must fall back to vanilla");
    }

    private static void testOrderedTickQueue() {
        OrderedTickQueue<String> queue = new OrderedTickQueue<>();
        assertTrue(queue.isEmpty() && queue.peek() == null && queue.poll() == null, "empty queue contract failed");

        ScheduledTick<String> t3 = new ScheduledTick<>("c", new BlockPos(0, 64, 0), 100L, TickPriority.NORMAL, 30L);
        ScheduledTick<String> t1 = new ScheduledTick<>("a", new BlockPos(1, 64, 0), 100L, TickPriority.NORMAL, 10L);
        ScheduledTick<String> t2 = new ScheduledTick<>("b", new BlockPos(2, 64, 0), 100L, TickPriority.NORMAL, 20L);
        ScheduledTick<String> t4 = new ScheduledTick<>("d", new BlockPos(3, 64, 0), 100L, TickPriority.NORMAL, 40L);

        queue.offer(t3);
        queue.offer(t1);
        queue.offer(t4);
        queue.offer(t2);

        assertTrue(queue.size() == 4, "expected 4 ticks queued");
        assertTrue(queue.peek() == t1, "peek on unsorted queue must return lowest subTickOrder");
        assertTrue(queue.removeIf(tick -> "b".equals(tick.type())), "removeIf should remove matching tick");
        assertTrue(queue.size() == 3, "size after removeIf must be 3");

        assertTrue(queue.poll() == t1, "poll #1 must be t1");
        assertTrue(queue.poll() == t3, "poll #2 must be t3");
        assertTrue(queue.poll() == t4, "poll #3 must be t4");
        assertTrue(queue.isEmpty() && queue.poll() == null, "drained queue must be empty");
    }

    private static void testWeightedListIterable() {
        List<String> items = new ArrayList<>(List.of("alpha", "beta", "gamma"));
        WeightedListIterable<String> iterable = items::iterator;
        List<String> collected = new ArrayList<>();
        for (String item : iterable) {
            collected.add(item);
        }
        assertTrue(collected.equals(items), "WeightedListIterable must preserve iteration order");
    }
}
