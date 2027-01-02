package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.tbb.*;
import net.chiretallyn.tbb.callbacks.tbb_for_body_1d_fn_t;
import net.chiretallyn.tbb.callbacks.tbb_for_body_2d_fn_t;
import net.chiretallyn.tbb.callbacks.tbb_for_body_3d_fn_t;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * High-Performance Intel oneTBB Parallel Algorithms Suite.
 * <p>
 * Implements CPU cache-aligned, work-stealing parallel execution primitives:
 * <ul>
 *   <li><b>Parallel Iteration:</b> 1D, 2D, and 3D ranges, index-based loops, and parallel foreach</li>
 *   <li><b>Parallel Reduction:</b> Custom binary operations and hardware-accelerated sum, min, and max for primitives</li>
 *   <li><b>Parallel Sorting:</b> Native C++ {@code tbb::parallel_sort} for int32, int64, float, and double buffers</li>
 *   <li><b>Parallel Prefix Scan:</b> Inclusive scan prefix summation for physics and chunk meshes</li>
 *   <li><b>Parallel Invoke:</b> Concurrent multi-branch task fork-join execution</li>
 * </ul>
 */
public final class TbbParallel {

    private static final Logger LOGGER = Logger.getLogger(TbbParallel.class.getName());

    @FunctionalInterface
    public interface Range1DConsumer {
        void accept(long start, long end);
    }

    @FunctionalInterface
    public interface Range2DConsumer {
        void accept(long rStart, long rEnd, long cStart, long cEnd);
    }

    @FunctionalInterface
    public interface Range3DConsumer {
        void accept(long xStart, long xEnd, long yStart, long yEnd, long zStart, long zEnd);
    }

    // Zero-boxing lock-free dispatch slot table (C2 hot path; overflow map only if >4096 concurrent parallel loops)
    private static final int FAST_SLOT_COUNT = 4096;
    private static final int FAST_SLOT_MASK = FAST_SLOT_COUNT - 1;
    private static final AtomicReferenceArray<Object> FAST_DISPATCH_SLOTS = new AtomicReferenceArray<>(FAST_SLOT_COUNT);
    private static final AtomicInteger FAST_SLOT_CURSOR = new AtomicInteger(0);
    private static final AtomicLong OVERFLOW_ID_GEN = new AtomicLong(FAST_SLOT_COUNT + 1L);
    private static final ConcurrentHashMap<Long, Object> OVERFLOW_REGISTRY = new ConcurrentHashMap<>(64);

    // Pure-native C++ critical fast-path handles (Score 6/10: zero JVM upcalls, primitive long ptrs, no safepoint poll)
    private static final Linker LINKER = Linker.nativeLinker();
    private static final Linker.Option CRITICAL = Linker.Option.critical(false);
    private static final MethodHandle MH_SORT_I32;
    private static final MethodHandle MH_SORT_I32_DESC;
    private static final MethodHandle MH_SORT_I64;
    private static final MethodHandle MH_SORT_F32;
    private static final MethodHandle MH_SORT_F64;
    private static final MethodHandle MH_SUM_I64;
    private static final MethodHandle MH_SUM_F64;
    private static final MethodHandle MH_MIN_I64;
    private static final MethodHandle MH_MAX_I64;
    private static final MethodHandle MH_SCAN_I64;
    private static final MethodHandle MH_SCAN_F64;

    // Static Panama Upcall Stubs (single allocation per JVM lifetime)
    private static final MemorySegment FOR_1D_STUB;
    private static final MemorySegment FOR_2D_STUB;
    private static final MemorySegment FOR_3D_STUB;
    // Permanent global TBB worker observer: runs ALL native TBB workers at HighQoS + BELOW_NORMAL (-1)
    // across all logical compute cores (hardware-agnostic via CpuArchitecture) so CPU stays flat at ~100%
    // max throughput while Render Thread (+1), Server Thread, Audio, and GPU Driver preempt instantly (<0.1ms)!
    @SuppressWarnings("unused")
    private static final TbbObserver GLOBAL_WORKER_OBSERVER;

