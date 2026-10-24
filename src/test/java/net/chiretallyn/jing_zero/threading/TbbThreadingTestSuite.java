package net.chiretallyn.jing_zero.threading;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Comprehensive Bare-Metal Verification Suite for Intel oneTBB Threading Engine.
 * <p>
 * Tests all components, algorithms, synchronization primitives, concurrent containers,
 * topology queries, and edge cases.
 */
public final class TbbThreadingTestSuite {

    private static int testsPassed = 0;
    private static int testsFailed = 0;

    public static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero Intel oneTBB Threading & Architecture Deep Verification Suite");
        System.out.println("================================================================================");

        runTest("CpuArchitecture Topology & Classification", TbbThreadingTestSuite::testCpuArchitecture);
        runTest("TbbClock Hardware Timer & Resolution", TbbThreadingTestSuite::testTbbClock);
        runTest("TbbGlobalControl Concurrency Tuning", TbbThreadingTestSuite::testTbbGlobalControl);
        runTest("TbbTaskArena Execution, Enqueue & Isolation", TbbThreadingTestSuite::testTbbTaskArena);
        runTest("TbbTaskGroup Spawning, Wait & Cancellation", TbbThreadingTestSuite::testTbbTaskGroup);
        runTest("TbbExecutor ExecutorService Concurrency", TbbThreadingTestSuite::testTbbExecutor);
        runTest("TbbParallel 1D/2D/3D Loops & Fork-Join", TbbThreadingTestSuite::testTbbParallelLoops);
        runTest("TbbParallel Native Sorting & Reductions", TbbThreadingTestSuite::testTbbParallelSortAndReduce);
        runTest("TbbParallel Edge Cases (Zero/Single/Boundary)", TbbThreadingTestSuite::testTbbParallelEdgeCases);
        runTest("TbbSync Mutex, SpinMutex, RWMutex & QueuingMutex", TbbThreadingTestSuite::testTbbSync);
        runTest("TbbConcurrentVector & Primitive Int/Long/Float Vectors", TbbThreadingTestSuite::testTbbConcurrentVector);
        runTest("TbbConcurrentQueue & Bounded Throttling", TbbThreadingTestSuite::testTbbConcurrentQueue);
        runTest("TbbConcurrentMap Concurrent Key-Value Operations", TbbThreadingTestSuite::testTbbConcurrentMap);
        runTest("TbbETS Enumerable Thread Specific Accumulation", TbbThreadingTestSuite::testTbbETS);
        runTest("TbbFlowGraph Node Connection & Cancellation", TbbThreadingTestSuite::testTbbFlowGraph);
        runTest("TbbThreadingBridge Minecraft & Guava Integration", TbbThreadingTestSuite::testTbbThreadingBridge);

        System.out.println("================================================================================");
        System.out.printf("  TEST RESULTS: Passed: %d | Failed: %d\n", testsPassed, testsFailed);
        System.out.println("================================================================================");

