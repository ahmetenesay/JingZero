package net.chiretallyn.jing_zero.memory;

import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.concurrent.atomic.LongAdder;

/**
 * C2 JIT Critical Bare-Metal Memory Engine backed by Intel oneTBB {@code tbbmalloc}.
 * <p>
 * Links directly to {@link TBBNative} symbols using Java 25 Panama {@link Linker.Option#critical(boolean)}
 * and primitive {@code long} descriptors. HotSpot C2 compiles these downcalls directly into native
 * machine {@code CALL} instructions without JVM thread-state transitions ({@code _thread_in_Java} -&gt;
 * {@code _thread_in_native}), safepoint polls, or {@link MemorySegment} object boxing.
 */
public final class TbbAllocator {

    // Default huge object threshold (64 KB) and default soft native heap limit (4 GB)
    // Both can be overridden via -Djz.mem.tbbHugeThresholdKb=<N> and -Djz.mem.tbbSoftLimitMb=<N>
    public static final long DEFAULT_HUGE_SIZE_THRESHOLD = 64L * 1024L;
    public static final long DEFAULT_SOFT_HEAP_LIMIT = 4L * 1024L * 1024L * 1024L;
    private static final boolean HEAP_CRITICAL_PINNING_SUPPORTED;
    private static volatile long configuredHugeThresholdBytes = DEFAULT_HUGE_SIZE_THRESHOLD;
    private static volatile long configuredSoftHeapLimitBytes = DEFAULT_SOFT_HEAP_LIMIT;

    // Raw native function addresses for C-to-C handoff (STB, GLFW, OpenAL, Vulkan callbacks)
    private static final long ADDR_MALLOC;
    private static final long ADDR_CALLOC;
    private static final long ADDR_REALLOC;
    private static final long ADDR_FREE;
    private static final long ADDR_ALIGNED_MALLOC;
    private static final long ADDR_ALIGNED_FREE;
    private static final long ADDR_CACHE_ALIGNED_ALLOC;
    private static final long ADDR_CACHE_ALIGNED_FREE;
    private static final long ADDR_C11_ALIGNED_ALLOC_STUB;

    // C2-critical zero-boxing primitive long MethodHandles
    private static final MethodHandle MH_MALLOC_CRITICAL;
    private static final MethodHandle MH_CALLOC_CRITICAL;
    private static final MethodHandle MH_REALLOC_CRITICAL;
    private static final MethodHandle MH_FREE_CRITICAL;
    private static final MethodHandle MH_ALIGNED_MALLOC_CRITICAL;
    private static final MethodHandle MH_ALIGNED_REALLOC_CRITICAL;
    private static final MethodHandle MH_ALIGNED_FREE_CRITICAL;
    private static final MethodHandle MH_CACHE_ALIGNED_ALLOC_CRITICAL;
    private static final MethodHandle MH_CACHE_ALIGNED_FREE_CRITICAL;
    private static final MethodHandle MH_MSIZE_CRITICAL;

    private static final long CPU_CACHE_LINE_SIZE;
    private static final long OS_PAGE_SIZE;
    private static final boolean AVAILABLE;
    private static final boolean CRITICAL_ACTIVE;
    private static final boolean NUMA_INTERLEAVED_AVAILABLE;

    // Lock-free telemetry counters
    private static final LongAdder TOTAL_ALLOC_CALLS = new LongAdder();
    private static final LongAdder TOTAL_FREE_CALLS = new LongAdder();
    private static final LongAdder TOTAL_REQUESTED_BYTES = new LongAdder();

