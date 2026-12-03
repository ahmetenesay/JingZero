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
package net.chiretallyn.bepu.physics;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.utilities.*;

/**
 * Provides scalar and Vector API SIMD helper functions for integrating body poses, orientations,
 * inverse inertia tensors, and angular momentum conservation.
 * <p>Source: {@code BepuPhysics/PoseIntegrator.cs} ({@code PoseIntegration})</p>
 */
public final class PoseIntegration {
    private PoseIntegration() {
    }

    /**
     * Rotates a local-space symmetric inverse inertia tensor into world space using {@code R^T * I_local^-1 * R}.
     */
    public static void RotateInverseInertia(Symmetric3x3 localInverseInertiaTensor, Quaternion orientation, Symmetric3x3 rotatedInverseInertiaTensor) {
        Matrix3x3 orientationMatrix = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(orientation, orientationMatrix);
        Symmetric3x3.RotationSandwich(orientationMatrix, localInverseInertiaTensor, rotatedInverseInertiaTensor);
    }

    /**
     * Integrates a scalar position by linear velocity over {@code dt}.
     */
    public static void Integrate(Vector3 position, Vector3 linearVelocity, float dt, Vector3 integratedPosition) {
        integratedPosition.X = position.X + linearVelocity.X * dt;
        integratedPosition.Y = position.Y + linearVelocity.Y * dt;
        integratedPosition.Z = position.Z + linearVelocity.Z * dt;
    }

    /**
     * Integrates a scalar quaternion orientation by angular velocity over {@code dt}.
     */
    public static void Integrate(Quaternion orientation, Vector3 angularVelocity, float dt, Quaternion integratedOrientation) {
        float speed = angularVelocity.Length();
        if (speed > 1e-15f) {
            float halfAngle = speed * dt * 0.5f;
            float scale = (float) Math.sin(halfAngle) / speed;
            Quaternion q = new Quaternion(
                    angularVelocity.X * scale,
                    angularVelocity.Y * scale,
                    angularVelocity.Z * scale,
                    (float) Math.cos(halfAngle));
            QuaternionEx.Concatenate(orientation, q, integratedOrientation);
            QuaternionEx.Normalize(integratedOrientation);
        } else {
            integratedOrientation.set(orientation);
        }
    }

    /**
     * Integrates a scalar {@link Quaternion} by angular velocity over {@code dt} and returns a new {@link Quaternion}.
     */
    public static Quaternion Integrate(Quaternion orientation, Vector3 angularVelocity, float dt) {
        Quaternion result = new Quaternion();
        Integrate(orientation, angularVelocity, dt, result);
        return result;
    }

    /**
     * Integrates a scalar {@link RigidPose} by {@link BodyVelocity} over {@code dt}.
     */
    public static void Integrate(RigidPose pose, BodyVelocity velocity, float dt, RigidPose integratedPose) {
        Integrate(pose.Position, velocity.Linear, dt, integratedPose.Position);
        Integrate(pose.Orientation, velocity.Angular, dt, integratedPose.Orientation);
    }

