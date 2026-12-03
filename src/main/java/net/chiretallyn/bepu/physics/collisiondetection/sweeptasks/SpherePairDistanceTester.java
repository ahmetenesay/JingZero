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
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Analytic distance tester for Sphere vs Sphere sweeps.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/SpherePairDistanceTester.cs}</p>
 */
public final class SpherePairDistanceTester implements ConvexSweepTaskCommon.IPairDistanceTester<Sphere.SphereWide, Sphere.SphereWide> {
    @Override
    public void Test(Sphere.SphereWide a, Sphere.SphereWide b, Vector3Wide offsetB,
                     QuaternionWide orientationA, QuaternionWide orientationB,
                     IntVector inactiveLanes, ConvexSweepTaskCommon.DistanceResult out) {
        FloatVector centerDist = Vector3Wide.Length(offsetB);
        FloatVector invDist = BepuSimd.NEG_ONE_F.div(centerDist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f)));
        Vector3Wide.Scale(offsetB, invDist, out.Normal);
        out.Distance = centerDist.sub(a.Radius).sub(b.Radius);
        Vector3Wide.Scale(out.Normal, a.Radius.neg(), out.ClosestA);
        out.Intersected = BepuSimd.fromFloatMask(out.Distance.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F));
    }
}
