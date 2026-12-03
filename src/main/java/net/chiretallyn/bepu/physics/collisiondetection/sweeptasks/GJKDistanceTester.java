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
package net.chiretallyn.bepu.physics.collisiondetection.sweeptasks;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.physics.collidables.IConvexShape;
import net.chiretallyn.bepu.physics.collidables.IShapeWide;
import net.chiretallyn.bepu.physics.collisiondetection.ISupportFinder;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide-SIMD GJK distance tester between two arbitrary convex shapes with support finders.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/GJKDistanceTester.cs}</p>
 */
public final class GJKDistanceTester<TShapeA extends IConvexShape, TShapeWideA extends IShapeWide<TShapeA>,
        TShapeB extends IConvexShape, TShapeWideB extends IShapeWide<TShapeB>>
        implements ConvexSweepTaskCommon.IPairDistanceTester<TShapeWideA, TShapeWideB> {

    public static final float TerminationEpsilonDefault = 1e-7f;
    public static final float ContainmentEpsilonDefault = 0.000316227766f;
    private final ISupportFinder<TShapeA, TShapeWideA> supportFinderA;
    private final ISupportFinder<TShapeB, TShapeWideB> supportFinderB;
    public float TerminationEpsilon;
    public float ContainmentEpsilon;

    public GJKDistanceTester(ISupportFinder<TShapeA, TShapeWideA> supportFinderA,
                             ISupportFinder<TShapeB, TShapeWideB> supportFinderB) {
        this.supportFinderA = supportFinderA;
        this.supportFinderB = supportFinderB;
    }

    private static void append(IntVector terminatedMask, Simplex simplex, Vector3Wide vA, Vector3Wide v) {
        int[] counts = simplex.Count.toArray();
        for (int i = 0; i < BepuSimd.VECTOR_WIDTH; ++i) {
            if (terminatedMask.lane(i) == 0) {
                int c = counts[i];
                if (c < 4) {
                    simplex.V[c].X = simplex.V[c].X.withLane(i, v.X.lane(i));
                    simplex.V[c].Y = simplex.V[c].Y.withLane(i, v.Y.lane(i));
                    simplex.V[c].Z = simplex.V[c].Z.withLane(i, v.Z.lane(i));
                    simplex.VOnA[c].X = simplex.VOnA[c].X.withLane(i, vA.X.lane(i));
                    simplex.VOnA[c].Y = simplex.VOnA[c].Y.withLane(i, vA.Y.lane(i));
                    simplex.VOnA[c].Z = simplex.VOnA[c].Z.withLane(i, vA.Z.lane(i));
                    counts[i] = c + 1;
                }
            }
        }
        simplex.Count = IntVector.fromArray(BepuSimd.INT_SPECIES, counts, 0);
    }

    private static void select(IntVector mask, ClosestState state,
                               FloatVector distSqCand, Vector3Wide closestCand, Vector3Wide closestACand, IntVector featCand) {
        IntVector use = mask.and(BepuSimd.fromFloatMask(distSqCand.lt(state.DistSq)));
        VectorMask<Float> useF = BepuSimd.toFloatMask(use);
        VectorMask<Integer> useI = BepuSimd.toIntMask(use);
        state.DistSq = state.DistSq.blend(distSqCand, useF);
        state.Closest.X = state.Closest.X.blend(closestCand.X, useF);
        state.Closest.Y = state.Closest.Y.blend(closestCand.Y, useF);
        state.Closest.Z = state.Closest.Z.blend(closestCand.Z, useF);
        state.ClosestA.X = state.ClosestA.X.blend(closestACand.X, useF);
        state.ClosestA.Y = state.ClosestA.Y.blend(closestACand.Y, useF);
        state.ClosestA.Z = state.ClosestA.Z.blend(closestACand.Z, useF);
        state.FeatureId = state.FeatureId.blend(featCand, useI);
    }

    private static void testEdge(
            Vector3Wide a, Vector3Wide b, Vector3Wide aOnA, Vector3Wide bOnA,
            Vector3Wide abOut, FloatVector[] ababAbAOut, IntVector aFeat, IntVector bFeat,
            IntVector mask, ClosestState state) {
        Vector3Wide.Subtract(b, a, abOut);
        FloatVector abab = Vector3Wide.Dot(abOut, abOut);
        FloatVector abA = Vector3Wide.Dot(abOut, a);
        ababAbAOut[0] = abab;
        ababAbAOut[1] = abA;
        VectorMask<Float> nondeg = abab.abs().compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f));
        FloatVector abT = BepuSimd.ZERO_F.blend(abA.neg().div(abab.blend(BepuSimd.ONE_F, nondeg.not())), nondeg);
        IntVector aContrib = BepuSimd.ZERO_I.blend(aFeat, BepuSimd.toIntMask(BepuSimd.fromFloatMask(abT.lt(BepuSimd.ONE_F))));
        IntVector bContrib = BepuSimd.ZERO_I.blend(bFeat, BepuSimd.toIntMask(BepuSimd.fromFloatMask(abT.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F))));
        IntVector featCand = aContrib.or(bContrib);

        abT = abT.min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F);
        Vector3Wide closestOnAB = new Vector3Wide(), abOnA = new Vector3Wide(), closestOnABOnA = new Vector3Wide();
        Vector3Wide.Scale(abOut, abT, closestOnAB);
        Vector3Wide.Add(closestOnAB, a, closestOnAB);
        Vector3Wide.Subtract(bOnA, aOnA, abOnA);
        Vector3Wide.Scale(abOnA, abT, closestOnABOnA);
        Vector3Wide.Add(closestOnABOnA, aOnA, closestOnABOnA);
        select(mask, state, Vector3Wide.LengthSquared(closestOnAB), closestOnAB, closestOnABOnA, featCand);
    }

    private static void testTriangle(
            Vector3Wide a, Vector3Wide b, Vector3Wide c,
            Vector3Wide aOnA, Vector3Wide bOnA, Vector3Wide cOnA,
            FloatVector abA, FloatVector acA, Vector3Wide ab, Vector3Wide ac,
            FloatVector abab, FloatVector acac, IntVector featCand, IntVector mask, ClosestState state) {
        Vector3Wide n = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(ab, ac, n);
        FloatVector nLenSq = Vector3Wide.LengthSquared(n);
        VectorMask<Float> nondeg = nLenSq.compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        FloatVector invNLenSq = BepuSimd.ONE_F.div(nLenSq.blend(BepuSimd.ONE_F, nondeg.not()));
        FloatVector t = Vector3Wide.Dot(a, n).mul(invNLenSq);
        Vector3Wide closestCand = new Vector3Wide();
        Vector3Wide.Scale(n, t, closestCand);

        FloatVector abac = Vector3Wide.Dot(ab, ac);
        FloatVector cWeight = abA.mul(abac).sub(acA.mul(abab)).mul(invNLenSq);
        FloatVector bWeight = abac.mul(acA).sub(acac.mul(abA)).mul(invNLenSq);
        FloatVector aWeight = BepuSimd.ONE_F.sub(bWeight).sub(cWeight);
        IntVector inTri = BepuSimd.fromFloatMask(nondeg
                .and(aWeight.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F))
                .and(bWeight.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F))
                .and(cWeight.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F)));

        Vector3Wide closestACand = new Vector3Wide(
                aOnA.X.mul(aWeight).add(bOnA.X.mul(bWeight)).add(cOnA.X.mul(cWeight)),
                aOnA.Y.mul(aWeight).add(bOnA.Y.mul(bWeight)).add(cOnA.Y.mul(cWeight)),
                aOnA.Z.mul(aWeight).add(bOnA.Z.mul(bWeight)).add(cOnA.Z.mul(cWeight)));
        select(mask.and(inTri), state, Vector3Wide.LengthSquared(closestCand), closestCand, closestACand, featCand);
    }

    private static void tryRemove(Simplex simplex, int index, IntVector featureId, IntVector activeMask) {
        IntVector bit = IntVector.broadcast(BepuSimd.INT_SPECIES, 1 << index);
        IntVector shouldRemove = activeMask.and(BepuSimd.fromIntMask(featureId.and(bit).eq(BepuSimd.ZERO_I)));
        IntVector lastSlot = simplex.Count.sub(1);
        simplex.Count = simplex.Count.blend(lastSlot, BepuSimd.toIntMask(shouldRemove));
        IntVector shouldPull = shouldRemove.and(BepuSimd.fromIntMask(IntVector.broadcast(BepuSimd.INT_SPECIES, index).lt(lastSlot)));
        if (shouldPull.lt(BepuSimd.ZERO_I).anyTrue()) {
            Vector3Wide tgt = simplex.V[index];
            Vector3Wide tgtA = simplex.VOnA[index];
            for (int i = 0; i < BepuSimd.VECTOR_WIDTH; ++i) {
                if (shouldPull.lane(i) < 0) {
                    int ls = lastSlot.lane(i);
                    tgt.X = tgt.X.withLane(i, simplex.V[ls].X.lane(i));
                    tgt.Y = tgt.Y.withLane(i, simplex.V[ls].Y.lane(i));
                    tgt.Z = tgt.Z.withLane(i, simplex.V[ls].Z.lane(i));
                    tgtA.X = tgtA.X.withLane(i, simplex.VOnA[ls].X.lane(i));
                    tgtA.Y = tgtA.Y.withLane(i, simplex.VOnA[ls].Y.lane(i));
                    tgtA.Z = tgtA.Z.withLane(i, simplex.VOnA[ls].Z.lane(i));
                }
            }
        }
    }

    private static void findClosestPoint(IntVector terminatedMask, Simplex simplex, ClosestState state) {
        IntVector activeMask = terminatedMask.not();
        state.DistSq = Vector3Wide.LengthSquared(simplex.V[0]);
        state.FeatureId = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);
        state.Closest.copyFrom(simplex.V[0]);
        state.ClosestA.copyFrom(simplex.VOnA[0]);

        activeMask = activeMask.and(BepuSimd.fromIntMask(simplex.Count.compare(jdk.incubator.vector.VectorOperators.GE, IntVector.broadcast(BepuSimd.INT_SPECIES, 2))));
        if (activeMask.eq(BepuSimd.ZERO_I).allTrue()) return;

        IntVector f1 = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);
        IntVector f2 = IntVector.broadcast(BepuSimd.INT_SPECIES, 2);
        IntVector f4 = IntVector.broadcast(BepuSimd.INT_SPECIES, 4);
        IntVector f8 = IntVector.broadcast(BepuSimd.INT_SPECIES, 8);

        Vector3Wide ab = new Vector3Wide();
        FloatVector[] abInfo = new FloatVector[2];
        testEdge(simplex.V[0], simplex.V[1], simplex.VOnA[0], simplex.VOnA[1], ab, abInfo, f1, f2, activeMask, state);

        IntVector nextActive = activeMask.and(BepuSimd.fromIntMask(simplex.Count.compare(jdk.incubator.vector.VectorOperators.GE, IntVector.broadcast(BepuSimd.INT_SPECIES, 3))));
        if (nextActive.eq(BepuSimd.ZERO_I).allTrue()) {
            tryRemove(simplex, 1, state.FeatureId, activeMask);
            tryRemove(simplex, 0, state.FeatureId, activeMask);
            return;
        }
        activeMask = nextActive;

        Vector3Wide ac = new Vector3Wide(), bc = new Vector3Wide();
        FloatVector[] acInfo = new FloatVector[2], bcInfo = new FloatVector[2];
        testEdge(simplex.V[0], simplex.V[2], simplex.VOnA[0], simplex.VOnA[2], ac, acInfo, f1, f4, activeMask, state);
        testEdge(simplex.V[1], simplex.V[2], simplex.VOnA[1], simplex.VOnA[2], bc, bcInfo, f2, f4, activeMask, state);

        testTriangle(simplex.V[0], simplex.V[1], simplex.V[2], simplex.VOnA[0], simplex.VOnA[1], simplex.VOnA[2],
                abInfo[1], acInfo[1], ab, ac, abInfo[0], acInfo[0], IntVector.broadcast(BepuSimd.INT_SPECIES, 1 | 2 | 4), activeMask, state);

        nextActive = activeMask.and(BepuSimd.fromIntMask(simplex.Count.compare(jdk.incubator.vector.VectorOperators.GE, IntVector.broadcast(BepuSimd.INT_SPECIES, 4))));
        if (nextActive.eq(BepuSimd.ZERO_I).allTrue()) {
            tryRemove(simplex, 2, state.FeatureId, activeMask);
            tryRemove(simplex, 1, state.FeatureId, activeMask);
            tryRemove(simplex, 0, state.FeatureId, activeMask);
            return;
        }
        activeMask = nextActive;

        Vector3Wide ad = new Vector3Wide(), bd = new Vector3Wide(), cd = new Vector3Wide();
        FloatVector[] adInfo = new FloatVector[2], bdInfo = new FloatVector[2], cdInfo = new FloatVector[2];
        testEdge(simplex.V[0], simplex.V[3], simplex.VOnA[0], simplex.VOnA[3], ad, adInfo, f1, f8, activeMask, state);
        testEdge(simplex.V[1], simplex.V[3], simplex.VOnA[1], simplex.VOnA[3], bd, bdInfo, f2, f8, activeMask, state);
        testEdge(simplex.V[2], simplex.V[3], simplex.VOnA[2], simplex.VOnA[3], cd, cdInfo, f4, f8, activeMask, state);

        testTriangle(simplex.V[0], simplex.V[2], simplex.V[3], simplex.VOnA[0], simplex.VOnA[2], simplex.VOnA[3],
                acInfo[1], adInfo[1], ac, ad, acInfo[0], adInfo[0], IntVector.broadcast(BepuSimd.INT_SPECIES, 1 | 4 | 8), activeMask, state);
        testTriangle(simplex.V[0], simplex.V[1], simplex.V[3], simplex.VOnA[0], simplex.VOnA[1], simplex.VOnA[3],
                abInfo[1], adInfo[1], ab, ad, abInfo[0], adInfo[0], IntVector.broadcast(BepuSimd.INT_SPECIES, 1 | 2 | 8), activeMask, state);
        testTriangle(simplex.V[1], simplex.V[2], simplex.V[3], simplex.VOnA[1], simplex.VOnA[2], simplex.VOnA[3],
                bcInfo[1], bdInfo[1], bc, bd, bcInfo[0], bdInfo[0], IntVector.broadcast(BepuSimd.INT_SPECIES, 2 | 4 | 8), activeMask, state);

        Vector3Wide nabc = new Vector3Wide(), nabd = new Vector3Wide(), nacd = new Vector3Wide(), nbdc = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(bc, ab, nabc);
        Vector3Wide.CrossWithoutOverlap(ad, bd, nabd);
        Vector3Wide.CrossWithoutOverlap(cd, ac, nacd);
        Vector3Wide.CrossWithoutOverlap(bd, cd, nbdc);

        IntVector flipReq = BepuSimd.fromFloatMask(Vector3Wide.Dot(ad, nabc).compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F));
        IntVector abcIn = BepuSimd.fromFloatMask(Vector3Wide.Dot(nabc, simplex.V[0]).compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F)).lanewise(jdk.incubator.vector.VectorOperators.XOR, flipReq);
        IntVector abdIn = BepuSimd.fromFloatMask(Vector3Wide.Dot(nabd, simplex.V[0]).compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F)).lanewise(jdk.incubator.vector.VectorOperators.XOR, flipReq);
        IntVector acdIn = BepuSimd.fromFloatMask(Vector3Wide.Dot(nacd, simplex.V[0]).compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F)).lanewise(jdk.incubator.vector.VectorOperators.XOR, flipReq);
        IntVector bdcIn = BepuSimd.fromFloatMask(Vector3Wide.Dot(nbdc, simplex.V[1]).compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F)).lanewise(jdk.incubator.vector.VectorOperators.XOR, flipReq);
        IntVector useTet = abcIn.and(abdIn).and(acdIn).and(bdcIn).and(activeMask);
        select(useTet, state, BepuSimd.ZERO_F, new Vector3Wide(), new Vector3Wide(), IntVector.broadcast(BepuSimd.INT_SPECIES, 1 | 2 | 4 | 8));

        tryRemove(simplex, 3, state.FeatureId, activeMask);
        tryRemove(simplex, 2, state.FeatureId, activeMask);
        tryRemove(simplex, 1, state.FeatureId, activeMask);
        tryRemove(simplex, 0, state.FeatureId, activeMask);
    }

    private void sampleMinkowskiDifference(
            TShapeWideA a, Matrix3x3Wide rA,
            TShapeWideB b, Matrix3x3Wide rB, Vector3Wide offsetB, Vector3Wide direction,
            IntVector terminatedLanes, Vector3Wide supportAOut, Vector3Wide supportOut) {
        supportFinderA.ComputeSupport(a, rA, direction, terminatedLanes, supportAOut);
        Vector3Wide negDir = new Vector3Wide(), supportB = new Vector3Wide();
        Vector3Wide.Negate(direction, negDir);
        supportFinderB.ComputeSupport(b, rB, negDir, terminatedLanes, supportB);
        Vector3Wide.Add(supportB, offsetB, supportB);
        Vector3Wide.Subtract(supportAOut, supportB, supportOut);
    }

    @Override
    public void Test(TShapeWideA a, TShapeWideB b, Vector3Wide offsetB,
                     QuaternionWide orientationA, QuaternionWide orientationB,
                     IntVector inactiveLanes, ConvexSweepTaskCommon.DistanceResult out) {
        Matrix3x3Wide rA = new Matrix3x3Wide(), rB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationA, rA);
        Matrix3x3Wide.CreateFromQuaternion(orientationB, rB);

        Simplex simplex = new Simplex();
        sampleMinkowskiDifference(a, rA, b, rB, offsetB, offsetB, inactiveLanes, simplex.VOnA[0], simplex.V[0]);
        simplex.Count = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);

        IntVector terminatedMask = inactiveLanes;
        IntVector intersected = BepuSimd.ZERO_I;
        FloatVector epsilon = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, TerminationEpsilon > 0f ? TerminationEpsilon : TerminationEpsilonDefault);
        FloatVector containmentEpsilon = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, ContainmentEpsilon > 0f ? ContainmentEpsilon : ContainmentEpsilonDefault);
        if (supportFinderA.HasMargin() && supportFinderB.HasMargin()) {
            containmentEpsilon = containmentEpsilon.max(supportFinderA.GetMargin(a).add(supportFinderB.GetMargin(b)));
        } else if (supportFinderA.HasMargin()) {
            containmentEpsilon = containmentEpsilon.max(supportFinderA.GetMargin(a));
        } else if (supportFinderB.HasMargin()) {
            containmentEpsilon = containmentEpsilon.max(supportFinderB.GetMargin(b));
        }
        FloatVector containmentEpsSq = containmentEpsilon.mul(containmentEpsilon);
        FloatVector distanceSquared = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE);

        ClosestState closestState = new ClosestState();
        Vector3Wide sampleDir = new Vector3Wide(), vA = new Vector3Wide(), v = new Vector3Wide(), progOff = new Vector3Wide();
        IntVector oneI = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);
        IntVector twoI = IntVector.broadcast(BepuSimd.INT_SPECIES, 2);
        IntVector threeI = IntVector.broadcast(BepuSimd.INT_SPECIES, 3);

        for (int iter = 0; iter < 64; ++iter) {
            findClosestPoint(terminatedMask, simplex, closestState);
            IntVector containsOrigin = BepuSimd.fromFloatMask(closestState.DistSq.compare(jdk.incubator.vector.VectorOperators.LE, containmentEpsSq));
            intersected = intersected.or(containsOrigin.and(terminatedMask.not()));
            terminatedMask = terminatedMask.or(containsOrigin);
            if (terminatedMask.eq(BepuSimd.ALL_ONES_I).allTrue()) break;

            IntVector noProgress = BepuSimd.fromFloatMask(closestState.DistSq.compare(jdk.incubator.vector.VectorOperators.GE, distanceSquared));
            distanceSquared = distanceSquared.min(closestState.DistSq);
            IntVector aboutToTerm = noProgress.and(terminatedMask.not());
            VectorMask<Float> termF = BepuSimd.toFloatMask(aboutToTerm);
            out.ClosestA.X = out.ClosestA.X.blend(closestState.ClosestA.X, termF);
            out.ClosestA.Y = out.ClosestA.Y.blend(closestState.ClosestA.Y, termF);
            out.ClosestA.Z = out.ClosestA.Z.blend(closestState.ClosestA.Z, termF);
            out.Normal.X = out.Normal.X.blend(closestState.Closest.X, termF);
            out.Normal.Y = out.Normal.Y.blend(closestState.Closest.Y, termF);
            out.Normal.Z = out.Normal.Z.blend(closestState.Closest.Z, termF);
            terminatedMask = terminatedMask.or(aboutToTerm);
            if (terminatedMask.eq(BepuSimd.ALL_ONES_I).allTrue()) break;

            Vector3Wide.Negate(closestState.Closest, sampleDir);
            sampleMinkowskiDifference(a, rA, b, rB, offsetB, sampleDir, terminatedMask, vA, v);

            Vector3Wide.Subtract(v, closestState.Closest, progOff);
            FloatVector progress = Vector3Wide.Dot(progOff, sampleDir);
            FloatVector aSq = Vector3Wide.LengthSquared(simplex.V[0]);
            FloatVector bSq = Vector3Wide.LengthSquared(simplex.V[1]);
            FloatVector cSq = Vector3Wide.LengthSquared(simplex.V[2]);
            FloatVector dSq = Vector3Wide.LengthSquared(simplex.V[3]);
            FloatVector maxSq = aSq.blend(bSq, BepuSimd.toFloatMask(BepuSimd.fromIntMask(simplex.Count.compare(jdk.incubator.vector.VectorOperators.GT, oneI))).and(bSq.compare(jdk.incubator.vector.VectorOperators.GT, aSq)));
            maxSq = maxSq.blend(cSq, BepuSimd.toFloatMask(BepuSimd.fromIntMask(simplex.Count.compare(jdk.incubator.vector.VectorOperators.GT, twoI))).and(cSq.compare(jdk.incubator.vector.VectorOperators.GT, maxSq)));
            maxSq = maxSq.blend(dSq, BepuSimd.toFloatMask(BepuSimd.fromIntMask(simplex.Count.compare(jdk.incubator.vector.VectorOperators.GT, threeI))).and(dSq.compare(jdk.incubator.vector.VectorOperators.GT, maxSq)));

            noProgress = BepuSimd.fromFloatMask(progress.compare(jdk.incubator.vector.VectorOperators.LE, maxSq.mul(epsilon)));
            aboutToTerm = noProgress.and(terminatedMask.not());
            termF = BepuSimd.toFloatMask(aboutToTerm);
            out.ClosestA.X = out.ClosestA.X.blend(closestState.ClosestA.X, termF);
            out.ClosestA.Y = out.ClosestA.Y.blend(closestState.ClosestA.Y, termF);
            out.ClosestA.Z = out.ClosestA.Z.blend(closestState.ClosestA.Z, termF);
            out.Normal.X = out.Normal.X.blend(closestState.Closest.X, termF);
            out.Normal.Y = out.Normal.Y.blend(closestState.Closest.Y, termF);
            out.Normal.Z = out.Normal.Z.blend(closestState.Closest.Z, termF);
            terminatedMask = terminatedMask.or(aboutToTerm);
            if (terminatedMask.eq(BepuSimd.ALL_ONES_I).allTrue()) break;

            append(terminatedMask, simplex, vA, v);
        }

        FloatVector distance = distanceSquared.sqrt();
        FloatVector safeDist = distance.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        out.Distance = distance.sub(containmentEpsilon);
        Vector3Wide.Scale(out.Normal, BepuSimd.ONE_F.div(safeDist), out.Normal);
        Vector3Wide marginOff = new Vector3Wide();
        Vector3Wide.Scale(out.Normal, containmentEpsilon.neg(), marginOff);
        Vector3Wide.Add(marginOff, out.ClosestA, out.ClosestA);
        out.Intersected = intersected;
    }

    private static final class Simplex {
        final Vector3Wide[] V = {new Vector3Wide(), new Vector3Wide(), new Vector3Wide(), new Vector3Wide()};
        final Vector3Wide[] VOnA = {new Vector3Wide(), new Vector3Wide(), new Vector3Wide(), new Vector3Wide()};
        IntVector Count = BepuSimd.ZERO_I;
    }

    private static final class ClosestState {
        final Vector3Wide Closest = new Vector3Wide();
        final Vector3Wide ClosestA = new Vector3Wide();
        FloatVector DistSq = BepuSimd.ZERO_F;
        IntVector FeatureId = BepuSimd.ZERO_I;
    }
}
