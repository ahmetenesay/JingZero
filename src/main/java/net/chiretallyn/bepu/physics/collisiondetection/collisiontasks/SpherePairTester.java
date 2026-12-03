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
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Wide SIMD pair tester for Sphere vs Sphere.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/SpherePairTester.cs}</p>
 */
public final class SpherePairTester implements ConvexCollisionTask.IPairTester<Sphere.SphereWide, Sphere.SphereWide, ConvexContactManifoldWide.Convex1ContactManifoldWide> {
    @Override
    public int BatchSize() {
        return 32;
    }

    @Override
    public ConvexContactManifoldWide.Convex1ContactManifoldWide Test(
            Sphere.SphereWide a, Sphere.SphereWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, int pairCount) {
        ConvexContactManifoldWide.Convex1ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex1ContactManifoldWide();
        FloatVector centerDistance = Vector3Wide.Length(offsetB);
        FloatVector safeDist = centerDistance.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        FloatVector invDist = BepuSimd.NEG_ONE_F.div(safeDist);
        Vector3Wide.Scale(offsetB, invDist, manifold.Normal);
        VectorMask<Float> valid = centerDistance.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F);
        manifold.Normal.X = BepuSimd.ZERO_F.blend(manifold.Normal.X, valid);
        manifold.Normal.Y = BepuSimd.ONE_F.blend(manifold.Normal.Y, valid);
        manifold.Normal.Z = BepuSimd.ZERO_F.blend(manifold.Normal.Z, valid);

        manifold.Depth = a.Radius.add(b.Radius).sub(centerDistance);
        FloatVector negOffsetFromA = manifold.Depth.mul(0.5f).sub(a.Radius);
        Vector3Wide.Scale(manifold.Normal, negOffsetFromA, manifold.OffsetA);
        manifold.ContactExists = BepuSimd.fromFloatMask(manifold.Depth.compare(jdk.incubator.vector.VectorOperators.GT, speculativeMargin.neg()));
        manifold.FeatureId = BepuSimd.ZERO_I;
        return manifold;
    }
}
