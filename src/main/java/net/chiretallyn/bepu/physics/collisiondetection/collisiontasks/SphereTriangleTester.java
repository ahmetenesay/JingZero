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
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.physics.collidables.Triangle;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.physics.collisiondetection.MeshReduction;
import net.chiretallyn.bepu.utilities.*;

/**
 * Wide SIMD pair tester for Sphere vs Triangle.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/SphereTriangleTester.cs}</p>
 */
public final class SphereTriangleTester implements ConvexCollisionTask.IPairTester<Sphere.SphereWide, Triangle.TriangleWide, ConvexContactManifoldWide.Convex1ContactManifoldWide> {
    @Override
    public int BatchSize() {
        return 32;
    }

    @Override
    public ConvexContactManifoldWide.Convex1ContactManifoldWide Test(
            Sphere.SphereWide a, Triangle.TriangleWide b, FloatVector speculativeMargin,
            Vector3Wide offsetB, QuaternionWide orientationB, int pairCount) {
        ConvexContactManifoldWide.Convex1ContactManifoldWide manifold = new ConvexContactManifoldWide.Convex1ContactManifoldWide();
        Matrix3x3Wide rB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationB, rB);
        Vector3Wide localOffsetB = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, rB, localOffsetB);

        Vector3Wide ab = new Vector3Wide(), ac = new Vector3Wide(), pa = new Vector3Wide(), localTriN = new Vector3Wide();
        Vector3Wide.Subtract(b.B, b.A, ab);
        Vector3Wide.Subtract(b.C, b.A, ac);
        Vector3Wide.Add(b.A, localOffsetB, pa);
        Vector3Wide.CrossWithoutOverlap(ab, ac, localTriN);
        FloatVector triNLen = Vector3Wide.Length(localTriN);
        FloatVector invTriNLen = BepuSimd.ONE_F.div(triNLen.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)));
        Vector3Wide.Scale(localTriN, invTriNLen, localTriN);

        Vector3Wide paxab = new Vector3Wide(), acxpa = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(pa, ab, paxab);
        Vector3Wide.CrossWithoutOverlap(ac, pa, acxpa);
        FloatVector eAB = Vector3Wide.Dot(paxab, localTriN);
        FloatVector eAC = Vector3Wide.Dot(acxpa, localTriN);
        FloatVector eBC = BepuSimd.ONE_F.sub(eAB.add(eAC).mul(invTriNLen));

        VectorMask<Float> outAB = eAB.lt(BepuSimd.ZERO_F);
        VectorMask<Float> outAC = eAC.lt(BepuSimd.ZERO_F);
        VectorMask<Float> outBC = eBC.lt(BepuSimd.ZERO_F);
        VectorMask<Float> outAny = outAB.or(outAC).or(outBC);

        Vector3Wide localClosest = new Vector3Wide();
        // Edge path
        Vector3Wide bc = new Vector3Wide(), edgeDir = new Vector3Wide(), edgeStart = new Vector3Wide();
        Vector3Wide.Subtract(b.C, b.B, bc);
        edgeDir.X = ab.X.blend(ac.X, outAC).blend(bc.X, outBC);
        edgeDir.Y = ab.Y.blend(ac.Y, outAC).blend(bc.Y, outBC);
        edgeDir.Z = ab.Z.blend(ac.Z, outAC).blend(bc.Z, outBC);
        edgeStart.X = b.A.X.blend(b.B.X, outBC);
        edgeStart.Y = b.A.Y.blend(b.B.Y, outBC);
        edgeStart.Z = b.A.Z.blend(b.B.Z, outBC);

        Vector3Wide negStartToP = new Vector3Wide();
        Vector3Wide.Add(localOffsetB, edgeStart, negStartToP);
        FloatVector edgeDotEdge = Vector3Wide.Dot(edgeDir, edgeDir).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        FloatVector edgeScale = Vector3Wide.Dot(negStartToP, edgeDir).neg().div(edgeDotEdge).max(BepuSimd.ZERO_F).min(BepuSimd.ONE_F);
        Vector3Wide pointOnEdge = new Vector3Wide();
        pointOnEdge.X = edgeStart.X.add(edgeDir.X.mul(edgeScale));
        pointOnEdge.Y = edgeStart.Y.add(edgeDir.Y.mul(edgeScale));
        pointOnEdge.Z = edgeStart.Z.add(edgeDir.Z.mul(edgeScale));

        // Face path
        FloatVector paN = Vector3Wide.Dot(localTriN, pa);
        Vector3Wide pointOnFace = new Vector3Wide();
        pointOnFace.X = localTriN.X.mul(paN).sub(localOffsetB.X);
        pointOnFace.Y = localTriN.Y.mul(paN).sub(localOffsetB.Y);
        pointOnFace.Z = localTriN.Z.mul(paN).sub(localOffsetB.Z);

        localClosest.X = pointOnFace.X.blend(pointOnEdge.X, outAny);
        localClosest.Y = pointOnFace.Y.blend(pointOnEdge.Y, outAny);
        localClosest.Z = pointOnFace.Z.blend(pointOnEdge.Z, outAny);

        manifold.FeatureId = IntVector.broadcast(BepuSimd.INT_SPECIES, MeshReduction.FaceCollisionFlag)
                .blend(BepuSimd.ZERO_I, BepuSimd.toIntMask(BepuSimd.fromFloatMask(outAny)));

        Matrix3x3Wide.TransformWithoutOverlap(localClosest, rB, manifold.OffsetA);
        Vector3Wide.Add(manifold.OffsetA, offsetB, manifold.OffsetA);
        FloatVector dist = Vector3Wide.Length(manifold.OffsetA);
        FloatVector safeDist = dist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f));
        Vector3Wide.Scale(manifold.OffsetA, BepuSimd.NEG_ONE_F.div(safeDist), manifold.Normal);
        manifold.Depth = a.Radius.sub(dist);

        Vector3Wide localNormal = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(manifold.Normal, rB, localNormal);
        FloatVector faceDotNormal = Vector3Wide.Dot(localTriN, localNormal);
        IntVector nondeg = Triangle.TriangleWide.ComputeNondegenerateTriangleMask(ab, ac, triNLen);
        VectorMask<Float> valid = dist.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F)
                .and(BepuSimd.toFloatMask(nondeg))
                .and(faceDotNormal.compare(jdk.incubator.vector.VectorOperators.LE, -Triangle.TriangleWide.BackfaceNormalDotRejectionThreshold))
                .and(manifold.Depth.compare(jdk.incubator.vector.VectorOperators.GE, speculativeMargin.neg()));
        manifold.ContactExists = BepuSimd.fromFloatMask(valid);
        return manifold;
    }
}
