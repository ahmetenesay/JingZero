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

import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Validation utilities for constraint descriptions and settings.
 * <p>Source: {@code BepuPhysics/Constraints/ConstraintChecker.cs}</p>
 */
public final class ConstraintChecker {
    private ConstraintChecker() {
    }

    public static boolean IsFiniteNumber(float value) {
        return Float.isFinite(value);
    }

    public static boolean IsPositiveNumber(float value) {
        return Float.isFinite(value) && value > 0.0f;
    }

    public static boolean IsNonnegativeNumber(float value) {
        return Float.isFinite(value) && value >= 0.0f;
    }

    public static boolean IsNegativeNumber(float value) {
        return Float.isFinite(value) && value < 0.0f;
    }

    public static boolean IsNonpositiveNumber(float value) {
        return Float.isFinite(value) && value <= 0.0f;
    }

    public static void AssertUnitLength(Vector3 v, String typeName, String propertyName) {
        float lengthSquared = v.LengthSquared();
        assert IsFiniteNumber(lengthSquared) && lengthSquared <= 1.0f + 1e-4f && lengthSquared >= 1.0f - 1e-4f
                : typeName + "." + propertyName + " must be unit length.";
    }

    public static void AssertUnitLength(Quaternion q, String typeName, String propertyName) {
        float lengthSquared = q.LengthSquared();
        assert IsFiniteNumber(lengthSquared) && lengthSquared <= 1.0f + 1e-4f && lengthSquared >= 1.0f - 1e-4f
                : typeName + "." + propertyName + " must be unit length.";
    }

    public static void AssertValid(SpringSettings settings, String typeName) {
        assert SpringSettings.Validate(settings) : typeName + ".SpringSettings must have positive frequency and nonnegative damping ratio.";
    }

    public static void AssertValid(MotorSettings settings, String typeName) {
        assert MotorSettings.Validate(settings) : typeName + ".MotorSettings must have nonnegative maximum force and damping.";
    }

    public static void AssertValid(ServoSettings settings, String typeName) {
        assert ServoSettings.Validate(settings) : typeName + ".ServoSettings must have nonnegative maximum speed, base speed, and maximum force.";
    }

    public static void AssertValid(ServoSettings servoSettings, SpringSettings springSettings, String typeName) {
        AssertValid(servoSettings, typeName);
        AssertValid(springSettings, typeName);
    }
}
