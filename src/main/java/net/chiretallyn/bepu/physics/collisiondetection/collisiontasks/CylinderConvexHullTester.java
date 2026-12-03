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
import net.chiretallyn.bepu.physics.collidables.Cylinder;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.DepthRefiner;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Cylinder vs ConvexHull.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CylinderConvexHullTester.cs}</p>
 */
public final class CylinderConvexHullTester implements ConvexCollisionTask.IPairTester<Cylinder.CylinderWide, ConvexHull.ConvexHullWide, ConvexContactManifoldWide.Convex4ContactManifoldWide> {
    private static Vector2 projectOntoCap(Vector3 capCenter, Matrix3x3 cylOri, float invLocalNDotAY, Vector3 localNormal, Vector3 pt) {
        Vector3 toCap = capCenter.subtract(pt);
        float t = Vector3.Dot(toCap, cylOri.Y) * invLocalNDotAY;
        Vector3 projPt = pt.subtract(localNormal.scale(t));
        Vector3 fromCenter = projPt.subtract(capCenter);
        return new Vector2(Vector3.Dot(fromCenter, cylOri.X), Vector3.Dot(fromCenter, cylOri.Z));
    }

    public static boolean IntersectLineCircle(Vector2 linePos, Vector2 lineDir, float radius, float[] tMinMaxOut) {
        float a = lineDir.X * lineDir.X + lineDir.Y * lineDir.Y;
        float b = linePos.X * lineDir.X + linePos.Y * lineDir.Y;
        float c = linePos.X * linePos.X + linePos.Y * linePos.Y - radius * radius;
        float d = b * b - a * c;
        if (d < 0f) {
            tMinMaxOut[0] = 0f;
            tMinMaxOut[1] = 0f;
            return false;
        }
        float tMin, tMax;
        if (Math.abs(a) < 1e-12f) {
            tMin = 0f;
            tMax = 0f;
        } else {
            float invA = 1f / a;
            float tOff = (float) Math.sqrt(d) * invA;
            float tBase = -b * invA;
            tMin = tBase - tOff;
            tMax = tBase + tOff;
        }
        if (tMin < 0f) tMin = 0f;
        if (tMax > 1f) tMax = 1f;
        tMinMaxOut[0] = tMin;
        tMinMaxOut[1] = tMax;
        return true;
    }

    private static void insertSideContact(
            Vector3 sideCenter, Vector3 cylAxis, float t,
            Vector3 hullFaceOrigin, Vector3 hullFaceNormal, float invDepthDen,
            Matrix3x3 hullOri, Vector3 slotOffsetB, int featureId, int slotIndex, int contactIdx,
            ConvexContactManifoldWide.Convex4ContactManifoldWide manifold) {
        Vector3 localPt = sideCenter.add(cylAxis.scale(t));
        float contactDepth = Vector3.Dot(hullFaceOrigin.subtract(localPt), hullFaceNormal) * invDepthDen;
        Vector3 offsetA = Matrix3x3.Transform(localPt, hullOri).add(slotOffsetB);
        if (contactIdx == 0) {
            manifold.OffsetA0.writeSlot(slotIndex, offsetA);
            manifold.Depth0 = manifold.Depth0.withLane(slotIndex, contactDepth);
            manifold.FeatureId0 = manifold.FeatureId0.withLane(slotIndex, featureId);
            manifold.Contact0Exists = manifold.Contact0Exists.withLane(slotIndex, -1);
        } else {
            manifold.OffsetA1.writeSlot(slotIndex, offsetA);
            manifold.Depth1 = manifold.Depth1.withLane(slotIndex, contactDepth);
            manifold.FeatureId1 = manifold.FeatureId1.withLane(slotIndex, featureId);
            manifold.Contact1Exists = manifold.Contact1Exists.withLane(slotIndex, -1);
        }
    }

    @Override
    public int BatchSize() {
        return 16;
    }

