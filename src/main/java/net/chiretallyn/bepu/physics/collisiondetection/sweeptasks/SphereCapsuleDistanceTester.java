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
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Analytic distance tester for Sphere vs Capsule sweeps.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/SphereCapsuleDistanceTester.cs}</p>
 */
public final class SphereCapsuleDistanceTester implements ConvexSweepTaskCommon.IPairDistanceTester<Sphere.SphereWide, Capsule.CapsuleWide> {
    @Override
    public void Test(Sphere.SphereWide a, Capsule.CapsuleWide b, Vector3Wide offsetB,
                     QuaternionWide orientationA, QuaternionWide orientationB,
                     IntVector inactiveLanes, ConvexSweepTaskCommon.DistanceResult out) {
        Vector3Wide x = new Vector3Wide(), y = new Vector3Wide();
        QuaternionWide.TransformUnitXY(orientationB, x, y);
        FloatVector t = Vector3Wide.Dot(y, offsetB).neg().max(b.HalfLength.neg()).min(b.HalfLength);
        Vector3Wide segPt = new Vector3Wide(), sphereToSeg = new Vector3Wide();
        Vector3Wide.Scale(y, t, segPt);
        Vector3Wide.Add(offsetB, segPt, sphereToSeg);
        FloatVector internalDist = Vector3Wide.Length(sphereToSeg);
        FloatVector invDist = BepuSimd.NEG_ONE_F.div(internalDist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)));
        Vector3Wide.Scale(sphereToSeg, invDist, out.Normal);
        Vector3Wide.Scale(out.Normal, a.Radius.neg(), out.ClosestA);
        out.Distance = internalDist.sub(a.Radius).sub(b.Radius);
        out.Intersected = BepuSimd.fromFloatMask(out.Distance.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F));
    }
}
