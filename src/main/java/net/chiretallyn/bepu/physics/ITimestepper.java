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

import net.chiretallyn.bepu.utilities.IThreadDispatcher;

/**
 * Defines a type capable of updating the simulation state for a given elapsed time.
 * <p>Source: {@code BepuPhysics/ITimestepper.cs}</p>
 */
public interface ITimestepper {

    /**
     * Registers a callback to execute immediately before collision detection executes.
     */
    void addBeforeCollisionDetection(TimestepperStageHandler handler);

    /**
     * Removes a previously registered before-collision-detection callback.
     */
    void removeBeforeCollisionDetection(TimestepperStageHandler handler);

    /**
     * Registers a callback to execute after collision detection completes.
     */
    void addCollisionsDetected(TimestepperStageHandler handler);

    /**
     * Removes a previously registered collisions-detected callback.
     */
    void removeCollisionsDetected(TimestepperStageHandler handler);

    /**
     * Performs one timestep of the given length.
     *
     * @param simulation       Simulation to be stepped forward in time.
     * @param dt               Duration of the time step.
     * @param threadDispatcher Thread dispatcher to use for execution, if any.
     */
    void Timestep(Simulation simulation, float dt, IThreadDispatcher threadDispatcher);

    /**
     * Performs one timestep of the given length without an explicit thread dispatcher.
     *
     * @param simulation Simulation to be stepped forward in time.
     * @param dt         Duration of the time step.
     */
    default void Timestep(Simulation simulation, float dt) {
        Timestep(simulation, dt, null);
    }

    /**
     * Delegate used by ITimesteppers for their stage callbacks.
     */
    @FunctionalInterface
    interface TimestepperStageHandler {
        /**
         * Executes a stage callback.
         *
         * @param dt               Time step duration.
         * @param threadDispatcher Thread dispatcher used for this timestep.
         */
        void invoke(float dt, IThreadDispatcher threadDispatcher);
    }
}
