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

import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.QuaternionEx;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Represents a rigid transformation ({@code Orientation} + {@code Position}, 32-byte native layout).
 */
public final class RigidPose {

    public static final int BYTE_SIZE = 32;
    public static final RigidPose Identity = new RigidPose();
    public static final UnmanagedCodec<RigidPose> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public RigidPose read(MemorySegment seg, long off) {
            RigidPose p = new RigidPose();
            readInto(seg, off, p);
            return p;
        }

        @Override
        public void write(MemorySegment seg, long off, RigidPose v) {
            if (v == null) seg.asSlice(off, BYTE_SIZE).fill((byte) 0);
            else writeTo(seg, off, v);
        }
    };

    /**
     * Orientation of the pose.
     */
    public Quaternion Orientation;
    /**
     * Position of the pose.
     */
    public Vector3 Position;

    public RigidPose() {
        this.Orientation = Quaternion.Identity();
        this.Position = new Vector3();
    }

    public RigidPose(Vector3 position, Quaternion orientation) {
        this.Position = new Vector3(position.X, position.Y, position.Z);
        this.Orientation = new Quaternion(orientation.X, orientation.Y, orientation.Z, orientation.W);
    }

    public RigidPose(Vector3 position) {
        this.Position = new Vector3(position.X, position.Y, position.Z);
        this.Orientation = Quaternion.Identity();
    }

    public RigidPose(Quaternion orientation) {
        this.Position = new Vector3();
        this.Orientation = new Quaternion(orientation.X, orientation.Y, orientation.Z, orientation.W);
    }

    public static RigidPose Identity() {
        return new RigidPose(new Vector3(), Quaternion.Identity());
    }

    public static void readInto(MemorySegment seg, long off, RigidPose dst) {
        dst.Orientation.X = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off);
        dst.Orientation.Y = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4);
        dst.Orientation.Z = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8);
        dst.Orientation.W = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12);
        dst.Position.X = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16);
        dst.Position.Y = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20);
        dst.Position.Z = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24);
    }

    public static void writeTo(MemorySegment seg, long off, RigidPose src) {
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, src.Orientation.X);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, src.Orientation.Y);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, src.Orientation.Z);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12, src.Orientation.W);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16, src.Position.X);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20, src.Position.Y);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24, src.Position.Z);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 28, 0f);
    }

    /**
     * Transforms a vector by the rigid pose: {@code v * pose.Orientation + pose.Position}.
     */
    public static void Transform(Vector3 v, RigidPose pose, Vector3 result) {
        Vector3 rotated = new Vector3();
        QuaternionEx.TransformWithoutOverlap(v, pose.Orientation, rotated);
        result.X = rotated.X + pose.Position.X;
        result.Y = rotated.Y + pose.Position.Y;
        result.Z = rotated.Z + pose.Position.Z;
    }

    /**
     * Transforms a vector by the inverse of a rigid pose: {@code (v - pose.Position) * pose.Orientation^-1}.
     */
    public static void TransformByInverse(Vector3 v, RigidPose pose, Vector3 result) {
        Vector3 translated = new Vector3(v.X - pose.Position.X, v.Y - pose.Position.Y, v.Z - pose.Position.Z);
        Quaternion conjugate = new Quaternion();
        QuaternionEx.Conjugate(pose.Orientation, conjugate);
        QuaternionEx.TransformWithoutOverlap(translated, conjugate, result);
    }

    /**
     * Inverts the rigid transformation of the pose.
     */
    public static void Invert(RigidPose pose, RigidPose inverse) {
        QuaternionEx.Conjugate(pose.Orientation, inverse.Orientation);
        Vector3 negPos = new Vector3(-pose.Position.X, -pose.Position.Y, -pose.Position.Z);
        QuaternionEx.Transform(negPos, inverse.Orientation, inverse.Position);
    }

    /**
     * Concatenates transform {@code a} followed by transform {@code b}.
     */
    public static void MultiplyWithoutOverlap(RigidPose a, RigidPose b, RigidPose result) {
        QuaternionEx.ConcatenateWithoutOverlap(a.Orientation, b.Orientation, result.Orientation);
        Vector3 rotatedA = new Vector3();
        QuaternionEx.Transform(a.Position, b.Orientation, rotatedA);
        result.Position.X = rotatedA.X + b.Position.X;
        result.Position.Y = rotatedA.Y + b.Position.Y;
        result.Position.Z = rotatedA.Z + b.Position.Z;
    }

    public RigidPose copy() {
        return new RigidPose(Position, Orientation);
    }

    public void setFrom(RigidPose other) {
        this.Position.set(other.Position);
        this.Orientation.set(other.Orientation);
    }

    @Override
    public String toString() {
        return Position + ", " + Orientation;
    }
}
