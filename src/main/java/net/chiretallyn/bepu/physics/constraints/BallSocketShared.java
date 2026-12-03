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
package net.chiretallyn.bepu.physics.constraints;

import jdk.incubator.vector.FloatVector;
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.BodyVelocityWide;
import net.chiretallyn.bepu.utilities.Symmetric3x3Wide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Provides shared functionality for constraints with Jacobians similar to {@link BallSocket}.
 * <p>Source: {@code BepuPhysics/Constraints/BallSocketShared.cs}</p>
 */
public final class BallSocketShared {
    private BallSocketShared() {
    }

    /**
     * Computes the softened 3x3 effective mass matrix for a ball-socket Jacobian.
     */
    public static void ComputeEffectiveMass(BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                            Vector3Wide offsetA, Vector3Wide offsetB, FloatVector effectiveMassCFMScale,
                                            Symmetric3x3Wide effectiveMass) {
        Symmetric3x3Wide inverseEffectiveMass = new Symmetric3x3Wide();
        Symmetric3x3Wide.SkewSandwichWithoutOverlap(offsetA, inertiaA.InverseInertiaTensor, inverseEffectiveMass);
        Symmetric3x3Wide angularB = new Symmetric3x3Wide();
        Symmetric3x3Wide.SkewSandwichWithoutOverlap(offsetB, inertiaB.InverseInertiaTensor, angularB);
        Symmetric3x3Wide.Add(inverseEffectiveMass, angularB, inverseEffectiveMass);

        FloatVector linearContribution = inertiaA.InverseMass.add(inertiaB.InverseMass);
        inverseEffectiveMass.XX = inverseEffectiveMass.XX.add(linearContribution);
        inverseEffectiveMass.YY = inverseEffectiveMass.YY.add(linearContribution);
        inverseEffectiveMass.ZZ = inverseEffectiveMass.ZZ.add(linearContribution);
        Symmetric3x3Wide.Invert(inverseEffectiveMass, effectiveMass);
        Symmetric3x3Wide.Scale(effectiveMass, effectiveMassCFMScale, effectiveMass);
    }

    /**
     * Applies a 3-DOF ball-socket constraint space impulse to two bodies.
     */
    public static void ApplyImpulse(BodyVelocityWide velocityA, BodyVelocityWide velocityB,
                                    Vector3Wide offsetA, Vector3Wide offsetB,
                                    BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                    Vector3Wide constraintSpaceImpulse) {
        Vector3Wide wsi = new Vector3Wide();
        Vector3Wide change = new Vector3Wide();

        Vector3Wide.CrossWithoutOverlap(offsetA, constraintSpaceImpulse, wsi);
        Symmetric3x3Wide.TransformWithoutOverlap(wsi, inertiaA.InverseInertiaTensor, change);
        Vector3Wide.Add(velocityA.Angular, change, velocityA.Angular);

        Vector3Wide.Scale(constraintSpaceImpulse, inertiaA.InverseMass, change);
        Vector3Wide.Add(velocityA.Linear, change, velocityA.Linear);

        Vector3Wide.CrossWithoutOverlap(constraintSpaceImpulse, offsetB, wsi);
        Symmetric3x3Wide.TransformWithoutOverlap(wsi, inertiaB.InverseInertiaTensor, change);
        Vector3Wide.Add(velocityB.Angular, change, velocityB.Angular);

        Vector3Wide.Scale(constraintSpaceImpulse, inertiaB.InverseMass, change);
        Vector3Wide.Subtract(velocityB.Linear, change, velocityB.Linear);
    }

    /**
     * Computes the corrective impulse for a ball-socket constraint iteration.
     */
    public static void ComputeCorrectiveImpulse(BodyVelocityWide velocityA, BodyVelocityWide velocityB,
                                                Vector3Wide offsetA, Vector3Wide offsetB,
                                                Vector3Wide biasVelocity, Symmetric3x3Wide effectiveMass,
                                                FloatVector softnessImpulseScale, Vector3Wide accumulatedImpulse,
                                                Vector3Wide correctiveImpulse) {
        Vector3Wide csv = new Vector3Wide();
        Vector3Wide angularCSV = new Vector3Wide();
        Vector3Wide.Subtract(velocityA.Linear, velocityB.Linear, csv);
        Vector3Wide.CrossWithoutOverlap(velocityA.Angular, offsetA, angularCSV);
        Vector3Wide.Add(csv, angularCSV, csv);
        Vector3Wide.CrossWithoutOverlap(offsetB, velocityB.Angular, angularCSV);
        Vector3Wide.Add(csv, angularCSV, csv);
        Vector3Wide.Subtract(biasVelocity, csv, csv);

        Symmetric3x3Wide.TransformWithoutOverlap(csv, effectiveMass, correctiveImpulse);
        Vector3Wide softness = new Vector3Wide();
        Vector3Wide.Scale(accumulatedImpulse, softnessImpulseScale, softness);
        Vector3Wide.Subtract(correctiveImpulse, softness, correctiveImpulse);
    }

    /**
     * Solves an unconstrained-magnitude ball-socket iteration.
     */
    public static void Solve(BodyVelocityWide velocityA, BodyVelocityWide velocityB,
                             Vector3Wide offsetA, Vector3Wide offsetB,
                             Vector3Wide biasVelocity, Symmetric3x3Wide effectiveMass,
                             FloatVector softnessImpulseScale, Vector3Wide accumulatedImpulse,
                             BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB) {
        Vector3Wide correctiveImpulse = new Vector3Wide();
        ComputeCorrectiveImpulse(velocityA, velocityB, offsetA, offsetB, biasVelocity, effectiveMass, softnessImpulseScale, accumulatedImpulse, correctiveImpulse);
        Vector3Wide.Add(accumulatedImpulse, correctiveImpulse, accumulatedImpulse);
        ApplyImpulse(velocityA, velocityB, offsetA, offsetB, inertiaA, inertiaB, correctiveImpulse);
    }

    /**
     * Solves a ball-socket iteration with a maximum impulse magnitude limit.
     */
    public static void Solve(BodyVelocityWide velocityA, BodyVelocityWide velocityB,
                             Vector3Wide offsetA, Vector3Wide offsetB,
                             Vector3Wide biasVelocity, Symmetric3x3Wide effectiveMass,
                             FloatVector softnessImpulseScale, FloatVector maximumImpulse,
                             Vector3Wide accumulatedImpulse,
                             BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB) {
        Vector3Wide correctiveImpulse = new Vector3Wide();
        ComputeCorrectiveImpulse(velocityA, velocityB, offsetA, offsetB, biasVelocity, effectiveMass, softnessImpulseScale, accumulatedImpulse, correctiveImpulse);
        ServoSettings.ServoSettingsWide.ClampImpulse(maximumImpulse, accumulatedImpulse, correctiveImpulse);
        ApplyImpulse(velocityA, velocityB, offsetA, offsetB, inertiaA, inertiaB, correctiveImpulse);
    }
}