    static {
        TbbLoader.ensureLoaded();
        if (TbbLoader.isLoaded()) {
            TbbObserver globalObs = null;
            try {
                globalObs = new TbbObserver(
                        MemorySegment.NULL,
                        isWorker -> {
                            // Only apply the default yielding compute role when no explicit arena-scoped
                            // role observer is active on this worker (prevents clobbering PHYSICS/DH/AUDIO/RENDER).
                            if (isWorker && !CpuThreadScheduler.hasActiveArenaRole()) {
                                CpuThreadScheduler.applyTbbWorkerMaxThroughputYieldingRole();
                            }
                        },
                        null);
                globalObs.observe(true);
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[TbbParallel] Global TBB worker priority observer fallback", t);
            }
            GLOBAL_WORKER_OBSERVER = globalObs;
            FunctionDescriptor descVoidPtrLong = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
            FunctionDescriptor descLongPtrLong = FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
            FunctionDescriptor descDoublePtrLong = FunctionDescriptor.of(ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
            FunctionDescriptor descScanPtrPtrLong = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);

            MH_SORT_I32 = bindCriticalOrNull(TBBNative.tbb_parallel_sort_int32$address(), descVoidPtrLong);
            MH_SORT_I32_DESC = bindCriticalOrNull(TBBNative.tbb_parallel_sort_int32_desc$address(), descVoidPtrLong);
            MH_SORT_I64 = bindCriticalOrNull(TBBNative.tbb_parallel_sort_int64$address(), descVoidPtrLong);
            MH_SORT_F32 = bindCriticalOrNull(TBBNative.tbb_parallel_sort_float$address(), descVoidPtrLong);
            MH_SORT_F64 = bindCriticalOrNull(TBBNative.tbb_parallel_sort_double$address(), descVoidPtrLong);
            MH_SUM_I64 = bindCriticalOrNull(TBBNative.tbb_parallel_sum_int64$address(), descLongPtrLong);
            MH_SUM_F64 = bindCriticalOrNull(TBBNative.tbb_parallel_sum_double$address(), descDoublePtrLong);
            MH_MIN_I64 = bindCriticalOrNull(TBBNative.tbb_parallel_min_int64$address(), descLongPtrLong);
            MH_MAX_I64 = bindCriticalOrNull(TBBNative.tbb_parallel_max_int64$address(), descLongPtrLong);
            MH_SCAN_I64 = bindCriticalOrNull(TBBNative.tbb_parallel_inclusive_scan_sum_int64$address(), descScanPtrPtrLong);
            MH_SCAN_F64 = bindCriticalOrNull(TBBNative.tbb_parallel_inclusive_scan_sum_double$address(), descScanPtrPtrLong);

            FOR_1D_STUB = tbb_for_body_1d_fn_t.allocate((start, end, userData) -> {
                Object callback = lookupDispatch(userData.address());
                if (callback instanceof Range1DConsumer r1) {
                    try {
                        r1.accept(start, end);
                    } catch (Throwable t) {
                        LOGGER.log(Level.SEVERE, "[TbbParallel] Error in 1D parallel loop body", t);
                    }
                }
            }, Arena.global());

            FOR_2D_STUB = tbb_for_body_2d_fn_t.allocate((rStart, rEnd, cStart, cEnd, userData) -> {
                Object callback = lookupDispatch(userData.address());
                if (callback instanceof Range2DConsumer r2) {
                    try {
                        r2.accept(rStart, rEnd, cStart, cEnd);
                    } catch (Throwable t) {
                        LOGGER.log(Level.SEVERE, "[TbbParallel] Error in 2D parallel loop body", t);
                    }
                }
            }, Arena.global());

            FOR_3D_STUB = tbb_for_body_3d_fn_t.allocate((xStart, xEnd, yStart, yEnd, zStart, zEnd, userData) -> {
                Object callback = lookupDispatch(userData.address());
                if (callback instanceof Range3DConsumer r3) {
                    try {
                        r3.accept(xStart, xEnd, yStart, yEnd, zStart, zEnd);
                    } catch (Throwable t) {
                        LOGGER.log(Level.SEVERE, "[TbbParallel] Error in 3D parallel loop body", t);
                    }
                }
            }, Arena.global());
        } else {
            MH_SORT_I32 = null;
            MH_SORT_I32_DESC = null;
            MH_SORT_I64 = null;
            MH_SORT_F32 = null;
            MH_SORT_F64 = null;
            MH_SUM_I64 = null;
            MH_SUM_F64 = null;
            MH_MIN_I64 = null;
            MH_MAX_I64 = null;
            MH_SCAN_I64 = null;
            MH_SCAN_F64 = null;
            FOR_1D_STUB = MemorySegment.NULL;
            FOR_2D_STUB = MemorySegment.NULL;
            FOR_3D_STUB = MemorySegment.NULL;
            GLOBAL_WORKER_OBSERVER = null;
        }
    }

