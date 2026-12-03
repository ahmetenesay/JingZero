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

import net.chiretallyn.bepu.utilities.BepuBuildFlags;
import net.chiretallyn.jing_zero.memory.TbbAllocator;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Unmanaged memory pool that suballocates from 128-byte aligned memory blocks pulled from the native heap.
 * <p>
 * In JingZero, backing blocks are allocated by default through Intel oneTBB {@code tbbmalloc}
 * ({@link TbbAllocator#allocateAligned(long, long)} / {@link TbbAllocator#freeAligned(MemorySegment)})
 * for zero-GC, lock-free thread-local slab caching, with an automatic Panama {@link Arena#ofShared()}
 * fallback if native TBB libraries are unavailable in a standalone environment.
 * </p>
 * <p>Source: {@code BepuUtilities/Memory/BufferPool.cs}</p>
 */
public class BufferPool implements IUnmanagedMemoryPool {

    private final PowerPool[] pools = new PowerPool[SpanHelper.MaximumSpanSizePower + 1];
    private final int minimumBlockSize;
    /**
     * Creates a new buffer pool with default minimum block size (131072 bytes) and expected pooled count (16).
     */
    public BufferPool() {
        this(131072, 16);
    }

    /**
     * Creates a new buffer pool with the specified minimum block allocation size and default expected pooled count (16).
     *
     * @param minimumBlockAllocationSize Minimum size of individual block allocations. Must be a power of 2.
     */
    public BufferPool(int minimumBlockAllocationSize) {
        this(minimumBlockAllocationSize, 16);
    }

    /**
     * Creates a new buffer pool.
     *
     * @param minimumBlockAllocationSize  Minimum size of individual block allocations. Must be a power of 2.
     *                                    Pools with single allocations larger than the minimum will use the minimum value necessary to hold one element.
     *                                    Buffers will be suballocated from blocks.
     * @param expectedPooledResourceCount Number of suballocations to preallocate reference space for.
     *                                    This does not preallocate actual blocks, just the space to hold references that are waiting in the pool.
     */
    public BufferPool(int minimumBlockAllocationSize, int expectedPooledResourceCount) {
        if (minimumBlockAllocationSize <= 0 || ((minimumBlockAllocationSize - 1) & minimumBlockAllocationSize) != 0) {
            throw new IllegalArgumentException("Block allocation size must be a power of 2.");
        }
        this.minimumBlockSize = minimumBlockAllocationSize;
        for (int power = 0; power <= SpanHelper.MaximumSpanSizePower; ++power) {
            pools[power] = new PowerPool(power, minimumBlockSize, expectedPooledResourceCount);
        }
    }

    static int DecomposePowerIndex(int bufferId) {
        return bufferId >> PowerPool.IdPowerShift;
    }

    static int DecomposeSlotIndex(int bufferId) {
        return bufferId & ((1 << PowerPool.IdPowerShift) - 1);
    }

    /**
     * Computes the capacity of a buffer that would be returned if {@code count} elements of {@code codec} were requested.
     *
     * @param <T>   Element type.
     * @param count Requested element count.
     * @param codec Element layout codec.
     * @return Capacity in elements.
     */
    public static <T> int GetCapacityForCountStatic(int count, UnmanagedCodec<T> codec) {
        if (count == 0) {
            count = 1;
        }
        int byteSize = codec.byteSize();
        int roundedBytes = SpanHelper.RoundUpToPowerOf2(count * byteSize);
        return roundedBytes / byteSize;
    }

    /**
     * Ensures that the pool associated with a given power has at least a certain amount of capacity, measured in bytes.
     *
     * @param byteCount Minimum number of bytes to require for the power pool.
     * @param power     Power associated with the pool to check.
     */
    public void EnsureCapacityForPower(int byteCount, int power) {
        SpanHelper.ValidatePower(power);
        pools[power].EnsureCapacity(byteCount);
    }

    /**
     * Gets the capacity allocated for a power.
     *
     * @param power Power to check.
     * @return Allocated capacity for the given power.
     */
    public int GetCapacityForPower(int power) {
        SpanHelper.ValidatePower(power);
        return pools[power].BlockCount * pools[power].BlockSize;
    }

    /**
     * Computes the total number of bytes allocated from native memory in this buffer pool.
     * Includes allocated memory regardless of whether it currently has outstanding references.
     *
     * @return Total number of bytes allocated from native memory in this buffer pool.
     */
    @Override
    public long GetTotalAllocatedByteCount() {
        long sum = 0L;
        for (PowerPool pool : pools) {
            sum += (long) pool.BlockCount * (long) pool.BlockSize;
        }
        return sum;
    }

    /**
     * Takes a buffer large enough to contain a number of elements of a given type. Capacity may be larger than requested.
     *
     * @param <T>   Type of the elements in the buffer.
     * @param count Desired minimum capacity of the buffer in typed elements.
     * @param codec Unmanaged layout codec for {@code T}.
     * @return Buffer large enough to contain the requested number of elements.
     */
    @Override
    public <T> Buffer<T> TakeAtLeast(int count, UnmanagedCodec<T> codec) {
        if (count == 0) {
            count = 1;
        }
        Buffer<Byte> rawBuffer = TakeForPower(SpanHelper.GetContainingPowerOf2(count * codec.byteSize()));
        return rawBuffer.As(codec);
    }

    /**
     * Takes a typed buffer of the requested size from the pool.
     *
     * @param <T>   Type of the instances in the buffer.
     * @param count Desired capacity of the buffer in typed elements.
     * @param codec Unmanaged layout codec for {@code T}.
     * @return Typed buffer of the requested size.
     */
    @Override
    public <T> Buffer<T> Take(int count, UnmanagedCodec<T> codec) {
        Buffer<T> buffer = TakeAtLeast(count, codec);
        buffer.length = count;
        return buffer;
    }

    /**
     * Takes a typed buffer of at least {@code count} elements using codec-first parameter order.
     */
    public <T> Buffer<T> TakeAtLeast(UnmanagedCodec<T> codec, int count) {
        return TakeAtLeast(count, codec);
    }

    /**
     * Takes a typed buffer of exact {@code count} elements using codec-first parameter order.
     */
    public <T> Buffer<T> Take(UnmanagedCodec<T> codec, int count) {
        return Take(count, codec);
    }

    public <T> Buffer<T> take(int count, UnmanagedCodec<T> codec) {
        return Take(count, codec);
    }

    public <T> Buffer<T> takeAtLeast(int count, UnmanagedCodec<T> codec) {
        return TakeAtLeast(count, codec);
    }

    public <T> void returnBuffer(Buffer<T> buffer) {
        Return(buffer);
    }

    public static <T> int GetCapacityForCount(UnmanagedCodec<T> codec, int count) {
        return GetCapacityForCountStatic(count, codec);
    }

    public static int GetCapacityForCount(int count, int elementByteSize) {
        if (count == 0) count = 1;
        int roundedBytes = SpanHelper.RoundUpToPowerOf2(count * elementByteSize);
        return roundedBytes / elementByteSize;
    }

    public <T> Buffer<T> resize(Buffer<T> buffer, int targetSize, int copyCount) {
        Resize(buffer, targetSize, copyCount);
        return buffer;
    }

    public <T> Buffer<T> resizeToAtLeast(Buffer<T> buffer, int targetSize, int copyCount) {
        ResizeToAtLeast(buffer, targetSize, copyCount);
        return buffer;
    }

    /**
     * Takes a buffer large enough to contain a number of bytes given by a power, where the number of bytes is {@code 2^power}.
     *
     * @param power Number of bytes that should fit within the buffer as an exponent, where the number of bytes is {@code 2^power}.
     * @return Buffer that can hold the bytes.
     */
    public Buffer<Byte> TakeForPower(int power) {
        assert power >= 0 && power <= SpanHelper.MaximumSpanSizePower;
        return pools[power].Take();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void ReturnUnsafely(int id) {
        int powerIndex = DecomposePowerIndex(id);
        int slotIndex = DecomposeSlotIndex(id);
        pools[powerIndex].Return(slotIndex);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public <T> void Return(Buffer<T> buffer) {
        if (buffer == null || !buffer.Allocated()) {
            return;
        }
        if (BepuBuildFlags.DEBUG) {
            int powerIndex = DecomposePowerIndex(buffer.Id);
            pools[powerIndex].ValidateBufferIsContained(buffer);
        }
        ReturnUnsafely(buffer.Id);
        buffer.resetDefault();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public <T> Buffer<T> ResizeToAtLeast(Buffer<T> buffer, int targetSize, int copyCount) {
        assert copyCount <= targetSize && copyCount <= buffer.Length()
                : "Can't copy more elements than exist in the source or target buffers.";
        int newTargetSize = GetCapacityForCount(targetSize, buffer.Codec);
        if (!buffer.Allocated()) {
            assert buffer.Length() == 0 : "If a buffer is pointing at null, then it should be default initialized and have a length of zero too.";
            Buffer<T> fresh = TakeAtLeast(newTargetSize, buffer.Codec);
            buffer.copyFrom(fresh);
        } else {
            int originalAllocatedSizeInBytes = 1 << (buffer.Id >> PowerPool.IdPowerShift);
            int originalAllocatedSize = originalAllocatedSizeInBytes / buffer.Codec.byteSize();
            assert originalAllocatedSize >= buffer.Length()
                    : "The original allocated capacity must be sufficient for the buffer's observed length.";
            if (newTargetSize > originalAllocatedSize) {
                Buffer<T> newBuffer = TakeAtLeast(newTargetSize, buffer.Codec);
                buffer.CopyTo(0, newBuffer, 0, copyCount);
                ReturnUnsafely(buffer.Id);
                buffer.copyFrom(newBuffer);
            } else {
                buffer.length = originalAllocatedSize;
            }
        }
        return buffer;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public <T> Buffer<T> Resize(Buffer<T> buffer, int targetSize, int copyCount) {
        ResizeToAtLeast(buffer, targetSize, copyCount);
        buffer.length = targetSize;
        return buffer;
    }

    /**
     * Resizes {@code buffer} (allocating if null or unallocated) to hold at least {@code targetSize} elements and returns it.
     */
    public <T> Buffer<T> ResizeToAtLeast(UnmanagedCodec<T> codec, Buffer<T> buffer, int targetSize, int copyCount) {
        if (buffer == null) {
            return TakeAtLeast(targetSize, codec);
        }
        if (buffer.Codec == null) {
            buffer.Codec = codec;
        }
        ResizeToAtLeast(buffer, targetSize, copyCount);
        return buffer;
    }

    /**
     * Resizes {@code buffer} (allocating if null or unallocated) to hold at least {@code targetSize} elements and returns it.
     */
    public <T> Buffer<T> ResizeToAtLeast(Buffer<T> buffer, UnmanagedCodec<T> codec, int targetSize, int copyCount) {
        return ResizeToAtLeast(codec, buffer, targetSize, copyCount);
    }

    /**
     * Resizes {@code buffer} (allocating if null or unallocated) to exact {@code targetSize} elements and returns it.
     */
    public <T> Buffer<T> Resize(UnmanagedCodec<T> codec, Buffer<T> buffer, int targetSize, int copyCount) {
        Buffer<T> res = ResizeToAtLeast(codec, buffer, targetSize, copyCount);
        res.length = targetSize;
        return res;
    }

    /**
     * Resizes {@code buffer} (allocating if null or unallocated) to exact {@code targetSize} elements and returns it.
     */
    public <T> Buffer<T> Resize(Buffer<T> buffer, UnmanagedCodec<T> codec, int targetSize, int copyCount) {
        return Resize(codec, buffer, targetSize, copyCount);
    }

    /**
     * Issues debug assertions that all pools are empty.
     */
    public void AssertEmpty() {
        if (BepuBuildFlags.DEBUG) {
            for (int i = 0; i < pools.length; ++i) {
                PowerPool pool = pools[i];
                if (!pool.outstandingIds.isEmpty()) {
                    throw new AssertionError("Power pool " + i + " still contains " + pool.outstandingIds.size() + " outstanding allocations.");
                }
            }
        }
    }

    /**
     * Returns all allocations in the pool to sources. Any outstanding buffers will be invalidated silently.
     * The pool will remain in a usable state after clearing.
     */
    @Override
    public void Clear() {
        for (PowerPool pool : pools) {
            pool.Clear();
        }
    }

    @Override
    public <T> int GetCapacityForCount(int count, UnmanagedCodec<T> codec) {
        return GetCapacityForCountStatic(count, codec);
    }

    private static final class PowerPool {
        static final int IdPowerShift = 26;
        /**
         * Byte alignment to enforce for all block allocations within the buffer pool.
         */
        static final int BlockAlignment = 128;
        /**
         * Pool of slots available to this power level.
         */
        final ManagedIdPool Slots;
        final Set<Integer> outstandingIds;
        final Map<String, Set<Integer>> outstandingAllocators;
        final int SuballocationsPerBlock;
        final int SuballocationsPerBlockShift;
        final int SuballocationsPerBlockMask;
        final int Power;
        final int SuballocationSize;
        final int BlockSize;
        MemorySegment[] Blocks;
        boolean[] BlockIsTbb;
        Arena[] FallbackArenas;
        int BlockCount;

        PowerPool(int power, int minimumBlockSize, int expectedPooledCount) {
            this.Power = power;
            this.SuballocationSize = 1 << power;
            this.BlockSize = Math.max(SuballocationSize, minimumBlockSize);
            this.Slots = new ManagedIdPool(expectedPooledCount);
            this.SuballocationsPerBlock = BlockSize / SuballocationSize;
            this.SuballocationsPerBlockShift = SpanHelper.GetContainingPowerOf2(SuballocationsPerBlock);
            this.SuballocationsPerBlockMask = (1 << SuballocationsPerBlockShift) - 1;
            this.Blocks = new MemorySegment[1];
            this.BlockIsTbb = new boolean[1];
            this.FallbackArenas = new Arena[1];
            this.BlockCount = 0;

            this.outstandingIds = BepuBuildFlags.DEBUG ? new HashSet<>() : null;
            this.outstandingAllocators = (BepuBuildFlags.DEBUG && BepuBuildFlags.LEAKDEBUG) ? new HashMap<>() : null;
        }

        private void Resize(int newSize) {
            Blocks = Arrays.copyOf(Blocks, newSize);
            BlockIsTbb = Arrays.copyOf(BlockIsTbb, newSize);
            FallbackArenas = Arrays.copyOf(FallbackArenas, newSize);
        }

        private void AllocateBlock(int blockIndex) {
            if (BepuBuildFlags.DEBUG) {
                for (int i = 0; i < blockIndex; ++i) {
                    assert Blocks[i] != null : "If we are allocating a block, all previous blocks should be allocated already.";
                }
            }
            assert Blocks[blockIndex] == null;
            // Suballocations from the block always occur on pow2 boundaries.
            if (TbbAllocator.isAvailable()) {
                Blocks[blockIndex] = TbbAllocator.allocateAligned(BlockSize, BlockAlignment);
                BlockIsTbb[blockIndex] = true;
                FallbackArenas[blockIndex] = null;
            } else {
                Arena arena = Arena.ofShared();
                Blocks[blockIndex] = arena.allocate(BlockSize, BlockAlignment);
                BlockIsTbb[blockIndex] = false;
                FallbackArenas[blockIndex] = arena;
            }
            BlockCount = blockIndex + 1;
        }

        void EnsureCapacity(int capacity) {
            int neededBlockCount = (int) Math.ceil((double) capacity / BlockSize);
            if (BlockCount < neededBlockCount) {
                if (neededBlockCount > Blocks.length) {
                    Resize(neededBlockCount);
                }
                for (int i = BlockCount; i < neededBlockCount; ++i) {
                    AllocateBlock(i);
                }
                BlockCount = neededBlockCount;
            }
        }

        MemorySegment GetStartPointerForSlot(int slot) {
            int blockIndex = slot >> SuballocationsPerBlockShift;
            int indexInBlock = slot & SuballocationsPerBlockMask;
            return Blocks[blockIndex].asSlice((long) indexInBlock * SuballocationSize, SuballocationSize);
        }

        Buffer<Byte> Take() {
            int slot = Slots.Take();
            int blockIndex = slot >> SuballocationsPerBlockShift;
            if (blockIndex >= Blocks.length) {
                Resize(SpanHelper.RoundUpToPowerOf2(blockIndex + 1));
            }
            if (blockIndex >= BlockCount) {
                AllocateBlock(blockIndex);
            }

            int indexInBlock = slot & SuballocationsPerBlockMask;
            MemorySegment slice = Blocks[blockIndex].asSlice((long) indexInBlock * SuballocationSize, SuballocationSize);
            int id = (Power << IdPowerShift) | slot;
            Buffer<Byte> buffer = new Buffer<>(slice, SuballocationSize, id, UnmanagedCodec.BYTE);
            assert buffer.Id >= 0 && Power >= 0 && Power < 32 : "Slot/power should be safely encoded in a 32 bit integer.";

            if (BepuBuildFlags.DEBUG) {
                int maximumOutstandingCount = 1 << 26;
                assert outstandingIds.size() < maximumOutstandingCount : "Potential memory leak in PowerPool " + Power;
                boolean added = outstandingIds.add(slot);
                assert added : "Should not be able to request the same slot twice.";
                if (BepuBuildFlags.LEAKDEBUG) {
                    String allocator = Arrays.toString(Thread.currentThread().getStackTrace());
                    outstandingAllocators.computeIfAbsent(allocator, k -> new HashSet<>()).add(slot);
                }
            }
            return buffer;
        }

        <T> void ValidateBufferIsContained(Buffer<T> typedBuffer) {
            Buffer<Byte> buffer = typedBuffer.As(UnmanagedCodec.BYTE);
            int slotIndex = buffer.Id & ((1 << IdPowerShift) - 1);
            int blockIndex = slotIndex >> SuballocationsPerBlockShift;
            int indexInAllocatorBlock = slotIndex & SuballocationsPerBlockMask;
            assert buffer.Length() <= SuballocationSize : "A buffer taken from a pool should have a specific size.";
            assert blockIndex >= 0 && blockIndex < BlockCount : "The block pointed to by a returned buffer should actually exist within the pool.";
            long memoryOffset = buffer.Memory.address() - Blocks[blockIndex].address();
            assert memoryOffset >= 0 && memoryOffset < BlockSize : "Buffer address out of block bounds.";
            assert memoryOffset == (long) indexInAllocatorBlock * SuballocationSize : "Implied address mismatch.";
            assert buffer.Length() + (long) indexInAllocatorBlock * SuballocationSize <= BlockSize : "Buffer extent exceeds block.";
        }

        void Return(int slotIndex) {
            if (BepuBuildFlags.DEBUG) {
                boolean removed = outstandingIds.remove(slotIndex);
                assert removed : "This buffer id must have been taken from the pool previously.";
                if (BepuBuildFlags.LEAKDEBUG) {
                    boolean found = false;
                    var it = outstandingAllocators.entrySet().iterator();
                    while (it.hasNext()) {
                        var entry = it.next();
                        if (entry.getValue().remove(slotIndex)) {
                            found = true;
                            if (entry.getValue().isEmpty()) {
                                it.remove();
                            }
                            break;
                        }
                    }
                    assert found : "Allocator set must contain the buffer id.";
                }
            }
            Slots.Return(slotIndex);
        }

        void Clear() {
            if (BepuBuildFlags.DEBUG) {
                outstandingIds.clear();
                if (BepuBuildFlags.LEAKDEBUG) {
                    outstandingAllocators.clear();
                }
            }
            for (int i = 0; i < BlockCount; ++i) {
                if (Blocks[i] != null) {
                    if (BlockIsTbb[i]) {
                        TbbAllocator.freeAligned(Blocks[i]);
                    } else if (FallbackArenas[i] != null) {
                        FallbackArenas[i].close();
                    }
                    Blocks[i] = null;
                    FallbackArenas[i] = null;
                    BlockIsTbb[i] = false;
                }
            }
            Slots.Clear();
            BlockCount = 0;
        }
    }
}
