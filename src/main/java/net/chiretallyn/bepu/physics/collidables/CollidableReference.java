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
package net.chiretallyn.bepu.physics.collidables;

import net.chiretallyn.bepu.physics.BodyHandle;
import net.chiretallyn.bepu.physics.StaticHandle;
import net.chiretallyn.bepu.utilities.collections.IEqualityComparerRef;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Uses a bitpacked 32-bit representation to refer to a body or static collidable.
 */
public final class CollidableReference {

    /**
     * Bitpacked representation of the collidable reference.
     */
    public int Packed;

    public static final int BYTE_SIZE = 4;
    public static final UnmanagedCodec<CollidableReference> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public CollidableReference read(MemorySegment seg, long off) {
            return new CollidableReference(seg.get(ValueLayout.JAVA_INT_UNALIGNED, off));
        }

        @Override
        public void write(MemorySegment seg, long off, CollidableReference v) {
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, v != null ? v.Packed : 0);
        }
    };
    public static final IEqualityComparerRef<CollidableReference> COMPARER = new IEqualityComparerRef<>() {
        @Override
        public boolean Equals(CollidableReference a, CollidableReference b) {
            return a.Packed == b.Packed;
        }

        @Override
        public int Hash(CollidableReference item) {
            return item.Packed;
        }
    };

    public CollidableReference() {
        this.Packed = 0;
    }

    public CollidableReference(int packed) {
        this.Packed = packed;
    }

    public int Packed() {
        return Packed;
    }

    @Override
    public int hashCode() {
        return Packed;
    }

    public CollidableReference(CollidableMobility mobility, int handle) {
        assert handle >= 0 && handle < (1 << 30);
        this((mobility.value << 30) | handle);
    }

    public CollidableReference(CollidableMobility mobility, BodyHandle handle) {
        this(mobility, handle.Value);
        assert mobility == CollidableMobility.Dynamic || mobility == CollidableMobility.Kinematic;
    }

    public CollidableReference(StaticHandle handle) {
        this(CollidableMobility.Static, handle.Value);
    }

    /**
     * Gets the mobility state of the owner of this collidable.
     */
    public CollidableMobility Mobility() {
        return CollidableMobility.fromInt(Packed >>> 30);
    }

    /**
     * Gets the body handle of the owner of the collidable referred to by this instance.
     */
    public BodyHandle BodyHandle() {
        assert Mobility() != CollidableMobility.Static;
        return new BodyHandle(RawHandleValue());
    }

    /**
     * Gets the static handle of the owner of the collidable referred to by this instance.
     */
    public StaticHandle StaticHandle() {
        assert Mobility() == CollidableMobility.Static;
        return new StaticHandle(RawHandleValue());
    }

    /**
     * Gets the integer value of the handle of the owner of the collidable referred to by this instance.
     */
    public int RawHandleValue() {
        return Packed & 0x3FFF_FFFF;
    }

    public boolean Equals(CollidableReference other) {
        return other != null && Packed == other.Packed;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CollidableReference o && Packed == o.Packed;
    }

    @Override
    public String toString() {
        return Mobility() + "[" + RawHandleValue() + "]";
    }

    /**
     * Represents how a collidable can interact and move.
     */
    public enum CollidableMobility {
        /**
         * Marks a collidable as owned by a dynamic body.
         */
        Dynamic(0),
        /**
         * Marks a collidable as owned by a kinematic body.
         */
        Kinematic(1),
        /**
         * Marks the collidable as an independent immobile collidable.
         */
        Static(2);

        public final int value;

        CollidableMobility(int value) {
            this.value = value;
        }

        public static CollidableMobility fromInt(int v) {
            return switch (v) {
                case 0 -> Dynamic;
                case 1 -> Kinematic;
                case 2 -> Static;
                default -> throw new IllegalArgumentException("Invalid CollidableMobility: " + v);
            };
        }
    }
}
