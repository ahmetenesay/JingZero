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
import net.chiretallyn.bepu.physics.collidables.Box;
import net.chiretallyn.bepu.physics.collidables.ConvexHull;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.DepthRefiner;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Box vs ConvexHull.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/BoxConvexHullTester.cs}</p>
 */
public final class BoxConvexHullTester implements ConvexCollisionTask.IPairTester<Box.BoxWide, ConvexHull.ConvexHullWide, ConvexContactManifoldWide.Convex4ContactManifoldWide> {
    @Override
    public int BatchSize() {
        return 16;
    }

    @Override
    public ConvexContactManifoldWide.Convex4ContactManifoldWide Test(
            Box.BoxWide a, ConvexHull.ConvexHullWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex4ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex4ContactManifoldWide();
        Matrix3x3Wide boxOrientation = new Matrix3x3Wide(), hullOrientation = new Matrix3x3Wide(), hullLocalBoxOrientation = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, boxOrientation);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, hullOrientation);
        Matrix3x3Wide.MultiplyByTransposeWithoutOverlap(boxOrientation, hullOrientation, hullLocalBoxOrientation);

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

        ConvexHull.ConvexHullSupportFinder hullSF = new ConvexHull.ConvexHullSupportFinder();
        Box.BoxSupportFinder boxSF = new Box.BoxSupportFinder();
        IntVector inactiveLanes = BundleIndexing.CreateTrailingMaskForCountInBundle(pairCount);
        FloatVector hullEpsScale = b.EstimateEpsilonScale(inactiveLanes);
        FloatVector epsilonScale = a.HalfWidth.max(a.HalfHeight.max(a.HalfLength)).min(hullEpsScale);
        FloatVector depthThreshold = speculativeMargin.neg();

        DepthRefiner.DepthResult dr = new DepthRefiner.DepthResult();
        DepthRefiner.FindMinimumDepth(b, a, localOffsetA, hullLocalBoxOrientation, hullSF, boxSF,
                initialNormal, inactiveLanes, epsilonScale.mul(1e-5f), depthThreshold, 25, true, dr);
        FloatVector depth = dr.Depth;
        Vector3Wide localNormal = dr.RefinedNormal;
        Vector3Wide closestOnHull = dr.WitnessOnA;

        inactiveLanes = inactiveLanes.or(BepuSimd.fromFloatMask(depth.lt(depthThreshold)));
        if (inactiveLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        // Identify the box face.
        Vector3Wide localNormalInA = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(localNormal, hullLocalBoxOrientation, localNormalInA);
        FloatVector absX = localNormalInA.X.abs(), absY = localNormalInA.Y.abs(), absZ = localNormalInA.Z.abs();
        VectorMask<Float> useX = absX.compare(jdk.incubator.vector.VectorOperators.GT, absY).and(absX.compare(jdk.incubator.vector.VectorOperators.GT, absZ));
        VectorMask<Float> useY = absY.compare(jdk.incubator.vector.VectorOperators.GT, absZ).andNot(useX);

        Vector3Wide boxFaceNormal = new Vector3Wide(
                hullLocalBoxOrientation.Z.X.blend(hullLocalBoxOrientation.X.X, useX).blend(hullLocalBoxOrientation.Y.X, useY),
                hullLocalBoxOrientation.Z.Y.blend(hullLocalBoxOrientation.X.Y, useX).blend(hullLocalBoxOrientation.Y.Y, useY),
                hullLocalBoxOrientation.Z.Z.blend(hullLocalBoxOrientation.X.Z, useX).blend(hullLocalBoxOrientation.Y.Z, useY));
        Vector3Wide boxFaceX = new Vector3Wide(
                hullLocalBoxOrientation.X.X.blend(hullLocalBoxOrientation.Y.X, useX).blend(hullLocalBoxOrientation.Z.X, useY),
                hullLocalBoxOrientation.X.Y.blend(hullLocalBoxOrientation.Y.Y, useX).blend(hullLocalBoxOrientation.Z.Y, useY),
                hullLocalBoxOrientation.X.Z.blend(hullLocalBoxOrientation.Y.Z, useX).blend(hullLocalBoxOrientation.Z.Z, useY));
        Vector3Wide boxFaceY = new Vector3Wide(
                hullLocalBoxOrientation.Y.X.blend(hullLocalBoxOrientation.Z.X, useX).blend(hullLocalBoxOrientation.X.X, useY),
                hullLocalBoxOrientation.Y.Y.blend(hullLocalBoxOrientation.Z.Y, useX).blend(hullLocalBoxOrientation.X.Y, useY),
                hullLocalBoxOrientation.Y.Z.blend(hullLocalBoxOrientation.Z.Z, useX).blend(hullLocalBoxOrientation.X.Z, useY));
        VectorMask<Float> negateFace = localNormalInA.Z.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F).andNot(useX.or(useY))
                .or(localNormalInA.Y.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F).and(useY))
                .or(localNormalInA.X.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F).and(useX));
        boxFaceNormal.X = boxFaceNormal.X.blend(boxFaceNormal.X.neg(), negateFace);
        boxFaceNormal.Y = boxFaceNormal.Y.blend(boxFaceNormal.Y.neg(), negateFace);
        boxFaceNormal.Z = boxFaceNormal.Z.blend(boxFaceNormal.Z.neg(), negateFace);
        VectorMask<Float> flipX = negateFace.not();
        boxFaceX.X = boxFaceX.X.blend(boxFaceX.X.neg(), flipX);
        boxFaceX.Y = boxFaceX.Y.blend(boxFaceX.Y.neg(), flipX);
        boxFaceX.Z = boxFaceX.Z.blend(boxFaceX.Z.neg(), flipX);

        FloatVector boxFaceHalfW = a.HalfWidth.blend(a.HalfLength, useY).blend(a.HalfHeight, useX);
        FloatVector boxFaceHalfH = a.HalfHeight.blend(a.HalfWidth, useY).blend(a.HalfLength, useX);
        FloatVector boxFaceNormalOff = a.HalfLength.blend(a.HalfHeight, useY).blend(a.HalfWidth, useX);

        Vector3Wide boxFaceCenter = new Vector3Wide(), boxFaceXOff = new Vector3Wide(), boxFaceYOff = new Vector3Wide();
        Vector3Wide.Scale(boxFaceNormal, boxFaceNormalOff, boxFaceCenter);
        Vector3Wide.Add(boxFaceCenter, localOffsetA, boxFaceCenter);
        Vector3Wide.Scale(boxFaceX, boxFaceHalfW, boxFaceXOff);
        Vector3Wide.Scale(boxFaceY, boxFaceHalfH, boxFaceYOff);

        Vector3Wide v0 = new Vector3Wide(), v1 = new Vector3Wide();
        Vector3Wide.Subtract(boxFaceCenter, boxFaceXOff, v0);
        Vector3Wide.Add(boxFaceCenter, boxFaceXOff, v1);
        Vector3Wide v00 = new Vector3Wide(), v01 = new Vector3Wide(), v10 = new Vector3Wide(), v11 = new Vector3Wide();
        Vector3Wide.Subtract(v0, boxFaceYOff, v00);
        Vector3Wide.Add(v0, boxFaceYOff, v01);
        Vector3Wide.Subtract(v1, boxFaceYOff, v10);
        Vector3Wide.Add(v1, boxFaceYOff, v11);

        FloatVector boundingPlaneEpsilon = epsilonScale.mul(1e-3f);
        ConvexHullTestHelper.RepresentativeFaceResult rep = new ConvexHullTestHelper.RepresentativeFaceResult();

        for (int slotIndex = 0; slotIndex < pairCount; ++slotIndex) {
            if (inactiveLanes.lane(slotIndex) < 0) continue;
            ConvexHull hull = b.Hulls[slotIndex];
            ConvexHullTestHelper.PickRepresentativeFace(hull, slotIndex, localNormal, closestOnHull, boundingPlaneEpsilon, rep);
            Vector3 slotFaceNormal = rep.SlotFaceNormal;
            Vector3 slotLocalNormal = rep.SlotLocalNormal;
            int[] faceVertexIndices = hull.GetVertexIndicesForFaceArray(rep.BestFaceIndex);
            int maxContactCount = Math.max(8, faceVertexIndices.length);
            ManifoldCandidateHelper.ManifoldCandidateScalar[] candidates = new ManifoldCandidateHelper.ManifoldCandidateScalar[maxContactCount];
            for (int c = 0; c < maxContactCount; ++c)
                candidates[c] = new ManifoldCandidateHelper.ManifoldCandidateScalar();

            float[] bx = {v00.X.lane(slotIndex), v10.X.lane(slotIndex), v11.X.lane(slotIndex), v01.X.lane(slotIndex)};
            float[] by = {v00.Y.lane(slotIndex), v10.Y.lane(slotIndex), v11.Y.lane(slotIndex), v01.Y.lane(slotIndex)};
            float[] bz = {v00.Z.lane(slotIndex), v10.Z.lane(slotIndex), v11.Z.lane(slotIndex), v01.Z.lane(slotIndex)};
            float fxX = boxFaceX.X.lane(slotIndex), fxY = boxFaceX.Y.lane(slotIndex), fxZ = boxFaceX.Z.lane(slotIndex);
            float fyX = boxFaceY.X.lane(slotIndex), fyY = boxFaceY.Y.lane(slotIndex), fyZ = boxFaceY.Z.lane(slotIndex);
            float[] edx = {fxX, fyX, -fxX, -fyX};
            float[] edy = {fxY, fyY, -fxY, -fyY};
            float[] edz = {fxZ, fyZ, -fxZ, -fyZ};

            float[] epnx = new float[4], epny = new float[4], epnz = new float[4];
            for (int e = 0; e < 4; ++e) {
                epnx[e] = edy[e] * slotLocalNormal.Z - edz[e] * slotLocalNormal.Y;
                epny[e] = edz[e] * slotLocalNormal.X - edx[e] * slotLocalNormal.Z;
                epnz[e] = edx[e] * slotLocalNormal.Y - edy[e] * slotLocalNormal.X;
            }

            int prevIdx = faceVertexIndices[faceVertexIndices.length - 1];
            Vector3 hullFaceOrigin = hull.GetPoint(prevIdx);
            Vector3 prevVertex = hullFaceOrigin;
            int candidateCount = 0;
            Vector3[] basis = Helpers.BuildOrthonormalBasis(slotFaceNormal);
            Vector3 hullFaceX = basis[0], hullFaceY = basis[1];
            float[] maxContainment = {0f, 0f, 0f, 0f};

            for (int i = 0; i < faceVertexIndices.length; ++i) {
                int idx = faceVertexIndices[i];
                Vector3 vertex = hull.GetPoint(idx);
                Vector3 hullEdgeOff = vertex.subtract(prevVertex);
                Vector3 hullEdgePlaneN = Vector3.Cross(hullEdgeOff, slotLocalNormal);

                float latestEntry = -Float.MAX_VALUE;
                float earliestExit = Float.MAX_VALUE;
                for (int e = 0; e < 4; ++e) {
                    float dx = bx[e] - prevVertex.X, dy = by[e] - prevVertex.Y, dz = bz[e] - prevVertex.Z;
                    float containmentDot = hullEdgePlaneN.X * dx + hullEdgePlaneN.Y * dy + hullEdgePlaneN.Z * dz;
                    if (containmentDot > maxContainment[e]) maxContainment[e] = containmentDot;
                    float num = dx * epnx[e] + dy * epny[e] + dz * epnz[e];
                    float den = epnx[e] * hullEdgeOff.X + epny[e] * hullEdgeOff.Y + epnz[e] * hullEdgeOff.Z;
                    if (den < 0f) {
                        float t = num / den;
                        if (t > latestEntry) latestEntry = t;
                    } else if (den > 0f) {
                        float t = num / den;
                        if (t < earliestExit) earliestExit = t;
                    } else if (num < 0f) {
                        earliestExit = -Float.MAX_VALUE;
                        latestEntry = Float.MAX_VALUE;
                    }
                }

                if (latestEntry < 0f) latestEntry = 0f;
                if (earliestExit > 1f) earliestExit = 1f;
                int baseFeatureId = (prevIdx ^ idx) << 8;
                if (earliestExit >= latestEntry && candidateCount < maxContactCount) {
                    Vector3 pt = hullEdgeOff.scale(earliestExit).add(prevVertex).subtract(hullFaceOrigin);
                    ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                    c.X = Vector3.Dot(pt, hullFaceX);
                    c.Y = Vector3.Dot(pt, hullFaceY);
                    c.FeatureId = baseFeatureId + idx;
                }
                if (latestEntry < earliestExit && latestEntry > 0f && candidateCount < maxContactCount) {
                    Vector3 pt = hullEdgeOff.scale(latestEntry).add(prevVertex).subtract(hullFaceOrigin);
                    ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                    c.X = Vector3.Dot(pt, hullFaceX);
                    c.Y = Vector3.Dot(pt, hullFaceY);
                    c.FeatureId = baseFeatureId + prevIdx;
                }
                prevIdx = idx;
                prevVertex = vertex;
            }

            if (candidateCount < maxContactCount) {
                float projDen = Vector3.Dot(slotFaceNormal, slotLocalNormal);
                float invProjDen = Math.abs(projDen) > 1e-15f ? 1f / projDen : 0f;
                for (int e = 0; e < 4 && candidateCount < maxContactCount; ++e) {
                    if (maxContainment[e] <= 0f) {
                        float dx = bx[e] - hullFaceOrigin.X, dy = by[e] - hullFaceOrigin.Y, dz = bz[e] - hullFaceOrigin.Z;
                        float t = (dx * slotFaceNormal.X + dy * slotFaceNormal.Y + dz * slotFaceNormal.Z) * invProjDen;
                        float px = dx - t * slotLocalNormal.X;
                        float py = dy - t * slotLocalNormal.Y;
                        float pz = dz - t * slotLocalNormal.Z;
                        ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                        c.X = px * hullFaceX.X + py * hullFaceX.Y + pz * hullFaceX.Z;
                        c.Y = px * hullFaceY.X + py * hullFaceY.Y + pz * hullFaceY.Z;
                        c.FeatureId = e;
                    }
                }
            }

            Vector3 slotBoxFaceCenter = new Vector3(boxFaceCenter.X.lane(slotIndex), boxFaceCenter.Y.lane(slotIndex), boxFaceCenter.Z.lane(slotIndex));
            Vector3 slotBoxFaceNormal = new Vector3(boxFaceNormal.X.lane(slotIndex), boxFaceNormal.Y.lane(slotIndex), boxFaceNormal.Z.lane(slotIndex));
            Vector3 slotOffsetB = new Vector3(offsetB.X.lane(slotIndex), offsetB.Y.lane(slotIndex), offsetB.Z.lane(slotIndex));
            Matrix3x3 slotHullOri = new Matrix3x3();
            Matrix3x3Wide.ReadSlot(hullOrientation, slotIndex, slotHullOri);
            float bDotL = Vector3.Dot(slotBoxFaceNormal, slotLocalNormal);
            float invBDotL = Math.abs(bDotL) > 1e-15f ? 1f / bDotL : 0f;
            ManifoldCandidateHelper.ReduceScalar(candidates, candidateCount, slotBoxFaceNormal, invBDotL,
                    slotBoxFaceCenter, hullFaceOrigin, hullFaceX, hullFaceY,
                    epsilonScale.lane(slotIndex), depthThreshold.lane(slotIndex),
                    slotHullOri, slotOffsetB, slotIndex, manifold);
        }

        Matrix3x3Wide.TransformWithoutOverlap(localNormal, hullOrientation, manifold.Normal);
        return manifold;
    }
}
