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

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Objects;

/**
 * Span over an unmanaged memory region backed by a Java 25 Panama {@link MemorySegment}.
 * <p>Source: {@code BepuUtilities/Memory/Buffer.cs}</p>
 *
 * @param <T> Type of the memory exposed by the span.
 */
public final class Buffer<T> {

    /**
     * Pointer/segment to the beginning of the memory backing this buffer.
     */
    public MemorySegment Memory;
    /**
     * Implementation specific identifier of the raw buffer set by its source.
     * If taken from a {@link BufferPool}, {@code Id} includes the index in the power pool from which it was taken.
     */
    public int Id;
    /**
     * Unmanaged struct codec defining element byte size and serialization layout.
     */
    public UnmanagedCodec<T> Codec;
    int length;

    /**
     * Creates an unallocated default buffer with the given codec.
     *
     * @param codec Unmanaged layout codec for {@code T}.
     */
    public Buffer(UnmanagedCodec<T> codec) {
        this.Memory = MemorySegment.NULL;
        this.length = 0;
        this.Id = 0;
        this.Codec = codec;
    }

    /**
     * Creates an unallocated empty buffer for the given codec.
     */
    public static <T> Buffer<T> empty(UnmanagedCodec<T> codec) {
        return new Buffer<>(codec);
    }

    /**
     * Creates a new buffer.
     *
     * @param memory Memory to back the buffer.
     * @param length Length of the buffer in terms of the specified type.
     * @param id     Id of the buffer.
     * @param codec  Unmanaged layout codec for {@code T}.
     */
    public Buffer(MemorySegment memory, int length, int id, UnmanagedCodec<T> codec) {
        this.Memory = (memory == null) ? MemorySegment.NULL : memory;
        this.length = length;
        this.Id = id;
        this.Codec = codec;
    }

    /**
     * Creates a new buffer with default id {@code -1}.
     *
     * @param memory Memory to back the buffer.
     * @param length Length of the buffer in terms of the specified type.
     * @param codec  Unmanaged layout codec for {@code T}.
     */
    public Buffer(MemorySegment memory, int length, UnmanagedCodec<T> codec) {
        this(memory, length, -1, codec);
    }

    /**
     * Allocates a new buffer from a pool.
     *
     * @param length Length of the buffer in terms of elements of type {@code T}.
     * @param pool   Pool to allocate from.
     * @param codec  Unmanaged layout codec for {@code T}.
     */
    public Buffer(int length, IUnmanagedMemoryPool pool, UnmanagedCodec<T> codec) {
        Buffer<T> taken = pool.Take(length, codec);
        this.Memory = taken.Memory;
        this.length = taken.length;
        this.Id = taken.Id;
        this.Codec = codec;
    }

    /**
     * Gets a typed value from a byte buffer by an index in terms of the type.
     *
     * @param <T>    Target element type.
     * @param buffer Byte buffer to interpret.
     * @param index  Index into the buffer in terms of the specified type instead of bytes.
     * @param codec  Codec of {@code T}.
     * @param dst    Destination carrier to populate.
     */
    public static <T> void Get(Buffer<Byte> buffer, int index, UnmanagedCodec<T> codec, T dst) {
        assert index >= 0 && (long) index * codec.byteSize() < buffer.Length() : "Index out of range.";
        codec.read(buffer.Memory, (long) index * codec.byteSize(), dst);
    }

    /**
     * Copies buffer metadata from {@code other} into {@code this} (simulating C# struct assignment).
     */
    public void copyFrom(Buffer<T> other) {
        this.Memory = other.Memory;
        this.length = other.length;
        this.Id = other.Id;
        this.Codec = other.Codec;
    }

    /**
     * Resets this buffer handle to its default unallocated state (equivalent to C# {@code buffer = default}).
     */
    public void resetDefault() {
        this.Memory = MemorySegment.NULL;
        this.length = 0;
        this.Id = 0;
    }

    /**
     * Returns a buffer to a pool. This should only be used if the specified pool is the same as the one used to allocate the buffer.
     *
     * @param pool Pool to return the buffer to.
     */
    public void Dispose(IUnmanagedMemoryPool pool) {
        pool.Return(this);
    }

    /**
     * Reads the element at {@code index} into {@code dst} without heap allocation.
     *
     * @param index Index of the element to read.
     * @param dst   Destination carrier instance.
     */
    public void Get(int index, T dst) {
        assert index >= 0 && index < length : "Index out of range: " + index + " (len=" + length + ")";
        Codec.read(Memory, (long) index * Codec.byteSize(), dst);
    }