    private static MethodHandle bindCriticalOrNull(MemorySegment addr, FunctionDescriptor desc) {
        if (addr == null || addr.equals(MemorySegment.NULL) || addr.address() == 0L) return null;
        try {
            return LINKER.downcallHandle(addr, desc, CRITICAL);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long registerDispatch(Object consumer) {
        int base = FAST_SLOT_CURSOR.getAndIncrement();
        for (int probe = 0; probe < 16; probe++) {
            int idx = (base + probe) & FAST_SLOT_MASK;
            if (FAST_DISPATCH_SLOTS.compareAndSet(idx, null, consumer)) {
                return (long) idx + 1L;
            }
        }
        long id = OVERFLOW_ID_GEN.getAndIncrement();
        OVERFLOW_REGISTRY.put(id, consumer);
        return id;
    }

    private static Object lookupDispatch(long id) {
        if (id >= 1L && id <= FAST_SLOT_COUNT) {
            return FAST_DISPATCH_SLOTS.get((int) (id - 1L));
        }
        return OVERFLOW_REGISTRY.get(id);
    }

    private static void releaseDispatch(long id, Object expected) {
        if (id >= 1L && id <= FAST_SLOT_COUNT) {
            FAST_DISPATCH_SLOTS.compareAndSet((int) (id - 1L), expected, null);
        } else {
            OVERFLOW_REGISTRY.remove(id);
        }
    }

    private TbbParallel() {}

    // =========================================================================
    // 1D Parallel For
    // =========================================================================

    /**
     * Executes a parallel loop over the range {@code [start, end)} in parallel blocks.
     */
    public static void parallelForBlocked(long start, long end, long step, Range1DConsumer consumer) {
        if (end <= start) return;
        if (!TbbLoader.isLoaded()) {
            consumer.accept(start, end);
            return;
        }

        long id = registerDispatch(consumer);
        try {
            TBBNative.tbb_parallel_for_1d(start, end, Math.max(1, step), FOR_1D_STUB, MemorySegment.ofAddress(id));
        } finally {
            releaseDispatch(id, consumer);
        }
    }

    /**
     * Point-wise parallel loop over each index {@code i} from {@code start} to {@code end - 1}.
     */
    public static void parallelFor(long start, long end, LongConsumer action) {
        if (end <= start) return;
        long grain = Math.max(1, (end - start) / (CpuArchitecture.getLogicalCores() * 4L));
        parallelForBlocked(start, end, grain, (s, e) -> {
            for (long i = s; i < e; i++) {
                action.accept(i);
            }
        });
    }

    /**
     * SIMD-lane &amp; cacheline-aligned parallel range loop tailored to the host's active ISA tier
     * (AVX10.2 / AVX-512 / AVX2+FMA+BMI2 / SSE4.2 / ARM64 NEON / SVE2 / SME2).
     * Rounds chunk boundaries to multiples of {@code floatLanes * 16} to prevent cross-lane splits
     * and eliminate false sharing across 64B/128B cache lines.
     */
    public static void parallelForSimdAligned(long start, long end, Range1DConsumer consumer) {
        if (end <= start) return;
        long laneQuantum = Math.max(16L, CpuArchitecture.getPreferredVectorLanesFloat() * 16L);
        long rawGrain = Math.max(laneQuantum, (end - start) / (CpuArchitecture.getLogicalCores() * 4L));
        long alignedGrain = ((rawGrain + laneQuantum - 1L) / laneQuantum) * laneQuantum;
        parallelForBlocked(start, end, alignedGrain, consumer);
    }

    // =========================================================================
    // 2D & 3D Parallel For
    // =========================================================================

    public static void parallelFor2D(long rows, long cols, Range2DConsumer consumer) {
        if (rows <= 0 || cols <= 0) return;
        if (!TbbLoader.isLoaded()) {
            consumer.accept(0, rows, 0, cols);
            return;
        }

        long rGrain = Math.max(1, rows / (CpuArchitecture.getLogicalCores() * 2L));
        long cGrain = Math.max(1, cols / 4L);

        long id = registerDispatch(consumer);
        try {
            TBBNative.tbb_parallel_for_2d(0, rows, rGrain, 0, cols, cGrain, FOR_2D_STUB, MemorySegment.ofAddress(id));
        } finally {
            releaseDispatch(id, consumer);
        }
    }

    public static void parallelFor3D(long xSize, long ySize, long zSize, Range3DConsumer consumer) {
        if (xSize <= 0 || ySize <= 0 || zSize <= 0) return;
        if (!TbbLoader.isLoaded()) {
            consumer.accept(0, xSize, 0, ySize, 0, zSize);
            return;
        }

        long xGrain = Math.max(1, xSize / 2L);
        long yGrain = Math.max(1, ySize / 2L);
        long zGrain = Math.max(1, zSize / 2L);

        long id = registerDispatch(consumer);
        try {
            TBBNative.tbb_parallel_for_3d(0, xSize, xGrain, 0, ySize, yGrain, 0, zSize, zGrain, FOR_3D_STUB, MemorySegment.ofAddress(id));
        } finally {
            releaseDispatch(id, consumer);
        }
    }

    // =========================================================================
    // Parallel For Each & Invoke
    // =========================================================================

    public static <T> void parallelForEach(T[] items, Consumer<T> action) {
        if (items == null || items.length == 0) return;
        parallelFor(0, items.length, idx -> action.accept(items[(int) idx]));
    }

    public static <T> void parallelForEach(List<T> items, Consumer<T> action) {
        if (items == null || items.isEmpty()) return;
        parallelFor(0, items.size(), idx -> action.accept(items.get((int) idx)));
    }

    public static void parallelInvoke(Runnable... tasks) {
        if (tasks == null || tasks.length == 0) return;
        if (tasks.length == 1) {
            tasks[0].run();
            return;
        }

        try (TbbTaskGroup group = new TbbTaskGroup()) {
            for (int i = 1; i < tasks.length; i++) {
                group.run(tasks[i]);
            }
            tasks[0].run();
            group.waitCompletion();
        }
    }

    // =========================================================================
    // Native Parallel Sort (int32, int64, float, double)
    // =========================================================================

    public static void sort(MemorySegment nativeSegment, long count, ValueLayout.OfInt layout) {
        if (count <= 1 || nativeSegment.equals(MemorySegment.NULL)) return;
        if (TbbLoader.isLoaded() && nativeSegment.isNative()) {
            if (MH_SORT_I32 != null) {
                try {
                    MH_SORT_I32.invokeExact(nativeSegment.address(), count);
                    return;
                } catch (Throwable ignored) {
                }
            }
            TBBNative.tbb_parallel_sort_int32(nativeSegment, count);
        }
    }

    public static void sortDesc(MemorySegment nativeSegment, long count, ValueLayout.OfInt layout) {
        if (count <= 1 || nativeSegment.equals(MemorySegment.NULL)) return;
        if (TbbLoader.isLoaded() && nativeSegment.isNative()) {
            if (MH_SORT_I32_DESC != null) {
                try {
                    MH_SORT_I32_DESC.invokeExact(nativeSegment.address(), count);
                    return;
                } catch (Throwable ignored) {
                }
            }
            TBBNative.tbb_parallel_sort_int32_desc(nativeSegment, count);
        }
    }

    public static void sort(int[] array) {
        if (array == null || array.length <= 1) return;
        if (array.length < 1024 || !TbbLoader.isLoaded()) {
            Arrays.parallelSort(array);
            return;
        }

        long byteSize = (long) array.length * Integer.BYTES;
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment seg = arena.allocate(byteSize, 64);
            MemorySegment.copy(MemorySegment.ofArray(array), 0, seg, 0, byteSize);
            if (MH_SORT_I32 != null) {
                try {
                    MH_SORT_I32.invokeExact(seg.address(), (long) array.length);
                } catch (Throwable t) {
                    TBBNative.tbb_parallel_sort_int32(seg, array.length);
                }
            } else {
                TBBNative.tbb_parallel_sort_int32(seg, array.length);
            }
            MemorySegment.copy(seg, 0, MemorySegment.ofArray(array), 0, byteSize);
        }
    }

    public static void sort(long[] array) {
        if (array == null || array.length <= 1) return;
        if (array.length < 1024 || !TbbLoader.isLoaded()) {
            Arrays.parallelSort(array);
            return;
        }

        long byteSize = (long) array.length * Long.BYTES;
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment seg = arena.allocate(byteSize, 64);
            MemorySegment.copy(MemorySegment.ofArray(array), 0, seg, 0, byteSize);
            if (MH_SORT_I64 != null) {
                try {
                    MH_SORT_I64.invokeExact(seg.address(), (long) array.length);
                } catch (Throwable t) {
                    TBBNative.tbb_parallel_sort_int64(seg, array.length);
                }
            } else {
                TBBNative.tbb_parallel_sort_int64(seg, array.length);
            }
            MemorySegment.copy(seg, 0, MemorySegment.ofArray(array), 0, byteSize);
        }
    }

