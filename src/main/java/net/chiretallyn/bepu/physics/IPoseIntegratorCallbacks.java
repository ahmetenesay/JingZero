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
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Defines a type that handles callbacks for body pose integration.
 * <p>Source: {@code BepuPhysics/PoseIntegrator.cs}</p>
 */
public interface IPoseIntegratorCallbacks {
    /**
     * Gets how the pose integrator should handle angular velocity integration.
     */
    AngularIntegrationMode AngularIntegrationMode();

    /**
     * Gets whether the integrator should use only one step for unconstrained bodies when using a substepping solver.
     */
    boolean AllowSubstepsForUnconstrainedBodies();

    /**
     * Gets whether the velocity integration callback should be called for kinematic bodies.
     */
    boolean IntegrateVelocityForKinematics();

    /**
     * Performs any required initialization logic after the Simulation instance has been constructed.
     */
    void Initialize(Simulation simulation);

    /**
     * Callback invoked ahead of dispatches that may call into {@link #IntegrateVelocity}.
     */
    void PrepareForIntegration(float dt);

    /**
     * Callback for a bundle of bodies being integrated.
     */
    void IntegrateVelocity(IntVector bodyIndices, Vector3Wide position, QuaternionWide orientation,
                           BodyInertia.BodyInertiaWide localInertia, IntVector integrationMask,
                           int workerIndex, FloatVector dt, BodyVelocityWide velocity);
}
