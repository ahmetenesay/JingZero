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
package net.chiretallyn.bepu.physics.collisiondetection;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.physics.collidables.IConvexShape;
import net.chiretallyn.bepu.physics.collidables.IShapeWide;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Matrix3x3Wide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Incrementally refines a sample direction to approach a local minimum depth between two convex bodies (Tootbird search).
 * <p>Source: {@code BepuPhysics/CollisionDetection/DepthRefiner.cs}</p>
 */
public final class DepthRefiner {
    private DepthRefiner() {
    }

    public static <TShapeA extends IConvexShape, TShapeWideA extends IShapeWide<TShapeA>,
            TShapeB extends IConvexShape, TShapeWideB extends IShapeWide<TShapeB>>
    void FindSupport(TShapeWideA a, TShapeWideB b, Vector3Wide localOffsetB, Matrix3x3Wide localOrientationB,
                     ISupportFinder<TShapeA, TShapeWideA> sfA, ISupportFinder<TShapeB, TShapeWideB> sfB,
                     Vector3Wide direction, IntVector terminatedLanes, Vector3Wide supportOut, Vector3Wide supportOnAOut) {
        Vector3Wide supportOnA = supportOnAOut != null ? supportOnAOut : new Vector3Wide();
        sfA.ComputeLocalSupport(a, direction, terminatedLanes, supportOnA);
        Vector3Wide negDir = new Vector3Wide(), extremeB = new Vector3Wide();
        Vector3Wide.Negate(direction, negDir);
        sfB.ComputeSupport(b, localOrientationB, negDir, terminatedLanes, extremeB);
        Vector3Wide.Add(extremeB, localOffsetB, extremeB);
        Vector3Wide.Subtract(supportOnA, extremeB, supportOut);
    }

    private static void fillSlot(Vertex v, Vector3Wide support, Vector3Wide supportOnA, IntVector terminatedLanes, boolean trackWitness) {
        IntVector dontFill = v.Exists.or(terminatedLanes);
        VectorMask<Float> keep = BepuSimd.toFloatMask(dontFill);
        v.Support.X = support.X.blend(v.Support.X, keep);
        v.Support.Y = support.Y.blend(v.Support.Y, keep);
        v.Support.Z = support.Z.blend(v.Support.Z, keep);
        if (trackWitness) {
            v.SupportOnA.X = supportOnA.X.blend(v.SupportOnA.X, keep);
            v.SupportOnA.Y = supportOnA.Y.blend(v.SupportOnA.Y, keep);
            v.SupportOnA.Z = supportOnA.Z.blend(v.SupportOnA.Z, keep);
        }
        v.Exists = BepuSimd.ALL_ONES_I.blend(v.Exists, BepuSimd.toIntMask(dontFill));
    }

    private static void forceFillSlot(IntVector shouldFill, Vertex v, Vector3Wide support, Vector3Wide supportOnA, boolean trackWitness) {
        v.Exists = v.Exists.or(shouldFill);
        VectorMask<Float> fill = BepuSimd.toFloatMask(shouldFill);
        v.Support.X = v.Support.X.blend(support.X, fill);
        v.Support.Y = v.Support.Y.blend(support.Y, fill);
        v.Support.Z = v.Support.Z.blend(support.Z, fill);
        if (trackWitness) {
            v.SupportOnA.X = v.SupportOnA.X.blend(supportOnA.X, fill);
            v.SupportOnA.Y = v.SupportOnA.Y.blend(supportOnA.Y, fill);
            v.SupportOnA.Z = v.SupportOnA.Z.blend(supportOnA.Z, fill);
        }
    }

    public static Simplex Create(Vector3Wide support, Vector3Wide supportOnA) {
        Simplex s = new Simplex();
        s.A.Support.copyFrom(support);
        s.B.Support.copyFrom(support);
        s.C.Support.copyFrom(support);
        if (supportOnA != null) {
            s.A.SupportOnA.copyFrom(supportOnA);
            s.B.SupportOnA.copyFrom(supportOnA);
            s.C.SupportOnA.copyFrom(supportOnA);
        }
        s.A.Exists = BepuSimd.ALL_ONES_I;
        s.B.Exists = BepuSimd.ZERO_I;
        s.C.Exists = BepuSimd.ZERO_I;
        s.A.Weight = BepuSimd.ONE_F;
        s.B.Weight = BepuSimd.ZERO_F;
        s.C.Weight = BepuSimd.ZERO_F;
        s.WeightDenominator = BepuSimd.ONE_F;
        return s;
    }

