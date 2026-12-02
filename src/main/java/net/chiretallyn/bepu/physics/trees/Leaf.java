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
package net.chiretallyn.bepu.physics.trees;

import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Pointer to a leaf's tree location.
 * <p>
 * The identity of a leaf is implicit in its position within the leaf array.
 * </p>
 */
public final class Leaf {

    /**
     * Byte size of a single {@link Leaf} in native off-heap memory.
     */
    public static final int BYTE_SIZE = 4;

    /**
     * Unmanaged codec for storing {@link Leaf} instances in {@link net.chiretallyn.bepu.utilities.memory.Buffer}.
     */
    public static final UnmanagedCodec<Leaf> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public Leaf read(MemorySegment segment, long byteOffset) {
            return new Leaf(segment.get(ValueLayout.JAVA_INT_UNALIGNED, byteOffset));
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, Leaf value) {
            segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset, value != null ? value.packed : 0);
        }
    };

    private final int packed;

    /**
     * Constructs a leaf pointer from a raw packed 32-bit representation.
     *
     * @param packed Raw packed node/child index bits.
     */
    public Leaf(int packed) {
        this.packed = packed;
    }

    /**
     * Constructs a leaf pointer targeting the given node and child slot.
     *
     * @param nodeIndex  Index of the node that directly holds the leaf.
     * @param childIndex Child slot within the owning node (0 or 1).
     */
    public Leaf(int nodeIndex, int childIndex) {
        assert (childIndex & ~1) == 0 : "Binary trees can't have children in slots other than 0 and 1!";
        this.packed = (nodeIndex & 0x7FFF_FFFF) | (childIndex << 31);
    }

    /**
     * Packs a node index and child index directly into a 32-bit integer without allocation.
     *
     * @param nodeIndex  Index of the owning node.
     * @param childIndex Child index (0 or 1).
     * @return Packed 32-bit integer.
     */
    public static int pack(int nodeIndex, int childIndex) {
        assert (childIndex & ~1) == 0 : "Binary trees can't have children in slots other than 0 and 1!";
        return (nodeIndex & 0x7FFF_FFFF) | (childIndex << 31);
    }

    /**
     * Extracts the node index from a packed leaf integer.
     */
    public static int unpackNodeIndex(int packed) {
        return packed & 0x7FFF_FFFF;
    }

    /**
     * Extracts the child index (0 or 1) from a packed leaf integer.
     */
    public static int unpackChildIndex(int packed) {
        return (packed >>> 31) & 1;
    }

    /**
     * Gets the index of the node that the leaf is directly held by.
     *
     * @return Index of the owning node.
     */
    public int NodeIndex() {
        return packed & 0x7FFF_FFFF;
    }

    /**
     * Gets which child within the owning node the leaf is in.
     *
     * @return Child index (0 or 1).
     */
    public int ChildIndex() {
        return (packed >>> 31) & 1;
    }

    /**
     * Returns the raw packed 32-bit encoding.
     *
     * @return Packed bits.
     */
    public int Packed() {
        return packed;
    }
}
