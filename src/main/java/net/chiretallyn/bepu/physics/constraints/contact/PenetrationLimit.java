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
 * Two-body contact penetration limit solver functions.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/PenetrationLimit.cs}</p>
 */
public final class PenetrationLimit {
    private PenetrationLimit() {
    }

    public static FloatVector ComputeCorrectiveImpulse(BodyVelocityWide wsvA, BodyVelocityWide wsvB,
                                                       Vector3Wide normal, Vector3Wide angularA, Vector3Wide angularB,
                                                       FloatVector biasVelocity, FloatVector softnessImpulseScale, FloatVector effectiveMass,
                                                       FloatVector[] accumulatedImpulseInOut) {
        FloatVector csvaLin = Vector3Wide.Dot(wsvA.Linear, normal);
        FloatVector csvaAng = Vector3Wide.Dot(wsvA.Angular, angularA);
        FloatVector negCsvbLin = Vector3Wide.Dot(wsvB.Linear, normal);
        FloatVector csvbAng = Vector3Wide.Dot(wsvB.Angular, angularB);

        FloatVector acc = accumulatedImpulseInOut[0];
        FloatVector negatedCSI = acc.mul(softnessImpulseScale)
                .add(csvaLin.sub(negCsvbLin).add(csvaAng).add(csvbAng).sub(biasVelocity).mul(effectiveMass));

        FloatVector newAcc = BepuSimd.ZERO_F.max(acc.sub(negatedCSI));
        accumulatedImpulseInOut[0] = newAcc;
        return newAcc.sub(acc);
    }

    public static FloatVector UpdatePenetrationDepth(FloatVector dt, Vector3Wide contactOffsetA, Vector3Wide offsetB,
                                                     Vector3Wide normal, BodyVelocityWide velocityA, BodyVelocityWide velocityB,
                                                     FloatVector penetrationDepth) {
        Vector3Wide wxra = new Vector3Wide(), contactVelA = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(velocityA.Angular, contactOffsetA, wxra);
        Vector3Wide.Add(wxra, velocityA.Linear, contactVelA);

        Vector3Wide contactOffsetB = new Vector3Wide(), wxrb = new Vector3Wide(), contactVelB = new Vector3Wide();
        Vector3Wide.Subtract(contactOffsetA, offsetB, contactOffsetB);
        Vector3Wide.CrossWithoutOverlap(velocityB.Angular, contactOffsetB, wxrb);
        Vector3Wide.Add(wxrb, velocityB.Linear, contactVelB);

        Vector3Wide diff = new Vector3Wide();
        Vector3Wide.Subtract(contactVelA, contactVelB, diff);
        FloatVector estChangeVel = Vector3Wide.Dot(normal, diff);
        return penetrationDepth.sub(estChangeVel.mul(dt));
    }

    public static void ApplyImpulse(BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                    Vector3Wide normal, Vector3Wide angularA, Vector3Wide angularB,
                                    FloatVector correctiveImpulse, BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
        FloatVector linA = correctiveImpulse.mul(inertiaA.InverseMass);
        Vector3Wide corrAngImpA = new Vector3Wide(), corrAngVelA = new Vector3Wide();
        Vector3Wide.Scale(angularA, correctiveImpulse, corrAngImpA);
        Symmetric3x3Wide.TransformWithoutOverlap(corrAngImpA, inertiaA.InverseInertiaTensor, corrAngVelA);

        FloatVector linB = correctiveImpulse.mul(inertiaB.InverseMass);
        Vector3Wide corrAngImpB = new Vector3Wide(), corrAngVelB = new Vector3Wide();
        Vector3Wide.Scale(angularB, correctiveImpulse, corrAngImpB);
        Symmetric3x3Wide.TransformWithoutOverlap(corrAngImpB, inertiaB.InverseInertiaTensor, corrAngVelB);

        wsvA.Linear.X = wsvA.Linear.X.add(normal.X.mul(linA));
        wsvA.Linear.Y = wsvA.Linear.Y.add(normal.Y.mul(linA));
        wsvA.Linear.Z = wsvA.Linear.Z.add(normal.Z.mul(linA));
        Vector3Wide.Add(wsvA.Angular, corrAngVelA, wsvA.Angular);

        wsvB.Linear.X = wsvB.Linear.X.sub(normal.X.mul(linB));
        wsvB.Linear.Y = wsvB.Linear.Y.sub(normal.Y.mul(linB));
        wsvB.Linear.Z = wsvB.Linear.Z.sub(normal.Z.mul(linB));
        Vector3Wide.Add(wsvB.Angular, corrAngVelB, wsvB.Angular);
    }

    public static void WarmStart(BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                 Vector3Wide normal, Vector3Wide contactOffsetA, Vector3Wide contactOffsetB,
                                 FloatVector accumulatedImpulse, BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
        Vector3Wide angularA = new Vector3Wide(), angularB = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(contactOffsetA, normal, angularA);
        Vector3Wide.CrossWithoutOverlap(normal, contactOffsetB, angularB);
        ApplyImpulse(inertiaA, inertiaB, normal, angularA, angularB, accumulatedImpulse, wsvA, wsvB);
    }

    public static FloatVector Solve(BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                    Vector3Wide normal, Vector3Wide contactOffsetA, Vector3Wide contactOffsetB,
                                    FloatVector depth, FloatVector positionErrorToVelocity, FloatVector effectiveMassCFMScale,
                                    FloatVector maximumRecoveryVelocity, FloatVector inverseDt, FloatVector softnessImpulseScale,
                                    FloatVector accumulatedImpulse, BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
        Vector3Wide angularA = new Vector3Wide(), angularB = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(contactOffsetA, normal, angularA);
        Vector3Wide.CrossWithoutOverlap(normal, contactOffsetB, angularB);

        FloatVector angA0 = Symmetric3x3Wide.VectorSandwich(angularA, inertiaA.InverseInertiaTensor);
        FloatVector angB0 = Symmetric3x3Wide.VectorSandwich(angularB, inertiaB.InverseInertiaTensor);
        FloatVector linear = inertiaA.InverseMass.add(inertiaB.InverseMass);
        FloatVector invEff = linear.add(angA0).add(angB0);
        jdk.incubator.vector.VectorMask<Float> zeroMask = invEff.eq(BepuSimd.ZERO_F);
        FloatVector effectiveMass = effectiveMassCFMScale.div(invEff.blend(BepuSimd.ONE_F, zeroMask)).blend(BepuSimd.ZERO_F, zeroMask);

        FloatVector biasVelocity = depth.mul(inverseDt).min(depth.mul(positionErrorToVelocity).min(maximumRecoveryVelocity));
        FloatVector[] accArr = new FloatVector[]{accumulatedImpulse};
        FloatVector correctiveCSI = ComputeCorrectiveImpulse(
                wsvA, wsvB, normal, angularA, angularB, biasVelocity, softnessImpulseScale, effectiveMass, accArr);
        ApplyImpulse(inertiaA, inertiaB, normal, angularA, angularB, correctiveCSI, wsvA, wsvB);
        return accArr[0];
    }
}
