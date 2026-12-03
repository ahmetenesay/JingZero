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
package net.chiretallyn.bepu.physics.collisiondetection;

import net.chiretallyn.bepu.physics.collidables.CollidableReference;
import net.chiretallyn.bepu.utilities.collections.IEqualityComparerRef;
import net.chiretallyn.bepu.utilities.memory.ValueCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Ordered pair of overlapping collidables used as a key in {@link PairCache}.
 * <p>Source: {@code BepuPhysics/CollisionDetection/PairCache.cs}</p>
 */
public final class CollidablePair {
    public static final int BYTE_SIZE = 8;

    public static final ValueCodec<CollidablePair> CODEC = new ValueCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public CollidablePair read(MemorySegment segment, long byteOffset) {
            return new CollidablePair(
                    new CollidableReference(segment.get(ValueLayout.JAVA_INT_UNALIGNED, byteOffset)),
                    new CollidableReference(segment.get(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + 4)));
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, CollidablePair value) {
            segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset, value.A.Packed);
            segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + 4, value.B.Packed);
        }
    };

    public CollidableReference A;
    public CollidableReference B;

    public CollidablePair() {
        this.A = new CollidableReference();
        this.B = new CollidableReference();
    }

    public CollidablePair(CollidableReference a, CollidableReference b) {
        this.A = a;
        this.B = b;
    }

    public long packedKey() {
        return ((long) A.Packed & 0xFFFFFFFFL) | (((long) B.Packed & 0xFFFFFFFFL) << 32);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof CollidablePair o)) return false;
        return A.Packed == o.A.Packed && B.Packed == o.B.Packed;
    }

    @Override
    public int hashCode() {
        long p1 = 961748927L;
        long p2 = 899809343L;
        long hash64 = Integer.toUnsignedLong(A.Packed) * (p1 * p2) + Integer.toUnsignedLong(B.Packed) * p2;
        return (int) (hash64 ^ (hash64 >>> 32));
    }

    @Override
    public String toString() {
        return "<" + A + ", " + B + ">";
    }

    public static final class CollidablePairComparer implements IEqualityComparerRef<CollidablePair> {
        public static final CollidablePairComparer INSTANCE = new CollidablePairComparer();

        @Override
        public boolean Equals(CollidablePair a, CollidablePair b) {
            return a.A.Packed == b.A.Packed && a.B.Packed == b.B.Packed;
        }

        @Override
        public int Hash(CollidablePair item) {
            return item.hashCode();
        }
    }
}
