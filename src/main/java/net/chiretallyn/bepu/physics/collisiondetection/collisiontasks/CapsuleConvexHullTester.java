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
import net.chiretallyn.bepu.physics.collidables.ConvexHull;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.DepthRefiner;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Capsule vs ConvexHull.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CapsuleConvexHullTester.cs}</p>
 */
public final class CapsuleConvexHullTester implements ConvexCollisionTask.IPairTester<Capsule.CapsuleWide, ConvexHull.ConvexHullWide, ConvexContactManifoldWide.Convex2ContactManifoldWide> {
    @Override
    public int BatchSize() {
        return 16;
    }

    @Override
    public ConvexContactManifoldWide.Convex2ContactManifoldWide Test(
            Capsule.CapsuleWide a, ConvexHull.ConvexHullWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex2ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex2ContactManifoldWide();
        Matrix3x3Wide capsuleOrientation = new Matrix3x3Wide(), hullOrientation = new Matrix3x3Wide(), hullLocalCapsuleOrientation = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, capsuleOrientation);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, hullOrientation);
        Matrix3x3Wide.MultiplyByTransposeWithoutOverlap(capsuleOrientation, hullOrientation, hullLocalCapsuleOrientation);
        Vector3Wide localCapsuleAxis = hullLocalCapsuleOrientation.Y;

        Vector3Wide localOffsetB = new Vector3Wide(), localOffsetA = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, hullOrientation, localOffsetB);
        Vector3Wide.Negate(localOffsetB, localOffsetA);
        FloatVector centerDist = Vector3Wide.Length(localOffsetA);
        Vector3Wide initialNormal = new Vector3Wide();
        Vector3Wide.Scale(localOffsetA, BepuSimd.ONE_F.div(centerDist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), initialNormal);
        VectorMask<Float> useFallback = centerDist.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-8f));
        initialNormal.X = initialNormal.X.blend(BepuSimd.ZERO_F, useFallback);
        initialNormal.Y = initialNormal.Y.blend(BepuSimd.ONE_F, useFallback);
        initialNormal.Z = initialNormal.Z.blend(BepuSimd.ZERO_F, useFallback);

        ConvexHull.ConvexHullSupportFinder hullSupportFinder = new ConvexHull.ConvexHullSupportFinder();
        Capsule.CapsuleSupportFinder capsuleSupportFinder = new Capsule.CapsuleSupportFinder();
        IntVector inactiveLanes = BundleIndexing.CreateTrailingMaskForCountInBundle(pairCount);
        FloatVector hullEpsilonScale = b.EstimateEpsilonScale(inactiveLanes);
        FloatVector epsilonScale = a.Radius.min(hullEpsilonScale);
        FloatVector depthThreshold = speculativeMargin.neg();

        DepthRefiner.DepthResult depthRes = new DepthRefiner.DepthResult();
        DepthRefiner.FindMinimumDepth(
                b, a, localOffsetA, hullLocalCapsuleOrientation, hullSupportFinder, capsuleSupportFinder,
                initialNormal, inactiveLanes, epsilonScale.mul(1e-5f), depthThreshold, 25, true, depthRes);
        FloatVector depth = depthRes.Depth;
        Vector3Wide localNormal = depthRes.RefinedNormal;
        Vector3Wide closestOnHull = depthRes.WitnessOnA;

        inactiveLanes = inactiveLanes.or(BepuSimd.fromFloatMask(depth.lt(depthThreshold)));
        if (inactiveLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        Vector3Wide faceNormalBundle = new Vector3Wide();
        FloatVector boundingPlaneEpsilon = epsilonScale.mul(1e-3f);
        float[] latestEntryNumArr = new float[BepuSimd.VECTOR_WIDTH];
        float[] latestEntryDenArr = new float[BepuSimd.VECTOR_WIDTH];
        float[] earliestExitNumArr = new float[BepuSimd.VECTOR_WIDTH];
        float[] earliestExitDenArr = new float[BepuSimd.VECTOR_WIDTH];
        for (int i = 0; i < BepuSimd.VECTOR_WIDTH; ++i) {
            latestEntryDenArr[i] = -1f;
            earliestExitDenArr[i] = 1f;
        }

        ConvexHullTestHelper.RepresentativeFaceResult rep = new ConvexHullTestHelper.RepresentativeFaceResult();
        for (int slotIndex = 0; slotIndex < pairCount; ++slotIndex) {
            if (inactiveLanes.lane(slotIndex) < 0) continue;
            ConvexHull hull = b.Hulls[slotIndex];
            ConvexHullTestHelper.PickRepresentativeFace(hull, slotIndex, localNormal, closestOnHull, boundingPlaneEpsilon, rep);
            faceNormalBundle.writeSlot(slotIndex, rep.SlotFaceNormal);

            int[] faceVertexIndices = hull.GetVertexIndicesForFaceArray(rep.BestFaceIndex);
            int vertexCount = faceVertexIndices.length;
            Vector3 previousVertex = hull.GetPoint(faceVertexIndices[vertexCount - 1]);
            Vector3 slotCapsuleAxis = new Vector3(
                    localCapsuleAxis.X.lane(slotIndex),
                    localCapsuleAxis.Y.lane(slotIndex),
                    localCapsuleAxis.Z.lane(slotIndex));
            Vector3 slotLocalOffsetA = new Vector3(
                    localOffsetA.X.lane(slotIndex),
                    localOffsetA.Y.lane(slotIndex),
                    localOffsetA.Z.lane(slotIndex));
            float latestEntryNumerator = Float.MAX_VALUE;
            float latestEntryDenominator = -1f;
            float earliestExitNumerator = Float.MAX_VALUE;
            float earliestExitDenominator = 1f;
            float slotHalfLength = a.HalfLength.lane(slotIndex);

            for (int i = 0; i < vertexCount; ++i) {
                Vector3 vertex = hull.GetPoint(faceVertexIndices[i]);
                Vector3 edgeOffset = vertex.subtract(previousVertex);
                Vector3 edgePlaneNormal = Vector3.Cross(edgeOffset, rep.SlotLocalNormal);

                Vector3 capsuleToEdge = previousVertex.subtract(slotLocalOffsetA);
                float numerator = Vector3.Dot(capsuleToEdge, edgePlaneNormal);
                float denominator = Vector3.Dot(edgePlaneNormal, slotCapsuleAxis);
                previousVertex = vertex;

                float edgePlaneNormalLenSq = edgePlaneNormal.LengthSquared();
                float denomSq = denominator * denominator;

                final float min = 1e-5f;
                final float max = 3e-4f;
                final float invSpan = 1f / (max - min);
                if (denomSq > min * edgePlaneNormalLenSq) {
                    if (denomSq < max * edgePlaneNormalLenSq) {
                        float restrictWeight = (denomSq / edgePlaneNormalLenSq - min) * invSpan;
                        if (restrictWeight < 0f) restrictWeight = 0f;
                        else if (restrictWeight > 1f) restrictWeight = 1f;
                        float unrestrictedNumerator = slotHalfLength * denominator;
                        if (denominator < 0f) unrestrictedNumerator = -unrestrictedNumerator;
                        numerator = restrictWeight * numerator + (1f - restrictWeight) * unrestrictedNumerator;
                    }
                    if (denominator < 0f) {
                        if (numerator * latestEntryDenominator > latestEntryNumerator * denominator) {
                            latestEntryNumerator = numerator;
                            latestEntryDenominator = denominator;
                        }
                    } else {
                        if (numerator * earliestExitDenominator < earliestExitNumerator * denominator) {
                            earliestExitNumerator = numerator;
                            earliestExitDenominator = denominator;
                        }
                    }
                }
            }
            latestEntryNumArr[slotIndex] = latestEntryNumerator;
            latestEntryDenArr[slotIndex] = latestEntryDenominator;
            earliestExitNumArr[slotIndex] = earliestExitNumerator;
            earliestExitDenArr[slotIndex] = earliestExitDenominator;
        }

        FloatVector tEntry = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, latestEntryNumArr, 0)
                .div(FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, latestEntryDenArr, 0));
        FloatVector tExit = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, earliestExitNumArr, 0)
                .div(FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, earliestExitDenArr, 0));
        FloatVector negHalf = a.HalfLength.neg();
        tEntry = tEntry.min(a.HalfLength).max(negHalf);
        tExit = tExit.min(a.HalfLength).max(negHalf);

        Vector3Wide localOffset0 = new Vector3Wide(), localOffset1 = new Vector3Wide();
        Vector3Wide.Scale(localCapsuleAxis, tEntry, localOffset0);
        Vector3Wide.Scale(localCapsuleAxis, tExit, localOffset1);

        Vector3Wide aToPointOnHullFace = new Vector3Wide();
        Vector3Wide.Add(localOffsetB, closestOnHull, aToPointOnHullFace);

        FloatVector depthDenominator = Vector3Wide.Dot(faceNormalBundle, localNormal);
        FloatVector safeDepthDen = depthDenominator.blend(BepuSimd.ONE_F, depthDenominator.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f)));
        FloatVector invDepthDen = BepuSimd.ONE_F.div(safeDepthDen);
        Vector3Wide contact0ToFace = new Vector3Wide(), contact1ToFace = new Vector3Wide();
        Vector3Wide.Subtract(aToPointOnHullFace, localOffset0, contact0ToFace);
        Vector3Wide.Subtract(aToPointOnHullFace, localOffset1, contact1ToFace);
        FloatVector unexpandedDepth0 = Vector3Wide.Dot(contact0ToFace, faceNormalBundle).mul(invDepthDen);
        FloatVector unexpandedDepth1 = Vector3Wide.Dot(contact1ToFace, faceNormalBundle).mul(invDepthDen);

        manifold.Depth0 = a.Radius.add(unexpandedDepth0);
        manifold.Depth1 = a.Radius.add(unexpandedDepth1);
        manifold.FeatureId0 = BepuSimd.ZERO_I;
        manifold.FeatureId1 = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);
        manifold.Contact0Exists = BepuSimd.fromFloatMask(manifold.Depth0.compare(jdk.incubator.vector.VectorOperators.GE, depthThreshold)).and(inactiveLanes.not());
        manifold.Contact1Exists = BepuSimd.fromFloatMask(
                        tExit.sub(tEntry).compare(jdk.incubator.vector.VectorOperators.GT, a.HalfLength.mul(1e-3f)).and(manifold.Depth1.compare(jdk.incubator.vector.VectorOperators.GE, depthThreshold)))
                .and(inactiveLanes.not());

        Matrix3x3Wide.TransformWithoutOverlap(localOffset0, hullOrientation, manifold.OffsetA0);
        Matrix3x3Wide.TransformWithoutOverlap(localOffset1, hullOrientation, manifold.OffsetA1);
        Matrix3x3Wide.TransformWithoutOverlap(localNormal, hullOrientation, manifold.Normal);

        Vector3Wide contactOffset0 = new Vector3Wide(), contactOffset1 = new Vector3Wide();
        Vector3Wide.Scale(manifold.Normal, unexpandedDepth0, contactOffset0);
        Vector3Wide.Scale(manifold.Normal, unexpandedDepth1, contactOffset1);
        Vector3Wide.Add(manifold.OffsetA0, contactOffset0, manifold.OffsetA0);
        Vector3Wide.Add(manifold.OffsetA1, contactOffset1, manifold.OffsetA1);
        return manifold;
    }
}
