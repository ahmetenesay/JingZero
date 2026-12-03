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
import net.chiretallyn.bepu.physics.collidables.Cylinder;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.DepthRefiner;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Box vs Cylinder.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/BoxCylinderTester.cs}</p>
 */
public final class BoxCylinderTester implements ConvexCollisionTask.IPairTester<Box.BoxWide, Cylinder.CylinderWide, ConvexContactManifoldWide.Convex4ContactManifoldWide> {
    public static void IntersectLineCircle(Vector2Wide linePos, Vector2Wide lineDir, FloatVector radius, CircleIntersection out) {
        FloatVector a = Vector2Wide.Dot(lineDir, lineDir).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 2e-38f));
        FloatVector invA = BepuSimd.ONE_F.div(a);
        FloatVector b = Vector2Wide.Dot(linePos, lineDir);
        FloatVector c = Vector2Wide.Dot(linePos, linePos).sub(radius.mul(radius));
        FloatVector d = b.mul(b).sub(a.mul(c));
        out.Intersected = BepuSimd.fromFloatMask(d.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F));
        FloatVector tOffset = d.max(BepuSimd.ZERO_F).sqrt().mul(invA);
        FloatVector tBase = b.neg().mul(invA);
        out.TMin = tBase.sub(tOffset);
        out.TMax = tBase.add(tOffset);
    }

    public static IntVector AddCandidateForEdge(
            Vector2Wide edgeStart, Vector2Wide edgeOffset, FloatVector tMin, FloatVector tMax,
            IntVector intersected, IntVector edgeId, IntVector allowFeatureContacts, int pairCount,
            ManifoldCandidateHelper.ManifoldCandidate[] candidates, IntVector candidateCount) {
        ManifoldCandidateHelper.ManifoldCandidate cand = new ManifoldCandidateHelper.ManifoldCandidate();
        IntVector allow = intersected.and(allowFeatureContacts);
        cand.FeatureId = edgeId;
        cand.X = edgeStart.X.add(edgeOffset.X.mul(tMin));
        cand.Y = edgeStart.Y.add(edgeOffset.Y.mul(tMin));
        candidateCount = ManifoldCandidateHelper.AddCandidate(candidates, candidateCount, cand,
                allow.and(BepuSimd.fromFloatMask(tMin.lt(tMax).and(tMin.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F)))), pairCount);
        cand.FeatureId = edgeId.add(4);
        cand.X = edgeStart.X.add(edgeOffset.X.mul(tMax));
        cand.Y = edgeStart.Y.add(edgeOffset.Y.mul(tMax));
        return ManifoldCandidateHelper.AddCandidate(candidates, candidateCount, cand,
                allow.and(BepuSimd.fromFloatMask(tMax.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F))), pairCount);
    }

    public static void GenerateInteriorPoints(
            Cylinder.CylinderWide cylinder, Vector3Wide cylLocalNormal, Vector3Wide localClosestOnCyl,
            Vector2Wide[] out4) {
        FloatVector interpMin = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 0.9999f);
        FloatVector invSpan = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1f / 0.00005f);
        FloatVector parallelWeight = cylLocalNormal.Y.abs().sub(interpMin).mul(invSpan).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F);
        FloatVector deepestWeight = BepuSimd.ONE_F.sub(parallelWeight);
        VectorMask<Float> replaceX = localClosestOnCyl.X.abs().compare(jdk.incubator.vector.VectorOperators.GT, localClosestOnCyl.Z.abs());
        VectorMask<Float> replace0 = localClosestOnCyl.X.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F).and(replaceX);
        VectorMask<Float> replace1 = localClosestOnCyl.X.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F).and(replaceX);
        VectorMask<Float> replace2 = localClosestOnCyl.Z.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F).andNot(replaceX);
        VectorMask<Float> replace3 = localClosestOnCyl.Z.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F).andNot(replaceX);
        FloatVector scaledR = parallelWeight.mul(cylinder.Radius);

        out4[0].X = cylinder.Radius.blend(deepestWeight.mul(localClosestOnCyl.X).add(scaledR), replace0);
        out4[0].Y = BepuSimd.ZERO_F.blend(deepestWeight.mul(localClosestOnCyl.Z), replace0);
        out4[1].X = cylinder.Radius.neg().blend(deepestWeight.mul(localClosestOnCyl.X).sub(scaledR), replace1);
        out4[1].Y = BepuSimd.ZERO_F.blend(deepestWeight.mul(localClosestOnCyl.Z), replace1);
        out4[2].X = BepuSimd.ZERO_F.blend(deepestWeight.mul(localClosestOnCyl.X), replace2);
        out4[2].Y = cylinder.Radius.blend(deepestWeight.mul(localClosestOnCyl.Z).add(scaledR), replace2);
        out4[3].X = BepuSimd.ZERO_F.blend(deepestWeight.mul(localClosestOnCyl.X), replace3);
        out4[3].Y = cylinder.Radius.neg().blend(deepestWeight.mul(localClosestOnCyl.Z).sub(scaledR), replace3);
    }

    private static IntVector tryAddInteriorPoint(
            Vector2Wide pt, IntVector featureId,
            Vector2Wide e0010, FloatVector e0010Min, FloatVector e0010Max,
            Vector2Wide e1011, FloatVector e1011Min, FloatVector e1011Max,
            IntVector allowContact, ManifoldCandidateHelper.ManifoldCandidate[] candidates,
            IntVector candidateCount, int pairCount) {
        FloatVector d0 = pt.X.mul(e0010.Y).sub(pt.Y.mul(e0010.X));
        FloatVector d1 = pt.X.mul(e1011.Y).sub(pt.Y.mul(e1011.X));
        IntVector contained = allowContact.and(BepuSimd.fromFloatMask(
                d0.compare(jdk.incubator.vector.VectorOperators.GE, e0010Min).and(d0.compare(jdk.incubator.vector.VectorOperators.LE, e0010Max)).and(d1.compare(jdk.incubator.vector.VectorOperators.GE, e1011Min)).and(d1.compare(jdk.incubator.vector.VectorOperators.LE, e1011Max))));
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
            Box.BoxWide a, Cylinder.CylinderWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex4ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex4ContactManifoldWide();
        Matrix3x3Wide worldRA = new Matrix3x3Wide(), worldRB = new Matrix3x3Wide(), rA = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, worldRA);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, worldRB);
        Matrix3x3Wide.MultiplyByTransposeWithoutOverlap(worldRA, worldRB, rA);
        Vector3Wide localOffsetB = new Vector3Wide(), localOffsetA = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, worldRB, localOffsetB);
        Vector3Wide.Negate(localOffsetB, localOffsetA);

        FloatVector len = Vector3Wide.Length(localOffsetA);
        Vector3Wide localNormal = new Vector3Wide();
        Vector3Wide.Scale(localOffsetA, BepuSimd.ONE_F.div(len.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), localNormal);
        VectorMask<Float> useFallback = len.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
        localNormal.X = localNormal.X.blend(BepuSimd.ZERO_F, useFallback);
        localNormal.Y = localNormal.Y.blend(BepuSimd.ONE_F, useFallback);
        localNormal.Z = localNormal.Z.blend(BepuSimd.ZERO_F, useFallback);

        Box.BoxSupportFinder boxSF = new Box.BoxSupportFinder();
        Cylinder.CylinderSupportFinder cylSF = new Cylinder.CylinderSupportFinder();
        IntVector inactiveLanes = BundleIndexing.CreateTrailingMaskForCountInBundle(pairCount);
        FloatVector depthThreshold = speculativeMargin.neg();
        FloatVector epsilonScale = a.HalfWidth.max(a.HalfHeight.max(a.HalfLength)).min(b.HalfLength.max(b.Radius));

        DepthRefiner.DepthResult dr = new DepthRefiner.DepthResult();
        DepthRefiner.FindMinimumDepth(b, a, localOffsetA, rA, cylSF, boxSF, localNormal, inactiveLanes,
                epsilonScale.mul(1e-6f), depthThreshold, 25, true, dr);
        FloatVector depth = dr.Depth;
        localNormal = dr.RefinedNormal;
        Vector3Wide closestOnB = dr.WitnessOnA;

        inactiveLanes = inactiveLanes.or(BepuSimd.fromFloatMask(depth.lt(depthThreshold)));
        if (inactiveLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        Vector3Wide localNormalInA = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(localNormal, rA, localNormalInA);
        FloatVector absX = localNormalInA.X.abs(), absY = localNormalInA.Y.abs(), absZ = localNormalInA.Z.abs();
        VectorMask<Float> useX = absX.compare(jdk.incubator.vector.VectorOperators.GT, absY).and(absX.compare(jdk.incubator.vector.VectorOperators.GT, absZ));
        VectorMask<Float> useY = absY.compare(jdk.incubator.vector.VectorOperators.GT, absZ).andNot(useX);

        Vector3Wide boxFaceNormal = new Vector3Wide(
                rA.Z.X.blend(rA.X.X, useX).blend(rA.Y.X, useY),
                rA.Z.Y.blend(rA.X.Y, useX).blend(rA.Y.Y, useY),
                rA.Z.Z.blend(rA.X.Z, useX).blend(rA.Y.Z, useY));
        Vector3Wide boxFaceX = new Vector3Wide(
                rA.X.X.blend(rA.Y.X, useX).blend(rA.Z.X, useY),
                rA.X.Y.blend(rA.Y.Y, useX).blend(rA.Z.Y, useY),
                rA.X.Z.blend(rA.Y.Z, useX).blend(rA.Z.Z, useY));
        Vector3Wide boxFaceY = new Vector3Wide(
                rA.Y.X.blend(rA.Z.X, useX).blend(rA.X.X, useY),
                rA.Y.Y.blend(rA.Z.Y, useX).blend(rA.X.Y, useY),
                rA.Y.Z.blend(rA.Z.Z, useX).blend(rA.X.Z, useY));
        VectorMask<Float> negateFace = localNormalInA.Z.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F)
                .andNot(useX.or(useY))
                .or(localNormalInA.Y.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F).and(useY))
                .or(localNormalInA.X.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F).and(useX));
        boxFaceNormal.X = boxFaceNormal.X.blend(boxFaceNormal.X.neg(), negateFace);
        boxFaceNormal.Y = boxFaceNormal.Y.blend(boxFaceNormal.Y.neg(), negateFace);
        boxFaceNormal.Z = boxFaceNormal.Z.blend(boxFaceNormal.Z.neg(), negateFace);
        boxFaceX.X = boxFaceX.X.blend(boxFaceX.X.neg(), negateFace);
        boxFaceX.Y = boxFaceX.Y.blend(boxFaceX.Y.neg(), negateFace);
        boxFaceX.Z = boxFaceX.Z.blend(boxFaceX.Z.neg(), negateFace);
        boxFaceY.X = boxFaceY.X.blend(boxFaceY.X.neg(), negateFace);
        boxFaceY.Y = boxFaceY.Y.blend(boxFaceY.Y.neg(), negateFace);
        boxFaceY.Z = boxFaceY.Z.blend(boxFaceY.Z.neg(), negateFace);

        FloatVector boxFaceHalfW = a.HalfWidth.blend(a.HalfLength, useY).blend(a.HalfHeight, useX);
        FloatVector boxFaceHalfH = a.HalfHeight.blend(a.HalfWidth, useY).blend(a.HalfLength, useX);
        FloatVector boxFaceNormalOff = a.HalfLength.blend(a.HalfHeight, useY).blend(a.HalfWidth, useX);

        Vector3Wide boxFaceCenter = new Vector3Wide(), boxFaceXOff = new Vector3Wide(), boxFaceYOff = new Vector3Wide();
        Vector3Wide.Scale(boxFaceNormal, boxFaceNormalOff, boxFaceCenter);
        Vector3Wide.Add(boxFaceCenter, localOffsetA, boxFaceCenter);
        Vector3Wide.Scale(boxFaceX, boxFaceHalfW, boxFaceXOff);
        Vector3Wide.Scale(boxFaceY, boxFaceHalfH, boxFaceYOff);

        Vector3Wide v00 = new Vector3Wide(), v11 = new Vector3Wide();
        Vector3Wide.Subtract(boxFaceCenter, boxFaceXOff, v00);
        Vector3Wide.Subtract(v00, boxFaceYOff, v00);
        Vector3Wide.Add(boxFaceCenter, boxFaceXOff, v11);
        Vector3Wide.Add(v11, boxFaceYOff, v11);

        FloatVector capCenterBY = b.HalfLength.blend(b.HalfLength.neg(), localNormal.Y.lt(BepuSimd.ZERO_F));
        IntVector useCap = BepuSimd.fromFloatMask(localNormal.Y.abs().compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 0.70710678118f)))
                .and(inactiveLanes.not());

        FloatVector faceNormalDotLocal = Vector3Wide.Dot(boxFaceNormal, localNormal);
        FloatVector invFaceDot = BepuSimd.ONE_F.div(faceNormalDotLocal.blend(BepuSimd.ONE_F, faceNormalDotLocal.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f))));

        if (useCap.lt(BepuSimd.ZERO_I).anyTrue()) {
            ManifoldCandidateHelper.ManifoldCandidate[] candidates = ManifoldCandidateHelper.createArray(12);
            IntVector candidateCount = BepuSimd.ZERO_I;
            FloatVector invLocalNY = BepuSimd.ONE_F.div(localNormal.Y.blend(BepuSimd.ONE_F, localNormal.Y.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f))));
            Vector3Wide v01 = new Vector3Wide(), v10 = new Vector3Wide();
            Vector3Wide.Subtract(boxFaceCenter, boxFaceXOff, v01);
            Vector3Wide.Add(v01, boxFaceYOff, v01);
            Vector3Wide.Add(boxFaceCenter, boxFaceXOff, v10);
            Vector3Wide.Subtract(v10, boxFaceYOff, v10);

            Vector2Wide p00 = new Vector2Wide(), p01 = new Vector2Wide(), p10 = new Vector2Wide(), p11 = new Vector2Wide();
            CylinderPairTester.ProjectOntoCapB(capCenterBY, invLocalNY, localNormal, v00, p00);
            CylinderPairTester.ProjectOntoCapB(capCenterBY, invLocalNY, localNormal, v01, p01);
            CylinderPairTester.ProjectOntoCapB(capCenterBY, invLocalNY, localNormal, v10, p10);
            CylinderPairTester.ProjectOntoCapB(capCenterBY, invLocalNY, localNormal, v11, p11);

            Vector2Wide e0010 = new Vector2Wide(), e1011 = new Vector2Wide(), e1101 = new Vector2Wide(), e0100 = new Vector2Wide();
            Vector2Wide.Subtract(p10, p00, e0010);
            Vector2Wide.Subtract(p11, p10, e1011);
            Vector2Wide.Subtract(p01, p11, e1101);
            Vector2Wide.Subtract(p00, p01, e0100);

            CircleIntersection ci = new CircleIntersection();
            IntersectLineCircle(p00, e0010, b.Radius, ci);
            candidateCount = AddCandidateForEdge(p00, e0010, ci.TMin.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.TMax.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.Intersected, BepuSimd.ZERO_I, useCap, pairCount, candidates, candidateCount);
            IntersectLineCircle(p01, e0100, b.Radius, ci);
            candidateCount = AddCandidateForEdge(p01, e0100, ci.TMin.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.TMax.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.Intersected, IntVector.broadcast(BepuSimd.INT_SPECIES, 1), useCap, pairCount, candidates, candidateCount);
            IntersectLineCircle(p10, e1011, b.Radius, ci);
            candidateCount = AddCandidateForEdge(p10, e1011, ci.TMin.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.TMax.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.Intersected, IntVector.broadcast(BepuSimd.INT_SPECIES, 2), useCap, pairCount, candidates, candidateCount);
            IntersectLineCircle(p11, e1101, b.Radius, ci);
            candidateCount = AddCandidateForEdge(p11, e1101, ci.TMin.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.TMax.max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F), ci.Intersected, IntVector.broadcast(BepuSimd.INT_SPECIES, 3), useCap, pairCount, candidates, candidateCount);

            Vector2Wide[] interiors = {new Vector2Wide(), new Vector2Wide(), new Vector2Wide(), new Vector2Wide()};
            GenerateInteriorPoints(b, localNormal, closestOnB, interiors);
            FloatVector e0010P0 = p00.X.mul(e0010.Y).sub(p00.Y.mul(e0010.X));
            FloatVector e0010P1 = p01.X.mul(e0010.Y).sub(p01.Y.mul(e0010.X));
            FloatVector e1011P0 = p10.X.mul(e1011.Y).sub(p10.Y.mul(e1011.X));
            FloatVector e1011P1 = p00.X.mul(e1011.Y).sub(p00.Y.mul(e1011.X));
            FloatVector e0010Min = e0010P0.min(e0010P1), e0010Max = e0010P0.max(e0010P1);
            FloatVector e1011Min = e1011P0.min(e1011P1), e1011Max = e1011P0.max(e1011P1);
            for (int k = 0; k < 4; ++k) {
                candidateCount = tryAddInteriorPoint(interiors[k], IntVector.broadcast(BepuSimd.INT_SPECIES, 8 + k),
                        e0010, e0010Min, e0010Max, e1011, e1011Min, e1011Max, useCap, candidates, candidateCount, pairCount);
            }

            Vector3Wide capCenterToBox = new Vector3Wide(boxFaceCenter.X, boxFaceCenter.Y.sub(capCenterBY), boxFaceCenter.Z);
            Vector3Wide tanBX = new Vector3Wide(BepuSimd.ONE_F, BepuSimd.ZERO_F, BepuSimd.ZERO_F);
            Vector3Wide tanBY = new Vector3Wide(BepuSimd.ZERO_F, BepuSimd.ZERO_F, BepuSimd.ONE_F);
            ManifoldCandidateHelper.ReducedContacts red = new ManifoldCandidateHelper.ReducedContacts();
            ManifoldCandidateHelper.Reduce(candidates, candidateCount, 12, boxFaceNormal, invFaceDot, capCenterToBox,
                    tanBX, tanBY, epsilonScale, depthThreshold, pairCount, red);
            manifold.Contact0Exists = red.Contact0Exists;
            manifold.Contact1Exists = red.Contact1Exists;
            manifold.Contact2Exists = red.Contact2Exists;
            manifold.Contact3Exists = red.Contact3Exists;

            Vector3Wide lc = new Vector3Wide(), aToLc = new Vector3Wide();
            lc.Y = capCenterBY;
            lc.X = red.Contact0.X;
            lc.Z = red.Contact0.Y;
            Vector3Wide.Add(lc, localOffsetB, aToLc);
            Matrix3x3Wide.TransformWithoutOverlap(aToLc, worldRB, manifold.OffsetA0);
            lc.X = red.Contact1.X;
            lc.Z = red.Contact1.Y;
            Vector3Wide.Add(lc, localOffsetB, aToLc);
            Matrix3x3Wide.TransformWithoutOverlap(aToLc, worldRB, manifold.OffsetA1);
            lc.X = red.Contact2.X;
            lc.Z = red.Contact2.Y;
            Vector3Wide.Add(lc, localOffsetB, aToLc);
            Matrix3x3Wide.TransformWithoutOverlap(aToLc, worldRB, manifold.OffsetA2);
            lc.X = red.Contact3.X;
            lc.Z = red.Contact3.Y;
            Vector3Wide.Add(lc, localOffsetB, aToLc);
            Matrix3x3Wide.TransformWithoutOverlap(aToLc, worldRB, manifold.OffsetA3);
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
            Vector3Wide edgeNX = new Vector3Wide(), edgeNY = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(boxFaceX, localNormal, edgeNX);
            Vector3Wide.CrossWithoutOverlap(boxFaceY, localNormal, edgeNY);
            VectorMask<Float> xInvalid = edgeNX.Y.eq(BepuSimd.ZERO_F);
            VectorMask<Float> yInvalid = edgeNY.Y.eq(BepuSimd.ZERO_F);
            FloatVector xDen = BepuSimd.NEG_ONE_F.div(edgeNX.Y.blend(BepuSimd.ONE_F, xInvalid));
            FloatVector yDen = BepuSimd.NEG_ONE_F.div(edgeNY.Y.blend(BepuSimd.ONE_F, yInvalid));
            FloatVector invENXLenSq = BepuSimd.ONE_F.div(Vector3Wide.LengthSquared(edgeNX).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)));
            FloatVector invENYLenSq = BepuSimd.ONE_F.div(Vector3Wide.LengthSquared(edgeNY).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)));

            Vector3Wide v00ToSide = new Vector3Wide(closestOnB.X.sub(v00.X), v00.Y.neg(), closestOnB.Z.sub(v00.Z));
            Vector3Wide v11ToSide = new Vector3Wide(closestOnB.X.sub(v11.X), v11.Y.neg(), closestOnB.Z.sub(v11.Z));
            FloatVector tX0 = Vector3Wide.Dot(edgeNX, v00ToSide).mul(xDen);
            FloatVector tX1 = Vector3Wide.Dot(edgeNX, v11ToSide).mul(xDen);
            FloatVector tY0 = Vector3Wide.Dot(edgeNY, v00ToSide).mul(yDen);
            FloatVector tY1 = Vector3Wide.Dot(edgeNY, v11ToSide).mul(yDen);

            float lower = 0.01f * 0.01f, upper = 0.02f * 0.02f;
            float invSpan = 1f / (upper - lower);
            FloatVector interpMin = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, upper);
            FloatVector unrestrictX = interpMin.sub(edgeNX.Y.mul(edgeNX.Y).mul(invENXLenSq)).mul(invSpan).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F);
            FloatVector unrestrictY = interpMin.sub(edgeNY.Y.mul(edgeNY.Y).mul(invENYLenSq)).mul(invSpan).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F);
            FloatVector regX = BepuSimd.ONE_F.sub(unrestrictX);
            FloatVector regY = BepuSimd.ONE_F.sub(unrestrictY);
            FloatVector negHalf = b.HalfLength.neg();
            FloatVector minVal = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
            FloatVector maxVal = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE);
            FloatVector tXMin = unrestrictX.mul(negHalf).add(regX.mul(tX0.min(tX1))).blend(minVal, xInvalid);
            FloatVector tXMax = unrestrictX.mul(b.HalfLength).add(regX.mul(tX0.max(tX1))).blend(maxVal, xInvalid);
            FloatVector tYMin = unrestrictY.mul(negHalf).add(regY.mul(tY0.min(tY1))).blend(minVal, yInvalid);
            FloatVector tYMax = unrestrictY.mul(b.HalfLength).add(regY.mul(tY0.max(tY1))).blend(maxVal, yInvalid);

            FloatVector tMax = tXMax.min(tYMax).max(negHalf).min(b.HalfLength);
            FloatVector tMin = tXMin.max(tYMin).max(negHalf).min(b.HalfLength);

            Vector3Wide lc0 = new Vector3Wide(closestOnB.X, tMin, closestOnB.Z);
            Vector3Wide lc1 = new Vector3Wide(closestOnB.X, tMax, closestOnB.Z);
            Vector3Wide c0 = new Vector3Wide(), c1 = new Vector3Wide();
            Matrix3x3Wide.TransformWithoutOverlap(lc0, worldRB, c0);
            Vector3Wide.Add(c0, offsetB, c0);
            Matrix3x3Wide.TransformWithoutOverlap(lc1, worldRB, c1);
            Vector3Wide.Add(c1, offsetB, c1);

            VectorMask<Float> useSideF = BepuSimd.toFloatMask(useSide);
            VectorMask<Integer> useSideI = BepuSimd.toIntMask(useSide);
            manifold.OffsetA0.X = manifold.OffsetA0.X.blend(c0.X, useSideF);
            manifold.OffsetA0.Y = manifold.OffsetA0.Y.blend(c0.Y, useSideF);
            manifold.OffsetA0.Z = manifold.OffsetA0.Z.blend(c0.Z, useSideF);
            manifold.OffsetA1.X = manifold.OffsetA1.X.blend(c1.X, useSideF);
            manifold.OffsetA1.Y = manifold.OffsetA1.Y.blend(c1.Y, useSideF);
            manifold.OffsetA1.Z = manifold.OffsetA1.Z.blend(c1.Z, useSideF);
            manifold.FeatureId0 = manifold.FeatureId0.blend(BepuSimd.ZERO_I, useSideI);
            manifold.FeatureId1 = manifold.FeatureId1.blend(IntVector.broadcast(BepuSimd.INT_SPECIES, 1), useSideI);

            Vector3Wide boxToC0 = new Vector3Wide(), boxToC1 = new Vector3Wide();
            Vector3Wide.Subtract(lc0, boxFaceCenter, boxToC0);
            Vector3Wide.Subtract(lc1, boxFaceCenter, boxToC1);
            FloatVector d0 = Vector3Wide.Dot(boxToC0, boxFaceNormal).mul(invFaceDot);
            FloatVector d1 = Vector3Wide.Dot(boxToC1, boxFaceNormal).mul(invFaceDot);
            manifold.Depth0 = manifold.Depth0.blend(d0, useSideF);
            manifold.Depth1 = manifold.Depth1.blend(d1, useSideF);
            manifold.Contact0Exists = manifold.Contact0Exists.blend(BepuSimd.fromFloatMask(d0.compare(jdk.incubator.vector.VectorOperators.GE, depthThreshold)), useSideI);
            manifold.Contact1Exists = manifold.Contact1Exists.blend(BepuSimd.fromFloatMask(d1.compare(jdk.incubator.vector.VectorOperators.GE, depthThreshold).and(tMax.compare(jdk.incubator.vector.VectorOperators.GT, tMin))), useSideI);
            manifold.Contact2Exists = manifold.Contact2Exists.blend(BepuSimd.ZERO_I, useSideI);
            manifold.Contact3Exists = manifold.Contact3Exists.blend(BepuSimd.ZERO_I, useSideI);
        }

        Matrix3x3Wide.TransformWithoutOverlap(localNormal, worldRB, manifold.Normal);
        return manifold;
    }

    /**
     * Output container for {@link #IntersectLineCircle}.
     */
    public static final class CircleIntersection {
        public FloatVector TMin = BepuSimd.ZERO_F;
        public FloatVector TMax = BepuSimd.ZERO_F;
        public IntVector Intersected = BepuSimd.ZERO_I;
    }
}
