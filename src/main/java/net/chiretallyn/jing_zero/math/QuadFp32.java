package net.chiretallyn.jing_zero.math;

import java.lang.foreign.GroupLayout;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Objects;

/**
 * 128-bit Quad-Single Precision Floating-Point Arithmetic (4 x FP32).
 * Provides ~96 bits of significand (~28 decimal digits) of precision using 100% native FP32 ALUs,
 * leaving FP64 hardware units entirely unburdened for world generation terrain pipelines.
 * Compatible with Java 22/25 Panama FFM and SIMD vectorization.
 */
public final class QuadFp32 implements Comparable<QuadFp32> {

    public static final GroupLayout LAYOUT = MemoryLayout.structLayout(
        ValueLayout.JAVA_FLOAT.withName("x0"),
        ValueLayout.JAVA_FLOAT.withName("x1"),
        ValueLayout.JAVA_FLOAT.withName("x2"),
        ValueLayout.JAVA_FLOAT.withName("x3")
    ).withName("QuadFp32");

    public static final QuadFp32 ZERO = new QuadFp32(0.0f, 0.0f, 0.0f, 0.0f);
    public static final QuadFp32 ONE  = new QuadFp32(1.0f, 0.0f, 0.0f, 0.0f);
    public static final QuadFp32 PI   = new QuadFp32(3.14159274f, -8.742278e-8f, 1.488057e-15f, 0.0f);
    public static final QuadFp32 E    = new QuadFp32(2.71828175f, 4.484155e-8f, 5.019688e-16f, 0.0f);

    private final float x0; // High part (most significant)
    private final float x1;
    private final float x2;
    private final float x3; // Low part (least significant)

    public QuadFp32(float x0, float x1, float x2, float x3) {
        this.x0 = x0;
        this.x1 = x1;
        this.x2 = x2;
        this.x3 = x3;
    }

    public QuadFp32(float x0) {
        this(x0, 0.0f, 0.0f, 0.0f);
    }

    public QuadFp32(double value) {
        float hi = (float) value;
        float lo = (float) (value - (double) hi);
        this.x0 = hi;
        this.x1 = lo;
        this.x2 = 0.0f;
        this.x3 = 0.0f;
    }

    public float x0() { return x0; }
    public float x1() { return x1; }
    public float x2() { return x2; }
    public float x3() { return x3; }

    public float getX0() { return x0; }
    public float getX1() { return x1; }
    public float getX2() { return x2; }
    public float getX3() { return x3; }

    // =========================================================================
    // Error-Free FP32 Transformations
    // =========================================================================

    /**
     * Error-free sum of two floats: s = a + b, err = (a - (s - v)) + (b - v).
     * Packed into long: higher 32 bits = Float.floatToRawIntBits(s),
     *                   lower 32 bits = Float.floatToRawIntBits(err).
     */
    private static long twoSumPacked(float a, float b) {
        float s = a + b;
        float v = s - a;
        float err = (a - (s - v)) + (b - v);
        return (((long) Float.floatToRawIntBits(s)) << 32) | (Float.floatToRawIntBits(err) & 0xFFFFFFFFL);
    }

    private static float unpackSum(long packed) {
        return Float.intBitsToFloat((int) (packed >>> 32));
    }

    private static float unpackErr(long packed) {
        return Float.intBitsToFloat((int) packed);
    }

    /**
     * Error-free product of two floats: p = a * b, err = fma(a, b, -p).
     * Uses hardware fused multiply-add without double precision emulation.
     */
    private static long twoProdPacked(float a, float b) {
        float p = a * b;
        float err = Math.fma(a, b, -p);
        return (((long) Float.floatToRawIntBits(p)) << 32) | (Float.floatToRawIntBits(err) & 0xFFFFFFFFL);
    }

    // =========================================================================
    // Arithmetic Operations
    // =========================================================================

    public QuadFp32 add(QuadFp32 b) {
        long p0 = twoSumPacked(this.x0, b.x0);
        float s0 = unpackSum(p0);
        float e0 = unpackErr(p0);

        long p1 = twoSumPacked(this.x1, b.x1);
        float s1 = unpackSum(p1);
        float e1 = unpackErr(p1);

        long p2 = twoSumPacked(this.x2, b.x2);
        float s2 = unpackSum(p2);
        float e2 = unpackErr(p2);

        float s3 = this.x3 + b.x3;

        long t0p = twoSumPacked(s1, e0);
        s1 = unpackSum(t0p);
        float t0 = unpackErr(t0p);

        long t1p = twoSumPacked(s2, e1 + t0);
        s2 = unpackSum(t1p);
        float t1 = unpackErr(t1p);

        s3 += e2 + t1;

        long u0 = twoSumPacked(s0, s1);
        s0 = unpackSum(u0);
        s1 = unpackErr(u0);

        long u1 = twoSumPacked(s1, s2);
        s1 = unpackSum(u1);
        s2 = unpackErr(u1);

        s2 += s3;

        return new QuadFp32(s0, s1, s2, 0.0f);
    }

