package net.chiretallyn.jing_zero.internal.server.tick;

import net.chiretallyn.jing_zero.server.tick.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Standalone concurrency &amp; determinism verification suite for JingZero's TBB Multithreaded Server Tick.
 */
public final class TbbServerTickTestSuite {

    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("[PASS] " + name);
        } else {
            failed++;
            System.err.println("[FAIL] " + name);
        }
    }

    static void main(String[] args) {
        test4ColorNonAdjacency();
        testDagDependenciesAndOrder();
        testDagCycleGuard();
        testDeferredMutationQueueScopeAndDrain();
        System.out.println("TbbServerTickTestSuite Summary: passed=" + passed + ", failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void test4ColorNonAdjacency() {
        boolean allValid = true;
        int checkedPairs = 0;
        for (int c = 0; c < 4; c++) {
            List<int[]> chunks = new ArrayList<>();
            for (int cx = -16; cx < 16; cx++) {
                for (int cz = -16; cz < 16; cz++) {
                    if (TbbServerTickCoordinator.computeRegionColor(cx, cz) == c) {
                        chunks.add(new int[]{cx, cz, cx >> 1, cz >> 1});
                    }
                }
            }
            for (int i = 0; i < chunks.size(); i++) {
                int[] a = chunks.get(i);
                for (int j = i + 1; j < chunks.size(); j++) {
                    int[] b = chunks.get(j);
                    if (a[2] == b[2] && a[3] == b[3]) {
                        continue; // Same 2x2 region (owned by same single worker)
                    }
                    checkedPairs++;
                    int distCheb = Math.max(Math.abs(a[0] - b[0]), Math.abs(a[1] - b[1]));
                    if (distCheb < 3) {
                        allValid = false;
                        break;
                    }
                }
                if (!allValid) break;
            }
        }
        check("4-Color Spatial Checkerboard guarantees >= 2-chunk halo (" + checkedPairs + " cross-region pairs)", allValid && checkedPairs > 0);
    }

    private static void testDagDependenciesAndOrder() {
        boolean allRoundsOk = true;
        for (int round = 0; round < 50; round++) {
            TbbServerTickDag dag = new TbbServerTickDag();
            AtomicInteger stepCounter = new AtomicInteger(0);
            int[] finishOrder = new int[6];

            TbbServerTickDag.Node rootA = dag.addNode("rootA", () -> finishOrder[0] = stepCounter.incrementAndGet());
            TbbServerTickDag.Node rootB = dag.addNode("rootB", () -> finishOrder[1] = stepCounter.incrementAndGet());
            TbbServerTickDag.Node midA = dag.addNode("midA", () -> finishOrder[2] = stepCounter.incrementAndGet());
            TbbServerTickDag.Node midB = dag.addNode("midB", () -> finishOrder[3] = stepCounter.incrementAndGet());
            TbbServerTickDag.Node join = dag.addNode("join", () -> finishOrder[4] = stepCounter.incrementAndGet());
            TbbServerTickDag.Node tail = dag.addNode("tail", () -> finishOrder[5] = stepCounter.incrementAndGet());

            dag.addDependency(rootA, midA);
            dag.addDependency(rootB, midB);
            dag.addDependency(midA, join);
            dag.addDependency(midB, join);
            dag.addDependency(join, tail);

            int ran = dag.executeAndAwait();
            boolean ok = (ran == 6)
                    && finishOrder[0] > 0 && finishOrder[1] > 0
                    && finishOrder[2] > finishOrder[0]
                    && finishOrder[3] > finishOrder[1]
                    && finishOrder[4] > finishOrder[2] && finishOrder[4] > finishOrder[3]
                    && finishOrder[5] > finishOrder[4];
            if (!ok) {
                allRoundsOk = false;
                break;
            }
        }
        check("TbbServerTickDag strict topological order across 50 diamond/chain rounds", allRoundsOk);
    }

    private static void testDagCycleGuard() {
        TbbServerTickDag dag = new TbbServerTickDag();
        TbbServerTickDag.Node a = dag.addNode("a", () -> {
        });
        TbbServerTickDag.Node b = dag.addNode("b", () -> {
        });
        dag.addDependency(a, b);
        dag.addDependency(b, a);
        boolean caught = false;
        try {
            dag.executeAndAwait();
        } catch (IllegalStateException expected) {
            caught = true;
        }
        check("TbbServerTickDag detects cycles cleanly without hanging", caught);
    }

    private static void testDeferredMutationQueueScopeAndDrain() {
        DeferredServerMutationQueue queue = new DeferredServerMutationQueue();
        AtomicInteger localApplied = new AtomicInteger(0);
        AtomicInteger deferredApplied = new AtomicInteger(0);
        AtomicBoolean regionCheckOk = new AtomicBoolean(true);

        List<Integer> regions = new ArrayList<>();
        for (int r = 0; r < 16; r++) regions.add(r);

        TbbServerTickDag.parallelForEach(regions, 1, r -> {
            int rx = r * 2;
            int rz = 0;
            DeferredServerMutationQueue.WorkerScope scope = queue.enterRegionScope("minecraft:overworld", 0, rx, rz);
            try {
                if (!DeferredServerMutationQueue.isOnParallelTickWorker()) {
                    regionCheckOk.set(false);
                }
                // Local chunk inside owned 2x2 region -> executes immediately
                queue.executeOrDefer("minecraft:overworld", rx * 2, rz * 2, localApplied::incrementAndGet);
                // Neighbor chunk outside owned 2x2 region -> deferred to Phase 3
                queue.executeOrDefer("minecraft:overworld", rx * 2 + 2, rz * 2, deferredApplied::incrementAndGet);
                // Cross-dimension write -> deferred to Phase 3
                queue.executeOrDefer("minecraft:the_nether", rx * 2, rz * 2, deferredApplied::incrementAndGet);
            } finally {
                queue.exitRegionScope(scope);
            }
        });

        boolean preDrain = (localApplied.get() == 16) && (deferredApplied.get() == 0) && (queue.getPendingCount() == 32);
        int drained = queue.drainOnServerThread();
        boolean postDrain = (drained == 32) && (deferredApplied.get() == 32) && (queue.getPendingCount() == 0);

        check("DeferredServerMutationQueue immediate local + deferred cross-region/dim isolation", regionCheckOk.get() && preDrain && postDrain);
    }
}
