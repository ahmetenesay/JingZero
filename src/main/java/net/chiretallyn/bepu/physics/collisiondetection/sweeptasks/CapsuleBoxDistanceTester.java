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
import net.chiretallyn.bepu.physics.collidables.Box;
import net.chiretallyn.bepu.physics.collidables.Capsule;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Matrix3x3Wide;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Analytic distance tester for Capsule vs Box sweeps.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/CapsuleBoxDistanceTester.cs}</p>
 */
public final class CapsuleBoxDistanceTester implements ConvexSweepTaskCommon.IPairDistanceTester<Capsule.CapsuleWide, Box.BoxWide> {

    private static void testBoxEdge(
            FloatVector offAX, FloatVector offAY, FloatVector offAZ,
            FloatVector capAxisX, FloatVector capAxisY, FloatVector capAxisZ,
            FloatVector boxHW, FloatVector boxHH, FloatVector boxHL,
            FloatVector[] out4) {
        FloatVector len = capAxisX.mul(capAxisX).add(capAxisY.mul(capAxisY)).sqrt();
        VectorMask<Float> fallback = len.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-7f));
        FloatVector invLen = BepuSimd.ONE_F.div(len.blend(BepuSimd.ONE_F, fallback));
        FloatVector nX = capAxisY.neg().mul(invLen).blend(BepuSimd.ONE_F, fallback);
        FloatVector nY = capAxisX.mul(invLen).blend(BepuSimd.ZERO_F, fallback);
        FloatVector nZ = BepuSimd.ZERO_F;
        FloatVector depth = nX.abs().mul(boxHW).add(nY.abs().mul(boxHH)).sub(offAX.mul(nX).add(offAY.mul(nY)).abs());
        out4[0] = depth;
        out4[1] = nX;
        out4[2] = nY;
        out4[3] = nZ;
    }

    private static void getEdgeClosestPoint(
            Vector3Wide normal, IntVector edgeDirIdx, Box.BoxWide box,
            Vector3Wide offsetA, Vector3Wide capAxis, FloatVector capHalfLen, Vector3Wide closestOut) {
        VectorMask<Float> flip = Vector3Wide.Dot(normal, offsetA).lt(BepuSimd.ZERO_F);
        normal.X = normal.X.blend(normal.X.neg(), flip);
        normal.Y = normal.Y.blend(normal.Y.neg(), flip);
        normal.Z = normal.Z.blend(normal.Z.neg(), flip);

        Vector3Wide boxEdgeCenter = new Vector3Wide(
                box.HalfWidth.neg().blend(box.HalfWidth, normal.X.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F)).blend(BepuSimd.ZERO_F, normal.X.eq(BepuSimd.ZERO_F)),
                box.HalfHeight.neg().blend(box.HalfHeight, normal.Y.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F)).blend(BepuSimd.ZERO_F, normal.Y.eq(BepuSimd.ZERO_F)),
                box.HalfLength.neg().blend(box.HalfLength, normal.Z.compare(jdk.incubator.vector.VectorOperators.GT, BepuSimd.ZERO_F)).blend(BepuSimd.ZERO_F, normal.Z.eq(BepuSimd.ZERO_F)));

        VectorMask<Float> useX = BepuSimd.toFloatMask(BepuSimd.fromIntMask(edgeDirIdx.eq(BepuSimd.ZERO_I)));
        VectorMask<Float> useY = BepuSimd.toFloatMask(BepuSimd.fromIntMask(edgeDirIdx.eq(IntVector.broadcast(BepuSimd.INT_SPECIES, 1))));
        VectorMask<Float> useZ = BepuSimd.toFloatMask(BepuSimd.fromIntMask(edgeDirIdx.eq(IntVector.broadcast(BepuSimd.INT_SPECIES, 2))));
        Vector3Wide boxEdgeDir = new Vector3Wide(
                BepuSimd.ZERO_F.blend(BepuSimd.ONE_F, useX),
                BepuSimd.ZERO_F.blend(BepuSimd.ONE_F, useY),
                BepuSimd.ZERO_F.blend(BepuSimd.ONE_F, useZ));

        Vector3Wide ab = new Vector3Wide();
        Vector3Wide.Subtract(boxEdgeCenter, offsetA, ab);
        FloatVector abda = Vector3Wide.Dot(ab, capAxis);
        FloatVector abdb = Vector3Wide.Dot(ab, boxEdgeDir);
        FloatVector dadb = Vector3Wide.Dot(capAxis, boxEdgeDir);
        FloatVector ta = abda.sub(abdb.mul(dadb))
                .div(BepuSimd.ONE_F.sub(dadb.mul(dadb)).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f)));
        FloatVector bHalfExt = box.HalfLength.blend(box.HalfHeight, useY).blend(box.HalfWidth, useX);
        FloatVector bOntoA = bHalfExt.mul(dadb.abs());
        FloatVector negHalf = capHalfLen.neg();
        FloatVector taMin = negHalf.max(capHalfLen.min(abda.sub(bOntoA)));
        FloatVector taMax = capHalfLen.min(negHalf.max(abda.add(bOntoA)));
        ta = ta.max(taMin).min(taMax);
        Vector3Wide.Scale(capAxis, ta, closestOut);
        Vector3Wide.Add(offsetA, closestOut, closestOut);
    }

    private static FloatVector testEndpointNormal(
            Vector3Wide offsetA, Vector3Wide capAxis, FloatVector capHalfLen, Vector3Wide endpoint,
            Box.BoxWide box, Vector3Wide normalOut) {
        Vector3Wide clamped = new Vector3Wide(
                endpoint.X.max(box.HalfWidth.neg()).min(box.HalfWidth),
                endpoint.Y.max(box.HalfHeight.neg()).min(box.HalfHeight),
                endpoint.Z.max(box.HalfLength.neg()).min(box.HalfLength));
        Vector3Wide.Subtract(endpoint, clamped, normalOut);
        FloatVector len = Vector3Wide.Length(normalOut);
        Vector3Wide.Scale(normalOut, BepuSimd.ONE_F.div(len.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), normalOut);
        FloatVector baN = Vector3Wide.Dot(offsetA, normalOut);
        FloatVector daN = Vector3Wide.Dot(capAxis, normalOut);
        FloatVector depth = normalOut.X.abs().mul(box.HalfWidth)
                .add(normalOut.Y.abs().mul(box.HalfHeight))
                .add(normalOut.Z.abs().mul(box.HalfLength))
                .add(daN.mul(capHalfLen).abs())
                .sub(baN.abs());
        return FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE)
                .blend(depth, len.compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f)));
    }

    private static FloatVector testVertexAxis(
            Box.BoxWide box, Vector3Wide offsetA, Vector3Wide capAxis, FloatVector capHalfLen,
            Vector3Wide normalOut, Vector3Wide closestOut) {
        FloatVector clampedDot = Vector3Wide.Dot(offsetA, capAxis).max(capHalfLen.neg()).min(capHalfLen);
        Vector3Wide axisOff = new Vector3Wide(), closestOnAxis = new Vector3Wide();
        Vector3Wide.Scale(capAxis, clampedDot, axisOff);
        Vector3Wide.Subtract(offsetA, axisOff, closestOnAxis);
        Vector3Wide vertex = new Vector3Wide(
                box.HalfWidth.blend(box.HalfWidth.neg(), closestOnAxis.X.lt(BepuSimd.ZERO_F)),
                box.HalfHeight.blend(box.HalfHeight.neg(), closestOnAxis.Y.lt(BepuSimd.ZERO_F)),
                box.HalfLength.blend(box.HalfLength.neg(), closestOnAxis.Z.lt(BepuSimd.ZERO_F)));

        Vector3Wide capToVtx = new Vector3Wide(), vtxAxisOff = new Vector3Wide(), vtxToCap = new Vector3Wide();
        Vector3Wide.Subtract(vertex, offsetA, capToVtx);
        Vector3Wide.Scale(capAxis, Vector3Wide.Dot(capToVtx, capAxis), vtxAxisOff);
        Vector3Wide.Add(vtxAxisOff, offsetA, closestOut);
        Vector3Wide.Subtract(closestOut, vertex, vtxToCap);
        FloatVector len = Vector3Wide.Length(vtxToCap);
        Vector3Wide.Scale(vtxToCap, BepuSimd.ONE_F.div(len.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), normalOut);
        FloatVector depth = normalOut.X.abs().mul(box.HalfWidth)
                .add(normalOut.Y.abs().mul(box.HalfHeight))
                .add(normalOut.Z.abs().mul(box.HalfLength))
                .sub(Vector3Wide.Dot(offsetA, normalOut).abs());
        return depth.blend(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE),
                len.lt(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f)));
    }

    @Override
    public void Test(Capsule.CapsuleWide a, Box.BoxWide b, Vector3Wide offsetB,
                     QuaternionWide orientationA, QuaternionWide orientationB,
                     IntVector inactiveLanes, ConvexSweepTaskCommon.DistanceResult out) {
        Matrix3x3Wide rB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationB, rB);
        Vector3Wide capAxis = QuaternionWide.TransformUnitY(orientationA);
        Vector3Wide localCapAxis = new Vector3Wide(), localOffsetB = new Vector3Wide(), localOffsetA = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(capAxis, rB, localCapAxis);
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, rB, localOffsetB);
        Vector3Wide.Negate(localOffsetB, localOffsetA);

        Vector3Wide epOff = new Vector3Wide(), ep0 = new Vector3Wide(), ep1 = new Vector3Wide();
        Vector3Wide.Scale(localCapAxis, a.HalfLength, epOff);
        Vector3Wide.Subtract(localOffsetA, epOff, ep0);
        Vector3Wide.Add(localOffsetA, epOff, ep1);

        Vector3Wide localNormal = new Vector3Wide(), candNormal = new Vector3Wide();
        FloatVector depth = testEndpointNormal(localOffsetA, localCapAxis, a.HalfLength, ep0, b, localNormal);
        FloatVector depthCand = testEndpointNormal(localOffsetA, localCapAxis, a.HalfLength, ep1, b, candNormal);
        VectorMask<Float> useEp1 = depthCand.lt(depth);
        depth = depth.min(depthCand);
        localNormal.X = localNormal.X.blend(candNormal.X, useEp1);
        localNormal.Y = localNormal.Y.blend(candNormal.Y, useEp1);
        localNormal.Z = localNormal.Z.blend(candNormal.Z, useEp1);

        VectorMask<Float> pickEp1 = Vector3Wide.Dot(localCapAxis, localNormal).lt(BepuSimd.ZERO_F);
        Vector3Wide localClosest = new Vector3Wide(
                ep0.X.blend(ep1.X, pickEp1),
                ep0.Y.blend(ep1.Y, pickEp1),
                ep0.Z.blend(ep1.Z, pickEp1));

        FloatVector[] tmp = new FloatVector[4];
        testBoxEdge(localOffsetA.Y, localOffsetA.Z, localOffsetA.X, localCapAxis.Y, localCapAxis.Z, localCapAxis.X,
                b.HalfHeight, b.HalfLength, b.HalfWidth, tmp);
        FloatVector edgeDepth = tmp[0];
        Vector3Wide edgeNormal = new Vector3Wide(tmp[3], tmp[1], tmp[2]);
        IntVector edgeDirIdx = BepuSimd.ZERO_I;

        testBoxEdge(localOffsetA.Z, localOffsetA.X, localOffsetA.Y, localCapAxis.Z, localCapAxis.X, localCapAxis.Y,
                b.HalfLength, b.HalfWidth, b.HalfHeight, tmp);
        VectorMask<Float> useE1 = tmp[0].lt(edgeDepth);
        edgeDepth = edgeDepth.min(tmp[0]);
        edgeNormal.X = edgeNormal.X.blend(tmp[2], useE1);
        edgeNormal.Y = edgeNormal.Y.blend(tmp[3], useE1);
        edgeNormal.Z = edgeNormal.Z.blend(tmp[1], useE1);
        edgeDirIdx = edgeDirIdx.blend(IntVector.broadcast(BepuSimd.INT_SPECIES, 1), BepuSimd.toIntMask(BepuSimd.fromFloatMask(useE1)));

        testBoxEdge(localOffsetA.X, localOffsetA.Y, localOffsetA.Z, localCapAxis.X, localCapAxis.Y, localCapAxis.Z,
                b.HalfWidth, b.HalfHeight, b.HalfLength, tmp);
        VectorMask<Float> useE2 = tmp[0].lt(edgeDepth);
        edgeDepth = edgeDepth.min(tmp[0]);
        edgeNormal.X = edgeNormal.X.blend(tmp[1], useE2);
        edgeNormal.Y = edgeNormal.Y.blend(tmp[2], useE2);
        edgeNormal.Z = edgeNormal.Z.blend(tmp[3], useE2);
        edgeDirIdx = edgeDirIdx.blend(IntVector.broadcast(BepuSimd.INT_SPECIES, 2), BepuSimd.toIntMask(BepuSimd.fromFloatMask(useE2)));

        if (edgeDepth.lt(depth).anyTrue()) {
            Vector3Wide edgeClosest = new Vector3Wide();
            getEdgeClosestPoint(edgeNormal, edgeDirIdx, b, localOffsetA, localCapAxis, a.HalfLength, edgeClosest);
            VectorMask<Float> useEdge = edgeDepth.lt(depth);
            depth = depth.min(edgeDepth);
            localNormal.X = localNormal.X.blend(edgeNormal.X, useEdge);
            localNormal.Y = localNormal.Y.blend(edgeNormal.Y, useEdge);
            localNormal.Z = localNormal.Z.blend(edgeNormal.Z, useEdge);
            localClosest.X = localClosest.X.blend(edgeClosest.X, useEdge);
            localClosest.Y = localClosest.Y.blend(edgeClosest.Y, useEdge);
            localClosest.Z = localClosest.Z.blend(edgeClosest.Z, useEdge);
        }

        Vector3Wide vtxClosest = new Vector3Wide();
        depthCand = testVertexAxis(b, localOffsetA, localCapAxis, a.HalfLength, candNormal, vtxClosest);
        VectorMask<Float> useVtx = depthCand.lt(depth);
        depth = depth.min(depthCand);
        localNormal.X = localNormal.X.blend(candNormal.X, useVtx);
        localNormal.Y = localNormal.Y.blend(candNormal.Y, useVtx);
        localNormal.Z = localNormal.Z.blend(candNormal.Z, useVtx);
        localClosest.X = localClosest.X.blend(vtxClosest.X, useVtx);
        localClosest.Y = localClosest.Y.blend(vtxClosest.Y, useVtx);
        localClosest.Z = localClosest.Z.blend(vtxClosest.Z, useVtx);

        Matrix3x3Wide.TransformWithoutOverlap(localNormal, rB, out.Normal);
        Matrix3x3Wide.TransformWithoutOverlap(localClosest, rB, out.ClosestA);
        Vector3Wide.Add(out.ClosestA, offsetB, out.ClosestA);
        Vector3Wide closestOff = new Vector3Wide();
        Vector3Wide.Scale(out.Normal, a.Radius, closestOff);
        Vector3Wide.Subtract(out.ClosestA, closestOff, out.ClosestA);
        out.Distance = depth.neg().sub(a.Radius);
        out.Intersected = BepuSimd.fromFloatMask(out.Distance.lt(BepuSimd.ZERO_F));
    }
}
