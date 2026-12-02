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

import java.util.Iterator;
import java.util.NoSuchElementException;

/**
 * Enumerates over a given array region, along with {@link ArrayEnumerable} wrapper.
 * <p>Source: {@code BepuUtilities/Collections/ArrayEnumerator.cs}</p>
 *
 * @param <T> Type of the array to iterate over.
 */
public final class ArrayEnumerator<T> implements Iterator<T>, AutoCloseable {

    private final int start;
    private final int end;
    private final T[] array;
    private int index;

    /**
     * Creates an enumerator over {@code [inclusiveStart, exclusiveEnd)}.
     *
     * @param array          Array to iterate over.
     * @param inclusiveStart Inclusive start index.
     * @param exclusiveEnd   Exclusive end index.
     */
    public ArrayEnumerator(T[] array, int inclusiveStart, int exclusiveEnd) {
        this.start = inclusiveStart;
        this.end = exclusiveEnd;
        this.array = array;
        this.index = inclusiveStart - 1;
    }

    /**
     * Gets the current element.
     */
    public T Current() {
        return array[index];
    }

    /**
     * Advances the enumerator to the next element.
     */
    public boolean MoveNext() {
        return ++index < end;
    }

    /**
     * Resets the enumerator to before the first element.
     */
    public void Reset() {
        index = start - 1;
    }

    /**
     * Disposes the enumerator (no-op).
     */
    public void Dispose() {
    }

    @Override
    public void close() {
        Dispose();
    }

    @Override
    public boolean hasNext() {
        return index + 1 < end;
    }

    @Override
    public T next() {
        if (!MoveNext()) {
            throw new NoSuchElementException();
        }
        return array[index];
    }

    /**
     * Enumerable wrapper of an array interval.
     *
     * @param <T> Type of the array elements.
     */
    public static final class ArrayEnumerable<T> implements Iterable<T> {
        private final T[] array;
        private final int start;
        private final int end;

        /**
         * Creates an enumerable that spans an interval in an array.
         *
         * @param array Array to iterate over.
         * @param start Inclusive beginning of the iteration interval.
         * @param end   Exclusive end of the iteration interval.
         */
        public ArrayEnumerable(T[] array, int start, int end) {
            this.array = array;
            this.start = start;
            this.end = end;
        }

        /**
         * Creates an enumerable that starts at the first index of the array.
         *
         * @param array Array to iterate over.
         * @param count Exclusive end of the iteration interval.
         */
        public ArrayEnumerable(T[] array, int count) {
            this(array, 0, count);
        }

        /**
         * Creates an enumerable over the entire array.
         *
         * @param array Array to iterate over.
         */
        public ArrayEnumerable(T[] array) {
            this(array, 0, array.length);
        }

        /**
         * Number of elements in the interval.
         */
        public int Count() {
            return end - start;
        }

        /**
         * Returns an {@link ArrayEnumerator} for this interval.
         */
        public ArrayEnumerator<T> GetEnumerator() {
            return new ArrayEnumerator<>(array, start, end);
        }

        @Override
        public Iterator<T> iterator() {
            return GetEnumerator();
        }
    }
}
