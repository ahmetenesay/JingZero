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
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.DepthRefiner;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Cylinder vs Cylinder.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CylinderPairTester.cs}</p>
 */
public final class CylinderPairTester implements ConvexCollisionTask.IPairTester<Cylinder.CylinderWide, Cylinder.CylinderWide, ConvexContactManifoldWide.Convex4ContactManifoldWide> {
    private static void projectOntoCapA(FloatVector capCenterBY, Vector3Wide capCenterA, Matrix3x3Wide rA,
                                        FloatVector invNDotAY, Vector3Wide localNormal, Vector2Wide pt, Vector2Wide out) {
        projectOntoCapA(capCenterA, rA, invNDotAY, localNormal, new Vector3Wide(pt.X, capCenterBY, pt.Y), out);
    }

    private static void projectOntoCapA(Vector3Wide capCenterA, Matrix3x3Wide rA,
                                        FloatVector invNDotAY, Vector3Wide localNormal, Vector3Wide pt, Vector2Wide out) {
        Vector3Wide toCenter = new Vector3Wide(), projOff = new Vector3Wide(), projPt = new Vector3Wide(), fromCenter = new Vector3Wide();
        Vector3Wide.Subtract(capCenterA, pt, toCenter);
        FloatVector tBOnA = Vector3Wide.Dot(toCenter, rA.Y).mul(invNDotAY);
        Vector3Wide.Scale(localNormal, tBOnA, projOff);
        Vector3Wide.Add(pt, projOff, projPt);
        Vector3Wide.Subtract(projPt, capCenterA, fromCenter);
        out.X = Vector3Wide.Dot(fromCenter, rA.X);
        out.Y = Vector3Wide.Dot(fromCenter, rA.Z);
    }

    public static void ProjectOntoCapB(FloatVector capCenterBY, FloatVector invLocalNormalY,
                                       Vector3Wide localNormal, Vector3Wide pt, Vector2Wide out) {
        FloatVector tAOnB = pt.Y.sub(capCenterBY).mul(invLocalNormalY);
        out.X = pt.X.sub(localNormal.X.mul(tAOnB));
        out.Y = pt.Z.sub(localNormal.Z.mul(tAOnB));
    }

