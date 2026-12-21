package net.chiretallyn.jing_zero.terrain;

import net.chiretallyn.jing_zero.ui.work.JZWorkStrategyConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit verification for JingZero's 64-bit Bitboard Greedy Mesher, Hybrid Adaptive BLAS Batch Scheduler,
 * and Coalesced Bulk TLAS Wave Accumulation logic.
 */
public class TbbChunkAsyncRtPipelineTest {

    @Test
    void bitboardSolidCubeMergesIntoExactlySixQuads() {
        int height = 16;
        int[] grid = new int[16 * height * 16];
        Arrays.fill(grid, 7); // Solid 16x16x16 stone cube

        AtomicInteger totalArea = new AtomicInteger(0);
        int quads = BitboardGreedyMesher.meshOpaqueVolume(grid, height,
                (faceDir, sliceCoord, u0, v0, w, h, matKey) -> {
                    assertEquals(7, matKey);
                    assertEquals(16, w);
                    assertEquals(16, h);
                    totalArea.addAndGet(w * h);
                });

        assertEquals(6, quads, "Solid 16x16x16 opaque cube must greedy-merge to exactly 6 quads");
        assertEquals(6 * 256, totalArea.get(), "Total exposed surface area must be 6 * 256");
    }

    @Test
    void bitboardHollowShellExposesInnerAndOuterWalls() {
        int height = 16;
        int[] grid = new int[16 * height * 16];
        Arrays.fill(grid, 3);
        // Carve a 2x2x2 interior cave room at [6..7, 6..7, 6..7]
        for (int y = 6; y <= 7; y++) {
            for (int z = 6; z <= 7; z++) {
                for (int x = 6; x <= 7; x++) {
                    grid[y * 256 + z * 16 + x] = 0;
                }
            }
        }
        int quads = BitboardGreedyMesher.meshOpaqueVolume(grid, height, null);
        // 6 outer 16x16 faces + 6 inner 2x2 cave wall faces = 12 quads!
        assertEquals(12, quads, "Solid 16x16x16 with 2x2x2 interior cavity must produce 12 greedy quads");
    }

    @Test
    void bitboardSlab64PositiveAndNegativeCullingRespectsCrossSlabBorders() {
        // Bit 63 occupied; next slab bit 0 occupied -> bit 63 is occluded upward
        long mask = (1L << 63) | 1L;
        assertEquals(1L, BitboardGreedyMesher.cullPositive64(mask, true));
        assertEquals((1L << 63) | 1L, BitboardGreedyMesher.cullPositive64(mask, false));
        // Bit 0 occupied; prev slab bit 63 occupied -> bit 0 is occluded downward
        assertEquals(1L << 63, BitboardGreedyMesher.cullNegative64(mask, true));
        assertEquals((1L << 63) | 1L, BitboardGreedyMesher.cullNegative64(mask, false));
    }

    @Test
    void hybridAdaptiveBlasBatchScalesWithGpuTimeBurstAndManualOverride() {
        // Manual override strictly respected & clamped to [4..64]
        assertEquals(24, VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_MANUAL, 24, 30.0f, 100, true));
        assertEquals(4, VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_MANUAL, 1, 5.0f, 100, true));
        assertEquals(64, VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_MANUAL, 128, 5.0f, 100, true));

        // Auto Adaptive with Async Compute Queue 2: ramps up to 48 in fast GPU burst, throttles down under load
        assertEquals(48, VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_AUTO, 16, 7.5f, 96, true));
        assertEquals(24, VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_AUTO, 16, 12.0f, 10, true));
        assertEquals(10, VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_AUTO, 16, 25.0f, 10, true));

        // Inline Queue 0 fallback scales conservatively
        assertEquals(6, VulkanBatchCallScheduler.computeAdaptiveBlasBatchSize(
                JZWorkStrategyConfig.BLAS_BATCH_AUTO, 16, 25.0f, 10, false));
    }

    @Test
    void coalescedTlasWaveDecisionRespectsThresholdsTimeoutIdleAndImmediateLocalEdits() {
        long t0 = 10_000L;
        // Balanced Wave (threshold=16, maxDelay=150ms): does not flush early at 5 chunks / 40ms while busy
        assertFalse(VulkanTLAS.shouldFlushStaticWave(
                5, false, t0, t0 + 40L, false, JZWorkStrategyConfig.TLAS_WAVE_BALANCED, 16, 150));

        // Flushes immediately on local player block edit regardless of wave mode!
        assertTrue(VulkanTLAS.shouldFlushStaticWave(
                1, true, t0, t0 + 1L, false, JZWorkStrategyConfig.TLAS_WAVE_BURST_END, 128, 750));

        // Flushes when chunk count threshold reached
        assertTrue(VulkanTLAS.shouldFlushStaticWave(
                16, false, t0, t0 + 20L, false, JZWorkStrategyConfig.TLAS_WAVE_BALANCED, 16, 150));

        // Flushes when max accumulation delay elapsed
        assertTrue(VulkanTLAS.shouldFlushStaticWave(
                3, false, t0, t0 + 160L, false, JZWorkStrategyConfig.TLAS_WAVE_BALANCED, 16, 150));

        // Flushes tail immediately when chunk pipeline goes idle
        assertTrue(VulkanTLAS.shouldFlushStaticWave(
                2, false, t0, t0 + 5L, true, JZWorkStrategyConfig.TLAS_WAVE_BURST_END, 128, 750));

        // Instant mode flushes even 1 chunk at 0ms
        assertTrue(VulkanTLAS.shouldFlushStaticWave(
                1, false, t0, t0, false, JZWorkStrategyConfig.TLAS_WAVE_INSTANT, 1, 0));
    }
}
