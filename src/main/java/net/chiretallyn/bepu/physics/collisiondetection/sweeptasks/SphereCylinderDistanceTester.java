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
import net.chiretallyn.bepu.physics.collidables.Cylinder;
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.SphereCylinderTester;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Matrix3x3Wide;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Analytic distance tester for Sphere vs Cylinder sweeps.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/SphereCylinderDistanceTester.cs}</p>
 */
public final class SphereCylinderDistanceTester implements ConvexSweepTaskCommon.IPairDistanceTester<Sphere.SphereWide, Cylinder.CylinderWide> {
    @Override
    public void Test(Sphere.SphereWide a, Cylinder.CylinderWide b, Vector3Wide offsetB,
                     QuaternionWide orientationA, QuaternionWide orientationB,
                     IntVector inactiveLanes, ConvexSweepTaskCommon.DistanceResult out) {
        Matrix3x3Wide oriMatB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationB, oriMatB);
        SphereCylinderTester.ComputeSphereToClosest(b, offsetB, oriMatB, new Vector3Wide(),
                new FloatVector[1], new FloatVector[1], new Vector3Wide(), out.ClosestA);
        FloatVector distFromCenter = Vector3Wide.Length(out.ClosestA);
        Vector3Wide.Scale(out.ClosestA, BepuSimd.NEG_ONE_F.div(distFromCenter.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), out.Normal);
        out.Distance = distFromCenter.sub(a.Radius);
        out.Intersected = BepuSimd.fromFloatMask(out.Distance.lt(BepuSimd.ZERO_F));
    }
}
