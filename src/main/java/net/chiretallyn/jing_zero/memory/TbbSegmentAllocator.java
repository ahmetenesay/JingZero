package net.chiretallyn.jing_zero.memory;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;

/**
 * High-performance {@link SegmentAllocator} implementation backed by Intel oneTBB {@code tbbmalloc}.
 * <p>
 * Can be passed to any Java 25 Panama FFM layout allocator or struct return downcall handle:
 * <pre>{@code
 * MemorySegment seg = TbbSegmentAllocator.INSTANCE.allocate(BlockEMProperties.LAYOUT);
 * }</pre>
 */
public final class TbbSegmentAllocator implements SegmentAllocator {

    public static final TbbSegmentAllocator INSTANCE = new TbbSegmentAllocator();

    private TbbSegmentAllocator() {}

    @Override
    public MemorySegment allocate(long byteSize, long byteAlignment) {
        if (byteAlignment <= 16L) {
            return TbbAllocator.allocate(byteSize);
        } else {
            return TbbAllocator.allocateAligned(byteSize, byteAlignment);
        }
    }

    @Override
    public MemorySegment allocate(MemoryLayout layout) {
        return allocate(layout.byteSize(), layout.byteAlignment());
    }

    /**
     * Releases a segment previously allocated through this allocator.
     */
    public void free(MemorySegment segment) {
        TbbAllocator.free(segment);
    }
}
