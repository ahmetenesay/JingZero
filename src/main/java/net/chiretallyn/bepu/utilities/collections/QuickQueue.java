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
package net.chiretallyn.bepu.utilities.collections;

import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.IUnmanagedMemoryPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.util.Iterator;
import java.util.NoSuchElementException;

/**
 * Container supporting double ended queue behaviors built on top of pooled unmanaged buffers.
 * <p>Source: {@code BepuUtilities/Collections/QuickQueue.cs}</p>
 *
 * @param <T> Type of the elements in the queue.
 */
public final class QuickQueue<T> implements Iterable<T> {

    /**
     * Number of elements in the queue.
     */
    public int Count;
    /**
     * Index of the first element in the queue.
     */
    public int FirstIndex;
    /**
     * Index of the last element in the queue.
     */
    public int LastIndex;
    /**
     * Mask based on the current span length used for fast modulo operations (power of 2 minus 1).
     */
    public int CapacityMask;
    /**
     * Backing memory containing the elements of the queue.
     */
    public Buffer<T> Span;

    /**
     * Creates a new queue over an existing span.
     */
    public QuickQueue(Buffer<T> initialSpan) {
        this.Span = initialSpan;
        this.Count = 0;
        this.CapacityMask = GetCapacityMask(Span.Length());
        this.FirstIndex = 0;
        this.LastIndex = CapacityMask;
    }

    /**
     * Creates a new queue backed by {@code pool}.
     */
    public QuickQueue(int minimumInitialCount, IUnmanagedMemoryPool pool, UnmanagedCodec<T> codec) {
        this.Span = pool.TakeAtLeast(minimumInitialCount, codec);
        this.Count = 0;
        this.CapacityMask = GetCapacityMask(Span.Length());
        this.FirstIndex = 0;
        this.LastIndex = CapacityMask;
    }

    private static int GetCapacityMask(int spanLength) {
        int log2 = 31 - Integer.numberOfLeadingZeros(spanLength);
        return (1 << log2) - 1;
    }

    /**
     * Gets the backing array index for the logical queue index.
     */
    public int GetBackingArrayIndex(int queueIndex) {
        return (FirstIndex + queueIndex) & CapacityMask;
    }

    /**
     * Gets an element at the given logical index in the queue.
     */
    public T get(int index) {
        assert index >= 0 && index < Count;
        return Span.Get(GetBackingArrayIndex(index));
    }

    /**
     * Reads an element at the given logical index into {@code dst}.
     */
    public void get(int index, T dst) {
        assert index >= 0 && index < Count;
        Span.Get(GetBackingArrayIndex(index), dst);
    }

    /**
     * Swaps out the queue's backing memory span for a new span, returning the old span.
     */
    public Buffer<T> Resize(Buffer<T> newSpan) {
        Buffer<T> oldSpan = Span;
        int oldCount = Count;
        int oldFirst = FirstIndex;
        int oldLast = LastIndex;

        Count = Math.min(oldCount, newSpan.Length());
        LastIndex = Count - 1;
        FirstIndex = 0;
        CapacityMask = GetCapacityMask(newSpan.Length());
        Span = newSpan;

        if (oldLast >= oldFirst) {
            if (Count > 0) {
                oldSpan.CopyTo(oldFirst, Span, 0, Count);
            }
        } else if (Count > 0) {
            int firstToEndLength = oldSpan.Length() - oldFirst;
            oldSpan.CopyTo(oldFirst, Span, 0, firstToEndLength);
            oldSpan.CopyTo(0, Span, firstToEndLength, oldLast + 1);
        }
        return oldSpan;
    }

    /**
     * Resizes the queue's backing buffer via {@code pool}.
     */
    public void Resize(int newSize, IUnmanagedMemoryPool pool) {
        int targetCapacity = pool.GetCapacityForCount(newSize, Span.Codec);
        if (targetCapacity != Span.Length()) {
            Buffer<T> newSpan = pool.TakeAtLeast(newSize, Span.Codec);
            Buffer<T> oldSpan = Resize(newSpan);
            pool.Return(oldSpan);
        }
    }

    /**
     * Returns backing resources to {@code pool}.
     */
    public void Dispose(IUnmanagedMemoryPool pool) {
        pool.Return(Span);
    }

    /**
     * Ensures capacity for at least {@code count} elements.
     */
    public void EnsureCapacity(int count, IUnmanagedMemoryPool pool) {
        if (count >= CapacityMask) {
            Resize(count, pool);
        }
    }

    /**
     * Compacts backing buffer to minimum required size.
     */
    public void Compact(IUnmanagedMemoryPool pool) {
        int targetCapacity = pool.GetCapacityForCount(Count, Span.Codec);
        if (targetCapacity < Span.Length()) {
            Resize(targetCapacity, pool);
        }
    }

