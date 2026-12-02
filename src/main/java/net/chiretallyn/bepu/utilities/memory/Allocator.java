/*
 * Copyright (c) Bepu Entertainment LLC (Original C# BEPUphysics v2 implementation)
 * Java 25 Port Copyright (c) JingZero Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * See LICENSE_BEPU.txt and NOTICE_BEPU.txt in the project root for full license information.
 *
 * NOTE: This file is a direct, 1:1 Java 25 port of BEPUphysics v2 (C#).
 * Original namespace/type/member names and XML documentation comments are preserved.
 * Modified from the upstream C# source for Java 25 Panama FFM off-heap memory,
 * Vector API SIMD, Intel oneTBB, Intel oneMKL, and Intel Embree 4 integration.
 */
package net.chiretallyn.bepu.utilities.memory;

import net.chiretallyn.bepu.utilities.collections.IPredicate;
import net.chiretallyn.bepu.utilities.collections.PrimitiveComparer;
import net.chiretallyn.bepu.utilities.collections.QuickDictionary;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Represents a chunk of abstract memory supporting allocations and deallocations. Never moves any memory.
 * <p>Uses a simple ring-list allocator backed by a {@link QuickDictionary} on a {@link BufferPool}.</p>
 * <p>Source: {@code BepuUtilities/Memory/Allocator.cs}</p>
 */
public class Allocator implements AutoCloseable {

    private final BufferPool pool;
    private final QuickDictionary<Long, Allocation, PrimitiveComparer<Long>> allocations;
    private long capacity;
    private int searchStartIndex;

    /**
     * Creates a new allocator.
     *
     * @param capacity                  Size of the memory handled by the allocator in elements.
     * @param pool                      Pool to pull internal resources from.
     * @param initialAllocationCapacity Estimated number of allocations to allocate room for.
     */
    public Allocator(long capacity, BufferPool pool, int initialAllocationCapacity) {
        this.pool = pool;
        this.allocations = new QuickDictionary<>(
                initialAllocationCapacity, 2, pool, PrimitiveComparer.LONG, UnmanagedCodec.LONG, Allocation.CODEC);
        SetCapacity(capacity);
    }
    /**
     * Creates a new allocator with default initial allocation capacity of 128.
     */
    public Allocator(long capacity, BufferPool pool) {
        this(capacity, pool, 128);
    }

    /**
     * Gets the capacity of the allocator.
     */
    public long Capacity() {
        return capacity;
    }

