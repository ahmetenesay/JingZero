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
import net.chiretallyn.bepu.utilities.BepuSimd;

/**
 * Defines shared behavior across motor constraints, plus wide SIMD helpers.
 * <p>Source: {@code BepuPhysics/Constraints/MotorSettings.cs}</p>
 */
public final class MotorSettings {
    /**
     * Maximum amount of force the motor can apply in one unit of time.
     */
    public float MaximumForce;
    /**
     * Mass-scaled damping constant.
     */
    public float Damping;

    public MotorSettings() {
        this(Float.MAX_VALUE, 0.0f);
    }

    /**
     * Defines settings for a motor constraint.
     *
     * @param maximumForce Maximum amount of force the motor can apply in one unit of time.
     * @param softness     Inverse damping; 0 is perfectly rigid.
     */
    public MotorSettings(float maximumForce, float softness) {
        this.MaximumForce = maximumForce;
        setSoftness(softness);
    }

    public static MotorSettings fromRaw(float maximumForce, float damping) {
        MotorSettings m = new MotorSettings();
        m.MaximumForce = maximumForce;
        m.Damping = damping;
        return m;
    }

    public static boolean Validate(MotorSettings settings) {
        return settings != null
                && ConstraintChecker.IsNonnegativeNumber(settings.MaximumForce)
                && ConstraintChecker.IsNonnegativeNumber(settings.Damping);
    }

    public float Softness() {
        return 1.0f / Damping;
    }

    public void setSoftness(float value) {
        Damping = value <= 0.0f ? Float.MAX_VALUE : 1.0f / value;
    }

    public MotorSettings copy() {
        return fromRaw(MaximumForce, Damping);
    }

    /**
     * Wide SIMD representation of {@link MotorSettings}.
     */
    public static final class MotorSettingsWide {
        public FloatVector MaximumForce = BepuSimd.ZERO_F;
        public FloatVector Damping = BepuSimd.ZERO_F;

        public static void ComputeSoftness(MotorSettingsWide settings, float dt, SoftnessResult out) {
            FloatVector dtWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt);
            FloatVector dtd = dtWide.mul(settings.Damping);
            out.MaximumImpulse = settings.MaximumForce.mul(dtWide);
            out.SoftnessImpulseScale = BepuSimd.ONE_F.div(dtd.add(BepuSimd.ONE_F));
            out.EffectiveMassCFMScale = dtd.mul(out.SoftnessImpulseScale);
        }

        public static final class SoftnessResult {
            public FloatVector EffectiveMassCFMScale;
            public FloatVector SoftnessImpulseScale;
            public FloatVector MaximumImpulse;
        }
    }
}
