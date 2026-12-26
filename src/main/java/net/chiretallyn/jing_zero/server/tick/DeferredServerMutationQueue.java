package net.chiretallyn.jing_zero.server.tick;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Deterministic Cross-Region Deferred Mutation Queue for Multithreaded Server Ticks.
 * <p>
 * During 4-color spatial checkerboard parallel execution, every worker thread owns a disjoint
 * {@code 2x2} chunk region {@code (regionX = cx >> 1, regionZ = cz >> 1)} separated by at least
 * a 2-chunk halo from every other concurrently executing region.
 * <ul>
 *   <li>Writes targeting the worker's own region execute immediately with zero locking.</li>
 *   <li>Cross-region, cross-dimension, inventory, portal, or global-state mutations are captured
 *       into lock-free thread-local batches and drained deterministically on the Server Thread
 *       in Phase 3 (preventing {@code ConcurrentModificationException}, item dupes, and redstone races).</li>
 * </ul>
 */
public final class DeferredServerMutationQueue {

    public static final int MAX_DRAIN_PASSES = 32;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-DeferredMutations");
    private static final ThreadLocal<WorkerScope> WORKER_SCOPE = ThreadLocal.withInitial(WorkerScope::new);
    private final ConcurrentLinkedQueue<Runnable> globalQueue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger pendingCount = new AtomicInteger(0);
    private final AtomicLong totalDrained = new AtomicLong(0L);
    private final AtomicLong cascadeLimitWarnings = new AtomicLong(0L);

    /**
     * Returns {@code true} if the calling thread is currently running inside a parallel tick worker.
     */
    public static boolean isOnParallelTickWorker() {
        return WORKER_SCOPE.get().active;
    }

    /**
     * Returns {@code true} if the calling thread owns the {@code 2x2} region containing
     * {@code (chunkX, chunkZ)} in {@code dimensionId} (or is the main server thread).
     */
    public static boolean isRegionOwned(String dimensionId, int chunkX, int chunkZ) {
        WorkerScope scope = WORKER_SCOPE.get();
        if (!scope.active) {
            return true;
        }
        return (chunkX >> 1) == scope.regionX
                && (chunkZ >> 1) == scope.regionZ
                && scope.dimensionId.equals(dimensionId);
    }

    /**
     * Enters a parallel worker scope owning a single disjoint {@code 2x2} chunk region.
     */
    public WorkerScope enterRegionScope(String dimensionId, int regionColor, int regionX, int regionZ) {
        WorkerScope scope = WORKER_SCOPE.get();
        scope.active = true;
        scope.dimensionId = dimensionId != null ? dimensionId : "";
        scope.regionColor = regionColor;
        scope.regionX = regionX;
        scope.regionZ = regionZ;
        scope.localBatch.clear();
        return scope;
    }

    /**
     * Exits the active parallel worker scope and publishes any deferred mutations atomically
     * into the global commit queue for Phase 3.
     */
    public void exitRegionScope(WorkerScope scope) {
        if (scope == null) return;
        try {
            int n = scope.localBatch.size();
            if (n > 0) {
                // Increment BEFORE enqueueing so concurrent drain/poll can never observe negative drift
                pendingCount.addAndGet(n);
                for (int i = 0; i < n; i++) {
                    globalQueue.add(scope.localBatch.get(i));
                }
                scope.localBatch.clear();
            }
        } finally {
            scope.active = false;
            scope.regionColor = -1;
            scope.regionX = Integer.MIN_VALUE;
            scope.regionZ = Integer.MIN_VALUE;
            scope.dimensionId = "";
        }
    }

    /**
     * Executes {@code mutation} immediately if the caller is on the main server thread or owns
     * the target {@code 2x2} chunk region; otherwise defers it to Phase 3 deterministic commit.
     */
    public void executeOrDefer(String dimensionId, int targetChunkX, int targetChunkZ, Runnable mutation) {
        if (mutation == null) return;
        WorkerScope scope = WORKER_SCOPE.get();
        if (!scope.active) {
            mutation.run();
            return;
        }
        if ((targetChunkX >> 1) == scope.regionX
                && (targetChunkZ >> 1) == scope.regionZ
                && scope.dimensionId.equals(dimensionId)) {
            mutation.run();
        } else {
            scope.localBatch.add(mutation);
        }
    }

    /**
     * Unconditionally defers a mutation to the Phase 3 Server Thread commit barrier.
     */
    public void defer(Runnable mutation) {
        if (mutation == null) return;
        WorkerScope scope = WORKER_SCOPE.get();
        if (scope.active) {
            scope.localBatch.add(mutation);
        } else {
            pendingCount.incrementAndGet();
            globalQueue.add(mutation);
        }
    }

    /**
     * Drains all deferred mutations deterministically on the Server Thread.
     * <p>
     * Uses up to {@link #MAX_DRAIN_PASSES} (32) cascade passes so deep tick-accurate Redstone/observer
     * contraptions complete within the same tick without slipping to the next tick, while atomic
     * per-poll decrements eliminate {@code pendingCount} drift under concurrent publishing.
     *
     * @return number of mutations applied during this drain call
     */
    public int drainOnServerThread() {
        if (pendingCount.get() <= 0 && globalQueue.isEmpty()) {
            return 0;
        }
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long profT0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TBB_TICK, "DeferredServerMutationQueue::drain");
        int executed = 0;
        try {
            for (int pass = 0; pass < MAX_DRAIN_PASSES; pass++) {
                List<Runnable> batch = null;
                Runnable next;
                while ((next = globalQueue.poll()) != null) {
                    pendingCount.decrementAndGet();
                    if (batch == null) {
                        batch = new ArrayList<>(32);
                    }
                    batch.add(next);
                }
                if (batch == null || batch.isEmpty()) {
                    break;
                }
                for (int i = 0; i < batch.size(); i++) {
                    try {
                        batch.get(i).run();
                        executed++;
                    } catch (Throwable t) {
                        LOGGER.error("[DeferredServerMutationQueue] Error applying deferred server tick mutation", t);
                    }
                }
            }
            if (!globalQueue.isEmpty()) {
                long warnNum = cascadeLimitWarnings.incrementAndGet();
                LOGGER.warn("[DeferredServerMutationQueue] Deferred mutation cascade exceeded {} passes (remaining≈{}, warning #{}). Remaining work deferred to next tick.",
                        MAX_DRAIN_PASSES, Math.max(1, pendingCount.get()), warnNum);
            }
            if (executed > 0) {
                totalDrained.addAndGet(executed);
            }
            return executed;
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TBB_TICK, profT0, "DeferredServerMutationQueue::drain");
        }
    }

    public int getPendingCount() {
        return Math.max(0, pendingCount.get());
    }

    public long getTotalDrained() {
        return totalDrained.get();
    }

    public long getCascadeLimitWarnings() {
        return cascadeLimitWarnings.get();
    }

    /**
     * Per-worker region ownership state active only while executing a parallel tick slice.
     */
    public static final class WorkerScope {
        public final ArrayList<Runnable> localBatch = new ArrayList<>(32);
        public boolean active = false;
        public String dimensionId = "";
        public int regionColor = -1;
        public int regionX = Integer.MIN_VALUE;
        public int regionZ = Integer.MIN_VALUE;
    }
}
