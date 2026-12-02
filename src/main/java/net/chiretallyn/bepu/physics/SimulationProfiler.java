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

import net.chiretallyn.bepu.utilities.BepuBuildFlags;

import java.util.HashMap;
import java.util.Map;

/**
 * Stores profiling information for the previous simulation execution.
 * <p>Source: {@code BepuPhysics/SimulationProfiler.cs}</p>
 */
public final class SimulationProfiler {
    private final Map<Object, Double> stages;
    private final Map<Object, Long> startTimeStamps;

    /**
     * Constructs a simulation profiler with an initial stage capacity.
     *
     * @param initialStageCount Initial number of stages to reserve space for.
     */
    public SimulationProfiler(int initialStageCount) {
        if (BepuBuildFlags.PROFILE) {
            this.stages = new HashMap<>(initialStageCount);
            this.startTimeStamps = new HashMap<>(initialStageCount);
        } else {
            this.stages = null;
            this.startTimeStamps = null;
        }
    }

    /**
     * Gets the time it took to complete the last execution of the given stage in seconds.
     * If no stage matching the given object ran, returns -1.
     *
     * @param stage Stage to look up the time for.
     * @return Time it took to complete the last execution of the given stage.
     */
    public double get(Object stage) {
        if (BepuBuildFlags.PROFILE && stages != null) {
            Double time = stages.get(stage);
            if (time != null) {
                return time;
            }
        }
        return -1.0;
    }

    /**
     * Starts timing a stage.
     *
     * @param o Stage key object.
     */
    public void Start(Object o) {
        if (BepuBuildFlags.PROFILE && startTimeStamps != null) {
            assert !startTimeStamps.containsKey(o) : "Cannot start a stage that has already been started.";
            startTimeStamps.put(o, System.nanoTime());
        }
    }

    /**
     * Ends timing a stage and accumulates its elapsed time in seconds.
     *
     * @param o Stage key object.
     */
    public void End(Object o) {
        if (BepuBuildFlags.PROFILE && startTimeStamps != null && stages != null) {
            long endTimeStamp = System.nanoTime();
            Long start = startTimeStamps.remove(o);
            assert start != null : "To end a stage, it must currently be active (started and not already stopped).";
            double accumulated = stages.getOrDefault(o, 0.0);
            stages.put(o, accumulated + (endTimeStamp - start) * 1e-9);
        }
    }

    /**
     * Clears accumulated stage timings for the next frame.
     */
    public void Clear() {
        if (BepuBuildFlags.PROFILE && stages != null && startTimeStamps != null) {
            assert startTimeStamps.isEmpty() : "It's likely that some stage was left unended from the previous frame.";
            stages.clear();
        }
    }
}
