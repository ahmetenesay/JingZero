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
package net.chiretallyn.bepu.physics.collisiondetection;

import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.ValueCodec;

import java.lang.foreign.MemorySegment;

/**
 * Off-heap dynamically-typed raw byte list used by pair caches and collision batchers.
 * <p>Source: {@code BepuPhysics/CollisionDetection/UntypedList.cs}</p>
 */
public final class UntypedList {
    public Buffer<Byte> Buffer = net.chiretallyn.bepu.utilities.memory.Buffer.empty(ValueCodec.BYTE);
    public int Count;
    public int ByteCount;
    public int ElementSizeInBytes;

    public UntypedList() {
    }

    public UntypedList(int elementSizeInBytes, int initialCapacityInElements, BufferPool pool) {
        this.Buffer = pool.TakeAtLeast(ValueCodec.BYTE, Math.max(1, initialCapacityInElements * elementSizeInBytes));
        this.Count = 0;
        this.ByteCount = 0;
        this.ElementSizeInBytes = elementSizeInBytes;
    }

    public void EnsureCapacityInBytes(int elementSizeInBytes, int targetCapacityInBytes, BufferPool pool) {
        assert ElementSizeInBytes == 0 || ElementSizeInBytes == elementSizeInBytes
                : "Ensuring capacity should not change an already existing list's element size in bytes.";
        ElementSizeInBytes = elementSizeInBytes;
        if (!Buffer.Allocated() || Buffer.Length() < targetCapacityInBytes) {
            Buffer = pool.ResizeToAtLeast(ValueCodec.BYTE, Buffer, targetCapacityInBytes, ByteCount);
        }
    }

    public MemorySegment GetSliceFromBytes(int byteIndex) {
        return Buffer.Memory.asSlice(byteIndex, ElementSizeInBytes);
    }

    public MemorySegment GetSlice(int index) {
        return Buffer.Memory.asSlice((long) index * ElementSizeInBytes, ElementSizeInBytes);
    }

    public <T> T GetFromBytes(ValueCodec<T> codec, int byteIndex) {
        return codec.read(Buffer.Memory, byteIndex);
    }

    public <T> void SetFromBytes(ValueCodec<T> codec, int byteIndex, T value) {
        codec.write(Buffer.Memory, byteIndex, value);
    }

    public <T> T Get(ValueCodec<T> codec, int index) {
        return codec.read(Buffer.Memory, (long) index * ElementSizeInBytes);
    }

    public int AllocateUnsafely() {
        int byteIndex = ByteCount;
        ByteCount += ElementSizeInBytes;
        Count++;
        return byteIndex;
    }

    /**
     * Allocates an element in the list, initializing or growing the backing buffer if needed.
     *
     * @return Index of the element in bytes within the list's buffer.
     */
    public int Allocate(int elementSizeInBytes, int minimumElementCount, BufferPool pool) {
        int newSize = ByteCount + elementSizeInBytes;
        if (!Buffer.Allocated()) {
            ElementSizeInBytes = elementSizeInBytes;
            Buffer = pool.TakeAtLeast(ValueCodec.BYTE, Math.max(newSize, minimumElementCount * elementSizeInBytes));
        } else {
            assert elementSizeInBytes == ElementSizeInBytes;
            if (newSize > Buffer.Length()) {
                Buffer<Byte> newBuf = pool.TakeAtLeast(ValueCodec.BYTE, newSize);
                if (ByteCount > 0) {
                    MemorySegment.copy(Buffer.Memory, 0, newBuf.Memory, 0, ByteCount);
                }
                pool.ReturnUnsafely(Buffer.Id);
                Buffer = newBuf;
            }
        }
        int byteIndex = ByteCount;
        ByteCount = newSize;
        Count++;
        return byteIndex;
    }

    public <T> int Add(ValueCodec<T> codec, T data, int minimumCount, BufferPool pool) {
        int byteIndex = Allocate(codec.byteSize(), minimumCount, pool);
        codec.write(Buffer.Memory, byteIndex, data);
        return byteIndex;
    }

    public void Dispose(BufferPool pool) {
        if (Buffer.Allocated()) {
            pool.Return(Buffer);
            Buffer = net.chiretallyn.bepu.utilities.memory.Buffer.empty(ValueCodec.BYTE);
        }
        Count = 0;
        ByteCount = 0;
    }
}
