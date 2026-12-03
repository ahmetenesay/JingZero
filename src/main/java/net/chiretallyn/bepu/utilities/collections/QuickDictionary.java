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
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Container supporting constant time adds and removes of key-value pairs while preserving fast iteration times.
 * Uses single-step linear probing backed by unmanaged Panama {@link Buffer}s.
 * <p>Source: {@code BepuUtilities/Collections/QuickDictionary.cs}</p>
 *
 * @param <TKey>              Type of key held by the container.
 * @param <TValue>            Type of value held by the container.
 * @param <TEqualityComparer> Type of the equality tester and hash calculator used.
 */
public final class QuickDictionary<TKey, TValue, TEqualityComparer extends IEqualityComparerRef<TKey>>
        implements Iterable<Map.Entry<TKey, TValue>> {

    /**
     * Gets the number of elements in the dictionary.
     */
    public int Count;

    /**
     * Mask for use in performing fast modulo operations for hashes. Requires that the table span is a power of 2.
     */
    public int TableMask;

    /**
     * Desired size of the table relative to the size of the key/value spans in terms of a power of 2.
     */
    public int TablePowerOffset;

    /**
     * Backing memory of the dictionary's table.
     * Slots containing 0 are unused; slots containing higher values are equal to {@code 1 + elementIndex}.
     */
    public Buffer<Integer> Table;

    /**
     * Backing memory containing the keys of the dictionary ({@code 0..Count-1}).
     */
    public Buffer<TKey> Keys;

    /**
     * Backing memory containing the values of the dictionary ({@code 0..Count-1}).
     */
    public Buffer<TValue> Values;

    /**
     * Equality comparer used to compare and hash keys.
     */
    public TEqualityComparer EqualityComparer;

    /**
     * Scratch output holder for {@link #GetTableIndices} to avoid allocations.
     */
    public int lastTableIndex;
    /**
     * Scratch output holder for {@link #GetTableIndices} to avoid allocations.
     */
    public int lastElementIndex;

    /**
     * Creates a new dictionary from preallocated buffers.
     *
     * @param initialKeySpan   Span to use as backing memory of the dictionary keys.
     * @param initialValueSpan Span to use as backing memory of the dictionary values.
     * @param initialTableSpan Span to use as backing memory of the table. Must be zeroed.
     * @param comparer         Comparer to use for the dictionary.
     * @param tablePowerOffset Target size of the table relative to the number of stored elements.
     */
    public QuickDictionary(
            Buffer<TKey> initialKeySpan,
            Buffer<TValue> initialValueSpan,
            Buffer<Integer> initialTableSpan,
            TEqualityComparer comparer,
            int tablePowerOffset) {
        ValidateSpanCapacity(initialKeySpan, initialValueSpan, initialTableSpan);
        this.Keys = initialKeySpan;
        this.Values = initialValueSpan;
        this.Table = initialTableSpan;
        this.Count = 0;
        this.TableMask = Table.Length() - 1;
        this.TablePowerOffset = tablePowerOffset;
        this.EqualityComparer = comparer;
        assert EqualityComparer != null;
    }

    /**
     * Creates a new dictionary backed by {@code pool}.
     *
     * @param initialCapacity Initial target size of the key and value spans.
     * @param tableSizePower  Target capacity relative to the initial capacity as a power of 2.
     * @param pool            Pool used for spans.
     * @param comparer        Comparer to use in the dictionary.
     * @param keyCodec        Unmanaged codec for {@code TKey}.
     * @param valueCodec      Unmanaged codec for {@code TValue}.
     */
    public QuickDictionary(
            int initialCapacity,
            int tableSizePower,
            IUnmanagedMemoryPool pool,
            TEqualityComparer comparer,
            UnmanagedCodec<TKey> keyCodec,
            UnmanagedCodec<TValue> valueCodec) {
        Buffer<TKey> keySpan = pool.TakeAtLeast(initialCapacity, keyCodec);
        Buffer<TValue> valueSpan = pool.TakeAtLeast(keySpan.Length(), valueCodec);
        Buffer<Integer> tableSpan = pool.TakeAtLeast(keySpan.Length() << tableSizePower, UnmanagedCodec.INT);
        tableSpan.Clear(0, tableSpan.Length());
        ValidateSpanCapacity(keySpan, valueSpan, tableSpan);
        this.Keys = keySpan;
        this.Values = valueSpan;
        this.Table = tableSpan;
        this.Count = 0;
        this.TableMask = tableSpan.Length() - 1;
        this.TablePowerOffset = tableSizePower;
        this.EqualityComparer = comparer;
    }

    /**
     * Convenience overload with default {@code tableSizePower = 2}.
     */
    public QuickDictionary(
            int initialCapacity,
            IUnmanagedMemoryPool pool,
            TEqualityComparer comparer,
            UnmanagedCodec<TKey> keyCodec,
            UnmanagedCodec<TValue> valueCodec) {
        this(initialCapacity, 2, pool, comparer, keyCodec, valueCodec);
    }

    private static <TK, TV> void ValidateSpanCapacity(Buffer<TK> keySpan, Buffer<TV> valueSpan, Buffer<Integer> tableSpan) {
        assert tableSpan.Length() >= keySpan.Length() : "The table span must be at least as large as the key span.";
        assert valueSpan.Length() >= keySpan.Length() : "The value span must be at least as large as the key span.";
        assert (tableSpan.Length() & (tableSpan.Length() - 1)) == 0 : "Table span length must be a power of 2.";
    }

    /**
     * Resizes the dictionary's backing buffers for the given size.
     *
     * @param newSize Minimum size of the new key/value block.
     * @param pool    Pool used for spans.
     */
    public void Resize(int newSize, IUnmanagedMemoryPool pool) {
        int targetKeyCapacity = pool.GetCapacityForCount(newSize, Keys.Codec);
        if (targetKeyCapacity != Keys.Length()) {
            Buffer<TKey> newKeySpan = pool.TakeAtLeast(newSize, Keys.Codec);
            Buffer<TValue> newValueSpan = pool.TakeAtLeast(newKeySpan.Length(), Values.Codec);
            Buffer<Integer> newTableSpan = pool.TakeAtLeast(newKeySpan.Length() << TablePowerOffset, UnmanagedCodec.INT);
            newTableSpan.Clear(0, newTableSpan.Length());

            Buffer<TKey> oldKeys = Keys;
            Buffer<TValue> oldValues = Values;
            Buffer<Integer> oldTable = Table;
            int oldCount = Count;

            Keys = newKeySpan;
            Values = newValueSpan;
            Table = newTableSpan;
            Count = 0;
            TableMask = newTableSpan.Length() - 1;
            int newCount = Math.min(oldCount, newKeySpan.Length());
            for (int i = 0; i < newCount; ++i) {
                AddUnsafely(oldKeys.Get(i), oldValues.Get(i));
            }
            pool.Return(oldKeys);
            pool.Return(oldValues);
            pool.Return(oldTable);
        }
    }

    /**
     * Returns the resources associated with the dictionary to pools.
     *
     * @param pool Pool used for spans.
     */
    public void Dispose(IUnmanagedMemoryPool pool) {
        pool.Return(Keys);
        pool.Return(Values);
        pool.Return(Table);
    }

    /**
     * Ensures that the dictionary has enough room to hold the specified number of elements.
     *
     * @param count Number of elements to hold.
     * @param pool  Pool used for spans.
     */
    public void EnsureCapacity(int count, IUnmanagedMemoryPool pool) {
        if (count > Keys.Length()) {
            Resize(count, pool);
        }
    }

    /**
     * Shrinks the internal buffers to the smallest acceptable size and releases the old buffers to the pools.
     *
     * @param pool Pool used for spans.
     */
    public void Compact(IUnmanagedMemoryPool pool) {
        Validate();
        int targetKeyCapacity = pool.GetCapacityForCount(Count, Keys.Codec);
        if (targetKeyCapacity < Keys.Length()) {
            Resize(Count, pool);
        }
    }

    public boolean GetTableIndices(TKey element, int[] outTableAndElementIndices) {
        boolean found = GetTableIndices(element);
        outTableAndElementIndices[0] = lastTableIndex;
        outTableAndElementIndices[1] = lastElementIndex;
        return found;
    }

    /**
     * Gets the index of the element in the table. Stores {@code tableIndex} in {@link #lastTableIndex}
     * and {@code elementIndex} in {@link #lastElementIndex}.
     *
     * @param element Element key to look up.
     * @return True if the element is present in the dictionary, false otherwise.
     */
    public boolean GetTableIndices(TKey element) {
        Validate();
        int tableIndex = HashHelper.Rehash(EqualityComparer.Hash(element)) & TableMask;
        int elementIndex;
        while ((elementIndex = Table.getInt(tableIndex)) > 0) {
            if (EqualityComparer.Equals(Keys.Get(--elementIndex), element)) {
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

    /**
     * Gets the index of the key in the dictionary values list if it exists.
     *
     * @param key Key to get the index of.
     * @return The index of the key if present, -1 otherwise.
     */
    public int IndexOf(TKey key) {
        Validate();
        GetTableIndices(key);
        return lastElementIndex;
    }

    /**
     * Checks if a given key already belongs to the dictionary.
     *
     * @param key Key to test for.
     * @return True if the key already belongs to the dictionary, false otherwise.
     */
    public boolean ContainsKey(TKey key) {
        Validate();
        return GetTableIndices(key);
    }

    /**
     * Tries to retrieve the value associated with a key into {@code valueOut}.
     *
     * @param key      Key to look up.
     * @param valueOut Destination carrier populated if found.
     * @return True if a value was found, false otherwise.
     */
    public boolean TryGetValue(TKey key, TValue valueOut) {
        Validate();
        if (GetTableIndices(key)) {
            Values.Get(lastElementIndex, valueOut);
            return true;
        }
        return false;
    }

    /**
     * Returns the value associated with {@code key}, or {@code null} if not found.
     *
     * @param key Key to look up.
     * @return Value if found, or {@code null}.
     */
    public TValue TryGetValueOrNull(TKey key) {
        Validate();
        if (GetTableIndices(key)) {
            return Values.Get(lastElementIndex);
        }
        return null;
    }

    /**
     * Attempts to find the index of the given key, or allocates a new slot without resizing.
     * The found or allocated slot index is stored in {@link #lastElementIndex}.
     *
     * @param key Key to find or allocate a slot for.
     * @return True if already present, false if newly allocated.
     */
    public boolean FindOrAllocateSlotUnsafely(TKey key) {
        Validate();
        ValidateUnsafeAdd();
        if (GetTableIndices(key)) {
            return true;
        }
        int slotIndex = Count++;
        Keys.Set(slotIndex, key);
        Table.setInt(lastTableIndex, Count);
        lastElementIndex = slotIndex;
        return false;
    }

    /**
     * Attempts to find the index of the given key, or allocates a new slot (resizing if necessary).
     * The found or allocated slot index is stored in {@link #lastElementIndex}.
     *
     * @param key  Key to find or allocate a slot for.
     * @param pool Pool used to resize if necessary.
     * @return True if already present, false if newly allocated.
     */
    public boolean FindOrAllocateSlot(TKey key, IUnmanagedMemoryPool pool) {
        Validate();
        if (Count == Keys.Length()) {
            Resize(Math.max(1, Count * 2), pool);
        }
        if (GetTableIndices(key)) {
            return true;
        }
        int slotIndex = Count++;
        Keys.Set(slotIndex, key);
        Table.setInt(lastTableIndex, Count);
        lastElementIndex = slotIndex;
        return false;
    }

    /**
     * Adds a pair to the dictionary, replacing any existing pair for the key. Does not resize.
     *
     * @param key   Key of the pair.
     * @param value Value of the pair.
     * @return True if newly added, false if replaced.
     */
    public boolean AddAndReplaceUnsafely(TKey key, TValue value) {
        Validate();
        ValidateUnsafeAdd();
        if (GetTableIndices(key)) {
            Keys.Set(lastElementIndex, key);
            Values.Set(lastElementIndex, value);
            return false;
        }
        Keys.Set(Count, key);
        Values.Set(Count, value);
        Table.setInt(lastTableIndex, ++Count);
        return true;
    }

    /**
     * Adds a pair to the dictionary if not already present. Does not resize.
     *
     * @param key   Key of the pair.
     * @param value Value of the pair.
     * @return True if added, false if already present.
     */
    public boolean AddUnsafely(TKey key, TValue value) {
        Validate();
        ValidateUnsafeAdd();
        if (GetTableIndices(key)) {
            return false;
        }
        Keys.Set(Count, key);
        Values.Set(Count, value);
        Table.setInt(lastTableIndex, ++Count);
        return true;
    }

    /**
     * Adds or replaces a pair, resizing if necessary.
     *
     * @param key   Key of the pair.
     * @param value Value of the pair.
     * @param pool  Pool used for resizing.
     * @return True if newly added, false if replaced.
     */
    public boolean AddAndReplace(TKey key, TValue value, IUnmanagedMemoryPool pool) {
        if (Count == Keys.Length()) {
            Resize(Math.max(1, Count * 2), pool);
        }
        return AddAndReplaceUnsafely(key, value);
    }

    /**
     * Adds a pair to the dictionary if not already present, resizing if necessary.
     *
     * @param key   Key of the pair.
     * @param value Value of the pair.
     * @param pool  Pool used for resizing.
     * @return True if added, false if already present.
     */
    public boolean Add(TKey key, TValue value, IUnmanagedMemoryPool pool) {
        Validate();
        if (Count == Keys.Length()) {
            Resize(Math.max(1, Count * 2), pool);
        }
        return AddUnsafely(key, value);
    }

    /**
     * Removes an element from the dictionary according to its table and element index.
     *
     * @param tableIndex   Index of the table entry associated with the element.
     * @param elementIndex Index of the element in the contiguous key/value arrays.
     */
    public void FastRemove(int tableIndex, int elementIndex) {
        int moveCandidateIndex;
        int gapIndex = tableIndex;
        while ((moveCandidateIndex = Table.getInt(tableIndex = (tableIndex + 1) & TableMask)) > 0) {
            --moveCandidateIndex;
            int desiredIndex = HashHelper.Rehash(EqualityComparer.Hash(Keys.Get(moveCandidateIndex))) & TableMask;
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
            Keys.CopyTo(Count, Keys, elementIndex, 1);
            Values.CopyTo(Count, Values, elementIndex, 1);
            GetTableIndices(Keys.Get(elementIndex));
            Table.setInt(lastTableIndex, elementIndex + 1);
        }
        Keys.Clear(Count, 1);
        Values.Clear(Count, 1);
    }

    /**
     * Removes a pair associated with a key if it belongs to the dictionary. Does not preserve order.
     *
     * @param key Key of the pair to remove.
     * @return True if found and removed, false otherwise.
     */
    public boolean FastRemove(TKey key) {
        Validate();
        if (GetTableIndices(key)) {
            FastRemove(lastTableIndex, lastElementIndex);
            return true;
        }
        return false;
    }

    /**
     * Removes all elements from the dictionary.
     */
    public void Clear() {
        Table.Clear(0, Table.Length());
        if (Count > 0) {
            Keys.Clear(0, Count);
            Values.Clear(0, Count);
        }
        Count = 0;
    }

    /**
     * Removes all elements from the dictionary without clearing keys/values backing memory.
     */
    public void FastClear() {
        Table.Clear(0, Table.Length());
        Count = 0;
    }

    @Override
    public Iterator<Map.Entry<TKey, TValue>> iterator() {
        Validate();
        return new Iterator<>() {
            private int idx = -1;

            @Override
            public boolean hasNext() {
                return idx + 1 < Count;
            }

            @Override
            public Map.Entry<TKey, TValue> next() {
                if (++idx >= Count) throw new NoSuchElementException();
                return Map.entry(Keys.Get(idx), Values.Get(idx));
            }
        };
    }

    private void Validate() {
        assert Keys.Length() != 0 && Values.Length() != 0 && Table.Length() != 0;
    }

    private void ValidateUnsafeAdd() {
        assert Count < Keys.Length() : "Unsafe adders require sufficient capacity.";
    }
}
