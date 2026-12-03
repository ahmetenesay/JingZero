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
 * Container supporting constant time adds and removes while preserving fast iteration times.
 * Uses single-step linear probing backed by unmanaged Panama {@link Buffer}s.
 * <p>Source: {@code BepuUtilities/Collections/QuickSet.cs}</p>
 *
 * @param <T>                 Type of element held by the container.
 * @param <TEqualityComparer> Type of the equality tester and hash calculator used.
 */
public final class QuickSet<T, TEqualityComparer extends IEqualityComparerRef<T>> implements Iterable<T> {

    /**
     * Gets the number of elements in the set.
     */
    public int Count;

    /**
     * Mask for fast modulo operations; requires table span length to be a power of 2.
     */
    public int TableMask;

    /**
     * Desired size of the table relative to the element span as a power of 2.
     */
    public int TablePowerOffset;

    /**
     * Backing memory of the set's hash table (0 = empty, >0 = 1 + elementIndex).
     */
    public Buffer<Integer> Table;

    /**
     * Backing memory containing the elements of the set ({@code 0..Count-1}).
     */
    public Buffer<T> Span;

    /**
     * Equality comparer used to compare and hash elements.
     */
    public TEqualityComparer EqualityComparer;

    /**
     * Last lookup table index populated by {@link #GetTableIndices}.
     */
    public int lastTableIndex;
    /**
     * Last lookup element index populated by {@link #GetTableIndices}.
     */
    public int lastElementIndex;

    /**
     * Creates a new set over preallocated buffers.
     */
    public QuickSet(Buffer<T> initialSpan, Buffer<Integer> initialTableSpan, TEqualityComparer comparer, int tablePowerOffset) {
        ValidateSpanCapacity(initialSpan, initialTableSpan);
        this.Span = initialSpan;
        this.Table = initialTableSpan;
        this.Count = 0;
        this.TableMask = Table.Length() - 1;
        this.TablePowerOffset = tablePowerOffset;
        this.EqualityComparer = comparer;
    }

    /**
     * Creates a new set backed by {@code pool}.
     */
    public QuickSet(int initialCapacity, int tableSizePower, IUnmanagedMemoryPool pool, TEqualityComparer comparer, UnmanagedCodec<T> codec) {
        Buffer<T> span = pool.TakeAtLeast(initialCapacity, codec);
        Buffer<Integer> tableSpan = pool.TakeAtLeast(span.Length() << tableSizePower, UnmanagedCodec.INT);
        tableSpan.Clear(0, tableSpan.Length());
        ValidateSpanCapacity(span, tableSpan);
        this.Span = span;
        this.Table = tableSpan;
        this.Count = 0;
        this.TableMask = tableSpan.Length() - 1;
        this.TablePowerOffset = tableSizePower;
        this.EqualityComparer = comparer;
    }

    /**
     * Convenience constructor with default {@code tableSizePower = 2}.
     */
    public QuickSet(int initialCapacity, IUnmanagedMemoryPool pool, TEqualityComparer comparer, UnmanagedCodec<T> codec) {
        this(initialCapacity, 2, pool, comparer, codec);
    }

    private static <E> void ValidateSpanCapacity(Buffer<E> span, Buffer<Integer> tableSpan) {
        assert tableSpan.Length() >= span.Length();
        assert (tableSpan.Length() & (tableSpan.Length() - 1)) == 0;
    }

    /**
     * Gets the element at {@code index}.
     */
    public T get(int index) {
        assert index >= 0 && index < Count;
        return Span.Get(index);
    }

    /**
     * Resizes the set's backing buffers for {@code newSize}.
     */
    public void Resize(int newSize, IUnmanagedMemoryPool pool) {
        int targetCapacity = pool.GetCapacityForCount(newSize, Span.Codec);
        if (targetCapacity != Span.Length()) {
            Buffer<T> newSpan = pool.TakeAtLeast(newSize, Span.Codec);
            Buffer<Integer> newTableSpan = pool.TakeAtLeast(newSpan.Length() << TablePowerOffset, UnmanagedCodec.INT);
            newTableSpan.Clear(0, newTableSpan.Length());

            Buffer<T> oldSpan = Span;
            Buffer<Integer> oldTable = Table;
            int oldCount = Count;

            Span = newSpan;
            Table = newTableSpan;
            Count = 0;
            TableMask = newTableSpan.Length() - 1;
            int newCount = Math.min(oldCount, newSpan.Length());
            for (int i = 0; i < newCount; ++i) {
                AddUnsafely(oldSpan.Get(i));
            }
            pool.Return(oldSpan);
            pool.Return(oldTable);
        }
    }

    /**
     * Returns backing buffers to {@code pool}.
     */
    public void Dispose(IUnmanagedMemoryPool pool) {
        pool.Return(Span);
        pool.Return(Table);
    }

