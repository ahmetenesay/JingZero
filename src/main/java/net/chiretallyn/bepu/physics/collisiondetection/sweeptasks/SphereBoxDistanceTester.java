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
import net.chiretallyn.bepu.physics.collidables.Box;
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Matrix3x3Wide;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Analytic distance tester for Sphere vs Box sweeps.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/SphereBoxDistanceTester.cs}</p>
 */
public final class SphereBoxDistanceTester implements ConvexSweepTaskCommon.IPairDistanceTester<Sphere.SphereWide, Box.BoxWide> {
    @Override
    public void Test(Sphere.SphereWide a, Box.BoxWide b, Vector3Wide offsetB,
                     QuaternionWide orientationA, QuaternionWide orientationB,
                     IntVector inactiveLanes, ConvexSweepTaskCommon.DistanceResult out) {
        Matrix3x3Wide oriMatB = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationB, oriMatB);
        Vector3Wide localOffsetB = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(offsetB, oriMatB, localOffsetB);
        Vector3Wide clamped = new Vector3Wide(
                localOffsetB.X.max(b.HalfWidth.neg()).min(b.HalfWidth),
                localOffsetB.Y.max(b.HalfHeight.neg()).min(b.HalfHeight),
                localOffsetB.Z.max(b.HalfLength.neg()).min(b.HalfLength));
        Vector3Wide localNormal = new Vector3Wide();
        Vector3Wide.Subtract(clamped, localOffsetB, localNormal);
        FloatVector innerDist = Vector3Wide.Length(localNormal);
        Vector3Wide.Scale(localNormal, BepuSimd.ONE_F.div(innerDist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-30f))), localNormal);
        Matrix3x3Wide.TransformWithoutOverlap(localNormal, oriMatB, out.Normal);
        Vector3Wide.Scale(out.Normal, a.Radius.neg(), out.ClosestA);
        out.Distance = innerDist.sub(a.Radius);
        out.Intersected = BepuSimd.fromFloatMask(out.Distance.compare(jdk.incubator.vector.VectorOperators.LE, BepuSimd.ZERO_F));
    }
}
