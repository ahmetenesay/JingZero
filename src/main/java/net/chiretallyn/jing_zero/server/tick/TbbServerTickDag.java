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
                        executor.execute(() -> runNodeChain(toSubmit, executor, completion, firstFailure));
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
            executor.execute(() -> runNodeChain(root, executor, completion, firstFailure));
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
