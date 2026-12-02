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

import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Shape and local pose of a child within a compound shape (32-byte native layout).
 */
public final class CompoundChild {

    public static final int BYTE_SIZE = 32;
    public static final UnmanagedCodec<CompoundChild> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public CompoundChild read(MemorySegment seg, long off) {
            CompoundChild c = new CompoundChild();
            c.LocalOrientation.X = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off);
            c.LocalOrientation.Y = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4);
            c.LocalOrientation.Z = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8);
            c.LocalOrientation.W = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12);
            c.LocalPosition.X = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16);
            c.LocalPosition.Y = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20);
            c.LocalPosition.Z = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24);
            c.ShapeIndex = TypedIndex.fromPacked(seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 28));
            return c;
        }

        @Override
        public void write(MemorySegment seg, long off, CompoundChild v) {
            if (v == null) {
                seg.asSlice(off, BYTE_SIZE).fill((byte) 0);
                return;
            }
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, v.LocalOrientation.X);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, v.LocalOrientation.Y);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, v.LocalOrientation.Z);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12, v.LocalOrientation.W);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16, v.LocalPosition.X);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20, v.LocalPosition.Y);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24, v.LocalPosition.Z);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 28, v.ShapeIndex != null ? v.ShapeIndex.Packed : 0);
        }
    };

    /**
     * Local orientation of the child in the compound.
     */
    public Quaternion LocalOrientation;
    /**
     * Local position of the child in the compound.
     */
    public Vector3 LocalPosition;
    /**
     * Index of the shape within whatever shape collection holds the compound's child shape data.
     */
    public TypedIndex ShapeIndex;

    public CompoundChild() {
        this.LocalOrientation = Quaternion.Identity();
        this.LocalPosition = new Vector3();
        this.ShapeIndex = TypedIndex.DEFAULT;
    }

    public CompoundChild(RigidPose pose, TypedIndex shapeIndex) {
        this.LocalOrientation = new Quaternion(pose.Orientation.X, pose.Orientation.Y, pose.Orientation.Z, pose.Orientation.W);
        this.LocalPosition = new Vector3(pose.Position.X, pose.Position.Y, pose.Position.Z);
        this.ShapeIndex = shapeIndex;
    }

    /**
     * Returns a {@link RigidPose} view of this compound child's local pose.
     */
    public RigidPose AsPose() {
        return new RigidPose(LocalPosition, LocalOrientation);
    }
}