    /**
     * Integrates wide SIMD orientations by angular velocity over {@code halfDt}.
     */
    public static void Integrate(QuaternionWide start, Vector3Wide angularVelocity, FloatVector halfDt, QuaternionWide integrated) {
        FloatVector speed = Vector3Wide.Length(angularVelocity);
        FloatVector halfAngle = speed.mul(halfDt);
        FloatVector s = MathHelper.Sin(halfAngle);
        FloatVector safeSpeed = speed.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f));
        FloatVector scale = s.div(safeSpeed);

        QuaternionWide q = new QuaternionWide();
        q.X = angularVelocity.X.mul(scale);
        q.Y = angularVelocity.Y.mul(scale);
        q.Z = angularVelocity.Z.mul(scale);
        q.W = MathHelper.Cos(halfAngle);

        QuaternionWide end = new QuaternionWide();
        QuaternionWide.ConcatenateWithoutOverlap(start, q, end);
        QuaternionWide.Normalize(end, end);

        VectorMask<Float> speedValid = speed.compare(jdk.incubator.vector.VectorOperators.GT, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f));
        integrated.X = start.X.blend(end.X, speedValid);
        integrated.Y = start.Y.blend(end.Y, speedValid);
        integrated.Z = start.Z.blend(end.Z, speedValid);
        integrated.W = start.W.blend(end.W, speedValid);
    }

    /**
     * Rotates wide local inverse inertia tensors into world space.
     */
    public static void RotateInverseInertia(Symmetric3x3Wide localInverseInertiaTensor, QuaternionWide orientation, Symmetric3x3Wide rotatedInverseInertiaTensor) {
        Matrix3x3Wide orientationMatrix = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientation, orientationMatrix);
        Symmetric3x3Wide.RotationSandwich(orientationMatrix, localInverseInertiaTensor, rotatedInverseInertiaTensor);
    }

    /**
     * Uses the previous angular velocity if attempting to conserve angular momentum introduced infinities or NaNs.
     */
    private static void FallbackIfInertiaIncompatible(Vector3Wide previousAngularVelocity, Vector3Wide angularVelocity) {
        FloatVector inf = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.POSITIVE_INFINITY);
        VectorMask<Float> validX = angularVelocity.X.abs().lt(inf);
        VectorMask<Float> validY = angularVelocity.Y.abs().lt(inf);
        VectorMask<Float> validZ = angularVelocity.Z.abs().lt(inf);
        VectorMask<Float> useNew = validX.and(validY).and(validZ);
        angularVelocity.X = previousAngularVelocity.X.blend(angularVelocity.X, useNew);
        angularVelocity.Y = previousAngularVelocity.Y.blend(angularVelocity.Y, useNew);
        angularVelocity.Z = previousAngularVelocity.Z.blend(angularVelocity.Z, useNew);
    }

    /**
     * Approximately conserves angular momentum by transforming angular momentum across the orientation change.
     */
    public static void IntegrateAngularVelocityConserveMomentum(QuaternionWide previousOrientation, Symmetric3x3Wide localInverseInertia,
                                                                Symmetric3x3Wide worldInverseInertia, Vector3Wide angularVelocity) {
        Matrix3x3Wide previousOrientationMatrix = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(previousOrientation, previousOrientationMatrix);
        Vector3Wide localPreviousAngularVelocity = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(angularVelocity, previousOrientationMatrix, localPreviousAngularVelocity);
        Symmetric3x3Wide localInertiaTensor = new Symmetric3x3Wide();
        Symmetric3x3Wide.Invert(localInverseInertia, localInertiaTensor);
        Vector3Wide localAngularMomentum = new Vector3Wide();
        Symmetric3x3Wide.TransformWithoutOverlap(localPreviousAngularVelocity, localInertiaTensor, localAngularMomentum);
        Vector3Wide angularMomentum = new Vector3Wide();
        Matrix3x3Wide.Transform(localAngularMomentum, previousOrientationMatrix, angularMomentum);
        Vector3Wide previousVelocity = angularVelocity.copy();
        Symmetric3x3Wide.TransformWithoutOverlap(angularMomentum, worldInverseInertia, angularVelocity);
        FallbackIfInertiaIncompatible(previousVelocity, angularVelocity);
    }

    /**
     * Approximately conserves angular momentum using an implicit gyroscopic torque Newton step.
     */
    public static void IntegrateAngularVelocityConserveMomentumWithGyroscopicTorque(
            QuaternionWide orientation, Symmetric3x3Wide localInverseInertia, Vector3Wide angularVelocity, FloatVector dt) {
        Matrix3x3Wide orientationMatrix = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientation, orientationMatrix);
        Vector3Wide localAngularVelocity = new Vector3Wide();
        Matrix3x3Wide.TransformByTransposedWithoutOverlap(angularVelocity, orientationMatrix, localAngularVelocity);
        Symmetric3x3Wide localInertiaTensor = new Symmetric3x3Wide();
        Symmetric3x3Wide.Invert(localInverseInertia, localInertiaTensor);

        Vector3Wide localAngularMomentum = new Vector3Wide();
        Symmetric3x3Wide.TransformWithoutOverlap(localAngularVelocity, localInertiaTensor, localAngularMomentum);
        Vector3Wide cross = new Vector3Wide();
        Vector3Wide.CrossWithoutOverlap(localAngularMomentum, localAngularVelocity, cross);
        Vector3Wide residual = new Vector3Wide();
        Vector3Wide.Scale(cross, dt, residual);

        Matrix3x3Wide skewMomentum = new Matrix3x3Wide();
        Matrix3x3Wide.CreateCrossProduct(localAngularMomentum, skewMomentum);
        Matrix3x3Wide skewVelocity = new Matrix3x3Wide();
        Matrix3x3Wide.CreateCrossProduct(localAngularVelocity, skewVelocity);

        Matrix3x3Wide localInertiaMat = new Matrix3x3Wide();
        localInertiaMat.X.X = localInertiaTensor.XX;
        localInertiaMat.X.Y = localInertiaTensor.YX;
        localInertiaMat.X.Z = localInertiaTensor.ZX;
        localInertiaMat.Y.X = localInertiaTensor.YX;
        localInertiaMat.Y.Y = localInertiaTensor.YY;
        localInertiaMat.Y.Z = localInertiaTensor.ZY;
        localInertiaMat.Z.X = localInertiaTensor.ZX;
        localInertiaMat.Z.Y = localInertiaTensor.ZY;
        localInertiaMat.Z.Z = localInertiaTensor.ZZ;

        Matrix3x3Wide transformedSkewVelocity = new Matrix3x3Wide();
        Matrix3x3Wide.Multiply(skewVelocity, localInertiaMat, transformedSkewVelocity);
        Matrix3x3Wide changeOverDt = new Matrix3x3Wide();
        Matrix3x3Wide.Subtract(transformedSkewVelocity, skewMomentum, changeOverDt);
        Matrix3x3Wide change = new Matrix3x3Wide();
        Matrix3x3Wide.Scale(changeOverDt, dt, change);
        Matrix3x3Wide jacobian = new Matrix3x3Wide();
        Matrix3x3Wide.Add(localInertiaMat, change, jacobian);

        Matrix3x3Wide inverseJacobian = new Matrix3x3Wide();
        Matrix3x3Wide.Invert(jacobian, inverseJacobian);
        Vector3Wide newtonStep = new Vector3Wide();
        Matrix3x3Wide.Transform(residual, inverseJacobian, newtonStep);
        Vector3Wide.Subtract(localAngularVelocity, newtonStep, localAngularVelocity);

        Vector3Wide previousVelocity = angularVelocity.copy();
        Matrix3x3Wide.Transform(localAngularVelocity, orientationMatrix, angularVelocity);
        FallbackIfInertiaIncompatible(previousVelocity, angularVelocity);
    }
}
