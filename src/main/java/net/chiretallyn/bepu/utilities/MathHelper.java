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
import jdk.incubator.vector.VectorOperators;

/**
 * Contains helper math methods including SIMD trigonometric approximations matching BEPUphysics v2.
 * <p>Source: {@code BepuUtilities/MathHelper.cs}</p>
 */
public final class MathHelper {

    /**
     * Approximate value of Pi.
     */
    public static final float Pi = 3.141592653589793239f;

    /**
     * Approximate value of Pi multiplied by two.
     */
    public static final float TwoPi = 6.283185307179586477f;

    /**
     * Approximate value of Pi divided by two.
     */
    public static final float PiOver2 = 1.570796326794896619f;

    /**
     * Approximate value of Pi divided by four.
     */
    public static final float PiOver4 = 0.785398163397448310f;

    private MathHelper() {
    }

    /**
     * Clamps a float value between a minimum and maximum value.
     */
    public static float Clamp(float value, float min, float max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }

    /**
     * Returns the higher float value.
     */
    public static float Max(float a, float b) {
        return a > b ? a : b;
    }

    /**
     * Returns the lower float value.
     */
    public static float Min(float a, float b) {
        return a < b ? a : b;
    }

    /**
     * Clamps an int value between a minimum and maximum value.
     */
    public static int Clamp(int value, int min, int max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }

    /**
     * Returns the higher int value.
     */
    public static int Max(int a, int b) {
        return a > b ? a : b;
    }

    /**
     * Returns the lower int value.
     */
    public static int Min(int a, int b) {
        return a < b ? a : b;
    }

    /**
     * Clamps a long value between a minimum and maximum value.
     */
    public static long Clamp(long value, long min, long max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }

    /**
     * Returns the higher long value.
     */
    public static long Max(long a, long b) {
        return a > b ? a : b;
    }

    /**
     * Returns the lower long value.
     */
    public static long Min(long a, long b) {
        return a < b ? a : b;
    }

    /**
     * Converts degrees to radians.
     */
    public static float ToRadians(float degrees) {
        return degrees * (Pi / 180f);
    }

    /**
     * Converts radians to degrees.
     */
    public static float ToDegrees(float radians) {
        return radians * (180f / Pi);
    }

    /**
     * Returns -1 if the value is negative and 1 otherwise.
     */
    public static float BinarySign(float x) {
        return x < 0f ? -1f : 1f;
    }

    /**
     * Computes an approximation of cosine. Maximum error below 8e-7 for {@code [-2*Pi, 2*Pi]}.
     */
    public static float Cos(float x) {
        float periodCount = x * (float) (0.5 / Math.PI);
        float periodFraction = periodCount - (float) Math.floor(periodCount);
        float periodX = periodFraction * TwoPi;
        float y = periodX > 3f * PiOver2 ? TwoPi - periodX
                : periodX > Pi ? periodX - Pi
                : periodX > PiOver2 ? Pi - periodX : periodX;
        float numerator = ((((-0.003436308368583229f * y + 0.021317031205957775f) * y + 0.06955843390178032f) * y - 0.4578088075324152f) * y - 0.15082367674208508f) * y + 1f;
        float denominator = ((((-0.00007650398834677185f * y + 0.0007451378206294365f) * y - 0.00585321045829395f) * y + 0.04219116713777847f) * y - 0.15082367538305258f) * y + 1f;
        float result = numerator / denominator;
        return (periodX > PiOver2 && periodX < 3f * PiOver2) ? -result : result;
    }

