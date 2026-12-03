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
import net.chiretallyn.bepu.physics.collidables.Cylinder;
import net.chiretallyn.bepu.physics.collidables.Triangle;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.DepthRefiner;
import net.chiretallyn.bepu.physics.collisiondetection.ISupportFinder;
import net.chiretallyn.bepu.physics.collisiondetection.MeshReduction;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Triangle vs Cylinder.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/TriangleCylinderTester.cs}</p>
 */
public final class TriangleCylinderTester implements ConvexCollisionTask.IPairTester<Triangle.TriangleWide, Cylinder.CylinderWide, ConvexContactManifoldWide.Convex4ContactManifoldWide> {
    private static IntVector tryAddInteriorPoint(
            Vector2Wide pt, IntVector featureId,
            Vector2Wide pA, Vector2Wide pAB, Vector2Wide pB, Vector2Wide pBC, Vector2Wide pC, Vector2Wide pCA,
            IntVector allowContact, ManifoldCandidateHelper.ManifoldCandidate[] candidates,
            IntVector candidateCount, int pairCount) {
        FloatVector apX = pt.X.sub(pA.X), apY = pt.Y.sub(pA.Y);
        FloatVector bpX = pt.X.sub(pB.X), bpY = pt.Y.sub(pB.Y);
        FloatVector cpX = pt.X.sub(pC.X), cpY = pt.Y.sub(pC.Y);
        IntVector s0 = BepuSimd.fromFloatMask(apX.mul(pAB.Y).sub(apY.mul(pAB.X)).compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F));
        IntVector s1 = BepuSimd.fromFloatMask(bpX.mul(pBC.Y).sub(bpY.mul(pBC.X)).compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F));
        IntVector s2 = BepuSimd.fromFloatMask(cpX.mul(pCA.Y).sub(cpY.mul(pCA.X)).compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F));
        IntVector sum = s0.add(s1).add(s2);
        IntVector contained = allowContact.and(BepuSimd.fromIntMask(sum.eq(BepuSimd.ZERO_I).or(sum.eq(IntVector.broadcast(BepuSimd.INT_SPECIES, -3)))));
        ManifoldCandidateHelper.ManifoldCandidate cand = new ManifoldCandidateHelper.ManifoldCandidate();
        cand.X = pt.X;
        cand.Y = pt.Y;
        cand.FeatureId = featureId;
        return ManifoldCandidateHelper.AddCandidate(candidates, candidateCount, cand, contained, pairCount);
    }

    @Override
    public int BatchSize() {
        return 16;
    }

    @Override
    public ConvexContactManifoldWide.Convex4ContactManifoldWide Test(
            Triangle.TriangleWide a, Cylinder.CylinderWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex4ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex4ContactManifoldWide();
        Matrix3x3Wide worldRA = new Matrix3x3Wide(), worldRB = new Matrix3x3Wide(), rA = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, worldRA);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, worldRB);
        Matrix3x3Wide.MultiplyByTransposeWithoutOverlap(worldRA, worldRB, rA);
        Vector3Wide localOffsetB = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, worldRB, localOffsetB);

        Triangle.TriangleWide triangle = new Triangle.TriangleWide();
        Matrix3x3Wide.TransformWithoutOverlap(a.A, rA, triangle.A);
        Matrix3x3Wide.TransformWithoutOverlap(a.B, rA, triangle.B);
        Matrix3x3Wide.TransformWithoutOverlap(a.C, rA, triangle.C);
        Vector3Wide centroid = new Vector3Wide();
        Vector3Wide.Add(triangle.A, triangle.B, centroid);
        Vector3Wide.Add(triangle.C, centroid, centroid);
        Vector3Wide.Scale(centroid, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1f / 3f), centroid);
        Vector3Wide.Subtract(triangle.A, centroid, triangle.A);
        Vector3Wide.Subtract(triangle.B, centroid, triangle.B);
        Vector3Wide.Subtract(triangle.C, centroid, triangle.C);
        Vector3Wide localTriangleCenter = new Vector3Wide();
        Vector3Wide.Subtract(centroid, localOffsetB, localTriangleCenter);

        FloatVector len = Vector3Wide.Length(localTriangleCenter);
        Vector3Wide initialNormal = new Vector3Wide();
        Vector3Wide.Scale(localTriangleCenter, BepuSimd.ONE_F.div(len.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), initialNormal);
        VectorMask<Float> useInitFallback = len.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
        initialNormal.X = initialNormal.X.blend(BepuSimd.ZERO_F, useInitFallback);
        initialNormal.Y = initialNormal.Y.blend(BepuSimd.ONE_F, useInitFallback);
        initialNormal.Z = initialNormal.Z.blend(BepuSimd.ZERO_F, useInitFallback);

        Vector3Wide triAB = new Vector3Wide(), triBC = new Vector3Wide(), triCA = new Vector3Wide();
        Vector3Wide.Subtract(triangle.B, triangle.A, triAB);
        Vector3Wide.Subtract(triangle.C, triangle.B, triBC);
        Vector3Wide.Subtract(triangle.A, triangle.C, triCA);
        Vector3Wide triA = new Vector3Wide(), triB = new Vector3Wide(), triC = new Vector3Wide();
        Vector3Wide.Add(triangle.A, localTriangleCenter, triA);
        Vector3Wide.Add(triangle.B, localTriangleCenter, triB);
        Vector3Wide.Add(triangle.C, localTriangleCenter, triC);

        Vector3Wide triNormal = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(triAB, triCA, triNormal);
        FloatVector triNormalLen = Vector3Wide.Length(triNormal);
        Vector3Wide.Scale(triNormal, BepuSimd.ONE_F.div(triNormalLen.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), triNormal);

        IntVector cylBelowPlane = BepuSimd.fromFloatMask(Vector3Wide.Dot(triNormal, localTriangleCenter).compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F));
        Vector3Wide edgePlaneAB = new Vector3Wide(), edgePlaneBC = new Vector3Wide(), edgePlaneCA = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(triAB, triNormal, edgePlaneAB);
        Vector3Wide.CrossWithoutOverlap(triBC, triNormal, edgePlaneBC);
        Vector3Wide.CrossWithoutOverlap(triCA, triNormal, edgePlaneCA);

        IntVector cylInsideEdgePlanes = BepuSimd.fromFloatMask(
                Vector3Wide.Dot(edgePlaneAB, triA).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F)
                        .and(Vector3Wide.Dot(edgePlaneBC, triB).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F))
                        .and(Vector3Wide.Dot(edgePlaneCA, triC).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F)));
        IntVector inactiveLanes = BundleIndexing.CreateTrailingMaskForCountInBundle(pairCount);
        IntVector nondegMask = Triangle.TriangleWide.ComputeNondegenerateTriangleMask(triAB, triCA, triNormalLen);
        inactiveLanes = inactiveLanes.or(nondegMask.not()).or(cylInsideEdgePlanes.and(cylBelowPlane));
        if (inactiveLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        PretransformedTriangleSupportFinder triSF = new PretransformedTriangleSupportFinder();
        Cylinder.CylinderSupportFinder cylSF = new Cylinder.CylinderSupportFinder();
        Vector3Wide negTriNormal = new Vector3Wide(), cylSupportNeg = new Vector3Wide(), negTriSupport = new Vector3Wide();
        Vector3Wide.Negate(triNormal, negTriNormal);
        cylSF.ComputeLocalSupport(b, negTriNormal, inactiveLanes, cylSupportNeg);
        Vector3Wide.Subtract(cylSupportNeg, localTriangleCenter, negTriSupport);
        FloatVector triFaceDepth = Vector3Wide.Dot(negTriSupport, negTriNormal);

        Vector3Wide cToA = new Vector3Wide(), cToB = new Vector3Wide(), cToC = new Vector3Wide();
        Vector3Wide.Subtract(triA, cylSupportNeg, cToA);
        Vector3Wide.Subtract(triB, cylSupportNeg, cToB);
        Vector3Wide.Subtract(triC, cylSupportNeg, cToC);
        IntVector triNormalMinimal = cylInsideEdgePlanes.and(cylBelowPlane.not())
                .and(BepuSimd.fromFloatMask(
                        Vector3Wide.Dot(edgePlaneAB, cToA).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F)
                                .and(Vector3Wide.Dot(edgePlaneBC, cToB).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F))
                                .and(Vector3Wide.Dot(edgePlaneCA, cToC).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F))));

        FloatVector depthThreshold = speculativeMargin.neg();
        IntVector skipRefine = triNormalMinimal.or(inactiveLanes);
        Vector3Wide localNormal, closestOnB;
        FloatVector depth;
        FloatVector epsilonScale = b.HalfLength.max(b.Radius);
        if (skipRefine.eq(BepuSimd.ZERO_I).anyTrue()) {
            DepthRefiner.DepthResult dr = new DepthRefiner.DepthResult();
            DepthRefiner.FindMinimumDepth(b, triangle, localTriangleCenter, rA, cylSF, triSF,
                    initialNormal, skipRefine, epsilonScale.mul(1e-5f), depthThreshold, 25, true, dr);
            VectorMask<Float> skipF = BepuSimd.toFloatMask(skipRefine);
            closestOnB = new Vector3Wide(
                    dr.WitnessOnA.X.blend(cylSupportNeg.X, skipF),
                    dr.WitnessOnA.Y.blend(cylSupportNeg.Y, skipF),
                    dr.WitnessOnA.Z.blend(cylSupportNeg.Z, skipF));
            localNormal = new Vector3Wide(
                    dr.RefinedNormal.X.blend(negTriNormal.X, skipF),
                    dr.RefinedNormal.Y.blend(negTriNormal.Y, skipF),
                    dr.RefinedNormal.Z.blend(negTriNormal.Z, skipF));
            depth = dr.Depth.blend(triFaceDepth, skipF);
        } else {
            localNormal = negTriNormal;
            closestOnB = cylSupportNeg;
            depth = triFaceDepth;
        }

        FloatVector faceNormalADotNormal = Vector3Wide.Dot(triNormal, localNormal);
        inactiveLanes = inactiveLanes
                .or(BepuSimd.fromFloatMask(faceNormalADotNormal.compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Triangle.TriangleWide.BackfaceNormalDotRejectionThreshold))))
                .or(BepuSimd.fromFloatMask(depth.lt(depthThreshold)));
        if (inactiveLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        IntVector useTriEdgeCase = BepuSimd.fromFloatMask(faceNormalADotNormal.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 0.2f))).and(inactiveLanes.not());
        FloatVector capCenterBY = b.HalfLength.blend(b.HalfLength.neg(), localNormal.Y.lt(BepuSimd.ZERO_F));
        IntVector useCap = BepuSimd.fromFloatMask(localNormal.Y.abs().compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 0.70710678118f))).and(inactiveLanes.not());

        Vector3Wide localOffsetB0 = new Vector3Wide(), localOffsetB1 = new Vector3Wide(), localOffsetB2 = new Vector3Wide(), localOffsetB3 = new Vector3Wide();

        if (useCap.lt(BepuSimd.ZERO_I).anyTrue()) {
            ManifoldCandidateHelper.ManifoldCandidate[] candidates = ManifoldCandidateHelper.createArray(10);
            IntVector candidateCount = BepuSimd.ZERO_I;
            FloatVector invLocalNY = BepuSimd.ONE_F.div(localNormal.Y.blend(BepuSimd.ONE_F, localNormal.Y.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f))));
            Vector2Wide pA = new Vector2Wide(), pB = new Vector2Wide(), pC = new Vector2Wide();
            CylinderPairTester.ProjectOntoCapB(capCenterBY, invLocalNY, localNormal, triA, pA);
            CylinderPairTester.ProjectOntoCapB(capCenterBY, invLocalNY, localNormal, triB, pB);
            CylinderPairTester.ProjectOntoCapB(capCenterBY, invLocalNY, localNormal, triC, pC);

            Vector2Wide pAB = new Vector2Wide(), pBC = new Vector2Wide(), pCA = new Vector2Wide();
            Vector2Wide.Subtract(pB, pA, pAB);
            Vector2Wide.Subtract(pC, pB, pBC);
            Vector2Wide.Subtract(pA, pC, pCA);

            Vector3Wide triTanX = new Vector3Wide(), triTanY = new Vector3Wide();
            FloatVector abLen = Vector3Wide.Length(triAB).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
            Vector3Wide.Scale(triAB, BepuSimd.ONE_F.div(abLen), triTanX);
            Vector3Wide.CrossWithoutOverlap(triTanX, triNormal, triTanY);

            Vector2Wide tanA = new Vector2Wide(Vector3Wide.Dot(triangle.A, triTanX), Vector3Wide.Dot(triangle.A, triTanY));
            Vector2Wide tanB = new Vector2Wide(Vector3Wide.Dot(triangle.B, triTanX), Vector3Wide.Dot(triangle.B, triTanY));
            Vector2Wide tanC = new Vector2Wide(Vector3Wide.Dot(triangle.C, triTanX), Vector3Wide.Dot(triangle.C, triTanY));
            Vector2Wide tanAB = new Vector2Wide(), tanBC = new Vector2Wide(), tanCA = new Vector2Wide();
            Vector2Wide.Subtract(tanB, tanA, tanAB);
            Vector2Wide.Subtract(tanC, tanB, tanBC);
            Vector2Wide.Subtract(tanA, tanC, tanCA);

            BoxCylinderTester.CircleIntersection ci = new BoxCylinderTester.CircleIntersection();
            BoxCylinderTester.IntersectLineCircle(pA, pAB, b.Radius, ci);
            candidateCount = BoxCylinderTester.AddCandidateForEdge(tanA, tanAB, ci.TMin.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.TMax.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.Intersected, BepuSimd.ZERO_I, useCap, pairCount, candidates, candidateCount);
            BoxCylinderTester.IntersectLineCircle(pB, pBC, b.Radius, ci);
            candidateCount = BoxCylinderTester.AddCandidateForEdge(tanB, tanBC, ci.TMin.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.TMax.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.Intersected, IntVector.broadcast(BepuSimd.INT_SPECIES, 1), useCap, pairCount, candidates, candidateCount);
            BoxCylinderTester.IntersectLineCircle(pC, pCA, b.Radius, ci);
            candidateCount = BoxCylinderTester.AddCandidateForEdge(tanC, tanCA, ci.TMin.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.TMax.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.Intersected, IntVector.broadcast(BepuSimd.INT_SPECIES, 2), useCap, pairCount, candidates, candidateCount);

            IntVector useCapTriFace = useCap.and(useTriEdgeCase.not());
            int maxCandidates = 6;
            if (useCapTriFace.lt(BepuSimd.ZERO_I).anyTrue()) {
                maxCandidates = 10;
                Vector2Wide[] ints = {new Vector2Wide(), new Vector2Wide(), new Vector2Wide(), new Vector2Wide()};
                BoxCylinderTester.GenerateInteriorPoints(b, localNormal, closestOnB, ints);
                FloatVector invDen = BepuSimd.NEG_ONE_F.div(faceNormalADotNormal.blend(BepuSimd.ONE_F, faceNormalADotNormal.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f))));
                FloatVector yOff = localTriangleCenter.Y.sub(capCenterBY);
                FloatVector tanLNX = Vector3Wide.Dot(localNormal, triTanX);
                FloatVector tanLNY = Vector3Wide.Dot(localNormal, triTanY);
                FloatVector yOnTX = yOff.mul(triTanX.Y), yOnTY = yOff.mul(triTanY.Y);
                for (int k = 0; k < 4; ++k) {
                    FloatVector xOff = localTriangleCenter.X.sub(ints[k].X);
                    FloatVector zOff = localTriangleCenter.Z.sub(ints[k].Y);
                    FloatVector tk = xOff.mul(localNormal.X).add(yOff.mul(localNormal.Y)).add(zOff.mul(localNormal.Z)).mul(invDen);
                    Vector2Wide pt = new Vector2Wide(
                            tanLNX.mul(tk).sub(xOff.mul(triTanX.X)).sub(yOnTX).sub(zOff.mul(triTanX.Z)),
                            tanLNY.mul(tk).sub(xOff.mul(triTanY.X)).sub(yOnTY).sub(zOff.mul(triTanY.Z)));
                    candidateCount = tryAddInteriorPoint(pt, IntVector.broadcast(BepuSimd.INT_SPECIES, 8 + k),
                            tanA, tanAB, tanB, tanBC, tanC, tanCA, useCapTriFace, candidates, candidateCount, pairCount);
                }
            }

            FloatVector capNY = BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, localNormal.Y.lt(BepuSimd.ZERO_F));
            Vector3Wide capNormal = new Vector3Wide(BepuSimd.ZERO_F, capNY, BepuSimd.ZERO_F);
            Vector3Wide triToCap = new Vector3Wide(localTriangleCenter.X.neg(), capCenterBY.sub(localTriangleCenter.Y), localTriangleCenter.Z.neg());
            ManifoldCandidateHelper.ReducedContacts red = new ManifoldCandidateHelper.ReducedContacts();
            ManifoldCandidateHelper.Reduce(candidates, candidateCount, maxCandidates, capNormal, capNY.neg().mul(invLocalNY),
                    triToCap, triTanX, triTanY, epsilonScale, depthThreshold, pairCount, red);
            manifold.Contact0Exists = red.Contact0Exists;
            manifold.Contact1Exists = red.Contact1Exists;
            manifold.Contact2Exists = red.Contact2Exists;
            manifold.Contact3Exists = red.Contact3Exists;

            localOffsetB0.X = triTanX.X.mul(red.Contact0.X).add(triTanY.X.mul(red.Contact0.Y)).add(localTriangleCenter.X);
            localOffsetB0.Y = triTanX.Y.mul(red.Contact0.X).add(triTanY.Y.mul(red.Contact0.Y)).add(localTriangleCenter.Y);
            localOffsetB0.Z = triTanX.Z.mul(red.Contact0.X).add(triTanY.Z.mul(red.Contact0.Y)).add(localTriangleCenter.Z);
            localOffsetB1.X = triTanX.X.mul(red.Contact1.X).add(triTanY.X.mul(red.Contact1.Y)).add(localTriangleCenter.X);
            localOffsetB1.Y = triTanX.Y.mul(red.Contact1.X).add(triTanY.Y.mul(red.Contact1.Y)).add(localTriangleCenter.Y);
            localOffsetB1.Z = triTanX.Z.mul(red.Contact1.X).add(triTanY.Z.mul(red.Contact1.Y)).add(localTriangleCenter.Z);
            localOffsetB2.X = triTanX.X.mul(red.Contact2.X).add(triTanY.X.mul(red.Contact2.Y)).add(localTriangleCenter.X);
            localOffsetB2.Y = triTanX.Y.mul(red.Contact2.X).add(triTanY.Y.mul(red.Contact2.Y)).add(localTriangleCenter.Y);
            localOffsetB2.Z = triTanX.Z.mul(red.Contact2.X).add(triTanY.Z.mul(red.Contact2.Y)).add(localTriangleCenter.Z);
            localOffsetB3.X = triTanX.X.mul(red.Contact3.X).add(triTanY.X.mul(red.Contact3.Y)).add(localTriangleCenter.X);
            localOffsetB3.Y = triTanX.Y.mul(red.Contact3.X).add(triTanY.Y.mul(red.Contact3.Y)).add(localTriangleCenter.Y);
            localOffsetB3.Z = triTanX.Z.mul(red.Contact3.X).add(triTanY.Z.mul(red.Contact3.Y)).add(localTriangleCenter.Z);
            manifold.FeatureId0 = red.Contact0.FeatureId;
            manifold.Depth0 = red.Contact0.Depth;
            manifold.FeatureId1 = red.Contact1.FeatureId;
            manifold.Depth1 = red.Contact1.Depth;
            manifold.FeatureId2 = red.Contact2.FeatureId;
            manifold.Depth2 = red.Contact2.Depth;
            manifold.FeatureId3 = red.Contact3.FeatureId;
            manifold.Depth3 = red.Contact3.Depth;
        }

        IntVector useSide = useCap.not().and(inactiveLanes.not());
        if (useSide.lt(BepuSimd.ZERO_I).anyTrue()) {
            IntVector useSideEdge = useSide.and(useTriEdgeCase);
            FloatVector depthTMin = BepuSimd.ZERO_F, depthTMax = BepuSimd.ZERO_F;
            FloatVector cylTMin = BepuSimd.ZERO_F, cylTMax = BepuSimd.ZERO_F;

            FloatVector abAlign = Vector3Wide.Dot(edgePlaneAB, localNormal);
            FloatVector bcAlign = Vector3Wide.Dot(edgePlaneBC, localNormal);
            FloatVector caAlign = Vector3Wide.Dot(edgePlaneCA, localNormal);
            FloatVector maxAlign = abAlign.max(bcAlign.max(caAlign));
            VectorMask<Float> abDom = maxAlign.eq(abAlign);
            VectorMask<Float> bcDom = maxAlign.eq(bcAlign);

            Vector3Wide domStart = new Vector3Wide(
                    triC.X.blend(triA.X, abDom).blend(triB.X, bcDom),
                    triC.Y.blend(triA.Y, abDom).blend(triB.Y, bcDom),
                    triC.Z.blend(triA.Z, abDom).blend(triB.Z, bcDom));
            Vector3Wide domOff = new Vector3Wide(
                    triCA.X.blend(triAB.X, abDom).blend(triBC.X, bcDom),
                    triCA.Y.blend(triAB.Y, abDom).blend(triBC.Y, bcDom),
                    triCA.Z.blend(triAB.Z, abDom).blend(triBC.Z, bcDom));

            FloatVector domDotHoriz = domOff.Z.mul(localNormal.X).sub(domOff.X.mul(localNormal.Z));
            FloatVector domDotHorizSq = domDotHoriz.mul(domDotHoriz);
            FloatVector domLenSq = Vector3Wide.LengthSquared(domOff).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
            FloatVector horizLenSq = localNormal.X.mul(localNormal.X).add(localNormal.Z.mul(localNormal.Z)).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
            FloatVector interpScale = domLenSq.mul(horizLenSq);
            float l2 = 0.01f * 0.01f, u2 = 0.02f * 0.02f;
            FloatVector interpMin = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, l2);
            FloatVector restrictWeight = domDotHorizSq.div(interpScale).sub(interpMin).mul(1f / (u2 - l2)).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F);
            FloatVector unrestrictWeight = BepuSimd.ONE_F.sub(restrictWeight);

            if (useSideEdge.lt(BepuSimd.ZERO_I).anyTrue()) {
                FloatVector ceX = domStart.X.sub(closestOnB.X), ceZ = domStart.Z.sub(closestOnB.Z);
                FloatVector num = ceX.mul(localNormal.Z).sub(ceZ.mul(localNormal.X));
                FloatVector safeDomDot = domDotHoriz.blend(BepuSimd.ONE_F, domDotHorizSq.lt(interpMin));
                FloatVector edgeT = num.div(safeDomDot);
                FloatVector invDomLenSq = BepuSimd.ONE_F.div(domLenSq);
                FloatVector tCenter = ceX.mul(domOff.X).add(domStart.Y.mul(domOff.Y)).add(ceZ.mul(domOff.Z)).neg().mul(invDomLenSq);
                FloatVector projExt = b.HalfLength.mul(domOff.Y.abs()).mul(invDomLenSq);
                FloatVector regContrib = restrictWeight.mul(edgeT.blend(tCenter, domDotHorizSq.lt(interpMin)));
                cylTMin = regContrib.add(unrestrictWeight.mul(tCenter.sub(projExt))).max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F);
                cylTMax = regContrib.add(unrestrictWeight.mul(tCenter.add(projExt))).max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F);

                FloatVector invDepthDen = BepuSimd.NEG_ONE_F.div(horizLenSq);
                FloatVector depthBase = ceX.mul(localNormal.X).add(ceZ.mul(localNormal.Z)).mul(invDepthDen);
                FloatVector tDepthScale = domOff.X.mul(localNormal.X).add(domOff.Z.mul(localNormal.Z)).mul(invDepthDen);
                depthTMin = depthBase.add(tDepthScale.mul(cylTMin));
                depthTMax = depthBase.add(tDepthScale.mul(cylTMax));

                VectorMask<Float> mSE = BepuSimd.toFloatMask(useSideEdge);
                localOffsetB0.X = localOffsetB0.X.blend(domStart.X.add(domOff.X.mul(cylTMin)), mSE);
                localOffsetB0.Y = localOffsetB0.Y.blend(domStart.Y.add(domOff.Y.mul(cylTMin)), mSE);
                localOffsetB0.Z = localOffsetB0.Z.blend(domStart.Z.add(domOff.Z.mul(cylTMin)), mSE);
                localOffsetB1.X = localOffsetB1.X.blend(domStart.X.add(domOff.X.mul(cylTMax)), mSE);
                localOffsetB1.Y = localOffsetB1.Y.blend(domStart.Y.add(domOff.Y.mul(cylTMax)), mSE);
                localOffsetB1.Z = localOffsetB1.Z.blend(domStart.Z.add(domOff.Z.mul(cylTMax)), mSE);
            }

            IntVector useSideTriFace = useSide.and(useTriEdgeCase.not());
            if (useSideTriFace.lt(BepuSimd.ZERO_I).anyTrue()) {
                FloatVector invDen = BepuSimd.ONE_F.div(faceNormalADotNormal.blend(BepuSimd.ONE_F, faceNormalADotNormal.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f))));
                FloatVector xzC = localTriangleCenter.X.sub(closestOnB.X).mul(triNormal.X).add(localTriangleCenter.Z.sub(closestOnB.Z).mul(triNormal.Z));
                FloatVector tMinToTri = xzC.add(localTriangleCenter.Y.add(b.HalfLength).mul(triNormal.Y)).mul(invDen);
                FloatVector tMaxToTri = xzC.add(localTriangleCenter.Y.sub(b.HalfLength).mul(triNormal.Y)).mul(invDen);
                Vector3Wide minOnTri = new Vector3Wide(
                        tMinToTri.mul(localNormal.X).add(closestOnB.X),
                        tMinToTri.mul(localNormal.Y).sub(b.HalfLength),
                        tMinToTri.mul(localNormal.Z).add(closestOnB.Z));
                Vector3Wide maxOnTri = new Vector3Wide(
                        tMaxToTri.mul(localNormal.X).add(closestOnB.X),
                        tMaxToTri.mul(localNormal.Y).add(b.HalfLength),
                        tMaxToTri.mul(localNormal.Z).add(closestOnB.Z));
                Vector3Wide minToMax = new Vector3Wide();
                Vector3Wide.Subtract(maxOnTri, minOnTri, minToMax);

                FloatVector numAB = triA.X.sub(minOnTri.X).mul(edgePlaneAB.X).add(triA.Y.sub(minOnTri.Y).mul(edgePlaneAB.Y)).add(triA.Z.sub(minOnTri.Z).mul(edgePlaneAB.Z));
                FloatVector numBC = triB.X.sub(minOnTri.X).mul(edgePlaneBC.X).add(triB.Y.sub(minOnTri.Y).mul(edgePlaneBC.Y)).add(triB.Z.sub(minOnTri.Z).mul(edgePlaneBC.Z));
                FloatVector numCA = triC.X.sub(minOnTri.X).mul(edgePlaneCA.X).add(triC.Y.sub(minOnTri.Y).mul(edgePlaneCA.Y)).add(triC.Z.sub(minOnTri.Z).mul(edgePlaneCA.Z));
                FloatVector denAB = Vector3Wide.Dot(minToMax, edgePlaneAB);
                FloatVector denBC = Vector3Wide.Dot(minToMax, edgePlaneBC);
                FloatVector denCA = Vector3Wide.Dot(minToMax, edgePlaneCA);

                FloatVector thr = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f);
                VectorMask<Float> exAB = denAB.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F), exBC = denBC.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F), exCA = denCA.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F);
                denAB = denAB.blend(thr.blend(thr.neg(), exAB), denAB.abs().lt(thr));
                denBC = denBC.blend(thr.blend(thr.neg(), exBC), denBC.abs().lt(thr));
                denCA = denCA.blend(thr.blend(thr.neg(), exCA), denCA.abs().lt(thr));
                FloatVector eTAB = numAB.div(denAB), eTBC = numBC.div(denBC), eTCA = numCA.div(denCA);

                FloatVector minV = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
                FloatVector maxV = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE);
                FloatVector entryAB = eTAB.blend(minV, exAB), entryBC = eTBC.blend(minV, exBC), entryCA = eTCA.blend(minV, exCA);
                FloatVector exitAB = maxV.blend(eTAB, exAB), exitBC = maxV.blend(eTBC, exBC), exitCA = maxV.blend(eTCA, exCA);

                VectorMask<Float> caDom = abDom.or(bcDom).not();
                entryAB = entryAB.blend(entryAB.mul(restrictWeight), abDom);
                entryBC = entryBC.blend(entryBC.mul(restrictWeight), bcDom);
                entryCA = entryCA.blend(entryCA.mul(restrictWeight), caDom);
                exitAB = exitAB.blend(exitAB.mul(restrictWeight).add(unrestrictWeight), abDom);
                exitBC = exitBC.blend(exitBC.mul(restrictWeight).add(unrestrictWeight), bcDom);
                exitCA = exitCA.blend(exitCA.mul(restrictWeight).add(unrestrictWeight), caDom);

                FloatVector stMin = entryAB.max(entryBC.max(entryCA));
                FloatVector stMax = exitAB.min(exitBC.min(exitCA));

                VectorMask<Float> mSTF = BepuSimd.toFloatMask(useSideTriFace);
                VectorMask<Float> useVtxFallback = stMax.lt(stMin).and(mSTF);
                VectorMask<Float> abBnd = eTAB.eq(stMin).or(eTAB.eq(stMax));
                VectorMask<Float> bcBnd = eTBC.eq(stMin).or(eTBC.eq(stMax));
                VectorMask<Float> caBnd = eTCA.eq(stMin).or(eTCA.eq(stMax));
                VectorMask<Float> useA = caBnd.and(abBnd);
                VectorMask<Float> useB = abBnd.and(bcBnd);
                Vector3Wide vtxFallback = new Vector3Wide(
                        triC.X.blend(triA.X, useA).blend(triB.X, useB),
                        triC.Y.blend(triA.Y, useA).blend(triB.Y, useB),
                        triC.Z.blend(triA.Z, useA).blend(triB.Z, useB));

                cylTMin = cylTMin.blend(stMin.min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F), mSTF);
                cylTMax = cylTMax.blend(stMax.min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F), mSTF);
                localOffsetB0.X = localOffsetB0.X.blend(minOnTri.X.add(minToMax.X.mul(cylTMin)), mSTF).blend(vtxFallback.X, useVtxFallback);
                localOffsetB0.Y = localOffsetB0.Y.blend(minOnTri.Y.add(minToMax.Y.mul(cylTMin)), mSTF).blend(vtxFallback.Y, useVtxFallback);
                localOffsetB0.Z = localOffsetB0.Z.blend(minOnTri.Z.add(minToMax.Z.mul(cylTMin)), mSTF).blend(vtxFallback.Z, useVtxFallback);
                localOffsetB1.X = localOffsetB1.X.blend(minOnTri.X.add(minToMax.X.mul(cylTMax)), mSTF);
                localOffsetB1.Y = localOffsetB1.Y.blend(minOnTri.Y.add(minToMax.Y.mul(cylTMax)), mSTF);
                localOffsetB1.Z = localOffsetB1.Z.blend(minOnTri.Z.add(minToMax.Z.mul(cylTMax)), mSTF);

                FloatVector invDD = BepuSimd.ONE_F.div(horizLenSq);
                depthTMin = depthTMin.blend(localNormal.X.mul(closestOnB.X.sub(localOffsetB0.X)).add(localNormal.Z.mul(closestOnB.Z.sub(localOffsetB0.Z))).mul(invDD), mSTF);
                depthTMax = depthTMax.blend(localNormal.X.mul(closestOnB.X.sub(localOffsetB1.X)).add(localNormal.Z.mul(closestOnB.Z.sub(localOffsetB1.Z))).mul(invDD), mSTF);
            }

            VectorMask<Float> mSideF = BepuSimd.toFloatMask(useSide);
            VectorMask<Integer> mSideI = BepuSimd.toIntMask(useSide);
            manifold.FeatureId0 = manifold.FeatureId0.blend(BepuSimd.ZERO_I, mSideI);
            manifold.FeatureId1 = manifold.FeatureId1.blend(IntVector.broadcast(BepuSimd.INT_SPECIES, 1), mSideI);
            manifold.Depth0 = manifold.Depth0.blend(depthTMin, mSideF);
            manifold.Depth1 = manifold.Depth1.blend(depthTMax, mSideF);
            manifold.Contact0Exists = manifold.Contact0Exists.blend(BepuSimd.fromFloatMask(depthTMin.compare(jdk.incubator.vector.VectorOperators.GT, depthThreshold)), mSideI);
            manifold.Contact1Exists = manifold.Contact1Exists.blend(BepuSimd.fromFloatMask(depthTMax.compare(jdk.incubator.vector.VectorOperators.GT, depthThreshold).and(cylTMax.compare(jdk.incubator.vector.VectorOperators.GT, cylTMin))), mSideI);
            manifold.Contact2Exists = manifold.Contact2Exists.blend(BepuSimd.ZERO_I, mSideI);
            manifold.Contact3Exists = manifold.Contact3Exists.blend(BepuSimd.ZERO_I, mSideI);
        }

        Matrix3x3Wide.TransformWithoutOverlap(localNormal, worldRB, manifold.Normal);
        Vector3Wide a0 = new Vector3Wide(), a1 = new Vector3Wide(), a2 = new Vector3Wide(), a3 = new Vector3Wide();
        Vector3Wide.Add(localOffsetB0, localOffsetB, a0);
        Matrix3x3Wide.TransformWithoutOverlap(a0, worldRB, manifold.OffsetA0);
        Vector3Wide.Add(localOffsetB1, localOffsetB, a1);
        Matrix3x3Wide.TransformWithoutOverlap(a1, worldRB, manifold.OffsetA1);
        Vector3Wide.Add(localOffsetB2, localOffsetB, a2);
        Matrix3x3Wide.TransformWithoutOverlap(a2, worldRB, manifold.OffsetA2);
        Vector3Wide.Add(localOffsetB3, localOffsetB, a3);
        Matrix3x3Wide.TransformWithoutOverlap(a3, worldRB, manifold.OffsetA3);

        IntVector faceFlag = BepuSimd.ZERO_I.blend(
                IntVector.broadcast(BepuSimd.INT_SPECIES, MeshReduction.FaceCollisionFlag),
                BepuSimd.toIntMask(BepuSimd.fromFloatMask(faceNormalADotNormal.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -MeshReduction.MinimumDotForFaceCollision)))));
        manifold.FeatureId0 = manifold.FeatureId0.add(faceFlag);
        return manifold;
    }

    /**
     * Support finder for a triangle whose vertices have already been pretransformed into the working space.
     */
    public static final class PretransformedTriangleSupportFinder implements ISupportFinder<Triangle, Triangle.TriangleWide> {
        @Override
        public boolean HasMargin() {
            return false;
        }

        @Override
        public FloatVector GetMargin(Triangle.TriangleWide shape) {
            return BepuSimd.ZERO_F;
        }

        @Override
        public void ComputeLocalSupport(Triangle.TriangleWide shape, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide supportOut) {
            ComputeSupport(shape, null, direction, terminatedLanes, supportOut);
        }

        @Override
        public void ComputeSupport(Triangle.TriangleWide shape, Matrix3x3Wide orientation, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide supportOut) {
            FloatVector a = Vector3Wide.Dot(shape.A, direction);
            FloatVector b = Vector3Wide.Dot(shape.B, direction);
            FloatVector c = Vector3Wide.Dot(shape.C, direction);
            FloatVector max = a.max(b.max(c));
            VectorMask<Float> useA = max.eq(a);
            VectorMask<Float> useC = max.eq(c);
            supportOut.X = shape.B.X.blend(shape.A.X, useA).blend(shape.C.X, useC);
            supportOut.Y = shape.B.Y.blend(shape.A.Y, useA).blend(shape.C.Y, useC);
            supportOut.Z = shape.B.Z.blend(shape.A.Z, useA).blend(shape.C.Z, useC);
        }
    }
}