    private static IntVector getNextNormal(Simplex simplex, boolean hasNewSupport,
                                           Vector3Wide support, Vector3Wide supportOnA,
                                           IntVector terminatedLanes, Vector3Wide bestNormal,
                                           FloatVector bestDepth, FloatVector convergenceThreshold,
                                           boolean trackWitness, Vector3Wide nextNormal) {
        Vector3Wide searchTarget = new Vector3Wide();
        Vector3Wide.Scale(bestNormal, BepuSimd.ZERO_F.max(bestDepth), searchTarget);
        FloatVector termEps = convergenceThreshold.blend(convergenceThreshold.sub(bestDepth), bestDepth.lt(BepuSimd.ZERO_F));
        FloatVector termEpsSq = termEps.mul(termEps);

        if (hasNewSupport) {
            IntVector simplexFull = simplex.A.Exists.and(simplex.B.Exists).and(simplex.C.Exists).and(terminatedLanes.not());
            fillSlot(simplex.A, support, supportOnA, terminatedLanes, trackWitness);
            fillSlot(simplex.B, support, supportOnA, terminatedLanes, trackWitness);
            fillSlot(simplex.C, support, supportOnA, terminatedLanes, trackWitness);

            if (simplexFull.lt(BepuSimd.ZERO_I).anyTrue()) {
                Vector3Wide abE = new Vector3Wide(), caE = new Vector3Wide();
                Vector3Wide ad = new Vector3Wide(), bd = new Vector3Wide(), cd = new Vector3Wide();
                Vector3Wide.Subtract(simplex.B.Support, simplex.A.Support, abE);
                Vector3Wide.Subtract(simplex.A.Support, simplex.C.Support, caE);
                Vector3Wide.Subtract(support, simplex.A.Support, ad);
                Vector3Wide.Subtract(support, simplex.B.Support, bd);
                Vector3Wide.Subtract(support, simplex.C.Support, cd);
                Vector3Wide triNE = new Vector3Wide(), tToS = new Vector3Wide(), nxOff = new Vector3Wide();
                Vector3Wide.CrossWithoutOverlap(abE, caE, triNE);
                Vector3Wide.Subtract(support, searchTarget, tToS);
                Vector3Wide.CrossWithoutOverlap(triNE, tToS, nxOff);
                FloatVector adP = Vector3Wide.Dot(nxOff, ad);
                FloatVector bdP = Vector3Wide.Dot(nxOff, bd);
                FloatVector cdP = Vector3Wide.Dot(nxOff, cd);

                VectorMask<Float> mABD = adP.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F).and(bdP.lt(BepuSimd.ZERO_F));
                VectorMask<Float> mBCD = bdP.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F).and(cdP.lt(BepuSimd.ZERO_F));
                VectorMask<Float> mCAD = cdP.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F).and(adP.lt(BepuSimd.ZERO_F));
                VectorMask<Float> none = mABD.or(mBCD).or(mCAD).not();
                mABD = mABD.or(none);

