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
 * Helper methods for inequality constraints (limits and penetration contacts).
 * <p>Source: {@code BepuPhysics/Constraints/InequalityHelpers.cs}</p>
 */
public final class InequalityHelpers {
    private InequalityHelpers() {
    }

    /**
     * Computes bias velocity for an inequality constraint: {@code min(error * inverseDt, error * positionErrorToVelocity)}.
     */
    public static FloatVector ComputeBiasVelocity(FloatVector error, FloatVector positionErrorToVelocity, float inverseDt) {
        return error.mul(inverseDt).min(error.mul(positionErrorToVelocity));
    }

    /**
     * Clamps accumulated impulse to be nonnegative and returns both the new accumulated impulse and the clamped delta impulse.
     *
     * @param accumulatedAndDelta Two-element array: {@code [0] = accumulatedImpulse}, {@code [1] = csi}; updated in place.
     */
    public static void ClampPositive(FloatVector[] accumulatedAndDelta) {
        FloatVector previous = accumulatedAndDelta[0];
        FloatVector clamped = previous.add(accumulatedAndDelta[1]).max(BepuSimd.ZERO_F);
        accumulatedAndDelta[0] = clamped;
        accumulatedAndDelta[1] = clamped.sub(previous);
    }
}
