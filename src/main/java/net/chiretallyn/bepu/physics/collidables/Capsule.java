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

/**
 * Collision shape representing a sphere-expanded line segment along local Y ({@code Capsule.cs}).
 */
public final class Capsule implements IConvexShape {

    /**
     * Type id of capsule shapes.
     */
    public static final int Id = 1;

    /**
     * Spherical expansion applied to the internal line segment.
     */
    public float Radius;
    /**
     * Half of the length of the internal line segment along the local Y axis.
     */
    public float HalfLength;

    public Capsule() {
    }

    /**
     * Creates a capsule shape.
     */
    public Capsule(float radius, float length) {
        this.Radius = radius;
        this.HalfLength = length * 0.5f;
    }

    public float Length() {
        return HalfLength * 2f;
    }

    public void setLength(float value) {
        HalfLength = value * 0.5f;
    }

    @Override
    public int TypeId() {
        return Id;
    }

    @Override
    public void ComputeAngularExpansionData(float[] maximumRadius, float[] maximumAngularExpansion) {
        maximumRadius[0] = HalfLength + Radius;
        maximumAngularExpansion[0] = HalfLength;
    }

    @Override
    public void ComputeBounds(Quaternion orientation, Vector3 min, Vector3 max) {
        Vector3 segOffset = new Vector3();
        QuaternionEx.TransformUnitY(orientation, segOffset);
        float mx = Math.abs(HalfLength * segOffset.X) + Radius;
        float my = Math.abs(HalfLength * segOffset.Y) + Radius;
        float mz = Math.abs(HalfLength * segOffset.Z) + Radius;
        max.set(mx, my, mz);
        min.set(-mx, -my, -mz);
    }

    @Override
    public boolean RayTest(RigidPose pose, Vector3 origin, Vector3 direction, float[] t, Vector3 normal) {
        Matrix3x3 orientation = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(pose.Orientation, orientation);
        Vector3 o = new Vector3();
        Vector3 d = new Vector3();
        Matrix3x3.TransformTranspose(Vector3.subtract(origin, pose.Position), orientation, o);
        Matrix3x3.TransformTranspose(direction, orientation, d);

        float inverseDLength = 1f / d.Length();
        d.scaleInPlace(inverseDLength);

        float tOffset = Math.max(0f, -Vector3.Dot(o, d) - (HalfLength + Radius));
        o.X += d.X * tOffset;
        o.Y += d.Y * tOffset;
        o.Z += d.Z * tOffset;

        float a = d.X * d.X + d.Z * d.Z;
        float b = o.X * d.X + o.Z * d.Z;
        float r2 = Radius * Radius;
        float c = (o.X * o.X + o.Z * o.Z) - r2;
        if (b > 0f && c > 0f) {
            t[0] = 0f;
            normal.set(0f, 0f, 0f);
            return false;
        }

        float sphereY;
        if (a > 1e-8f) {
            float discriminant = b * b - a * c;
            if (discriminant < 0f) {
                t[0] = 0f;
                normal.set(0f, 0f, 0f);
                return false;
            }
            float localT = Math.max(-tOffset, (-b - (float) Math.sqrt(discriminant)) / a);
            float hitY = o.Y + d.Y * localT;
            if (hitY < -HalfLength) {
                sphereY = -HalfLength;
            } else if (hitY > HalfLength) {
                sphereY = HalfLength;
            } else {
                Vector3 localN = new Vector3((o.X + d.X * localT) / Radius, 0f, (o.Z + d.Z * localT) / Radius);
                Matrix3x3.Transform(localN, orientation, normal);
                t[0] = (localT + tOffset) * inverseDLength;
                return true;
            }
        } else {
            sphereY = d.Y > 0f
                    ? Math.max(Math.min(HalfLength, o.Y), -HalfLength)
                    : Math.min(Math.max(-HalfLength, o.Y), HalfLength);
        }

        Vector3 os = new Vector3(o.X, o.Y - sphereY, o.Z);
        float capB = Vector3.Dot(os, d);
        float capC = Vector3.Dot(os, os) - r2;
        if (capB > 0f && capC > 0f) {
            t[0] = 0f;
            normal.set(0f, 0f, 0f);
            return false;
        }
        float capDisc = capB * capB - capC;
        if (capDisc < 0f) {
            t[0] = 0f;
            normal.set(0f, 0f, 0f);
            return false;
        }
        float localT = Math.max(-tOffset, -capB - (float) Math.sqrt(capDisc));
        Vector3 localN = new Vector3((os.X + d.X * localT) / Radius, (os.Y + d.Y * localT) / Radius, (os.Z + d.Z * localT) / Radius);
        Matrix3x3.Transform(localN, orientation, normal);
        t[0] = (localT + tOffset) * inverseDLength;
        return true;
    }

