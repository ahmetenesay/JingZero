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
import net.chiretallyn.bepu.physics.collidables.Box;
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Sphere vs Box.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/SphereBoxTester.cs}</p>
 */
public final class SphereBoxTester implements ConvexCollisionTask.IPairTester<Sphere.SphereWide, Box.BoxWide, ConvexContactManifoldWide.Convex1ContactManifoldWide> {
    @Override
    public int BatchSize() {
        return 32;
    }

    @Override
    public ConvexContactManifoldWide.Convex1ContactManifoldWide Test(
            Sphere.SphereWide a, Box.BoxWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex1ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex1ContactManifoldWide();
        Matrix3x3Wide oriMatB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationB, oriMatB);
        Vector3Wide localOffsetB = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, oriMatB, localOffsetB);

        Vector3Wide clamped = new Vector3Wide();
        clamped.X = localOffsetB.X.max(b.HalfWidth.neg()).min(b.HalfWidth);
        clamped.Y = localOffsetB.Y.max(b.HalfHeight.neg()).min(b.HalfHeight);
        clamped.Z = localOffsetB.Z.max(b.HalfLength.neg()).min(b.HalfLength);

        Vector3Wide outsideNormal = new Vector3Wide();
        Vector3Wide.Subtract(clamped, localOffsetB, outsideNormal);
        FloatVector distance = Vector3Wide.Length(outsideNormal);
        FloatVector safeDist = distance.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        Vector3Wide.Scale(outsideNormal, BepuSimd.ONE_F.div(safeDist), outsideNormal);
        FloatVector outsideDepth = a.Radius.sub(distance);

        FloatVector depthX = b.HalfWidth.sub(localOffsetB.X.abs());
        FloatVector depthY = b.HalfHeight.sub(localOffsetB.Y.abs());
        FloatVector depthZ = b.HalfLength.sub(localOffsetB.Z.abs());
        FloatVector insideDepth = depthX.min(depthY.min(depthZ));
        VectorMask<Float> useX = insideDepth.eq(depthX);
        VectorMask<Float> useY = insideDepth.eq(depthY).and(useX.not());
        VectorMask<Float> useZ = useX.or(useY).not();

        Vector3Wide insideNormal = new Vector3Wide();
        insideNormal.X = BepuSimd.ZERO_F.blend(BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, localOffsetB.X.lt(BepuSimd.ZERO_F)), useX);
        insideNormal.Y = BepuSimd.ZERO_F.blend(BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, localOffsetB.Y.lt(BepuSimd.ZERO_F)), useY);
        insideNormal.Z = BepuSimd.ZERO_F.blend(BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, localOffsetB.Z.lt(BepuSimd.ZERO_F)), useZ);

        insideDepth = insideDepth.add(a.Radius);
        VectorMask<Float> useInside = distance.eq(BepuSimd.ZERO_F);
        Vector3Wide localNormal = new Vector3Wide();
        localNormal.X = outsideNormal.X.blend(insideNormal.X, useInside);
        localNormal.Y = outsideNormal.Y.blend(insideNormal.Y, useInside);
        localNormal.Z = outsideNormal.Z.blend(insideNormal.Z, useInside);

        Matrix3x3Wide.TransformWithoutOverlap(localNormal, oriMatB, manifold.Normal);
        manifold.Depth = outsideDepth.blend(insideDepth, useInside);
        manifold.FeatureId = BepuSimd.ZERO_I;
        FloatVector negOffsetFromSphere = manifold.Depth.mul(0.5f).sub(a.Radius);
        Vector3Wide.Scale(manifold.Normal, negOffsetFromSphere, manifold.OffsetA);
        manifold.ContactExists = BepuSimd.fromFloatMask(manifold.Depth.compare(jdk.incubator.vector.VectorOperators.GT, speculativeMargin.neg()));
        return manifold;
    }
}
