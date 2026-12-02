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

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Updates the simulation in the order of: sleeper -&gt; predict body bounding boxes -&gt; collision detection -&gt; substepping solve -&gt; data structure optimization.
 * Each substep of the solve simulates and integrates a sub-timestep of length {@code dt/substepCount}.
 * <p>Source: {@code BepuPhysics/DefaultTimestepper.cs}</p>
 */
public class DefaultTimestepper implements ITimestepper {
    private final List<TimestepperStageHandler> slept = new CopyOnWriteArrayList<>();
    private final List<TimestepperStageHandler> beforeCollisionDetection = new CopyOnWriteArrayList<>();
    private final List<TimestepperStageHandler> collisionsDetected = new CopyOnWriteArrayList<>();
    private final List<TimestepperStageHandler> constraintsSolved = new CopyOnWriteArrayList<>();

    /**
     * Registers a callback that fires after the sleeper completes and before bodies are integrated.
     */
    public void addSlept(TimestepperStageHandler handler) {
        if (handler != null) slept.add(handler);
    }

    /**
     * Removes a slept stage callback.
     */
    public void removeSlept(TimestepperStageHandler handler) {
        slept.remove(handler);
    }

    @Override
    public void addBeforeCollisionDetection(TimestepperStageHandler handler) {
        if (handler != null) beforeCollisionDetection.add(handler);
    }

    @Override
    public void removeBeforeCollisionDetection(TimestepperStageHandler handler) {
        beforeCollisionDetection.remove(handler);
    }

    @Override
    public void addCollisionsDetected(TimestepperStageHandler handler) {
        if (handler != null) collisionsDetected.add(handler);
    }

    @Override
    public void removeCollisionsDetected(TimestepperStageHandler handler) {
        collisionsDetected.remove(handler);
    }

    /**
     * Registers a callback that fires after the solver executes and before the final optimization step.
     */
    public void addConstraintsSolved(TimestepperStageHandler handler) {
        if (handler != null) constraintsSolved.add(handler);
    }

    /**
     * Removes a constraints-solved stage callback.
     */
    public void removeConstraintsSolved(TimestepperStageHandler handler) {
        constraintsSolved.remove(handler);
    }

    @Override
    public void Timestep(Simulation simulation, float dt, IThreadDispatcher threadDispatcher) {
        simulation.Sleep(threadDispatcher);
        for (TimestepperStageHandler h : slept) h.invoke(dt, threadDispatcher);

        simulation.PredictBoundingBoxes(dt, threadDispatcher);
        for (TimestepperStageHandler h : beforeCollisionDetection) h.invoke(dt, threadDispatcher);

        simulation.CollisionDetection(dt, threadDispatcher);
        for (TimestepperStageHandler h : collisionsDetected) h.invoke(dt, threadDispatcher);

        simulation.Solve(dt, threadDispatcher);
        for (TimestepperStageHandler h : constraintsSolved) h.invoke(dt, threadDispatcher);

        simulation.IncrementallyOptimizeDataStructures(threadDispatcher);
    }
}
