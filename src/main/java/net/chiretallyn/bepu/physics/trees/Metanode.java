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

import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;

/**
 * Metadata associated with a 2-child tree node.
 * <p>
 * Node metadata isn't required or used during collision testing, so it is stored separately.
 * This helps avoid splitting Nodes across cache lines and decreases memory bandwidth requirements during testing.
 * Exact 12-byte native layout: {@code Parent @ 0}, {@code IndexInParent @ 4},
 * {@code RefineFlag / LocalCostChange (unioned) @ 8}.
 * </p>
 */
public final class Metanode {

    /**
     * Byte size of a single {@link Metanode} in native off-heap memory.
     */
    public static final int BYTE_SIZE = 12;
    public static final long OFFSET_PARENT = 0;
    public static final long OFFSET_INDEX_IN_PARENT = 4;
    public static final long OFFSET_REFINE_FLAG = 8;
    /**
     * Unmanaged codec for storing {@link Metanode} instances in native {@link Buffer}.
     */
    public static final UnmanagedCodec<Metanode> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public Metanode read(MemorySegment segment, long byteOffset) {
            int parent = segment.get(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_PARENT);
            int indexInParent = segment.get(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_INDEX_IN_PARENT);
            int refineFlag = segment.get(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_REFINE_FLAG);
            return new Metanode(parent, indexInParent, refineFlag);
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, Metanode value) {
            if (value == null) {
                segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_PARENT, 0);
                segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_INDEX_IN_PARENT, 0);
                segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_REFINE_FLAG, 0);
            } else {
                segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_PARENT, value.Parent);
                segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_INDEX_IN_PARENT, value.IndexInParent);
                segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_REFINE_FLAG, value.RefineFlag);
            }
        }
    };
    private static final VarHandle INT_HANDLE = ValueLayout.JAVA_INT.varHandle();
    public int Parent;
    public int IndexInParent;
    /**
     * Refine flag (unioned at byte offset 8 with {@link #LocalCostChange()}).
     */
    public int RefineFlag;

    public Metanode() {
    }

    public Metanode(int parent, int indexInParent) {
        this.Parent = parent;
        this.IndexInParent = indexInParent;
        this.RefineFlag = 0;
    }

    public Metanode(int parent, int indexInParent, int refineFlag) {
        this.Parent = parent;
        this.IndexInParent = indexInParent;
        this.RefineFlag = refineFlag;
    }

    public static int getParent(Buffer<Metanode> metanodes, int index) {
        return metanodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, (long) index * BYTE_SIZE + OFFSET_PARENT);
    }

    public static void setParent(Buffer<Metanode> metanodes, int index, int parent) {
        metanodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, (long) index * BYTE_SIZE + OFFSET_PARENT, parent);
    }

    // Zero-allocation direct native MemorySegment helpers for hot paths

    public static int getIndexInParent(Buffer<Metanode> metanodes, int index) {
        return metanodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, (long) index * BYTE_SIZE + OFFSET_INDEX_IN_PARENT);
    }

    public static void setIndexInParent(Buffer<Metanode> metanodes, int index, int indexInParent) {
        metanodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, (long) index * BYTE_SIZE + OFFSET_INDEX_IN_PARENT, indexInParent);
    }

    public static int getRefineFlag(Buffer<Metanode> metanodes, int index) {
        return metanodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, (long) index * BYTE_SIZE + OFFSET_REFINE_FLAG);
    }

    public static void setRefineFlag(Buffer<Metanode> metanodes, int index, int flag) {
        metanodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, (long) index * BYTE_SIZE + OFFSET_REFINE_FLAG, flag);
    }

    public static float getLocalCostChange(Buffer<Metanode> metanodes, int index) {
        return metanodes.Memory.get(ValueLayout.JAVA_FLOAT_UNALIGNED, (long) index * BYTE_SIZE + OFFSET_REFINE_FLAG);
    }

    public static void setLocalCostChange(Buffer<Metanode> metanodes, int index, float costChange) {
        metanodes.Memory.set(ValueLayout.JAVA_FLOAT_UNALIGNED, (long) index * BYTE_SIZE + OFFSET_REFINE_FLAG, costChange);
    }

    /**
     * Atomically decrements {@code RefineFlag} in native memory and returns the decremented value.
     */
    public static int atomicDecrementRefineFlag(Buffer<Metanode> metanodes, int index) {
        long offset = (long) index * BYTE_SIZE + OFFSET_REFINE_FLAG;
        return ((int) INT_HANDLE.getAndAdd(metanodes.Memory, offset, -1)) - 1;
    }

    public static void setParentAndIndex(Buffer<Metanode> metanodes, int index, int parent, int indexInParent) {
        long base = (long) index * BYTE_SIZE;
        metanodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, base + OFFSET_PARENT, parent);
        metanodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, base + OFFSET_INDEX_IN_PARENT, indexInParent);
    }

    public static void setAll(Buffer<Metanode> metanodes, int index, int parent, int indexInParent, int refineFlag) {
        long base = (long) index * BYTE_SIZE;
        metanodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, base + OFFSET_PARENT, parent);
        metanodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, base + OFFSET_INDEX_IN_PARENT, indexInParent);
        metanodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, base + OFFSET_REFINE_FLAG, refineFlag);
    }

    /**
     * Cached change in cost of the tree starting at this node since the previous frame.
     * The local cost change is unioned with the refine flags. They're never used simultaneously.
     * This will be overwritten right after use, so don't expect anything meaningful here outside of refinement scheduling's scope.
     */
    public float LocalCostChange() {
        return Float.intBitsToFloat(RefineFlag);
    }

    /**
     * Sets {@link #LocalCostChange()} (unioned with {@link #RefineFlag}).
     */
    public void setLocalCostChange(float value) {
        this.RefineFlag = Float.floatToRawIntBits(value);
    }
}