    /**
     * Enqueues an element to the end of the queue without checking capacity.
     */
    public void EnqueueUnsafely(T element) {
        assert Count <= CapacityMask;
        ++Count;
        LastIndex = (LastIndex + 1) & CapacityMask;
        Span.Set(LastIndex, element);
    }

    /**
     * Enqueues an element to the start of the queue without checking capacity.
     */
    public void EnqueueFirstUnsafely(T element) {
        assert Count <= CapacityMask;
        ++Count;
        FirstIndex = (FirstIndex - 1) & CapacityMask;
        Span.Set(FirstIndex, element);
    }

    /**
     * Enqueues an element to the end of the queue, resizing if needed.
     */
    public void Enqueue(T element, IUnmanagedMemoryPool pool) {
        if (Count == Span.Length()) {
            Resize(Span.Length() * 2, pool);
        }
        EnqueueUnsafely(element);
    }

    /**
     * Enqueues an element to the start of the queue, resizing if needed.
     */
    public void EnqueueFirst(T element, IUnmanagedMemoryPool pool) {
        if (Count == Span.Length()) {
            Resize(Span.Length() * 2, pool);
        }
        EnqueueFirstUnsafely(element);
    }

    /**
     * Dequeues an element from the start of the queue.
     */
    public T Dequeue() {
        if (Count == 0) {
            throw new IllegalStateException("The queue is empty.");
        }
        T element = Span.Get(FirstIndex);
        IncrementFirst();
        return element;
    }

    /**
     * Dequeues an element from the end of the queue.
     */
    public T DequeueLast() {
        if (Count == 0) {
            throw new IllegalStateException("The queue is empty.");
        }
        T element = Span.Get(LastIndex);
        DecrementLast();
        return element;
    }

    /**
     * Attempts to dequeue an element from the start of the queue into {@code dst}.
     */
    public boolean TryDequeue(T dst) {
        if (Count > 0) {
            Span.Get(FirstIndex, dst);
            IncrementFirst();
            return true;
        }
        return false;
    }

    /**
     * Attempts to dequeue an element from the end of the queue into {@code dst}.
     */
    public boolean TryDequeueLast(T dst) {
        if (Count > 0) {
            Span.Get(LastIndex, dst);
            DecrementLast();
            return true;
        }
        return false;
    }

    private void IncrementFirst() {
        FirstIndex = (FirstIndex + 1) & CapacityMask;
        --Count;
    }

    private void DecrementLast() {
        LastIndex = (LastIndex - 1) & CapacityMask;
        --Count;
    }

    /**
     * Removes the element at the given logical queue index, preserving order.
     */
    public void RemoveAt(int queueIndex) {
        assert queueIndex >= 0 && queueIndex < Count;
        int arrayIndex = GetBackingArrayIndex(queueIndex);
        if (LastIndex == arrayIndex) {
            DecrementLast();
            return;
        }
        if (FirstIndex == arrayIndex) {
            IncrementFirst();
            return;
        }
        if ((FirstIndex > LastIndex && arrayIndex < LastIndex)
                || (FirstIndex < LastIndex && (LastIndex - arrayIndex) < (arrayIndex - FirstIndex))) {
            Span.CopyTo(arrayIndex + 1, Span, arrayIndex, LastIndex - arrayIndex);
            DecrementLast();
        } else {
            Span.CopyTo(FirstIndex, Span, FirstIndex + 1, arrayIndex - FirstIndex);
            IncrementFirst();
        }
    }

    /**
     * Clears the queue and zeroes active elements.
     */
    public void Clear() {
        if (LastIndex >= FirstIndex) {
            if (Count > 0) Span.Clear(FirstIndex, Count);
        } else if (Count > 0) {
            Span.Clear(FirstIndex, Span.Length() - FirstIndex);
            Span.Clear(0, LastIndex + 1);
        }
        Count = 0;
        FirstIndex = 0;
        LastIndex = CapacityMask;
    }

    /**
     * Clears the queue without clearing backing memory.
     */
    public void FastClear() {
        Count = 0;
        FirstIndex = 0;
        LastIndex = CapacityMask;
    }

    @Override
    public Iterator<T> iterator() {
        return new Iterator<>() {
            private int idx = -1;

            @Override
            public boolean hasNext() {
                return idx + 1 < Count;
            }

            @Override
            public T next() {
                if (++idx >= Count) throw new NoSuchElementException();
                return Span.Get((FirstIndex + idx) & CapacityMask);
            }
        };
    }
}
