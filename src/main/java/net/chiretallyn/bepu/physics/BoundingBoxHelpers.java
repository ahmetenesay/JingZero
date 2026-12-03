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

import jdk.incubator.vector.FloatVector;
import net.chiretallyn.bepu.physics.collidables.Compound;
import net.chiretallyn.bepu.physics.collidables.IConvexShape;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.physics.collidables.TypedIndex;
import net.chiretallyn.bepu.utilities.*;

/**
 * Velocity and angular expansion helpers for bounding box prediction ({@code BoundingBoxHelpers.cs}).
 */
public final class BoundingBoxHelpers {

    private static final FloatVector PI_OVER_3 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, MathHelper.Pi / 3f);
    private static final FloatVector NEG_HALF = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -0.5f);
    private static final FloatVector INV_24 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1f / 24f);
    private static final FloatVector INV_720 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1f / 720f);
    private static final FloatVector NEG_TWO = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -2f);

    private BoundingBoxHelpers() {
    }

    /**
     * Computes tight angular bounds expansion in wide SIMD.
     */
    public static FloatVector GetAngularBoundsExpansion(FloatVector angularSpeed, FloatVector vectorDt, FloatVector maximumRadius, FloatVector maximumAngularExpansion) {
        FloatVector a = angularSpeed.mul(vectorDt).min(PI_OVER_3);
        FloatVector a2 = a.mul(a);
        FloatVector a4 = a2.mul(a2);
        FloatVector a6 = a4.mul(a2);
        FloatVector cosAngleMinusOne = a2.mul(NEG_HALF).add(a4.mul(INV_24)).sub(a6.mul(INV_720));
        FloatVector dist = NEG_TWO.mul(maximumRadius).mul(maximumRadius).mul(cosAngleMinusOne).max(BepuSimd.FLOAT_ZERO).sqrt();
        return maximumAngularExpansion.min(dist);
    }

    /**
     * Computes conservative angular bounds expansion for a pair of angular velocities and local child offset.
     */
    public static void GetAngularBoundsExpansion(
            Vector3 angularVelocityA, Vector3 angularVelocityB, Vector3 localOffsetA,
            float maximumRadius, float maximumAngularExpansion, float dt, float maximumExpansion,
            Vector3 minExpansionOut, Vector3 maxExpansionOut) {
        float speedA = angularVelocityA.Length();
        float angleA = Math.min(speedA * dt, MathHelper.Pi / 3f);
        float expA = Math.min(maximumAngularExpansion,
                (float) Math.sqrt(Math.max(0.0, 2.0 * maximumRadius * maximumRadius * (1.0 - Math.cos(angleA)))));
        float offsetLen = localOffsetA.Length();
        float speedB = angularVelocityB.Length();
        float angleB = Math.min(speedB * dt, MathHelper.Pi / 3f);
        float expB = (float) Math.sqrt(Math.max(0.0, 2.0 * offsetLen * offsetLen * (1.0 - Math.cos(angleB))));
        float total = Math.min(maximumExpansion, expA + expB);
        minExpansionOut.set(total, total, total);
        maxExpansionOut.set(total, total, total);
    }

    /**
     * Computes linear + angular bounds expansion in wide SIMD.
     */
    public static void GetBoundsExpansion(Vector3Wide linearVelocity, FloatVector dtWide, FloatVector angularExpansion, Vector3Wide minExpansion, Vector3Wide maxExpansion) {
        Vector3Wide linearDisplacement = new Vector3Wide();
        Vector3Wide.Scale(linearVelocity, dtWide, linearDisplacement);
        Vector3Wide.Min(BepuSimd.FLOAT_ZERO, linearDisplacement, minExpansion);
        Vector3Wide.Max(BepuSimd.FLOAT_ZERO, linearDisplacement, maxExpansion);
        Vector3Wide.Subtract(minExpansion, angularExpansion, minExpansion);
        Vector3Wide.Add(maxExpansion, angularExpansion, maxExpansion);
    }

    /**
     * Computes combined linear and angular bounds expansion in wide SIMD.
     */
    public static void GetBoundsExpansion(
            Vector3Wide linearVelocity, Vector3Wide angularVelocity, FloatVector dtWide,
            FloatVector maximumRadius, FloatVector maximumAngularExpansion,
            Vector3Wide minBoundsExpansion, Vector3Wide maxBoundsExpansion) {
        FloatVector angularSpeed = Vector3Wide.Length(angularVelocity);
        FloatVector angularExpansion = GetAngularBoundsExpansion(angularSpeed, dtWide, maximumRadius, maximumAngularExpansion);
        GetBoundsExpansion(linearVelocity, dtWide, angularExpansion, minBoundsExpansion, maxBoundsExpansion);
    }

    /**
     * Expands bounding boxes by clamped linear/angular velocities in wide SIMD.
     */
    public static void ExpandBoundingBoxes(
            BodyVelocityWide velocities, FloatVector dtWide, FloatVector maximumRadius, FloatVector maximumAngularExpansion,
            FloatVector maximumExpansion, Vector3Wide min, Vector3Wide max) {
        Vector3Wide minDisp = new Vector3Wide();
        Vector3Wide maxDisp = new Vector3Wide();
        GetBoundsExpansion(velocities.Linear, velocities.Angular, dtWide, maximumRadius, maximumAngularExpansion, minDisp, maxDisp);
        Vector3Wide.Max(maximumExpansion.neg(), minDisp, minDisp);
        Vector3Wide.Min(maximumExpansion, maxDisp, maxDisp);
        Vector3Wide.Add(min, minDisp, min);
        Vector3Wide.Add(max, maxDisp, max);
    }

    /**
     * Scalar angular bounds expansion.
     */
    public static float GetAngularBoundsExpansion(float angularVelocityMagnitude, float dt, float maximumRadius, float maximumAngularExpansion) {
        float a = Math.min(angularVelocityMagnitude * dt, MathHelper.Pi / 3f);
        float a2 = a * a;
        float a4 = a2 * a2;
        float a6 = a4 * a2;
        float cosAngleMinusOne = a2 * (-0.5f) + a4 * (1f / 24f) - a6 * (1f / 720f);
        return Math.min(maximumAngularExpansion, (float) Math.sqrt(Math.max(0f, -2f * maximumRadius * maximumRadius * cosAngleMinusOne)));
    }

    /**
     * Scalar bounds expansion from linear velocity and precomputed angular expansion.
     */
    public static void GetBoundsExpansion(Vector3 linearVelocity, float dt, float angularExpansion, Vector3 minExpansion, Vector3 maxExpansion) {
        float dx = linearVelocity.X * dt;
        float dy = linearVelocity.Y * dt;
        float dz = linearVelocity.Z * dt;
        minExpansion.set(Math.min(0f, dx) - angularExpansion, Math.min(0f, dy) - angularExpansion, Math.min(0f, dz) - angularExpansion);
        maxExpansion.set(Math.max(0f, dx) + angularExpansion, Math.max(0f, dy) + angularExpansion, Math.max(0f, dz) + angularExpansion);
    }

    /**
     * Scalar clamped bounds expansion.
     */
    public static void GetBoundsExpansion(Vector3 linearVelocity, Vector3 angularVelocity, float dt,
                                          float maximumRadius, float maximumAngularExpansion, float maximumAllowedExpansion,
                                          Vector3 minExpansion, Vector3 maxExpansion) {
        float angExp = GetAngularBoundsExpansion(angularVelocity.Length(), dt, maximumRadius, maximumAngularExpansion);
        GetBoundsExpansion(linearVelocity, dt, angExp, minExpansion, maxExpansion);
        minExpansion.set(
                Math.max(-maximumAllowedExpansion, minExpansion.X),
                Math.max(-maximumAllowedExpansion, minExpansion.Y),
                Math.max(-maximumAllowedExpansion, minExpansion.Z));
        maxExpansion.set(
                Math.min(maximumAllowedExpansion, maxExpansion.X),
                Math.min(maximumAllowedExpansion, maxExpansion.Y),
                Math.min(maximumAllowedExpansion, maxExpansion.Z));
    }

    /**
     * Expands scalar AABB by linear &amp; angular velocity.
     */
    public static void ExpandBoundingBox(Vector3 min, Vector3 max, Vector3 linearVelocity, Vector3 angularVelocity, float dt,
                                         float maximumRadius, float maximumAngularExpansion, float maximumAllowedExpansion) {
        Vector3 minExp = new Vector3(), maxExp = new Vector3();
        GetBoundsExpansion(linearVelocity, angularVelocity, dt, maximumRadius, maximumAngularExpansion, maximumAllowedExpansion, minExp, maxExp);
        min.addInPlace(minExp);
        max.addInPlace(maxExp);
    }

    /**
     * Expands wide AABB by an expansion vector.
     */
    public static void ExpandBoundingBox(Vector3Wide expansion, Vector3Wide min, Vector3Wide max) {
        Vector3Wide minExp = new Vector3Wide(), maxExp = new Vector3Wide();
        Vector3Wide.Min(BepuSimd.FLOAT_ZERO, expansion, minExp);
        Vector3Wide.Max(BepuSimd.FLOAT_ZERO, expansion, maxExp);
        Vector3Wide.Add(min, minExp, min);
        Vector3Wide.Add(max, maxExp, max);
    }

    /**
     * Expands a scalar AABB by an expansion vector.
     */
    public static void ExpandBoundingBox(Vector3 expansion, Vector3 min, Vector3 max) {
        min.X += Math.min(0f, expansion.X);
        min.Y += Math.min(0f, expansion.Y);
        min.Z += Math.min(0f, expansion.Z);
        max.X += Math.max(0f, expansion.X);
        max.Y += Math.max(0f, expansion.Y);
        max.Z += Math.max(0f, expansion.Z);
    }

    /**
     * Expands the bounding box surrounding shape A in the local space of collidable B (wide SIMD).
     */
    public static void ExpandLocalBoundingBoxes(
            Vector3Wide min, Vector3Wide max,
            FloatVector radiusA, Vector3Wide localPositionA, Vector3Wide localRelativeLinearVelocityA,
            Vector3Wide angularVelocityA, Vector3Wide angularVelocityB, float dt,
            FloatVector maximumRadius, FloatVector maximumAngularExpansion, FloatVector maximumAllowedExpansion) {
        FloatVector dtWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt);
        Vector3Wide minExp = new Vector3Wide(), maxExp = new Vector3Wide();
        GetBoundsExpansion(localRelativeLinearVelocityA, angularVelocityA, dtWide,
                maximumRadius.add(radiusA), maximumAngularExpansion.add(radiusA), minExp, maxExp);
        FloatVector angSpeedBSq = Vector3Wide.LengthSquared(angularVelocityB);
        if (BepuSimd.greaterThanAny(angSpeedBSq, BepuSimd.FLOAT_ZERO)) {
            FloatVector radiusB = Vector3Wide.Length(localPositionA);
            FloatVector linearSpeed = Vector3Wide.Length(localRelativeLinearVelocityA);
            FloatVector worstCaseRadius = linearSpeed.mul(dtWide).add(radiusB);
            FloatVector angExpB = GetAngularBoundsExpansion(angSpeedBSq.sqrt(), dtWide,
                    maximumRadius.add(worstCaseRadius), maximumAngularExpansion.add(worstCaseRadius));
            Vector3Wide.Subtract(minExp, angExpB, minExp);
            Vector3Wide.Add(maxExp, angExpB, maxExp);
        }
        Vector3Wide.Min(maximumAllowedExpansion, maxExp, maxExp);
        Vector3Wide.Max(maximumAllowedExpansion.neg(), minExp, minExp);
        Vector3Wide.Add(minExp, min, min);
        Vector3Wide.Add(maxExp, max, max);
        Vector3Wide.Add(min, localPositionA, min);
        Vector3Wide.Add(max, localPositionA, max);
    }

    /**
     * Computes the local-space sweep AABB of child shape A in collidable B's local space.
     */
    public static void GetLocalBoundingBoxForSweep(
            TypedIndex shapeIndex, Shapes shapes, RigidPose shapePoseLocalToA, Quaternion orientationA, BodyVelocity velocityA,
            Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB, float dt,
            Vector3 outSweep, Vector3 outMin, Vector3 outMax) {
        Quaternion invB = new Quaternion();
        QuaternionEx.Conjugate(orientationB, invB);
        Vector3 relLin = Vector3.scale(Vector3.subtract(velocityA.Linear, velocityB.Linear), dt);
        QuaternionEx.TransformWithoutOverlap(relLin, invB, outSweep);
        Vector3 localOffsetB = new Vector3();
        QuaternionEx.TransformWithoutOverlap(offsetB, invB, localOffsetB);
        Quaternion orientALocalB = new Quaternion();
        QuaternionEx.ConcatenateWithoutOverlap(orientationA, invB, orientALocalB);
        RigidPose poseARotB = new RigidPose();
        Compound.GetRotatedChildPose(shapePoseLocalToA, orientALocalB, poseARotB);
        Vector3 localOriginToA = Vector3.subtract(poseARotB.Position, localOffsetB);

        float[] maxRadA = new float[1];
        float[] maxAngExpA = new float[1];
        shapes.get(shapeIndex.Type()).ComputeBounds(shapeIndex.Index(), poseARotB.Orientation, maxRadA, maxAngExpA, outMin, outMax);

        float worstRadiusA = shapePoseLocalToA.Position.Length();
        float angExpA = GetAngularBoundsExpansion(velocityA.Angular.Length(), dt, worstRadiusA + maxRadA[0], worstRadiusA + maxAngExpA[0]);
        float worstRadiusB = outSweep.Length() + localOffsetB.Length() + worstRadiusA;
        float angExpB = GetAngularBoundsExpansion(velocityB.Angular.Length(), dt, worstRadiusB + maxRadA[0], worstRadiusB + maxAngExpA[0]);
        float combined = angExpA + angExpB;

        outMin.set(localOriginToA.X + outMin.X - combined, localOriginToA.Y + outMin.Y - combined, localOriginToA.Z + outMin.Z - combined);
        outMax.set(localOriginToA.X + outMax.X + combined, localOriginToA.Y + outMax.Y + combined, localOriginToA.Z + outMax.Z + combined);
    }

    /**
     * Computes the local-space sweep AABB of convex shape A in collidable B's local space.
     */
    public static <TConvex extends IConvexShape> void GetLocalBoundingBoxForSweep(
            TConvex shape, Quaternion orientationA, BodyVelocity velocityA,
            Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB, float dt,
            Vector3 outSweep, Vector3 outMin, Vector3 outMax) {
        Quaternion invB = new Quaternion();
        QuaternionEx.Conjugate(orientationB, invB);
        Vector3 relLin = Vector3.scale(Vector3.subtract(velocityA.Linear, velocityB.Linear), dt);
        QuaternionEx.TransformWithoutOverlap(relLin, invB, outSweep);
        Vector3 localOffsetB = new Vector3();
        QuaternionEx.TransformWithoutOverlap(offsetB, invB, localOffsetB);
        Quaternion localOrientA = new Quaternion();
        QuaternionEx.ConcatenateWithoutOverlap(orientationA, invB, localOrientA);

        float[] maxRadA = new float[1];
        float[] maxAngExpA = new float[1];
        shape.ComputeAngularExpansionData(maxRadA, maxAngExpA);
        float angExpA = GetAngularBoundsExpansion(velocityA.Angular.Length(), dt, maxRadA[0], maxAngExpA[0]);
        float worstRadiusB = outSweep.Length() + localOffsetB.Length();
        float angExpB = GetAngularBoundsExpansion(velocityB.Angular.Length(), dt, worstRadiusB + maxRadA[0], worstRadiusB + maxAngExpA[0]);
        float combined = angExpA + angExpB;

        shape.ComputeBounds(localOrientA, outMin, outMax);
        outMin.set(outMin.X - localOffsetB.X - combined, outMin.Y - localOffsetB.Y - combined, outMin.Z - localOffsetB.Z - combined);
        outMax.set(outMax.X - localOffsetB.X + combined, outMax.Y - localOffsetB.Y + combined, outMax.Z - localOffsetB.Z + combined);
    }
}
