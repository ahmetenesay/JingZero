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
package net.chiretallyn.bepu.physics;

import net.chiretallyn.bepu.utilities.collections.IEqualityComparerRef;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Unique identifier of a static belonging to a simulation's Statics collection.
 */
public final class StaticHandle implements IEqualityComparerRef<StaticHandle> {

    public static final int BYTE_SIZE = 4;
    public static final UnmanagedCodec<StaticHandle> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public StaticHandle read(MemorySegment seg, long off) {
            return new StaticHandle(seg.get(ValueLayout.JAVA_INT_UNALIGNED, off));
        }

        @Override
        public void write(MemorySegment seg, long off, StaticHandle v) {
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, v != null ? v.Value : 0);
        }
    };
    public static final StaticHandle COMPARER = new StaticHandle(0);

    public int Value;

    public StaticHandle() {
        this.Value = 0;
    }

    public StaticHandle(int value) {
        this.Value = value;
    }

    public boolean Equals(StaticHandle other) {
        return other != null && Value == other.Value;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof StaticHandle o && Value == o.Value;
    }

    @Override
    public int hashCode() {
        return Integer.hashCode(Value);
    }

    @Override
    public String toString() {
        return Integer.toString(Value);
    }

    @Override
    public int Hash(StaticHandle item) {
        return item.Value;
    }

    @Override
    public boolean Equals(StaticHandle a, StaticHandle b) {
        return a.Value == b.Value;
    }
}
