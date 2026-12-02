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
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Vector2Wide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Describes how quickly and strongly a servo constraint should move towards a position/orientation target.
 * <p>Source: {@code BepuPhysics/Constraints/ServoSettings.cs}</p>
 */
public final class ServoSettings {
    public float MaximumSpeed;
    public float BaseSpeed;
    public float MaximumForce;

    public ServoSettings() {
        this(Float.MAX_VALUE, 0.0f, Float.MAX_VALUE);
    }

    public ServoSettings(float maximumSpeed, float baseSpeed, float maximumForce) {
        this.MaximumSpeed = maximumSpeed;
        this.BaseSpeed = baseSpeed;
        this.MaximumForce = maximumForce;
    }

    public static ServoSettings Default() {
        return new ServoSettings(Float.MAX_VALUE, 0.0f, Float.MAX_VALUE);
    }

    public static boolean Validate(ServoSettings settings) {
        return settings != null
                && ConstraintChecker.IsNonnegativeNumber(settings.MaximumSpeed)
                && ConstraintChecker.IsNonnegativeNumber(settings.BaseSpeed)
                && ConstraintChecker.IsNonnegativeNumber(settings.MaximumForce);
    }

    public ServoSettings copy() {
        return new ServoSettings(MaximumSpeed, BaseSpeed, MaximumForce);
    }

    /**
     * Wide SIMD representation of {@link ServoSettings}.
     */
    public static final class ServoSettingsWide {
        public FloatVector MaximumSpeed = BepuSimd.ZERO_F;
        public FloatVector BaseSpeed = BepuSimd.ZERO_F;
        public FloatVector MaximumForce = BepuSimd.ZERO_F;

        public static FloatVector ComputeClampedBiasVelocity(FloatVector error, FloatVector positionErrorToVelocity,
                                                             ServoSettingsWide servoSettings, float dt, float inverseDt,
                                                             FloatVector[] maximumImpulseOut) {
            FloatVector baseSpeed = servoSettings.BaseSpeed.min(error.abs().mul(inverseDt));
            FloatVector biasVelocity = error.mul(positionErrorToVelocity);
            FloatVector negBranch = servoSettings.MaximumSpeed.neg().max(baseSpeed.neg().min(biasVelocity));
            FloatVector posBranch = servoSettings.MaximumSpeed.min(baseSpeed.max(biasVelocity));
            VectorMask<Float> isNeg = biasVelocity.lt(BepuSimd.ZERO_F);
            maximumImpulseOut[0] = servoSettings.MaximumForce.mul(dt);
            return posBranch.blend(negBranch, isNeg);
        }

        public static void ComputeClampedBiasVelocity(Vector2Wide errorAxis, FloatVector errorLength,
                                                      FloatVector positionErrorToBiasVelocity, ServoSettingsWide servoSettings,
                                                      float dt, float inverseDt, Vector2Wide clampedBiasVelocity, FloatVector[] maximumImpulseOut) {
            FloatVector baseSpeed = servoSettings.BaseSpeed.min(errorLength.mul(inverseDt));
            FloatVector unclampedBiasSpeed = errorLength.mul(positionErrorToBiasVelocity);
            FloatVector targetSpeed = baseSpeed.max(unclampedBiasSpeed);
            FloatVector safeTarget = targetSpeed.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
            FloatVector scale = BepuSimd.ONE_F.min(servoSettings.MaximumSpeed.div(safeTarget));
            scale = scale.blend(BepuSimd.ONE_F, targetSpeed.lt(1e-10f));
            FloatVector mag = scale.mul(targetSpeed);
            clampedBiasVelocity.X = errorAxis.X.mul(mag);
            clampedBiasVelocity.Y = errorAxis.Y.mul(mag);
            maximumImpulseOut[0] = servoSettings.MaximumForce.mul(dt);
        }

        public static void ComputeClampedBiasVelocity(Vector2Wide error, FloatVector positionErrorToBiasVelocity,
                                                      ServoSettingsWide servoSettings, float dt, float inverseDt,
                                                      Vector2Wide clampedBiasVelocity, FloatVector[] maximumImpulseOut) {
            FloatVector errorLength = Vector2Wide.Length(error);
            FloatVector safeLen = errorLength.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
            FloatVector invLen = BepuSimd.ONE_F.div(safeLen);
            VectorMask<Float> useFallback = errorLength.lt(1e-10f);
            Vector2Wide axis = new Vector2Wide();
            axis.X = error.X.mul(invLen).blend(BepuSimd.ZERO_F, useFallback);
            axis.Y = error.Y.mul(invLen).blend(BepuSimd.ZERO_F, useFallback);
            ComputeClampedBiasVelocity(axis, errorLength, positionErrorToBiasVelocity, servoSettings, dt, inverseDt, clampedBiasVelocity, maximumImpulseOut);
        }

