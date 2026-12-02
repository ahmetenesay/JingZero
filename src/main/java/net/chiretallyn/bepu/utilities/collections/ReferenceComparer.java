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
 * Provides equality comparison and hashing for reference types using object identity.
 * <p>Source: {@code BepuUtilities/Collections/ReferenceComparer.cs}</p>
 *
 * @param <T> Type to compare for equality and hash.
 */
public final class ReferenceComparer<T> implements IEqualityComparerRef<T> {

    public ReferenceComparer() {
    }

    @Override
    public boolean Equals(T a, T b) {
        return a == b;
    }

    @Override
    public int Hash(T item) {
        return System.identityHashCode(item);
    }
}
