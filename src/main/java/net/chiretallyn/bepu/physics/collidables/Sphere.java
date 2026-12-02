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
 * Collision shape representing a sphere ({@code Sphere.cs}).
 */
public final class Sphere implements IConvexShape {

    /**
     * Type id of sphere shapes.
     */
    public static final int Id = 0;

    /**
     * Radius of the sphere.
     */
    public float Radius;

    public Sphere() {
    }

    /**
     * Creates a sphere shape with the given radius.
     */
    public Sphere(float radius) {
        this.Radius = radius;
    }

    @Override
    public int TypeId() {
        return Id;
    }

    @Override
    public void ComputeAngularExpansionData(float[] maximumRadius, float[] maximumAngularExpansion) {
        maximumRadius[0] = Radius;
        maximumAngularExpansion[0] = 0f;
    }

    @Override
    public void ComputeBounds(Quaternion orientation, Vector3 min, Vector3 max) {
        min.set(-Radius, -Radius, -Radius);
        max.set(Radius, Radius, Radius);
    }

    @Override
    public boolean RayTest(RigidPose pose, Vector3 origin, Vector3 direction, float[] t, Vector3 normal) {
        float inverseDLength = 1f / direction.Length();
        Vector3 d = Vector3.scale(direction, inverseDLength);

        Vector3 o = Vector3.subtract(origin, pose.Position);
        float tOffset = Math.max(0f, -Vector3.Dot(o, d) - Radius);
        o.X += d.X * tOffset;
        o.Y += d.Y * tOffset;
        o.Z += d.Z * tOffset;
        float b = Vector3.Dot(o, d);
        float c = Vector3.Dot(o, o) - Radius * Radius;

        if (b > 0f && c > 0f) {
            t[0] = 0f;
            normal.set(0f, 0f, 0f);
            return false;
        }
        float discriminant = b * b - c;
        if (discriminant < 0f) {
            t[0] = 0f;
            normal.set(0f, 0f, 0f);
            return false;
        }
        float localT = Math.max(-tOffset, -b - (float) Math.sqrt(discriminant));
        float invR = 1f / Radius;
        normal.set((o.X + d.X * localT) * invR, (o.Y + d.Y * localT) * invR, (o.Z + d.Z * localT) * invR);
        t[0] = (localT + tOffset) * inverseDLength;
        return true;
    }

    @Override
    public BodyInertia ComputeInertia(float mass) {
        BodyInertia inertia = new BodyInertia();
        inertia.InverseMass = 1f / mass;
        float diag = inertia.InverseMass / ((2f / 5f) * Radius * Radius);
        inertia.InverseInertiaTensor.XX = diag;
        inertia.InverseInertiaTensor.YY = diag;
        inertia.InverseInertiaTensor.ZZ = diag;
        return inertia;
    }

    @Override
    public ShapeBatch CreateShapeBatch(BufferPool pool, int initialCapacity, Shapes shapes) {
        return new ShapeBatch.ConvexShapeBatch<>(pool, initialCapacity, Id, 4, SphereWide::new);
    }

    /**
     * Wide SIMD representation of {@link Sphere}.
     */
    public static final class SphereWide implements IShapeWide<Sphere> {
        public FloatVector Radius = BepuSimd.FLOAT_ZERO;

        @Override
        public boolean AllowOffsetMemoryAccess() {
            return true;
        }

        @Override
        public int MinimumWideRayCount() {
            return 2;
        }

        @Override
        public void Broadcast(Sphere shape) {
            Radius = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, shape.Radius);
        }

        @Override
        public void WriteFirst(Sphere source) {
            Radius = Radius.withLane(0, source.Radius);
        }

        @Override
        public void WriteSlot(int index, Sphere source) {
            Radius = Radius.withLane(index, source.Radius);
        }

        @Override
        public void GetBounds(QuaternionWide orientations, int countInBundle, FloatVector[] maximumRadius, FloatVector[] maximumAngularExpansion, Vector3Wide min, Vector3Wide max) {
            maximumRadius[0] = BepuSimd.FLOAT_ZERO;
            maximumAngularExpansion[0] = BepuSimd.FLOAT_ZERO;
            FloatVector negR = Radius.neg();
            max.X = Radius;
            max.Y = Radius;
            max.Z = Radius;
            min.X = negR;
            min.Y = negR;
            min.Z = negR;
        }

        @Override
        public void RayTest(RigidPoseWide pose, RayWide rayWide, IntVector[] intersected, FloatVector[] t, Vector3Wide normal) {
            FloatVector invDLen = BepuSimd.FLOAT_ONE.div(Vector3Wide.Length(rayWide.Direction));
            Vector3Wide d = new Vector3Wide();
            Vector3Wide.Scale(rayWide.Direction, invDLen, d);

            Vector3Wide o = new Vector3Wide();
            Vector3Wide.Subtract(rayWide.Origin, pose.Position, o);
            FloatVector dot = Vector3Wide.Dot(o, d);
            FloatVector tOffset = BepuSimd.FLOAT_ZERO.max(dot.neg().sub(Radius));
            Vector3Wide oOffset = new Vector3Wide();
            Vector3Wide.Scale(d, tOffset, oOffset);
            Vector3Wide.Add(oOffset, o, o);

            FloatVector b = Vector3Wide.Dot(o, d);
            FloatVector c = Vector3Wide.Dot(o, o).sub(Radius.mul(Radius));
            FloatVector discriminant = b.mul(b).sub(c);

            IntVector cond1 = BepuSimd.lessThanOrEqual(b, BepuSimd.FLOAT_ZERO).or(BepuSimd.lessThanOrEqual(c, BepuSimd.FLOAT_ZERO));
            intersected[0] = cond1.and(BepuSimd.greaterThanOrEqual(discriminant, BepuSimd.FLOAT_ZERO));

            FloatVector localT = tOffset.neg().max(b.neg().sub(discriminant.max(BepuSimd.FLOAT_ZERO).sqrt()));
            Vector3Wide.Scale(d, localT, oOffset);
            Vector3Wide.Add(o, oOffset, normal);
            Vector3Wide.Scale(normal, BepuSimd.FLOAT_ONE.div(Radius), normal);
            t[0] = localT.add(tOffset).mul(invDLen);
        }
    }

    /**
     * Support finder for {@link Sphere} (zero core, radius as spherical margin).
     */
    public static final class SphereSupportFinder implements ISupportFinder<Sphere, SphereWide> {
        public static final SphereSupportFinder INSTANCE = new SphereSupportFinder();

        @Override
        public boolean HasMargin() {
            return true;
        }

        @Override
        public FloatVector GetMargin(SphereWide shape) {
            return shape.Radius;
        }

        @Override
        public void ComputeSupport(SphereWide shape, Matrix3x3Wide orientation, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            support.X = BepuSimd.FLOAT_ZERO;
            support.Y = BepuSimd.FLOAT_ZERO;
            support.Z = BepuSimd.FLOAT_ZERO;
        }

        @Override
        public void ComputeLocalSupport(SphereWide shape, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            support.X = BepuSimd.FLOAT_ZERO;
            support.Y = BepuSimd.FLOAT_ZERO;
            support.Z = BepuSimd.FLOAT_ZERO;
        }
    }
}
