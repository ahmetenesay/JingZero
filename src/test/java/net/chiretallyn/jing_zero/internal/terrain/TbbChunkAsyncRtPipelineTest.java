package net.chiretallyn.jing_zero.internal.terrain;

import net.chiretallyn.jing_zero.terrain.*;
import net.chiretallyn.jing_zero.ui.work.JZWorkStrategyConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Standalone verification suite for JingZero's 64-bit Bitboard Greedy Mesher,
 * Hybrid Adaptive BLAS Batch Scheduler, and Coalesced Bulk TLAS Wave Accumulation.
 */
public final class TbbChunkAsyncRtPipelineTest {

    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAILED: " + msg);
        }
        passed++;
    }

    static void main(String[] args) {
        bitboardSolidCubeMergesIntoExactlySixQuads();
        bitboardHollowShellExposesInnerAndOuterWalls();
        bitboardSlab64PositiveAndNegativeCullingRespectsCrossSlabBorders();
        hybridAdaptiveBlasBatchScalesWithGpuTimeBurstAndManualOverride();
        coalescedTlasWaveDecisionRespectsThresholdsTimeoutIdleAndImmediateLocalEdits();
        System.out.println("[TbbChunkAsyncRtPipelineTest] ALL " + passed + " ASSERTIONS PASSED!");
    }

    private static void bitboardSolidCubeMergesIntoExactlySixQuads() {
        int height = 16;
        int[] grid = new int[16 * height * 16];
        Arrays.fill(grid, 7);

        AtomicInteger totalArea = new AtomicInteger(0);
        int quads = BitboardGreedyMesher.meshOpaqueVolume(grid, height,
                (faceDir, sliceCoord, u0, v0, w, h, matKey) -> {
                    check(matKey == 7, "matKey == 7");
                    check(w == 16 && h == 16, "greedy width/height == 16");
                    totalArea.addAndGet(w * h);
                });

        check(quads == 6, "Solid 16x16x16 opaque cube must greedy-merge to 6 quads (got " + quads + ")");
        check(totalArea.get() == 6 * 256, "Total exposed surface area must be 6 * 256");
    }

    private static void bitboardHollowShellExposesInnerAndOuterWalls() {
        int height = 16;
        int[] grid = new int[16 * height * 16];
        Arrays.fill(grid, 3);
        for (int y = 6; y <= 7; y++) {
            for (int z = 6; z <= 7; z++) {
                for (int x = 6; x <= 7; x++) {
                    grid[y * 256 + z * 16 + x] = 0;
                }
            }
        }
        int quads = BitboardGreedyMesher.meshOpaqueVolume(grid, height, null);
        check(quads == 12, "Hollow 16x16x16 with 2x2x2 cavity must produce 12 greedy quads (got " + quads + ")");
    }

    private static void bitboardSlab64PositiveAndNegativeCullingRespectsCrossSlabBorders() {
        long mask = (1L << 63) | 1L;
        check(BitboardGreedyMesher.cullPositive64(mask, true) == 1L, "cullPositive64 cross-slab occluded");
        check(BitboardGreedyMesher.cullPositive64(mask, false) == ((1L << 63) | 1L), "cullPositive64 cross-slab exposed");
        check(BitboardGreedyMesher.cullNegative64(mask, true) == (1L << 63), "cullNegative64 cross-slab occluded");
        check(BitboardGreedyMesher.cullNegative64(mask, false) == ((1L << 63) | 1L), "cullNegative64 cross-slab exposed");
    }

    private static void hybridAdaptiveBlasBatchScalesWithGpuTimeBurstAndManualOverride() {
        check(VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_MANUAL, 24, 30.0f, 100, true) == 24, "manual 24");
        check(VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_MANUAL, 1, 5.0f, 100, true) == 4, "manual clamp min 4");
        check(VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_MANUAL, 128, 5.0f, 100, true) == 64, "manual clamp max 64");

        check(VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_AUTO, 16, 7.5f, 96, true) == 48, "auto burst fast q2 -> 48");
        check(VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_AUTO, 16, 12.0f, 10, true) == 24, "auto steady q2 -> 24");
        check(VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_AUTO, 16, 25.0f, 10, true) == 10, "auto heavy q2 -> 10");
        check(VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_AUTO, 16, 25.0f, 10, false) == 6, "auto heavy q0 -> 6");
    }

    private static void coalescedTlasWaveDecisionRespectsThresholdsTimeoutIdleAndImmediateLocalEdits() {
        long t0 = 10_000L;
        check(!VulkanTLAS.shouldFlushStaticWave(
                        5, false, t0, t0 + 40L, false, JZWorkStrategyConfig.TLAS_WAVE_BALANCED, 16, 150),
                "balanced wave accumulates before threshold/timeout");
        check(VulkanTLAS.shouldFlushStaticWave(
                        1, true, t0, t0 + 1L, false, JZWorkStrategyConfig.TLAS_WAVE_BURST_END, 128, 750),
                "local player edit bypasses wave delay");
        check(VulkanTLAS.shouldFlushStaticWave(
                        16, false, t0, t0 + 20L, false, JZWorkStrategyConfig.TLAS_WAVE_BALANCED, 16, 150),
                "chunk threshold triggers wave");
        check(VulkanTLAS.shouldFlushStaticWave(
                        3, false, t0, t0 + 160L, false, JZWorkStrategyConfig.TLAS_WAVE_BALANCED, 16, 150),
                "max delay triggers wave");
        check(VulkanTLAS.shouldFlushStaticWave(
                        2, false, t0, t0 + 5L, true, JZWorkStrategyConfig.TLAS_WAVE_BURST_END, 128, 750),
                "pipeline idle flushes tail");
        check(VulkanTLAS.shouldFlushStaticWave(
                        1, false, t0, t0, false, JZWorkStrategyConfig.TLAS_WAVE_INSTANT, 1, 0),
                "instant mode flushes immediately");
    }
}
