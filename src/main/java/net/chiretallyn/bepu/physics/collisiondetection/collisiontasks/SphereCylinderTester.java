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
package net.chiretallyn.bepu.physics.collisiondetection.collisiontasks;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.physics.collidables.Cylinder;
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Sphere vs Cylinder.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/SphereCylinderTester.cs}</p>
 */
public final class SphereCylinderTester implements ConvexCollisionTask.IPairTester<Sphere.SphereWide, Cylinder.CylinderWide, ConvexContactManifoldWide.Convex1ContactManifoldWide> {
    public static void ComputeSphereToClosest(Cylinder.CylinderWide b, Vector3Wide offsetB, Matrix3x3Wide oriMatB,
                                              Vector3Wide cylinderLocalOffsetA, FloatVector[] horizLenOut, FloatVector[] invHorizLenOut,
                                              Vector3Wide sphereToClosestLocalB, Vector3Wide sphereToClosest) {
        Vector3Wide cylLocalOffsetB = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, oriMatB, cylLocalOffsetB);
        Vector3Wide.Negate(cylLocalOffsetB, cylinderLocalOffsetA);
        FloatVector hLen = cylinderLocalOffsetA.X.mul(cylinderLocalOffsetA.X)
                .add(cylinderLocalOffsetA.Z.mul(cylinderLocalOffsetA.Z)).sqrt();
        FloatVector invHLen = BepuSimd.ONE_F.div(hLen.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)));
        horizLenOut[0] = hLen;
        invHorizLenOut[0] = invHLen;
        FloatVector mult = b.Radius.mul(invHLen);
        VectorMask<Float> clampReq = hLen.compare(jdk.incubator.vector.VectorOperators.GT, b.Radius);
        Vector3Wide clamped = new Vector3Wide();
        clamped.X = cylinderLocalOffsetA.X.blend(cylinderLocalOffsetA.X.mul(mult), clampReq);
        clamped.Y = cylinderLocalOffsetA.Y.max(b.HalfLength.neg()).min(b.HalfLength);
        clamped.Z = cylinderLocalOffsetA.Z.blend(cylinderLocalOffsetA.Z.mul(mult), clampReq);

        Vector3Wide.Add(clamped, cylLocalOffsetB, sphereToClosestLocalB);
        Matrix3x3Wide.TransformWithoutOverlap(sphereToClosestLocalB, oriMatB, sphereToClosest);
    }

    @Override
    public int BatchSize() {
        return 32;
    }

    @Override
    public ConvexContactManifoldWide.Convex1ContactManifoldWide Test(
            Sphere.SphereWide a, Cylinder.CylinderWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex1ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex1ContactManifoldWide();
        Matrix3x3Wide oriMatB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationB, oriMatB);
        Vector3Wide cylLocalOffsetA = new Vector3Wide(), sphereToContactLocalB = new Vector3Wide();
        FloatVector[] hLenArr = new FloatVector[1], invHLenArr = new FloatVector[1];
        ComputeSphereToClosest(b, offsetB, oriMatB, cylLocalOffsetA, hLenArr, invHLenArr, sphereToContactLocalB, manifold.OffsetA);
        FloatVector hLen = hLenArr[0], invHLen = invHLenArr[0];

        FloatVector depthY = b.HalfLength.sub(cylLocalOffsetA.Y.abs());
        FloatVector horizDepth = b.Radius.sub(hLen);
        VectorMask<Float> useDepthY = depthY.compare(jdk.incubator.vector.VectorOperators.LE, horizDepth);
        VectorMask<Float> topCap = cylLocalOffsetA.Y.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F);
        VectorMask<Float> horizFallback = hLen.compare(jdk.incubator.vector.VectorOperators.LE, b.Radius.mul(1e-5f));

        Vector3Wide localIntN = new Vector3Wide();
        localIntN.X = cylLocalOffsetA.X.mul(invHLen).blend(BepuSimd.ONE_F, horizFallback).blend(BepuSimd.ZERO_F, useDepthY);
        localIntN.Y = BepuSimd.ZERO_F.blend(BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, topCap), useDepthY);
        localIntN.Z = cylLocalOffsetA.Z.mul(invHLen).blend(BepuSimd.ZERO_F, horizFallback).blend(BepuSimd.ZERO_F, useDepthY);

        FloatVector contactDist = Vector3Wide.Length(sphereToContactLocalB);
        Vector3Wide localExtN = new Vector3Wide();
        Vector3Wide.Scale(sphereToContactLocalB, BepuSimd.NEG_ONE_F.div(contactDist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), localExtN);

        VectorMask<Float> useInt = contactDist.lt(1e-7f);
        Vector3Wide localN = new Vector3Wide();
        localN.X = localExtN.X.blend(localIntN.X, useInt);
        localN.Y = localExtN.Y.blend(localIntN.Y, useInt);
        localN.Z = localExtN.Z.blend(localIntN.Z, useInt);

        Matrix3x3Wide.TransformWithoutOverlap(localN, oriMatB, manifold.Normal);
        manifold.FeatureId = BepuSimd.ZERO_I;
        manifold.Depth = contactDist.neg().blend(horizDepth.blend(depthY, useDepthY), useInt).add(a.Radius);
        manifold.ContactExists = BepuSimd.fromFloatMask(manifold.Depth.compare(jdk.incubator.vector.VectorOperators.GE, speculativeMargin.neg()));
        return manifold;
    }
}
