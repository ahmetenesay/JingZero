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
import net.chiretallyn.bepu.utilities.memory.SpanHelper;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.util.Iterator;
import java.util.NoSuchElementException;

/**
 * Container supporting list-like behaviors built on top of unmanaged buffers.
 * <p>Source: {@code BepuUtilities/Collections/QuickList.cs}</p>
 *
 * @param <T> Type of the elements in the list.
 */
public final class QuickList<T> implements Iterable<T> {

    /**
     * Backing memory containing the elements of the list.
     * Indices from {@code 0} to {@code Count - 1} hold actual data. All other data is undefined.
     */
    public Buffer<T> Span;

    /**
     * Number of elements in the list.
     */
    public int Count;

    /**
     * Creates an unallocated default QuickList for the given codec.
     *
     * @param codec Unmanaged layout codec for {@code T}.
     */
    public QuickList(UnmanagedCodec<T> codec) {
        this.Span = new Buffer<>(codec);
        this.Count = 0;
    }

    public static <T> QuickList<T> empty(UnmanagedCodec<T> codec) {
        return new QuickList<>(codec);
    }

    /**
     * Creates a new list over an existing buffer span.
     *
     * @param initialSpan Span to use as backing memory to begin with.
     */
    public QuickList(Buffer<T> initialSpan) {
        this.Span = initialSpan;
        this.Count = 0;
    }

    /**
     * Creates a new list backed by {@code pool}.
     *
     * @param minimumInitialCount The minimum size of the region to be pulled from the pool. Actual span may be larger.
     * @param pool                Pool to pull a span from.
     * @param codec               Unmanaged layout codec for {@code T}.
     */
    public QuickList(int minimumInitialCount, IUnmanagedMemoryPool pool, UnmanagedCodec<T> codec) {
        this.Span = pool.TakeAtLeast(minimumInitialCount, codec);
        this.Count = 0;
    }

    /**
     * Creates a new list backed by {@code pool} (codec-first overload).
     */
    public QuickList(UnmanagedCodec<T> codec, int minimumInitialCount, IUnmanagedMemoryPool pool) {
        this(minimumInitialCount, pool, codec);
    }

    /**
     * Gets the element at the given index in the list.
     *
     * @param index Index to grab an element from.
     * @return Element at the given index in the list.
     */
    public T get(int index) {
        ValidateIndex(index);
        return Span.Get(index);
    }

    /**
     * Reads the element at the given index into {@code dst} without heap allocation.
     *
     * @param index Index to grab an element from.
     * @param dst   Destination carrier instance.
     */
    public void get(int index, T dst) {
        ValidateIndex(index);
        Span.Get(index, dst);
    }

    /**
     * Sets the element at the given index in the list.
     *
     * @param index Index to write into.
     * @param value Element value.
     */
    public void set(int index, T value) {
        ValidateIndex(index);
        Span.Set(index, value);
    }

    /**
     * Swaps out the list's backing memory span for a new span.
     * If the new span is smaller, the list's count is truncated and the extra elements are dropped.
     * The old span is not cleared or returned to any pool; if it needs to be pooled or cleared, the user must handle it.
     *
     * @param newSpan New span to use.
     * @return Previous span used for elements.
     */
    public Buffer<T> Resize(Buffer<T> newSpan) {
        Validate();
        Buffer<T> oldSpan = Span;
        assert oldSpan.Length() != newSpan.Length() : "Resizing without changing the size is pretty peculiar.";
        Span = newSpan;
        if (Count > Span.Length()) {
            Count = Span.Length();
        }
        oldSpan.CopyTo(0, Span, 0, Count);
        return oldSpan;
    }

    /**
     * Resizes the list's backing array for the given size.
     * Any elements that do not fit in the resized span are dropped and the count is truncated.
     *
     * @param newSize Minimum number of elements required in the new backing array.
     * @param pool    Pool to pull a new span from and return the old span to.
     */
    public void Resize(int newSize, IUnmanagedMemoryPool pool) {
        int targetSize = pool.GetCapacityForCount(newSize, Span.Codec);
        if (targetSize != Span.Length()) {
            Buffer<T> newSpan = pool.TakeAtLeast(targetSize, Span.Codec);
            Buffer<T> oldSpan = Resize(newSpan);
            pool.Return(oldSpan);
        }
    }

    /**
     * Returns the resources associated with the list to pools.
     *
     * @param pool Pool used for element spans.
     */
    public void Dispose(IUnmanagedMemoryPool pool) {
        pool.Return(Span);
    }

    /**
     * Ensures that the list has enough room to hold the specified number of elements. Can be used to initialize a list.
     *
     * @param count Number of elements to hold.
     * @param pool  Pool used to obtain a new span if needed.
     */
    public void EnsureCapacity(int count, IUnmanagedMemoryPool pool) {
        if (Span.Allocated()) {
            if (count > Span.Length()) {
                Resize(count, pool);
            }
        } else {
            Span = pool.TakeAtLeast(count, Span.Codec);
        }
    }

