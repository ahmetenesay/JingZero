package net.chiretallyn.jing_zero.memory;

import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.ref.Cleaner;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hardware-Accelerated Intel oneTBB {@code tbb::memory_pool} and {@code tbb::fixed_pool} Engine.
 * <p>
 * Provides isolated, bulk-resettable native memory pools backed by {@code tbbmalloc}:
 * <ul>
 *   <li><b>{@link #createScalablePool()}:</b> Dynamic {@code tbb::memory_pool} that grows via
 *       {@code tbbmalloc} slabs and supports $O(1)$ bulk {@link #reset()} and OS page {@link #recycle()}.</li>
 *   <li><b>{@link #createFixedPool(long)}:</b> Pre-allocated fixed-size {@code tbb::fixed_pool}
 *       backed by a single cache-aligned {@code tbbmalloc} slab with zero OS syscalls during operation.</li>
 * </ul>
 */
public final class TbbMemoryPool implements SegmentAllocator, AutoCloseable {

    private static final MethodHandle MH_POOL_MALLOC_CRITICAL;
    private static final MethodHandle MH_POOL_FREE_CRITICAL;
    private static final MethodHandle MH_POOL_RESET_CRITICAL;
    private static final MethodHandle MH_POOL_RECYCLE_CRITICAL;

    static {
        TbbLoader.ensureLoaded();
        SymbolLookup lookup = TbbLoader.getLookup();
        Linker linker = Linker.nativeLinker();
        Linker.Option criticalNoHeap = Linker.Option.critical(false);

        MethodHandle mhPoolMalloc = null;
        MethodHandle mhPoolFree = null;
        MethodHandle mhPoolReset = null;
        MethodHandle mhPoolRecycle = null;

        if (lookup != null) {
            try {
                MemorySegment segPoolMalloc = lookup.find("tbb_memory_pool_malloc").orElse(MemorySegment.NULL);
                if (!segPoolMalloc.equals(MemorySegment.NULL)) {
                    mhPoolMalloc = downcallCriticalOrStandard(linker, segPoolMalloc,
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                MemorySegment segPoolFree = lookup.find("tbb_memory_pool_free").orElse(MemorySegment.NULL);
                if (!segPoolFree.equals(MemorySegment.NULL)) {
                    mhPoolFree = downcallCriticalOrStandard(linker, segPoolFree,
                            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                MemorySegment segPoolReset = lookup.find("tbb_memory_pool_reset").orElse(MemorySegment.NULL);
                if (!segPoolReset.equals(MemorySegment.NULL)) {
                    mhPoolReset = downcallCriticalOrStandard(linker, segPoolReset,
                            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG), criticalNoHeap);
                }

                MemorySegment segPoolRecycle = lookup.find("tbb_memory_pool_recycle").orElse(MemorySegment.NULL);
                if (!segPoolRecycle.equals(MemorySegment.NULL)) {
                    mhPoolRecycle = downcallCriticalOrStandard(linker, segPoolRecycle,
                            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG), criticalNoHeap);
                }
            } catch (Throwable ignored) {}
        }

        MH_POOL_MALLOC_CRITICAL = mhPoolMalloc;
        MH_POOL_FREE_CRITICAL = mhPoolFree;
        MH_POOL_RESET_CRITICAL = mhPoolReset;
        MH_POOL_RECYCLE_CRITICAL = mhPoolRecycle;
    }

    private static MethodHandle downcallCriticalOrStandard(
            Linker linker, MemorySegment symbol, FunctionDescriptor desc, Linker.Option criticalOpt) {
        try {
            return linker.downcallHandle(symbol, desc, criticalOpt);
        } catch (Throwable t) {
            return linker.downcallHandle(symbol, desc);
        }
    }

    private volatile long poolHandle;
    private final long fixedBufferAddress;
    private final long fixedCapacity;
    private final Cleaner.Cleanable cleanable;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private TbbMemoryPool(long poolHandle, long fixedBufferAddress, long fixedCapacity) {
        this.poolHandle = poolHandle;
        this.fixedBufferAddress = fixedBufferAddress;
        this.fixedCapacity = fixedCapacity;
        this.cleanable = (poolHandle != 0L || fixedBufferAddress != 0L)
                ? VulkanVramCleaner.getCleaner().register(this, new PoolCleanupAction(poolHandle, fixedBufferAddress, fixedCapacity))
                : null;
    }

    /**
     * Creates a new scalable {@code tbb::memory_pool} backed by {@code tbbmalloc}.
     */
    public static TbbMemoryPool createScalablePool() {
        MemorySegment handle = TBBNative.tbb_memory_pool_create();
        if (handle.equals(MemorySegment.NULL)) {
            throw new OutOfMemoryError("[TbbMemoryPool] Failed to create tbb_memory_pool");
        }
        return new TbbMemoryPool(handle.address(), 0L, 0L);
    }

    /**
     * Creates a new fixed-capacity {@code tbb::fixed_pool} backed by a 64-byte aligned {@code tbbmalloc} slab.
     */
    public static TbbMemoryPool createFixedPool(long capacityBytes) {
        if (capacityBytes < 16384L) {
            capacityBytes = 16384L;
        }
        long backingAddr = TbbAllocator.alignedMallocRaw(capacityBytes, 64L);
        if (backingAddr == 0L) {
            throw new OutOfMemoryError("[TbbMemoryPool] Failed to allocate fixed pool backing slab of " + capacityBytes + " bytes");
        }
        MemorySegment handle = TBBNative.tbb_fixed_pool_create(MemorySegment.ofAddress(backingAddr), capacityBytes);
        if (handle.equals(MemorySegment.NULL)) {
            TbbAllocator.alignedFreeRaw(backingAddr);
            throw new OutOfMemoryError("[TbbMemoryPool] Failed to create tbb_fixed_pool");
        }
        VulkanVramCleaner.onOffHeapAllocated(capacityBytes);
        return new TbbMemoryPool(handle.address(), backingAddr, capacityBytes);
    }

    public long handle() {
        return poolHandle;
    }

    public boolean isAlive() {
        return poolHandle != 0L;
    }

    /**
     * Allocates {@code byteSize} bytes from this pool using C2-critical {@code tbb_memory_pool_malloc}.
     */
    public long mallocRaw(long byteSize) {
        long h = this.poolHandle;
        if (h == 0L) {
            throw new IllegalStateException("[TbbMemoryPool] Pool is already closed");
        }
        long actualSize = byteSize > 0L ? byteSize : 1L;
        if (MH_POOL_MALLOC_CRITICAL != null) {
            try {
                return (long) MH_POOL_MALLOC_CRITICAL.invokeExact(h, actualSize);
            } catch (Throwable t) {
                return 0L;
            }
        }
        return TBBNative.tbb_memory_pool_malloc(MemorySegment.ofAddress(h), actualSize).address();
    }

    /**
     * Frees an individual block back to this pool via C2-critical {@code tbb_memory_pool_free}.
     */
    public void freeRaw(long ptr) {
        long h = this.poolHandle;
        if (h == 0L || ptr == 0L) return;
        if (MH_POOL_FREE_CRITICAL != null) {
            try {
                MH_POOL_FREE_CRITICAL.invokeExact(h, ptr);
                return;
            } catch (Throwable ignored) {}
        }
        TBBNative.tbb_memory_pool_free(MemorySegment.ofAddress(h), MemorySegment.ofAddress(ptr));
    }

    /**
     * Performs an $O(1)$ bulk reset of all memory allocated from this pool without freeing blocks one by one.
     * Ideal for per-frame scratch allocations.
     */
    public void reset() {
        long h = this.poolHandle;
        if (h == 0L) return;
        if (MH_POOL_RESET_CRITICAL != null) {
            try {
                MH_POOL_RESET_CRITICAL.invokeExact(h);
                return;
            } catch (Throwable ignored) {}
        }
        TBBNative.tbb_memory_pool_reset(MemorySegment.ofAddress(h));
    }

    /**
     * Releases all unused internal slabs in this pool back to the OS kernel while keeping active allocations intact.
     */
    public void recycle() {
        long h = this.poolHandle;
        if (h == 0L) return;
        if (MH_POOL_RECYCLE_CRITICAL != null) {
            try {
                MH_POOL_RECYCLE_CRITICAL.invokeExact(h);
                return;
            } catch (Throwable ignored) {}
        }
        TBBNative.tbb_memory_pool_recycle(MemorySegment.ofAddress(h));
    }

    @Override
    public MemorySegment allocate(long byteSize, long byteAlignment) {
        if (byteSize < 0) {
            throw new IllegalArgumentException("Negative allocation size: " + byteSize);
        }
        if (byteAlignment <= 0 || (byteAlignment & (byteAlignment - 1)) != 0) {
            throw new IllegalArgumentException("Alignment must be a positive power of two: " + byteAlignment);
        }
        if (byteAlignment <= 16L) {
            long ptr = mallocRaw(byteSize);
            if (ptr == 0L) {
                throw new OutOfMemoryError("[TbbMemoryPool] Pool exhausted for " + byteSize + " bytes");
            }
            MemorySegment seg = MemorySegment.ofAddress(ptr).reinterpret(byteSize);
            seg.fill((byte) 0);
            return seg;
        }
        long padded = Math.addExact(byteSize, byteAlignment - 1L);
        long rawPtr = mallocRaw(padded);
        if (rawPtr == 0L) {
            throw new OutOfMemoryError("[TbbMemoryPool] Pool exhausted for aligned " + byteSize + " bytes");
        }
        long alignedPtr = (rawPtr + byteAlignment - 1L) & -byteAlignment;
        MemorySegment seg = MemorySegment.ofAddress(alignedPtr).reinterpret(byteSize);
        seg.fill((byte) 0);
        return seg;
    }

    @Override
    public synchronized void close() {
        if (closed.compareAndSet(false, true)) {
            this.poolHandle = 0L;
            if (cleanable != null) {
                cleanable.clean();
            } else {
                if (fixedBufferAddress != 0L && fixedCapacity > 0L) {
                    TbbAllocator.alignedFreeRaw(fixedBufferAddress);
                    VulkanVramCleaner.onOffHeapFreed(fixedCapacity);
                }
            }
        }
    }

    private static final class PoolCleanupAction implements Runnable {
        private final AtomicLong poolHandle;
        private final AtomicLong fixedBufferAddress;
        private final long fixedCapacity;

        PoolCleanupAction(long poolHandle, long fixedBufferAddress, long fixedCapacity) {
            this.poolHandle = new AtomicLong(poolHandle);
            this.fixedBufferAddress = new AtomicLong(fixedBufferAddress);
            this.fixedCapacity = fixedCapacity;
        }

        @Override
        public void run() {
            long h = poolHandle.getAndSet(0L);
            if (h != 0L) {
                try {
                    TBBNative.tbb_memory_pool_destroy(MemorySegment.ofAddress(h));
                } catch (Throwable ignored) {}
            }
            long addr = fixedBufferAddress.getAndSet(0L);
            if (addr != 0L) {
                try {
                    TbbAllocator.alignedFreeRaw(addr);
                } catch (Throwable ignored) {}
                if (fixedCapacity > 0L) {
                    VulkanVramCleaner.onOffHeapFreed(fixedCapacity);
                }
            }
        }
    }
}
