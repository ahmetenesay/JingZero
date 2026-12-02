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

import java.lang.foreign.MemorySegment;

/**
 * Helper utilities for power-of-two span sizing and bulk unmanaged buffer copies.
 * <p>Source: {@code BepuUtilities/Memory/SpanHelper.cs}</p>
 */
public final class SpanHelper {

    /**
     * The highest size span exponent. The largest span is {@code 2^MaximumSpanSizePower}. This avoids overflow.
     */
    public static final int MaximumSpanSizePower = 30;

    private SpanHelper() {
    }

    static void ValidatePower(int power) {
        assert power >= 0 && power <= MaximumSpanSizePower
                : "Power must be from 0 to " + MaximumSpanSizePower + ", inclusive.";
    }

    /**
     * Computes the lowest integer N such that {@code 2^N >= i}.
     *
     * @param i Integer to compute the power of.
     * @return Lowest integer N such that {@code 2^N >= i}.
     */
    public static int GetContainingPowerOf2(int i) {
        int unsigned = (i == 0) ? 1 : i;
        return 32 - Integer.numberOfLeadingZeros(unsigned - 1);
    }

    /**
     * Rounds a positive 32-bit value up to the next power of 2 (matching C# {@code BitOperations.RoundUpToPowerOf2}).
     *
     * @param value Value to round up.
     * @return Smallest power of 2 greater than or equal to {@code value}.
     */
    public static int RoundUpToPowerOf2(int value) {
        if (value <= 1) return 1;
        return 1 << (32 - Integer.numberOfLeadingZeros(value - 1));
    }

    /**
     * Tests if a class represents a primitive or primitive-wrapper type.
     *
     * @param type Type to check for primitiveness.
     * @return True if the type is one of the primitive types, false otherwise.
     */
    public static boolean IsPrimitive(Class<?> type) {
        return type.isPrimitive()
                || type == Boolean.class
                || type == Byte.class
                || type == Short.class
                || type == Integer.class
                || type == Long.class
                || type == Character.class
                || type == Float.class
                || type == Double.class;
    }

    /**
     * Copies data from one buffer to another.
     *
     * @param <T>         Type of element being copied.
     * @param source      Source buffer to pull elements from.
     * @param sourceIndex Index in the buffer to start pulling elements from.
     * @param target      Target buffer to set values.
     * @param targetIndex Index in the buffer to start putting elements into.
     * @param count       Number of elements to copy.
     */
    public static <T> void Copy(Buffer<T> source, int sourceIndex, Buffer<T> target, int targetIndex, int count) {
        if (count <= 0) return;
        assert targetIndex >= 0 && targetIndex + count <= target.Length()
                : "Can't perform a copy that extends beyond the target span.";
        assert sourceIndex >= 0 && sourceIndex + count <= source.Length()
                : "Can't perform a copy that extends beyond the source span.";
        long elemSize = source.Codec.byteSize();
        MemorySegment.copy(
                source.Memory, (long) sourceIndex * elemSize,
                target.Memory, (long) targetIndex * elemSize,
                (long) count * elemSize);
    }

    /**
     * Copies data from a buffer to an array.
     *
     * @param <T>         Type of element being copied.
     * @param source      Source buffer to pull elements from.
     * @param sourceIndex Index in the buffer to start pulling elements from.
     * @param target      Target array to set values into.
     * @param targetIndex Index in the array to start putting elements into.
     * @param count       Number of elements to copy.
     */
    public static <T> void Copy(Buffer<T> source, int sourceIndex, T[] target, int targetIndex, int count) {
        if (count <= 0) return;
        assert targetIndex >= 0 && targetIndex + count <= target.length
                : "Can't perform a copy that extends beyond the target span.";
        assert sourceIndex >= 0 && sourceIndex + count <= source.Length()
                : "Can't perform a copy that extends beyond the source span.";
        for (int i = 0; i < count; ++i) {
            target[targetIndex + i] = source.Get(sourceIndex + i);
        }
    }

    /**
     * Copies data from an array into a buffer.
     *
     * @param <T>         Type of element being copied.
     * @param source      Source array to pull elements from.
     * @param sourceIndex Index in the array to start pulling elements from.
     * @param target      Target buffer to set values into.
     * @param targetIndex Index in the buffer to start putting elements into.
     * @param count       Number of elements to copy.
     */
    public static <T> void Copy(T[] source, int sourceIndex, Buffer<T> target, int targetIndex, int count) {
        if (count <= 0) return;
        assert targetIndex >= 0 && targetIndex + count <= target.Length()
                : "Can't perform a copy that extends beyond the target span.";
        assert sourceIndex >= 0 && sourceIndex + count <= source.length
                : "Can't perform a copy that extends beyond the source span.";
        for (int i = 0; i < count; ++i) {
            target.Set(targetIndex + i, source[sourceIndex + i]);
        }
    }
}