    /**
     * Computes an approximation of sine. Maximum error below 5e-7 for {@code [-2*Pi, 2*Pi]}.
     */
    public static float Sin(float x) {
        float periodCount = x * (float) (0.5 / Math.PI);
        float periodFraction = periodCount - (float) Math.floor(periodCount);
        float periodX = periodFraction * TwoPi;
        float y = periodX > 3f * PiOver2 ? TwoPi - periodX
                : periodX > Pi ? periodX - Pi
                : periodX > PiOver2 ? Pi - periodX : periodX;
        float numerator = ((((0.0040507708755727605f * y - 0.006685815219853882f) * y - 0.13993701695343166f) * y + 0.06174562337697123f) * y + 1.00000000151466040f) * y;
        float denominator = ((((0.00009018370615921334f * y + 0.0001700784176413186f) * y + 0.003606014457152456f) * y + 0.02672943625500751f) * y + 0.061745651499203795f) * y + 1f;
        float result = numerator / denominator;
        return periodX > Pi ? -result : result;
    }

    /**
     * Computes an approximation of arccos. Inputs outside {@code [-1, 1]} are clamped. Maximum error {@code < 5.17e-7}.
     */
    public static float Acos(float x) {
        boolean negativeInput = x < 0f;
        x = Math.min(1f, Math.abs(x));
        float numerator = (float) Math.sqrt(1f - x) * (62.95741097600742f + x * (69.6550664543659f + x * (17.54512349463405f + x * 0.6022076120669532f)));
        float denominator = 40.07993264439811f + x * (49.81949855726789f + x * (15.703851745284796f + x));
        float result = numerator / denominator;
        return negativeInput ? Pi - result : result;
    }

    /**
     * SIMD floor helper for {@link FloatVector}.
     */
    public static FloatVector Floor(FloatVector v) {
        IntVector trunc = BepuSimd.convertToInt32(v);
        FloatVector truncF = BepuSimd.convertToSingle(trunc);
        IntVector needsSub = BepuSimd.greaterThan(truncF, v);
        FloatVector floored = BepuSimd.conditionalSelect(needsSub, truncF.sub(1.0f), truncF);
        // Preserve very large magnitudes where float already represents exact integers
        IntVector large = BepuSimd.greaterThanOrEqual(v.abs(), BepuSimd.broadcast(8388608.0f));
        return BepuSimd.conditionalSelect(large, v, floored);
    }

    /**
     * Computes a SIMD approximation of cosine across all lanes.
     */
    public static FloatVector Cos(FloatVector x) {
        FloatVector periodCount = x.mul((float) (0.5 / Math.PI));
        FloatVector periodFraction = periodCount.sub(Floor(periodCount));
        FloatVector twoPi = BepuSimd.broadcast(TwoPi);
        FloatVector periodX = periodFraction.mul(twoPi);

        FloatVector piOver2 = BepuSimd.broadcast(PiOver2);
        FloatVector pi = BepuSimd.broadcast(Pi);
        FloatVector pi3Over2 = BepuSimd.broadcast(3f * PiOver2);

        FloatVector y = BepuSimd.conditionalSelect(BepuSimd.greaterThan(periodX, piOver2), pi.sub(periodX), periodX);
        y = BepuSimd.conditionalSelect(BepuSimd.greaterThan(periodX, pi), periodX.sub(pi), y);
        y = BepuSimd.conditionalSelect(BepuSimd.greaterThan(periodX, pi3Over2), twoPi.sub(periodX), y);

        FloatVector numerator = y.mul(-0.003436308368583229f)
                .add(0.021317031205957775f).mul(y)
                .add(0.06955843390178032f).mul(y)
                .sub(0.4578088075324152f).mul(y)
                .sub(0.15082367674208508f).mul(y)
                .add(1.0f);
        FloatVector denominator = y.mul(-0.00007650398834677185f)
                .add(0.0007451378206294365f).mul(y)
                .sub(0.00585321045829395f).mul(y)
                .add(0.04219116713777847f).mul(y)
                .sub(0.15082367538305258f).mul(y)
                .add(1.0f);
        FloatVector result = numerator.div(denominator);
        IntVector negateMask = BepuSimd.greaterThan(periodX, piOver2).and(BepuSimd.lessThan(periodX, pi3Over2));
        return BepuSimd.conditionalSelect(negateMask, result.neg(), result);
    }

