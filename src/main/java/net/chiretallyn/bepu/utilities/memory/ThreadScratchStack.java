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

import net.chiretallyn.jing_zero.memory.TbbAllocator;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.ref.Cleaner;

/**
 * Thread-local off-heap bump-pointer scratch stack backed by Intel oneTBB {@code tbbmalloc}
 * (128-byte aligned), emulating C# {@code stackalloc} and {@code fixed} transient stack buffers
 * with O(1) allocation and zero garbage collection overhead.
 */
public final class ThreadScratchStack {

    private static final long DEFAULT_CAPACITY_BYTES = 4L * 1024L * 1024L;
    private static final long ALIGNMENT = 128L;
    private static final Cleaner CLEANER = Cleaner.create();

    private static final ThreadLocal<ThreadScratchStack> CURRENT =
            ThreadLocal.withInitial(() -> new ThreadScratchStack(DEFAULT_CAPACITY_BYTES));

    private MemorySegment backing;
    private Arena fallbackArena;
    private boolean tbbOwned;
    private long capacity;
    private long cursor;

    private ThreadScratchStack(long initialCapacity) {
        allocateBacking(initialCapacity);
    }

    /**
     * Returns the scratch stack belonging to the calling thread.
     */
    public static ThreadScratchStack current() {
        return CURRENT.get();
    }

    private void allocateBacking(long size) {
        long alignedSize = (size + ALIGNMENT - 1L) & ~(ALIGNMENT - 1L);
        if (TbbAllocator.isAvailable()) {
            MemorySegment seg = TbbAllocator.allocateAligned(alignedSize, ALIGNMENT);
            this.backing = seg;
            this.tbbOwned = true;
            this.fallbackArena = null;
            this.capacity = alignedSize;
            this.cursor = 0L;
            long rawAddr = seg.address();
            CLEANER.register(this, () -> TbbAllocator.alignedFreeRaw(rawAddr));
        } else {
            this.fallbackArena = Arena.ofAuto();
            this.backing = fallbackArena.allocate(alignedSize, ALIGNMENT);
            this.tbbOwned = false;
            this.capacity = alignedSize;
            this.cursor = 0L;
        }
    }

    /**
     * Captures the current stack pointer to restore with {@link #reset(long)}.
     */
    public long mark() {
        return cursor;
    }

    /**
     * Restores the stack pointer to a previously captured {@link #mark()}.
     */
    public void reset(long mark) {
        this.cursor = mark;
    }

    /**
     * Allocates a zero-GC aligned slice of {@code byteSize} bytes from this thread's scratch stack.
     */
    public MemorySegment allocate(long byteSize, long alignment) {
        long align = Math.max(8L, alignment);
        long alignedOffset = (cursor + align - 1L) & ~(align - 1L);
        long end = alignedOffset + Math.max(1L, byteSize);
        if (end > capacity) {
            // Overflow fallback for unusually large stackalloc requests
            if (TbbAllocator.isAvailable()) {
                MemorySegment seg = TbbAllocator.allocateAligned(Math.max(1L, byteSize), align);
                long addr = seg.address();
                CLEANER.register(seg, () -> TbbAllocator.alignedFreeRaw(addr));
                return seg;
            }
            return Arena.ofAuto().allocate(Math.max(1L, byteSize), align);
        }
        cursor = end;
        return backing.asSlice(alignedOffset, Math.max(1L, byteSize));
    }

    /**
     * Allocates a typed {@link Buffer} on the scratch stack (equivalent to C# {@code stackalloc T[count]}).
     */
    public <T> Buffer<T> allocateBuffer(int count, UnmanagedCodec<T> codec) {
        long bytes = (long) Math.max(1, count) * codec.byteSize();
        MemorySegment slice = allocate(bytes, Math.max(16L, codec.alignment()));
        return new Buffer<>(slice, count, -1, codec);
    }

    /**
     * Returns true if this scratch stack is backed by Intel oneTBB {@code tbbmalloc}.
     */
    public boolean isTbbBacked() {
        return tbbOwned;
    }
}
