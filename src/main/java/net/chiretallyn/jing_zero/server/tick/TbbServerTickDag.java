package net.chiretallyn.jing_zero.server.tick;

import net.chiretallyn.jing_zero.threading.TbbParallel;
import net.chiretallyn.jing_zero.threading.TbbTaskArena;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Lock-Free Dependency-Count Task DAG Scheduler backed by Intel oneTBB ({@link TbbThreadingBridge}).
 * <p>
 * Eliminates any dedicated "glue/coordinator thread": when a TBB worker completes a task node,
 * that worker atomically decrements each dependent node's {@code remainingDeps} counter and
 * immediately dispatches newly unblocked nodes onto the shared oneTBB work-stealing arena
 * (with inline tail-call continuation for the first ready dependent to minimize scheduling latency).
 */
public final class TbbServerTickDag {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-TbbTickDag");

    private final List<Node> nodes = new ArrayList<>(16);

    private static void runNodeChain(
            Node startNode,
            ExecutorService executor,
            CountDownLatch completion,
            AtomicReference<Throwable> firstFailure) {
        Node current = startNode;
        while (current != null) {
            try {
                current.task.run();
            } catch (Throwable t) {
                firstFailure.compareAndSet(null, t);
            } finally {
                completion.countDown();
            }

            // Lock-free atomic fan-out: finishing worker wakes dependent nodes directly (zero glue thread)
            Node inlineNext = null;
            List<Node> deps = current.dependents;
            int depCount = deps.size();
            for (int i = 0; i < depCount; i++) {
                Node dep = deps.get(i);
                if (dep.remainingDeps.decrementAndGet() == 0) {
                    if (inlineNext == null) {
                        inlineNext = dep;
                    } else {
                        final Node toSubmit = dep;
                        try {
                            executor.execute(() -> runNodeChain(toSubmit, executor, completion, firstFailure));
                        } catch (Throwable submitErr) {
                            LOGGER.warn("[TbbServerTickDag] Dependent submit failed, running inline: {}", submitErr.getMessage());
                            runNodeChain(toSubmit, executor, completion, firstFailure);
                        }
                    }
                }
            }
            current = inlineNext;
        }
    }

    private static void runTopologicalInline(List<Node> roots) {
        ArrayList<Node> ready = new ArrayList<>(roots);
        int cursor = 0;
        while (cursor < ready.size()) {
            Node current = ready.get(cursor++);
            current.task.run();
            for (Node dep : current.dependents) {
                if (dep.remainingDeps.decrementAndGet() == 0) {
                    ready.add(dep);
                }
            }
        }
    }

    /**
     * Dispatches an independent item list across the default oneTBB work-stealing arena
     * using {@link TbbParallel#parallelForBlocked} (isolated to prevent outer-arena starvation).
     */
    public static <T> void parallelForEach(List<T> items, int grainSize, Consumer<T> consumer) {
        if (items == null || items.isEmpty() || consumer == null) {
            return;
        }
        int size = items.size();
        int safeGrain = Math.max(1, grainSize);
        if (size <= safeGrain || !TbbThreadingBridge.isInitialized()) {
            for (int i = 0; i < size; i++) {
                consumer.accept(items.get(i));
            }
            return;
        }

        TbbTaskArena.isolate(() -> TbbParallel.parallelForBlocked(0, size, safeGrain, (start, end) -> {
            for (int i = (int) start; i < (int) end; i++) {
                consumer.accept(items.get(i));
            }
        }));
    }

