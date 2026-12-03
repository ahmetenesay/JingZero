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
package net.chiretallyn.bepu.physics.collisiondetection;

import net.chiretallyn.bepu.physics.constraints.SpringSettings;

/**
 * Material properties governing the interaction between colliding bodies.
 * Used by the narrow phase to create constraints of the appropriate configuration.
 * <p>Source: {@code BepuPhysics/CollisionDetection/INarrowPhaseCallbacks.cs}</p>
 */
public final class PairMaterialProperties {
    /**
     * Coefficient of friction to apply for the constraint. Maximum friction force will be equal to the normal force times the friction coefficient.
     */
    public float FrictionCoefficient;
    /**
     * Maximum relative velocity along the contact normal at which the collision constraint will recover from penetration.
     * Clamps the velocity goal created from the spring settings.
     */
    public float MaximumRecoveryVelocity;
    /**
     * Defines the constraint's penetration recovery spring properties.
     */
    public SpringSettings SpringSettings;

    public PairMaterialProperties() {
        this(1.0f, 2.0f, new SpringSettings(30.0f, 1.0f));
    }

    public PairMaterialProperties(float frictionCoefficient, float maximumRecoveryVelocity, SpringSettings springSettings) {
        this.FrictionCoefficient = frictionCoefficient;
        this.MaximumRecoveryVelocity = maximumRecoveryVelocity;
        this.SpringSettings = springSettings.copy();
    }

    public PairMaterialProperties copy() {
        return new PairMaterialProperties(FrictionCoefficient, MaximumRecoveryVelocity, SpringSettings);
    }
}
