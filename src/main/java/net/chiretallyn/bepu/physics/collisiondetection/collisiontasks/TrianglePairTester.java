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
import net.chiretallyn.bepu.physics.collidables.Triangle;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.MeshReduction;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Triangle vs Triangle.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/TrianglePairTester.cs}</p>
 */
public final class TrianglePairTester implements ConvexCollisionTask.IPairTester<Triangle.TriangleWide, Triangle.TriangleWide, ConvexContactManifoldWide.Convex4ContactManifoldWide> {
    private static FloatVector getDepthForNormal(
            Vector3Wide aA, Vector3Wide bA, Vector3Wide cA,
            Vector3Wide aB, Vector3Wide bB, Vector3Wide cB, Vector3Wide normal) {
        FloatVector dAA = Vector3Wide.Dot(normal, aA), dBA = Vector3Wide.Dot(normal, bA), dCA = Vector3Wide.Dot(normal, cA);
        FloatVector minA = dAA.min(dBA.min(dCA)), maxA = dAA.max(dBA.max(dCA));
        FloatVector dAB = Vector3Wide.Dot(normal, aB), dBB = Vector3Wide.Dot(normal, bB), dCB = Vector3Wide.Dot(normal, cB);
        FloatVector minB = dAB.min(dBB.min(dCB)), maxB = dAB.max(dBB.max(dCB));
        return maxA.sub(minB).min(maxB.sub(minA));
    }

