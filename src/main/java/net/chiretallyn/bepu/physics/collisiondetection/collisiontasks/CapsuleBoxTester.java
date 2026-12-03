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
import net.chiretallyn.bepu.physics.collidables.Capsule;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Capsule vs Box.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CapsuleBoxTester.cs}</p>
 */
public final class CapsuleBoxTester implements ConvexCollisionTask.IPairTester<Capsule.CapsuleWide, Box.BoxWide, ConvexContactManifoldWide.Convex2ContactManifoldWide> {
    public static void Prepare(
            Capsule.CapsuleWide a, Box.BoxWide b, Vector3Wide offsetB,
            QuaternionWide orientationA, QuaternionWide orientationB,
            PreparedState out) {
        QuaternionWide toLocalB = new QuaternionWide();
        QuaternionWide.Conjugate(orientationB, toLocalB);
        QuaternionWide.TransformWithoutOverlap(offsetB, toLocalB, out.LocalOffsetA);
        Vector3Wide.Negate(out.LocalOffsetA, out.LocalOffsetA);
        QuaternionWide boxLocalOrientationA = new QuaternionWide();
        QuaternionWide.ConcatenateWithoutOverlap(orientationA, toLocalB, boxLocalOrientationA);
        out.CapsuleAxis.copyFrom(QuaternionWide.TransformUnitY(boxLocalOrientationA));

        FloatVector dot = Vector3Wide.Dot(out.LocalOffsetA, out.CapsuleAxis);
        FloatVector clampedDot = a.HalfLength.min(a.HalfLength.neg().max(dot));
        Vector3Wide offsetToCapsuleFromBox = new Vector3Wide();
        Vector3Wide.Scale(out.CapsuleAxis, clampedDot, offsetToCapsuleFromBox);
        Vector3Wide.Subtract(out.LocalOffsetA, offsetToCapsuleFromBox, offsetToCapsuleFromBox);
        out.EdgeCenters.X = b.HalfWidth.blend(b.HalfWidth.neg(), offsetToCapsuleFromBox.X.lt(BepuSimd.ZERO_F));
        out.EdgeCenters.Y = b.HalfHeight.blend(b.HalfHeight.neg(), offsetToCapsuleFromBox.Y.lt(BepuSimd.ZERO_F));
        out.EdgeCenters.Z = b.HalfLength.blend(b.HalfLength.neg(), offsetToCapsuleFromBox.Z.lt(BepuSimd.ZERO_F));
    }

    public static void TestBoxEdge(
            FloatVector offsetAX, FloatVector offsetAY, FloatVector offsetAZ,
            FloatVector capsuleAxisX, FloatVector capsuleAxisY, FloatVector capsuleAxisZ,
            FloatVector capsuleHalfLength, FloatVector boxEdgeCenterX, FloatVector boxEdgeCenterY,
            FloatVector boxHalfWidth, FloatVector boxHalfHeight, FloatVector boxHalfLength,
            EdgeTestResult out) {
        FloatVector abX = boxEdgeCenterX.sub(offsetAX);
        FloatVector abY = boxEdgeCenterY.sub(offsetAY);
        FloatVector daOffsetB = capsuleAxisX.mul(abX).add(capsuleAxisY.mul(abY)).sub(capsuleAxisZ.mul(offsetAZ));
        FloatVector eps15 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f);
        FloatVector ta = daOffsetB.add(offsetAZ.mul(capsuleAxisZ))
                .div(BepuSimd.ONE_F.sub(capsuleAxisZ.mul(capsuleAxisZ)).max(eps15));
        FloatVector tb = ta.mul(capsuleAxisZ).add(offsetAZ);

        FloatVector absdadb = capsuleAxisZ.abs();
        FloatVector bOntoAOffset = boxHalfLength.mul(absdadb);
        FloatVector aOntoBOffset = capsuleHalfLength.mul(absdadb);
        FloatVector negCHalf = capsuleHalfLength.neg();
        FloatVector negBHalf = boxHalfLength.neg();
        FloatVector taMin = negCHalf.max(capsuleHalfLength.min(daOffsetB.sub(bOntoAOffset)));
        FloatVector taMax = capsuleHalfLength.min(negCHalf.max(daOffsetB.add(bOntoAOffset)));
        FloatVector bMin = negBHalf.max(boxHalfLength.min(offsetAZ.sub(aOntoBOffset)));
        FloatVector bMax = boxHalfLength.min(negBHalf.max(offsetAZ.add(aOntoBOffset)));
        ta = ta.max(taMin).min(taMax);
        tb = tb.max(bMin).min(bMax);

