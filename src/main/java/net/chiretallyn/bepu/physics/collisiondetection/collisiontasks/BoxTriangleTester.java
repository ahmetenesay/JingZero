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
import net.chiretallyn.bepu.physics.collidables.Triangle;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.MeshReduction;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Box vs Triangle.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/BoxTriangleTester.cs}</p>
 */
public final class BoxTriangleTester implements ConvexCollisionTask.IPairTester<Box.BoxWide, Triangle.TriangleWide, ConvexContactManifoldWide.Convex4ContactManifoldWide> {
    private static FloatVector getDepthForInterval(FloatVector boxExtreme, FloatVector a, FloatVector b, FloatVector c) {
        FloatVector minB = a.min(b.min(c));
        FloatVector maxB = a.max(b.max(c));
        return boxExtreme.sub(minB).min(maxB.add(boxExtreme));
    }

    private static void testBoxEdgeAgainstTriangleEdge(
            FloatVector triEdgeY, FloatVector triEdgeZ,
            FloatVector triCenterY, FloatVector triCenterZ,
            FloatVector edgeY2, FloatVector edgeZ2,
            FloatVector halfH, FloatVector halfL,
            FloatVector vAY, FloatVector vAZ, FloatVector vBY, FloatVector vBZ, FloatVector vCY, FloatVector vCZ,
            FloatVector[] out) {
        FloatVector nY = triEdgeZ;
        FloatVector nZ = triEdgeY.neg();
        FloatVector calDot = triCenterY.mul(nY).add(triCenterZ.mul(nZ));
        FloatVector len = edgeY2.add(edgeZ2).sqrt();
        FloatVector sign = BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, calDot.lt(BepuSimd.ZERO_F));
        FloatVector invLen = sign.div(len.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)));
        nY = nY.mul(invLen);
        nZ = nZ.mul(invLen);
        FloatVector extremeA = nY.abs().mul(halfH).add(nZ.abs().mul(halfL));
        FloatVector depth = getDepthForInterval(extremeA,
                vAY.mul(nY).add(vAZ.mul(nZ)),
                vBY.mul(nY).add(vBZ.mul(nZ)),
                vCY.mul(nY).add(vCZ.mul(nZ)));
        depth = depth.blend(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE),
                len.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-7f)));
        out[0] = depth;
        out[1] = BepuSimd.ZERO_F;
        out[2] = nY;
        out[3] = nZ;
    }

    private static void testBoxEdgesAgainstTriangleEdge(
            Box.BoxWide a, Vector3Wide triEdge, Vector3Wide triCenter,
            Vector3Wide vA, Vector3Wide vB, Vector3Wide vC, AxisDepth out) {
        FloatVector x2 = triEdge.X.mul(triEdge.X);
        FloatVector y2 = triEdge.Y.mul(triEdge.Y);
        FloatVector z2 = triEdge.Z.mul(triEdge.Z);
        FloatVector[] tmp = new FloatVector[4];

        testBoxEdgeAgainstTriangleEdge(triEdge.Y, triEdge.Z, triCenter.Y, triCenter.Z, y2, z2,
                a.HalfHeight, a.HalfLength, vA.Y, vA.Z, vB.Y, vB.Z, vC.Y, vC.Z, tmp);
        out.Depth = tmp[0];
        out.Normal.X = tmp[1];
        out.Normal.Y = tmp[2];
        out.Normal.Z = tmp[3];

        testBoxEdgeAgainstTriangleEdge(triEdge.X, triEdge.Z, triCenter.X, triCenter.Z, x2, z2,
                a.HalfWidth, a.HalfLength, vA.X, vA.Z, vB.X, vB.Z, vC.X, vC.Z, tmp);
        VectorMask<Float> useY = tmp[0].lt(out.Depth);
        out.Depth = out.Depth.min(tmp[0]);
        out.Normal.X = out.Normal.X.blend(tmp[2], useY);
        out.Normal.Y = out.Normal.Y.blend(tmp[1], useY);
        out.Normal.Z = out.Normal.Z.blend(tmp[3], useY);

        testBoxEdgeAgainstTriangleEdge(triEdge.X, triEdge.Y, triCenter.X, triCenter.Y, x2, y2,
                a.HalfWidth, a.HalfHeight, vA.X, vA.Y, vB.X, vB.Y, vC.X, vC.Y, tmp);
        VectorMask<Float> useZ = tmp[0].lt(out.Depth);
        out.Depth = out.Depth.min(tmp[0]);
        out.Normal.X = out.Normal.X.blend(tmp[2], useZ);
        out.Normal.Y = out.Normal.Y.blend(tmp[3], useZ);
        out.Normal.Z = out.Normal.Z.blend(tmp[1], useZ);
    }

    private static void select(AxisDepth best, FloatVector candDepth, FloatVector nx, FloatVector ny, FloatVector nz) {
        VectorMask<Float> use = candDepth.lt(best.Depth);
        best.Depth = best.Depth.min(candDepth);
        best.Normal.X = best.Normal.X.blend(nx, use);
        best.Normal.Y = best.Normal.Y.blend(ny, use);
        best.Normal.Z = best.Normal.Z.blend(nz, use);
    }

    private static IntVector addCandidate(
            Vector3Wide ptOnTri, Vector3Wide triCenter, Vector3Wide triTanX, Vector3Wide triTanY,
            IntVector featureId, IntVector exists,
            ManifoldCandidateHelper.ManifoldCandidate[] candidates, IntVector candidateCount, int pairCount) {
        Vector3Wide offset = new Vector3Wide();
        Vector3Wide.Subtract(ptOnTri, triCenter, offset);
        ManifoldCandidateHelper.ManifoldCandidate cand = new ManifoldCandidateHelper.ManifoldCandidate();
        cand.X = Vector3Wide.Dot(offset, triTanX);
        cand.Y = Vector3Wide.Dot(offset, triTanY);
        cand.FeatureId = featureId;
        return ManifoldCandidateHelper.AddCandidate(candidates, candidateCount, cand, exists, pairCount);
    }

    private static void clipTriangleEdgeAgainstPlanes(
            Vector3Wide edgeDir, Vector3Wide toAnchor0, Vector3Wide toAnchor1,
            Vector3Wide planeNormal, FloatVector[] out) {
        FloatVector d0 = Vector3Wide.Dot(toAnchor0, planeNormal);
        FloatVector d1 = Vector3Wide.Dot(toAnchor1, planeNormal);
        FloatVector vel = Vector3Wide.Dot(planeNormal, edgeDir);
        VectorMask<Float> dontFallback = vel.abs().compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f));
        FloatVector invVel = BepuSimd.ONE_F.div(vel.blend(BepuSimd.ONE_F, dontFallback.not()));
        FloatVector t0 = d0.mul(invVel), t1 = d1.mul(invVel);
        VectorMask<Float> inside = d0.mul(d1).compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F);
        FloatVector largeNeg = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
        FloatVector largePos = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE);
        out[0] = largePos.blend(largeNeg, inside).blend(t0.min(t1), dontFallback);
        out[1] = largeNeg.blend(largePos, inside).blend(t0.max(t1), dontFallback);
    }

    private static IntVector clipTriangleEdgeAgainstBoxFace(
            Vector3Wide edgeStart, Vector3Wide edgeDir, IntVector edgeId,
            Vector3Wide boxV00, Vector3Wide boxV11, Vector3Wide edgePlaneNormalX, Vector3Wide edgePlaneNormalY,
            Vector3Wide triCenter, Vector3Wide triTanX, Vector3Wide triTanY,
            IntVector allowContacts, ManifoldCandidateHelper.ManifoldCandidate[] candidates,
            IntVector candidateCount, int pairCount) {
        Vector3Wide toV00 = new Vector3Wide(), toV11 = new Vector3Wide();
        Vector3Wide.Subtract(boxV00, edgeStart, toV00);
        Vector3Wide.Subtract(boxV11, edgeStart, toV11);
        FloatVector[] xRes = new FloatVector[2], yRes = new FloatVector[2];
        clipTriangleEdgeAgainstPlanes(edgeDir, toV00, toV11, edgePlaneNormalX, xRes);
        clipTriangleEdgeAgainstPlanes(edgeDir, toV00, toV11, edgePlaneNormalY, yRes);
        FloatVector min = xRes[0].max(yRes[0]);
        FloatVector max = BepuSimd.ONE_F.min(xRes[1].min(yRes[1]));

        Vector3Wide minLoc = new Vector3Wide(), maxLoc = new Vector3Wide();
        Vector3Wide.Scale(edgeDir, min, minLoc);
        Vector3Wide.Add(edgeStart, minLoc, minLoc);
        Vector3Wide.Scale(edgeDir, max, maxLoc);
        Vector3Wide.Add(edgeStart, maxLoc, maxLoc);

        IntVector six = IntVector.broadcast(BepuSimd.INT_SPECIES, 6);
        IntVector minExists = allowContacts
                .and(BepuSimd.fromIntMask(candidateCount.lt(six)))
                .and(BepuSimd.fromFloatMask(max.sub(min).compare(jdk.incubator.vector.VectorOperators.GE, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-5f))
                        .and(min.lt(BepuSimd.ONE_F)).and(min.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F))));
        candidateCount = addCandidate(minLoc, triCenter, triTanX, triTanY, edgeId, minExists, candidates, candidateCount, pairCount);

        IntVector maxExists = allowContacts
                .and(BepuSimd.fromIntMask(candidateCount.lt(six)))
                .and(BepuSimd.fromFloatMask(max.compare(jdk.incubator.vector.VectorOperators.GE, min).and(max.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ONE_F)).and(max.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F))));
        return addCandidate(maxLoc, triCenter, triTanX, triTanY, edgeId.add(8), maxExists, candidates, candidateCount, pairCount);
    }

    private static IntVector addBoxVertex(
            Vector3Wide a, Vector3Wide b, Vector3Wide v, Vector3Wide triNormal, Vector3Wide contactNormal,
            FloatVector invNormalDot, Vector3Wide abPlaneN, Vector3Wide bcPlaneN, Vector3Wide caPlaneN,
            Vector3Wide triCenter, Vector3Wide triX, Vector3Wide triY, IntVector featureId,
            IntVector allowContacts, ManifoldCandidateHelper.ManifoldCandidate[] candidates,
            IntVector candidateCount, int pairCount) {
        Vector3Wide toV = new Vector3Wide(), off = new Vector3Wide(), vOnPlane = new Vector3Wide();
        Vector3Wide.Subtract(v, a, toV);
        FloatVector planeDist = Vector3Wide.Dot(triNormal, toV);
        Vector3Wide.Scale(contactNormal, planeDist.mul(invNormalDot), off);
        Vector3Wide.Subtract(v, off, vOnPlane);

        Vector3Wide aToV = new Vector3Wide(), bToV = new Vector3Wide();
        Vector3Wide.Subtract(vOnPlane, a, aToV);
        Vector3Wide.Subtract(vOnPlane, b, bToV);
        FloatVector abDot = Vector3Wide.Dot(aToV, abPlaneN);
        FloatVector bcDot = Vector3Wide.Dot(bToV, bcPlaneN);
        FloatVector caDot = Vector3Wide.Dot(aToV, caPlaneN);

        IntVector contained = allowContacts.and(BepuSimd.fromFloatMask(
                abDot.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F).and(bcDot.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F)).and(caDot.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F))));
        return addCandidate(vOnPlane, triCenter, triX, triY, featureId, contained, candidates, candidateCount, pairCount);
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
            Box.BoxWide a, Triangle.TriangleWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex4ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex4ContactManifoldWide();
        Matrix3x3Wide worldRA = new Matrix3x3Wide(), worldRB = new Matrix3x3Wide(), rB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, worldRA);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, worldRB);
        Matrix3x3Wide.MultiplyByTransposeWithoutOverlap(worldRB, worldRA, rB);
        Vector3Wide localOffsetB = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, worldRA, localOffsetB);

        Vector3Wide vA = new Vector3Wide(), vB = new Vector3Wide(), vC = new Vector3Wide();
        Matrix3x3Wide.TransformWithoutOverlap(b.A, rB, vA);
        Vector3Wide.Add(vA, localOffsetB, vA);
        Matrix3x3Wide.TransformWithoutOverlap(b.B, rB, vB);
        Vector3Wide.Add(vB, localOffsetB, vB);
        Matrix3x3Wide.TransformWithoutOverlap(b.C, rB, vC);
        Vector3Wide.Add(vC, localOffsetB, vC);

        Vector3Wide localTriCenter = new Vector3Wide();
        Vector3Wide.Add(vA, vB, localTriCenter);
        Vector3Wide.Add(localTriCenter, vC, localTriCenter);
        Vector3Wide.Scale(localTriCenter, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1f / 3f), localTriCenter);

        Vector3Wide ab = new Vector3Wide(), bc = new Vector3Wide(), ca = new Vector3Wide();
        Vector3Wide.Subtract(vB, vA, ab);
        Vector3Wide.Subtract(vC, vB, bc);
        Vector3Wide.Subtract(vA, vC, ca);

        AxisDepth best = new AxisDepth();
        AxisDepth cand = new AxisDepth();
        testBoxEdgesAgainstTriangleEdge(a, ab, localTriCenter, vA, vB, vC, best);
        testBoxEdgesAgainstTriangleEdge(a, bc, localTriCenter, vA, vB, vC, cand);
        select(best, cand.Depth, cand.Normal.X, cand.Normal.Y, cand.Normal.Z);
        testBoxEdgesAgainstTriangleEdge(a, ca, localTriCenter, vA, vB, vC, cand);
        select(best, cand.Depth, cand.Normal.X, cand.Normal.Y, cand.Normal.Z);

        FloatVector xSign = BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, localTriCenter.X.lt(BepuSimd.ZERO_F));
        FloatVector ySign = BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, localTriCenter.Y.lt(BepuSimd.ZERO_F));
        FloatVector zSign = BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, localTriCenter.Z.lt(BepuSimd.ZERO_F));
        select(best, getDepthForInterval(a.HalfWidth, vA.X, vB.X, vC.X), xSign, BepuSimd.ZERO_F, BepuSimd.ZERO_F);
        select(best, getDepthForInterval(a.HalfHeight, vA.Y, vB.Y, vC.Y), BepuSimd.ZERO_F, ySign, BepuSimd.ZERO_F);
        select(best, getDepthForInterval(a.HalfLength, vA.Z, vB.Z, vC.Z), BepuSimd.ZERO_F, BepuSimd.ZERO_F, zSign);

        Vector3Wide triNormal = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(ab, ca, triNormal);
        FloatVector triNormalLen = Vector3Wide.Length(triNormal);
        Vector3Wide.Scale(triNormal, BepuSimd.ONE_F.div(triNormalLen.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), triNormal);
        FloatVector triPlaneOff = Vector3Wide.Dot(triNormal, localTriCenter);
        VectorMask<Float> negTri = triPlaneOff.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F);
        FloatVector calTriNX = triNormal.X.blend(triNormal.X.neg(), negTri);
        FloatVector calTriNY = triNormal.Y.blend(triNormal.Y.neg(), negTri);
        FloatVector calTriNZ = triNormal.Z.blend(triNormal.Z.neg(), negTri);
        FloatVector triFaceDepth = triNormal.X.abs().mul(a.HalfWidth)
                .add(triNormal.Y.abs().mul(a.HalfHeight))
                .add(triNormal.Z.abs().mul(a.HalfLength))
                .sub(triPlaneOff.abs());
        select(best, triFaceDepth, calTriNX, calTriNY, calTriNZ);

        IntVector activeLanes = BundleIndexing.CreateMaskForCountInBundle(pairCount);
        FloatVector normalDot = Vector3Wide.Dot(best.Normal, triNormal);
        FloatVector minimumDepth = speculativeMargin.neg();
        FloatVector abLenSq = Vector3Wide.LengthSquared(ab);
        FloatVector caLenSq = Vector3Wide.LengthSquared(ca);
        FloatVector triEpsScale = abLenSq.max(caLenSq).sqrt();
        IntVector nondegenerateMask = Triangle.TriangleWide.ComputeNondegenerateTriangleMask(ab, ca, triNormalLen);
        IntVector allowContacts = nondegenerateMask
                .and(BepuSimd.fromFloatMask(normalDot.compare(jdk.incubator.vector.VectorOperators.GE, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Triangle.TriangleWide.BackfaceNormalDotRejectionThreshold))))
                .and(BepuSimd.fromFloatMask(best.Depth.compare(jdk.incubator.vector.VectorOperators.GE, minimumDepth)))
                .and(activeLanes);
        if (allowContacts.eq(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        Vector3Wide localNormal = best.Normal;
        FloatVector absNX = localNormal.X.abs(), absNY = localNormal.Y.abs(), absNZ = localNormal.Z.abs();
        VectorMask<Float> useAX = absNX.compare(jdk.incubator.vector.VectorOperators.GT, absNY).and(absNX.compare(jdk.incubator.vector.VectorOperators.GT, absNZ));
        VectorMask<Float> useAY = absNY.compare(jdk.incubator.vector.VectorOperators.GT, absNZ).andNot(useAX);
        VectorMask<Float> useAZ = useAX.or(useAY).not();

        VectorMask<Float> negX = localNormal.X.lt(BepuSimd.ZERO_F);
        VectorMask<Float> negY = localNormal.Y.lt(BepuSimd.ZERO_F);
        VectorMask<Float> negZ = localNormal.Z.lt(BepuSimd.ZERO_F);

        Vector3Wide boxTanX = new Vector3Wide(
                BepuSimd.ZERO_F.blend(BepuSimd.ONE_F, useAY.or(useAZ)),
                BepuSimd.ZERO_F,
                BepuSimd.ZERO_F.blend(BepuSimd.ONE_F, useAX));
        Vector3Wide boxTanY = new Vector3Wide(
                BepuSimd.ZERO_F,
                BepuSimd.ZERO_F.blend(BepuSimd.ONE_F, useAX.or(useAZ)),
                BepuSimd.ZERO_F.blend(BepuSimd.ONE_F, useAY));
        Vector3Wide boxFaceNormal = new Vector3Wide(
                BepuSimd.ZERO_F.blend(BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, negX), useAX),
                BepuSimd.ZERO_F.blend(BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, negY), useAY),
                BepuSimd.ZERO_F.blend(BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, negZ), useAZ));

        FloatVector halfExtentX = a.HalfWidth.blend(a.HalfLength, useAX);
        FloatVector halfExtentY = a.HalfHeight.blend(a.HalfLength, useAY);
        FloatVector halfExtentZ = a.HalfLength.blend(a.HalfHeight, useAY).blend(a.HalfWidth, useAX);
        Vector3Wide boxFaceCenter = new Vector3Wide();
        Vector3Wide.Scale(boxFaceNormal, halfExtentZ, boxFaceCenter);

        IntVector localXId = BepuSimd.ZERO_I;
        IntVector localYId = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);
        IntVector localZId = IntVector.broadcast(BepuSimd.INT_SPECIES, 2);
        VectorMask<Integer> useAXI = BepuSimd.toIntMask(BepuSimd.fromFloatMask(useAX));
        VectorMask<Integer> useAYI = BepuSimd.toIntMask(BepuSimd.fromFloatMask(useAY));
        IntVector axisIdTanX = localXId.blend(localZId, useAXI);
        IntVector axisIdTanY = localYId.blend(localZId, useAYI);
        IntVector axisIdNormal = BepuSimd.ZERO_I.blend(localZId, BepuSimd.toIntMask(BepuSimd.fromFloatMask(negZ)))
                .blend(BepuSimd.ZERO_I.blend(localYId, BepuSimd.toIntMask(BepuSimd.fromFloatMask(negY))), useAYI)
                .blend(BepuSimd.ZERO_I.blend(localXId, BepuSimd.toIntMask(BepuSimd.fromFloatMask(negX))), useAXI);

        FloatVector epsilonScale = a.HalfWidth.max(a.HalfHeight.max(a.HalfLength)).min(triEpsScale);

        Vector3Wide triTanX = new Vector3Wide(), triTanY = new Vector3Wide();
        Vector3Wide.Scale(ab, BepuSimd.ONE_F.div(abLenSq.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)).sqrt()), triTanX);
        Vector3Wide.CrossWithoutOverlap(triTanX, triNormal, triTanY);

        ManifoldCandidateHelper.ManifoldCandidate[] candidates = ManifoldCandidateHelper.createArray(6);
        IntVector candidateCount = BepuSimd.ZERO_I;

        Vector3Wide boxOffX = new Vector3Wide(), boxOffY = new Vector3Wide();
        Vector3Wide.Scale(boxTanX, halfExtentX, boxOffX);
        Vector3Wide.Scale(boxTanY, halfExtentY, boxOffY);
        Vector3Wide posX = new Vector3Wide(), negXV = new Vector3Wide();
        Vector3Wide.Add(boxFaceCenter, boxOffX, posX);
        Vector3Wide.Subtract(boxFaceCenter, boxOffX, negXV);
        Vector3Wide bv00 = new Vector3Wide(), bv01 = new Vector3Wide(), bv10 = new Vector3Wide(), bv11 = new Vector3Wide();
        Vector3Wide.Subtract(negXV, boxOffY, bv00);
        Vector3Wide.Add(negXV, boxOffY, bv01);
        Vector3Wide.Subtract(posX, boxOffY, bv10);
        Vector3Wide.Add(posX, boxOffY, bv11);

        // Add box vertices
        VectorMask<Float> validNDot = normalDot.abs().compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
        FloatVector invNormalDot = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE)
                .blend(BepuSimd.ONE_F.div(normalDot.blend(BepuSimd.ONE_F, validNDot.not())), validNDot);
        Vector3Wide abPlaneN = new Vector3Wide(), bcPlaneN = new Vector3Wide(), caPlaneN = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(ab, triNormal, abPlaneN);
        Vector3Wide.CrossWithoutOverlap(bc, triNormal, bcPlaneN);
        Vector3Wide.CrossWithoutOverlap(ca, triNormal, caPlaneN);
        candidateCount = addBoxVertex(vA, vB, bv00, triNormal, localNormal, invNormalDot, abPlaneN, bcPlaneN, caPlaneN, localTriCenter, triTanX, triTanY, axisIdNormal, allowContacts, candidates, candidateCount, pairCount);
        candidateCount = addBoxVertex(vA, vB, bv01, triNormal, localNormal, invNormalDot, abPlaneN, bcPlaneN, caPlaneN, localTriCenter, triTanX, triTanY, axisIdNormal.add(axisIdTanY), allowContacts, candidates, candidateCount, pairCount);
        candidateCount = addBoxVertex(vA, vB, bv10, triNormal, localNormal, invNormalDot, abPlaneN, bcPlaneN, caPlaneN, localTriCenter, triTanX, triTanY, axisIdNormal.add(axisIdTanX), allowContacts, candidates, candidateCount, pairCount);
        candidateCount = addBoxVertex(vA, vB, bv11, triNormal, localNormal, invNormalDot, abPlaneN, bcPlaneN, caPlaneN, localTriCenter, triTanX, triTanY, axisIdNormal.add(axisIdTanX).add(axisIdTanY), allowContacts, candidates, candidateCount, pairCount);

        // Clip triangle edges against box face
        Vector3Wide edgePlaneNX = new Vector3Wide(), edgePlaneNY = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(boxTanY, localNormal, edgePlaneNX);
        Vector3Wide.CrossWithoutOverlap(boxTanX, localNormal, edgePlaneNY);
        IntVector baseId = IntVector.broadcast(BepuSimd.INT_SPECIES, 4);
        candidateCount = clipTriangleEdgeAgainstBoxFace(vA, ab, baseId, bv00, bv11, edgePlaneNX, edgePlaneNY, localTriCenter, triTanX, triTanY, allowContacts, candidates, candidateCount, pairCount);
        candidateCount = clipTriangleEdgeAgainstBoxFace(vB, bc, baseId.add(1), bv00, bv11, edgePlaneNX, edgePlaneNY, localTriCenter, triTanX, triTanY, allowContacts, candidates, candidateCount, pairCount);
        candidateCount = clipTriangleEdgeAgainstBoxFace(vC, ca, baseId.add(2), bv00, bv11, edgePlaneNX, edgePlaneNY, localTriCenter, triTanX, triTanY, allowContacts, candidates, candidateCount, pairCount);

        Vector3Wide faceCenterBToA = new Vector3Wide();
        Vector3Wide.Subtract(boxFaceCenter, localTriCenter, faceCenterBToA);
        FloatVector faceNormalDotNormal = Vector3Wide.Dot(boxFaceNormal, localNormal);
        FloatVector invFaceDot = BepuSimd.ONE_F.div(faceNormalDotNormal.blend(BepuSimd.ONE_F, faceNormalDotNormal.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f))));

        ManifoldCandidateHelper.ReducedContacts reduced = new ManifoldCandidateHelper.ReducedContacts();
        ManifoldCandidateHelper.Reduce(candidates, candidateCount, 6, boxFaceNormal, invFaceDot, faceCenterBToA,
                triTanX, triTanY, epsilonScale, minimumDepth, pairCount, reduced);

        manifold.Contact0Exists = reduced.Contact0Exists;
        manifold.Contact1Exists = reduced.Contact1Exists;
        manifold.Contact2Exists = reduced.Contact2Exists;
        manifold.Contact3Exists = reduced.Contact3Exists;

        Vector3Wide worldTanBX = new Vector3Wide(), worldTanBY = new Vector3Wide(), worldTriCenter = new Vector3Wide();
        Matrix3x3Wide.TransformWithoutOverlap(triTanX, worldRA, worldTanBX);
        Matrix3x3Wide.TransformWithoutOverlap(triTanY, worldRA, worldTanBY);
        Matrix3x3Wide.TransformWithoutOverlap(localTriCenter, worldRA, worldTriCenter);
        Matrix3x3Wide.TransformWithoutOverlap(localNormal, worldRA, manifold.Normal);

        transformContactToManifold(reduced.Contact0, worldTriCenter, worldTanBX, worldTanBY, manifold.OffsetA0);
        transformContactToManifold(reduced.Contact1, worldTriCenter, worldTanBX, worldTanBY, manifold.OffsetA1);
        transformContactToManifold(reduced.Contact2, worldTriCenter, worldTanBX, worldTanBY, manifold.OffsetA2);
        transformContactToManifold(reduced.Contact3, worldTriCenter, worldTanBX, worldTanBY, manifold.OffsetA3);
        manifold.Depth0 = reduced.Contact0.Depth;
        manifold.FeatureId0 = reduced.Contact0.FeatureId;
        manifold.Depth1 = reduced.Contact1.Depth;
        manifold.FeatureId1 = reduced.Contact1.FeatureId;
        manifold.Depth2 = reduced.Contact2.Depth;
        manifold.FeatureId2 = reduced.Contact2.FeatureId;
        manifold.Depth3 = reduced.Contact3.Depth;
        manifold.FeatureId3 = reduced.Contact3.FeatureId;

        IntVector faceFlag = BepuSimd.ZERO_I.blend(
                IntVector.broadcast(BepuSimd.INT_SPECIES, MeshReduction.FaceCollisionFlag),
                BepuSimd.toIntMask(BepuSimd.fromFloatMask(normalDot.compare(jdk.incubator.vector.VectorOperators.GE, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, MeshReduction.MinimumDotForFaceCollision)))));
        manifold.FeatureId0 = manifold.FeatureId0.add(faceFlag);
        return manifold;
    }

    private static final class AxisDepth {
        final Vector3Wide Normal = new Vector3Wide();
        FloatVector Depth = BepuSimd.ZERO_F;
    }
}
