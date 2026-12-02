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

import java.util.Objects;

/**
 * {@link IEqualityComparerRef} wrapper around default object equality and hashing.
 * <p>Source: {@code BepuUtilities/Collections/WrapperEqualityComparer.cs}</p>
 *
 * @param <T> Type of the objects to compare and hash.
 */
public final class WrapperEqualityComparer<T> implements IEqualityComparerRef<T> {

    /**
     * Creates a default comparer for the given type.
     *
     * @param <T> Value type.
     * @return Default wrapper equality comparer.
     */
    public static <T> WrapperEqualityComparer<T> CreateDefault() {
        return new WrapperEqualityComparer<>();
    }

    @Override
    public boolean Equals(T a, T b) {
        return Objects.equals(a, b);
    }

    @Override
    public int Hash(T item) {
        return Objects.hashCode(item);
    }
}