    /**
     * Reads the element at {@code index} and returns a carrier value.
     *
     * @param index Index of the element to read.
     * @return Element at {@code index}.
     */
    public T Get(int index) {
        assert index >= 0 && index < length : "Index out of range: " + index + " (len=" + length + ")";
        return Codec.readNew(Memory, (long) index * Codec.byteSize());
    }

    /**
     * Writes {@code value} into the element slot at {@code index}.
     *
     * @param index Index of the element to write.
     * @param value Value to store.
     */
    public void Set(int index, T value) {
        assert index >= 0 && index < length : "Index out of range: " + index + " (len=" + length + ")";
        Codec.write(Memory, (long) index * Codec.byteSize(), value);
    }

    /**
     * Lowercase convenience alias for {@link #Get(int)}.
     */
    public T get(int index) {
        return Get(index);
    }

    /**
     * Lowercase convenience alias for {@link #Set(int, Object)}.
     */
    public void set(int index, T value) {
        Set(index, value);
    }

    // === Zero-boxing primitive fast-path accessors ===

    /**
     * Direct zero-boxing byte read at {@code index}.
     */
    public byte getByte(int index) {
        assert index >= 0 && index < length : "Index out of range.";
        return Memory.get(ValueLayout.JAVA_BYTE, index);
    }

    /**
     * Direct zero-boxing byte write at {@code index}.
     */
    public void setByte(int index, byte value) {
        assert index >= 0 && index < length : "Index out of range.";
        Memory.set(ValueLayout.JAVA_BYTE, index, value);
    }

    /**
     * Direct zero-boxing int read at {@code index}.
     */
    public int getInt(int index) {
        assert index >= 0 && index < length : "Index out of range.";
        return Memory.get(ValueLayout.JAVA_INT_UNALIGNED, (long) index << 2);
    }

    /**
     * Direct zero-boxing int write at {@code index}.
     */
    public void setInt(int index, int value) {
        assert index >= 0 && index < length : "Index out of range.";
        Memory.set(ValueLayout.JAVA_INT_UNALIGNED, (long) index << 2, value);
    }

    /**
     * Direct zero-boxing long read at {@code index}.
     */
    public long getLong(int index) {
        assert index >= 0 && index < length : "Index out of range.";
        return Memory.get(ValueLayout.JAVA_LONG_UNALIGNED, (long) index << 3);
    }

    /**
     * Direct zero-boxing long write at {@code index}.
     */
    public void setLong(int index, long value) {
        assert index >= 0 && index < length : "Index out of range.";
        Memory.set(ValueLayout.JAVA_LONG_UNALIGNED, (long) index << 3, value);
    }

    /**
     * Direct zero-boxing float read at {@code index}.
     */
    public float getFloat(int index) {
        assert index >= 0 && index < length : "Index out of range.";
        return Memory.get(ValueLayout.JAVA_FLOAT_UNALIGNED, (long) index << 2);
    }

    /**
     * Direct zero-boxing float write at {@code index}.
     */
    public void setFloat(int index, float value) {
        assert index >= 0 && index < length : "Index out of range.";
        Memory.set(ValueLayout.JAVA_FLOAT_UNALIGNED, (long) index << 2, value);
    }

    /**
     * Gets a pointer/slice to the element at the given index.
     *
     * @param index Index of the element to retrieve a slice for.
     * @return MemorySegment starting at the element at {@code index}.
     */
    public MemorySegment GetPointer(int index) {
        assert index >= 0 && index < length : "Index out of range.";
        long elemSize = Codec.byteSize();
        return Memory.asSlice((long) index * elemSize, (long) (length - index) * elemSize);
    }

    /**
     * Creates a view of a subset of the buffer's memory.
     *
     * @param start Index at which to start the sliced buffer.
     * @param count Number of elements to include in the sliced buffer.
     * @return Buffer spanning the specified subset of the original buffer.
     */
    public Buffer<T> Slice(int start, int count) {
        ValidateRegion(start, count);
        long elemSize = Codec.byteSize();
        long byteOffset = (long) start * elemSize;
        long byteLen = (long) count * elemSize;
        MemorySegment slicedSeg = (byteLen == 0L && Memory.equals(MemorySegment.NULL))
                ? MemorySegment.NULL
                : Memory.asSlice(byteOffset, byteLen);
        return new Buffer<>(slicedSeg, count, Id, Codec);
    }

    /**
     * Creates a view of a subset of the buffer's memory, starting from the first index.
     *
     * @param count Number of elements to include in the sliced buffer.
     * @return Buffer spanning the specified subset of the original buffer.
     */
    public Buffer<T> Slice(int count) {
        ValidateRegion(0, count);
        long byteLen = (long) count * Codec.byteSize();
        MemorySegment slicedSeg = (byteLen == 0L && Memory.equals(MemorySegment.NULL))
                ? MemorySegment.NULL
                : Memory.asSlice(0L, byteLen);
        return new Buffer<>(slicedSeg, count, Id, Codec);
    }

