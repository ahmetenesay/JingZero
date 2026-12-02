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
 * A set of 3 integers, useful for spatial hashing.
 * <p>Source: {@code BepuUtilities/Int3.cs}</p>
 */
public final class Int3 implements IEqualityComparerRef<Int3> {

    public static final UnmanagedCodec<Int3> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 12;
        }

        @Override
        public int alignment() {
            return 4;
        }

        @Override
        public Int3 create() {
            return new Int3();
        }

        @Override
        public void read(MemorySegment seg, long off, Int3 dst) {
            dst.X = seg.get(ValueLayout.JAVA_INT_UNALIGNED, off);
            dst.Y = seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 4L);
            dst.Z = seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 8L);
        }

        @Override
        public void write(MemorySegment seg, long off, Int3 src) {
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, src.X);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 4L, src.Y);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 8L, src.Z);
        }
    };

    public int X;
    public int Y;
    public int Z;

    public Int3() {
    }

    public Int3(int x, int y, int z) {
        this.X = x;
        this.Y = y;
        this.Z = z;
    }

    @Override
    public int hashCode() {
        final long p1 = 961748927L;
        final long p2 = 899809343L;
        final long p3 = 715225741L;
        long hash64 = Integer.toUnsignedLong(X) * (p1 * p2 * p3)
                + Integer.toUnsignedLong(Y) * (p2 * p3)
                + Integer.toUnsignedLong(Z) * p3;
        return (int) (hash64 ^ (hash64 >>> 32));
    }

    public boolean Equals(Int3 other) {
        return other.X == X && other.Y == Y && other.Z == Z;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Int3 other && Equals(other);
    }

    @Override
    public String toString() {
        return "{" + X + ", " + Y + ", " + Z + "}";
    }

    @Override
    public int Hash(Int3 item) {
        return item.hashCode();
    }

    @Override
    public boolean Equals(Int3 a, Int3 b) {
        return a.X == b.X && a.Y == b.Y && a.Z == b.Z;
    }
}