        out.ClosestPointOnA.X = ta.mul(capsuleAxisX).add(offsetAX);
        out.ClosestPointOnA.Y = ta.mul(capsuleAxisY).add(offsetAY);
        out.ClosestPointOnA.Z = ta.mul(capsuleAxisZ).add(offsetAZ);
        FloatVector nX = out.ClosestPointOnA.X.sub(boxEdgeCenterX);
        FloatVector nY = out.ClosestPointOnA.Y.sub(boxEdgeCenterY);
        FloatVector nZ = out.ClosestPointOnA.Z.sub(tb);
        FloatVector squaredLength = nX.mul(nX).add(nY.mul(nY)).add(nZ.mul(nZ));

        FloatVector fallbackSquaredLength = capsuleAxisY.mul(capsuleAxisY).add(capsuleAxisX.mul(capsuleAxisX));
        FloatVector epsilon = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f);
        VectorMask<Float> useFallback = squaredLength.lt(epsilon);
        VectorMask<Float> useSecondFallback = useFallback.and(fallbackSquaredLength.lt(epsilon));

        squaredLength = squaredLength.blend(fallbackSquaredLength, useFallback).blend(BepuSimd.ONE_F, useSecondFallback);
        nX = nX.blend(capsuleAxisY.neg(), useFallback).blend(BepuSimd.ONE_F, useSecondFallback);
        nY = nY.blend(capsuleAxisX, useFallback).blend(BepuSimd.ZERO_F, useSecondFallback);
        nZ = nZ.blend(BepuSimd.ZERO_F, useFallback).blend(BepuSimd.ZERO_F, useSecondFallback);

        FloatVector calibrationDot = nX.mul(offsetAX).add(nY.mul(offsetAY)).add(nZ.mul(offsetAZ));
        VectorMask<Float> shouldNegate = calibrationDot.lt(BepuSimd.ZERO_F);
        nX = nX.blend(nX.neg(), shouldNegate);
        nY = nY.blend(nY.neg(), shouldNegate);
        nZ = nZ.blend(nZ.neg(), shouldNegate);

        FloatVector inverseLength = BepuSimd.ONE_F.div(squaredLength.sqrt());
        out.NX = nX.mul(inverseLength);
        out.NY = nY.mul(inverseLength);
        out.NZ = nZ.mul(inverseLength);
        out.TaMin = taMin;
        out.TaMax = taMax;
        out.Ta = ta;
        out.Epsilon = epsilon;
    }

    private static void testAndRefineBoxEdge(
            FloatVector offsetAX, FloatVector offsetAY, FloatVector offsetAZ,
            FloatVector capsuleAxisX, FloatVector capsuleAxisY, FloatVector capsuleAxisZ,
            FloatVector capsuleHalfLength,
            FloatVector boxEdgeCenterX, FloatVector boxEdgeCenterY,
            FloatVector boxHalfWidth, FloatVector boxHalfHeight, FloatVector boxHalfLength,
            EdgeTestResult out) {
        TestBoxEdge(
                offsetAX, offsetAY, offsetAZ,
                capsuleAxisX, capsuleAxisY, capsuleAxisZ,
                capsuleHalfLength, boxEdgeCenterX, boxEdgeCenterY,
                boxHalfWidth, boxHalfHeight, boxHalfLength,
                out);
        FloatVector boxExtreme = out.NX.abs().mul(boxHalfWidth)
                .add(out.NY.abs().mul(boxHalfHeight))
                .add(out.NZ.abs().mul(boxHalfLength));
        FloatVector capsuleExtreme = out.NX.mul(out.ClosestPointOnA.X)
                .add(out.NY.mul(out.ClosestPointOnA.Y))
                .add(out.NZ.mul(out.ClosestPointOnA.Z));
        out.Depth = boxExtreme.sub(capsuleExtreme);
    }

    @Override
    public int BatchSize() {
        return 32;
    }

    @Override
    public ConvexContactManifoldWide.Convex2ContactManifoldWide Test(
            Capsule.CapsuleWide a, Box.BoxWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex2ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex2ContactManifoldWide();
        PreparedState prep = new PreparedState();
        Prepare(a, b, offsetB, orientationA, orientationB, prep);
        Vector3Wide localOffsetA = prep.LocalOffsetA;
        Vector3Wide capsuleAxis = prep.CapsuleAxis;
        Vector3Wide edgeCenters = prep.EdgeCenters;

        EdgeTestResult r = new EdgeTestResult();
        // Swizzle XYZ -> YZX
        testAndRefineBoxEdge(
                localOffsetA.Y, localOffsetA.Z, localOffsetA.X,
                capsuleAxis.Y, capsuleAxis.Z, capsuleAxis.X,
                a.HalfLength, edgeCenters.Y, edgeCenters.Z,
                b.HalfHeight, b.HalfLength, b.HalfWidth, r);
        FloatVector ta = r.Ta;
        FloatVector depth = r.Depth;
        Vector3Wide localNormal = new Vector3Wide(r.NZ, r.NX, r.NY);

        // Swizzle XYZ -> ZXY
        testAndRefineBoxEdge(
                localOffsetA.Z, localOffsetA.X, localOffsetA.Y,
                capsuleAxis.Z, capsuleAxis.X, capsuleAxis.Y,
                a.HalfLength, edgeCenters.Z, edgeCenters.X,
                b.HalfLength, b.HalfWidth, b.HalfHeight, r);
        VectorMask<Float> useYEdge = r.Depth.lt(depth);
        ta = ta.blend(r.Ta, useYEdge);
        depth = depth.blend(r.Depth, useYEdge);
        localNormal.X = localNormal.X.blend(r.NY, useYEdge);
        localNormal.Y = localNormal.Y.blend(r.NZ, useYEdge);
        localNormal.Z = localNormal.Z.blend(r.NX, useYEdge);

        // Swizzle XYZ -> XYZ
        testAndRefineBoxEdge(
                localOffsetA.X, localOffsetA.Y, localOffsetA.Z,
                capsuleAxis.X, capsuleAxis.Y, capsuleAxis.Z,
                a.HalfLength, edgeCenters.X, edgeCenters.Y,
                b.HalfWidth, b.HalfHeight, b.HalfLength, r);
        VectorMask<Float> useZEdge = r.Depth.lt(depth);
        ta = ta.blend(r.Ta, useZEdge);
        depth = depth.blend(r.Depth, useZEdge);
        localNormal.X = localNormal.X.blend(r.NX, useZEdge);
        localNormal.Y = localNormal.Y.blend(r.NY, useZEdge);
        localNormal.Z = localNormal.Z.blend(r.NZ, useZEdge);

        // Face X
        FloatVector fxn = BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, localOffsetA.X.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F));
        FloatVector fxDepth = b.HalfWidth.add(capsuleAxis.X.abs().mul(a.HalfLength)).sub(fxn.mul(localOffsetA.X));
        VectorMask<Float> useFX = fxDepth.lt(depth);
        depth = depth.blend(fxDepth, useFX);
        localNormal.X = localNormal.X.blend(fxn, useFX);
        localNormal.Y = localNormal.Y.blend(BepuSimd.ZERO_F, useFX);
        localNormal.Z = localNormal.Z.blend(BepuSimd.ZERO_F, useFX);

        // Face Y
        FloatVector fyn = BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, localOffsetA.Y.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F));
        FloatVector fyDepth = b.HalfHeight.add(capsuleAxis.Y.abs().mul(a.HalfLength)).sub(fyn.mul(localOffsetA.Y));
        VectorMask<Float> useFY = fyDepth.lt(depth);
        depth = depth.blend(fyDepth, useFY);
        localNormal.X = localNormal.X.blend(BepuSimd.ZERO_F, useFY);
        localNormal.Y = localNormal.Y.blend(fyn, useFY);
        localNormal.Z = localNormal.Z.blend(BepuSimd.ZERO_F, useFY);

        // Face Z
        FloatVector fzn = BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, localOffsetA.Z.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F));
        FloatVector fzDepth = b.HalfLength.add(capsuleAxis.Z.abs().mul(a.HalfLength)).sub(fzn.mul(localOffsetA.Z));
        VectorMask<Float> useFZ = fzDepth.lt(depth);
        depth = depth.blend(fzDepth, useFZ);
        localNormal.X = localNormal.X.blend(BepuSimd.ZERO_F, useFZ);
        localNormal.Y = localNormal.Y.blend(BepuSimd.ZERO_F, useFZ);
        localNormal.Z = localNormal.Z.blend(fzn, useFZ);

        FloatVector xDot = localNormal.X.mul(fxn);
        FloatVector yDot = localNormal.Y.mul(fyn);
        FloatVector zDot = localNormal.Z.mul(fzn);
        VectorMask<Float> useX = xDot.compare(jdk.incubator.vector.VectorOperators.GT, yDot.max(zDot));
        VectorMask<Float> useY = yDot.compare(jdk.incubator.vector.VectorOperators.GT, zDot).andNot(useX);
        VectorMask<Float> useZ = useX.not().andNot(useY);

        FloatVector faceNormalDotLocalNormal = zDot.blend(yDot, useY).blend(xDot, useX);
        FloatVector invFaceDot = BepuSimd.ONE_F.div(faceNormalDotLocalNormal.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f)));
        FloatVector capsuleAxisDotFace = capsuleAxis.Z.mul(fzn).blend(capsuleAxis.Y.mul(fyn), useY).blend(capsuleAxis.X.mul(fxn), useX);
        FloatVector capsuleCenterDotFace = localOffsetA.Z.mul(fzn).blend(localOffsetA.Y.mul(fyn), useY).blend(localOffsetA.X.mul(fxn), useX);
        FloatVector facePlaneOffset = b.HalfLength.blend(b.HalfHeight, useY).blend(b.HalfWidth, useX);
        FloatVector tAxis = capsuleAxisDotFace.mul(invFaceDot);
        FloatVector tCenter = capsuleCenterDotFace.sub(facePlaneOffset).mul(invFaceDot);

        Vector3Wide axisOffset = new Vector3Wide(), centerOffset = new Vector3Wide();
        Vector3Wide unprojectedAxis = new Vector3Wide(), unprojectedCenter = new Vector3Wide();
        Vector3Wide.Scale(localNormal, tAxis, axisOffset);
        Vector3Wide.Scale(localNormal, tCenter, centerOffset);
        Vector3Wide.Subtract(capsuleAxis, axisOffset, unprojectedAxis);
        Vector3Wide.Subtract(localOffsetA, centerOffset, unprojectedCenter);

        FloatVector tanAxisX = unprojectedAxis.X.blend(unprojectedAxis.Y, useX);
        FloatVector tanAxisY = unprojectedAxis.Z.blend(unprojectedAxis.Y, useZ);
        FloatVector tanCenterX = unprojectedCenter.X.blend(unprojectedCenter.Y, useX);
        FloatVector tanCenterY = unprojectedCenter.Z.blend(unprojectedCenter.Y, useZ);

        FloatVector epsilonScale = b.HalfWidth.max(b.HalfHeight.max(b.HalfLength)).min(a.HalfLength.max(a.Radius));
        FloatVector epsilon = epsilonScale.mul(1e-3f);
        FloatVector halfExtentX = epsilon.add(b.HalfWidth.blend(b.HalfHeight, useX));
        FloatVector halfExtentY = epsilon.add(b.HalfLength.blend(b.HalfHeight, useZ));

        VectorMask<Float> useFallbackX = tanAxisX.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f));
        VectorMask<Float> useFallbackY = tanAxisY.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f));
        FloatVector safeTanX = tanAxisX.blend(BepuSimd.ONE_F, useFallbackX);
        FloatVector safeTanY = tanAxisY.blend(BepuSimd.ONE_F, useFallbackY);
        FloatVector invAxisX = BepuSimd.NEG_ONE_F.div(safeTanX);
        FloatVector invAxisY = BepuSimd.NEG_ONE_F.div(safeTanY);

        FloatVector tX0 = tanCenterX.sub(halfExtentX).mul(invAxisX);
        FloatVector tX1 = tanCenterX.add(halfExtentX).mul(invAxisX);
        FloatVector tY0 = tanCenterY.sub(halfExtentY).mul(invAxisY);
        FloatVector tY1 = tanCenterY.add(halfExtentY).mul(invAxisY);
        FloatVector minX = tX0.min(tX1);
        FloatVector maxX = tX0.max(tX1);
        FloatVector minY = tY0.min(tY1);
        FloatVector maxY = tY0.max(tY1);

        VectorMask<Float> centerContainedX = tanCenterX.abs().compare(jdk.incubator.vector.VectorOperators.LE, halfExtentX);
        VectorMask<Float> centerContainedY = tanCenterY.abs().compare(jdk.incubator.vector.VectorOperators.LE, halfExtentY);
        FloatVector largeNeg = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
        FloatVector largePos = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE);
        minX = minX.blend(largePos.blend(largeNeg, centerContainedX), useFallbackX);
        maxX = maxX.blend(largeNeg.blend(largePos, centerContainedX), useFallbackX);
        minY = minY.blend(largePos.blend(largeNeg, centerContainedY), useFallbackY);
        maxY = maxY.blend(largeNeg.blend(largePos, centerContainedY), useFallbackY);

        FloatVector faceMin = minX.max(minY);
        FloatVector faceMax = maxX.min(maxY);
        FloatVector negAHalf = a.HalfLength.neg();
        FloatVector tMin = faceMin.min(a.HalfLength).max(negAHalf);
        FloatVector tMax = faceMax.min(a.HalfLength).max(negAHalf);
        VectorMask<Float> faceIntervalExists = faceMax.compare(jdk.incubator.vector.VectorOperators.GE, faceMin);
        tMin = ta.blend(tMin.min(ta), faceIntervalExists);
        tMax = ta.blend(tMax.max(ta), faceIntervalExists);

        FloatVector separationMin = tCenter.add(tAxis.mul(tMin));
        FloatVector separationMax = tCenter.add(tAxis.mul(tMax));
        manifold.Depth0 = a.Radius.sub(separationMin);
        manifold.Depth1 = a.Radius.sub(separationMax);

        Vector3Wide localA0 = new Vector3Wide(), localA1 = new Vector3Wide();
        Vector3Wide.Scale(capsuleAxis, tMin, localA0);
        Vector3Wide.Scale(capsuleAxis, tMax, localA1);

        manifold.FeatureId0 = BepuSimd.ZERO_I;
        manifold.FeatureId1 = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);

        Matrix3x3Wide orientationMatrixB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationB, orientationMatrixB);
        Matrix3x3Wide.TransformWithoutOverlap(localNormal, orientationMatrixB, manifold.Normal);
        Matrix3x3Wide.TransformWithoutOverlap(localA0, orientationMatrixB, manifold.OffsetA0);
        Matrix3x3Wide.TransformWithoutOverlap(localA1, orientationMatrixB, manifold.OffsetA1);

        FloatVector negOffsetFromA0 = manifold.Depth0.mul(0.5f).sub(a.Radius);
        FloatVector negOffsetFromA1 = manifold.Depth1.mul(0.5f).sub(a.Radius);
        Vector3Wide normalPush0 = new Vector3Wide(), normalPush1 = new Vector3Wide();
        Vector3Wide.Scale(manifold.Normal, negOffsetFromA0, normalPush0);
        Vector3Wide.Scale(manifold.Normal, negOffsetFromA1, normalPush1);
        Vector3Wide.Add(manifold.OffsetA0, normalPush0, manifold.OffsetA0);
        Vector3Wide.Add(manifold.OffsetA1, normalPush1, manifold.OffsetA1);

        FloatVector minAcceptedDepth = speculativeMargin.neg();
        manifold.Contact0Exists = BepuSimd.fromFloatMask(manifold.Depth0.compare(jdk.incubator.vector.VectorOperators.GE, minAcceptedDepth));
        manifold.Contact1Exists = BepuSimd.fromFloatMask(
                manifold.Depth1.compare(jdk.incubator.vector.VectorOperators.GE, minAcceptedDepth)
                        .and(tMax.sub(tMin).compare(jdk.incubator.vector.VectorOperators.GT, a.HalfLength.mul(1e-7f))));
        return manifold;
    }

    /**
     * Prepared box-local state for capsule-box collision and distance queries.
     */
    public static final class PreparedState {
        public final Vector3Wide LocalOffsetA = new Vector3Wide();
        public final Vector3Wide CapsuleAxis = new Vector3Wide();
        public final Vector3Wide EdgeCenters = new Vector3Wide();
    }

    /**
     * Output container for {@link #TestBoxEdge}.
     */
    public static final class EdgeTestResult {
        public final Vector3Wide ClosestPointOnA = new Vector3Wide();
        public FloatVector TaMin = BepuSimd.ZERO_F;
        public FloatVector TaMax = BepuSimd.ZERO_F;
        public FloatVector NX = BepuSimd.ZERO_F;
        public FloatVector NY = BepuSimd.ZERO_F;
        public FloatVector NZ = BepuSimd.ZERO_F;
        public FloatVector Ta = BepuSimd.ZERO_F;
        public FloatVector Depth = BepuSimd.ZERO_F;
        public FloatVector Epsilon = BepuSimd.ZERO_F;
    }
}
