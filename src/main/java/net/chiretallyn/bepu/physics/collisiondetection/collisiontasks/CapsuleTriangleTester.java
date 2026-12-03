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
import net.chiretallyn.bepu.physics.collidables.Triangle;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.MeshReduction;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Capsule vs Triangle.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CapsuleTriangleTester.cs}</p>
 */
public final class CapsuleTriangleTester implements ConvexCollisionTask.IPairTester<Capsule.CapsuleWide, Triangle.TriangleWide, ConvexContactManifoldWide.Convex2ContactManifoldWide> {
    private static void testEdge(
            Triangle.TriangleWide triangle, Vector3Wide triangleNormal,
            Vector3Wide edgeStart, Vector3Wide edgeOffset,
            Vector3Wide capsuleCenter, Vector3Wide capsuleAxis, FloatVector capsuleHalfLength,
            EdgeResult out) {
        FloatVector edgeLength = Vector3Wide.Length(edgeOffset);
        FloatVector safeEdgeLen = edgeLength.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        Vector3Wide.Scale(edgeOffset, BepuSimd.ONE_F.div(safeEdgeLen), out.EdgeDirection);

        Vector3Wide offsetB = new Vector3Wide();
        Vector3Wide.Subtract(edgeStart, capsuleCenter, offsetB);
        FloatVector daOffsetB = Vector3Wide.Dot(capsuleAxis, offsetB);
        FloatVector dbOffsetB = Vector3Wide.Dot(out.EdgeDirection, offsetB);
        FloatVector dadb = Vector3Wide.Dot(capsuleAxis, out.EdgeDirection);

        FloatVector eps15 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f);
        FloatVector ta = daOffsetB.sub(dbOffsetB.mul(dadb))
                .div(BepuSimd.ONE_F.sub(dadb.mul(dadb)).max(eps15));
        FloatVector tb = ta.mul(dadb).sub(dbOffsetB);

        FloatVector negHalf = capsuleHalfLength.neg();
        FloatVector ta0 = negHalf.max(capsuleHalfLength.min(daOffsetB));
        FloatVector ta1 = capsuleHalfLength.min(negHalf.max(daOffsetB.add(edgeLength.mul(dadb))));
        FloatVector aMin = ta0.min(ta1);
        FloatVector aMax = ta0.max(ta1);
        FloatVector aOntoBOffset = capsuleHalfLength.mul(dadb.abs());
        out.BMin = BepuSimd.ZERO_F.max(edgeLength.min(aOntoBOffset.neg().sub(dbOffsetB)));
        out.BMax = edgeLength.min(BepuSimd.ZERO_F.max(aOntoBOffset.sub(dbOffsetB)));
        out.Ta = ta.max(aMin).min(aMax);
        out.Tb = tb.max(out.BMin).min(out.BMax);

        Vector3Wide closestOnCapsule = new Vector3Wide(), closestOnEdge = new Vector3Wide();
        Vector3Wide.Scale(capsuleAxis, out.Ta, closestOnCapsule);
        Vector3Wide.Add(closestOnCapsule, capsuleCenter, closestOnCapsule);
        Vector3Wide.Scale(out.EdgeDirection, out.Tb, closestOnEdge);
        Vector3Wide.Add(closestOnEdge, edgeStart, closestOnEdge);

        Vector3Wide.Subtract(closestOnCapsule, closestOnEdge, out.Normal);
        FloatVector normalLenSq = Vector3Wide.LengthSquared(out.Normal);

        Vector3Wide fallbackNormal = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(capsuleAxis, edgeOffset, fallbackNormal);
        FloatVector calDot = Vector3Wide.Dot(fallbackNormal, capsuleCenter);
        VectorMask<Float> negFallback = calDot.lt(BepuSimd.ZERO_F);
        fallbackNormal.X = fallbackNormal.X.blend(fallbackNormal.X.neg(), negFallback);
        fallbackNormal.Y = fallbackNormal.Y.blend(fallbackNormal.Y.neg(), negFallback);
        fallbackNormal.Z = fallbackNormal.Z.blend(fallbackNormal.Z.neg(), negFallback);
        FloatVector fallbackLenSq = Vector3Wide.LengthSquared(fallbackNormal);