    @Override
    public BodyInertia ComputeInertia(float mass) {
        BodyInertia inertia = new BodyInertia();
        inertia.InverseMass = 1f / mass;
        float r2 = Radius * Radius;
        float h2 = HalfLength * HalfLength;
        float cylVol = 2f * HalfLength * r2 * MathHelper.Pi;
        float sphVol = (4f / 3f) * r2 * Radius * MathHelper.Pi;
        float invTotal = 1f / (cylVol + sphVol);
        cylVol *= invTotal;
        sphVol *= invTotal;
        float xx = inertia.InverseMass / (
                cylVol * ((3f / 12f) * r2 + (4f / 12f) * h2) +
                        sphVol * ((2f / 5f) * r2 + (6f / 8f) * Radius * HalfLength + h2));
        inertia.InverseInertiaTensor.XX = xx;
        inertia.InverseInertiaTensor.YY = inertia.InverseMass / (cylVol * 0.5f * r2 + sphVol * (2f / 5f) * r2);
        inertia.InverseInertiaTensor.ZZ = xx;
        return inertia;
    }

    @Override
    public ShapeBatch CreateShapeBatch(BufferPool pool, int initialCapacity, Shapes shapeBatches) {
        return new ShapeBatch.ConvexShapeBatch<>(pool, initialCapacity, Id, 8, CapsuleWide::new);
    }

    /**
     * Wide SIMD representation of {@link Capsule}.
     */
    public static final class CapsuleWide implements IShapeWide<Capsule> {
        public FloatVector Radius = BepuSimd.FLOAT_ZERO;
        public FloatVector HalfLength = BepuSimd.FLOAT_ZERO;

        @Override
        public boolean AllowOffsetMemoryAccess() {
            return true;
        }

        @Override
        public int MinimumWideRayCount() {
            return 2;
        }

