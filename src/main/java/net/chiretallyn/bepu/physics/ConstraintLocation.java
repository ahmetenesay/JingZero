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
package net.chiretallyn.bepu.physics;

import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Location in memory where a constraint is stored.
 * <p>Source: {@code BepuPhysics/ConstraintLocation.cs}</p>
 */
public final class ConstraintLocation {
    /**
     * Unmanaged Panama FFM codec for {@link ConstraintLocation} (16 bytes).
     */
    public static final UnmanagedCodec<ConstraintLocation> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 16;
        }

        @Override
        public int alignment() {
            return 4;
        }

        @Override
        public ConstraintLocation read(MemorySegment seg, long offset) {
            return new ConstraintLocation(
                    seg.get(ValueLayout.JAVA_INT_UNALIGNED, offset),
                    seg.get(ValueLayout.JAVA_INT_UNALIGNED, offset + 4),
                    seg.get(ValueLayout.JAVA_INT_UNALIGNED, offset + 8),
                    seg.get(ValueLayout.JAVA_INT_UNALIGNED, offset + 12)
            );
        }

        @Override
        public void write(MemorySegment seg, long offset, ConstraintLocation value) {
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, offset, value.SetIndex);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, offset + 4, value.BatchIndex);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, offset + 8, value.TypeId);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, offset + 12, value.IndexInTypeBatch);
        }
    };
    /**
     * Index of the constraint set that owns the constraint. If zero, the constraint is attached to bodies that are awake.
     */
    public int SetIndex;
    /**
     * Index of the constraint batch the constraint belongs to.
     */
    public int BatchIndex;
    /**
     * Type id of the constraint. Used to look up the type batch index in a constraint batch's type id to type batch index table.
     */
    public int TypeId;
    /**
     * Index of the constraint in a type batch.
     */
    public int IndexInTypeBatch;

    public ConstraintLocation() {
    }

    public ConstraintLocation(int setIndex, int batchIndex, int typeId, int indexInTypeBatch) {
        this.SetIndex = setIndex;
        this.BatchIndex = batchIndex;
        this.TypeId = typeId;
        this.IndexInTypeBatch = indexInTypeBatch;
    }

    public ConstraintLocation copy() {
        return new ConstraintLocation(SetIndex, BatchIndex, TypeId, IndexInTypeBatch);
    }

    public void setFrom(ConstraintLocation other) {
        this.SetIndex = other.SetIndex;
        this.BatchIndex = other.BatchIndex;
        this.TypeId = other.TypeId;
        this.IndexInTypeBatch = other.IndexInTypeBatch;
    }
}