    /**
     * Deadlock-free cooperative TBB parallel dispatch for Minecraft Server Thread workloads.
     * <p>
     * Distributes work slices onto the oneTBB compute arena while the calling Server Thread
     * executes slice 0 and then cooperatively pumps {@code cooperativePump} (e.g.,
     * {@code ServerChunkCache.pollTask()} and {@code MinecraftServer.pollTask()}) until all
     * worker slices finish. This guarantees that any worker invoking a main-thread-affine
     * Minecraft API (such as loading an unloaded neighbor chunk via {@code mainThreadProcessor.join()})
     * is serviced immediately and can NEVER deadlock the Server Thread.
     */
    public static <T> void parallelForEachCooperative(
            List<T> items,
            int grainSize,
            Consumer<T> consumer,
            BooleanSupplier cooperativePump) {
        if (items == null || items.isEmpty() || consumer == null) {
            return;
        }
        int size = items.size();
        int safeGrain = Math.max(1, grainSize);
        ExecutorService executor = (size > safeGrain && TbbThreadingBridge.isInitialized())
                ? resolveExecutor()
                : null;
        if (executor == null || size <= safeGrain) {
            runRangeIsolated(items, 0, size, consumer, null);
            return;
        }

        // Reserve at least two-thirds of COMPUTE_ARENA threads for Minecraft chunk-generation,
        // lighting, and client meshing so parallel server tick slices NEVER starve chunk loads!
        int computeConc = TbbTaskArena.COMPUTE_ARENA.getMaxConcurrency();
        if (computeConc <= 2) {
            runRangeIsolated(items, 0, size, consumer, null);
            return;
        }
        int maxBgWorkers = Math.max(1, Math.min(4, Math.max(1, computeConc / 3)));
        int maxSlices = Math.min(size, maxBgWorkers + 1); // +1 for slice 0 running inline on Server Thread
        int sliceCount = Math.min(maxSlices, (size + safeGrain - 1) / safeGrain);
        if (sliceCount <= 1) {
            runRangeIsolated(items, 0, size, consumer, null);
            return;
        }

        int baseChunk = size / sliceCount;
        int rem = size % sliceCount;
        final Thread serverThread = Thread.currentThread();
        final AtomicInteger remaining = new AtomicInteger(sliceCount - 1);
        final AtomicReference<Throwable> firstFailure = new AtomicReference<>(null);

        int cursor = baseChunk + (0 < rem ? 1 : 0);
        int slice0End = cursor;

        // Dispatch slices 1..sliceCount-1 onto the Intel oneTBB Compute Task Arena
        for (int s = 1; s < sliceCount; s++) {
            final int start = cursor;
            final int end = start + baseChunk + (s < rem ? 1 : 0);
            cursor = end;
            try {
                executor.execute(() -> {
                    try {
                        runRangeIsolated(items, start, end, consumer, firstFailure);
                    } finally {
                        if (remaining.decrementAndGet() == 0) {
                            LockSupport.unpark(serverThread);
                        }
                    }
                });
            } catch (Throwable submitErr) {
                LOGGER.warn("[TbbServerTickDag] Worker submit failed for [{}, {}), running inline: {}", start, end, submitErr.getMessage());
                try {
                    runRangeIsolated(items, start, end, consumer, firstFailure);
                } finally {
                    remaining.decrementAndGet();
                }
            }
        }

        // Execute slice 0 directly on the Server Thread (zero idle core, zero wakeup penalty)
        runRangeIsolated(items, 0, slice0End, consumer, firstFailure);

        // Cooperatively pump ChunkSource queues while TBB workers complete so edge-chunk .join() NEVER deadlocks
        long waitStartNanos = System.nanoTime();
        boolean loggedStallWarning = false;
        int idleParks = 0;
        while (remaining.get() > 0) {
            boolean didWork = false;
            if (cooperativePump != null) {
                try {
                    while (remaining.get() > 0 && cooperativePump.getAsBoolean()) {
                        didWork = true;
                    }
                } catch (Throwable pumpErr) {
                    LOGGER.debug("[TbbServerTickDag] Cooperative pump warning: {}", pumpErr.getMessage());
                }
            }
            if (didWork) {
                idleParks = 0;
            } else if (remaining.get() > 0) {
                if (!loggedStallWarning && (System.nanoTime() - waitStartNanos) > 10_000_000_000L) {
                    loggedStallWarning = true;
                    logWorkerStallDiagnostics(remaining.get(), sliceCount - 1);
                }
                long basePark = AdaptiveTickPriorityGovernor.getInstance().getCooperativeParkNanos();
                int shift = Math.min(2, idleParks >> 2);
                long parkNanos = Math.min(250_000L, Math.max(10_000L, basePark) << shift);
                idleParks++;
                LockSupport.parkNanos(parkNanos);
            }
        }

        Throwable err = firstFailure.get();
        if (err != null) {
            LOGGER.warn("[TbbServerTickDag] Recovered from parallel tick exception: {}", err.toString());
        }
    }

    private static <T> void runRangeIsolated(
            List<T> items,
            int start,
            int end,
            Consumer<T> consumer,
            AtomicReference<Throwable> firstFailure) {
        for (int i = start; i < end; i++) {
            try {
                consumer.accept(items.get(i));
            } catch (Throwable t) {
                if (firstFailure != null) {
                    firstFailure.compareAndSet(null, t);
                }
                LOGGER.debug("[TbbServerTickDag] Isolated item fault at index {}: {}", i, t.toString());
            }
        }
    }

