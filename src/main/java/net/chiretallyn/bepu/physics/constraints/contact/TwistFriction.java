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
package net.chiretallyn.bepu.physics.constraints.contact;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.BodyVelocityWide;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Symmetric3x3Wide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Handles the twist friction implementation for two-body contact constraints.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/TwistFriction.cs}</p>
 */
public final class TwistFriction {
    private TwistFriction() {
    }

    public static void ApplyImpulse(Vector3Wide angularJacobianA, BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                    FloatVector correctiveImpulse, BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
        Vector3Wide worldImpA = new Vector3Wide(), worldVelA = new Vector3Wide(), worldVelB = new Vector3Wide();
        Vector3Wide.Scale(angularJacobianA, correctiveImpulse, worldImpA);
        Symmetric3x3Wide.TransformWithoutOverlap(worldImpA, inertiaA.InverseInertiaTensor, worldVelA);
        Symmetric3x3Wide.TransformWithoutOverlap(worldImpA, inertiaB.InverseInertiaTensor, worldVelB);
        Vector3Wide.Add(wsvA.Angular, worldVelA, wsvA.Angular);
        Vector3Wide.Subtract(wsvB.Angular, worldVelB, wsvB.Angular);
    }

    public static FloatVector ComputeCorrectiveImpulse(Vector3Wide angularJacobianA, FloatVector effectiveMass,
                                                       BodyVelocityWide wsvA, BodyVelocityWide wsvB,
                                                       FloatVector maximumImpulse, FloatVector[] accumulatedImpulseInOut) {
        FloatVector csvA = Vector3Wide.Dot(wsvA.Angular, angularJacobianA);
        FloatVector negCsvB = Vector3Wide.Dot(wsvB.Angular, angularJacobianA);
        FloatVector negCSI = csvA.sub(negCsvB).mul(effectiveMass);

        FloatVector prev = accumulatedImpulseInOut[0];
        FloatVector next = prev.sub(negCSI).max(maximumImpulse.neg()).min(maximumImpulse);
        accumulatedImpulseInOut[0] = next;
        return next.sub(prev);
    }

    public static void WarmStart(Vector3Wide angularJacobianA, BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                 FloatVector accumulatedImpulse, BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
        ApplyImpulse(angularJacobianA, inertiaA, inertiaB, accumulatedImpulse, wsvA, wsvB);
    }

    public static FloatVector Solve(Vector3Wide angularJacobianA, BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                    FloatVector maximumImpulse, FloatVector accumulatedImpulse,
                                    BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
        FloatVector angA = Symmetric3x3Wide.VectorSandwich(angularJacobianA, inertiaA.InverseInertiaTensor);
        FloatVector angB = Symmetric3x3Wide.VectorSandwich(angularJacobianA, inertiaB.InverseInertiaTensor);
        FloatVector invEff = angA.add(angB);
        VectorMask<Float> isZero = invEff.eq(BepuSimd.ZERO_F);
        FloatVector safeInvEff = invEff.blend(BepuSimd.ONE_F, isZero);
        FloatVector effectiveMass = BepuSimd.ONE_F.div(safeInvEff).blend(BepuSimd.ZERO_F, isZero);

        FloatVector[] accArr = new FloatVector[]{accumulatedImpulse};
        FloatVector corrCSI = ComputeCorrectiveImpulse(angularJacobianA, effectiveMass, wsvA, wsvB, maximumImpulse, accArr);
        ApplyImpulse(angularJacobianA, inertiaA, inertiaB, corrCSI, wsvA, wsvB);
        return accArr[0];
    }
}
