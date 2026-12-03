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
import net.chiretallyn.bepu.physics.collidables.Cylinder;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.CapsuleCylinderTester;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Analytic distance tester for Capsule vs Cylinder sweeps.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/CapsuleCylinderDistanceTester.cs}</p>
 */
public final class CapsuleCylinderDistanceTester implements ConvexSweepTaskCommon.IPairDistanceTester<Capsule.CapsuleWide, Cylinder.CylinderWide> {
    @Override
    public void Test(Capsule.CapsuleWide a, Cylinder.CylinderWide b, Vector3Wide offsetB,
                     QuaternionWide orientationA, QuaternionWide orientationB,
                     IntVector inactiveLanes, ConvexSweepTaskCommon.DistanceResult out) {
        QuaternionWide invOriB = new QuaternionWide(), localOriA = new QuaternionWide();
        QuaternionWide.Conjugate(orientationB, invOriB);
        QuaternionWide.ConcatenateWithoutOverlap(orientationA, invOriB, localOriA);
        Vector3Wide capAxis = QuaternionWide.TransformUnitY(localOriA);
        Vector3Wide localOffsetB = new Vector3Wide(), localOffsetA = new Vector3Wide();
        QuaternionWide.TransformWithoutOverlap(offsetB, invOriB, localOffsetB);
        Vector3Wide.Negate(localOffsetB, localOffsetA);

        Vector3Wide offsetFromCylToSeg = new Vector3Wide();
        FloatVector t = CapsuleCylinderTester.GetClosestPointBetweenLineSegmentAndCylinder(
                localOffsetA, capAxis, a.HalfLength, b, BepuSimd.ZERO_I, offsetFromCylToSeg);
        FloatVector dist = Vector3Wide.Length(offsetFromCylToSeg);
        Vector3Wide localNormal = new Vector3Wide();
        Vector3Wide.Scale(offsetFromCylToSeg, BepuSimd.ONE_F.div(dist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), localNormal);
        out.Distance = dist.sub(a.Radius);
        out.Intersected = BepuSimd.fromFloatMask(out.Distance.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F));

        QuaternionWide.TransformWithoutOverlap(localNormal, orientationB, out.Normal);
        Vector3Wide localClosestA = new Vector3Wide(), normalOffset = new Vector3Wide();
        Vector3Wide.Scale(capAxis, t, localClosestA);
        Vector3Wide.Scale(localNormal, a.Radius, normalOffset);
        Vector3Wide.Subtract(localClosestA, normalOffset, localClosestA);
        Vector3Wide.Add(localClosestA, localOffsetA, localClosestA);
        QuaternionWide.TransformWithoutOverlap(localClosestA, orientationB, out.ClosestA);
        Vector3Wide.Add(out.ClosestA, offsetB, out.ClosestA);
    }
}
