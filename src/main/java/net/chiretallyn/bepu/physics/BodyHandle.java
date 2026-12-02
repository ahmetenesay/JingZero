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
 * Unique identifier of a body belonging to a simulation's Bodies collection.
 */
public final class BodyHandle implements IEqualityComparerRef<BodyHandle> {

    public static final int BYTE_SIZE = 4;
    public static final UnmanagedCodec<BodyHandle> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public BodyHandle read(MemorySegment seg, long off) {
            return new BodyHandle(seg.get(ValueLayout.JAVA_INT_UNALIGNED, off));
        }

        @Override
        public void write(MemorySegment seg, long off, BodyHandle v) {
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, v != null ? v.Value : 0);
        }
    };
    public static final BodyHandle COMPARER = new BodyHandle(0);

    /**
     * Index in the handle-to-memory mapping table used to look up the current memory location of the body.
     */
    public int Value;

    public BodyHandle() {
        this.Value = 0;
    }

    public BodyHandle(int value) {
        this.Value = value;
    }

    public boolean Equals(BodyHandle other) {
        return other != null && Value == other.Value;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof BodyHandle o && Value == o.Value;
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
    public int Hash(BodyHandle item) {
        return item.Value;
    }

    @Override
    public boolean Equals(BodyHandle a, BodyHandle b) {
        return a.Value == b.Value;
    }
}