    /**
     * Ensures capacity for at least {@code count} elements.
     */
    public void EnsureCapacity(int count, IUnmanagedMemoryPool pool) {
        if (count > Span.Length()) {
            Resize(count, pool);
        }
    }

    /**
     * Compacts backing buffers to match {@link #Count}.
     */
    public void Compact(IUnmanagedMemoryPool pool) {
        Validate();
        int targetCapacity = pool.GetCapacityForCount(Count, Span.Codec);
        if (targetCapacity < Span.Length()) {
            Resize(Count, pool);
        }
    }

    /**
     * Looks up {@code element}, setting {@link #lastTableIndex} and {@link #lastElementIndex}.
     */
    public boolean GetTableIndices(T element) {
        Validate();
        int tableIndex = HashHelper.Rehash(EqualityComparer.Hash(element)) & TableMask;
        int elementIndex;
        while ((elementIndex = Table.getInt(tableIndex)) > 0) {
            if (EqualityComparer.Equals(Span.Get(--elementIndex), element)) {
                lastTableIndex = tableIndex;
                lastElementIndex = elementIndex;
                return true;
            }
            tableIndex = (tableIndex + 1) & TableMask;
        }
        lastTableIndex = tableIndex;
        lastElementIndex = -1;
        return false;
    }

    public int IndexOf(T element) {
        GetTableIndices(element);
        return lastElementIndex;
    }

    public boolean Contains(T element) {
        return GetTableIndices(element);
    }

    public boolean Remove(T element) {
        if (GetTableIndices(element)) {
            FastRemove(lastTableIndex, lastElementIndex);
            return true;
        }
        return false;
    }

    public boolean AddAndReplaceUnsafely(T element) {
        Validate();
        if (GetTableIndices(element)) {
            Span.Set(lastElementIndex, element);
            return false;
        }
        assert Count < Span.Length();
        Span.Set(Count, element);
        Table.setInt(lastTableIndex, ++Count);
        return true;
    }

    public boolean AddUnsafely(T element) {
        Validate();
        if (GetTableIndices(element)) {
            return false;
        }
        assert Count < Span.Length();
        Span.Set(Count, element);
        Table.setInt(lastTableIndex, ++Count);
        return true;
    }

    public boolean AddAndReplace(T element, IUnmanagedMemoryPool pool) {
        if (Count == Span.Length()) {
            Resize(Math.max(1, Count * 2), pool);
        }
        return AddAndReplaceUnsafely(element);
    }

    public boolean Add(T element, IUnmanagedMemoryPool pool) {
        if (Count == Span.Length()) {
            Resize(Math.max(1, Count * 2), pool);
        }
        return AddUnsafely(element);
    }

    public void FastRemove(int tableIndex, int elementIndex) {
        int moveCandidateIndex;
        int gapIndex = tableIndex;
        while ((moveCandidateIndex = Table.getInt(tableIndex = (tableIndex + 1) & TableMask)) > 0) {
            --moveCandidateIndex;
            int desiredIndex = HashHelper.Rehash(EqualityComparer.Hash(Span.Get(moveCandidateIndex))) & TableMask;
            int distanceFromGap = (tableIndex - gapIndex) & TableMask;
            int distanceFromIdeal = (tableIndex - desiredIndex) & TableMask;
            if (distanceFromGap <= distanceFromIdeal) {
                Table.setInt(gapIndex, Table.getInt(tableIndex));
                gapIndex = tableIndex;
            }
        }
        Table.setInt(gapIndex, 0);
        --Count;
        if (elementIndex < Count) {
            Span.CopyTo(Count, Span, elementIndex, 1);
            GetTableIndices(Span.Get(elementIndex));
            Table.setInt(lastTableIndex, elementIndex + 1);
        }
        Span.Clear(Count, 1);
    }

    public boolean FastRemove(T element) {
        Validate();
        if (GetTableIndices(element)) {
            FastRemove(lastTableIndex, lastElementIndex);
            return true;
        }
        return false;
    }

    public void Clear() {
        Table.Clear(0, Table.Length());
        if (Count > 0) {
            Span.Clear(0, Count);
        }
        Count = 0;
    }

    public void FastClear() {
        Table.Clear(0, Table.Length());
        Count = 0;
    }

    @Override
    public Iterator<T> iterator() {
        Validate();
        return new Iterator<>() {
            private int idx = -1;

            @Override
            public boolean hasNext() {
                return idx + 1 < Count;
            }

            @Override
            public T next() {
                if (++idx >= Count) throw new NoSuchElementException();
                return Span.Get(idx);
            }
        };
    }

    private void Validate() {
        assert Span.Length() != 0 && Table.Length() != 0;
    }
}
