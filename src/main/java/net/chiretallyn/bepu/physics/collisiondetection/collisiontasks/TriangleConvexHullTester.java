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
import net.chiretallyn.bepu.physics.collidables.Triangle;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.DepthRefiner;
import net.chiretallyn.bepu.physics.collisiondetection.MeshReduction;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Triangle vs ConvexHull.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/TriangleConvexHullTester.cs}</p>
 */
public final class TriangleConvexHullTester implements ConvexCollisionTask.IPairTester<Triangle.TriangleWide, ConvexHull.ConvexHullWide, ConvexContactManifoldWide.Convex4ContactManifoldWide> {
    @Override
    public int BatchSize() {
        return 16;
    }

    @Override
    public ConvexContactManifoldWide.Convex4ContactManifoldWide Test(
            Triangle.TriangleWide a, ConvexHull.ConvexHullWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex4ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex4ContactManifoldWide();
        Matrix3x3Wide triOri = new Matrix3x3Wide(), hullOri = new Matrix3x3Wide(), hullLocalTriOri = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, triOri);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, hullOri);
        Matrix3x3Wide.MultiplyByTransposeWithoutOverlap(triOri, hullOri, hullLocalTriOri);

        Vector3Wide localOffsetB = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, hullOri, localOffsetB);

        Triangle.TriangleWide triangle = new Triangle.TriangleWide();
        Matrix3x3Wide.TransformWithoutOverlap(a.A, hullLocalTriOri, triangle.A);
        Matrix3x3Wide.TransformWithoutOverlap(a.B, hullLocalTriOri, triangle.B);
        Matrix3x3Wide.TransformWithoutOverlap(a.C, hullLocalTriOri, triangle.C);
        Vector3Wide centroid = new Vector3Wide();
        Vector3Wide.Add(triangle.A, triangle.B, centroid);
        Vector3Wide.Add(triangle.C, centroid, centroid);
        Vector3Wide.Scale(centroid, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1f / 3f), centroid);
        Vector3Wide.Subtract(triangle.A, centroid, triangle.A);
        Vector3Wide.Subtract(triangle.B, centroid, triangle.B);
        Vector3Wide.Subtract(triangle.C, centroid, triangle.C);
        Vector3Wide localTriCenter = new Vector3Wide();
        Vector3Wide.Subtract(centroid, localOffsetB, localTriCenter);

        Vector3Wide triAB = new Vector3Wide(), triBC = new Vector3Wide(), triCA = new Vector3Wide();
        Vector3Wide.Subtract(triangle.B, triangle.A, triAB);
        Vector3Wide.Subtract(triangle.C, triangle.B, triBC);
        Vector3Wide.Subtract(triangle.A, triangle.C, triCA);
        Vector3Wide triA = new Vector3Wide(), triB = new Vector3Wide(), triC = new Vector3Wide();
        Vector3Wide.Add(triangle.A, localTriCenter, triA);
        Vector3Wide.Add(triangle.B, localTriCenter, triB);
        Vector3Wide.Add(triangle.C, localTriCenter, triC);

        Vector3Wide triNormal = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(triAB, triCA, triNormal);
        FloatVector triNormalLen = Vector3Wide.Length(triNormal);
        Vector3Wide.Scale(triNormal, BepuSimd.ONE_F.div(triNormalLen.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), triNormal);

        IntVector hullBelow = BepuSimd.fromFloatMask(Vector3Wide.Dot(triNormal, localTriCenter).compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F));
        Vector3Wide edgePlaneAB = new Vector3Wide(), edgePlaneBC = new Vector3Wide(), edgePlaneCA = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(triAB, triNormal, edgePlaneAB);
        Vector3Wide.CrossWithoutOverlap(triBC, triNormal, edgePlaneBC);
        Vector3Wide.CrossWithoutOverlap(triCA, triNormal, edgePlaneCA);
        IntVector hullInsideEdges = BepuSimd.fromFloatMask(
                Vector3Wide.Dot(edgePlaneAB, triA).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F)
                        .and(Vector3Wide.Dot(edgePlaneBC, triB).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F))
                        .and(Vector3Wide.Dot(edgePlaneCA, triC).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F)));

        IntVector inactiveLanes = BundleIndexing.CreateTrailingMaskForCountInBundle(pairCount);
        IntVector nondegMask = Triangle.TriangleWide.ComputeNondegenerateTriangleMask(triAB, triCA, triNormalLen);
        FloatVector triEpsScale = Vector3Wide.LengthSquared(triAB).max(Vector3Wide.LengthSquared(triCA)).sqrt();
        FloatVector hullEpsScale = b.EstimateEpsilonScale(inactiveLanes);
        FloatVector epsilonScale = triEpsScale.min(hullEpsScale);
        inactiveLanes = inactiveLanes.or(nondegMask.not()).or(hullBelow.and(hullInsideEdges));
        if (inactiveLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        FloatVector centerDist = Vector3Wide.Length(localTriCenter);
        Vector3Wide initialNormal = new Vector3Wide();
        Vector3Wide.Scale(localTriCenter, BepuSimd.ONE_F.div(centerDist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), initialNormal);
        VectorMask<Float> useFallback = centerDist.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
        initialNormal.X = initialNormal.X.blend(BepuSimd.ZERO_F, useFallback);
        initialNormal.Y = initialNormal.Y.blend(BepuSimd.ONE_F, useFallback);
        initialNormal.Z = initialNormal.Z.blend(BepuSimd.ZERO_F, useFallback);

        ConvexHull.ConvexHullSupportFinder hullSF = new ConvexHull.ConvexHullSupportFinder();
        TriangleCylinderTester.PretransformedTriangleSupportFinder triSF = new TriangleCylinderTester.PretransformedTriangleSupportFinder();
        Vector3Wide negTriN = new Vector3Wide(), hullSupNeg = new Vector3Wide(), supDiff = new Vector3Wide();
        Vector3Wide.Negate(triNormal, negTriN);
        hullSF.ComputeLocalSupport(b, negTriN, inactiveLanes, hullSupNeg);
        Vector3Wide.Subtract(hullSupNeg, localTriCenter, supDiff);
        FloatVector triFaceDepth = Vector3Wide.Dot(supDiff, negTriN);

        Vector3Wide cToA = new Vector3Wide(), cToB = new Vector3Wide(), cToC = new Vector3Wide();
        Vector3Wide.Subtract(triA, hullSupNeg, cToA);
        Vector3Wide.Subtract(triB, hullSupNeg, cToB);
        Vector3Wide.Subtract(triC, hullSupNeg, cToC);
        IntVector triNormalMinimal = hullInsideEdges.and(hullBelow.not())
                .and(BepuSimd.fromFloatMask(
                        Vector3Wide.Dot(edgePlaneAB, cToA).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F)
                                .and(Vector3Wide.Dot(edgePlaneBC, cToB).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F))
                                .and(Vector3Wide.Dot(edgePlaneCA, cToC).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F))));

        FloatVector depthThreshold = speculativeMargin.neg();
        IntVector skipRefine = triNormalMinimal.or(inactiveLanes);
        Vector3Wide localNormal, closestOnHull;
        FloatVector depth;
        if (skipRefine.eq(BepuSimd.ZERO_I).anyTrue()) {
            DepthRefiner.DepthResult dr = new DepthRefiner.DepthResult();
            DepthRefiner.FindMinimumDepth(b, triangle, localTriCenter, hullLocalTriOri, hullSF, triSF,
                    initialNormal, skipRefine, epsilonScale.mul(1e-4f), depthThreshold, 25, true, dr);
            VectorMask<Float> skipF = BepuSimd.toFloatMask(skipRefine);
            closestOnHull = new Vector3Wide(
                    dr.WitnessOnA.X.blend(hullSupNeg.X, skipF),
                    dr.WitnessOnA.Y.blend(hullSupNeg.Y, skipF),
                    dr.WitnessOnA.Z.blend(hullSupNeg.Z, skipF));
            localNormal = new Vector3Wide(
                    dr.RefinedNormal.X.blend(negTriN.X, skipF),
                    dr.RefinedNormal.Y.blend(negTriN.Y, skipF),
                    dr.RefinedNormal.Z.blend(negTriN.Z, skipF));
            depth = dr.Depth.blend(triFaceDepth, skipF);
        } else {
            localNormal = negTriN;
            closestOnHull = hullSupNeg;
            depth = triFaceDepth;
        }

        FloatVector triNDotLocalN = Vector3Wide.Dot(triNormal, localNormal);
        inactiveLanes = inactiveLanes
                .or(BepuSimd.fromFloatMask(triNDotLocalN.compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Triangle.TriangleWide.BackfaceNormalDotRejectionThreshold))))
                .or(BepuSimd.fromFloatMask(depth.lt(depthThreshold)));
        if (inactiveLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        FloatVector boundingPlaneEps = epsilonScale.mul(1e-3f);
        Vector3[] slotHullFaceNormals = new Vector3[pairCount];
        int[][] hullVertexIndices = new int[pairCount][];
        Vector3Wide hullFaceNormal = new Vector3Wide();
        ConvexHullTestHelper.RepresentativeFaceResult rep = new ConvexHullTestHelper.RepresentativeFaceResult();
        for (int slot = 0; slot < pairCount; ++slot) {
            if (inactiveLanes.lane(slot) < 0) continue;
            ConvexHull hull = b.Hulls[slot];
            ConvexHullTestHelper.PickRepresentativeFace(hull, slot, localNormal, closestOnHull, boundingPlaneEps, rep);
            slotHullFaceNormals[slot] = rep.SlotFaceNormal;
            hullFaceNormal.writeSlot(slot, rep.SlotFaceNormal);
            hullVertexIndices[slot] = hull.GetVertexIndicesForFaceArray(rep.BestFaceIndex);
        }

        Vector3Wide hToA = new Vector3Wide(), hToB = new Vector3Wide(), hToC = new Vector3Wide();
        Vector3Wide.Subtract(triA, closestOnHull, hToA);
        Vector3Wide.Subtract(triB, closestOnHull, hToB);
        Vector3Wide.Subtract(triC, closestOnHull, hToC);
        FloatVector denToHull = Vector3Wide.Dot(localNormal, hullFaceNormal);
        FloatVector invDenToHull = BepuSimd.ONE_F.div(denToHull.blend(BepuSimd.ONE_F, denToHull.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f))));
        FloatVector tA = Vector3Wide.Dot(hToA, hullFaceNormal).mul(invDenToHull);
        FloatVector tB = Vector3Wide.Dot(hToB, hullFaceNormal).mul(invDenToHull);
        FloatVector tC = Vector3Wide.Dot(hToC, hullFaceNormal).mul(invDenToHull);

        Vector3Wide aOnHull = new Vector3Wide(triA.X.sub(localNormal.X.mul(tA)), triA.Y.sub(localNormal.Y.mul(tA)), triA.Z.sub(localNormal.Z.mul(tA)));
        Vector3Wide bOnHull = new Vector3Wide(triB.X.sub(localNormal.X.mul(tB)), triB.Y.sub(localNormal.Y.mul(tB)), triB.Z.sub(localNormal.Z.mul(tB)));
        Vector3Wide cOnHull = new Vector3Wide(triC.X.sub(localNormal.X.mul(tC)), triC.Y.sub(localNormal.Y.mul(tC)), triC.Z.sub(localNormal.Z.mul(tC)));

        Vector3Wide abOnHull = new Vector3Wide(), bcOnHull = new Vector3Wide(), caOnHull = new Vector3Wide();
        Vector3Wide.Subtract(bOnHull, aOnHull, abOnHull);
        Vector3Wide.Subtract(cOnHull, bOnHull, bcOnHull);
        Vector3Wide.Subtract(aOnHull, cOnHull, caOnHull);

        Vector3Wide triTanX = new Vector3Wide(), triTanY = new Vector3Wide();
        FloatVector abLen = Vector3Wide.Length(triAB).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        Vector3Wide.Scale(triAB, BepuSimd.ONE_F.div(abLen), triTanX);
        Vector3Wide.CrossWithoutOverlap(triTanX, triNormal, triTanY);

        Vector3Wide abEdgeOnHull = new Vector3Wide(), bcEdgeOnHull = new Vector3Wide(), caEdgeOnHull = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(abOnHull, hullFaceNormal, abEdgeOnHull);
        Vector3Wide.CrossWithoutOverlap(bcOnHull, hullFaceNormal, bcEdgeOnHull);
        Vector3Wide.CrossWithoutOverlap(caOnHull, hullFaceNormal, caEdgeOnHull);

        FloatVector invTriNDot = BepuSimd.ONE_F.div(triNDotLocalN.blend(BepuSimd.ONE_F, triNDotLocalN.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f))));

        for (int slot = 0; slot < pairCount; ++slot) {
            if (inactiveLanes.lane(slot) < 0) continue;
            ConvexHull hull = b.Hulls[slot];
            Vector3 slotFaceNormal = slotHullFaceNormals[slot];
            Vector3 slotLocalNormal = new Vector3(localNormal.X.lane(slot), localNormal.Y.lane(slot), localNormal.Z.lane(slot));
            int[] faceVerts = hullVertexIndices[slot];
            int maxContactCount = Math.max(6, faceVerts.length);
            ManifoldCandidateHelper.ManifoldCandidateScalar[] candidates = new ManifoldCandidateHelper.ManifoldCandidateScalar[maxContactCount];
            for (int c = 0; c < maxContactCount; ++c)
                candidates[c] = new ManifoldCandidateHelper.ManifoldCandidateScalar();

            Vector3 sTriA = new Vector3(triA.X.lane(slot), triA.Y.lane(slot), triA.Z.lane(slot));
            Vector3 sTriB = new Vector3(triB.X.lane(slot), triB.Y.lane(slot), triB.Z.lane(slot));
            Vector3 sTriC = new Vector3(triC.X.lane(slot), triC.Y.lane(slot), triC.Z.lane(slot));
            Vector3 sTriN = new Vector3(triNormal.X.lane(slot), triNormal.Y.lane(slot), triNormal.Z.lane(slot));
            float sInvTriNDot = invTriNDot.lane(slot);
            Vector3 sAOnH = new Vector3(aOnHull.X.lane(slot), aOnHull.Y.lane(slot), aOnHull.Z.lane(slot));
            Vector3 sBOnH = new Vector3(bOnHull.X.lane(slot), bOnHull.Y.lane(slot), bOnHull.Z.lane(slot));
            Vector3 sCOnH = new Vector3(cOnHull.X.lane(slot), cOnHull.Y.lane(slot), cOnHull.Z.lane(slot));
            Vector3 sTanX = new Vector3(triTanX.X.lane(slot), triTanX.Y.lane(slot), triTanX.Z.lane(slot));
            Vector3 sTanY = new Vector3(triTanY.X.lane(slot), triTanY.Y.lane(slot), triTanY.Z.lane(slot));
            Vector3 sABEdge = new Vector3(abEdgeOnHull.X.lane(slot), abEdgeOnHull.Y.lane(slot), abEdgeOnHull.Z.lane(slot));
            Vector3 sBCEdge = new Vector3(bcEdgeOnHull.X.lane(slot), bcEdgeOnHull.Y.lane(slot), bcEdgeOnHull.Z.lane(slot));
            Vector3 sCAEdge = new Vector3(caEdgeOnHull.X.lane(slot), caEdgeOnHull.Y.lane(slot), caEdgeOnHull.Z.lane(slot));

            Vector3 prevVertex = hull.GetPoint(faceVerts[faceVerts.length - 1]);
            int candidateCount = 0;
            float lAB = -Float.MAX_VALUE, eAB = Float.MAX_VALUE;
            float lBC = -Float.MAX_VALUE, eBC = Float.MAX_VALUE;
            float lCA = -Float.MAX_VALUE, eCA = Float.MAX_VALUE;
            Vector3 sABOnH = sBOnH.subtract(sAOnH), sBCOnH = sCOnH.subtract(sBOnH), sCAOnH = sAOnH.subtract(sCOnH);
            Vector3 sTriAB = sTriB.subtract(sTriA), sTriBC = sTriC.subtract(sTriB), sTriCA = sTriA.subtract(sTriC);

            for (int i = 0; i < faceVerts.length; ++i) {
                Vector3 vertex = hull.GetPoint(faceVerts[i]);
                Vector3 hullEdgeOff = vertex.subtract(prevVertex);
                prevVertex = vertex;
                Vector3 ap = vertex.subtract(sAOnH);
                Vector3 bp = vertex.subtract(sBOnH);
                if (Vector3.Dot(ap, sABEdge) < 0f && Vector3.Dot(bp, sBCEdge) < 0f && Vector3.Dot(ap, sCAEdge) < 0f && candidateCount < maxContactCount) {
                    float projT = Vector3.Dot(vertex.subtract(sTriA), sTriN) * sInvTriNDot;
                    Vector3 toV = vertex.subtract(slotLocalNormal.scale(projT)).subtract(sTriA);
                    ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                    c.X = Vector3.Dot(toV, sTanX);
                    c.Y = Vector3.Dot(toV, sTanY);
                    c.FeatureId = 6 + i;
                }
                Vector3 hullEdgePlaneN = Vector3.Cross(hullEdgeOff, slotLocalNormal);
                float abNum = Vector3.Dot(ap, hullEdgePlaneN), abDen = Vector3.Dot(hullEdgePlaneN, sABOnH);
                if (abDen < 0f) {
                    if (lAB * abDen > abNum) lAB = abNum / abDen;
                } else if (abDen > 0f) {
                    if (eAB * abDen > abNum) eAB = abNum / abDen;
                } else if (abNum < 0f) {
                    eAB = -Float.MAX_VALUE;
                    lAB = Float.MAX_VALUE;
                }

                float bcNum = Vector3.Dot(bp, hullEdgePlaneN), bcDen = Vector3.Dot(hullEdgePlaneN, sBCOnH);
                if (bcDen < 0f) {
                    if (lBC * bcDen > bcNum) lBC = bcNum / bcDen;
                } else if (bcDen > 0f) {
                    if (eBC * bcDen > bcNum) eBC = bcNum / bcDen;
                } else if (bcNum < 0f) {
                    eBC = -Float.MAX_VALUE;
                    lBC = Float.MAX_VALUE;
                }

                float caNum = Vector3.Dot(vertex.subtract(sCOnH), hullEdgePlaneN), caDen = Vector3.Dot(hullEdgePlaneN, sCAOnH);
                if (caDen < 0f) {
                    if (lCA * caDen > caNum) lCA = caNum / caDen;
                } else if (caDen > 0f) {
                    if (eCA * caDen > caNum) eCA = caNum / caDen;
                } else if (caNum < 0f) {
                    eCA = -Float.MAX_VALUE;
                    lCA = Float.MAX_VALUE;
                }
            }

            lAB = Math.max(lAB, 0f);
            lBC = Math.max(lBC, 0f);
            lCA = Math.max(lCA, 0f);
            eAB = Math.min(eAB, 1f);
            eBC = Math.min(eBC, 1f);
            eCA = Math.min(eCA, 1f);

            if (eAB >= lAB && candidateCount < maxContactCount) {
                Vector3 pt = sTriAB.scale(eAB);
                ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                c.X = Vector3.Dot(pt, sTanX);
                c.Y = Vector3.Dot(pt, sTanY);
                c.FeatureId = 0;
            }
            if (lAB < eAB && lAB > 0f && candidateCount < maxContactCount) {
                Vector3 pt = sTriAB.scale(lAB);
                ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                c.X = Vector3.Dot(pt, sTanX);
                c.Y = Vector3.Dot(pt, sTanY);
                c.FeatureId = 1;
            }
            if (eBC >= lBC && candidateCount < maxContactCount) {
                Vector3 pt = sTriBC.scale(eBC).add(sTriAB);
                ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                c.X = Vector3.Dot(pt, sTanX);
                c.Y = Vector3.Dot(pt, sTanY);
                c.FeatureId = 2;
            }
            if (lBC < eBC && lBC > 0f && candidateCount < maxContactCount) {
                Vector3 pt = sTriBC.scale(lBC).add(sTriAB);
                ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                c.X = Vector3.Dot(pt, sTanX);
                c.Y = Vector3.Dot(pt, sTanY);
                c.FeatureId = 3;
            }
            if (eCA >= lCA && candidateCount < maxContactCount) {
                Vector3 pt = sTriCA.scale(eCA).subtract(sTriCA);
                ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                c.X = Vector3.Dot(pt, sTanX);
                c.Y = Vector3.Dot(pt, sTanY);
                c.FeatureId = 4;
            }
            if (lCA < eCA && lCA > 0f && candidateCount < maxContactCount) {
                Vector3 pt = sTriCA.scale(lCA).subtract(sTriCA);
                ManifoldCandidateHelper.ManifoldCandidateScalar c = candidates[candidateCount++];
                c.X = Vector3.Dot(pt, sTanX);
                c.Y = Vector3.Dot(pt, sTanY);
                c.FeatureId = 5;
            }

            Vector3 slotOffsetB = new Vector3(offsetB.X.lane(slot), offsetB.Y.lane(slot), offsetB.Z.lane(slot));
            Matrix3x3 slotHullOri = new Matrix3x3();
            Matrix3x3Wide.ReadSlot(hullOri, slot, slotHullOri);
            float fDotL = Vector3.Dot(slotFaceNormal, slotLocalNormal);
            float invFDotL = Math.abs(fDotL) > 1e-15f ? -1f / fDotL : 0f;
            ManifoldCandidateHelper.ReduceScalar(candidates, candidateCount, slotFaceNormal, invFDotL,
                    prevVertex, sTriA, sTanX, sTanY, epsilonScale.lane(slot), depthThreshold.lane(slot),
                    slotHullOri, slotOffsetB, slot, manifold);
        }

        Matrix3x3Wide.TransformWithoutOverlap(localNormal, hullOri, manifold.Normal);
        IntVector faceFlag = BepuSimd.ZERO_I.blend(
                IntVector.broadcast(BepuSimd.INT_SPECIES, MeshReduction.FaceCollisionFlag),
                BepuSimd.toIntMask(BepuSimd.fromFloatMask(triNDotLocalN.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -MeshReduction.MinimumDotForFaceCollision)))));
        manifold.FeatureId0 = manifold.FeatureId0.add(faceFlag);
        return manifold;
    }
}