    /**
     * Compacts the internal buffer to the minimum size required for the number of elements in the list.
     *
     * @param pool Pool to resize with.
     */
    public void Compact(IUnmanagedMemoryPool pool) {
        Validate();
        int targetLength = pool.GetCapacityForCount(Count, Span.Codec);
        if (targetLength != Span.Length()) {
            Resize(targetLength, pool);
        }
    }

    /**
     * Adds the elements of a buffer to the QuickList without checking capacity.
     *
     * @param span  Span of elements to add.
     * @param start Start index of the added range.
     * @param count Number of elements in the added range.
     */
    public void AddRangeUnsafely(Buffer<T> span, int start, int count) {
        Validate();
        ValidateUnsafeAdd(count);
        SpanHelper.Copy(span, start, Span, Count, count);
        Count += count;
    }

    /**
     * Adds the elements of a buffer to the QuickList.
     *
     * @param span  Span of elements to add.
     * @param start Start index of the added range.
     * @param count Number of elements in the added range.
     * @param pool  Pool used to obtain a new span if needed.
     */
    public void AddRange(Buffer<T> span, int start, int count, IUnmanagedMemoryPool pool) {
        EnsureCapacity(Count + count, pool);
        AddRangeUnsafely(span, start, count);
    }

    /**
     * Adds all elements of a buffer to the QuickList without checking capacity.
     *
     * @param span Span of elements to add.
     */
    public void AddRangeUnsafely(Buffer<T> span) {
        AddRangeUnsafely(span, 0, span.Length());
    }

    /**
     * Adds all elements of a buffer to the QuickList.
     *
     * @param span Span of elements to add.
     * @param pool Pool used to obtain a new span if needed.
     */
    public void AddRange(Buffer<T> span, IUnmanagedMemoryPool pool) {
        EnsureCapacity(Count + span.Length(), pool);
        AddRangeUnsafely(span, 0, span.Length());
    }

    /**
     * Appends one slot on the end of the list without checking capacity and returns its index.
     *
     * @return Index of the newly allocated slot.
     */
    public int AllocateUnsafelyIndex() {
        ValidateUnsafeAdd();
        return Count++;
    }

    /**
     * Appends {@code count} slots on the end of the list without checking capacity and returns the starting index.
     *
     * @param count Number of slots to allocate.
     * @return Starting index of the allocated range.
     */
    public int AllocateUnsafelyIndex(int count) {
        int start = Count;
        int newCount = Count + count;
        assert newCount <= Span.Length() : "Capacity must be large enough to hold the requested space.";
        Count = newCount;
        return start;
    }

    /**
     * Appends one slot on the end of the list (growing if needed) and returns its index.
     *
     * @param pool Pool used to obtain a new span if needed.
     * @return Index of the allocated slot.
     */
    public int AllocateIndex(IUnmanagedMemoryPool pool) {
        if (Count == Span.Length()) {
            Resize(Math.max(1, Count * 2), pool);
        }
        return AllocateUnsafelyIndex();
    }

    /**
     * Appends {@code count} slots on the end of the list (growing if needed) and returns the starting index.
     *
     * @param count Number of slots to allocate.
     * @param pool  Pool used to obtain a new span if needed.
     * @return Starting index of the allocated range.
     */
    public int AllocateIndex(int count, IUnmanagedMemoryPool pool) {
        assert count > 0;
        int newCount = Count + count;
        if (newCount > Span.Length()) {
            Resize(Math.max(Count * 2, newCount), pool);
        }
        int start = Count;
        Count = newCount;
        return start;
    }

    /**
     * Adds the element to the list without checking the count against the capacity.
     *
     * @param element Item to add.
     */
    public void AddUnsafely(T element) {
        Validate();
        ValidateUnsafeAdd();
        Span.Set(Count++, element);
    }

    /**
     * Adds the element to the list.
     *
     * @param element Item to add.
     * @param pool    Pool used to obtain a new span if needed.
     */
    public void Add(T element, IUnmanagedMemoryPool pool) {
        Validate();
        if (Count == Span.Length()) {
            Resize(Math.max(1, Count * 2), pool);
        }
        AddUnsafely(element);
    }

    /**
     * Gets the index of the element in the list using the default comparer, if present.
     *
     * @param element Element to find.
     * @return Index of the element in the list if present, -1 otherwise.
     */
    public int IndexOf(T element) {
        Validate();
        return Span.IndexOf(element, 0, Count);
    }

    /**
     * Gets the index of the first element in the list which matches a predicate, if any.
     *
     * @param predicate Predicate to match.
     * @return Index of the first matching element in the list if present, -1 otherwise.
     */
    public int IndexOf(IPredicate<T> predicate) {
        Validate();
        return Span.IndexOf(predicate, 0, Count);
    }

    /**
     * Removes an element from the list. Preserves the order of elements.
     *
     * @param element Element to remove from the list.
     * @return True if the element was present and was removed, false otherwise.
     */
    public boolean Remove(T element) {
        Validate();
        int index = IndexOf(element);
        if (index >= 0) {
            RemoveAt(index);
            return true;
        }
        return false;
    }

