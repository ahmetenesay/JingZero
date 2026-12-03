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
import net.chiretallyn.bepu.physics.collidables.Capsule;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Analytic distance tester for Capsule vs Capsule sweeps.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/CapsulePairDistanceTester.cs}</p>
 */
public final class CapsulePairDistanceTester implements ConvexSweepTaskCommon.IPairDistanceTester<Capsule.CapsuleWide, Capsule.CapsuleWide> {
    @Override
    public void Test(Capsule.CapsuleWide a, Capsule.CapsuleWide b, Vector3Wide offsetB,
                     QuaternionWide orientationA, QuaternionWide orientationB,
                     IntVector inactiveLanes, ConvexSweepTaskCommon.DistanceResult out) {
        Vector3Wide da = QuaternionWide.TransformUnitY(orientationA);
        Vector3Wide db = QuaternionWide.TransformUnitY(orientationB);
        FloatVector daOffsetB = Vector3Wide.Dot(da, offsetB);
        FloatVector dbOffsetB = Vector3Wide.Dot(db, offsetB);
        FloatVector dadb = Vector3Wide.Dot(da, db);
        FloatVector ta = daOffsetB.sub(dbOffsetB.mul(dadb))
                .div(BepuSimd.ONE_F.sub(dadb.mul(dadb)).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f)));
        FloatVector tb = ta.mul(dadb).sub(dbOffsetB);

        FloatVector absdadb = dadb.abs();
        FloatVector bOntoA = b.HalfLength.mul(absdadb);
        FloatVector aOntoB = a.HalfLength.mul(absdadb);
        FloatVector negAHalf = a.HalfLength.neg(), negBHalf = b.HalfLength.neg();
        FloatVector aMin = negAHalf.max(a.HalfLength.min(daOffsetB.sub(bOntoA)));
        FloatVector aMax = a.HalfLength.min(negAHalf.max(daOffsetB.add(bOntoA)));
        FloatVector bMin = negBHalf.max(b.HalfLength.min(aOntoB.neg().sub(dbOffsetB)));
        FloatVector bMax = b.HalfLength.min(negBHalf.max(aOntoB.sub(dbOffsetB)));
        ta = ta.max(aMin).min(aMax);
        tb = tb.max(bMin).min(bMax);

        Vector3Wide closestB = new Vector3Wide(), aOffset = new Vector3Wide();
        Vector3Wide.Scale(da, ta, out.ClosestA);
        Vector3Wide.Scale(db, tb, closestB);
        Vector3Wide.Add(closestB, offsetB, closestB);
        Vector3Wide.Subtract(out.ClosestA, closestB, out.Normal);
        FloatVector dist = Vector3Wide.Length(out.Normal);
        Vector3Wide.Scale(out.Normal, BepuSimd.ONE_F.div(dist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), out.Normal);
        Vector3Wide.Scale(out.Normal, a.Radius, aOffset);
        Vector3Wide.Subtract(out.ClosestA, aOffset, out.ClosestA);
        out.Distance = dist.sub(a.Radius).sub(b.Radius);
        out.Intersected = BepuSimd.fromFloatMask(out.Distance.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F));
    }
}