    @Override
    public ConvexContactManifoldWide.Convex4ContactManifoldWide Test(
            Cylinder.CylinderWide a, ConvexHull.ConvexHullWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex4ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex4ContactManifoldWide();
        Matrix3x3Wide cylOri = new Matrix3x3Wide(), hullOri = new Matrix3x3Wide(), hullLocalCylOri = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, cylOri);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, hullOri);
        Matrix3x3Wide.MultiplyByTransposeWithoutOverlap(cylOri, hullOri, hullLocalCylOri);

        Vector3Wide localOffsetB = new Vector3Wide(), localOffsetA = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, hullOri, localOffsetB);
        Vector3Wide.Negate(localOffsetB, localOffsetA);
        FloatVector centerDist = Vector3Wide.Length(localOffsetA);
        Vector3Wide initialNormal = new Vector3Wide();
        Vector3Wide.Scale(localOffsetA, BepuSimd.ONE_F.div(centerDist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), initialNormal);
        VectorMask<Float> useFallback = centerDist.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-8f));
        initialNormal.X = initialNormal.X.blend(BepuSimd.ZERO_F, useFallback);
        initialNormal.Y = initialNormal.Y.blend(BepuSimd.ONE_F, useFallback);
        initialNormal.Z = initialNormal.Z.blend(BepuSimd.ZERO_F, useFallback);

        ConvexHull.ConvexHullSupportFinder hullSF = new ConvexHull.ConvexHullSupportFinder();
        Cylinder.CylinderSupportFinder cylSF = new Cylinder.CylinderSupportFinder();
        IntVector inactiveLanes = BundleIndexing.CreateTrailingMaskForCountInBundle(pairCount);
        FloatVector hullEps = b.EstimateEpsilonScale(inactiveLanes);
        FloatVector epsilonScale = a.HalfLength.max(a.Radius).min(hullEps);
        FloatVector depthThreshold = speculativeMargin.neg();

        DepthRefiner.DepthResult dr = new DepthRefiner.DepthResult();
        DepthRefiner.FindMinimumDepth(b, a, localOffsetA, hullLocalCylOri, hullSF, cylSF,
                initialNormal, inactiveLanes, epsilonScale.mul(1e-5f), depthThreshold, 25, true, dr);
        FloatVector depth = dr.Depth;
        Vector3Wide localNormal = dr.RefinedNormal;
        Vector3Wide closestOnHull = dr.WitnessOnA;

        inactiveLanes = inactiveLanes.or(BepuSimd.fromFloatMask(depth.lt(depthThreshold)));
        if (inactiveLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        Vector3Wide closestOnCylOff = new Vector3Wide(), closestOnCyl = new Vector3Wide(), localNormalInA = new Vector3Wide();
        Vector3Wide.Scale(localNormal, depth, closestOnCylOff);
        Vector3Wide.Subtract(closestOnHull, closestOnCylOff, closestOnCyl);
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(localNormal, hullLocalCylOri, localNormalInA);
        FloatVector invLocalNDotCap = BepuSimd.ONE_F.div(localNormalInA.Y.blend(BepuSimd.ONE_F, localNormalInA.Y.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f))));
        IntVector useCap = BepuSimd.fromFloatMask(localNormalInA.Y.abs().compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 0.70710678118f)));

        Vector3Wide capCenter = new Vector3Wide();
        Vector2Wide[] interiors = {new Vector2Wide(), new Vector2Wide(), new Vector2Wide(), new Vector2Wide()};
        if (useCap.and(inactiveLanes.not()).lt(BepuSimd.ZERO_I).anyTrue()) {
            VectorMask<Float> useBottom = localNormalInA.Y.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F);
            Vector3Wide.Scale(hullLocalCylOri.Y, a.HalfLength.blend(a.HalfLength.neg(), useBottom), capCenter);
            Vector3Wide.Add(capCenter, localOffsetA, capCenter);
            Vector3Wide cylToClosest = new Vector3Wide(), cylLocalClosest = new Vector3Wide();
            Vector3Wide.Subtract(closestOnCyl, localOffsetA, cylToClosest);
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(cylToClosest, hullLocalCylOri, cylLocalClosest);
            BoxCylinderTester.GenerateInteriorPoints(a, localNormalInA, cylLocalClosest, interiors);
        }

        Vector3Wide cylSideEdgeCenter = new Vector3Wide();
        if (useCap.or(inactiveLanes).eq(BepuSimd.ZERO_I).anyTrue()) {
            Vector3Wide cylToClosest = new Vector3Wide(), edgeCenterToClosest = new Vector3Wide();
            Vector3Wide.Subtract(closestOnCyl, localOffsetA, cylToClosest);
            Vector3Wide.Scale(hullLocalCylOri.Y, Vector3Wide.Dot(cylToClosest, hullLocalCylOri.Y), edgeCenterToClosest);
            Vector3Wide.Subtract(closestOnCyl, edgeCenterToClosest, cylSideEdgeCenter);
        }

        FloatVector boundingPlaneEps = epsilonScale.mul(1e-3f);
        ConvexHullTestHelper.RepresentativeFaceResult rep = new ConvexHullTestHelper.RepresentativeFaceResult();
        float[] tMM = new float[2];

        for (int slot = 0; slot < pairCount; ++slot) {
            if (inactiveLanes.lane(slot) < 0) continue;
            ConvexHull hull = b.Hulls[slot];
            ConvexHullTestHelper.PickRepresentativeFace(hull, slot, localNormal, closestOnHull, boundingPlaneEps, rep);
            Vector3 slotHullFaceNormal = rep.SlotFaceNormal;
            Vector3 slotLocalNormal = rep.SlotLocalNormal;
            int[] faceVerts = hull.GetVertexIndicesForFaceArray(rep.BestFaceIndex);

            if (useCap.lane(slot) < 0) {
                int maxCands = Math.max(4, faceVerts.length * 2);
                ManifoldCandidateHelper.ManifoldCandidateScalar[] candidates = new ManifoldCandidateHelper.ManifoldCandidateScalar[maxCands];
                for (int c = 0; c < maxCands; ++c)
                    candidates[c] = new ManifoldCandidateHelper.ManifoldCandidateScalar();
                int candidateCount = 0;

                Vector3 slotCapCenter = new Vector3(capCenter.X.lane(slot), capCenter.Y.lane(slot), capCenter.Z.lane(slot));
                float slotInvNDotCap = invLocalNDotCap.lane(slot);
                float[] ix = {interiors[0].X.lane(slot), interiors[1].X.lane(slot), interiors[2].X.lane(slot), interiors[3].X.lane(slot)};
                float[] iy = {interiors[0].Y.lane(slot), interiors[1].Y.lane(slot), interiors[2].Y.lane(slot), interiors[3].Y.lane(slot)};
                float slotRadius = a.Radius.lane(slot);
                Matrix3x3 slotCylOri = new Matrix3x3();
                Matrix3x3Wide.ReadSlot(hullLocalCylOri, slot, slotCylOri);

                int prevIdx = faceVerts[faceVerts.length - 1];
                Vector3 hullFaceOrigin = hull.GetPoint(prevIdx);
                Vector2 prevV = projectOntoCap(slotCapCenter, slotCylOri, slotInvNDotCap, slotLocalNormal, hullFaceOrigin);
                float[] maxIntDots = {0f, 0f, 0f, 0f};

                for (int i = 0; i < faceVerts.length; ++i) {
                    int idx = faceVerts[i];
                    Vector2 v = projectOntoCap(slotCapCenter, slotCylOri, slotInvNDotCap, slotLocalNormal, hull.GetPoint(idx));
                    Vector2 edgeOff = new Vector2(v.X - prevV.X, v.Y - prevV.Y);
                    float flipSign = slotInvNDotCap > 0f ? -1f : 1f;
                    for (int k = 0; k < 4; ++k) {
                        float dot = ((ix[k] - prevV.X) * edgeOff.Y - (iy[k] - prevV.Y) * edgeOff.X) * flipSign;
                        if (dot > maxIntDots[k]) maxIntDots[k] = dot;
                    }
                    if (IntersectLineCircle(prevV, edgeOff, slotRadius, tMM)) {
                        int baseId = (prevIdx ^ idx) << 8;
                        if (tMM[1] >= tMM[0] && candidateCount < maxCands) {
                            ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                            c.X = edgeOff.X * tMM[1] + prevV.X;
                            c.Y = edgeOff.Y * tMM[1] + prevV.Y;
                            c.FeatureId = baseId + idx;
                        }
                        if (tMM[0] < tMM[1] && tMM[0] > 0f && candidateCount < maxCands) {
                            ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                            c.X = edgeOff.X * tMM[0] + prevV.X;
                            c.Y = edgeOff.Y * tMM[0] + prevV.Y;
                            c.FeatureId = baseId + prevIdx;
                        }
                    }
                    prevIdx = idx;
                    prevV = v;
                }

                for (int k = 0; k < 4 && candidateCount < maxCands; ++k) {
                    if (maxIntDots[k] <= 0f) {
                        ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                        c.X = ix[k];
                        c.Y = iy[k];
                        c.FeatureId = k;
                    }
                }

                Vector3 slotOffsetB = new Vector3(offsetB.X.lane(slot), offsetB.Y.lane(slot), offsetB.Z.lane(slot));
                Matrix3x3 slotHullOri = new Matrix3x3();
                Matrix3x3Wide.ReadSlot(hullOri, slot, slotHullOri);
                float lDotH = Vector3.Dot(slotLocalNormal, slotHullFaceNormal);
                float invLDotH = Math.abs(lDotH) > 1e-15f ? -1f / lDotH : 0f;
                ManifoldCandidateHelper.ReduceScalar(candidates, candidateCount, slotHullFaceNormal, invLDotH,
                        hullFaceOrigin, slotCapCenter, slotCylOri.X, slotCylOri.Z,
                        epsilonScale.lane(slot), depthThreshold.lane(slot), slotHullOri, slotOffsetB, slot, manifold);
            } else {
                Vector3 slotCylAxis = new Vector3(hullLocalCylOri.Y.X.lane(slot), hullLocalCylOri.Y.Y.lane(slot), hullLocalCylOri.Y.Z.lane(slot));
                Vector3 slotSideCenter = new Vector3(cylSideEdgeCenter.X.lane(slot), cylSideEdgeCenter.Y.lane(slot), cylSideEdgeCenter.Z.lane(slot));
                Vector3 hullFaceOrigin = hull.GetPoint(faceVerts[faceVerts.length - 1]);
                Vector3 prevV = hullFaceOrigin;
                float latestEntryNum = Float.MAX_VALUE, latestEntryDen = -1f;
                float earliestExitNum = Float.MAX_VALUE, earliestExitDen = 1f;
                float slotHalfLen = a.HalfLength.lane(slot);

                for (int i = 0; i < faceVerts.length; ++i) {
                    Vector3 v = hull.GetPoint(faceVerts[i]);
                    Vector3 edgeOff = v.subtract(prevV);
                    Vector3 edgePlaneN = Vector3.Cross(edgeOff, slotLocalNormal);
                    float num = Vector3.Dot(prevV.subtract(slotSideCenter), edgePlaneN);
                    float den = Vector3.Dot(edgePlaneN, slotCylAxis);
                    prevV = v;
                    float epnLenSq = edgePlaneN.LengthSquared();
                    float denSq = den * den;
                    final float min = 1e-5f, max = 3e-4f, invSpan = 1f / (max - min);
                    if (denSq > min * epnLenSq) {
                        if (denSq < max * epnLenSq) {
                            float rw = (denSq / epnLenSq - min) * invSpan;
                            if (rw < 0f) rw = 0f;
                            else if (rw > 1f) rw = 1f;
                            float unr = slotHalfLen * den;
                            if (den < 0f) unr = -unr;
                            num = rw * num + (1f - rw) * unr;
                        }
                        if (den < 0f) {
                            if (num * latestEntryDen > latestEntryNum * den) {
                                latestEntryNum = num;
                                latestEntryDen = den;
                            }
                        } else {
                            if (num * earliestExitDen < earliestExitNum * den) {
                                earliestExitNum = num;
                                earliestExitDen = den;
                            }
                        }
                    }
                }
                float latestEntry = Math.max(-slotHalfLen, Math.min(slotHalfLen, latestEntryNum / latestEntryDen));
                float earliestExit = Math.max(-slotHalfLen, Math.min(slotHalfLen, earliestExitNum / earliestExitDen));
                float hDotL = Vector3.Dot(slotHullFaceNormal, slotLocalNormal);
                float invDepthDen = Math.abs(hDotL) > 1e-15f ? 1f / hDotL : 0f;
                Matrix3x3 slotHullOri = new Matrix3x3();
                Matrix3x3Wide.ReadSlot(hullOri, slot, slotHullOri);
                Vector3 slotOffsetB = new Vector3(offsetB.X.lane(slot), offsetB.Y.lane(slot), offsetB.Z.lane(slot));
                insertSideContact(slotSideCenter, slotCylAxis, earliestExit, hullFaceOrigin, slotHullFaceNormal, invDepthDen, slotHullOri, slotOffsetB, 0, slot, 0, manifold);
                if (earliestExit - latestEntry > slotHalfLen * 1e-3f) {
                    insertSideContact(slotSideCenter, slotCylAxis, latestEntry, hullFaceOrigin, slotHullFaceNormal, invDepthDen, slotHullOri, slotOffsetB, 1, slot, 1, manifold);
                } else {
                    manifold.Contact1Exists = manifold.Contact1Exists.withLane(slot, 0);
                }
                manifold.Contact2Exists = manifold.Contact2Exists.withLane(slot, 0);
                manifold.Contact3Exists = manifold.Contact3Exists.withLane(slot, 0);
            }
        }

        Matrix3x3Wide.TransformWithoutOverlap(localNormal, hullOri, manifold.Normal);
        Vector3Wide off = new Vector3Wide();
        Vector3Wide.Scale(manifold.Normal, manifold.Depth0, off);
        Vector3Wide.Add(manifold.OffsetA0, off, manifold.OffsetA0);
        Vector3Wide.Scale(manifold.Normal, manifold.Depth1, off);
        Vector3Wide.Add(manifold.OffsetA1, off, manifold.OffsetA1);
        Vector3Wide.Scale(manifold.Normal, manifold.Depth2, off);
        Vector3Wide.Add(manifold.OffsetA2, off, manifold.OffsetA2);
        Vector3Wide.Scale(manifold.Normal, manifold.Depth3, off);
        Vector3Wide.Add(manifold.OffsetA3, off, manifold.OffsetA3);
        return manifold;
    }
}