    /**
     * Sets the capacity of the allocator.
     */
    public void SetCapacity(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("Capacity must be positive.");
        }
        if (value < capacity) {
            Allocation tmp = new Allocation();
            for (int i = 0; i < allocations.Count; ++i) {
                allocations.Values.Get(i, tmp);
                if (value < tmp.End) {
                    throw new IllegalArgumentException("Can't reduce capacity below any existing allocation endpoint.");
                }
            }
        }
        capacity = value;
    }

    /**
     * Checks if the id is currently allocated.
     */
    public boolean Contains(long id) {
        return allocations.ContainsKey(id);
    }

    /**
     * Gets the allocation region associated with {@code allocationId}, if present.
     */
    public boolean TryGetAllocationRegion(long allocationId, Allocation outAllocation) {
        return allocations.TryGetValue(allocationId, outAllocation);
    }

    /**
     * Checks if a block of memory can fit into the current state of the allocator, ignoring allocations matched by {@code ignoredIds}.
     */
    public boolean CanFit(long size, IPredicate<Long> ignoredIds) {
        if (allocations.Count == 0) {
            return size <= capacity;
        }
        int allocationIndex = searchStartIndex;
        long initialId = allocations.Keys.Get(allocationIndex);
        Allocation allocation = new Allocation();
        Allocation nextAllocation = new Allocation();
        while (true) {
            allocations.Values.Get(allocationIndex, allocation);
            int nextAllocationIndex;
            long nextAllocationId = allocation.Next;
            do {
                nextAllocationIndex = allocations.IndexOf(nextAllocationId);
                allocations.Values.Get(nextAllocationIndex, nextAllocation);
                nextAllocationId = nextAllocation.Next;
            } while (ignoredIds.Matches(nextAllocationId));

            if (nextAllocation.Start < allocation.End) {
                if (capacity - allocation.End >= size || nextAllocation.Start >= size) {
                    return true;
                }
            } else {
                if (nextAllocation.Start - allocation.End >= size) {
                    return true;
                }
            }
            allocationIndex = nextAllocationIndex;
            if (allocations.Keys.Get(allocationIndex) == initialId) {
                return false;
            }
        }
    }

    /**
     * Checks if a block of memory of {@code size} can fit into the allocator.
     */
    public boolean CanFit(long size) {
        return CanFit(size, id -> false);
    }

    private void AddAllocation(long id, long start, long end, int allocationIndex, Allocation allocation, int nextAllocationIndex, Allocation nextAllocation) {
        Allocation newAllocation = new Allocation(start, end, nextAllocation.Previous, allocation.Next);
        allocation.Next = id;
        nextAllocation.Previous = id;
        allocations.Values.Set(allocationIndex, allocation);
        allocations.Values.Set(nextAllocationIndex, nextAllocation);
        searchStartIndex = allocations.Count;
        allocations.Add(id, newAllocation, pool);
    }

    /**
     * Attempts to allocate a range of memory.
     *
     * @param id          Unique id of the memory to allocate.
     * @param size        Size of the memory to allocate.
     * @param outputStart 1-element array receiving the starting index if successful.
     * @return True if allocation succeeded, false otherwise.
     */
    public boolean Allocate(long id, long size, long[] outputStart) {
        assert !allocations.ContainsKey(id) : "Id must not already be present.";
        if (allocations.Count == 0) {
            if (size <= capacity) {
                outputStart[0] = 0L;
                allocations.Add(id, new Allocation(0L, size, id, id), pool);
                searchStartIndex = 0;
                return true;
            }
            outputStart[0] = 0L;
            return false;
        }
        int allocationIndex = searchStartIndex;
        long initialId = allocations.Keys.Get(allocationIndex);
        Allocation allocation = new Allocation();
        Allocation nextAllocation = new Allocation();
        while (true) {
            allocations.Values.Get(allocationIndex, allocation);
            int nextAllocationIndex = allocations.IndexOf(allocation.Next);
            allocations.Values.Get(nextAllocationIndex, nextAllocation);
            if (nextAllocation.Start < allocation.End) {
                if (capacity - allocation.End >= size) {
                    outputStart[0] = allocation.End;
                    AddAllocation(id, allocation.End, allocation.End + size, allocationIndex, allocation, nextAllocationIndex, nextAllocation);
                    return true;
                } else if (nextAllocation.Start >= size) {
                    outputStart[0] = 0L;
                    AddAllocation(id, 0L, size, allocationIndex, allocation, nextAllocationIndex, nextAllocation);
                    return true;
                }
            } else {
                if (nextAllocation.Start - allocation.End >= size) {
                    outputStart[0] = allocation.End;
                    AddAllocation(id, allocation.End, allocation.End + size, allocationIndex, allocation, nextAllocationIndex, nextAllocation);
                    return true;
                }
            }
            allocationIndex = nextAllocationIndex;
            if (allocations.Keys.Get(allocationIndex) == initialId) {
                outputStart[0] = 0L;
                return false;
            }
        }
    }

    /**
     * Removes the memory associated with {@code id} from the pool.
     */
    public boolean Deallocate(long id) {
        Allocation allocation = new Allocation();
        if (allocations.TryGetValue(id, allocation)) {
            if (allocation.Previous != id) {
                int previousIndex = allocations.IndexOf(allocation.Previous);
                Allocation prev = allocations.Values.Get(previousIndex);
                prev.Next = allocation.Next;
                allocations.Values.Set(previousIndex, prev);

                int nextIndex = allocations.IndexOf(allocation.Next);
                Allocation next = allocations.Values.Get(nextIndex);
                next.Previous = allocation.Previous;
                allocations.Values.Set(nextIndex, next);
            }
            allocations.FastRemove(id);
            searchStartIndex = allocations.IndexOf(allocation.Previous);
            return true;
        }
        return false;
    }

    /**
     * Gets the size of the largest contiguous area and the total free space in the allocator.
     */
    public FreeSpaceInfo GetLargestContiguousSize() {
        if (allocations.Count == 0) {
            return new FreeSpaceInfo(capacity, capacity);
        }
        long largestContiguous = 0L;
        long totalFreeSpace = 0L;
        Allocation curr = new Allocation();
        Allocation next = new Allocation();
        for (int i = 0; i < allocations.Count; ++i) {
            allocations.Values.Get(i, curr);
            allocations.TryGetValue(curr.Next, next);
            long toNext = next.Start - curr.End;
            if (toNext < 0L) {
                long adjacent = capacity - curr.End;
                long wrapped = next.Start;
                if (largestContiguous < adjacent) largestContiguous = adjacent;
                if (largestContiguous < wrapped) largestContiguous = wrapped;
                totalFreeSpace += adjacent + wrapped;
            } else {
                if (largestContiguous < toNext) largestContiguous = toNext;
                totalFreeSpace += toNext;
            }
        }
        return new FreeSpaceInfo(largestContiguous, totalFreeSpace);
    }

    /**
     * Finds the first allocation with empty space before it and pulls it forward to close the gap.
     */
    public CompactionResult IncrementalCompact() {
        Allocation curr = new Allocation();
        Allocation prev = new Allocation();
        for (int i = 0; i < allocations.Count; ++i) {
            allocations.Values.Get(i, curr);
            allocations.TryGetValue(curr.Previous, prev);
            if (prev.End > curr.Start) {
                int index = i;
                long previousEnd = 0L;
                for (int iter = 0; iter < allocations.Count; ++iter) {
                    searchStartIndex = index;
                    allocations.Values.Get(index, curr);
                    if (curr.Start > previousEnd) {
                        long id = allocations.Keys.Get(index);
                        long size = curr.End - curr.Start;
                        long oldStart = curr.Start;
                        long newStart = previousEnd;
                        curr.Start = newStart;
                        curr.End = newStart + size;
                        allocations.Values.Set(index, curr);
                        return new CompactionResult(true, id, size, oldStart, newStart);
                    }
                    previousEnd = curr.End;
                    index = allocations.IndexOf(curr.Next);
                }
                break;
            }
        }
        return new CompactionResult(false, 0L, 0L, 0L, 0L);
    }

    /**
     * Attempts to resize a given allocation to a new size.
     */
    public ResizeResult Resize(long id, long size) {
        int allocationIndex = allocations.IndexOf(id);
        assert allocationIndex >= 0 : "The allocation must be present inside the allocator to resize it!";
        Allocation allocation = allocations.Values.Get(allocationIndex);
        long oldStart = allocation.Start;
        long currentSize = allocation.End - allocation.Start;
        if (size < currentSize) {
            allocation.End = allocation.Start + size;
            allocations.Values.Set(allocationIndex, allocation);
            return new ResizeResult(true, oldStart, allocation.Start);
        }
        Deallocate(id);
        long[] out = new long[1];
        if (!Allocate(id, size, out)) {
            Allocate(id, currentSize, out);
            return new ResizeResult(false, oldStart, out[0]);
        }
        return new ResizeResult(true, oldStart, out[0]);
    }

    public void Dispose() {
        allocations.Dispose(pool);
    }

    @Override
    public void close() {
        Dispose();
    }

    /**
     * Allocation interval entry stored in the allocator's ring list.
     */
    public static final class Allocation {
        public static final UnmanagedCodec<Allocation> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return 32;
            }

            @Override
            public int alignment() {
                return 8;
            }

            @Override
            public Allocation create() {
                return new Allocation();
            }

            @Override
            public void read(MemorySegment seg, long off, Allocation dst) {
                dst.Start = seg.get(ValueLayout.JAVA_LONG_UNALIGNED, off);
                dst.End = seg.get(ValueLayout.JAVA_LONG_UNALIGNED, off + 8L);
                dst.Previous = seg.get(ValueLayout.JAVA_LONG_UNALIGNED, off + 16L);
                dst.Next = seg.get(ValueLayout.JAVA_LONG_UNALIGNED, off + 24L);
            }

            @Override
            public void write(MemorySegment seg, long off, Allocation src) {
                seg.set(ValueLayout.JAVA_LONG_UNALIGNED, off, src.Start);
                seg.set(ValueLayout.JAVA_LONG_UNALIGNED, off + 8L, src.End);
                seg.set(ValueLayout.JAVA_LONG_UNALIGNED, off + 16L, src.Previous);
                seg.set(ValueLayout.JAVA_LONG_UNALIGNED, off + 24L, src.Next);
            }
        };

        public long Start;
        public long End;
        public long Previous;
        public long Next;

        public Allocation() {
        }

        public Allocation(long start, long end, long previous, long next) {
            this.Start = start;
            this.End = end;
            this.Previous = previous;
            this.Next = next;
        }
    }

    /**
     * Result structure for {@link #GetLargestContiguousSize()}.
     */
    public record FreeSpaceInfo(long largestContiguous, long totalFreeSpace) {
    }

    /**
     * Result structure for {@link #IncrementalCompact()}.
     */
    public record CompactionResult(boolean compacted, long id, long size, long oldStart, long newStart) {
    }

    /**
     * Result structure for {@link #Resize(long, long)}.
     */
    public record ResizeResult(boolean succeeded, long oldStart, long newStart) {
    }
}
