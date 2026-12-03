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
 * Handles the twist friction implementation for one-body contact constraints.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/TwistFrictionOneBody.cs}</p>
 */
public final class TwistFrictionOneBody {
    private TwistFrictionOneBody() {
    }

    public static void ApplyImpulse(Vector3Wide angularJacobianA, BodyInertia.BodyInertiaWide inertiaA,
                                    FloatVector correctiveImpulse, BodyVelocityWide wsvA) {
        Vector3Wide worldImpA = new Vector3Wide(), worldVelA = new Vector3Wide();
        Vector3Wide.Scale(angularJacobianA, correctiveImpulse, worldImpA);
        Symmetric3x3Wide.TransformWithoutOverlap(worldImpA, inertiaA.InverseInertiaTensor, worldVelA);
        Vector3Wide.Add(wsvA.Angular, worldVelA, wsvA.Angular);
    }

    public static FloatVector ComputeCorrectiveImpulse(Vector3Wide angularJacobianA, FloatVector effectiveMass,
                                                       BodyVelocityWide wsvA, FloatVector maximumImpulse,
                                                       FloatVector[] accumulatedImpulseInOut) {
        FloatVector csvA = Vector3Wide.Dot(wsvA.Angular, angularJacobianA);
        FloatVector negCSI = csvA.mul(effectiveMass);

        FloatVector prev = accumulatedImpulseInOut[0];
        FloatVector next = prev.sub(negCSI).max(maximumImpulse.neg()).min(maximumImpulse);
        accumulatedImpulseInOut[0] = next;
        return next.sub(prev);
    }

    public static void WarmStart(Vector3Wide angularJacobianA, BodyInertia.BodyInertiaWide inertiaA,
                                 FloatVector accumulatedImpulse, BodyVelocityWide wsvA) {
        ApplyImpulse(angularJacobianA, inertiaA, accumulatedImpulse, wsvA);
    }

    public static FloatVector Solve(Vector3Wide angularJacobianA, BodyInertia.BodyInertiaWide inertiaA,
                                    FloatVector maximumImpulse, FloatVector accumulatedImpulse, BodyVelocityWide wsvA) {
        FloatVector angA = Symmetric3x3Wide.VectorSandwich(angularJacobianA, inertiaA.InverseInertiaTensor);
        VectorMask<Float> isZero = angA.eq(BepuSimd.ZERO_F);
        FloatVector safeAngA = angA.blend(BepuSimd.ONE_F, isZero);
        FloatVector effectiveMass = BepuSimd.ONE_F.div(safeAngA).blend(BepuSimd.ZERO_F, isZero);

        FloatVector[] accArr = new FloatVector[]{accumulatedImpulse};
        FloatVector corrCSI = ComputeCorrectiveImpulse(angularJacobianA, effectiveMass, wsvA, maximumImpulse, accArr);
        ApplyImpulse(angularJacobianA, inertiaA, corrCSI, wsvA);
        return accArr[0];
    }
}
