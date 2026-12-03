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
 * Handles the tangent friction implementation for two-body contact constraints.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/TangentFriction.cs}</p>
 */
public final class TangentFriction {
    private TangentFriction() {
    }

    public static void ComputeJacobians(Vector3Wide tangentX, Vector3Wide tangentY,
                                        Vector3Wide offsetA, Vector3Wide offsetB, Jacobians jacobians) {
        jacobians.LinearA.X.X = tangentX.X;
        jacobians.LinearA.X.Y = tangentX.Y;
        jacobians.LinearA.X.Z = tangentX.Z;
        jacobians.LinearA.Y.X = tangentY.X;
        jacobians.LinearA.Y.Y = tangentY.Y;
        jacobians.LinearA.Y.Z = tangentY.Z;
        Vector3Wide.CrossWithoutOverlap(offsetA, tangentX, jacobians.AngularA.X);
        Vector3Wide.CrossWithoutOverlap(offsetA, tangentY, jacobians.AngularA.Y);
        Vector3Wide.CrossWithoutOverlap(tangentX, offsetB, jacobians.AngularB.X);
        Vector3Wide.CrossWithoutOverlap(tangentY, offsetB, jacobians.AngularB.Y);
    }

    /**
     * Transforms an impulse from constraint space to world space, modifying cached world space velocities.
     */
    public static void ApplyImpulse(Jacobians jacobians, BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                    Vector2Wide correctiveImpulse, BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
        Vector3Wide linImpA = new Vector3Wide(), angImpA = new Vector3Wide(), angImpB = new Vector3Wide();
        Matrix2x3Wide.Transform(correctiveImpulse, jacobians.LinearA, linImpA);
        Matrix2x3Wide.Transform(correctiveImpulse, jacobians.AngularA, angImpA);
        Matrix2x3Wide.Transform(correctiveImpulse, jacobians.AngularB, angImpB);

        Vector3Wide corrAngVelA = new Vector3Wide(), corrAngVelB = new Vector3Wide();
        Symmetric3x3Wide.TransformWithoutOverlap(angImpA, inertiaA.InverseInertiaTensor, corrAngVelA);
        Symmetric3x3Wide.TransformWithoutOverlap(angImpB, inertiaB.InverseInertiaTensor, corrAngVelB);

        wsvA.Linear.X = wsvA.Linear.X.add(linImpA.X.mul(inertiaA.InverseMass));
        wsvA.Linear.Y = wsvA.Linear.Y.add(linImpA.Y.mul(inertiaA.InverseMass));
        wsvA.Linear.Z = wsvA.Linear.Z.add(linImpA.Z.mul(inertiaA.InverseMass));
        Vector3Wide.Add(wsvA.Angular, corrAngVelA, wsvA.Angular);

        wsvB.Linear.X = wsvB.Linear.X.sub(linImpA.X.mul(inertiaB.InverseMass));
        wsvB.Linear.Y = wsvB.Linear.Y.sub(linImpA.Y.mul(inertiaB.InverseMass));
        wsvB.Linear.Z = wsvB.Linear.Z.sub(linImpA.Z.mul(inertiaB.InverseMass));
        Vector3Wide.Add(wsvB.Angular, corrAngVelB, wsvB.Angular);
    }

