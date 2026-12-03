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
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Shared miscellaneous helper functions ({@code Helpers.cs}).
 */
public final class Helpers {

    private static final IntVector LANE_INDICES;

    static {
        int[] idx = new int[BepuSimd.VECTOR_WIDTH];
        for (int i = 0; i < idx.length; ++i) idx[i] = i;
        LANE_INDICES = IntVector.fromArray(BepuSimd.INT_SPECIES, idx, 0);
    }

    private Helpers() {
    }

    /**
     * Builds a right-handed orthonormal basis from a unit normal (Frisvad revised method, wide SIMD).
     */
    public static void BuildOrthonormalBasis(Vector3Wide normal, Vector3Wide t1, Vector3Wide t2) {
        FloatVector sign = BepuSimd.conditionalSelect(BepuSimd.lessThan(normal.Z, BepuSimd.FLOAT_ZERO), BepuSimd.FLOAT_NEG_ONE, BepuSimd.FLOAT_ONE);
        FloatVector scale = BepuSimd.FLOAT_NEG_ONE.div(sign.add(normal.Z));
        t1.X = normal.X.mul(normal.Y).mul(scale);
        t1.Y = sign.add(normal.Y.mul(normal.Y).mul(scale));
        t1.Z = normal.Y.neg();

        t2.X = BepuSimd.FLOAT_ONE.add(sign.mul(normal.X).mul(normal.X).mul(scale));
        t2.Y = sign.mul(t1.X);
        t2.Z = sign.neg().mul(normal.X);
    }

    /**
     * Finds a single unit vector perpendicular to {@code normal} (wide SIMD).
     */
    public static void FindPerpendicular(Vector3Wide normal, Vector3Wide perpendicular) {
        FloatVector sign = BepuSimd.conditionalSelect(BepuSimd.lessThan(normal.Z, BepuSimd.FLOAT_ZERO), BepuSimd.FLOAT_NEG_ONE, BepuSimd.FLOAT_ONE);
        FloatVector scale = BepuSimd.FLOAT_NEG_ONE.div(sign.add(normal.Z));
        perpendicular.X = normal.X.mul(normal.Y).mul(scale);
        perpendicular.Y = sign.add(normal.Y.mul(normal.Y).mul(scale));
        perpendicular.Z = normal.Y.neg();
    }

    /**
     * Builds an orthonormal basis from a scalar unit normal.
     */
    public static void BuildOrthonormalBasis(Vector3 normal, Vector3 t1, Vector3 t2) {
        float sign = normal.Z < 0f ? -1f : 1f;
        float scale = -1f / (sign + normal.Z);
        t1.X = normal.X * normal.Y * scale;
        t1.Y = sign + normal.Y * normal.Y * scale;
        t1.Z = -normal.Y;

        t2.X = 1f + sign * normal.X * normal.X * scale;
        t2.Y = sign * t1.X;
        t2.Z = -sign * normal.X;
    }

    /**
     * Builds an orthonormal basis from a scalar unit normal and returns {@code {t1, t2}}.
     */
    public static Vector3[] BuildOrthonormalBasis(Vector3 normal) {
        Vector3 t1 = new Vector3();
        Vector3 t2 = new Vector3();
        BuildOrthonormalBasis(normal, t1, t2);
        return new Vector3[]{t1, t2};
    }

    /**
     * Returns an {@link IntVector} containing {@code [0, 1, 2, ..., VECTOR_WIDTH - 1]}.
     */
    public static IntVector FillVectorWithLaneIndices() {
        return LANE_INDICES;
    }
}
