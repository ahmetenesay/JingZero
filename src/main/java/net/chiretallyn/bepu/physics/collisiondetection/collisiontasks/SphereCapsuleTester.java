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
import net.chiretallyn.bepu.physics.collidables.Capsule;
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Wide SIMD pair tester for Sphere vs Capsule.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/SphereCapsuleTester.cs}</p>
 */
public final class SphereCapsuleTester implements ConvexCollisionTask.IPairTester<Sphere.SphereWide, Capsule.CapsuleWide, ConvexContactManifoldWide.Convex1ContactManifoldWide> {
    @Override
    public int BatchSize() {
        return 32;
    }

    @Override
    public ConvexContactManifoldWide.Convex1ContactManifoldWide Test(
            Sphere.SphereWide a, Capsule.CapsuleWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex1ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex1ContactManifoldWide();
        Vector3Wide x = new Vector3Wide(), y = new Vector3Wide();
        QuaternionWide.TransformUnitXY(orientationB, x, y);
        FloatVector t = Vector3Wide.Dot(y, offsetB).neg().max(b.HalfLength.neg()).min(b.HalfLength);
        Vector3Wide segPt = new Vector3Wide(), sphereToSeg = new Vector3Wide();
        Vector3Wide.Scale(y, t, segPt);
        Vector3Wide.Add(offsetB, segPt, sphereToSeg);
        FloatVector internalDist = Vector3Wide.Length(sphereToSeg);
        FloatVector safeDist = internalDist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        Vector3Wide.Scale(sphereToSeg, BepuSimd.NEG_ONE_F.div(safeDist), manifold.Normal);
        VectorMask<Float> valid = internalDist.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F);
        manifold.Normal.X = x.X.blend(manifold.Normal.X, valid);
        manifold.Normal.Y = x.Y.blend(manifold.Normal.Y, valid);
        manifold.Normal.Z = x.Z.blend(manifold.Normal.Z, valid);

        manifold.Depth = a.Radius.add(b.Radius).sub(internalDist);
        manifold.FeatureId = BepuSimd.ZERO_I;
        FloatVector negOffsetFromSphere = manifold.Depth.mul(0.5f).sub(a.Radius);
        Vector3Wide.Scale(manifold.Normal, negOffsetFromSphere, manifold.OffsetA);
        manifold.ContactExists = BepuSimd.fromFloatMask(manifold.Depth.compare(jdk.incubator.vector.VectorOperators.GT, speculativeMargin.neg()));
        return manifold;
    }
}
