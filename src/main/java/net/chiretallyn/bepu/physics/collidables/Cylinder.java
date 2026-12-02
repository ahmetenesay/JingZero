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
 * Collision shape representing a cylinder along local Y ({@code Cylinder.cs}).
 */
public final class Cylinder implements IConvexShape {

    /**
     * Type id of cylinder shapes.
     */
    public static final int Id = 4;

    /**
     * Radius of the cylinder.
     */
    public float Radius;
    /**
     * Half length of the cylinder along its local Y axis.
     */
    public float HalfLength;

    public Cylinder() {
    }

    public Cylinder(float radius, float length) {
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
        float mr = (float) Math.sqrt(HalfLength * HalfLength + Radius * Radius);
        maximumRadius[0] = mr;
        maximumAngularExpansion[0] = mr - Math.min(HalfLength, Radius);
    }

    @Override
    public void ComputeBounds(Quaternion orientation, Vector3 min, Vector3 max) {
        Vector3 y = new Vector3();
        QuaternionEx.TransformUnitY(orientation, y);
        float dx = (float) Math.sqrt(Math.max(0f, 1f - y.X * y.X)) * Radius;
        float dy = (float) Math.sqrt(Math.max(0f, 1f - y.Y * y.Y)) * Radius;
        float dz = (float) Math.sqrt(Math.max(0f, 1f - y.Z * y.Z)) * Radius;
        float mx = Math.abs(HalfLength * y.X) + dx;
        float my = Math.abs(HalfLength * y.Y) + dy;
        float mz = Math.abs(HalfLength * y.Z) + dz;
        max.set(mx, my, mz);
        min.set(-mx, -my, -mz);
    }

    @Override
    public boolean RayTest(RigidPose pose, Vector3 origin, Vector3 direction, float[] t, Vector3 normal) {
        Matrix3x3 orientation = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(pose.Orientation, orientation);
        Vector3 o = new Vector3(), d = new Vector3();
        Matrix3x3.TransformTranspose(Vector3.subtract(origin, pose.Position), orientation, o);
        Matrix3x3.TransformTranspose(direction, orientation, d);

        float invDLen = 1f / d.Length();
        d.scaleInPlace(invDLen);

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

        float discY;
        if (a > 1e-8f) {
            float disc = b * b - a * c;
            if (disc < 0f) {
                t[0] = 0f;
                normal.set(0f, 0f, 0f);
                return false;
            }
            float localT = Math.max(-tOffset, (-b - (float) Math.sqrt(disc)) / a);
            float hitY = o.Y + d.Y * localT;
            if (hitY < -HalfLength) discY = -HalfLength;
            else if (hitY > HalfLength) discY = HalfLength;
            else {
                Vector3 localN = new Vector3((o.X + d.X * localT) / Radius, 0f, (o.Z + d.Z * localT) / Radius);
                Matrix3x3.Transform(localN, orientation, normal);
                t[0] = (localT + tOffset) * invDLen;
                return true;
            }
        } else {
            float capTarget = d.Y > 0f ? -HalfLength : HalfLength;
            discY = Math.abs(o.Y) < Math.abs(capTarget) ? o.Y : capTarget;
        }

        if (Math.abs(o.Y) > HalfLength && o.Y * d.Y >= 0f) {
            t[0] = 0f;
            normal.set(0f, 0f, 0f);
            return false;
        }
        float localT = (discY - o.Y) / d.Y;
        float hx = o.X + d.X * localT;
        float hz = o.Z + d.Z * localT;
        if (hx * hx + hz * hz > r2) {
            t[0] = 0f;
            normal.set(0f, 0f, 0f);
            return false;
        }
        t[0] = (localT + tOffset) * invDLen;
        if (d.Y < 0f) normal.set(orientation.Y);
        else normal.set(-orientation.Y.X, -orientation.Y.Y, -orientation.Y.Z);
        return true;
    }

    @Override
    public BodyInertia ComputeInertia(float mass) {
        BodyInertia inertia = new BodyInertia();
        inertia.InverseMass = 1f / mass;
        float diag = inertia.InverseMass / ((4f / 12f) * HalfLength * HalfLength + 0.25f * Radius * Radius);
        inertia.InverseInertiaTensor.XX = diag;
        inertia.InverseInertiaTensor.YY = 2f * inertia.InverseMass / (Radius * Radius);
        inertia.InverseInertiaTensor.ZZ = diag;
        return inertia;
    }

    @Override
    public ShapeBatch CreateShapeBatch(BufferPool pool, int initialCapacity, Shapes shapeBatches) {
        return new ShapeBatch.ConvexShapeBatch<>(pool, initialCapacity, Id, 8, CylinderWide::new);
    }

