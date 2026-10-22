package net.chiretallyn.jing_zero.memory;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.concurrent.atomic.LongAdder;

/**
 * Native Vulkan {@code VkAllocationCallbacks} backed by Intel oneTBB {@code tbbmalloc}.
 * <p>
 * Routes Vulkan ICD driver host-side CPU allocations (command buffers, pipeline caches,
 * descriptor set host state, and BVH host scratch structures) through {@link TbbAllocator}'s
 * {@code scalable_aligned_malloc}, {@code scalable_aligned_realloc}, and {@code scalable_aligned_free}.
 */
public final class TbbVulkanCallbacks {

    // VkAllocationCallbacks struct is 6 pointers = 48 bytes on 64-bit platforms
    private static final long STRUCT_BYTES = 48L;
    private static final MemorySegment CALLBACKS_SEGMENT;

    private static final LongAdder DRIVER_ALLOC_COUNT = new LongAdder();
    private static final LongAdder DRIVER_FREE_COUNT = new LongAdder();
    private static final LongAdder DRIVER_INTERNAL_BYTES = new LongAdder();

    static {
        MemorySegment seg = MemorySegment.NULL;
        if (TbbAllocator.isAvailable()) {
            try {
                Linker linker = Linker.nativeLinker();
                Arena globalArena = Arena.global();
                MethodHandles.Lookup lookup = MethodHandles.lookup();

                // void* pfnAllocation(void* pUserData, size_t size, size_t alignment, int allocationScope)
                MethodHandle mhAlloc = lookup.findStatic(
                        TbbVulkanCallbacks.class,
                        "vkAllocCallback",
                        MethodType.methodType(long.class, long.class, long.class, long.class, int.class)
                );
                MemorySegment stubAlloc = linker.upcallStub(
                        mhAlloc,
                        FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                                ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT),
                        globalArena
                );

                // void* pfnReallocation(void* pUserData, void* pOriginal, size_t size, size_t alignment, int allocationScope)
                MethodHandle mhRealloc = lookup.findStatic(
                        TbbVulkanCallbacks.class,
                        "vkReallocCallback",
                        MethodType.methodType(long.class, long.class, long.class, long.class, long.class, int.class)
                );
                MemorySegment stubRealloc = linker.upcallStub(
                        mhRealloc,
                        FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                                ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT),
                        globalArena
                );

                // void pfnFree(void* pUserData, void* pMemory)
                MethodHandle mhFree = lookup.findStatic(
                        TbbVulkanCallbacks.class,
                        "vkFreeCallback",
                        MethodType.methodType(void.class, long.class, long.class)
                );
                MemorySegment stubFree = linker.upcallStub(
                        mhFree,
                        FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                        globalArena
                );

                // void pfnInternalAllocation(void* pUserData, size_t size, int allocationType, int allocationScope)
                MethodHandle mhInternalAlloc = lookup.findStatic(
                        TbbVulkanCallbacks.class,
                        "vkInternalAllocNotification",
                        MethodType.methodType(void.class, long.class, long.class, int.class, int.class)
                );
                MemorySegment stubInternalAlloc = linker.upcallStub(
                        mhInternalAlloc,
                        FunctionDescriptor.ofVoid(
                                ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                        globalArena
                );

                // void pfnInternalFree(void* pUserData, size_t size, int allocationType, int allocationScope)
                MethodHandle mhInternalFree = lookup.findStatic(
                        TbbVulkanCallbacks.class,
                        "vkInternalFreeNotification",
                        MethodType.methodType(void.class, long.class, long.class, int.class, int.class)
                );
                MemorySegment stubInternalFree = linker.upcallStub(
                        mhInternalFree,
                        FunctionDescriptor.ofVoid(
                                ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                        globalArena
                );

                long rawStructPtr = TbbAllocator.alignedMallocRaw(STRUCT_BYTES, 64L);
                if (rawStructPtr != 0L) {
                    seg = MemorySegment.ofAddress(rawStructPtr).reinterpret(STRUCT_BYTES);
                    seg.set(ValueLayout.JAVA_LONG, 0L, 0L);                           // pUserData
                    seg.set(ValueLayout.JAVA_LONG, 8L, stubAlloc.address());          // pfnAllocation
                    seg.set(ValueLayout.JAVA_LONG, 16L, stubRealloc.address());       // pfnReallocation
                    seg.set(ValueLayout.JAVA_LONG, 24L, stubFree.address());          // pfnFree
                    seg.set(ValueLayout.JAVA_LONG, 32L, stubInternalAlloc.address()); // pfnInternalAllocation
                    seg.set(ValueLayout.JAVA_LONG, 40L, stubInternalFree.address());  // pfnInternalFree
                }
            } catch (Throwable ignored) {
                seg = MemorySegment.NULL;
            }
        }
        CALLBACKS_SEGMENT = seg;
    }

    private TbbVulkanCallbacks() {}

    private static long vkAllocCallback(long pUserData, long size, long alignment, int allocationScope) {
        if (size <= 0L) return 0L;
        DRIVER_ALLOC_COUNT.increment();
        long align = Math.max(alignment, 16L);
        return TbbAllocator.alignedMallocRaw(size, align);
    }

    private static long vkReallocCallback(long pUserData, long pOriginal, long size, long alignment, int allocationScope) {
        if (size == 0L) {
            if (pOriginal != 0L) {
                DRIVER_FREE_COUNT.increment();
                TbbAllocator.alignedFreeRaw(pOriginal);
            }
            return 0L;
        }
        long align = Math.max(alignment, 16L);
        if (pOriginal == 0L) {
            DRIVER_ALLOC_COUNT.increment();
            return TbbAllocator.alignedMallocRaw(size, align);
        }
        DRIVER_ALLOC_COUNT.increment();
        return TbbAllocator.alignedReallocRaw(pOriginal, size, align);
    }

    private static void vkFreeCallback(long pUserData, long pMemory) {
        if (pMemory != 0L) {
            DRIVER_FREE_COUNT.increment();
            TbbAllocator.alignedFreeRaw(pMemory);
        }
    }

    private static void vkInternalAllocNotification(long pUserData, long size, int allocationType, int allocationScope) {
        DRIVER_INTERNAL_BYTES.add(size);
    }

    private static void vkInternalFreeNotification(long pUserData, long size, int allocationType, int allocationScope) {
        DRIVER_INTERNAL_BYTES.add(-size);
    }

    /**
     * Returns the permanent {@code VkAllocationCallbacks*} segment backed by {@code tbbmalloc},
     * or {@link MemorySegment#NULL} if unavailable.
     */
    public static MemorySegment callbacksSegment() {
        return CALLBACKS_SEGMENT;
    }

    public static long getDriverAllocCount() {
        return DRIVER_ALLOC_COUNT.sum();
    }

    public static long getDriverFreeCount() {
        return DRIVER_FREE_COUNT.sum();
    }

    public static long getDriverInternalBytes() {
        return DRIVER_INTERNAL_BYTES.sum();
    }
}
