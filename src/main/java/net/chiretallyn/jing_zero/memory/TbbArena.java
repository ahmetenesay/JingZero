package net.chiretallyn.jing_zero.memory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

/**
 * Java 25 Panama {@link Arena} implementation backed by Intel oneTBB {@code tbbmalloc}.
 * <p>
 * Supports both per-block {@link TbbArena} and zero-closure bump-pointer {@link TbbSlabArena}
 * ({@link #ofSlabConfined()} / {@link #ofSlabConfined(long)}), eliminating per-allocation
 * {@code Consumer<MemorySegment>} cleanup closures and slashing native {@code free()} overhead.
 */
public final class TbbArena implements Arena {

    public static final long DEFAULT_SLAB_BYTES = 64L * 1024L;       // 64 KB default bump slab
    public static final long MAX_DEFAULT_SLAB_BYTES = 1024L * 1024L; // 1 MB max bump slab

    private static final Consumer<MemorySegment> FREE_STANDARD = seg -> TbbAllocator.freeRaw(seg.address());
    private static final Consumer<MemorySegment> FREE_ALIGNED = seg -> TbbAllocator.alignedFreeRaw(seg.address());

    private final Arena scopeArena;

    private TbbArena(Arena scopeArena) {
        this.scopeArena = scopeArena;
    }

    /**
     * Creates a new thread-confined zero-closure bump-pointer {@link TbbSlabArena} (64 KB default slabs).
     */
    public static TbbSlabArena ofSlabConfined() {
        return new TbbSlabArena(DEFAULT_SLAB_BYTES);
    }

    /**
     * Creates a new thread-confined zero-closure bump-pointer {@link TbbSlabArena} with custom slab size
     * clamped to {@code [4 KB, 1 MB]} (oversized single allocations still get a dedicated direct slab).
     */
    public static TbbSlabArena ofSlabConfined(long slabBytes) {
        long clamped = Math.max(4096L, Math.min(MAX_DEFAULT_SLAB_BYTES, slabBytes));
        return new TbbSlabArena(clamped);
    }

    /**
     * Creates a new thread-confined {@link TbbArena} backed by Intel oneTBB {@code tbbmalloc}.
     */
    public static TbbArena ofConfined() {
        return new TbbArena(Arena.ofConfined());
    }

    /**
     * Creates a new thread-shared {@link TbbArena} backed by Intel oneTBB {@code tbbmalloc}.
     */
    public static TbbArena ofShared() {
        return new TbbArena(Arena.ofShared());
    }

    /**
     * @deprecated Use deterministic {@link #ofSlabConfined()}, {@link #ofConfined()}, or
     *             {@link JZMemoryEngine#framePool()} instead of GC-driven {@code Arena.ofAuto()}
     *             to prevent off-heap retention and Shenandoah Reference Processing stalls.
     */
    @Deprecated(forRemoval = true)
    public static TbbArena ofAuto() {
        return new TbbArena(Arena.ofAuto());
    }

    @Override
    public MemorySegment allocate(long byteSize, long byteAlignment) {
        if (byteSize < 0) {
            throw new IllegalArgumentException("Negative allocation size: " + byteSize);
        }
        if (byteAlignment <= 0 || (byteAlignment & (byteAlignment - 1)) != 0) {
            throw new IllegalArgumentException("Alignment must be a positive power of two: " + byteAlignment);
        }
        if (!TbbAllocator.isAvailable()) {
            return scopeArena.allocate(byteSize, byteAlignment);
        }

        long actualSize = Math.max(byteSize, 1L);
        if (byteAlignment <= 16L) {
            // scalable_calloc guarantees 16-byte alignment on 64-bit platforms and zero-initializes natively
            long ptr = TbbAllocator.callocRaw(1L, actualSize);
            if (ptr == 0L) {
                throw new OutOfMemoryError("tbbmalloc scalable_calloc failed for " + byteSize + " bytes");
            }
            return MemorySegment.ofAddress(ptr).reinterpret(byteSize, scopeArena, FREE_STANDARD);
        } else {
            long ptr = TbbAllocator.alignedMallocRaw(actualSize, byteAlignment);
            if (ptr == 0L) {
                throw new OutOfMemoryError("tbbmalloc scalable_aligned_malloc failed for " + byteSize + " bytes (align=" + byteAlignment + ")");
            }
            MemorySegment seg = MemorySegment.ofAddress(ptr).reinterpret(byteSize, scopeArena, FREE_ALIGNED);
            if (byteSize > 0) {
                seg.fill((byte) 0);
            }
            return seg;
        }
    }

    /**
     * Allocates uninitialized memory backed by {@code scalable_malloc} / {@code scalable_aligned_malloc}
     * without zero-filling overhead. Ideal for buffers that are immediately overwritten (SPIR-V, KTX2, NVMe).
     */
    public MemorySegment allocateUninitialized(long byteSize, long byteAlignment) {
        if (byteSize < 0) {
            throw new IllegalArgumentException("Negative allocation size: " + byteSize);
        }
        if (!TbbAllocator.isAvailable()) {
            return scopeArena.allocate(byteSize, byteAlignment);
        }
        long actualSize = Math.max(byteSize, 1L);
        if (byteAlignment <= 16L) {
            long ptr = TbbAllocator.mallocRaw(actualSize);
            if (ptr == 0L) {
                throw new OutOfMemoryError("tbbmalloc scalable_malloc failed for " + byteSize + " bytes");
            }
            return MemorySegment.ofAddress(ptr).reinterpret(byteSize, scopeArena, FREE_STANDARD);
        } else {
            long ptr = TbbAllocator.alignedMallocRaw(actualSize, byteAlignment);
            if (ptr == 0L) {
                throw new OutOfMemoryError("tbbmalloc scalable_aligned_malloc failed for " + byteSize + " bytes");
            }
            return MemorySegment.ofAddress(ptr).reinterpret(byteSize, scopeArena, FREE_ALIGNED);
        }
    }

