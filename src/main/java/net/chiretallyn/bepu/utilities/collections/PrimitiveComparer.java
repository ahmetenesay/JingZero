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
 * Provides optimized equality testing, comparison, and hashing for primitive types.
 * <p>Source: {@code BepuUtilities/Collections/PrimitiveComparer.cs}</p>
 *
 * @param <T> Type to compare and hash.
 */
public final class PrimitiveComparer<T> implements IEqualityComparerRef<T>, IComparerRef<T> {

    /**
     * Shared stateless singleton instance for {@link Integer}.
     */
    public static final PrimitiveComparer<Integer> INT = new PrimitiveComparer<>();
    /**
     * Shared stateless singleton instance for {@link Long}.
     */
    public static final PrimitiveComparer<Long> LONG = new PrimitiveComparer<>();
    /**
     * Shared stateless singleton instance for {@link Float}.
     */
    public static final PrimitiveComparer<Float> FLOAT = new PrimitiveComparer<>();
    /**
     * Shared stateless singleton instance for {@link Double}.
     */
    public static final PrimitiveComparer<Double> DOUBLE = new PrimitiveComparer<>();
    /**
     * Shared stateless singleton instance for {@link Byte}.
     */
    public static final PrimitiveComparer<Byte> BYTE = new PrimitiveComparer<>();
    /**
     * Shared stateless singleton instance for {@link Short}.
     */
    public static final PrimitiveComparer<Short> SHORT = new PrimitiveComparer<>();

    /**
     * Constructs a primitive comparer.
     */
    public PrimitiveComparer() {
    }

    @Override
    @SuppressWarnings("unchecked")
    public int Compare(T a, T b) {
        if (a instanceof Integer ai && b instanceof Integer bi) return Integer.compare(ai, bi);
        if (a instanceof Long al && b instanceof Long bl) return Long.compare(al, bl);
        if (a instanceof Float af && b instanceof Float bf) return Float.compare(af, bf);
        if (a instanceof Double ad && b instanceof Double bd) return Double.compare(ad, bd);
        if (a instanceof Byte ab && b instanceof Byte bb) return Byte.compare(ab, bb);
        if (a instanceof Short as && b instanceof Short bs) return Short.compare(as, bs);
        if (a instanceof Character ac && b instanceof Character bc) return Character.compare(ac, bc);
        if (a instanceof Boolean ab && b instanceof Boolean bb) return Boolean.compare(ab, bb);
        if (a instanceof Comparable<?> ca) {
            return ((Comparable<T>) ca).compareTo(b);
        }
        assert false : "Should only use the supported primitive types with the primitive comparer.";
        return 0;
    }

    @Override
    public boolean Equals(T a, T b) {
        return Objects.equals(a, b);
    }

    @Override
    public int Hash(T item) {
        return item == null ? 0 : item.hashCode();
    }
}
