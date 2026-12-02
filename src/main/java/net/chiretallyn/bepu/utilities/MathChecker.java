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
package net.chiretallyn.bepu.utilities;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;

/**
 * Contains conditional checks for NaN and Infinite values in math structures (active only when {@link BepuBuildFlags#CHECKMATH} is enabled).
 * <p>Source: {@code BepuUtilities/MathChecker.cs}</p>
 */
public final class MathChecker {

    private MathChecker() {
    }

    /**
     * Checks a single float for validity (returns true if NaN or infinite).
     */
    public static boolean IsInvalid(float f) {
        return Float.isNaN(f) || Float.isInfinite(f);
    }

    public static void Validate(float f) {
        if (BepuBuildFlags.CHECKMATH && IsInvalid(f)) {
            throw new AssertionError("Invalid float value: " + f);
        }
    }

    public static void Validate(Vector2 v) {
        if (BepuBuildFlags.CHECKMATH && IsInvalid(v.LengthSquared())) {
            throw new AssertionError("Invalid Vector2: " + v);
        }
    }

    public static void Validate(Vector3 v) {
        if (BepuBuildFlags.CHECKMATH && IsInvalid(v.LengthSquared())) {
            throw new AssertionError("Invalid Vector3: " + v);
        }
    }

    public static void Validate(Vector4 v) {
        if (BepuBuildFlags.CHECKMATH && IsInvalid(v.LengthSquared())) {
            throw new AssertionError("Invalid Vector4: " + v);
        }
    }

    public static void Validate(Matrix3x3 m) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(m.X);
            Validate(m.Y);
            Validate(m.Z);
        }
    }

    public static void Validate(Matrix m) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(m.X);
            Validate(m.Y);
            Validate(m.Z);
            Validate(m.W);
        }
    }

    public static void Validate(Quaternion q) {
        if (BepuBuildFlags.CHECKMATH && IsInvalid(q.LengthSquared())) {
            throw new AssertionError("Invalid Quaternion: " + q);
        }
    }

    public static void ValidateOrientation(Quaternion q) {
        if (BepuBuildFlags.CHECKMATH) {
            float lenSq = q.LengthSquared();
            if (IsInvalid(lenSq) || Math.abs(1f - lenSq) > 1e-3f) {
                throw new AssertionError("Invalid orientation quaternion: " + q);
            }
        }
    }

    public static void Validate(Symmetric3x3 m) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(m.XX);
            Validate(m.YX);
            Validate(m.YY);
            Validate(m.ZX);
            Validate(m.ZY);
            Validate(m.ZZ);
        }
    }

    public static void Validate(AffineTransform a) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(a.LinearTransform);
            Validate(a.Translation);
        }
    }

    public static void Validate(BoundingBox b) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(b.Min());
            Validate(b.Max());
        }
    }

    public static void Validate(BoundingSphere b) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(b.Center);
            Validate(b.Radius);
        }
    }

    public static void Validate(FloatVector f, int laneCount) {
        if (BepuBuildFlags.CHECKMATH) {
            int count = laneCount < 0 ? BepuSimd.VECTOR_WIDTH : laneCount;
            for (int i = 0; i < count; ++i) {
                Validate(f.lane(i));
            }
        }
    }

    public static void Validate(FloatVector f) {
        Validate(f, -1);
    }

    public static void Validate(FloatVector f, IntVector lanesToTest) {
        if (BepuBuildFlags.CHECKMATH) {
            for (int i = 0; i < BepuSimd.VECTOR_WIDTH; ++i) {
                if (lanesToTest.lane(i) != 0) {
                    Validate(f.lane(i));
                }
            }
        }
    }

    public static void Validate(Vector2Wide v, int laneCount) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(v.X, laneCount);
            Validate(v.Y, laneCount);
        }
    }

    public static void Validate(Vector3Wide v, int laneCount) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(v.X, laneCount);
            Validate(v.Y, laneCount);
            Validate(v.Z, laneCount);
        }
    }

    public static void Validate(Matrix2x2Wide m, int laneCount) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(m.X, laneCount);
            Validate(m.Y, laneCount);
        }
    }

    public static void Validate(Matrix2x3Wide m, int laneCount) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(m.X, laneCount);
            Validate(m.Y, laneCount);
        }
    }

    public static void Validate(Matrix3x3Wide m, int laneCount) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(m.X, laneCount);
            Validate(m.Y, laneCount);
            Validate(m.Z, laneCount);
        }
    }

    public static void Validate(QuaternionWide q, int laneCount) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(q.X, laneCount);
            Validate(q.Y, laneCount);
            Validate(q.Z, laneCount);
            Validate(q.W, laneCount);
        }
    }

    public static void Validate(Symmetric3x3Wide m, int laneCount) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(m.XX, laneCount);
            Validate(m.YX, laneCount);
            Validate(m.YY, laneCount);
            Validate(m.ZX, laneCount);
            Validate(m.ZY, laneCount);
            Validate(m.ZZ, laneCount);
        }
    }

    public static void Validate(Symmetric6x6Wide m, int laneCount) {
        if (BepuBuildFlags.CHECKMATH) {
            Validate(m.A, laneCount);
            Validate(m.B, laneCount);
            Validate(m.D, laneCount);
        }
    }
}