        FloatVector eps13 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-13f);
        VectorMask<Float> useFallback = normalLenSq.lt(eps13);
        out.Normal.X = out.Normal.X.blend(fallbackNormal.X, useFallback);
        out.Normal.Y = out.Normal.Y.blend(fallbackNormal.Y, useFallback);
        out.Normal.Z = out.Normal.Z.blend(fallbackNormal.Z, useFallback);
        normalLenSq = normalLenSq.blend(fallbackLenSq, useFallback);

        Vector3Wide secondFallback = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(triangleNormal, edgeOffset, secondFallback);
        FloatVector secondFallbackLenSq = Vector3Wide.LengthSquared(secondFallback);
        VectorMask<Float> useSecondFallback = normalLenSq.lt(eps13);
        out.Normal.X = out.Normal.X.blend(secondFallback.X, useSecondFallback);
        out.Normal.Y = out.Normal.Y.blend(secondFallback.Y, useSecondFallback);
        out.Normal.Z = out.Normal.Z.blend(secondFallback.Z, useSecondFallback);
        normalLenSq = normalLenSq.blend(secondFallbackLenSq, useSecondFallback);

        FloatVector safeLenSq = normalLenSq.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        Vector3Wide.Scale(out.Normal, BepuSimd.ONE_F.div(safeLenSq.sqrt()), out.Normal);

        FloatVector nAxis = Vector3Wide.Dot(capsuleAxis, out.Normal);
        FloatVector nCapsuleCenter = Vector3Wide.Dot(out.Normal, capsuleCenter);
        FloatVector extremeOnCapsule = nCapsuleCenter.sub(nAxis.abs().mul(capsuleHalfLength));
        FloatVector na = Vector3Wide.Dot(triangle.A, out.Normal);
        FloatVector nb = Vector3Wide.Dot(triangle.B, out.Normal);
        FloatVector nc = Vector3Wide.Dot(triangle.C, out.Normal);
        FloatVector extremeOnTriangle = na.max(nb.max(nc));
        out.Depth = extremeOnTriangle.sub(extremeOnCapsule);
    }

    private static void clipAgainstEdgePlane(
            Vector3Wide edgeStart, Vector3Wide edgeOffset, Vector3Wide faceNormal,
            Vector3Wide capsuleCenter, Vector3Wide capsuleAxis, FloatVector[] entryExitOut) {
        Vector3Wide edgePlaneNormal = new Vector3Wide(), edgeToCapsule = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(faceNormal, edgeOffset, edgePlaneNormal);
        Vector3Wide.Subtract(capsuleCenter, edgeStart, edgeToCapsule);
        FloatVector distance = Vector3Wide.Dot(edgeToCapsule, edgePlaneNormal);
        FloatVector velocity = Vector3Wide.Dot(capsuleAxis, edgePlaneNormal);
        VectorMask<Float> velPos = velocity.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F);
        FloatVector t = distance.blend(distance.neg(), velPos)
                .div(velocity.abs().max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f)));
        FloatVector negMax = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
        FloatVector posMax = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE);
        entryExitOut[0] = t.blend(negMax, velPos);
        entryExitOut[1] = posMax.blend(t, velPos);
    }

    @Override
    public int BatchSize() {
        return 32;
    }

    @Override
    public ConvexContactManifoldWide.Convex2ContactManifoldWide Test(
            Capsule.CapsuleWide a, Triangle.TriangleWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex2ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex2ContactManifoldWide();
        Matrix3x3Wide rB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationB, rB);

        Vector3Wide localTriangleCenter = new Vector3Wide();
        Vector3Wide.Add(b.A, b.B, localTriangleCenter);
        Vector3Wide.Add(b.C, localTriangleCenter, localTriangleCenter);
        Vector3Wide.Scale(localTriangleCenter, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1f / 3f), localTriangleCenter);

        Vector3Wide localOffsetB = new Vector3Wide(), localOffsetA = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, rB, localOffsetB);
        Vector3Wide.Add(localOffsetB, localTriangleCenter, localOffsetB);
        Vector3Wide.Negate(localOffsetB, localOffsetA);

        Triangle.TriangleWide triangle = new Triangle.TriangleWide();
        Vector3Wide.Subtract(b.A, localTriangleCenter, triangle.A);
        Vector3Wide.Subtract(b.B, localTriangleCenter, triangle.B);
        Vector3Wide.Subtract(b.C, localTriangleCenter, triangle.C);

        Vector3Wide worldCapsuleAxis = QuaternionWide.TransformUnitY(orientationA);
        Vector3Wide localCapsuleAxis = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(worldCapsuleAxis, rB, localCapsuleAxis);

        Vector3Wide ac = new Vector3Wide(), ab = new Vector3Wide(), acxab = new Vector3Wide();
        Vector3Wide.Subtract(b.C, b.A, ac);
        Vector3Wide.Subtract(b.B, b.A, ab);
        Vector3Wide.CrossWithoutOverlap(ac, ab, acxab);
        FloatVector faceNormalLength = Vector3Wide.Length(acxab);
        Vector3Wide faceNormal = new Vector3Wide();
        Vector3Wide.Scale(acxab, BepuSimd.ONE_F.div(faceNormalLength.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), faceNormal);

        FloatVector nDotAxis = Vector3Wide.Dot(faceNormal, localCapsuleAxis);
        FloatVector capsuleOffsetAlongNormal = Vector3Wide.Dot(faceNormal, localOffsetA);
        FloatVector faceDepth = a.HalfLength.mul(nDotAxis.abs()).sub(capsuleOffsetAlongNormal);

        EdgeResult best = new EdgeResult();
        EdgeResult cand = new EdgeResult();
        testEdge(triangle, faceNormal, triangle.A, ab, localOffsetA, localCapsuleAxis, a.HalfLength, best);
        testEdge(triangle, faceNormal, triangle.A, ac, localOffsetA, localCapsuleAxis, a.HalfLength, cand);

        VectorMask<Float> useAC = cand.Depth.lt(best.Depth);
        best.EdgeDirection.X = best.EdgeDirection.X.blend(cand.EdgeDirection.X, useAC);
        best.EdgeDirection.Y = best.EdgeDirection.Y.blend(cand.EdgeDirection.Y, useAC);
        best.EdgeDirection.Z = best.EdgeDirection.Z.blend(cand.EdgeDirection.Z, useAC);
        best.Normal.X = best.Normal.X.blend(cand.Normal.X, useAC);
        best.Normal.Y = best.Normal.Y.blend(cand.Normal.Y, useAC);
        best.Normal.Z = best.Normal.Z.blend(cand.Normal.Z, useAC);
        best.Ta = best.Ta.blend(cand.Ta, useAC);
        best.Tb = best.Tb.blend(cand.Tb, useAC);
        best.BMin = best.BMin.blend(cand.BMin, useAC);
        best.BMax = best.BMax.blend(cand.BMax, useAC);
        best.Depth = best.Depth.min(cand.Depth);

        Vector3Wide bc = new Vector3Wide();
        Vector3Wide.Subtract(b.C, b.B, bc);
        testEdge(triangle, faceNormal, triangle.B, bc, localOffsetA, localCapsuleAxis, a.HalfLength, cand);
        VectorMask<Float> useBC = cand.Depth.lt(best.Depth);
        Vector3Wide edgeStart = new Vector3Wide(
                triangle.A.X.blend(triangle.B.X, useBC),
                triangle.A.Y.blend(triangle.B.Y, useBC),
                triangle.A.Z.blend(triangle.B.Z, useBC));
        best.EdgeDirection.X = best.EdgeDirection.X.blend(cand.EdgeDirection.X, useBC);
        best.EdgeDirection.Y = best.EdgeDirection.Y.blend(cand.EdgeDirection.Y, useBC);
        best.EdgeDirection.Z = best.EdgeDirection.Z.blend(cand.EdgeDirection.Z, useBC);
        best.Normal.X = best.Normal.X.blend(cand.Normal.X, useBC);
        best.Normal.Y = best.Normal.Y.blend(cand.Normal.Y, useBC);
        best.Normal.Z = best.Normal.Z.blend(cand.Normal.Z, useBC);
        best.Ta = best.Ta.blend(cand.Ta, useBC);
        best.Tb = best.Tb.blend(cand.Tb, useBC);
        best.BMin = best.BMin.blend(cand.BMin, useBC);
        best.BMax = best.BMax.blend(cand.BMax, useBC);
        best.Depth = best.Depth.min(cand.Depth);

        FloatVector depth = best.Depth.min(faceDepth);
        VectorMask<Float> useEdgeF = best.Depth.lt(faceDepth);
        Vector3Wide localNormal = new Vector3Wide(
                faceNormal.X.blend(best.Normal.X, useEdgeF),
                faceNormal.Y.blend(best.Normal.Y, useEdgeF),
                faceNormal.Z.blend(best.Normal.Z, useEdgeF));
        FloatVector localNormalDotFaceNormal = Vector3Wide.Dot(localNormal, faceNormal);
        IntVector collidingWithSolidSide = BepuSimd.fromFloatMask(
                localNormalDotFaceNormal.compare(jdk.incubator.vector.VectorOperators.GE, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Triangle.TriangleWide.BackfaceNormalDotRejectionThreshold)));
        IntVector activeLanes = BundleIndexing.CreateMaskForCountInBundle(pairCount);
        IntVector nondegenerateMask = Triangle.TriangleWide.ComputeNondegenerateTriangleMask(ab, ac, faceNormalLength);
        FloatVector negativeMargin = speculativeMargin.neg();
        IntVector allowContacts = BepuSimd.fromFloatMask(depth.add(a.Radius).compare(jdk.incubator.vector.VectorOperators.GE, negativeMargin))
                .and(activeLanes).and(collidingWithSolidSide).and(nondegenerateMask);
        if (allowContacts.eq(BepuSimd.ZERO_I).allTrue()) {
            manifold.Contact0Exists = BepuSimd.ZERO_I;
            manifold.Contact1Exists = BepuSimd.ZERO_I;
            return manifold;
        }

        Vector3Wide b0 = new Vector3Wide(), b1 = new Vector3Wide();
        IntVector contactCount;
        IntVector useEdge = BepuSimd.fromFloatMask(useEdgeF).and(allowContacts);
        IntVector oneI = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);
        IntVector twoI = IntVector.broadcast(BepuSimd.INT_SPECIES, 2);

        if (useEdge.lt(BepuSimd.ZERO_I).anyTrue()) {
            Vector3Wide planeNormal = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(best.EdgeDirection, best.Normal, planeNormal);
            FloatVector planeNormalLenSq = Vector3Wide.LengthSquared(planeNormal);
            FloatVector numUnsq = Vector3Wide.Dot(localCapsuleAxis, planeNormal);
            VectorMask<Float> smallPlane = planeNormalLenSq.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
            FloatVector squaredAngle = numUnsq.mul(numUnsq)
                    .div(planeNormalLenSq.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)))
                    .blend(BepuSimd.ZERO_F, smallPlane);

            float lowerThreshold = 0.01f * 0.01f;
            float upperThreshold = 0.05f * 0.05f;
            float invSpan = 1f / (upperThreshold - lowerThreshold);
            FloatVector intervalWeight = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, upperThreshold)
                    .sub(squaredAngle).mul(invSpan).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F);
            FloatVector weightedTb = best.Tb.sub(best.Tb.mul(intervalWeight));
            FloatVector bMin = intervalWeight.mul(best.BMin).add(weightedTb);
            FloatVector bMax = intervalWeight.mul(best.BMax).add(weightedTb);

            Vector3Wide.Scale(best.EdgeDirection, bMin, b0);
            Vector3Wide.Add(b0, edgeStart, b0);
            Vector3Wide.Scale(best.EdgeDirection, bMax, b1);
            Vector3Wide.Add(b1, edgeStart, b1);
            IntVector edgeCount = oneI.blend(twoI, BepuSimd.toIntMask(BepuSimd.fromFloatMask(bMax.compare(jdk.incubator.vector.VectorOperators.GT, bMin))));
            contactCount = BepuSimd.ZERO_I.blend(edgeCount, BepuSimd.toIntMask(useEdge));
        } else {
            contactCount = BepuSimd.ZERO_I;
        }

        IntVector needsFaceCheck = BepuSimd.fromIntMask(contactCount.compare(jdk.incubator.vector.VectorOperators.LE, oneI)).and(allowContacts);
        if (needsFaceCheck.lt(BepuSimd.ZERO_I).anyTrue()) {
            FloatVector[] abEE = new FloatVector[2];
            FloatVector[] bcEE = new FloatVector[2];
            FloatVector[] caEE = new FloatVector[2];
            clipAgainstEdgePlane(triangle.A, ab, faceNormal, localOffsetA, localCapsuleAxis, abEE);
            clipAgainstEdgePlane(triangle.B, bc, faceNormal, localOffsetA, localCapsuleAxis, bcEE);
            Vector3Wide ca = new Vector3Wide();
            Vector3Wide.Negate(ac, ca);
            clipAgainstEdgePlane(triangle.A, ca, faceNormal, localOffsetA, localCapsuleAxis, caEE);

            FloatVector triMin = abEE[0].max(bcEE[0].max(caEE[0]));
            FloatVector triMax = abEE[1].min(bcEE[1].min(caEE[1]));
            FloatVector negHalf = a.HalfLength.neg();
            FloatVector overlapMin = triMin.max(negHalf);
            FloatVector overlapMax = triMax.min(a.HalfLength);
            VectorMask<Float> intervalValidForSecond = overlapMax.compare(jdk.incubator.vector.VectorOperators.GE, overlapMin);
            overlapMin = overlapMin.min(a.HalfLength);
            overlapMax = overlapMax.max(negHalf);

            Vector3Wide clippedOnA0 = new Vector3Wide(), toRemoveA0 = new Vector3Wide(), faceCand0 = new Vector3Wide();
            Vector3Wide.Scale(localCapsuleAxis, overlapMin, clippedOnA0);
            Vector3Wide.Add(clippedOnA0, localOffsetA, clippedOnA0);
            FloatVector distAlongNormalA0 = Vector3Wide.Dot(clippedOnA0, faceNormal);
            Vector3Wide.Scale(faceNormal, distAlongNormalA0, toRemoveA0);
            Vector3Wide.Subtract(clippedOnA0, toRemoveA0, faceCand0);

            Vector3Wide clippedOnA1 = new Vector3Wide(), toRemoveA1 = new Vector3Wide(), faceCand1 = new Vector3Wide();
            Vector3Wide.Scale(localCapsuleAxis, overlapMax, clippedOnA1);
            Vector3Wide.Add(clippedOnA1, localOffsetA, clippedOnA1);
            FloatVector distAlongNormalA1 = Vector3Wide.Dot(clippedOnA1, faceNormal);
            Vector3Wide.Scale(faceNormal, distAlongNormalA1, toRemoveA1);
            Vector3Wide.Subtract(clippedOnA1, toRemoveA1, faceCand1);

            IntVector useFaceContacts = BepuSimd.fromIntMask(contactCount.eq(BepuSimd.ZERO_I))
                    .and(BepuSimd.fromFloatMask(capsuleOffsetAlongNormal.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F)));
            VectorMask<Float> useFaceF = BepuSimd.toFloatMask(useFaceContacts);
            b0.X = b0.X.blend(faceCand0.X, useFaceF);
            b0.Y = b0.Y.blend(faceCand0.Y, useFaceF);
            b0.Z = b0.Z.blend(faceCand0.Z, useFaceF);
            b1.X = b1.X.blend(faceCand1.X, useFaceF);
            b1.Y = b1.Y.blend(faceCand1.Y, useFaceF);
            b1.Z = b1.Z.blend(faceCand1.Z, useFaceF);
            contactCount = contactCount.blend(twoI, BepuSimd.toIntMask(useFaceContacts));

            VectorMask<Float> useFace1ForSecond = overlapMax.sub(best.Ta).abs().compare(jdk.incubator.vector.VectorOperators.GT, overlapMin.sub(best.Ta).abs());
            Vector3Wide secondCand = new Vector3Wide(
                    faceCand0.X.blend(faceCand1.X, useFace1ForSecond),
                    faceCand0.Y.blend(faceCand1.Y, useFace1ForSecond),
                    faceCand0.Z.blend(faceCand1.Z, useFace1ForSecond));
            FloatVector secondDist = distAlongNormalA0.blend(distAlongNormalA1, useFace1ForSecond);
            IntVector useCandSecond = BepuSimd.fromFloatMask(intervalValidForSecond)
                    .and(BepuSimd.fromIntMask(contactCount.eq(oneI)))
                    .and(BepuSimd.fromFloatMask(secondDist.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F)));
            VectorMask<Float> useCandSecondF = BepuSimd.toFloatMask(useCandSecond);
            b1.X = b1.X.blend(secondCand.X, useCandSecondF);
            b1.Y = b1.Y.blend(secondCand.Y, useCandSecondF);
            b1.Z = b1.Z.blend(secondCand.Z, useCandSecondF);
            contactCount = contactCount.blend(twoI, BepuSimd.toIntMask(useCandSecond));
        }

        Vector3Wide capsuleTangent = new Vector3Wide(), faceNormalA = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(localNormal, localCapsuleAxis, capsuleTangent);
        Vector3Wide.CrossWithoutOverlap(capsuleTangent, localCapsuleAxis, faceNormalA);
        FloatVector faceNormalADotLocalNormal = Vector3Wide.Dot(faceNormalA, localNormal);
        VectorMask<Float> collapse = faceNormalADotLocalNormal.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-7f));
        FloatVector safeDenom = faceNormalADotLocalNormal.blend(BepuSimd.ONE_F, collapse);
        FloatVector invFaceNormalADot = BepuSimd.ONE_F.div(safeDenom);

        Vector3Wide offset0 = new Vector3Wide(), offset1 = new Vector3Wide();
        Vector3Wide.Add(localOffsetB, b0, offset0);
        Vector3Wide.Add(localOffsetB, b1, offset1);
        FloatVector t0 = Vector3Wide.Dot(offset0, faceNormalA).mul(invFaceNormalADot);
        FloatVector t1 = Vector3Wide.Dot(offset1, faceNormalA).mul(invFaceNormalADot);
        manifold.Depth0 = a.Radius.add(t0).blend(a.Radius.add(depth), collapse);
        manifold.Depth1 = a.Radius.add(t1);

        contactCount = BepuSimd.ZERO_I.blend(contactCount, BepuSimd.toIntMask(collidingWithSolidSide));
        manifold.Contact0Exists = allowContacts
                .and(BepuSimd.fromIntMask(contactCount.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_I)))
                .and(BepuSimd.fromFloatMask(manifold.Depth0.compare(jdk.incubator.vector.VectorOperators.GT, negativeMargin)));
        manifold.Contact1Exists = allowContacts
                .and(BepuSimd.fromIntMask(contactCount.eq(twoI)).and(BepuSimd.fromFloatMask(collapse.not())))
                .and(BepuSimd.fromFloatMask(manifold.Depth1.compare(jdk.incubator.vector.VectorOperators.GT, negativeMargin)));

        Vector3Wide localOffsetA0 = new Vector3Wide(), localOffsetA1 = new Vector3Wide();
        Vector3Wide.Subtract(b0, localOffsetA, localOffsetA0);
        Vector3Wide.Subtract(b1, localOffsetA, localOffsetA1);
        FloatVector ta0 = Vector3Wide.Dot(localOffsetA0, localCapsuleAxis);
        FloatVector ta1 = Vector3Wide.Dot(localOffsetA1, localCapsuleAxis);
        VectorMask<Integer> flipFeatureIds = BepuSimd.toIntMask(BepuSimd.fromFloatMask(ta1.lt(ta0)));
        manifold.FeatureId0 = BepuSimd.ZERO_I.blend(oneI, flipFeatureIds);
        manifold.FeatureId1 = oneI.blend(BepuSimd.ZERO_I, flipFeatureIds);

        IntVector faceFlag = BepuSimd.ZERO_I.blend(
                IntVector.broadcast(BepuSimd.INT_SPECIES, MeshReduction.FaceCollisionFlag),
                BepuSimd.toIntMask(BepuSimd.fromFloatMask(
                        localNormalDotFaceNormal.compare(jdk.incubator.vector.VectorOperators.GE, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, MeshReduction.MinimumDotForFaceCollision)))));
        manifold.FeatureId0 = manifold.FeatureId0.add(faceFlag);

        Matrix3x3Wide.TransformWithoutOverlap(localOffsetA0, rB, manifold.OffsetA0);
        Matrix3x3Wide.TransformWithoutOverlap(localOffsetA1, rB, manifold.OffsetA1);
        Matrix3x3Wide.TransformWithoutOverlap(localNormal, rB, manifold.Normal);
        return manifold;
    }

    private static final class EdgeResult {
        final Vector3Wide EdgeDirection = new Vector3Wide();
        final Vector3Wide Normal = new Vector3Wide();
        FloatVector Ta = BepuSimd.ZERO_F;
        FloatVector Tb = BepuSimd.ZERO_F;
        FloatVector BMin = BepuSimd.ZERO_F;
        FloatVector BMax = BepuSimd.ZERO_F;
        FloatVector Depth = BepuSimd.ZERO_F;
    }
}