    /**
     * Removes the first element that matches a predicate from the list. Preserves the order of elements.
     *
     * @param predicate Predicate to test elements with.
     * @return True if an element matched and was removed, false otherwise.
     */
    public boolean Remove(IPredicate<T> predicate) {
        Validate();
        int index = Span.IndexOf(predicate, 0, Count);
        if (index >= 0) {
            RemoveAt(index);
            return true;
        }
        return false;
    }

    /**
     * Removes an element from the list. Does not preserve the order of elements.
     *
     * @param element Element to remove from the list.
     * @return True if the element was present and was removed, false otherwise.
     */
    public boolean FastRemove(T element) {
        Validate();
        int index = IndexOf(element);
        if (index >= 0) {
            FastRemoveAt(index);
            return true;
        }
        return false;
    }

    /**
     * Removes the first element from the list that matches a predicate. Does not preserve the order of elements.
     *
     * @param predicate Predicate to test elements with.
     * @return True if an element matched and was removed, false otherwise.
     */
    public boolean FastRemove(IPredicate<T> predicate) {
        Validate();
        int index = Span.IndexOf(predicate, 0, Count);
        if (index >= 0) {
            FastRemoveAt(index);
            return true;
        }
        return false;
    }

    /**
     * Removes an element from the list at the given index. Preserves the order of elements.
     *
     * @param index Index of the element to remove from the list.
     */
    public void RemoveAt(int index) {
        Validate();
        ValidateIndex(index);
        --Count;
        if (index < Count) {
            Span.CopyTo(index + 1, Span, index, Count - index);
        }
        Span.Clear(Count, 1);
    }

    /**
     * Removes an element from the list at the given index. Does not preserve the order of elements.
     *
     * @param index Index of the element to remove from the list.
     */
    public void FastRemoveAt(int index) {
        Validate();
        ValidateIndex(index);
        --Count;
        if (index < Count) {
            Span.CopyTo(Count, Span, index, 1);
        }
        Span.Clear(Count, 1);
    }

    /**
     * Removes and returns the last element in the list. Assumes positive count.
     *
     * @return Last element of the list.
     */
    public T Pop() {
        Validate();
        assert Count > 0 : "Count must be positive when calling Pop.";
        --Count;
        return Span.Get(Count);
    }

    /**
     * Removes and writes the last element into {@code dst} if present.
     *
     * @param dst Destination carrier.
     * @return True if an element existed and was removed, false otherwise.
     */
    public boolean TryPop(T dst) {
        Validate();
        if (Count > 0) {
            --Count;
            Span.Get(Count, dst);
            return true;
        }
        return false;
    }

    /**
     * Determines whether the collection contains a specific value.
     *
     * @param element The object to locate in the list.
     * @return True if found, false otherwise.
     */
    public boolean Contains(T element) {
        return IndexOf(element) >= 0;
    }

    /**
     * Determines whether the collection contains an element that matches a predicate.
     *
     * @param predicate Predicate to test against elements in the list.
     * @return True if a matching element exists, false otherwise.
     */
    public boolean Contains(IPredicate<T> predicate) {
        return Span.IndexOf(predicate, 0, Count) >= 0;
    }

    /**
     * Clears the list by setting the count to zero and zeroing active backing memory.
     */
    public void Clear() {
        Validate();
        if (Count > 0) {
            Span.Clear(0, Count);
        }
        Count = 0;
    }

    /**
     * Returns a buffer view of length {@link #Count} over the backing memory.
     *
     * @return Buffer slice containing only the active elements.
     */
    public Buffer<T> AsBuffer() {
        return Span.Slice(0, Count);
    }

    @Override
    public Iterator<T> iterator() {
        return new Enumerator<>(Span, Count);
    }

    private void ValidateIndex(int index) {
        assert index >= 0 && index < Count : "Index must be nonnegative and less than Count.";
    }

    private void Validate() {
        assert Span.Length() > 0 : "Any QuickList in use should have a nonzero length Span.";
    }

    private void ValidateUnsafeAdd() {
        assert Count < Span.Length() : "Unsafe adders require sufficient capacity.";
    }

    private void ValidateUnsafeAdd(int elementsToAddCount) {
        assert Count + elementsToAddCount <= Span.Length() : "Unsafe adders require sufficient capacity.";
    }

    /**
     * Enumerator over a {@link QuickList}.
     */
    public static final class Enumerator<T> implements Iterator<T> {
        private final Buffer<T> span;
        private final int count;
        private int index = -1;

        public Enumerator(Buffer<T> span, int count) {
            this.span = span;
            this.count = count;
        }

        @Override
        public boolean hasNext() {
            return index + 1 < count;
        }

        @Override
        public T next() {
            if (++index >= count) {
                throw new NoSuchElementException();
            }
            return span.Get(index);
        }
    }
}
