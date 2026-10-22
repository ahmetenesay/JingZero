package net.chiretallyn.jing_zero.memory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.function.Consumer;

/**
 * Java 25 Panama {@link Arena} implementation backed by Intel oneTBB {@code tbbmalloc}.
 * <p>
 * Bypasses JVM {@code Unsafe.allocateMemory} (OS {@code malloc}) inside Panama {@link Arena} blocks,
 * routing all allocations through C2-critical {@code scalable_calloc} and {@code scalable_aligned_malloc}
 * while preserving HotSpot C2 {@code ScopedMemoryAccess} intrinsics and deterministic LIFO cleanup on {@link #close()}.
 */
public final class TbbArena implements Arena {

    private static final Consumer<MemorySegment> FREE_STANDARD = seg -> TbbAllocator.freeRaw(seg.address());
    private static final Consumer<MemorySegment> FREE_ALIGNED = seg -> TbbAllocator.alignedFreeRaw(seg.address());

    private final Arena scopeArena;

    private TbbArena(Arena scopeArena) {
        this.scopeArena = scopeArena;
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
     * Creates a new GC-managed automatic {@link TbbArena} backed by Intel oneTBB {@code tbbmalloc}.
     */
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
}
