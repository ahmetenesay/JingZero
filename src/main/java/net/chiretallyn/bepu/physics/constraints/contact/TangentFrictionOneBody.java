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
import net.chiretallyn.bepu.utilities.*;

/**
 * Handles the tangent friction implementation for one-body contact constraints.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/TangentFrictionOneBody.cs}</p>
 */
public final class TangentFrictionOneBody {
    private TangentFrictionOneBody() {
    }

    public static void ComputeJacobians(Vector3Wide tangentX, Vector3Wide tangentY,
                                        Vector3Wide offsetA, Jacobians jacobians) {
        jacobians.LinearA.X.X = tangentX.X;
        jacobians.LinearA.X.Y = tangentX.Y;
        jacobians.LinearA.X.Z = tangentX.Z;
        jacobians.LinearA.Y.X = tangentY.X;
        jacobians.LinearA.Y.Y = tangentY.Y;
        jacobians.LinearA.Y.Z = tangentY.Z;
        Vector3Wide.CrossWithoutOverlap(offsetA, tangentX, jacobians.AngularA.X);
        Vector3Wide.CrossWithoutOverlap(offsetA, tangentY, jacobians.AngularA.Y);
    }

    public static void ApplyImpulse(Jacobians jacobians, BodyInertia.BodyInertiaWide inertiaA,
                                    Vector2Wide correctiveImpulse, BodyVelocityWide wsvA) {
        Vector3Wide linImpA = new Vector3Wide(), angImpA = new Vector3Wide(), corrAngVelA = new Vector3Wide();
        Matrix2x3Wide.Transform(correctiveImpulse, jacobians.LinearA, linImpA);
        Matrix2x3Wide.Transform(correctiveImpulse, jacobians.AngularA, angImpA);
        Symmetric3x3Wide.TransformWithoutOverlap(angImpA, inertiaA.InverseInertiaTensor, corrAngVelA);

        wsvA.Linear.X = wsvA.Linear.X.add(linImpA.X.mul(inertiaA.InverseMass));
        wsvA.Linear.Y = wsvA.Linear.Y.add(linImpA.Y.mul(inertiaA.InverseMass));
        wsvA.Linear.Z = wsvA.Linear.Z.add(linImpA.Z.mul(inertiaA.InverseMass));
        Vector3Wide.Add(wsvA.Angular, corrAngVelA, wsvA.Angular);
    }

    public static void ComputeCorrectiveImpulse(BodyVelocityWide wsvA, Symmetric2x2Wide effectiveMass, Jacobians jacobians,
                                                FloatVector maximumImpulse, Vector2Wide accumulatedImpulse,
                                                Vector2Wide correctiveCSI) {
        Vector2Wide csvaLin = new Vector2Wide(), csvaAng = new Vector2Wide(), csv = new Vector2Wide(), negCSI = new Vector2Wide();
        Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvA.Linear, jacobians.LinearA, csvaLin);
        Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvA.Angular, jacobians.AngularA, csvaAng);
        Vector2Wide.Add(csvaLin, csvaAng, csv);
        Symmetric2x2Wide.TransformWithoutOverlap(csv, effectiveMass, negCSI);

        FloatVector prevX = accumulatedImpulse.X, prevY = accumulatedImpulse.Y;
        FloatVector newX = prevX.sub(negCSI.X), newY = prevY.sub(negCSI.Y);
        FloatVector mag = newX.mul(newX).add(newY.mul(newY)).sqrt();
        FloatVector scale = BepuSimd.ONE_F.min(maximumImpulse.div(mag.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-16f))));
        accumulatedImpulse.X = newX.mul(scale);
        accumulatedImpulse.Y = newY.mul(scale);
        correctiveCSI.X = accumulatedImpulse.X.sub(prevX);
        correctiveCSI.Y = accumulatedImpulse.Y.sub(prevY);
    }

    public static void WarmStart(Vector3Wide tangentX, Vector3Wide tangentY,
                                 Vector3Wide offsetToManifoldCenterA, BodyInertia.BodyInertiaWide inertiaA,
                                 Vector2Wide accumulatedImpulse, BodyVelocityWide wsvA) {
        Jacobians jac = new Jacobians();
        ComputeJacobians(tangentX, tangentY, offsetToManifoldCenterA, jac);
        ApplyImpulse(jac, inertiaA, accumulatedImpulse, wsvA);
    }

    public static void Solve(Vector3Wide tangentX, Vector3Wide tangentY,
                             Vector3Wide offsetToManifoldCenterA, BodyInertia.BodyInertiaWide inertiaA,
                             FloatVector maximumImpulse, Vector2Wide accumulatedImpulse, BodyVelocityWide wsvA) {
        Jacobians jac = new Jacobians();
        ComputeJacobians(tangentX, tangentY, offsetToManifoldCenterA, jac);

        Symmetric2x2Wide linA = new Symmetric2x2Wide(), angA = new Symmetric2x2Wide();
        Symmetric2x2Wide invEff = new Symmetric2x2Wide(), eff = new Symmetric2x2Wide();
        Symmetric2x2Wide.SandwichScale(jac.LinearA, inertiaA.InverseMass, linA);
        Symmetric3x3Wide.MatrixSandwich(jac.AngularA, inertiaA.InverseInertiaTensor, angA);
        Symmetric2x2Wide.Add(linA, angA, invEff);
        Symmetric2x2Wide.InvertWithoutOverlap(invEff, eff);

        Vector2Wide correctiveCSI = new Vector2Wide();
        ComputeCorrectiveImpulse(wsvA, eff, jac, maximumImpulse, accumulatedImpulse, correctiveCSI);
        ApplyImpulse(jac, inertiaA, correctiveCSI, wsvA);
    }

    public static final class Jacobians {
        public final Matrix2x3Wide LinearA = new Matrix2x3Wide();
        public final Matrix2x3Wide AngularA = new Matrix2x3Wide();
    }
}
