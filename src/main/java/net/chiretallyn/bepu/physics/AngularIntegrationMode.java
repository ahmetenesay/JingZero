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

/**
 * Defines how a pose integrator should handle angular velocity integration.
 * <p>Source: {@code BepuPhysics/PoseIntegrator.cs}</p>
 */
public enum AngularIntegrationMode {
    /**
     * Angular velocity is directly integrated and does not change as the body pose changes. Does not conserve angular momentum.
     */
    Nonconserving(0),
    /**
     * Approximately conserves angular momentum by updating the angular velocity according to the change in orientation.
     */
    ConserveMomentum(1),
    /**
     * Approximately conserves angular momentum by including an implicit gyroscopic torque.
     */
    ConserveMomentumWithGyroscopicTorque(2);

    public final int value;

    AngularIntegrationMode(int value) {
        this.value = value;
    }
}
