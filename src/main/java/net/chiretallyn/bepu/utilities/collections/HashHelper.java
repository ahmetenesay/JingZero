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
 * Contains basic helpers for hashing.
 * <p>Source: {@code BepuUtilities/Collections/QuickDictionary.cs}</p>
 */
public final class HashHelper {

    private HashHelper() {
    }

    /**
     * Redistributes a hash. Useful for converting unique but contiguous hashes into a semirandom distribution.
     *
     * @param hash Hash to redistribute.
     * @return Hashed hash.
     */
    public static int Rehash(int hash) {
        final int a = 6;
        final int b = 13;
        final int c = 25;
        int uhash = hash * 982451653;
        return ((uhash << a) | (uhash >>> (32 - a)))
                ^ ((uhash << b) | (uhash >>> (32 - b)))
                ^ ((uhash << c) | (uhash >>> (32 - c)));
    }
}
