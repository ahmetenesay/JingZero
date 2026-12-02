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
 * Provides simple 2D integer cell hashing.
 * <p>Source: {@code BepuUtilities/Int2.cs}</p>
 */
public final class Int2 implements IEqualityComparerRef<Int2> {

    public static final UnmanagedCodec<Int2> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 8;
        }

        @Override
        public int alignment() {
            return 4;
        }

        @Override
        public Int2 create() {
            return new Int2();
        }

        @Override
        public void read(MemorySegment seg, long off, Int2 dst) {
            dst.X = seg.get(ValueLayout.JAVA_INT_UNALIGNED, off);
            dst.Y = seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 4L);
        }

        @Override
        public void write(MemorySegment seg, long off, Int2 src) {
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, src.X);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 4L, src.Y);
        }
    };

    public int X;
    public int Y;

    public Int2() {
    }

    public Int2(int x, int y) {
        this.X = x;
        this.Y = y;
    }

    public static Int2 fromVector2(Vector2 value) {
        return new Int2((int) value.X, (int) value.Y);
    }

    public boolean Equals(Int2 other) {
        return X == other.X && Y == other.Y;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Int2 other && Equals(other);
    }

    @Override
    public int hashCode() {
        final long p1 = 961748927L;
        final long p2 = 899809343L;
        long hash64 = Integer.toUnsignedLong(X) * (p1 * p2) + Integer.toUnsignedLong(Y) * p2;
        return (int) (hash64 ^ (hash64 >>> 32));
    }

    @Override
    public String toString() {
        return "{" + X + ", " + Y + "}";
    }

    @Override
    public int Hash(Int2 item) {
        return item.hashCode();
    }

    @Override
    public boolean Equals(Int2 a, Int2 b) {
        return a.X == b.X && a.Y == b.Y;
    }

    public Vector2 toVector2() {
        return new Vector2(X, Y);
    }
}