    static {
        TbbLoader.ensureLoaded();
        SymbolLookup lookup = TbbLoader.getLookup();
        Linker linker = Linker.nativeLinker();
        Linker.Option criticalNoHeap = Linker.Option.critical(false);

        long addrMalloc = 0L;
        long addrCalloc = 0L;
        long addrRealloc = 0L;
        long addrFree = 0L;
        long addrAlignedMalloc = 0L;
        long addrAlignedFree = 0L;
        long addrCacheAlloc = 0L;
        long addrCacheFree = 0L;
        long addrC11Stub = 0L;
        long cacheLineSize = 64L;

        MethodHandle mhMalloc = null;
        MethodHandle mhCalloc = null;
        MethodHandle mhRealloc = null;
        MethodHandle mhFree = null;
        MethodHandle mhAlignedMalloc = null;
        MethodHandle mhAlignedRealloc = null;
        MethodHandle mhAlignedFree = null;
        MethodHandle mhCacheAlloc = null;
        MethodHandle mhCacheFree = null;
        MethodHandle mhMsize = null;
        boolean avail = false;
        boolean crit = false;
        boolean numaInterleavedAvail = false;

        if (lookup != null) {
            try {
                // 1. void* scalable_malloc(size_t size)
                MemorySegment segMalloc = lookup.find("scalable_malloc").orElse(MemorySegment.NULL);
                if (!segMalloc.equals(MemorySegment.NULL)) {
                    addrMalloc = segMalloc.address();
                    mhMalloc = downcallCriticalOrStandard(linker, segMalloc,
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), criticalNoHeap);
                    crit = true;
                }

                // 2. void* scalable_calloc(size_t num, size_t size)
                MemorySegment segCalloc = lookup.find("scalable_calloc").orElse(MemorySegment.NULL);
                if (!segCalloc.equals(MemorySegment.NULL)) {
                    addrCalloc = segCalloc.address();
                    mhCalloc = downcallCriticalOrStandard(linker, segCalloc,
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                // 3. void* scalable_realloc(void* ptr, size_t size)
                MemorySegment segRealloc = lookup.find("scalable_realloc").orElse(MemorySegment.NULL);
                if (!segRealloc.equals(MemorySegment.NULL)) {
                    addrRealloc = segRealloc.address();
                    mhRealloc = downcallCriticalOrStandard(linker, segRealloc,
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                // 4. void scalable_free(void* ptr)
                MemorySegment segFree = lookup.find("scalable_free").orElse(MemorySegment.NULL);
                if (!segFree.equals(MemorySegment.NULL)) {
                    addrFree = segFree.address();
                    mhFree = downcallCriticalOrStandard(linker, segFree,
                            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                // 5. void* scalable_aligned_malloc(size_t size, size_t alignment)
                MemorySegment segAlignedMalloc = lookup.find("scalable_aligned_malloc").orElse(MemorySegment.NULL);
                if (!segAlignedMalloc.equals(MemorySegment.NULL)) {
                    addrAlignedMalloc = segAlignedMalloc.address();
                    mhAlignedMalloc = downcallCriticalOrStandard(linker, segAlignedMalloc,
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                // 6. void* scalable_aligned_realloc(void* ptr, size_t size, size_t alignment)
                MemorySegment segAlignedRealloc = lookup.find("scalable_aligned_realloc").orElse(MemorySegment.NULL);
                if (!segAlignedRealloc.equals(MemorySegment.NULL)) {
                    mhAlignedRealloc = downcallCriticalOrStandard(linker, segAlignedRealloc,
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                // 7. void scalable_aligned_free(void* ptr)
                MemorySegment segAlignedFree = lookup.find("scalable_aligned_free").orElse(MemorySegment.NULL);
                if (!segAlignedFree.equals(MemorySegment.NULL)) {
                    addrAlignedFree = segAlignedFree.address();
                    mhAlignedFree = downcallCriticalOrStandard(linker, segAlignedFree,
                            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                // 8. void* tbb_cache_aligned_allocate(size_t size)
                MemorySegment segCacheAlloc = lookup.find("tbb_cache_aligned_allocate").orElse(MemorySegment.NULL);
                if (!segCacheAlloc.equals(MemorySegment.NULL)) {
                    addrCacheAlloc = segCacheAlloc.address();
                    mhCacheAlloc = downcallCriticalOrStandard(linker, segCacheAlloc,
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                // 9. void tbb_cache_aligned_deallocate(void* ptr)
                MemorySegment segCacheFree = lookup.find("tbb_cache_aligned_deallocate").orElse(MemorySegment.NULL);
                if (!segCacheFree.equals(MemorySegment.NULL)) {
                    addrCacheFree = segCacheFree.address();
                    mhCacheFree = downcallCriticalOrStandard(linker, segCacheFree,
                            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                // 10. size_t scalable_msize(void* ptr)
                MemorySegment segMsize = lookup.find("scalable_msize").orElse(MemorySegment.NULL);
                if (!segMsize.equals(MemorySegment.NULL)) {
                    mhMsize = downcallCriticalOrStandard(linker, segMsize,
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                // 11. size_t tbb_cache_line_size()
                try {
                    long cls = TBBNative.tbb_cache_line_size();
                    if (cls >= 32L && cls <= 256L && (cls & (cls - 1L)) == 0L) {
                        cacheLineSize = cls;
                    }
                } catch (Throwable ignored) {}

                // 12. NUMA interleaved allocation (tbbbind_2_5_embedded)
                numaInterleavedAvail = lookup.find("tbb_numa_allocate_interleaved").isPresent()
                        && lookup.find("tbb_numa_deallocate_interleaved").isPresent();

                avail = (mhMalloc != null && mhFree != null);

                // Configure Intel oneTBB hardware slab modes honoring -Djz.mem.* user/advisor overrides:
                // - Enable 2MB OS Huge Pages
                // - Set huge-object threshold (-Djz.mem.tbbHugeThresholdKb, default 64 KB)
                // - Set soft heap limit (-Djz.mem.tbbSoftLimitMb, default 4096 MB)
                if (avail) {
                    long hugeBytes = parsePositiveSysPropBytes("jz.mem.tbbHugeThresholdKb", 1024L, DEFAULT_HUGE_SIZE_THRESHOLD);
                    long softLimitBytes = parsePositiveSysPropBytes("jz.mem.tbbSoftLimitMb", 1024L * 1024L, DEFAULT_SOFT_HEAP_LIMIT);
                    configuredHugeThresholdBytes = hugeBytes;
                    configuredSoftHeapLimitBytes = softLimitBytes;
                    try {
                        TBBNative.scalable_allocation_mode(TBBNative.TBBMALLOC_USE_HUGE_PAGES(), 1L);
                        TBBNative.scalable_allocation_mode(TBBNative.TBBMALLOC_SET_HUGE_SIZE_THRESHOLD(), hugeBytes);
                        TBBNative.scalable_allocation_mode(TBBNative.TBBMALLOC_SET_SOFT_HEAP_LIMIT(), softLimitBytes);
                    } catch (Throwable ignored) {}
                }
            } catch (Throwable t) {
                avail = false;
            }
        }

        ADDR_MALLOC = addrMalloc;
        ADDR_CALLOC = addrCalloc;
        ADDR_REALLOC = addrRealloc;
        ADDR_FREE = addrFree;
        ADDR_ALIGNED_MALLOC = addrAlignedMalloc;
        ADDR_ALIGNED_FREE = addrAlignedFree != 0L ? addrAlignedFree : addrFree;
        ADDR_CACHE_ALIGNED_ALLOC = addrCacheAlloc;
        ADDR_CACHE_ALIGNED_FREE = addrCacheFree;

        MH_MALLOC_CRITICAL = mhMalloc;
        MH_CALLOC_CRITICAL = mhCalloc;
        MH_REALLOC_CRITICAL = mhRealloc;
        MH_FREE_CRITICAL = mhFree;
        MH_ALIGNED_MALLOC_CRITICAL = mhAlignedMalloc;
        MH_ALIGNED_REALLOC_CRITICAL = mhAlignedRealloc;
        MH_ALIGNED_FREE_CRITICAL = mhAlignedFree != null ? mhAlignedFree : mhFree;
        MH_CACHE_ALIGNED_ALLOC_CRITICAL = mhCacheAlloc;
        MH_CACHE_ALIGNED_FREE_CRITICAL = mhCacheFree;
        MH_MSIZE_CRITICAL = mhMsize;
        CPU_CACHE_LINE_SIZE = cacheLineSize;
        OS_PAGE_SIZE = detectOsPageSize();
        AVAILABLE = avail;
        CRITICAL_ACTIVE = crit;
        NUMA_INTERLEAVED_AVAILABLE = numaInterleavedAvail;
        boolean heapCritOk = false;
        try {
            Linker.Option.critical(true);
            heapCritOk = true;
        } catch (Throwable ignored) {
        }
        HEAP_CRITICAL_PINNING_SUPPORTED = heapCritOk;

        // C11 aligned_alloc(size_t alignment, size_t size) ABI bridge stub for C callers (e.g., LibSTB)
        if (avail && mhAlignedMalloc != null) {
            try {
                MethodHandle bridgeTarget = MethodHandles.lookup().findStatic(
                        TbbAllocator.class,
                        "c11AlignedAllocBridge",
                        MethodType.methodType(long.class, long.class, long.class)
                );
                MemorySegment stub = linker.upcallStub(
                        bridgeTarget,
                        FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                        Arena.global()
                );
                addrC11Stub = stub.address();
            } catch (Throwable t) {
                addrC11Stub = addrAlignedMalloc;
            }
        }
        ADDR_C11_ALIGNED_ALLOC_STUB = addrC11Stub;
    }

    private TbbAllocator() {}

    private static MethodHandle downcallCriticalOrStandard(
            Linker linker, MemorySegment symbol, FunctionDescriptor desc, Linker.Option criticalOpt) {
        try {
            return linker.downcallHandle(symbol, desc, criticalOpt);
        } catch (Throwable t) {
            return linker.downcallHandle(symbol, desc);
        }
    }

    /**
     * C11 {@code aligned_alloc(size_t alignment, size_t size)} -> Intel TBB {@code scalable_aligned_malloc(size, alignment)}.
     */
    private static long c11AlignedAllocBridge(long alignment, long size) {
        return alignedMallocRaw(size, alignment);
    }

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    public static boolean isCriticalActive() {
        return CRITICAL_ACTIVE;
    }

    /**
     * Returns {@code true} when Java 25 Panama {@code Linker.Option.critical(true)} heap-array pinning
     * ({@code MemorySegment.ofArray(...)}) is supported for zero-copy C-ABI calls.
     */
    public static boolean isHeapPinningCriticalSupported() {
        return HEAP_CRITICAL_PINNING_SUPPORTED;
    }

    public static long getConfiguredSoftHeapLimitBytes() {
        return configuredSoftHeapLimitBytes;
    }

    public static long getConfiguredHugeThresholdBytes() {
        return configuredHugeThresholdBytes;
    }

    /**
     * Dynamically updates {@code TBBMALLOC_SET_SOFT_HEAP_LIMIT} at runtime.
     */
    public static boolean setSoftHeapLimitBytes(long limitBytes) {
        if (!AVAILABLE || limitBytes <= 0L) return false;
        try {
            TBBNative.scalable_allocation_mode(TBBNative.TBBMALLOC_SET_SOFT_HEAP_LIMIT(), limitBytes);
            configuredSoftHeapLimitBytes = limitBytes;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static long parsePositiveSysPropBytes(String propName, long unitMultiplier, long fallbackBytes) {
        String raw = System.getProperty(propName);
        if (raw == null || raw.isBlank()) return fallbackBytes;
        try {
            long val = Long.parseLong(raw.trim());
            if (val > 0L) {
                return Math.multiplyExact(val, unitMultiplier);
            }
        } catch (Throwable ignored) {
        }
        return fallbackBytes;
    }

    /**
     * Returns {@code true} if native oneTBB NUMA-interleaved allocation
     * ({@code tbb_numa_allocate_interleaved} / {@code tbb_numa_deallocate_interleaved},
     * backed by {@code tbbbind_2_5_embedded}) is available in {@code libtbb_java_bridge}.
     */
    public static boolean isNumaInterleavedAvailable() {
        return NUMA_INTERLEAVED_AVAILABLE;
    }

    public static long getCacheLineSize() {
        return CPU_CACHE_LINE_SIZE;
    }

    public static long getTotalAllocCalls() {
        return TOTAL_ALLOC_CALLS.sum();
    }

    public static long getTotalFreeCalls() {
        return TOTAL_FREE_CALLS.sum();
    }

    public static long getTotalRequestedBytes() {
        return TOTAL_REQUESTED_BYTES.sum();
    }

    // =========================================================================
    // Native Function Pointers (for C-level direct calls)
    // =========================================================================

    public static long getMallocAddress() {
        return ADDR_MALLOC;
    }

    public static long getCallocAddress() {
        return ADDR_CALLOC;
    }

    public static long getReallocAddress() {
        return ADDR_REALLOC;
    }

    public static long getFreeAddress() {
        return ADDR_FREE;
    }

    public static long getAlignedAllocAddress() {
        return ADDR_C11_ALIGNED_ALLOC_STUB != 0L ? ADDR_C11_ALIGNED_ALLOC_STUB : ADDR_ALIGNED_MALLOC;
    }

    public static long getAlignedFreeAddress() {
        return ADDR_ALIGNED_FREE;
    }

    public static long getCacheAlignedAllocAddress() {
        return ADDR_CACHE_ALIGNED_ALLOC;
    }

    public static long getCacheAlignedFreeAddress() {
        return ADDR_CACHE_ALIGNED_FREE;
    }

    // =========================================================================
    // C2-Critical Zero-Boxing Raw Primitive Address Operations
    // =========================================================================

    public static long mallocRaw(long byteSize) {
        long actualSize = byteSize > 0L ? byteSize : 1L;
        if (!AVAILABLE || MH_MALLOC_CRITICAL == null) {
            return TBBNative.scalable_malloc(actualSize).address();
        }
        try {
            TOTAL_ALLOC_CALLS.increment();
            TOTAL_REQUESTED_BYTES.add(actualSize);
            return (long) MH_MALLOC_CRITICAL.invokeExact(actualSize);
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static long callocRaw(long num, long size) {
        long actualNum = num > 0L ? num : 1L;
        long actualSize = size > 0L ? size : 1L;
        if (!AVAILABLE || MH_CALLOC_CRITICAL == null) {
            return TBBNative.scalable_calloc(actualNum, actualSize).address();
        }
        try {
            TOTAL_ALLOC_CALLS.increment();
            TOTAL_REQUESTED_BYTES.add(actualNum * actualSize);
            return (long) MH_CALLOC_CRITICAL.invokeExact(actualNum, actualSize);
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static long reallocRaw(long ptr, long newSize) {
        if (ptr == 0L) {
            return mallocRaw(newSize);
        }
        if (newSize == 0L) {
            freeRaw(ptr);
            return 0L;
        }
        if (!AVAILABLE || MH_REALLOC_CRITICAL == null) {
            return TBBNative.scalable_realloc(MemorySegment.ofAddress(ptr), newSize).address();
        }
        try {
            TOTAL_ALLOC_CALLS.increment();
            TOTAL_REQUESTED_BYTES.add(newSize);
            return (long) MH_REALLOC_CRITICAL.invokeExact(ptr, newSize);
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static void freeRaw(long ptr) {
        if (ptr == 0L) return;
        if (!AVAILABLE || MH_FREE_CRITICAL == null) {
            try {
                TBBNative.scalable_free(MemorySegment.ofAddress(ptr));
            } catch (Throwable ignored) {}
            return;
        }
        try {
            TOTAL_FREE_CALLS.increment();
            MH_FREE_CRITICAL.invokeExact(ptr);
        } catch (Throwable ignored) {}
    }

    public static long alignedMallocRaw(long byteSize, long alignment) {
        long actualSize = byteSize > 0L ? byteSize : 1L;
        long actualAlign = normalizeAlignment(alignment);
        if (!AVAILABLE || MH_ALIGNED_MALLOC_CRITICAL == null) {
            return mallocRaw(actualSize);
        }
        try {
            TOTAL_ALLOC_CALLS.increment();
            TOTAL_REQUESTED_BYTES.add(actualSize);
            return (long) MH_ALIGNED_MALLOC_CRITICAL.invokeExact(actualSize, actualAlign);
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static long alignedReallocRaw(long ptr, long byteSize, long alignment) {
        if (ptr == 0L) {
            return alignedMallocRaw(byteSize, alignment);
        }
        if (byteSize == 0L) {
            alignedFreeRaw(ptr);
            return 0L;
        }
        long actualAlign = normalizeAlignment(alignment);
        if (!AVAILABLE || MH_ALIGNED_REALLOC_CRITICAL == null) {
            return reallocRaw(ptr, byteSize);
        }
        try {
            TOTAL_ALLOC_CALLS.increment();
            TOTAL_REQUESTED_BYTES.add(byteSize);
            return (long) MH_ALIGNED_REALLOC_CRITICAL.invokeExact(ptr, byteSize, actualAlign);
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static void alignedFreeRaw(long ptr) {
        if (ptr == 0L) return;
        if (!AVAILABLE || MH_ALIGNED_FREE_CRITICAL == null) {
            freeRaw(ptr);
            return;
        }
        try {
            TOTAL_FREE_CALLS.increment();
            MH_ALIGNED_FREE_CRITICAL.invokeExact(ptr);
        } catch (Throwable t) {
            freeRaw(ptr);
        }
    }

    /**
     * Allocates memory aligned to the CPU's L1/L2 hardware cache-line boundary via
     * {@code tbb_cache_aligned_allocate}, eliminating false sharing across threads.
     */
    public static long cacheAlignedMallocRaw(long byteSize) {
        long actualSize = byteSize > 0L ? byteSize : 1L;
        if (!AVAILABLE || MH_CACHE_ALIGNED_ALLOC_CRITICAL == null) {
            return alignedMallocRaw(actualSize, CPU_CACHE_LINE_SIZE);
        }
        try {
            TOTAL_ALLOC_CALLS.increment();
            TOTAL_REQUESTED_BYTES.add(actualSize);
            return (long) MH_CACHE_ALIGNED_ALLOC_CRITICAL.invokeExact(actualSize);
        } catch (Throwable t) {
            return alignedMallocRaw(actualSize, CPU_CACHE_LINE_SIZE);
        }
    }

    /**
     * Frees memory previously allocated by {@link #cacheAlignedMallocRaw(long)} via
     * {@code tbb_cache_aligned_deallocate}.
     */
    public static void cacheAlignedFreeRaw(long ptr) {
        if (ptr == 0L) return;
        if (!AVAILABLE || MH_CACHE_ALIGNED_FREE_CRITICAL == null) {
            alignedFreeRaw(ptr);
            return;
        }
        try {
            TOTAL_FREE_CALLS.increment();
            MH_CACHE_ALIGNED_FREE_CRITICAL.invokeExact(ptr);
        } catch (Throwable t) {
            alignedFreeRaw(ptr);
        }
    }

    public static long msizeRaw(long ptr) {
        if (ptr == 0L || !AVAILABLE || MH_MSIZE_CRITICAL == null) {
            return 0L;
        }
        try {
            return (long) MH_MSIZE_CRITICAL.invokeExact(ptr);
        } catch (Throwable t) {
            return 0L;
        }
    }

    // =========================================================================
    // Intel oneTBB Hardware Slab & Cache Control Modes
    // =========================================================================

    /**
     * Configures Intel tbbmalloc soft heap limit in bytes. Above this limit,
     * tbbmalloc eagerly releases unused slabs back to the OS kernel.
     */
    public static int setSoftHeapLimit(long maxBytes) {
        try {
            return TBBNative.scalable_allocation_mode(TBBNative.TBBMALLOC_SET_SOFT_HEAP_LIMIT(), maxBytes);
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * Configures Intel tbbmalloc huge object size threshold in bytes.
     */
    public static int setHugeSizeThreshold(long thresholdBytes) {
        try {
            return TBBNative.scalable_allocation_mode(TBBNative.TBBMALLOC_SET_HUGE_SIZE_THRESHOLD(), thresholdBytes);
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * Releases unused thread-local caches in Intel tbbmalloc back to the global pool.
     */
    public static int cleanThreadBuffers() {
        try {
            return TBBNative.scalable_allocation_command(TBBNative.TBBMALLOC_CLEAN_THREAD_BUFFERS(), MemorySegment.NULL);
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * Releases all unused internal caches in Intel tbbmalloc back to the OS.
     */
    public static int cleanAllBuffers() {
        try {
            return TBBNative.scalable_allocation_command(TBBNative.TBBMALLOC_CLEAN_ALL_BUFFERS(), MemorySegment.NULL);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static long detectOsPageSize() {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(java.util.Locale.ROOT);
        if (os.contains("mac") && (arch.contains("aarch64") || arch.contains("arm64"))) {
            return 16384L;
        }
        return 4096L;
    }

    private static long normalizeAlignment(long alignment) {
        if (alignment <= 8L) {
            return 8L;
        }
        if ((alignment & (alignment - 1L)) != 0L) {
            return Long.highestOneBit(alignment - 1L) << 1;
        }
        return alignment;
    }

    /**
     * Intel oneTBB {@code r1::allocate_interleaved} strictly requires {@code alignment % page_size == 0}
     * (virtual memory page-interleaving granularity). Rounds any smaller or non-page-multiple alignment
     * upward to a valid power-of-two multiple of {@link #OS_PAGE_SIZE}.
     */
    private static long normalizeNumaPageAlignment(long alignment) {
        long minAlign = OS_PAGE_SIZE;
        if (alignment <= minAlign) {
            return minAlign;
        }
        long pow2 = normalizeAlignment(alignment);
        return (pow2 % minAlign == 0L) ? pow2 : ((pow2 + minAlign - 1L) / minAlign) * minAlign;
    }

    // =========================================================================
    // Panama FFM MemorySegment Operations
    // =========================================================================

    public static MemorySegment allocate(long byteSize) {
        long ptr = mallocRaw(byteSize);
        if (ptr == 0L) {
            throw new OutOfMemoryError("scalable_malloc failed to allocate " + byteSize + " bytes");
        }
        return MemorySegment.ofAddress(ptr).reinterpret(byteSize);
    }

    public static MemorySegment allocateCalloc(long num, long size) {
        long ptr = callocRaw(num, size);
        if (ptr == 0L) {
            throw new OutOfMemoryError("scalable_calloc failed to allocate " + num + " * " + size + " bytes");
        }
        return MemorySegment.ofAddress(ptr).reinterpret(Math.multiplyExact(num, size));
    }

    public static MemorySegment allocateAligned(long byteSize, long alignment) {
        long ptr = alignedMallocRaw(byteSize, alignment);
        if (ptr == 0L) {
            throw new OutOfMemoryError("scalable_aligned_malloc failed for " + byteSize + " bytes (align " + alignment + ")");
        }
        return MemorySegment.ofAddress(ptr).reinterpret(byteSize);
    }

    public static MemorySegment allocateCacheAligned(long byteSize) {
        long ptr = cacheAlignedMallocRaw(byteSize);
        if (ptr == 0L) {
            throw new OutOfMemoryError("tbb_cache_aligned_allocate failed for " + byteSize + " bytes");
        }
        return MemorySegment.ofAddress(ptr).reinterpret(byteSize);
    }

    public static void free(MemorySegment segment) {
        if (segment == null || segment.equals(MemorySegment.NULL)) return;
        freeRaw(segment.address());
    }

    public static void freeAligned(MemorySegment segment) {
        if (segment == null || segment.equals(MemorySegment.NULL)) return;
        alignedFreeRaw(segment.address());
    }

    public static void freeCacheAligned(MemorySegment segment) {
        if (segment == null || segment.equals(MemorySegment.NULL)) return;
        cacheAlignedFreeRaw(segment.address());
    }

    public static MemorySegment reallocate(MemorySegment segment, long newSize) {
        if (segment == null || segment.equals(MemorySegment.NULL)) {
            return allocate(newSize);
        }
        long newPtr = reallocRaw(segment.address(), newSize);
        if (newPtr == 0L && newSize > 0L) {
            throw new OutOfMemoryError("scalable_realloc failed to resize to " + newSize + " bytes");
        }
        return newPtr == 0L ? MemorySegment.NULL : MemorySegment.ofAddress(newPtr).reinterpret(newSize);
    }

    public static long getUsableSize(MemorySegment segment) {
        if (segment == null || segment.equals(MemorySegment.NULL)) {
            return 0L;
        }
        return msizeRaw(segment.address());
    }

    // =========================================================================
    // NUMA-Interleaved Memory Allocation (tbbbind_2_5_embedded)
    // =========================================================================

    /**
     * Allocates {@code byteSize} bytes interleaved across all system NUMA nodes via
     * {@code tbb_numa_allocate_interleaved}. Must be freed via {@link #freeNumaInterleavedRaw(long, long)}.
     */
    public static long allocateNumaInterleavedRaw(long byteSize, long alignment) {
        return allocateNumaInterleavedRaw(byteSize, alignment, null);
    }

    /**
     * Allocates {@code byteSize} bytes interleaved across the specified {@code numaNodes}
     * (or all NUMA nodes when {@code numaNodes == null || numaNodes.length == 0}).
     * Must be freed via {@link #freeNumaInterleavedRaw(long, long)}.
     */
    public static long allocateNumaInterleavedRaw(long byteSize, long alignment, int[] numaNodes) {
        if (byteSize <= 0L) return 0L;
        long actualAlign = normalizeNumaPageAlignment(alignment);
        if (!NUMA_INTERLEAVED_AVAILABLE) {
            return alignedMallocRaw(byteSize, actualAlign);
        }
        try {
            MemorySegment ptr;
            if (numaNodes != null && numaNodes.length > 0) {
                try (Arena local = TbbArena.ofConfined()) {
                    MemorySegment nodesSeg = local.allocate((long) numaNodes.length * 4L, 4L);
                    MemorySegment.copy(numaNodes, 0, nodesSeg, ValueLayout.JAVA_INT, 0L, numaNodes.length);
                    ptr = TBBNative.tbb_numa_allocate_interleaved(byteSize, actualAlign, nodesSeg, numaNodes.length);
                }
            } else {
                ptr = TBBNative.tbb_numa_allocate_interleaved(byteSize, actualAlign, MemorySegment.NULL, 0L);
            }
            if (ptr == null || ptr.equals(MemorySegment.NULL)) {
                return 0L;
            }
            TOTAL_ALLOC_CALLS.increment();
            TOTAL_REQUESTED_BYTES.add(byteSize);
            return ptr.address();
        } catch (Throwable t) {
            return 0L;
        }
    }

    /**
     * Releases memory previously allocated by {@link #allocateNumaInterleavedRaw(long, long, int[])}.
     */
    public static void freeNumaInterleavedRaw(long ptr, long byteSize) {
        if (ptr == 0L) return;
        if (!NUMA_INTERLEAVED_AVAILABLE) {
            alignedFreeRaw(ptr);
            return;
        }
        try {
            TOTAL_FREE_CALLS.increment();
            TBBNative.tbb_numa_deallocate_interleaved(MemorySegment.ofAddress(ptr), Math.max(0L, byteSize));
        } catch (Throwable ignored) {
        }
    }

    /**
     * Allocates an unmanaged NUMA-interleaved {@link MemorySegment} across all NUMA nodes.
     * Release via {@link #freeNumaInterleaved(MemorySegment)}.
     */
    public static MemorySegment allocateNumaInterleaved(long byteSize, long alignment) {
        return allocateNumaInterleaved(byteSize, alignment, null);
    }

    /**
     * Allocates an unmanaged NUMA-interleaved {@link MemorySegment} across {@code numaNodes}.
     * Release via {@link #freeNumaInterleaved(MemorySegment)}.
     */
    public static MemorySegment allocateNumaInterleaved(long byteSize, long alignment, int[] numaNodes) {
        if (byteSize < 0L) {
            throw new IllegalArgumentException("byteSize must be >= 0, got " + byteSize);
        }
        if (byteSize == 0L) {
            return MemorySegment.NULL;
        }
        long ptr = allocateNumaInterleavedRaw(byteSize, alignment, numaNodes);
        if (ptr == 0L) {
            throw new OutOfMemoryError("tbb_numa_allocate_interleaved failed for " + byteSize + " bytes (align " + alignment + ")");
        }
        return MemorySegment.ofAddress(ptr).reinterpret(byteSize);
    }

    /**
     * Allocates a lifetime-scoped NUMA-interleaved {@link MemorySegment} automatically released
     * when {@code scope} closes.
     */
    public static MemorySegment allocateNumaInterleaved(long byteSize, long alignment, int[] numaNodes, Arena scope) {
        if (scope == null) {
            return allocateNumaInterleaved(byteSize, alignment, numaNodes);
        }
        if (byteSize < 0L) {
            throw new IllegalArgumentException("byteSize must be >= 0, got " + byteSize);
        }
        if (byteSize == 0L) {
            return MemorySegment.NULL;
        }
        long ptr = allocateNumaInterleavedRaw(byteSize, alignment, numaNodes);
        if (ptr == 0L) {
            throw new OutOfMemoryError("tbb_numa_allocate_interleaved failed for " + byteSize + " bytes (align " + alignment + ")");
        }
        return MemorySegment.ofAddress(ptr).reinterpret(byteSize, scope, seg -> freeNumaInterleavedRaw(seg.address(), byteSize));
    }

    /**
     * Releases an unmanaged {@link MemorySegment} allocated via {@link #allocateNumaInterleaved(long, long, int[])}.
     */
    public static void freeNumaInterleaved(MemorySegment segment) {
        if (segment == null || segment.equals(MemorySegment.NULL)) return;
        freeNumaInterleavedRaw(segment.address(), segment.byteSize());
    }
}