    /**
     * Wide SIMD representation of {@link Cylinder}.
     */
    public static final class CylinderWide implements IShapeWide<Cylinder> {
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
        public void Broadcast(Cylinder shape) {
            Radius = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, shape.Radius);
            HalfLength = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, shape.HalfLength);
        }

        @Override
        public void WriteFirst(Cylinder source) {
            WriteSlot(0, source);
        }

        @Override
        public void WriteSlot(int index, Cylinder source) {
            Radius = Radius.withLane(index, source.Radius);
            HalfLength = HalfLength.withLane(index, source.HalfLength);
        }

        @Override
        public void GetBounds(QuaternionWide orientations, int countInBundle, FloatVector[] maximumRadius, FloatVector[] maximumAngularExpansion, Vector3Wide min, Vector3Wide max) {
            Vector3Wide y = QuaternionWide.TransformUnitY(orientations);
            max.X = HalfLength.mul(y.X).abs().add(BepuSimd.FLOAT_ZERO.max(BepuSimd.FLOAT_ONE.sub(y.X.mul(y.X))).sqrt().mul(Radius));
            max.Y = HalfLength.mul(y.Y).abs().add(BepuSimd.FLOAT_ZERO.max(BepuSimd.FLOAT_ONE.sub(y.Y.mul(y.Y))).sqrt().mul(Radius));
            max.Z = HalfLength.mul(y.Z).abs().add(BepuSimd.FLOAT_ZERO.max(BepuSimd.FLOAT_ONE.sub(y.Z.mul(y.Z))).sqrt().mul(Radius));
            Vector3Wide.Negate(max, min);
            FloatVector mr = HalfLength.mul(HalfLength).add(Radius.mul(Radius)).sqrt();
            maximumRadius[0] = mr;
            maximumAngularExpansion[0] = mr.sub(HalfLength.min(Radius));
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

            IntVector capPos = BepuSimd.greaterThan(cylLoc.Y, HalfLength).and(rayIsntParallel)
                    .or(BepuSimd.andNot(BepuSimd.lessThanOrEqual(d.Y, BepuSimd.FLOAT_ZERO), rayIsntParallel));
            FloatVector discY = BepuSimd.conditionalSelect(capPos, HalfLength, negHL);
            IntVector withinOrToward = BepuSimd.lessThanOrEqual(o.Y.abs(), HalfLength)
                    .or(BepuSimd.lessThan(o.Y.mul(d.Y), BepuSimd.FLOAT_ZERO));
            FloatVector capT = discY.sub(o.Y).div(d.Y);
            FloatVector hx = o.X.add(d.X.mul(capT));
            FloatVector hz = o.Z.add(d.Z.mul(capT));
            IntVector hitCap = withinOrToward.and(BepuSimd.lessThanOrEqual(hx.mul(hx).add(hz.mul(hz)), r2));

            t[0] = tOffset.add(BepuSimd.conditionalSelect(useCyl, cylT, BepuSimd.conditionalSelect(hitCap, capT, BepuSimd.FLOAT_ZERO))).mul(invDLen);
            IntVector capUp = BepuSimd.lessThan(d.Y, BepuSimd.FLOAT_ZERO);
            Vector3Wide localN = new Vector3Wide();
            localN.X = BepuSimd.conditionalSelect(useCyl, cylNX, BepuSimd.FLOAT_ZERO);
            localN.Y = BepuSimd.conditionalSelect(useCyl, BepuSimd.FLOAT_ZERO, BepuSimd.conditionalSelect(capUp, BepuSimd.FLOAT_ONE, BepuSimd.FLOAT_NEG_ONE));
            localN.Z = BepuSimd.conditionalSelect(useCyl, cylNZ, BepuSimd.FLOAT_ZERO);
            Matrix3x3Wide.TransformWithoutOverlap(localN, orientation, normal);
            intersected[0] = BepuSimd.conditionalSelect(useCyl, cylHit, hitCap);
        }
    }

    /**
     * Support finder for {@link Cylinder}.
     */
    public static final class CylinderSupportFinder implements ISupportFinder<Cylinder, CylinderWide> {
        public static final CylinderSupportFinder INSTANCE = new CylinderSupportFinder();

        @Override
        public boolean HasMargin() {
            return false;
        }

        @Override
        public FloatVector GetMargin(CylinderWide shape) {
            return BepuSimd.FLOAT_ZERO;
        }

        @Override
        public void ComputeSupport(CylinderWide shape, Matrix3x3Wide orientation, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            Vector3Wide localDir = new Vector3Wide(), localSup = new Vector3Wide();
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(direction, orientation, localDir);
            ComputeLocalSupport(shape, localDir, terminatedLanes, localSup);
            Matrix3x3Wide.TransformWithoutOverlap(localSup, orientation, support);
        }

        @Override
        public void ComputeLocalSupport(CylinderWide shape, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            support.Y = BepuSimd.conditionalSelect(BepuSimd.greaterThan(direction.Y, BepuSimd.FLOAT_ZERO), shape.HalfLength, shape.HalfLength.neg());
            FloatVector horizLen = direction.X.mul(direction.X).add(direction.Z.mul(direction.Z)).sqrt();
            IntVector useHoriz = BepuSimd.greaterThan(horizLen, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-8f));
            FloatVector normScale = shape.Radius.div(horizLen.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-20f)));
            support.X = BepuSimd.conditionalSelect(useHoriz, direction.X.mul(normScale), BepuSimd.FLOAT_ZERO);
            support.Z = BepuSimd.conditionalSelect(useHoriz, direction.Z.mul(normScale), BepuSimd.FLOAT_ZERO);
        }
    }
}