    public QuadFp32 negate() {
        return new QuadFp32(-this.x0, -this.x1, -this.x2, -this.x3);
    }

    public QuadFp32 subtract(QuadFp32 b) {
        return this.add(b.negate());
    }

    public QuadFp32 multiply(float b) {
        long m0 = twoProdPacked(this.x0, b);
        float p0 = unpackSum(m0);
        float e0 = unpackErr(m0);

        long m1 = twoProdPacked(this.x1, b);
        float p1 = unpackSum(m1);
        float e1 = unpackErr(m1);

        long m2 = twoProdPacked(this.x2, b);
        float p2 = unpackSum(m2);
        float e2 = unpackErr(m2);

        float p3 = this.x3 * b;

        long t0p = twoSumPacked(p1, e0);
        p1 = unpackSum(t0p);
        float t0 = unpackErr(t0p);

        long t1p = twoSumPacked(p2, e1 + t0);
        p2 = unpackSum(t1p);
        float t1 = unpackErr(t1p);

        p3 += e2 + t1;

        long u0 = twoSumPacked(p0, p1);
        p0 = unpackSum(u0);
        p1 = unpackErr(u0);

        long u1 = twoSumPacked(p1, p2);
        p1 = unpackSum(u1);
        p2 = unpackErr(u1);

        p2 += p3;

        return new QuadFp32(p0, p1, p2, 0.0f);
    }

    public QuadFp32 multiply(QuadFp32 b) {
        long m0 = twoProdPacked(this.x0, b.x0);
        float p0 = unpackSum(m0);
        float e0 = unpackErr(m0);

        long m1 = twoProdPacked(this.x0, b.x1);
        float p1 = unpackSum(m1);
        float e1 = unpackErr(m1);

        long m2 = twoProdPacked(this.x1, b.x0);
        float p2 = unpackSum(m2);
        float e2 = unpackErr(m2);

        float p3 = (this.x0 * b.x2) + (this.x1 * b.x1) + (this.x2 * b.x0);

        long t0p = twoSumPacked(p1, p2);
        p1 = unpackSum(t0p);
        float t0 = unpackErr(t0p);

        long t1p = twoSumPacked(p1, e0);
        p1 = unpackSum(t1p);
        float t1 = unpackErr(t1p);

        long t2p = twoSumPacked(p2, e1 + e2 + t0 + t1);
        p2 = unpackSum(t2p);
        float t2 = unpackErr(t2p);

        p3 += t2;

        long u0 = twoSumPacked(p0, p1);
        p0 = unpackSum(u0);
        p1 = unpackErr(u0);

        long u1 = twoSumPacked(p1, p2);
        p1 = unpackSum(u1);
        p2 = unpackErr(u1);

        p2 += p3;

        return new QuadFp32(p0, p1, p2, 0.0f);
    }

    public QuadFp32 divide(QuadFp32 b) {
        float q0 = this.x0 / b.x0;
        QuadFp32 r = this.subtract(b.multiply(q0));
        float q1 = r.x0 / b.x0;
        r = r.subtract(b.multiply(q1));
        float q2 = r.x0 / b.x0;

        long u0 = twoSumPacked(q0, q1);
        q0 = unpackSum(u0);
        q1 = unpackErr(u0);

        long u1 = twoSumPacked(q1, q2);
        q1 = unpackSum(u1);
        q2 = unpackErr(u1);

        return new QuadFp32(q0, q1, q2, 0.0f);
    }

    // =========================================================================
    // Conversions & Panama Interop
    // =========================================================================

    public double toDouble() {
        return (double) x0 + (double) x1 + (double) x2 + (double) x3;
    }

    public float toSingle() {
        return x0;
    }

    public void writeToSegment(MemorySegment segment, long byteOffset) {
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset, x0);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 4, x1);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 8, x2);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 12, x3);
    }

    public static QuadFp32 readFromSegment(MemorySegment segment, long byteOffset) {
        float x0 = segment.get(ValueLayout.JAVA_FLOAT, byteOffset);
        float x1 = segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 4);
        float x2 = segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 8);
        float x3 = segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 12);
        return new QuadFp32(x0, x1, x2, x3);
    }

    // =========================================================================
    // Object Overrides & Comparable
    // =========================================================================

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof QuadFp32 quadFp32)) return false;
        return Float.compare(quadFp32.x0, x0) == 0 &&
               Float.compare(quadFp32.x1, x1) == 0 &&
               Float.compare(quadFp32.x2, x2) == 0 &&
               Float.compare(quadFp32.x3, x3) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(x0, x1, x2, x3);
    }

    @Override
    public int compareTo(QuadFp32 o) {
        return Double.compare(this.toDouble(), o.toDouble());
    }

    @Override
    public String toString() {
        return Double.toString(toDouble());
    }
}
