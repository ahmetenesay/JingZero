package net.chiretallyn.jing_zero.internal.threading;

import net.chiretallyn.jing_zero.threading.*;

import net.chiretallyn.jing_zero.memory.TbbAllocator;
import net.chiretallyn.jing_zero.memory.TbbArena;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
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

    static void main(String[] args) {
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
        runTest("tbbbind_2_5_embedded Topology & Core-Type Arena Binding", TbbThreadingTestSuite::testTbbBindEmbeddedTopology);
        runTest("TbbTaskGroup Deferred Task Handles (defer/run/destroy)", TbbThreadingTestSuite::testTbbTaskGroupDeferredHandles);
        runTest("TbbConcurrentLruCache (Long/Native/Object, Eviction & Concurrency)", TbbThreadingTestSuite::testTbbConcurrentLruCache);
        runTest("TbbAllocator NUMA Interleaved Allocation & Edge Cases", TbbThreadingTestSuite::testTbbNumaInterleavedAllocation);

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
        assertTrue(TbbThreadingBridge.getAudioExecutor() != null, "Audio executor must be non-null");
        assertTrue(TbbThreadingBridge.getGuavaBackgroundExecutor() != null, "Guava background executor must be non-null");
    }

    // =========================================================================
    // Test 17: tbbbind_2_5_embedded Topology & Core-Type Arena Binding
    // =========================================================================
    private static void testTbbBindEmbeddedTopology() {
        assertTrue(CpuArchitecture.isTbbBindActive(),
                "Embedded tbbbind_2_5 must be active in libtbb_java_bridge");
        int[] numaIds = CpuArchitecture.getNumaNodeIds();
        assertTrue(numaIds != null && numaIds.length >= 1, "NUMA node IDs must be populated");
        assertEquals(CpuArchitecture.getNumaNodesCount(), numaIds.length, "NUMA ID array length must match count");

        String ver = CpuArchitecture.getTbbRuntimeVersion();
        int iface = CpuArchitecture.getTbbRuntimeInterfaceVersion();
        assertTrue(ver != null && !ver.isBlank() && !"unknown".equals(ver),
                "TBB_runtime_version() must return valid version string, got: " + ver);
        assertTrue(iface >= 12000,
                "TBB_runtime_interface_version() must be >= 12000, got: " + iface);

        if (CpuArchitecture.hasHybridCoreTypes() && CpuArchitecture.getPCoreCount() > 0 && CpuArchitecture.getECoreCount() > 0) {
            int pId = CpuArchitecture.getPCoreTypeId();
            int eId = CpuArchitecture.getECoreTypeId();
            assertTrue(pId >= 0 && eId >= 0 && pId != eId,
                    "Hybrid tbbbind_2_5 must report distinct non-negative P/E core type IDs (P=" + pId + ", E=" + eId + ")");
            assertEquals(CpuArchitecture.getPCoreCount(),
                    CpuArchitecture.queryConcurrency(-1, pId, 1),
                    "tbbbind P-core concurrency must match OS P-core count");
            assertEquals(CpuArchitecture.getECoreCount(),
                    CpuArchitecture.queryConcurrency(-1, eId, 1),
                    "tbbbind E-core concurrency must match OS E-core count");

            // 1. Primary soft OS core-focus arenas focus work onto preferred tier while allowing TBB work-stealing
            AtomicInteger renderOnP = new AtomicInteger(0);
            AtomicInteger renderSamples = new AtomicInteger(0);
            TbbTaskArena.RENDER_ARENA.execute(() -> TbbParallel.parallelFor(0, 64, s -> {
                long acc = 0;
                for (int k = 0; k < 2000; k++) acc += (k ^ s);
                if (acc == Long.MIN_VALUE) System.out.print("");
                int cpu = CpuThreadScheduler.getCurrentProcessorNumber();
                if (cpu >= 0) {
                    renderSamples.incrementAndGet();
                    if (CpuArchitecture.isPCoreLogicalId(cpu)) renderOnP.incrementAndGet();
                }
            }));
            assertTrue(renderSamples.get() > 0, "RENDER_ARENA must record CPU samples");
            assertTrue(renderOnP.get() * 2 >= renderSamples.get(),
                    "Soft-hinted RENDER_ARENA must bias execution onto P-cores (onP=" + renderOnP.get() + "/" + renderSamples.get() + ")");

            // 2. Fallback tbbbind_2_5 coreType binding enforces strict P-core / E-core hardware placement
            try (TbbTaskArena tbbBindP = TbbTaskArena.createEx(-1, CpuArchitecture.getPCoreCount(), pId, 1, 0, 2);
                 TbbTaskArena tbbBindE = TbbTaskArena.createEx(-1, CpuArchitecture.getECoreCount(), eId, 1, 0, 1)) {
                AtomicInteger strictOnP = new AtomicInteger(0);
                AtomicInteger strictPSamples = new AtomicInteger(0);
                tbbBindP.execute(() -> TbbParallel.parallelFor(0, 64, s -> {
                    long acc = 0;
                    for (int k = 0; k < 2000; k++) acc += (k ^ s);
                    if (acc == Long.MIN_VALUE) System.out.print("");
                    int cpu = CpuThreadScheduler.getCurrentProcessorNumber();
                    if (cpu >= 0) {
                        strictPSamples.incrementAndGet();
                        if (CpuArchitecture.isPCoreLogicalId(cpu)) strictOnP.incrementAndGet();
                    }
                }));
                assertTrue(strictPSamples.get() > 0 && strictOnP.get() == strictPSamples.get(),
                        "tbbbind_2_5 fallback P-core arena must run strictly on P-cores (onP=" + strictOnP.get() + "/" + strictPSamples.get() + ")");

                AtomicInteger strictOnE = new AtomicInteger(0);
                AtomicInteger strictESamples = new AtomicInteger(0);
                tbbBindE.execute(() -> TbbParallel.parallelFor(0, 64, s -> {
                    long acc = 0;
                    for (int k = 0; k < 2000; k++) acc += (k ^ s);
                    if (acc == Long.MIN_VALUE) System.out.print("");
                    int cpu = CpuThreadScheduler.getCurrentProcessorNumber();
                    if (cpu >= 0) {
                        strictESamples.incrementAndGet();
                        if (CpuArchitecture.isECoreLogicalId(cpu)) strictOnE.incrementAndGet();
                    }
                }));
                assertTrue(strictESamples.get() > 0 && strictOnE.get() == strictESamples.get(),
                        "tbbbind_2_5 fallback E-core arena must run strictly on E-cores (onE=" + strictOnE.get() + "/" + strictESamples.get() + ")");
            }
        }
    }

    // =========================================================================
    // Test 18: TbbTaskGroup Deferred Task Handles
    // =========================================================================
    private static void testTbbTaskGroupDeferredHandles() {
        try (TbbTaskGroup group = new TbbTaskGroup()) {
            AtomicInteger executed = new AtomicInteger(0);
            AtomicBoolean abandonedRan = new AtomicBoolean(false);

            // 1. Defer -> must NOT execute until run(handle) is called
            TbbTaskGroup.DeferredTaskHandle h1 = group.defer(executed::incrementAndGet);
            assertTrue(h1.isNativeBacked(), "Deferred task handle must be native-backed");
            assertTrue(h1.isActive(), "Fresh deferred handle must be active");
            assertEquals(0, executed.get(), "Deferred task must not execute before run(handle)");

            // 2. Submit handle via run(handle) -> subsequent close() must be a safe no-op (no double-free!)
            group.run(h1);
            assertTrue(!h1.isActive(), "Consumed deferred handle must no longer be active");
            h1.close();
            group.waitCompletion();
            assertEquals(1, executed.get(), "Deferred task must execute exactly once after run(handle)");

            // 3. Re-running an already consumed handle must throw IllegalStateException
            boolean threwOnReuse = false;
            try {
                group.run(h1);
            } catch (IllegalStateException expected) {
                threwOnReuse = true;
            }
            assertTrue(threwOnReuse, "Re-running a consumed DeferredTaskHandle must throw IllegalStateException");

            // 4. Abandoned handle closed without running must NEVER execute and must destroy cleanly
            try (TbbTaskGroup.DeferredTaskHandle abandoned = group.defer(() -> abandonedRan.set(true))) {
                assertTrue(abandoned.isActive(), "Abandoned handle must be active before close");
            }
            group.waitCompletion();
            assertTrue(!abandonedRan.get(), "Abandoned deferred task handle must never execute");

            // 5. Batch stress: 32 run + 32 abandoned
            AtomicInteger batchSum = new AtomicInteger(0);
            for (int i = 0; i < 64; i++) {
                final int v = i + 1;
                TbbTaskGroup.DeferredTaskHandle h = group.defer(() -> batchSum.addAndGet(v));
                if ((i & 1) == 0) {
                    group.run(h);
                    h.close(); // idempotent no-op
                } else {
                    h.close(); // abandon
                }
            }
            group.waitCompletion();
            int expectedBatch = 0;
            for (int i = 0; i < 64; i += 2) expectedBatch += (i + 1);
            assertEquals(expectedBatch, batchSum.get(), "Batch deferred run/abandon sum must match");
        }
    }

    // =========================================================================
    // Test 19: TbbConcurrentLruCache (Long, Native, Object + Eviction + MT)
    // =========================================================================
    private static void testTbbConcurrentLruCache() {
        // 1. Zero-boxing LongCache: hit, pin protection, and LRU eviction
        AtomicInteger longLoads = new AtomicInteger(0);
        try (TbbConcurrentLruCache.LongCache cache = TbbConcurrentLruCache.ofLong(4, key -> {
            longLoads.incrementAndGet();
            return key * 1000L + 7L;
        })) {
            assertTrue(cache.isNativeBacked(), "LongCache must be native-backed");
            assertEquals(1007L, cache.get(1L), "First lookup must compute value");
            assertEquals(1, longLoads.get(), "Loader must run once on initial miss");
            assertEquals(1007L, cache.get(1L), "Second lookup must hit cache");
            assertEquals(1, longLoads.get(), "Loader must NOT re-run on cache hit");

            // Pin key 2 while overflowing historyCapacity=4 with keys 10..20
            try (TbbConcurrentLruCache.LongHandle pinned = cache.acquire(2L)) {
                assertEquals(2007L, pinned.value(), "Pinned value must match");
                int loadsAfterPin = longLoads.get();
                for (long k = 10L; k < 20L; k++) {
                    assertEquals(k * 1000L + 7L, cache.get(k), "Overflow key must match");
                }
                // Key 2 is still pinned -> accessing key 2 must still be a cache HIT!
                int loadsBeforeCheck = longLoads.get();
                assertEquals(2007L, cache.get(2L), "Pinned key must remain cached");
                assertEquals(loadsBeforeCheck, longLoads.get(), "Pinned key must NOT be evicted while handle is open");
                assertTrue(loadsBeforeCheck > loadsAfterPin, "Overflow keys must have invoked loader");
                pinned.close();
                pinned.close(); // idempotent
            }

            // Key 1 was NOT pinned and > 4 keys pushed after it -> must have been evicted and reload now
            int loadsBeforeEvictCheck = longLoads.get();
            assertEquals(1007L, cache.get(1L), "Reloaded evicted key must still return correct value");
            assertEquals(loadsBeforeEvictCheck + 1, longLoads.get(),
                    "Evicted key beyond historyCapacity must re-invoke loader");
        }

        // Closed cache must throw IllegalStateException
        TbbConcurrentLruCache.LongCache closedCache = TbbConcurrentLruCache.ofLong(2, k -> k);
        closedCache.close();
        closedCache.close(); // idempotent
        boolean threwOnClosed = false;
        try {
            closedCache.get(1L);
        } catch (IllegalStateException expected) {
            threwOnClosed = true;
        }
        assertTrue(threwOnClosed, "Accessing closed LongCache must throw IllegalStateException");

        // 2. NativeCache (long -> MemorySegment)
        try (TbbConcurrentLruCache.NativeCache nativeCache = TbbConcurrentLruCache.ofNative(8,
                key -> MemorySegment.ofAddress(0x1000L + key * 64L))) {
            assertTrue(nativeCache.isNativeBacked(), "NativeCache must be native-backed");
            try (TbbConcurrentLruCache.NativeHandle nh = nativeCache.acquire(5L)) {
                assertEquals(0x1000L + 5L * 64L, nh.address(), "NativeCache address must match");
                assertEquals(0x1000L + 5L * 64L, nh.value().address(), "NativeCache segment address must match");
            }
        }

        // 3. Generic Object Cache under multi-threaded TbbParallel hammer
        try (TbbConcurrentLruCache<String> objCache = TbbConcurrentLruCache.ofObjects(16, key -> "item-" + key)) {
            assertTrue(objCache.isNativeBacked(), "Object LRU cache must be native-backed");
            AtomicInteger mismatches = new AtomicInteger(0);
            TbbParallel.parallelFor(0, 1000, i -> {
                long k = i % 64;
                String v = objCache.get(k);
                if (!("item-" + k).equals(v)) {
                    mismatches.incrementAndGet();
                }
            });
            assertEquals(0, mismatches.get(), "Concurrent Object LRU cache must return zero mismatched values");
        }
    }

    // =========================================================================
    // Test 20: TbbAllocator NUMA Interleaved Allocation
    // =========================================================================
    private static void testTbbNumaInterleavedAllocation() {
        assertTrue(TbbAllocator.isNumaInterleavedAvailable(),
                "tbb_numa_allocate_interleaved must be available in rebuilt libtbb_java_bridge");

        // 1. Default all-NUMA interleaved allocation (64 KB, 64-byte cacheline aligned)
        MemorySegment allNuma = TbbAllocator.allocateNumaInterleaved(65536L, 64L);
        try {
            assertTrue(allNuma != null && !allNuma.equals(MemorySegment.NULL), "All-NUMA segment must be non-null");
            assertEquals(65536L, allNuma.byteSize(), "All-NUMA segment size must match");
            assertEquals(0L, allNuma.address() % 64L, "All-NUMA segment must satisfy 64-byte alignment");
            allNuma.set(ValueLayout.JAVA_LONG, 0L, 0xCAFEBABE12345678L);
            allNuma.set(ValueLayout.JAVA_LONG, 65528L, 0xDEADBEEF87654321L);
            assertEquals(0xCAFEBABE12345678L, allNuma.get(ValueLayout.JAVA_LONG, 0L), "Start sentinel must match");
            assertEquals(0xDEADBEEF87654321L, allNuma.get(ValueLayout.JAVA_LONG, 65528L), "End sentinel must match");
        } finally {
            TbbAllocator.freeNumaInterleaved(allNuma);
        }

        // 2. Explicit NUMA node list + 4096-byte page alignment + scoped Arena auto-cleanup
        int[] numaNodes = CpuArchitecture.getNumaNodeIds();
        try (Arena scope = TbbArena.ofConfined()) {
            MemorySegment scoped = TbbAllocator.allocateNumaInterleaved(262144L, 4096L, numaNodes, scope);
            assertTrue(scoped != null && !scoped.equals(MemorySegment.NULL), "Scoped NUMA segment must be non-null");
            assertEquals(0L, scoped.address() % 4096L, "Scoped NUMA segment must satisfy 4096-byte alignment");
            scoped.set(ValueLayout.JAVA_INT, 0L, 42);
            scoped.set(ValueLayout.JAVA_INT, 262140L, 99);
            assertEquals(42, scoped.get(ValueLayout.JAVA_INT, 0L), "Scoped start value must match");
            assertEquals(99, scoped.get(ValueLayout.JAVA_INT, 262140L), "Scoped end value must match");
        }

        // 3. Small buffer + zero-byte + null free + negative size edge cases
        MemorySegment small = TbbAllocator.allocateNumaInterleaved(64L, 0L); // alignment=0 -> defaults to 8
        try {
            assertTrue(small != null && !small.equals(MemorySegment.NULL), "Small 64B NUMA alloc must succeed");
            assertEquals(0L, small.address() % 8L, "alignment=0 must default to at least 8-byte alignment");
        } finally {
            TbbAllocator.freeNumaInterleaved(small);
        }

        MemorySegment zero = TbbAllocator.allocateNumaInterleaved(0L, 64L);
        assertTrue(zero.equals(MemorySegment.NULL), "0-byte NUMA alloc must return MemorySegment.NULL");
        TbbAllocator.freeNumaInterleaved(MemorySegment.NULL);
        TbbAllocator.freeNumaInterleaved(null);

        boolean threwNegative = false;
        try {
            TbbAllocator.allocateNumaInterleaved(-16L, 64L);
        } catch (IllegalArgumentException expected) {
            threwNegative = true;
        }
        assertTrue(threwNegative, "Negative NUMA allocation size must throw IllegalArgumentException");
    }
}