                forceFillSlot(BepuSimd.fromFloatMask(mBCD).and(simplexFull), simplex.A, support, supportOnA, trackWitness);
                forceFillSlot(BepuSimd.fromFloatMask(mCAD).and(simplexFull), simplex.B, support, supportOnA, trackWitness);
                forceFillSlot(BepuSimd.fromFloatMask(mABD).and(simplexFull), simplex.C, support, supportOnA, trackWitness);
            }
        } else {
            fillSlot(simplex.A, simplex.A.Support, simplex.A.SupportOnA, terminatedLanes, trackWitness);
            fillSlot(simplex.B, simplex.A.Support, simplex.A.SupportOnA, terminatedLanes, trackWitness);
            fillSlot(simplex.C, simplex.A.Support, simplex.A.SupportOnA, terminatedLanes, trackWitness);
        }

        Vector3Wide ab = new Vector3Wide(), ca = new Vector3Wide(), bc = new Vector3Wide(), triN = new Vector3Wide();
        Vector3Wide.Subtract(simplex.B.Support, simplex.A.Support, ab);
        Vector3Wide.Subtract(simplex.A.Support, simplex.C.Support, ca);
        Vector3Wide.Subtract(simplex.C.Support, simplex.B.Support, bc);
        Vector3Wide.CrossWithoutOverlap(ab, ca, triN);
        FloatVector triNLenSq = Vector3Wide.LengthSquared(triN);

        Vector3Wide targetToA = new Vector3Wide(), targetToC = new Vector3Wide();
        Vector3Wide.Subtract(simplex.A.Support, searchTarget, targetToA);
        Vector3Wide.Subtract(simplex.C.Support, searchTarget, targetToC);
        Vector3Wide abxta = new Vector3Wide(), caxtc = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(ab, targetToA, abxta);
        Vector3Wide.CrossWithoutOverlap(ca, targetToC, caxtc);
        FloatVector abPlane = Vector3Wide.Dot(abxta, triN);
        FloatVector caPlane = Vector3Wide.Dot(caxtc, triN);
        FloatVector bcPlane = triNLenSq.sub(caPlane).sub(abPlane);
        VectorMask<Float> outAB = abPlane.lt(BepuSimd.ZERO_F);
        VectorMask<Float> outBC = bcPlane.lt(BepuSimd.ZERO_F);
        VectorMask<Float> outCA = caPlane.lt(BepuSimd.ZERO_F);

        FloatVector abLenSq = Vector3Wide.LengthSquared(ab);
        FloatVector bcLenSq = Vector3Wide.LengthSquared(bc);
        FloatVector caLenSq = Vector3Wide.LengthSquared(ca);
        FloatVector longestLenSq = abLenSq.max(bcLenSq).max(caLenSq);
        VectorMask<Float> simplexDegenerate = triNLenSq.compare(jdk.incubator.vector.VectorOperators.LE, longestLenSq.mul(1e-10f));
        VectorMask<Float> simplexIsVertex = longestLenSq.lt(1e-14f);
        VectorMask<Float> simplexIsEdge = simplexDegenerate.and(simplexIsVertex.not());

        FloatVector calibDot = Vector3Wide.Dot(triN, bestNormal);
        VectorMask<Float> flipTriN = calibDot.lt(BepuSimd.ZERO_F);
        triN.X = triN.X.blend(triN.X.neg(), flipTriN);
        triN.Y = triN.Y.blend(triN.Y.neg(), flipTriN);
        triN.Z = triN.Z.blend(triN.Z.neg(), flipTriN);

        VectorMask<Float> targetOutsideEdges = outAB.or(outBC).or(outCA);
        Vector3Wide triToTarget = new Vector3Wide();
        Vector3Wide.Negate(targetToA, triToTarget);
        IntVector relevantFeatures = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);

        if (trackWitness) {
            VectorMask<Float> active = BepuSimd.toFloatMask(terminatedLanes).not();
            simplex.A.Weight = simplex.A.Weight.blend(BepuSimd.ONE_F, active);
            simplex.B.Weight = simplex.B.Weight.blend(BepuSimd.ZERO_F, active);
            simplex.C.Weight = simplex.C.Weight.blend(BepuSimd.ZERO_F, active);
            simplex.WeightDenominator = simplex.WeightDenominator.blend(BepuSimd.ONE_F, active);
        }

        FloatVector targetToALenSq = Vector3Wide.LengthSquared(targetToA);
        terminatedLanes = terminatedLanes.or(BepuSimd.fromFloatMask(simplexIsVertex.and(targetToALenSq.lt(termEpsSq))));

        IntVector useEdgeI = BepuSimd.fromFloatMask(targetOutsideEdges.or(simplexIsEdge)).and(terminatedLanes.not());
        if (useEdgeI.lt(BepuSimd.ZERO_I).anyTrue()) {
            VectorMask<Float> useEdge = BepuSimd.toFloatMask(useEdgeI);
            FloatVector safeAB = abLenSq.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
            FloatVector safeBC = bcLenSq.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
            FloatVector safeCA = caLenSq.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
            Vector3Wide targetToB = new Vector3Wide();
            Vector3Wide.Subtract(simplex.B.Support, searchTarget, targetToB);
            FloatVector abT = Vector3Wide.Dot(targetToA, ab).neg().min(abLenSq).max(BepuSimd.ZERO_F).div(safeAB);
            FloatVector bcT = Vector3Wide.Dot(targetToB, bc).neg().min(bcLenSq).max(BepuSimd.ZERO_F).div(safeBC);
            FloatVector caT = Vector3Wide.Dot(targetToC, ca).neg().min(caLenSq).max(BepuSimd.ZERO_F).div(safeCA);

            Vector3Wide abC = new Vector3Wide(), bcC = new Vector3Wide(), caC = new Vector3Wide();
            abC.X = targetToA.X.add(ab.X.mul(abT));
            abC.Y = targetToA.Y.add(ab.Y.mul(abT));
            abC.Z = targetToA.Z.add(ab.Z.mul(abT));
            bcC.X = targetToB.X.add(bc.X.mul(bcT));
            bcC.Y = targetToB.Y.add(bc.Y.mul(bcT));
            bcC.Z = targetToB.Z.add(bc.Z.mul(bcT));
            caC.X = targetToC.X.add(ca.X.mul(caT));
            caC.Y = targetToC.Y.add(ca.Y.mul(caT));
            caC.Z = targetToC.Z.add(ca.Z.mul(caT));
            FloatVector abD2 = Vector3Wide.LengthSquared(abC);
            FloatVector bcD2 = Vector3Wide.LengthSquared(bcC);
            FloatVector caD2 = Vector3Wide.LengthSquared(caC);

            VectorMask<Float> bcDeg = bcLenSq.eq(BepuSimd.ZERO_F);
            VectorMask<Float> caDeg = caLenSq.eq(BepuSimd.ZERO_F);
            VectorMask<Float> useAB = bcDeg.or(abD2.lt(bcD2)).and(caDeg.or(abD2.lt(caD2)));
            VectorMask<Float> useBC = caDeg.or(bcD2.lt(caD2)).and(useAB.not());
            FloatVector bestD2 = caD2.blend(bcD2, useBC).blend(abD2, useAB);
            FloatVector t = caT.blend(bcT, useBC).blend(abT, useAB);

            if (trackWitness) {
                FloatVector oneMinusT = BepuSimd.ONE_F.sub(t);
                FloatVector wA = t.blend(BepuSimd.ZERO_F, useBC).blend(oneMinusT, useAB);
                FloatVector wB = BepuSimd.ZERO_F.blend(oneMinusT, useBC).blend(t, useAB);
                FloatVector wC = oneMinusT.blend(t, useBC).blend(BepuSimd.ZERO_F, useAB);
                simplex.A.Weight = simplex.A.Weight.blend(wA, useEdge);
                simplex.B.Weight = simplex.B.Weight.blend(wB, useEdge);
                simplex.C.Weight = simplex.C.Weight.blend(wC, useEdge);
                simplex.WeightDenominator = simplex.WeightDenominator.blend(BepuSimd.ONE_F, useEdge);
            }

            terminatedLanes = terminatedLanes.or(BepuSimd.fromFloatMask(useEdge.and(bestD2.compare(jdk.incubator.vector.VectorOperators.LE, termEpsSq))));
            IntVector activeEdgeI = useEdgeI.and(terminatedLanes.not());
            if (activeEdgeI.lt(BepuSimd.ZERO_I).anyTrue()) {
                Vector3Wide edgeOff = new Vector3Wide(), edgeStart = new Vector3Wide(), cand = new Vector3Wide();
                edgeOff.X = ca.X.blend(bc.X, useBC).blend(ab.X, useAB);
                edgeOff.Y = ca.Y.blend(bc.Y, useBC).blend(ab.Y, useAB);
                edgeOff.Z = ca.Z.blend(bc.Z, useBC).blend(ab.Z, useAB);
                edgeStart.X = targetToC.X.blend(targetToB.X, useBC).blend(targetToA.X, useAB);
                edgeStart.Y = targetToC.Y.blend(targetToB.Y, useBC).blend(targetToA.Y, useAB);
                edgeStart.Z = targetToC.Z.blend(targetToB.Z, useBC).blend(targetToA.Z, useAB);
                cand.X = edgeOff.X.mul(t.neg()).sub(edgeStart.X);
                cand.Y = edgeOff.Y.mul(t.neg()).sub(edgeStart.Y);
                cand.Z = edgeOff.Z.mul(t.neg()).sub(edgeStart.Z);

                VectorMask<Integer> mStart = BepuSimd.toIntMask(BepuSimd.fromFloatMask(t.eq(BepuSimd.ZERO_F)));
                VectorMask<Integer> mEnd = BepuSimd.toIntMask(BepuSimd.fromFloatMask(t.eq(BepuSimd.ONE_F)));
                IntVector v1 = IntVector.broadcast(BepuSimd.INT_SPECIES, 1);
                IntVector v2 = IntVector.broadcast(BepuSimd.INT_SPECIES, 2);
                IntVector v4 = IntVector.broadcast(BepuSimd.INT_SPECIES, 4);
                IntVector fAB = IntVector.broadcast(BepuSimd.INT_SPECIES, 3).blend(v2, mEnd).blend(v1, mStart);
                IntVector fBC = IntVector.broadcast(BepuSimd.INT_SPECIES, 6).blend(v4, mEnd).blend(v2, mStart);
                IntVector fCA = IntVector.broadcast(BepuSimd.INT_SPECIES, 5).blend(v1, mEnd).blend(v4, mStart);
                IntVector edgeFeat = fCA.blend(fBC, BepuSimd.toIntMask(BepuSimd.fromFloatMask(useBC)))
                        .blend(fAB, BepuSimd.toIntMask(BepuSimd.fromFloatMask(useAB)));
                relevantFeatures = relevantFeatures.blend(edgeFeat, BepuSimd.toIntMask(useEdgeI));
                triToTarget.X = triToTarget.X.blend(cand.X, useEdge);
                triToTarget.Y = triToTarget.Y.blend(cand.Y, useEdge);
                triToTarget.Z = triToTarget.Z.blend(cand.Z, useEdge);
            }
        }

        IntVector faceI = BepuSimd.fromFloatMask(targetOutsideEdges.not().and(simplexDegenerate.not())).and(terminatedLanes.not());
        if (faceI.lt(BepuSimd.ZERO_I).anyTrue()) {
            VectorMask<Float> face = BepuSimd.toFloatMask(faceI);
            if (trackWitness) {
                simplex.A.Weight = simplex.A.Weight.blend(bcPlane, face);
                simplex.B.Weight = simplex.B.Weight.blend(caPlane, face);
                simplex.C.Weight = simplex.C.Weight.blend(abPlane, face);
                simplex.WeightDenominator = simplex.WeightDenominator.blend(triNLenSq, face);
            }
            FloatVector tToADot = Vector3Wide.Dot(targetToA, triN);
            VectorMask<Float> onTri = tToADot.mul(tToADot).lt(termEpsSq.mul(triNLenSq));
            terminatedLanes = terminatedLanes.or(BepuSimd.fromFloatMask(face.and(onTri)));
            triToTarget.X = triToTarget.X.blend(triN.X, face);
            triToTarget.Y = triToTarget.Y.blend(triN.Y, face);
            triToTarget.Z = triToTarget.Z.blend(triN.Z, face);
            relevantFeatures = relevantFeatures.blend(IntVector.broadcast(BepuSimd.INT_SPECIES, 7), BepuSimd.toIntMask(faceI));
        }

        simplex.A.Exists = BepuSimd.ZERO_I.blend(BepuSimd.ALL_ONES_I, relevantFeatures.and(1).compare(jdk.incubator.vector.VectorOperators.GT, 0));
        simplex.B.Exists = BepuSimd.ZERO_I.blend(BepuSimd.ALL_ONES_I, relevantFeatures.and(2).compare(jdk.incubator.vector.VectorOperators.GT, 0));
        simplex.C.Exists = BepuSimd.ZERO_I.blend(BepuSimd.ALL_ONES_I, relevantFeatures.and(4).compare(jdk.incubator.vector.VectorOperators.GT, 0));

        if (terminatedLanes.eq(BepuSimd.ZERO_I).anyTrue()) {
            Vector3Wide pushCand = new Vector3Wide();
            pushCand.X = searchTarget.X.add(triToTarget.X.mul(4f));
            pushCand.Y = searchTarget.Y.add(triToTarget.Y.mul(4f));
            pushCand.Z = searchTarget.Z.add(triToTarget.Z.mul(4f));
            VectorMask<Float> keepRaw = bestDepth.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F).or(BepuSimd.toFloatMask(faceI));
            triToTarget.X = pushCand.X.blend(triToTarget.X, keepRaw);
            triToTarget.Y = pushCand.Y.blend(triToTarget.Y, keepRaw);
            triToTarget.Z = pushCand.Z.blend(triToTarget.Z, keepRaw);

            FloatVector lenSq = Vector3Wide.LengthSquared(triToTarget).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
            Vector3Wide.Scale(triToTarget, BepuSimd.ONE_F.div(lenSq.sqrt()), nextNormal);
        }
        return terminatedLanes;
    }

    public static <TShapeA extends IConvexShape, TShapeWideA extends IShapeWide<TShapeA>,
            TShapeB extends IConvexShape, TShapeWideB extends IShapeWide<TShapeB>>
    void FindMinimumDepth(TShapeWideA a, TShapeWideB b, Vector3Wide localOffsetB, Matrix3x3Wide localOrientationB,
                          ISupportFinder<TShapeA, TShapeWideA> sfA, ISupportFinder<TShapeB, TShapeWideB> sfB,
                          Vector3Wide initialNormal, IntVector inactiveLanes,
                          FloatVector searchEpsilon, FloatVector minimumDepthThreshold,
                          int maximumIterations, boolean trackWitness, DepthResult out) {
        Vector3Wide initSupport = new Vector3Wide();
        Vector3Wide initSupportOnA = trackWitness ? new Vector3Wide() : null;
        FindSupport(a, b, localOffsetB, localOrientationB, sfA, sfB, initialNormal, inactiveLanes, initSupport, initSupportOnA);
        FloatVector initialDepth = Vector3Wide.Dot(initSupport, initialNormal);
        Simplex simplex = Create(initSupport, initSupportOnA);
        FindMinimumDepth(a, b, localOffsetB, localOrientationB, sfA, sfB, simplex, initialNormal, initialDepth,
                inactiveLanes, searchEpsilon, minimumDepthThreshold, maximumIterations, trackWitness, out);
    }

    public static <TShapeA extends IConvexShape, TShapeWideA extends IShapeWide<TShapeA>,
            TShapeB extends IConvexShape, TShapeWideB extends IShapeWide<TShapeB>>
    void FindMinimumDepth(TShapeWideA a, TShapeWideB b, Vector3Wide localOffsetB, Matrix3x3Wide localOrientationB,
                          ISupportFinder<TShapeA, TShapeWideA> sfA, ISupportFinder<TShapeB, TShapeWideB> sfB,
                          Simplex simplex, Vector3Wide initialNormal, FloatVector initialDepth,
                          IntVector inactiveLanes, FloatVector convergenceThreshold, FloatVector minimumDepthThreshold,
                          int maximumIterations, boolean trackWitness, DepthResult out) {
        FloatVector depthThreshold = minimumDepthThreshold;
        if (sfA.HasMargin()) depthThreshold = depthThreshold.sub(sfA.GetMargin(a));
        if (sfB.HasMargin()) depthThreshold = depthThreshold.sub(sfB.GetMargin(b));

        IntVector terminatedLanes = BepuSimd.fromFloatMask(initialDepth.lt(depthThreshold)).or(inactiveLanes);
        out.RefinedNormal.copyFrom(initialNormal);
        out.Depth = initialDepth;

        if (!terminatedLanes.lt(BepuSimd.ZERO_I).allTrue()) {
            Vector3Wide normal = new Vector3Wide();
            terminatedLanes = getNextNormal(simplex, false, null, null, terminatedLanes,
                    out.RefinedNormal, out.Depth, convergenceThreshold, trackWitness, normal);
            Vector3Wide support = new Vector3Wide();
            Vector3Wide supportOnA = trackWitness ? new Vector3Wide() : null;

            for (int i = 0; i < maximumIterations; ++i) {
                if (terminatedLanes.lt(BepuSimd.ZERO_I).allTrue()) break;
                FindSupport(a, b, localOffsetB, localOrientationB, sfA, sfB, normal, terminatedLanes, support, supportOnA);
                FloatVector depth = Vector3Wide.Dot(support, normal);

                VectorMask<Float> useNew = depth.lt(out.Depth).and(BepuSimd.toFloatMask(terminatedLanes).not());
                out.Depth = out.Depth.blend(depth, useNew);
                out.RefinedNormal.X = out.RefinedNormal.X.blend(normal.X, useNew);
                out.RefinedNormal.Y = out.RefinedNormal.Y.blend(normal.Y, useNew);
                out.RefinedNormal.Z = out.RefinedNormal.Z.blend(normal.Z, useNew);

                terminatedLanes = terminatedLanes.or(BepuSimd.fromFloatMask(out.Depth.compare(jdk.incubator.vector.VectorOperators.LE, depthThreshold)));
                if (terminatedLanes.lt(BepuSimd.ZERO_I).allTrue()) break;

                terminatedLanes = getNextNormal(simplex, true, support, supportOnA, terminatedLanes,
                        out.RefinedNormal, out.Depth, convergenceThreshold, trackWitness, normal);
            }
        }
        if (sfA.HasMargin()) out.Depth = out.Depth.add(sfA.GetMargin(a));
        if (sfB.HasMargin()) out.Depth = out.Depth.add(sfB.GetMargin(b));

        if (trackWitness) {
            FloatVector invDen = BepuSimd.ONE_F.div(simplex.WeightDenominator.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)));
            FloatVector wA = simplex.A.Weight.mul(invDen);
            FloatVector wB = simplex.B.Weight.mul(invDen);
            FloatVector wC = simplex.C.Weight.mul(invDen);
            out.WitnessOnA.X = simplex.A.SupportOnA.X.mul(wA).add(simplex.B.SupportOnA.X.mul(wB)).add(simplex.C.SupportOnA.X.mul(wC));
            out.WitnessOnA.Y = simplex.A.SupportOnA.Y.mul(wA).add(simplex.B.SupportOnA.Y.mul(wB)).add(simplex.C.SupportOnA.Y.mul(wC));
            out.WitnessOnA.Z = simplex.A.SupportOnA.Z.mul(wA).add(simplex.B.SupportOnA.Z.mul(wB)).add(simplex.C.SupportOnA.Z.mul(wC));
            if (sfA.HasMargin()) {
                FloatVector m = sfA.GetMargin(a);
                out.WitnessOnA.X = out.WitnessOnA.X.add(out.RefinedNormal.X.mul(m));
                out.WitnessOnA.Y = out.WitnessOnA.Y.add(out.RefinedNormal.Y.mul(m));
                out.WitnessOnA.Z = out.WitnessOnA.Z.add(out.RefinedNormal.Z.mul(m));
            }
        }
    }

    public static final class Vertex {
        public Vector3Wide Support = new Vector3Wide();
        public Vector3Wide SupportOnA = new Vector3Wide();
        public FloatVector Weight = BepuSimd.ZERO_F;
        public IntVector Exists = BepuSimd.ZERO_I;
    }

    public static final class Simplex {
        public final Vertex A = new Vertex();
        public final Vertex B = new Vertex();
        public final Vertex C = new Vertex();
        public FloatVector WeightDenominator = BepuSimd.ONE_F;
    }

    public static final class DepthResult {
        public final Vector3Wide RefinedNormal = new Vector3Wide();
        public final Vector3Wide WitnessOnA = new Vector3Wide();
        public FloatVector Depth = BepuSimd.ZERO_F;
    }
}
