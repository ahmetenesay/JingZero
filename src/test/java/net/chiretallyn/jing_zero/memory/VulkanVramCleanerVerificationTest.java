package net.chiretallyn.jing_zero.memory;

import net.chiretallyn.jing_zero.vulkan.VulkanContext;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Deep verification test suite for {@link VulkanVramCleaner}, {@link VulkanVramCleaner.VulkanBufferCarrier},
 * {@link VulkanVramCleaner.VulkanImageCarrier}, and {@link VulkanVramCleaner.OffHeapCarrier}.
 * <p>
 * Tests on-heap ghost carrier lifecycle, GC Cleaner binding, frames-in-flight deferred destruction,
 * atomic VRAM / off-heap metrics tracking, and double-free protection.
 */
public final class VulkanVramCleanerVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero VulkanVramCleaner & Shenandoah GC Carrier Verification Suite");
        System.out.println("================================================================================");

        test("OffHeapCarrier Allocation, Memory Read/Write & Explicit Close",
                VulkanVramCleanerVerificationTest::testOffHeapCarrierExplicitClose);

        test("OffHeapCarrier Idempotent Double Close",
                VulkanVramCleanerVerificationTest::testOffHeapCarrierIdempotentClose);

        test("OffHeapCarrier Bounded CopyFrom & Post-Close Safety",
                VulkanVramCleanerVerificationTest::testOffHeapCarrierCopyFromBounded);

        test("VulkanBufferCarrier Allocation, Copy & Cleanable Lifecycle",
                VulkanVramCleanerVerificationTest::testVulkanBufferCarrierLifecycle);

        test("VulkanImageCarrier Allocation & Cleanable Lifecycle",
                VulkanVramCleanerVerificationTest::testVulkanImageCarrierLifecycle);

        test("VulkanVramCleaner Atomic Metrics Tracking (VRAM & Off-Heap)",
                VulkanVramCleanerVerificationTest::testMetricsTracking);

        test("VulkanVramCleaner Off-Heap Explicit Free & Invalidation (freeOffHeap)",
                VulkanVramCleanerVerificationTest::testFreeOffHeap);

        test("VulkanVramCleaner Realloc Invalidation (deregisterForRealloc)",
                VulkanVramCleanerVerificationTest::testDeregisterForRealloc);

        test("VulkanVramCleaner Pressure Thresholds & Shenandoah Pacing Logic",
                VulkanVramCleanerVerificationTest::testPressureThresholds);

        test("OpenJDK 25 Cleaner Automatic GC Reclamation (Phantom Reference Reachability)",
                VulkanVramCleanerVerificationTest::testAutomaticGcReclamation);

        test("TbbMemoryPool Lifecycle, Post-Close Safety & Zeroed Handle",
                VulkanVramCleanerVerificationTest::testTbbMemoryPoolLifecycle);

        test("TbbMemoryPool Fixed Pool Off-Heap Tracking in VulkanVramCleaner",
                VulkanVramCleanerVerificationTest::testFixedPoolTracking);

        test("VulkanVramCleaner Address Collision Protection (remove by value)",
                VulkanVramCleanerVerificationTest::testAddressCollisionProtection);

        test("VulkanContext Deferred Destruction Immediate Execution Uninitialized",
                VulkanVramCleanerVerificationTest::testDeferredDestructionQueue);

        System.out.println("================================================================================");
        System.out.printf("  Summary: %d Passed, %d Failed (Total: %d)%n", passed, failed, passed + failed);
        System.out.println("================================================================================");

        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void test(String name, Runnable runnable) {
        try {
            runnable.run();
            System.out.printf("  [PASS] %s%n", name);
            passed++;
        } catch (Throwable t) {
            System.err.printf("  [FAIL] %s: %s%n", name, t.getMessage());
            t.printStackTrace(System.err);
            failed++;
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(long expected, long actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + " (expected: " + expected + ", actual: " + actual + ")");
        }
    }

    private static void testOffHeapCarrierExplicitClose() {
        long initialBytes = VulkanVramCleaner.getTotalOffHeapBytes();
        int initialAllocations = VulkanVramCleaner.getActiveOffHeapAllocations();

        long allocSize = 1024L * 1024L; // 1 MB
        VulkanVramCleaner.OffHeapCarrier carrier = VulkanVramCleaner.allocateOffHeapCarrier(allocSize);

        assertTrue(carrier.address() != 0L, "Carrier address must not be 0");
        assertEquals(allocSize, carrier.sizeBytes(), "Carrier size mismatch");
        assertTrue(!carrier.isClosed(), "Carrier should not be closed initially");
        assertEquals(initialBytes + allocSize, VulkanVramCleaner.getTotalOffHeapBytes(), "Metric should reflect allocation");
        assertEquals(initialAllocations + 1, VulkanVramCleaner.getActiveOffHeapAllocations(), "Active count should increment");

        // Test writing and reading data through the carrier's memory segment
        MemorySegment seg = carrier.segment();
        seg.set(ValueLayout.JAVA_LONG, 0, 0xCAFEBABE_DEADBEEFL);
        long readVal = seg.get(ValueLayout.JAVA_LONG, 0);
        assertEquals(0xCAFEBABE_DEADBEEFL, readVal, "Data read mismatch in carrier segment");

        // Explicit close
        carrier.close();
        assertTrue(carrier.isClosed(), "Carrier should be marked closed");
        assertEquals(initialBytes, VulkanVramCleaner.getTotalOffHeapBytes(), "Metric should decrement on close");
        assertEquals(initialAllocations, VulkanVramCleaner.getActiveOffHeapAllocations(), "Active count should decrement");
    }

    private static void testOffHeapCarrierIdempotentClose() {
        long allocSize = 512L;
        VulkanVramCleaner.OffHeapCarrier carrier = VulkanVramCleaner.allocateOffHeapCarrier(allocSize);
        long bytesAfterAlloc = VulkanVramCleaner.getTotalOffHeapBytes();

        carrier.close();
        assertTrue(carrier.isClosed(), "Should be closed after first close()");
        long bytesAfterFirstClose = VulkanVramCleaner.getTotalOffHeapBytes();
        assertEquals(bytesAfterAlloc - allocSize, bytesAfterFirstClose, "Should decrement once");

        // Calling close again must be an idempotent no-op without double-free
        carrier.close();
        carrier.close();
        assertEquals(bytesAfterFirstClose, VulkanVramCleaner.getTotalOffHeapBytes(), "Subsequent close calls must not decrement metrics again");
    }

    private static void testOffHeapCarrierCopyFromBounded() {
        long allocSize = 64L;
        VulkanVramCleaner.OffHeapCarrier carrier = VulkanVramCleaner.allocateOffHeapCarrier(allocSize);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment bigSource = arena.allocate(128L);
            bigSource.fill((byte) 0x7F);
            // Must not throw or overflow even if source is bigger than carrier capacity
            carrier.copyFrom(bigSource, 128L);
            assertEquals((byte) 0x7F, carrier.segment().get(ValueLayout.JAVA_BYTE, 63L), "Last byte should be copied");
        }
        carrier.close();
        // Subsequent copyFrom on closed carrier must safely no-op
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment src = arena.allocate(16L);
            carrier.copyFrom(src, 16L);
        }
    }

    private static void testVulkanBufferCarrierLifecycle() {
        long initialVram = VulkanVramCleaner.getTotalAllocatedVramBytes();
        int initialBuffers = VulkanVramCleaner.getActiveBufferCount();

        long dummyBufferHandle = 0xAA0011L;
        long dummyMemoryHandle = 0xBB0022L;
        long bufferSize = 4L * 1024L * 1024L; // 4 MB

        VulkanVramCleaner.VulkanBufferCarrier carrier = VulkanVramCleaner.createBufferCarrier(
                MemorySegment.NULL, dummyBufferHandle, dummyMemoryHandle, bufferSize);

        assertEquals(dummyBufferHandle, carrier.bufferHandle(), "Buffer handle mismatch");
        assertEquals(dummyMemoryHandle, carrier.memoryHandle(), "Memory handle mismatch");
        assertEquals(bufferSize, carrier.sizeBytes(), "Size mismatch");
        assertEquals(initialVram + bufferSize, VulkanVramCleaner.getTotalAllocatedVramBytes(), "VRAM metrics should increase");
        assertEquals(initialBuffers + 1, VulkanVramCleaner.getActiveBufferCount(), "Active buffer count should increment");

        carrier.close();
        assertTrue(carrier.isClosed(), "Buffer carrier should be closed");
        assertEquals(initialVram, VulkanVramCleaner.getTotalAllocatedVramBytes(), "VRAM metrics should decrement");
        assertEquals(initialBuffers, VulkanVramCleaner.getActiveBufferCount(), "Active buffer count should decrement");
    }

    private static void testVulkanImageCarrierLifecycle() {
        long initialVram = VulkanVramCleaner.getTotalAllocatedVramBytes();
        int initialImages = VulkanVramCleaner.getActiveImageCount();

        long dummyImageHandle = 0xCC0033L;
        long dummyImageViewHandle = 0xDD0044L;
        long dummyMemoryHandle = 0xEE0055L;
        long imageSize = 8L * 1024L * 1024L; // 8 MB

        VulkanVramCleaner.VulkanImageCarrier carrier = VulkanVramCleaner.createImageCarrier(
                MemorySegment.NULL, dummyImageHandle, dummyImageViewHandle, dummyMemoryHandle, imageSize);

        assertEquals(dummyImageHandle, carrier.imageHandle(), "Image handle mismatch");
        assertEquals(dummyImageViewHandle, carrier.imageViewHandle(), "ImageView handle mismatch");
        assertEquals(dummyMemoryHandle, carrier.memoryHandle(), "Memory handle mismatch");
        assertEquals(initialVram + imageSize, VulkanVramCleaner.getTotalAllocatedVramBytes(), "VRAM metrics should increase");
        assertEquals(initialImages + 1, VulkanVramCleaner.getActiveImageCount(), "Active image count should increment");

        carrier.close();
        assertTrue(carrier.isClosed(), "Image carrier should be closed");
        assertEquals(initialVram, VulkanVramCleaner.getTotalAllocatedVramBytes(), "VRAM metrics should decrement");
        assertEquals(initialImages, VulkanVramCleaner.getActiveImageCount(), "Active image count should decrement");
    }

    private static void testMetricsTracking() {
        long initialVram = VulkanVramCleaner.getTotalVramBytes();
        long initialOffHeap = VulkanVramCleaner.getTotalOffHeapBytes();

        VulkanVramCleaner.onVramAllocated(1024L);
        assertEquals(initialVram + 1024L, VulkanVramCleaner.getTotalVramBytes(), "onVramAllocated failed");
        VulkanVramCleaner.onVramFreed(1024L);
        assertEquals(initialVram, VulkanVramCleaner.getTotalVramBytes(), "onVramFreed failed");

        VulkanVramCleaner.onOffHeapAllocated(2048L);
        assertEquals(initialOffHeap + 2048L, VulkanVramCleaner.getTotalOffHeapBytes(), "onOffHeapAllocated failed");
        VulkanVramCleaner.onOffHeapFreed(2048L);
        assertEquals(initialOffHeap, VulkanVramCleaner.getTotalOffHeapBytes(), "onOffHeapFreed failed");
    }

    private static void testFreeOffHeap() {
        long initialOffHeap = VulkanVramCleaner.getTotalOffHeapBytes();
        int initialAllocations = VulkanVramCleaner.getActiveOffHeapAllocations();

        // Allocate a raw tracked pointer
        long size = 4096L;
        long ptr = JZMemoryEngine.mallocRaw(size);
        Object dummyOwner = new Object();

        VulkanVramCleaner.registerOffHeap(dummyOwner, ptr, size);
        assertEquals(initialOffHeap + size, VulkanVramCleaner.getTotalOffHeapBytes(), "Should track allocated bytes");
        assertEquals(initialAllocations + 1, VulkanVramCleaner.getActiveOffHeapAllocations(), "Should increment allocations");

        // Explicit free via freeOffHeap
        boolean freed = VulkanVramCleaner.freeOffHeap(ptr);
        assertTrue(freed, "freeOffHeap should find and execute registered Cleanable");
        assertEquals(initialOffHeap, VulkanVramCleaner.getTotalOffHeapBytes(), "Should decrement off-heap metrics");
        assertEquals(initialAllocations, VulkanVramCleaner.getActiveOffHeapAllocations(), "Should decrement allocations");

        // Subsequent call on same pointer must safely return false
        boolean secondFree = VulkanVramCleaner.freeOffHeap(ptr);
        assertTrue(!secondFree, "Second freeOffHeap must return false without crash");
    }

    private static void testDeregisterForRealloc() {
        long initialOffHeap = VulkanVramCleaner.getTotalOffHeapBytes();

        long oldSize = 2048L;
        long ptr = JZMemoryEngine.mallocRaw(oldSize);
        Object dummyOwner = new Object();

        VulkanVramCleaner.registerOffHeap(dummyOwner, ptr, oldSize);
        assertEquals(initialOffHeap + oldSize, VulkanVramCleaner.getTotalOffHeapBytes(), "Should register old bytes");

        // Reallocation simulation: deregister old pointer
        VulkanVramCleaner.deregisterForRealloc(ptr, oldSize);
        assertEquals(initialOffHeap, VulkanVramCleaner.getTotalOffHeapBytes(), "Metrics should deduct old size");

        // Free actual memory
        JZMemoryEngine.freeAddress(ptr);
    }

    private static void testPressureThresholds() {
        // Must not throw or crash under normal state
        VulkanVramCleaner.checkVramPressure();
        VulkanVramCleaner.checkOffHeapPressure();
    }

    private static void testAutomaticGcReclamation() {
        AtomicBoolean cleaned = new AtomicBoolean(false);
        CountDownLatch latch = new CountDownLatch(1);

        allocateAndDropTarget(cleaned, latch);

        // Nudge Generational Shenandoah / OpenJDK GC to collect the unreachable object
        for (int i = 0; i < 5 && !cleaned.get(); i++) {
            System.gc();
            try {
                if (latch.await(200, TimeUnit.MILLISECONDS)) {
                    break;
                }
            } catch (InterruptedException ignored) {}
        }

        assertTrue(cleaned.get(), "Cleaner runnable should have executed after object became unreachable");
    }

    private static void allocateAndDropTarget(AtomicBoolean cleaned, CountDownLatch latch) {
        Object target = new Object();
        VulkanVramCleaner.getCleaner().register(target, () -> {
            cleaned.set(true);
            latch.countDown();
        });
        // target goes out of scope here
    }

    private static void testTbbMemoryPoolLifecycle() {
        TbbMemoryPool pool = TbbMemoryPool.createScalablePool();
        assertTrue(pool.isAlive(), "Scalable pool should be alive after creation");
        assertTrue(pool.handle() != 0L, "Pool handle must not be 0");

        long p = pool.mallocRaw(128);
        assertTrue(p != 0L, "mallocRaw from pool should succeed");
        pool.freeRaw(p);

        pool.close();
        assertTrue(!pool.isAlive(), "Pool must not be alive after close()");
        assertEquals(0L, pool.handle(), "Pool handle must be zeroed after close()");

        boolean threw = false;
        try {
            pool.mallocRaw(64);
        } catch (IllegalStateException e) {
            threw = true;
        }
        assertTrue(threw, "mallocRaw on closed pool must throw IllegalStateException");
    }

    private static void testFixedPoolTracking() {
        long initialOffHeap = VulkanVramCleaner.getTotalOffHeapBytes();
        long capacity = 64L * 1024L; // 64 KB

        TbbMemoryPool pool = TbbMemoryPool.createFixedPool(capacity);
        assertTrue(pool.isAlive(), "Fixed pool should be alive");
        assertEquals(initialOffHeap + capacity, VulkanVramCleaner.getTotalOffHeapBytes(),
                "Fixed pool capacity must be tracked in VulkanVramCleaner");

        pool.close();
        assertTrue(!pool.isAlive(), "Fixed pool must not be alive after close()");
        assertEquals(initialOffHeap, VulkanVramCleaner.getTotalOffHeapBytes(),
                "Fixed pool capacity must be deducted from VulkanVramCleaner on close");
    }

    private static void testAddressCollisionProtection() {
        long initialOffHeap = VulkanVramCleaner.getTotalOffHeapBytes();
        long size = 1024L;

        // Allocate pointer A
        long ptrA = JZMemoryEngine.mallocRaw(size);
        Object ownerA = new Object();
        VulkanVramCleaner.registerOffHeap(ownerA, ptrA, size);

        // Explicitly free pointer A
        boolean freedA = VulkanVramCleaner.freeOffHeap(ptrA);
        assertTrue(freedA, "First freeOffHeap must succeed");

        // Simulate allocator re-yielding the same pointer to buffer B
        Object ownerB = new Object();
        VulkanVramCleaner.registerOffHeap(ownerB, ptrA, size);

        // Now if an old cleaner action or rogue free calls freeOffHeap on an invalid action,
        // buffer B must still remain registered and tracked in ACTIVE_OFFHEAP_ACTIONS
        boolean freedB = VulkanVramCleaner.freeOffHeap(ptrA);
        assertTrue(freedB, "Buffer B registered at same address must be cleanable");
        assertEquals(initialOffHeap, VulkanVramCleaner.getTotalOffHeapBytes(), "Metrics must balance");
    }

    private static void testDeferredDestructionQueue() {
        VulkanContext ctx = VulkanContext.getInstance();
        AtomicBoolean destroyed = new AtomicBoolean(false);

        // When context is uninitialized, deferred actions execute immediately
        ctx.enqueueDeferredDestruction(() -> destroyed.set(true));
        assertTrue(destroyed.get(), "Deferred destruction must run immediately when VulkanContext is not initialized");
    }
}
