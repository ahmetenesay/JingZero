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

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.RigidPoseWide;
import net.chiretallyn.bepu.physics.collisiondetection.ISupportFinder;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Collision shape representing an individual one-sided triangle ({@code Triangle.cs}).
 */
public final class Triangle implements IConvexShape {

    /**
     * Type id of triangle shapes.
     */
    public static final int Id = 3;
    /**
     * Byte size of {@link Triangle} in native memory (36 bytes).
     */
    public static final int BYTE_SIZE = 36;

    public static final UnmanagedCodec<Triangle> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public Triangle read(MemorySegment seg, long off) {
            return new Triangle(
                    new Vector3(seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off), seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4), seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8)),
                    new Vector3(seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12), seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16), seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20)),
                    new Vector3(seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24), seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 28), seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 32)));
        }

        @Override
        public void write(MemorySegment seg, long off, Triangle v) {
            if (v == null) {
                seg.asSlice(off, BYTE_SIZE).fill((byte) 0);
                return;
            }
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, v.A.X);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, v.A.Y);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, v.A.Z);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12, v.B.X);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16, v.B.Y);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20, v.B.Z);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24, v.C.X);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 28, v.C.Y);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 32, v.C.Z);
        }
    };

    public Vector3 A;
    public Vector3 B;
    public Vector3 C;

    public Triangle() {
        this.A = new Vector3();
        this.B = new Vector3();
        this.C = new Vector3();
    }

    public Triangle(Vector3 a, Vector3 b, Vector3 c) {
        this.A = new Vector3(a.X, a.Y, a.Z);
        this.B = new Vector3(b.X, b.Y, b.Z);
        this.C = new Vector3(c.X, c.Y, c.Z);
    }

    /**
     * Tests a ray against a one-sided triangle (clockwise in right-handed coordinates).
     */
    public static boolean RayTest(Vector3 a, Vector3 b, Vector3 c, Vector3 origin, Vector3 direction, float[] t, Vector3 normal) {
        Vector3 ab = Vector3.subtract(b, a);
        Vector3 ac = Vector3.subtract(c, a);
        Vector3 n = Vector3.Cross(ac, ab);
        float dn = -Vector3.Dot(direction, n);
        if (dn <= 0f) {
            t[0] = 0f;
            normal.set(0f, 0f, 0f);
            return false;
        }
        Vector3 ao = Vector3.subtract(origin, a);
        float rawT = Vector3.Dot(ao, n);
        if (rawT < 0f) return false;
        Vector3 aoxd = Vector3.Cross(ao, direction);
        float v = -Vector3.Dot(ac, aoxd);
        if (v < 0f || v > dn) return false;
        float w = Vector3.Dot(ab, aoxd);
        if (w < 0f || v + w > dn) return false;
        t[0] = rawT / dn;
        float invLen = 1f / (float) Math.sqrt(Vector3.Dot(n, n));
        normal.set(n.X * invLen, n.Y * invLen, n.Z * invLen);
        return true;
    }

    @Override
    public int TypeId() {
        return Id;
    }

    @Override
    public void ComputeBounds(Quaternion orientation, Vector3 min, Vector3 max) {
        Matrix3x3 basis = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(orientation, basis);
        Vector3 wA = new Vector3(), wB = new Vector3(), wC = new Vector3();
        Matrix3x3.Transform(A, basis, wA);
        Matrix3x3.Transform(B, basis, wB);
        Matrix3x3.Transform(C, basis, wC);
        min.set(Math.min(wA.X, Math.min(wB.X, wC.X)), Math.min(wA.Y, Math.min(wB.Y, wC.Y)), Math.min(wA.Z, Math.min(wB.Z, wC.Z)));
        max.set(Math.max(wA.X, Math.max(wB.X, wC.X)), Math.max(wA.Y, Math.max(wB.Y, wC.Y)), Math.max(wA.Z, Math.max(wB.Z, wC.Z)));
    }

    @Override
    public void ComputeAngularExpansionData(float[] maximumRadius, float[] maximumAngularExpansion) {
        float mr = (float) Math.sqrt(Math.max(A.LengthSquared(), Math.max(B.LengthSquared(), C.LengthSquared())));
        maximumRadius[0] = mr;
        maximumAngularExpansion[0] = mr;
    }

    @Override
    public boolean RayTest(RigidPose pose, Vector3 origin, Vector3 direction, float[] t, Vector3 normal) {
        Matrix3x3 orientation = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(pose.Orientation, orientation);
        Vector3 localOrigin = new Vector3(), localDir = new Vector3();
        Matrix3x3.TransformTranspose(Vector3.subtract(origin, pose.Position), orientation, localOrigin);
        Matrix3x3.TransformTranspose(direction, orientation, localDir);
        if (RayTest(A, B, C, localOrigin, localDir, t, normal)) {
            Matrix3x3.Transform(normal, orientation, normal);
            return true;
        }
        return false;
    }

    @Override
    public BodyInertia ComputeInertia(float mass) {
        Symmetric3x3 tensor = new Symmetric3x3();
        MeshInertiaHelper.ComputeTriangleContribution(A, B, C, mass, tensor);
        BodyInertia inertia = new BodyInertia();
        Symmetric3x3.Invert(tensor, inertia.InverseInertiaTensor);
        inertia.InverseMass = 1f / mass;
        return inertia;
    }

    @Override
    public ShapeBatch CreateShapeBatch(BufferPool pool, int initialCapacity, Shapes shapeBatches) {
        return new ShapeBatch.ConvexShapeBatch<>(pool, initialCapacity, Id, BYTE_SIZE, TriangleWide::new);
    }

    /**
     * Wide SIMD representation of {@link Triangle}.
     */
    public static final class TriangleWide implements IShapeWide<Triangle> {
        public static final float BackfaceNormalDotRejectionThreshold = -1e-2f;
        public static final float DegenerateTriangleEpsilon = 1e-6f;

        public Vector3Wide A = new Vector3Wide();
        public Vector3Wide B = new Vector3Wide();
        public Vector3Wide C = new Vector3Wide();

        public static FloatVector ComputeTriangleEpsilonScale(FloatVector abLenSq, FloatVector caLenSq) {
            return abLenSq.max(caLenSq).sqrt();
        }

        public static void ComputeNondegenerateTriangleMask(Vector3Wide ab, Vector3Wide ca, FloatVector triNormLen, FloatVector[] outEpsScale, IntVector[] outMask) {
            FloatVector epsScale = ComputeTriangleEpsilonScale(Vector3Wide.LengthSquared(ab), Vector3Wide.LengthSquared(ca));
            outEpsScale[0] = epsScale;
            outMask[0] = BepuSimd.greaterThan(triNormLen, epsScale.mul(DegenerateTriangleEpsilon));
        }

        public static IntVector ComputeNondegenerateTriangleMask(Vector3Wide ab, Vector3Wide ca, FloatVector triNormLen) {
            FloatVector epsScale = ComputeTriangleEpsilonScale(Vector3Wide.LengthSquared(ab), Vector3Wide.LengthSquared(ca));
            return BepuSimd.greaterThan(triNormLen, epsScale.mul(DegenerateTriangleEpsilon));
        }

        public static void RayTest(Vector3Wide a, Vector3Wide b, Vector3Wide c, Vector3Wide origin, Vector3Wide direction, IntVector[] intersected, FloatVector[] t, Vector3Wide normal) {
            Vector3Wide ab = new Vector3Wide(), ac = new Vector3Wide();
            Vector3Wide.Subtract(b, a, ab);
            Vector3Wide.Subtract(c, a, ac);
            Vector3Wide.CrossWithoutOverlap(ac, ab, normal);
            FloatVector dn = Vector3Wide.Dot(direction, normal).neg();
            Vector3Wide ao = new Vector3Wide();
            Vector3Wide.Subtract(origin, a, ao);
            FloatVector hitT = Vector3Wide.Dot(ao, normal).div(dn);
            t[0] = hitT;
            Vector3Wide aoxd = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(ao, direction, aoxd);
            FloatVector v = Vector3Wide.Dot(ac, aoxd).neg();
            FloatVector w = Vector3Wide.Dot(ab, aoxd);
            Vector3Wide.Normalize(normal, normal);
            intersected[0] = BepuSimd.greaterThan(dn, BepuSimd.FLOAT_ZERO)
                    .and(BepuSimd.greaterThanOrEqual(hitT, BepuSimd.FLOAT_ZERO))
                    .and(BepuSimd.greaterThanOrEqual(v, BepuSimd.FLOAT_ZERO))
                    .and(BepuSimd.greaterThanOrEqual(w, BepuSimd.FLOAT_ZERO))
                    .and(BepuSimd.lessThanOrEqual(v.add(w), dn));
        }

        @Override
        public boolean AllowOffsetMemoryAccess() {
            return true;
        }

        @Override
        public int MinimumWideRayCount() {
            return 2;
        }

        @Override
        public void Broadcast(Triangle shape) {
            Vector3Wide.Broadcast(shape.A, A);
            Vector3Wide.Broadcast(shape.B, B);
            Vector3Wide.Broadcast(shape.C, C);
        }

        @Override
        public void WriteFirst(Triangle source) {
            WriteSlot(0, source);
        }

        @Override
        public void WriteSlot(int index, Triangle source) {
            Vector3Wide.WriteSlot(source.A, index, A);
            Vector3Wide.WriteSlot(source.B, index, B);
            Vector3Wide.WriteSlot(source.C, index, C);
        }

        @Override
        public void GetBounds(QuaternionWide orientations, int countInBundle, FloatVector[] maximumRadius, FloatVector[] maximumAngularExpansion, Vector3Wide min, Vector3Wide max) {
            Matrix3x3Wide basis = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(orientations, basis);
            Vector3Wide wA = new Vector3Wide(), wB = new Vector3Wide(), wC = new Vector3Wide();
            Matrix3x3Wide.TransformWithoutOverlap(A, basis, wA);
            Matrix3x3Wide.TransformWithoutOverlap(B, basis, wB);
            Matrix3x3Wide.TransformWithoutOverlap(C, basis, wC);
            min.X = wA.X.min(wB.X.min(wC.X));
            min.Y = wA.Y.min(wB.Y.min(wC.Y));
            min.Z = wA.Z.min(wB.Z.min(wC.Z));
            max.X = wA.X.max(wB.X.max(wC.X));
            max.Y = wA.Y.max(wB.Y.max(wC.Y));
            max.Z = wA.Z.max(wB.Z.max(wC.Z));
            FloatVector mr = Vector3Wide.LengthSquared(A).max(Vector3Wide.LengthSquared(B).max(Vector3Wide.LengthSquared(C))).sqrt();
            maximumRadius[0] = mr;
            maximumAngularExpansion[0] = mr;
        }

        @Override
        public void RayTest(RigidPoseWide pose, RayWide ray, IntVector[] intersected, FloatVector[] t, Vector3Wide normal) {
            Vector3Wide offset = new Vector3Wide(), localOff = new Vector3Wide(), localDir = new Vector3Wide(), localN = new Vector3Wide();
            Vector3Wide.Subtract(ray.Origin, pose.Position, offset);
            Matrix3x3Wide orientation = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(pose.Orientation, orientation);
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(offset, orientation, localOff);
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(ray.Direction, orientation, localDir);
            RayTest(A, B, C, localOff, localDir, intersected, t, localN);
            Matrix3x3Wide.TransformWithoutOverlap(localN, orientation, normal);
        }
    }

    /**
     * Support finder for {@link Triangle}.
     */
    public static final class TriangleSupportFinder implements ISupportFinder<Triangle, TriangleWide> {
        public static final TriangleSupportFinder INSTANCE = new TriangleSupportFinder();

        @Override
        public boolean HasMargin() {
            return false;
        }

        @Override
        public FloatVector GetMargin(TriangleWide shape) {
            return BepuSimd.FLOAT_ZERO;
        }

        @Override
        public void ComputeSupport(TriangleWide shape, Matrix3x3Wide orientation, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            Vector3Wide localDir = new Vector3Wide(), localSup = new Vector3Wide();
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(direction, orientation, localDir);
            ComputeLocalSupport(shape, localDir, terminatedLanes, localSup);
            Matrix3x3Wide.TransformWithoutOverlap(localSup, orientation, support);
        }

        @Override
        public void ComputeLocalSupport(TriangleWide shape, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            FloatVector a = Vector3Wide.Dot(shape.A, direction);
            FloatVector b = Vector3Wide.Dot(shape.B, direction);
            FloatVector c = Vector3Wide.Dot(shape.C, direction);
            FloatVector max = a.max(b.max(c));
            Vector3Wide.ConditionalSelect(BepuSimd.equals(max, a), shape.A, shape.B, support);
            Vector3Wide.ConditionalSelect(BepuSimd.equals(max, c), shape.C, support, support);
        }
    }
}