    /**
     * Computes a SIMD approximation of sine across all lanes.
     */
    public static FloatVector Sin(FloatVector x) {
        FloatVector periodCount = x.mul((float) (0.5 / Math.PI));
        FloatVector periodFraction = periodCount.sub(Floor(periodCount));
        FloatVector twoPi = BepuSimd.broadcast(TwoPi);
        FloatVector periodX = periodFraction.mul(twoPi);

        FloatVector pi = BepuSimd.broadcast(Pi);
        FloatVector piOver2 = BepuSimd.broadcast(PiOver2);
        FloatVector pi3Over2 = BepuSimd.broadcast(3f * PiOver2);

        FloatVector y = BepuSimd.conditionalSelect(BepuSimd.greaterThan(periodX, piOver2), pi.sub(periodX), periodX);
        IntVector inSecondHalf = BepuSimd.greaterThan(periodX, pi);
        y = BepuSimd.conditionalSelect(inSecondHalf, periodX.sub(pi), y);
        y = BepuSimd.conditionalSelect(BepuSimd.greaterThan(periodX, pi3Over2), twoPi.sub(periodX), y);

        FloatVector numerator = y.mul(0.0040507708755727605f)
                .sub(0.006685815219853882f).mul(y)
                .sub(0.13993701695343166f).mul(y)
                .add(0.06174562337697123f).mul(y)
                .add(1.00000000151466040f).mul(y);
        FloatVector denominator = y.mul(0.00009018370615921334f)
                .add(0.0001700784176413186f).mul(y)
                .add(0.003606014457152456f).mul(y)
                .add(0.02672943625500751f).mul(y)
                .add(0.061745651499203795f).mul(y)
                .add(1.0f);
        FloatVector result = numerator.div(denominator);
        return BepuSimd.conditionalSelect(inSecondHalf, result.neg(), result);
    }

    /**
     * Computes a SIMD approximation of arccos across all lanes.
     */
    public static FloatVector Acos(FloatVector x) {
        IntVector negativeInput = BepuSimd.lessThan(x, BepuSimd.FLOAT_ZERO);
        FloatVector cx = BepuSimd.FLOAT_ONE.min(x.abs());
        FloatVector numerator = BepuSimd.FLOAT_ONE.sub(cx).sqrt()
                .mul(cx.mul(0.6022076120669532f).add(17.54512349463405f).mul(cx).add(69.6550664543659f).mul(cx).add(62.95741097600742f));
        FloatVector denominator = cx.add(15.703851745284796f).mul(cx).add(49.81949855726789f).mul(cx).add(40.07993264439811f);
        FloatVector result = numerator.div(denominator);
        return BepuSimd.conditionalSelect(negativeInput, BepuSimd.broadcast(Pi).sub(result), result);
    }

    /**
     * Gets the change in angle from {@code a} to {@code b} as a signed value from {@code -pi} to {@code pi}.
     */
    public static FloatVector GetSignedAngleDifference(FloatVector a, FloatVector b) {
        FloatVector half = BepuSimd.broadcast(0.5f);
        FloatVector x = b.sub(a).mul(1f / TwoPi).add(half);
        return x.sub(Floor(x)).sub(half).mul(TwoPi);
    }

    /**
     * Fast SIMD reciprocal ({@code 1 / v}).
     */
    public static FloatVector FastReciprocal(FloatVector v) {
        return BepuSimd.FLOAT_ONE.div(v);
    }

    /**
     * Fast SIMD reciprocal square root ({@code 1 / sqrt(v)}).
     */
    public static FloatVector FastReciprocalSquareRoot(FloatVector v) {
        return BepuSimd.FLOAT_ONE.div(v.sqrt());
    }

    /**
     * SIMD {@code atan2} helper using Vector API.
     */
    public static FloatVector Atan2(FloatVector y, FloatVector x) {
        return y.lanewise(VectorOperators.ATAN2, x);
    }
}
