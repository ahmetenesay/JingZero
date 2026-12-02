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
package net.chiretallyn.bepu.utilities;

import net.chiretallyn.bepu.utilities.collections.IEqualityComparerRef;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * A set of 4 integers, useful for spatial hashing.
 * <p>Source: {@code BepuUtilities/Int4.cs}</p>
 */
public final class Int4 implements IEqualityComparerRef<Int4> {

    public static final UnmanagedCodec<Int4> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 16;
        }

        @Override
        public int alignment() {
            return 16;
        }

        @Override
        public Int4 create() {
            return new Int4();
        }

        @Override
        public void read(MemorySegment seg, long off, Int4 dst) {
            dst.X = seg.get(ValueLayout.JAVA_INT_UNALIGNED, off);
            dst.Y = seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 4L);
            dst.Z = seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 8L);
            dst.W = seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 12L);
        }

        @Override
        public void write(MemorySegment seg, long off, Int4 src) {
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, src.X);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 4L, src.Y);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 8L, src.Z);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 12L, src.W);
        }
    };

    public int X;
    public int Y;
    public int Z;
    public int W;

    public Int4() {
    }

    public Int4(int x, int y, int z, int w) {
        this.X = x;
        this.Y = y;
        this.Z = z;
        this.W = w;
    }

    @Override
    public int hashCode() {
        final long p1 = 961748927L;
        final long p2 = 899809343L;
        final long p3 = 715225741L;
        final long p4 = 472882027L;
        long hash64 = Integer.toUnsignedLong(X) * (p1 * p2 * p3)
                + Integer.toUnsignedLong(Y) * (p2 * p3)
                + Integer.toUnsignedLong(Z) * p3
                + Integer.toUnsignedLong(W) * p4;
        return (int) (hash64 ^ (hash64 >>> 32));
    }

    public boolean Equals(Int4 other) {
        return other.X == X && other.Y == Y && other.Z == Z && other.W == W;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Int4 other && Equals(other);
    }

    @Override
    public String toString() {
        return "{" + X + ", " + Y + ", " + Z + ", " + W + "}";
    }

    @Override
    public int Hash(Int4 item) {
        return item.hashCode();
    }

    @Override
    public boolean Equals(Int4 a, Int4 b) {
        return a.X == b.X && a.Y == b.Y && a.Z == b.Z && a.W == b.W;
    }
}