    private static void logWorkerStallDiagnostics(int remainingWorkers, int totalWorkers) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("[TbbServerTickDag] Parallel tick barrier waited >10s (remaining=")
                .append(remainingWorkers).append('/').append(totalWorkers).append("). Active TBB workers:\n");
        for (java.util.Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
            Thread t = e.getKey();
            if (t.getName().contains("TbbWorker") || t.getName().contains("Server thread")) {
                sb.append("  ").append(t.getName()).append(" [").append(t.getState()).append("]\n");
                StackTraceElement[] st = e.getValue();
                for (int i = 0; i < Math.min(8, st.length); i++) {
                    sb.append("    at ").append(st[i]).append('\n');
                }
            }
        }
        LOGGER.error(sb.toString());
    }

    private static ExecutorService resolveExecutor() {
        try {
            if (!TbbThreadingBridge.isInitialized()) {
                TbbThreadingBridge.init();
            }
            return TbbThreadingBridge.getComputeExecutor();
        } catch (Throwable t) {
            LOGGER.debug("[TbbServerTickDag] Falling back to inline execution: {}", t.getMessage());
            return null;
        }
    }

    /**
     * Adds an executable node to this DAG.
     */
    public Node addNode(String name, Runnable task) {
        if (task == null) {
            throw new IllegalArgumentException("DAG node task must not be null");
        }
        Node node = new Node(name != null ? name : "unnamed", task);
        nodes.add(node);
        return node;
    }

    /**
     * Declares that {@code dependent} may only begin after {@code prerequisite} completes.
     */
    public void addDependency(Node prerequisite, Node dependent) {
        if (prerequisite == null || dependent == null || prerequisite == dependent) {
            throw new IllegalArgumentException("Invalid DAG dependency edge");
        }
        prerequisite.dependents.add(dependent);
        dependent.declaredDeps++;
    }

    public int nodeCount() {
        return nodes.size();
    }

    /**
     * Executes all DAG nodes across {@link TbbThreadingBridge#getComputeExecutor()} respecting
     * every declared dependency edge, and blocks the calling server thread until all nodes finish.
     *
     * @return number of nodes executed
     */
    public int executeAndAwait() {
        int total = nodes.size();
        if (total == 0) {
            return 0;
        }

        List<Node> roots = new ArrayList<>(total);
        for (Node n : nodes) {
            n.remainingDeps.set(n.declaredDeps);
            if (n.declaredDeps == 0) {
                roots.add(n);
            }
        }
        if (roots.isEmpty()) {
            throw new IllegalStateException("[TbbServerTickDag] Cycle detected: DAG has " + total + " nodes with 0 roots");
        }

        // Single-node fast path: run inline with zero dispatch overhead
        if (total == 1) {
            roots.get(0).task.run();
            return 1;
        }

        ExecutorService executor = resolveExecutor();
        CountDownLatch completion = new CountDownLatch(total);
        AtomicReference<Throwable> firstFailure = new AtomicReference<>(null);

        if (executor == null) {
            // Safe deterministic single-thread topological fallback if TBB is unavailable
            runTopologicalInline(roots);
            return total;
        }

        // Submit all root nodes except one; run the first root inline on the caller to save 1 wakeup
        for (int i = 1; i < roots.size(); i++) {
            final Node root = roots.get(i);
            try {
                executor.execute(() -> runNodeChain(root, executor, completion, firstFailure));
            } catch (Throwable submitErr) {
                LOGGER.warn("[TbbServerTickDag] Root submit failed, running inline: {}", submitErr.getMessage());
                runNodeChain(root, executor, completion, firstFailure);
            }
        }
        runNodeChain(roots.get(0), executor, completion, firstFailure);

        boolean interrupted = false;
        while (true) {
            try {
                completion.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }

        Throwable err = firstFailure.get();
        if (err != null) {
            LOGGER.error("[TbbServerTickDag] Task failure during parallel tick DAG execution", err);
            if (err instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException("[TbbServerTickDag] Parallel tick DAG failed", err);
        }
        return total;
    }

    /**
     * A single executable unit in the tick DAG.
     */
    public static final class Node {
        private final String name;
        private final Runnable task;
        private final List<Node> dependents = new ArrayList<>(4);
        private final AtomicInteger remainingDeps = new AtomicInteger(0);
        private int declaredDeps = 0;

        private Node(String name, Runnable task) {
            this.name = name;
            this.task = task;
        }

        public String name() {
            return name;
        }
    }
}