    /**
     * Gets the length of the buffer in typed elements.
     *
     * @return Length of the buffer in elements.
     */
    public int Length() {
        return length;
    }

    /**
     * Gets whether the buffer references non-null memory.
     *
     * @return True if backing memory is non-null.
     */
    public boolean Allocated() {
        return Memory != null && !Memory.equals(MemorySegment.NULL);
    }

    /**
     * Zeroes out the buffer's memory.
     *
     * @param start Start location in the buffer.
     * @param count Number of elements to clear beyond the start index.
     */
    public void Clear(int start, int count) {
        ValidateRegion(start, count);
        if (count <= 0) return;
        long elemSize = Codec.byteSize();
        Memory.asSlice((long) start * elemSize, (long) count * elemSize).fill((byte) 0);
    }

    /**
     * Copies buffer data into another buffer.
     *
     * @param sourceStart Start index in the source buffer.
     * @param target      Target buffer to copy into.
     * @param targetStart Start index in the target buffer.
     * @param count       Number of elements to copy from the source buffer into the target buffer.
     */
    public void CopyTo(int sourceStart, Buffer<T> target, int targetStart, int count) {
        SpanHelper.Copy(this, sourceStart, target, targetStart, count);
    }

    /**
     * Copies buffer data into an array.
     *
     * @param sourceStart Start index in the source buffer.
     * @param target      Target array to copy into.
     * @param targetStart Start index in the target array.
     * @param count       Number of elements to copy.
     */
    public void CopyTo(int sourceStart, T[] target, int targetStart, int count) {
        SpanHelper.Copy(this, sourceStart, target, targetStart, count);
    }

    /**
     * Copies array data into this buffer.
     *
     * @param source      Source array to copy from.
     * @param sourceStart Start index in the source array.
     * @param targetStart Start index in this buffer.
     * @param count       Number of elements to copy.
     */
    public void CopyFrom(T[] source, int sourceStart, int targetStart, int count) {
        SpanHelper.Copy(source, sourceStart, this, targetStart, count);
    }

    /**
     * Gets the index of an element in the buffer using the type's default comparer.
     *
     * @param element Element to look for in the buffer.
     * @param start   Start index at which to begin the search.
     * @param count   Number of elements to scan beyond the start index.
     * @return Index of the element in the buffer if found, -1 otherwise.
     */
    public int IndexOf(T element, int start, int count) {
        ValidateRegion(start, count);
        int end = start + count;
        if (Codec.isPrimitive()) {
            for (int i = start; i < end; ++i) {
                if (Objects.equals(Get(i), element)) {
                    return i;
                }
            }
            return -1;
        } else {
            T scratch = Codec.create();
            for (int i = start; i < end; ++i) {
                Get(i, scratch);
                if (Codec.equalsValue(scratch, element)) {
                    return i;
                }
            }
            return -1;
        }
    }

    /**
     * Gets the index of the first element that matches a provided predicate.
     *
     * @param predicate Predicate to test each element with.
     * @param start     Start index at which to begin the search.
     * @param count     Number of elements to scan beyond the start index.
     * @return Index of the first matching element in the buffer if any, -1 otherwise.
     */
    public int IndexOf(IPredicate<T> predicate, int start, int count) {
        ValidateRegion(start, count);
        int end = start + count;
        if (Codec.isPrimitive()) {
            for (int i = start; i < end; ++i) {
                if (predicate.Matches(Get(i))) {
                    return i;
                }
            }
        } else {
            T scratch = Codec.create();
            for (int i = start; i < end; ++i) {
                Get(i, scratch);
                if (predicate.Matches(scratch)) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * Creates a typed region from the raw buffer with the largest capacity that can fit within the allocated bytes.
     *
     * @param <TCast>     Type of the target buffer.
     * @param targetCodec Codec for {@code TCast}.
     * @return Typed buffer of maximum extent within the current buffer.
     */
    public <TCast> Buffer<TCast> As(UnmanagedCodec<TCast> targetCodec) {
        long totalBytes = (long) length * Codec.byteSize();
        int count = (int) (totalBytes / targetCodec.byteSize());
        return new Buffer<>(Memory, count, Id, targetCodec);
    }

    void ValidateRegion(int start, int count) {
        assert start >= 0 : "The start of a region must be within the buffer's extent.";
        assert start + count <= length : "The end of a region must be within the buffer's extent.";
    }
}