        @Override
        public void Broadcast(Capsule shape) {
            Radius = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, shape.Radius);
            HalfLength = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, shape.HalfLength);
        }

        @Override
        public void WriteFirst(Capsule source) {
            WriteSlot(0, source);
        }

        @Override
        public void WriteSlot(int index, Capsule source) {
            Radius = Radius.withLane(index, source.Radius);
            HalfLength = HalfLength.withLane(index, source.HalfLength);
        }

        @Override
        public void GetBounds(QuaternionWide orientations, int countInBundle, FloatVector[] maximumRadius, FloatVector[] maximumAngularExpansion, Vector3Wide min, Vector3Wide max) {
            Vector3Wide seg = QuaternionWide.TransformUnitY(orientations);
            Vector3Wide.Scale(seg, HalfLength, seg);
            Vector3Wide.Abs(seg, seg);
            Vector3Wide.Add(seg, Radius, max);
            Vector3Wide.Negate(max, min);
            maximumRadius[0] = HalfLength.add(Radius);
            maximumAngularExpansion[0] = HalfLength;
        }

        @Override
        public void RayTest(RigidPoseWide pose, RayWide ray, IntVector[] intersected, FloatVector[] t, Vector3Wide normal) {
            Matrix3x3Wide orientation = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(pose.Orientation, orientation);
            Vector3Wide oWorld = new Vector3Wide(), o = new Vector3Wide(), d = new Vector3Wide();
            Vector3Wide.Subtract(ray.Origin, pose.Position, oWorld);
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(oWorld, orientation, o);
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(ray.Direction, orientation, d);

            FloatVector invDLen = BepuSimd.FLOAT_ONE.div(Vector3Wide.Length(d));
            Vector3Wide.Scale(d, invDLen, d);

            FloatVector od = Vector3Wide.Dot(o, d);
            FloatVector tOffset = od.neg().sub(HalfLength.add(Radius)).max(BepuSimd.FLOAT_ZERO);
            Vector3Wide oOffset = new Vector3Wide();
            Vector3Wide.Scale(d, tOffset, oOffset);
            Vector3Wide.Add(o, oOffset, o);

            FloatVector a = d.X.mul(d.X).add(d.Z.mul(d.Z));
            FloatVector b = o.X.mul(d.X).add(o.Z.mul(d.Z));
            FloatVector r2 = Radius.mul(Radius);
            FloatVector c = o.X.mul(o.X).add(o.Z.mul(o.Z)).sub(r2);

            IntVector rayIsntParallel = BepuSimd.greaterThan(a, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-8f));
            FloatVector disc = b.mul(b).sub(a.mul(c));
            IntVector cylHit = BepuSimd.lessThanOrEqual(b, BepuSimd.FLOAT_ZERO).or(BepuSimd.lessThanOrEqual(c, BepuSimd.FLOAT_ZERO))
                    .and(BepuSimd.greaterThanOrEqual(disc, BepuSimd.FLOAT_ZERO));
            FloatVector cylT = tOffset.neg().max(b.neg().sub(disc.max(BepuSimd.FLOAT_ZERO).sqrt()).div(a.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-20f))));
            Vector3Wide cylLoc = new Vector3Wide();
            Vector3Wide.Scale(d, cylT, oOffset);
            Vector3Wide.Add(o, oOffset, cylLoc);
            FloatVector invR = BepuSimd.FLOAT_ONE.div(Radius);
            FloatVector cylNX = cylLoc.X.mul(invR);
            FloatVector cylNZ = cylLoc.Z.mul(invR);
            FloatVector negHL = HalfLength.neg();
            IntVector useCyl = rayIsntParallel.and(BepuSimd.greaterThanOrEqual(cylLoc.Y, negHL)).and(BepuSimd.lessThanOrEqual(cylLoc.Y, HalfLength));

            FloatVector parallelSphereY = BepuSimd.conditionalSelect(BepuSimd.lessThan(d.Y, BepuSimd.FLOAT_ZERO),
                    negHL.max(o.Y.min(HalfLength)), HalfLength.min(o.Y.max(negHL)));
            FloatVector nonParallelSphereY = BepuSimd.conditionalSelect(BepuSimd.greaterThan(cylLoc.Y, HalfLength), HalfLength, negHL);
            FloatVector sphereY = BepuSimd.conditionalSelect(rayIsntParallel, nonParallelSphereY, parallelSphereY);

            o.Y = o.Y.sub(sphereY);
            FloatVector capB = Vector3Wide.Dot(o, d);
            FloatVector capC = Vector3Wide.Dot(o, o).sub(r2);
            FloatVector capDisc = capB.mul(capB).sub(capC);
            IntVector capHit = BepuSimd.lessThanOrEqual(capB, BepuSimd.FLOAT_ZERO).or(BepuSimd.lessThanOrEqual(capC, BepuSimd.FLOAT_ZERO))
                    .and(BepuSimd.greaterThanOrEqual(capDisc, BepuSimd.FLOAT_ZERO));
            FloatVector capT = tOffset.neg().max(capB.neg().sub(capDisc.max(BepuSimd.FLOAT_ZERO).sqrt()));
            Vector3Wide capLoc = new Vector3Wide(), capN = new Vector3Wide();
            Vector3Wide.Scale(d, capT, oOffset);
            Vector3Wide.Add(o, oOffset, capLoc);
            Vector3Wide.Scale(capLoc, invR, capN);

            Vector3Wide localN = new Vector3Wide();
            localN.X = BepuSimd.conditionalSelect(useCyl, cylNX, capN.X);
            localN.Y = BepuSimd.conditionalSelect(useCyl, BepuSimd.FLOAT_ZERO, capN.Y);
            localN.Z = BepuSimd.conditionalSelect(useCyl, cylNZ, capN.Z);
            t[0] = BepuSimd.conditionalSelect(useCyl, cylT, capT).add(tOffset).mul(invDLen);
            intersected[0] = BepuSimd.conditionalSelect(useCyl, cylHit, capHit);
            Matrix3x3Wide.TransformWithoutOverlap(localN, orientation, normal);
        }
    }

    /**
     * Support finder for {@link Capsule}.
     */
    public static final class CapsuleSupportFinder implements ISupportFinder<Capsule, CapsuleWide> {
        public static final CapsuleSupportFinder INSTANCE = new CapsuleSupportFinder();

        @Override
        public boolean HasMargin() {
            return true;
        }

        @Override
        public FloatVector GetMargin(CapsuleWide shape) {
            return shape.Radius;
        }

        @Override
        public void ComputeSupport(CapsuleWide shape, Matrix3x3Wide orientation, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            Vector3Wide.Scale(orientation.Y, shape.HalfLength, support);
            Vector3Wide neg = new Vector3Wide();
            Vector3Wide.Negate(support, neg);
            IntVector shouldNeg = BepuSimd.lessThan(Vector3Wide.Dot(orientation.Y, direction), BepuSimd.FLOAT_ZERO);
            Vector3Wide.ConditionalSelect(shouldNeg, neg, support, support);
        }

        @Override
        public void ComputeLocalSupport(CapsuleWide shape, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            support.X = BepuSimd.FLOAT_ZERO;
            support.Y = BepuSimd.conditionalSelect(BepuSimd.lessThan(direction.Y, BepuSimd.FLOAT_ZERO), shape.HalfLength.neg(), shape.HalfLength);
            support.Z = BepuSimd.FLOAT_ZERO;
        }
    }
}