        public static void ComputeClampedBiasVelocity(Vector3Wide errorAxis, FloatVector errorLength,
                                                      FloatVector positionErrorToBiasVelocity, ServoSettingsWide servoSettings,
                                                      float dt, float inverseDt, Vector3Wide clampedBiasVelocity, FloatVector[] maximumImpulseOut) {
            FloatVector baseSpeed = servoSettings.BaseSpeed.min(errorLength.mul(inverseDt));
            FloatVector unclampedBiasSpeed = errorLength.mul(positionErrorToBiasVelocity);
            FloatVector targetSpeed = baseSpeed.max(unclampedBiasSpeed);
            FloatVector safeTarget = targetSpeed.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
            FloatVector scale = BepuSimd.ONE_F.min(servoSettings.MaximumSpeed.div(safeTarget));
            scale = scale.blend(BepuSimd.ONE_F, targetSpeed.lt(1e-10f));
            FloatVector mag = scale.mul(targetSpeed);
            clampedBiasVelocity.X = errorAxis.X.mul(mag);
            clampedBiasVelocity.Y = errorAxis.Y.mul(mag);
            clampedBiasVelocity.Z = errorAxis.Z.mul(mag);
            maximumImpulseOut[0] = servoSettings.MaximumForce.mul(dt);
        }

        public static void ComputeClampedBiasVelocity(Vector3Wide error, FloatVector positionErrorToBiasVelocity,
                                                      ServoSettingsWide servoSettings, float dt, float inverseDt,
                                                      Vector3Wide clampedBiasVelocity, FloatVector[] maximumImpulseOut) {
            FloatVector errorLength = Vector3Wide.Length(error);
            FloatVector safeLen = errorLength.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
            FloatVector invLen = BepuSimd.ONE_F.div(safeLen);
            VectorMask<Float> useFallback = errorLength.lt(1e-10f);
            Vector3Wide axis = new Vector3Wide();
            axis.X = error.X.mul(invLen).blend(BepuSimd.ZERO_F, useFallback);
            axis.Y = error.Y.mul(invLen).blend(BepuSimd.ZERO_F, useFallback);
            axis.Z = error.Z.mul(invLen).blend(BepuSimd.ZERO_F, useFallback);
            ComputeClampedBiasVelocity(axis, errorLength, positionErrorToBiasVelocity, servoSettings, dt, inverseDt, clampedBiasVelocity, maximumImpulseOut);
        }

        public static void ClampImpulse(FloatVector maximumImpulse, FloatVector[] accumulatedAndCsi) {
            FloatVector prev = accumulatedAndCsi[0];
            FloatVector clamped = prev.add(accumulatedAndCsi[1]).min(maximumImpulse).max(maximumImpulse.neg());
            accumulatedAndCsi[0] = clamped;
            accumulatedAndCsi[1] = clamped.sub(prev);
        }

        public static void ClampImpulse(FloatVector maximumImpulse, Vector2Wide accumulatedImpulse, Vector2Wide csi) {
            FloatVector prevX = accumulatedImpulse.X, prevY = accumulatedImpulse.Y;
            FloatVector ux = prevX.add(csi.X), uy = prevY.add(csi.Y);
            FloatVector mag = ux.mul(ux).add(uy.mul(uy)).sqrt();
            FloatVector safeMag = mag.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
            FloatVector scale = maximumImpulse.div(safeMag).min(BepuSimd.ONE_F).blend(BepuSimd.ONE_F, mag.lt(1e-10f));
            accumulatedImpulse.X = ux.mul(scale);
            accumulatedImpulse.Y = uy.mul(scale);
            csi.X = accumulatedImpulse.X.sub(prevX);
            csi.Y = accumulatedImpulse.Y.sub(prevY);
        }

        public static void ClampImpulse(FloatVector maximumImpulse, Vector3Wide accumulatedImpulse, Vector3Wide csi) {
            FloatVector prevX = accumulatedImpulse.X, prevY = accumulatedImpulse.Y, prevZ = accumulatedImpulse.Z;
            FloatVector ux = prevX.add(csi.X), uy = prevY.add(csi.Y), uz = prevZ.add(csi.Z);
            FloatVector mag = ux.mul(ux).add(uy.mul(uy)).add(uz.mul(uz)).sqrt();
            FloatVector safeMag = mag.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
            FloatVector scale = maximumImpulse.div(safeMag).min(BepuSimd.ONE_F).blend(BepuSimd.ONE_F, mag.lt(1e-10f));
            accumulatedImpulse.X = ux.mul(scale);
            accumulatedImpulse.Y = uy.mul(scale);
            accumulatedImpulse.Z = uz.mul(scale);
            csi.X = accumulatedImpulse.X.sub(prevX);
            csi.Y = accumulatedImpulse.Y.sub(prevY);
            csi.Z = accumulatedImpulse.Z.sub(prevZ);
        }
    }
}
