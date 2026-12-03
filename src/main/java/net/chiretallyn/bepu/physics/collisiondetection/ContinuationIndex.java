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

/**
 * Packed index identifying a continuous collision detection continuation and its type.
 * <p>Source: {@code BepuPhysics/CollisionDetection/ContinuationIndex.cs}</p>
 */
public final class ContinuationIndex {
    private ContinuationIndex() {
    }

    public record CCDContinuationIndex(int Packed) {
            public CCDContinuationIndex() {
                this(0);
            }

            public CCDContinuationIndex(int type, int index) {
                assert type >= 0 && type < 2 : "Continuation type out of range.";
                assert index >= 0 && index < (1 << 30) : "Continuation index out of range.";
                this((type << 30) | index | (1 << 31));
            }

        /**
             * Gets the index of the continuation.
             */
            public int Index() {
                return Packed & 0x3FFFFFFF;
            }

            /**
             * Gets the type index of the continuation.
             */
            public int Type() {
                return (Packed >>> 30) & 1;
            }

            /**
             * Gets whether this index actually refers to anything.
             */
            public boolean Exists() {
                return (Packed & (1 << 31)) != 0;
            }

            @Override
            public String toString() {
                return "<" + Type() + ", " + Index() + ">";
            }
        }
}