    public static void sort(float[] array) {
        if (array == null || array.length <= 1) return;
        if (array.length < 1024 || !TbbLoader.isLoaded()) {
            Arrays.parallelSort(array);
            return;
        }

        long byteSize = (long) array.length * Float.BYTES;
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment seg = arena.allocate(byteSize, 64);
            MemorySegment.copy(MemorySegment.ofArray(array), 0, seg, 0, byteSize);
            if (MH_SORT_F32 != null) {
                try {
                    MH_SORT_F32.invokeExact(seg.address(), (long) array.length);
                } catch (Throwable t) {
                    TBBNative.tbb_parallel_sort_float(seg, array.length);
                }
            } else {
                TBBNative.tbb_parallel_sort_float(seg, array.length);
            }
            MemorySegment.copy(seg, 0, MemorySegment.ofArray(array), 0, byteSize);
        }
    }

    public static void sort(double[] array) {
        if (array == null || array.length <= 1) return;
        if (array.length < 1024 || !TbbLoader.isLoaded()) {
            Arrays.parallelSort(array);
            return;
        }

        long byteSize = (long) array.length * Double.BYTES;
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment seg = arena.allocate(byteSize, 64);
            MemorySegment.copy(MemorySegment.ofArray(array), 0, seg, 0, byteSize);
            if (MH_SORT_F64 != null) {
                try {
                    MH_SORT_F64.invokeExact(seg.address(), (long) array.length);
                } catch (Throwable t) {
                    TBBNative.tbb_parallel_sort_double(seg, array.length);
                }
            } else {
                TBBNative.tbb_parallel_sort_double(seg, array.length);
            }
            MemorySegment.copy(seg, 0, MemorySegment.ofArray(array), 0, byteSize);
        }
    }

    // =========================================================================
    // Native Parallel Reductions (Sum, Min, Max)
    // =========================================================================

    public static long sum(MemorySegment nativeSegment, long count, ValueLayout.OfLong layout) {
        if (count <= 0 || nativeSegment.equals(MemorySegment.NULL)) return 0L;
        if (TbbLoader.isLoaded() && nativeSegment.isNative()) {
            if (MH_SUM_I64 != null) {
                try {
                    return (long) MH_SUM_I64.invokeExact(nativeSegment.address(), count);
                } catch (Throwable ignored) {
                }
            }
            return TBBNative.tbb_parallel_sum_int64(nativeSegment, count);
        }
        long total = 0;
        for (long i = 0; i < count; i++) {
            total += nativeSegment.get(layout, i * Long.BYTES);
        }
        return total;
    }

    public static double sum(MemorySegment nativeSegment, long count, ValueLayout.OfDouble layout) {
        if (count <= 0 || nativeSegment.equals(MemorySegment.NULL)) return 0.0;
        if (TbbLoader.isLoaded() && nativeSegment.isNative()) {
            if (MH_SUM_F64 != null) {
                try {
                    return (double) MH_SUM_F64.invokeExact(nativeSegment.address(), count);
                } catch (Throwable ignored) {
                }
            }
            return TBBNative.tbb_parallel_sum_double(nativeSegment, count);
        }
        double total = 0.0;
        for (long i = 0; i < count; i++) {
            total += nativeSegment.get(layout, i * Double.BYTES);
        }
        return total;
    }

    public static long min(MemorySegment nativeSegment, long count, ValueLayout.OfLong layout) {
        if (count <= 0 || nativeSegment.equals(MemorySegment.NULL)) return Long.MAX_VALUE;
        if (TbbLoader.isLoaded() && nativeSegment.isNative()) {
            if (MH_MIN_I64 != null) {
                try {
                    return (long) MH_MIN_I64.invokeExact(nativeSegment.address(), count);
                } catch (Throwable ignored) {
                }
            }
            return TBBNative.tbb_parallel_min_int64(nativeSegment, count);
        }
        long m = Long.MAX_VALUE;
        for (long i = 0; i < count; i++) {
            m = Math.min(m, nativeSegment.get(layout, i * Long.BYTES));
        }
        return m;
    }

    public static long max(MemorySegment nativeSegment, long count, ValueLayout.OfLong layout) {
        if (count <= 0 || nativeSegment.equals(MemorySegment.NULL)) return Long.MIN_VALUE;
        if (TbbLoader.isLoaded() && nativeSegment.isNative()) {
            if (MH_MAX_I64 != null) {
                try {
                    return (long) MH_MAX_I64.invokeExact(nativeSegment.address(), count);
                } catch (Throwable ignored) {
                }
            }
            return TBBNative.tbb_parallel_max_int64(nativeSegment, count);
        }
        long m = Long.MIN_VALUE;
        for (long i = 0; i < count; i++) {
            m = Math.max(m, nativeSegment.get(layout, i * Long.BYTES));
        }
        return m;
    }

    // =========================================================================
    // Native Parallel Inclusive Scan
    // =========================================================================

    public static void scanInclusive(MemorySegment nativeSegment, long count, ValueLayout.OfLong layout) {
        if (count <= 1 || nativeSegment.equals(MemorySegment.NULL)) return;
        if (TbbLoader.isLoaded() && nativeSegment.isNative()) {
            if (MH_SCAN_I64 != null) {
                try {
                    long addr = nativeSegment.address();
                    MH_SCAN_I64.invokeExact(addr, addr, count);
                    return;
                } catch (Throwable ignored) {
                }
            }
            TBBNative.tbb_parallel_inclusive_scan_sum_int64(nativeSegment, nativeSegment, count);
        }
    }

    public static void scanInclusive(MemorySegment nativeSegment, long count, ValueLayout.OfDouble layout) {
        if (count <= 1 || nativeSegment.equals(MemorySegment.NULL)) return;
        if (TbbLoader.isLoaded() && nativeSegment.isNative()) {
            if (MH_SCAN_F64 != null) {
                try {
                    long addr = nativeSegment.address();
                    MH_SCAN_F64.invokeExact(addr, addr, count);
                    return;
                } catch (Throwable ignored) {
                }
            }
            TBBNative.tbb_parallel_inclusive_scan_sum_double(nativeSegment, nativeSegment, count);
        }
    }
}
