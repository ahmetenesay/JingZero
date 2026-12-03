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
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.physics.collidables.Triangle;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Matrix3x3Wide;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Analytic distance tester for Sphere vs Triangle sweeps.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/SphereTriangleDistanceTester.cs}</p>
 */
public final class SphereTriangleDistanceTester implements ConvexSweepTaskCommon.IPairDistanceTester<Sphere.SphereWide, Triangle.TriangleWide> {
    @Override
    public void Test(Sphere.SphereWide a, Triangle.TriangleWide b, Vector3Wide offsetB,
                     QuaternionWide orientationA, QuaternionWide orientationB,
                     IntVector inactiveLanes, ConvexSweepTaskCommon.DistanceResult out) {
        Matrix3x3Wide rB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationB, rB);
        Vector3Wide localOffsetB = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, rB, localOffsetB);

        Vector3Wide ab = new Vector3Wide(), ac = new Vector3Wide(), pa = new Vector3Wide(), localTriN = new Vector3Wide();
        Vector3Wide.Subtract(b.B, b.A, ab);
        Vector3Wide.Subtract(b.C, b.A, ac);
        Vector3Wide.Add(b.A, localOffsetB, pa);
        Vector3Wide.CrossWithoutOverlap(ab, ac, localTriN);
        FloatVector paN = Vector3Wide.Dot(localTriN, pa);

        Vector3Wide paxab = new Vector3Wide(), acxpa = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(pa, ab, paxab);
        Vector3Wide.CrossWithoutOverlap(ac, pa, acxpa);
        FloatVector edgeTestAB = Vector3Wide.Dot(paxab, localTriN);
        FloatVector edgeTestAC = Vector3Wide.Dot(acxpa, localTriN);
        FloatVector triNLenSq = Vector3Wide.Dot(localTriN, localTriN);
        FloatVector edgeTestBC = triNLenSq.sub(edgeTestAB).sub(edgeTestAC);

        VectorMask<Float> outAB = edgeTestAB.lt(BepuSimd.ZERO_F);
        VectorMask<Float> outAC = edgeTestAC.lt(BepuSimd.ZERO_F);
        VectorMask<Float> outBC = edgeTestBC.lt(BepuSimd.ZERO_F);
        VectorMask<Float> outAny = outAB.or(outAC).or(outBC);
        Vector3Wide localClosest = new Vector3Wide();

        if (outAny.anyTrue()) {
            Vector3Wide bc = new Vector3Wide();
            Vector3Wide.Subtract(b.C, b.B, bc);
            Vector3Wide edgeDir = new Vector3Wide(
                    ab.X.blend(ac.X, outAC).blend(bc.X, outBC),
                    ab.Y.blend(ac.Y, outAC).blend(bc.Y, outBC),
                    ab.Z.blend(ac.Z, outAC).blend(bc.Z, outBC));
            Vector3Wide edgeStart = new Vector3Wide(
                    b.A.X.blend(b.B.X, outBC),
                    b.A.Y.blend(b.B.Y, outBC),
                    b.A.Z.blend(b.B.Z, outBC));
            Vector3Wide negStartToP = new Vector3Wide();
            Vector3Wide.Add(localOffsetB, edgeStart, negStartToP);
            FloatVector edgeDotEdge = Vector3Wide.Dot(edgeDir, edgeDir).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
            FloatVector scale = Vector3Wide.Dot(negStartToP, edgeDir).neg().div(edgeDotEdge).min(BepuSimd.ONE_F).max(BepuSimd.ZERO_F);
            localClosest.X = localClosest.X.blend(edgeStart.X.add(edgeDir.X.mul(scale)), outAny);
            localClosest.Y = localClosest.Y.blend(edgeStart.Y.add(edgeDir.Y.mul(scale)), outAny);
            localClosest.Z = localClosest.Z.blend(edgeStart.Z.add(edgeDir.Z.mul(scale)), outAny);
        }
        if (outAny.not().anyTrue()) {
            FloatVector nScale = paN.div(triNLenSq.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)));
            VectorMask<Float> inside = outAny.not();
            localClosest.X = localClosest.X.blend(localTriN.X.mul(nScale).sub(localOffsetB.X), inside);
            localClosest.Y = localClosest.Y.blend(localTriN.Y.mul(nScale).sub(localOffsetB.Y), inside);
            localClosest.Z = localClosest.Z.blend(localTriN.Z.mul(nScale).sub(localOffsetB.Z), inside);
        }

        Vector3Wide localNormal = new Vector3Wide();
        Vector3Wide.Add(localOffsetB, localClosest, localNormal);
        FloatVector localLen = Vector3Wide.Length(localNormal);
        Vector3Wide.Scale(localNormal, BepuSimd.NEG_ONE_F.div(localLen.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), localNormal);
        Matrix3x3Wide.TransformWithoutOverlap(localNormal, rB, out.Normal);
        Vector3Wide.Scale(out.Normal, a.Radius.neg(), out.ClosestA);
        out.Distance = localLen.sub(a.Radius);
        out.Intersected = BepuSimd.fromFloatMask(out.Distance.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F));
    }
}
