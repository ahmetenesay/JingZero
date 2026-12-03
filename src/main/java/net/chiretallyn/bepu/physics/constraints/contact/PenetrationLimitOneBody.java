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
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.BodyVelocityWide;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Symmetric3x3Wide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * One-body contact penetration limit solver functions.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/PenetrationLimitOneBody.cs}</p>
 */
public final class PenetrationLimitOneBody {
    private PenetrationLimitOneBody() {
    }

    public static FloatVector ComputeCorrectiveImpulse(BodyVelocityWide wsvA, Vector3Wide normal, Vector3Wide angularA,
                                                       FloatVector biasVelocity, FloatVector softnessImpulseScale, FloatVector effectiveMass,
                                                       FloatVector[] accumulatedImpulseInOut) {
        FloatVector csvaLin = Vector3Wide.Dot(wsvA.Linear, normal);
        FloatVector csvaAng = Vector3Wide.Dot(wsvA.Angular, angularA);
        FloatVector acc = accumulatedImpulseInOut[0];
        FloatVector negatedCSI = acc.mul(softnessImpulseScale)
                .add(csvaLin.add(csvaAng).sub(biasVelocity).mul(effectiveMass));

        FloatVector newAcc = BepuSimd.ZERO_F.max(acc.sub(negatedCSI));
        accumulatedImpulseInOut[0] = newAcc;
        return newAcc.sub(acc);
    }

    public static FloatVector UpdatePenetrationDepth(FloatVector dt, Vector3Wide contactOffset, Vector3Wide normal,
                                                     BodyVelocityWide velocity, FloatVector penetrationDepth) {
        Vector3Wide wxr = new Vector3Wide(), contactVel = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(velocity.Angular, contactOffset, wxr);
        Vector3Wide.Add(wxr, velocity.Linear, contactVel);
        FloatVector estChange = Vector3Wide.Dot(normal, contactVel);
        return penetrationDepth.sub(estChange.mul(dt));
    }

    public static void ApplyImpulse(BodyInertia.BodyInertiaWide inertiaA, Vector3Wide normal, Vector3Wide angularA,
                                    FloatVector correctiveImpulse, BodyVelocityWide wsvA) {
        FloatVector linA = correctiveImpulse.mul(inertiaA.InverseMass);
        Vector3Wide corrAngImpA = new Vector3Wide(), corrAngVelA = new Vector3Wide();
        Vector3Wide.Scale(angularA, correctiveImpulse, corrAngImpA);
        Symmetric3x3Wide.TransformWithoutOverlap(corrAngImpA, inertiaA.InverseInertiaTensor, corrAngVelA);

        wsvA.Linear.X = wsvA.Linear.X.add(normal.X.mul(linA));
        wsvA.Linear.Y = wsvA.Linear.Y.add(normal.Y.mul(linA));
        wsvA.Linear.Z = wsvA.Linear.Z.add(normal.Z.mul(linA));
        Vector3Wide.Add(wsvA.Angular, corrAngVelA, wsvA.Angular);
    }

    public static void WarmStart(BodyInertia.BodyInertiaWide inertiaA, Vector3Wide normal, Vector3Wide contactOffsetA,
                                 FloatVector accumulatedImpulse, BodyVelocityWide wsvA) {
        Vector3Wide angularA = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(contactOffsetA, normal, angularA);
        ApplyImpulse(inertiaA, normal, angularA, accumulatedImpulse, wsvA);
    }

    public static FloatVector Solve(BodyInertia.BodyInertiaWide inertiaA, Vector3Wide normal, Vector3Wide contactOffsetA,
                                    FloatVector depth, FloatVector positionErrorToVelocity, FloatVector effectiveMassCFMScale,
                                    FloatVector maximumRecoveryVelocity, FloatVector inverseDt, FloatVector softnessImpulseScale,
                                    FloatVector accumulatedImpulse, BodyVelocityWide wsvA) {
        Vector3Wide angularA = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(contactOffsetA, normal, angularA);
        FloatVector angA0 = Symmetric3x3Wide.VectorSandwich(angularA, inertiaA.InverseInertiaTensor);
        FloatVector invEff = inertiaA.InverseMass.add(angA0);
        jdk.incubator.vector.VectorMask<Float> zeroMask = invEff.eq(BepuSimd.ZERO_F);
        FloatVector effectiveMass = effectiveMassCFMScale.div(invEff.blend(BepuSimd.ONE_F, zeroMask)).blend(BepuSimd.ZERO_F, zeroMask);

        FloatVector biasVelocity = depth.mul(inverseDt).min(depth.mul(positionErrorToVelocity).min(maximumRecoveryVelocity));
        FloatVector[] accArr = new FloatVector[]{accumulatedImpulse};
        FloatVector correctiveCSI = ComputeCorrectiveImpulse(
                wsvA, normal, angularA, biasVelocity, softnessImpulseScale, effectiveMass, accArr);
        ApplyImpulse(inertiaA, normal, angularA, correctiveCSI, wsvA);
        return accArr[0];
    }
}
