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

import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Represents an index with an associated type packed into a single 32-bit integer.
 */
public final class TypedIndex {

    public static final int BYTE_SIZE = 4;
    public static final TypedIndex DEFAULT = new TypedIndex(0);

    public static final UnmanagedCodec<TypedIndex> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public TypedIndex read(MemorySegment seg, long off) {
            return new TypedIndex(seg.get(ValueLayout.JAVA_INT_UNALIGNED, off));
        }

        @Override
        public void write(MemorySegment seg, long off, TypedIndex v) {
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, v != null ? v.Packed : 0);
        }
    };

    /**
     * Bit packed representation of the typed index.
     */
    public final int Packed;

    public TypedIndex() {
        this.Packed = 0;
    }

    private TypedIndex(int packed) {
        this.Packed = packed;
    }

    /**
     * Constructs a valid typed index with the existence MSB bit set.
     *
     * @param type  Shape type id ({@code 0..127}).
     * @param index Index within the shape batch ({@code 0..(2^24 - 1)}).
     */
    public TypedIndex(int type, int index) {
        assert type >= 0 && type < 128 : "Invalid type id: " + type;
        assert index >= 0 && index < (1 << 24) : "Invalid shape index: " + index;
        this.Packed = (type << 24) | index | (1 << 31);
    }

    /**
     * Creates an empty (non-existent) typed index.
     */
    public static TypedIndex empty() {
        return DEFAULT;
    }

    /**
     * Reconstructs a {@link TypedIndex} from its raw packed bits.
     */
    public static TypedIndex fromPacked(int packed) {
        return packed == 0 ? DEFAULT : new TypedIndex(packed);
    }

    /**
     * Gets the type index of the object.
     */
    public int Type() {
        return (Packed & 0x7F00_0000) >>> 24;
    }

    /**
     * Gets the index of the object.
     */
    public int Index() {
        return Packed & 0x00FF_FFFF;
    }

    /**
     * Gets whether this index actually refers to anything.
     */
    public boolean Exists() {
        return (Packed & (1 << 31)) != 0;
    }

    public boolean Equals(TypedIndex other) {
        return other != null && Packed == other.Packed;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof TypedIndex o && Packed == o.Packed;
    }

    @Override
    public int hashCode() {
        return Packed;
    }

    @Override
    public String toString() {
        return "<" + Type() + ", " + Index() + ">";
    }
}
