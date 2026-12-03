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
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.physics.collidables.ConvexHull;
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.DepthRefiner;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Sphere vs ConvexHull using {@link DepthRefiner}.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/SphereConvexHullTester.cs}</p>
 */
public final class SphereConvexHullTester implements ConvexCollisionTask.IPairTester<Sphere.SphereWide, ConvexHull.ConvexHullWide, ConvexContactManifoldWide.Convex1ContactManifoldWide> {
    private static final ConvexHull.ConvexHullSupportFinder HULL_SF = new ConvexHull.ConvexHullSupportFinder();
    private static final Sphere.SphereSupportFinder SPHERE_SF = new Sphere.SphereSupportFinder();

    @Override
    public int BatchSize() {
        return 16;
    }

    @Override
    public ConvexContactManifoldWide.Convex1ContactManifoldWide Test(
            Sphere.SphereWide a, ConvexHull.ConvexHullWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex1ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex1ContactManifoldWide();
        Matrix3x3Wide hullOri = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationB, hullOri);
        Vector3Wide localOffsetB = new Vector3Wide(), localOffsetA = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, hullOri, localOffsetB);
        Vector3Wide.Negate(localOffsetB, localOffsetA);
        Matrix3x3Wide identity = Matrix3x3Wide.CreateIdentity();

        FloatVector centerDist = Vector3Wide.Length(localOffsetA);
        Vector3Wide initNormal = new Vector3Wide();
        Vector3Wide.Scale(localOffsetA, BepuSimd.ONE_F.div(centerDist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), initNormal);
        VectorMask<Float> fallback = centerDist.lt(1e-8f);
        initNormal.X = initNormal.X.blend(BepuSimd.ZERO_F, fallback);
        initNormal.Y = initNormal.Y.blend(BepuSimd.ONE_F, fallback);
        initNormal.Z = initNormal.Z.blend(BepuSimd.ZERO_F, fallback);

        IntVector inactiveLanes = BundleIndexing.CreateTrailingMaskForCountInBundle(pairCount);
        FloatVector hullEps = b.EstimateEpsilonScale(inactiveLanes);
        FloatVector epsScale = a.Radius.min(hullEps);

        DepthRefiner.DepthResult res = new DepthRefiner.DepthResult();
        DepthRefiner.FindMinimumDepth(b, a, localOffsetA, identity, HULL_SF, SPHERE_SF,
                initNormal, inactiveLanes, epsScale.mul(1e-5f), speculativeMargin.neg(), 25, true, res);

        Vector3Wide hullToContact = new Vector3Wide();
        Matrix3x3Wide.TransformWithoutOverlap(res.WitnessOnA, hullOri, hullToContact);
        Matrix3x3Wide.TransformWithoutOverlap(res.RefinedNormal, hullOri, manifold.Normal);
        Vector3Wide.Add(hullToContact, offsetB, manifold.OffsetA);
        manifold.FeatureId = BepuSimd.ZERO_I;
        manifold.Depth = res.Depth;
        manifold.ContactExists = BepuSimd.fromFloatMask(manifold.Depth.compare(jdk.incubator.vector.VectorOperators.GE, speculativeMargin.neg()));
        return manifold;
    }
}