    @Override
    public MemorySegment.Scope scope() {
        return scopeArena.scope();
    }

    @Override
    public void close() {
        scopeArena.close();
    }

    /**
     * Zero-closure bump-pointer {@link Arena} backed by 64 KB–1 MB {@code tbbmalloc} slabs.
     * <p>
     * Unlike {@link TbbArena}, individual {@link #allocate(long, long)} calls register <b>ZERO</b>
     * cleanup closures with Panama's {@code MemorySession}; {@link #close()} releases the few
     * underlying slabs directly in one deterministic pass while preserving full {@code Arena.ofConfined()}
     * lifetime safety and use-after-close protection.
     */
    public static final class TbbSlabArena implements Arena {

        private static final LongAdder ACTIVE_SLAB_BYTES = new LongAdder();

        private final Arena scopeArena = Arena.ofConfined();
        private final long defaultSlabBytes;
        private final List<SlabRecord> slabs = new ArrayList<>(4);
        private MemorySegment currentSlab = MemorySegment.NULL;
        private long currentOffset = 0L;
        private long currentCapacity = 0L;
        private long allocatedSubBytes = 0L;
        private int allocationCount = 0;
        private boolean closed = false;

        TbbSlabArena(long defaultSlabBytes) {
            this.defaultSlabBytes = defaultSlabBytes;
        }

        public static long getActiveSlabBytes() {
            return Math.max(0L, ACTIVE_SLAB_BYTES.sum());
        }

        public int getSlabCount() {
            return slabs.size();
        }

        public int getAllocationCount() {
            return allocationCount;
        }

        public long getAllocatedSubBytes() {
            return allocatedSubBytes;
        }

        @Override
        public MemorySegment allocate(long byteSize, long byteAlignment) {
            MemorySegment seg = allocateUninitialized(byteSize, byteAlignment);
            if (byteSize > 0L) {
                seg.fill((byte) 0);
            }
            return seg;
        }

        public MemorySegment allocateUninitialized(long byteSize, long byteAlignment) {
            if (closed) {
                throw new IllegalStateException("TbbSlabArena is already closed");
            }
            if (byteSize < 0L) {
                throw new IllegalArgumentException("Negative allocation size: " + byteSize);
            }
            if (byteAlignment <= 0L || (byteAlignment & (byteAlignment - 1L)) != 0L) {
                throw new IllegalArgumentException("Alignment must be a positive power of two: " + byteAlignment);
            }
            if (!TbbAllocator.isAvailable()) {
                allocationCount++;
                allocatedSubBytes += byteSize;
                return scopeArena.allocate(byteSize, byteAlignment);
            }

            long align = Math.max(8L, byteAlignment);
            long alignedOff = (currentOffset + (align - 1L)) & ~(align - 1L);
            if (currentSlab.equals(MemorySegment.NULL) || alignedOff + byteSize > currentCapacity) {
                long newSlabSize = Math.max(defaultSlabBytes, Math.max(byteSize + align, 4096L));
                long slabAlign = Math.max(64L, align);
                long ptr = TbbAllocator.alignedMallocRaw(newSlabSize, slabAlign);
                if (ptr == 0L) {
                    throw new OutOfMemoryError("TbbSlabArena tbbmalloc slab allocation failed for " + newSlabSize + " bytes");
                }
                slabs.add(new SlabRecord(ptr, newSlabSize, true));
                ACTIVE_SLAB_BYTES.add(newSlabSize);
                currentSlab = MemorySegment.ofAddress(ptr).reinterpret(newSlabSize, scopeArena, null);
                currentCapacity = newSlabSize;
                currentOffset = 0L;
                alignedOff = 0L;
            }
            MemorySegment slice = currentSlab.asSlice(alignedOff, byteSize);
            currentOffset = alignedOff + byteSize;
            allocationCount++;
            allocatedSubBytes += byteSize;
            return slice;
        }

        @Override
        public MemorySegment.Scope scope() {
            return scopeArena.scope();
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            try {
                scopeArena.close();
            } finally {
                for (int i = slabs.size() - 1; i >= 0; i--) {
                    SlabRecord s = slabs.get(i);
                    if (s.aligned()) {
                        TbbAllocator.alignedFreeRaw(s.ptr());
                    } else {
                        TbbAllocator.freeRaw(s.ptr());
                    }
                    ACTIVE_SLAB_BYTES.add(-s.size());
                }
                slabs.clear();
                currentSlab = MemorySegment.NULL;
                currentOffset = 0L;
                currentCapacity = 0L;
            }
        }

        private record SlabRecord(long ptr, long size, boolean aligned) {
        }
    }
}
