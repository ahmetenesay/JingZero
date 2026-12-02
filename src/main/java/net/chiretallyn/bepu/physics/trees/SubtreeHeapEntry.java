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
 * Entry in the priority queue used during treelet subtree collection for refinement.
 */
public final class SubtreeHeapEntry {

    public static final int BYTE_SIZE = 8;

    public static final UnmanagedCodec<SubtreeHeapEntry> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public SubtreeHeapEntry read(MemorySegment segment, long byteOffset) {
            return new SubtreeHeapEntry(
                    segment.get(ValueLayout.JAVA_INT_UNALIGNED, byteOffset),
                    segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4));
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, SubtreeHeapEntry value) {
            segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset, value.Index);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4, value.Cost);
        }
    };

    public int Index;
    public float Cost;

    public SubtreeHeapEntry() {
    }

    public SubtreeHeapEntry(int index, float cost) {
        this.Index = index;
        this.Cost = cost;
    }
}
