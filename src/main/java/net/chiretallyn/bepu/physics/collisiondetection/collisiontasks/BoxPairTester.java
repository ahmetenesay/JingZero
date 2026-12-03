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
import net.chiretallyn.bepu.physics.collidables.Box;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Box vs Box.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/BoxPairTester.cs}</p>
 */
public final class BoxPairTester implements ConvexCollisionTask.IPairTester<Box.BoxWide, Box.BoxWide, ConvexContactManifoldWide.Convex4ContactManifoldWide> {
    private static void testEdgeEdge(
            FloatVector halfWidthA, FloatVector halfHeightA, FloatVector halfLengthA,
            FloatVector halfWidthB, FloatVector halfHeightB, FloatVector halfLengthB,
            FloatVector offsetBX, FloatVector offsetBY, FloatVector offsetBZ,
            Vector3Wide rBX, Vector3Wide rBY, Vector3Wide rBZ,
            Vector3Wide edgeBDirection, AxisDepth out) {
        FloatVector x2 = edgeBDirection.X.mul(edgeBDirection.X);
        FloatVector y2 = edgeBDirection.Y.mul(edgeBDirection.Y);
        FloatVector z2 = edgeBDirection.Z.mul(edgeBDirection.Z);
        FloatVector eps7 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-7f);
        FloatVector maxF = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE);
        FloatVector eps30 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f);

        // A.X x edgeB
        {
            FloatVector length = y2.add(z2).sqrt();
            FloatVector invLen = BepuSimd.ONE_F.div(length.max(eps30));
            out.Normal.X = BepuSimd.ZERO_F;
            out.Normal.Y = edgeBDirection.Z.mul(invLen);
            out.Normal.Z = edgeBDirection.Y.neg().mul(invLen);
            FloatVector extremeA = out.Normal.Y.abs().mul(halfHeightA).add(out.Normal.Z.abs().mul(halfLengthA));
            FloatVector nBX = out.Normal.Y.mul(rBX.Y).add(out.Normal.Z.mul(rBX.Z));
            FloatVector nBY = out.Normal.Y.mul(rBY.Y).add(out.Normal.Z.mul(rBY.Z));
            FloatVector nBZ = out.Normal.Y.mul(rBZ.Y).add(out.Normal.Z.mul(rBZ.Z));
            FloatVector extremeB = nBX.abs().mul(halfWidthB).add(nBY.abs().mul(halfHeightB)).add(nBZ.abs().mul(halfLengthB));
            FloatVector d = extremeA.add(extremeB).sub(offsetBY.mul(out.Normal.Y).add(offsetBZ.mul(out.Normal.Z)).abs());
            out.Depth = d.blend(maxF, length.lt(eps7));
        }
        // A.Y x edgeB
        {
            FloatVector length = x2.add(z2).sqrt();
            FloatVector invLen = BepuSimd.ONE_F.div(length.max(eps30));
            FloatVector nX = edgeBDirection.Z.mul(invLen);
            FloatVector nZ = edgeBDirection.X.neg().mul(invLen);
            FloatVector extremeA = nX.abs().mul(halfWidthA).add(nZ.abs().mul(halfLengthA));
            FloatVector nBX = nX.mul(rBX.X).add(nZ.mul(rBX.Z));
            FloatVector nBY = nX.mul(rBY.X).add(nZ.mul(rBY.Z));
            FloatVector nBZ = nX.mul(rBZ.X).add(nZ.mul(rBZ.Z));
            FloatVector extremeB = nBX.abs().mul(halfWidthB).add(nBY.abs().mul(halfHeightB)).add(nBZ.abs().mul(halfLengthB));
            FloatVector d = extremeA.add(extremeB).sub(offsetBX.mul(nX).add(offsetBZ.mul(nZ)).abs());
            d = d.blend(maxF, length.lt(eps7));
            VectorMask<Float> useY = d.lt(out.Depth);
            out.Depth = out.Depth.blend(d, useY);
            out.Normal.X = out.Normal.X.blend(nX, useY);
            out.Normal.Y = out.Normal.Y.blend(BepuSimd.ZERO_F, useY);
            out.Normal.Z = out.Normal.Z.blend(nZ, useY);
        }
        // A.Z x edgeB
        {
            FloatVector length = x2.add(y2).sqrt();
            FloatVector invLen = BepuSimd.ONE_F.div(length.max(eps30));
            FloatVector nX = edgeBDirection.Y.mul(invLen);
            FloatVector nY = edgeBDirection.X.neg().mul(invLen);
            FloatVector extremeA = nX.abs().mul(halfWidthA).add(nY.abs().mul(halfHeightA));
            FloatVector nBX = nX.mul(rBX.X).add(nY.mul(rBX.Y));
            FloatVector nBY = nX.mul(rBY.X).add(nY.mul(rBY.Y));
            FloatVector nBZ = nX.mul(rBZ.X).add(nY.mul(rBZ.Y));
            FloatVector extremeB = nBX.abs().mul(halfWidthB).add(nBY.abs().mul(halfHeightB)).add(nBZ.abs().mul(halfLengthB));
            FloatVector d = extremeA.add(extremeB).sub(offsetBX.mul(nX).add(offsetBY.mul(nY)).abs());
            d = d.blend(maxF, length.lt(eps7));
            VectorMask<Float> useZ = d.lt(out.Depth);
            out.Depth = out.Depth.blend(d, useZ);
            out.Normal.X = out.Normal.X.blend(nX, useZ);
            out.Normal.Y = out.Normal.Y.blend(nY, useZ);
            out.Normal.Z = out.Normal.Z.blend(BepuSimd.ZERO_F, useZ);
        }
    }

    private static void select(AxisDepth best, FloatVector candDepth, FloatVector candNX, FloatVector candNY, FloatVector candNZ) {
        VectorMask<Float> use = candDepth.lt(best.Depth);
        best.Depth = best.Depth.blend(candDepth, use);
        best.Normal.X = best.Normal.X.blend(candNX, use);
        best.Normal.Y = best.Normal.Y.blend(candNY, use);
        best.Normal.Z = best.Normal.Z.blend(candNZ, use);
    }

    private static IntVector addBoxAVertex(
            Vector3Wide vertex, IntVector featureId, Vector3Wide faceNormalB, Vector3Wide contactNormal,
            FloatVector invContactNormalDotFaceNormalB,
            Vector3Wide faceCenterB, Vector3Wide faceTangentBX, Vector3Wide faceTangentBY,
            FloatVector halfSpanBX, FloatVector halfSpanBY,
            ManifoldCandidateHelper.ManifoldCandidate[] candidates, IntVector candidateCount,
            int pairCount, IntVector allowContacts) {
        Vector3Wide pointOnBToVertex = new Vector3Wide(), offset = new Vector3Wide(), vertexOnBFace = new Vector3Wide(), vertexOffset = new Vector3Wide();
        Vector3Wide.Subtract(vertex, faceCenterB, pointOnBToVertex);
        FloatVector planeDist = Vector3Wide.Dot(faceNormalB, pointOnBToVertex);
        Vector3Wide.Scale(contactNormal, planeDist.mul(invContactNormalDotFaceNormalB), offset);
        Vector3Wide.Subtract(vertex, offset, vertexOnBFace);
        Vector3Wide.Subtract(vertexOnBFace, faceCenterB, vertexOffset);

        ManifoldCandidateHelper.ManifoldCandidate cand = new ManifoldCandidateHelper.ManifoldCandidate();
        cand.X = Vector3Wide.Dot(vertexOffset, faceTangentBX);
        cand.Y = Vector3Wide.Dot(vertexOffset, faceTangentBY);
        cand.FeatureId = featureId;

        IntVector contained = BepuSimd.fromFloatMask(cand.X.abs().compare(jdk.incubator.vector.VectorOperators.LE, halfSpanBX).and(cand.Y.abs().compare(jdk.incubator.vector.VectorOperators.LE, halfSpanBY)));
        IntVector belowCap = BepuSimd.fromIntMask(candidateCount.lt(IntVector.broadcast(BepuSimd.INT_SPECIES, 8)));
        return ManifoldCandidateHelper.AddCandidate(candidates, candidateCount, cand, allowContacts.and(contained).and(belowCap), pairCount);
    }

    private static void clipBoxBEdgeAgainstBoxAFace(
            Vector3Wide edgeDirection,
            Vector3Wide b0ToA00, Vector3Wide b0ToA11,
            Vector3Wide b1ToA00, Vector3Wide b1ToA11,
            Vector3Wide boxEdgePlaneNormal, FloatVector[] out) {
        FloatVector d00 = Vector3Wide.Dot(b0ToA00, boxEdgePlaneNormal);
        FloatVector d01 = Vector3Wide.Dot(b0ToA11, boxEdgePlaneNormal);
        FloatVector d10 = Vector3Wide.Dot(b1ToA00, boxEdgePlaneNormal);
        FloatVector d11 = Vector3Wide.Dot(b1ToA11, boxEdgePlaneNormal);
        FloatVector vel = Vector3Wide.Dot(boxEdgePlaneNormal, edgeDirection);
        VectorMask<Float> dontUseFallback = vel.abs().compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f));
        FloatVector invVel = BepuSimd.ONE_F.div(vel.blend(BepuSimd.ONE_F, dontUseFallback.not()));

        VectorMask<Float> inside0 = d00.mul(d01).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F);
        VectorMask<Float> inside1 = d10.mul(d11).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F);
        FloatVector t00 = d00.mul(invVel), t01 = d01.mul(invVel);
        FloatVector t10 = d10.mul(invVel), t11 = d11.mul(invVel);
        FloatVector largeNeg = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
        FloatVector largePos = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE);
        out[0] = largePos.blend(largeNeg, inside0).blend(t00.min(t01), dontUseFallback);
        out[1] = largeNeg.blend(largePos, inside0).blend(t00.max(t01), dontUseFallback);
        out[2] = largePos.blend(largeNeg, inside1).blend(t10.min(t11), dontUseFallback);
        out[3] = largeNeg.blend(largePos, inside1).blend(t10.max(t11), dontUseFallback);
    }

    private static void clipBoxBEdgesAgainstBoxAFace(
            Vector3Wide edgeStartB0, Vector3Wide edgeStartB1, Vector3Wide edgeDirB, FloatVector halfSpanB,
            Vector3Wide vA00, Vector3Wide vA11, Vector3Wide edgePlaneNormalAX, Vector3Wide edgePlaneNormalAY,
            FloatVector[] out) {
        Vector3Wide b0ToA00 = new Vector3Wide(), b0ToA11 = new Vector3Wide(), b1ToA00 = new Vector3Wide(), b1ToA11 = new Vector3Wide();
        Vector3Wide.Subtract(vA00, edgeStartB0, b0ToA00);
        Vector3Wide.Subtract(vA11, edgeStartB0, b0ToA11);
        Vector3Wide.Subtract(vA00, edgeStartB1, b1ToA00);
        Vector3Wide.Subtract(vA11, edgeStartB1, b1ToA11);
        FloatVector[] xRes = new FloatVector[4], yRes = new FloatVector[4];
        clipBoxBEdgeAgainstBoxAFace(edgeDirB, b0ToA00, b0ToA11, b1ToA00, b1ToA11, edgePlaneNormalAX, xRes);
        clipBoxBEdgeAgainstBoxAFace(edgeDirB, b0ToA00, b0ToA11, b1ToA00, b1ToA11, edgePlaneNormalAY, yRes);
        FloatVector negHalf = halfSpanB.neg();
        out[0] = negHalf.max(xRes[0].max(yRes[0]));
        out[1] = halfSpanB.min(xRes[1].min(yRes[1]));
        out[2] = negHalf.max(xRes[2].max(yRes[2]));
        out[3] = halfSpanB.min(xRes[3].min(yRes[3]));
    }

    private static IntVector addContactsForEdge(
            FloatVector min, ManifoldCandidateHelper.ManifoldCandidate minCand,
            FloatVector max, ManifoldCandidateHelper.ManifoldCandidate maxCand,
            FloatVector halfSpanB, FloatVector epsilon,
            ManifoldCandidateHelper.ManifoldCandidate[] candidates, IntVector candidateCount,
            IntVector allowContacts, int pairCount) {
        IntVector minExists = allowContacts.and(BepuSimd.fromFloatMask(max.sub(min).compare(jdk.incubator.vector.VectorOperators.GT, epsilon).and(min.abs().lt(halfSpanB))));
        candidateCount = ManifoldCandidateHelper.AddCandidate(candidates, candidateCount, minCand, minExists, pairCount);
        IntVector maxExists = allowContacts.and(BepuSimd.fromFloatMask(max.compare(jdk.incubator.vector.VectorOperators.GE, min).and(max.abs().compare(jdk.incubator.vector.VectorOperators.LE, halfSpanB))));
        return ManifoldCandidateHelper.AddCandidate(candidates, candidateCount, maxCand, maxExists, pairCount);
    }

    private static void transformContactToManifold(
            ManifoldCandidateHelper.ManifoldCandidate raw, Vector3Wide faceCenterB,
            Vector3Wide tangentBX, Vector3Wide tangentBY, Vector3Wide offsetAOut) {
        Vector3Wide y = new Vector3Wide();
        Vector3Wide.Scale(tangentBX, raw.X, offsetAOut);
        Vector3Wide.Scale(tangentBY, raw.Y, y);
        Vector3Wide.Add(offsetAOut, y, offsetAOut);
        Vector3Wide.Add(offsetAOut, faceCenterB, offsetAOut);
    }

    @Override
    public int BatchSize() {
        return 32;
    }

    @Override
    public ConvexContactManifoldWide.Convex4ContactManifoldWide Test(
            Box.BoxWide a, Box.BoxWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex4ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex4ContactManifoldWide();
        Matrix3x3Wide worldRA = new Matrix3x3Wide(), worldRB = new Matrix3x3Wide(), rB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, worldRA);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, worldRB);
        Matrix3x3Wide.MultiplyByTransposeWithoutOverlap(worldRB, worldRA, rB);
        Vector3Wide localOffsetB = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, worldRA, localOffsetB);

        AxisDepth best = new AxisDepth();
        AxisDepth cand = new AxisDepth();
        testEdgeEdge(a.HalfWidth, a.HalfHeight, a.HalfLength, b.HalfWidth, b.HalfHeight, b.HalfLength,
                localOffsetB.X, localOffsetB.Y, localOffsetB.Z, rB.X, rB.Y, rB.Z, rB.X, best);
        testEdgeEdge(a.HalfWidth, a.HalfHeight, a.HalfLength, b.HalfWidth, b.HalfHeight, b.HalfLength,
                localOffsetB.X, localOffsetB.Y, localOffsetB.Z, rB.X, rB.Y, rB.Z, rB.Y, cand);
        select(best, cand.Depth, cand.Normal.X, cand.Normal.Y, cand.Normal.Z);
        testEdgeEdge(a.HalfWidth, a.HalfHeight, a.HalfLength, b.HalfWidth, b.HalfHeight, b.HalfLength,
                localOffsetB.X, localOffsetB.Y, localOffsetB.Z, rB.X, rB.Y, rB.Z, rB.Z, cand);
        select(best, cand.Depth, cand.Normal.X, cand.Normal.Y, cand.Normal.Z);

        Vector3Wide absRBX = new Vector3Wide(rB.X.X.abs(), rB.X.Y.abs(), rB.X.Z.abs());
        Vector3Wide absRBY = new Vector3Wide(rB.Y.X.abs(), rB.Y.Y.abs(), rB.Y.Z.abs());
        Vector3Wide absRBZ = new Vector3Wide(rB.Z.X.abs(), rB.Z.Y.abs(), rB.Z.Z.abs());

        FloatVector faceAX = a.HalfWidth.add(b.HalfWidth.mul(absRBX.X)).add(b.HalfHeight.mul(absRBY.X)).add(b.HalfLength.mul(absRBZ.X)).sub(localOffsetB.X.abs());
        select(best, faceAX, BepuSimd.ONE_F, BepuSimd.ZERO_F, BepuSimd.ZERO_F);
        FloatVector faceAY = a.HalfHeight.add(b.HalfWidth.mul(absRBX.Y)).add(b.HalfHeight.mul(absRBY.Y)).add(b.HalfLength.mul(absRBZ.Y)).sub(localOffsetB.Y.abs());
        select(best, faceAY, BepuSimd.ZERO_F, BepuSimd.ONE_F, BepuSimd.ZERO_F);
        FloatVector faceAZ = a.HalfLength.add(b.HalfWidth.mul(absRBX.Z)).add(b.HalfHeight.mul(absRBY.Z)).add(b.HalfLength.mul(absRBZ.Z)).sub(localOffsetB.Z.abs());
        select(best, faceAZ, BepuSimd.ZERO_F, BepuSimd.ZERO_F, BepuSimd.ONE_F);

        Vector3Wide bLocalOffsetB = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(localOffsetB, rB, bLocalOffsetB);
        FloatVector faceBX = b.HalfWidth.add(a.HalfWidth.mul(absRBX.X)).add(a.HalfHeight.mul(absRBX.Y)).add(a.HalfLength.mul(absRBX.Z)).sub(bLocalOffsetB.X.abs());
        select(best, faceBX, rB.X.X, rB.X.Y, rB.X.Z);
        FloatVector faceBY = b.HalfHeight.add(a.HalfWidth.mul(absRBY.X)).add(a.HalfHeight.mul(absRBY.Y)).add(a.HalfLength.mul(absRBY.Z)).sub(bLocalOffsetB.Y.abs());
        select(best, faceBY, rB.Y.X, rB.Y.Y, rB.Y.Z);
        FloatVector faceBZ = b.HalfLength.add(a.HalfWidth.mul(absRBZ.X)).add(a.HalfHeight.mul(absRBZ.Y)).add(a.HalfLength.mul(absRBZ.Z)).sub(bLocalOffsetB.Z.abs());
        select(best, faceBZ, rB.Z.X, rB.Z.Y, rB.Z.Z);

        IntVector activeLanes = BundleIndexing.CreateMaskForCountInBundle(pairCount);
        FloatVector minimumDepth = speculativeMargin.neg();
        IntVector allowContacts = activeLanes.and(BepuSimd.fromFloatMask(best.Depth.compare(jdk.incubator.vector.VectorOperators.GE, minimumDepth)));
        if (allowContacts.eq(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        FloatVector normalDotOffsetB = Vector3Wide.Dot(best.Normal, localOffsetB);
        VectorMask<Float> shouldNegateNormal = normalDotOffsetB.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F);
        best.Normal.X = best.Normal.X.blend(best.Normal.X.neg(), shouldNegateNormal);
        best.Normal.Y = best.Normal.Y.blend(best.Normal.Y.neg(), shouldNegateNormal);
        best.Normal.Z = best.Normal.Z.blend(best.Normal.Z.neg(), shouldNegateNormal);
        Matrix3x3Wide.TransformWithoutOverlap(best.Normal, worldRA, manifold.Normal);

        FloatVector axDot = Vector3Wide.Dot(manifold.Normal, worldRA.X);
        FloatVector ayDot = Vector3Wide.Dot(manifold.Normal, worldRA.Y);
        FloatVector azDot = Vector3Wide.Dot(manifold.Normal, worldRA.Z);
        FloatVector absAX = axDot.abs(), absAY = ayDot.abs(), absAZ = azDot.abs();
        FloatVector maxADot = absAX.max(absAY.max(absAZ));
        VectorMask<Float> useAX = maxADot.eq(absAX);
        VectorMask<Float> useAY = maxADot.eq(absAY).andNot(useAX);
        Vector3Wide normalA = new Vector3Wide(
                worldRA.Z.X.blend(worldRA.X.X, useAX).blend(worldRA.Y.X, useAY),
                worldRA.Z.Y.blend(worldRA.X.Y, useAX).blend(worldRA.Y.Y, useAY),
                worldRA.Z.Z.blend(worldRA.X.Z, useAX).blend(worldRA.Y.Z, useAY));
        Vector3Wide tangentAX = new Vector3Wide(
                worldRA.Y.X.blend(worldRA.Z.X, useAX).blend(worldRA.X.X, useAY),
                worldRA.Y.Y.blend(worldRA.Z.Y, useAX).blend(worldRA.X.Y, useAY),
                worldRA.Y.Z.blend(worldRA.Z.Z, useAX).blend(worldRA.X.Z, useAY));
        Vector3Wide tangentAY = new Vector3Wide(
                worldRA.X.X.blend(worldRA.Y.X, useAX).blend(worldRA.Z.X, useAY),
                worldRA.X.Y.blend(worldRA.Y.Y, useAX).blend(worldRA.Z.Y, useAY),
                worldRA.X.Z.blend(worldRA.Y.Z, useAX).blend(worldRA.Z.Z, useAY));
        FloatVector halfSpanAX = a.HalfHeight.blend(a.HalfWidth, useAY).blend(a.HalfLength, useAX);
        FloatVector halfSpanAY = a.HalfWidth.blend(a.HalfLength, useAY).blend(a.HalfHeight, useAX);
        FloatVector halfSpanAZ = a.HalfLength.blend(a.HalfHeight, useAY).blend(a.HalfWidth, useAX);

        IntVector localXId = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);
        IntVector localYId = IntVector.broadcast(BepuSimd.INT_SPECIES, 4);
        IntVector localZId = IntVector.broadcast(BepuSimd.INT_SPECIES, 16);
        VectorMask<Integer> useAXI = BepuSimd.toIntMask(BepuSimd.fromFloatMask(useAX));
        VectorMask<Integer> useAYI = BepuSimd.toIntMask(BepuSimd.fromFloatMask(useAY));
        IntVector axisIdAX = localYId.blend(localXId, useAYI).blend(localZId, useAXI);
        IntVector axisIdAY = localXId.blend(localZId, useAYI).blend(localYId, useAXI);
        IntVector axisIdAZ = localZId.blend(localYId, useAYI).blend(localXId, useAXI);

        FloatVector bxDot = Vector3Wide.Dot(manifold.Normal, worldRB.X);
        FloatVector byDot = Vector3Wide.Dot(manifold.Normal, worldRB.Y);
        FloatVector bzDot = Vector3Wide.Dot(manifold.Normal, worldRB.Z);
        FloatVector absBX = bxDot.abs(), absBY = byDot.abs(), absBZ = bzDot.abs();
        FloatVector maxBDot = absBX.max(absBY.max(absBZ));
        VectorMask<Float> useBX = maxBDot.eq(absBX);
        VectorMask<Float> useBY = maxBDot.eq(absBY).andNot(useBX);
        Vector3Wide normalB = new Vector3Wide(
                worldRB.Z.X.blend(worldRB.X.X, useBX).blend(worldRB.Y.X, useBY),
                worldRB.Z.Y.blend(worldRB.X.Y, useBX).blend(worldRB.Y.Y, useBY),
                worldRB.Z.Z.blend(worldRB.X.Z, useBX).blend(worldRB.Y.Z, useBY));
        Vector3Wide tangentBX = new Vector3Wide(
                worldRB.Y.X.blend(worldRB.Z.X, useBX).blend(worldRB.X.X, useBY),
                worldRB.Y.Y.blend(worldRB.Z.Y, useBX).blend(worldRB.X.Y, useBY),
                worldRB.Y.Z.blend(worldRB.Z.Z, useBX).blend(worldRB.X.Z, useBY));
        Vector3Wide tangentBY = new Vector3Wide(
                worldRB.X.X.blend(worldRB.Y.X, useBX).blend(worldRB.Z.X, useBY),
                worldRB.X.Y.blend(worldRB.Y.Y, useBX).blend(worldRB.Z.Y, useBY),
                worldRB.X.Z.blend(worldRB.Y.Z, useBX).blend(worldRB.Z.Z, useBY));
        FloatVector halfSpanBX = b.HalfHeight.blend(b.HalfWidth, useBY).blend(b.HalfLength, useBX);
        FloatVector halfSpanBY = b.HalfWidth.blend(b.HalfLength, useBY).blend(b.HalfHeight, useBX);
        FloatVector halfSpanBZ = b.HalfLength.blend(b.HalfHeight, useBY).blend(b.HalfWidth, useBX);

        VectorMask<Integer> useBXI = BepuSimd.toIntMask(BepuSimd.fromFloatMask(useBX));
        VectorMask<Integer> useBYI = BepuSimd.toIntMask(BepuSimd.fromFloatMask(useBY));
        IntVector axisIdBX = localYId.blend(localXId, useBYI).blend(localZId, useBXI);
        IntVector axisIdBY = localXId.blend(localZId, useBYI).blend(localYId, useBXI);
        IntVector axisIdBZ = localZId.blend(localYId, useBYI).blend(localXId, useBXI);

        FloatVector calDotA = Vector3Wide.Dot(normalA, manifold.Normal);
        VectorMask<Float> negA = calDotA.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F);
        normalA.X = normalA.X.blend(normalA.X.neg(), negA);
        normalA.Y = normalA.Y.blend(normalA.Y.neg(), negA);
        normalA.Z = normalA.Z.blend(normalA.Z.neg(), negA);
        FloatVector calDotB = Vector3Wide.Dot(normalB, manifold.Normal);
        VectorMask<Float> negB = calDotB.lt(BepuSimd.ZERO_F);
        normalB.X = normalB.X.blend(normalB.X.neg(), negB);
        normalB.Y = normalB.Y.blend(normalB.Y.neg(), negB);
        normalB.Z = normalB.Z.blend(normalB.Z.neg(), negB);

        ManifoldCandidateHelper.ManifoldCandidate[] candidates = ManifoldCandidateHelper.createArray(8);
        Vector3Wide faceCenterA = new Vector3Wide(), faceCenterB = new Vector3Wide(), faceCenterBToA = new Vector3Wide();
        Vector3Wide.Scale(normalA, halfSpanAZ, faceCenterA);
        Vector3Wide.Scale(normalB, halfSpanBZ, faceCenterB);
        Vector3Wide.Add(faceCenterB, offsetB, faceCenterB);
        Vector3Wide.Subtract(faceCenterA, faceCenterB, faceCenterBToA);

        Vector3Wide edgeOffAX = new Vector3Wide(), edgeOffAY = new Vector3Wide();
        Vector3Wide.Scale(tangentAY, halfSpanAY, edgeOffAX);
        Vector3Wide.Scale(tangentAX, halfSpanAX, edgeOffAY);

        Vector3Wide vA0 = new Vector3Wide(), vA00 = new Vector3Wide(), vA1 = new Vector3Wide(), vA11 = new Vector3Wide();
        Vector3Wide.Subtract(faceCenterA, edgeOffAX, vA0);
        Vector3Wide.Subtract(vA0, edgeOffAY, vA00);
        Vector3Wide.Add(faceCenterA, edgeOffAX, vA1);
        Vector3Wide.Add(vA1, edgeOffAY, vA11);

        FloatVector epsilonScale = halfSpanAX.max(halfSpanAY.max(halfSpanAZ)).min(halfSpanBX.max(halfSpanBY.max(halfSpanBZ)));
        IntVector twoI = IntVector.broadcast(BepuSimd.INT_SPECIES, 2);
        IntVector threeI = IntVector.broadcast(BepuSimd.INT_SPECIES, 3);
        IntVector axisZContrib = axisIdBZ.mul(threeI);
        IntVector twiceBX = axisIdBX.mul(twoI);
        IntVector twiceBY = axisIdBY.mul(twoI);
        IntVector edgeIdBX0 = twiceBX.add(axisIdBY).add(axisZContrib);
        IntVector edgeIdBX1 = twiceBX.add(axisIdBY.mul(threeI)).add(axisZContrib);
        IntVector edgeIdBY0 = axisIdBX.add(twiceBY).add(axisZContrib);
        IntVector edgeIdBY1 = axisIdBX.mul(threeI).add(twiceBY).add(axisZContrib);
        IntVector candidateCount = BepuSimd.ZERO_I;

        // Edge contacts
        Vector3Wide edgePlaneNormalAX = new Vector3Wide(), edgePlaneNormalAY = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(tangentAY, manifold.Normal, edgePlaneNormalAX);
        Vector3Wide.CrossWithoutOverlap(tangentAX, manifold.Normal, edgePlaneNormalAY);
        Vector3Wide edgeOffBX = new Vector3Wide(), edgeOffBY = new Vector3Wide();
        Vector3Wide.Scale(tangentBY, halfSpanBY, edgeOffBX);
        Vector3Wide.Scale(tangentBX, halfSpanBX, edgeOffBY);
        Vector3Wide startBX0 = new Vector3Wide(), startBX1 = new Vector3Wide(), startBY0 = new Vector3Wide(), startBY1 = new Vector3Wide();
        Vector3Wide.Subtract(faceCenterB, edgeOffBX, startBX0);
        Vector3Wide.Add(faceCenterB, edgeOffBX, startBX1);
        Vector3Wide.Subtract(faceCenterB, edgeOffBY, startBY0);
        Vector3Wide.Add(faceCenterB, edgeOffBY, startBY1);

        FloatVector[] xEdges = new FloatVector[4], yEdges = new FloatVector[4];
        clipBoxBEdgesAgainstBoxAFace(startBX0, startBX1, tangentBX, halfSpanBX, vA00, vA11, edgePlaneNormalAX, edgePlaneNormalAY, xEdges);
        clipBoxBEdgesAgainstBoxAFace(startBY0, startBY1, tangentBY, halfSpanBY, vA00, vA11, edgePlaneNormalAX, edgePlaneNormalAY, yEdges);
        FloatVector minX0 = xEdges[0], maxX0 = xEdges[1], unflippedMinX1 = xEdges[2], unflippedMaxX1 = xEdges[3];
        FloatVector unflippedMinY0 = yEdges[0], unflippedMaxY0 = yEdges[1], minY1 = yEdges[2], maxY1 = yEdges[3];
        FloatVector minX1 = unflippedMaxX1.neg(), maxX1 = unflippedMinX1.neg();
        FloatVector minY0 = unflippedMaxY0.neg(), maxY0 = unflippedMinY0.neg();

        IntVector edgeFeatOff = IntVector.broadcast(BepuSimd.INT_SPECIES, 64);
        FloatVector epsilon = epsilonScale.mul(1e-5f);
        ManifoldCandidateHelper.ManifoldCandidate minC = new ManifoldCandidateHelper.ManifoldCandidate();
        ManifoldCandidateHelper.ManifoldCandidate maxC = new ManifoldCandidateHelper.ManifoldCandidate();

        minC.FeatureId = edgeIdBX0;
        minC.X = minX0;
        minC.Y = halfSpanBY.neg();
        maxC.FeatureId = edgeIdBX0.add(edgeFeatOff);
        maxC.X = maxX0;
        maxC.Y = minC.Y;
        candidateCount = addContactsForEdge(minX0, minC, maxX0, maxC, halfSpanBX, epsilon, candidates, candidateCount, allowContacts, pairCount);

        minC.FeatureId = edgeIdBY1;
        minC.X = halfSpanBX;
        minC.Y = minY1;
        maxC.FeatureId = edgeIdBY1.add(edgeFeatOff);
        maxC.X = halfSpanBX;
        maxC.Y = maxY1;
        candidateCount = addContactsForEdge(minY1, minC, maxY1, maxC, halfSpanBY, epsilon, candidates, candidateCount, allowContacts, pairCount);

        minC.FeatureId = edgeIdBX1;
        minC.X = unflippedMaxX1;
        minC.Y = halfSpanBY;
        maxC.FeatureId = edgeIdBX1.add(edgeFeatOff);
        maxC.X = unflippedMinX1;
        maxC.Y = halfSpanBY;
        candidateCount = addContactsForEdge(minX1, minC, maxX1, maxC, halfSpanBX, epsilon, candidates, candidateCount, allowContacts, pairCount);

        minC.FeatureId = edgeIdBY0;
        minC.X = halfSpanBX.neg();
        minC.Y = unflippedMaxY0;
        maxC.FeatureId = edgeIdBY0.add(edgeFeatOff);
        maxC.X = minC.X;
        maxC.Y = unflippedMinY0;
        candidateCount = addContactsForEdge(minY0, minC, maxY0, maxC, halfSpanBY, epsilon, candidates, candidateCount, allowContacts, pairCount);

        // Face A vertices
        Vector3Wide vA01 = new Vector3Wide(), vA10 = new Vector3Wide();
        Vector3Wide.Add(vA0, edgeOffAY, vA01);
        Vector3Wide.Subtract(vA1, edgeOffAY, vA10);
        FloatVector normalDot = Vector3Wide.Dot(normalB, manifold.Normal);
        VectorMask<Float> validNDot = normalDot.abs().compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
        FloatVector invContactDotFaceB = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE)
                .blend(BepuSimd.ONE_F.div(normalDot.blend(BepuSimd.ONE_F, validNDot.not())), validNDot);

        candidateCount = addBoxAVertex(vA00, axisIdAZ.neg(), normalB, manifold.Normal, invContactDotFaceB, faceCenterB, tangentBX, tangentBY, halfSpanBX, halfSpanBY, candidates, candidateCount, pairCount, allowContacts);
        candidateCount = addBoxAVertex(vA01, axisIdAZ.add(axisIdAY).neg(), normalB, manifold.Normal, invContactDotFaceB, faceCenterB, tangentBX, tangentBY, halfSpanBX, halfSpanBY, candidates, candidateCount, pairCount, allowContacts);
        candidateCount = addBoxAVertex(vA10, axisIdAZ.add(axisIdAX).neg(), normalB, manifold.Normal, invContactDotFaceB, faceCenterB, tangentBX, tangentBY, halfSpanBX, halfSpanBY, candidates, candidateCount, pairCount, allowContacts);
        candidateCount = addBoxAVertex(vA11, axisIdAZ.add(axisIdAX).add(axisIdAY).neg(), normalB, manifold.Normal, invContactDotFaceB, faceCenterB, tangentBX, tangentBY, halfSpanBX, halfSpanBY, candidates, candidateCount, pairCount, allowContacts);

        ManifoldCandidateHelper.ReducedContacts reduced = new ManifoldCandidateHelper.ReducedContacts();
        FloatVector invCalDotA = BepuSimd.NEG_ONE_F.div(calDotA.abs().max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)));
        ManifoldCandidateHelper.Reduce(candidates, candidateCount, 8, normalA, invCalDotA, faceCenterBToA,
                tangentBX, tangentBY, epsilonScale, minimumDepth, pairCount, reduced);

        manifold.Contact0Exists = reduced.Contact0Exists;
        manifold.Contact1Exists = reduced.Contact1Exists;
        manifold.Contact2Exists = reduced.Contact2Exists;
        manifold.Contact3Exists = reduced.Contact3Exists;
        transformContactToManifold(reduced.Contact0, faceCenterB, tangentBX, tangentBY, manifold.OffsetA0);
        transformContactToManifold(reduced.Contact1, faceCenterB, tangentBX, tangentBY, manifold.OffsetA1);
        transformContactToManifold(reduced.Contact2, faceCenterB, tangentBX, tangentBY, manifold.OffsetA2);
        transformContactToManifold(reduced.Contact3, faceCenterB, tangentBX, tangentBY, manifold.OffsetA3);
        manifold.Depth0 = reduced.Contact0.Depth;
        manifold.FeatureId0 = reduced.Contact0.FeatureId;
        manifold.Depth1 = reduced.Contact1.Depth;
        manifold.FeatureId1 = reduced.Contact1.FeatureId;
        manifold.Depth2 = reduced.Contact2.Depth;
        manifold.FeatureId2 = reduced.Contact2.FeatureId;
        manifold.Depth3 = reduced.Contact3.Depth;
        manifold.FeatureId3 = reduced.Contact3.FeatureId;
        return manifold;
    }

    private static final class AxisDepth {
        final Vector3Wide Normal = new Vector3Wide();
        FloatVector Depth = BepuSimd.ZERO_F;
    }
}
