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
import net.chiretallyn.bepu.physics.collidables.Cylinder;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Capsule vs Cylinder.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CapsuleCylinderTester.cs}</p>
 */
public final class CapsuleCylinderTester implements ConvexCollisionTask.IPairTester<Capsule.CapsuleWide, Cylinder.CylinderWide, ConvexContactManifoldWide.Convex2ContactManifoldWide> {
    private static void bounce(
            Vector3Wide lineOrigin, Vector3Wide lineDirection, FloatVector t,
            Cylinder.CylinderWide b, FloatVector radiusSquared,
            Vector3Wide pOut, Vector3Wide clampedOut) {
        pOut.X = lineDirection.X.mul(t).add(lineOrigin.X);
        pOut.Y = lineDirection.Y.mul(t).add(lineOrigin.Y);
        pOut.Z = lineDirection.Z.mul(t).add(lineOrigin.Z);
        FloatVector horizDistSq = pOut.X.mul(pOut.X).add(pOut.Z.mul(pOut.Z));
        VectorMask<Float> needHorizClamp = horizDistSq.compare(jdk.incubator.vector.VectorOperators.GT, radiusSquared);
        FloatVector clampScale = b.Radius.div(horizDistSq.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)).sqrt());
        clampedOut.X = pOut.X.blend(clampScale.mul(pOut.X), needHorizClamp);
        clampedOut.Y = b.HalfLength.neg().max(b.HalfLength.min(pOut.Y));
        clampedOut.Z = pOut.Z.blend(clampScale.mul(pOut.Z), needHorizClamp);
    }

    /**
     * Numerically finds the closest point between a line segment and a cylinder in cylinder-local space.
     *
     * @return the parameter {@code t} along the line segment
     */
    public static FloatVector GetClosestPointBetweenLineSegmentAndCylinder(
            Vector3Wide lineOrigin, Vector3Wide lineDirection, FloatVector halfLength,
            Cylinder.CylinderWide b, IntVector inactiveLanes,
            Vector3Wide offsetFromCylinderToLineSegmentOut) {
        FloatVector min = halfLength.neg();
        FloatVector max = halfLength;
        FloatVector t = BepuSimd.ZERO_F;
        FloatVector radiusSquared = b.Radius.mul(b.Radius);
        FloatVector originDot = Vector3Wide.Dot(lineDirection, lineOrigin);
        FloatVector epsilon = halfLength.mul(1e-7f);
        IntVector laneDeactivated = inactiveLanes;
        Vector3Wide p = new Vector3Wide(), clamped = new Vector3Wide();

        for (int i = 0; i < 12; ++i) {
            bounce(lineOrigin, lineDirection, t, b, radiusSquared, p, clamped);
            FloatVector conservativeNewT = Vector3Wide.Dot(clamped, lineDirection).sub(originDot).min(max).max(min);
            FloatVector change = conservativeNewT.sub(t);
            IntVector laneShouldDeactivate = BepuSimd.fromFloatMask(change.abs().lt(epsilon));
            laneDeactivated = laneDeactivated.or(laneShouldDeactivate);
            if (laneDeactivated.lt(BepuSimd.ZERO_I).allTrue()) {
                break;
            }
            VectorMask<Float> movedUp = change.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F);
            min = min.blend(conservativeNewT, movedUp);
            max = conservativeNewT.blend(max, movedUp);
            FloatVector newT = min.add(max).mul(0.5f);
            t = newT.blend(t, BepuSimd.toFloatMask(laneDeactivated));
        }
        bounce(lineOrigin, lineDirection, t, b, radiusSquared, p, clamped);
        Vector3Wide.Subtract(p, clamped, offsetFromCylinderToLineSegmentOut);
        return t;
    }

    public static void GetClosestPointsBetweenSegments(
            Vector3Wide da, Vector3Wide localOffsetB, FloatVector aHalfLength, FloatVector bHalfLength,
            SegmentClosestResult out) {
        FloatVector daOffsetB = Vector3Wide.Dot(da, localOffsetB);
        FloatVector dbOffsetB = localOffsetB.Y;
        FloatVector dadb = da.Y;
        FloatVector eps15 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f);
        FloatVector ta = daOffsetB.sub(dbOffsetB.mul(dadb))
                .div(BepuSimd.ONE_F.sub(dadb.mul(dadb)).max(eps15));
        FloatVector tb = ta.mul(dadb).sub(dbOffsetB);

        FloatVector absdadb = dadb.abs();
        FloatVector bOntoAOffset = bHalfLength.mul(absdadb);
        FloatVector aOntoBOffset = aHalfLength.mul(absdadb);
        FloatVector negAHalf = aHalfLength.neg();
        FloatVector negBHalf = bHalfLength.neg();
        out.TaMin = negAHalf.max(aHalfLength.min(daOffsetB.sub(bOntoAOffset)));
        out.TaMax = aHalfLength.min(negAHalf.max(daOffsetB.add(bOntoAOffset)));
        out.TbMin = negBHalf.max(bHalfLength.min(aOntoBOffset.neg().sub(dbOffsetB)));
        out.TbMax = bHalfLength.min(negBHalf.max(aOntoBOffset.sub(dbOffsetB)));
        out.Ta = ta.max(out.TaMin).min(out.TaMax);
        out.Tb = tb.max(out.TbMin).min(out.TbMax);
    }

    public static void GetContactIntervalBetweenSegments(
            FloatVector aHalfLength, FloatVector bHalfLength, Vector3Wide axisA, Vector3Wide localNormal,
            FloatVector inverseHorizontalNormalLengthSquaredB, Vector3Wide offsetB,
            FloatVector[] minMaxOut) {
        SegmentClosestResult seg = new SegmentClosestResult();
        GetClosestPointsBetweenSegments(axisA, offsetB, aHalfLength, bHalfLength, seg);

        FloatVector dot = axisA.X.mul(localNormal.Z).sub(axisA.Z.mul(localNormal.X));
        FloatVector squaredAngle = dot.mul(dot).mul(inverseHorizontalNormalLengthSquaredB);

        float lowerThreshold = 0.02f * 0.02f;
        float upperThreshold = 0.15f * 0.15f;
        float invSpan = 1f / (upperThreshold - lowerThreshold);
        FloatVector intervalWeight = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, upperThreshold)
                .sub(squaredAngle).mul(invSpan).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F);
        FloatVector weightedTb = seg.Tb.sub(seg.Tb.mul(intervalWeight));
        minMaxOut[0] = intervalWeight.mul(seg.TbMin).add(weightedTb);
        minMaxOut[1] = intervalWeight.mul(seg.TbMax).add(weightedTb);
    }

    @Override
    public int BatchSize() {
        return 32;
    }

    @Override
    public ConvexContactManifoldWide.Convex2ContactManifoldWide Test(
            Capsule.CapsuleWide a, Cylinder.CylinderWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex2ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex2ContactManifoldWide();
        Matrix3x3Wide worldRA = new Matrix3x3Wide(), worldRB = new Matrix3x3Wide(), rA = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, worldRA);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, worldRB);
        Matrix3x3Wide.MultiplyByTransposeWithoutOverlap(worldRA, worldRB, rA);
        Vector3Wide capsuleAxis = rA.Y;
        Vector3Wide localOffsetB = new Vector3Wide(), localOffsetA = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, worldRB, localOffsetB);
        Vector3Wide.Negate(localOffsetB, localOffsetA);

        IntVector inactiveLanes = BundleIndexing.CreateTrailingMaskForCountInBundle(pairCount);
        Vector3Wide localNormal = new Vector3Wide();
        GetClosestPointBetweenLineSegmentAndCylinder(localOffsetA, capsuleAxis, a.HalfLength, b, inactiveLanes, localNormal);
        FloatVector distSq = Vector3Wide.LengthSquared(localNormal);
        VectorMask<Float> internalIntersectedF = distSq.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-12f));
        IntVector internalIntersected = BepuSimd.fromFloatMask(internalIntersectedF);
        FloatVector dist = distSq.sqrt();
        FloatVector safeDist = dist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        Vector3Wide.Scale(localNormal, BepuSimd.ONE_F.div(safeDist), localNormal);
        FloatVector depth = dist.neg().blend(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE), internalIntersectedF);
        FloatVector negativeMargin = speculativeMargin.neg();
        inactiveLanes = inactiveLanes.or(BepuSimd.fromFloatMask(depth.add(a.Radius).lt(negativeMargin)));

        if (internalIntersected.and(inactiveLanes.not()).lt(BepuSimd.ZERO_I).anyTrue()) {
            FloatVector endpointVsCapDepth = b.HalfLength.add(capsuleAxis.Y.mul(a.HalfLength).abs()).sub(localOffsetA.Y.abs());
            VectorMask<Float> useCapDepth = internalIntersectedF.and(endpointVsCapDepth.lt(depth));
            depth = depth.blend(endpointVsCapDepth, useCapDepth);
            localNormal.X = localNormal.X.blend(BepuSimd.ZERO_F, useCapDepth);
            FloatVector capSign = BepuSimd.NEG_ONE_F.blend(BepuSimd.ONE_F, localOffsetA.Y.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F));
            localNormal.Y = localNormal.Y.blend(capSign, useCapDepth);
            localNormal.Z = localNormal.Z.blend(BepuSimd.ZERO_F, useCapDepth);

            SegmentClosestResult seg = new SegmentClosestResult();
            GetClosestPointsBetweenSegments(capsuleAxis, localOffsetB, a.HalfLength, b.HalfLength, seg);
            Vector3Wide closestA = new Vector3Wide(), offset = new Vector3Wide();
            Vector3Wide.Scale(capsuleAxis, seg.Ta, closestA);
            Vector3Wide.Subtract(closestA, localOffsetB, offset);
            offset.Y = offset.Y.sub(seg.Tb);

            FloatVector segDist = Vector3Wide.Length(offset);
            FloatVector safeSegDist = segDist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
            Vector3Wide internalEdgeNormal = new Vector3Wide();
            Vector3Wide.Scale(offset, BepuSimd.ONE_F.div(safeSegDist), internalEdgeNormal);
            VectorMask<Float> useFallback = segDist.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-7f));
            internalEdgeNormal.X = internalEdgeNormal.X.blend(BepuSimd.ONE_F, useFallback);
            internalEdgeNormal.Y = internalEdgeNormal.Y.blend(BepuSimd.ZERO_F, useFallback);
            internalEdgeNormal.Z = internalEdgeNormal.Z.blend(BepuSimd.ZERO_F, useFallback);

            FloatVector centerSep = Vector3Wide.Dot(localOffsetA, internalEdgeNormal);
            FloatVector cylContrib = b.HalfLength.mul(internalEdgeNormal.Y).abs()
                    .add(b.Radius.mul(BepuSimd.ONE_F.sub(internalEdgeNormal.Y.mul(internalEdgeNormal.Y)).max(BepuSimd.ZERO_F).sqrt()));
            FloatVector capContrib = Vector3Wide.Dot(capsuleAxis, internalEdgeNormal).abs().mul(a.HalfLength);
            FloatVector internalEdgeDepth = cylContrib.add(capContrib).sub(centerSep);

            VectorMask<Float> useInternalEdge = internalIntersectedF.and(internalEdgeDepth.lt(depth));
            depth = depth.blend(internalEdgeDepth, useInternalEdge);
            localNormal.X = localNormal.X.blend(internalEdgeNormal.X, useInternalEdge);
            localNormal.Y = localNormal.Y.blend(internalEdgeNormal.Y, useInternalEdge);
            localNormal.Z = localNormal.Z.blend(internalEdgeNormal.Z, useInternalEdge);
        }

        depth = depth.add(a.Radius);
        inactiveLanes = inactiveLanes.or(BepuSimd.fromFloatMask(depth.lt(negativeMargin)));
        if (inactiveLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        IntVector useCapContacts = BepuSimd.fromFloatMask(
                        localNormal.Y.abs().compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 0.70710678118f)))
                .and(inactiveLanes.not());

        FloatVector horizLenSq = localNormal.X.mul(localNormal.X).add(localNormal.Z.mul(localNormal.Z))
                .max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        FloatVector invHorizLenSq = BepuSimd.ONE_F.div(horizLenSq);
        FloatVector scale = b.Radius.mul(invHorizLenSq.sqrt());
        FloatVector cylSegOffX = localNormal.X.mul(scale);
        FloatVector cylSegOffZ = localNormal.Z.mul(scale);
        Vector3Wide aToSideCenter = new Vector3Wide(
                localOffsetB.X.add(cylSegOffX),
                localOffsetB.Y,
                localOffsetB.Z.add(cylSegOffZ));
        FloatVector[] minMax = new FloatVector[2];
        GetContactIntervalBetweenSegments(a.HalfLength, b.HalfLength, capsuleAxis, localNormal, invHorizLenSq, aToSideCenter, minMax);
        FloatVector contactTMin = minMax[0];
        FloatVector contactTMax = minMax[1];

        Vector3Wide contact0 = new Vector3Wide(cylSegOffX, contactTMin, cylSegOffZ);
        Vector3Wide contact1 = new Vector3Wide(cylSegOffX, contactTMax, cylSegOffZ);
        IntVector oneI = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);
        IntVector twoI = IntVector.broadcast(BepuSimd.INT_SPECIES, 2);
        IntVector contactCount = twoI.blend(oneI, BepuSimd.toIntMask(
                BepuSimd.fromFloatMask(contactTMax.sub(contactTMin).abs().lt(b.HalfLength.mul(1e-5f)))));

        if (useCapContacts.lt(BepuSimd.ZERO_I).anyTrue()) {
            FloatVector capHeight = b.HalfLength.neg().blend(b.HalfLength, localNormal.Y.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F));
            FloatVector safeNormalY = localNormal.Y.blend(BepuSimd.ONE_F, localNormal.Y.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f)));
            FloatVector invNormalY = BepuSimd.ONE_F.div(safeNormalY);
            Vector3Wide endpointOffset = new Vector3Wide();
            Vector3Wide.Scale(capsuleAxis, a.HalfLength, endpointOffset);

            FloatVector posX = localOffsetA.X.add(endpointOffset.X);
            FloatVector posY = localOffsetA.Y.add(endpointOffset.Y).sub(capHeight);
            FloatVector posZ = localOffsetA.Z.add(endpointOffset.Z);
            FloatVector negX = localOffsetA.X.sub(endpointOffset.X);
            FloatVector negY = localOffsetA.Y.sub(endpointOffset.Y).sub(capHeight);
            FloatVector negZ = localOffsetA.Z.sub(endpointOffset.Z);

            FloatVector tNeg = negY.mul(invNormalY);
            FloatVector tPos = posY.mul(invNormalY);
            FloatVector projNegX = negX.sub(localNormal.X.mul(tNeg));
            FloatVector projNegY = negZ.sub(localNormal.Z.mul(tNeg));
            FloatVector projPosX = posX.sub(localNormal.X.mul(tPos));
            FloatVector projPosY = posZ.sub(localNormal.Z.mul(tPos));

            FloatVector projOffX = projPosX.sub(projNegX);
            FloatVector projOffY = projPosY.sub(projNegY);
            FloatVector coeffC = projNegX.mul(projNegX).add(projNegY.mul(projNegY)).sub(b.Radius.mul(b.Radius));
            FloatVector coeffB = projNegX.mul(projOffX).add(projNegY.mul(projOffY));
            FloatVector coeffA = projOffX.mul(projOffX).add(projOffY.mul(projOffY));
            VectorMask<Float> useFallback = coeffA.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-12f));
            FloatVector invA = BepuSimd.ONE_F.div(coeffA.blend(BepuSimd.ONE_F, useFallback));
            FloatVector tOffset = coeffB.mul(coeffB).sub(coeffA.mul(coeffC)).max(BepuSimd.ZERO_F).sqrt().mul(invA);
            FloatVector tBase = coeffB.neg().mul(invA);
            FloatVector tMin = tBase.sub(tOffset).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F).blend(BepuSimd.ZERO_F, useFallback);
            FloatVector tMax = tBase.add(tOffset).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F).blend(BepuSimd.ZERO_F, useFallback);

            VectorMask<Float> useCapF = BepuSimd.toFloatMask(useCapContacts);
            contact0.X = contact0.X.blend(tMin.mul(projOffX).add(projNegX), useCapF);
            contact0.Y = contact0.Y.blend(capHeight, useCapF);
            contact0.Z = contact0.Z.blend(tMin.mul(projOffY).add(projNegY), useCapF);
            contact1.X = contact1.X.blend(tMax.mul(projOffX).add(projNegX), useCapF);
            contact1.Y = contact1.Y.blend(capHeight, useCapF);
            contact1.Z = contact1.Z.blend(tMax.mul(projOffY).add(projNegY), useCapF);

            IntVector capCount = oneI.blend(twoI, BepuSimd.toIntMask(
                    BepuSimd.fromFloatMask(tMax.sub(tMin).compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-5f)))));
            contactCount = contactCount.blend(capCount, BepuSimd.toIntMask(useCapContacts));
        }

        Vector3Wide capsuleTangent = new Vector3Wide(), faceNormalA = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(localNormal, capsuleAxis, capsuleTangent);
        Vector3Wide.CrossWithoutOverlap(capsuleTangent, capsuleAxis, faceNormalA);
        FloatVector faceNormalADotLocalNormal = Vector3Wide.Dot(faceNormalA, localNormal);
        VectorMask<Float> collapse = faceNormalADotLocalNormal.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-7f));
        FloatVector invFaceDot = BepuSimd.ONE_F.div(faceNormalADotLocalNormal.blend(BepuSimd.ONE_F, collapse));

        Vector3Wide offset0 = new Vector3Wide(), offset1 = new Vector3Wide();
        Vector3Wide.Add(localOffsetB, contact0, offset0);
        Vector3Wide.Add(localOffsetB, contact1, offset1);
        FloatVector t0 = Vector3Wide.Dot(offset0, faceNormalA).mul(invFaceDot);
        FloatVector t1 = Vector3Wide.Dot(offset1, faceNormalA).mul(invFaceDot);
        manifold.Depth0 = a.Radius.add(t0).blend(depth, collapse);
        manifold.Depth1 = a.Radius.add(t1);

        manifold.Contact0Exists = BepuSimd.fromFloatMask(manifold.Depth0.compare(jdk.incubator.vector.VectorOperators.GE, negativeMargin)).and(inactiveLanes.not());
        manifold.Contact1Exists = BepuSimd.fromIntMask(contactCount.eq(twoI))
                .and(BepuSimd.fromFloatMask(collapse.not()))
                .and(BepuSimd.fromFloatMask(manifold.Depth1.compare(jdk.incubator.vector.VectorOperators.GE, negativeMargin)))
                .and(inactiveLanes.not());

        Matrix3x3Wide.TransformWithoutOverlap(localNormal, worldRB, manifold.Normal);
        Matrix3x3Wide.TransformWithoutOverlap(contact0, worldRB, manifold.OffsetA0);
        Matrix3x3Wide.TransformWithoutOverlap(contact1, worldRB, manifold.OffsetA1);
        Vector3Wide.Add(manifold.OffsetA0, offsetB, manifold.OffsetA0);
        Vector3Wide.Add(manifold.OffsetA1, offsetB, manifold.OffsetA1);

        manifold.FeatureId0 = BepuSimd.ZERO_I;
        manifold.FeatureId1 = oneI;
        return manifold;
    }

    /**
     * Output container for {@link #GetClosestPointsBetweenSegments}.
     */
    public static final class SegmentClosestResult {
        public FloatVector Ta = BepuSimd.ZERO_F;
        public FloatVector TaMin = BepuSimd.ZERO_F;
        public FloatVector TaMax = BepuSimd.ZERO_F;
        public FloatVector Tb = BepuSimd.ZERO_F;
        public FloatVector TbMin = BepuSimd.ZERO_F;
        public FloatVector TbMax = BepuSimd.ZERO_F;
    }
}