    private static void testEdgeEdge(
            Vector3Wide edgeDirA, Vector3Wide edgeDirB,
            Vector3Wide aA, Vector3Wide bA, Vector3Wide cA,
            Vector3Wide aB, Vector3Wide bB, Vector3Wide cB, AxisDepth out) {
        Vector3Wide.CrossWithoutOverlap(edgeDirA, edgeDirB, out.Normal);
        FloatVector len = Vector3Wide.Length(out.Normal);
        Vector3Wide.Scale(out.Normal, BepuSimd.ONE_F.div(len.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), out.Normal);
        FloatVector d = getDepthForNormal(aA, bA, cA, aB, bB, cB, out.Normal);
        out.Depth = d.blend(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE),
                len.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f)));
    }

    private static void select(AxisDepth best, FloatVector candDepth, Vector3Wide candNormal) {
        VectorMask<Float> use = candDepth.lt(best.Depth);
        best.Depth = best.Depth.min(candDepth);
        best.Normal.X = best.Normal.X.blend(candNormal.X, use);
        best.Normal.Y = best.Normal.Y.blend(candNormal.Y, use);
        best.Normal.Z = best.Normal.Z.blend(candNormal.Z, use);
    }

    private static IntVector tryAddTriangleAVertex(
            Vector3Wide vertex, Vector2Wide flatVertex, IntVector vertexId,
            Vector3Wide tangentBX, Vector3Wide tangentBY, Vector3Wide triCenterB,
            Vector3Wide contactNormal, Vector3Wide faceNormalB,
            Vector2Wide edgeAB, Vector2Wide edgeBC, Vector2Wide edgeCA,
            Vector2Wide bA, Vector2Wide bB,
            IntVector allowContacts, FloatVector invContactDotFaceB, FloatVector minimumDepth,
            ManifoldCandidateHelper.ManifoldCandidate[] candidates, IntVector candidateCount, int pairCount) {
        FloatVector bAToVX = flatVertex.X.sub(bA.X), bAToVY = flatVertex.Y.sub(bA.Y);
        FloatVector bBToVX = flatVertex.X.sub(bB.X), bBToVY = flatVertex.Y.sub(bB.Y);
        FloatVector abDot = bAToVY.mul(edgeAB.X).sub(bAToVX.mul(edgeAB.Y));
        FloatVector bcDot = bBToVY.mul(edgeBC.X).sub(bBToVX.mul(edgeBC.Y));
        FloatVector caDot = bAToVY.mul(edgeCA.X).sub(bAToVX.mul(edgeCA.Y));
        IntVector contained = BepuSimd.fromFloatMask(abDot.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F).and(bcDot.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F)).and(caDot.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F)));

        Vector3Wide offset = new Vector3Wide(), unproj = new Vector3Wide(), offsetOnB = new Vector3Wide();
        Vector3Wide.Subtract(triCenterB, vertex, offset);
        FloatVector dist = Vector3Wide.Dot(offset, faceNormalB);
        ManifoldCandidateHelper.ManifoldCandidate cand = new ManifoldCandidateHelper.ManifoldCandidate();
        cand.Depth = dist.mul(invContactDotFaceB);
        Vector3Wide.Scale(contactNormal, cand.Depth, unproj);
        Vector3Wide.Add(unproj, vertex, unproj);
        Vector3Wide.Subtract(unproj, triCenterB, offsetOnB);
        cand.X = Vector3Wide.Dot(offsetOnB, tangentBX);
        cand.Y = Vector3Wide.Dot(offsetOnB, tangentBY);
        cand.FeatureId = vertexId;
        IntVector exists = BepuSimd.fromFloatMask(cand.Depth.compare(jdk.incubator.vector.VectorOperators.GE, minimumDepth)).and(allowContacts).and(contained);
        return ManifoldCandidateHelper.AddCandidateWithDepth(candidates, candidateCount, cand, exists, pairCount);
    }

    private static void clipEdge(
            Vector2Wide startB, Vector2Wide offB, Vector2Wide startA, Vector2Wide offA,
            FloatVector invLenSqA, FloatVector startADotN, FloatVector offADotN, ClipRes out) {
        FloatVector planeDot = startA.X.sub(startB.X).mul(offA.Y).sub(startA.Y.sub(startB.Y).mul(offA.X));
        FloatVector vel = offB.X.mul(offA.Y).sub(offB.Y.mul(offA.X));
        FloatVector thr = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-20f);
        FloatVector denom = vel.blend(thr.blend(thr.neg(), vel.lt(BepuSimd.ZERO_F)), vel.abs().lt(thr));
        out.TB = planeDot.div(denom);
        FloatVector ix = out.TB.mul(offB.X).add(startB.X);
        FloatVector iy = out.TB.mul(offB.Y).add(startB.Y);
        FloatVector tA = ix.sub(startA.X).mul(offA.X).add(iy.sub(startA.Y).mul(offA.Y)).mul(invLenSqA);
        out.Intersected = BepuSimd.fromFloatMask(tA.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F).and(tA.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ONE_F)));
        out.DepthA = startADotN.add(offADotN.mul(tA));
    }

    private static IntVector clipBEdgeAgainstABounds(
            Vector2Wide aA, Vector2Wide aB, Vector2Wide aC,
            Vector2Wide offAB, Vector2Wide offBC, Vector2Wide offCA,
            FloatVector invAB, FloatVector invBC, FloatVector invCA,
            FloatVector aDotN, FloatVector bDotN, FloatVector cDotN,
            FloatVector abDotN, FloatVector bcDotN, FloatVector caDotN,
            Vector2Wide flatStartB, Vector2Wide flatOffB, Vector3Wide startB, Vector3Wide offB,
            IntVector entryId, IntVector exitIdOff,
            Vector3Wide triCenterB, Vector3Wide tanBX, Vector3Wide tanBY,
            Vector3Wide localNormal, FloatVector minDepth, IntVector allowContacts,
            ManifoldCandidateHelper.ManifoldCandidate[] candidates, IntVector candidateCount, int pairCount) {
        ClipRes rAB = new ClipRes(), rBC = new ClipRes(), rCA = new ClipRes();
        clipEdge(flatStartB, flatOffB, aA, offAB, invAB, aDotN, abDotN, rAB);
        clipEdge(flatStartB, flatOffB, aB, offBC, invBC, bDotN, bcDotN, rBC);
        clipEdge(flatStartB, flatOffB, aC, offCA, invCA, cDotN, caDotN, rCA);

        FloatVector minVal = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
        FloatVector maxVal = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE);
        VectorMask<Float> mAB = BepuSimd.toFloatMask(rAB.Intersected);
        VectorMask<Float> mBC = BepuSimd.toFloatMask(rBC.Intersected);
        VectorMask<Float> mCA = BepuSimd.toFloatMask(rCA.Intersected);

        FloatVector entryAB = maxVal.blend(rAB.TB, mAB), entryBC = maxVal.blend(rBC.TB, mBC), entryCA = maxVal.blend(rCA.TB, mCA);
        FloatVector exitAB = minVal.blend(rAB.TB, mAB), exitBC = minVal.blend(rBC.TB, mBC), exitCA = minVal.blend(rCA.TB, mCA);
        FloatVector entry = entryAB.min(entryBC.min(entryCA));
        FloatVector exit = exitAB.max(exitBC.max(exitCA));

        FloatVector depthAEntry = rCA.DepthA.blend(rBC.DepthA, entry.eq(rBC.TB)).blend(rAB.DepthA, entry.eq(rAB.TB));
        FloatVector depthAExit = rCA.DepthA.blend(rBC.DepthA, exit.eq(rBC.TB)).blend(rAB.DepthA, exit.eq(rAB.TB));

        allowContacts = allowContacts.and(BepuSimd.fromFloatMask(entry.eq(maxVal).or(exit.eq(minVal)).not()));
        entry = entry.max(BepuSimd.ZERO_F);
        exit = exit.min(BepuSimd.ONE_F);

        FloatVector startBDotN = Vector3Wide.Dot(startB, localNormal);
        FloatVector offBDotN = Vector3Wide.Dot(offB, localNormal);
        FloatVector depthBEntry = startBDotN.add(entry.mul(offBDotN));
        FloatVector depthBExit = startBDotN.add(exit.mul(offBDotN));

        Vector3Wide offset = new Vector3Wide();
        Vector3Wide.Subtract(startB, triCenterB, offset);
        FloatVector offX = Vector3Wide.Dot(offset, tanBX);
        FloatVector offY = Vector3Wide.Dot(offset, tanBY);
        FloatVector dirX = Vector3Wide.Dot(tanBX, offB);
        FloatVector dirY = Vector3Wide.Dot(tanBY, offB);

        IntVector six = IntVector.broadcast(BepuSimd.INT_SPECIES, 6);
        ManifoldCandidateHelper.ManifoldCandidate cand = new ManifoldCandidateHelper.ManifoldCandidate();
        cand.Depth = depthBEntry.sub(depthAEntry);
        IntVector exists = allowContacts
                .and(BepuSimd.fromFloatMask(cand.Depth.compare(jdk.incubator.vector.VectorOperators.GE, minDepth)))
                .and(BepuSimd.fromIntMask(candidateCount.lt(six)))
                .and(BepuSimd.fromFloatMask(exit.sub(entry).compare(jdk.incubator.vector.VectorOperators.GE, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-5f))
                        .and(entry.lt(BepuSimd.ONE_F)).and(entry.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F))));
        cand.X = entry.mul(dirX).add(offX);
        cand.Y = entry.mul(dirY).add(offY);
        cand.FeatureId = entryId;
        candidateCount = ManifoldCandidateHelper.AddCandidateWithDepth(candidates, candidateCount, cand, exists, pairCount);

        cand.Depth = depthBExit.sub(depthAExit);
        exists = allowContacts
                .and(BepuSimd.fromFloatMask(cand.Depth.compare(jdk.incubator.vector.VectorOperators.GE, minDepth)))
                .and(BepuSimd.fromIntMask(candidateCount.lt(six)))
                .and(BepuSimd.fromFloatMask(exit.compare(jdk.incubator.vector.VectorOperators.GE, entry).and(exit.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ONE_F)).and(exit.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F))));
        cand.X = exit.mul(dirX).add(offX);
        cand.Y = exit.mul(dirY).add(offY);
        cand.FeatureId = entryId.add(exitIdOff);
        return ManifoldCandidateHelper.AddCandidateWithDepth(candidates, candidateCount, cand, exists, pairCount);
    }

    private static void transformContactToManifold(
            ManifoldCandidateHelper.ManifoldCandidate raw, Vector3Wide faceCenterB,
            Vector3Wide tanBX, Vector3Wide tanBY, Vector3Wide outOffsetA) {
        Vector3Wide y = new Vector3Wide();
        Vector3Wide.Scale(tanBX, raw.X, outOffsetA);
        Vector3Wide.Scale(tanBY, raw.Y, y);
        Vector3Wide.Add(outOffsetA, y, outOffsetA);
        Vector3Wide.Add(outOffsetA, faceCenterB, outOffsetA);
    }

    @Override
    public int BatchSize() {
        return 32;
    }

    @Override
    public ConvexContactManifoldWide.Convex4ContactManifoldWide Test(
            Triangle.TriangleWide a, Triangle.TriangleWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex4ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex4ContactManifoldWide();
        Matrix3x3Wide worldRA = new Matrix3x3Wide(), worldRB = new Matrix3x3Wide(), rB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, worldRA);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, worldRB);
        Matrix3x3Wide.MultiplyByTransposeWithoutOverlap(worldRB, worldRA, rB);
        Vector3Wide localOffsetB = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, worldRA, localOffsetB);

        Vector3Wide bA = new Vector3Wide(), bB = new Vector3Wide(), bC = new Vector3Wide();
        Matrix3x3Wide.TransformWithoutOverlap(b.A, rB, bA);
        Vector3Wide.Add(bA, localOffsetB, bA);
        Matrix3x3Wide.TransformWithoutOverlap(b.B, rB, bB);
        Vector3Wide.Add(bB, localOffsetB, bB);
        Matrix3x3Wide.TransformWithoutOverlap(b.C, rB, bC);
        Vector3Wide.Add(bC, localOffsetB, bC);

        FloatVector third = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1f / 3f);
        Vector3Wide triCenterB = new Vector3Wide(), triCenterA = new Vector3Wide();
        Vector3Wide.Add(bA, bB, triCenterB);
        Vector3Wide.Add(triCenterB, bC, triCenterB);
        Vector3Wide.Scale(triCenterB, third, triCenterB);
        Vector3Wide.Add(a.A, a.B, triCenterA);
        Vector3Wide.Add(triCenterA, a.C, triCenterA);
        Vector3Wide.Scale(triCenterA, third, triCenterA);

        Vector3Wide abB = new Vector3Wide(), bcB = new Vector3Wide(), caB = new Vector3Wide();
        Vector3Wide.Subtract(bB, bA, abB);
        Vector3Wide.Subtract(bC, bB, bcB);
        Vector3Wide.Subtract(bA, bC, caB);
        Vector3Wide abA = new Vector3Wide(), bcA = new Vector3Wide(), caA = new Vector3Wide();
        Vector3Wide.Subtract(a.B, a.A, abA);
        Vector3Wide.Subtract(a.C, a.B, bcA);
        Vector3Wide.Subtract(a.A, a.C, caA);

        AxisDepth best = new AxisDepth();
        AxisDepth cand = new AxisDepth();
        testEdgeEdge(abA, abB, a.A, a.B, a.C, bA, bB, bC, best);
        testEdgeEdge(abA, bcB, a.A, a.B, a.C, bA, bB, bC, cand);
        select(best, cand.Depth, cand.Normal);
        testEdgeEdge(abA, caB, a.A, a.B, a.C, bA, bB, bC, cand);
        select(best, cand.Depth, cand.Normal);
        testEdgeEdge(bcA, abB, a.A, a.B, a.C, bA, bB, bC, cand);
        select(best, cand.Depth, cand.Normal);
        testEdgeEdge(bcA, bcB, a.A, a.B, a.C, bA, bB, bC, cand);
        select(best, cand.Depth, cand.Normal);
        testEdgeEdge(bcA, caB, a.A, a.B, a.C, bA, bB, bC, cand);
        select(best, cand.Depth, cand.Normal);
        testEdgeEdge(caA, abB, a.A, a.B, a.C, bA, bB, bC, cand);
        select(best, cand.Depth, cand.Normal);
        testEdgeEdge(caA, bcB, a.A, a.B, a.C, bA, bB, bC, cand);
        select(best, cand.Depth, cand.Normal);
        testEdgeEdge(caA, caB, a.A, a.B, a.C, bA, bB, bC, cand);
        select(best, cand.Depth, cand.Normal);

        Vector3Wide faceNormalA = new Vector3Wide(), faceNormalB = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(abA, caA, faceNormalA);
        FloatVector faceNormalALen = Vector3Wide.Length(faceNormalA);
        Vector3Wide.Scale(faceNormalA, BepuSimd.ONE_F.div(faceNormalALen.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), faceNormalA);
        select(best, getDepthForNormal(a.A, a.B, a.C, bA, bB, bC, faceNormalA), faceNormalA);

        Vector3Wide.CrossWithoutOverlap(abB, caB, faceNormalB);
        FloatVector faceNormalBLen = Vector3Wide.Length(faceNormalB);
        Vector3Wide.Scale(faceNormalB, BepuSimd.ONE_F.div(faceNormalBLen.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), faceNormalB);
        select(best, getDepthForNormal(a.A, a.B, a.C, bA, bB, bC, faceNormalB), faceNormalB);

        Vector3Wide localNormal = best.Normal;
        Vector3Wide centerAToB = new Vector3Wide();
        Vector3Wide.Subtract(triCenterB, triCenterA, centerAToB);
        VectorMask<Float> shouldFlip = Vector3Wide.Dot(localNormal, centerAToB).compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F);
        localNormal.X = localNormal.X.blend(localNormal.X.neg(), shouldFlip);
        localNormal.Y = localNormal.Y.blend(localNormal.Y.neg(), shouldFlip);
        localNormal.Z = localNormal.Z.blend(localNormal.Z.neg(), shouldFlip);

        FloatVector minDepth = speculativeMargin.neg();
        FloatVector nDotFaceA = Vector3Wide.Dot(localNormal, faceNormalA);
        FloatVector nDotFaceB = Vector3Wide.Dot(localNormal, faceNormalB);
        FloatVector abALenSq = Vector3Wide.LengthSquared(abA), caALenSq = Vector3Wide.LengthSquared(caA);
        FloatVector abBLenSq = Vector3Wide.LengthSquared(abB), caBLenSq = Vector3Wide.LengthSquared(caB);
        FloatVector epsScaleA = abALenSq.max(caALenSq).sqrt();
        FloatVector epsScaleB = abBLenSq.max(caBLenSq).sqrt();
        IntVector nondegA = Triangle.TriangleWide.ComputeNondegenerateTriangleMask(abA, caA, faceNormalALen);
        IntVector nondegB = Triangle.TriangleWide.ComputeNondegenerateTriangleMask(abB, caB, faceNormalBLen);
        IntVector allowContacts = nondegA.and(nondegB)
                .and(BundleIndexing.CreateMaskForCountInBundle(pairCount))
                .and(BepuSimd.fromFloatMask(best.Depth.compare(jdk.incubator.vector.VectorOperators.GE, minDepth)))
                .and(BepuSimd.fromFloatMask(nDotFaceA.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Triangle.TriangleWide.BackfaceNormalDotRejectionThreshold))))
                .and(BepuSimd.fromFloatMask(nDotFaceB.compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Triangle.TriangleWide.BackfaceNormalDotRejectionThreshold))));
        if (allowContacts.eq(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        Vector3Wide flattenX = new Vector3Wide(), flattenY = new Vector3Wide();
        Helpers.BuildOrthonormalBasis(localNormal, flattenX, flattenY);
        Vector2Wide fAA = new Vector2Wide(Vector3Wide.Dot(a.A, flattenX), Vector3Wide.Dot(a.A, flattenY));
        Vector2Wide fBA = new Vector2Wide(Vector3Wide.Dot(a.B, flattenX), Vector3Wide.Dot(a.B, flattenY));
        Vector2Wide fCA = new Vector2Wide(Vector3Wide.Dot(a.C, flattenX), Vector3Wide.Dot(a.C, flattenY));
        Vector2Wide fAB = new Vector2Wide(Vector3Wide.Dot(bA, flattenX), Vector3Wide.Dot(bA, flattenY));
        Vector2Wide fBB = new Vector2Wide(Vector3Wide.Dot(bB, flattenX), Vector3Wide.Dot(bB, flattenY));
        Vector2Wide fCB = new Vector2Wide(Vector3Wide.Dot(bC, flattenX), Vector3Wide.Dot(bC, flattenY));

        Vector2Wide flatABOnA = new Vector2Wide(), flatBCOnA = new Vector2Wide(), flatCAOnA = new Vector2Wide();
        Vector2Wide flatABOnB = new Vector2Wide(), flatBCOnB = new Vector2Wide(), flatCAOnB = new Vector2Wide();
        Vector2Wide.Subtract(fBA, fAA, flatABOnA);
        Vector2Wide.Subtract(fCA, fBA, flatBCOnA);
        Vector2Wide.Subtract(fAA, fCA, flatCAOnA);
        Vector2Wide.Subtract(fBB, fAB, flatABOnB);
        Vector2Wide.Subtract(fCB, fBB, flatBCOnB);
        Vector2Wide.Subtract(fAB, fCB, flatCAOnB);

        IntVector useFaceCaseForB = allowContacts.and(BepuSimd.fromFloatMask(nDotFaceB.abs().compare(jdk.incubator.vector.VectorOperators.GE, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 0.2f))));
        Vector3Wide tanBX = new Vector3Wide(), tanBY = new Vector3Wide();
        Vector3Wide.Scale(abB, BepuSimd.ONE_F.div(abBLenSq.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)).sqrt()), tanBX);
        Vector3Wide.CrossWithoutOverlap(tanBX, faceNormalB, tanBY);

        ManifoldCandidateHelper.ManifoldCandidate[] candidates = ManifoldCandidateHelper.createArray(6);
        IntVector candidateCount = BepuSimd.ZERO_I;

        if (useFaceCaseForB.lt(BepuSimd.ZERO_I).anyTrue()) {
            FloatVector invNDotFaceB = BepuSimd.ONE_F.div(nDotFaceB.blend(BepuSimd.ONE_F, nDotFaceB.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f))));
            candidateCount = tryAddTriangleAVertex(a.A, fAA, BepuSimd.ZERO_I, tanBX, tanBY, triCenterB, localNormal, faceNormalB, flatABOnB, flatBCOnB, flatCAOnB, fAB, fBB, useFaceCaseForB, invNDotFaceB, minDepth, candidates, candidateCount, pairCount);
            candidateCount = tryAddTriangleAVertex(a.B, fBA, IntVector.broadcast(BepuSimd.INT_SPECIES, 1), tanBX, tanBY, triCenterB, localNormal, faceNormalB, flatABOnB, flatBCOnB, flatCAOnB, fAB, fBB, useFaceCaseForB, invNDotFaceB, minDepth, candidates, candidateCount, pairCount);
            candidateCount = tryAddTriangleAVertex(a.C, fCA, IntVector.broadcast(BepuSimd.INT_SPECIES, 2), tanBX, tanBY, triCenterB, localNormal, faceNormalB, flatABOnB, flatBCOnB, flatCAOnB, fAB, fBB, useFaceCaseForB, invNDotFaceB, minDepth, candidates, candidateCount, pairCount);
        }

        IntVector three = IntVector.broadcast(BepuSimd.INT_SPECIES, 3);
        IntVector stillClip = allowContacts.and(BepuSimd.fromIntMask(candidateCount.lt(three)));
        if (stillClip.lt(BepuSimd.ZERO_I).anyTrue()) {
            FloatVector eps30 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f);
            FloatVector invFlatAB = BepuSimd.ONE_F.div(Vector2Wide.LengthSquared(flatABOnA).max(eps30));
            FloatVector invFlatBC = BepuSimd.ONE_F.div(Vector2Wide.LengthSquared(flatBCOnA).max(eps30));
            FloatVector invFlatCA = BepuSimd.ONE_F.div(Vector2Wide.LengthSquared(flatCAOnA).max(eps30));
            FloatVector aDotN = Vector3Wide.Dot(localNormal, a.A);
            FloatVector bDotN = Vector3Wide.Dot(localNormal, a.B);
            FloatVector cDotN = Vector3Wide.Dot(localNormal, a.C);
            FloatVector abDotN = Vector3Wide.Dot(localNormal, abA);
            FloatVector bcDotN = Vector3Wide.Dot(localNormal, bcA);
            FloatVector caDotN = Vector3Wide.Dot(localNormal, caA);

            candidateCount = clipBEdgeAgainstABounds(fAA, fBA, fCA, flatABOnA, flatBCOnA, flatCAOnA, invFlatAB, invFlatBC, invFlatCA, aDotN, bDotN, cDotN, abDotN, bcDotN, caDotN, fAB, flatABOnB, bA, abB, three, three, triCenterB, tanBX, tanBY, localNormal, minDepth, stillClip, candidates, candidateCount, pairCount);
            candidateCount = clipBEdgeAgainstABounds(fAA, fBA, fCA, flatABOnA, flatBCOnA, flatCAOnA, invFlatAB, invFlatBC, invFlatCA, aDotN, bDotN, cDotN, abDotN, bcDotN, caDotN, fBB, flatBCOnB, bB, bcB, IntVector.broadcast(BepuSimd.INT_SPECIES, 4), three, triCenterB, tanBX, tanBY, localNormal, minDepth, stillClip, candidates, candidateCount, pairCount);
            candidateCount = clipBEdgeAgainstABounds(fAA, fBA, fCA, flatABOnA, flatBCOnA, flatCAOnA, invFlatAB, invFlatBC, invFlatCA, aDotN, bDotN, cDotN, abDotN, bcDotN, caDotN, fCB, flatCAOnB, bC, caB, IntVector.broadcast(BepuSimd.INT_SPECIES, 5), three, triCenterB, tanBX, tanBY, localNormal, minDepth, stillClip, candidates, candidateCount, pairCount);
        }

        FloatVector epsilonScale = epsScaleA.min(epsScaleB);
        ManifoldCandidateHelper.ReducedContacts red = new ManifoldCandidateHelper.ReducedContacts();
        ManifoldCandidateHelper.ReduceWithoutComputingDepths(candidates, candidateCount, 6, epsilonScale, minDepth, pairCount, red);

        Vector3Wide worldTanBX = new Vector3Wide(), worldTanBY = new Vector3Wide(), worldTriCenter = new Vector3Wide();
        Matrix3x3Wide.TransformWithoutOverlap(tanBX, worldRA, worldTanBX);
        Matrix3x3Wide.TransformWithoutOverlap(tanBY, worldRA, worldTanBY);
        Matrix3x3Wide.TransformWithoutOverlap(triCenterB, worldRA, worldTriCenter);
        Matrix3x3Wide.TransformWithoutOverlap(localNormal, worldRA, manifold.Normal);

        manifold.Contact0Exists = red.Contact0Exists.and(allowContacts);
        manifold.Contact1Exists = red.Contact1Exists.and(allowContacts);
        manifold.Contact2Exists = red.Contact2Exists.and(allowContacts);
        manifold.Contact3Exists = red.Contact3Exists.and(allowContacts);
        transformContactToManifold(red.Contact0, worldTriCenter, worldTanBX, worldTanBY, manifold.OffsetA0);
        transformContactToManifold(red.Contact1, worldTriCenter, worldTanBX, worldTanBY, manifold.OffsetA1);
        transformContactToManifold(red.Contact2, worldTriCenter, worldTanBX, worldTanBY, manifold.OffsetA2);
        transformContactToManifold(red.Contact3, worldTriCenter, worldTanBX, worldTanBY, manifold.OffsetA3);
        manifold.Depth0 = red.Contact0.Depth;
        manifold.FeatureId0 = red.Contact0.FeatureId;
        manifold.Depth1 = red.Contact1.Depth;
        manifold.FeatureId1 = red.Contact1.FeatureId;
        manifold.Depth2 = red.Contact2.Depth;
        manifold.FeatureId2 = red.Contact2.FeatureId;
        manifold.Depth3 = red.Contact3.Depth;
        manifold.FeatureId3 = red.Contact3.FeatureId;

        IntVector faceFlag = BepuSimd.ZERO_I.blend(
                IntVector.broadcast(BepuSimd.INT_SPECIES, MeshReduction.FaceCollisionFlag),
                BepuSimd.toIntMask(BepuSimd.fromFloatMask(nDotFaceB.compare(jdk.incubator.vector.VectorOperators.GE, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, MeshReduction.MinimumDotForFaceCollision)))));
        manifold.FeatureId0 = manifold.FeatureId0.add(faceFlag);
        return manifold;
    }

    private static final class AxisDepth {
        final Vector3Wide Normal = new Vector3Wide();
        FloatVector Depth = BepuSimd.ZERO_F;
    }

    private static final class ClipRes {
        IntVector Intersected = BepuSimd.ZERO_I;
        FloatVector TB = BepuSimd.ZERO_F;
        FloatVector DepthA = BepuSimd.ZERO_F;
    }
}
