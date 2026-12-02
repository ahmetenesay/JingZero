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

/**
 * 2-wide tree node.
 * <p>
 * Exact 64-byte cache-line-aligned native layout ({@code A} at offset 0, {@code B} at offset 32).
 * </p>
 */
public final class Node {

    /**
     * Byte size of a single 2-wide {@link Node} in native off-heap memory.
     */
    public static final int BYTE_SIZE = 64;
    public static final long OFFSET_A = 0;
    public static final long OFFSET_B = 32;

    /**
     * Unmanaged codec for storing {@link Node} instances in native {@link net.chiretallyn.bepu.utilities.memory.Buffer}.
     */
    public static final UnmanagedCodec<Node> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public Node read(MemorySegment segment, long byteOffset) {
            Node node = new Node();
            NodeChild.readInto(segment, byteOffset + OFFSET_A, node.A);
            NodeChild.readInto(segment, byteOffset + OFFSET_B, node.B);
            return node;
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, Node value) {
            if (value == null) {
                segment.asSlice(byteOffset, BYTE_SIZE).fill((byte) 0);
            } else {
                NodeChild.writeTo(segment, byteOffset + OFFSET_A, value.A);
                NodeChild.writeTo(segment, byteOffset + OFFSET_B, value.B);
            }
        }
    };

    public NodeChild A;
    public NodeChild B;

    public Node() {
        this.A = new NodeChild();
        this.B = new NodeChild();
    }

    public Node(NodeChild a, NodeChild b) {
        this.A = a != null ? a.copy() : new NodeChild();
        this.B = b != null ? b.copy() : new NodeChild();
    }

    /**
     * Byte offset of child {@code childIndex} (0 or 1) within a {@code Buffer<Node>} segment.
     */
    public static long childByteOffset(int nodeIndex, int childIndex) {
        return (long) nodeIndex * BYTE_SIZE + (childIndex == 0 ? OFFSET_A : OFFSET_B);
    }

    /**
     * Returns child A for index 0, or child B for index 1.
     */
    public NodeChild child(int childIndex) {
        return childIndex == 0 ? A : B;
    }

    /**
     * Sets child A for index 0, or child B for index 1.
     */
    public void setChild(int childIndex, NodeChild child) {
        if (childIndex == 0) A.setFrom(child);
        else B.setFrom(child);
    }
}
