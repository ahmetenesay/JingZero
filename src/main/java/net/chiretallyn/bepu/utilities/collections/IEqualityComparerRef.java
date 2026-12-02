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

/**
 * Defines a type capable of performing the hashing and equality comparisons necessary for hash based collections.
 * <p>Source: {@code BepuUtilities/Collections/IEqualityComparerRef.cs}</p>
 *
 * @param <T> Type of the elements to be hashed and compared.
 */
public interface IEqualityComparerRef<T> {
    /**
     * Computes a hash code for the given item.
     *
     * @param item Item to hash.
     * @return 32-bit hash code.
     */
    int Hash(T item);

    /**
     * Tests two items for equality.
     *
     * @param a First item.
     * @param b Second item.
     * @return True if equal, false otherwise.
     */
    boolean Equals(T a, T b);
}
