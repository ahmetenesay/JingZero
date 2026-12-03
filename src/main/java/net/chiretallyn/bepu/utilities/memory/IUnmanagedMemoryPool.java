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

/**
 * Defines a type that is capable of rapidly serving requests for allocation and deallocation of unmanaged memory.
 * <p>Source: {@code BepuUtilities/Memory/IUnmanagedMemoryPool.cs}</p>
 */
public interface IUnmanagedMemoryPool extends AutoCloseable {

    /**
     * Takes a buffer large enough to contain a number of elements of a given type. Capacity may be larger than requested.
     *
     * @param <T>   Type of the elements in the buffer.
     * @param count Desired minimum capacity of the buffer in typed elements.
     * @param codec Unmanaged layout codec for {@code T}.
     * @return Buffer large enough to contain the requested number of elements.
     */
    <T> Buffer<T> TakeAtLeast(int count, UnmanagedCodec<T> codec);

    /**
     * Takes a typed buffer of the requested size from the pool.
     *
     * @param <T>   Type of the instances in the buffer.
     * @param count Desired capacity of the buffer in typed elements.
     * @param codec Unmanaged layout codec for {@code T}.
     * @return Typed buffer of the requested size.
     */
    <T> Buffer<T> Take(int count, UnmanagedCodec<T> codec);

    /**
     * Returns a buffer to the pool. The buffer reference's fields are cleared.
     *
     * @param <T>    Type of the buffer's elements.
     * @param buffer Buffer to return to the pool. The reference will be cleared.
     */
    <T> void Return(Buffer<T> buffer);

    /**
     * Gets the capacity of a buffer that would be returned by the pool if a given element count was requested from {@code TakeAtLeast}.
     *
     * @param <T>   Type of the elements being requested.
     * @param count Number of elements to request.
     * @param codec Unmanaged layout codec for {@code T}.
     * @return Capacity of a buffer that would be returned if the given element count was requested.
     */
    <T> int GetCapacityForCount(int count, UnmanagedCodec<T> codec);

    /**
     * Returns a buffer to the pool by id.
     * <p>
     * Pools zero out the passed-in buffer by convention. This costs very little and avoids a wide variety of bugs
     * (either directly or by forcing fast failure). This "Unsafe" overload should be used only in cases where
     * there's a reason to bypass the clear; the naming is intended to dissuade casual use.
     * </p>
     *
     * @param id Id of the buffer to return to the pool.
     */
    void ReturnUnsafely(int id);

    /**
     * Resizes a typed buffer to the smallest size available in the pool which contains the target size. Copies a subset of elements into the new buffer.
     * Final buffer size is at least as large as the target size and may be larger.
     *
     * @param <T>        Type of the buffer to resize.
     * @param buffer     Buffer reference to resize (mutated in place).
     * @param targetSize Number of elements to resize the buffer for.
     * @param copyCount  Number of elements to copy into the new buffer from the old buffer. Contents of slots outside the copied range in the resized buffer are undefined.
     */
    <T> Buffer<T> ResizeToAtLeast(Buffer<T> buffer, int targetSize, int copyCount);

    /**
     * Resizes a buffer to the target size. Copies a subset of elements into the new buffer.
     *
     * @param <T>        Type of the buffer to resize.
     * @param buffer     Buffer reference to resize (mutated in place).
     * @param targetSize Number of elements to resize the buffer for.
     * @param copyCount  Number of elements to copy into the new buffer from the old buffer.
     */
    <T> Buffer<T> Resize(Buffer<T> buffer, int targetSize, int copyCount);

    /**
     * Returns all allocations in the pool to sources. Any outstanding buffers will be invalidated silently.
     * The pool will remain in a usable state after clearing.
     */
    void Clear();

    /**
     * Computes the total number of bytes allocated from the memory source in this pool.
     * Includes allocated memory regardless of whether it currently has outstanding references.
     *
     * @return Total number of bytes allocated from the backing memory source in this pool.
     */
    long GetTotalAllocatedByteCount();

    /**
     * Releases all backing allocations, matching C# {@code IDisposable.Dispose()}.
     */
    default void Dispose() {
        Clear();
    }

    @Override
    default void close() {
        Dispose();
    }
}
