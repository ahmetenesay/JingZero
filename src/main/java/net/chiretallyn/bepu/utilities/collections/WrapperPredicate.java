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
 * {@link IPredicate} wrapper around an equality test against a target item.
 * <p>Source: {@code BepuUtilities/Collections/WrapperPredicate.cs}</p>
 *
 * @param <T> Type of the objects to compare.
 */
public final class WrapperPredicate<T> implements IPredicate<T> {

    /**
     * Item to match against.
     */
    public T Item;

    /**
     * Creates a default predicate for the given item.
     *
     * @param <T>  Type of the item.
     * @param item Item to compare against other items.
     * @return Predicate testing equality against {@code item}.
     */
    public static <T> WrapperPredicate<T> CreateDefault(T item) {
        WrapperPredicate<T> p = new WrapperPredicate<>();
        p.Item = item;
        return p;
    }

    @Override
    public boolean Matches(T otherItem) {
        return Objects.equals(Item, otherItem);
    }
}
