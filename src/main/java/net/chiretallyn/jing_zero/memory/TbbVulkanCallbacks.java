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
        // NOTE: VulkanFastCmd and jextract Vulkan_3 bindings use Linker.Option.critical(false).
        // OpenJDK Panama FFM strictly forbids invoking a Java upcallStub from inside a critical
        // native downcall (upcallLinker.cpp:77: wrong thread state for upcall). Passing NULL
        // lets the Vulkan ICD use its native C allocator safely with zero upcall overhead.
        CALLBACKS_SEGMENT = MemorySegment.NULL;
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
