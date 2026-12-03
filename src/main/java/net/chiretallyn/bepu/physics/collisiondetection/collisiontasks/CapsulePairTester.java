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
import net.chiretallyn.bepu.physics.collidables.Capsule;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Wide SIMD pair tester for Capsule vs Capsule.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CapsulePairTester.cs}</p>
 */
public final class CapsulePairTester implements ConvexCollisionTask.IPairTester<Capsule.CapsuleWide, Capsule.CapsuleWide, ConvexContactManifoldWide.Convex2ContactManifoldWide> {
    @Override
    public int BatchSize() {
        return 32;
    }

    @Override
    public ConvexContactManifoldWide.Convex2ContactManifoldWide Test(
            Capsule.CapsuleWide a, Capsule.CapsuleWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex2ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex2ContactManifoldWide();
        Vector3Wide xa = new Vector3Wide(), da = new Vector3Wide();
        QuaternionWide.TransformUnitXY(orientationA, xa, da);
        Vector3Wide db = QuaternionWide.TransformUnitY(orientationB);

        FloatVector daOffsetB = Vector3Wide.Dot(da, offsetB);
        FloatVector dbOffsetB = Vector3Wide.Dot(db, offsetB);
        FloatVector dadb = Vector3Wide.Dot(da, db);

        FloatVector eps15 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f);
        FloatVector denom = BepuSimd.ONE_F.sub(dadb.mul(dadb)).max(eps15);
        FloatVector ta = daOffsetB.sub(dbOffsetB.mul(dadb)).div(denom);
        FloatVector tb = ta.mul(dadb).sub(dbOffsetB);

        FloatVector absdadb = dadb.abs();
        FloatVector bOntoAOffset = b.HalfLength.mul(absdadb);
        FloatVector aOntoBOffset = a.HalfLength.mul(absdadb);
        FloatVector negAHalf = a.HalfLength.neg();
        FloatVector negBHalf = b.HalfLength.neg();
        FloatVector aMin = negAHalf.max(a.HalfLength.min(daOffsetB.sub(bOntoAOffset)));
        FloatVector aMax = a.HalfLength.min(negAHalf.max(daOffsetB.add(bOntoAOffset)));
        FloatVector bMin = negBHalf.max(b.HalfLength.min(aOntoBOffset.neg().sub(dbOffsetB)));
        FloatVector bMax = b.HalfLength.min(negBHalf.max(aOntoBOffset.sub(dbOffsetB)));
        ta = ta.max(aMin).min(aMax);
        tb = tb.max(bMin).min(bMax);

        Vector3Wide closestPointOnA = new Vector3Wide(), closestPointOnB = new Vector3Wide();
        Vector3Wide.Scale(da, ta, closestPointOnA);
        Vector3Wide.Scale(db, tb, closestPointOnB);
        Vector3Wide.Add(closestPointOnB, offsetB, closestPointOnB);
        Vector3Wide.Subtract(closestPointOnA, closestPointOnB, manifold.Normal);

        FloatVector distance = Vector3Wide.Length(manifold.Normal);
        FloatVector safeDist = distance.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        Vector3Wide.Scale(manifold.Normal, BepuSimd.ONE_F.div(safeDist), manifold.Normal);