    public static void ComputeCorrectiveImpulse(BodyVelocityWide wsvA, BodyVelocityWide wsvB,
                                                Symmetric2x2Wide effectiveMass, Jacobians jacobians,
                                                FloatVector maximumImpulse, Vector2Wide accumulatedImpulse,
                                                Vector2Wide correctiveCSI) {
        Vector2Wide csvaLin = new Vector2Wide(), csvaAng = new Vector2Wide();
        Vector2Wide csvbLin = new Vector2Wide(), csvbAng = new Vector2Wide();
        Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvA.Linear, jacobians.LinearA, csvaLin);
        Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvA.Angular, jacobians.AngularA, csvaAng);
        Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvB.Linear, jacobians.LinearA, csvbLin);
        Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvB.Angular, jacobians.AngularB, csvbAng);

        Vector2Wide csv = new Vector2Wide(), csi = new Vector2Wide();
        csv.X = csvbLin.X.sub(csvaLin.X).sub(csvaAng.X.add(csvbAng.X));
        csv.Y = csvbLin.Y.sub(csvaLin.Y).sub(csvaAng.Y.add(csvbAng.Y));
        Symmetric2x2Wide.TransformWithoutOverlap(csv, effectiveMass, csi);

        FloatVector prevX = accumulatedImpulse.X, prevY = accumulatedImpulse.Y;
        FloatVector newX = prevX.add(csi.X), newY = prevY.add(csi.Y);
        FloatVector mag = newX.mul(newX).add(newY.mul(newY)).sqrt();
        FloatVector scale = BepuSimd.ONE_F.min(maximumImpulse.div(mag.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-16f))));
        accumulatedImpulse.X = newX.mul(scale);
        accumulatedImpulse.Y = newY.mul(scale);
        correctiveCSI.X = accumulatedImpulse.X.sub(prevX);
        correctiveCSI.Y = accumulatedImpulse.Y.sub(prevY);
    }

    public static void WarmStart(Vector3Wide tangentX, Vector3Wide tangentY,
                                 Vector3Wide offsetToManifoldCenterA, Vector3Wide offsetToManifoldCenterB,
                                 BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                 Vector2Wide accumulatedImpulse, BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
        Jacobians jac = new Jacobians();
        ComputeJacobians(tangentX, tangentY, offsetToManifoldCenterA, offsetToManifoldCenterB, jac);
        ApplyImpulse(jac, inertiaA, inertiaB, accumulatedImpulse, wsvA, wsvB);
    }

    public static void Solve(Vector3Wide tangentX, Vector3Wide tangentY,
                             Vector3Wide offsetToManifoldCenterA, Vector3Wide offsetToManifoldCenterB,
                             BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                             FloatVector maximumImpulse, Vector2Wide accumulatedImpulse,
                             BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
        Jacobians jac = new Jacobians();
        ComputeJacobians(tangentX, tangentY, offsetToManifoldCenterA, offsetToManifoldCenterB, jac);

        Symmetric2x2Wide linA = new Symmetric2x2Wide(), linB = new Symmetric2x2Wide();
        Symmetric2x2Wide angA = new Symmetric2x2Wide(), angB = new Symmetric2x2Wide();
        Symmetric2x2Wide lin = new Symmetric2x2Wide(), ang = new Symmetric2x2Wide();
        Symmetric2x2Wide invEff = new Symmetric2x2Wide(), eff = new Symmetric2x2Wide();

        Symmetric2x2Wide.SandwichScale(jac.LinearA, inertiaA.InverseMass, linA);
        Symmetric2x2Wide.SandwichScale(jac.LinearA, inertiaB.InverseMass, linB);
        Symmetric3x3Wide.MatrixSandwich(jac.AngularA, inertiaA.InverseInertiaTensor, angA);
        Symmetric3x3Wide.MatrixSandwich(jac.AngularB, inertiaB.InverseInertiaTensor, angB);

        Symmetric2x2Wide.Add(linA, linB, lin);
        Symmetric2x2Wide.Add(angA, angB, ang);
        Symmetric2x2Wide.Add(lin, ang, invEff);
        Symmetric2x2Wide.InvertWithoutOverlap(invEff, eff);

        Vector2Wide correctiveCSI = new Vector2Wide();
        ComputeCorrectiveImpulse(wsvA, wsvB, eff, jac, maximumImpulse, accumulatedImpulse, correctiveCSI);
        ApplyImpulse(jac, inertiaA, inertiaB, correctiveCSI, wsvA, wsvB);
    }

    public static final class Jacobians {
        public final Matrix2x3Wide LinearA = new Matrix2x3Wide();
        public final Matrix2x3Wide AngularA = new Matrix2x3Wide();
        public final Matrix2x3Wide AngularB = new Matrix2x3Wide();
    }
}