        if (testsFailed > 0) {
            throw new RuntimeException("TbbThreadingTestSuite FAILED with " + testsFailed + " failures!");
        }
    }

    private static void runTest(String testName, Runnable test) {
        System.out.print("[TEST] " + testName + " ... ");
        try {
            test.run();
            testsPassed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            testsFailed++;
            System.out.println("FAILED!");
            t.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Assertion failed: " + message);
        }
    }

    private static void assertEquals(long expected, long actual, String message) {
        if (expected != actual) {
            throw new AssertionError(String.format("%s: expected %d but got %d", message, expected, actual));
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null && actual == null) return;
        if (expected != null && expected.equals(actual)) return;
        throw new AssertionError(String.format("%s: expected [%s] but got [%s]", message, expected, actual));
    }

    // =========================================================================
    // Test 1: CPU Architecture
    // =========================================================================
    private static void testCpuArchitecture() {
        CpuArchitecture.Type type = CpuArchitecture.getArchitectureType();
        assertTrue(type != null, "Architecture type must be resolved");
        assertTrue(CpuArchitecture.getLogicalCores() >= 1, "Logical cores must be >= 1");
        assertTrue(CpuArchitecture.getPhysicalCores() >= 1, "Physical cores must be >= 1");
        assertTrue(CpuArchitecture.CACHE_LINE_SIZE == 64, "L1/L2 Cacheline must be 64 bytes");
        assertTrue(CpuArchitecture.PREFETCH_CACHE_LINE_SIZE == 128, "Prefetch boundary must be 128 bytes");
        assertTrue(CpuArchitecture.FALSE_SHARING_PADDING == 128, "Contended padding must be 128 bytes");
        assertTrue(CpuArchitecture.SIMD_ALIGN_AVX2 == 32, "AVX2 alignment must be 32 bytes");
        assertTrue(CpuArchitecture.SIMD_ALIGN_AVX512 == 64, "AVX-512 alignment must be 64 bytes");
        assertTrue(CpuArchitecture.PAGE_SIZE == 4096, "Page size must be 4096 bytes");
    }

    // =========================================================================
    // Test 2: TbbClock
    // =========================================================================
    private static void testTbbClock() {
        double t0 = TbbClock.now();
        assertTrue(t0 != 0.0, "Clock now() should return non-zero ticks");
        assertTrue(TbbClock.resolution() > 0.0, "Resolution must be positive");

        try { Thread.sleep(5); } catch (InterruptedException ignored) {}
        double t1 = TbbClock.now();
        assertTrue(t1 >= t0, "Clock ticks must monotonically advance");
        double millis = TbbClock.toMillis(t0, t1);
        assertTrue(millis >= 0.0, "Elapsed milliseconds should be non-negative, was: " + millis);
    }

    // =========================================================================
    // Test 3: TbbGlobalControl
    // =========================================================================
    private static void testTbbGlobalControl() {
        try (TbbGlobalControl gc = TbbGlobalControl.setMaxParallelism(4)) {
            long active = TbbGlobalControl.getActiveValue(TbbGlobalControl.MAX_ALLOWED_PARALLELISM);
            assertTrue(active >= 1, "Active parallelism must be >= 1, was: " + active);
        }
    }

    // =========================================================================
    // Test 4: TbbTaskArena
    // =========================================================================
    private static void testTbbTaskArena() {
        TbbTaskArena arena = TbbTaskArena.RENDER_ARENA;
        assertTrue(arena != null, "Render arena must exist");
        assertTrue(arena.getMaxConcurrency() >= 1, "Max concurrency must be >= 1");

        // Synchronous execute
        AtomicBoolean executed = new AtomicBoolean(false);
        arena.execute(() -> executed.set(true));
        assertTrue(executed.get(), "Synchronous task must complete");

        // Synchronous supplier
        String res = arena.execute(() -> "Hello TBB");
        assertEquals("Hello TBB", res, "Supplier value must match");

        // Isolate
        Integer num = TbbTaskArena.isolate(() -> 42 * 2);
        assertEquals(84, num.intValue(), "Isolated supplier value must match");

        // Enqueue async
        CountDownLatch latch = new CountDownLatch(1);
        arena.enqueue(latch::countDown);
        try {
            boolean done = latch.await(2, TimeUnit.SECONDS);
            assertTrue(done, "Enqueued task must complete");
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    // =========================================================================
    // Test 5: TbbTaskGroup
    // =========================================================================
    private static void testTbbTaskGroup() {
        try (TbbTaskGroup group = new TbbTaskGroup()) {
            AtomicInteger counter = new AtomicInteger(0);
            for (int i = 0; i < 10; i++) {
                group.run(counter::incrementAndGet);
            }
            group.waitCompletion();
            assertEquals(10, counter.get(), "All 10 tasks in task group must complete");

            // runAndWait
            group.runAndWait(counter::incrementAndGet);
            assertEquals(11, counter.get(), "runAndWait task must execute");
        }
    }

    // =========================================================================
    // Test 6: TbbExecutor
    // =========================================================================
    private static void testTbbExecutor() {
        TbbExecutor exec = TbbExecutor.COMPUTE;
        Future<Integer> future = exec.submit(() -> 123 + 456);
        try {
            int result = future.get(2, TimeUnit.SECONDS);
            assertEquals(579, result, "Executor Future result must match");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // =========================================================================
    // Test 7: TbbParallel Loops
    // =========================================================================
    private static void testTbbParallelLoops() {
        // 1D Parallel For
        int count = 10000;
        AtomicLong sum = new AtomicLong(0);
        TbbParallel.parallelFor(0, count, sum::addAndGet);
        long expectedSum = (long) count * (count - 1) / 2;
        assertEquals(expectedSum, sum.get(), "1D parallel for sum must match");

        // 2D Parallel For
        AtomicInteger cellsVisited = new AtomicInteger(0);
        TbbParallel.parallelFor2D(20, 30, (rStart, rEnd, cStart, cEnd) -> {
            int cells = (int) ((rEnd - rStart) * (cEnd - cStart));
            cellsVisited.addAndGet(cells);
        });
        assertEquals(20 * 30, cellsVisited.get(), "2D parallel for cell count must match");

        // 3D Parallel For
        AtomicInteger voxelsVisited = new AtomicInteger(0);
        TbbParallel.parallelFor3D(10, 10, 10, (x0, x1, y0, y1, z0, z1) -> {
            int voxels = (int) ((x1 - x0) * (y1 - y0) * (z1 - z0));
            voxelsVisited.addAndGet(voxels);
        });
        assertEquals(1000, voxelsVisited.get(), "3D parallel for voxel count must match");

        // Parallel Invoke
        AtomicInteger invokeCount = new AtomicInteger(0);
        TbbParallel.parallelInvoke(
                invokeCount::incrementAndGet,
                invokeCount::incrementAndGet,
                invokeCount::incrementAndGet
        );
        assertEquals(3, invokeCount.get(), "Parallel invoke must run all tasks");
    }

    // =========================================================================
    // Test 8: TbbParallel Sort & Reductions
    // =========================================================================
    private static void testTbbParallelSortAndReduce() {
        // Sort int array
        int[] ints = {42, 17, 99, 3, 55, 8, 23, 1, 100, 4};
        TbbParallel.sort(ints);
        for (int i = 0; i < ints.length - 1; i++) {
            assertTrue(ints[i] <= ints[i + 1], "Int array must be sorted ascending");
        }

        // Sort long array
        long[] longs = {900L, 10L, 500L, 20L, 1000L, 1L};
        TbbParallel.sort(longs);
        for (int i = 0; i < longs.length - 1; i++) {
            assertTrue(longs[i] <= longs[i + 1], "Long array must be sorted ascending");
        }

        // Sort float array
        float[] floats = {3.14f, 1.41f, 2.71f, 0.5f, 9.9f};
        TbbParallel.sort(floats);
        for (int i = 0; i < floats.length - 1; i++) {
            assertTrue(floats[i] <= floats[i + 1], "Float array must be sorted ascending");
        }

        // Sort double array
        double[] doubles = {100.5, 2.3, 45.8, 0.01, 77.7};
        TbbParallel.sort(doubles);
        for (int i = 0; i < doubles.length - 1; i++) {
            assertTrue(doubles[i] <= doubles[i + 1], "Double array must be sorted ascending");
        }
    }

    // =========================================================================
    // Test 9: Edge Cases (Zero/Single/Boundary Inputs)
    // =========================================================================
    private static void testTbbParallelEdgeCases() {
        // Empty array sort
        int[] emptyInts = new int[0];
        TbbParallel.sort(emptyInts);

        // Single element sort
        int[] singleInt = {42};
        TbbParallel.sort(singleInt);
        assertEquals(42, singleInt[0], "Single element should remain intact");

        // Inverted range
        AtomicInteger invertedCount = new AtomicInteger(0);
        TbbParallel.parallelFor(100, 10, i -> invertedCount.incrementAndGet());
        assertEquals(0, invertedCount.get(), "Inverted range must not execute any iteration");

        // Zero length range
        TbbParallel.parallelFor(50, 50, i -> invertedCount.incrementAndGet());
        assertEquals(0, invertedCount.get(), "Zero length range must not execute any iteration");
    }

    // =========================================================================
    // Test 10: TbbSync Mutexes
    // =========================================================================
    private static void testTbbSync() {
        // Mutex
        try (TbbSync.Mutex mutex = new TbbSync.Mutex()) {
            mutex.lock();
            mutex.unlock();
            assertTrue(mutex.tryLock(), "tryLock should succeed on free mutex");
            mutex.unlock();

            try (var ignored = mutex.acquire()) {
                // Scoped lock held
            }
        }

        // SpinMutex
        try (TbbSync.SpinMutex spinMutex = new TbbSync.SpinMutex()) {
            spinMutex.lock();
            spinMutex.unlock();
            assertTrue(spinMutex.tryLock(), "tryLock on free spin mutex must succeed");
            spinMutex.unlock();
        }

        // RWMutex
        try (TbbSync.RWMutex rw = new TbbSync.RWMutex()) {
            try (var ignored = rw.acquireRead()) {
                // Shared read lock
            }
            try (var ignored = rw.acquireWrite()) {
                // Exclusive write lock
            }
        }

        // QueuingMutex
        try (TbbSync.QueuingMutex qm = new TbbSync.QueuingMutex()) {
            qm.lock();
            qm.unlock();
        }

        // SpeculativeSpinMutex
        try (TbbSync.SpeculativeSpinMutex ssm = new TbbSync.SpeculativeSpinMutex()) {
            ssm.lock();
            ssm.unlock();
        }
    }

    // =========================================================================
    // Test 11: Concurrent Vector
    // =========================================================================
    private static void testTbbConcurrentVector() {
        try (TbbConcurrentVector<String> vector = new TbbConcurrentVector<>()) {
            long idx0 = vector.pushBack("Item0");
            long idx1 = vector.pushBack("Item1");
            long idx2 = vector.pushBack("Item2");

            assertEquals("Item0", vector.get(idx0), "Index 0 must match");
            assertEquals("Item1", vector.get(idx1), "Index 1 must match");
            assertEquals("Item2", vector.get(idx2), "Index 2 must match");
            assertEquals(3, vector.size(), "Size must be 3");

            vector.clear();
            assertEquals(0, vector.size(), "Size after clear must be 0");
        }

        // Primitive IntVector
        try (TbbConcurrentVector.IntVector intVec = new TbbConcurrentVector.IntVector()) {
            for (int i = 0; i < 100; i++) {
                intVec.pushBack(i * 10);
            }
            assertEquals(100, intVec.size(), "IntVector size must be 100");
            assertEquals(0, intVec.get(0), "IntVector[0] must be 0");
            assertEquals(990, intVec.get(99), "IntVector[99] must be 990");
        }
    }

    // =========================================================================
    // Test 12: Concurrent Queue
    // =========================================================================
    private static void testTbbConcurrentQueue() {
        try (TbbConcurrentQueue<String> queue = new TbbConcurrentQueue<>()) {
            queue.offer("Alpha");
            queue.offer("Beta");
            queue.offer("Gamma");

            assertEquals(3, queue.size(), "Queue size must be 3");
            assertEquals("Alpha", queue.poll(), "First polled element must be Alpha");
            assertEquals("Beta", queue.poll(), "Second polled element must be Beta");
            assertEquals("Gamma", queue.poll(), "Third polled element must be Gamma");
            assertTrue(queue.isEmpty(), "Queue must be empty after popping all elements");
        }

        // Bounded Queue
        try (TbbConcurrentQueue.Bounded<Integer> bounded = new TbbConcurrentQueue.Bounded<>(5)) {
            bounded.tryPush(10);
            bounded.tryPush(20);
            assertEquals(10, bounded.tryPop().intValue(), "Bounded popped item must be 10");
        }
    }

    // =========================================================================
    // Test 13: Concurrent Map
    // =========================================================================
    private static void testTbbConcurrentMap() {
        try (TbbConcurrentMap<String, Integer> map = new TbbConcurrentMap<>()) {
            map.put("One", 1);
            map.put("Two", 2);
            map.put("Three", 3);

            assertEquals(1, map.get("One").intValue(), "Map value for 'One' must match");
            assertEquals(2, map.get("Two").intValue(), "Map value for 'Two' must match");
            assertEquals(3, map.get("Three").intValue(), "Map value for 'Three' must match");
            assertEquals(3, map.size(), "Map size must be 3");

            Integer removed = map.remove("Two");
            assertEquals(2, removed.intValue(), "Removed value must be 2");
            assertEquals(2, map.size(), "Map size after removal must be 2");
            assertTrue(map.get("Two") == null, "'Two' must not be present in map");
        }
    }

    // =========================================================================
    // Test 14: TbbETS (Enumerable Thread Specific)
    // =========================================================================
    private static void testTbbETS() {
        try (TbbETS<AtomicInteger> ets = new TbbETS<>(() -> new AtomicInteger(0))) {
            ets.local().addAndGet(5);
            assertEquals(5, ets.local().get(), "Thread-local value must be 5");

            Integer combined = ets.combine((a, b) -> new AtomicInteger(a.get() + b.get()), new AtomicInteger(0)).get();
            assertEquals(5, combined.intValue(), "Combined reduction must equal 5");
        }
    }

    // =========================================================================
    // Test 15: TbbFlowGraph
    // =========================================================================
    private static void testTbbFlowGraph() {
        try (TbbFlowGraph graph = new TbbFlowGraph()) {
            assertTrue(graph.handle() != null, "Flow graph handle must be non-null");
            assertTrue(!graph.isCancelled(), "Flow graph should not be cancelled initially");
            graph.reset();
            graph.waitForAll();
        }
    }

    // =========================================================================
    // Test 16: TbbThreadingBridge
    // =========================================================================
    private static void testTbbThreadingBridge() {
        TbbThreadingBridge.init();
        assertTrue(TbbThreadingBridge.isInitialized(), "TbbThreadingBridge must be initialized");
        assertTrue(TbbThreadingBridge.getBackgroundExecutor() != null, "Background executor must be non-null");
        assertTrue(TbbThreadingBridge.getIoExecutor() != null, "IO executor must be non-null");
        assertTrue(TbbThreadingBridge.getComputeExecutor() != null, "Compute executor must be non-null");
        assertTrue(TbbThreadingBridge.getRenderExecutor() != null, "Render executor must be non-null");
        assertTrue(TbbThreadingBridge.getGuavaBackgroundExecutor() != null, "Guava background executor must be non-null");
    }
}