        VectorMask<Float> normalIsValid = distance.compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-7f));
        manifold.Normal.X = xa.X.blend(manifold.Normal.X, normalIsValid);
        manifold.Normal.Y = xa.Y.blend(manifold.Normal.Y, normalIsValid);
        manifold.Normal.Z = xa.Z.blend(manifold.Normal.Z, normalIsValid);

        Vector3Wide planeNormal = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(db, manifold.Normal, planeNormal);
        FloatVector planeNormalLengthSquared = Vector3Wide.LengthSquared(planeNormal);
        FloatVector numeratorUnsquared = Vector3Wide.Dot(da, planeNormal);
        VectorMask<Float> smallPlane = planeNormalLengthSquared.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
        FloatVector safePlaneLenSq = planeNormalLengthSquared.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        FloatVector squaredAngle = numeratorUnsquared.mul(numeratorUnsquared).div(safePlaneLenSq).blend(BepuSimd.ZERO_F, smallPlane);

        float lowerThreshold = 0.01f * 0.01f;
        float upperThreshold = 0.05f * 0.05f;
        float invSpan = 1f / (upperThreshold - lowerThreshold);
        FloatVector intervalWeight = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, upperThreshold)
                .sub(squaredAngle).mul(invSpan).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F);

        FloatVector weightedTa = ta.sub(ta.mul(intervalWeight));
        aMin = intervalWeight.mul(aMin).add(weightedTa);
        aMax = intervalWeight.mul(aMax).add(weightedTa);

        Vector3Wide.Scale(da, aMin, manifold.OffsetA0);
        Vector3Wide.Scale(da, aMax, manifold.OffsetA1);

        FloatVector dbNormal = Vector3Wide.Dot(db, manifold.Normal);
        Vector3Wide offsetB0 = new Vector3Wide(), offsetB1 = new Vector3Wide();
        Vector3Wide.Subtract(manifold.OffsetA0, offsetB, offsetB0);
        Vector3Wide.Subtract(manifold.OffsetA1, offsetB, offsetB1);

        VectorMask<Float> capsulesArePerpendicular = dadb.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-7f));
        FloatVector safeDadb = dadb.blend(BepuSimd.ONE_F, capsulesArePerpendicular);
        FloatVector inverseDadb = BepuSimd.ONE_F.div(safeDadb);
        FloatVector projectedTb0 = bMin.max(bMax.min(aMin.sub(daOffsetB).mul(inverseDadb)));
        FloatVector projectedTb1 = bMin.max(bMax.min(aMax.sub(daOffsetB).mul(inverseDadb)));
        FloatVector b0Normal = Vector3Wide.Dot(offsetB0, manifold.Normal);
        FloatVector b1Normal = Vector3Wide.Dot(offsetB1, manifold.Normal);
        FloatVector distance0 = b0Normal.sub(dbNormal.mul(projectedTb0)).blend(distance, capsulesArePerpendicular);
        FloatVector distance1 = b1Normal.sub(dbNormal.mul(projectedTb1)).blend(distance, capsulesArePerpendicular);

        FloatVector combinedRadius = a.Radius.add(b.Radius);
        manifold.Depth0 = combinedRadius.sub(distance0);
        manifold.Depth1 = combinedRadius.sub(distance1);

        FloatVector negOffsetFromA0 = manifold.Depth0.mul(0.5f).sub(a.Radius);
        FloatVector negOffsetFromA1 = manifold.Depth1.mul(0.5f).sub(a.Radius);
        Vector3Wide normalPush0 = new Vector3Wide(), normalPush1 = new Vector3Wide();
        Vector3Wide.Scale(manifold.Normal, negOffsetFromA0, normalPush0);
        Vector3Wide.Scale(manifold.Normal, negOffsetFromA1, normalPush1);
        Vector3Wide.Add(manifold.OffsetA0, normalPush0, manifold.OffsetA0);
        Vector3Wide.Add(manifold.OffsetA1, normalPush1, manifold.OffsetA1);

        manifold.FeatureId0 = BepuSimd.ZERO_I;
        manifold.FeatureId1 = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);
        FloatVector minAcceptedDepth = speculativeMargin.neg();
        manifold.Contact0Exists = BepuSimd.fromFloatMask(manifold.Depth0.compare(jdk.incubator.vector.VectorOperators.GE, minAcceptedDepth));
        manifold.Contact1Exists = BepuSimd.fromFloatMask(
                manifold.Depth1.compare(jdk.incubator.vector.VectorOperators.GE, minAcceptedDepth)
                        .and(aMax.sub(aMin).compare(jdk.incubator.vector.VectorOperators.GT, a.HalfLength.mul(1e-7f))));
        return manifold;
    }
}
