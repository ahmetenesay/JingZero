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
import net.chiretallyn.bepu.physics.Helpers;
import net.chiretallyn.bepu.physics.collidables.ConvexHull;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.DepthRefiner;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for ConvexHull vs ConvexHull.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/ConvexHullPairTester.cs}</p>
 */
public final class ConvexHullPairTester implements ConvexCollisionTask.IPairTester<ConvexHull.ConvexHullWide, ConvexHull.ConvexHullWide, ConvexContactManifoldWide.Convex4ContactManifoldWide> {
    @Override
    public int BatchSize() {
        return 16;
    }

    @Override
    public ConvexContactManifoldWide.Convex4ContactManifoldWide Test(
            ConvexHull.ConvexHullWide a, ConvexHull.ConvexHullWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex4ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex4ContactManifoldWide();
        Matrix3x3Wide rA = new Matrix3x3Wide(), rB = new Matrix3x3Wide(), bLocalOriA = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, rA);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, rB);
        Matrix3x3Wide.MultiplyByTransposeWithoutOverlap(rA, rB, bLocalOriA);

        Vector3Wide localOffsetB = new Vector3Wide(), localOffsetA = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, rB, localOffsetB);
        Vector3Wide.Negate(localOffsetB, localOffsetA);
        FloatVector centerDist = Vector3Wide.Length(localOffsetA);
        Vector3Wide initialNormal = new Vector3Wide();
        Vector3Wide.Scale(localOffsetA, BepuSimd.ONE_F.div(centerDist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), initialNormal);
        VectorMask<Float> useFallback = centerDist.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-8f));
        initialNormal.X = initialNormal.X.blend(BepuSimd.ZERO_F, useFallback);
        initialNormal.Y = initialNormal.Y.blend(BepuSimd.ONE_F, useFallback);
        initialNormal.Z = initialNormal.Z.blend(BepuSimd.ZERO_F, useFallback);

        ConvexHull.ConvexHullSupportFinder hullSF = new ConvexHull.ConvexHullSupportFinder();
        IntVector inactiveLanes = BundleIndexing.CreateTrailingMaskForCountInBundle(pairCount);
        FloatVector epsilonScale = a.EstimateEpsilonScale(inactiveLanes).min(b.EstimateEpsilonScale(inactiveLanes));
        FloatVector depthThreshold = speculativeMargin.neg();

        DepthRefiner.DepthResult dr = new DepthRefiner.DepthResult();
        DepthRefiner.FindMinimumDepth(b, a, localOffsetA, bLocalOriA, hullSF, hullSF,
                initialNormal, inactiveLanes, epsilonScale.mul(1e-5f), depthThreshold, 25, true, dr);
        FloatVector depth = dr.Depth;
        Vector3Wide localNormal = dr.RefinedNormal;
        Vector3Wide closestOnB = dr.WitnessOnA;

        inactiveLanes = inactiveLanes.or(BepuSimd.fromFloatMask(depth.lt(depthThreshold)));
        if (inactiveLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        Vector3Wide localNormalInA = new Vector3Wide(), negLocalNormalInA = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(localNormal, bLocalOriA, localNormalInA);
        Vector3Wide.Negate(localNormalInA, negLocalNormalInA);

        Vector3Wide negOffToA = new Vector3Wide(), closestOnA = new Vector3Wide(), aToClosestA = new Vector3Wide(), closestOnAInA = new Vector3Wide();
        Vector3Wide.Scale(localNormal, depth, negOffToA);
        Vector3Wide.Subtract(closestOnB, negOffToA, closestOnA);
        Vector3Wide.Subtract(closestOnA, localOffsetA, aToClosestA);
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(aToClosestA, bLocalOriA, closestOnAInA);

        FloatVector boundingPlaneEps = epsilonScale.mul(1e-3f);
        ConvexHullTestHelper.RepresentativeFaceResult repA = new ConvexHullTestHelper.RepresentativeFaceResult();
        ConvexHullTestHelper.RepresentativeFaceResult repB = new ConvexHullTestHelper.RepresentativeFaceResult();

        for (int slot = 0; slot < pairCount; ++slot) {
            if (inactiveLanes.lane(slot) < 0) continue;
            ConvexHull aSlot = a.Hulls[slot];
            ConvexHull bSlot = b.Hulls[slot];

            ConvexHullTestHelper.PickRepresentativeFace(aSlot, slot, negLocalNormalInA, closestOnAInA, boundingPlaneEps, repA);
            Matrix3x3 slotBLocalOriA = new Matrix3x3();
            Matrix3x3Wide.ReadSlot(bLocalOriA, slot, slotBLocalOriA);
            Vector3 slotFaceNormalA = Matrix3x3.Transform(repA.SlotFaceNormal, slotBLocalOriA);
            Vector3 slotLocalOffsetA = new Vector3(localOffsetA.X.lane(slot), localOffsetA.Y.lane(slot), localOffsetA.Z.lane(slot));

            ConvexHullTestHelper.PickRepresentativeFace(bSlot, slot, localNormal, closestOnB, boundingPlaneEps, repB);
            Vector3 slotFaceNormalB = repB.SlotFaceNormal;
            Vector3 slotLocalNormal = repB.SlotLocalNormal;
            Vector3[] bBasis = Helpers.BuildOrthonormalBasis(slotFaceNormalB);
            Vector3 bFaceX = bBasis[0], bFaceY = bBasis[1];

            int[] faceVertsA = aSlot.GetVertexIndicesForFaceArray(repA.BestFaceIndex);
            int[] faceVertsB = bSlot.GetVertexIndicesForFaceArray(repB.BestFaceIndex);
            CachedEdge[] cachedEdges = new CachedEdge[faceVertsA.length];
            Vector3 prevVA = Matrix3x3.Transform(aSlot.GetPoint(faceVertsA[faceVertsA.length - 1]), slotBLocalOriA).add(slotLocalOffsetA);
            for (int i = 0; i < faceVertsA.length; ++i) {
                CachedEdge edge = new CachedEdge();
                edge.MaximumContainmentDot = -Float.MAX_VALUE;
                edge.Vertex = Matrix3x3.Transform(aSlot.GetPoint(faceVertsA[i]), slotBLocalOriA).add(slotLocalOffsetA);
                edge.EdgePlaneNormal = Vector3.Cross(slotLocalNormal, edge.Vertex.subtract(prevVA));
                cachedEdges[i] = edge;
                prevVA = edge.Vertex;
            }

            int maxCands = Math.max(Math.max(faceVertsA.length, faceVertsB.length), Math.min(faceVertsA.length * 2, faceVertsB.length * 2));
            ManifoldCandidateHelper.ManifoldCandidateScalar[] candidates = new ManifoldCandidateHelper.ManifoldCandidateScalar[maxCands];
            for (int c = 0; c < maxCands; ++c) candidates[c] = new ManifoldCandidateHelper.ManifoldCandidateScalar();
            int candidateCount = 0;

            int prevIdxB = faceVertsB[faceVertsB.length - 1];
            Vector3 bFaceOrigin = bSlot.GetPoint(prevIdxB);
            Vector3 prevVB = bFaceOrigin;
            for (int fiB = 0; fiB < faceVertsB.length; ++fiB) {
                int idxB = faceVertsB[fiB];
                Vector3 vB = bSlot.GetPoint(idxB);
                Vector3 edgeOffB = vB.subtract(prevVB);
                Vector3 edgePlaneNB = Vector3.Cross(edgeOffB, slotLocalNormal);
                float latestEntry = -Float.MAX_VALUE, earliestExit = Float.MAX_VALUE;

                for (int fiA = 0; fiA < faceVertsA.length; ++fiA) {
                    CachedEdge edgeA = cachedEdges[fiA];
                    Vector3 edgeBToA = edgeA.Vertex.subtract(prevVB);
                    float cDot = Vector3.Dot(edgeBToA, edgePlaneNB);
                    if (edgeA.MaximumContainmentDot < cDot) edgeA.MaximumContainmentDot = cDot;

                    float num = Vector3.Dot(edgeBToA, edgeA.EdgePlaneNormal);
                    float den = Vector3.Dot(edgeA.EdgePlaneNormal, edgeOffB);
                    if (den < 0f) {
                        if (num < latestEntry * den) latestEntry = num / den;
                    } else if (den > 0f) {
                        if (num < earliestExit * den) earliestExit = num / den;
                    } else if (num < 0f) {
                        earliestExit = -Float.MAX_VALUE;
                        latestEntry = Float.MAX_VALUE;
                    }
                }

                if (latestEntry <= earliestExit) {
                    if (latestEntry < 0f) latestEntry = 0f;
                    if (earliestExit > 1f) earliestExit = 1f;
                    int baseId = (prevIdxB ^ idxB) << 8;
                    if (earliestExit >= latestEntry && candidateCount < maxCands) {
                        Vector3 pt = edgeOffB.scale(earliestExit).add(prevVB).subtract(bFaceOrigin);
                        ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                        c.X = Vector3.Dot(pt, bFaceX);
                        c.Y = Vector3.Dot(pt, bFaceY);
                        c.FeatureId = baseId + idxB;
                    }
                    if (latestEntry < earliestExit && latestEntry > 0f && candidateCount < maxCands) {
                        Vector3 pt = edgeOffB.scale(latestEntry).add(prevVB).subtract(bFaceOrigin);
                        ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                        c.X = Vector3.Dot(pt, bFaceX);
                        c.Y = Vector3.Dot(pt, bFaceY);
                        c.FeatureId = baseId + prevIdxB;
                    }
                }
                prevIdxB = idxB;
                prevVB = vB;
            }

            float lDotFB = Vector3.Dot(slotLocalNormal, slotFaceNormalB);
            float invLDotFB = Math.abs(lDotFB) > 1e-15f ? 1f / lDotFB : 0f;
            for (int i = 0; i < faceVertsA.length && candidateCount < maxCands; ++i) {
                CachedEdge edge = cachedEdges[i];
                if (edge.MaximumContainmentDot <= 0f) {
                    Vector3 bFaceToVA = edge.Vertex.subtract(bFaceOrigin);
                    float dist = Vector3.Dot(bFaceToVA, slotFaceNormalB) * invLDotFB;
                    Vector3 proj = bFaceToVA.subtract(slotLocalNormal.scale(dist));
                    ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                    c.X = Vector3.Dot(bFaceX, proj);
                    c.Y = Vector3.Dot(bFaceY, proj);
                    c.FeatureId = i;
                }
            }

            Matrix3x3 slotOriB = new Matrix3x3();
            Matrix3x3Wide.ReadSlot(rB, slot, slotOriB);
            Vector3 slotOffsetB = new Vector3(offsetB.X.lane(slot), offsetB.Y.lane(slot), offsetB.Z.lane(slot));
            float faDotL = Vector3.Dot(slotFaceNormalA, slotLocalNormal);
            float invFaDotL = Math.abs(faDotL) > 1e-15f ? 1f / faDotL : 0f;
            ManifoldCandidateHelper.ReduceScalar(candidates, candidateCount, slotFaceNormalA, invFaDotL,
                    cachedEdges[0].Vertex, bFaceOrigin, bFaceX, bFaceY,
                    epsilonScale.lane(slot), depthThreshold.lane(slot), slotOriB, slotOffsetB, slot, manifold);
        }

        Matrix3x3Wide.TransformWithoutOverlap(localNormal, rB, manifold.Normal);
        return manifold;
    }

    private static final class CachedEdge {
        Vector3 Vertex;
        Vector3 EdgePlaneNormal;
        float MaximumContainmentDot;
    }
}
