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
import net.chiretallyn.bepu.utilities.MathHelper;

/**
 * Spring frequency and damping parameters for soft constraints, plus wide SIMD helpers.
 * <p>Source: {@code BepuPhysics/Constraints/SpringSettings.cs}</p>
 */
public final class SpringSettings {
    /**
     * Target number of undamped oscillations per unit of time, scaled by {@code 2 * PI}.
     */
    public float AngularFrequency;
    /**
     * Twice the ratio of the spring's actual damping to its critical damping.
     */
    public float TwiceDampingRatio;

    public SpringSettings() {
        this(30.0f, 1.0f);
    }

    /**
     * Constructs a new spring settings instance.
     *
     * @param frequency    Target number of undamped oscillations per unit of time.
     * @param dampingRatio Ratio of the spring's actual damping to its critical damping.
     */
    public SpringSettings(float frequency, float dampingRatio) {
        this.AngularFrequency = frequency * MathHelper.TwoPi;
        this.TwiceDampingRatio = dampingRatio * 2.0f;
    }

    public static SpringSettings fromRaw(float angularFrequency, float twiceDampingRatio) {
        SpringSettings s = new SpringSettings();
        s.AngularFrequency = angularFrequency;
        s.TwiceDampingRatio = twiceDampingRatio;
        return s;
    }

    public static boolean Validate(SpringSettings springSettings) {
        return springSettings != null
                && ConstraintChecker.IsPositiveNumber(springSettings.AngularFrequency)
                && ConstraintChecker.IsNonnegativeNumber(springSettings.TwiceDampingRatio);
    }

    public float Frequency() {
        return AngularFrequency / MathHelper.TwoPi;
    }

    public void setFrequency(float frequency) {
        AngularFrequency = frequency * MathHelper.TwoPi;
    }

    public float DampingRatio() {
        return TwiceDampingRatio * 0.5f;
    }

    public void setDampingRatio(float dampingRatio) {
        TwiceDampingRatio = dampingRatio * 2.0f;
    }

    public SpringSettings copy() {
        return fromRaw(AngularFrequency, TwiceDampingRatio);
    }

    /**
     * Wide SIMD representation of {@link SpringSettings}.
     */
    public static final class SpringSettingsWide {
        public FloatVector AngularFrequency = BepuSimd.ZERO_F;
        public FloatVector TwiceDampingRatio = BepuSimd.ZERO_F;

        /**
         * Computes springiness values for a wide bundle of constraints.
         */
        public static void ComputeSpringiness(SpringSettingsWide settings, float dt, Springiness out) {
            FloatVector angularFrequencyDt = settings.AngularFrequency.mul(dt);
            FloatVector denom = angularFrequencyDt.add(settings.TwiceDampingRatio);
            out.PositionErrorToVelocity = settings.AngularFrequency.div(denom);
            FloatVector extra = BepuSimd.ONE_F.div(angularFrequencyDt.mul(denom));
            out.EffectiveMassCFMScale = BepuSimd.ONE_F.div(BepuSimd.ONE_F.add(extra));
            out.SoftnessImpulseScale = extra.mul(out.EffectiveMassCFMScale);
        }

        /**
         * Output container for {@link #ComputeSpringiness}.
         */
        public static class Springiness {
            public FloatVector PositionErrorToVelocity;
            public FloatVector EffectiveMassCFMScale;
            public FloatVector SoftnessImpulseScale;
        }

        /**
         * Alias output container for {@link #ComputeSpringiness}.
         */
        public static final class SpringinessResult extends Springiness {
        }
    }
}
