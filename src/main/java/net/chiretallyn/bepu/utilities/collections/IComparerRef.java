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
 * Defines a type capable of comparing two objects passed by reference.
 * <p>Source: {@code BepuUtilities/Collections/IComparerRef.cs}</p>
 *
 * @param <T> Type of the objects to compare.
 */
@FunctionalInterface
public interface IComparerRef<T> {
    /**
     * Compares two values.
     *
     * @param a First value.
     * @param b Second value.
     * @return Negative if {@code a < b}, positive if {@code a > b}, zero if equal.
     */
    int Compare(T a, T b);
}
