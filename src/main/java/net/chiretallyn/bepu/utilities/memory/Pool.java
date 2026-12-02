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

import net.chiretallyn.bepu.utilities.BepuBuildFlags;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Manages a cache of a type of resource.
 * <p>Source: {@code BepuUtilities/Memory/Pool.cs}</p>
 *
 * @param <T> Type of object to pool.
 */
public class Pool<T> {

    /**
     * Debug-mode tracking of currently checked-out elements.
     */
    public final Set<T> OutstandingElements = BepuBuildFlags.DEBUG ? new HashSet<>() : null;
    private final Deque<T> stack = new ArrayDeque<>();
    /**
     * Gets or sets the function used to create new objects when the pool has no existing objects available.
     */
    public Supplier<T> Creator;
    /**
     * Gets or sets the function used to initialize objects taken from the pool. Runs even if the object was just created by the Creator delegate.
     */
    public Consumer<T> Initializer;
    /**
     * Gets or sets the action applied to an element when it is returned to the pool.
     */
    public Consumer<T> Cleaner;

    /**
     * Creates a new resource pool.
     *
     * @param creator Factory delegate for new instances (must not be null).
     */
    public Pool(Supplier<T> creator) {
        this(creator, null, null);
    }

    /**
     * Creates a new resource pool.
     *
     * @param creator     Factory delegate for new instances (must not be null).
     * @param initializer Optional delegate run when taking an element.
     * @param cleaner     Optional delegate run when returning an element.
     */
    public Pool(Supplier<T> creator, Consumer<T> initializer, Consumer<T> cleaner) {
        if (creator == null) {
            throw new IllegalArgumentException("Creator must not be null.");
        }
        this.Creator = creator;
        this.Initializer = initializer;
        this.Cleaner = cleaner;
    }

    /**
     * Gets the number of existing elements in the pool. This number of elements can be requested without creating any new ones.
     * <p>Does not do any locking. Should not be used while elements may still be getting added to or removed from the pool.</p>
     *
     * @return Number of pooled elements.
     */
    public int PooledElementCount() {
        return stack.size();
    }

    /**
     * Clears all elements from the pool.
     */
    public void Clear() {
        stack.clear();
    }

    /**
     * Asserts in debug mode that no outstanding elements remain checked out.
     */
    public void CheckIfOutstandingElementsExist() {
        assert !BepuBuildFlags.DEBUG || OutstandingElements.isEmpty();
    }

    /**
     * Takes an element from the pool. If the pool is empty, a new resource is created and returned.
     *
     * @return Element from the pool.
     */
    public T Take() {
        T item = !stack.isEmpty() ? stack.pop() : Creator.get();
        if (Initializer != null) {
            Initializer.accept(item);
        }
        if (BepuBuildFlags.DEBUG) {
            OutstandingElements.add(item);
        }
        return item;
    }

    /**
     * Returns the specified item to the pool. If a cleaner delegate is set, the item is cleaned.
     *
     * @param item Item to give back to the pool.
     */
    public void Return(T item) {
        if (BepuBuildFlags.DEBUG) {
            if (!OutstandingElements.remove(item)) {
                throw new IllegalStateException("Cannot return an item that did not originate from this pool.");
            }
        }
        if (Cleaner != null) {
            Cleaner.accept(item);
        }
        stack.push(item);
    }
}