    private static void intersectLineCircle(Vector2Wide pos, Vector2Wide dir, FloatVector radius, FloatVector[] out) {
        FloatVector a = Vector2Wide.Dot(dir, dir);
        VectorMask<Float> useFallback = a.abs().lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-12f));
        FloatVector invA = BepuSimd.ONE_F.div(a.blend(BepuSimd.ONE_F, useFallback));
        FloatVector b = Vector2Wide.Dot(pos, dir);
        FloatVector c = Vector2Wide.Dot(pos, pos).sub(radius.mul(radius));
        FloatVector tOffset = b.mul(b).sub(a.mul(c)).max(BepuSimd.ZERO_F).sqrt().mul(invA);
        FloatVector tBase = b.neg().mul(invA);
        out[0] = tBase.sub(tOffset).blend(tBase, useFallback);
        out[1] = tBase.add(tOffset).blend(tBase, useFallback);
    }

    private static IntVector transformContact(
            Vector3Wide contact, Vector3Wide featurePosA, Vector3Wide featureNormalA, FloatVector invFeatureDot,
            Vector3Wide localOffsetB, Matrix3x3Wide oriB, FloatVector negSpecMargin,
            Vector3Wide aToContactOut, FloatVector[] depthOut, IntVector contactExists) {
        Vector3Wide featureOffset = new Vector3Wide(), localAToContact = new Vector3Wide();
        Vector3Wide.Subtract(contact, featurePosA, featureOffset);
        FloatVector depth = Vector3Wide.Dot(featureOffset, featureNormalA).mul(invFeatureDot);
        depthOut[0] = depth;
        Vector3Wide.Add(contact, localOffsetB, localAToContact);
        Matrix3x3Wide.TransformWithoutOverlap(localAToContact, oriB, aToContactOut);
        return contactExists.and(BepuSimd.fromFloatMask(depth.compare(jdk.incubator.vector.VectorOperators.GE, negSpecMargin)));
    }

    @Override
    public int BatchSize() {
        return 16;
    }

    @Override
    public ConvexContactManifoldWide.Convex4ContactManifoldWide Test(
            Cylinder.CylinderWide a, Cylinder.CylinderWide b, FloatVector speculativeMargin,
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
        VectorMask<Float> useInitFallback = len.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
        localNormal.X = localNormal.X.blend(BepuSimd.ZERO_F, useInitFallback);
        localNormal.Y = localNormal.Y.blend(BepuSimd.ONE_F, useInitFallback);
        localNormal.Z = localNormal.Z.blend(BepuSimd.ZERO_F, useInitFallback);

        Cylinder.CylinderSupportFinder sf = new Cylinder.CylinderSupportFinder();
        IntVector inactiveLanes = BundleIndexing.CreateTrailingMaskForCountInBundle(pairCount);
        FloatVector depthThreshold = speculativeMargin.neg();
        FloatVector epsilonScale = a.HalfLength.max(a.Radius).min(b.HalfLength.max(b.Radius));

        DepthRefiner.DepthResult dr = new DepthRefiner.DepthResult();
        DepthRefiner.FindMinimumDepth(b, a, localOffsetA, rA, sf, sf, localNormal, inactiveLanes,
                epsilonScale.mul(1e-6f), depthThreshold, 25, true, dr);
        FloatVector depth = dr.Depth;
        localNormal = dr.RefinedNormal;
        Vector3Wide closestOnB = dr.WitnessOnA;

        inactiveLanes = inactiveLanes.or(BepuSimd.fromFloatMask(depth.lt(depthThreshold)));
        if (inactiveLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            return manifold;
        }

        FloatVector nDotAY = Vector3Wide.Dot(rA.Y, localNormal);
        FloatVector eps15 = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f);
        FloatVector invNDotAY = BepuSimd.ONE_F.div(nDotAY.blend(BepuSimd.ONE_F, nDotAY.abs().lt(eps15)));
        FloatVector invLocalNY = BepuSimd.ONE_F.div(localNormal.Y.blend(BepuSimd.ONE_F, localNormal.Y.abs().lt(eps15)));

        Vector3Wide capCenterA = new Vector3Wide();
        Vector3Wide.Scale(rA.Y, a.HalfLength.blend(a.HalfLength.neg(), nDotAY.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F)), capCenterA);
        Vector3Wide.Add(capCenterA, localOffsetA, capCenterA);
        FloatVector capCenterBY = b.HalfLength.blend(b.HalfLength.neg(), localNormal.Y.lt(BepuSimd.ZERO_F));

        FloatVector capThreshold = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 0.70710678118f);
        IntVector useCapA = BepuSimd.fromFloatMask(nDotAY.abs().compare(jdk.incubator.vector.VectorOperators.GT, capThreshold));
        IntVector useCapB = BepuSimd.fromFloatMask(localNormal.Y.abs().compare(jdk.incubator.vector.VectorOperators.GT, capThreshold));
        Vector3Wide contact0 = new Vector3Wide(), contact1 = new Vector3Wide(), contact2 = new Vector3Wide(), contact3 = new Vector3Wide();
        IntVector useCapCap = useCapA.and(useCapB).and(inactiveLanes.not());

        Vector3Wide bToAOff = new Vector3Wide(), extremeA = new Vector3Wide(), extremeAHoriz = new Vector3Wide(), toRemove = new Vector3Wide();
        Vector3Wide.Scale(localNormal, depth.neg(), bToAOff);
        Vector3Wide.Add(closestOnB, bToAOff, extremeA);
        Vector3Wide.Subtract(extremeA, localOffsetA, extremeAHoriz);
        Vector3Wide.Scale(rA.Y, Vector3Wide.Dot(extremeAHoriz, rA.Y), toRemove);
        Vector3Wide.Subtract(extremeAHoriz, toRemove, extremeAHoriz);
        Vector2Wide extremeB = new Vector2Wide(closestOnB.X, closestOnB.Z);

        VectorMask<Float> useNeg = nDotAY.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F);
        Vector3Wide capFeatureNormalA = new Vector3Wide(
                rA.Y.X.blend(rA.Y.X.neg(), useNeg),
                rA.Y.Y.blend(rA.Y.Y.neg(), useNeg),
                rA.Y.Z.blend(rA.Y.Z.neg(), useNeg));
        Vector3Wide featureNormalA = new Vector3Wide(capFeatureNormalA.X, capFeatureNormalA.Y, capFeatureNormalA.Z);
        Vector3Wide featurePositionA = new Vector3Wide(capCenterA.X, capCenterA.Y, capCenterA.Z);

        if (useCapCap.lt(BepuSimd.ZERO_I).anyTrue()) {
            float pThr = 0.9999f, pMax = 0.99995f;
            FloatVector parallelThr = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, pThr);
            FloatVector invParallelSpan = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1f / (pMax - pThr));
            FloatVector absADot = nDotAY.abs(), absBDot = localNormal.Y.abs();
            IntVector aNotPar = BepuSimd.fromFloatMask(absADot.lt(parallelThr));
            IntVector bNotPar = BepuSimd.fromFloatMask(absBDot.lt(parallelThr));
            IntVector bothNotPar = aNotPar.and(bNotPar);

            Vector2Wide capC0 = new Vector2Wide(extremeB.X, extremeB.Y);
            if (bothNotPar.not().and(inactiveLanes.not()).lt(BepuSimd.ZERO_I).anyTrue()) {
                Vector2Wide capCenterAOnB = new Vector2Wide();
                ProjectOntoCapB(capCenterBY, invLocalNY, localNormal, capCenterA, capCenterAOnB);
                FloatVector horizLen = Vector2Wide.Length(capCenterAOnB);
                VectorMask<Float> useBothParFallback = horizLen.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-14f));
                FloatVector invHorizLen = BepuSimd.ONE_F.div(horizLen.blend(BepuSimd.ONE_F, useBothParFallback));
                Vector2Wide horizDir = new Vector2Wide(
                        capCenterAOnB.X.mul(invHorizLen).blend(BepuSimd.ONE_F, useBothParFallback),
                        capCenterAOnB.Y.mul(invHorizLen).blend(BepuSimd.ZERO_F, useBothParFallback));
                Vector2Wide initStart = new Vector2Wide(horizDir.X.mul(b.Radius), horizDir.Y.mul(b.Radius));
                Vector2Wide c1End = new Vector2Wide(initStart.X.neg(), initStart.Y.neg());

                Vector2Wide lineStartOnA = new Vector2Wide(), lineEndOnA = new Vector2Wide(), lineDirOnA = new Vector2Wide(), c1DirOnB = new Vector2Wide();
                projectOntoCapA(capCenterBY, capCenterA, rA, invNDotAY, localNormal, initStart, lineStartOnA);
                projectOntoCapA(capCenterBY, capCenterA, rA, invNDotAY, localNormal, c1End, lineEndOnA);
                Vector2Wide.Subtract(lineEndOnA, lineStartOnA, lineDirOnA);
                Vector2Wide.Subtract(c1End, initStart, c1DirOnB);
                FloatVector[] c1T = new FloatVector[2];
                intersectLineCircle(lineStartOnA, lineDirOnA, a.Radius, c1T);
                FloatVector fTMin = c1T[0].max(BepuSimd.ZERO_F), fTMax = c1T[1].min(BepuSimd.ONE_F);
                capC0 = new Vector2Wide(initStart.X.add(c1DirOnB.X.mul(fTMin)), initStart.Y.add(c1DirOnB.Y.mul(fTMin)));
                Vector2Wide capC1 = new Vector2Wide(initStart.X.add(c1DirOnB.X.mul(fTMax)), initStart.Y.add(c1DirOnB.Y.mul(fTMax)));

                FloatVector circIntT = horizLen.add(b.Radius.mul(b.Radius).sub(a.Radius.mul(a.Radius)).mul(invHorizLen)).mul(0.5f);
                FloatVector sStartT = circIntT.max(BepuSimd.ZERO_F).min(horizLen);
                Vector2Wide sStartOnB = new Vector2Wide(horizDir.X.mul(sStartT), horizDir.Y.mul(sStartT));
                Vector2Wide sDirOnB = new Vector2Wide(horizDir.Y, horizDir.X.neg());
                Vector2Wide sEndOnB = new Vector2Wide(sStartOnB.X.add(sDirOnB.X), sStartOnB.Y.add(sDirOnB.Y));
                Vector2Wide sStartOnA = new Vector2Wide(), sEndOnA = new Vector2Wide(), sDirOnA = new Vector2Wide();
                projectOntoCapA(capCenterBY, capCenterA, rA, invNDotAY, localNormal, sStartOnB, sStartOnA);
                projectOntoCapA(capCenterBY, capCenterA, rA, invNDotAY, localNormal, sEndOnB, sEndOnA);
                Vector2Wide.Subtract(sEndOnA, sStartOnA, sDirOnA);

                FloatVector[] sTA = new FloatVector[2], sTB = new FloatVector[2];
                intersectLineCircle(sStartOnA, sDirOnA, a.Radius, sTA);
                intersectLineCircle(sStartOnB, sDirOnB, b.Radius, sTB);
                FloatVector sTMin = sTA[0].max(sTB[0]), sTMax = sTA[1].min(sTB[1]);
                Vector2Wide capC2 = new Vector2Wide(sStartOnB.X.add(sDirOnB.X.mul(sTMin)), sStartOnB.Y.add(sDirOnB.Y.mul(sTMin)));
                Vector2Wide capC3 = new Vector2Wide(sStartOnB.X.add(sDirOnB.X.mul(sTMax)), sStartOnB.Y.add(sDirOnB.Y.mul(sTMax)));

                FloatVector wAPar = absADot.sub(parallelThr).mul(invParallelSpan).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F);
                FloatVector wBPar = absBDot.sub(parallelThr).mul(invParallelSpan).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F);
                FloatVector parW = wAPar.mul(wBPar), extW = BepuSimd.ONE_F.sub(parW);
                FloatVector mToEX = extremeB.X.sub(sStartOnB.X), mToEY = extremeB.Y.sub(sStartOnB.Y);
                FloatVector rDot0 = horizDir.X.mul(mToEX).add(horizDir.Y.mul(mToEY));
                FloatVector rDot2 = sDirOnB.X.mul(mToEX).add(sDirOnB.Y.mul(mToEY));
                VectorMask<Float> r01 = rDot0.abs().compare(jdk.incubator.vector.VectorOperators.GT, rDot2.abs());
                VectorMask<Float> rep0 = BepuSimd.toFloatMask(bothNotPar).or(rDot0.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F).and(r01));
                VectorMask<Float> rep1 = rDot0.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F).and(r01);
                VectorMask<Float> rep2 = rDot2.lt(BepuSimd.ZERO_F).andNot(r01);
                VectorMask<Float> rep3 = rDot2.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F).andNot(r01);

                capC0.X = capC0.X.blend(extremeB.X.mul(extW).add(capC0.X.mul(parW)), rep0);
                capC0.Y = capC0.Y.blend(extremeB.Y.mul(extW).add(capC0.Y.mul(parW)), rep0);
                capC1.X = capC1.X.blend(extremeB.X.mul(extW).add(capC1.X.mul(parW)), rep1);
                capC1.Y = capC1.Y.blend(extremeB.Y.mul(extW).add(capC1.Y.mul(parW)), rep1);
                capC2.X = capC2.X.blend(extremeB.X.mul(extW).add(capC2.X.mul(parW)), rep2);
                capC2.Y = capC2.Y.blend(extremeB.Y.mul(extW).add(capC2.Y.mul(parW)), rep2);
                capC3.X = capC3.X.blend(extremeB.X.mul(extW).add(capC3.X.mul(parW)), rep3);
                capC3.Y = capC3.Y.blend(extremeB.Y.mul(extW).add(capC3.Y.mul(parW)), rep3);

                contact1.X = capC1.X;
                contact1.Y = capCenterBY;
                contact1.Z = capC1.Y;
                contact2.X = capC2.X;
                contact2.Y = capCenterBY;
                contact2.Z = capC2.Y;
                contact3.X = capC3.X;
                contact3.Y = capCenterBY;
                contact3.Z = capC3.Y;
                manifold.Contact1Exists = useCapCap.and(BepuSimd.fromFloatMask(fTMax.compare(jdk.incubator.vector.VectorOperators.GT, fTMin))).and(bothNotPar.not());
                manifold.Contact2Exists = manifold.Contact1Exists;
                manifold.Contact3Exists = manifold.Contact1Exists.and(BepuSimd.fromFloatMask(sTMax.compare(jdk.incubator.vector.VectorOperators.GT, sTMin)));
            }
            contact0.X = capC0.X;
            contact0.Y = capCenterBY;
            contact0.Z = capC0.Y;
            manifold.Contact0Exists = useCapCap;
        }

        IntVector useCapSide = useCapA.and(useCapB.not()).or(useCapB.and(useCapA.not())).and(inactiveLanes.not());
        FloatVector ax = Vector3Wide.Dot(rA.X, localNormal), az = Vector3Wide.Dot(rA.Z, localNormal);
        FloatVector horizLenA = ax.mul(ax).add(az.mul(az)).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)).sqrt();
        FloatVector invHorizLenA = BepuSimd.ONE_F.div(horizLenA);
        Vector3Wide sideFeatureNormalA = new Vector3Wide(
                rA.X.X.mul(ax.mul(invHorizLenA)).add(rA.Z.X.mul(az.mul(invHorizLenA))),
                rA.X.Y.mul(ax.mul(invHorizLenA)).add(rA.Z.Y.mul(az.mul(invHorizLenA))),
                rA.X.Z.mul(ax.mul(invHorizLenA)).add(rA.Z.Z.mul(az.mul(invHorizLenA))));
        Vector3Wide sideCenterA = new Vector3Wide(extremeAHoriz.X.add(localOffsetA.X), extremeAHoriz.Y.add(localOffsetA.Y), extremeAHoriz.Z.add(localOffsetA.Z));
        Vector3Wide sideCenterB = new Vector3Wide(extremeB.X, BepuSimd.ZERO_F, extremeB.Y);

        if (useCapSide.lt(BepuSimd.ZERO_I).anyTrue()) {
            Vector3Wide sideEndA = new Vector3Wide();
            Vector3Wide.Add(sideCenterA, rA.Y, sideEndA);
            Vector3Wide sideEndB = new Vector3Wide(sideCenterB.X, BepuSimd.ONE_F, sideCenterB.Z);
            Vector2Wide pStartBOnA = new Vector2Wide(), pStartAOnB = new Vector2Wide(), pEndBOnA = new Vector2Wide(), pEndAOnB = new Vector2Wide();
            projectOntoCapA(capCenterA, rA, invNDotAY, localNormal, sideCenterB, pStartBOnA);
            ProjectOntoCapB(capCenterBY, invLocalNY, localNormal, sideCenterA, pStartAOnB);
            projectOntoCapA(capCenterA, rA, invNDotAY, localNormal, sideEndB, pEndBOnA);
            ProjectOntoCapB(capCenterBY, invLocalNY, localNormal, sideEndA, pEndAOnB);

            VectorMask<Float> mCapA = BepuSimd.toFloatMask(useCapA);
            Vector2Wide pStart = new Vector2Wide(pStartAOnB.X.blend(pStartBOnA.X, mCapA), pStartAOnB.Y.blend(pStartBOnA.Y, mCapA));
            Vector2Wide pEnd = new Vector2Wide(pEndAOnB.X.blend(pEndBOnA.X, mCapA), pEndAOnB.Y.blend(pEndBOnA.Y, mCapA));
            FloatVector radius = b.Radius.blend(a.Radius, mCapA);
            FloatVector sideHalfLen = a.HalfLength.blend(b.HalfLength, mCapA);
            Vector2Wide pDir = new Vector2Wide();
            Vector2Wide.Subtract(pEnd, pStart, pDir);
            FloatVector[] tMM = new FloatVector[2];
            intersectLineCircle(pStart, pDir, radius, tMM);
            FloatVector tMin = tMM[0].max(sideHalfLen.neg()).min(sideHalfLen);
            FloatVector tMax = tMM[1].min(sideHalfLen);

            VectorMask<Float> mCS = BepuSimd.toFloatMask(useCapSide);
            VectorMask<Integer> mCSI = BepuSimd.toIntMask(useCapSide);
            contact0.X = contact0.X.blend(pStart.X.add(tMin.mul(pDir.X)).blend(sideCenterB.X, mCapA), mCS);
            contact0.Y = contact0.Y.blend(capCenterBY.blend(tMin, mCapA), mCS);
            contact0.Z = contact0.Z.blend(pStart.Y.add(tMin.mul(pDir.Y)).blend(sideCenterB.Z, mCapA), mCS);
            contact1.X = contact1.X.blend(pStart.X.add(tMax.mul(pDir.X)).blend(sideCenterB.X, mCapA), mCS);
            contact1.Y = contact1.Y.blend(capCenterBY.blend(tMax, mCapA), mCS);
            contact1.Z = contact1.Z.blend(pStart.Y.add(tMax.mul(pDir.Y)).blend(sideCenterB.Z, mCapA), mCS);
            manifold.Contact0Exists = manifold.Contact0Exists.blend(BepuSimd.ALL_ONES_I, mCSI);
            manifold.Contact1Exists = manifold.Contact1Exists.blend(BepuSimd.fromFloatMask(tMax.compare(jdk.incubator.vector.VectorOperators.GT, tMin)), mCSI);

            featureNormalA.X = featureNormalA.X.blend(sideFeatureNormalA.X.blend(capFeatureNormalA.X, mCapA), mCS);
            featureNormalA.Y = featureNormalA.Y.blend(sideFeatureNormalA.Y.blend(capFeatureNormalA.Y, mCapA), mCS);
            featureNormalA.Z = featureNormalA.Z.blend(sideFeatureNormalA.Z.blend(capFeatureNormalA.Z, mCapA), mCS);
            featurePositionA.X = featurePositionA.X.blend(sideCenterA.X.blend(capCenterA.X, mCapA), mCS);
            featurePositionA.Y = featurePositionA.Y.blend(sideCenterA.Y.blend(capCenterA.Y, mCapA), mCS);
            featurePositionA.Z = featurePositionA.Z.blend(sideCenterA.Z.blend(capCenterA.Z, mCapA), mCS);
        }

        IntVector useSideSide = useCapA.not().and(useCapB.not()).and(inactiveLanes.not());
        if (useSideSide.lt(BepuSimd.ZERO_I).anyTrue()) {
            Vector3Wide sideAToLineB = new Vector3Wide();
            Vector3Wide.Negate(sideCenterA, sideAToLineB);
            FloatVector horizLenSqB = localNormal.X.mul(localNormal.X).add(localNormal.Z.mul(localNormal.Z)).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
            FloatVector[] cMM = new FloatVector[2];
            CapsuleCylinderTester.GetContactIntervalBetweenSegments(a.HalfLength, b.HalfLength, rA.Y, localNormal, BepuSimd.ONE_F.div(horizLenSqB), sideAToLineB, cMM);
            VectorMask<Float> mSS = BepuSimd.toFloatMask(useSideSide);
            VectorMask<Integer> mSSI = BepuSimd.toIntMask(useSideSide);
            contact0.X = contact0.X.blend(extremeB.X, mSS);
            contact0.Y = contact0.Y.blend(cMM[0], mSS);
            contact0.Z = contact0.Z.blend(extremeB.Y, mSS);
            contact1.X = contact1.X.blend(extremeB.X, mSS);
            contact1.Y = contact1.Y.blend(cMM[1], mSS);
            contact1.Z = contact1.Z.blend(extremeB.Y, mSS);
            manifold.Contact0Exists = manifold.Contact0Exists.blend(BepuSimd.ALL_ONES_I, mSSI);
            manifold.Contact1Exists = manifold.Contact1Exists.blend(BepuSimd.fromFloatMask(cMM[1].compare(jdk.incubator.vector.VectorOperators.GT, cMM[0])), mSSI);
            featureNormalA.X = featureNormalA.X.blend(sideFeatureNormalA.X, mSS);
            featureNormalA.Y = featureNormalA.Y.blend(sideFeatureNormalA.Y, mSS);
            featureNormalA.Z = featureNormalA.Z.blend(sideFeatureNormalA.Z, mSS);
            featurePositionA.X = featurePositionA.X.blend(sideCenterA.X, mSS);
            featurePositionA.Y = featurePositionA.Y.blend(sideCenterA.Y, mSS);
            featurePositionA.Z = featurePositionA.Z.blend(sideCenterA.Z, mSS);
        }

        FloatVector fDotL = Vector3Wide.Dot(featureNormalA, localNormal);
        FloatVector invFDotL = BepuSimd.ONE_F.div(fDotL.blend(BepuSimd.ONE_F, fDotL.abs().lt(eps15)));
        FloatVector[] dOut = new FloatVector[1];
        manifold.Contact0Exists = transformContact(contact0, featurePositionA, featureNormalA, invFDotL, localOffsetB, worldRB, depthThreshold, manifold.OffsetA0, dOut, manifold.Contact0Exists);
        manifold.Depth0 = dOut[0];
        manifold.Contact1Exists = transformContact(contact1, featurePositionA, featureNormalA, invFDotL, localOffsetB, worldRB, depthThreshold, manifold.OffsetA1, dOut, manifold.Contact1Exists);
        manifold.Depth1 = dOut[0];
        manifold.Contact2Exists = transformContact(contact2, featurePositionA, featureNormalA, invFDotL, localOffsetB, worldRB, depthThreshold, manifold.OffsetA2, dOut, manifold.Contact2Exists);
        manifold.Depth2 = dOut[0];
        manifold.Contact3Exists = transformContact(contact3, featurePositionA, featureNormalA, invFDotL, localOffsetB, worldRB, depthThreshold, manifold.OffsetA3, dOut, manifold.Contact3Exists);
        manifold.Depth3 = dOut[0];

        Matrix3x3Wide.TransformWithoutOverlap(localNormal, worldRB, manifold.Normal);
        manifold.FeatureId0 = BepuSimd.ZERO_I;
        manifold.FeatureId1 = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);
        manifold.FeatureId2 = IntVector.broadcast(BepuSimd.INT_SPECIES, 2);
        manifold.FeatureId3 = IntVector.broadcast(BepuSimd.INT_SPECIES, 3);
        return manifold;
    }
}
