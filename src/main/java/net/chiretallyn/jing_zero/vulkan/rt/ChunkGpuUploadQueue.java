package net.chiretallyn.jing_zero.vulkan.rt;

import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Time-budgeted deferred GPU chunk meshlet + BLAS upload queue.
 * <p>
 * Minecraft's {@code ChunkRenderDispatcher} can call {@code VertexBuffer.upload()} 100+ times in a single frame
 * during world load or rapid movement. Running {@code buildCachedChunkMeshlets} and {@code VulkanBLAS.buildFromHostMesh}
 * synchronously inside {@code upload()} caused 200ms+ Render-Thread frame spikes (0-2 FPS).
 * Enqueuing uploads here and draining within a strict per-frame nanosecond budget keeps frame pacing smooth.
 */
public final class ChunkGpuUploadQueue {

    private static final ConcurrentLinkedQueue<PendingUpload> QUEUE = new ConcurrentLinkedQueue<>();

    private ChunkGpuUploadQueue() {
    }

    public static void enqueue(JingZeroVertexBufferAccess target, int generation) {
        if (target != null) {
            QUEUE.offer(new PendingUpload(target, generation));
        }
    }

    public static void clear() {
        QUEUE.clear();
    }

    /**
     * Drains pending chunk meshlet/BLAS GPU builds until either the queue empties or the per-frame
     * time budget is reached (always completing at least 1 valid upload so progress never stalls).
     */
    public static int drainWithBudget(long budgetNanos, int maxUploadsPerFrame) {
        if (QUEUE.isEmpty()) {
            return 0;
        }
        long startNs = System.nanoTime();
        int processed = 0;
        int cap = Math.max(1, maxUploadsPerFrame);
        while (processed < cap) {
            PendingUpload item = QUEUE.poll();
            if (item == null) {
                break;
            }
            if (item.target().jingZero$processDeferredGpuBuild(item.generation())) {
                processed++;
                if ((System.nanoTime() - startNs) >= budgetNanos) {
                    break;
                }
            }
        }
        return processed;
    }

    public static int getPendingCount() {
        return QUEUE.size();
    }

    private record PendingUpload(JingZeroVertexBufferAccess target, int generation) {
    }
}
